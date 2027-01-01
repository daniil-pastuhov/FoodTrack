package com.foodtracker.recipe

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject

/*
 * A recipe from photos (owner's decisions 2026-12-06; design docs/design/src/pages/import.html;
 * functions/CONTRACT.md "Capability `acceptsRecipeImport`" and "`importRecipe`"): one batch of
 * photos (a cookbook page, a card, screenshots) becomes one saved recipe. Our server reads it for
 * sparks ([RecipePaid.importRecipe]); where the phone's own model writes the recipe language, the
 * phone can try first, for free and with nothing sent: the text is read off the photos on the device
 * and the model only sorts it ([buildImportReadPrompt], [parseImportReadReply]), always through
 * "Check the result". Each reader is its own tap: the device never falls back to our server or
 * spends a spark by itself.
 *
 * One rule on both platforms; the shared test table is
 * shared/src/androidHostTest/fixtures/recipe_import.json (RecipeImportFixtureTest). iOS mirrors
 * these by hand.
 */

/** The photos one import may carry when the server hasn't said ([maxImportImagesOf]). */
const val DEFAULT_MAX_IMPORT_IMAGES = 6

/** The most the server may ever allow (functions/CONTRACT.md: 1 to 8). */
const val MAX_IMPORT_IMAGES_LIMIT = 8

/** The longer side of a photo as it is sent, in pixels (the server re-encodes to the same). */
const val IMPORT_MAX_EDGE = 2048

/** One photo as sent, at most (decoded bytes): 4 MiB. */
const val IMPORT_MAX_PHOTO_BYTES = 4 * 1024 * 1024

/** All the photos of one import together, at most: 12 MiB. */
const val IMPORT_MAX_TOTAL_BYTES = 12 * 1024 * 1024

/** JPEG quality a photo is first written at; lowered in steps down to [IMPORT_MIN_JPEG_QUALITY]
 *  while it is over its share of the budget ([importPhotoBudget]). */
const val IMPORT_JPEG_QUALITY = 85
const val IMPORT_MIN_JPEG_QUALITY = 55
const val IMPORT_JPEG_QUALITY_STEP = 10

/** The first photo, kept beside the saved row as its thumbnail: a square this many pixels a side. */
const val IMPORT_THUMBNAIL_EDGE = 256

/** The thumbnail's file name in the saved recipe's picture folder ([isRecipePictureFile]). */
const val IMPORT_THUMBNAIL_FILE = "photo.jpg"

/** The text read off the photos that the phone's model is given, at most (code points). */
const val IMPORT_DEVICE_TEXT_MAX = 4_000

/** The server reads imports and the costs price them: only then is our server's reader offered.
 *  [maxImages] is the photo cap, [cost] what one import takes. */
data class ImportTerms(val maxImages: Int, val cost: Int)

/** `getWelcomeOffer`'s answer: the free recipes for signing in, and the import's terms for an
 *  install that has nothing else to learn them from. */
data class WelcomeOfferReply(
    val recipes: Int,
    val acceptsRecipeImport: Boolean = false,
    val maxImportImages: Int? = null,
    val recipeImportCost: Int? = null
)

/** [WelcomeOfferReply]'s import terms as kept, with when they arrived (this phone's clock). */
@Serializable
data class ImportOfferAnswer(val accepts: Boolean, val maxImages: Int? = null, val cost: Int? = null, val atMillis: Long) {
    fun terms(nowMillis: Long): ImportTerms? =
        if (nowMillis - atMillis in 0..IMPORT_OFFER_FRESH_MILLIS) importTermsOf(accepts, maxImages, cost) else null
}

/** How long `getWelcomeOffer`'s import terms are trusted: a day, as its number. */
const val IMPORT_OFFER_FRESH_MILLIS = 24L * 60 * 60 * 1000

/** A reply's `maxImportImages`: a whole number from 1 to [MAX_IMPORT_IMAGES_LIMIT], else null. */
fun maxImportImagesOf(json: JsonElement?): Int? {
    val value = json as? JsonPrimitive ?: return null
    if (value.isString) return null
    val whole = value.intOrNull ?: value.doubleOrNull?.takeIf { it % 1.0 == 0.0 && it in 1.0..MAX_IMPORT_IMAGES_LIMIT.toDouble() }?.toInt()
    return whole?.takeIf { it in 1..MAX_IMPORT_IMAGES_LIMIT }
}

