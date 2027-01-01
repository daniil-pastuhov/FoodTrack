import Foundation

// The Recipes screen's pure rules (owner's decisions 2026-12-05), a hand port of shared's
// `RecipeIndex.kt`, `OwnRecipe.kt` and `RecipeWish.kt`, name for name where it can be. Both run
// the shared table shared/src/androidHostTest/fixtures/recipes_home.json (Android
// `RecipesHomeFixtureTest`, iOS `iosApp/RecipeConfigCheck/check.sh`). A rule change changes both
// and the table.

/// The index: which saved recipes use food in the pantry, how much of each is at home, search.
/// Android: `RecipeIndex.kt`.
enum RecipeLibrary {
    /// `MAX_RECIPE_SUGGESTIONS`.
    static let maxSuggestions = 6

    /// `foldName`: compatibility-decomposed with every combining mark (and format character)
    /// dropped, so accents don't count but "ø" stays itself, lower case, and every run of anything
    /// that isn't a letter or a digit one space, trimmed.
    static func folded(_ text: String) -> String {
        var out = ""
        var gap = false
        for scalar in text.decomposedStringWithCompatibilityMapping.unicodeScalars {
            switch scalar.properties.generalCategory {
            case .nonspacingMark, .spacingMark, .enclosingMark, .format:
                continue
            case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter, .decimalNumber:
                if gap && !out.isEmpty { out += " " }
                gap = false
                out += String(scalar).lowercased()
            default:
                gap = true
            }
        }
        return out
    }

    /// Little words that say nothing about the food. Android: `NAME_STOP_WORDS`.
    static let stopWords: Set<String> = [
        "and", "or", "of", "with", "the", "a", "an", "for", "in",
        "og", "eller", "med", "av", "til", "i", "en", "et",
        "и", "или", "с", "со", "в", "для",
        "y", "o", "de", "del", "con", "la", "el", "los", "las",
        "und", "oder", "mit", "der", "die", "das", "von",
        "ou", "avec", "le", "les", "du", "des", "au", "aux",
        "och", "pa", "af",
    ]

    /// `nameWords`: the folded words of two letters or more, without digits or little words.
    static func words(_ name: String) -> [String] {
        folded(name).split(separator: " ").map(String.init).filter { word in
            word.utf16.count >= 2 && !word.unicodeScalars.contains { $0.properties.numericType == .decimal } && !stopWords.contains(word)
        }
    }

    /// Endings a plural adds. Android: `PLURAL_ENDINGS`.
    static let pluralEndings: Set<String> = ["s", "es", "er", "ar", "or", "n", "e", "x", "ы", "и", "а", "я", "ов", "ей", "ев"]
    /// Final letters a Russian word swaps between singular and plural. Android: `CYRILLIC_SWAPS`.
    static let cyrillicSwaps: Set<Character> = ["а", "я", "о", "е", "и", "ы", "ь", "й"]

    /// `wordsMatch`: equal; the longer is the shorter (three letters or more) plus a plural
    /// ending; "berries" / "berry"; or two words of four letters or more that differ only in a
    /// final Cyrillic vowel.
    static func sameWord(_ a: String, _ b: String) -> Bool {
        if a == b { return true }
        let (short, long) = a.utf16.count <= b.utf16.count ? (a, b) : (b, a)
        let s = Array(short), l = Array(long)
        if short.utf16.count >= 3, long.hasPrefix(short), pluralEndings.contains(String(l[s.count...])) { return true }
        if long.hasSuffix("ies"), short.hasSuffix("y"), short.utf16.count >= 3, l.dropLast(3) == s.dropLast(1) { return true }
        let x = Array(a), y = Array(b)
        if x.count == y.count, x.count >= 4, x.dropLast() == y.dropLast(),
           let xl = x.last, let yl = y.last, cyrillicSwaps.contains(xl), cyrillicSwaps.contains(yl) { return true }
        return false
    }

    private static func allIn(_ part: [String], _ whole: [String]) -> Bool {
        part.allSatisfy { w in whole.contains { sameWord(w, $0) } }
    }

    /// `namesMatch`: one name's words all appear among the other's, so "Leeks" ~ "Leek" and
    /// "potatoes" ~ "Baby potatoes". A name without a word of its own matches nothing.
    static func sameFood(_ ingredient: String, _ item: String) -> Bool {
        let a = words(ingredient), b = words(item)
        guard !a.isEmpty, !b.isEmpty else { return false }
        return allIn(a, b) || allIn(b, a)
    }

    /// `sameName`: word for word both ways; how an ingredient is told to be a staple.
    static func sameName(_ a: String, _ b: String) -> Bool {
        let x = words(a), y = words(b)
        return !x.isEmpty && !y.isEmpty && allIn(x, y) && allIn(y, x)
    }

    /// One name a recipe is found by; `staple`: the recipe marked it as one of the person's.
    /// Android: `RecipeIndexName`.
    struct IndexName: Equatable {
        let name: String
        var staple = false
    }

