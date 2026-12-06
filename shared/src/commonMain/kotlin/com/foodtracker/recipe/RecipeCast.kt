package com.foodtracker.recipe

/**
 * "Show on the big screen" (2026-12-06, docs/design/src/pages/cast.html): what a second screen
 * (a TV or monitor the phone already shows its screen on, through a cable or screen mirroring)
 * shows of a saved recipe, one page at a time, moved from the phone. Nothing here is sent
 * anywhere: the system draws the page on that screen. iOS twin: `RecipeCast` in
 * `iosApp/FoodTracker/Recipe/RecipeCast.swift`, both checked against
 * `shared/src/androidHostTest/fixtures/recipe_cast.json`.
 */

/** Most ingredients listed beside a step; the rest are counted ("And 4 more"). */
const val CAST_SIDE_INGREDIENTS = 10

/** Most ingredients on the first page, in two columns; the rest are counted. */
const val CAST_OVERVIEW_INGREDIENTS = 16

/** The longest page of the person's own text kept as written, in characters: a longer paragraph
 *  is split at its line breaks, then at its sentences, then at a space. */
const val CAST_PAGE_CHARS = 360

/** One ingredient as the big screen lists it: [atHome] is the recipe's own "In your pantry". */
data class CastIngredient(val amount: String, val name: String, val atHome: Boolean)

/** The ingredients a page lists and how many more there are. */
data class CastIngredients(val shown: List<CastIngredient>, val more: Int)

/**
 * A recipe as the big screen shows it. Page 0 is the overview (the title, the picture and the
 * ingredients); page n (1 ≤ n ≤ steps) is step n, with the ingredients beside it.
 */
data class CastDeck(
    val title: String,
    val ingredients: List<CastIngredient>,
    val steps: List<String>,
    val tip: String?,
    /** False for the person's own text kept as written: its pages are their text, not numbered steps. */
    val numbered: Boolean = true
) {
    val pageCount: Int get() = steps.size + 1
    val lastPage: Int get() = steps.size
}

/**
 * [recipe] as the big screen shows it, from the recipe as its page shows it (an own recipe's
 * "at home" marks already applied), or null when there is nothing to show. The person's own text
 * kept as written becomes pages of that text ([castTextPages]); other recipes keep their steps.
 */
fun castDeckOf(recipe: Recipe): CastDeck? {
    val ingredients = recipe.ingredients.mapNotNull { ingredient ->
        ingredient.name.trim().takeIf { it.isNotEmpty() }?.let { CastIngredient(ingredient.amount.trim(), it, ingredient.fromPantry) }
    }
    val ownText = recipe.own?.text
    val steps = if (recipe.isOwnText && ownText != null) {
        castTextPages(ownText)
    } else {
        recipe.steps.map { it.trim() }.filter { it.isNotEmpty() }
    }
    if (steps.isEmpty() && ingredients.isEmpty()) return null
    return CastDeck(
        title = recipe.title.trim(),
        ingredients = ingredients,
        steps = steps,
        tip = recipe.tip?.trim()?.takeIf { it.isNotEmpty() },
        numbered = !(recipe.isOwnText && ownText != null)
    )
}

/**
 * The person's own text as pages: its paragraphs (split at blank lines; CRLF and CR read as line
 * breaks, control characters other than line breaks and tabs dropped), each at most
 * [CAST_PAGE_CHARS] long. A longer paragraph is split at its line breaks, a longer line at its
 * sentences (after ". ", "! ", "? "), a longer sentence at its last space before the limit, and
 * only a word longer than the limit is cut inside. Nothing is dropped but blank lines and spaces
 * around them.
 */
fun castTextPages(text: String): List<String> {
    val normal = text.replace("\r\n", "\n").replace('\r', '\n')
        .filter { it == '\n' || it == '\t' || !it.isISOControl() }
    val paragraphs = normal.split(Regex("\n[ \t]*\n")).map { it.trim() }.filter { it.isNotEmpty() }
    return paragraphs.flatMap { paragraph ->
        if (paragraph.length <= CAST_PAGE_CHARS) {
            listOf(paragraph)
        } else {
            val lines = paragraph.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            packed(lines.flatMap { line -> if (line.length <= CAST_PAGE_CHARS) listOf(line) else sentencesOf(line) }, "\n")
        }
    }
}

/** [parts] joined with [separator] into as few pieces of at most [CAST_PAGE_CHARS] as their order allows. */
private fun packed(parts: List<String>, separator: String): List<String> {
    val pages = mutableListOf<String>()
    var current = ""
    for (part in parts) {
        current = when {
            current.isEmpty() -> part
            current.length + separator.length + part.length <= CAST_PAGE_CHARS -> current + separator + part
            else -> {
                pages += current
                part
            }
        }
    }
    if (current.isNotEmpty()) pages += current
    return pages
}

/** A line longer than a page, as pieces of at most [CAST_PAGE_CHARS]: whole sentences where they fit. */
private fun sentencesOf(line: String): List<String> {
    val sentences = mutableListOf<String>()
    var start = 0
    var index = 0
    while (index < line.length - 1) {
        if ((line[index] == '.' || line[index] == '!' || line[index] == '?') && line[index + 1] == ' ') {
            sentences += line.substring(start, index + 1).trim()
            start = index + 2
        }
        index++
    }
    sentences += line.substring(start).trim()
    val pieces = sentences.filter { it.isNotEmpty() }.flatMap { if (it.length <= CAST_PAGE_CHARS) listOf(it) else wordsOf(it) }
    return packed(pieces, " ")
}

/** A sentence longer than a page, cut at the last space before the limit (inside a word only when it has none). */
private fun wordsOf(sentence: String): List<String> {
    val pieces = mutableListOf<String>()
    var rest = sentence
    while (rest.length > CAST_PAGE_CHARS) {
        val space = rest.lastIndexOf(' ', CAST_PAGE_CHARS)
        val cut = if (space > 0) space else CAST_PAGE_CHARS
        pieces += rest.substring(0, cut).trim()
        rest = rest.substring(cut).trim()
    }
    if (rest.isNotEmpty()) pieces += rest
    return pieces
}

/** The ingredients beside a step: the first [CAST_SIDE_INGREDIENTS], and how many more. */
fun castSideIngredients(deck: CastDeck): CastIngredients = castIngredientsUpTo(deck, CAST_SIDE_INGREDIENTS)

/** The ingredients on the first page: the first [CAST_OVERVIEW_INGREDIENTS], and how many more. */
fun castOverviewIngredients(deck: CastDeck): CastIngredients = castIngredientsUpTo(deck, CAST_OVERVIEW_INGREDIENTS)

/** With one over the limit, that one is listed rather than "And 1 more", which takes the same line. */
private fun castIngredientsUpTo(deck: CastDeck, limit: Int): CastIngredients {
    val all = deck.ingredients
    if (all.size <= limit + 1) return CastIngredients(all, 0)
    return CastIngredients(all.take(limit), all.size - limit)
}

/** The page after [page], staying on the last. */
fun castNextPage(page: Int, deck: CastDeck): Int = (page + 1).coerceIn(0, deck.lastPage)

/** The page before [page], staying on the first. */
fun castPreviousPage(page: Int, deck: CastDeck): Int = (page - 1).coerceIn(0, deck.lastPage)

/** [page] kept on [deck] after the recipe changed under it (an edit, fewer steps): its last page at most. */
fun castPageIn(page: Int, deck: CastDeck): Int = page.coerceIn(0, deck.lastPage)
