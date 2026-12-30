import Foundation

// Stub: the real one lives in NativePantryViewModel.swift, which needs UIKit.
func stripLanguagePrefix(_ raw: String) -> String { raw }

var failures = 0
func expect<T: Equatable>(_ actual: T, _ expected: T, _ label: String) {
    if actual != expected {
        failures += 1
        print("FAIL \(label): got \(actual), expected \(expected)")
    }
}

func object(_ data: Data) -> [String: Any] {
    (try! JSONSerialization.jsonObject(with: data)) as! [String: Any]
}

func json(_ object: [String: Any]) -> Data {
    try! JSONSerialization.data(withJSONObject: object)
}

/// What the retired "Remind me near a shop" feature wrote into settings, on both platforms.
let retiredStoreKeys: [String: Any] = [
    "stores": [[
        "id": "store_1", "label": "Corner shop",
        "latitude": 59.91, "longitude": 10.75, "radiusMeters": 150.0,
    ]],
    "storeRemindersEnabled": true,
]

let settings = AppSettings(
    expiringSoonDays: 5,
    storageLocations: ["Fridge", "Freezer", "Pantry", "Cellar"],
    defaultStorageLocation: "Cellar",
    theme: .dark,
    sortOption: .name,
    allergens: ["milk"],
    onboardingCompleted: true
)
let item = PantryItem(id: "i1", name: "Yoghurt", expiryDate: Date(timeIntervalSince1970: 1_800_000_000), storageLocation: "Fridge", quantity: 2)
let entry = ShoppingListEntry(id: "s1", productName: "Bread", quantity: 1, addedDate: Date(timeIntervalSince1970: 1_790_000_000))
let staple = Staple(id: "st1", name: "Salt", presetId: "salt", addedAtEpochMillis: 1)

// A backup from 2.2.4 or older: today's file with the retired keys put back into its settings.
let current = BackupSerializer.encode(BackupDocument(items: [item], shoppingList: [entry], settings: settings, staples: [staple]))
var old = object(current.data(using: .utf8)!)
var oldSettings = old["settings"] as! [String: Any]
expect(oldSettings["stores"] == nil, true, "a new backup writes no stores")
expect(oldSettings["storeRemindersEnabled"] == nil, true, "a new backup writes no storeRemindersEnabled")
oldSettings.merge(retiredStoreKeys) { _, new in new }
old["settings"] = oldSettings

switch BackupSerializer.decode(String(decoding: json(old), as: UTF8.self)) {
case .success(let document):
    expect(document.items.map(\.name), ["Yoghurt"], "old backup: pantry restored")
    expect(document.items.first?.quantity, 2, "old backup: quantity restored")
    expect(document.shoppingList.map(\.productName), ["Bread"], "old backup: shopping list restored")
    expect(document.staples.map(\.name), ["Salt"], "old backup: staples restored")
    var backedUp = settings
    backedUp.onboardingCompleted = false // never carried by a backup
    expect(document.settings, backedUp, "old backup: every other setting restored")
default:
    failures += 1
    print("FAIL an old backup with the retired store keys didn't read")
}

// Settings stored on the device by 2.2.4 or older (SettingsStore keeps AppSettings as JSON).
var stored = object(try! JSONEncoder().encode(settings))
stored.merge(retiredStoreKeys) { _, new in new }
do {
    let decoded = try JSONDecoder().decode(AppSettings.self, from: json(stored))
    expect(decoded, settings, "stored settings with the retired store keys keep every other setting")
} catch {
    failures += 1
    print("FAIL stored settings with the retired store keys didn't decode: \(error)")
}
expect(object(try! JSONEncoder().encode(settings))["stores"] == nil, true, "stored settings no longer write stores")