/** A reply's `acceptsRecipeImport`: only a JSON `true` says the server has `importRecipe`, and then only
 *  while the costs carry `recipeImport` ([importTermsOf]). */
fun acceptsRecipeImportOf(json: JsonElement?): Boolean = purchasesBlockedOf(json)

/** The import's terms from what a reply said: the flag, the cap (default [DEFAULT_MAX_IMPORT_IMAGES])
 *  and the price; null unless the flag is there and the price too. */
fun importTermsOf(accepts: Boolean, maxImages: Int?, cost: Int?): ImportTerms? =
    if (accepts && cost != null) ImportTerms(maxImages ?: DEFAULT_MAX_IMPORT_IMAGES, cost) else null

// --- Where the import is offered --------------------------------------------------------------

/** The "Import from photos" row in the New recipe sheet. */
enum class ImportEntry {
    /** Neither reader: no row. */
    HIDDEN,

    /** Our server can read it on this install (the paid route, the flag and the price), whether
     *  or not the pack covers it now: the row with its ordinary line. */
    SERVER,

    /** No server reader here, and the phone's model is ready for the recipe language: offered as
     *  a free feature read on this device, with no mention of sparks. */
    DEVICE_ONLY
}

/** [ImportEntry] from the paid route being on this install ([paidAvailable]), the server's terms
 *  ([terms], null without the flag or the price) and the phone's model being ready ([deviceReady]). */
fun importEntry(paidAvailable: Boolean, terms: ImportTerms?, deviceReady: Boolean): ImportEntry = when {
    paidAvailable && terms != null -> ImportEntry.SERVER
    deviceReady -> ImportEntry.DEVICE_ONLY
    else -> ImportEntry.HIDDEN
}

/** A way to read the photos, each its own tap. */
enum class ImportAction {
    /** Our server, for [ImportTerms.cost] sparks. */
    SERVER,

    /** The phone itself, free ("Read on this device", or "Try on this device first" as a row). */
    DEVICE,

    /** The pack sheet. */
    BUY,

    /** "Type it in yourself": Write down my own. */
    WRITE_OWN
}

/**
 * The review screen's actions: [primary] filled (null: none), then [secondary] as "Other ways",
 * in this order. [tooFew]: the pack doesn't cover our server's price (the "Reading these photos
 * takes N sparks. You have M." callout above the primary).
 */
data class ImportActions(val primary: ImportAction?, val secondary: List<ImportAction>, val tooFew: Boolean = false)

/**
 * Which reader leads (the design's table, "Which reader is the primary"; owner's decision
 * 2026-12-06, point 1): our server while it can read ([terms] known, the pack covers it, nothing
 * in the way); otherwise the phone ([deviceReady]); each its own tap. With both, "Try on this device
 * first" is the first row of Other ways. Buy where buying helps (our server reads here) and is
 * offered ([canBuy]); with neither reader able, the too-few callout with Buy as the primary and
 * "Type it in yourself" under it.
 */
fun importActions(
    paidAvailable: Boolean,
    terms: ImportTerms?,
    balance: Int,
    issue: ServerIssue?,
    deviceReady: Boolean,
    canBuy: Boolean
): ImportActions {
    val serverHere = paidAvailable && terms != null
    val covers = serverHere && balance >= terms.cost
    val serverCan = covers && issue == null
    val buy = serverHere && canBuy
    return when {
        serverCan -> ImportActions(ImportAction.SERVER, listOfNotNull(ImportAction.DEVICE.takeIf { deviceReady }, ImportAction.BUY.takeIf { buy }))
        deviceReady -> ImportActions(ImportAction.DEVICE, listOfNotNull(ImportAction.BUY.takeIf { buy }))
        serverHere && !covers && issue == null -> ImportActions(ImportAction.BUY.takeIf { buy }, listOf(ImportAction.WRITE_OWN), tooFew = true)
        else -> ImportActions(null, listOf(ImportAction.WRITE_OWN))
    }
}

/** Whether the review screen's privacy sentence is our server's (photos go to our server and its
 *  model) or the phone's ("Your photos stay here"): our server's wherever it reads on this install. */
fun importPrivacyIsServer(paidAvailable: Boolean, terms: ImportTerms?): Boolean = paidAvailable && terms != null

