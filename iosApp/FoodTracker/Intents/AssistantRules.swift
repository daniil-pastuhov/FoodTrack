import Foundation

// Assistant actions (owner's decision 2026-12-08, step 1): which name a system assistant meant,
// which staple or pantry item it is, where a new item goes and whether its quantity and date are
// acceptable. A hand port of shared's `assistant/AssistantRules.kt`, name for name where it can
// be, run against the same table, shared/src/androidHostTest/fixtures/assistant_actions.json, by
// iosApp/AssistantRulesCheck/check.sh. A rule change changes both and the table.
//
// Foundation only, and app target only: it reuses `RecipeLibrary` (`folded`, `sameName`,
// `sameFood`) and `Staples` (`key`, `matchKeys` with the cleaned wire forms, `isOut`,
// `displayName`), and the App Intents that call it (`AssistantIntents.swift`) live in the app.
//
// What goes back to the assistant is a confirmation only, never a list: so `findPantryItem`
// refuses an ambiguous name with a count, never with the names it could mean.

/// What "add these to the shopping list" comes to (`AssistantRules.shoppingNames`). Android:
/// `AssistantNames`.
enum AssistantNames: Equatable {
    /// No name left after splitting and cleaning.
    case empty
    /// More than `AssistantRules.namesMax` distinct names (this many). Nothing is added.
    case tooMany(Int)
    /// A part of `raw[index]` is longer than `AssistantRules.nameMax`. Nothing is added.
    case tooLong(index: Int)
    /// The names to add, in the order said, each once.
    case ok([String])
}

/// Which staple a said name is (`AssistantRules.findStaple`). Android: `StapleMatch`.
enum AssistantStapleMatch: Equatable {
    /// No staple answers to it: nothing is written.
    case none
    /// This many staples answer to it equally: refused with the count, nothing written.
    case several(Int)
    /// The staple, to be put on the shopping list under `shownName` (its name in the app's
    /// language); `alreadyOut`: the list has it already, so nothing is written.
    case found(Staple, shownName: String, alreadyOut: Bool)
}

/// A pantry item as `AssistantRules.findPantryItem` sees it. Android: `AssistantItem`.
struct AssistantItem: Equatable {
    let id: String
    let name: String
    let expiry: Date
    let added: Date
}

/// Which pantry item a said name is (`AssistantRules.findPantryItem`). Android: `ItemMatch`.
enum AssistantItemMatch: Equatable {
    /// No item answers to it: nothing is written.
    case none
    /// Items of this many different names answer to it equally: refused with only that count,
    /// never the names (that would be a read of the pantry).
    case several(names: Int)
    /// The one item to act on.
    case found(AssistantItem)
}

/// Where a new item goes: a stored key, and whether it is the one the assistant named. Android:
/// `LocationChoice`.
struct AssistantLocationChoice: Equatable {
    let location: String
    let recognised: Bool
}

/// Whether a new item's quantity and date are acceptable (`AssistantRules.newItem`). Android:
/// `NewItemCheck`.
enum AssistantNewItemCheck: Equatable {
    /// Outside 1...`AssistantRules.maxQuantity`: refused, never clamped.
    case quantityOutOfRange
    /// The date's year is more than `AssistantRules.plausibleYears` from today's.
    case dateImplausible
    /// The item's quantity and date; `expiryAssumed`: none was given, so it is today +
    /// `AssistantRules.defaultExpiryDays` and the confirmation says so.
    case ok(quantity: Int, expiry: Date, expiryAssumed: Bool)
}

enum AssistantRules {
    /// `ASSISTANT_NAME_MAX`: a name is at most this many Unicode code points after cleaning;
    /// longer is refused, never cut.
    static let nameMax = 100
    /// `ASSISTANT_NAMES_MAX`: at most this many names in one "add to the shopping list".
    static let namesMax = 30
    /// `ASSISTANT_DEFAULT_EXPIRY_DAYS`: a new item without a date expires a week after today,
    /// as both add forms default.
    static let defaultExpiryDays = 7
    /// `MAX_ITEM_QUANTITY`, as `PantryItem.maxItemQuantity` (kept here so the check compiles
    /// this file without the app's models).
    static let maxQuantity = 99
    /// `DateUtils.MAX_PLAUSIBLE_EXPIRY_YEARS`, as `ExpiryDatePlausibility.maxYearsFromToday`.
    static let plausibleYears = 10

