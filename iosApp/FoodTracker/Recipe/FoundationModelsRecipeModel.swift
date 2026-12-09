import Foundation
import FoundationModels

/// The on-device route through Apple's Foundation Models: free, and nothing leaves the phone.
/// The app still runs from iOS 17, so every use sits behind `#available(iOS 26.0, *)` and the
/// model's own availability check; the framework is weakly linked as a result.
struct FoundationModelsRecipeModel: OnDeviceRecipeModel {
    /// Asked afresh on every call (the tab appearing, the app coming to the front, the recipe
    /// language changing), so nothing stale is kept.
    func availability(for language: RecipeLanguage) -> OnDeviceRecipeAvailability {
        guard #available(iOS 26.0, *) else { return .unsupported }
        let model = SystemLanguageModel.default
        let state: OnDeviceRecipeAvailability.ModelState
        switch model.availability {
        case .available:
            state = .ready
        case .unavailable(let reason):
            // Downloading, or waiting for the phone to be idle and charging: it will come.
            state = reason == .modelNotReady ? .preparing : .none
        }
        guard state != .none else { return .unsupported }
        return .of(state, writesLanguage: model.supportsLocale(Self.locale(for: language)))
    }

    /// The locale `supportsLocale` is asked about: the bare language code, which it matches with
    /// its fallbacks ("nb" to the model's nb-NO; checked on macOS 27, where "nb", "no" and
    /// "nb-NO" all match and "ru", "pl" and "uk" don't). Which languages pass depends on the OS:
    /// Norwegian, Swedish and Danish came with iOS 26.1.
    static func locale(for language: RecipeLanguage) -> Locale {
        Locale(identifier: language.rawValue)
    }

    func write(_ request: RecipeRequest) async throws -> Recipe {
        guard #available(iOS 26.0, *) else { throw OnDeviceRecipeError.unavailable }
        let session = LanguageModelSession(instructions: RecipePromptBuilder.onDeviceInstructions(for: request))
        let generated: GeneratedRecipe
        do {
            generated = try await session.respond(
                to: RecipePromptBuilder.onDevicePrompt(for: request),
                generating: GeneratedRecipe.self
            ).content
        } catch {
            throw Self.mapped(error)
        }
        try Task.checkCancellation()
        return generated.recipe(for: request)
    }

    func tidy(name: String, text: String) async throws -> Recipe {
        guard #available(iOS 26.0, *) else { throw OnDeviceRecipeError.unavailable }
        let session = LanguageModelSession(instructions: RecipePromptBuilder.tidyInstructions)
        let generated: GeneratedOwnRecipe
        do {
            generated = try await session.respond(
                to: RecipePromptBuilder.tidyPrompt(name: name, text: text),
                generating: GeneratedOwnRecipe.self
            ).content
        } catch {
            throw Self.mapped(error)
        }
        try Task.checkCancellation()
        // Kept only when faithful to the text (`OwnTidy.checked`, Android `parseOwnTidyReply`):
        // otherwise a failure, and the text stays as written.
        guard let recipe = OwnTidy.checked(generated.recipe(name: name), text: text) else { throw OnDeviceRecipeError.failed }
        return recipe
    }

    func readImport(text: String) async throws -> ImportRules.ReadReply {
        guard #available(iOS 26.0, *) else { throw OnDeviceRecipeError.unavailable }
        let session = LanguageModelSession(instructions: ImportRules.readInstructions)
        let generated: GeneratedImportRecipe
        do {
            generated = try await session.respond(to: ImportRules.readText(text), generating: GeneratedImportRecipe.self).content
        } catch {
            throw Self.mapped(error)
        }
        try Task.checkCancellation()
        return generated.reply
    }

    func adjust(prompt: String) async throws -> String {
        guard #available(iOS 26.0, *) else { throw OnDeviceRecipeError.unavailable }
        let session = LanguageModelSession()
        let reply: String
        do {
            reply = try await session.respond(to: prompt).content
        } catch {
            throw Self.mapped(error)
        }
        try Task.checkCancellation()
        return reply
    }