// --- The batch --------------------------------------------------------------------------------

/** A photo in the tray: [id] names its prepared JPEG on this device ([ImportPhotoStore]). */
@Serializable
data class ImportPhoto(val id: String, val width: Int = 0, val height: Int = 0, val bytes: Int = 0)

/** The tray's rules: one batch is one recipe, in page order, at most [cap] photos. iOS: `ImportBatch`. */
object ImportBatch {
    /** How many more photos fit. */
    fun room(count: Int, cap: Int): Int = (cap - count).coerceAtLeast(0)

    /** [added] after [photos], as many as fit; the rest are left out (the camera's shutter and
     *  the picker's limit keep to [room] already). */
    fun <T> add(photos: List<T>, added: List<T>, cap: Int): List<T> = photos + added.take(room(photos.size, cap))

    /** Without the photo at [index]; the same list for an index outside it. */
    fun <T> remove(photos: List<T>, index: Int): List<T> = if (index in photos.indices) photos.filterIndexed { i, _ -> i != index } else photos

    /** The photo at [index] one place earlier ("Photo 2 is now photo 1"); the same list for the first. */
    fun <T> moveUp(photos: List<T>, index: Int): List<T> = swap(photos, index, index - 1)

    /** The photo at [index] one place later; the same list for the last. */
    fun <T> moveDown(photos: List<T>, index: Int): List<T> = swap(photos, index, index + 1)

    private fun <T> swap(photos: List<T>, a: Int, b: Int): List<T> {
        if (a !in photos.indices || b !in photos.indices) return photos
        return photos.toMutableList().also { val t = it[a]; it[a] = it[b]; it[b] = t }
    }

    /** Whether what is in the tray can be sent: at least one photo and no more than [cap]. */
    fun canRead(count: Int, cap: Int): Boolean = count in 1..cap
}

// --- Preparing a photo ------------------------------------------------------------------------

/**
 * The size a photo of [width] x [height] is scaled to before it is sent: its longer side at most
 * [IMPORT_MAX_EDGE], never enlarged, the aspect kept. iOS: `ImportPhotos.scaled`.
 */
fun importScaledSize(width: Int, height: Int, maxEdge: Int = IMPORT_MAX_EDGE): Pair<Int, Int> {
    if (width <= 0 || height <= 0) return 0 to 0
    val longer = maxOf(width, height)
    if (longer <= maxEdge) return width to height
    val scale = maxEdge.toDouble() / longer
    return maxOf(1, kotlin.math.round(width * scale).toInt()) to maxOf(1, kotlin.math.round(height * scale).toInt())
}

/** What one photo of a batch of [cap] may take: its share of [IMPORT_MAX_TOTAL_BYTES], never more
 *  than [IMPORT_MAX_PHOTO_BYTES], so a full tray always fits. */
fun importPhotoBudget(cap: Int): Int = minOf(IMPORT_MAX_PHOTO_BYTES, IMPORT_MAX_TOTAL_BYTES / cap.coerceIn(1, MAX_IMPORT_IMAGES_LIMIT))

/** The JPEG qualities to try, best first, until a photo fits its budget. */
val IMPORT_JPEG_QUALITIES: List<Int> = (IMPORT_JPEG_QUALITY downTo IMPORT_MIN_JPEG_QUALITY step IMPORT_JPEG_QUALITY_STEP).toList()

/** Whether photos of [sizes] bytes may be sent together: each within [IMPORT_MAX_PHOTO_BYTES], all
 *  within [IMPORT_MAX_TOTAL_BYTES]. */
fun importFitsLimits(sizes: List<Int>): Boolean = sizes.all { it in 1..IMPORT_MAX_PHOTO_BYTES } && sizes.sum() <= IMPORT_MAX_TOTAL_BYTES

// --- The language -----------------------------------------------------------------------------

/** "Language of the recipe": as in the photos (the default, remembered), or translated into the
 *  recipe language. Sent as `translate`. */
enum class ImportLanguage { AS_IN_PHOTOS, TRANSLATE }

fun importLanguageOf(translate: Boolean): ImportLanguage = if (translate) ImportLanguage.TRANSLATE else ImportLanguage.AS_IN_PHOTOS

// --- The request ------------------------------------------------------------------------------

