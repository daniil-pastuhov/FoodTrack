import AppIntents
import Foundation
import SwiftData
import WidgetKit

/// Pantry and shopping-list mutations applied straight to SwiftData, without going through
/// `NativePantryViewModel`.
///
/// Two callers need exactly this, and neither can rely on a view model existing:
///  - notification actions, which can fire right after a cold launch, before any view (and so
///    any view model) has been created — see `IOSNotificationManager`;
///  - the widgets' `AppIntent` buttons, which run in the *widget extension's* process, where
///    `NativePantryViewModel` is never instantiated at all.
///
/// Compiled into both targets so those two paths share one implementation rather than each
/// keeping its own copy to drift out of step with the app's own rules. Every operation here
/// mirrors the matching `NativePantryViewModel` method; when one changes, so must the other.
extension Notification.Name {
    /// Posted on the main thread after `PantryDirectActions` writes to the store, so a running
    /// `NativePantryViewModel` in the same process re-reads it (`reloadFromStore`). A write
    /// made in the widget extension's process posts it there, where nobody listens; the app
    /// picks that one up when its scene becomes active instead.
    static let pantryStoreChanged = Notification.Name("com.foodtracker.pantryStoreChanged")
}

/// What `PantryDirectActions.useOne` did: the stored name acted on, how many are left (0 when
/// removed), whether the last one went, and whether that put it on the shopping list.
struct UseOneOutcome: Equatable {
    let name: String
    let remaining: Int
    let removed: Bool
    let addedToShoppingList: Bool
}

@MainActor
enum PantryDirectActions {

