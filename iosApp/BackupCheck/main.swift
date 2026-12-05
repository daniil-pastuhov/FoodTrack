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

if failures > 0 {
    print("\(failures) failure(s)")
    exit(1)
}
print("BackupCheck: all passed")