// The grocery ordering choice: absent in older settings and backups (nil), kept when set, and
// left out of what is written while unset.
expect(object(try! JSONEncoder().encode(settings))["groceryCountryCode"] == nil, true, "unset grocery country not written")
expect(oldSettings["groceryProviderId"] == nil, true, "a backup without a grocery choice writes none")
expect(settings.groceryCountryCode, nil, "older settings: no grocery country")
var chosen = settings
chosen.groceryCountryCode = "NO"
chosen.groceryProviderId = "oda_no"
expect(try! JSONDecoder().decode(AppSettings.self, from: JSONEncoder().encode(chosen)), chosen, "stored grocery choice round-trips")
switch BackupSerializer.decode(BackupSerializer.encode(BackupDocument(settings: chosen))) {
case .success(let document):
    expect(document.settings.groceryCountryCode, "NO", "backup keeps the grocery country")
    expect(document.settings.groceryProviderId, "oda_no", "backup keeps the grocery chain")
default:
    failures += 1
    print("FAIL a backup with a grocery choice didn't read")
}
// As Android writes it (kotlinx: the two keys inside settings).
var androidBackup = object(current.data(using: .utf8)!)
var androidSettings = androidBackup["settings"] as! [String: Any]
androidSettings["groceryCountryCode"] = "NO"
androidSettings["groceryProviderId"] = "meny_no"
androidBackup["settings"] = androidSettings
if case .success(let document) = BackupSerializer.decode(String(decoding: json(androidBackup), as: UTF8.self)) {
    expect(document.settings.groceryProviderId, "meny_no", "Android backup's grocery chain read")
} else {
    failures += 1
    print("FAIL an Android backup with a grocery choice didn't read")
}

// The chains ticked for "Where to buy it": absent in older settings (nil, not written), kept in
// order when set, carried by backups both ways, and an unreadable value doesn't cost the rest.
expect(settings.groceryChains, nil, "older settings: no grocery chains")
expect(object(try! JSONEncoder().encode(settings))["groceryChains"] == nil, true, "unset grocery chains not written")
var withChains = chosen
withChains.groceryChains = ["MENY_NO", "JOKER_NO", "SPAR_NO"]
expect(try! JSONDecoder().decode(AppSettings.self, from: JSONEncoder().encode(withChains)), withChains, "stored grocery chains round-trip")
switch BackupSerializer.decode(BackupSerializer.encode(BackupDocument(settings: withChains))) {
case .success(let document):
    expect(document.settings.groceryChains, ["MENY_NO", "JOKER_NO", "SPAR_NO"], "backup keeps the grocery chains in order")
default:
    failures += 1
    print("FAIL a backup with grocery chains didn't read")
}
androidSettings["groceryChains"] = ["ODA_NO", "MENY_NO"]
androidBackup["settings"] = androidSettings
if case .success(let document) = BackupSerializer.decode(String(decoding: json(androidBackup), as: UTF8.self)) {
    expect(document.settings.groceryChains, ["ODA_NO", "MENY_NO"], "Android backup's grocery chains read")
} else {
    failures += 1
    print("FAIL an Android backup with grocery chains didn't read")
}
var badChains = object(try! JSONEncoder().encode(withChains))
badChains["groceryChains"] = "MENY_NO"
if let decoded = try? JSONDecoder().decode(AppSettings.self, from: json(badChains)) {
    expect(decoded.groceryChains, nil, "unreadable grocery chains read as never chosen")
    expect(decoded.groceryProviderId, "oda_no", "unreadable grocery chains keep the other settings")
} else {
    failures += 1
    print("FAIL stored settings with unreadable grocery chains didn't decode")
}