    /// `recipeIndexNames`: the ingredients' names tidied into shopping entries
    /// (`RecipeShopping.tidyNames`, "Salt, pepper" is two), or for an own recipe shown as its
    /// text its "Ingredients found". Never water; each once (`folded`).
    static func indexEntries(of recipe: Recipe) -> [IndexName] {
        let raw: [IndexName]
        if recipe.isOwnText {
            raw = (recipe.own?.ingredients ?? []).map { IndexName(name: $0.trimmingCharacters(in: .whitespacesAndNewlines)) }
        } else {
            raw = recipe.ingredients.flatMap { ingredient -> [IndexName] in
                let staple = ingredient.stapleName != nil
                let tidied = RecipeShopping.tidyNames(ingredient.name)
                let names = tidied.isEmpty ? [ingredient.name.trimmingCharacters(in: .whitespacesAndNewlines)] : tidied
                return names.map { IndexName(name: $0, staple: staple) }
            }
        }
        var seen = Set<String>()
        return raw.filter { entry in
            let key = folded(entry.name)
            guard !entry.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, !RecipeShopping.isPlainWater(entry.name), !key.isEmpty else { return false }
            return seen.insert(key).inserted
        }
    }

    static func indexNames(of recipe: Recipe) -> [String] { indexEntries(of: recipe).map(\.name) }

    static func indexNames(of entry: SavedRecipe) -> [String] {
        entry.recipe.map(indexNames(of:)) ?? []
    }

    /// `recipeAtHome`: each index name that matches a pantry item counts once; names that are
    /// staples (marked so, or the same name as one of `staples`) count neither way, water never.
    /// `soonest`: the matched item nearest its date (ties: the first by folded name).
    static func atHome<Item>(_ recipe: Recipe, pantry: [Item], name: (Item) -> String, daysLeft: (Item) -> Int, staples: [String]) -> RecipeAtHome<Item> {
        let names = countedEntries(of: recipe, staples: staples)
        var matched = 0
        var soonest: Item?
        for entry in names {
            let found = pantry.filter { sameFood(entry.name, name($0)) }
            guard let first = found.min(by: { a, b in
                daysLeft(a) != daysLeft(b) ? daysLeft(a) < daysLeft(b) : folded(name(a)) < folded(name(b))
            }) else { continue }
            matched += 1
            if soonest == nil || daysLeft(first) < daysLeft(soonest!) { soonest = first }
        }
        return RecipeAtHome(atHome: matched, total: names.count, soonest: soonest)
    }

    /// The index names that count against the pantry: never a staple (marked so, or the same name
    /// as one of `staples`), never water. Android: `countedIndexNames`.
    static func countedEntries(of recipe: Recipe, staples: [String]) -> [IndexName] {
        indexEntries(of: recipe).filter { entry in !entry.staple && !staples.contains { sameName(entry.name, $0) } }
    }

    /// `livePastDate`: the past-date warning a saved recipe shows when opened later (owner's
    /// decision 2026-12-05): the pantry items past their date today that the recipe uses by its
    /// index names (`sameFood`, as the suggestions match), staples and water never. Most days over
    /// first, then by folded name; each pantry name once. A result that has just arrived shows its
    /// stored `pastDate` instead, which stays in the payload untouched.
    static func livePastDate<Item>(_ recipe: Recipe, pantry: [Item], name: (Item) -> String, daysLeft: (Item) -> Int, staples: [String]) -> [PastDateItem] {
        let past = pantry.filter { daysLeft($0) < 0 }
        guard !past.isEmpty else { return [] }
        let names = countedEntries(of: recipe, staples: staples)
        let matched = past.filter { item in names.contains { sameFood($0.name, name(item)) } }.sorted { a, b in
            if daysLeft(a) != daysLeft(b) { return daysLeft(a) < daysLeft(b) }
            let fa = folded(name(a)), fb = folded(name(b))
            if fa != fb { return fa < fb }
            return name(a) < name(b)
        }
        var seen = Set<String>()
        return matched.filter { seen.insert(folded(name($0))).inserted }.map { PastDateItem(name: name($0), daysOver: -daysLeft($0)) }
    }

    /// A pantry item as the live warnings read it (Android `HomeItem`).
    struct HomeItem: Equatable {
        let name: String
        let daysLeft: Int
    }

    /// Every name the person's staples answer to (`Staples.matchKeys`, every language of a
    /// preset): never "at home", never in a warning. Android: `RecipeUiState.stapleMatchNames`.
    static func stapleMatchNames(_ rows: [StapleRow]) -> [String] {
        rows.reduce(into: Set<String>()) { $0.formUnion(Staples.matchKeys($1.staple)) }.sorted()
    }