    /// Where a shopping-list request is split: comma, semicolon, line feed, carriage return
    /// (as scalars, since "\r\n" is one Character).
    private static let separators: Set<Unicode.Scalar> = [",", ";", "\n", "\r"]

    /// `raw` cleaned, with its length in code points; nil when nothing is left.
    private static func cleaned<S: Sequence>(_ raw: S) -> (String, Int)? where S.Element == Unicode.Scalar {
        var out = String.UnicodeScalarView()
        var points = 0
        var gap = false
        for scalar in raw {
            switch scalar.properties.generalCategory {
            case .format:
                continue
            case .control, .spaceSeparator, .lineSeparator, .paragraphSeparator:
                gap = true
            default:
                if gap && points > 0 {
                    out.append(" ")
                    points += 1
                }
                gap = false
                out.append(scalar)
                points += 1
            }
        }
        return points == 0 ? nil : (String(out), points)
    }

    /// `assistantName`: every format character (Cf) dropped; every control character (Cc) and
    /// separator (Zs, Zl, Zp) read as a space; runs of those one ASCII space; trimmed. Nothing
    /// else changes. Nil when nothing is left or more than `nameMax` code points are
    /// (`unicodeScalars`). Never cut.
    static func name(_ raw: String) -> String? {
        guard let (name, points) = cleaned(raw.unicodeScalars), points <= nameMax else { return nil }
        return name
    }

    /// `assistantShoppingNames`: each string split at `,` `;` line feed and carriage return,
    /// each part cleaned as `name` does, empty parts skipped. A part longer than `nameMax` is
    /// `.tooLong` with its string's index (checked first); then duplicates go by `Staples.key`,
    /// the first kept; then none left is `.empty` and more than `namesMax` `.tooMany`.
    static func shoppingNames(_ raw: [String]) -> AssistantNames {
        var names: [String] = []
        var seen = Set<String>()
        for (index, text) in raw.enumerated() {
            var part: [Unicode.Scalar] = []
            var parts: [[Unicode.Scalar]] = []
            for scalar in text.unicodeScalars {
                if separators.contains(scalar) {
                    parts.append(part)
                    part = []
                } else {
                    part.append(scalar)
                }
            }
            parts.append(part)
            for piece in parts {
                guard let (name, points) = cleaned(piece) else { continue }
                if points > nameMax { return .tooLong(index: index) }
                if seen.insert(Staples.key(name)).inserted { names.append(name) }
            }
        }
        if names.isEmpty { return .empty }
        if names.count > namesMax { return .tooMany(names.count) }
        return .ok(names)
    }

    /// `findStaple`: the staple `said` (cleaned by `name`) names, in two tiers, the second
    /// only when the first finds none: 1. `Staples.key(said)` is one of its `matchKeys`; 2.
    /// `RecipeLibrary.sameName` of `said` and its stored name or any language's name of its
    /// preset. One: found, shown in `language`, out when `shoppingNames` has it. Several: the
    /// count. None: none.
    static func findStaple(_ said: String, staples: [Staple], shoppingNames: [String], language: String) -> AssistantStapleMatch {
        let key = Staples.key(said)
        let exact = key.isEmpty ? [] : staples.filter { Staples.matchKeys($0).contains(key) }
        let found = exact.isEmpty
            ? staples.filter { staple in stapleNames(staple).contains { RecipeLibrary.sameName(said, $0) } }
            : exact
        switch found.count {
        case 0: return .none
        case 1:
            let staple = found[0]
            return .found(staple, shownName: Staples.displayName(staple, language: language),
                          alreadyOut: Staples.isOut(staple, shoppingNames: shoppingNames))
        default: return .several(found.count)
        }
    }

    /// A staple's stored name and every language's name of its preset.
    private static func stapleNames(_ staple: Staple) -> [String] {
        [staple.name] + (staple.presetId.flatMap(StaplePresets.byId).map { Array($0.names.values) } ?? [])
    }

