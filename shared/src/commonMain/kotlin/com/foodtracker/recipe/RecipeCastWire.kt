package com.foodtracker.recipe

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * Google Cast's wire for "Show on the big screen" (owner's decision 2026-12-09, "Chromecast should
 * be inbuild"; protocol in cast-receiver/PROTOCOL.md): what the phone sends our receiver page on a
 * Cast device, built from the same [CastDeck] the second screen draws. Every text the big screen
 * shows goes already in the app's language ([CastWireTexts]); the receiver holds no translation
 * and no recipe rule, only drawing. Pure: no Android, iOS or Cast SDK type. One table for both
 * platforms: shared/src/androidHostTest/fixtures/recipe_cast_wire.json (RecipeCastWireFixtureTest;
 * the iOS port runs the same table).
 *
 * Messages are JSON objects written by [CastJson] (keys in a fixed order, compact, only quote,
 * backslash and U+0000 to U+001F escaped, everything else as UTF-8), so their size, and so where a
 * long recipe is split, is the same on both platforms; they are compared as parsed JSON.
 */

/** The protocol's version, the "v" of every message; a receiver that can't read it shows a neutral screen. */
const val CAST_PROTOCOL_VERSION = 1

/** The custom namespace of our channel, on the sender and in the receiver's CastReceiverOptions. */
const val CAST_NAMESPACE = "urn:x-cast:com.foodtracker.recipe"

/** Google's limit on one message: "The transport message maximum size is currently 64 KBytes"
 *  (developers.google.com/cast/docs/media/messages; "a limit of 64kb", web_receiver/core_features). */
const val CAST_TRANSPORT_LIMIT_BYTES = 65_536

/** The most one of our messages takes, in UTF-8 bytes as [CastJson] writes it: under the transport's
 *  limit with room for its envelope (namespace, sender and receiver ids). */
const val CAST_MESSAGE_MAX_BYTES = 60_000

/** Base64 characters in one picture part (30,000 bytes of picture; the part's message is about 40 KB). */
const val CAST_PICTURE_PART_CHARS = 40_000

/** The largest picture sent, in bytes after downsizing; a larger one is not sent ([castPicturePlan]). */
const val CAST_PICTURE_MAX_BYTES = 100_000

/** Most pictures in one deck: the overview's and step pictures. */
const val CAST_PICTURES_MAX = 4

/** Most picture bytes in one deck, all pictures together. */
const val CAST_PICTURES_MAX_TOTAL_BYTES = 300_000

/** Longest text of one step (with its tip), in Unicode code points; longer is cut (no recipe has one). */
const val CAST_STEP_MAX_CHARS = 2_000

/** Longest title, in code points. */
const val CAST_TITLE_MAX_CHARS = 200

/** Longest fact ("15 min"), label or caption, in code points. */
const val CAST_LABEL_MAX_CHARS = 100

/** Longest ingredient amount, in code points. */
const val CAST_AMOUNT_MAX_CHARS = 60

/** Longest ingredient name, in code points. */
const val CAST_NAME_MAX_CHARS = 120

/** Most facts sent. */
const val CAST_FACTS_MAX = 4

/** The one picture type the senders send. */
const val CAST_PICTURE_TYPE = "image/jpeg"

/** One downsizing try: the picture's long edge in pixels and the JPEG quality (0 to 100). */
data class CastPictureSize(val longEdge: Int, val quality: Int)

/**
 * How a sender shrinks a picture before sending it, tried in order until the JPEG is at most
 * [CAST_PICTURE_MAX_BYTES]; none small enough means the picture is not sent. The overview's picture
 * is 340 of 960 points wide (680 pixels on a 1080p screen), so 960 pixels covers it. A picture
 * already smaller than a try's edge is not enlarged.
 */
val CAST_PICTURE_SIZES: List<CastPictureSize> = listOf(
    CastPictureSize(960, 75),
    CastPictureSize(800, 70),
    CastPictureSize(720, 60),
    CastPictureSize(560, 55)
)

/** The picture id of the overview's picture (the AI dish picture, an imported recipe's photo or the person's first photo). */
const val CAST_DISH_PICTURE_ID = "dish"

/** The picture id of step [index] (0-based)'s AI picture. */
fun castStepPictureId(index: Int): String = "step-$index"

