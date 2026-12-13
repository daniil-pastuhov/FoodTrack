package com.foodtracker.recipe

import com.foodtracker.model.PantryItem
import kotlinx.datetime.LocalDate

/**
 * Cap on the "other items" section, in characters.
 *
 * On Android the prompt rides `Intent.EXTRA_TEXT`, which shares the whole process's ~1MB Binder
 * transaction buffer (`TransactionTooLargeException` beyond that), so a large pantry must never
 * be dumped in uncapped. iOS share sheets have no hard equivalent but degrade badly on very
 * large strings, so the same cap applies on both — this keeps the section a small fraction of
 * the buffer no matter how many extra items are offered.
 */
const val MAX_OTHER_ITEMS_CHARS = 20_000

/**
 * The localized text [buildRecipePrompt] needs, supplied by the caller.
 *
 * Passed in rather than looked up, because `shared` has no access to either platform's string
 * catalog — the same reason `PantryStateHolder` takes `uncategorizedLabel` as a constructor
 * parameter. The two substituting entries are lambdas rather than format strings so that common
 * code never has to implement positional-argument formatting: each platform applies its own
 * (`Context.getString` / `String(format:)`).
 */
data class RecipePromptStrings(
    val intro: String,
    /** "%1$s (%2$s)" — the item's name and how long it has left. */
    val itemFormat: (name: String, expiry: String) -> String,
    val otherItemsIntro: String,
    /** "(+%1$d more items not shown)" */
    val otherItemsOmitted: (count: Int) -> String,
    /** Renders "expires in 3 days" / "expired 2 days ago" for a day count. */
    val daysRemainingLabel: (days: Int) -> String,
    /** Heads the list of what the recipe should keep to: "Please keep to this:". */
    val preferencesIntro: String,
    val difficulty: (RecipeDifficulty) -> String,
    val detail: (RecipeDetail) -> String,
    /** "For %1$d people" */
    val servings: (Int) -> String,
    /** "Ready in %1$d minutes or less": the time slider's upper bound, a limit. */
    val maxMinutes: (Int) -> String,
    /** "Ideally about %1$d minutes or more": its lower bound, a guide. */
    val minMinutes: (Int) -> String,
    /** "Meal: dinner", or for several "Suits any of: breakfast, lunch", given them in the form's
     *  order. Never asked for none ("Any"), which adds no line. */
    val mealTypes: (List<RecipeMealType>) -> String,
    /** One line per diet ([promptDiets]: all of them hold), never [RecipeDiet.NONE]. */
    val diet: (RecipeDiet) -> String,
    /** "Nothing that contains: %1$s", given the allergens already joined. */
    val allergens: (String) -> String,
    /** "Write the recipes in %1$s", given a code from [RECIPE_LANGUAGES]. */
    val language: (String) -> String,
    /** One line under the item list when some of [buildRecipePrompt]'s items are past their date,
     *  given how many (singular for exactly one): "Some of these are past their date. I have
     *  chosen to use them anyway, so please don't leave them out." No names: each item's own
     *  line already says it is past its date. Null leaves the line out. */
    val pastDateNote: ((count: Int) -> String)? = null,
    /** Heads the staples' section: "I always have these basics at home too. Use any of them if
     *  the recipe needs them; none of them has to be used:". Null leaves the section out. */
    val staplesIntro: String? = null,
    /** "What I'd like: %1$s", given the wish from "Describe what you want" ([wireWish]). Null
     *  leaves it out. */
    val wish: ((String) -> String)? = null,
    /** Opens a prompt for a wish with no ticked item: "Please suggest one home-cooking recipe."
     *  Used instead of [intro] and the (empty) item list; null keeps [intro]. */
    val wishIntro: String? = null
)

/**
 * Builds a prompt asking an AI assistant for recipe ideas using [items], in whatever language
 * [strings] was populated with.
 *
 * [config] adds what the Recipe tab's form says (difficulty, detail, servings, time, meal, diet,
 * and the language when it isn't the app's), and [allergens], from app Settings, are always
 * excluded. With no [config] the prompt is the plain list, as the digest's share once sent.
 *
 * [otherItems] is the rest of the pantry with "Send all products" on: offered after the main
 * list as items the recipe may use as well, each with how long it has left, soonest first, the
 * same way as [items]. The section is cut at [MAX_OTHER_ITEMS_CHARS] (see that constant's doc for
 * why), with a note of how many were left out.
 *
 * [staples] ([RecipeUiState.stapleNames]) follow, whatever "Send all products" says: one line
 * each, no date, after [strings]' `staplesIntro`. At most 20 short names, so no cap of their own.
 *
 * A [wish] with no [items] ("Describe what you want" with nothing ticked) opens with [strings]'
 * `wishIntro` instead of the groceries intro and its list, then the wish, the other items and
 * the staples as usual.
 */
