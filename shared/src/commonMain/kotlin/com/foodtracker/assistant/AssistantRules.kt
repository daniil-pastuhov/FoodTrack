package com.foodtracker.assistant

import com.foodtracker.model.MAX_ITEM_QUANTITY
import com.foodtracker.model.Staple
import com.foodtracker.recipe.WireCategory
import com.foodtracker.recipe.foldName
import com.foodtracker.recipe.namesMatch
import com.foodtracker.recipe.sameName
import com.foodtracker.recipe.wireCategory
import com.foodtracker.staples.StaplePresets
import com.foodtracker.staples.displayName
import com.foodtracker.staples.isOut
import com.foodtracker.staples.matchKeys
import com.foodtracker.staples.stapleKey
import com.foodtracker.util.DateUtils
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/*
 * Assistant actions (owner's decision 2026-12-08, step 1): what a system assistant may ask the app
 * to do, as pure rules, one set on both platforms. Android's AppFunctions and iOS's App Intents
 * call these and nothing else decides: which name is meant, which staple or pantry item it is,
 * where a new item goes and whether its quantity and date are acceptable. The table is
 * shared/src/androidHostTest/fixtures/assistant_actions.json (AssistantActionsFixtureTest); iOS
 * hand-ports this file and runs the same table. Every rule here is deterministic and reads only
 * its arguments (no clock, no locale), so a port that follows the KDoc gives the same answers.
 *
 * What goes back to the assistant is a confirmation only (counts, the name acted on, a new item's
 * date and place), never a list: so [findPantryItem] refuses an ambiguous name with a count, never
 * with the names it could mean.
 *
 * The name rules reused: [stapleKey] (trimmed, lower case: the shopping list's key), [matchKeys]
 * (every name a staple answers to, any language), [foldName] (NFKD, marks dropped, lower case,
 * runs of non-letters/digits one space), [sameName] (word for word both ways, plural-aware) and
 * [namesMatch] (one name's words all among the other's). iOS has them as `Staples.key`,
 * `Staples.matchKeys`, `RecipeLibrary.folded`, `RecipeLibrary.sameName`, `RecipeLibrary.sameFood`,
 * already checked against each other by recipes_home.json.
 */

/** A name said to an action is at most this many Unicode code points, after cleaning
 *  ([assistantName]); longer is refused, never cut. */
const val ASSISTANT_NAME_MAX = 100

/** At most this many names in one "add to the shopping list", after splitting and removing
 *  duplicates ([assistantShoppingNames]); more is refused, never cut. */
const val ASSISTANT_NAMES_MAX = 30

/** A new item added without a date expires this many days after today, as both add forms
 *  default ("In a week"); the confirmation says the date was assumed ([assistantNewItem]). */
const val ASSISTANT_DEFAULT_EXPIRY_DAYS = 7

/** Where a shopping-list request is split into separate names: comma, semicolon, line feed,
 *  carriage return. */
private val SHOPPING_SEPARATORS = charArrayOf(',', ';', '\n', '\r')

/** [raw] cleaned, with its length in code points: null when nothing is left. */
private fun cleaned(raw: String): Pair<String, Int>? {
    val out = StringBuilder()
    var points = 0
    var gap = false
    var index = 0
    while (index < raw.length) {
        val high = raw[index]
        val pair = high.isHighSurrogate() && index + 1 < raw.length && raw[index + 1].isLowSurrogate()
        val codePoint = if (pair) ((high.code - 0xD800) shl 10) + (raw[index + 1].code - 0xDC00) + 0x10000 else high.code
        val length = if (pair) 2 else 1
        when (wireCategory(codePoint)) {
            WireCategory.FORMAT -> Unit
            WireCategory.SPACE -> gap = true
            else -> {
                if (gap && out.isNotEmpty()) {
                    out.append(' ')
                    points++
                }
                gap = false
                out.append(raw, index, index + length)
                points++
            }
        }
        index += length
    }
    return if (points == 0) null else out.toString() to points
}