/** One photo as `importRecipe` takes it: standard base64, no prefix or line breaks. */
@Serializable
data class ImportImageWire(val mimeType: String = "image/jpeg", val data: String)

/** `importRecipe`'s request (functions/CONTRACT.md "Recipe import (request)"). Built when sent, never kept:
 *  the photos stay on the device as files ([ImportPhotoStore.stage]) and a retry or recovery builds
 *  it again from the same bytes, so the request id stays bound to the same photos. */
@Serializable
data class ImportRequest(
    val requestId: String,
    val images: List<ImportImageWire>,
    val language: String,
    val translate: Boolean = false
)

/** An import sent and not settled yet, kept across launches: asked about with `getGeneration`, never sent
 *  again as new; sent again with the same id only when the server says it never got it, from the
 *  photos staged under [requestId]. */
@Serializable
data class PendingImport(
    val requestId: String,
    val photos: Int,
    val language: String,
    val translate: Boolean,
    val sinceMillis: Long,
    /** The [AccountState.purchaseKey] it was sent for, as [RecipePaidSnapshot.pendingFor]. */
    val sentFor: String? = null
)

/** An import our server is reading now: [photos] of them, [sending] while they are still being
 *  prepared and sent ("Sending 3 photos…"), then read ("Reading the recipe…"). */
data class ImportProgress(val photos: Int, val sending: Boolean = false)

/** The import being put together: [photos] in page order, [translate] (remembered), the phone's
 *  read when one was asked ([device]), and the last problem our server's reader had ([problem],
 *  shown as a callout above the photos). */
data class ImportTray(
    val photos: List<ImportPhoto> = emptyList(),
    val translate: Boolean = false,
    val device: ImportDeviceRead? = null,
    val problem: ImportProblem? = null
)

// --- Failures ---------------------------------------------------------------------------------

/** Why an import ended without a recipe, as the apps word it. */
enum class ImportFailure {
    /** IMPORT_NO_RECIPE: "No recipe in these photos". */
    NO_RECIPE,

    /** IMPORT_UNREADABLE: "Couldn't read photo N", those tiles marked. */
    UNREADABLE,

    /** IMPORT_SEVERAL_RECIPES: "More than one recipe". */
    SEVERAL,

    /** IMPORT_REFUSED: refused for safety. Given back only within the content allowance, so its
     *  wording never says nothing was taken unless the reply says so ([ImportProblem.taken]). */
    REFUSED,

    /** IMPORT_TOO_LARGE: refused before anything was reserved. */
    TOO_LARGE,

    /** IMPORT_UNAVAILABLE: switched off since the app last looked; the server's reader hides. */
    UNAVAILABLE,

    /** The photos never reached our server (it says it never got the request). */
    UPLOAD_FAILED,

    /** FAILED without a reason (a provider failure, an unusable answer), or a call that failed. */
    FAILED,
    LIMIT_TODAY,
    TROUBLE_TODAY,
    BUSY,
    RATE_LIMITED,

    /** The recipe language is one this server doesn't write yet (Danish without `acceptsDanish`). */
    LANGUAGE_NEEDS_UPDATE
}

/** An import that ended without a recipe: [failure], the photos the server couldn't read (0-based),
 *  and [taken] sparks when the reply said it was charged (0 otherwise). */
data class ImportProblem(val failure: ImportFailure, val unreadPhotos: List<Int> = emptyList(), val taken: Int = 0) {
    /** Shown as a callout above the photos (the review screen), the rest as a snackbar. */
    val isCallout: Boolean get() = failure in CALLOUT_FAILURES

    /** Try again sends the same photos again: only where asking again can help now. */
    val canRetry: Boolean get() = failure == ImportFailure.UPLOAD_FAILED || (failure == ImportFailure.FAILED && taken == 0)

    private companion object {
        val CALLOUT_FAILURES = setOf(
            ImportFailure.NO_RECIPE, ImportFailure.UNREADABLE, ImportFailure.SEVERAL,
            ImportFailure.REFUSED, ImportFailure.TOO_LARGE, ImportFailure.UNAVAILABLE
        )
    }
}

/** The photos named by a reply's `unreadImages`: 0-based indices below [photos], each once, in order. */
fun unreadImagesOf(json: JsonElement?, photos: Int): List<Int> =
    (json as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeUnless { p -> p.isString }?.intOrNull }
        .filter { it in 0 until photos }.distinct().sorted()