    /// `findPantryItem`: the item `said` (cleaned by `name`) names, in three tiers, each tried
    /// only when the ones before find nothing: 1. the same folded name (`RecipeLibrary.folded`);
    /// 2. `RecipeLibrary.sameName`; 3. `RecipeLibrary.sameFood` (Android `namesMatch`). The
    /// first tier with any item decides; its items grouped by folded name: one group is the item
    /// expiring soonest (by day in `calendar`), then added earliest (by day), then the smallest
    /// id (UTF-16 order, as Kotlin compares strings); several groups their count; nothing, or
    /// `said` folding to nothing, none.
    static func findPantryItem(_ said: String, items: [AssistantItem], calendar: Calendar = .current) -> AssistantItemMatch {
        let folded = RecipeLibrary.folded(said)
        guard !folded.isEmpty else { return .none }
        let tiers: [(AssistantItem) -> Bool] = [
            { RecipeLibrary.folded($0.name) == folded },
            { RecipeLibrary.sameName(said, $0.name) },
            { RecipeLibrary.sameFood(said, $0.name) },
        ]
        guard let found = tiers.lazy.map({ test in items.filter(test) }).first(where: { !$0.isEmpty }) else { return .none }
        let groups = Set(found.map { RecipeLibrary.folded($0.name) })
        if groups.count > 1 { return .several(names: groups.count) }
        let first = found.min { a, b in
            let (ae, be) = (calendar.startOfDay(for: a.expiry), calendar.startOfDay(for: b.expiry))
            if ae != be { return ae < be }
            let (aa, ba) = (calendar.startOfDay(for: a.added), calendar.startOfDay(for: b.added))
            if aa != ba { return aa < ba }
            return a.id.utf16.lexicographicallyPrecedes(b.id.utf16)
        }
        return first.map { .found($0) } ?? .none
    }

    /// `assistantLocation`: the storage location for what the assistant `said` (nil: none),
    /// among `locations` (stored keys, in order), each also known by `shownNames[key]`. Tier 1:
    /// the same folded name as the key or its shown name; tier 2: `RecipeLibrary.sameName`; the
    /// first location in order wins within a tier. Otherwise `fallback`, not recognised.
    static func location(_ said: String?, locations: [String], shownNames: [String: String], fallback: String) -> AssistantLocationChoice {
        let folded = said.map(RecipeLibrary.folded) ?? ""
        guard let said, !folded.isEmpty else { return AssistantLocationChoice(location: fallback, recognised: false) }
        func names(_ key: String) -> [String] { [key] + (shownNames[key].map { [$0] } ?? []) }
        let found = locations.first { key in names(key).contains { RecipeLibrary.folded($0) == folded } }
            ?? locations.first { key in names(key).contains { RecipeLibrary.sameName(said, $0) } }
        if let found { return AssistantLocationChoice(location: found, recognised: true) }
        return AssistantLocationChoice(location: fallback, recognised: false)
    }

    /// `assistantNewItem`: `quantity` 0 (none given; the intent maps nil to 0) is 1, otherwise
    /// 1...`maxQuantity` is kept and anything else refused (checked first). `expiry` nil is
    /// `today` + `defaultExpiryDays` days, assumed (as the add form: the same time of day); a
    /// given date's year must be within `plausibleYears` of today's (`ExpiryDatePlausibility`).
    static func newItem(quantity: Int, expiry: Date?, today: Date, calendar: Calendar = Calendar(identifier: .gregorian)) -> AssistantNewItemCheck {
        let count = quantity == 0 ? 1 : quantity
        guard (1...maxQuantity).contains(count) else { return .quantityOutOfRange }
        guard let expiry else {
            let assumed = calendar.date(byAdding: .day, value: defaultExpiryDays, to: today) ?? today
            return .ok(quantity: count, expiry: assumed, expiryAssumed: true)
        }
        let year = calendar.component(.year, from: today)
        guard ((year - plausibleYears)...(year + plausibleYears)).contains(calendar.component(.year, from: expiry)) else {
            return .dateImplausible
        }
        return .ok(quantity: count, expiry: expiry, expiryAssumed: false)
    }
}