    /// `recipeSuggestions`: saved single recipes (never a menu) with an ingredient at home, the
    /// one whose matched item is nearest its date first, then more matches, then favourites, then
    /// the newest, then the id; at most `limit`.
    static func suggestions<Item>(
        _ saved: [SavedRecipe],
        pantry: [Item],
        name: (Item) -> String,
        daysLeft: (Item) -> Int,
        staples: [String],
        limit: Int = maxSuggestions
    ) -> [RecipeSuggestion<Item>] {
        guard !pantry.isEmpty else { return [] }
        var found: [(suggestion: RecipeSuggestion<Item>, days: Int)] = []
        for entry in saved where entry.kind == .recipe {
            guard let recipe = entry.recipe else { continue }
            let stand = atHome(recipe, pantry: pantry, name: name, daysLeft: daysLeft, staples: staples)
            guard stand.atHome > 0, let soonest = stand.soonest else { continue }
            found.append((RecipeSuggestion(entry: entry, atHome: stand.atHome, total: stand.total, soonest: soonest), daysLeft(soonest)))
        }
        found.sort { a, b in
            if a.days != b.days { return a.days < b.days }
            if a.suggestion.atHome != b.suggestion.atHome { return a.suggestion.atHome > b.suggestion.atHome }
            if a.suggestion.entry.isFavorite != b.suggestion.entry.isFavorite { return a.suggestion.entry.isFavorite }
            if a.suggestion.entry.createdAt != b.suggestion.entry.createdAt { return a.suggestion.entry.createdAt > b.suggestion.entry.createdAt }
            return a.suggestion.entry.id > b.suggestion.entry.id
        }
        return found.prefix(max(0, limit)).map(\.suggestion)
    }

    /// `savedMatchesQuery`: the folded query inside the title shown, an index name, or for a
    /// menu any dish's title or index name. Blank matches everything.
    static func matches(_ entry: SavedRecipe, query: String, title: String) -> Bool {
        let q = folded(query)
        guard !q.isEmpty else { return true }
        func hit(_ text: String) -> Bool { folded(text).contains(q) }
        if hit(title) { return true }
        switch entry.content {
        case .recipe(let recipe):
            return hit(recipe.title) || indexNames(of: recipe).contains(where: hit)
        case .menu(let menu):
            return menu.days.contains { day in
                day.courses.contains { hit($0.recipe.title) || indexNames(of: $0.recipe).contains(where: hit) }
            }
        }
    }

    /// At most `max` Unicode code points, never cut inside one (`cutCodePoints`).
    static func cut(_ text: String, max: Int) -> String {
        guard text.unicodeScalars.count > max else { return text }
        var scalars = String.UnicodeScalarView()
        scalars.append(contentsOf: text.unicodeScalars.prefix(max))
        return String(scalars)
    }
}

/// An own recipe's "at home" marks, from the pantry as it is now: an ingredient is marked when
/// one of its shopping entries names a pantry item (`RecipeLibrary.sameFood`), never water or a
/// staple. Other recipes keep the marks they were written with.
enum OwnRecipeMarks {
    static func marked(_ recipe: Recipe, pantryNames: [String], staples: [String]) -> Recipe {
        // The person's: written down, or imported from photos (whose amounts carry no marks).
        guard recipe.isPersons else { return recipe }
        var marked = recipe
        marked.ingredients = recipe.ingredients.map { ingredient in
            var ingredient = ingredient
            ingredient.fromPantry = isAtHome(ingredient.name, pantryNames: pantryNames, staples: staples)
            return ingredient
        }
        return marked
    }

    static func isAtHome(_ name: String, pantryNames: [String], staples: [String]) -> Bool {
        let entries = RecipeShopping.tidyNames(name).filter { entry in
            !RecipeShopping.isPlainWater(entry) && !staples.contains { RecipeLibrary.sameName(entry, $0) }
        }
        return entries.contains { entry in pantryNames.contains { RecipeLibrary.sameFood(entry, $0) } }
    }

    /// "N of M ingredients at home" for an own recipe.
    static func atHome(_ recipe: Recipe, pantryNames: [String], staples: [String]) -> RecipeAtHome<String> {
        RecipeLibrary.atHome(recipe, pantry: pantryNames, name: { $0 }, daysLeft: { _ in 0 }, staples: staples)
    }
}

/// A recipe against the pantry (Android `RecipeAtHome`: matched, total, soonest).
struct RecipeAtHome<Item> {
    let atHome: Int
    let total: Int
    let soonest: Item?
}

/// One "Cook with what you have" card.
struct RecipeSuggestion<Item> {
    let entry: SavedRecipe
    let atHome: Int
    let total: Int
    let soonest: Item
}

// MARK: Own recipes (Android OwnRecipe.kt)

extension OwnRecipeText {
    /// `OWN_RECIPE_NAME_MAX`, `OWN_RECIPE_TEXT_MAX`, `OWN_TIDY_TEXT_MAX`.
    static let maxName = 80
    static let maxText = 10_000
    static let maxTidyText = 4_000
    /// The text's counter shows from this many code points on. Android: `OWN_TEXT_COUNTER_FROM`.
    static let counterFrom = 9_000

    /// "9120 / 10000" under the text near the cap, in code points as the cap is; nil otherwise.
    static func counter(_ text: String) -> String? {
        let count = text.unicodeScalars.count
        return count >= counterFrom ? "\(count) / \(maxText)" : nil
    }

