import Foundation

/// "Show on the big screen" (2026-12-06, docs/design/src/pages/cast.html): what a second screen
/// (a TV or monitor the phone already shows its screen on, through a cable or AirPlay) shows of a
/// saved recipe, one page at a time, moved from the phone. Nothing here is sent anywhere: the
/// system draws the page on that screen. A port of Android's `shared/.../recipe/RecipeCast.kt`,
/// both checked against `shared/src/androidHostTest/fixtures/recipe_cast.json`
/// (`iosApp/RecipeConfigCheck/check.sh`).
enum RecipeCast {
    /// Most ingredients listed beside a step; the rest are counted ("And 4 more").
    static let sideIngredients = 10
    /// Most ingredients on the first page; the rest are counted.
    static let overviewIngredients = 16
    /// The longest page of the person's own text kept as written, in characters.
    static let pageChars = 360

    struct Ingredient: Equatable {
        var amount: String
        var name: String
        /// The recipe's own "In your pantry".
        var atHome: Bool
    }

    struct Ingredients: Equatable {
        var shown: [Ingredient]
        var more: Int
    }

    /// A recipe as the big screen shows it. Page 0 is the overview (title, picture, ingredients);
    /// page n (1 ≤ n ≤ steps) is step n, with the ingredients beside it.
    struct Deck: Equatable {
        var title: String
        var ingredients: [Ingredient]
        var steps: [String]
        var tip: String?
        /// False for the person's own text kept as written: its pages are their text, not numbered steps.
        var numbered = true

        var pageCount: Int { steps.count + 1 }
        var lastPage: Int { steps.count }
    }

    private static func trimmed(_ s: String) -> String { s.trimmingCharacters(in: .whitespacesAndNewlines) }

    /// `recipe` as the big screen shows it (an own recipe's "at home" marks already applied), or
    /// nil when there is nothing to show.
    static func deck(of recipe: Recipe) -> Deck? {
        let ingredients = recipe.ingredients.compactMap { ingredient -> Ingredient? in
            let name = trimmed(ingredient.name)
            return name.isEmpty ? nil : Ingredient(amount: trimmed(ingredient.amount), name: name, atHome: ingredient.fromPantry)
        }
        let ownText = recipe.isOwnText ? recipe.own?.text : nil
        let steps = ownText.map(textPages) ?? recipe.steps.map(trimmed).filter { !$0.isEmpty }
        if steps.isEmpty && ingredients.isEmpty { return nil }
        let tip = recipe.tip.map(trimmed).flatMap { $0.isEmpty ? nil : $0 }
        return Deck(title: trimmed(recipe.title), ingredients: ingredients, steps: steps, tip: tip, numbered: ownText == nil)
    }

    /// The person's own text as pages: its paragraphs (split at blank lines; CRLF and CR read as
    /// line breaks, control characters other than line breaks and tabs dropped), each at most
    /// `pageChars` long; a longer paragraph split at its line breaks, a longer line at its
    /// sentences, a longer sentence at its last space before the limit.
    static func textPages(_ text: String) -> [String] {
        let unified = text.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n")
        var scalars = String.UnicodeScalarView()
        for s in unified.unicodeScalars where s == "\n" || s == "\t" || !(s.value < 0x20 || (0x7F...0x9F).contains(s.value)) {
            scalars.append(s)
        }
        let paragraphs = String(scalars).components(separatedBy: "\n")
            .reduce(into: [[String]]([[]])) { groups, line in
                if line.allSatisfy({ $0 == " " || $0 == "\t" }) { groups.append([]) } else { groups[groups.count - 1].append(line) }
            }
            .map { trimmed($0.joined(separator: "\n")) }
            .filter { !$0.isEmpty }
        return paragraphs.flatMap { paragraph -> [String] in
            if paragraph.count <= pageChars { return [paragraph] }
            let lines = paragraph.components(separatedBy: "\n").map(trimmed).filter { !$0.isEmpty }
            return packed(lines.flatMap { $0.count <= pageChars ? [$0] : sentences(of: $0) }, separator: "\n")
        }
    }

    private static func packed(_ parts: [String], separator: String) -> [String] {
        var pages: [String] = []
        var current = ""
        for part in parts {
            if current.isEmpty {
                current = part
            } else if current.count + separator.count + part.count <= pageChars {
                current += separator + part
            } else {
                pages.append(current)
                current = part
            }
        }
        if !current.isEmpty { pages.append(current) }
        return pages
    }

    private static func sentences(of line: String) -> [String] {
        let chars = Array(line)
        var found: [String] = []
        var start = 0
        var index = 0
        while index < chars.count - 1 {
            if (chars[index] == "." || chars[index] == "!" || chars[index] == "?") && chars[index + 1] == " " {
                found.append(trimmed(String(chars[start...index])))
                start = index + 2
            }
            index += 1
        }
        if start < chars.count { found.append(trimmed(String(chars[start...]))) }
        let pieces = found.filter { !$0.isEmpty }.flatMap { $0.count <= pageChars ? [$0] : words(of: $0) }
        return packed(pieces, separator: " ")
    }

    private static func words(of sentence: String) -> [String] {
        var pieces: [String] = []
        var rest = Array(sentence)
        while rest.count > pageChars {
            // The last space at or before the limit, as Kotlin's lastIndexOf(' ', limit).
            let space = rest[0...pageChars].lastIndex(of: " ") ?? -1
            let cut = space > 0 ? space : pageChars
            pieces.append(trimmed(String(rest[..<cut])))
            rest = Array(trimmed(String(rest[cut...])))
        }
        if !rest.isEmpty { pieces.append(String(rest)) }
        return pieces
    }

    /// The ingredients beside a step.
    static func side(_ deck: Deck) -> Ingredients { upTo(deck, sideIngredients) }
    /// The ingredients on the first page.
    static func overview(_ deck: Deck) -> Ingredients { upTo(deck, overviewIngredients) }

    /// With one over the limit, that one is listed rather than "And 1 more".
    private static func upTo(_ deck: Deck, _ limit: Int) -> Ingredients {
        let all = deck.ingredients
        if all.count <= limit + 1 { return Ingredients(shown: all, more: 0) }
        return Ingredients(shown: Array(all.prefix(limit)), more: all.count - limit)
    }

    static func next(_ page: Int, _ deck: Deck) -> Int { pageIn(page + 1, deck) }
    static func previous(_ page: Int, _ deck: Deck) -> Int { pageIn(page - 1, deck) }
    /// `page` kept on `deck` after the recipe changed under it: its last page at most.
    static func pageIn(_ page: Int, _ deck: Deck) -> Int { min(max(page, 0), deck.lastPage) }
}
