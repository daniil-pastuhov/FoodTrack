import AppIntents
import Foundation

// Assistant actions (owner's decisions 2026-12-08, step 1): four write actions for Siri,
// Shortcuts and Spotlight, the same four as Android's AppFunctions: add to the shopping list,
// staple ran out, add a pantry item, use one. The work is `PantryDirectActions`'
// `assistant…` methods (AssistantDirectActions.swift) and the decisions `AssistantRules`'
// (the port of shared's AssistantRules.kt). What goes back is a confirmation only: counts, the
// name acted on and what is left, a new item's date and place; an ambiguous name is refused with
// its count, never the names. No `AppEntity` or picker of pantry items (that would hand the
// system names the person didn't say). App target only: the intents behind App Shortcuts must be
// in the main app. They never open the app and never touch `ReviewPrompter`.
//
// Titles, parameters and replies are Localizable.strings keys (`assistant_*`); the phrases are
// in each language's AppShortcuts.strings, keyed by the English phrases below (checked by
// scripts/tests/test_translations.py). Replies are worded with NSLocalizedString, so in the app's
// language like the rest of the app.

/// An assistant action's refusal, spoken or shown by the system.
extension AssistantFailure: CustomLocalizedStringResourceConvertible {
    var localizedStringResource: LocalizedStringResource { "\(AssistantReply.text(for: self))" }
}

/// The replies' wording.
enum AssistantReply {
    private static func text(_ key: String) -> String { NSLocalizedString(key, comment: "") }

    static func text(for failure: AssistantFailure) -> String {
        switch failure {
        case .badName: return text("assistant_error_name")
        case .noNames: return text("assistant_error_no_names")
        case .tooManyNames: return String(format: text("assistant_error_too_many"), AssistantRules.namesMax)
        case .quantityOutOfRange: return String(format: text("assistant_error_quantity"), AssistantRules.maxQuantity)
        case .dateImplausible: return String(format: text("assistant_error_date"), AssistantRules.plausibleYears)
        case .notAStaple(let name): return String(format: text("assistant_error_not_staple"), name)
        case .severalStaples(let count): return String.localizedStringWithFormat(text("assistant_error_several_staples"), count)
        case .notInPantry(let name): return String(format: text("assistant_error_not_found"), name)
        case .severalItems(let count): return String.localizedStringWithFormat(text("assistant_error_several_items"), count)
        }
    }

    static func shopping(_ outcome: AssistantShoppingOutcome) -> String {
        guard outcome.added > 0 else { return text("assistant_shopping_none_added") }
        let added = String.localizedStringWithFormat(text("assistant_shopping_added"), outcome.added)
        guard outcome.alreadyListed > 0 else { return added }
        return added + " " + String.localizedStringWithFormat(text("assistant_shopping_already"), outcome.alreadyListed)
    }

    static func staple(_ outcome: AssistantStapleOutcome) -> String {
        String(format: text(outcome.alreadyListed ? "assistant_staple_already" : "assistant_staple_added"), outcome.name)
    }

    static func added(_ outcome: AssistantAddOutcome) -> String {
        let name = outcome.quantity > 1
            ? String(format: text("assistant_add_quantity_name"), outcome.quantity, outcome.name)
            : outcome.name
        let date = outcome.expiry.formatted(date: .long, time: .omitted)
        return String(format: text(outcome.expiryAssumed ? "assistant_add_done_assumed" : "assistant_add_done"),
                      name, L10n.storageLocationName(outcome.location), date)
    }

    static func usedOne(_ outcome: UseOneOutcome) -> String {
        guard outcome.removed else { return L10n.homeUsedOneSnackbar(outcome.name, outcome.remaining) }
        return String(format: text(outcome.addedToShoppingList ? "assistant_use_one_last_listed" : "assistant_use_one_last"), outcome.name)
    }
}

/// "Add to the shopping list": one or more names, split at commas, semicolons and line breaks
/// (a list Shortcuts passes in arrives one name a line). Replies with how many were added and
/// how many were on the list already.
struct AddToShoppingListIntent: AppIntent {
    static var title: LocalizedStringResource = "assistant_shopping_title"
    static var description = IntentDescription("assistant_shopping_description")