/**
 * Every text the big screen shows that is not the recipe's own, already in the app's language:
 * [stepLabel] "Step 2 of 5" (step, of; also on the pages of an own text), [more] "And 4 more"
 * (plural as the language wants), [hint] "Move between steps on your phone.", the two "made by AI"
 * captions, "Ingredients" and "Tip" (the receiver upper-cases the section labels itself, as the
 * second screen does). [touchHint] "Tap or swipe to move between steps." is the overview's hint on
 * a screen that can be touched (a smart display such as a Nest Hub, where the receiver draws its own
 * Previous and Next); the receiver falls back to [hint] without it, and on every other screen.
 */
class CastWireTexts(
    val ingredients: String,
    val tip: String,
    val hint: String,
    val dishCaption: String,
    val stepCaption: String,
    val stepLabel: (step: Int, of: Int) -> String,
    val more: (count: Int) -> String,
    val touchHint: String? = null
)

/**
 * The pictures the phone has for the deck: [dish] the overview's picture ([dishMadeByAi] false for
 * the person's or an imported photo, which get no caption) and [steps] the 0-based indexes of steps
 * with an AI picture. Only numbered decks show step pictures, as on the second screen.
 */
data class CastWirePictures(
    val dish: Boolean = false,
    val dishMadeByAi: Boolean = true,
    val steps: Set<Int> = emptySet()
)

/**
 * The messages that put [deck] on the receiver at [page] (kept on the deck): the "deck" message,
 * then, only when the steps don't all fit in it, "steps" messages with the rest in order. [deckId]
 * names this deck's content and pictures: a sender resends the same id when only the page, theme or
 * texts changed (the receiver keeps the pictures it has), and a new id when the recipe or its
 * pictures changed. [language] is a BCP 47 tag for the page's lang attribute. [facts] are the
 * overview's facts ("15 min", "2 servings"), joined with " · " by the receiver.
 */
fun castDeckMessages(
    deckId: String,
    deck: CastDeck,
    page: Int,
    dark: Boolean,
    language: String,
    facts: List<String>,
    texts: CastWireTexts,
    pictures: CastWirePictures = CastWirePictures()
): List<String> {
    val overview = castOverviewIngredients(deck)
    val side = castSideIngredients(deck)
    // Only what some page lists; the rest is counted in "more".
    val sent = deck.ingredients.take(maxOf(overview.shown.size, side.shown.size))
    val lastIndex = deck.steps.lastIndex
    val steps = deck.steps.mapIndexed { index, text ->
        val picture = if (deck.numbered && index in pictures.steps) {
            CastJson.obj("id" to castStepPictureId(index), "caption" to castCut(texts.stepCaption, CAST_LABEL_MAX_CHARS))
        } else {
            null
        }
        val tip = if (index == lastIndex) deck.tip?.let { castCut(it, CAST_STEP_MAX_CHARS) } else null
        CastJson.obj(
            "label" to castCut(texts.stepLabel(index + 1, deck.steps.size), CAST_LABEL_MAX_CHARS),
            "text" to castCut(text, CAST_STEP_MAX_CHARS),
            "picture" to picture,
            "tip" to tip
        )
    }
    fun moreOf(count: Int): String? = if (count > 0) castCut(texts.more(count), CAST_LABEL_MAX_CHARS) else null
    val dish = if (pictures.dish) {
        CastJson.obj(
            "id" to CAST_DISH_PICTURE_ID,
            "caption" to if (pictures.dishMadeByAi) castCut(texts.dishCaption, CAST_LABEL_MAX_CHARS) else null
        )
    } else {
        null
    }
    fun deckWith(count: Int): String = CastJson.obj(
        "v" to CAST_PROTOCOL_VERSION,
        "t" to "deck",
        "deck" to deckId,
        "page" to castPageIn(page, deck),
        "theme" to if (dark) "dark" else "light",
        "lang" to language,
        "title" to castCut(deck.title, CAST_TITLE_MAX_CHARS),
        "facts" to facts.take(CAST_FACTS_MAX).map { castCut(it, CAST_LABEL_MAX_CHARS) },
        "labels" to CastJson.obj(
            "ingredients" to castCut(texts.ingredients, CAST_LABEL_MAX_CHARS),
            "tip" to castCut(texts.tip, CAST_LABEL_MAX_CHARS),
            "hint" to if (deck.steps.isNotEmpty()) castCut(texts.hint, CAST_LABEL_MAX_CHARS) else null,
            "touchHint" to if (deck.steps.isNotEmpty()) texts.touchHint?.let { castCut(it, CAST_LABEL_MAX_CHARS) } else null
        ),
        "ingredients" to sent.map {
            CastJson.obj(
                "amount" to castCut(it.amount, CAST_AMOUNT_MAX_CHARS),
                "name" to castCut(it.name, CAST_NAME_MAX_CHARS),
                "atHome" to it.atHome
            )
        },
        "overview" to CastJson.obj("count" to overview.shown.size, "more" to moreOf(overview.more)),
        "side" to CastJson.obj("count" to side.shown.size, "more" to moreOf(side.more)),
        "picture" to dish,
        "numbered" to deck.numbered,
        "stepCount" to steps.size,
        "steps" to steps.take(count)
    ).json

    // As many steps as fit in the deck message, the rest in "steps" messages packed in order.
    var inDeck = steps.size
    var first = deckWith(inDeck)
    while (inDeck > 0 && castJsonBytes(first) > CAST_MESSAGE_MAX_BYTES) {
        inDeck--
        first = deckWith(inDeck)
    }
    val messages = mutableListOf(first)
    var from = inDeck
    while (from < steps.size) {
        val start = from
        fun stepsMessage(end: Int): String = CastJson.obj(
            "v" to CAST_PROTOCOL_VERSION,
            "t" to "steps",
            "deck" to deckId,
            "from" to start,
            "steps" to steps.subList(start, end)
        ).json
        var end = start + 1
        while (end < steps.size && castJsonBytes(stepsMessage(end + 1)) <= CAST_MESSAGE_MAX_BYTES) end++
        messages += stepsMessage(end)
        from = end
    }
    return messages
}

