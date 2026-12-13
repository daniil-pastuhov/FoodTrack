import Foundation

/// The words each free route sends. Pure functions of a `RecipeRequest`, so the configuration
/// and the allergen list shape both routes the same way. Ported by hand, as the rest of iOS is,
/// from Android's `RecipePromptBuilder.kt`.
enum RecipePromptBuilder {
    /// The prompt shared to another AI app, in the app's language: the ticked items soonest
    /// first, then the preferences. It names a recipe language only when the person chose one,
    /// since the prompt itself is already in the app's.
    static func sharePrompt(for request: RecipeRequest) -> String {
        let items = request.items
            .map { "- " + L10n.recipePromptItem(name: RecipeWire.promptItemName($0.name, amount: $0.amount), expiry: $0.expiryText) }
            .joined(separator: "\n")
        let preferences = sharePreferences(request)
            .map { "- " + $0 }
            .joined(separator: "\n")
        // The cook chose to use these despite their date: said once, without the names, which
        // each item's line already marks, so the other AI doesn't drop them.
        let past = request.items.filter { $0.daysRemaining < 0 }.count
        let pastLine = past == 0 ? "" : "\n\n" + L10n.recipePromptPastDate(count: past)
        // "Describe what you want": one line after the items, a wish after the pantry.
        let wish = request.wish.flatMap(RecipeWish.toSend)
        let wishLine = wish.map { "\n\n" + L10n.recipePromptWish($0) } ?? ""
        // A wish with nothing ticked: no groceries list, the wish is the dish.
        let opening = wish != nil && request.items.isEmpty
            ? L10n.recipePromptWishIntro + wishLine
            : L10n.recipePromptIntro + "\n\n" + items + pastLine + wishLine
        return opening + otherItemsSection(request.otherItems)
            + staplesSection(request.staples)
            + "\n\n" + L10n.recipePromptPreferencesIntro + "\n" + preferences
    }

    /// The person's staples after the other items: one line each, no date, as basics the recipe
    /// may use and never has to. Empty without any. At most 20 names of 40 characters, so uncapped.
    /// Android: `buildRecipePrompt`'s `staples`.
    static func staplesSection(_ staples: [String]) -> String {
        guard !staples.isEmpty else { return "" }
        return "\n\n" + L10n.recipePromptStaplesIntro + "\n" + staples.map { "- " + $0 }.joined(separator: "\n")
    }

    /// Cap on the "other items" section, in characters, as `MAX_OTHER_ITEMS_CHARS` on Android:
    /// share sheets degrade on very large strings.
    static let maxOtherItemsChars = 20_000

    /// "Send all products": the rest of the pantry after the main list, soonest first, each with
    /// how long it has left, as items the recipe may use as well; cut at `maxOtherItemsChars`
    /// with a note of how many were left out. Empty without any. Android: `buildRecipePrompt`'s
    /// `otherItems`.
    static func otherItemsSection(_ others: [RecipeIngredientInput]) -> String {
        guard !others.isEmpty else { return "" }
        var section = ""
        var included = 0
        for item in others {
            let line = "- " + L10n.recipePromptItem(name: RecipeWire.promptItemName(item.name, amount: item.amount), expiry: item.expiryText)
            let lengthIfAdded = section.count + (section.isEmpty ? 0 : 1) + line.count
            if lengthIfAdded > maxOtherItemsChars { break }
            if !section.isEmpty { section += "\n" }
            section += line
            included += 1
        }
        guard included > 0 else { return "" }
        var text = "\n\n" + L10n.recipePromptOtherItemsIntro + "\n" + section
        if others.count > included { text += "\n" + L10n.recipePromptOtherItemsOmitted(others.count - included) }
        return text
    }