    @available(iOS 26.0, *)
    private static func mapped(_ error: Error) -> Error {
        if error is CancellationError { return error }
        // LanguageModelError is in the iOS 27 SDK only. CodeQL builds with the runner's default,
        // older Xcode (codeql.yml), whose SDK lacks the type, so compile this out there; the
        // shipped app is built with Xcode 27.1 (Swift 6.4).
        #if compiler(>=6.4)
        if #available(iOS 27.0, *), let error = error as? LanguageModelError {
            switch error {
            case .unsupportedLanguageOrLocale: return OnDeviceRecipeError.unsupportedLanguage
            case .guardrailViolation, .refusal: return OnDeviceRecipeError.refused
            default: return OnDeviceRecipeError.failed
            }
        }
        #endif
        if let error = error as? LanguageModelSession.GenerationError {
            switch error {
            case .unsupportedLanguageOrLocale: return OnDeviceRecipeError.unsupportedLanguage
            case .guardrailViolation, .refusal: return OnDeviceRecipeError.refused
            case .assetsUnavailable: return OnDeviceRecipeError.unavailable
            default: return OnDeviceRecipeError.failed
            }
        }
        return OnDeviceRecipeError.failed
    }
}

@available(iOS 26.0, *)
@Generable
struct GeneratedRecipe {
    @Guide(description: "The dish's name, a few words")
    var title: String
    @Guide(description: "One sentence on what the dish is and which pantry items it uses")
    var summary: String
    @Guide(description: "Total time from start to table, in minutes", .range(1...480))
    var minutes: Int
    @Guide(description: "Every ingredient, pantry items first", .maximumCount(20))
    var ingredients: [GeneratedIngredient]
    @Guide(description: "The method in order, one step per entry", .maximumCount(15))
    var steps: [String]
    @Guide(description: "One practical tip for this dish, or an empty string")
    var tip: String
    /// Checked against the config before it is kept (`RecipeMeal.resolved`).
    @Guide(description: "The meal this dish suits best", .anyOf(["breakfast", "lunch", "dinner", "snack", "dessert"]))
    var meal: String
}

@available(iOS 26.0, *)
@Generable
struct GeneratedIngredient {
    @Guide(description: "How much, with its unit, such as 100 g or 2 slices; empty for salt, pepper and the like")
    var amount: String
    @Guide(description: "The ingredient")
    var name: String
    @Guide(description: "True only when this is one of the listed pantry items")
    var fromPantry: Bool
    @Guide(description: "When this is one of the listed pantry items, that item's name copied exactly as listed, even if the recipe is in another language; otherwise an empty string")
    var pantryItem: String
}

/// A recipe read off photos by the phone's model: copied, never written.
@available(iOS 26.0, *)
@Generable
struct GeneratedImportRecipe {
    @Guide(description: "The recipe's name exactly as written")
    var title: String
    @Guide(description: "Total time in minutes if the text gives it, otherwise 0", .range(0...1440))
    var minutes: Int
    @Guide(description: "Servings if the text gives them, otherwise 0", .range(0...50))
    var servings: Int
    @Guide(description: "Every ingredient the text names, in its order, with the amount as written", .maximumCount(80))
    var ingredients: [GeneratedOwnIngredient]
    @Guide(description: "The method as the text gives it, in order, one step per entry", .maximumCount(40))
    var steps: [String]
    @Guide(description: "A tip only when the text has one, otherwise an empty string")
    var tip: String
}

@available(iOS 26.0, *)
extension GeneratedImportRecipe {
    var reply: ImportRules.ReadReply {
        ImportRules.ReadReply(
            title: title, minutes: minutes, servings: servings,
            ingredients: ingredients.map { ImportRules.ReadReply.Ingredient(amount: $0.amount, name: $0.name) },
            steps: steps, tip: tip
        )
    }
}