// An item's amount and a product's remembered amount (Android: PantryItem.amount,
// CachedProduct.lastAmount): carried both ways; absent or null (as Android writes none) read as none.
let measured = PantryItem(id: "i2", name: "Milk", expiryDate: Date(timeIntervalSince1970: 1_800_000_000), storageLocation: "Fridge", amount: "1.5 l")
let product = CachedProduct(barcode: "7038010009457", name: "Milk", lastAmount: "1.5 l")
let noneChosen = CachedProduct(barcode: "7038010009458", name: "Cream", lastAmount: "")
let withAmounts = BackupSerializer.encode(BackupDocument(items: [item, measured], products: [product, noneChosen, CachedProduct(barcode: "1", name: "Salt")]))
switch BackupSerializer.decode(withAmounts) {
case .success(let document):
    expect(document.items.map(\.amount), [nil, "1.5 l"], "backup keeps each item's amount")
    expect(document.items.last?.itemAmount, ItemAmount(hundredths: 150, unit: .litre), "the amount reads back")
    expect(document.products.map(\.lastAmount), ["1.5 l", "", nil], "backup keeps each product's remembered amount, none chosen included")
default:
    failures += 1
    print("FAIL a backup with amounts didn't read")
}
var androidAmounts = object(withAmounts.data(using: .utf8)!)
var androidItems = androidAmounts["items"] as! [[String: Any]]
androidItems[0]["amount"] = NSNull()
androidItems[1]["amount"] = "400 ml"
androidAmounts["items"] = androidItems
var androidProducts = androidAmounts["products"] as! [[String: Any]]
androidProducts[0]["lastAmount"] = NSNull()
androidAmounts["products"] = androidProducts
if case .success(let document) = BackupSerializer.decode(String(decoding: json(androidAmounts), as: UTF8.self)) {
    expect(document.items.map(\.amount), [nil, "400 ml"], "Android backup: null amount is none")
    expect(document.products.first?.lastAmount, nil, "Android backup: null lastAmount is never chosen")
} else {
    failures += 1
    print("FAIL an Android backup with amounts didn't read")
}
if case .success(let document) = BackupSerializer.decode(current) {
    expect(document.items.first?.amount, nil, "a backup without amounts reads as none")
} else {
    failures += 1
    print("FAIL a backup without amounts didn't read")
}

// Only a file with "exportedAtEpochMillis", which every version of both apps has written, is ours:
// any other JSON is refused, so Replace never clears anything for it. Android: BackupSerializerTest.
for foreign in [
    "{}", #"{"hello":"world"}"#, #"{"version":1}"#, #"{"version":1,"items":[],"settings":{}}"#,
    #"{"exportedAtEpochMillis":null}"#, #"{"exportedAtEpochMillis":"yesterday"}"#, "[]", "not a backup",
] {
    if case .malformed = BackupSerializer.decode(foreign) { continue }
    failures += 1
    print("FAIL \(foreign) read as a backup")
}
// The keys the first version with backups (1.2.1) wrote, and only those.
var first = object(current.data(using: .utf8)!)
for key in ["shoppingSections", "staples"] { first[key] = nil }
if case .success(let document) = BackupSerializer.decode(String(decoding: json(first), as: UTF8.self)) {
    expect(document.items.map(\.name), ["Yoghurt"], "a backup from the first version reads")
} else {
    failures += 1
    print("FAIL a backup from the first version didn't read")
}
// A backup of nothing is still ours, and is known to be empty before anything is cleared.
if case .success(let document) = BackupSerializer.decode(BackupSerializer.encode(BackupDocument())) {
    expect(document.isEmpty, true, "an empty backup is empty")
    expect(RestoreSummary().isEmpty, true, "nothing restored")
    expect(RestoreSummary(sectionsRestored: 1).isEmpty, false, "sections alone are something restored")
    expect(RestoreSummary(namesRestored: 1).isEmpty, false, "names alone are something restored")
} else {
    failures += 1
    print("FAIL an empty backup didn't read")
}

// The "Other" category's name, stored in the language the app had when it was first opened: read
// under its fixed key, which is shown translated (outside the app a string is its own key).
// Android: CategoryPreferenceTest, OtherCategoryLanguageTest.
func category(_ origin: String, _ name: String) -> CategoryPreference { CategoryPreference(originName: origin, displayName: name) }
expect(L10n.categoryName("Other"), "shopping_list_uncategorized", "Other is shown translated")
for name in UNCATEGORIZED_DEFAULT_NAMES {
    expect(withUncategorizedName([category("", name)]).map(\.displayName), ["Other"], "Other stored as \(name)")
}
expect(
    withUncategorizedName([category("", "Sonstiges"), category("en:misc", "Sonstiges"), category("Sonstiges", "Sonstiges"), category("a", "Annet")])
        .map(\.displayName),
    ["Other", "Other", "Sonstiges", "Annet"],
    "merged categories follow Other, the person's own don't"
)
let renamedOther = [category("", "Rest"), category("en:misc", "Sonstiges")]
expect(withUncategorizedName(renamedOther), renamedOther, "a renamed Other is left alone")
expect(categoryForFieldText("shopping_list_uncategorized", original: nil, withUncategorizedName([category("", "Sonstiges")])), "", "typing Other's name means no category")

if failures > 0 {
    print("\(failures) failure(s)")
    exit(1)
}
print("BackupCheck: all passed")
