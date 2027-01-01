import Foundation
import SwiftData

/// The database part of a restore: all of it, or none of it. Everything is changed in one context
/// and saved once, which SwiftData writes as one transaction, so an error or the app being killed
/// half way leaves the stored pantry as it was. Android: `PantryStateHolder.writeRestore` in one
/// Room transaction. Checked on a real store by `iosApp/BackupCheck/check.sh`.
enum BackupRestore {

    /// What an import says once it is over. Android: `backupImportMessage`.
    static func message(for result: BackupReadResult, _ summary: RestoreSummary) -> String {
        switch result {
        case .malformed: L10n.backupImportMalformed
        case .unsupportedVersion: L10n.backupImportUnsupported
        case .notRestored: L10n.backupImportFailed
        case .success: summary.isEmpty ? L10n.backupImportEmpty : L10n.backupImportSuccess(summary.itemsRestored)
        }
    }

    /// Writes `document` into `context` and saves. On an error nothing is kept, in the store or
    /// in the context, and the error is thrown.
    ///
    /// Replace never uses `delete(model:)`, which empties the table in the store at once, before
    /// any save. It deletes the rows the backup doesn't have one by one and overwrites the ones it
    /// does, so no unique id is deleted and inserted in the same save.
    static func write(
        _ document: BackupDocument, mode: RestoreMode, in context: ModelContext
    ) throws -> (summary: RestoreSummary, items: [PantryItem]) {
        do {
            let written = try change(document, mode: mode, in: context)
            try context.save()
            return written
        } catch {
            context.rollback()
            throw error
        }
    }

    private static func change(
        _ document: BackupDocument, mode: RestoreMode, in context: ModelContext
    ) throws -> (summary: RestoreSummary, items: [PantryItem]) {
        /// The stored rows by their key. On Replace those not in `kept` are deleted first.
        func stored<Record: PersistentModel>(
            _ type: Record.Type, key: (Record) -> String, keeping kept: [String]
        ) throws -> [String: Record] {
            let kept = Set(kept)
            var rows: [String: Record] = [:]
            for record in try context.fetch(FetchDescriptor<Record>()) {
                if mode == .replace && !kept.contains(key(record)) {
                    context.delete(record)
                } else {
                    rows[key(record)] = record
                }
            }
            return rows
        }

        var preferences = try stored(
            CategoryPreferenceRecord.self, key: \.originName, keeping: document.categoryPreferences.map(\.originName)
        )
        for preference in document.categoryPreferences {
            if let existing = preferences[preference.originName] {
                existing.update(from: preference)
            } else {
                let record = CategoryPreferenceRecord(from: preference)
                context.insert(record)
                preferences[preference.originName] = record
            }
        }

        var items = try stored(PantryItemRecord.self, key: \.id, keeping: document.items.map(\.id))
        let existingItemIds = Set(items.keys)
        var restoredItems: [PantryItem] = []
        for item in document.items {
            if mode == .merge && existingItemIds.contains(item.id) { continue }
            if let existing = items[item.id] {
                existing.update(from: item)
            } else {
                let record = PantryItemRecord(from: item)
                context.insert(record)
                items[item.id] = record
            }
            restoredItems.append(item)
        }

        // On a merge a section that already exists keeps this device's name, order and collapse state.
        let restoredSections = document.shoppingSections.filter { !$0.isDefault }
        var sections = try stored(ShoppingSectionRecord.self, key: \.id, keeping: restoredSections.map(\.id))
        let existingSectionIds = Set(sections.keys)
        var sectionsRestored = 0
        for section in restoredSections {
            if mode == .merge && existingSectionIds.contains(section.id) { continue }
            if let existing = sections[section.id] {
                existing.update(from: section)
            } else {
                let record = ShoppingSectionRecord(from: section)
                context.insert(record)
                sections[section.id] = record
            }
            sectionsRestored += 1
        }

        var entries = try stored(ShoppingListEntryRecord.self, key: \.id, keeping: document.shoppingList.map(\.id))
        let existingEntryIds = Set(entries.keys)
        var entriesRestored = 0
        for entry in document.shoppingList {
            if mode == .merge && existingEntryIds.contains(entry.id) { continue }
            if let existing = entries[entry.id] {
                existing.update(from: entry)
            } else {
                let record = ShoppingListEntryRecord(from: entry)
                context.insert(record)
                entries[entry.id] = record
            }
            entriesRestored += 1
        }

        func trimmed(_ text: String) -> String { text.trimmingCharacters(in: .whitespaces) }
        var products = try stored(LocalProductRecord.self, key: \.barcode, keeping: document.products.map { trimmed($0.barcode) })
        for product in document.products {
            let barcode = trimmed(product.barcode)
            guard !barcode.isEmpty else { continue }
            if let existing = products[barcode] {
                existing.name = product.name
                existing.brand = product.brand
                existing.imageUrl = product.imageUrl
                existing.category = product.category
                existing.shelfLifeDays = product.shelfLifeDays
                existing.storageLocation = product.storageLocation
                existing.lastAmount = product.lastAmount
                existing.apply(product.nutrition)
            } else {
                let record = LocalProductRecord(
                    barcode: barcode,
                    name: product.name,
                    brand: product.brand,
                    imageUrl: product.imageUrl,
                    category: product.category,
                    shelfLifeDays: product.shelfLifeDays,
                    storageLocation: product.storageLocation,
                    nutrition: product.nutrition,
                    lastAmount: product.lastAmount
                )
                context.insert(record)
                products[barcode] = record
            }
        }

        // Replace: the backup's staples, at most 20. Merge: only those not already a staple
        // (by any of their names), up to 20 in all.
        let replacing = mode == .replace ? Staples.toRestore(replacing: document.staples) : []
        let staples = try stored(StapleRecord.self, key: \.id, keeping: replacing.map(\.id))
        let staplesToAdd = mode == .replace
            ? replacing
            : Staples.toRestore(merging: document.staples, into: staples.values.map(\.asStaple))
        for staple in staplesToAdd {
            if let existing = staples[staple.id] {
                existing.name = staple.name
                existing.presetId = staple.presetId
                existing.addedAtEpochMillis = staple.addedAtEpochMillis
            } else {
                context.insert(StapleRecord(from: staple))
            }
        }

        // As `PantryDirectActions.recordProductName`, which saves after each. A backup carries only
        // the names, so on Replace what else was remembered for one goes.
        func normalized(_ name: String) -> String { trimmed(name).lowercased() }
        var names = try stored(ProductNameRecord.self, key: \.normalizedName, keeping: document.knownProductNames.map(normalized))
        if mode == .replace {
            for record in names.values {
                record.sortOrder = nil
                record.shoppingSectionId = nil
                record.lastAmount = nil
            }
        }
        for name in document.knownProductNames where !trimmed(name).isEmpty {
            if let existing = names[normalized(name)] {
                existing.displayName = trimmed(name)
                existing.lastUsedAt = Date()
            } else {
                let record = ProductNameRecord(normalizedName: normalized(name), displayName: trimmed(name), lastUsedAt: Date())
                context.insert(record)
                names[normalized(name)] = record
            }
        }

        let summary = RestoreSummary(
            itemsRestored: restoredItems.count,
            shoppingEntriesRestored: entriesRestored,
            productsRestored: document.products.count,
            categoriesRestored: document.categoryPreferences.count,
            staplesRestored: staplesToAdd.count,
            sectionsRestored: sectionsRestored,
            namesRestored: document.knownProductNames.count,
            settingsRestored: mode == .replace
        )
        return (summary, restoredItems)
    }
}