    /// `canSaveOwnRecipe`: a name and some text.
    static func canSave(name: String, text: String) -> Bool {
        !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// `ownRecipeOf`: the own recipe as saved. The name trimmed and cut to 80 code points, the
    /// meal (never Any), the text trimmed and cut to 10,000, "Ingredients found" with `edits`.
    /// With `tidied` (laid out from this very text) its ingredients, steps, time and servings
    /// come along; the text stays the source of truth either way.
    static func recipe(name: String, meal: RecipeMealType?, text: String, edits: OwnIngredientEdits, tidied: Recipe? = nil) -> Recipe {
        let kept = RecipeLibrary.cut(text.trimmingCharacters(in: .whitespacesAndNewlines), max: maxText)
        let own = OwnRecipeText(text: kept, ingredients: edits.ingredients(text: kept), removed: edits.removed, added: edits.added, tidied: tidied != nil)
        let title = RecipeLibrary.cut(
            name.trimmingCharacters(in: .whitespacesAndNewlines).components(separatedBy: .whitespacesAndNewlines).filter { !$0.isEmpty }.joined(separator: " "),
            max: maxName
        )
        var recipe = tidied ?? Recipe(title: title, summary: "", minutes: 0, servings: 0, difficulty: .easy, ingredients: [], steps: [], source: .own)
        recipe.title = title
        recipe.meal = meal == .any ? nil : meal
        recipe.source = .own
        recipe.own = own
        recipe.pastDate = []
        recipe.requestId = nil
        recipe.picture = nil
        recipe.stepPictures = []
        return recipe
    }
}

/// The person's changes to "Ingredients found", kept while the text changes: `removed` never
/// come back from the text (only typed again with Add), `added` stay whatever the text says.
/// Android: `OwnIngredientEdits`.
struct OwnIngredientEdits: Equatable, Sendable {
    var removed: [String] = []
    var added: [String] = []

    /// "Ingredients found" for `text`.
    func ingredients(text: String) -> [String] { ingredients(found: IngredientFinder.find(text)) }

    /// What was found, without the removed ones, then the added ones; each once, at most 40.
    func ingredients(found: [String]) -> [String] {
        let gone = Set(removed.map(RecipeLibrary.folded))
        var seen = Set<String>()
        return (found.filter { !gone.contains(RecipeLibrary.folded($0)) } + added)
            .filter { seen.insert(RecipeLibrary.folded($0)).inserted }
            .prefix(IngredientFinder.maxNames).map { $0 }
    }

    /// A chip tapped away: an added name simply goes; a found one is remembered as removed.
    func removing(_ name: String) -> OwnIngredientEdits {
        let key = RecipeLibrary.folded(name)
        let wasAdded = added.contains { RecipeLibrary.folded($0) == key }
        let wasRemoved = removed.contains { RecipeLibrary.folded($0) == key }
        return OwnIngredientEdits(
            removed: wasAdded || wasRemoved ? removed : removed + [name],
            added: added.filter { RecipeLibrary.folded($0) != key }
        )
    }

    /// A name typed with Add (`IngredientFinder.cleaned`): no longer removed, and kept unless it
    /// is among `found` already.
    func adding(_ raw: String, found: [String]) -> OwnIngredientEdits {
        guard let name = IngredientFinder.cleaned(raw) else { return self }
        let key = RecipeLibrary.folded(name)
        guard !key.isEmpty else { return self }
        let known = found.contains { RecipeLibrary.folded($0) == key } || added.contains { RecipeLibrary.folded($0) == key }
        return OwnIngredientEdits(
            removed: removed.filter { RecipeLibrary.folded($0) != key },
            added: known ? added : added + [name]
        )
    }
}

/// "Ingredients found", a deterministic rule (no model). Android: `findOwnIngredients`.
enum IngredientFinder {
    /// `OWN_INGREDIENTS_MAX`, `OWN_INGREDIENT_NAME_MAX`.
    static let maxNames = 40
    static let maxNameLength = 40

    static let ingredientHeadings: Set<String> = [
        "ingredients", "ingredient", "you will need", "you need", "what you need",
        "ingredienser", "ingrediensene", "du trenger", "du behover", "du skal bruge",
        "ингредиенты", "ингредиенты продукты", "продукты", "состав", "вам понадобится", "понадобится",
        "ingredientes", "necesitas",
        "zutaten", "sie brauchen", "du brauchst",
        "il vous faut",
    ]

    static let methodHeadings: Set<String> = [
        "method", "methods", "steps", "instructions", "directions", "preparation", "how to make it", "how to make",
        "fremgangsmate", "slik gjor du", "framgangsmate", "gor sa har", "tillagning", "instruktioner",
        "fremgangsmade", "sadan gor du", "tilberedning", "приготовление", "способ приготовления", "как приготовить", "шаги",
        "preparacion", "elaboracion", "instrucciones", "pasos", "modo de preparacion",
        "zubereitung", "anleitung", "schritte", "so geht s", "so gehts",
        "etapes", "deroulement", "realisation", "recette",
    ]

