package com.foodtracker.android.recipe.cast

import com.foodtracker.recipe.CAST_PROTOCOL_VERSION
import com.foodtracker.recipe.CastDeck
import com.foodtracker.recipe.CastReceiverMessage
import com.foodtracker.recipe.CastWirePictures
import com.foodtracker.recipe.CastWireTexts
import com.foodtracker.recipe.castDeckMessages
import com.foodtracker.recipe.castNoPictureMessage
import com.foodtracker.recipe.castPageIn
import com.foodtracker.recipe.castPageMessage
import com.foodtracker.recipe.castPictureMessages
import com.foodtracker.recipe.castPictureOrder
import com.foodtracker.recipe.castPicturePlan
import com.foodtracker.recipe.castReceiverMessageOf
import com.foodtracker.recipe.castStopMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * What the phone shows on the Cast device: the deck at [page], in the app's [language] and the
 * phone's theme ([dark]), with [texts] from the app's strings. [pictureKey] names the picture
 * sources (files) behind [pictures]: a change to it, the deck or [pictures] is new content.
 */
data class CastShow(
    val deck: CastDeck,
    val page: Int,
    val dark: Boolean,
    val language: String,
    val facts: List<String>,
    val texts: CastWireTexts,
    val pictures: CastWirePictures = CastWirePictures(),
    val pictureKey: Any? = null
)

/**
 * The sending half of Google Cast, with no Cast SDK type (GoogleCastSenderTest runs it on the JVM):
 * what goes on the channel and when, as cast-receiver/PROTOCOL.md says.
 *
 * - [connected] (a session started or resumed): the deck messages, then the pictures in
 *   [castPictureOrder], each downsized by [loadPicture] (off the main thread; null when it can't
 *   be read or made small enough) and sent while [castPicturePlan] takes it, else "noPicture".
 *   Text first, so the recipe reads at once.
 * - [update]: new content (deck or pictures) gets a new deck id and everything again; a theme,
 *   language or facts change resends the deck under the same id (the receiver keeps its
 *   pictures); a page change sends "page".
 * - From the receiver: "need" for our deck (or none) resends deck and pictures; "ready" resends
 *   the deck (it may have come before we listened) unless it can't read our version, then
 *   [onIncompatible].
 * - [stop]: "stop", then nothing more until the next [connected].
 *
 * Main thread: [send] and [loadPicture]'s results are used on [scope]'s dispatcher.
 */
class GoogleCastSender(
    private val scope: CoroutineScope,
    private val send: (String) -> Unit,
    private val loadPicture: suspend (pictureId: String) -> ByteArray?,
    private val onIncompatible: () -> Unit = {},
    /** Deck ids start with it, so two phones or two runs never share one. */
    private val idPrefix: String = "a" + Random.nextInt(0, Int.MAX_VALUE).toString(36)
) {
    private var show: CastShow? = null
    private var deckId: String? = null
    private var decks = 0
    private var connected = false
    private var pictures: Job? = null

    /** Downsized pictures of the current deck id, so a "need" or a reconnect doesn't redo them. */
    private val cache = mutableMapOf<String, ByteArray?>()

    /** The deck id now in use, or null before any content. */
    val currentDeckId: String? get() = deckId

    fun update(next: CastShow) {
        val previous = show
        show = next
        val newContent = previous == null || previous.deck != next.deck || previous.pictures != next.pictures ||
            previous.pictureKey != next.pictureKey
        if (newContent) {
            decks++
            deckId = "$idPrefix-$decks"
            cache.clear()
        }
        if (!connected) return
        when {
            newContent -> sendAll()
            previous.dark != next.dark || previous.language != next.language || previous.facts != next.facts -> sendDeck()
            castPageIn(previous.page, previous.deck) != castPageIn(next.page, next.deck) ->
                deckId?.let { send(castPageMessage(it, castPageIn(next.page, next.deck))) }
        }
    }

    /** A session started or resumed: the receiver may have nothing (or a reloaded page). */
    fun connected() {
        connected = true
        sendAll()
    }

    /** The session dropped (suspended) or ended without [stop]: nothing more is sent. */
    fun disconnected() {
        connected = false
        pictures?.cancel()
    }

    fun onReceiverMessage(text: String) {
        when (val message = castReceiverMessageOf(text)) {
            is CastReceiverMessage.Ready ->
                if (CAST_PROTOCOL_VERSION !in message.versions) onIncompatible() else if (connected) sendDeck()
            is CastReceiverMessage.Need ->
                if (connected && (message.deckId == null || message.deckId == deckId)) sendAll()
            null -> Unit
        }
    }

    /** Stop on the phone (or the showing ending): "stop", before the session is ended. */
    fun stop() {
        if (connected) send(castStopMessage())
        connected = false
        pictures?.cancel()
        // The next showing starts afresh, with a new deck id.
        show = null
    }

    private fun sendDeck() {
        val current = show ?: return
        val id = deckId ?: return
        castDeckMessages(id, current.deck, current.page, current.dark, current.language, current.facts, current.texts, current.pictures)
            .forEach(send)
    }

    private fun sendAll() {
        val current = show ?: return
        val id = deckId ?: return
        sendDeck()
        pictures?.cancel()
        val order = castPictureOrder(current.deck, current.pictures)
        if (order.isEmpty()) return
        pictures = scope.launch {
            val sizes = mutableListOf<Pair<String, Int?>>()
            for (pictureId in order) {
                val bytes = if (cache.containsKey(pictureId)) cache[pictureId] else loadPicture(pictureId)
                if (!isActive || deckId != id || !connected) return@launch
                cache[pictureId] = bytes
                sizes += pictureId to bytes?.size
                // castPicturePlan decides in order, so a picture's place in it is known once it and
                // those before it are sized: each goes out as soon as it is ready.
                if (bytes != null && pictureId in castPicturePlan(sizes)) {
                    castPictureMessages(id, pictureId, bytes).forEach(send)
                } else {
                    send(castNoPictureMessage(id, pictureId))
                }
            }
        }
    }
}