/**
 * A name an action was given, cleaned: every format character (Unicode general category Cf:
 * zero-width space and joiners, soft hyphen, bidi controls, BOM) dropped; every control character
 * (Cc: tab, line feed...) and separator (Zs, Zl, Zp: spaces, no-break space, U+2028/9) read as a
 * space; every run of those spaces one ASCII space; leading and trailing spaces removed. Nothing
 * else changes (case, accents, emoji, punctuation are kept as said, and nothing is normalised).
 * Null when nothing is left, or when what is left is longer than [ASSISTANT_NAME_MAX] code points
 * (an emoji outside the BMP is one, a letter plus a combining accent two; iOS counts
 * `unicodeScalars`). Never cut. A lone surrogate is kept as one code point.
 */
fun assistantName(raw: String): String? = cleaned(raw)?.takeIf { it.second <= ASSISTANT_NAME_MAX }?.first

/** What "add these to the shopping list" comes to ([assistantShoppingNames]). */
sealed interface AssistantNames {
    /** No name left after splitting and cleaning. */
    data object Empty : AssistantNames

    /** More than [ASSISTANT_NAMES_MAX] distinct names ([count] of them). Nothing is added. */
    data class TooMany(val count: Int) : AssistantNames

    /** A part of `raw[index]` is longer than [ASSISTANT_NAME_MAX] code points. Nothing is added. */
    data class TooLong(val index: Int) : AssistantNames

    /** The names to add, in the order said, each once. */
    data class Ok(val names: List<String>) : AssistantNames
}

/**
 * The names to put on the shopping list from what the assistant passed ([raw], one or more
 * strings): each string split at `,` `;` line feed and carriage return, each part cleaned as
 * [assistantName] does; parts with nothing left are skipped. Checked in this order: a part longer
 * than [ASSISTANT_NAME_MAX] code points gives [AssistantNames.TooLong] with the index in [raw] of
 * the first string holding one; then duplicates go by [stapleKey] (trimmed, lower case: the
 * shopping list's own key, so "Milk" and "milk" are one, "Crème" and "Creme" two), the first one
 * said kept; then none left is [AssistantNames.Empty] and more than [ASSISTANT_NAMES_MAX] is
 * [AssistantNames.TooMany] with the count after duplicates went. Whether a name is already on the
 * list is the shopping list's ordinary path's business, not this rule's.
 */
fun assistantShoppingNames(raw: List<String>): AssistantNames {
    val names = ArrayList<String>()
    val seen = HashSet<String>()
    raw.forEachIndexed { index, text ->
        for (part in text.split(*SHOPPING_SEPARATORS)) {
            val (name, points) = cleaned(part) ?: continue
            if (points > ASSISTANT_NAME_MAX) return AssistantNames.TooLong(index)
            if (seen.add(stapleKey(name))) names += name
        }
    }
    return when {
        names.isEmpty() -> AssistantNames.Empty
        names.size > ASSISTANT_NAMES_MAX -> AssistantNames.TooMany(names.size)
        else -> AssistantNames.Ok(names)
    }
}

/** Which staple a said name is ([findStaple]). */
sealed interface StapleMatch {
    /** No staple answers to it: nothing is written ("not one of your staples"). */
    data object None : StapleMatch

    /** [count] different staples answer to it equally: refused with the count, nothing written. */
    data class Several(val count: Int) : StapleMatch

    /**
     * [staple], to be put on the shopping list as [shownName] ([displayName] in the app's
     * language). [alreadyOut]: the list already has it ([isOut]), so the action succeeds saying
     * so and writes nothing.
     */
    data class Found(val staple: Staple, val shownName: String, val alreadyOut: Boolean) : StapleMatch
}