    static let unitWords: Set<String> = [
        "g", "gr", "gram", "grams", "gramme", "grammes", "kg", "mg", "ml", "cl", "dl", "l", "liter", "liters", "litre", "litres",
        "oz", "lb", "lbs", "pound", "pounds", "cup", "cups", "tbsp", "tbs", "tsp", "tablespoon", "tablespoons", "teaspoon", "teaspoons",
        "pinch", "pinches", "clove", "cloves", "can", "cans", "tin", "tins", "slice", "slices", "piece", "pieces", "handful", "handfuls",
        "bunch", "bunches", "pack", "packs", "packet", "packets", "jar", "jars", "sprig", "sprigs", "stick", "sticks", "dash", "x",
        "stk", "stykk", "ss", "ts", "spsk", "tsk", "msk", "krm", "st", "fedd", "fed", "boks", "pakke", "pakker", "neve", "klype", "skive", "skiver",
        "nypa", "klyfta", "klyftor", "burk", "burkar", "pase", "dase", "daser", "knivspids",
        "г", "гр", "кг", "мл", "л", "ст", "стл", "чл", "шт", "штук", "штуки", "щепотка", "зубчик", "зубчика", "зубчиков", "стакан", "стакана", "банка", "пучок", "ложка", "ложки",
        "cucharada", "cucharadas", "cucharadita", "cucharaditas", "taza", "tazas", "pizca", "diente", "dientes", "lata", "latas", "rodaja", "puñado", "punado",
        "el", "tl", "prise", "zehe", "zehen", "stuck", "bund", "dose", "dosen", "tasse", "tassen", "becher", "pck", "packung", "scheibe", "scheiben",
        "cas", "cac", "cuillere", "cuilleres", "gousse", "gousses", "pincee", "tranche", "tranches", "boite", "sachet", "verre", "botte",
    ]

    static let amountLinks: Set<String> = ["of", "de", "d", "af", "av"]
    static let bullets = Set("-–—•*·▪●○◦►✓✔")
    static let fractions = Set("½¼¾⅓⅔⅛⅜⅝⅞")
    private static let fractionClass = "½¼¾⅓⅔⅛⅜⅝⅞"

    private static let stepNumber = try! NSRegularExpression(
        pattern: "^([0-9]{1,2}\\s*[.)]\\s+\\S|step\\s*[0-9]|шаг\\s*[0-9]|paso\\s*[0-9]|schritt\\s*[0-9]|etape\\s*[0-9]|steg\\s*[0-9]|trinn\\s*[0-9]|trin\\s*[0-9])",
        options: [.caseInsensitive]
    )
    private static let leadingAmount = try! NSRegularExpression(pattern: "^[0-9\(fractionClass).,/]+")
    private static let trailingAmount = try! NSRegularExpression(pattern: "\\s+[0-9\(fractionClass)][0-9\(fractionClass).,/\\s]*\\s*\\p{L}{0,12}\\.?$")
    private static let parentheses = try! NSRegularExpression(pattern: "\\([^)]*\\)")
    private static let brackets = try! NSRegularExpression(pattern: "\\[[^\\]]*\\]")

    private static func isDigit(_ c: Character) -> Bool {
        c.unicodeScalars.count == 1 && c.unicodeScalars.first!.properties.numericType == .decimal
    }

    private static func isStep(_ line: String) -> Bool {
        stepNumber.firstMatch(in: line, range: NSRange(line.startIndex..., in: line)) != nil
    }

    private static func startsWithAmount(_ line: String) -> Bool { line.first.map { isDigit($0) || fractions.contains($0) } ?? false }
    private static func startsWithBullet(_ line: String) -> Bool { line.first.map { bullets.contains($0) } ?? false }

    /// A heading of `headings`: what follows its colon, "" without one; nil for another line.
    private static func heading(_ line: String, _ headings: Set<String>) -> String? {
        let colon = line.firstIndex(of: ":")
        let head = colon.map { String(line[..<$0]) } ?? line
        guard headings.contains(RecipeLibrary.folded(head)) else { return nil }
        return colon.map { String(line[line.index(after: $0)...]).trimmingCharacters(in: .whitespacesAndNewlines) } ?? ""
    }

    /// The ingredient names in the person's text: lines under an ingredients heading up to a
    /// method heading or a numbered step; else every line that starts with an amount or a bullet
    /// (never a numbered step); else the first block of short lines when it has two or more. Each
    /// line cut at semicolons and commas as the shopping list tidies names, amounts, units and
    /// brackets taken off; a name of more than six words is dropped. Each once, at most 40 of at
    /// most 40 code points. Never fails.
    static func find(_ text: String) -> [String] {
        var keys = Set<String>()
        var out: [String] = []
        for line in lines(text) where !isSentence(line) {
            let body = String(line.drop(while: { bullets.contains($0) || $0.isWhitespace }))
            for part in body.split(separator: ";", omittingEmptySubsequences: false) {
                for entry in RecipeShopping.tidyNames(stripAmount(String(part))) {
                    guard let name = cleanedFound(entry) else { continue }
                    if keys.insert(RecipeLibrary.folded(name)).inserted { out.append(name) }
                    if out.count >= maxNames { return out }
                }
            }
        }
        return out
    }

