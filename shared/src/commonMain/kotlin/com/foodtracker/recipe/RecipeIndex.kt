package com.foodtracker.recipe

/*
 * The Recipes screen's index (owner's decisions 2026-12-05): which saved recipes use food in the
 * pantry ("Cook with what you have"), how many of their ingredients are at home, and search. All
 * built in memory from the saved payloads; no table of its own. One rule on both platforms, kept
 * small and deterministic so iOS can port it by hand; the shared test table is
 * shared/src/androidHostTest/fixtures/recipes_home.json (RecipesHomeFixtureTest). iOS twin: to be
 * ported.
 */

/** At most this many suggestions under "Cook with what you have". */
const val MAX_RECIPE_SUGGESTIONS = 6

/**
 * [text] as names are compared: compatibility-decomposed (NFKD) with every combining mark dropped,
 * so accents and diacritics don't count ("Crème fraîche" = "creme fraiche", "Ёж" = "еж"), lower
 * case, and every run of anything that isn't a letter or a digit one space, trimmed.
 */
fun foldName(text: String): String {
    val decomposed = normalizeNfkd(text)
    val out = StringBuilder()
    var gap = false
    var index = 0
    while (index < decomposed.length) {
        val high = decomposed[index]
        val pair = high.isHighSurrogate() && index + 1 < decomposed.length && decomposed[index + 1].isLowSurrogate()
        val codePoint = if (pair) ((high.code - 0xD800) shl 10) + (decomposed[index + 1].code - 0xDC00) + 0x10000 else high.code
        val length = if (pair) 2 else 1
        when (wireCategory(codePoint)) {
            WireCategory.MARK, WireCategory.FORMAT -> Unit
            WireCategory.LETTER, WireCategory.DIGIT -> {
                if (gap && out.isNotEmpty()) out.append(' ')
                gap = false
                out.append(decomposed.substring(index, index + length).lowercase())
            }
            else -> gap = true
        }
        index += length
    }
    return out.toString()
}

/** Little words that say nothing about the food, in the app languages: left out of [nameWords]. */
private val NAME_STOP_WORDS = setOf(
    "and", "or", "of", "with", "the", "a", "an", "for", "in",
    "og", "eller", "med", "av", "til", "i", "en", "et",
    "и", "или", "с", "со", "в", "для",
    "y", "o", "de", "del", "con", "la", "el", "los", "las",
    "und", "oder", "mit", "der", "die", "das", "von",
    "et", "ou", "avec", "le", "les", "du", "des", "au", "aux",
    "och", "pa", "af"
)

/** A name's words as matching sees them ([foldName]): at least two letters, no digits ("500g",
 *  "2"), and none of the little words. */
fun nameWords(name: String): List<String> =
    foldName(name).split(' ').filter { word -> word.length >= 2 && word.none { it.isDigit() } && word !in NAME_STOP_WORDS }

/** Endings a plural adds to its singular, in the app languages ("leek" + "s", "tomato" + "es",
 *  "tomat" + "er", "lök" + "ar", "Zwiebel" + "n", "poireau" + "x", "помидор" + "ы"). */
private val PLURAL_ENDINGS = listOf("s", "es", "er", "ar", "or", "n", "e", "x", "ы", "и", "а", "я", "ов", "ей", "ев")

/** Final letters a Russian word swaps between singular and plural ("яйцо" / "яйца"). */
private const val CYRILLIC_SWAPS = "аяоеиыьй"

/**
 * Whether two folded words ([nameWords]) are the same word, one the plural of the other: equal;
 * the longer is the shorter (three letters or more) plus one of [PLURAL_ENDINGS]; "berries" /
 * "berry"; or two Cyrillic words of four letters or more that differ only in a final vowel.
 */
fun wordsMatch(a: String, b: String): Boolean {
    if (a == b) return true
    val (short, long) = if (a.length <= b.length) a to b else b to a
    if (short.length >= 3 && long.startsWith(short) && long.substring(short.length) in PLURAL_ENDINGS) return true
    if (long.endsWith("ies") && short.endsWith("y") && long.dropLast(3) == short.dropLast(1) && short.length >= 3) return true
    if (a.length == b.length && a.length >= 4 && a.dropLast(1) == b.dropLast(1) &&
        a.last() in CYRILLIC_SWAPS && b.last() in CYRILLIC_SWAPS
    ) return true
    return false
}

/** Every word of [part] matches some word of [whole]. */
private fun allIn(part: List<String>, whole: List<String>): Boolean = part.all { w -> whole.any { wordsMatch(w, it) } }

/**
 * Whether a recipe's ingredient [ingredient] and a pantry item's [item] name the same food: one
 * name's words all appear among the other's ([wordsMatch]), so "Leeks" ~ "Leek" and "potatoes" ~
 * "Baby potatoes". A name with no word of its own ([nameWords] empty) matches nothing.
 */
fun namesMatch(ingredient: String, item: String): Boolean {
    val a = nameWords(ingredient)
    val b = nameWords(item)
    if (a.isEmpty() || b.isEmpty()) return false
    return allIn(a, b) || allIn(b, a)
}