/**
 * The staple among [staples] that [said] (a name cleaned by [assistantName]) names, in two tiers,
 * the second tried only when the first finds none:
 * 1. [stapleKey] of [said] is one of the staple's [matchKeys] (its stored name, every language's
 *    name of its preset, and their cleaned wire forms), so "Соль" finds the salt preset ticked in
 *    English;
 * 2. [sameName] of [said] and the staple's stored name or any language's name of its preset
 *    (plural-aware, accents and little words ignored: "egg" finds "Eggs", "mjolk" finds "Mjölk").
 *
 * One staple in the tier: [StapleMatch.Found], shown in [language] (a code as `stapleLanguage`
 * gives it), out when [shoppingNames] (the shopping list's entry names) has it ([isOut]). Several:
 * [StapleMatch.Several] with how many. None in either tier: [StapleMatch.None].
 */
fun findStaple(said: String, staples: List<Staple>, shoppingNames: Collection<String>, language: String): StapleMatch {
    val key = stapleKey(said)
    val exact = if (key.isEmpty()) emptyList() else staples.filter { key in matchKeys(it) }
    val found = exact.ifEmpty {
        staples.filter { staple -> stapleNames(staple).any { sameName(said, it) } }
    }
    return when (found.size) {
        0 -> StapleMatch.None
        1 -> found.single().let { StapleMatch.Found(it, displayName(it, language), isOut(it, shoppingNames)) }
        else -> StapleMatch.Several(found.size)
    }
}

/** A staple's stored name and every language's name of its preset (when the id is known). */
private fun stapleNames(staple: Staple): List<String> =
    listOf(staple.name) + (staple.presetId?.let { StaplePresets.byId(it) }?.names?.values ?: emptyList())

/** A pantry item as [findPantryItem] sees it: its [name], [expiry] date, [added] date and [id]. */
data class AssistantItem(val id: String, val name: String, val expiry: LocalDate, val added: LocalDate)

/** Which pantry item a said name is ([findPantryItem]). */
sealed interface ItemMatch {
    /** No item answers to it: nothing is written. */
    data object None : ItemMatch

    /** Items of [names] different names answer to it equally: refused with only that count, never
     *  the names (that would be a read of the pantry), nothing written. */
    data class Several(val names: Int) : ItemMatch

    /** The one item to act on. */
    data class Found(val item: AssistantItem) : ItemMatch
}

/**
 * The pantry item among [items] that [said] (a name cleaned by [assistantName]) names, in three
 * tiers, each tried only when the ones before it find nothing:
 * 1. the same name: [foldName] of both equal and not empty ("milk" = "Milk", "creme fraiche" =
 *    "Crème fraîche");
 * 2. [sameName]: word for word both ways, plural-aware, little words ignored ("egg" finds "Eggs",
 *    "the milk" finds "Milk", "яйцо" finds "Яйца");
 * 3. [namesMatch]: one name's words all among the other's ("milk" finds "Whole milk").
 *
 * The first tier with any item decides. Its items are grouped by [foldName] of their name: one
 * group gives [ItemMatch.Found] with the group's item expiring soonest (past its date included),
 * then the one added earliest, then the smallest [AssistantItem.id] (plain string order); several
 * groups give [ItemMatch.Several] with the number of groups; no tier finds one, or [said] folds to
 * nothing, gives [ItemMatch.None]. So "eggs" with both "Egg" and "Eggs" in the pantry finds
 * "Eggs" (tier 1), and "milk" with "Whole milk" and "Oat milk" is refused as 2.
 */
fun findPantryItem(said: String, items: List<AssistantItem>): ItemMatch {
    val folded = foldName(said)
    if (folded.isEmpty()) return ItemMatch.None
    val tiers = sequenceOf<(AssistantItem) -> Boolean>(
        { foldName(it.name) == folded },
        { sameName(said, it.name) },
        { namesMatch(said, it.name) }
    )
    val found = tiers.map { test -> items.filter(test) }.firstOrNull { it.isNotEmpty() } ?: return ItemMatch.None
    val groups = found.groupBy { foldName(it.name) }
    if (groups.size > 1) return ItemMatch.Several(groups.size)
    return ItemMatch.Found(
        found.minWith(compareBy<AssistantItem> { it.expiry }.thenBy { it.added }.thenBy { it.id })
    )
}