fun buildRecipePrompt(
    strings: RecipePromptStrings,
    today: LocalDate,
    items: List<PantryItem>,
    otherItems: List<PantryItem> = emptyList(),
    config: RecipeConfig? = null,
    allergens: Collection<String> = emptyList(),
    staples: List<String> = emptyList(),
    /** "Describe what you want"'s wish ([wireWish]): one line after the items, before the rest. */
    wish: String? = null
): String {
    val lines = items
        .sortedBy { it.daysRemaining(today) }
        .joinToString(separator = "\n") { item ->
            "- " + strings.itemFormat(promptItemName(item.name, item.itemAmount), strings.daysRemainingLabel(item.daysRemaining(today)))
        }
    val wished = wish?.let(::wireWish)

    // "Describe what you want" with nothing ticked: its own opening, no groceries intro over an
    // empty list; the wish line follows as usual.
    val prompt = if (items.isEmpty() && wished != null && strings.wish != null && strings.wishIntro != null) {
        StringBuilder(strings.wishIntro)
    } else {
        StringBuilder(strings.intro)
            .append("\n\n")
            .append(lines)
    }

    // The cook chose to use these despite their date: said once, under the ticked items it is
    // about (not the "other items", which the recipe may leave out), so the other AI doesn't drop them.
    val pastDate = items.count { it.daysRemaining(today) < 0 }
    if (pastDate > 0 && strings.pastDateNote != null) {
        prompt.append("\n\n").append(strings.pastDateNote.invoke(pastDate))
    }

    // A wish, never a rule: right after what to use, so the items stay first.
    if (wished != null && strings.wish != null) {
        prompt.append("\n\n").append(strings.wish.invoke(wished))
    }

    if (otherItems.isNotEmpty()) {
        val section = StringBuilder()
        var includedCount = 0
        for (item in otherItems.sortedBy { it.daysRemaining(today) }) {
            val line = "- " + strings.itemFormat(promptItemName(item.name, item.itemAmount), strings.daysRemainingLabel(item.daysRemaining(today)))
            val lengthIfAdded = section.length + (if (section.isEmpty()) 0 else 1) + line.length
            if (lengthIfAdded > MAX_OTHER_ITEMS_CHARS) break
            if (section.isNotEmpty()) section.append("\n")
            section.append(line)
            includedCount++
        }
        if (includedCount > 0) {
            prompt.append("\n\n")
                .append(strings.otherItemsIntro)
                .append("\n")
                .append(section)
            val omittedCount = otherItems.size - includedCount
            if (omittedCount > 0) {
                prompt.append("\n").append(strings.otherItemsOmitted(omittedCount))
            }
        }
    }

    if (staples.isNotEmpty() && strings.staplesIntro != null) {
        prompt.append("\n\n")
            .append(strings.staplesIntro)
            .append("\n")
            .append(staples.joinToString(separator = "\n") { "- $it" })
    }

    val preferences = preferenceLines(strings, config, allergens)
    if (preferences.isNotEmpty()) {
        prompt.append("\n\n")
            .append(strings.preferencesIntro)
            .append("\n")
            .append(preferences.joinToString(separator = "\n") { "- $it" })
    }
    return prompt.toString()
}

/** One line per thing the recipe has to keep to, in a fixed order. Allergens come last and
 *  apply even without a [config]. */
internal fun preferenceLines(
    strings: RecipePromptStrings,
    config: RecipeConfig?,
    allergens: Collection<String>
): List<String> {
    val lines = mutableListOf<String>()
    if (config != null) {
        val normalized = config.normalized()
        lines += strings.difficulty(normalized.difficulty)
        lines += strings.detail(normalized.detail)
        lines += strings.servings(normalized.servings)
        normalized.maxMinutes?.let { lines += strings.maxMinutes(it) }
        normalized.minMinutes?.let { lines += strings.minMinutes(it) }
        if (normalized.mealTypes.isNotEmpty()) lines += strings.mealTypes(orderedMeals(normalized.mealTypes))
        promptDiets(normalized.diets).forEach { lines += strings.diet(it) }
        normalized.language?.let { lines += strings.language(it) }
    }
    val cleanAllergens = cleanAllergens(allergens)
    if (cleanAllergens.isNotEmpty()) lines += strings.allergens(cleanAllergens.joinToString(", "))
    return lines
}

/** Trimmed, blank ones dropped, duplicates (ignoring case) dropped, sorted, so the same
 *  Settings give the same prompt. */
fun cleanAllergens(allergens: Collection<String>): List<String> =
    allergens.map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }
        .sortedBy { it.lowercase() }