    /// `ownIngredientLines`: the lines of the person's text that hold its ingredients, whole as
    /// written (amounts, parentheses and preparation notes included): what `find` takes its names
    /// from, and what an edited import's allergens are matched against beside them
    /// (`ImportRules.allergenMatches`), since a name leaves some of the line out.
    static func lines(_ text: String) -> [String] {
        // Control characters (a NUL, an escape...) are never part of a name: dropped, line breaks and
        // tabs kept. CR LF is one Character in Swift, so Windows' line breaks split as one (Android
        // turns them into one first).
        let kept = RecipeLibrary.cut(text, max: OwnRecipeText.maxText).unicodeScalars.filter { scalar in
            scalar.properties.generalCategory != .control || scalar == "\n" || scalar == "\r" || scalar == "\t"
        }
        let lines = String(String.UnicodeScalarView(kept))
            .split(omittingEmptySubsequences: false, whereSeparator: { $0 == "\n" || $0 == "\r" || $0 == "\r\n" })
            .map { String($0).trimmingCharacters(in: .whitespacesAndNewlines) }
        var candidates: [String] = []
        if let start = lines.firstIndex(where: { heading($0, ingredientHeadings) != nil }) {
            if let inline = heading(lines[start], ingredientHeadings), !inline.isEmpty { candidates.append(inline) }
            for line in lines.dropFirst(start + 1) {
                if heading(line, methodHeadings) != nil || isStep(line) { break }
                if !line.isEmpty { candidates.append(line) }
            }
        }
        if candidates.isEmpty {
            candidates = lines.filter { (startsWithAmount($0) || startsWithBullet($0)) && !isStep($0) }
        }
        if candidates.isEmpty {
            let block = Array(lines.drop(while: { $0.isEmpty }).prefix(while: { !$0.isEmpty }))
            if block.count >= 2, block.allSatisfy({ $0.utf16.count <= 50 && !$0.hasSuffix(".") }) {
                candidates = Array(block.dropFirst(block.count > 2 && block[0].hasSuffix(":") ? 1 : 0))
            }
        }
        return candidates
    }

    private static func isSentence(_ line: String) -> Bool {
        (line.hasSuffix(".") || line.hasSuffix("!")) && line.split(whereSeparator: { $0.isWhitespace }).count >= 3
    }

    /// `part` without its leading amount ("200 g", "1 1/2 cups of", "2 x", "½") and units.
    static func stripAmount(_ part: String) -> String {
        var words = part.trimmingCharacters(in: .whitespacesAndNewlines).split(whereSeparator: { $0.isWhitespace }).map(String.init)
        var stripped = false
        while let word = words.first {
            let foldedWord = RecipeLibrary.folded(word).replacingOccurrences(of: " ", with: "")
            let isAmount = word.allSatisfy { isDigit($0) || fractions.contains($0) || ".,/-–x×".contains($0) }
                && word.contains { isDigit($0) || fractions.contains($0) }
            var amountWithUnit = false
            if let match = leadingAmount.firstMatch(in: word, range: NSRange(word.startIndex..., in: word)),
               let range = Range(match.range, in: word) {
                amountWithUnit = unitWords.contains(RecipeLibrary.folded(String(word[range.upperBound...])).replacingOccurrences(of: " ", with: ""))
            }
            if isAmount || amountWithUnit {
                words.removeFirst()
                stripped = true
            } else if stripped && (unitWords.contains(foldedWord) || amountLinks.contains(foldedWord)) {
                words.removeFirst()
            } else {
                break
            }
        }
        return words.joined(separator: " ")
    }

    private static func replacing(_ regex: NSRegularExpression, in text: String, with template: String) -> String {
        regex.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..., in: text), withTemplate: template)
    }

    /// A found entry made a name. Android: `cleanFoundName`.
    private static func cleanedFound(_ entry: String) -> String? {
        var name = replacing(brackets, in: replacing(parentheses, in: entry, with: " "), with: " ")
        name = stripAmount(name)
        // French and Italian elision after an amount: "2 cuillères d'huile", "1 gousse d'ail".
        name = withoutElision(name)
        // A trailing amount: "Leeks 2", "Flour 200 g".
        if let match = trailingAmount.firstMatch(in: name, range: NSRange(name.startIndex..., in: name)),
           let range = Range(match.range, in: name) {
            let value = String(name[range])
            let unit = RecipeLibrary.folded(String(value.trimmingCharacters(in: .whitespacesAndNewlines)
                .drop(while: { isDigit($0) || fractions.contains($0) || ".,/ ".contains($0) })))
            if unit.isEmpty || unitWords.contains(unit) { name.removeSubrange(range) }
        }
        name = name.trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "-–—:.,*•"))
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .split(whereSeparator: { $0.isWhitespace }).joined(separator: " ")
        guard !name.isEmpty, name.contains(where: { $0.isLetter }) else { return nil }
        guard name.split(separator: " ").count <= 6 else { return nil }
        let key = RecipeLibrary.folded(name)
        if ingredientHeadings.contains(key) || methodHeadings.contains(key) || unitWords.contains(key) { return nil }
        return capitalisedFirst(RecipeLibrary.cut(name, max: maxNameLength).trimmingCharacters(in: .whitespacesAndNewlines))
    }

    /// `name` without a leading elided "d'" or "l'" (straight or curly apostrophe). Android:
    /// `withoutElision`.
    private static func withoutElision(_ name: String) -> String {
        let trimmed = name.drop(while: { $0.isWhitespace })
        let chars = Array(trimmed)
        guard chars.count > 2, "dDlL".contains(chars[0]), "'’".contains(chars[1]) else { return name }
        return String(chars.dropFirst(2).drop(while: { $0.isWhitespace }))
    }

    private static func capitalisedFirst(_ name: String) -> String {
        guard let first = name.first, first.isLowercase else { return name }
        return first.uppercased() + name.dropFirst()
    }

    /// `cleanOwnIngredient`: a name typed into Add, trimmed, spaces made one, cut to 40 code
    /// points; nil when empty.
    static func cleaned(_ raw: String) -> String? {
        let name = RecipeLibrary.cut(
            raw.trimmingCharacters(in: .whitespacesAndNewlines).split(whereSeparator: { $0.isWhitespace }).joined(separator: " "),
            max: maxNameLength
        ).trimmingCharacters(in: .whitespacesAndNewlines)
        return name.isEmpty ? nil : name
    }
}

