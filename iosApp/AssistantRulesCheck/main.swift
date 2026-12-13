// The cases iosApp/AssistantRulesCheck/check.sh runs against Intents/AssistantRules.swift: the
// shared table shared/src/androidHostTest/fixtures/assistant_actions.json, which Android's
// AssistantActionsFixtureTest runs against shared's AssistantRules.kt.
import Foundation

/// What RecipeModels.swift needs of the pantry's item; the app's own is in LocalModels.swift.
public struct PantryItem {
    var name = ""
    var daysRemaining = 0
    var daysRemainingFormatted = ""
    var expiryDate: Date? = nil
    var quantity: Int? = nil
    var amount: String? = nil
    var itemAmount: ItemAmount? { ItemAmount.parse(amount) }
}

var failures = 0
var cases = 0
func expect<T: Equatable>(_ actual: T, _ expected: T, _ what: String) {
    cases += 1
    if actual != expected {
        failures += 1
        print("FAIL \(what): \(actual) != \(expected)")
    }
}

let path = ProcessInfo.processInfo.environment["ASSISTANT_ACTIONS_FIXTURE"]!
let fixture = try! JSONSerialization.jsonObject(with: Data(contentsOf: URL(fileURLWithPath: path))) as! [String: Any]

var utc = Calendar(identifier: .gregorian)
utc.timeZone = TimeZone(identifier: "UTC")!
let isoDay: DateFormatter = {
    let f = DateFormatter()
    f.calendar = utc
    f.locale = Locale(identifier: "en_US_POSIX")
    f.timeZone = utc.timeZone
    f.dateFormat = "yyyy-MM-dd"
    return f
}()
func day(_ text: String) -> Date { isoDay.date(from: text)! }
func text(_ date: Date) -> String { isoDay.string(from: date) }
let today = day(fixture["today"] as! String)

// Constants
let constants = fixture["constants"] as! [String: Int]
expect(AssistantRules.nameMax, constants["nameMax"]!, "nameMax")
expect(AssistantRules.namesMax, constants["namesMax"]!, "namesMax")
expect(AssistantRules.defaultExpiryDays, constants["defaultExpiryDays"]!, "defaultExpiryDays")
expect(AssistantRules.maxQuantity, constants["maxQuantity"]!, "maxQuantity")
expect(AssistantRules.plausibleYears, constants["plausibleYears"]!, "plausibleYears")

// names
for c in fixture["names"] as! [[String: Any]] {
    expect(AssistantRules.name(c["in"] as! String), c["out"] as? String, "names: \(c["name"]!)")
}

// shoppingNames
func describe(_ n: AssistantNames) -> String {
    switch n {
    case .empty: return "empty"
    case .tooMany(let count): return "tooMany \(count)"
    case .tooLong(let index): return "tooLong \(index)"
    case .ok(let names): return "ok \(names)"
    }
}
for c in fixture["shoppingNames"] as! [[String: Any]] {
    let out = c["out"] as! [String: Any]
    let expected: String
    switch out["kind"] as! String {
    case "empty": expected = "empty"
    case "tooMany": expected = "tooMany \(out["count"] as! Int)"
    case "tooLong": expected = "tooLong \(out["index"] as! Int)"
    default: expected = "ok \(out["names"] as! [String])"
    }
    expect(describe(AssistantRules.shoppingNames(c["in"] as! [String])), expected, "shoppingNames: \(c["name"]!)")
}

// staples
func staple(_ o: [String: Any]) -> Staple {
    Staple(id: o["id"] as! String, name: o["name"] as! String, presetId: o["presetId"] as? String,
           addedAtEpochMillis: Int64(o["addedAtEpochMillis"] as? Int ?? 0))
}
let stapleSection = fixture["staples"] as! [String: Any]
let sectionStaples = (stapleSection["staples"] as! [[String: Any]]).map(staple)
for c in stapleSection["cases"] as! [[String: Any]] {
    let staples = (c["staples"] as? [[String: Any]]).map { $0.map(staple) } ?? sectionStaples
    let got: String
    switch AssistantRules.findStaple(c["said"] as! String, staples: staples, shoppingNames: c["shopping"] as! [String], language: c["language"] as! String) {
    case .none: got = "none"
    case .several(let count): got = "several \(count)"
    case let .found(s, shown, out): got = "found \(s.id) \(shown) \(out)"
    }
    let out = c["out"] as! [String: Any]
    let expected: String
    switch out["kind"] as! String {
    case "none": expected = "none"
    case "several": expected = "several \(out["count"] as! Int)"
    default: expected = "found \(out["id"] as! String) \(out["shown"] as! String) \(out["alreadyOut"] as! Bool)"
    }
    expect(got, expected, "staples: \(c["name"]!)")
}

// items
func item(_ o: [String: Any]) -> AssistantItem {
    AssistantItem(id: o["id"] as! String, name: o["name"] as! String, expiry: day(o["expiry"] as! String), added: day(o["added"] as! String))
}
let itemSection = fixture["items"] as! [String: Any]
let sectionItems = (itemSection["items"] as! [[String: Any]]).map(item)
for c in itemSection["cases"] as! [[String: Any]] {
    let items = (c["items"] as? [[String: Any]]).map { $0.map(item) } ?? sectionItems
    let got: String
    switch AssistantRules.findPantryItem(c["said"] as! String, items: items, calendar: utc) {
    case .none: got = "none"
    case .several(let names): got = "several \(names)"
    case .found(let i): got = "found \(i.id)"
    }
    let out = c["out"] as! [String: Any]
    let expected: String
    switch out["kind"] as! String {
    case "none": expected = "none"
    case "several": expected = "several \(out["names"] as! Int)"
    default: expected = "found \(out["id"] as! String)"
    }
    expect(got, expected, "items: \(c["name"]!)")
}

// locations
let locationSection = fixture["locations"] as! [String: Any]
for c in locationSection["cases"] as! [[String: Any]] {
    let choice = AssistantRules.location(
        c["said"] as? String,
        locations: c["locations"] as? [String] ?? locationSection["locations"] as! [String],
        shownNames: locationSection["shownNames"] as! [String: String],
        fallback: c["fallback"] as? String ?? locationSection["fallback"] as! String
    )
    let out = c["out"] as! [String: Any]
    expect(choice, AssistantLocationChoice(location: out["location"] as! String, recognised: out["recognised"] as! Bool), "locations: \(c["name"]!)")
}

// newItem
for c in fixture["newItem"] as! [[String: Any]] {
    let caseToday = (c["today"] as? String).map(day) ?? today
    let got: String
    switch AssistantRules.newItem(quantity: c["quantity"] as! Int, expiry: (c["expiry"] as? String).map(day), today: caseToday, calendar: utc) {
    case .quantityOutOfRange: got = "quantityOutOfRange"
    case .dateImplausible: got = "dateImplausible"
    case let .ok(quantity, expiry, assumed): got = "ok \(quantity) \(text(expiry)) \(assumed)"
    }
    let out = c["out"] as! [String: Any]
    let expected: String
    switch out["kind"] as! String {
    case "ok": expected = "ok \(out["quantity"] as! Int) \(out["expiry"] as! String) \(out["expiryAssumed"] as! Bool)"
    default: expected = out["kind"] as! String
    }
    expect(got, expected, "newItem: \(c["name"]!)")
}

if failures > 0 {
    print("\(failures) of \(cases) failed")
    exit(1)
}
print("AssistantRules: all \(cases) cases pass")