/** Where a new item goes ([assistantLocation]): [location], a stored key; [recognised], whether it
 *  is the one the assistant named (false when none was named or it matched none). */
data class LocationChoice(val location: String, val recognised: Boolean)

/**
 * The storage location for a new item from what the assistant [said] (null when it named none),
 * among the person's [locations] (stored keys, in their order; the defaults are the English keys
 * "Fridge", "Freezer", "Pantry"), each also known by its shown name in the app's language
 * ([shownNames], key -> name; a key missing there is shown as itself). Two tiers, the second only
 * when the first finds none, and the first location in [locations] order wins within a tier:
 * 1. [foldName] of [said] equals that of the key or its shown name;
 * 2. [sameName] of [said] and the key or its shown name ("the fridge", "fridges").
 *
 * Found: that location, recognised. Nothing said, blank, or no match: [fallback] (what an item
 * added in the app would start in, `AppSettings.storageLocationForNewItem()` on Android), not
 * recognised; the confirmation says which location was used.
 */
fun assistantLocation(said: String?, locations: List<String>, shownNames: Map<String, String>, fallback: String): LocationChoice {
    val folded = said?.let { foldName(it) }.orEmpty()
    if (folded.isEmpty()) return LocationChoice(fallback, false)
    fun names(key: String) = listOfNotNull(key, shownNames[key])
    val found = locations.firstOrNull { key -> names(key).any { foldName(it) == folded } }
        ?: locations.firstOrNull { key -> names(key).any { sameName(said!!, it) } }
    return if (found != null) LocationChoice(found, true) else LocationChoice(fallback, false)
}

/** Whether a new item's quantity and date are acceptable ([assistantNewItem]). */
sealed interface NewItemCheck {
    /** The quantity is outside 1..[MAX_ITEM_QUANTITY]. Refused, never clamped. */
    data object QuantityOutOfRange : NewItemCheck

    /** The date is more than [DateUtils.MAX_PLAUSIBLE_EXPIRY_YEARS] years from today's year. */
    data object DateImplausible : NewItemCheck

    /** The item's [quantity] and [expiry]; [expiryAssumed]: no date was given, so [expiry] is
     *  today + [ASSISTANT_DEFAULT_EXPIRY_DAYS] and the confirmation says so. */
    data class Ok(val quantity: Int, val expiry: LocalDate, val expiryAssumed: Boolean) : NewItemCheck
}

/**
 * A new item's [quantity] and [expiry] as the assistant gave them, checked in this order:
 * [quantity] 0 means none was given and is 1 (Android passes 0 for an omitted Int; iOS maps nil to
 * 0); otherwise 1..[MAX_ITEM_QUANTITY] is kept and anything else (negative, 100 or more) is
 * [NewItemCheck.QuantityOutOfRange]. [expiry] null is [today] + [ASSISTANT_DEFAULT_EXPIRY_DAYS]
 * days, assumed; a given date must be plausible ([DateUtils.isPlausibleExpiryDate]: its year within
 * [DateUtils.MAX_PLAUSIBLE_EXPIRY_YEARS] of [today]'s year, past dates allowed), otherwise
 * [NewItemCheck.DateImplausible].
 */
fun assistantNewItem(quantity: Int, expiry: LocalDate?, today: LocalDate): NewItemCheck {
    val count = if (quantity == 0) 1 else quantity
    if (count !in 1..MAX_ITEM_QUANTITY) return NewItemCheck.QuantityOutOfRange
    if (expiry == null) return NewItemCheck.Ok(count, today.plus(ASSISTANT_DEFAULT_EXPIRY_DAYS, DateTimeUnit.DAY), true)
    if (!DateUtils.isPlausibleExpiryDate(expiry, today)) return NewItemCheck.DateImplausible
    return NewItemCheck.Ok(count, expiry, false)
}