/// An own recipe laid out by the phone's model: only what the text says.
@available(iOS 26.0, *)
@Generable
struct GeneratedOwnRecipe {
    @Guide(description: "Total time in minutes if the text gives it, otherwise 0", .range(0...1440))
    var minutes: Int
    @Guide(description: "Servings if the text gives them, otherwise 0", .range(0...50))
    var servings: Int
    @Guide(description: "Every ingredient the text names, in its order, with the amount as written", .maximumCount(60))
    var ingredients: [GeneratedOwnIngredient]
    @Guide(description: "The method as the text gives it, in order, one step per entry", .maximumCount(40))
    var steps: [String]
}

@available(iOS 26.0, *)
@Generable
struct GeneratedOwnIngredient {
    @Guide(description: "The amount exactly as written, with its unit; empty when the text gives none")
    var amount: String
    @Guide(description: "The ingredient as written, without the amount")
    var name: String
}

@available(iOS 26.0, *)
extension GeneratedOwnRecipe {
    func recipe(name: String) -> Recipe {
        Recipe(
            title: name,
            summary: "",
            minutes: max(0, minutes),
            servings: max(0, servings),
            difficulty: .easy,
            ingredients: ingredients.compactMap { ingredient in
                let name = ingredient.name.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !name.isEmpty else { return nil }
                return RecipeIngredient(amount: ingredient.amount.trimmingCharacters(in: .whitespacesAndNewlines), name: name, fromPantry: false)
            },
            steps: steps.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty },
            source: .own
        )
    }
}

@available(iOS 26.0, *)
extension GeneratedRecipe {
    func recipe(for request: RecipeRequest) -> Recipe {
        let pantryNames = (request.items + request.otherItems).map(\.name)
        let tip = tip.trimmingCharacters(in: .whitespacesAndNewlines)
        var recipe = Recipe(
            title: title.trimmingCharacters(in: .whitespacesAndNewlines),
            summary: summary.trimmingCharacters(in: .whitespacesAndNewlines),
            minutes: minutes,
            servings: request.config.servings,
            difficulty: request.config.difficulty,
            ingredients: ingredients.map { ingredient in
                let name = ingredient.name.trimmingCharacters(in: .whitespacesAndNewlines)
                let fromPantry = RecipeMatching.isFromPantry(
                    ingredient.name,
                    pantryItem: ingredient.pantryItem,
                    claimed: ingredient.fromPantry,
                    pantryNames: pantryNames
                )
                return RecipeIngredient(
                    amount: ingredient.amount.trimmingCharacters(in: .whitespacesAndNewlines),
                    name: name,
                    fromPantry: fromPantry,
                    // The person's staple it is, by name: the model gives no index.
                    stapleName: fromPantry ? nil : RecipeShopping.stapleName(of: name, staples: request.staples)
                )
            },
            steps: steps.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty },
            tip: tip.isEmpty ? nil : tip,
            source: .device
        )
        recipe.meal = RecipeMeal.resolved(label: meal, configured: request.config.mealTypes)
        return recipe
    }
}

enum RecipeMatching {
    /// "In your pantry" must never mark something the person doesn't have. The ingredient's
    /// own name is in the recipe's language, which need not be the pantry's (a German recipe
    /// from English item names), so the model also copies the pantry item it used, verbatim;
    /// that copy is matched against the ticked items, and the name itself only as a fallback:
    /// close to a ticked item when the model claims it, nearly identical when it doesn't.
    static func isFromPantry(_ name: String, pantryItem: String, claimed: Bool, pantryNames: [String]) -> Bool {
        let copied = pantryItem.trimmingCharacters(in: .whitespacesAndNewlines)
        if !copied.isEmpty, pantryNames.contains(where: { NameSimilarity.score(copied, $0) >= 0.9 }) {
            return true
        }
        let best = pantryNames.map { NameSimilarity.score(name, $0) }.max() ?? 0
        return best >= 0.9 || (claimed && best >= 0.5)
    }
}