/** A FAILED reply's `reason` and `charged` as an [ImportProblem]; [cost] is what the import took when charged. */
fun importProblemOfReply(reason: String?, unread: List<Int>, charged: Boolean, cost: Int): ImportProblem {
    val taken = if (charged) cost else 0
    return when (reason) {
        "IMPORT_NO_RECIPE" -> ImportProblem(ImportFailure.NO_RECIPE, taken = taken)
        "IMPORT_UNREADABLE" -> ImportProblem(ImportFailure.UNREADABLE, unread, taken)
        "IMPORT_SEVERAL_RECIPES" -> ImportProblem(ImportFailure.SEVERAL, taken = taken)
        "IMPORT_REFUSED" -> ImportProblem(ImportFailure.REFUSED, taken = taken)
        else -> ImportProblem(ImportFailure.FAILED, taken = taken)
    }
}

/** An error refused before anything was reserved, as an [ImportProblem]; null for the errors the
 *  paid route deals with itself (offline, busy, paused, out of sparks, a build that can't attest). */
fun importProblemOfError(error: ServerError): ImportProblem? = when (error) {
    ServerError.IMPORT_TOO_LARGE -> ImportProblem(ImportFailure.TOO_LARGE)
    ServerError.IMPORT_UNAVAILABLE -> ImportProblem(ImportFailure.UNAVAILABLE)
    ServerError.USER_DAILY_LIMIT, ServerError.DAILY_CAP -> ImportProblem(ImportFailure.LIMIT_TODAY)
    ServerError.INFRA_FAILURE_LIMIT -> ImportProblem(ImportFailure.TROUBLE_TODAY)
    ServerError.RATE_LIMITED -> ImportProblem(ImportFailure.RATE_LIMITED)
    ServerError.BUSY -> ImportProblem(ImportFailure.BUSY)
    ServerError.UNKNOWN_REQUEST -> ImportProblem(ImportFailure.UPLOAD_FAILED)
    ServerError.INVALID_REQUEST, ServerError.REQUEST_ID_REUSED, ServerError.INTERNAL, ServerError.APP_CHECK_REPLAYED,
    ServerError.UNKNOWN, ServerError.CALLABLE_MISSING, ServerError.ACCOUNT_CLOSED -> ImportProblem(ImportFailure.FAILED)
    else -> null
}

// --- The result -------------------------------------------------------------------------------

/**
 * Local only: what makes a saved recipe an imported one ([Recipe.imported], beside
 * [RecipeSource.IMPORTED]). [photos]: how many photos it was read from ("From 3 photos");
 * [onDevice]: read on this device (no request id, no report); [sourceLanguage] (ISO 639-1) and
 * [translated] as the server said; [unreadPhotos] the photos it couldn't read (0-based), shown only
 * on the result that just arrived; [thumbnail] the first photo, kept beside the row
 * ([IMPORT_THUMBNAIL_FILE], never in backups). Never read from a reply ([Recipe.withoutLocalFields]).
 */
@Serializable
data class ImportedFrom(
    val photos: Int = 0,
    val onDevice: Boolean = false,
    val sourceLanguage: String? = null,
    val translated: Boolean = false,
    val unreadPhotos: List<Int> = emptyList(),
    val thumbnail: RecipePicture? = null
)

