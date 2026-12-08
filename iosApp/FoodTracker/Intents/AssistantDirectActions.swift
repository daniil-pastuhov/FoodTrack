import Foundation
import SwiftData

// The four assistant actions (owner's decision 2026-12-08, step 1) as plain writes to SwiftData,
// beside the widget's and notifications' in `PantryDirectActions`, so an App Intent run while no
// view model exists (the app launched in the background for Siri or Shortcuts) behaves like the
// app. Every name, staple, item, location, quantity and date decision is `AssistantRules`'s (the
// port of shared's AssistantRules.kt); this file only reads the store, applies the rule's answer
// the way the matching `NativePantryViewModel` method does, and returns a confirmation. App
// target only (the intents behind App Shortcuts must be in the app). Assistant actions never
// touch `ReviewPrompter`.

/// Why an assistant action wrote nothing. The intents turn it into the reply
/// (`AssistantIntents.swift`); an ambiguity carries a count, never names.
enum AssistantFailure: Error, Equatable {
    /// The name was empty once cleaned, or longer than `AssistantRules.nameMax`.
    case badName
    /// "Add to the shopping list" had no name in it.
    case noNames
    /// More than `AssistantRules.namesMax` names.
    case tooManyNames
    /// Quantity outside 1...`AssistantRules.maxQuantity`.
    case quantityOutOfRange
    /// A date more than `AssistantRules.plausibleYears` years away.
    case dateImplausible
    /// The said name is none of the person's staples.
    case notAStaple(String)
    /// This many staples answer to the name.
    case severalStaples(Int)
    /// No pantry item answers to the name.
    case notInPantry(String)
    /// Items of this many different names answer to it.
    case severalItems(Int)
}

/// What "add to the shopping list" did.
struct AssistantShoppingOutcome: Equatable {
    let added: Int
    let alreadyListed: Int
}

/// What "staple ran out" did: the staple's shown name, and whether it was on the list already
/// (nothing written then).
struct AssistantStapleOutcome: Equatable {
    let name: String
    let alreadyListed: Bool
}

/// What "add a pantry item" did: what was stored, and whether the date and place were assumed.
struct AssistantAddOutcome: Equatable {
    let name: String
    let quantity: Int
    let expiry: Date
    let expiryAssumed: Bool
    let location: String
    let locationRecognised: Bool
}

extension PantryDirectActions {

    /// Puts the names on the shopping list through the list's ordinary path
    /// (`insertShoppingEntryIfAbsent`: deduped, remembered place and section; then the
    /// product-name memory), as `NativePantryViewModel.addShoppingListEntries` does. `raw` is
    /// split and cleaned by `AssistantRules.shoppingNames`.
    static func assistantAddToShoppingList(_ raw: [String]) throws -> AssistantShoppingOutcome {
        let names: [String]
        switch AssistantRules.shoppingNames(raw) {
        case .empty: throw AssistantFailure.noNames
        case .tooLong: throw AssistantFailure.badName
        case .tooMany: throw AssistantFailure.tooManyNames
        case .ok(let ok): names = ok
        }
        let context = ModelContext(NativePantryViewModel.sharedModelContainer)
        var added = 0
        for name in names where insertShoppingEntryIfAbsent(name: name, barcode: nil, category: nil, in: context) {
            recordProductName(name, in: context)
            added += 1
        }
        if added > 0 { didWrite() }
        return AssistantShoppingOutcome(added: added, alreadyListed: names.count - added)
    }