/** Shows [page] of the deck [deckId]; the sender keeps it on the deck ([castPageIn]). */
fun castPageMessage(deckId: String, page: Int): String =
    CastJson.obj("v" to CAST_PROTOCOL_VERSION, "t" to "page", "deck" to deckId, "page" to page).json

/** Ends the showing: the receiver drops the recipe and its pictures. The sender then ends the session. */
fun castStopMessage(): String = CastJson.obj("v" to CAST_PROTOCOL_VERSION, "t" to "stop").json

/** Says picture [pictureId] of [deckId] won't come (too large, over the budget, unreadable): the page is laid out without it. */
fun castNoPictureMessage(deckId: String, pictureId: String): String =
    CastJson.obj("v" to CAST_PROTOCOL_VERSION, "t" to "noPicture", "deck" to deckId, "id" to pictureId).json

/**
 * Picture [pictureId] of [deckId] ([jpeg], already downsized by [CAST_PICTURE_SIZES]) as "picture"
 * messages: its standard base64 (padding, no line breaks) in parts of [CAST_PICTURE_PART_CHARS],
 * to be sent in order. The receiver shows it once every part is there and they decode to
 * [jpeg]'s size.
 */
fun castPictureMessages(deckId: String, pictureId: String, jpeg: ByteArray): List<String> {
    val data = importBase64(jpeg)
    val parts = maxOf(1, (data.length + CAST_PICTURE_PART_CHARS - 1) / CAST_PICTURE_PART_CHARS)
    return List(parts) { part ->
        CastJson.obj(
            "v" to CAST_PROTOCOL_VERSION,
            "t" to "picture",
            "deck" to deckId,
            "id" to pictureId,
            "type" to CAST_PICTURE_TYPE,
            "bytes" to jpeg.size,
            "part" to part,
            "parts" to parts,
            "data" to data.substring(part * CAST_PICTURE_PART_CHARS, minOf(data.length, (part + 1) * CAST_PICTURE_PART_CHARS))
        ).json
    }
}

/** The ids of the pictures a deck with [pictures] names, in the order they are sent: the overview's, then steps by index. */
fun castPictureOrder(deck: CastDeck, pictures: CastWirePictures): List<String> =
    listOfNotNull(CAST_DISH_PICTURE_ID.takeIf { pictures.dish }) +
        if (deck.numbered) pictures.steps.filter { it in deck.steps.indices }.sorted().map(::castStepPictureId) else emptyList()

/**
 * Which pictures to send, in [castPictureOrder]'s order: [sizes] gives each id's bytes after
 * downsizing (null when it couldn't be read or made small enough); a picture is taken while it is
 * at most [CAST_PICTURE_MAX_BYTES], fewer than [CAST_PICTURES_MAX] are taken and the total stays
 * within [CAST_PICTURES_MAX_TOTAL_BYTES] (a later, smaller one can still fit). Every other id gets
 * [castNoPictureMessage].
 */