/// "Tidy into ingredients and steps": the phone's model's layout of the person's text, kept only
/// when faithful to it. Android: `parseOwnTidyReply`'s checks.
enum OwnTidy {
    /// `recipe` as laid out from `text`, or nil when it isn't one or isn't faithful: no
    /// ingredients or steps; an ingredient whose words aren't in the text (invented or translated);
    /// an amount whose numbers aren't in the text; a step of which fewer than half the words of
    /// three letters or more are in the text.
    static func checked(_ recipe: Recipe, text: String) -> Recipe? {
        let textWords = Set(RecipeLibrary.words(text))
        let textNumbers = Set(numbers(in: text))
        func inText(_ word: String) -> Bool { textWords.contains { RecipeLibrary.sameWord(word, $0) } }
        let ingredients = recipe.ingredients
            .map { RecipeIngredient(amount: $0.amount.trimmingCharacters(in: .whitespacesAndNewlines), name: $0.name.trimmingCharacters(in: .whitespacesAndNewlines), fromPantry: false) }
            .filter { !$0.name.isEmpty }
        let steps = recipe.steps.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        guard !ingredients.isEmpty, !steps.isEmpty else { return nil }
        for ingredient in ingredients {
            let words = RecipeLibrary.words(ingredient.name)
            guard !words.isEmpty, words.allSatisfy(inText) else { return nil }
            guard numbers(in: ingredient.amount).allSatisfy(textNumbers.contains) else { return nil }
        }
        for step in steps {
            let words = RecipeLibrary.words(step).filter { $0.utf16.count >= 3 }
            if !words.isEmpty && words.filter(inText).count * 2 < words.count { return nil }
        }
        var tidied = Recipe(
            title: "", summary: "", minutes: min(max(recipe.minutes, 0), 24 * 60),
            servings: (1...12).contains(recipe.servings) ? recipe.servings : 0,
            difficulty: .easy, ingredients: ingredients, steps: steps,
            tip: recipe.tip?.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty, source: .own
        )
        tidied.meal = nil
        return tidied
    }

    private static func numbers(in text: String) -> [String] {
        var out: [String] = []
        var run = ""
        for c in text {
            if c.isASCII && c.isNumber { run.append(c) } else if !run.isEmpty { out.append(run); run = "" }
        }
        if !run.isEmpty { out.append(run) }
        return out
    }
}

private extension String {
    var nilIfEmpty: String? { isEmpty ? nil : self }
}

/// "Describe what you want" (owner's request 2026-12-05). Android: `RecipeWish.kt`;
/// functions/CONTRACT.md "Wish (request)".
enum RecipeWish {
    /// `MAX_WISH_LENGTH`, `WISH_COUNTER_FROM`.
    static let maxLength = 300
    static let counterFrom = 250

    /// `wishInput`: what the field keeps as typed or pasted, leading whitespace dropped, then at
    /// most 300 code points (never cut inside one). Trailing whitespace stays while typing.
    static func cut(_ typed: String) -> String {
        RecipeLibrary.cut(String(typed.drop(while: { $0.isWhitespace })), max: maxLength)
    }

    /// Removed as the server removes them: zero-width characters, the word joiner, the BOM, the
    /// soft hyphen.
    private static let invisible: Set<Unicode.Scalar> = ["\u{200B}", "\u{200C}", "\u{200D}", "\u{2060}", "\u{FEFF}", "\u{AD}"]

    /// `wireWish`: what every route sends, normalised as the server does before it counts:
    /// invisible characters removed, every run of spaces, tabs and line breaks one space, trimmed,
    /// then at most 300 code points; nil when that leaves nothing (an empty wish is never sent).
    static func toSend(_ typed: String) -> String? {
        var scalars = String.UnicodeScalarView()
        var space = false
        for scalar in typed.unicodeScalars where !invisible.contains(scalar) {
            if scalar.properties.isWhitespace {
                space = true
            } else {
                if space && !scalars.isEmpty { scalars.append(" ") }
                space = false
                scalars.append(scalar)
            }
        }
        let wish = RecipeLibrary.cut(String(scalars), max: maxLength).trimmingCharacters(in: .whitespacesAndNewlines)
        return wish.isEmpty ? nil : wish
    }