    /// One line per preference, in the order the form shows them. "Any" and "None" are left out:
    /// they ask for nothing.
    static func sharePreferences(_ request: RecipeRequest) -> [String] {
        let config = request.config
        var lines = [
            L10n.recipePromptDifficulty(config.difficulty),
            L10n.recipePromptDetail(config.detail),
            L10n.recipePromptServings(config.servings),
        ]
        if let minutes = config.maxMinutes {
            lines.append(L10n.recipePromptMaxMinutes(minutes))
        }
        if let minutes = config.minMinutes {
            lines.append(L10n.recipePromptMinMinutes(minutes))
        }
        if !config.mealTypes.isEmpty {
            lines.append(L10n.recipePromptMeals(RecipeChoices.orderedMeals(config.mealTypes)))
        }
        // One line per diet: all of them hold. One another implies is not repeated.
        for diet in RecipeChoices.promptDiets(config.diets) {
            lines.append(L10n.recipePromptDiet(diet))
        }
        if let language = config.language {
            lines.append(L10n.recipePromptLanguage(language.endonym))
        }
        // Allergens last, as on Android (`preferenceLines`).
        if !request.allergens.isEmpty {
            lines.append(L10n.recipePromptAllergens(request.allergens.joined(separator: ", ")))
        }
        return lines
    }

    // MARK: On-device model

    /// Instructions for the phone's own model. Written in English, which the model follows most
    /// reliably, and told which language to answer in.
    static func onDeviceInstructions(for request: RecipeRequest) -> String {
        if request.items.isEmpty, request.wish.flatMap(RecipeWish.toSend) != nil {
            return onDeviceWishOnlyInstructions(for: request)
        }
        return """
        You help someone cook with food they already have before it goes off. Write exactly one \
        recipe. Build it around the pantry items listed, using the ones that expire soonest first; \
        it does not have to use all of them, and it may add common staples. Follow every preference \
        exactly. Never include an ingredient that is or contains a listed allergen. Mark an \
        ingredient as from the pantry only when it is one of the listed pantry items, and then \
        copy that item's name exactly as listed into pantryItem, untranslated. Write every other \
        text field in \(request.config.resolvedLanguage.englishName).\(request.otherItems.isEmpty ? "" : " " + onDeviceOtherItemsRule)\
        \(request.items.contains { $0.daysRemaining < 0 } ? " " + onDevicePastDateRule : "")\
        \(request.staples.isEmpty ? "" : " " + onDeviceStaplesRule)
        """
    }

    /// A wish with no pantry items ticked: the dish is the one the wish describes; any items
    /// listed are optional, never required.
    static func onDeviceWishOnlyInstructions(for request: RecipeRequest) -> String {
        """
        You help someone cook at home. Write exactly one recipe, the dish the person's wish \
        describes. Follow every preference exactly. Never include an ingredient that is or \
        contains a listed allergen. Mark an ingredient as from the pantry only when it is one of \
        the listed items, and then copy that item's name exactly as listed into pantryItem, \
        untranslated. Write every other text field in \(request.config.resolvedLanguage.englishName).\
        \(request.otherItems.isEmpty ? "" : " " + onDeviceOtherItemsRule)\
        \(request.staples.isEmpty ? "" : " " + onDeviceStaplesRule)
        """
    }

    /// With staples: what the last list is for. As Android's on-device prompt.
    static let onDeviceStaplesRule = "Basics the person always has may be listed last; use any of them freely if the dish needs them, none is needed, and they are not pantry items: never mark one as from the pantry."

    /// Staples the phone's model sees at most.
    static let maxOnDeviceStaples = 20

    /// The owner's rule: an item past its date is the cook's choice and is used, never dropped
    /// for its age; the app warns about it itself. As Android's on-device prompt.
    static let onDevicePastDateRule = "Items past their date are ones the cook has checked and chosen to use: do not leave them out for their date."

    /// With "Send all products": what the second list is for.
    static let onDeviceOtherItemsRule = """
        Other items the person also has at home may be listed after the pantry items; use one \
        only where it helps the dish, none is needed, and they count as pantry items too.
        """