/** A reply's `sourceLanguage`: a two-letter lower-case code, else null. */
fun importSourceLanguageOf(json: JsonElement?): String? =
    (json as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.lowercase()?.takeIf { Regex("[a-z]{2}").matches(it) }

/** The "Translated from German" fact: only when the server said it translated and named the language. */
fun ImportedFrom.translatedFrom(): String? = sourceLanguage?.takeIf { translated }

/** The "Amounts left blank weren't in the photos." line: an imported recipe with an ingredient
 *  whose amount is blank. */
fun importHasBlankAmounts(recipe: Recipe): Boolean = recipe.imported != null && recipe.ingredients.any { it.amount.isBlank() }

/**
 * The person's allergens ([allergens], as set in Settings) that an imported recipe's ingredients
 * seem to contain: an allergen whose words are all in one ingredient's name ([nameWords],
 * [wordsMatch]), each allergen once, in the order set. Loose on purpose and said so ("Matching is
 * loose, so check the ingredients"): the recipe is the person's own, so nothing is refused or
 * changed, only shown. An import edited into the person's own text ([Recipe.isOwnText]) has no
 * ingredient rows: there it is "Ingredients found" and the ingredient lines as written
 * ([ownIngredientLines], as a found name leaves out parentheses and long lines), never the method.
 * iOS: `ImportRules.allergenMatches`.
 */
fun importAllergenMatches(recipe: Recipe, allergens: List<String>): List<String> {
    val own = recipe.own
    val written = if (own != null && recipe.isOwnText) own.ingredients + ownIngredientLines(own.text) else recipe.ingredients.map { it.name }
    val names = written.map(::nameWords).filter { it.isNotEmpty() }
    return allergens.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy(::foldName).filter { allergen ->
        val words = nameWords(allergen)
        words.isNotEmpty() && names.any { ingredient -> words.all { w -> ingredient.any { wordsMatch(w, it) } } }
    }
}

/**
 * What an import keeps of where it came from once the person edits it into their own
 * ([RecipeStateHolder.saveOwnRecipe]), however often: that it was one, so the allergen callout stays,
 * and its thumbnail, if it has one. Null for a recipe that never was an import. iOS:
 * `ImportRules.keptOnEdit`.
 */
fun importKeptOnEdit(recipe: Recipe): ImportedFrom? =
    if (recipe.imported == null && recipe.source != RecipeSource.IMPORTED) null else ImportedFrom(thumbnail = recipe.imported?.thumbnail)

/** What "Check the result" (the device's read only) offers: Save, Edit, and our server's reader
 *  when it can read now ([serverCan]). */
data class ImportCheckOffers(val save: Boolean = true, val server: Boolean, val edit: Boolean = true)

fun importCheckOffers(actions: ImportActions): ImportCheckOffers =
    ImportCheckOffers(server = actions.primary == ImportAction.SERVER || ImportAction.SERVER in actions.secondary)

// --- The device's read ------------------------------------------------------------------------

/** The phone's read: being read, failed (with the text it found, for "Write it down from the text
 *  found"), the language isn't one it reads, or [recipe] to check. */
sealed interface ImportDeviceRead {
    data object Reading : ImportDeviceRead
    data class Failed(val text: String) : ImportDeviceRead

    /** The photos are in [language] (ISO 639-1, [guessTextLanguage]), which the phone's model
     *  doesn't write; or they are to be translated, which it never does. */
    data class Language(val language: String, val text: String) : ImportDeviceRead
    data class Ready(val recipe: Recipe, val text: String) : ImportDeviceRead
}

/**
 * The phone's model's instructions for reading a recipe off the text found on the photos:
 * copying only, in the text's own language, never adding anything ([parseImportReadReply] refuses
 * a reply that does). English, as the model follows English instructions best; nothing in it is shown.
 */
fun buildImportReadPrompt(text: String): String = buildString {
    append("Below, between <<< and >>>, is the text read off photos of a recipe (a cookbook page, a card or a screenshot). ")
    append("Lines may be broken or out of order, and the page may hold other text. Find the one recipe in it and copy it into JSON.\n")
    append("This is copying only:\n")
    append("- title: the recipe's name exactly as written.\n")
    append("- Copy every ingredient with its amount exactly as written; an ingredient without an amount gets \"\". Never add, drop or change an ingredient or an amount.\n")
    append("- Copy every step in the order written. Never add a step or anything that is not in the text.\n")
    append("- Keep the language of the text: every value in the same language as the text, word for word.\n")
    append("- Set minutes and servings only when the text says them, else 0. Leave tip empty unless the text has one.\n")
    append("Reply with JSON only, no other text, in exactly this shape:\n")
    append("""{"title":"","minutes":0,"servings":0,"ingredients":[{"amount":"","name":""}],"steps":[""],"tip":""}""")
    append("\n<<<\n")
    append(cutCodePoints(text.trim(), IMPORT_DEVICE_TEXT_MAX))
    append("\n>>>")
}

/**
 * Reads the model's reply to [buildImportReadPrompt], or null when it isn't a recipe or isn't
 * faithful to [text] (the own-recipe Tidy's checks, [parseOwnTidyReply]: no invented ingredient,
 * amount or step). The title is the reply's when its words are in the text, else the text's first
 * line; a tip whose words aren't in the text is dropped. Saved as [RecipeSource.IMPORTED] read on
 * the device.
 */
fun parseImportReadReply(reply: String, text: String, photos: Int): Recipe? {
    val structure = parseOwnTidyReply(reply, text) ?: return null
    val textWords = nameWords(text).toSet()
    fun faithful(value: String): Boolean {
        val words = nameWords(value).filter { it.length >= 3 }
        return words.isNotEmpty() && words.count { w -> textWords.any { wordsMatch(w, it) } } * 2 >= words.size
    }
    val replyTitle = runCatching {
        val start = reply.indexOf('{')
        val end = reply.lastIndexOf('}')
        ((RecipeJson.parseToJsonElement(reply.substring(start, end + 1)).jsonObject["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content)
    }.getOrNull()?.trim().orEmpty()
    val title = replyTitle.takeIf { it.isNotEmpty() && faithful(it) } ?: importFallbackTitle(text) ?: return null
    return structure.copy(
        title = cutCodePoints(title.replace(Regex("\\s+"), " "), OWN_RECIPE_NAME_MAX).trim(),
        tip = structure.tip?.takeIf(::faithful),
        source = RecipeSource.IMPORTED,
        imported = ImportedFrom(photos = photos, onDevice = true)
    )
}

/** The first line of [text] with a letter in it, as a title; null when there is none. */
fun importFallbackTitle(text: String): String? =
    text.lineSequence().map { it.trim() }.firstOrNull { line -> line.any { it.isLetter() } }?.let { cutCodePoints(it, OWN_RECIPE_NAME_MAX).trim() }

/** Words that mostly appear in recipes in one app language, folded ([foldName]): enough to tell a
 *  page's language for the phone's read ([guessTextLanguage]). */
private val LANGUAGE_WORDS: Map<String, Set<String>> = mapOf(
    "en" to setOf("the", "and", "with", "until", "minutes", "add", "into", "cup", "cups", "tablespoon", "teaspoon", "stir", "bake", "serve", "for", "of", "or", "each"),
    "de" to setOf("und", "mit", "der", "die", "das", "den", "dem", "ein", "eine", "minuten", "bis", "zugeben", "esslöffel", "teeloffel", "backen", "ruhren", "oder"),
    "fr" to setOf("et", "avec", "le", "la", "les", "des", "du", "une", "minutes", "ajouter", "jusqu", "cuillere", "cuire", "four", "pour", "dans"),
    "es" to setOf("y", "con", "el", "los", "las", "del", "una", "minutos", "anadir", "hasta", "cucharada", "horno", "para", "en", "al"),
    "sv" to setOf("och", "med", "minuter", "tills", "msk", "tsk", "ugnen", "ror", "ner", "smor", "vispa", "eller", "pa", "att"),
    "da" to setOf("og", "med", "minutter", "indtil", "spsk", "tsk", "ovnen", "rør", "ror", "smør", "smor", "piskes", "eller", "pa", "af", "efter"),
    "nb" to setOf("og", "med", "minutter", "til", "ss", "ts", "ovnen", "rør", "ror", "smør", "smor", "visp", "eller", "pa", "av", "etter")
)

/**
 * The language of [text], as one of the app languages (ISO 639-1), or null when it can't be told:
 * Cyrillic is Russian; otherwise the language with the most of its recipe words, at least three,
 * ahead of every other. A guess for the phone's read only ("This device can't read recipes in German
 * yet"), never sent. Danish and Norwegian share many words; a tie is no answer. iOS:
 * `ImportRules.guessLanguage`.
 */
fun guessTextLanguage(text: String): String? {
    val letters = text.filter { it.isLetter() }
    if (letters.isEmpty()) return null
    val cyrillic = letters.count { it in 'Ѐ'..'ӿ' }
    if (cyrillic * 2 > letters.length) return "ru"
    val words = text.lowercase().split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }.map { word -> foldName(word).ifEmpty { word } }
    val scores = LANGUAGE_WORDS.mapValues { (_, set) -> words.count { it in set } }
    val best = scores.maxByOrNull { it.value } ?: return null
    if (best.value < 3) return null
    if (scores.any { it.key != best.key && it.value >= best.value }) return null
    return best.key
}

/**
 * Whether the phone can read photos in [language] (null: not told, so it tries) into the recipe
 * language [recipeLanguage]: never to translate ([translate]), and only a language its model writes
 * ([supports]).
 */
fun importDeviceReadsLanguage(language: String?, recipeLanguage: String, translate: Boolean, supports: (String) -> Boolean): Boolean = when {
    language == null -> !translate || supports(recipeLanguage)
    translate && language != recipeLanguage -> false
    else -> supports(language)
}

/** The recipe as one text, for "Write it down from the text found" and Edit: the title, then its
 *  ingredients and steps under [ingredientsHeading] and [methodHeading]. */
fun importRecipeAsText(recipe: Recipe, ingredientsHeading: String, methodHeading: String): String = buildString {
    append(ingredientsHeading).append('\n')
    recipe.ingredients.forEach { ingredient ->
        append(listOf(ingredient.amount, ingredient.name).filter { it.isNotBlank() }.joinToString(" ")).append('\n')
    }
    append('\n').append(methodHeading).append('\n')
    recipe.steps.forEachIndexed { index, step -> append(index + 1).append(". ").append(step).append('\n') }
    recipe.tip?.takeIf { it.isNotBlank() }?.let { append('\n').append(it).append('\n') }
}.trim()

/** The text the phone read off the photos, as the own-recipe editor takes it (cut to its limit). */
fun importTextForOwn(text: String): String = cutCodePoints(text.trim(), OWN_RECIPE_TEXT_MAX)

// --- Platform seams ---------------------------------------------------------------------------

/**
 * Where the photos of an import live on this device (Android: under filesDir, out of every
 * backup). Tray photos are prepared files named by [ImportPhoto.id]; a sent import's photos are
 * staged under its request id until it settles, so a recovery can send exactly the same bytes.
 */
interface ImportPhotoStore {
    /** A tray photo's JPEG bytes, or null when it is gone. */
    suspend fun read(photoId: String): ByteArray?

    /** Keeps [photos] (the JPEGs as sent) under [requestId]; false when they couldn't be kept. */
    suspend fun stage(requestId: String, photos: List<ByteArray>): Boolean

    /** The photos staged under [requestId], in order, or null when they are gone. */
    suspend fun staged(requestId: String): List<ByteArray>?

    /** Drops what is staged under [requestId]. */
    suspend fun unstage(requestId: String)

    /** The first photo ([jpeg]) as the saved row [savedId]'s thumbnail ([IMPORT_THUMBNAIL_FILE] in
     *  its picture folder), or null when it couldn't be made. */
    suspend fun thumbnail(savedId: String, jpeg: ByteArray): RecipePicture?

    /** Removes tray photos. */
    suspend fun discard(photoIds: Collection<String>)

    /** Removes every tray photo not in [keepPhotos] and every staged import not in [keepRequests]. */
    suspend fun sweep(keepPhotos: Set<String>, keepRequests: Set<String>)
}

/** Builds without imports (and tests): keeps nothing. */
object NoImportPhotoStore : ImportPhotoStore {
    override suspend fun read(photoId: String): ByteArray? = null
    override suspend fun stage(requestId: String, photos: List<ByteArray>): Boolean = false
    override suspend fun staged(requestId: String): List<ByteArray>? = null
    override suspend fun unstage(requestId: String) = Unit
    override suspend fun thumbnail(savedId: String, jpeg: ByteArray): RecipePicture? = null
    override suspend fun discard(photoIds: Collection<String>) = Unit
    override suspend fun sweep(keepPhotos: Set<String>, keepRequests: Set<String>) = Unit
}

/** Reads the text off a photo on this device (Android: ML Kit text recognition), lines in reading
 *  order; nothing leaves the device. Empty when nothing could be read. */
fun interface ImportTextReader {
    suspend fun read(jpeg: ByteArray): String
}

/** Builds without a text reader. */
val NoImportTextReader = ImportTextReader { "" }

/** Base64, standard alphabet with padding, no line breaks, as the server takes a photo. */
fun importBase64(bytes: ByteArray): String = kotlin.io.encoding.Base64.Default.encode(bytes)

/** The JSON of a request, for the callable. */
fun importRequestJson(request: ImportRequest): JsonObject =
    RecipeJson.encodeToJsonElement(ImportRequest.serializer(), request).jsonObject