fun castPicturePlan(sizes: List<Pair<String, Int?>>): List<String> {
    val taken = mutableListOf<String>()
    var total = 0
    for ((id, size) in sizes) {
        if (size == null || size <= 0 || size > CAST_PICTURE_MAX_BYTES) continue
        if (taken.size >= CAST_PICTURES_MAX || total + size > CAST_PICTURES_MAX_TOTAL_BYTES) continue
        taken += id
        total += size
    }
    return taken
}

/** What the receiver says to the sender. */
sealed interface CastReceiverMessage {
    /** Sent when a sender connects: the protocol versions it reads. */
    data class Ready(val versions: List<Int>) : CastReceiverMessage

    /** The receiver has no deck [deckId] (it was reloaded, or a message came for another deck): send the deck again, then its pictures. */
    data class Need(val deckId: String?) : CastReceiverMessage

    /**
     * The receiver shows [page] of deck [deckId]: it moved by itself (touch on the screen, a remote's
     * key), another phone moved it, or it answers one of this sender's own "page" messages (one answer
     * each, with the page it really shows). The sender takes it as its page (bar, framed step, the
     * page kept on the deck) and never sends it back; while some of its own "page" messages are still
     * unanswered it waits for their answers instead (cast-receiver/PROTOCOL.md, "Moving between pages").
     * A [deckId] other than the sender's deck is ignored.
     */
    data class Page(val deckId: String, val page: Int) : CastReceiverMessage
}

/** [text] from the receiver, or null when it is not one we read (another type, not JSON): ignore it. */
fun castReceiverMessageOf(text: String): CastReceiverMessage? {
    val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
    fun string(key: String): String? = (root[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    return when (string("t")) {
        "ready" -> CastReceiverMessage.Ready(
            (root["versions"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.intOrNull }
        )
        "need" -> CastReceiverMessage.Need(string("deck"))
        "page" -> {
            val deck = string("deck")
            val page = (root["page"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
            if (deck != null && page != null && page >= 0) CastReceiverMessage.Page(deck, page) else null
        }
        else -> null
    }
}

/** The size of [message] on the wire, in UTF-8 bytes. */
fun castJsonBytes(message: String): Int = message.encodeToByteArray().size

/** [text] cut to at most [max] Unicode code points, never inside a surrogate pair. */
internal fun castCut(text: String, max: Int): String {
    var points = 0
    var index = 0
    while (index < text.length) {
        if (points == max) return text.substring(0, index)
        index += if (text[index].isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate()) 2 else 1
        points++
    }
    return text
}

/**
 * The wire's one JSON writer, so both platforms write the same characters: objects keep their keys
 * in the order given, nothing is indented, numbers are integers, and a string escapes only the
 * quote, the backslash and U+0000 to U+001F (b, t, n, f and r by letter, the others as a
 * lower-case six-character u00xx escape); everything else is written as itself.
 */
object CastJson {
    /** JSON already written. */
    class Raw(val json: String)

    fun obj(vararg entries: Pair<String, Any?>): Raw = Raw(
        entries.joinToString(",", "{", "}") { (key, value) -> string(key) + ":" + value(value) }
    )

    private fun value(value: Any?): String = when (value) {
        null -> "null"
        is Raw -> value.json
        is String -> string(value)
        is Boolean -> value.toString()
        is Int -> value.toString()
        is List<*> -> value.joinToString(",", "[", "]") { value(it) }
        else -> error("CastJson: unsupported value")
    }

    private const val HEX = "0123456789abcdef"

    fun string(text: String): String = buildString(text.length + 2) {
        append('"')
        for (c in text) {
            when {
                c == '"' -> append('\\').append('"')
                c == '\\' -> append('\\').append('\\')
                c == '\b' -> append('\\').append('b')
                c == '\t' -> append('\\').append('t')
                c == '\n' -> append('\\').append('n')
                c.code == 12 -> append('\\').append('f')
                c == '\r' -> append('\\').append('r')
                c.code < 32 -> append('\\').append("u00").append(HEX[c.code shr 4]).append(HEX[c.code and 15])
                else -> append(c)
            }
        }
        append('"')
    }
}