    /// Items the phone's model sees at most, ticked first, as Android's `MAX_RECIPE_INGREDIENTS`:
    /// its context is small.
    static let maxOnDeviceItems = 30

    static func onDevicePrompt(for request: RecipeRequest) -> String {
        let config = request.config
        var lines: [String] = []
        let main = request.items.prefix(maxOnDeviceItems)
        if main.isEmpty, let wish = request.wish.flatMap(RecipeWish.toSend) {
            // "Describe what you want" with nothing ticked: the wish opens and leads.
            lines.append(RecipeWish.onDeviceOpening(wish))
        } else {
            lines.append("Pantry items, soonest first:")
            lines += main.map { "- \(RecipeWire.promptItemName($0.name, amount: $0.amount)) (\(englishExpiry($0.daysRemaining)))" }
            // "Describe what you want": a soft line right after the items, as Android's.
            if let wish = request.wish.flatMap(RecipeWish.toSend) {
                lines.append("")
                lines.append(RecipeWish.onDeviceLine(wish))
            }
        }
        let extra = request.otherItems.prefix(max(0, maxOnDeviceItems - main.count))
        if !extra.isEmpty {
            lines.append("")
            lines.append("Also at home, use only where it helps, none is needed:")
            lines += extra.map { "- \(RecipeWire.promptItemName($0.name, amount: $0.amount)) (\(englishExpiry($0.daysRemaining)))" }
        }
        if !request.staples.isEmpty {
            lines.append("")
            lines.append("Basics always at home, use any if the dish needs them, none is needed:")
            lines += request.staples.prefix(maxOnDeviceStaples).map { "- \($0)" }
        }
        lines.append("")
        lines.append("Preferences:")
        lines.append("- Difficulty: \(englishDifficulty(config.difficulty))")
        lines.append("- Method: \(englishDetail(config.detail))")
        lines.append("- Servings: \(config.servings)")
        if let minutes = config.maxMinutes {
            lines.append("- Total time: at most \(minutes) minutes")
        }
        // The upper bound is a limit, the lower one only a guide.
        if let minutes = config.minMinutes {
            lines.append("- Aim for about \(minutes) minutes or more; less is fine if the dish needs less")
        }
        let meals = RecipeChoices.orderedMeals(config.mealTypes).map(englishMeal)
        if meals.count == 1 {
            lines.append("- Meal: \(meals[0])")
        } else if meals.count > 1 {
            lines.append("- Meal: suits any one of \(meals.joined(separator: ", "))")
        }
        let diets = RecipeChoices.promptDiets(config.diets).map(englishDiet)
        if diets.count == 1 {
            lines.append("- Diet: \(diets[0])")
        } else if diets.count > 1 {
            lines.append("- Diet: all of \(diets.joined(separator: ", "))")
        }
        if !request.allergens.isEmpty {
            lines.append("- Must not contain: \(request.allergens.joined(separator: ", "))")
        }
        return lines.joined(separator: "\n")
    }

    static func englishExpiry(_ days: Int) -> String {
        switch days {
        case ..<(-1): return "past its date by \(-days) days"
        case -1: return "past its date by 1 day"
        case 0: return "expires today"
        case 1: return "expires tomorrow"
        default: return "expires in \(days) days"
        }
    }

    private static func englishDifficulty(_ difficulty: RecipeDifficulty) -> String {
        switch difficulty {
        case .easy: return "easy, for a beginner"
        case .medium: return "medium"
        case .ambitious: return "ambitious, for a confident cook"
        }
    }

    private static func englishDetail(_ detail: RecipeDetail) -> String {
        switch detail {
        case .brief: return "brief, at most 5 short steps"
        case .standard: return "standard detail"
        case .stepByStep: return "step by step, explaining each step fully"
        }
    }

    private static func englishMeal(_ meal: RecipeMealType) -> String {
        switch meal {
        case .any: return "any"
        case .breakfast: return "breakfast"
        case .lunch: return "lunch"
        case .dinner: return "dinner"
        case .snack: return "a snack"
        case .dessert: return "a dessert"
        }
    }