    /// The counter's number: the field's code points, trimmed.
    static func length(_ typed: String) -> Int {
        cut(typed).trimmingCharacters(in: .whitespacesAndNewlines).unicodeScalars.count
    }

    /// `wishCounter`: "290 / 300" under the field near the cap; nil otherwise.
    static func counter(_ typed: String) -> String? {
        let count = length(typed)
        return count >= counterFrom ? "\(count) / \(maxLength)" : nil
    }

    static func showsCounter(_ typed: String) -> Bool { counter(typed) != nil }

    /// Whether the wish screen offers the server: it can write a recipe now, its last answer said
    /// `acceptsWish`, and either the wish has items ticked (`hasTicks`) or the server also said
    /// `acceptsWishWithoutItems` (`takesWithoutItems`). Otherwise the free routes (and Buy, the
    /// offer) only: the wish is never left out of a server request, and no item is made up.
    /// Android: `wishServerOffered`.
    static func serverOffered(canWrite: Bool, takesWish: Bool, hasTicks: Bool = true, takesWithoutItems: Bool = false) -> Bool {
        canWrite && takesWish && (hasTicks || takesWithoutItems)
    }

    /// How many example ideas the field's placeholder picks from (`recipe_wish_idea_1` ... `_10`).
    static let ideaCount = 10

    /// `wishIdeaIndex`: which example idea the field shows for `seed` (any integer, negative
    /// too), 0 with no ideas. Picked once per opening of the screen.
    static func ideaIndex(seed: Int, count: Int) -> Int {
        guard count > 0 else { return 0 }
        return ((seed % count) + count) % count
    }

    /// The phone's model's opening for a wish with no items ticked: the wish is the dish.
    static func onDeviceOpening(_ wish: String) -> String {
        "Write one home-cooking recipe for this wish: " + RecipeLibrary.cut(wish.trimmingCharacters(in: .whitespacesAndNewlines), max: maxLength)
            + "\nIt is a wish, not a rule: keep to every rule below."
    }

    /// `onDeviceWishLine`: the phone's model's soft line (English, as its other instructions).
    static func onDeviceLine(_ wish: String) -> String {
        "What I would like (a wish, not a rule: use the items above first, never drop one of them for it, "
            + "and keep to every rule below): " + RecipeLibrary.cut(wish.trimmingCharacters(in: .whitespacesAndNewlines), max: maxLength)
    }
}

// MARK: Live past-date warnings (Android RecipeIndex.kt)

extension Recipe {
    /// This recipe with `pastDate` worked out live (`RecipeLibrary.livePastDate`). Android:
    /// `withLivePastDate`.
    func withLivePastDate(_ pantry: [RecipeLibrary.HomeItem], staples: [String]) -> Recipe {
        var recipe = self
        recipe.pastDate = RecipeLibrary.livePastDate(self, pantry: pantry, name: \.name, daysLeft: \.daysLeft, staples: staples)
        return recipe
    }

    /// The recipe as its page shows it: one that has just arrived warns as it was written, any
    /// other live. The person's own and an imported one had no ticked items to store a warning
    /// from, so theirs is live at once. Android: `RecipeResultScreen`.
    func withShownPastDate(justWritten: Bool, _ pantry: [RecipeLibrary.HomeItem], staples: [String]) -> Recipe {
        justWritten && !isOwn && !isImported ? self : withLivePastDate(pantry, staples: staples)
    }
}

extension RecipeMenuDay {
    /// A menu day's warning: every past-date item its dishes carry, in order, each name once.
    /// Android: `MenuDay.pastDateShare`.
    var pastDateShare: [PastDateItem] {
        var seen = Set<String>()
        return courses.flatMap(\.recipe.pastDate).filter { seen.insert(RecipeLibrary.folded($0.name)).inserted }
    }
}

extension RecipeMenu {
    /// A saved menu opened later: each dish's warning live, each day's the union of its dishes',
    /// and the menu's every one of them, most days over first. Android: `Menu.withLivePastDate`.
    func withLivePastDate(_ pantry: [RecipeLibrary.HomeItem], staples: [String]) -> RecipeMenu {
        var menu = self
        menu.days = days.map { day in
            var day = day
            day.courses = day.courses.map { course in
                var course = course
                course.recipe = course.recipe.withLivePastDate(pantry, staples: staples)
                return course
            }
            return day
        }
        let all = menu.days.flatMap(\.pastDateShare).sorted { a, b in
            if a.daysOver != b.daysOver { return a.daysOver > b.daysOver }
            let fa = RecipeLibrary.folded(a.name), fb = RecipeLibrary.folded(b.name)
            if fa != fb { return fa < fb }
            return a.name < b.name
        }
        var seen = Set<String>()
        menu.pastDate = all.filter { seen.insert(RecipeLibrary.folded($0.name)).inserted }
        return menu
    }
}
