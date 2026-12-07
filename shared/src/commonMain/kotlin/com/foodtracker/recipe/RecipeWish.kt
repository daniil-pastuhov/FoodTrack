package com.foodtracker.recipe

/*
 * "Describe what you want" (owner's decision 2026-12-05): a screen of its own, pushed from the
 * Recipes screen's "New recipe" choices, where the person says in a sentence what they would like
 * ("something warm, no oven"). Every route of the form carries the wish: the shared prompt and the
 * phone's model as a soft line, the server as the request's `wish` (only to a server that says
 * acceptsWish). It is a draft of that screen only: never kept in RecipeConfig, the backup file or
 * the saved recipe. One rule on both platforms; iOS twin: `RecipeWish` in RecipeLibrary.swift.
 *
 * The wish has its own ticks (owner's request 2026-12-07, [RecipeUiState.wishSelection]): in
 * memory only, starting empty, never the form's. Nothing ticked is allowed: the pantry then goes
 * only as optional items with "Send all products" on, and to the server only where it says
 * `acceptsWishWithoutItems` ([wishServerOffered]).
 */

/** At most this many Unicode code points, after trimming (functions/CONTRACT.md "wish"). */
const val MAX_WISH_LENGTH = 300

/** The counter shows from this many code points on. */
const val WISH_COUNTER_FROM = 250

/** How many Unicode code points [text] has (a surrogate pair is one). */
fun codePointCount(text: String): Int {
    var points = 0
    var index = 0
    while (index < text.length) {
        val pair = text[index].isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate()
        index += if (pair) 2 else 1
        points++
    }
    return points
}

/** [text]'s first [max] Unicode code points, never cutting a surrogate pair in half. */
fun cutCodePoints(text: String, max: Int): String {
    var points = 0
    var index = 0
    while (index < text.length) {
        if (points == max) return text.substring(0, index)
        val pair = text[index].isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate()
        index += if (pair) 2 else 1
        points++
    }
    return text
}

/**
 * What the wish field keeps of [raw] as typed or pasted: leading whitespace dropped, then at most
 * [MAX_WISH_LENGTH] code points (so a long paste is cut, never inside a character). Trailing
 * whitespace stays while typing; [wireWish] trims it.
 */
fun wishInput(raw: String): String = cutCodePoints(raw.trimStart(), MAX_WISH_LENGTH)

/** Characters the server removes from a wish (functions/CONTRACT.md "Wish"): zero-width ones, the
 *  word joiner, the byte-order mark, the soft hyphen. */
private val WISH_INVISIBLE = Regex("[\\u200B-\\u200D\\u2060\\uFEFF\\u00AD]")

/** Every kind of space, tab and line break: folded to one space, as the server does. */
private val WISH_SPACES = Regex("[\\s\\u0085\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]+")

/**
 * The wish as every route sends it, normalised as the server does before it counts (functions/
 * CONTRACT.md "Wish"): zero-width characters removed, every run of spaces and line breaks one
 * space, trimmed, then at most [MAX_WISH_LENGTH] code points (never cut inside one); null when
 * empty, which keeps the screen's actions off and sends nothing.
 */
fun wireWish(raw: String): String? =
    cutCodePoints(raw.replace(WISH_INVISIBLE, "").replace(WISH_SPACES, " ").trim(), MAX_WISH_LENGTH).trim().ifEmpty { null }

/** Whether "Describe what you want" offers the server: it could write a recipe now
 *  ([RecipeUiState.canGenerateOnServer] without the wish), a reply said `acceptsWish`, and either
 *  the wish has items ticked ([hasTicks]) or a reply said `acceptsWishWithoutItems`
 *  ([takesWithoutItems]). Never sent without the wish, and never with items made up, instead.
 *  iOS: `RecipeWish.serverOffered`. */
fun wishServerOffered(canWrite: Boolean, takesWish: Boolean, hasTicks: Boolean = true, takesWithoutItems: Boolean = false): Boolean =
    canWrite && takesWish && (hasTicks || takesWithoutItems)

/** Which of [count] example ideas the wish field shows as its hint (owner's request 2026-12-07):
 *  [seed] (random once per opening of the screen, or a demo's or preview's fixed number) folded
 *  into 0 until [count], negative seeds included; 0 when there are none. A hint only: never typed
 *  in, never sent. iOS: `RecipeWish.ideaIndex`. */
fun wishIdeaIndex(seed: Int, count: Int): Int = if (count <= 0) 0 else ((seed % count) + count) % count

/** "290 / 300" under the field, only near the cap; null otherwise. */
fun wishCounter(raw: String): String? {
    val count = codePointCount(wishInput(raw).trim())
    return if (count >= WISH_COUNTER_FROM) "$count / $MAX_WISH_LENGTH" else null
}

/** The phone's model's opening for [wish] when nothing is ticked (English, as the rest of its
 *  instructions): the wish leads, every rule below still holds. */
internal fun onDeviceWishOpening(wish: String): String =
    "Write one home-cooking recipe for this wish: " + cutCodePoints(wish.trim(), MAX_WISH_LENGTH) +
        "\nIt is a wish, not a rule: keep to every rule below."

/** The phone's model's soft line for [wish] (English, as the rest of its instructions). */
internal fun onDeviceWishLine(wish: String): String =
    "What I would like (a wish, not a rule: use the items above first, never drop one of them for it, " +
        "and keep to every rule below): " + cutCodePoints(wish.trim(), MAX_WISH_LENGTH)