    private static func englishDiet(_ diet: RecipeDiet) -> String {
        switch diet {
        case .none: return "none"
        case .vegetarian: return "vegetarian"
        case .vegan: return "vegan"
        case .pescatarian: return "pescatarian"
        case .glutenFree: return "gluten-free"
        case .dairyFree: return "dairy-free"
        }
    }

    // MARK: Tidying an own recipe

    /// Instructions for the phone's model laying out a recipe the person wrote: extraction only.
    /// "Tidy into ingredients and steps": extraction only, in the text's own language. The same
    /// rules as Android's `buildOwnTidyPrompt` (whose JSON shape is the `@Generable` type here).
    static let tidyInstructions = """
        Below, between <<< and >>>, is a recipe a person wrote themselves. Restructure it. \
        This is extraction only. Copy every ingredient with its amount exactly as written; never \
        add, drop or change an ingredient or an amount. Copy every step in the order written, split \
        into short steps where the text runs them together; never add, drop or change a step. Keep \
        the language of the text: every value in the same language as the text, word for word where \
        you can. Set minutes and servings only when the text says them, else 0. Leave tip empty \
        unless the text has one.
        """

    static func tidyPrompt(name: String, text: String) -> String {
        "<<<\n" + RecipeLibrary.cut(text.trimmingCharacters(in: .whitespacesAndNewlines), max: OwnRecipeText.maxTidyText) + "\n>>>"
    }

    /// An own recipe as plain text, for its Share: the name, then the text as written, or the
    /// laid-out recipe when it was tidied.
    static func ownPlainText(_ recipe: Recipe) -> String {
        if recipe.isTidied { return plainText(recipe) }
        // The warning follows the screen, as in every shared recipe.
        let warning = L10n.recipePastDateWarning(recipe.pastDate).map { "⚠ " + $0 } ?? ""
        return [recipe.title, warning, recipe.own?.text ?? ""].filter { !$0.isEmpty }.joined(separator: "\n\n")
    }

    // MARK: Sharing a written recipe

    /// A recipe as plain text, for the result screen's Share.
    static func plainText(_ recipe: Recipe) -> String {
        var parts = [recipe.title]
        if let warning = L10n.recipePastDateWarning(recipe.pastDate) { parts.append("⚠ " + warning) }
        if !recipe.summary.isEmpty { parts.append(recipe.summary) }
        let ingredients = recipe.ingredients.map { ingredient in
            "- " + (ingredient.amount.isEmpty ? ingredient.name : "\(ingredient.amount) \(ingredient.name)")
        }
        parts.append(L10n.recipeIngredientsTitle + "\n" + ingredients.joined(separator: "\n"))
        let steps = recipe.steps.enumerated().map { "\($0.offset + 1). \($0.element)" }
        parts.append(L10n.recipeMethodTitle + "\n" + steps.joined(separator: "\n"))
        if let tip = recipe.tip, !tip.isEmpty {
            parts.append(L10n.recipeTipTitle + ": " + tip)
        }
        return parts.joined(separator: "\n\n")
    }

    /// A menu as plain text: each day's heading, then each course and its full recipe.
    static func plainText(_ menu: RecipeMenu) -> String {
        var parts = [L10n.recipeMenuHeading(days: menu.days.count)]
        if let warning = L10n.recipePastDateWarning(menu.pastDate) { parts.append("⚠ " + warning) }
        for day in menu.days {
            let heading = RecipeMenuView.dayTitle(day.date)
            let courses = day.courses.map { course in
                L10n.recipeCourseName(course.course).uppercased() + "\n" + plainText(course.recipe)
            }
            parts.append(([heading.uppercased()] + courses).joined(separator: "\n\n"))
        }
        return parts.joined(separator: "\n\n\n")
    }
}