/** Whether [a] and [b] are the same name, word for word both ways ([wordsMatch]): how an
 *  ingredient is told to be one of the person's staples. */
fun sameName(a: String, b: String): Boolean {
    val wa = nameWords(a)
    val wb = nameWords(b)
    return wa.isNotEmpty() && wb.isNotEmpty() && allIn(wa, wb) && allIn(wb, wa)
}

/** One name a saved recipe is found by. [staple]: the recipe marked it as one of the person's
 *  staples ([RecipeIngredient.stapleName]). */
data class RecipeIndexName(val name: String, val staple: Boolean = false)

/**
 * The names [recipe] is indexed by: its ingredients' names, each tidied into entries as the
 * shopping list does ([tidyShoppingNames], so "Salt, pepper" is two), or for the person's own
 * recipe not tidied, its "Ingredients found" ([OwnRecipeText.ingredients]). Water is never one;
 * each name once ([foldName]).
 */
fun recipeIndexNames(recipe: Recipe): List<RecipeIndexName> {
    val raw = if (recipe.isOwnText) {
        recipe.own!!.ingredients.map { RecipeIndexName(it.trim()) }
    } else {
        recipe.ingredients.flatMap { ingredient ->
            val staple = ingredient.stapleName != null
            tidyShoppingNames(ingredient.name).ifEmpty { listOf(ingredient.name.trim()) }.map { RecipeIndexName(it, staple) }
        }
    }
    return raw.filter { it.name.isNotBlank() && !isPlainWater(it.name) && foldName(it.name).isNotEmpty() }.distinctBy { foldName(it.name) }
}

/** A pantry item as the index sees it: [daysRemaining] as on its status chip (negative past its date). */
data class HomeItem(val id: String, val name: String, val daysRemaining: Int)

/** How much of a recipe is at home: [matched] of [total] ingredients ([recipeAtHome]); [soonest]
 *  the matched pantry item nearest its date, null with none. */
data class RecipeAtHome(val matched: Int, val total: Int, val soonest: HomeItem?)

/**
 * [recipe]'s ingredients at home among [items]: each index name ([recipeIndexNames]) that matches
 * a pantry item ([namesMatch]) counts once. Names that are the person's staples (marked so, or the
 * same name as one of [stapleNames]: every name the staples answer to) don't count either way,
 * and water never does, so "N of M" is about the food to use up.
 */
fun recipeAtHome(recipe: Recipe, items: List<HomeItem>, stapleNames: Collection<String> = emptyList()): RecipeAtHome {
    val names = countedIndexNames(recipe, stapleNames)
    var matched = 0
    var soonest: HomeItem? = null
    for (index in names) {
        val found = items.filter { namesMatch(index.name, it.name) }
        if (found.isEmpty()) continue
        matched++
        val first = found.minWith(compareBy<HomeItem> { it.daysRemaining }.thenBy { foldName(it.name) })
        if (soonest == null || first.daysRemaining < soonest.daysRemaining) soonest = first
    }
    return RecipeAtHome(matched, names.size, soonest)
}

/** [recipe]'s index names that count against the pantry: never one of the person's staples (marked
 *  so, or the same name as one of [stapleNames]), never water ([recipeIndexNames]). */
private fun countedIndexNames(recipe: Recipe, stapleNames: Collection<String>): List<RecipeIndexName> =
    recipeIndexNames(recipe).filterNot { index -> index.staple || stapleNames.any { sameName(index.name, it) } }

/** One card under "Cook with what you have". */
data class RecipeSuggestion(val saved: SavedRecipe, val atHome: RecipeAtHome)

/**
 * "Cook with what you have": the saved single recipes (any source, never a menu) with at least one
 * ingredient at home ([recipeAtHome]), the one whose matched item is nearest its date first, then
 * more matches, then favourites, then the newest; at most [limit]. Follows the pantry as it changes.
 */
fun recipeSuggestions(
    saved: List<SavedRecipe>,
    items: List<HomeItem>,
    stapleNames: Collection<String> = emptyList(),
    limit: Int = MAX_RECIPE_SUGGESTIONS
): List<RecipeSuggestion> {
    if (items.isEmpty()) return emptyList()
    return saved.asSequence()
        .filter { it.kind == SavedRecipeKind.RECIPE && it.recipe != null }
        .map { RecipeSuggestion(it, recipeAtHome(it.recipe!!, items, stapleNames)) }
        .filter { it.atHome.matched > 0 }
        .sortedWith(
            compareBy<RecipeSuggestion> { it.atHome.soonest?.daysRemaining ?: Int.MAX_VALUE }
                .thenByDescending { it.atHome.matched }
                .thenByDescending { it.saved.favorite }
                .thenByDescending { it.saved.createdAtEpochMillis }
                .thenByDescending { it.saved.id }
        )
        .take(limit)
        .toList()
}

/**
 * Search on the Recipes screen: [query] ([foldName]: case and diacritics don't count) as a
 * substring of the title ([shownTitle], what the row shows, and the stored one), of any index name
 * ([recipeIndexNames]), and for a menu of any dish's title or index name. A blank query keeps
 * everything.
 */
