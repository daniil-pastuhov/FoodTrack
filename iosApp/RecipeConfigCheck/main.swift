import Foundation

// Checks the iOS ports of the multi-choice recipe config, its legacy wire mapping, the exact
// past-date warnings, the shopping-list rows and the taste profile against the same cases as Android's
// shared/src/commonTest/.../RecipeConfigChoicesTest.kt. Run with check.sh.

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
func expect<T: Equatable>(_ actual: T, _ expected: T, _ what: String) {
    if actual != expected {
        failures += 1
        print("FAIL \(what): \(actual) != \(expected)")
    }
}

// Toggling
expect(RecipeChoices.toggled(Set<RecipeMealType>(), .dinner), [.dinner], "a meal turns Any off")
expect(RecipeChoices.toggled([RecipeMealType.dinner, .lunch], nil), [], "Any clears the others")
expect(RecipeChoices.toggled([RecipeMealType.dinner], .dinner), [], "the last one off is Any again")
expect(RecipeChoices.promptDiets([.pescatarian, .vegetarian]), [.vegetarian], "the strictest wins")
expect(RecipeChoices.promptDiets(Set(RecipeChoices.diets)), [.vegan, .glutenFree], "vegan implies the rest")

// Normalising and stored configs
expect(RecipeConfig(minMinutes: 10, maxMinutes: 120).minMinutes, nil, "a lower bound at the end is none")
expect(RecipeConfig(minMinutes: 10, maxMinutes: 120).maxMinutes, nil, "an upper bound at the end is none")
expect(RecipeConfig(maxMinutes: 47).maxMinutes, 45, "onto the scale")
expect(RecipeConfig(minMinutes: 50, maxMinutes: 30).minMinutes, 30, "never above the upper")
let old = #"{"difficulty":"medium","detail":"brief","servings":4,"maxMinutes":15,"mealType":"dinner","diet":"vegan","language":"nb"}"#
let oldConfig = try! JSONDecoder().decode(RecipeConfig.self, from: Data(old.utf8))
expect(oldConfig, RecipeConfig(difficulty: .medium, detail: .brief, servings: 4, maxMinutes: 15, mealTypes: [.dinner], diets: [.vegan], language: .nb), "an old stored config")
let anyOld = try! JSONDecoder().decode(RecipeConfig.self, from: Data(#"{"maxMinutes":null,"mealType":"any","diet":"none"}"#.utf8))
expect(anyOld, RecipeConfig(maxMinutes: nil), "an old Any / None")
let fresh = RecipeConfig(minMinutes: 20, maxMinutes: 45, mealTypes: [.lunch], diets: [.glutenFree, .vegan])
expect(try! JSONDecoder().decode(RecipeConfig.self, from: JSONEncoder().encode(fresh)), fresh, "a round trip")

// Legacy mapping
func legacy(_ config: RecipeConfig) -> WireRecipeConfig? { WireRecipeConfig.legacy(config) }
expect([10, 15, 25, 30, 45, 60, 115, nil].map { legacy(RecipeConfig(minMinutes: 20, maxMinutes: $0))?.maxMinutes ?? -1 }, [15, 15, 15, 30, 30, 60, 60, -1], "time")
expect(legacy(RecipeConfig(mealTypes: [.snack]))?.mealType, "snack", "one meal")
expect(legacy(RecipeConfig(mealTypes: [.snack, .dessert]))?.mealType, "any", "several meals")
func diet(_ d: Set<RecipeDiet>) -> String? { legacy(RecipeConfig(diets: d))?.diet }
expect(diet([]), "none", "no diet")
expect(diet([.vegetarian, .pescatarian]), "vegetarian", "veg + pesc")
expect(diet([.vegan, .dairyFree]), "vegan", "vegan + df")
expect(diet([.vegetarian, .dairyFree]), "vegan", "veg + df")
expect(diet([.vegetarian, .glutenFree]), nil, "veg + gf can't be said")
expect(WireRecipeConfig.make(RecipeConfig(maxMinutes: 60, mealTypes: [.dinner]), takesMultiChoice: true)?.isMultiChoice, false, "exact legacy stays legacy")
let multi = WireRecipeConfig.make(RecipeConfig(minMinutes: 20, maxMinutes: 45, mealTypes: [.dinner, .lunch], diets: [.glutenFree, .vegetarian]), takesMultiChoice: true)
expect(multi?.mealTypes, ["lunch", "dinner"], "meals in order")
expect(multi?.diets, ["vegetarian", "glutenFree"], "diets in order")
expect(multi?.mealType, nil, "no legacy meal beside the lists")
let stored = #"{"difficulty":"easy","detail":"standard","servings":2,"maxMinutes":30,"mealType":"any","diet":"none","language":"en"}"#
expect(try! JSONDecoder().decode(WireRecipeConfig.self, from: Data(stored.utf8)).isMultiChoice, false, "a kept request reads as legacy")

// Past date by index
let ticked = [WireIngredient(name: "Bread", expiresOn: "2026-11-12", quantity: 1), WireIngredient(name: "Milk", expiresOn: "2026-11-20", quantity: 1), WireIngredient(name: "Cream", expiresOn: "2026-11-13", quantity: 1)]
let optional = [WireIngredient(name: "Yoghurt", expiresOn: "2026-11-10", quantity: 1)]
let dish = Recipe(title: "Dish", summary: "", minutes: 10, servings: 2, difficulty: .easy, ingredients: [
    RecipeIngredient(amount: "1", name: "milk", fromPantry: true, pantryIndex: 1),
    RecipeIngredient(amount: "1", name: "cream", fromPantry: true, pantryIndex: 2),
    RecipeIngredient(amount: "1", name: "yoghurt", fromPantry: true, optionalIndex: 0),
    RecipeIngredient(amount: "1", name: "ghost", fromPantry: true, pantryIndex: 9),
], steps: ["Cook."], source: .server)
expect(RecipeWire.pastDate(of: dish, ticked: ticked, optional: optional, today: "2026-11-14").map(\.name), ["Cream", "Yoghurt"], "exact past date")

// Shopping list
// The same table as Android's RecipeConfigChoicesTest.namesAreTidiedForAList.
let tidyCases: [(String, [String])] = [
    ("  red   onion, thinly sliced ", ["Red onion"]),
    ("garlic, minced.", ["Garlic"]),
    ("сметана", ["Сметана"]),
    ("crème fraîche;", ["Crème fraîche"]),
    (" , chopped", []),
    ("Salt, pepper, chilli flakes", ["Salt", "Pepper", "Chilli flakes"]),
    ("Salt, pepper, olive oil", ["Salt", "Pepper", "Olive oil"]),
    ("Tomatoes, peeled and diced small", ["Tomatoes"]),
    ("Salt, pepper or chilli flakes", ["Salt", "Pepper or chilli flakes"]),
    ("Butter or olive oil", ["Butter or olive oil"]),
    ("Salt, to taste", ["Salt"]),
    ("Salt and pepper to taste", ["Salt and pepper"]),
    ("Garlic, 2 cloves, minced", ["Garlic"]),
    ("Chicken thighs, boneless and skinless", ["Chicken thighs"]),
    ("Cheese, such as cheddar", ["Cheese"]),
    ("Parsley (optional)", ["Parsley"]),
    ("Lemon, zest and juice", ["Lemon"]),
    ("Соль, перец по вкусу", ["Соль", "Перец"]),
    ("Лук, мелко нарезанный", ["Лук"]),
    ("Морковь, натёртая на тёрке", ["Морковь"]),
    ("Укроп, петрушка, зелёный лук", ["Укроп", "Петрушка", "Зелёный лук"]),
    ("Чеснок, 2 зубчика", ["Чеснок"]),
    ("Løk, finhakket", ["Løk"]),
    ("Salt, pepper, olivenolje", ["Salt", "Pepper", "Olivenolje"]),
    ("Hvitløk, presset", ["Hvitløk"]),
    ("Gulrøtter, skrelt og i terninger", ["Gulrøtter"]),
    ("Salt og pepper etter smak", ["Salt og pepper"]),
    ("Rømme eller crème fraîche", ["Rømme eller crème fraîche"]),
    ("Sal, pimienta, aceite de oliva", ["Sal", "Pimienta", "Aceite de oliva"]),
    ("Cebolla, picada finamente", ["Cebolla"]),
    ("Sal y pimienta al gusto", ["Sal y pimienta"]),
    ("Ajo, 2 dientes", ["Ajo"]),
    ("Nata o leche", ["Nata o leche"]),
    ("Zwiebel, fein gehackt", ["Zwiebel"]),
    ("Salz, Pfeffer, Olivenöl", ["Salz", "Pfeffer", "Olivenöl"]),
    ("Salz und Pfeffer nach Geschmack", ["Salz und Pfeffer"]),
    ("Karotten, geschält und gewürfelt", ["Karotten"]),
    ("Oignon, émincé", ["Oignon"]),
    ("Sel, poivre, huile d'olive", ["Sel", "Poivre", "Huile d'olive"]),
    ("Sel et poivre au goût", ["Sel et poivre"]),
    ("Ail, 2 gousses, haché", ["Ail"]),
    ("Sel, petits pois", ["Sel", "Petits pois"]),
    ("Lök, finhackad", ["Lök"]),
    ("Salt, peppar, olivolja", ["Salt", "Peppar", "Olivolja"]),
    ("Salt och peppar efter smak", ["Salt och peppar"]),
    ("Morötter, skalade och tärnade", ["Morötter"]),
    ("Løg, finthakket", ["Løg"]),
    ("Salt, peber, olivenolie", ["Salt", "Peber", "Olivenolie"]),
    ("Salt og peber efter smag", ["Salt og peber"]),
    ("Gulerødder, skrællet og skåret i tern", ["Gulerødder"]),
    ("Salz, Pfeffer oder rote Chiliflocken", ["Salz", "Pfeffer oder rote Chiliflocken"]),
    ("Sal, pimienta si es necesario", ["Sal", "Pimienta"]),
    ("Tomates, pelées", ["Tomates"]),
]
for (raw, wanted) in tidyCases { expect(RecipeShopping.tidyNames(raw), wanted, "tidy \(raw)") }
let listDish = Recipe(title: "D", summary: "", minutes: 10, servings: 2, difficulty: .easy, ingredients: [
    RecipeIngredient(amount: "", name: "Salt, pepper, olive oil", fromPantry: false, staple: true),
    RecipeIngredient(amount: "", name: "salt", fromPantry: false),
], steps: ["Cook."], source: .server)
let listRows = RecipeShopping.candidates([listDish], listedNames: ["Pepper"])
expect(listRows.map(\.name), ["Salt", "Pepper", "Olive oil"], "a list in one ingredient is separate rows")
expect(listRows.map(\.alreadyListed), [false, true, false], "each row matched on its own")
expect(RecipeShopping.hasSomethingToAdd(listRows), true, "something to add")
expect(RecipeShopping.hasSomethingToAdd(RecipeShopping.candidates([listDish], listedNames: ["salt", "PEPPER", " olive oil"])), false, "everything listed: no button")
expect(RecipeShopping.hasSomethingToAdd([]), false, "nothing to buy: no button")
let shoppingDish = Recipe(title: "D", summary: "", minutes: 10, servings: 2, difficulty: .easy, ingredients: [
    RecipeIngredient(amount: "200 g", name: "pasta", fromPantry: true, pantryIndex: 0),
    RecipeIngredient(amount: "2 tbsp", name: "olive oil", fromPantry: false, staple: true),
    RecipeIngredient(amount: "1", name: "red onion, diced", fromPantry: false),
    RecipeIngredient(amount: "1 l", name: "water", fromPantry: false, staple: true),
    RecipeIngredient(amount: "", name: "Salt", fromPantry: false, staple: true),
    RecipeIngredient(amount: "1", name: "Lemon", fromPantry: false),
    RecipeIngredient(amount: "2", name: "red onion", fromPantry: false),
], steps: ["Cook."], source: .server)
let rows = RecipeShopping.candidates([shoppingDish], listedNames: ["  LEMON "])
expect(rows.map(\.name), ["Red onion", "Lemon", "Olive oil", "Salt"], "rows")
expect(rows.map(\.alreadyListed), [false, true, false, false], "already listed")
expect(RecipeShopping.defaultSelection(rows), ["red onion", "olive oil", "salt"], "ticked by default")
let unmarked = Recipe(title: "D", summary: "", minutes: 10, servings: 2, difficulty: .easy, ingredients: [RecipeIngredient(amount: "1 l", name: "Water", fromPantry: false)], steps: ["Cook."], source: .device)
expect(RecipeShopping.candidates([unmarked], listedNames: []).map(\.name), ["Water"], "without the mark water is listed")

// Every entry of the word lists, each in a case whose result depends on that entry alone (the
// same loops as Android's RecipeConfigChoicesTest.everyOrWord... / everyToTasteTail... /
// everyNoteWordAndStem... / everyWaterWord...).
for or in ["or", "или", "eller", "o", "u", "oder", "ou"] {
    expect(RecipeShopping.tidyNames("Salt, chilli \(or) sweet paprika"), ["Salt", "Chilli \(or) sweet paprika"], "or word \(or)")
}
let tasteTails = [
    "to taste", "as needed", "if needed", "optional", "по вкусу", "по желанию", "etter smak", "etter behov",
    "valgfritt", "al gusto", "a gusto", "opcional", "si es necesario", "nach geschmack", "nach belieben",
    "nach bedarf", "selon goût", "au goût", "à volonté", "facultatif", "si nécessaire", "efter smak",
    "efter behov", "valfritt", "efter smag", "valgfrit"
]
for tail in tasteTails {
    expect(RecipeShopping.tidyNames("Pepper \(tail)"), ["Pepper"], "tail \(tail)")
    expect(RecipeShopping.tidyNames("Pepper \(tail.uppercased())"), ["Pepper"], "tail \(tail) upper case")
}
let noteWords = [
    "sliced", "chopped", "minced", "diced", "peeled", "grated", "crushed", "cubed", "halved", "quartered",
    "drained", "rinsed", "washed", "trimmed", "beaten", "melted", "softened", "shredded", "julienned",
    "divided", "zest", "deseeded", "seeded", "pitted", "cored", "stemmed", "torn", "zested", "juiced",
    "squeezed", "thinly", "finely", "roughly", "coarsely", "cut", "into", "taste", "optional", "needed",
    "such", "like", "for", "to", "about", "plus", "at", "room", "temperature", "serving", "garnish",
    "preferably", "boneless", "skinless", "ripe", "large", "small", "medium", "thick", "thin", "whole",
    "cooked", "uncooked", "по", "для", "без", "очень", "кубиками", "ломтиками", "кольцами", "соломкой",
    "полосками", "дольками", "i", "til", "etter", "uten", "hakket", "skivet", "skiver", "revet", "finrevet",
    "skrelt", "presset", "knust", "smeltet", "delt", "terninger", "strimler", "båter", "smak", "fint",
    "grovt", "tynt", "tynne", "store", "stor", "små", "liten", "moden", "modne", "romtemperert", "servering",
    "pynt", "en", "para", "sin", "al", "gusto", "rodajas", "dados", "tiras", "trozos", "cubos", "finamente",
    "fino", "fina", "grande", "grandes", "pequeño", "pequeña", "pequeños", "pequeñas", "mediano", "mediana",
    "maduro", "madura", "maduros", "maduras", "temperatura", "ambiente", "servir", "decorar",
    "aproximadamente", "opcional", "cocido", "cocida", "in", "für", "ohne", "zum", "zur", "fein", "grob",
    "scheiben", "würfel", "würfeln", "streifen", "stücke", "stücken", "ringe", "ringen", "geschmack",
    "belieben", "groß", "große", "großer", "klein", "kleine", "kleiner", "reif", "reife", "zimmertemperatur",
    "servieren", "garnieren", "etwa", "ca", "gekocht", "gekochte", "pour", "sans", "dés", "tranches",
    "rondelles", "lamelles", "morceaux", "finement", "grossièrement", "goût", "volonté", "facultatif", "mûr",
    "mûre", "mûrs", "mûres", "température", "ambiante", "décorer", "environ", "cuit", "cuite", "till",
    "efter", "utan", "hackad", "hackade", "skivad", "skivade", "skivor", "riven", "rivna", "skalad",
    "skalade", "pressad", "pressade", "krossad", "krossade", "smält", "smälta", "delad", "delade", "tärnad",
    "tärnade", "tärningar", "strimlor", "klyftor", "tunt", "tunna", "stora", "mogen", "mogna",
    "rumstempererad", "rumstempererat", "garnering", "kokt", "kokta", "uden", "groft", "skrællet",
    "skrællede", "tern", "både", "smag", "tyndt", "tynde", "lille", "stuetemperatur", "kogt", "kogte"
]
let noteStems = [
    "нарез", "мелк", "крупн", "тонк", "очищ", "натер", "натёр", "тёрт", "терт", "измельч", "рублен",
    "порублен", "нашинк", "размят", "растоп", "размягч", "охлажд", "комнатн", "вкус", "желани", "спел",
    "отвар", "finhakk", "grovhakk", "valgfri", "picad", "cortad", "rallad", "pelad", "trocead", "escurrid",
    "derretid", "machacad", "lavad", "deshuesad", "gehackt", "geschnitt", "gewürfelt", "gerieb", "geschält",
    "halbiert", "geviertelt", "zerdrück", "geschmolz", "gepresst", "abgetropf", "gewaschen", "entkernt",
    "zerlassen", "hach", "éminc", "coupé", "râpé", "éplu", "pelé", "écras", "égoutt", "fondu", "ciselé",
    "épépin", "dénoyaut", "finhack", "grovhack", "finriv", "valfri", "finthakk", "grofthakk", "skåre"
]
// Also in the lists, but each starts with a stem above, which is what makes it a note.
let coveredByAStem = ["finhakket", "grovhakket", "valfritt", "finthakket", "skåret", "valgfrit", "coupée"]
for word in noteWords + noteStems + coveredByAStem {
    expect(RecipeShopping.tidyNames("Salt, \(word) kale"), ["Salt"], "note word \(word)")
}
expect(RecipeShopping.tidyNames("Salt, curly kale"), ["Salt", "Curly kale"], "without a note word the part is an item")
for water in ["water", "vann", "vannet", "wasser", "agua", "eau", "acqua", "woda", "wody", "wodę", "vatten", "вода", "воды", "воду", "води", "кипяток", "окріп", "vand", "vandet"] {
    expect(RecipeShopping.isPlainWater("Cold \(water)"), true, "water \(water)")
    let waterDish = Recipe(title: "D", summary: "", minutes: 10, servings: 2, difficulty: .easy, ingredients: [RecipeIngredient(amount: "1 l", name: water, fromPantry: false, staple: true)], steps: ["Cook."], source: .server)
    expect(RecipeShopping.candidates([waterDish], listedNames: []).map(\.name), [], "staple water \(water) is left out")
}
expect(RecipeShopping.isPlainWater("Cold milk"), false, "milk is not water")

// The app's languages map to recipe languages; Danish among them (sent to the server only once it
// says acceptsDanish, RecipeViewModel).
for code in ["en", "ru", "es", "de", "fr", "sv", "da"] {
    expect(RecipeLanguage.app(preferredLocalizations: [code]).rawValue, code, "app language \(code)")
}
expect(RecipeLanguage.app(preferredLocalizations: ["no"]), .nb, "Norwegian")
expect(RecipeLanguage.app(preferredLocalizations: ["da-DK"]), .da, "Danish with a region")
expect(RecipeLanguage.da.endonym, "Dansk", "Danish endonym")
expect(RecipeLanguage.da.englishName, "Danish", "Danish in English")
// The whole list, and every language's English name for the phone's model (Android's
// recipeLanguageEnglishName); none falls back to English.
expect(RecipeLanguage.allCases.map(\.rawValue), ["en", "nb", "ru", "de", "es", "fr", "it", "pl", "sv", "uk", "da"], "recipe languages")
expect(RecipeLanguage.allCases.map(\.englishName), ["English", "Norwegian Bokmål", "Russian", "German", "Spanish", "French", "Italian", "Polish", "Swedish", "Ukrainian", "Danish"], "English names")

// The phone's own model follows the chosen recipe language (Android's RecipeStateHolderTest,
// onDeviceRouteFollowsTheModelAndTheLanguage and friends).
expect(OnDeviceRecipeAvailability.of(.ready, writesLanguage: true), .available, "ready in a language it writes")
expect(OnDeviceRecipeAvailability.of(.ready, writesLanguage: false), .unsupportedLanguage, "ready, but not in this language")
expect(OnDeviceRecipeAvailability.of(.preparing, writesLanguage: true), .preparing, "still downloading")
expect(OnDeviceRecipeAvailability.of(.preparing, writesLanguage: false), .unsupportedLanguage, "downloading is not promised for a language it can't write")
expect(OnDeviceRecipeAvailability.of(.none, writesLanguage: true), .unsupported, "no model")
expect(OnDeviceRecipeAvailability.of(.none, writesLanguage: false), .unsupported, "no model says nothing about the language")

// Menu sets (days 1-4, courses a day 1-3): prices only from the server's `menuSets`, offered and
// sent only after `acceptsMenuDays` (Android's MenuSetTest).
let serverSets = #"{"recipe":1,"menu2":4,"menu3":5,"menuSets":{"1":{"1":1,"2":2,"3":3},"2":{"1":2,"2":3,"3":4},"3":{"1":3,"2":4,"3":5},"4":{"1":4,"2":5,"3":6}}}"#
let withSets = try! JSONDecoder().decode(RecipeCosts.self, from: Data(serverSets.utf8))
expect(withSets.menuPrice(days: 1, courses: 1), 1, "1 day, 1 course")
expect(withSets.menuPrice(days: 4, courses: 3), 6, "4 days, 3 courses")
expect(withSets.cost(of: .menu, courses: 2, days: 2), 3, "2 days, 2 courses")
expect(withSets.cost(of: .menu, courses: 3), 5, "3 days by default")
let olderServer = try! JSONDecoder().decode(RecipeCosts.self, from: Data(#"{"recipe":1,"menu2":4,"menu3":6}"#.utf8))
expect(olderServer.menuSets, nil, "an older server sends no menuSets")
expect(olderServer.menuPrice(days: 3, courses: 3), 6, "3 days from menu3")
expect(olderServer.menuPrice(days: 2, courses: 2), nil, "no price for 2 days")
expect(olderServer.menuPrice(days: 3, courses: 1), nil, "no flat price for one course")
// A table cached by the previous version (no menuSets) keeps decoding; the new one round-trips.
let cachedOld = try! JSONDecoder().decode(RecipeCosts.self, from: try! JSONEncoder().encode(RecipeCosts(recipe: 2, menu2: 4, menu3: 5)))
expect(cachedOld, RecipeCosts(recipe: 2, menu2: 4, menu3: 5), "an old cached table")
expect(try! JSONDecoder().decode(RecipeCosts.self, from: try! JSONEncoder().encode(withSets)), withSets, "a cached table with menu sets")
let odd = try! JSONDecoder().decode(RecipeCosts.self, from: Data(#"{"recipe":1,"menu2":4,"menu3":5,"menuSets":{"2":{"2":"x","3":0,"1":2},"9":{"2":3},"x":{}}}"#.utf8))
expect(odd.menuSets, ["2": ["1": 2]], "unreadable menu-set entries are left out")
let broken = try! JSONDecoder().decode(RecipeCosts.self, from: Data(#"{"recipe":1,"menu2":4,"menu3":5,"menuSets":[1,2]}"#.utf8))
expect(broken.menuSets, nil, "an unreadable menuSets is absent")
expect(RecipeCosts.fallback.menuPrice(days: 1, courses: 2), nil, "the fallback is 3-day only")
// The packs text's range (Android's menuSetRange), and prices above 100 not believed.
expect(withSets.menuSetRange, 1...6, "range over menuSets with menu2 / menu3")
expect(olderServer.menuSetRange, nil, "no table, no range: the 3-day wording")
expect(RecipeCosts(recipe: 1, menu2: 4, menu3: 9, menuSets: ["1": ["2": 2]]).menuSetRange, 2...9, "menu2 / menu3 count in the range")
let dear = try! JSONDecoder().decode(RecipeCosts.self, from: Data(#"{"recipe":101,"menu2":4,"menu3":5,"menuSets":{"1":{"1":101,"2":100}}}"#.utf8))
expect(dear.recipe, 1, "a recipe price above 100 takes the fallback")
expect(dear.menuSets, ["1": ["2": 100]], "a menu-set price above 100 is left out")

// Effective choice and what the form offers.
expect(MenuSet.effective(days: 1, courses: 1, takesMenuDays: false, costs: withSets), MenuSet(days: 3, courses: 2), "no capability: 3 days, one course is two")
expect(MenuSet.effective(days: 2, courses: 3, takesMenuDays: false, costs: withSets), MenuSet(days: 3, courses: 3), "no capability keeps three courses")
expect(MenuSet.effective(days: 1, courses: 1, takesMenuDays: true, costs: withSets), MenuSet(days: 1, courses: 1), "1 day x 1 course")
expect(MenuSet.effective(days: 2, courses: 2, takesMenuDays: true, costs: olderServer), MenuSet(days: 3, courses: 2), "unpriced days fall back to 3")
expect(MenuSet.effective(days: 2, courses: 1, takesMenuDays: true, costs: olderServer), MenuSet(days: 3, courses: 2), "unpriced one course falls back to two")
expect(MenuSet.dayOptions(for: MenuSet(days: 3, courses: 2), takesMenuDays: false, costs: withSets), [], "Days hidden without the capability")
expect(MenuSet.courseOptions(for: MenuSet(days: 3, courses: 2), takesMenuDays: false, costs: withSets), [2, 3], "two and three without it")
expect(MenuSet.dayOptions(for: MenuSet(days: 3, courses: 1), takesMenuDays: true, costs: withSets), [1, 2, 3, 4], "every day count priced")
expect(MenuSet.courseOptions(for: MenuSet(days: 1, courses: 2), takesMenuDays: true, costs: withSets), [1, 2, 3], "every course count priced")
let partial = RecipeCosts(recipe: 1, menu2: 4, menu3: 5, menuSets: ["1": ["2": 2], "3": ["1": 3, "2": 4, "3": 5]])
expect(MenuSet.dayOptions(for: MenuSet(days: 3, courses: 3), takesMenuDays: true, costs: partial), [3], "a day count without a price isn't offered")
expect(MenuSet.dayOptions(for: MenuSet(days: 3, courses: 2), takesMenuDays: true, costs: partial), [1, 3], "priced for two courses")
expect(MenuSet.courseOptions(for: MenuSet(days: 1, courses: 2), takesMenuDays: true, costs: partial), [2], "one day priced only for two")

// The request's shape: `days` only when not 3 and only with the capability; one course likewise.
let menuRequest = RecipeRequest(items: [RecipeIngredientInput(name: "Milk", daysRemaining: 1, expiryText: "")], config: RecipeConfig(), allergens: [])
func wire(_ courses: Int, _ days: Int, _ takes: Bool, kind: RecipeKind = .menu) -> GenerateRequest {
    RecipeWire.request(for: menuRequest, kind: kind, courses: courses, days: days, requestID: UUID(), menuDays: takes)!
}
expect(wire(2, 3, true).days, nil, "3 days is left out")
expect(wire(2, 1, true).days, 1, "1 day is sent")
expect(wire(3, 4, true).days, 4, "4 days is sent")
expect(wire(2, 2, false).days, nil, "no days without the capability")
expect(wire(1, 3, true).courses, 1, "one course with the capability")
expect(wire(1, 3, false).courses, 2, "one course is never sent without it")
expect(wire(2, 2, true, kind: .recipe).days, nil, "a recipe has no days")
expect(wire(2, 2, true, kind: .recipe).courses, nil, "a recipe has no courses")
let encoded = String(decoding: try! JSONEncoder().encode(wire(2, 3, true)), as: UTF8.self)
expect(encoded.contains("\"days\""), false, "a 3-day request is the legacy shape")
expect(MenuSet.needsMenuDays(wire(2, 3, true)), false, "legacy request: a refusal keeps the flag")
expect(MenuSet.needsMenuDays(wire(2, 1, true)), true, "days: a refusal clears the flag")
expect(MenuSet.needsMenuDays(wire(1, 3, true)), true, "one course: a refusal clears the flag")
expect(withSets.takenWhenFailed(wire(1, 1, true)), 1, "a request's cost by its days and courses")
expect(withSets.takenWhenFailed(wire(3, 3, true)), 5, "a 3-day request's cost")
// A request stored by the previous version (no days) still decodes, as 3 days.
var storedRequest = try! JSONSerialization.jsonObject(with: try! JSONEncoder().encode(wire(2, 1, true))) as! [String: Any]
storedRequest.removeValue(forKey: "days")
let restored = try! JSONDecoder().decode(GenerateRequest.self, from: try! JSONSerialization.data(withJSONObject: storedRequest))
expect(restored.days, nil, "an old stored request")
expect(olderServer.takenWhenFailed(restored), 4, "priced as 3 days")

// A menu saved before menu sets (three days, no new fields) still loads.
let oldMenu = #"{"days":[{"date":"2026-11-01","uses":[],"courses":[]},{"date":"2026-11-02","uses":[],"courses":[]},{"date":"2026-11-03","uses":[],"courses":[]}]}"#
expect(try! JSONDecoder().decode(RecipeMenu.self, from: Data(oldMenu.utf8)).days.count, 3, "an old saved menu")

// Unread saved recipes: the header's badge.
var unread = Set<String>()
unread = RecipeUnread.afterSave(unread, id: "a", shown: true)
expect(unread, [], "shown on arrival is read")
unread = RecipeUnread.afterSave(unread, id: "b", shown: false)
unread = RecipeUnread.afterSave(unread, id: "c", shown: false)
expect(RecipeUnread.count(unread, savedIDs: ["a", "b", "c"]), 2, "two unread")
expect(RecipeUnread.count(unread, savedIDs: ["a", "b"]), 1, "only ids still saved count")
unread = RecipeUnread.afterOpen(unread, id: "b")
expect(unread, ["c"], "opened is read")
expect(RecipeUnread.pruned(unread, savedIDs: []), [], "deleted ones go")
expect(RecipeUnread.afterDelete(["a", "b", "c"], ids: ["a", "c", "gone"]), ["b"], "several deleted at once leave the unread ones")

// Saved recipes' multi-select (Android: SavedSelectionTest, the same cases).
let savedIDs = ["c", "b", "a"]
expect(SavedSelection.toggled([], id: "a"), ["a"], "a tap selects")
expect(SavedSelection.toggled(["a"], id: "b"), ["a", "b"], "another tap adds")
expect(SavedSelection.toggled(["a", "b"], id: "a"), ["b"], "a tap on a selected row clears it")
expect(SavedSelection.allSelected([], savedIDs: savedIDs), false, "nothing selected")
expect(SavedSelection.allSelected(["a", "b"], savedIDs: savedIDs), false, "some selected")
expect(SavedSelection.allSelected(["a", "b", "c"], savedIDs: savedIDs), true, "all selected")
expect(SavedSelection.allSelected(["a", "b", "c", "gone"], savedIDs: savedIDs), true, "a stale id doesn't count against")
expect(SavedSelection.allSelected([], savedIDs: []), false, "an empty list is never all selected")
expect(SavedSelection.toggledAll(["b"], savedIDs: savedIDs), ["a", "b", "c"], "Select all")
expect(SavedSelection.toggledAll(["a", "b", "c"], savedIDs: savedIDs), [], "Deselect all")
expect(SavedSelection.pruned(["a", "gone"], savedIDs: savedIDs), ["a"], "ids that leave the list leave the selection")
expect(SavedSelection.pruned(["a"], savedIDs: []), [], "an emptied list empties it")
let savedRows = savedIDs.enumerated().map { index, id in
    SavedRecipe(id: id, createdAt: Date(timeIntervalSince1970: Double(10 - index)), content: .recipe(Recipe(title: id, summary: "", minutes: 10, servings: 2, difficulty: .easy, ingredients: [], steps: ["s"], source: .server)))
}
expect(SavedSelection.toDelete(savedRows, selected: ["a", "c", "gone"]).map(\.id), ["c", "a"], "Delete removes the selected rows still listed, in list order")
expect(SavedSelection.toDelete(savedRows, selected: []).map(\.id), [], "nothing selected, nothing removed")

// A recipe's meal (Android: SavedListTest, the same cases).
expect(RecipeMeal.parsed("dinner"), .dinner, "meal: a known value")
expect(RecipeMeal.parsed(" Lunch "), .lunch, "meal: trimmed, any case")
expect(RecipeMeal.parsed("any"), nil, "meal: any is none")
expect(RecipeMeal.parsed("brunch"), nil, "meal: unknown is none")
expect(RecipeMeal.parsed(nil), nil, "meal: absent is none")
expect(RecipeMeal.resolved(label: "snack", configured: [.dinner]), .dinner, "meal: one configured wins")
expect(RecipeMeal.resolved(label: nil, configured: [.dinner]), .dinner, "meal: one configured, no label")
expect(RecipeMeal.resolved(label: "dinner", configured: [.lunch, .dinner]), .dinner, "meal: a label among several configured")
expect(RecipeMeal.resolved(label: "snack", configured: [.dinner, .lunch]), .lunch, "meal: not among them, the first in the form's order")
expect(RecipeMeal.resolved(label: "nonsense", configured: [.dessert, .breakfast]), .breakfast, "meal: invalid, the first configured")
expect(RecipeMeal.resolved(label: "dessert", configured: []), .dessert, "meal: Any takes the label")
expect(RecipeMeal.resolved(label: "any", configured: [.any]), nil, "meal: Any and no valid label, none")
let mealJSON = #"{"title":"T","meal":"breakfast"}"#
expect(try! JSONDecoder().decode(Recipe.self, from: Data(mealJSON.utf8)).meal, .breakfast, "meal: read from a reply")
expect(try! JSONDecoder().decode(Recipe.self, from: Data(#"{"title":"T","meal":"elevenses"}"#.utf8)).meal, nil, "meal: an unknown value reads as none")
expect(try! JSONDecoder().decode(Recipe.self, from: Data(#"{"title":"T","meal":3}"#.utf8)).meal, nil, "meal: a wrong type reads as none")
expect(try! JSONDecoder().decode(Recipe.self, from: Data(#"{"title":"T"}"#.utf8)).meal, nil, "meal: a row saved before it")
var mealRecipe = Recipe(title: "T", summary: "", minutes: 1, servings: 1, difficulty: .easy, ingredients: [], steps: [], source: .device)
mealRecipe.meal = .snack
expect(try! JSONDecoder().decode(Recipe.self, from: JSONEncoder().encode(mealRecipe)).meal, .snack, "meal: kept in the saved payload")

// Saved recipes' tabs and order (Android: SavedListTest, the same cases).
func sRecipe(_ id: String, _ age: Double, _ meal: RecipeMealType?, favourite: Bool = false) -> SavedRecipe {
    var recipe = Recipe(title: id, summary: "", minutes: 10, servings: 2, difficulty: .easy, ingredients: [], steps: ["s"], source: .server)
    recipe.meal = meal
    return SavedRecipe(id: id, createdAt: Date(timeIntervalSince1970: 1000 - age), content: .recipe(recipe), isFavorite: favourite)
}
func sMenu(_ id: String, _ age: Double, favourite: Bool = false) -> SavedRecipe {
    SavedRecipe(id: id, createdAt: Date(timeIntervalSince1970: 1000 - age), content: .menu(RecipeMenu(days: [])), isFavorite: favourite)
}
expect(SavedList.tabs([]), [], "tabs: nothing saved, no row")
expect(SavedList.tabs([sRecipe("old", 1, nil), sRecipe("old2", 2, nil)]), [], "tabs: only old recipes, only All, no row")
expect(SavedList.tabs([sRecipe("d", 1, .dinner), sRecipe("b", 2, .breakfast), sRecipe("o", 3, nil)]), [.all, .meal(.breakfast), .meal(.dinner)], "tabs: meals in the form's order")
expect(SavedList.tabs([sRecipe("s", 1, .snack), sMenu("m", 2)]), [.all, .meal(.snack), .menus], "tabs: Menus last")
expect(SavedList.tabs([sMenu("m", 1)]), [.all, .menus], "tabs: menus alone")
expect(SavedList.tabs([sRecipe("l", 1, .lunch), sRecipe("l2", 2, .lunch)]), [.all, .meal(.lunch)], "tabs: one tab per meal")
expect(SavedList.shown(.meal(.dinner), tabs: [.all, .meal(.dinner)]), .meal(.dinner), "tab: still shown")
expect(SavedList.shown(.meal(.dinner), tabs: [.all, .menus]), .all, "tab: gone, back to All")
expect(SavedList.shown(.menus, tabs: []), .all, "tab: no row, All")
let sMixed = [sRecipe("d", 1, .dinner), sRecipe("o", 2, nil), sMenu("m", 3), sRecipe("b", 4, .breakfast), sRecipe("d2", 5, .dinner)]
expect(SavedList.rows(sMixed, tab: .all).map(\.id), ["d", "o", "m", "b", "d2"], "rows: All has everything")
expect(SavedList.rows(sMixed, tab: .meal(.dinner)).map(\.id), ["d", "d2"], "rows: a meal's recipes")
expect(SavedList.rows(sMixed, tab: .menus).map(\.id), ["m"], "rows: Menus has only menus")
expect(SavedList.rows(sMixed, tab: .meal(.snack)).map(\.id), [], "rows: a meal with none")
let sOrderIn = [sRecipe("a", 1, nil), sRecipe("fav", 2, nil, favourite: true), sRecipe("new", 3, nil), sMenu("favMenu", 4, favourite: true), sRecipe("newFav", 5, nil, favourite: true), sRecipe("z", 6, nil)]
expect(SavedList.ordered(sOrderIn, unread: ["new", "newFav", "gone"]).map(\.id), ["new", "newFav", "fav", "favMenu", "a", "z"], "order: new, then favourites, then the rest, newest first in each")
expect(SavedList.ordered(sOrderIn.reversed(), unread: []).map(\.id), ["fav", "favMenu", "newFav", "a", "new", "z"], "order: by date, whatever order they come in")
expect(SavedList.rows(SavedList.ordered(sMixed + [sRecipe("dFav", 9, .dinner, favourite: true)], unread: ["d2"]), tab: .meal(.dinner)).map(\.id), ["d2", "dFav", "d"], "order: the same inside a tab")

// The Buy sheet's saving badge, from the store's prices only (Android: the same cases).
func offers(_ currency: String?, _ list: [(Int, String?)]) -> [PackOffer] {
    list.map { PackOffer(recipes: $0.0, price: $0.1.flatMap { Decimal(string: $0) }, currencyCode: currency) }
}
expect(PackSavings.percents(offers("GBP", [(10, "2.99"), (50, "10.99"), (100, "18.99")])), [nil, 26, 36], "10 for 2.99")
expect(PackSavings.percents(offers("GBP", [(10, "3.99"), (50, "10.99"), (100, "18.99")])), [nil, 44, 52], "10 for 3.99: 44, not 45")
expect(PackSavings.percents(offers("GBP", [(10, "1.99"), (50, "10.99"), (100, "18.99")])), [nil, nil, nil], "dearer, then only 4 %")
expect(PackSavings.percents(offers("NOK", [(10, "35"), (50, "129"), (100, "219")])), [nil, 26, 37], "NOK 35 / 129 / 219")
expect(PackSavings.percents(offers("GBP", [(10, "4.00"), (50, "14.80")])), [nil, 26], "exactly 26 % stays 26")
expect(PackSavings.percents(offers("GBP", [(10, "1.00"), (50, "3.55")])), [nil, 29], "exactly 29 % stays 29")
expect(PackSavings.percents(offers("GBP", [(10, "1.00"), (50, "4.75")])), [nil, 5], "exactly 5 % shows")
expect(PackSavings.percents(offers("GBP", [(10, "1.00"), (50, "4.76")])), [nil, nil], "4.8 % doesn't")
expect(PackSavings.percents(offers("GBP", [(10, "2.99")])), [nil], "one pack")
expect(PackSavings.percents([]), [], "no packs")
expect(PackSavings.percents(offers("GBP", [(100, "18.99"), (10, "2.99"), (50, "10.99")])), [36, nil, 26], "in the order given")
let mixed = [PackOffer(recipes: 10, price: Decimal(string: "2.99"), currencyCode: "GBP"),
             PackOffer(recipes: 50, price: Decimal(string: "10.99"), currencyCode: "EUR"),
             PackOffer(recipes: 100, price: Decimal(string: "18.99"), currencyCode: "EUR")]
expect(PackSavings.percents(mixed), [nil, nil, nil], "mixed currencies")
expect(PackSavings.percents(offers(nil, [(10, "2.99"), (50, "10.99")])), [nil, nil], "no currency")
expect(PackSavings.percents(offers("GBP", [(10, nil), (50, "10.99"), (100, "18.99")])), [nil, nil, 13], "no price: the next pack is the base")
expect(PackSavings.percents(offers("GBP", [(10, "0"), (50, "10.99"), (100, "18.99")])), [nil, nil, 13], "a free pack isn't the base")
expect(PackSavings.percents(offers("GBP", [(10, "2.99"), (50, "0"), (100, "18.99")])), [nil, nil, 36], "a free larger pack gets none")
expect(PackSavings.badgeText(26), "\u{2212}26%", "minus sign, no space")

// The menu form's "few items" hint (Android's MenuItemsHintTest): fewer usable items than half
// the dishes, rounded up, with something ticked; items "Send all products" would send count.
expect(MenuSet(days: 1, courses: 1).itemsHint(ticked: 1, optional: 0), nil, "1 x 1 never")
expect(MenuSet(days: 1, courses: 3).itemsHint(ticked: 1, optional: 0), MenuItemsHint(items: 1, dishes: 3), "1 x 3 with 1")
expect(MenuSet(days: 1, courses: 3).itemsHint(ticked: 2, optional: 0), nil, "1 x 3 with 2")
expect(MenuSet(days: 3, courses: 2).itemsHint(ticked: 2, optional: 0), MenuItemsHint(items: 2, dishes: 6), "3 x 2 with 2")
expect(MenuSet(days: 3, courses: 2).itemsHint(ticked: 3, optional: 0), nil, "3 x 2 with 3")
expect(MenuSet(days: 4, courses: 3).itemsHint(ticked: 5, optional: 0), MenuItemsHint(items: 5, dishes: 12), "4 x 3 with 5")
expect(MenuSet(days: 4, courses: 3).itemsHint(ticked: 6, optional: 0), nil, "4 x 3 with 6")
expect(MenuSet(days: 4, courses: 3).itemsHint(ticked: 2, optional: 10), nil, "4 x 3 with 2 ticked and 10 sent with them")
expect(MenuSet(days: 4, courses: 3).itemsHint(ticked: 2, optional: 3), MenuItemsHint(items: 5, dishes: 12), "4 x 3 with 2 ticked and 3 sent")
expect(MenuSet(days: 4, courses: 3).itemsHint(ticked: 0, optional: 10), nil, "nothing ticked has its own hint")
// The menu set actually asked for: 4 x 3 chosen from a server without menu sets is 3 x 3.
expect(MenuSet.effective(days: 4, courses: 3, takesMenuDays: false, costs: withSets).itemsHint(ticked: 4, optional: 0), MenuItemsHint(items: 4, dishes: 9), "the fallback pair's dishes")

// Taste profile: the server's quiz definition, decoded leniently, and the rules on it (Android:
// TasteProfileTest, the same cases).
func quiz(_ json: String) -> TasteQuiz? { TasteQuiz.decoded(from: Data(json.utf8)) }
func opts(_ ids: [String]) -> String { ids.map { #"{"id":"\#($0)","label":"\#($0.capitalized)"}"# }.joined(separator: ",") }
func multi(_ id: String, _ ids: [String], max: Int, tone: String = "like", extra: String = "") -> String {
    #"{"id":"\#(id)","kind":"multi","tone":"\#(tone)","icon":"globe","question":"\#(id)?","max":\#(max),"groups":[{"title":null,"options":[\#(opts(ids))]}]\#(extra)}"#
}
let heatStep = #"{"id":"heat","kind":"single","tone":"like","icon":"flame","question":"Hot?","max":1,"groups":[{"options":[{"id":"mild","label":"Mild","sub":"Little","level":1},{"id":"medium","label":"Medium","level":2},{"id":"hot","label":"Hot","level":9}]}]}"#
func definition(_ steps: [String], conflicts: String = #"[["favourites:mushrooms","avoid:mushrooms"],["flavours:garlic","avoid:garlic"]]"#, version: String = "v1") -> String {
    #"{"version":"\#(version)","language":"en","steps":[\#(steps.joined(separator: ","))],"conflicts":\#(conflicts),"summary":["cuisines","flavours","favourites","methods"]}"#
}
let baseSteps = [
    multi("cuisines", ["italian", "french", "spanish", "greek", "nordic", "thai", "korean"], max: 6),
    heatStep,
    multi("flavours", ["garlic", "citrus", "umami"], max: 6),
    multi("favourites", ["tomatoes", "mushrooms", "eggs", "berries"], max: 3),
    multi("avoid", ["onion", "garlic", "mushrooms", "olives"], max: 8, tone: "avoid"),
    multi("methods", ["oven", "pan"], max: 5),
]
let q = quiz(definition(baseSteps))!
expect(q.steps.map(\.id), ["cuisines", "heat", "flavours", "favourites", "avoid", "methods"], "steps in order")
expect(q.step("heat")?.option("hot")?.level, 3, "a level past 3 is 3")
expect(q.step("heat")?.option("mild")?.sub, "Little", "a card's second line")
expect(q.step("avoid")?.tone, .avoid, "tone")
expect(q.conflicts.count, 2, "conflicts read")

// Odd definitions: an unknown kind, an unknown field, an unknown icon, no options, a seventh step.
let oddQuiz = quiz(definition(baseSteps + [
    #"{"id":"mood","kind":"slider","question":"?","max":1,"groups":[{"options":[{"id":"a","label":"A"}]}]}"#,
    #"{"id":"empty","kind":"multi","question":"?","max":2,"groups":[{"title":"x","options":[]}]}"#,
    #"{"id":"moods","kind":"multi","tone":"curious","question":"?","max":1,"groups":[{"options":[{"id":"a","label":"A"}]}]}"#,
    #"{"id":"meals","kind":"multi","icon":"no-such-icon","question":"Which meals?","max":3,"colour":"red","groups":[{"title":null,"options":[{"id":"breakfast","label":"Breakfast","shiny":true},{"label":"no id"},{"id":"snacks","label":"Snacks"}]}]}"#,
    #"{"id":"cuisines","kind":"multi","question":"repeat","max":1,"groups":[{"options":[{"id":"z","label":"Z"}]}]}"#,
    "42",
], conflicts: #"[["favourites:eggs"],["nonsense","avoid:onion"],["methods:oven","methods:pan"]]"#))!
expect(oddQuiz.steps.map(\.id), ["cuisines", "heat", "flavours", "favourites", "avoid", "methods", "meals"], "unknown kind or tone, no options, a repeat and junk skipped; a seventh kept")
expect(oddQuiz.step("meals")?.options.map(\.id), ["breakfast", "snacks"], "an option without an id is skipped")
expect(oddQuiz.step("meals")?.tone, .like, "no tone reads as like")
expect(oddQuiz.step("moods") == nil, true, "an unknown tone skips the step")
expect(oddQuiz.step("meals")?.icon, "no-such-icon", "an unknown icon is kept (the view falls back)")
expect(oddQuiz.conflicts.count, 1, "malformed conflicts skipped")
expect(oddQuiz.step("cuisines")?.question, "cuisines?", "the first of a repeated id")
expect(quiz(#"{"version":"x","steps":[]}"#) == nil, true, "no usable step: couldn't load")
expect(quiz(#"{"version":"x","steps":[\#(#"{"id":"m","kind":"slider","question":"?","max":1,"groups":[]}"#)]}"#) == nil, true, "only unknown steps: couldn't load")
expect(quiz("not json") == nil, true, "undecodable: couldn't load")
expect(TasteQuiz.afterFetch(nil, cached: q), q, "undecodable with a good cache: the cache")
expect(TasteQuiz.afterFetch(nil, cached: nil), nil, "undecodable without a cache: the error")
expect(TasteQuiz.afterFetch(oddQuiz, cached: q), oddQuiz, "a good fetch wins")
let roundTrip = try! JSONDecoder().decode(TasteQuiz.self, from: try! JSONEncoder().encode(oddQuiz))
expect(roundTrip, oddQuiz, "a cached definition reads back the same")

// Toggling, caps and conflicts.
let cuisines = q.step("cuisines")!, heat = q.step("heat")!, flavours = q.step("flavours")!
let favourites = q.step("favourites")!, avoid = q.step("avoid")!
var t = TasteProfile()
t = t.toggled(cuisines, "nordic", in: q).toggled(cuisines, "italian", in: q)
expect(t.selected("cuisines"), ["italian", "nordic"], "display order")
expect(t.toggled(cuisines, "nordic", in: q).selected("cuisines"), ["italian"], "a chosen one goes")
expect(t.toggled(cuisines, "vulcan", in: q), t, "an unknown option changes nothing")
var full = TasteProfile()
for id in ["italian", "french", "spanish", "greek", "nordic", "thai"] { full = full.toggled(cuisines, id, in: q) }
expect(full.selected("cuisines").count, 6, "up to max")
expect(full.toggled(cuisines, "korean", in: q), full, "past max changes nothing")
expect(full.canToggle(cuisines, "korean"), false, "dimmed at max")
expect(full.canToggle(cuisines, "thai"), true, "a chosen one still comes off")
expect(TasteProfile().toggled(heat, "mild", in: q).toggled(heat, "hot", in: q).selected("heat"), ["hot"], "single replaces")
expect(TasteProfile(answers: ["heat": ["hot"]]).toggled(heat, "hot", in: q).selected("heat"), [], "tapping the chosen card clears it")
let likes = TasteProfile().toggled(favourites, "mushrooms", in: q).toggled(favourites, "eggs", in: q)
expect(likes.conflictChosen(avoid, "mushrooms", in: q), TasteQuiz.Choice(step: "favourites", option: "mushrooms"), "marked on the skip step")
let skips = likes.toggled(avoid, "mushrooms", in: q)
expect(skips.selected("favourites"), ["eggs"], "moved off what you love")
expect(skips.toggled(favourites, "mushrooms", in: q).selected("avoid"), [], "and back")
expect(TasteProfile().toggled(flavours, "garlic", in: q).toggled(avoid, "garlic", in: q).selected("flavours"), [], "garlic flavour against garlic to skip")
expect(skips.conflictChosen(favourites, "eggs", in: q), nil, "no mark without a conflict")

// Shown and sent: the stored answers filtered through the definition, never rewritten.
let oldAnswers = TasteProfile(answers: [
    "cuisines": ["thai", "italian", "thai", "french", "spanish", "greek", "nordic", "korean", "vulcan"],
    "heat": ["medium"], "favourites": ["mushrooms", "eggs"], "avoid": ["mushrooms"], "gone": ["x"],
], version: "v0")
let seenBefore: Set<String> = ["cuisines", "heat", "flavours", "favourites", "avoid", "methods"]
let shown = oldAnswers.filtered(by: q)
expect(shown.selected("cuisines"), ["italian", "french", "spanish", "greek", "nordic", "thai"], "known, unique, display order, cut to max")
expect(shown.selected("favourites"), ["eggs"], "a conflict goes to the avoid side")
expect(shown.selected("gone"), [], "a step the definition doesn't have is left out")
expect(shown.version, "v0", "filtering doesn't restamp")
// Option removed, step removed, option hidden then back, cap lowered, kind changed, conflict added.
let v2 = quiz(definition([
    multi("cuisines", ["italian", "french", "nordic"], max: 2),
    #"{"id":"heat","kind":"multi","question":"Hot?","max":3,"groups":[{"options":[{"id":"mild","label":"Mild"},{"id":"medium","label":"Medium"}]}]}"#,
    multi("favourites", ["mushrooms", "eggs"], max: 3),
    multi("avoid", ["mushrooms"], max: 8, tone: "avoid"),
], conflicts: #"[["favourites:eggs","heat:medium"]]"#, version: "v2"))!
let underV2 = oldAnswers.filtered(by: v2)
expect(underV2.selected("cuisines"), ["italian", "french"], "options removed, cap lowered: cut in display order")
expect(underV2.selected("flavours"), [], "step removed")
expect(underV2.selected("favourites"), ["mushrooms", "eggs"], "a conflict added between two stored answers: neither avoids, so the second listed goes")
expect(underV2.selected("heat"), [], "the second listed")
expect(oldAnswers.filtered(by: q).selected("cuisines").contains("thai"), true, "hidden in v2, back in v1: chosen again")
expect(oldAnswers.answers["cuisines"]?.contains("korean"), true, "the stored answers are untouched")
let toSingle = quiz(definition([#"{"id":"cuisines","kind":"single","question":"?","max":6,"groups":[{"options":[{"id":"italian","label":"I"},{"id":"french","label":"F"}]}]}"#]))!
expect(oldAnswers.filtered(by: toSingle).selected("cuisines"), ["italian"], "kind changed to single: the first in display order")
let allGone = quiz(definition([multi("methods", ["oven"], max: 1)]))!
expect(oldAnswers.filtered(by: allGone).isEmpty, true, "every oldAnswers answer gone")
expect(oldAnswers.summary(allGone), nil, "then the row reads as without a profile")
expect(TasteProfile.toSend(oldAnswers, quiz: allGone, serverTakesTaste: true), nil, "and nothing is sent")
// Saving stores the filtered answers as edited, the new version, every step seen.
let resaved = oldAnswers.saved(from: v2)
expect(resaved.answers, underV2.answers, "Save stores what was shown")
expect(resaved.version, "v2", "Save stamps the version")
expect(TasteProfile.seenAfter(seenBefore, visited: ["meals"]), seenBefore.union(["meals"]), "seen after: what was seen plus what was visited")

// Review fixes (Android and the server do the same).
// 1. Conflicts are settled before the like steps are cut to their max.
let capThree = quiz(definition([
    multi("favourites", ["mushrooms", "tomatoes", "eggs", "berries"], max: 3),
    multi("avoid", ["mushrooms", "olives"], max: 8, tone: "avoid"),
]))!
let beforeCut = TasteProfile(answers: ["favourites": ["mushrooms", "tomatoes", "eggs", "berries"], "avoid": ["mushrooms"]])
expect(beforeCut.filtered(by: capThree).selected("favourites"), ["tomatoes", "eggs", "berries"], "the conflict goes first, then the cut")
let avoidCap = quiz(definition([
    multi("favourites", ["mushrooms", "eggs"], max: 3),
    multi("avoid", ["olives", "mushrooms"], max: 1, tone: "avoid"),
]))!
expect(TasteProfile(answers: ["favourites": ["mushrooms"], "avoid": ["olives", "mushrooms"]]).filtered(by: avoidCap).selected("favourites"), ["mushrooms"],
       "the avoid step is cut first, so a skip it no longer has doesn't take a favourite")
// 2. Save marks only the visited steps: with two new steps, Save on the first leaves one note.
let twoNew = quiz(definition(baseSteps + [multi("meals", ["breakfast"], max: 1), multi("drinks", ["tea"], max: 1)], version: "v4"))!
let seenEarly = TasteProfile.seenAfter(seenBefore, visited: ["meals"])
expect(TasteProfile.newSteps(seen: seenEarly, quiz: twoNew).map(\.id), ["drinks"], "Save on the first of two new steps: the other keeps its note")
// 3. The single step's label is never the named step's.
let singleFirst = quiz(#"{"version":"s","language":"en","steps":[\#(heatStep),\#(multi("cuisines", ["italian"], max: 2))],"summary":["heat","cuisines"]}"#)!
expect(settled(TasteProfile(answers: ["heat": ["hot"], "cuisines": ["italian"]]), singleFirst),
       TasteProfile.Summary(named: ["Hot"], single: nil, more: 1), "a single step named first isn't shown twice")
// 4. Without a definition the answers go within the wire's shape; a max never exceeds the options.
var wide: [String: [String]] = [:]
for i in 0..<20 { wide["step\(i)"] = ["a"] }
wide["step0"] = (0..<40).map { "o\($0)" } + ["o1", "", String(repeating: "x", count: 41)]
wide[String(repeating: "k", count: 41)] = ["a"]
let shaped = TasteProfile.toSend(TasteProfile(answers: wide), quiz: nil, serverTakesTaste: true)!
expect(shaped.count, 16, "at most 16 steps")
expect(shaped["step0"]?.count, 32, "at most 32 ids, repeats, blanks and long ids left out")
expect(shaped.keys.contains { $0.count > 40 }, false, "no key over 40 characters")
expect(quiz(definition([multi("few", ["a", "b"], max: 9)]))!.step("few")?.max, 2, "max clamped to the option count")
// 5. Undo of a move takes back only that move.
let moveQuiz = q
var draft = TasteProfile(answers: ["avoid": ["mushrooms"]])
let mushroomsHere = TasteQuiz.Choice(step: "favourites", option: "mushrooms")
let movedOff = draft.conflictChosen(favourites, "mushrooms", in: moveQuiz)!
draft = draft.toggled(favourites, "mushrooms", in: moveQuiz)
draft = draft.toggled(favourites, "eggs", in: moveQuiz).toggled(cuisines, "thai", in: moveQuiz)
draft = draft.undoneMove(quiz: moveQuiz, step: mushroomsHere.step, option: mushroomsHere.option, movedFrom: movedOff)
expect(draft.selected("favourites"), ["eggs"], "Undo takes off only the moved choice")
expect(draft.selected("avoid"), ["mushrooms"], "and puts it back where it was")
expect(draft.selected("cuisines"), ["thai"], "later choices stay")

// New questions.
let v3 = quiz(definition(baseSteps + [multi("meals", ["breakfast", "snacks"], max: 3)], version: "v3"))!
expect(TasteProfile.newSteps(seen: seenBefore, quiz: v3).map(\.id), ["meals"], "a step added since saving")
expect(TasteProfile.firstStep(seen: seenBefore, quiz: v3), 6, "the quiz opens at the first new step")
expect(TasteProfile.firstStep(seen: seenBefore, quiz: q), 0, "nothing new: the first step")
expect(TasteProfile.newSteps(seen: [], quiz: v3).count, 7, "never opened: every question is new")
expect(TasteProfile.isNewStep(v3.steps[0], seen: []), false, "but no \"New question\" tag on a first visit")
expect(TasteProfile.isNewStep(v3.steps[6], seen: seenBefore), true, "the tag on a step added since")

// The dot on Recipe settings (section 5).
let seenAll = Set(q.steps.map(\.id))
expect(TasteProfile.hasNewQuestions(entry: .quiz, seen: [], quiz: q), true, "recipes in a pack, never opened: the dot")
expect(TasteProfile.hasNewQuestions(entry: .promo, seen: [], quiz: q), false, "the promo case: never")
expect(TasteProfile.hasNewQuestions(entry: .hidden, seen: [], quiz: q), false, "no row: never")
expect(TasteProfile.hasNewQuestions(entry: .quiz, seen: [], quiz: nil), false, "no definition yet: no dot until it is fetched")
let openedAndLeft = TasteProfile.seenAfter([], visited: ["cuisines", "heat"])
expect(TasteProfile.hasNewQuestions(entry: .quiz, seen: openedAndLeft, quiz: q), true, "opened and left after two steps: the rest still new")
expect(TasteProfile.firstStep(seen: openedAndLeft, quiz: q), 2, "and the quiz reopens at the first not reached")
expect(TasteProfile.hasNewQuestions(entry: .quiz, seen: seenAll, quiz: q), false, "every step shown, saved or not: no dot")
expect(TasteProfile.hasNewQuestions(entry: .quiz, seen: seenAll, quiz: v3), true, "a step added after saving: the dot")
// Clearing the profile leaves the seen steps alone: they are stored apart and the profile carries none.
expect(String(decoding: try! JSONEncoder().encode(TasteProfile(answers: ["heat": ["hot"]])), as: UTF8.self).contains("seen"), false, "the profile stores no seen steps")
expect(TasteProfile.hasNewQuestions(entry: .quiz, seen: seenAll, quiz: q), false, "clearing doesn't bring the dot back")

// The quiet background fetch on a balance reply's tasteQuizVersion.
func prefetch(_ server: String?, cached: String?, entry: TasteProfile.Entry = .quiz, account: Bool = true, fetched: Bool = false) -> Bool {
    TasteProfile.shouldPrefetch(serverVersion: server, cachedVersion: cached, entry: entry, hasAccount: account, alreadyFetched: fetched)
}
expect(prefetch("v2", cached: "v1"), true, "a newer version: fetched")
expect(prefetch("v2", cached: nil), true, "nothing cached: fetched")
expect(prefetch("v1", cached: "v1"), false, "the cached one: not fetched")
expect(prefetch(nil, cached: "v1"), false, "an old server names none: unknown, not changed")
expect(prefetch("v2", cached: "v1", entry: .promo), false, "the promo case: never")
expect(prefetch("v2", cached: "v1", entry: .hidden), false, "no row: never")
expect(prefetch("v2", cached: "v1", account: false), false, "no server account: never (none is created)")
expect(prefetch("v2", cached: "v1", fetched: true), false, "once per version and language")
expect(try! JSONDecoder().decode(BalanceResponse.self, from: Data(#"{"balance":1,"tasteQuizVersion":"abc"}"#.utf8)).tasteQuizVersion?.value, "abc", "tasteQuizVersion read")
expect(try! JSONDecoder().decode(BalanceResponse.self, from: Data(#"{"balance":1,"tasteQuizVersion":7}"#.utf8)).tasteQuizVersion?.value, nil, "not a string: none, the reply still reads")
expect(TasteProfile.newSteps(seen: TasteProfile.seenAfter(seenBefore, visited: ["meals"]), quiz: v3).map(\.id), [], "leaving after seeing it clears the note")

/// The summary of `profile` with every step of `quiz` been through (no new-question note).
func settled(_ profile: TasteProfile, _ quiz: TasteQuiz) -> TasteProfile.Summary? {
    profile.summary(quiz)
}

// The summary: two labels from the first answered summary step, the first single step's label, N more.
let summed = TasteProfile(answers: ["cuisines": ["nordic", "italian"], "heat": ["medium"], "flavours": ["garlic", "citrus"],
                                    "favourites": ["eggs"], "avoid": ["olives"], "methods": ["oven"]])
expect(settled(summed, q), TasteProfile.Summary(named: ["Italian", "Nordic"], single: "Medium", more: 5), "Italian, Nordic · Medium · 5 more")
expect(settled(TasteProfile(answers: ["heat": ["mild"]]), q), TasteProfile.Summary(named: [], single: "Mild", more: 0), "heat alone")
expect(settled(TasteProfile(answers: ["flavours": ["umami", "garlic", "citrus"]]), q),
       TasteProfile.Summary(named: ["Garlic", "Citrus"], single: nil, more: 1), "no cuisines: the flavours are named")
expect(settled(TasteProfile(answers: ["avoid": ["olives", "onion"]]), q), TasteProfile.Summary(named: [], single: nil, more: 2), "the skip list counts, never named")

// The gate.
expect(TasteProfile.entry(paidRouteAvailable: false, serverTakesTaste: true, purchasesBlocked: false, balance: 40, hasSavedProfile: true), .hidden, "no paid route: no row")
expect(TasteProfile.entry(paidRouteAvailable: true, serverTakesTaste: false, purchasesBlocked: false, balance: 40, hasSavedProfile: true), .hidden, "no acceptsTaste: no row")
expect(TasteProfile.entry(paidRouteAvailable: true, serverTakesTaste: true, purchasesBlocked: false, balance: 3, hasSavedProfile: false), .quiz, "recipes in a pack: the quiz")
expect(TasteProfile.entry(paidRouteAvailable: true, serverTakesTaste: true, purchasesBlocked: false, balance: 0, hasSavedProfile: true), .quiz, "a saved profile: the quiz")
expect(TasteProfile.entry(paidRouteAvailable: true, serverTakesTaste: true, purchasesBlocked: false, balance: nil, hasSavedProfile: false), .promo, "never bought: the promo")
expect(TasteProfile.entry(paidRouteAvailable: true, serverTakesTaste: true, purchasesBlocked: true, balance: 0, hasSavedProfile: false), .hidden, "buying blocked, nothing to use: no row")
expect(TasteProfile.entry(paidRouteAvailable: true, serverTakesTaste: true, purchasesBlocked: true, balance: 5, hasSavedProfile: false), .quiz, "buying blocked with recipes: the quiz")

// The request: only answers, only with the capability, never anywhere else.
expect(TasteProfile.toSend(summed, quiz: q, serverTakesTaste: false), nil, "not without acceptsTaste")
expect(TasteProfile.toSend(TasteProfile(), quiz: q, serverTakesTaste: true), nil, "not when empty")
expect(TasteProfile.toSend(oldAnswers, quiz: q, serverTakesTaste: true)?["favourites"], ["eggs"], "filtered when sent")
expect(TasteProfile.toSend(oldAnswers, quiz: nil, serverTakesTaste: true)?["gone"], ["x"], "without a definition: as oldAnswers, for the server to clean")
func tasteWire(_ answers: [String: [String]]?, kind: RecipeKind = .recipe) -> GenerateRequest {
    RecipeWire.request(for: menuRequest, kind: kind, courses: 2, requestID: UUID(), taste: answers)!
}
func json(_ request: GenerateRequest) -> [String: Any] {
    try! JSONSerialization.jsonObject(with: try! JSONEncoder().encode(request)) as! [String: Any]
}
expect(json(tasteWire(nil))["taste"] == nil, true, "left out without answers")
let sentTaste = json(tasteWire(["cuisines": ["italian"], "heat": ["hot"]]))["taste"] as? [String: [String]]
expect(sentTaste ?? [:], ["cuisines": ["italian"], "heat": ["hot"]], "a map of step to option ids, a single step as a list of one")
expect(tasteWire(["heat": ["hot"]], kind: .menu).taste, ["heat": ["hot"]], "a menu carries it too")
expect(tasteWire(["heat": ["hot"]]).hasSameInputs(as: tasteWire(["heat": ["mild"]])), false, "the answers are an input")
var storedWithoutTaste = json(tasteWire(nil))
storedWithoutTaste.removeValue(forKey: "taste")
expect(try! JSONDecoder().decode(GenerateRequest.self, from: try! JSONSerialization.data(withJSONObject: storedWithoutTaste)).taste == nil, true,
       "a request oldAnswers before taste profiles")
expect(TasteProfile.clearsFlag(after: .invalidRequest, request: tasteWire(["heat": ["hot"]])), true, "invalid with taste: cleared")
expect(TasteProfile.clearsFlag(after: .invalidRequest, request: tasteWire(nil)), false, "invalid without taste: kept")
expect(TasteProfile.clearsFlag(after: .refusedName(field: "ingredients[0].name"), request: tasteWire(["heat": ["hot"]])), false, "a refused name: kept")

// The flag comes from every reply that carries a balance.
expect(try! JSONDecoder().decode(BalanceResponse.self, from: Data(#"{"balance":3,"acceptsTaste":true}"#.utf8)).acceptsTaste?.value, true, "acceptsTaste read")
expect(try! JSONDecoder().decode(GenerateResponse.self, from: Data(#"{"status":"DONE","balance":3,"charged":true,"acceptsTaste":true}"#.utf8)).acceptsTaste?.value, true, "on generateRecipe")
expect(try! JSONDecoder().decode(VerifyPurchaseResponse.self, from: Data(#"{"status":"GRANTED","balance":3,"acceptsTaste":true}"#.utf8)).acceptsTaste?.value, true, "on verifyPurchase")
expect(try! JSONDecoder().decode(MergeBalanceResponse.self, from: Data(#"{"balance":3,"moved":1,"acceptsTaste":true}"#.utf8)).acceptsTaste?.value, true, "on mergeBalance")
expect(try! JSONDecoder().decode(BalanceResponse.self, from: Data(#"{"balance":3,"acceptsTaste":"yes"}"#.utf8)).acceptsTaste?.value ?? false, false, "not a bool: no")

// Stored: field by field, anything unreadable as no answer.
let storedTaste = try! JSONDecoder().decode(TasteProfile.self, from: Data(#"{"answers":{"cuisines":["korean",7],"heat":"hot","x":3},"seenSteps":["cuisines"],"future":1}"#.utf8))
expect(storedTaste.answers, ["cuisines": ["korean"], "heat": ["hot"]], "a stored profile reads leniently")
expect(try! JSONDecoder().decode(TasteProfile.self, from: try! JSONEncoder().encode(oldAnswers)), oldAnswers, "round trip")

// Never in a free route: the shared prompt and the phone's model take a RecipeRequest, which has
// no place for the profile.
let freeRequest = RecipeRequest(items: [RecipeIngredientInput(name: "Milk", daysRemaining: 1, expiryText: "")], config: RecipeConfig(), allergens: ["Peanut"])
func mentionsTaste(_ value: Any) -> Bool { Mirror(reflecting: value).children.contains { ($0.label ?? "").lowercased().contains("taste") || String(describing: type(of: $0.value)).contains("Taste") } }
expect(mentionsTaste(tasteWire(["heat": ["hot"]])), true, "the check sees it where it is")
expect(mentionsTaste(freeRequest), false, "no taste in a RecipeRequest")
expect(mentionsTaste(RecipeConfig()), false, "no taste in RecipeConfig")
expect(String(decoding: try! JSONEncoder().encode(RecipeConfig()), as: UTF8.self).contains("taste"), false, "nor in a oldAnswers config")

// Free recipes for signing in (WelcomeRecipes), as Android's WelcomeRecipesTest.
let wNow = Date(timeIntervalSince1970: 1_800_000_000)
func wAnswer(_ n: Int, ageHours: Double) -> WelcomeOfferAnswer { WelcomeOfferAnswer(recipes: n, receivedAt: wNow.addingTimeInterval(-ageHours * 3600)) }
func wSituation(_ account: WelcomeAccount = .none, offer: Int? = 3, accountRecipes: Int? = nil, claimed: Bool = false,
                paid: Bool = true, packs: Bool = true, paused: Bool = false, blocked: Bool = false) -> WelcomeSituation {
    WelcomeSituation(paidRouteAvailable: paid, packsOffered: packs, buyingPaused: paused, purchasesBlocked: blocked,
                     account: account, claimed: claimed, offer: offer, accountRecipes: accountRecipes)
}
func wSit(_ account: WelcomeAccount = .none, offer: Int? = 3, accountRecipes: Int? = nil, claimed: Bool = false,
          paid: Bool = true, packs: Bool = true, paused: Bool = false, blocked: Bool = false) -> WelcomeHint? {
    WelcomeRecipes.hint(wSituation(account, offer: offer, accountRecipes: accountRecipes, claimed: claimed, paid: paid, packs: packs, paused: paused, blocked: blocked))
}
// The cached answer and its age.
expect(WelcomeRecipes.fresh(wAnswer(3, ageHours: 1), now: wNow), 3, "an answer from an hour ago is shown at once")
expect(WelcomeRecipes.fresh(wAnswer(3, ageHours: 23.9), now: wNow), 3, "under a day old: shown")
expect(WelcomeRecipes.fresh(wAnswer(3, ageHours: 24), now: wNow), nil, "a day old counts as none")
expect(WelcomeRecipes.fresh(wAnswer(3, ageHours: -2), now: wNow), nil, "from the future (clock change): none")
expect(WelcomeRecipes.fresh(nil, now: wNow), nil, "no answer yet: none")
// Refreshing: on showing the tab at most every 15 minutes, always before the sign-in sheet.
func ask(_ lastAsked: Date?, _ answer: WelcomeOfferAnswer? = nil, at now: Date = wNow, before: Bool = false) -> Bool {
    WelcomeRecipes.shouldAsk(lastAsked: lastAsked, answer: answer, now: now, beforeSignIn: before)
}
expect(ask(nil), true, "never asked, nothing answered: ask")
expect(ask(wNow.addingTimeInterval(-14 * 60)), false, "asked 14 minutes ago: not yet")
expect(ask(wNow.addingTimeInterval(-15 * 60)), true, "15 minutes: ask again")
expect(ask(wNow.addingTimeInterval(-60), before: true), true, "before the sign-in sheet: always")
expect(ask(nil, wAnswer(3, ageHours: 0.1)), false, "no ask recorded, answered 6 minutes ago: not yet")
expect(ask(nil, wAnswer(3, ageHours: 0.3)), true, "no ask recorded, answered 18 minutes ago: ask")
expect(ask(wNow.addingTimeInterval(-5 * 60), wAnswer(3, ageHours: 5)), false, "a cold start 5 minutes after a failed ask: no ask (the last ask counts, not the old answer)")
// An answer dated in the future (a clock moved back after it): ignored, so it can't cause asks on every showing.
expect(ask(nil, wAnswer(3, ageHours: -2)), true, "an answer from the future and no ask: ask once")
expect(ask(wNow.addingTimeInterval(-60), wAnswer(3, ageHours: -2)), false, "then the ask's own time rules: not again for 15 minutes")
// The clock moved back with failing calls: asked once, then the new ask's time takes over.
let movedBack = wNow.addingTimeInterval(-3600)
expect(ask(wNow, at: movedBack), true, "last ask in the future (clock moved back): ask once")
expect(ask(movedBack, at: movedBack.addingTimeInterval(60)), false, "that failed ask was recorded: waits")
expect(ask(movedBack, at: movedBack.addingTimeInterval(15 * 60)), true, "15 minutes after it: ask again")
expect(WelcomeRecipes.offerAskable(wSituation(paid: false)), false, "an install that can't buy never asks")
expect(WelcomeRecipes.offerAskable(wSituation(packs: false)), false, "the store offered no packs (restricted, unreachable, none sold): never asks")
expect(WelcomeRecipes.offerAskable(wSituation(paused: true)), false, "paused: doesn't ask")
expect(WelcomeRecipes.offerAskable(wSituation(.none)), true, "signed out: asks")
expect(WelcomeRecipes.offerAskable(wSituation(.device)), true, "recipes on this device: asks")
expect(WelcomeRecipes.offerAskable(wSituation(.signedIn)), false, "signed in: never asks (the number comes beside the balance)")
expect(wSit(packs: false), nil, "no packs offered by the store: no hint")
expect(wSit(.device, offer: 0, accountRecipes: 3), nil, "recipes on this device: the account's number never overrides the offer's 0")
expect(wSit(.device, offer: 2, accountRecipes: 3), WelcomeHint(recipes: 2, needsSignIn: true), "recipes on this device: the offer's number")
expect(wSit(.none, offer: nil, accountRecipes: 3), nil, "no account: only the offer counts")
// The account's number is kept with its time: shown under a day old, then the day's offer stands in.
expect(wSit(.signedIn, offer: 2, accountRecipes: WelcomeRecipes.fresh(wAnswer(3, ageHours: 23), now: wNow)), WelcomeHint(recipes: 3, needsSignIn: false), "the account's number from 23 hours ago")
expect(wSit(.signedIn, offer: 2, accountRecipes: WelcomeRecipes.fresh(wAnswer(3, ageHours: 25), now: wNow)), WelcomeHint(recipes: 2, needsSignIn: false), "a day old: the cached offer stands in")
expect(wSit(.signedIn, offer: nil, accountRecipes: WelcomeRecipes.fresh(wAnswer(3, ageHours: 25), now: wNow)), nil, "neither fresh: nothing")
// Failures are silent: the last answer stays (until a day old); an old server reads as 0.
let wCached = wAnswer(3, ageHours: 2)
expect(WelcomeRecipes.answer(afterFailure: .offline, cached: wCached, now: wNow), wCached, "offline keeps the last answer")
expect(WelcomeRecipes.answer(afterFailure: .unauthenticated, cached: wCached, now: wNow), wCached, "App Check keeps it too")
expect(WelcomeRecipes.answer(afterFailure: .callableMissing, cached: wCached, now: wNow), WelcomeOfferAnswer(recipes: 0, receivedAt: wNow), "an old server: 0")
expect(WelcomeRecipes.answer(afterFailure: .offline, cached: nil, now: wNow), nil, "nothing cached: still nothing")
// The answer, read leniently.
func wOffer(_ json: String) -> Int { try! JSONDecoder().decode(WelcomeOfferResponse.self, from: Data(json.utf8)).recipes }
expect(wOffer(#"{"recipes":3}"#), 3, "the offer's number")
expect(wOffer(#"{"recipes":0}"#), 0, "off")
expect(wOffer(#"{"recipes":"3"}"#), 0, "not a number: none")
expect(wOffer(#"{"recipes":-1}"#), 0, "negative: none")
expect(wOffer(#"{"recipes":21}"#), 0, "above the server's limit: not believed")
expect(wOffer(#"{}"#), 0, "absent: none")
// What is shown where.
expect(wSit(), WelcomeHint(recipes: 3, needsSignIn: true), "signed out with an offer of 3: Sign in and get 3")
expect(wSit(offer: 1), WelcomeHint(recipes: 1, needsSignIn: true), "an offer of 1")
expect(wSit(offer: 0), nil, "0: no hint, no placeholder")
expect(wSit(offer: nil), nil, "no answer (yet, failed, or a day old): no hint")
expect(wSit(paid: false), nil, "no paid route: never")
expect(wSit(paused: true), nil, "buying paused: hidden as Buy is")
expect(wSit(blocked: true), nil, "purchases blocked: hidden as Buy is")
expect(wSit(.device), WelcomeHint(recipes: 3, needsSignIn: true), "recipes on this device: signing in also gets them")
expect(wSit(.signedIn, offer: nil, accountRecipes: 3), WelcomeHint(recipes: 3, needsSignIn: false), "signed in, not claimed: Get 3 free recipes, from beside the balance")
expect(wSit(.signedIn, offer: 3, accountRecipes: 0), nil, "signed in, the server says 0: nothing")
expect(wSit(.signedIn, offer: 3, accountRecipes: nil), WelcomeHint(recipes: 3, needsSignIn: false), "signed in, no balance yet: the day's answer")
expect(wSit(.signedIn, offer: 3, accountRecipes: 3, claimed: true), nil, "claimed: never again for this account")
expect(wSit(.none, offer: 3, claimed: true), WelcomeHint(recipes: 3, needsSignIn: true), "signed out after a claim: the signed-out hint is back")
expect(WelcomeRecipes.accountRecipes(acceptsWelcome: true, welcomeRecipes: 3), 3, "welcomeRecipes read")
expect(WelcomeRecipes.accountRecipes(acceptsWelcome: false, welcomeRecipes: 3), 0, "without acceptsWelcome: no grant")
expect(WelcomeRecipes.accountRecipes(acceptsWelcome: true, welcomeRecipes: nil), 0, "absent: 0")
let wBalance = try! JSONDecoder().decode(BalanceResponse.self, from: Data(#"{"balance":0,"acceptsWelcome":true,"welcomeRecipes":3}"#.utf8))
expect(wBalance.acceptsWelcome?.value, true, "acceptsWelcome on getBalance")
expect(wBalance.welcomeRecipes?.value, 3, "welcomeRecipes on getBalance")
expect(try! JSONDecoder().decode(GenerateResponse.self, from: Data(#"{"status":"DONE","balance":3,"charged":true,"welcomeRecipes":2,"acceptsWelcome":true}"#.utf8)).welcomeRecipes?.value, 2, "on generateRecipe")
// Any sign-in while an offer shows claims; an account that claimed here isn't claimed for again.
expect(WelcomeRecipes.afterSignIn(offerShowing: false, claimedHere: false), .nothing, "no offer: an ordinary sign-in")
expect(WelcomeRecipes.afterSignIn(offerShowing: true, claimedHere: false), .claim, "an offer: claim once")
expect(WelcomeRecipes.afterSignIn(offerShowing: true, claimedHere: true), .alreadyClaimed, "claimed here before: ALREADY without a call")
// The claim's outcomes.
func wClaim(_ json: String) -> WelcomeClaimOutcome { WelcomeRecipes.outcome(of: try! JSONDecoder().decode(ClaimWelcomeResponse.self, from: Data(json.utf8))) }
expect(wClaim(#"{"status":"GRANTED","granted":3,"balance":3,"acceptsWelcome":true,"welcomeRecipes":3}"#), .granted(3), "GRANTED")
expect(wClaim(#"{"status":"ALREADY","granted":0,"balance":7}"#), .already, "ALREADY")
expect(wClaim(#"{"status":"OFF","granted":0,"balance":0}"#), .off, "OFF")
expect(wClaim(#"{"status":"LATER","balance":0}"#), .notReached, "an unknown status: not understood, Try again")
expect(WelcomeRecipes.outcome(of: .offline), .notReached, "claim not reached: Try again")
expect(WelcomeRecipes.outcome(of: .signInRequired), .notReached, "SIGN_IN_REQUIRED: nothing granted")
expect(WelcomeRecipes.outcome(of: .callableMissing), .off, "an old server: OFF, no Try again")
expect(WelcomeRecipes.outcome(of: .accountClosed), .notReached, "ACCOUNT_CLOSED: not reached")
expect(RecipeServerError.from(code: "failed-precondition", reason: "SIGN_IN_REQUIRED"), .signInRequired, "SIGN_IN_REQUIRED read")
expect(WelcomeRecipes.claimSettled(.granted(3)), true, "GRANTED: never again")
expect(WelcomeRecipes.announces(.already, quiet: false), true, "ALREADY said after an ordinary sign-in")
expect(WelcomeRecipes.announces(.granted(3), quiet: true), true, "beside a purchase: a grant is said")
expect(WelcomeRecipes.announces(.already, quiet: true), false, "beside a purchase: ALREADY is not")
expect(WelcomeRecipes.announces(.off, quiet: true), false, "beside a purchase: OFF is not")
expect(WelcomeRecipes.announces(.notReached, quiet: true), false, "beside a purchase: not reached is not")
expect(WelcomeRecipes.claimSettled(.already), true, "ALREADY: never again")
expect(WelcomeRecipes.claimSettled(.off), false, "OFF: may claim later")
expect(WelcomeRecipes.claimSettled(.notReached), false, "not reached: retry (idempotent)")
// The menu line, from the costs table.
let wSets = RecipeCosts(recipe: 1, menu2: 4, menu3: 5, menuSets: ["1": ["1": 1, "2": 2, "3": 3], "3": ["2": 4, "3": 5]])
expect(WelcomeRecipes.menuCover(recipes: 3, balance: 0, menuCost: 3, costs: wSets, takesMenuDays: true), .enough, "3 cover a 1-day menu of 3 courses")
expect(WelcomeRecipes.menuCover(recipes: 3, balance: 0, menuCost: 5, costs: wSets, takesMenuDays: true), .smallerMenu, "3 don't cover 5, a smaller set fits")
expect(WelcomeRecipes.menuCover(recipes: 3, balance: 0, menuCost: 5, costs: .fallback, takesMenuDays: false), .singleOnly, "no set fits 3: single recipes only")
expect(WelcomeRecipes.menuCover(recipes: 3, balance: 1, menuCost: 4, costs: .fallback, takesMenuDays: false), .enough, "with the pack's 1 they cover 4")
expect(WelcomeRecipes.menuCover(recipes: 1, balance: -2, menuCost: 3, costs: wSets, takesMenuDays: true), .smallerMenu, "a debt doesn't count against them")
expect(WelcomeRecipes.menuCover(recipes: 1, balance: 0, menuCost: 4, costs: .fallback, takesMenuDays: false), .singleOnly, "1 free recipe: single recipes only")

// A linked sign-in: the token refreshed, then exactly one balance call; a failure is silent.
final class LinkCalls { var tokens = 0; var balances = 0 }
struct LinkFailure: Error {}
func linked(tokenFails: Bool = false, balanceFails: Bool = false) async -> (Int?, LinkCalls) {
    let calls = LinkCalls()
    let answer: Int? = await WelcomeRecipes.recordLinkedSignIn(
        refreshToken: { calls.tokens += 1; if tokenFails { throw LinkFailure() } },
        balance: { calls.balances += 1; if balanceFails { throw LinkFailure() }; return 7 }
    )
    return (answer, calls)
}
let linkOK = await linked()
expect(linkOK.0, 7, "a link is followed by the balance")
expect([linkOK.1.tokens, linkOK.1.balances], [1, 1], "one token refresh, exactly one balance call")
let linkBalanceFails = await linked(balanceFails: true)
expect(linkBalanceFails.0, nil, "a failed balance call is silent (nil, nothing thrown)")
expect(linkBalanceFails.1.balances, 1, "and not retried there")
let linkTokenFails = await linked(tokenFails: true)
expect(linkTokenFails.0, nil, "a failed token refresh is silent")
expect(linkTokenFails.1.balances, 0, "no balance call with a stale token")

// Staples (Staple.swift, RecipeWire.stapleNames, RecipeShopping), as Android's StaplesTest,
// StapleWireTest and the shopping cases of RecipeShoppingTest.
expect(StaplePresets.all.count, 14, "14 presets")
expect(Set(StaplePresets.all.map(\.id)).count, 14, "unique ids")
expect(StaplePresets.all.map(\.id), ["salt", "black_pepper", "sugar", "flour", "cooking_oil", "olive_oil", "butter", "eggs", "milk", "rice", "pasta", "garlic", "onions", "vinegar"], "table order")
expect(StaplePresets.all.allSatisfy { p in Staples.languages.allSatisfy { !(p.names[$0] ?? "").trimmingCharacters(in: .whitespaces).isEmpty } }, true, "every language named")
expect(StaplePresets.byId("eggs")?.name("fr"), "Œufs", "a preset's name")
expect(StaplePresets.byId("eggs")?.name("it"), "Eggs", "English outside the eight")
expect(Staples.language("nn-NO"), "nb", "nn is nb")
expect(Staples.language("no"), "nb", "no is nb")
expect(Staples.language("de-AT"), "de", "the base")
expect(Staples.language("pt-BR"), "en", "outside the eight: en")
expect(Staples.language(preferredLocalizations: ["it", "de"]), "en", "Italian is a recipe language, not an app one: en")
expect(Staples.language(preferredLocalizations: ["xx", "sv"]), "sv", "the first recipe language")
let sSalt = Staple(id: "a", name: "Соль", presetId: "salt", addedAtEpochMillis: 9)
let sEggs = Staple(id: "b", name: "Eggs", presetId: "eggs", addedAtEpochMillis: 1)
let sOwn = Staple(id: "c", name: "Smoked paprika", presetId: nil, addedAtEpochMillis: 5)
let sFuture = Staple(id: "d", name: "Truffle oil", presetId: "truffle_oil", addedAtEpochMillis: 3)
let sOwn2 = Staple(id: "e", name: "Soy sauce", presetId: nil, addedAtEpochMillis: 5)
expect(Staples.ordered([sOwn2, sOwn, sFuture, sEggs, sSalt]).map(\.id), ["a", "b", "d", "c", "e"], "presets in table order, then the rest by time, then id")
expect(Staples.displayName(sSalt, language: "de"), "Salz", "a preset shows in the app's language")
expect(Staples.displayName(sFuture, language: "de"), "Truffle oil", "an unknown preset shows its name")
let saltKeys = Staples.matchKeys(sSalt)
expect(["salt", "sel", "sal", "salz", "соль"].allSatisfy(saltKeys.contains), true, "a preset's keys in every language")
expect(Staples.matchKeys(sOwn), ["smoked paprika"], "an own entry's key")
expect(Staples.matchKeys(Staple(id: "f", name: "  Paprika   powder ", presetId: nil)).contains("paprika powder"), true, "and as cleaned for the request")
expect(Staples.isOut(sSalt, shoppingNames: ["  SEL "]), true, "on the list in another language: out")
expect(Staples.isOut(sSalt, shoppingNames: ["Sea salt"]), false, "another name: not out")
expect(Staples.isOut(sEggs, shoppingNames: []), false, "an empty list")
let sRows = Staples.rows([sOwn, sEggs, sSalt], shoppingNames: ["eggs"], language: "en")
expect(sRows.map(\.name), ["Salt", "Eggs", "Smoked paprika"], "rows, shown names")
expect(sRows.map(\.out), [false, true, false], "eggs on the list: out")
expect(Staples.namesToSend(sRows), ["Salt", "Smoked paprika"], "out staples are not sent")
expect(Staples.currentKeys(sRows).contains("eggs"), false, "an out staple is no current key")
expect(Staples.currentKeys(sRows).contains("sel"), true, "a current preset in every language")
expect(Staples.addCheck([sSalt], typed: "   ", language: "en"), .empty, "empty")
expect(Staples.addCheck([sSalt], typed: " SALT ", language: "en"), .duplicate("Salt"), "already a staple, shown in the app's language")
expect(Staples.addCheck([sSalt], typed: "Sel", language: "fr"), .duplicate("Sel"), "in another language too")
expect(Staples.addCheck([sSalt], typed: "sukker", language: "en"), .preset("sugar"), "a preset's name ticks it")
expect(Staples.addCheck([sSalt], typed: " Smoked paprika ", language: "en"), .own("Smoked paprika"), "an own entry, trimmed")
let twenty = (0..<20).map { Staple(id: "x\($0)", name: "Thing \($0)", addedAtEpochMillis: Int64($0)) }
expect(Staples.addCheck(twenty, typed: "Sugar", language: "en"), .full, "20 already: full")
expect(Staples.addCheck(twenty, typed: "thing 3", language: "en"), .duplicate("Thing 3"), "a duplicate is said before full")
expect(Staples.ticking(StaplePresets.byId("butter")!, language: "nb", id: "z", now: 7), Staple(id: "z", name: "Smør", presetId: "butter", addedAtEpochMillis: 7), "a tick stores the name in the app's language")
let pRows = Staples.rows([Staple(id: "p1", name: "Salt", presetId: "salt", addedAtEpochMillis: 1), Staple(id: "p2", name: "Olive oil", presetId: "olive_oil", addedAtEpochMillis: 2),
                          Staple(id: "p3", name: "Eggs", presetId: "eggs", addedAtEpochMillis: 3), Staple(id: "p4", name: " salt ", addedAtEpochMillis: 4),
                          Staple(id: "p5", name: "Milk", presetId: "milk", addedAtEpochMillis: 5)], shoppingNames: ["milk"], language: "en")
expect(Staples.promptStaples(pRows, ticked: ["eggs"], others: ["Olive Oil"]), ["Salt"], "less ticked, other items, out staples and repeats")
expect(Staples.promptStaples(pRows, ticked: []), ["Salt", "Olive oil", "Eggs"], "nothing listed: every staple not out, in order")
// C4: any of a staple's names counts, so a German "Eier" isn't sent beside a pantry item "Eggs".
let deRows = Staples.rows([Staple(id: "q1", name: "Eier", presetId: "eggs", addedAtEpochMillis: 1), Staple(id: "q2", name: "Salz", presetId: "salt", addedAtEpochMillis: 2)], shoppingNames: [], language: "de")
expect(Staples.promptStaples(deRows, ticked: ["Eggs"]), ["Salz"], "Eier is left out beside Eggs, shown names kept")
expect(Staples.promptStaples(deRows, ticked: [], others: ["sel"]), ["Eier"], "and beside an other item in another language")
// C1: Undo of a removal only while no staple shares a name, and under 20.
let rSalt = Staple(id: "r1", name: "Salt", presetId: "salt", addedAtEpochMillis: 1)
expect(Staples.mayRestore(rSalt, into: [Staple(id: "r2", name: "Salt", presetId: "salt", addedAtEpochMillis: 2)]), false, "salt ticked again meanwhile: Undo does nothing")
expect(Staples.mayRestore(rSalt, into: [Staple(id: "r3", name: "sel")]), false, "nor beside the same name in another language")
expect(Staples.mayRestore(rSalt, into: (0..<20).map { Staple(id: "c\($0)", name: "Item \($0)") }), false, "20 already: nothing")
expect(Staples.mayRestore(rSalt, into: (0..<19).map { Staple(id: "c\($0)", name: "Item \($0)") }), true, "19 and no clash: restored")
expect(Staples.mayRestore(rSalt, into: [rSalt]), false, "already there")
// C3: 40 code points, never cut inside one.
expect(Staples.limitedName(String(repeating: "𠮷", count: 45)).unicodeScalars.count, 40, "astral characters count once each")
expect(Staples.limitedName(String(repeating: "e\u{301}", count: 25)).unicodeScalars.count, 40, "combining marks count as code points")
expect(Staples.limitedName("Smoked paprika"), "Smoked paprika", "short names untouched")

// The wire: cleaned, deduped against ticked, optional and earlier staples, 20 names and 400 code points.
let sTicked = [WireIngredient(name: "Eggs", expiresOn: nil, quantity: nil)]
let sOptional = [WireIngredient(name: "Milk", expiresOn: nil, quantity: nil)]
expect(RecipeWire.stapleNames(["  Salt  ", "eggs", "MILK", "salt", "Olive   oil", "!!!", "Butter"], ticked: sTicked, optional: sOptional, refused: ["butter"]),
       ["Salt", "Olive oil"], "cleaned, request names and repeats out, refused out")
let many = (0..<25).map { "Herb \(Character(UnicodeScalar(97 + $0)!))" }
expect(RecipeWire.stapleNames(many, ticked: [], optional: []).count, 20, "at most 20 names")
let sWide = ["Alpha spiced pumpkin seed and herb crumb", "Bravo spiced pumpkin seed and herb crumb", "Charlie spiced pumpkin seed and herb cru", "Delta spiced pumpkin seed and herb crumb", "Echo spiced pumpkin seed and herb crumbl", "Foxtrot spiced pumpkin seed and herb cru", "Golf spiced pumpkin seed and herb crumbl", "Hotel spiced pumpkin seed and herb crumb", "India spiced pumpkin seed and herb crumb", "Juliet spiced pumpkin seed and herb cr", "Kilo spiced pumpkin seed and herb crumbl", "Ox"]
let keptWide = RecipeWire.stapleNames(sWide, ticked: [], optional: [])
expect(keptWide.count, 11, "one that doesn't fit is skipped, a later shorter one kept")
expect(keptWide.reduce(0) { $0 + $1.unicodeScalars.count }, 400, "400 code points at most")
expect(keptWide.contains("Kilo spiced pumpkin seed and herb crumbl"), false, "the one over is the one skipped")
expect(keptWide.last, "Ox", "skip and continue")
expect(RecipeWire.stapleNames(["𠮷𠮷"], ticked: [], optional: []).first?.unicodeScalars.count, 2, "code points, not UTF-16")

// The request: staples only to a server that said acceptsStaples, never empty; a retry keeps them.
let sRequest = RecipeRequest(items: [RecipeIngredientInput(name: "Eggs", daysRemaining: 1, expiryText: ""), RecipeIngredientInput(name: "Leeks", daysRemaining: 2, expiryText: "")],
                             config: RecipeConfig(), allergens: [], staples: ["Salt", "Eggs", "Olive oil"])
let sWith = RecipeWire.request(for: sRequest, kind: .recipe, courses: 2, requestID: UUID(), withStaples: true)
expect(sWith?.staples, ["Salt", "Olive oil"], "sent, less a ticked name")
let sWithout = RecipeWire.request(for: sRequest, kind: .recipe, courses: 2, requestID: UUID())
expect(sWithout?.staples, nil, "no flag: no staples")
expect(String(decoding: try! JSONEncoder().encode(sWithout!), as: UTF8.self).contains("staples"), false, "and none in the JSON")
expect(String(decoding: try! JSONEncoder().encode(sWith!), as: UTF8.self).contains(#""staples":["Salt","Olive oil"]"#), true, "names only, in order")
let sNone = RecipeWire.request(for: RecipeRequest(items: sRequest.items, config: RecipeConfig(), allergens: []), kind: .recipe, courses: 2, requestID: UUID(), withStaples: true)
expect(sNone?.staples, nil, "no staples: the field is left out")
expect(RecipeWire.dropping(ingredientAt: 1, from: sWith!, newID: UUID())?.staples, ["Salt", "Olive oil"], "a retry keeps them")
expect(sWith!.hasSameInputs(as: sWithout!), false, "staples are bound to the request id")
let sOld = try! JSONDecoder().decode(GenerateRequest.self, from: JSONEncoder().encode(sWithout!))
expect(sOld.staples, nil, "a stored request without them reads as none")
expect(RecipeWire.clearsStaplesFlag(after: .invalidRequest, request: sWith!), true, "INVALID_REQUEST with staples: flag cleared")
expect(RecipeWire.clearsStaplesFlag(after: .refusedName(field: "ingredients[0].name"), request: sWith!), false, "a refused name is not a rollback")
expect(RecipeWire.clearsStaplesFlag(after: .invalidRequest, request: sWithout!), false, "no staples sent: not theirs")
expect(try! JSONDecoder().decode(BalanceResponse.self, from: Data(#"{"balance":3,"acceptsStaples":true}"#.utf8)).acceptsStaples?.value, true, "acceptsStaples on getBalance")
expect(try! JSONDecoder().decode(GenerateResponse.self, from: Data(#"{"status":"DONE","balance":3,"charged":true}"#.utf8)).acceptsStaples?.value ?? false, false, "absent: no")
// The free routes take the RecipeRequest's staples; the server's request carries them only as above.
expect(sRequest.staples, ["Salt", "Eggs", "Olive oil"], "a free route gets them as given")

// stapleIndex -> stapleName, for a recipe and every dish of a menu.
let sDecoded = try! JSONDecoder().decode(Recipe.self, from: Data(#"{"title":"T","ingredients":[{"amount":"1 tsp","name":"salt","fromPantry":false,"stapleIndex":0,"staple":true},{"amount":"","name":"oil","fromPantry":false,"stapleIndex":7},{"amount":"2","name":"eggs","fromPantry":true,"pantryIndex":0,"stapleName":"Injected"}]}"#.utf8))
expect(sDecoded.ingredients[0].stapleIndex, 0, "stapleIndex read")
let sNamed = sDecoded.withStapleNames(["Salt", "Olive oil"])
expect(sNamed.ingredients.map(\.stapleName), ["Salt", nil, nil], "by index; out of range and none: nil, overwriting what came")
let sMenu = RecipeMenu(days: [RecipeMenuDay(date: "2026-11-16", uses: [], courses: [RecipeMenuCourse(course: .main, recipe: sDecoded)])])
expect(sMenu.withStapleNames(["Salt"]).days[0].courses[0].recipe.ingredients[0].stapleName, "Salt", "every menu dish")
expect(try! JSONDecoder().decode(Recipe.self, from: JSONEncoder().encode(sNamed)).ingredients[0].stapleName, "Salt", "kept in the saved payload")

// stapleName(of:), the shared table.
let sTable: [(String, String?)] = [("Salt", "Salt"), ("salt", "Salt"), ("Salt, to taste", "Salt"), ("Salt and pepper", nil), ("Salt, pepper", nil),
                                   ("Olive oil", "Olive oil"), ("Extra virgin olive oil", nil), ("Eggs, beaten", "Eggs"), ("Water", nil)]
for (input, result) in sTable {
    expect(RecipeShopping.stapleName(of: input, staples: ["Salt", "Olive oil", "Eggs"]), result, "stapleName(of: \(input))")
}
// Add to shopping list leaves out current staples.
let sShop = Recipe(title: "S", summary: "", minutes: 0, servings: 0, difficulty: .easy, ingredients: [
    RecipeIngredient(amount: "", name: "Salt", fromPantry: false),
    RecipeIngredient(amount: "", name: "Salt, pepper", fromPantry: false),
    RecipeIngredient(amount: "", name: "Olive oil", fromPantry: false, stapleName: "Olive oil"),
    RecipeIngredient(amount: "", name: "Onion", fromPantry: false),
    RecipeIngredient(amount: "", name: "Sea salt", fromPantry: false, stapleName: "Salt"),
], steps: [], source: .server)
expect(RecipeShopping.candidates([sShop], listedNames: [], stapleKeys: ["salt", "olive oil"]).map(\.name), ["Pepper", "Onion"], "current staples left out")
expect(RecipeShopping.candidates([sShop], listedNames: []).map(\.name), ["Salt", "Pepper", "Olive oil", "Onion", "Sea salt"], "without staples, as before")

// Backup: the field read leniently, absent as none.
struct SBackup: Decodable {
    var staples: [Staple]
    enum CodingKeys: String, CodingKey { case staples }
    init(from decoder: Decoder) throws { staples = try Staples.decodeBackup(decoder.container(keyedBy: CodingKeys.self), forKey: .staples) }
}
expect(try! JSONDecoder().decode(SBackup.self, from: Data(#"{"version":1}"#.utf8)).staples, [], "a backup without staples")
let sBackup = try! JSONDecoder().decode(SBackup.self, from: Data(#"{"staples":[{"id":"staple_1763300000000_123","name":"Salt","presetId":"salt","addedAtEpochMillis":1763300000000},{"id":"x","name":"Smoked paprika","presetId":null,"addedAtEpochMillis":1763300100000},{"id":"y","name":"Yuzu","presetId":"yuzu"},{"id":"z","name":"Miso"}]}"#.utf8)).staples
expect(sBackup.map(\.presetId), ["salt", nil, "yuzu", nil], "presetId as written, an unknown one kept")
expect(sBackup[2].addedAtEpochMillis, 0, "no time: 0")
expect(String(decoding: try! JSONEncoder().encode(sBackup[1]), as: UTF8.self).contains(#""presetId":null"#), true, "none written as null, as Android")
expect(try! JSONDecoder().decode(Staple.self, from: JSONEncoder().encode(sBackup[0])), sBackup[0], "round trip")
expect(Staples.toRestore(replacing: sBackup).map(\.id), ["staple_1763300000000_123", "y", "z", "x"], "replace: in order")
expect(Staples.toRestore(replacing: twenty + sBackup).count, 20, "replace: at most 20")
// C2: a file with two Salt rows restores as one.
expect(Staples.toRestore(replacing: [Staple(id: "s1", name: "Salt", presetId: "salt", addedAtEpochMillis: 1), Staple(id: "s2", name: "salt", addedAtEpochMillis: 2), Staple(id: "s3", name: "Sel", presetId: "salt", addedAtEpochMillis: 3)]).map(\.id), ["s1"], "replace: two Salt rows restore as one")
expect(Staples.toRestore(merging: sBackup, into: [Staple(id: "m", name: "sel", presetId: nil)]).map(\.id), ["y", "z", "x"], "merge: a name already a staple, in any language, is left out")
expect(Staples.toRestore(merging: sBackup, into: Array(twenty.prefix(18))).map(\.id), ["staple_1763300000000_123", "y"], "merge: up to 20 in all")

// Onboarding's Staples step (OnboardingFlow.swift, Staples.presetChanges), as Android's OnboardingFlowTest.
func oFlow(_ notifications: Bool, _ camera: Bool) -> OnboardingFlow {
    var f = OnboardingFlow(); f.start(OnboardingAsks(notifications: notifications, camera: camera)); return f
}
var oAll = oFlow(true, true)
expect(oAll.step, .notifications, "notifications first")
oAll.notificationsAnswered(true, OnboardingAsks(notifications: false, camera: true))
expect(oAll.step, .camera, "then camera")
oAll.cameraAnswered(false)
expect(oAll.step, .staples, "then Staples, before the last screen")
oAll.staplesDone()
expect(oAll.step, .declined, "Staples goes on to Declined when the camera was refused")
oAll.back(OnboardingAsks(notifications: false, camera: false))
expect(oAll.step, .staples, "back from Declined is Staples")
oAll.staplesDone()
expect(oAll.step, .declined, "and on again")
var oNone = oFlow(false, false)
expect(oNone.step, .staples, "nothing to ask: straight to Staples")
oNone.staplesDone()
expect(oNone.step, .ready, "then Ready")
var oNoCamera = oFlow(true, false)
oNoCamera.notificationsAnswered(nil, OnboardingAsks(notifications: false, camera: false))
expect(oNoCamera.step, .staples, "camera not asked: Staples after notifications")
oNoCamera.staplesDone()
expect(oNoCamera.step, .ready, "no answer (a failed request) is not declined: Ready")
var oCameraOnly = oFlow(false, true)
expect(oCameraOnly.step, .camera, "notifications not asked: camera")
oCameraOnly.cameraAnswered(true)
expect(oCameraOnly.step, .staples, "then Staples")
var oDeclinedReminders = oFlow(true, false)
oDeclinedReminders.notificationsAnswered(false, OnboardingAsks(notifications: false, camera: false))
oDeclinedReminders.staplesDone()
expect(oDeclinedReminders.step, .declined, "reminders refused: Declined after Staples")
// Back, as Android's OnboardingFlowTest: retraces the screens shown, skipping those with nothing left to ask.
let oAskBoth = OnboardingAsks(notifications: true, camera: true)
let oAskCamera = OnboardingAsks(notifications: false, camera: true)
let oAskNone = OnboardingAsks(notifications: false, camera: false)
func oBack(from step: OnboardingStep, _ asks: OnboardingAsks) -> OnboardingStep {
    var f = OnboardingFlow()
    f.start(oAskBoth)
    if step != .notifications { f.notificationsAnswered(nil, oAskBoth) }
    if step == .staples || step == .ready || step == .declined { f.cameraAnswered(nil) }
    if step == .ready || step == .declined { f.staplesDone() }
    if step == .welcome { f.back(oAskBoth) }
    f.back(asks)
    return f.step
}
expect(oBack(from: .welcome, oAskBoth), .welcome, "Welcome has nothing before it")
expect(oBack(from: .notifications, oAskBoth), .welcome, "notifications back to Welcome")
expect(oBack(from: .camera, oAskBoth), .notifications, "camera back to notifications")
expect(oBack(from: .camera, oAskCamera), .welcome, "camera back skips answered notifications")
expect(oBack(from: .staples, oAskBoth), .camera, "Staples back to camera")
expect(oBack(from: .staples, OnboardingAsks(notifications: true, camera: false)), .notifications, "Staples back skips an answered camera")
expect(oBack(from: .staples, oAskNone), .welcome, "Staples back to Welcome when nothing is left to ask")
expect(oBack(from: .ready, oAskNone), .staples, "Ready back to Staples")
var oCanBack = OnboardingFlow()
expect(oCanBack.canGoBack, false, "no Back on Welcome")
// App Review 5.1.1(iv): a permission screen is left only through its system prompt.
expect(oFlow(true, true).canGoBack, false, "no Back on the notifications screen")
expect(oFlow(false, true).canGoBack, false, "no Back on the camera screen")
oCanBack.start(oAskNone)
expect(oCanBack.canGoBack, true, "Back from Staples")
// Going back and answering again replaces the answer, as on Android.
var oChanged = oFlow(false, true)
oChanged.cameraAnswered(false)
oChanged.staplesDone()
expect(oChanged.step, .declined, "camera refused: Declined")
oChanged.back(oAskCamera); oChanged.back(oAskCamera)
expect(oChanged.step, .camera, "back twice is the camera again")
oChanged.cameraAnswered(true)
oChanged.staplesDone()
expect(oChanged.step, .ready, "a new answer replaces the refusal")
let oHad = [Staple(id: "h1", name: "Salt", presetId: "salt", addedAtEpochMillis: 1), Staple(id: "h2", name: "Eggs", presetId: "eggs", addedAtEpochMillis: 2), Staple(id: "h3", name: "Soy sauce", addedAtEpochMillis: 3)]
expect(Staples.presetTicks(oHad), ["salt", "eggs"], "first ticks: the presets already there")
expect(Staples.presetTicks([]), [], "none at first run")
expect(Staples.presetChanges(oHad, ticked: ["salt", "eggs"]).isEmpty, true, "nothing changed: the same as Skip")
let oChange = Staples.presetChanges(oHad, ticked: ["vinegar", "salt", "black_pepper"])
expect(oChange.add, ["black_pepper", "vinegar"], "added in table order")
expect(oChange.remove.map(\.id), ["h2"], "the unticked preset removed; own entries untouched")
let oOwn18 = (0..<18).map { Staple(id: "o\($0)", name: "Own \($0)", addedAtEpochMillis: Int64($0)) }
expect(Staples.count(oOwn18, ticked: ["salt", "sugar"]), 20, "18 own + 2 ticked is the cap")
expect(Staples.presetChanges(oOwn18, ticked: ["salt", "sugar", "rice"]).add, ["salt", "sugar"], "never past 20")
expect(Staples.presetChanges(oOwn18 + [oHad[0]], ticked: ["sugar", "rice"]).add, ["sugar", "rice"], "a removal makes room")

// Recipe pictures and reports (the same cases as Android's RecipePicturesTest)
let pricedCosts = RecipeCosts(recipe: 1, menu2: 4, menu3: 5, recipeImage: 2, recipeImageSteps: 3)
func pChoice(_ chosen: RecipePictureLevel, _ balance: Int, costs: RecipeCosts = pricedCosts, takes: Bool = true, primary: Bool = true) -> RecipePictureChoice {
    RecipePictures.choice(chosen: chosen, costs: costs, serverTakes: takes, balance: balance, serverPrimary: primary)
}
let pRow = pChoice(.none, 12)
expect(pRow.shown, true, "pictures: the row shows with a priced level")
expect(pRow.levels, [.none, .dish, .steps], "pictures: every priced level offered")
expect(pRow.sent, .none, "pictures: starts at no pictures")
expect(pRow.short, nil, "pictures: nothing to say")
expect(pChoice(.dish, 2).sent, .dish, "pictures: a covered dish is sent")
expect(pChoice(.steps, 3).sent, .steps, "pictures: covered steps are sent")
let pTwo = pChoice(.steps, 2)
expect(pTwo.sent, .dish, "pictures: 2 left sends the dish")
expect(pTwo.short, .dishOnly, "pictures: and says the steps aren't covered")
expect(pTwo.covered, [.none, .dish], "pictures: the steps dimmed")
expect(pTwo.chosen, .steps, "pictures: the choice is kept")
let pOne = pChoice(.steps, 1)
expect(pOne.sent, .none, "pictures: 1 left sends none")
expect(pOne.short, .noneCovered, "pictures: and says so")
expect(pChoice(.dish, 1).short, .noneCovered, "pictures: dish not covered")
expect(pChoice(.none, 1).short, nil, "pictures: no pictures chosen says nothing")
let pDishOnly = pChoice(.steps, 10, costs: RecipeCosts(recipe: 1, menu2: 4, menu3: 5, recipeImage: 2))
expect(pDishOnly.levels, [.none, .dish], "pictures: an unpriced level isn't offered")
expect(pDishOnly.sent, .dish, "pictures: a withdrawn choice falls to the highest priced")
expect(pDishOnly.short, nil, "pictures: not a matter of the pack")
for (row, what) in [(pChoice(.dish, 10, costs: .fallback), "no price"), (pChoice(.dish, 10, takes: false), "no flag"), (pChoice(.dish, 10, primary: false), "not the primary")] {
    expect(row.shown, false, "pictures: hidden with \(what)")
    expect(row.sent, .none, "pictures: nothing sent with \(what)")
}
func pCosts(_ json: String) -> RecipeCosts { try! JSONDecoder().decode(RecipeCosts.self, from: Data(json.utf8)) }
expect(pCosts(#"{"recipe":1,"recipeImage":2,"recipeImageSteps":3}"#).recipeImageSteps, 3, "costs: both picture prices read")
expect(pCosts(#"{"recipe":1}"#).recipeImage, nil, "costs: absent while pictures are off")
expect(pCosts(#"{"recipe":1,"recipeImageSteps":3}"#).recipeImageSteps, nil, "costs: steps without the dish dropped")
expect(pCosts(#"{"recipe":3,"recipeImage":2}"#).recipeImage, nil, "costs: a dish under a recipe dropped")
expect(pCosts(#"{"recipe":1,"recipeImage":3,"recipeImageSteps":2}"#).recipeImageSteps, nil, "costs: steps under the dish dropped")
expect(pCosts(#"{"recipe":1,"recipeImage":"2"}"#).recipeImage, nil, "costs: a string isn't a price")
expect(pCosts(#"{"recipe":1,"recipeImage":0}"#).recipeImage, nil, "costs: 0 isn't a price")
let pCached = try! JSONDecoder().decode(RecipeCosts.self, from: JSONEncoder().encode(pricedCosts))
expect(pCached, pricedCosts, "costs: the cached table keeps the picture prices")
let pBase = GenerateRequest(requestId: "r", kind: .recipe, config: WireRecipeConfig.make(RecipeConfig(), takesMultiChoice: false)!, ingredients: [WireIngredient(name: "Pasta")], allergens: [], today: "2026-11-17")
var pDishReq = pBase; pDishReq.image = .dish
var pStepsReq = pBase; pStepsReq.image = .steps
expect(pricedCosts.takenWhenFailed(pBase), 1, "charged failure: a plain recipe")
expect(pricedCosts.takenWhenFailed(pDishReq), 1, "charged failure: with the dish, the text's share only")
expect(pricedCosts.takenWhenFailed(pStepsReq), 1, "charged failure: with the steps, the text's share only")
expect(RecipeCosts(recipe: 2, menu2: 4, menu3: 5, recipeImage: 3, recipeImageSteps: 4).takenWhenFailed(pStepsReq), 2, "charged failure: the table's own recipe price")
var pMenuReq = pBase; pMenuReq.kind = .menu; pMenuReq.courses = 2
expect(pricedCosts.takenWhenFailed(pMenuReq), 4, "charged failure: a menu, its whole price")
let pPlainJSON = String(decoding: try! JSONEncoder().encode(pBase), as: UTF8.self)
expect(pPlainJSON.contains("image"), false, "request: no image key without pictures")
expect(String(decoding: try! JSONEncoder().encode(pDishReq), as: UTF8.self).contains(#""image":"dish""#), true, "request: image dish")
expect(String(decoding: try! JSONEncoder().encode(pStepsReq), as: UTF8.self).contains(#""image":"steps""#), true, "request: image steps")
expect(pBase.hasSameInputs(as: pDishReq), false, "request: another level is another ask")
let pStoredOld = try! JSONDecoder().decode(GenerateRequest.self, from: Data(pPlainJSON.utf8))
expect(pStoredOld.image, nil, "request: a stored request without image reads as none")
let pRecipeReq = RecipeRequest(items: [RecipeIngredientInput(name: "Pasta", daysRemaining: 1, expiryText: "")], config: RecipeConfig(), allergens: [])
expect(RecipeWire.request(for: pRecipeReq, kind: .recipe, courses: 2, requestID: UUID(), image: .steps)?.image, .steps, "request: a recipe carries the level")
expect(RecipeWire.request(for: pRecipeReq, kind: .recipe, courses: 2, requestID: UUID(), image: .none)?.image, nil, "request: none is left out")
expect(RecipeWire.request(for: pRecipeReq, kind: .menu, courses: 2, requestID: UUID(), image: .dish)?.image, nil, "request: never on a menu")
expect(RecipeWire.clearsPictureFlag(after: .invalidRequest, request: pDishReq), true, "flag: INVALID_REQUEST with image clears it")
expect(RecipeWire.clearsPictureFlag(after: .invalidRequest, request: pBase), false, "flag: not without image")
expect(RecipeWire.clearsPictureFlag(after: .refusedName(field: "ingredients[0].name"), request: pDishReq), false, "flag: not a refused name")
expect(RecipeServerError.from(code: "unavailable", reason: "IMAGE_UNAVAILABLE"), .imageUnavailable, "error: IMAGE_UNAVAILABLE")
expect(RecipeServerError.imageUnavailable.isRetryableWithSameID, false, "error: IMAGE_UNAVAILABLE is a new request")
expect(RecipeServerError.from(code: "resource-exhausted", reason: "REPORT_LIMIT"), .reportLimit, "error: REPORT_LIMIT")
expect(RecipePictures.notice(asked: nil, imageFailed: true, stepImagesFailed: true, dishKept: false), nil, "notice: none without pictures asked")
expect(RecipePictures.notice(asked: .dish, imageFailed: false, stepImagesFailed: false, dishKept: true), nil, "notice: all made")
expect(RecipePictures.notice(asked: .dish, imageFailed: true, stepImagesFailed: false, dishKept: false), RecipePictureNotice(dishFailed: true, stepsFailed: false), "notice: the dish failed")
expect(RecipePictures.notice(asked: .dish, imageFailed: false, stepImagesFailed: false, dishKept: false), RecipePictureNotice(dishFailed: true, stepsFailed: false), "notice: a picture not kept counts as not made")
expect(RecipePictures.notice(asked: .steps, imageFailed: false, stepImagesFailed: true, dishKept: true), RecipePictureNotice(dishFailed: false, stepsFailed: true), "notice: some steps failed")
expect(RecipePictures.notice(asked: .steps, imageFailed: false, stepImagesFailed: false, dishKept: true), nil, "notice: plain steps say nothing")
expect(RecipePictures.notice(asked: .dish, imageFailed: false, stepImagesFailed: true, dishKept: true), nil, "notice: a dish request never talks about steps")
let pBytes = RecipePictureBytes(data: Data([1]), width: 1200, height: 896)
let pSteps = [4, 1, 1, -1].map { RecipeStepPictureBytes(step: $0, picture: pBytes) }
expect(RecipePictures.forSteps(pSteps, stepCount: 3).map(\.step), [1], "steps: real steps, once, in order")
expect(String(describing: pBytes).contains("1200x896, 1 bytes"), true, "bytes: described by size only")
expect(RecipePictures.accepted(data: Data(count: RecipePictures.maxBytes + 1), width: 1200, height: 896) == nil, true, "bytes: too large refused")
let pFull = Data([0xFF, 0xD8, 0xFF]) + Data(count: 600_000 - 3)
expect(RecipePictures.accepted(data: pFull, width: 1200, height: 896)?.data.count, 600_000, "bytes: a 600,000-byte picture kept")
expect(RecipePictures.accepted(data: Data([0xFF, 0xD8, 0xFF, 0xE1]), width: 1200, height: 800) != nil, true, "bytes: a 3:2 picture kept (no shape required)")
expect(RecipePictures.accepted(data: Data([0xFF, 0xD8, 0xFF, 0xE0]), width: 1280, height: 960) != nil, true, "bytes: the contract's longest edge kept")
let pFullResponse = try! JSONDecoder().decode(GenerateResponse.self, from: Data(#"{"status":"DONE","balance":7,"charged":true,"image":{"mimeType":"image/jpeg","data":"\#(pFull.base64EncodedString())","width":1200,"height":896}}"#.utf8))
expect(pFullResponse.image?.value?.width, 1200, "response: a 600,000-byte picture read")
expect(RecipePictures.accepted(data: Data([1]), width: 0, height: 896) == nil, true, "bytes: no size refused")
expect(RecipePictures.accepted(data: Data([0x89, 0x50, 0x4E, 0x47]), width: 1200, height: 896) == nil, true, "bytes: not a JPEG refused")
expect(RecipePictures.accepted(data: Data([0xFF, 0xD8, 0xFF, 0xE0]), width: 1200, height: 896) != nil, true, "bytes: a JPEG kept")
let pJPEG = Data([0xFF, 0xD8, 0xFF, 0xD9]).base64EncodedString()
let pResponse = try! JSONDecoder().decode(GenerateResponse.self, from: Data(#"{"status":"DONE","balance":7,"charged":true,"image":{"mimeType":"image/jpeg","data":"\#(pJPEG)","width":1200,"height":896},"stepImages":[{"step":2,"image":{"mimeType":"image/jpeg","data":"\#(pJPEG)","width":1200,"height":800}},{"step":"x"},{"step":1,"image":{"mimeType":"image/png","data":"\#(pJPEG)","width":1,"height":1}}],"stepImagesFailed":true,"acceptsRecipeImage":true,"acceptsReports":true}"#.utf8))
expect(pResponse.image?.value?.height, 896, "response: the dish picture decoded")
expect(pResponse.image?.value?.data, Data([0xFF, 0xD8, 0xFF, 0xD9]), "response: its bytes")
expect(pResponse.stepImages?.value.map(\.step), [2], "response: unreadable step entries left out")
expect(pResponse.stepImagesFailed?.value, true, "response: stepImagesFailed")
expect(pResponse.imageFailed?.value ?? false, false, "response: no imageFailed")
expect(pResponse.acceptsRecipeImage?.value, true, "response: acceptsRecipeImage")
expect(pResponse.acceptsReports?.value, true, "response: acceptsReports")
let pBad = try! JSONDecoder().decode(GenerateResponse.self, from: Data(#"{"status":"DONE","balance":7,"charged":true,"image":{"data":"!!","width":1,"height":1},"stepImages":"no"}"#.utf8))
expect(pBad.image?.value == nil, true, "response: a broken picture doesn't fail the reply")
expect(pBad.stepImages?.value.isEmpty, true, "response: nor a broken list")
let pOldRecipe = try! JSONDecoder().decode(Recipe.self, from: Data(#"{"title":"Toast","steps":["Toast."],"source":"server"}"#.utf8))
expect(pOldRecipe.requestId, nil, "saved: an old row has no request id")
expect(pOldRecipe.picture, nil, "saved: nor a picture")
expect(pOldRecipe.stepPictures.isEmpty, true, "saved: nor step pictures")
expect(try! JSONDecoder().decode(RecipeMenu.self, from: Data(#"{"days":[]}"#.utf8)).requestId, nil, "saved: an old menu has no request id")
var pKept = pOldRecipe
pKept.requestId = "req1"; pKept.picture = RecipePictureSize(width: 1200, height: 896); pKept.stepPictures = [RecipeStepPictureSize(step: 0, width: 1200, height: 800)]
expect(try! JSONDecoder().decode(Recipe.self, from: JSONEncoder().encode(pKept)), pKept, "saved: the local fields round-trip")
let pSneaky = try! JSONDecoder().decode(Recipe.self, from: Data(#"{"title":"x","requestId":"other","picture":{"width":1,"height":1}}"#.utf8)).withoutLocalFields()
expect(pSneaky.requestId, nil, "reply: no request id from a reply")
expect(pSneaky.picture, nil, "reply: no picture from a reply")
// Report
expect(RecipeReporting.reasons(hasPictures: false), [.offensive, .unsafe, .other], "report: no picture reason without pictures")
expect(RecipeReporting.reasons(hasPictures: true), [.offensive, .unsafe, .picture, .other], "report: the picture reason with pictures")
let pTomato = "🍅"
let pCut = RecipeReporting.cutNote(String(repeating: "a", count: 499) + pTomato + "b")
expect(RecipeReporting.noteLength(pCut), 500, "report: cut at 500 code points")
expect(pCut.hasSuffix(pTomato), true, "report: never inside one")
expect(RecipeReporting.noteToSend("  note  "), "note", "report: trimmed")
expect(RecipeReporting.noteToSend("   "), nil, "report: blank is none")
expect(RecipeReporting.cutNote("short"), "short", "report: short kept")
func pFoot(source: RecipeSource = .server, id: String? = "req", available: Bool = true, account: Bool = true, takes: Bool = true, reported: [String] = []) -> RecipeReportFoot {
    RecipeReporting.foot(source: source, requestId: id, available: available, hasAccount: account, serverTakesReports: takes, reported: reported)
}
expect(pFoot(), .available, "foot: available")
expect(pFoot(source: .device), .hidden, "foot: never on a phone-written recipe")
expect(pFoot(id: nil), .hidden, "foot: not on a row saved before request ids")
expect(pFoot(account: false), .hidden, "foot: no account, none made")
expect(pFoot(available: false), .hidden, "foot: no paid route")
expect(pFoot(takes: false), .hidden, "foot: not before acceptsReports")
expect(pFoot(reported: ["req"]), .reported, "foot: reported from here")
expect(pFoot(source: .device, reported: ["req"]), .hidden, "foot: a phone recipe never")
let pMany = (0..<RecipeReporting.remembered).map { "r\($0)" }
let pRemembered = RecipeReporting.remembering(pMany, "new")
expect(pRemembered.count, RecipeReporting.remembered, "report: at most 200 remembered")
expect(pRemembered.first, "r1", "report: the oldest goes first")
expect(pRemembered.last, "new", "report: the new one last")
expect(RecipeReporting.remembering(["a", "b"], "a"), ["b", "a"], "report: once each")
expect(RecipeReporting.wireVersion("2.3.0 (45)"), "2.3.045", "report: version characters the server takes")
expect(RecipeReporting.wireVersion(""), "0", "report: never empty")
let pReportJSON = String(decoding: try! JSONEncoder().encode(ReportRecipeRequest(reportId: "id", requestId: "req", reason: "unsafe", note: nil, app: .init(version: "2.3.0", language: "en"))), as: UTF8.self)
expect(pReportJSON.contains("note"), false, "report: no note key without a note")
expect(pReportJSON.contains(#""platform":"ios""#), true, "report: the platform")

// Recipes screen (RecipeLibrary.swift), first against the shared table Android runs
// (RecipesHomeFixtureTest): shared/src/androidHostTest/fixtures/recipes_home.json.
func lRecipe(_ title: String, _ names: [String], source: RecipeSource = .server, meal: RecipeMealType? = nil) -> Recipe {
    var recipe = Recipe(title: title, summary: "", minutes: 0, servings: 2, difficulty: .easy,
                        ingredients: names.map { RecipeIngredient(amount: "", name: $0, fromPantry: false) }, steps: names.isEmpty ? [] : ["Cook."], source: source)
    recipe.meal = meal
    return recipe
}
func lOwn(_ title: String, found: [String], text: String = "text") -> Recipe {
    var recipe = lRecipe(title, [], source: .own)
    recipe.own = OwnRecipeText(text: text, ingredients: found)
    return recipe
}
let fixturePath = ProcessInfo.processInfo.environment["RECIPES_HOME_FIXTURE"] ?? "shared/src/androidHostTest/fixtures/recipes_home.json"
if let data = FileManager.default.contents(atPath: fixturePath),
   let root = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] {
    func list(_ key: String) -> [[String: Any]] { root[key] as? [[String: Any]] ?? [] }
    func textOf(_ o: [String: Any], _ plain: String, _ repeatKey: String) -> String? {
        if let s = o[plain] as? String { return s }
        if let r = o[repeatKey] as? [Any], let s = r[0] as? String, let n = r[1] as? Int { return String(repeating: s, count: n) }
        return nil
    }
    for c in list("fold") { expect(RecipeLibrary.folded(c["in"] as! String), c["out"] as! String, "fixture fold: \(c["in"]!)") }
    for c in list("namesMatch") {
        let a = c["ingredient"] as! String, b = c["item"] as! String
        expect(RecipeLibrary.sameFood(a, b), c["match"] as! Bool, "fixture namesMatch: \(a) ~ \(b)")
    }
    for c in list("findIngredients") {
        expect(IngredientFinder.find(c["text"] as! String), c["found"] as! [String], "fixture findIngredients: \(c["name"]!)")
    }
    for (i, c) in list("ownEdits").enumerated() {
        let text = c["text"] as! String
        var edits = OwnIngredientEdits()
        for step in c["steps"] as! [[String]] {
            edits = step[0] == "remove" ? edits.removing(step[1]) : edits.adding(step[1], found: IngredientFinder.find(text))
        }
        expect(edits.ingredients(text: c["laterText"] as? String ?? text), c["ingredients"] as! [String], "fixture ownEdits \(i)")
    }
    func savedOf(_ o: [String: Any]) -> SavedRecipe {
        let id = o["id"] as! String
        let at = Date(timeIntervalSince1970: Double(o["createdAt"] as? Int ?? 0))
        let favorite = o["favorite"] as? Bool ?? false
        if o["menu"] as? Bool == true { return SavedRecipe(id: id, createdAt: at, content: .menu(RecipeMenu(days: [])), isFavorite: favorite) }
        var recipe: Recipe
        if let own = o["own"] as? [String: Any] {
            recipe = lOwn(o["title"] as! String, found: own["ingredients"] as! [String], text: own["text"] as! String)
        } else {
            recipe = lRecipe(o["title"] as! String, [])
            recipe.steps = ["a"]
            recipe.ingredients = (o["ingredients"] as! [[String: Any]]).map { i in
                let name = i["name"] as! String
                var ingredient = RecipeIngredient(amount: "", name: name, fromPantry: false)
                if i["staple"] as? Bool == true { ingredient.stapleName = name }
                return ingredient
            }
        }
        return SavedRecipe(id: id, createdAt: at, content: .recipe(recipe), isFavorite: favorite)
    }
    struct FItem { let id: String; let name: String; let days: Int }
    if let s = root["suggestions"] as? [String: Any] {
        let items = (s["items"] as! [[String: Any]]).map { FItem(id: $0["id"] as! String, name: $0["name"] as! String, days: $0["days"] as! Int) }
        let saved = (s["saved"] as! [[String: Any]]).map(savedOf)
        let got = RecipeLibrary.suggestions(saved, pantry: items, name: \.name, daysLeft: \.days, staples: s["staples"] as! [String])
        let expected = (s["expected"] as! [[String: Any]]).map { "\($0["id"]!) \($0["matched"]!)/\($0["total"]!) \($0["soonest"]!)" }
        expect(got.map { "\($0.entry.id) \($0.atHome)/\($0.total) \($0.soonest.id)" }, expected, "fixture suggestions")
    }
    if let s = root["search"] as? [String: Any] {
        let saved = (s["saved"] as! [[String: Any]]).map(savedOf)
        for c in s["cases"] as! [[String: Any]] {
            let q = c["query"] as! String
            expect(saved.filter { RecipeLibrary.matches($0, query: q, title: $0.recipe?.title ?? "") }.map(\.id), c["ids"] as! [String], "fixture search: \(q)")
        }
    }
    for c in list("wish") {
        let raw = textOf(c, "raw", "rawRepeat")!
        expect(RecipeWish.toSend(raw), textOf(c, "wire", "wireRepeat"), "fixture wish: \(raw.prefix(20))")
        expect(RecipeWish.counter(raw), c["counter"] as? String, "fixture wish counter: \(raw.prefix(20))")
    }
    for c in list("wishServer") {
        expect(RecipeWish.serverOffered(
            canWrite: c["canWrite"] as! Bool,
            takesWish: c["takesWish"] as! Bool,
            hasTicks: c["hasTicks"] as? Bool ?? true,
            takesWithoutItems: c["takesWithoutItems"] as? Bool ?? false
        ), c["offered"] as! Bool, "fixture wishServer: \(c)")
    }
    for c in list("wishIdea") {
        expect(RecipeWish.ideaIndex(seed: c["seed"] as! Int, count: c["count"] as! Int), c["expected"] as! Int, "fixture wishIdea: \(c)")
    }
    if let s = root["ownMarks"] as? [String: Any] {
        let names = s["items"] as! [String], staples = s["staples"] as! [String]
        for c in s["cases"] as! [[String: Any]] {
            expect(OwnRecipeMarks.isAtHome(c["name"] as! String, pantryNames: names, staples: staples), c["atHome"] as! Bool, "fixture ownMarks: \(c["name"]!)")
        }
    }
    if let s = root["livePastDate"] as? [String: Any] {
        let items = (s["items"] as! [[String: Any]]).map { RecipeLibrary.HomeItem(name: $0["name"] as! String, daysLeft: $0["days"] as! Int) }
        let staples = s["staples"] as! [String]
        func pairs(_ list: [PastDateItem]) -> [String] { list.map { "\($0.name) \($0.daysOver)" } }
        func expected(_ any: Any?) -> [String] { (any as! [[Any]]).map { "\($0[0] as! String) \($0[1] as! Int)" } }
        for r in s["recipes"] as! [[String: Any]] {
            var recipe: Recipe
            if let own = r["own"] as? [String: Any] {
                recipe = lOwn("x", found: own["ingredients"] as! [String], text: own["text"] as! String)
            } else {
                recipe = lRecipe("x", [])
                recipe.steps = ["a"]
                recipe.ingredients = (r["ingredients"] as! [[String: Any]]).map { i in
                    var ingredient = RecipeIngredient(amount: "", name: i["name"] as! String, fromPantry: false)
                    if i["staple"] as? Bool == true { ingredient.stapleName = ingredient.name }
                    return ingredient
                }
            }
            recipe.pastDate = ((r["storedPastDate"] as? [[Any]]) ?? []).map { PastDateItem(name: $0[0] as! String, daysOver: $0[1] as! Int) }
            expect(pairs(recipe.withLivePastDate(items, staples: staples).pastDate), expected(r["expected"]), "fixture livePastDate: \(r["name"]!)")
        }
        // Just arrived: the stored warning on a written one; an own or imported one has none stored.
        let milk = [RecipeLibrary.HomeItem(name: "Milk", daysLeft: -1)]
        var written = lRecipe("x", ["milk"])
        written.pastDate = [PastDateItem(name: "Ham", daysOver: 2)]
        expect(pairs(written.withShownPastDate(justWritten: true, milk, staples: []).pastDate), ["Ham 2"], "just written: the stored warning")
        expect(pairs(written.withShownPastDate(justWritten: false, milk, staples: []).pastDate), ["Milk 1"], "opened later: live")
        expect(pairs(lRecipe("x", ["milk"], source: .imported).withShownPastDate(justWritten: true, milk, staples: []).pastDate), ["Milk 1"], "just imported: live")
        expect(pairs(lOwn("x", found: ["milk"]).withShownPastDate(justWritten: true, milk, staples: []).pastDate), ["Milk 1"], "own just saved: live")
        if let m = s["menu"] as? [String: Any] {
            let courses: [RecipeCourse] = [.main, .starter, .dessert]
            let menu = RecipeMenu(days: (m["days"] as! [[[String]]]).enumerated().map { index, dishes in
                RecipeMenuDay(date: "2026-12-0\(index + 1)", uses: [], courses: dishes.enumerated().map { c, names in
                    RecipeMenuCourse(course: courses[c % 3], recipe: lRecipe("d\(index)\(c)", names))
                })
            })
            let live = menu.withLivePastDate(items, staples: staples)
            expect(live.days.map { pairs($0.pastDateShare) }, (m["expectedDays"] as! [Any]).map(expected), "fixture livePastDate: menu days")
            expect(pairs(live.pastDate), expected(m["expectedMenu"]), "fixture livePastDate: menu")
        }
    }
    for key in ["fold", "namesMatch", "findIngredients", "ownEdits", "wish", "wishServer", "wishIdea"] where list(key).isEmpty {
        expect(key, "", "fixture: \(key) has cases")
    }
} else {
    print("recipes_home.json not found at \(fixturePath)")
    failures += 1
}

// The same rules, beyond the table.
expect(RecipeLibrary.folded("Rødløk"), "rødløk", "lib: ø is a letter of its own")
expect(RecipeLibrary.sameFood("Pea", "Peanut butter"), false, "lib: not inside a word")
expect(RecipeLibrary.sameFood("Яйцо", "яйца"), true, "lib: ru ending swap")
expect(RecipeLibrary.sameName("Leeks", "leek"), true, "lib: same name")
expect(RecipeLibrary.sameName("Cream", "Sour cream"), false, "lib: not the same name")
expect(RecipeLibrary.indexNames(of: lRecipe("a", ["Leeks, thinly sliced", "Salt, pepper", "leek", "Water"])), ["Leeks", "Salt", "Pepper", "Leek"], "lib: index names tidied, never water, once by folded name")
expect(RecipeLibrary.indexNames(of: lOwn("o", found: ["Leeks", "Cream"])), ["Leeks", "Cream"], "lib: an own recipe shown as text by its found list")
expect(RecipeLibrary.cut("ab🍅c", max: 3), "ab🍅", "lib: cut by code points")
let lTabs = SavedList.tabs([
    SavedRecipe(content: .recipe(lRecipe("x", ["a"], meal: .dinner))),
    SavedRecipe(content: .recipe(lOwn("o", found: []))),
    SavedRecipe(content: .menu(RecipeMenu(days: []))),
])
expect(lTabs, [.all, .meal(.dinner), .own, .menus], "lib: the own tab after the meals, before Menus")
_ = IngredientFinder.find("\u{0}\n-\n•\n1.\n(\n½")
expect(IngredientFinder.find((0..<60).map { i in "- " + String(UnicodeScalar(UInt8(65 + i % 26))) + String(repeating: "q", count: i / 26 + 1) }.joined(separator: "\n")).count, 40, "finder: at most 40")
expect(IngredientFinder.cleaned("  Baby   spinach "), "Baby spinach", "finder: a typed name")
expect(IngredientFinder.cleaned("   "), nil, "finder: nothing typed")
expect(OwnRecipeText.canSave(name: " ", text: "x"), false, "own: a name is needed")
expect(OwnRecipeText.canSave(name: "x", text: "y"), true, "own: name and text")
// The text's counter, in code points as the cap is (Android: OwnRecipeScreen's `counter`).
expect(OwnRecipeText.counter(String(repeating: "a", count: 8_999)), nil, "own: no counter under 9,000")
expect(OwnRecipeText.counter(String(repeating: "a", count: 9_000)), "9000 / 10000", "own: the counter from 9,000")
expect(OwnRecipeText.counter(RecipeLibrary.cut(String(repeating: "a", count: 11_400), max: OwnRecipeText.maxText)), "10000 / 10000", "own: a long paste reads as full")
expect(OwnRecipeText.counter(String(repeating: "e\u{301}", count: 4_500)), "9000 / 10000", "own: code points are counted, not characters")
// The payload: Android's shape, "own": {text, ingredients, removed, added, tidied}.
let lMade = OwnRecipeText.recipe(name: "  Gran's   pie ", meal: .any, text: " - 2 leeks\n- cream\n", edits: OwnIngredientEdits(removed: ["Cream"], added: ["Bacon"]))
expect(lMade.title, "Gran's pie", "own: the name tidied")
expect(lMade.meal, nil, "own: Any is no meal")
expect(lMade.own, OwnRecipeText(text: "- 2 leeks\n- cream", ingredients: ["Leeks", "Bacon"], removed: ["Cream"], added: ["Bacon"], tidied: false), "own: what is kept")
let lOwnJSON = String(decoding: try! JSONEncoder().encode(lMade), as: UTF8.self)
expect(lOwnJSON.contains(#""source":"own""#) && lOwnJSON.contains(#""own":{"#), true, "own: the payload's shape")
expect(try! JSONDecoder().decode(Recipe.self, from: Data(lOwnJSON.utf8)).own, lMade.own, "own: payload round trip")
let lAndroidOwn = try! JSONDecoder().decode(Recipe.self, from: Data(#"{"title":"x","source":"own","own":{"text":"t","ingredients":["a"],"tidied":true},"ingredients":[{"amount":"","name":"a","fromPantry":false}],"steps":["s"]}"#.utf8))
expect(lAndroidOwn.isTidied && lAndroidOwn.own?.removed == [], true, "own: Android's payload reads")
expect(String(decoding: try! JSONEncoder().encode(lRecipe("x", ["a"])), as: UTF8.self).contains("own"), false, "own: nothing extra in other payloads")
let lSneakyOwn = try! JSONDecoder().decode(Recipe.self, from: Data(#"{"title":"x","source":"own","own":{"text":"t"}}"#.utf8)).withoutLocalFields()
expect(lSneakyOwn.isOwn || lSneakyOwn.own != nil, false, "own: never from a reply")
expect(pFoot(source: .own), .hidden, "foot: never on an own recipe")
// Tidy: kept only when faithful to the text.
let lTidyText = "- 2 leeks\n- 200 g cream\nFry the leeks. Add the cream and simmer."
var lLaid = lRecipe("", [], source: .own)
lLaid.ingredients = [RecipeIngredient(amount: "2", name: "Leeks", fromPantry: false), RecipeIngredient(amount: "200 g", name: "Cream", fromPantry: false)]
lLaid.steps = ["Fry the leeks.", "Add the cream and simmer."]
expect(OwnTidy.checked(lLaid, text: lTidyText)?.steps.count, 2, "tidy: a faithful layout is kept")
var lInvented = lLaid
lInvented.ingredients.append(RecipeIngredient(amount: "", name: "Bacon", fromPantry: false))
expect(OwnTidy.checked(lInvented, text: lTidyText) == nil, true, "tidy: an invented ingredient refuses it")
var lAmount = lLaid
lAmount.ingredients[1].amount = "300 g"
expect(OwnTidy.checked(lAmount, text: lTidyText) == nil, true, "tidy: a changed amount refuses it")
var lNoSteps = lLaid
lNoSteps.steps = []
expect(OwnTidy.checked(lNoSteps, text: lTidyText) == nil, true, "tidy: no steps refuses it")
// Own recipe marks
var lTidied = lRecipe("t", ["3 leeks", "Water", "Salt, pepper", "Flour"], source: .own)
lTidied.ingredients[0].name = "Leeks"
let lMarked = OwnRecipeMarks.marked(lTidied, pantryNames: ["Leek", "Salt"], staples: ["Salt"])
expect(lMarked.ingredients.map(\.fromPantry), [true, false, false, false], "marks: at home, never water or a staple")
expect(OwnRecipeMarks.marked(lRecipe("s", ["Leeks"]), pantryNames: ["Leek"], staples: []).ingredients[0].fromPantry, false, "marks: only own recipes")
// The wish
expect(RecipeWish.toSend("  Something warm,\n\n  no   oven\t "), "Something warm, no oven", "wish: whitespace folded and trimmed")
expect(RecipeWish.toSend(" \u{200B}\n\t "), nil, "wish: blank is never sent")
expect(RecipeWish.toSend(String(repeating: "a ", count: 400))?.unicodeScalars.count, 299, "wish: capped at 300 after folding, never ending in a space")
let wRequest = RecipeRequest(items: [RecipeIngredientInput(name: "Leeks", daysRemaining: 1, expiryText: "")], config: RecipeConfig(), allergens: [], wish: "  warm, no oven ")
let wRecipe = RecipeWire.request(for: wRequest, kind: .recipe, courses: 2, requestID: UUID())!
expect(wRecipe.wish, "warm, no oven", "wish: sent trimmed with a recipe")
expect(RecipeWire.request(for: wRequest, kind: .menu, courses: 2, requestID: UUID())!.wish, nil, "wish: never with a menu")
let wNone = RecipeWire.request(for: RecipeRequest(items: wRequest.items, config: RecipeConfig(), allergens: []), kind: .recipe, courses: 2, requestID: UUID())!
expect(String(decoding: try! JSONEncoder().encode(wNone), as: UTF8.self).contains("wish"), false, "wish: no key without one")
expect(wRecipe.hasSameInputs(as: wNone), false, "wish: part of what the request id is bound to")
// The held request keeps the wish: a retry or a recovery after a relaunch resends it unchanged.
let wHeld = try! JSONDecoder().decode(GenerateRequest.self, from: JSONEncoder().encode(wRecipe))
expect(wHeld.wish, "warm, no oven", "wish: kept with the stored request")
var wSameAgain = wRecipe
wSameAgain.requestId = UUID().uuidString
// A held request is sent again only with the consent given and the same allergens as in Settings.
do {
    let yes = AllergenConsentRecord(agreed: true, at: Date(), version: AllergenConsent.version)
    let no = AllergenConsentRecord(agreed: false, at: Date(), version: AllergenConsent.version)
    let old = AllergenConsentRecord(agreed: true, at: Date(), version: AllergenConsent.version - 1)
    expect(AllergenConsent.stands(sent: ["peanuts", "Milk"], now: ["milk", " Peanuts ", ""], record: yes), true, "allergens stand: the same list")
    expect(AllergenConsent.stands(sent: ["peanuts"], now: ["peanuts"], record: no), false, "allergens stand: consent withdrawn")
    expect(AllergenConsent.stands(sent: ["peanuts"], now: ["peanuts"], record: nil), false, "allergens stand: never agreed")
    expect(AllergenConsent.stands(sent: ["peanuts"], now: ["peanuts"], record: old), false, "allergens stand: agreed to an older wording")
    expect(AllergenConsent.stands(sent: ["peanuts"], now: [String](), record: yes), false, "allergens stand: taken off the list")
    expect(AllergenConsent.stands(sent: ["peanuts"], now: ["peanuts", "milk"], record: yes), false, "allergens stand: one added")
    expect(AllergenConsent.stands(sent: [], now: ["milk"], record: yes), false, "allergens stand: the first one added")
    expect(AllergenConsent.stands(sent: [], now: [String](), record: nil), true, "allergens stand: none, no consent needed")
    expect(AllergenConsent.stands(sent: [], now: ["\u{1F95C}"], record: yes), false, "allergens stand: one that can't be sent")
}
// "Try again" after a change (RecipeWire.heldGoesOn / heldRetry): the same request only while the screen asks for it.
var wNextDay = wSameAgain
wNextDay.today = "2030-01-02"
var wOtherItems = wSameAgain
wOtherItems.ingredients.removeLast()
do {
    func ask(_ request: RecipeRequest = wRequest, kind: RecipeKind = .recipe, courses: Int = 2, days: Int = 3, pictures: RecipePictureLevel = .none) -> RecipeAsk {
        RecipeAsk(request, kind: kind, courses: courses, days: days, taste: [:], pictures: pictures)
    }
    var other = wRequest
    other.wish = "something else"
    let asked = ask()
    expect(RecipeWire.heldGoesOn(wHeld, askedHere: asked, now: ask(), fresh: wNextDay), true, "try again: unchanged, another day")
    expect(RecipeWire.heldGoesOn(wHeld, askedHere: asked, now: ask(other), fresh: wNone), false, "try again: another wish is a new request")
    expect(RecipeWire.heldGoesOn(wHeld, askedHere: asked, now: ask(pictures: .dish), fresh: wOtherItems), false, "try again: an item unticked is a new request")
    expect(RecipeWire.heldGoesOn(wHeld, askedHere: asked, now: ask(other), fresh: nil), false, "try again: nothing that can be sent is a change")
    expect(ask(kind: .menu, days: 2) == ask(kind: .menu), false, "try again: other days are a change")
    expect(ask(days: 2) == ask(), true, "try again: a menu's days say nothing of a recipe")
    // The held request's own sparks lower the balance, and with it the pictures that could be sent now.
    var dish = wHeld
    dish.image = .dish
    var steps = wHeld
    steps.image = .steps
    let steppy = ask(pictures: .steps)
    expect(RecipeWire.heldGoesOn(steps, askedHere: steppy, now: steppy, fresh: wSameAgain), true, "try again: a lower balance is no change")
    expect(RecipeWire.heldGoesOn(steps, askedHere: steppy, now: ask(pictures: .dish), fresh: wSameAgain), false, "try again: fewer pictures chosen is a change")
    expect(RecipeWire.heldGoesOn(steps, askedHere: nil, now: steppy, fresh: dish), true, "an earlier run's: a lower balance is no change")
    expect(RecipeWire.heldGoesOn(steps, askedHere: nil, now: ask(pictures: .dish), fresh: dish), false, "an earlier run's: more pictures than chosen now")
    expect(RecipeWire.heldGoesOn(steps, askedHere: nil, now: steppy, fresh: wOtherItems), false, "an earlier run's: other items")

    func retry(_ held: GenerateRequest, thisRun: Bool = true, onWish: Bool = false, wish: String? = nil, goesOn: Bool = false, canAsk: Bool = true) -> RecipeWire.HeldRetry {
        RecipeWire.heldRetry(held, askedThisRun: thisRun, onWish: onWish, wish: wish, goesOn: goesOn, canAsk: canAsk)
    }
    expect(retry(wNone, thisRun: false), .resume, "retry: after a relaunch the held one goes on")
    expect(retry(wNone, goesOn: true), .resume, "retry: unchanged goes on")
    expect(retry(wNone), .askAnew, "retry: changed asks anew")
    expect(retry(wNone, canAsk: false), .askOnly, "retry: nothing ticked only asks about it")
    expect(retry(wHeld), .resume, "retry: a held wish on the form goes on, whatever the form or the draft says")
    expect(retry(wHeld, onWish: true, wish: "x"), .askAnew, "retry: the wish edited on its screen")
    expect(retry(wHeld, onWish: true), .askOnly, "retry: the wish cleared on its screen")

    // A held request belongs to the account it was sent for.
    expect(RecipeWire.heldFor(sentFor: "a", now: "a"), .mine, "the same account, linked or not: goes on")
    expect(RecipeWire.heldFor(sentFor: "a", now: "b"), .another, "joined into another account: let go, never sent there")
    expect(RecipeWire.heldFor(sentFor: "a", now: nil), .unknown, "no account known yet: kept, nothing asked")
    expect(RecipeWire.heldFor(sentFor: nil, now: "b"), .mine, "held by an older version: as before")
    expect(RecipeWire.heldFor(sentFor: nil, now: nil), .mine, "held by an older version, no account: as before")
    let oldImport = Data(#"{"requestId":"r","photos":2,"language":"en","translate":false,"since":0}"#.utf8)
    expect((try? JSONDecoder().decode(PendingImport.self, from: oldImport)).map { $0.uid == nil }, true, "an import held by an older version is read, for no account")

    // One tap never leads to two paid recipes: what it asks for now waits once the earlier one was written.
    expect(RecipeWire.afterEarlier(.done), .stop, "earlier one written: shown, nothing new sent")
    expect(RecipeWire.afterEarlier(.failed), .sendNew, "earlier one failed: the new one is sent")
    expect(RecipeWire.afterEarlier(nil), .sendNew, "the server never got the earlier one: the new one is sent")
    expect(RecipeWire.afterEarlier(.inProgress), .wait, "still being written: nothing new past it")

    let sent = Date(timeIntervalSince1970: 1_000)
    expect(RecipeWire.mayStillArrive(sentAt: sent, began: sent.addingTimeInterval(55), now: sent.addingTimeInterval(59)), true, "just sent: unknown isn't final")
    expect(RecipeWire.mayStillArrive(sentAt: sent, began: sent, now: sent.addingTimeInterval(60)), false, "a minute on it is")
    expect(RecipeWire.mayStillArrive(sentAt: sent.addingTimeInterval(9_000), began: sent, now: sent.addingTimeInterval(60)), false, "a clock set back: asked for a minute at most")
    expect(RecipeWire.mayStillArrive(sentAt: nil, began: sent, now: sent), false, "every send answered")
    expect([.offline, .server, .appCheckReplayed, nil].allSatisfy(RecipeWire.mayHaveArrived), true, "a lost answer: it may have arrived")
    expect(RecipeWire.mayHaveArrived(.insufficientCredits), false, "a refusal is an answer")
    expect(RecipeWire.refusalMayPass(.insufficientCredits), true, "out of sparks: an earlier send may have taken them")
    expect(RecipeWire.refusalMayPass(.wishRefused), false, "a refused wish is refused each time")
    // What a refusal says of a held request: nothing, when it was only asked about.
    expect(RecipeWire.staysHeld(after: .userDailyLimit, askedOnly: true), true, "asked about: a limit says nothing of it")
    expect(RecipeWire.staysHeld(after: .userDailyLimit, askedOnly: false), false, "sent and refused: let go")
    expect(RecipeWire.staysHeld(after: .unauthenticated, askedOnly: false), true, "App Check: nothing decided")
    expect(RecipeWire.staysHeld(after: .offline, askedOnly: false), true, "a lost answer")
    expect(RecipeWire.staysHeld(after: .accountClosed, askedOnly: true), false, "the account is gone, and it with it")
}

// The same for an import: the photos on the screen against the ones sent.
do {
    let one = Data([1]), two = Data([2]), three = Data([3])
    let held = PendingImport(requestId: "held", photos: 2, language: "en", translate: false, since: Date())
    func same(_ photos: [Data?], staged: [Data]? = [one, two], language: String = "en", translate: Bool = false) -> Bool {
        ImportRules.sameImport(held, staged: staged, photos: photos, language: language, translate: translate)
    }
    expect(same([one, two]), true, "import try again: the same photos")
    expect(same([two, one]), false, "import try again: another order")
    expect(same([two, three]), false, "import try again: one swapped")
    expect(same([one, two, three]), false, "import try again: one added")
    expect(same([one, nil]), false, "import try again: a file gone")
    expect(same([one, two], staged: nil), false, "import try again: the staged copy withheld")
    expect(same([one, two], language: "de"), false, "import try again: another language")
    expect(same([one, two], translate: true), false, "import try again: translated now")
    expect(ImportRules.removalWithholds(staged: [one, two], removed: one), true, "import: a sent photo removed is never uploaded again")
    expect(ImportRules.removalWithholds(staged: [one, two], removed: three), false, "import: one that wasn't sent changes nothing")
    expect(ImportRules.removalWithholds(staged: [one, two], removed: nil), true, "import: unsure is withheld")
    expect(ImportRules.removalWithholds(staged: nil, removed: one), true, "import: staged copies that can't be read are withheld")
}
expect(RecipeWire.clearsWishFlag(after: .invalidRequest, request: wRecipe), true, "wish: INVALID_REQUEST clears the flag")
expect(RecipeWire.clearsWishFlag(after: .invalidRequest, request: wNone), false, "wish: not without one")
expect(RecipeWire.clearsWishFlag(after: .refusedName(field: "ingredients[0].name"), request: wRecipe), false, "wish: a refused name is not a rollback")
expect(RecipeServerError.from(code: "invalid-argument", reason: "WISH_REFUSED", field: "wish"), .wishRefused, "wish: WISH_REFUSED (with field wish)")
expect(RecipeWire.clearsWishFlag(after: .wishRefused, request: wRecipe), false, "wish: WISH_REFUSED keeps the flag")
expect(RecipeServerError.wishRefused.isRetryableWithSameID, false, "wish: WISH_REFUSED takes a new request id")
expect(RecipeWish.serverOffered(canWrite: true, takesWish: false), false, "wish: without acceptsWish the server isn't offered")
expect(RecipeWish.serverOffered(canWrite: true, takesWish: true), true, "wish: the server with acceptsWish")
expect(RecipeWish.serverOffered(canWrite: false, takesWish: true), false, "wish: not without sparks")
expect(RecipeWish.cut("  " + String(repeating: "a", count: 299) + "🍅🍅").unicodeScalars.count, 300, "wish: the field drops leading spaces, then 300")
expect(RecipeWish.onDeviceLine(" warm ").hasSuffix("below): warm"), true, "wish: the phone's model's line")
// A wish with nothing ticked: only to a server that said acceptsWishWithoutItems.
expect(RecipeWish.serverOffered(canWrite: true, takesWish: true, hasTicks: false, takesWithoutItems: false), false, "wish: nothing ticked needs acceptsWishWithoutItems")
expect(RecipeWish.serverOffered(canWrite: true, takesWish: true, hasTicks: false, takesWithoutItems: true), true, "wish: nothing ticked with acceptsWishWithoutItems")
expect(RecipeWish.serverOffered(canWrite: true, takesWish: false, hasTicks: false, takesWithoutItems: true), false, "wish: acceptsWishWithoutItems alone is not enough")
expect(RecipeWish.serverOffered(canWrite: true, takesWish: true, hasTicks: true, takesWithoutItems: false), true, "wish: ticked items need no new flag")
let wEmptyRequest = RecipeRequest(items: [], config: RecipeConfig(), allergens: [],
    otherItems: [RecipeIngredientInput(name: "Rice", daysRemaining: 9, expiryText: "")], staples: ["Salt"], wish: "warm soup")
let wEmpty = RecipeWire.request(for: wEmptyRequest, kind: .recipe, courses: 2, requestID: UUID(), withOptional: true, withStaples: true)!
expect(wEmpty.ingredients.isEmpty, true, "wish without items: ingredients: []")
expect(wEmpty.wish, "warm soup", "wish without items: the wish is sent")
expect(wEmpty.optionalIngredients?.map(\.name), ["Rice"], "wish without items: Send all's items as optional ones")
expect(wEmpty.staples, ["Salt"], "wish without items: staples as always")
expect(RecipeWire.clearsWishWithoutItemsFlag(after: .invalidRequest, request: wEmpty), true, "wish without items: INVALID_REQUEST clears the new flag")
expect(RecipeWire.clearsWishFlag(after: .invalidRequest, request: wEmpty), false, "wish without items: acceptsWish stays")
expect(RecipeWire.clearsWishWithoutItemsFlag(after: .invalidRequest, request: wRecipe), false, "wish with items: not the new flag")
expect(RecipeWire.clearsWishWithoutItemsFlag(after: .invalidRequest, request: wNone), false, "no wish: not the new flag")
expect(RecipeWire.clearsWishWithoutItemsFlag(after: .wishRefused, request: wEmpty), false, "wish without items: WISH_REFUSED keeps the flag")
expect(RecipeWish.onDeviceOpening(" warm soup "), "Write one home-cooking recipe for this wish: warm soup\nIt is a wish, not a rule: keep to every rule below.", "wish without items: the phone's model's opening")
// The field's example idea: any seed, negative too, lands in range; no ideas is 0.
expect(RecipeWish.ideaIndex(seed: 13, count: 10), 3, "wish idea: seed mod count")
expect(RecipeWish.ideaIndex(seed: -1, count: 10), 9, "wish idea: a negative seed")
expect(RecipeWish.ideaIndex(seed: 5, count: 0), 0, "wish idea: no ideas")

// Import from photos (RecipeImport.swift) against the shared table Android runs
// (RecipeImportFixtureTest): shared/src/androidHostTest/fixtures/recipe_import.json.
let importFixturePath = ProcessInfo.processInfo.environment["RECIPE_IMPORT_FIXTURE"] ?? "shared/src/androidHostTest/fixtures/recipe_import.json"
if let data = FileManager.default.contents(atPath: importFixturePath),
   let root = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] {
    func list(_ key: String) -> [[String: Any]] { root[key] as? [[String: Any]] ?? [] }
    func int(_ any: Any?) -> Int? { (any as? NSNumber).flatMap { CFGetTypeID($0) == CFBooleanGetTypeID() ? nil : $0.intValue } }
    func terms(_ o: [String: Any]) -> ImportTerms? { int(o["cost"]).map { ImportTerms(maxImages: ImportRules.defaultMaxImages, cost: $0) } }
    func name(_ action: ImportAction?) -> String? {
        switch action {
        case .server?: return "SERVER"
        case .device?: return "DEVICE"
        case .buy?: return "BUY"
        case .writeOwn?: return "WRITE_OWN"
        case nil: return nil
        }
    }
    for (i, o) in list("importActions").enumerated() {
        let actions = ImportRules.actions(paidAvailable: o["paid"] as! Bool, terms: terms(o), balance: int(o["balance"])!,
                                          blocked: o["issue"] is String, deviceReady: o["device"] as! Bool, canBuy: o["canBuy"] as! Bool)
        expect(name(actions.primary), o["primary"] as? String, "import fixture actions \(i): primary")
        expect(actions.secondary.map { name($0)! }, o["secondary"] as! [String], "import fixture actions \(i): secondary")
        expect(actions.tooFew, o["tooFew"] as! Bool, "import fixture actions \(i): tooFew")
    }
    for (i, o) in list("importEntry").enumerated() {
        let entry = ImportRules.entry(paidAvailable: o["paid"] as! Bool, terms: terms(o), deviceReady: o["device"] as! Bool)
        let names: [ImportEntry: String] = [.hidden: "HIDDEN", .server: "SERVER", .deviceOnly: "DEVICE_ONLY"]
        expect(names[entry], o["out"] as? String, "import fixture entry \(i)")
    }
    for (i, o) in list("maxImportImages").enumerated() {
        // Each "in" decoded as a reply's field would be.
        let json = try! JSONSerialization.data(withJSONObject: ["v": o["in"] ?? NSNull()])
        struct Holder: Decodable { var v: WireMaxImportImages? }
        let got = (try? JSONDecoder().decode(Holder.self, from: json))?.v?.value
        expect(got, int(o["out"]), "import fixture maxImportImages \(i): \(String(describing: o["in"]))")
    }
    for (i, o) in list("unreadImages").enumerated() {
        let json = try! JSONSerialization.data(withJSONObject: ["v": o["in"] ?? NSNull()])
        struct Holder: Decodable { var v: WireIndexList? }
        let raw = (try? JSONDecoder().decode(Holder.self, from: json))?.v?.values ?? []
        expect(ImportRules.unreadImages(raw, photos: int(o["photos"])!), (o["out"] as! [Any]).map { int($0)! }, "import fixture unreadImages \(i)")
    }
    let failureNames: [String: ImportFailure] = ["NO_RECIPE": .noRecipe, "UNREADABLE": .unreadable, "SEVERAL": .several, "REFUSED": .refused, "FAILED": .failed]
    for o in list("problemOfReply") {
        let got = ImportRules.problem(reason: o["reason"] as? String, unread: (o["unread"] as! [Any]).map { int($0)! }, charged: o["charged"] as! Bool, cost: int(o["cost"])!)
        expect(got, ImportProblem(failure: failureNames[o["failure"] as! String]!, unreadPhotos: (o["unreadPhotos"] as! [Any]).map { int($0)! }, taken: int(o["taken"])!),
               "import fixture problemOfReply \(String(describing: o["reason"]))")
    }
    for (i, o) in list("batch").enumerated() {
        let photos = o["photos"] as! [String]
        let out: [String]
        switch o["op"] as! String {
        case "add": out = ImportBatch.add(photos, o["added"] as! [String], cap: int(o["cap"])!)
        case "remove": out = ImportBatch.remove(photos, at: int(o["index"])!)
        case "moveUp": out = ImportBatch.moveUp(photos, at: int(o["index"])!)
        default: out = ImportBatch.moveDown(photos, at: int(o["index"])!)
        }
        expect(out, o["out"] as! [String], "import fixture batch \(i)")
    }
    for o in list("scaledSize") {
        let size = ImportRules.scaledSize(width: int(o["width"])!, height: int(o["height"])!)
        expect([size.width, size.height], (o["out"] as! [Any]).map { int($0)! }, "import fixture scaledSize \(o["width"]!)x\(o["height"]!)")
    }
    for o in list("photoBudget") {
        expect(ImportRules.photoBudget(cap: int(o["cap"])!), int(o["out"])!, "import fixture photoBudget \(o["cap"]!)")
    }
    for o in list("guessLanguage") {
        expect(ImportRules.guessLanguage(o["text"] as! String), o["out"] as? String, "import fixture guessLanguage: \(o["text"]!)")
    }
    for (i, o) in list("deviceReadsLanguage").enumerated() {
        let supports = Set(o["supports"] as! [String])
        expect(ImportRules.deviceReads(language: o["language"] as? String, recipeLanguage: o["recipeLanguage"] as! String, translate: o["translate"] as! Bool, supports: supports.contains),
               o["out"] as! Bool, "import fixture deviceReadsLanguage \(i)")
    }
    for (i, o) in list("parseRead").enumerated() {
        let photos = int(o["photos"])!
        let recipe = ImportRules.parseRead(o["reply"] as! String, text: o["text"] as! String, photos: photos)
        if let title = o["title"] as? String {
            expect(recipe?.title, title, "import fixture parseRead \(i): title")
            expect(recipe?.ingredients.count, int(o["ingredients"]), "import fixture parseRead \(i): ingredients")
            expect(recipe?.steps.count, int(o["steps"]), "import fixture parseRead \(i): steps")
            expect(recipe?.source, .imported, "import fixture parseRead \(i): source")
            expect(recipe?.imported, ImportedFrom(photos: photos, onDevice: true), "import fixture parseRead \(i): imported")
        } else {
            expect(recipe == nil, true, "import fixture parseRead \(i): refused")
        }
    }
    // With "text" the import after Edit: the person's own text, laid out when it also has "ingredients".
    for o in list("allergenMatches") {
        func names(_ key: String) -> [String] { o[key] as? [String] ?? [] }
        let rows = lRecipe("Pie", names("ingredients"))
        var recipe = rows
        if let text = o["text"] as? String {
            recipe = OwnRecipeText.recipe(name: "Pie", meal: nil, text: text, edits: OwnIngredientEdits(removed: names("removed"), added: names("added")), tidied: o["ingredients"] == nil ? nil : rows)
        }
        expect(ImportRules.allergenMatches(recipe, allergens: names("allergens")), names("out"), "import fixture allergenMatches: \(o["about"]!)")
    }
    for key in ["importActions", "importEntry", "maxImportImages", "unreadImages", "problemOfReply", "batch", "scaledSize", "photoBudget", "guessLanguage", "deviceReadsLanguage", "parseRead", "allergenMatches"] where list(key).isEmpty {
        expect(key, "", "import fixture: \(key) has cases")
    }
} else {
    print("recipe_import.json not found at \(importFixturePath)")
    failures += 1
}

// Import, beyond the table.
expect(ImportRules.terms(accepts: true, maxImages: nil, cost: 2), ImportTerms(maxImages: 6, cost: 2), "import: the cap defaults to 6")
expect(ImportRules.terms(accepts: true, maxImages: 4, cost: nil), nil, "import: no price, no server reader")
expect(ImportRules.terms(accepts: false, maxImages: 4, cost: 2), nil, "import: no flag, no server reader")
let iNow = Date(timeIntervalSince1970: 1_000_000)
expect(ImportOfferAnswer(accepts: true, maxImages: 3, cost: 2, receivedAt: iNow).terms(now: iNow.addingTimeInterval(3600)), ImportTerms(maxImages: 3, cost: 2), "import: a fresh offer")
expect(ImportOfferAnswer(accepts: true, maxImages: 3, cost: 2, receivedAt: iNow).terms(now: iNow.addingTimeInterval(25 * 3600)), nil, "import: an offer older than a day")
expect(ImportRules.problem(of: .importTooLarge), ImportProblem(failure: .tooLarge), "import: IMPORT_TOO_LARGE")
expect(ImportRules.problem(of: .importUnavailable), ImportProblem(failure: .unavailable), "import: IMPORT_UNAVAILABLE")
expect(ImportRules.problem(of: .unknownRequest), ImportProblem(failure: .uploadFailed), "import: never reached")
expect(ImportRules.problem(of: .offline), nil, "import: offline is the route's own")
expect(ImportRules.problem(of: .insufficientCredits), nil, "import: out of sparks opens the packs")
expect(RecipeServerError.from(code: "failed-precondition", reason: "IMPORT_UNAVAILABLE"), .importUnavailable, "import: the reason read")
expect(RecipeServerError.from(code: "invalid-argument", reason: "IMPORT_TOO_LARGE"), .importTooLarge, "import: the reason read (too large)")
expect(ImportProblem(failure: .failed, taken: 0).canRetry, true, "import: a failure that took nothing can be retried")
expect(ImportProblem(failure: .failed, taken: 2).canRetry, false, "import: not one that took sparks")
expect(ImportProblem(failure: .unreadable).isCallout, true, "import: unreadable is a callout")
expect(ImportProblem(failure: .busy).isCallout, false, "import: busy is a snackbar")
expect(ImportRules.sourceLanguage(" DE "), "de", "import: source language")
expect(ImportRules.sourceLanguage("deu"), nil, "import: only two letters")
expect(ImportRules.photoNumbers([0, 2]), "1, 3", "import: photo numbers")
var iRecipe = lRecipe("Pie", ["Leeks", "Peanut butter", "Wheat flour"])
iRecipe.ingredients[1].amount = "2 tbsp"
iRecipe.imported = ImportedFrom(photos: 2)
expect(ImportRules.hasBlankAmounts(iRecipe), true, "import: blank amounts")
expect(ImportRules.hasBlankAmounts(lRecipe("x", ["a"])), false, "import: only on imports")
expect(ImportRules.allergenMatches(iRecipe, allergens: ["peanut", "Peanut", "milk", " wheat "]), ["peanut", "wheat"], "import: allergen matches, once, in order")
expect(ImportRules.checkOffers(ImportActions(primary: .device, secondary: [.buy])).server, false, "import: Check offers no server without one")
expect(ImportRules.checkOffers(ImportActions(primary: .server, secondary: [.device])).server, true, "import: Check offers the server")
expect(ImportRules.fitsLimits([4 * 1024 * 1024, 1]), true, "import: limits")
expect(ImportRules.fitsLimits([4 * 1024 * 1024 + 1]), false, "import: one photo over 4 MiB")
expect(ImportRules.fitsLimits([0]), false, "import: an empty photo")
expect(ImportBatch.canRead(count: 0, cap: 6), false, "import: nothing to read")
expect(ImportBatch.canRead(count: 6, cap: 6), true, "import: a full tray")
expect(ImportBatch.canRead(count: 7, cap: 6), false, "import: over the cap")
expect(ImportRules.fallbackTitle("\n 12 \n  Gran's pie \nmore"), "Gran's pie", "import: the first line with a letter")
expect(ImportRules.readPrompt("x").contains("into JSON.\nThis is copying only"), true, "import: the text prompt as Android's")
let iText = ImportRules.recipeAsText(iRecipe, ingredientsHeading: "Ingredients", methodHeading: "Method")
expect(iText, "Ingredients\nLeeks\n2 tbsp Peanut butter\nWheat flour\n\nMethod\n1. Cook.", "import: the recipe as text")
// The payload: Android's shape, "source":"imported" and "imported": {...}; never from a reply.
var iSaved = iRecipe
iSaved.source = .imported
iSaved.imported = ImportedFrom(photos: 3, sourceLanguage: "de", translated: true, unreadPhotos: [1], thumbnail: RecipePictureSize(width: 256, height: 256))
let iJSON = String(decoding: try! JSONEncoder().encode(iSaved), as: UTF8.self)
expect(iJSON.contains(#""source":"imported""#) && iJSON.contains(#""imported":{"#), true, "import: the payload's shape")
expect(try! JSONDecoder().decode(Recipe.self, from: Data(iJSON.utf8)).imported, iSaved.imported, "import: payload round trip")
let iAndroid = try! JSONDecoder().decode(Recipe.self, from: Data(#"{"title":"x","source":"imported","imported":{"photos":2,"onDevice":true,"thumbnail":{"file":"photo.jpg","width":256,"height":192}},"ingredients":[],"steps":["s"]}"#.utf8))
expect(iAndroid.imported, ImportedFrom(photos: 2, onDevice: true, thumbnail: RecipePictureSize(width: 256, height: 192)), "import: Android's payload reads")
expect(iAndroid.imported?.translatedFrom, nil, "import: no translated fact without translated")
expect(iSaved.imported?.translatedFrom, "de", "import: translated from")
let iSneaky = try! JSONDecoder().decode(Recipe.self, from: Data(iJSON.utf8)).withoutLocalFields()
expect(iSneaky.imported == nil && iSneaky.source == .server, true, "import: never from a reply")
expect(iSaved.isPersons && !iSaved.isOwn, true, "import: the person's, not own")
// Edited into the person's own, once and again: still known as an import's, for the allergen callout.
expect(ImportRules.keptOnEdit(iSaved), ImportedFrom(thumbnail: RecipePictureSize(width: 256, height: 256)), "import: kept on edit")
var iEdited = OwnRecipeText.recipe(name: "Pie", meal: nil, text: "Ingredients\n200 ml milk", edits: OwnIngredientEdits())
expect(ImportRules.keptOnEdit(iEdited), nil, "import: never on one the person wrote")
iEdited.imported = ImportedFrom()
expect(ImportRules.keptOnEdit(iEdited), ImportedFrom(), "import: kept on a second edit, without a thumbnail")
expect(try! JSONDecoder().decode(Recipe.self, from: JSONEncoder().encode(iEdited)).imported, ImportedFrom(), "import: the edited one's payload")
let iOlder = try! JSONDecoder().decode(Recipe.self, from: Data(#"{"title":"x","source":"own","own":{"text":"200 ml milk","ingredients":["Milk"]},"imported":{"thumbnail":{"width":240,"height":240}}}"#.utf8))
expect(ImportRules.allergenMatches(iOlder, allergens: ["milk"]), ["milk"], "import: one edited in an older version warns")
expect(SavedList.tabs([SavedRecipe(content: .recipe(iSaved))]), [.all, .own], "import: under Your own")

// "Show on the big screen" (RecipeCast.swift) against the shared table
// shared/src/androidHostTest/fixtures/recipe_cast.json (RECIPE_CAST_FIXTURE=<path>).
let castFixturePath = ProcessInfo.processInfo.environment["RECIPE_CAST_FIXTURE"] ?? "shared/src/androidHostTest/fixtures/recipe_cast.json"
if let data = FileManager.default.contents(atPath: castFixturePath),
   let root = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] {
    func int(_ any: Any?) -> Int? { (any as? NSNumber).flatMap { CFGetTypeID($0) == CFBooleanGetTypeID() ? nil : $0.intValue } }
    func expand(_ text: String) -> String {
        text.replacingOccurrences(of: "LINE200A", with: String(repeating: "a", count: 200))
            .replacingOccurrences(of: "LINE200B", with: String(repeating: "b", count: 200))
            .replacingOccurrences(of: "LINE100", with: String(repeating: "c", count: 100))
            .replacingOccurrences(of: "SENT250", with: String(repeating: "x", count: 249) + ".")
            .replacingOccurrences(of: "SENT50", with: String(repeating: "y", count: 49) + ".")
            .replacingOccurrences(of: "WORDS500", with: Array(repeating: "lorem", count: 100).joined(separator: " "))
            .replacingOccurrences(of: "WORD400", with: String(repeating: "w", count: 400))
    }
    let limits = root["limits"] as! [String: Any]
    expect(RecipeCast.sideIngredients, int(limits["side"])!, "cast: side limit")
    expect(RecipeCast.overviewIngredients, int(limits["overview"])!, "cast: overview limit")
    expect(RecipeCast.pageChars, int(limits["pageChars"])!, "cast: page limit")
    for case_ in root["decks"] as! [[String: Any]] {
        let name = "cast: " + (case_["name"] as! String)
        let r = case_["recipe"] as! [String: Any]
        let ingredients: [RecipeIngredient]
        if let n = int(r["ingredients"]) {
            ingredients = (0..<n).map { RecipeIngredient(amount: "", name: "Item \($0 + 1)", fromPantry: false) }
        } else {
            ingredients = (r["ingredients"] as! [[String: Any]]).map {
                RecipeIngredient(amount: $0["amount"] as! String, name: $0["name"] as! String, fromPantry: $0["fromPantry"] as! Bool)
            }
        }
        let ownText = (r["ownText"] as? String).map(expand)
        var recipe = Recipe(title: r["title"] as! String, summary: "", minutes: 0, servings: 0, difficulty: .easy,
                            ingredients: ingredients, steps: (r["steps"] as! [String]).map(expand),
                            tip: r["tip"] as? String, source: ownText == nil ? .server : .own)
        if let ownText { recipe.own = OwnRecipeText(text: ownText, tidied: r["tidied"] as? Bool ?? false) }
        let deck = RecipeCast.deck(of: recipe)
        guard let e = case_["expect"] as? [String: Any] else {
            expect(deck == nil, true, name)
            continue
        }
        guard let deck else { expect(false, true, name + ": no deck"); continue }
        if let t = e["title"] as? String { expect(deck.title, t, name + ": title") }
        if let rows = e["ingredients"] as? [[Any]] {
            expect(deck.ingredients, rows.map { RecipeCast.Ingredient(amount: $0[0] as! String, name: $0[1] as! String, atHome: $0[2] as! Bool) }, name + ": ingredients")
        }
        if let s = e["steps"] as? [String] { expect(deck.steps, s.map(expand), name + ": steps") }
        if let l = e["stepLengths"] as? [Any] { expect(deck.steps.map(\.count), l.map { int($0)! }, name + ": lengths") }
        if e.keys.contains("tip") { expect(deck.tip, e["tip"] as? String, name + ": tip") }
        expect(deck.pageCount, int(e["pageCount"])!, name + ": pages")
        expect(deck.numbered, e["numbered"] as! Bool, name + ": numbered")
        if let s = e["side"] as? [Any] { let got = RecipeCast.side(deck); expect([got.shown.count, got.more], s.map { int($0)! }, name + ": side") }
        if let s = e["overview"] as? [Any] { let got = RecipeCast.overview(deck); expect([got.shown.count, got.more], s.map { int($0)! }, name + ": overview") }
    }
    for n in root["navigation"] as! [[String: Any]] {
        let deck = RecipeCast.Deck(title: "T", ingredients: [], steps: (0..<int(n["steps"])!).map { "Step \($0)" }, tip: nil)
        let page = int(n["page"])!
        expect(RecipeCast.next(page, deck), int(n["next"])!, "cast: next from \(page)")
        expect(RecipeCast.previous(page, deck), int(n["previous"])!, "cast: previous from \(page)")
        expect(RecipeCast.pageIn(page, deck), int(n["in"])!, "cast: in from \(page)")
    }
} else {
    print("recipe_cast.json not found at \(castFixturePath)")
    failures += 1
}

// "Your photos" on a saved recipe (Android RecipePhotosTest, the same cases).
func ph(_ id: String) -> RecipePhoto { RecipePhoto(id: id, data: Data(id.utf8)) }
let phRecipe = SavedRecipe(content: .recipe(iRecipe))
expect(RecipePhotos.offered(phRecipe), true, "photos: a saved recipe takes them")
expect(RecipePhotos.offered(SavedRecipe(content: .recipe(iSaved))), true, "photos: an imported one too")
expect(RecipePhotos.offered(sMenu("m", 0)), false, "photos: never a menu")
expect(RecipePhotos.offered(nil), false, "photos: no row")
expect(RecipePhotos.maxCount, 4, "photos: four at most")
expect(RecipePhotos.photoBudget, 3 * 1024 * 1024, "photos: 3 MiB each, as Android's importPhotoBudget(4)")
expect([0, 1, 3, 4, 5].map { RecipePhotos.room(count: $0) }, [4, 3, 1, 0, 0], "photos: the room left")
expect(RecipePhotos.added([], [ph("a"), ph("b")]).map(\.id), ["a", "b"], "photos: added in the order given")
expect(RecipePhotos.added([ph("a")], [ph("a"), ph("b")]).map(\.id), ["a", "b"], "photos: one already there is skipped")
expect(RecipePhotos.added([ph("a"), ph("b"), ph("c")], [ph("d"), ph("e")]).map(\.id), ["a", "b", "c", "d"], "photos: nothing past four")
expect(RecipePhotos.added([ph("a"), ph("b"), ph("c"), ph("d")], [ph("e")]).map(\.id), ["a", "b", "c", "d"], "photos: full stays full")
expect(RecipePhotos.added([], [RecipePhoto(id: "x", data: Data())]).isEmpty, true, "photos: an empty photo is never kept")
let phRemoved = RecipePhotos.removed([ph("a"), ph("b"), ph("c")], id: "b")
expect(phRemoved?.photos.map(\.id), ["a", "c"], "photos: removed")
expect(phRemoved?.removed, RemovedRecipePhoto(photo: ph("b"), index: 1), "photos: what Undo needs")
expect(RecipePhotos.removed([ph("a")], id: "z") == nil, true, "photos: removing one not there")
expect(RecipePhotos.restored([ph("a"), ph("c")], RemovedRecipePhoto(photo: ph("b"), index: 1)).map(\.id), ["a", "b", "c"], "photos: Undo puts it back in its place")
expect(RecipePhotos.restored([ph("a")], RemovedRecipePhoto(photo: ph("b"), index: 3)).map(\.id), ["a", "b"], "photos: last when fewer are there")
expect(RecipePhotos.restored([ph("a"), ph("b")], RemovedRecipePhoto(photo: ph("b"), index: 0)).map(\.id), ["a", "b"], "photos: not twice")
expect(RecipePhotos.restored([ph("a"), ph("c"), ph("d"), ph("e")], RemovedRecipePhoto(photo: ph("b"), index: 1)).map(\.id), ["a", "c", "d", "e"], "photos: not when four are there again")
expect(RecipePhotos.rowThumbnail(photo: Data([1]), picture: Data([2])), Data([1]), "photos: the person's photo wins the row")
expect(RecipePhotos.rowThumbnail(photo: nil, picture: Data([2])), Data([2]), "photos: else the dish or page picture")
expect(RecipePhotos.rowThumbnail(photo: nil, picture: nil), nil, "photos: else the icon")
expect(SavedRecipe(content: .recipe(iRecipe), thumbnail: Data([2]), photoThumbnail: Data([1])).rowThumbnail, Data([1]), "photos: the saved row's thumbnail")
expect(RecipePhotos.viewerIndex(afterRemoving: 1, count: 2), 1, "photos: the viewer stays on the next photo")
expect(RecipePhotos.viewerIndex(afterRemoving: 2, count: 2), 1, "photos: the last removed shows the one before")
expect(RecipePhotos.viewerIndex(afterRemoving: 0, count: 0), nil, "photos: none left closes the viewer")
expect([false, true].map { RecipePhotos.columns(accessibilitySize: $0) }, [4, 2], "photos: four a row, two at large text")
// The photos never go into the payload: the saved recipe's JSON is the same with or without them.
let phEntry = SavedRecipe(content: .recipe(iRecipe), photoThumbnail: Data([1]), photos: [ph("a")])
let phEncoder = JSONEncoder()
phEncoder.outputFormatting = .sortedKeys
expect(try! phEncoder.encode(phEntry.recipe!), try! phEncoder.encode(iRecipe), "photos: never in the payload")

// "Other measures" (KitchenUnits.swift) against Android's table (KitchenUnitsFixtureTest):
// shared/src/androidHostTest/fixtures/kitchen_units.json, the density table generated into both apps
// from it, reading amounts, matching names and what a tap offers in a region and language.
let unitsPath = ProcessInfo.processInfo.environment["KITCHEN_UNITS_FIXTURE"] ?? "shared/src/androidHostTest/fixtures/kitchen_units.json"
if let data = FileManager.default.contents(atPath: unitsPath),
   let root = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] {
    func list(_ key: String) -> [[String: Any]] { root[key] as? [[String: Any]] ?? [] }
    func str(_ v: Any?) -> String? { v as? String }
    let entries = list("densities")
    expect(entries.map { $0["id"] as! String }, KitchenUnits.densities.map(\.id), "units: the generated table's ids")
    for (entry, density) in zip(entries, KitchenUnits.densities) {
        expect((entry["gramsPerMl"] as! NSNumber).doubleValue, density.gramsPerMl, "units: \(density.id) g/ml")
        expect(entry["liquid"] as! Bool, density.liquid, "units: \(density.id) liquid")
        let names = (entry["names"] as! [String: [String]]).sorted { $0.key < $1.key }.flatMap(\.value)
        expect(names, density.names, "units: \(density.id) names")
    }
    var owner: [String: String] = [:]
    for d in KitchenUnits.densities {
        for n in d.names {
            let key = KitchenUnits.nameKey(n)
            expect(key.isEmpty, false, "units: \(n) has words")
            if let other = owner[key], other != d.id { expect(other, d.id, "units: \(n) is one food") }
            owner[key] = d.id
        }
    }
    for c in list("parse") {
        let text = c["in"] as! String
        let p = KitchenUnits.parse(text)
        if let out = c["out"] as? [String: Any] {
            expect(p?.low, (out["low"] as! NSNumber).doubleValue, "units parse low: \(text)")
            expect(p?.high, (out["high"] as? NSNumber)?.doubleValue, "units parse high: \(text)")
            expect(p?.unit.rawValue, out["unit"] as? String, "units parse unit: \(text)")
        } else {
            expect(p == nil, true, "units parse: \(text) is not read")
        }
    }
    for c in list("match") {
        let name = c["name"] as! String
        expect(KitchenUnits.density(for: name)?.id, str(c["id"]), "units match: \(name)")
    }
    for c in list("convert") {
        let label = "\(c["amount"]!) / \(c["name"]!) / \(c["region"]!) / \(c["language"]!)"
        let got = KitchenUnits.convert(c["amount"] as! String, name: c["name"] as! String, context: .init(region: str(c["region"]), language: c["language"] as! String))
        guard let out = c["out"] as? [String: Any] else {
            expect(got == nil, true, "units convert: \(label) not offered")
            continue
        }
        let rows = (out["rows"] as! [[String: Any]]).map { r in
            [r["unit"] as! String, r["text"] as! String, "\(r["approximate"] as! Bool)", "\(r["byWeight"] as! Bool)", str(r["variant"]) ?? "-"]
        }
        expect(got?.rows.map { [$0.unit.rawValue, $0.text, "\($0.approximate)", "\($0.byWeight)", $0.variant?.rawValue ?? "-"] } ?? [], rows, "units convert: \(label)")
        expect(got?.online?.rawValue, str(out["online"]), "units online: \(label)")
        expect(got?.density?.id, str(out["density"]), "units density: \(label)")
        expect(got?.readAs?.rawValue, str(out["readAs"]), "units readAs: \(label)")
    }
} else {
    failures += 1
    print("FAIL units: \(unitsPath) not found")
}

// "App Check refusals": AttestationGate (Recipe/AttestationGate.swift), against the shared table
// shared/src/androidHostTest/fixtures/attestation_gate.json (ATTESTATION_GATE_FIXTURE=<path>), the
// same one Android's AttestationGateFixtureTest runs; then what an error says about App Check.
let gatePath = ProcessInfo.processInfo.environment["ATTESTATION_GATE_FIXTURE"] ?? "shared/src/androidHostTest/fixtures/attestation_gate.json"
if let data = FileManager.default.contents(atPath: gatePath),
   let table = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
    expect(table["refusalsToHide"] as? Int, AttestationGate.refusalsToHide, "gate: refusals to hide")
    expect((table["recheckMillis"] as? NSNumber)?.doubleValue, AttestationGate.recheckInterval * 1000, "gate: re-check interval")
    let cases = table["cases"] as? [[String: Any]] ?? []
    expect(cases.isEmpty, false, "gate: cases")
    for c in cases {
        let name = c["name"] as! String
        var gate = AttestationGate()
        for (i, step) in (c["steps"] as! [[String: Any]]).enumerated() {
            let at = Date(timeIntervalSince1970: (step["at"] as! NSNumber).doubleValue / 1000)
            switch step["event"] as! String {
            case "refused": gate.record(.refused, now: at)
            case "accepted": gate.record(.accepted, now: at)
            case "recheck": gate.recheckStarted(now: at)
            case "query": break
            case let event: expect(event, "a known event", "gate: \(name), step \(i)")
            }
            expect(gate.refusals, step["refusals"] as! Int, "gate: \(name), step \(i): refusals")
            expect(gate.hidden, step["hidden"] as! Bool, "gate: \(name), step \(i): hidden")
            expect(gate.mayRecheck(now: at), step["recheckDue"] as! Bool, "gate: \(name), step \(i): recheckDue")
        }
    }
} else {
    failures += 1
    print("FAIL gate: \(gatePath) not found")
}
// A neutral outcome changes nothing, hidden or not.
var neutralGate = AttestationGate()
neutralGate.record(.refused, now: Date(timeIntervalSince1970: 0))
neutralGate.record(.neutral, now: Date(timeIntervalSince1970: 1))
expect(neutralGate.refusals, 1, "gate: neutral keeps the count")
// What a call's result says about App Check (Android attestationSignalOf): the table's `signals`,
// each callable failure read by RecipeServerError.from as the app reads it. A reply is .accepted by
// construction (AttestationObservingBackend).
struct NotAServerError: Error {}
if let data = FileManager.default.contents(atPath: gatePath),
   let table = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
    let signals = table["signals"] as? [[String: Any]] ?? []
    expect(signals.isEmpty, false, "gate: signals")
    for entry in signals where entry["ok"] as? Bool != true {
        let name = entry["name"] as! String
        let outcome: AttestationGate.Outcome
        if let code = entry["code"] as? String {
            let error = RecipeServerError.from(code: code, reason: entry["reason"] as? String, message: entry["message"] as? String)
            outcome = AttestationGate.outcome(of: error)
        } else if entry["client"] as? String == "offline" {
            outcome = AttestationGate.outcome(of: RecipeServerError.offline as Error)
        } else {
            outcome = AttestationGate.outcome(of: NotAServerError() as Error)
        }
        let expected: AttestationGate.Outcome = switch entry["signal"] as! String {
        case "refused": .refused
        case "accepted": .accepted
        default: .neutral
        }
        expect(outcome, expected, "gate signal: \(name)")
    }
}

// Recipe notes (RecipeNotes.swift): the shared table
// shared/src/androidHostTest/fixtures/recipe_notes.json (RECIPE_NOTES_FIXTURE=<path>), the same
// cases as Android's RecipeNotesFixtureTest.
let notesPath = ProcessInfo.processInfo.environment["RECIPE_NOTES_FIXTURE"] ?? "shared/src/androidHostTest/fixtures/recipe_notes.json"
func nExpand(_ text: String) -> String {
    let regex = try! NSRegularExpression(pattern: "\\{\\{(.+?)\\*(\\d+)\\}\\}")
    var out = text
    for match in regex.matches(in: text, range: NSRange(text.startIndex..., in: text)).reversed() {
        let piece = String(text[Range(match.range(at: 1), in: text)!])
        let count = Int(text[Range(match.range(at: 2), in: text)!])!
        out.replaceSubrange(Range(match.range, in: out)!, with: String(repeating: piece, count: count))
    }
    return out
}
func nExpandAny(_ value: Any) -> Any {
    if let s = value as? String { return nExpand(s) }
    if let a = value as? [Any] { return a.map(nExpandAny) }
    if let d = value as? [String: Any] { return d.mapValues(nExpandAny) }
    return value
}
if let data = FileManager.default.contents(atPath: notesPath),
   let table = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
    let recipes = table["recipes"] as? [String: Any] ?? [:]
    func cases(_ key: String) -> [[String: Any]] {
        let list = table[key] as? [[String: Any]] ?? []
        expect(list.isEmpty, false, "notes: \(key) has cases")
        return list
    }
    func str(_ value: Any?) -> String? { (value as? String).map(nExpand) }
    func recipeOf(_ c: [String: Any]) -> Recipe {
        var base = (c["recipe"] as? String).flatMap { recipes[$0] as? [String: Any] } ?? (c["recipe"] as? [String: Any] ?? [:])
        for (k, v) in c["with"] as? [String: Any] ?? [:] { base[k] = v }
        base = base.filter { !($0.value is NSNull) }
        let json = try! JSONSerialization.data(withJSONObject: nExpandAny(base))
        var recipe = try! JSONDecoder().decode(Recipe.self, from: json)
        recipe.stepPictures = (c["stepPictures"] as? [Int] ?? []).map { RecipeStepPictureSize(step: $0, width: 96, height: 96) }
        return recipe
    }
    func ingredientOf(_ o: [String: Any]) -> RecipeIngredient {
        RecipeIngredient(
            amount: str(o["amount"]) ?? "", name: str(o["name"]) ?? "",
            fromPantry: o["fromPantry"] as? Bool ?? false, pantryIndex: o["pantryIndex"] as? Int,
            optionalIndex: o["optionalIndex"] as? Int, staple: o["staple"] as? Bool ?? false,
            stapleIndex: o["stapleIndex"] as? Int, stapleName: o["stapleName"] as? String
        )
    }
    for c in cases("noteInput") {
        let raw = str(c["raw"])!
        let what = String(raw.prefix(30))
        expect(RecipeNotes.input(raw).unicodeScalars.count, c["inputPoints"] as! Int, "notes input: \(what)")
        expect(RecipeNotes.clean(raw), str(c["clean"]), "notes clean: \(what)")
        expect(RecipeNotes.counter(raw), c["counter"] as? String, "notes counter: \(what)")
    }
    let plain = Recipe(title: "R", summary: "", minutes: 0, servings: 0, difficulty: .easy, ingredients: [], steps: [], source: .server)
    for c in cases("offered") {
        let saved: SavedRecipe?
        switch c["kind"] as? String {
        case "recipe": saved = SavedRecipe(content: .recipe(plain))
        case "menu": saved = sMenu("b", 0)
        default: saved = nil
        }
        expect(RecipeNotes.offered(saved), c["expected"] as! Bool, "notes offered: \(c["kind"] ?? "none")")
    }
    for c in cases("adjustOffered") {
        expect(RecipeNotes.adjustOffered(recipeOf(c), modelReady: c["ready"] as! Bool), c["expected"] as! Bool, "notes adjustOffered: \(c["name"]!)")
    }
    for c in cases("servingsNote") {
        let note = c["note"] as! String
        expect(RecipeNotes.aboutServings(note), c["expected"] as! Bool, "notes servingsNote: \(note)")
    }
    for c in cases("prompt") {
        let recipe = recipeOf(c)
        expect(RecipeNotes.recipeJSON(recipe), c["expectedJson"] as! String, "notes recipe JSON: \(c["name"]!)")
        expect(RecipeNotes.prompt(recipe, note: recipe.note ?? ""), c["expected"] as! String, "notes prompt: \(c["name"]!)")
    }
    for c in cases("replies") {
        let name = c["name"] as! String
        let original = recipeOf(c)
        let result = RecipeNotes.checkReply(str(c["reply"])!, original: original, note: original.note ?? "")
        switch c["outcome"] as! String {
        case "refused": expect(result, .refused, "notes reply: \(name)")
        case "unchanged": expect(result, .unchanged, "notes reply: \(name)")
        default:
            guard case .changed(let proposal, let moves) = result else { expect("\(result)", "changed", "notes reply: \(name)"); continue }
            let e = c["expected"] as! [String: Any]
            expect(proposal.title, str(e["title"]) ?? original.title, "notes \(name): title")
            expect(proposal.servings, e["servings"] as! Int, "notes \(name): servings")
            expect(proposal.minutes, e["minutes"] as! Int, "notes \(name): minutes")
            expect(proposal.ingredients, (e["ingredients"] as! [[String: Any]]).map(ingredientOf), "notes \(name): ingredients")
            expect(proposal.steps, (e["steps"] as! [String]).map(nExpand), "notes \(name): steps")
            expect(proposal.tip, e["tip"] as? String, "notes \(name): tip")
            let pairs = (e["stepPictures"] as! [[Int]]).map { "\($0[0])>\($0[1])" }
            expect(moves.sorted { $0.key < $1.key }.map { "\($0.key)>\($0.value)" }, pairs, "notes \(name): stepPictures")
            expect(proposal.stepPictures.map(\.step), (e["stepPictures"] as! [[Int]]).map { $0[1] }, "notes \(name): stepPicture sizes")
            var rest = original
            rest.ingredients = proposal.ingredients
            rest.steps = proposal.steps
            rest.tip = proposal.tip
            rest.servings = proposal.servings
            rest.minutes = proposal.minutes
            rest.stepPictures = proposal.stepPictures
            expect(proposal, rest, "notes \(name): the rest kept")
        }
    }
    func nLine(_ i: RecipeIngredient?) -> String { [i?.amount ?? "", i?.name ?? ""].filter { !$0.isEmpty }.joined(separator: " ") }
    func kindName(_ k: NoteDiffKind) -> String { "\(k)" }
    for c in cases("diff") {
        let name = c["name"] as! String
        let original = recipeOf(c)
        guard case .changed(let proposal, _) = RecipeNotes.checkReply(str(c["reply"])!, original: original, note: original.note ?? "") else {
            expect("not changed", "changed", "notes diff: \(name)"); continue
        }
        let diff = RecipeNotes.diff(original, proposal)
        expect(diff.ingredients.map { line -> String in
            switch line.kind {
            case .changed: return "changed: \(nLine(line.before)) -> \(nLine(line.after))"
            case .removed: return "removed: \(nLine(line.before))"
            default: return "\(kindName(line.kind)): \(nLine(line.after))"
            }
        }, (c["ingredients"] as! [String]).map(nExpand), "notes diff \(name): ingredients")
        expect(diff.steps.map { line -> String in
            switch line.kind {
            case .changed: return "changed: \(line.before ?? "") -> \(line.after ?? "")"
            case .removed: return "removed: \(line.before ?? "")"
            default: return "\(kindName(line.kind)): \(line.after ?? "")"
            }
        }, (c["steps"] as! [String]).map(nExpand), "notes diff \(name): steps")
        func ints(_ key: String) -> String { (c[key] as? [Int]).map { "\($0[0])>\($0[1])" } ?? "none" }
        expect(diff.servings.map { "\($0.before)>\($0.after)" } ?? "none", ints("servings"), "notes diff \(name): servings")
        expect(diff.minutes.map { "\($0.before)>\($0.after)" } ?? "none", ints("minutes"), "notes diff \(name): minutes")
        let tip = (c["tip"] as? [Any]).map { "\($0[0] as? String ?? "nil")>\($0[1] as? String ?? "nil")" } ?? "none"
        expect(diff.tip.map { "\($0.before ?? "nil")>\($0.after ?? "nil")" } ?? "none", tip, "notes diff \(name): tip")
        expect(diff.changeCount, c["changes"] as! Int, "notes diff \(name): changes")
    }
    for c in cases("apply") {
        let name = c["name"] as! String
        let original = recipeOf(c)
        let saved = SavedRecipe(content: .recipe(original), isFavorite: true)
        expect(saved.reportableRequestId, (c["before"] as? [String: Any])?["reportableRequestId"] as? String, "notes \(name): before")
        guard case .changed(let proposal, _) = RecipeNotes.checkReply(str(c["reply"])!, original: original, note: original.note ?? "") else {
            expect("not changed", "changed", "notes apply: \(name)"); continue
        }
        let applied = RecipeNotes.applied(proposal)
        let after = SavedRecipe(content: .recipe(applied), isFavorite: true)
        let e = c["applied"] as! [String: Any]
        expect(applied.title, e["title"] as! String, "notes \(name): title")
        expect(applied.note, e["note"] as? String, "notes \(name): note")
        expect(applied.adjustedOnDevice, e["adjustedOnDevice"] as! Bool, "notes \(name): adjusted")
        expect(applied.requestId, e["requestId"] as? String, "notes \(name): requestId")
        expect(after.reportableRequestId, e["reportableRequestId"] as? String, "notes \(name): reportable")
        expect(applied.meal?.rawValue, e["meal"] as? String, "notes \(name): meal")
        expect(applied.source.rawValue, e["source"] as! String, "notes \(name): source")
        expect(applied.picture != nil, e["picture"] as! Bool, "notes \(name): picture")
        expect(RecipeNotes.undone(original), original, "notes \(name): undo")
        var noted = applied
        noted.note = "x"
        expect(noted.withoutLocalFields().note, nil, "notes \(name): note stripped")
        expect(applied.withoutLocalFields().adjustedOnDevice, false, "notes \(name): adjusted stripped")
    }
    // Step pictures kept beside the row follow their steps; a changed step's is left out.
    expect(RecipeNotes.movedStepPictures([0: Data([1]), 2: Data([2])], moves: [2: 1]), [1: Data([2])], "notes: step pictures moved")
} else {
    print("FAIL notes: \(notesPath) not found")
    failures += 1
}

// Google Cast's wire (RecipeCastWire.swift) against the shared table
// shared/src/androidHostTest/fixtures/recipe_cast_wire.json (RECIPE_CAST_WIRE_FIXTURE=<path>), as
// Android's RecipeCastWireFixtureTest; then the session around it (RecipeCastDevices.swift) with a
// fake link, and the picture downsizing (RecipeCastPictureSizer.swift).
func castJSONEqual(_ a: Any?, _ b: Any?) -> Bool {
    switch (a, b) {
    case (nil, nil): return true
    case (is NSNull, is NSNull): return true
    case let (x as String, y as String): return x == y
    case let (x as NSNumber, y as NSNumber):
        let xb = CFGetTypeID(x) == CFBooleanGetTypeID(), yb = CFGetTypeID(y) == CFBooleanGetTypeID()
        return xb == yb && x == y
    case let (x as [Any], y as [Any]): return x.count == y.count && zip(x, y).allSatisfy { castJSONEqual($0, $1) }
    case let (x as [String: Any], y as [String: Any]):
        return Set(x.keys) == Set(y.keys) && x.keys.allSatisfy { castJSONEqual(x[$0], y[$0]) }
    default: return false
    }
}
func castParse(_ text: String) -> Any? { try? JSONSerialization.jsonObject(with: Data(text.utf8), options: [.fragmentsAllowed]) }
func castBytes(_ count: Int) -> Data { Data((0..<count).map { UInt8(($0 * 7 + 3) % 256) }) }
let wirePath = ProcessInfo.processInfo.environment["RECIPE_CAST_WIRE_FIXTURE"] ?? "shared/src/androidHostTest/fixtures/recipe_cast_wire.json"
var wireTexts: [String: RecipeCastWire.Texts] = [:]
if let data = FileManager.default.contents(atPath: wirePath),
   let root = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] {
    func int(_ any: Any?) -> Int? { (any as? NSNumber).flatMap { CFGetTypeID($0) == CFBooleanGetTypeID() ? nil : $0.intValue } }
    let c = root["constants"] as! [String: Any]
    expect(RecipeCastWire.protocolVersion, int(c["protocolVersion"])!, "wire: version")
    expect(RecipeCastWire.namespace, c["namespace"] as! String, "wire: namespace")
    expect(RecipeCastWire.transportLimitBytes, int(c["transportLimitBytes"])!, "wire: transport limit")
    expect(RecipeCastWire.messageMaxBytes, int(c["messageMaxBytes"])!, "wire: message limit")
    expect(RecipeCastWire.picturePartChars, int(c["picturePartChars"])!, "wire: part chars")
    expect(RecipeCastWire.pictureMaxBytes, int(c["pictureMaxBytes"])!, "wire: picture max")
    expect(RecipeCastWire.picturesMax, int(c["picturesMax"])!, "wire: pictures max")
    expect(RecipeCastWire.picturesMaxTotalBytes, int(c["picturesMaxTotalBytes"])!, "wire: pictures total")
    expect(RecipeCastWire.stepMaxChars, int(c["stepMaxChars"])!, "wire: step max")
    expect(RecipeCastWire.titleMaxChars, int(c["titleMaxChars"])!, "wire: title max")
    expect(RecipeCastWire.labelMaxChars, int(c["labelMaxChars"])!, "wire: label max")
    expect(RecipeCastWire.amountMaxChars, int(c["amountMaxChars"])!, "wire: amount max")
    expect(RecipeCastWire.nameMaxChars, int(c["nameMaxChars"])!, "wire: name max")
    expect(RecipeCastWire.factsMax, int(c["factsMax"])!, "wire: facts max")
    expect(RecipeCastWire.pictureType, c["pictureType"] as! String, "wire: picture type")
    expect(RecipeCastWire.dishPictureId, c["dishPictureId"] as! String, "wire: dish id")
    expect(RecipeCastWire.stepPictureId(3), (c["stepPictureId"] as! String).replacingOccurrences(of: "{index}", with: "3"), "wire: step id")
    expect(RecipeCastWire.pictureSizes, (c["pictureSizes"] as! [[String: Any]]).map { RecipeCastWire.PictureSize(longEdge: int($0["longEdge"])!, quality: int($0["quality"])!) }, "wire: sizes")
    expect(RecipeCastWire.jsonBytes(RecipeCastWire.pictureMessages(deckId: String(repeating: "x", count: 64), pictureId: "step-99", jpeg: Data(count: 30_000))[0]) < RecipeCastWire.messageMaxBytes, true, "wire: a part under the limit")

    for (name, t) in root["texts"] as! [String: [String: String]] {
        wireTexts[name] = RecipeCastWire.Texts(
            ingredients: t["ingredients"]!, tip: t["tip"]!, hint: t["hint"]!, dishCaption: t["dishCaption"]!, stepCaption: t["stepCaption"]!,
            stepLabel: { t["stepLabel"]!.replacingOccurrences(of: "{step}", with: "\($0)").replacingOccurrences(of: "{of}", with: "\($1)") },
            more: { t["more"]!.replacingOccurrences(of: "{count}", with: "\($0)") },
            touchHint: t["touchHint"]
        )
    }
    func wirePictures(_ any: Any?) -> RecipeCastWire.Pictures {
        guard let p = any as? [String: Any] else { return RecipeCastWire.Pictures() }
        return RecipeCastWire.Pictures(dish: p["dish"] as! Bool, dishMadeByAi: p["dishMadeByAi"] as! Bool, steps: Set((p["steps"] as! [Any]).map { int($0)! }))
    }
    for case_ in root["decks"] as! [[String: Any]] {
        let name = "wire deck: " + (case_["name"] as! String)
        let r = case_["recipe"] as! [String: Any]
        var steps = (r["steps"] as? [String]) ?? []
        if let rep = r["stepsRepeat"] as? [String: Any] {
            steps = (0..<int(rep["count"])!).map {
                (rep["prefix"] as! String).replacingOccurrences(of: "{n}", with: "\($0 + 1)") + String(repeating: rep["unit"] as! String, count: int(rep["times"])!)
            }
        }
        let ownText = r["ownText"] as? String
        var recipe = Recipe(title: r["title"] as! String, summary: "", minutes: 0, servings: 0, difficulty: .easy,
                            ingredients: (r["ingredients"] as! [[String: Any]]).map { RecipeIngredient(amount: $0["amount"] as! String, name: $0["name"] as! String, fromPantry: $0["fromPantry"] as! Bool) },
                            steps: steps, tip: r["tip"] as? String, source: ownText == nil ? .server : .own)
        if let ownText { recipe.own = OwnRecipeText(text: ownText, tidied: r["tidied"] as? Bool ?? false) }
        guard let deck = RecipeCast.deck(of: recipe) else { expect(false, true, name + ": no deck"); continue }
        let messages = RecipeCastWire.deckMessages(
            deckId: case_["deckId"] as! String, deck: deck, page: int(case_["page"])!, dark: case_["dark"] as! Bool,
            language: case_["lang"] as! String, facts: case_["facts"] as! [String], texts: wireTexts[case_["texts"] as! String]!,
            pictures: wirePictures(case_["pictures"])
        )
        expect(messages.allSatisfy { RecipeCastWire.jsonBytes($0) <= RecipeCastWire.messageMaxBytes }, true, name + ": under the limit")
        if let want = case_["expect"] as? [Any] {
            let got = messages.map(castParse)
            if !castJSONEqual(got as [Any], want) {
                failures += 1
                print("FAIL \(name):\n got  \(messages)\n want \(want)")
            }
        }
        if let shape = case_["expectShape"] as? [[String: Any]] {
            let got = messages.compactMap { castParse($0) as? [String: Any] }.map { m -> [String] in
                m["t"] as! String == "deck" ? ["deck", "\(int(m["stepCount"])!)", "\((m["steps"] as! [Any]).count)"] : ["steps", "\(int(m["from"])!)", "\((m["steps"] as! [Any]).count)"]
            }
            let want = shape.map { s -> [String] in
                s["t"] as! String == "deck" ? ["deck", "\(int(s["stepCount"])!)", "\(int(s["steps"])!)"] : ["steps", "\(int(s["from"])!)", "\(int(s["steps"])!)"]
            }
            expect(got, want, name + ": shape")
        }
    }
    for case_ in root["pictures"] as! [[String: Any]] {
        let name = "wire picture: " + (case_["name"] as! String)
        let bytes = castBytes(int(case_["bytes"])!)
        let messages = RecipeCastWire.pictureMessages(deckId: case_["deckId"] as! String, pictureId: case_["id"] as! String, jpeg: bytes)
        expect(messages.allSatisfy { RecipeCastWire.jsonBytes($0) <= RecipeCastWire.messageMaxBytes }, true, name + ": under the limit")
        let parsed = messages.compactMap { castParse($0) as? [String: Any] }
        if let want = case_["expect"] as? [Any] { expect(castJSONEqual(parsed as [Any], want), true, name) }
        if let shape = case_["expectShape"] as? [[String: Any]] {
            let got = parsed.map { m -> [String: String] in
                var o = m.filter { $0.key != "data" }.mapValues { "\($0)" }
                o["dataLength"] = "\((m["data"] as! String).count)"
                return o
            }
            expect(got, shape.map { $0.mapValues { "\($0)" } }, name + ": shape")
            expect(parsed.map { $0["data"] as! String }.joined(), bytes.base64EncodedString(), name + ": data")
        }
    }
    for case_ in root["messages"] as! [[String: Any]] {
        let got: String
        switch case_["call"] as! String {
        case "page": got = RecipeCastWire.pageMessage(deckId: case_["deckId"] as! String, page: int(case_["page"])!)
        case "stop": got = RecipeCastWire.stopMessage()
        default: got = RecipeCastWire.noPictureMessage(deckId: case_["deckId"] as! String, pictureId: case_["id"] as! String)
        }
        expect(castJSONEqual(castParse(got), case_["expect"]), true, "wire message: " + (case_["name"] as! String))
    }
    for case_ in root["pictureOrder"] as! [[String: Any]] {
        let deck = RecipeCast.Deck(title: "T", ingredients: [], steps: (0..<int(case_["steps"])!).map { "S\($0)" }, tip: nil, numbered: case_["numbered"] as! Bool)
        expect(RecipeCastWire.pictureOrder(deck, wirePictures(case_["pictures"])), case_["expect"] as! [String], "wire order: " + (case_["name"] as! String))
    }
    for case_ in root["picturePlan"] as! [[String: Any]] {
        let sizes = (case_["sizes"] as! [[Any]]).map { ($0[0] as! String, int($0[1])) }
        expect(RecipeCastWire.picturePlan(sizes), case_["expect"] as! [String], "wire plan: " + (case_["name"] as! String))
    }
    for case_ in root["receiverMessages"] as! [[String: Any]] {
        let text = case_["text"] as! String
        let want: RecipeCastWire.ReceiverMessage? = (case_["expect"] as? [String: Any]).map { e in
            switch e["type"] as! String {
            case "ready": return .ready(versions: (e["versions"] as! [Any]).map { int($0)! })
            case "page": return .page(deckId: e["deck"] as! String, page: int(e["page"])!)
            default: return .need(deckId: e["deck"] as? String)
            }
        }
        expect(RecipeCastWire.receiverMessage(text), want, "wire receiver: " + text)
    }
    for case_ in root["jsonStrings"] as! [[String: Any]] {
        expect(RecipeCastWire.jsonString(case_["input"] as! String), case_["expect"] as! String, "wire json: " + (case_["expect"] as! String))
    }
    for case_ in root["capped"] as! [[String: Any]] {
        expect(RecipeCastWire.cut(case_["input"] as! String, int(case_["max"])!), case_["expect"] as! String, "wire cut: " + (case_["input"] as! String))
    }
} else {
    failures += 1
    print("FAIL recipe_cast_wire.json not found at \(wirePath)")
}

// The session on a Cast device (RecipeCastDevices.swift), with a fake link.
final class FakeCastLink: RecipeCastLink {
    var onEvent: ((RecipeCastLinkEvent) -> Void)?
    var log: [String] = []
    var sent: [String] = []
    func startDiscovery() { log.append("discover") }
    func stopDiscovery() { log.append("stopDiscovery") }
    func connect(to device: RecipeCastDevice) { log.append("connect \(device.name)") }
    func send(_ message: String) -> Bool { sent.append(message); return true }
    func end() { log.append("end") }
    /// The type and deck of what was sent since the last call.
    func take() -> [String] {
        defer { sent = [] }
        return sent.map { text in
            let m = castParse(text) as! [String: Any]
            return [m["t"] as? String, m["deck"] as? String, (m["page"] as? NSNumber).map { "p\($0)" }, m["id"] as? String].compactMap { $0 }.joined(separator: " ")
        }
    }
}
if let texts = wireTexts["en"] {
    let tv = RecipeCastDevice(id: "tv", name: "Living room TV")
    let kitchen = RecipeCastDevice(id: "k", name: "Kitchen")
    let deck = RecipeCast.Deck(title: "Eggs", ingredients: [.init(amount: "2", name: "Eggs", atHome: true)], steps: ["Boil.", "Peel.", "Eat."], tip: "Fresh.")
    let frame = RecipeCastSender.Frame(deck: deck, page: 0, facts: ["10 min"], dark: false, language: "en", dish: Data([1]), dishMadeByAi: true, stepPictures: [1: Data([2])])
    let link = FakeCastLink()
    let session = RecipeCastDeviceSession(link: link, texts: texts)
    var jobs: [RecipeCastSender.PictureJob] = []
    var awaits = 0
    session.onPictureJob = { jobs.append($0) }
    session.onAwaitReady = { awaits += 1 }

    // The chooser: searching, then nothing found, refused, devices.
    session.open(owner: "r1", frame: frame)
    expect(link.log, ["discover"], "cast session: discovery starts only on open")
    expect(session.chooser?.status, .searching, "cast session: searching")
    session.searchTimedOut()
    expect(session.chooser?.status, .noneFound, "cast session: none found")
    link.onEvent?(.localNetworkDenied(true))
    expect(session.chooser?.status, .refused, "cast session: refused")
    link.onEvent?(.devices([tv, kitchen]))
    expect(session.chooser?.status, .devices, "cast session: devices win")
    expect(session.device, nil, "cast session: nothing connects by itself")

    // Connecting: the channel, then ready; text first, then the pictures.
    session.choose(tv)
    expect(link.log.last, "connect Living room TV", "cast session: connect on a pick")
    expect(session.chooser?.connecting, tv, "cast session: connecting")
    link.onEvent?(.channelConnected(tv))
    expect(link.take(), [], "cast session: nothing before ready")
    expect(awaits, 1, "cast session: waits for ready")
    expect(jobs.count, 1, "cast session: the pictures to downsize")
    let deckId = jobs[0].deckId
    expect(jobs[0].items.map(\.id), ["dish", "step-1"], "cast session: picture order")
    link.onEvent?(.message(#"{"v":1,"t":"ready","versions":[1]}"#))
    expect(link.take(), ["deck \(deckId) p0"], "cast session: the deck on ready")
    expect(session.device, tv, "cast session: showing on the device")
    expect(session.chooser, nil, "cast session: the chooser closes")
    session.picturesPrepared(deckId: deckId, [.init(id: "dish", jpeg: Data(repeating: 7, count: 10)), .init(id: "step-1", jpeg: nil)])
    expect(link.take(), ["picture \(deckId) dish", "noPicture \(deckId) step-1"], "cast session: pictures after the text")
    session.picturesPrepared(deckId: deckId, [.init(id: "dish", jpeg: Data([1]))])
    expect(link.take(), [], "cast session: pictures once")

    // Moving, restyling, need, a new recipe.
    var f2 = frame
    f2.page = 2
    session.update(f2)
    expect(link.take(), ["page \(deckId) p2"], "cast session: Next is a page")
    f2.dark = true
    session.update(f2)
    expect(link.take(), ["deck \(deckId) p2"], "cast session: the theme resends the deck, same id")
    link.onEvent?(.message(#"{"v":1,"t":"need","deck":"old"}"#))
    expect(link.take(), [], "cast session: need for another deck")
    link.onEvent?(.message("{\"v\":1,\"t\":\"need\",\"deck\":\"\(deckId)\"}"))
    expect(link.take(), ["deck \(deckId) p2", "picture \(deckId) dish", "noPicture \(deckId) step-1"], "cast session: need resends deck and pictures")
    var f3 = f2
    f3.stepPictures = [:]
    session.update(f3)
    let newId = jobs.count == 1 ? "" : jobs.last!.deckId
    expect(jobs.count, 2, "cast session: new pictures, a new job")
    expect(newId != deckId, true, "cast session: new pictures, a new deck id")
    expect(link.take(), ["deck \(newId) p2"], "cast session: the new deck at once")

    // A reconnect: everything again after ready.
    link.onEvent?(.channelConnected(tv))
    expect(link.take(), [], "cast session: reconnect waits for ready")
    session.picturesPrepared(deckId: newId, [.init(id: "dish", jpeg: Data([9]))])
    expect(link.take(), [], "cast session: no pictures before ready")
    session.readyTimedOut()
    expect(link.take(), ["deck \(newId) p2", "picture \(newId) dish"], "cast session: no ready answered: sent anyway")

    // Stop: "stop" last, then the session ends.
    link.log = []
    session.stop()
    expect(link.take(), ["stop"], "cast session: stop sent")
    expect(link.log.contains("end"), true, "cast session: the session ends")
    expect(session.device, nil, "cast session: stopped")

    // Failures: an old receiver, a failed start, the device gone, Cancel while connecting.
    session.open(owner: "r1", frame: frame)
    link.onEvent?(.devices([tv]))
    session.choose(tv)
    link.onEvent?(.channelConnected(tv))
    link.onEvent?(.message(#"{"v":2,"t":"ready","versions":[2]}"#))
    expect(session.chooser?.failed, tv, "cast session: a receiver without our version fails")
    expect(session.device, nil, "cast session: not shown there")
    expect(link.take(), [], "cast session: nothing sent to it")
    session.choose(kitchen)
    link.onEvent?(.failedToConnect)
    expect(session.chooser?.failed, kitchen, "cast session: couldn't connect")
    expect(session.chooser?.connecting, nil, "cast session: not connecting any more")
    session.choose(tv)
    link.log = []
    session.closeChooser()
    expect(link.log, ["stopDiscovery", "end"], "cast session: Cancel while connecting ends it")
    expect(session.owner, nil, "cast session: closed")
    session.open(owner: "r2", frame: frame)
    link.onEvent?(.devices([tv]))
    session.choose(tv)
    link.onEvent?(.channelConnected(tv))
    link.onEvent?(.message(#"{"v":1,"t":"ready","versions":[1]}"#))
    _ = link.take()
    link.onEvent?(.ended)
    expect(session.device, nil, "cast session: the device going ends it")
    expect(session.owner, nil, "cast session: nobody showing")
    session.update(frame)
    expect(link.take(), [], "cast session: nothing sent after the end")
}

// The screen moves too (PROTOCOL.md "Moving between pages"): the pending rule, on a fake link.
if let texts = wireTexts["en"] {
    let tv = RecipeCastDevice(id: "tv", name: "Living room TV")
    let deck = RecipeCast.Deck(title: "Eggs", ingredients: [.init(amount: "2", name: "Eggs", atHome: true)], steps: ["Boil.", "Peel.", "Eat."], tip: nil)
    var frame = RecipeCastSender.Frame(deck: deck, page: 0, facts: [], dark: false, language: "en", dish: nil)
    let link = FakeCastLink()
    let session = RecipeCastDeviceSession(link: link, texts: texts)
    var screen: [Int] = []
    session.onScreenPage = { page in
        screen.append(page)
        frame.page = page
        session.update(frame)  // what the controller's bar change brings back: must send nothing
    }
    func receiverPage(_ deckId: String, _ page: Int) {
        link.onEvent?(.message("{\"v\":1,\"t\":\"page\",\"deck\":\"\(deckId)\",\"page\":\(page)}"))
    }
    func tap(_ page: Int) { frame.page = page; session.update(frame) }
    session.open(owner: "p", frame: frame)
    link.onEvent?(.devices([tv]))
    session.choose(tv)
    link.onEvent?(.channelConnected(tv))
    link.onEvent?(.message(#"{"v":1,"t":"ready","versions":[1]}"#))
    let sentDeck = link.take()
    expect(sentDeck.count, 1, "cast pages: the deck on ready")
    let id = String(sentDeck[0].split(separator: " ")[1])

    // A phone tap, answered: nothing moves, nothing more is sent.
    tap(1)
    expect(link.take(), ["page \(id) p1"], "cast pages: Next sends a page")
    receiverPage(id, 1)
    expect(screen, [], "cast pages: the answer to our tap changes nothing")
    expect(link.take(), [], "cast pages: an answer is never answered")

    // Quick taps: the answers to all but the last are waited out (no flicker).
    tap(2); tap(3)
    expect(link.take(), ["page \(id) p2", "page \(id) p3"], "cast pages: two quick taps")
    receiverPage(id, 2)
    expect(screen, [], "cast pages: the first answer is waited out")
    receiverPage(id, 3)
    expect(screen, [], "cast pages: the last answer is where we are")

    // A move made on the screen: taken as ours, nothing sent, not even by the bar's update.
    receiverPage(id, 1)
    expect(screen, [1], "cast pages: a touch on the screen moves the phone")
    expect(link.take(), [], "cast pages: nothing sent back for a screen move")
    receiverPage(id, 1)
    expect(screen, [1], "cast pages: the same page again changes nothing")
    receiverPage(id, 9)
    expect(screen, [1, 3], "cast pages: a page past the end is clamped")
    expect(link.take(), [], "cast pages: still nothing sent")

    // Another deck's page is ignored, and doesn't count as an answer.
    tap(2)
    _ = link.take()
    receiverPage("other-1", 0)
    expect(screen, [1, 3], "cast pages: another deck is ignored")
    receiverPage(id, 2)
    expect(screen, [1, 3], "cast pages: our answer still awaited after another deck's")
    receiverPage(id, 0)
    expect(screen, [1, 3, 0], "cast pages: then a screen move is taken")
    _ = link.take()

    // A tap crossing a touch: the screen's page for a moment, then the answer puts both on ours.
    tap(2)
    _ = link.take()
    receiverPage(id, 1)  // the screen moved before it read our request
    expect(screen, [1, 3, 0, 1], "cast pages: crossing, the screen's page for a moment")
    receiverPage(id, 2)  // the answer to our request
    expect(screen, [1, 3, 0, 1, 2], "cast pages: crossing settles on the phone's page")
    expect(link.take(), [], "cast pages: crossing sends nothing more")

    // Reset on a reconnect: requests made before it may never be answered.
    tap(3)
    expect(link.take(), ["page \(id) p3"], "cast pages: a tap before the reconnect")
    link.onEvent?(.channelConnected(tv))
    link.onEvent?(.message(#"{"v":1,"t":"ready","versions":[1]}"#))
    expect(link.take(), ["deck \(id) p3"], "cast pages: the deck again after the reconnect")
    receiverPage(id, 1)
    expect(screen.last, 1, "cast pages: pending reset on reconnect, the screen's move is taken")

    // Reset on a new deck.
    tap(2)
    _ = link.take()
    var other = frame
    other.deck = RecipeCast.Deck(title: "Toast", ingredients: [], steps: ["Toast.", "Butter."], tip: nil)
    other.page = 0
    frame = other
    session.update(frame)
    let newDeck = link.take()
    expect(newDeck.count, 1, "cast pages: the new deck sent")
    let id2 = String(newDeck[0].split(separator: " ")[1])
    expect(id2 != id, true, "cast pages: a new deck id")
    receiverPage(id, 2)
    expect(screen.last, 1, "cast pages: the old deck's answer is ignored")
    receiverPage(id2, 2)
    expect(screen.last, 2, "cast pages: pending reset on a new deck, the screen's move is taken")
    expect(link.take(), [], "cast pages: nothing sent for it")
    session.stop()
}

// Pictures for Cast (RecipeCastPictureSizer.swift): downsized to the budget, never enlarged.
import CoreGraphics
import ImageIO
import UniformTypeIdentifiers
func castTestImage(width: Int, height: Int, noise: Bool) -> Data {
    let context = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
    let pixels = context.data!.assumingMemoryBound(to: UInt8.self)
    var seed: UInt32 = 1
    for i in 0..<(context.bytesPerRow * height) {
        seed = seed &* 1_664_525 &+ 1_013_904_223
        pixels[i] = noise ? UInt8(truncatingIfNeeded: seed >> 24) : UInt8((i / 4 / width + i % 7) % 256)
    }
    let out = NSMutableData()
    let destination = CGImageDestinationCreateWithData(out, UTType.png.identifier as CFString, 1, nil)!
    CGImageDestinationAddImage(destination, context.makeImage()!, nil)
    CGImageDestinationFinalize(destination)
    return out as Data
}
func castPixelSize(_ data: Data) -> [Int] {
    let p = CGImageSourceCopyPropertiesAtIndex(CGImageSourceCreateWithData(data as CFData, nil)!, 0, nil) as! [CFString: Any]
    return [(p[kCGImagePropertyPixelWidth] as! NSNumber).intValue, (p[kCGImagePropertyPixelHeight] as! NSNumber).intValue]
}
if let big = RecipeCastPictureSizer.jpeg(from: castTestImage(width: 3000, height: 2000, noise: false)) {
    expect(big.count <= RecipeCastWire.pictureMaxBytes, true, "cast picture: within the budget")
    expect(castPixelSize(big), [960, 640], "cast picture: 960 px long edge")
    expect(Array(big.prefix(2)), [0xFF, 0xD8], "cast picture: a JPEG")
} else {
    failures += 1
    print("FAIL cast picture: a smooth picture not sent")
}
if let small = RecipeCastPictureSizer.jpeg(from: castTestImage(width: 120, height: 80, noise: false)) {
    expect(castPixelSize(small), [120, 80], "cast picture: never enlarged")
}
let noisy = RecipeCastPictureSizer.jpeg(from: castTestImage(width: 2000, height: 2000, noise: true))
expect(noisy.map { $0.count <= RecipeCastWire.pictureMaxBytes } ?? true, true, "cast picture: noise within the budget or not sent")
expect(RecipeCastPictureSizer.jpeg(from: Data("not a picture".utf8)), nil, "cast picture: unreadable")

// An item's amount (Models/ItemAmount.swift; RecipeWire.itemName / promptItemName) against
// Android's table (ItemAmountFixtureTest): shared/src/androidHostTest/fixtures/item_amount.json
// (ITEM_AMOUNT_FIXTURE=<path>): the number field, the canonical text, what is remembered and the
// item's name as the server and the prompts get it.
let amountPath = ProcessInfo.processInfo.environment["ITEM_AMOUNT_FIXTURE"] ?? "shared/src/androidHostTest/fixtures/item_amount.json"
if let data = FileManager.default.contents(atPath: amountPath),
   let root = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] {
    func list(_ key: String) -> [[String: Any]] { root[key] as? [[String: Any]] ?? [] }
    func text(_ v: Any?) -> String? { v as? String }
    func int(_ v: Any?) -> Int? { (v as? NSNumber)?.intValue }
    let constants = root["constants"] as! [String: Any]
    expect(int(constants["maxNumber"]), ItemAmounts.maxNumber, "amount: max number")
    expect(int(constants["maxWholeDigits"]), ItemAmounts.maxWholeDigits, "amount: whole digits")
    expect(int(constants["maxDecimals"]), ItemAmounts.maxDecimals, "amount: decimals")
    expect(constants["units"] as? [String], AmountUnit.allCases.map(\.rawValue), "amount: units")
    var amountCases = 0
    for c in list("numberInput") {
        expect(ItemAmounts.isNumberInput(text(c["text"])!), c["ok"] as! Bool, "amount: typing \(text(c["text"])!)")
        amountCases += 1
    }
    for c in list("parseNumber") {
        expect(ItemAmounts.parseNumber(text(c["text"])!), int(c["hundredths"]), "amount: number \(text(c["text"])!)")
        amountCases += 1
    }
    for c in list("format") {
        expect(ItemAmounts.format(int(c["hundredths"])!, decimalSeparator: text(c["separator"])!), text(c["text"])!, "amount: format \(c["hundredths"]!)")
        amountCases += 1
    }
    for c in list("canonical") {
        let parsed = ItemAmount.parse(text(c["text"]))
        expect(parsed?.hundredths, int(c["hundredths"]), "amount: parse \(String(describing: c["text"]))")
        if let parsed {
            expect(parsed.unit.rawValue, text(c["unit"])!, "amount: unit of \(text(c["text"])!)")
            expect(parsed.canonical, text(c["canonical"])!, "amount: canonical of \(text(c["text"])!)")
        }
        amountCases += 1
    }
    for c in list("remembered") {
        let got = ItemAmounts.remembered(byBarcode: text(c["byBarcode"]), byName: text(c["byName"]))
        expect(got?.canonical, text(c["amount"]), "amount: remembered \(String(describing: c["byBarcode"])) / \(String(describing: c["byName"]))")
        amountCases += 1
    }
    for c in list("memoryText") {
        expect(ItemAmounts.memoryText(ItemAmount.parse(text(c["amount"]))), text(c["text"])!, "amount: memory of \(String(describing: c["amount"]))")
        amountCases += 1
    }
    for c in list("wireName") {
        let name = text(c["name"])!
        expect(RecipeWire.itemName(name, amount: ItemAmount.parse(text(c["amount"]))), text(c["wire"]), "amount: wire name of \(name)")
        amountCases += 1
    }
    for c in list("promptName") {
        let name = text(c["name"])!
        expect(RecipeWire.promptItemName(name, amount: ItemAmount.parse(text(c["amount"]))), text(c["prompt"])!, "amount: prompt name of \(name)")
        amountCases += 1
    }
    expect(amountCases > 60, true, "amount: the fixture's cases ran")
    // The request carries the amount after the name, ticked and optional alike, and a refused
    // name is matched as sent.
    let milk = RecipeIngredientInput(PantryItem(name: "Milk", daysRemaining: 1, expiryDate: Date(timeIntervalSince1970: 1_800_000_000), quantity: 1, amount: "400 ml"))
    let rice = RecipeIngredientInput(PantryItem(name: "Rice", daysRemaining: 9, expiryDate: Date(timeIntervalSince1970: 1_800_500_000), quantity: 1, amount: "1.5 kg"))
    let eggs = RecipeIngredientInput(PantryItem(name: "Eggs", daysRemaining: 3, expiryDate: Date(timeIntervalSince1970: 1_800_200_000), quantity: 6))
    let amountRequest = RecipeRequest(items: [milk, eggs], config: RecipeConfig(), allergens: [], otherItems: [rice])
    let amountWire = RecipeWire.request(for: amountRequest, kind: .recipe, courses: 2, requestID: UUID(), withOptional: true)!
    expect(amountWire.ingredients.map(\.name), ["Milk 400 ml", "Eggs"], "amount: ticked names as sent")
    expect(amountWire.optionalIngredients?.map(\.name), ["Rice 1.5 kg"], "amount: optional names as sent")
    let refusedWire = RecipeWire.request(for: amountRequest, kind: .recipe, courses: 2, requestID: UUID(), excluding: ["milk 400 ml"])!
    expect(refusedWire.ingredients.map(\.name), ["Eggs"], "amount: a refused name with its amount left out")
} else {
    failures += 1
    print("FAIL amount: fixture not read at \(amountPath)")
}

if failures > 0 {
    print("\(failures) failed")
    exit(1)
}
print("RecipeConfigCheck: all passed")