    /// "Ran out" said by name: the staple `AssistantRules.findStaple` finds goes on the shopping
    /// list under its shown name, as `NativePantryViewModel.stapleRanOut` does; one already
    /// there is reported and nothing is written.
    static func assistantStapleRanOut(_ said: String) throws -> AssistantStapleOutcome {
        guard let name = AssistantRules.name(said) else { throw AssistantFailure.badName }
        let context = ModelContext(NativePantryViewModel.sharedModelContainer)
        let staples = ((try? context.fetch(FetchDescriptor<StapleRecord>())) ?? []).map(\.asStaple)
        let shopping = ((try? context.fetch(FetchDescriptor<ShoppingListEntryRecord>())) ?? []).map(\.productName)
        switch AssistantRules.findStaple(name, staples: staples, shoppingNames: shopping, language: Staples.appLanguage) {
        case .none:
            throw AssistantFailure.notAStaple(name)
        case .several(let count):
            throw AssistantFailure.severalStaples(count)
        case let .found(_, shown, alreadyOut):
            guard !alreadyOut, insertShoppingEntryIfAbsent(name: shown, barcode: nil, category: nil, in: context) else {
                return AssistantStapleOutcome(name: shown, alreadyListed: true)
            }
            recordProductName(shown, in: context)
            didWrite()
            return AssistantStapleOutcome(name: shown, alreadyListed: false)
        }
    }

    /// A new pantry item, as the add form saves one typed by hand (`NativePantryViewModel.saveItem`
    /// for a new item without a barcode): essential and reminders on, the product-name memory,
    /// the last-used location, its reminder and the summary scheduled, widgets redrawn.
    /// `quantity` nil is 1; `expiry` nil is a week from now, said so in the reply; `location`
    /// is matched against the person's locations, else the usual one for a new item.
    static func assistantAddItem(name said: String, expiry: Date?, quantity: Int?, location: String?) throws -> AssistantAddOutcome {
        guard let name = AssistantRules.name(said) else { throw AssistantFailure.badName }
        let now = Date()
        let quantityChecked: Int
        let expiryChecked: Date
        let assumed: Bool
        switch AssistantRules.newItem(quantity: quantity ?? 0, expiry: expiry, today: now) {
        case .quantityOutOfRange: throw AssistantFailure.quantityOutOfRange
        case .dateImplausible: throw AssistantFailure.dateImplausible
        case let .ok(q, e, a): (quantityChecked, expiryChecked, assumed) = (q, e, a)
        }
        let settings = SettingsStore.shared.settings
        let locations = settings.storageLocations
        let shown = Dictionary(locations.map { ($0, L10n.storageLocationName($0)) }, uniquingKeysWith: { first, _ in first })
        let saidLocation = location.flatMap(AssistantRules.name)
        let place = AssistantRules.location(saidLocation, locations: locations, shownNames: shown, fallback: settings.storageLocationForNewItem)

        let item = PantryItem(
            name: name,
            expiryDate: expiryChecked,
            addedDate: now,
            storageLocation: place.location,
            quantity: quantityChecked,
            essential: true,
            notificationsEnabled: true
        )
        let context = ModelContext(NativePantryViewModel.sharedModelContainer)
        context.insert(PantryItemRecord(from: item))
        try? context.save()
        recordProductName(item.name, in: context)
        rememberStorageLocation(item.storageLocation)
        IOSNotificationManager.shared.scheduleNotification(for: item)
        rescheduleDigest(in: context)
        didWrite()
        return AssistantAddOutcome(
            name: item.name, quantity: item.quantity, expiry: item.expiryDate, expiryAssumed: assumed,
            location: item.storageLocation, locationRecognised: place.recognised
        )
    }

    /// "Use one" said by name: the item `AssistantRules.findPantryItem` finds loses one, through
    /// `useOne(_:)` (the last one removes it, cancels its reminder and puts an essential one on
    /// the shopping list, as in the app).
    static func assistantUseOne(named said: String) throws -> UseOneOutcome {
        guard let name = AssistantRules.name(said) else { throw AssistantFailure.badName }
        let context = ModelContext(NativePantryViewModel.sharedModelContainer)
        let items = ((try? context.fetch(FetchDescriptor<PantryItemRecord>())) ?? []).map {
            AssistantItem(id: $0.id, name: $0.name, expiry: $0.expiryDate, added: $0.addedDate)
        }
        switch AssistantRules.findPantryItem(name, items: items) {
        case .none:
            throw AssistantFailure.notInPantry(name)
        case .several(let names):
            throw AssistantFailure.severalItems(names)
        case .found(let item):
            guard let outcome = useOne(item.id) else { throw AssistantFailure.notInPantry(name) }
            return outcome
        }
    }
}