    @Parameter(title: "assistant_shopping_items", requestValueDialog: IntentDialog("assistant_shopping_items_ask"))
    var items: String

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let outcome = try PantryDirectActions.assistantAddToShoppingList([items])
        return .result(dialog: "\(AssistantReply.shopping(outcome))")
    }
}

/// "Staple ran out": the staple goes on the shopping list under its shown name. Replies with
/// that name, or that it was on the list already.
struct StapleRanOutIntent: AppIntent {
    static var title: LocalizedStringResource = "assistant_staple_title"
    static var description = IntentDescription("assistant_staple_description")

    @Parameter(title: "assistant_staple_name", requestValueDialog: IntentDialog("assistant_staple_ask"))
    var staple: String

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let outcome = try PantryDirectActions.assistantStapleRanOut(staple)
        return .result(dialog: "\(AssistantReply.staple(outcome))")
    }
}

/// "Add a pantry item": name, and optionally the date, quantity and storage location. Replies
/// with what was stored, where, its date, and that the date was assumed when none was given.
struct AddPantryItemIntent: AppIntent {
    static var title: LocalizedStringResource = "assistant_add_title"
    static var description = IntentDescription("assistant_add_description")

    @Parameter(title: "assistant_add_name", requestValueDialog: IntentDialog("assistant_add_name_ask"))
    var name: String

    @Parameter(title: "assistant_add_date", kind: .date)
    var expiryDate: Date?

    @Parameter(title: "assistant_add_quantity")
    var quantity: Int?

    @Parameter(title: "assistant_add_location")
    var storageLocation: String?

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let outcome = try PantryDirectActions.assistantAddItem(name: name, expiry: expiryDate, quantity: quantity, location: storageLocation)
        return .result(dialog: "\(AssistantReply.added(outcome))")
    }
}

/// "Use one" by name: one fewer of the item it names, the soonest to expire of that name.
/// Replies with the stored name and what is left.
struct UseOnePantryItemIntent: AppIntent {
    static var title: LocalizedStringResource = "assistant_use_one_title"
    static var description = IntentDescription("assistant_use_one_description")

    @Parameter(title: "assistant_use_one_name", requestValueDialog: IntentDialog("assistant_use_one_ask"))
    var item: String

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let outcome = try PantryDirectActions.assistantUseOne(named: item)
        return .result(dialog: "\(AssistantReply.usedOne(outcome))")
    }
}

/// The phrases that run the four actions without setting anything up. No parameter in a phrase
/// (App Shortcuts take only entities and enums there); the system asks for the name. Each phrase
/// carries the app's name, as App Shortcuts require. Translations: AppShortcuts.strings.
struct FoodTrackerShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(
            intent: AddToShoppingListIntent(),
            phrases: [
                "Add to my shopping list in \(.applicationName)",
                "Add items to my \(.applicationName) shopping list",
            ],
            shortTitle: "assistant_shopping_title",
            systemImageName: "cart.badge.plus"
        )
        AppShortcut(
            intent: StapleRanOutIntent(),
            phrases: [
                "A staple ran out in \(.applicationName)",
                "I ran out of a staple in \(.applicationName)",
            ],
            shortTitle: "assistant_staple_title",
            systemImageName: "basket"
        )
        AppShortcut(
            intent: AddPantryItemIntent(),
            phrases: [
                "Add food to \(.applicationName)",
                "Add an item to my pantry in \(.applicationName)",
            ],
            shortTitle: "assistant_add_title",
            systemImageName: "plus.circle"
        )
        AppShortcut(
            intent: UseOnePantryItemIntent(),
            phrases: [
                "Use one in \(.applicationName)",
                "Use one item from my pantry in \(.applicationName)",
            ],
            shortTitle: "assistant_use_one_title",
            systemImageName: "minus.circle"
        )
    }
}


// TEMPORARY verification hook (removed before commit).