    /// Consumes one unit, mirroring `NativePantryViewModel.decrementQuantity`: an item with more
    /// than one left stays in the pantry with one fewer, and only the last one being used removes
    /// it (re-stocking an essential, which `deleteItem` handles). Deleting outright would
    /// silently lose the other units. Nil when there is no such item.
    @discardableResult
    static func useOne(_ itemId: String) -> UseOneOutcome? {
        let context = ModelContext(NativePantryViewModel.sharedModelContainer)
        let descriptor = FetchDescriptor<PantryItemRecord>(predicate: #Predicate { $0.id == itemId })
        guard let record = try? context.fetch(descriptor).first else { return nil }
        guard record.quantity > 1 else {
            let name = record.name
            guard let addedToShoppingList = deleteItem(itemId) else { return nil }
            return UseOneOutcome(name: name, remaining: 0, removed: true, addedToShoppingList: addedToShoppingList)
        }
        record.quantity -= 1
        try? context.save()
        let outcome = UseOneOutcome(name: record.name, remaining: record.quantity, removed: false, addedToShoppingList: false)
        rescheduleDigest(in: context)
        didWrite()
        return outcome
    }

    /// Deletes a pantry item, re-adding an essential one to the shopping list the way
    /// `NativePantryViewModel.decrementQuantity`'s last unit does (through
    /// `insertShoppingEntryIfAbsent`, so it lands in its remembered place and section).
    /// Returns whether it went onto the shopping list, or nil when there is no such item.
    @discardableResult
    static func deleteItem(_ itemId: String) -> Bool? {
        let context = ModelContext(NativePantryViewModel.sharedModelContainer)
        let descriptor = FetchDescriptor<PantryItemRecord>(predicate: #Predicate { $0.id == itemId })
        guard let record = try? context.fetch(descriptor).first else { return nil }
        defer { didWrite() }

        let wasEssential = record.essential
        let name = record.name
        let barcode = record.barcode
        let category = record.category

        context.delete(record)
        try? context.save()
        IOSNotificationManager.shared.cancelNotification(for: itemId)
        rescheduleDigest(in: context)

        guard wasEssential else { return false }
        return insertShoppingEntryIfAbsent(name: name, barcode: barcode, category: category, in: context)
    }

    /// Pushes the expiry out, for the "Still good" notification action. Counted from the item's
    /// *current* expiry rather than from today, so tapping it on something that expired three
    /// days ago doesn't quietly hand it a fresh window. Reschedules from the new date: the
    /// notification has already fired, so without that the item would never warn again.
    static func extendExpiry(_ itemId: String, byDays days: Int) {
        let context = ModelContext(NativePantryViewModel.sharedModelContainer)
        let descriptor = FetchDescriptor<PantryItemRecord>(predicate: #Predicate { $0.id == itemId })
        guard let record = try? context.fetch(descriptor).first,
              let extended = Calendar.current.date(byAdding: .day, value: days, to: record.expiryDate) else {
            return
        }
        record.expiryDate = extended
        try? context.save()
        IOSNotificationManager.shared.scheduleNotification(for: record.asPantryItem)
        didWrite()
    }

    /// Removes a shopping list entry, exactly as ticking it off in the app does. There is no
    /// undo from a widget — nowhere to put one — so this is the plain delete and never touches
    /// the pantry.
    static func deleteShoppingListEntry(_ entryId: String) {
        let context = ModelContext(NativePantryViewModel.sharedModelContainer)
        let descriptor = FetchDescriptor<ShoppingListEntryRecord>(predicate: #Predicate { $0.id == entryId })
        guard let record = try? context.fetch(descriptor).first else { return }
        context.delete(record)
        try? context.save()
        didWrite()
    }

    /// Folds or unfolds a shopping-list section from its widget header. The same stored flag
    /// the app's header toggles, so the two always show the same sections open.
    static func setShoppingSectionCollapsed(_ sectionId: String, _ collapsed: Bool) {
        let context = ModelContext(NativePantryViewModel.sharedModelContainer)
        let descriptor = FetchDescriptor<ShoppingSectionRecord>(predicate: #Predicate { $0.id == sectionId })
        if let record = try? context.fetch(descriptor).first {
            record.collapsed = collapsed
        } else if sectionId == ShoppingSection.defaultId {
            var section = ShoppingSection.defaultSection
            section.collapsed = collapsed
            context.insert(ShoppingSectionRecord(from: section))
        } else {
            return
        }
        try? context.save()
        didWrite()
    }

    // MARK: Shared with NativePantryViewModel

    /// Puts `name` on the shopping list unless an entry with its barcode (or, without one, its
    /// trimmed lower-cased name) is there already. It goes back to the position the person last
    /// dragged it to and the section they last moved it to, as long as that section still
    /// exists; an explicit `sectionId` (an import) wins. Saves; returns whether it added one.
    /// The one implementation behind `NativePantryViewModel.addShoppingListEntryIfAbsent` too.
    @discardableResult
    static func insertShoppingEntryIfAbsent(
        name: String, barcode: String?, category: String?, sectionId: String? = nil, in context: ModelContext
    ) -> Bool {
        let existing: ShoppingListEntryRecord?
        if let barcode {
            let descriptor = FetchDescriptor<ShoppingListEntryRecord>(predicate: #Predicate { $0.barcode == barcode })
            existing = try? context.fetch(descriptor).first
        } else {
            let normalizedName = name.trimmingCharacters(in: .whitespaces).lowercased()
            existing = ((try? context.fetch(FetchDescriptor<ShoppingListEntryRecord>())) ?? []).first {
                $0.productName.trimmingCharacters(in: .whitespaces).lowercased() == normalizedName
            }
        }
        guard existing == nil else { return false }

        let normalized = name.trimmingCharacters(in: .whitespaces).lowercased()
        let known = try? context.fetch(FetchDescriptor<ProductNameRecord>(predicate: #Predicate { $0.normalizedName == normalized })).first
        var lastDescriptor = FetchDescriptor<ShoppingListEntryRecord>(sortBy: [SortDescriptor(\.sortOrder, order: .reverse)])
        lastDescriptor.fetchLimit = 1
        let resolvedSortOrder = known?.sortOrder ?? (((try? context.fetch(lastDescriptor).first)?.sortOrder ?? 0) + 1)
        let existingSections = Set(((try? context.fetch(FetchDescriptor<ShoppingSectionRecord>())) ?? []).map(\.id))
        let resolvedSection = (sectionId ?? known?.shoppingSectionId)
            .flatMap { $0 != ShoppingSection.defaultId && existingSections.contains($0) ? $0 : nil }

        context.insert(ShoppingListEntryRecord(from: ShoppingListEntry(
            productName: name,
            barcode: barcode,
            category: category,
            sortOrder: resolvedSortOrder,
            sectionId: resolvedSection
        )))
        try? context.save()
        return true
    }

    /// Records `name` as a known product name for the shopping list's autosuggest (see
    /// `ProductNameRecord`), or freshens it. Saves. Behind `NativePantryViewModel.recordProductName`.
    static func recordProductName(_ name: String, in context: ModelContext) {
        let trimmed = name.trimmingCharacters(in: .whitespaces)
        guard !trimmed.isEmpty else { return }
        let normalized = trimmed.lowercased()
        let descriptor = FetchDescriptor<ProductNameRecord>(predicate: #Predicate { $0.normalizedName == normalized })
        if let existing = try? context.fetch(descriptor).first {
            existing.displayName = trimmed
            existing.lastUsedAt = Date()
        } else {
            context.insert(ProductNameRecord(normalizedName: normalized, displayName: trimmed, lastUsedAt: Date()))
        }
        try? context.save()
    }

    /// The weekly/daily summary is worded from the pantry, so a change to it rewrites the summary,
    /// as every pantry write in the view model does.
    static func rescheduleDigest(in context: ModelContext) {
        let items = ((try? context.fetch(FetchDescriptor<PantryItemRecord>())) ?? []).map(\.asPantryItem)
        IOSNotificationManager.shared.scheduleDigestNotification(items: items)
    }

    /// Makes `location` the one the next new item starts in, when the person has "remember the
    /// last location" on. Behind `NativePantryViewModel.rememberStorageLocation` too.
    static func rememberStorageLocation(_ location: String) {
        let store = SettingsStore.shared
        var settings = store.settings
        guard settings.rememberLastStorageLocation, settings.lastUsedStorageLocation != location else { return }
        settings.lastUsedStorageLocation = location
        store.save(settings)
    }

    /// After every write: the widgets redraw, and a view model in this process re-reads the store.
    static func didWrite() {
        WidgetCenter.shared.reloadAllTimelines()
        NotificationCenter.default.post(name: .pantryStoreChanged, object: nil)
    }
}

/// "Used one" on an expiry widget row.
struct ConsumeItemIntent: AppIntent {
    static var title: LocalizedStringResource = "Used one"
    /// The button acts in place on the home screen; opening the app would defeat the point of
    /// putting it on the widget.
    static var openAppWhenRun: Bool = false
    /// A widget button only, by item id: kept out of Shortcuts and Spotlight, where the
    /// assistant actions (`AssistantIntents.swift`) are offered instead.
    static var isDiscoverable: Bool = false

    @Parameter(title: "Item ID")
    var itemId: String

    init() {}

    init(itemId: String) {
        self.itemId = itemId
    }

    @MainActor
    func perform() async throws -> some IntentResult {
        PantryDirectActions.useOne(itemId)
        return .result()
    }
}

/// "Bought" on a shopping-list widget row.
struct TickOffShoppingEntryIntent: AppIntent {
    static var title: LocalizedStringResource = "Bought"
    static var openAppWhenRun: Bool = false
    static var isDiscoverable: Bool = false

    @Parameter(title: "Entry ID")
    var entryId: String

    init() {}

    init(entryId: String) {
        self.entryId = entryId
    }

    @MainActor
    func perform() async throws -> some IntentResult {
        PantryDirectActions.deleteShoppingListEntry(entryId)
        return .result()
    }
}

/// A section header on the shopping-list widget: folds or unfolds that section.
struct ToggleShoppingSectionIntent: AppIntent {
    static var title: LocalizedStringResource = "Toggle section"
    static var openAppWhenRun: Bool = false
    static var isDiscoverable: Bool = false

    @Parameter(title: "Section ID")
    var sectionId: String

    @Parameter(title: "Collapse")
    var collapse: Bool

    init() {}

    init(sectionId: String, collapse: Bool) {
        self.sectionId = sectionId
        self.collapse = collapse
    }

    @MainActor
    func perform() async throws -> some IntentResult {
        PantryDirectActions.setShoppingSectionCollapsed(sectionId, collapse)
        return .result()
    }
}