fun savedMatchesQuery(saved: SavedRecipe, query: String, shownTitle: String = saved.title): Boolean {
    val q = foldName(query)
    if (q.isEmpty()) return true
    fun hit(text: String) = foldName(text).contains(q)
    if (hit(shownTitle) || hit(saved.title)) return true
    saved.recipe?.let { recipe -> if (recipeIndexNames(recipe).any { hit(it.name) }) return true }
    saved.menu?.days?.forEach { day ->
        day.courses.forEach { course ->
            if (hit(course.recipe.title) || recipeIndexNames(course.recipe).any { hit(it.name) }) return true
        }
    }
    return false
}

/** [rows] that [query] finds ([savedMatchesQuery]), in their order. */
fun searchSaved(rows: List<SavedRecipe>, query: String, titleOf: (SavedRecipe) -> String = { it.title }): List<SavedRecipe> =
    if (foldName(query).isEmpty()) rows else rows.filter { savedMatchesQuery(it, query, titleOf(it)) }

// --- Live marks and warnings on a saved recipe (owner's decisions 2026-12-05) -------------------

/**
 * Whether the own recipe's ingredient [name] is at home: one of its shopping entries
 * ([tidyShoppingNames]) names a pantry item ([namesMatch]); water and the person's staples (the same
 * name as one of [stapleNames]) never are. The "In your pantry" mark on an own recipe's page and on
 * the editor's "Ingredients found" chips, worked out from the pantry as it is now. iOS:
 * `OwnRecipeMarks.isAtHome`.
 */
fun ownIngredientAtHome(name: String, items: List<HomeItem>, stapleNames: Collection<String> = emptyList()): Boolean =
    tidyShoppingNames(name)
        .filter { entry -> !isPlainWater(entry) && stapleNames.none { sameName(entry, it) } }
        .any { entry -> items.any { namesMatch(entry, it.name) } }

/** The person's own recipe with its ingredients marked from the pantry as it is now
 *  ([ownIngredientAtHome]); any other recipe as it is (its marks are the ones it was written with).
 *  Nothing about it is stored. iOS: `OwnRecipeMarks.marked`. */
fun Recipe.withOwnPantryMarks(items: List<HomeItem>, stapleNames: Collection<String> = emptyList()): Recipe =
    if (source != RecipeSource.OWN && source != RecipeSource.IMPORTED) this
    else copy(ingredients = ingredients.map { it.copy(fromPantry = ownIngredientAtHome(it.name, items, stapleNames)) })

/**
 * The past-date warning a saved recipe shows when it is opened later (owner's decision 2026-12-05):
 * the pantry items past their date today ([HomeItem.daysRemaining] below zero) that [recipe] uses,
 * by its index names ([recipeIndexNames]: the ingredients, or an own recipe's "Ingredients found")
 * matched as the suggestions match ([namesMatch]); staples and water never count. Most days over
 * first, then by folded name; each pantry name once. A written result that has just arrived shows
 * its stored [Recipe.pastDate] instead, which stays in the payload untouched; an own or imported one
 * is live at once. iOS: `RecipeLibrary.livePastDate`.
 */
fun livePastDate(recipe: Recipe, items: List<HomeItem>, stapleNames: Collection<String> = emptyList()): List<PastDateItem> {
    val past = items.filter { it.daysRemaining < 0 }
    if (past.isEmpty()) return emptyList()
    val names = countedIndexNames(recipe, stapleNames)
    return past
        .filter { item -> names.any { namesMatch(it.name, item.name) } }
        .sortedWith(compareBy<HomeItem> { it.daysRemaining }.thenBy { foldName(it.name) }.thenBy { it.name })
        .distinctBy { foldName(it.name) }
        .map { PastDateItem(it.name, -it.daysRemaining) }
}

/** This recipe with [Recipe.pastDate] worked out live ([livePastDate]). */
fun Recipe.withLivePastDate(items: List<HomeItem>, stapleNames: Collection<String> = emptyList()): Recipe =
    copy(pastDate = livePastDate(this, items, stapleNames))

/** A saved menu opened later: each dish's warning live ([livePastDate]), each day's the union of its
 *  dishes' ([MenuDay.pastDateShare]), and the menu's every one of them, most days over first. iOS:
 *  `RecipeMenu.withLivePastDate`. */
fun Menu.withLivePastDate(items: List<HomeItem>, stapleNames: Collection<String> = emptyList()): Menu {
    val live = days.map { day -> day.copy(courses = day.courses.map { it.copy(recipe = it.recipe.withLivePastDate(items, stapleNames)) }) }
    val all = live.flatMap { it.pastDateShare() }
        .sortedWith(compareByDescending<PastDateItem> { it.daysOver }.thenBy { foldName(it.name) }.thenBy { it.name })
        .distinctBy { foldName(it.name) }
    return copy(days = live, pastDate = all)
}

/** A menu day's warning: every past-date item its dishes carry, in order, each name once. iOS:
 *  `RecipeMenuDay.pastDateShare`. */
fun MenuDay.pastDateShare(): List<PastDateItem> = courses.flatMap { it.recipe.pastDate }.distinctBy { foldName(it.name) }
