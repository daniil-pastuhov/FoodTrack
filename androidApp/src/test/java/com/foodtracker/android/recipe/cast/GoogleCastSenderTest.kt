package com.foodtracker.android.recipe.cast

import com.foodtracker.recipe.CAST_PICTURE_MAX_BYTES
import com.foodtracker.recipe.CastDeck
import com.foodtracker.recipe.CastIngredient
import com.foodtracker.recipe.CastWirePictures
import com.foodtracker.recipe.CastWireTexts
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What goes on the Cast channel and when (cast-receiver/PROTOCOL.md), without Play services. */
class GoogleCastSenderTest {

    private val texts = CastWireTexts(
        ingredients = "Ingredients",
        tip = "Tip",
        hint = "Move between steps on your phone.",
        dishCaption = "Picture made by AI",
        stepCaption = "Picture of this step made by AI",
        stepLabel = { step, of -> "Step $step of $of" },
        more = { "And $it more" }
    )

    private val deck = CastDeck(
        title = "Eggs on toast",
        ingredients = listOf(CastIngredient("2", "Eggs", true), CastIngredient("1 slice", "Bread", false)),
        steps = listOf("Toast the bread.", "Fry the eggs.", "Serve."),
        tip = "Use day-old bread."
    )

    private val pictures = CastWirePictures(dish = true, steps = setOf(1))

    private fun show(page: Int = 0, dark: Boolean = false, language: String = "en-GB", deck: CastDeck = this.deck, key: Any? = "files-1") =
        CastShow(deck, page, dark, language, listOf("15 min"), texts, pictures, key)

    private class Run(scope: TestScope, sizes: Map<String, Int?> = mapOf("dish" to 50_000, "step-1" to 20_000)) {
        val sent = mutableListOf<String>()
        val loads = mutableListOf<String>()
        var incompatible = 0
        val sender = GoogleCastSender(
            scope = scope,
            send = { sent += it },
            loadPicture = { id -> loads += id; sizes[id]?.let { ByteArray(it) { 7 } } },
            onIncompatible = { incompatible++ },
            idPrefix = "t"
        )
    }

    private fun type(message: String) = Regex("\"t\":\"(\\w+)\"").find(message)!!.groupValues[1]
    private fun deckOf(message: String) = Regex("\"deck\":\"([^\"]+)\"").find(message)?.groupValues?.get(1)
    private fun idOf(message: String) = Regex("\"id\":\"([^\"]+)\"").find(message)?.groupValues?.get(1)
    private fun types(messages: List<String>) = messages.map(::type)

    @Test
    fun nothingIsSentBeforeTheSessionConnects() = runTest {
        val run = Run(this)
        run.sender.update(show())
        run.sender.update(show(page = 2))
        advanceUntilIdle()
        assertEquals(emptyList<String>(), run.sent)
    }

    @Test
    fun deckFirstThenPicturesInOrder() = runTest {
        val run = Run(this)
        run.sender.connected()
        run.sender.update(show())
        // The text goes at once, before any picture is read.
        assertEquals(listOf("deck"), types(run.sent))
        advanceUntilIdle()
        assertEquals(listOf("deck", "picture", "picture", "picture"), types(run.sent))
        assertEquals(listOf("dish", "dish", "step-1"), run.sent.drop(1).map(::idOf))
        assertTrue(run.sent.all { deckOf(it) == "t-1" })
        assertTrue(run.sent[0].contains("\"page\":0"))
    }

    @Test
    fun aPictureThatCantBeMadeSmallEnoughIsNamedAsNotComing() = runTest {
        val run = Run(this, mapOf("dish" to null, "step-1" to CAST_PICTURE_MAX_BYTES + 1))
        run.sender.connected()
        run.sender.update(show())
        advanceUntilIdle()
        assertEquals(listOf("deck", "noPicture", "noPicture"), types(run.sent))
        assertEquals(listOf("dish", "step-1"), run.sent.drop(1).map(::idOf))
    }

    @Test
    fun aPageChangeSendsOnlyThePage() = runTest {
        val run = Run(this)
        run.sender.connected()
        run.sender.update(show())
        advanceUntilIdle()
        run.sent.clear()
        run.sender.update(show(page = 2))
        assertEquals(listOf("""{"v":1,"t":"page","deck":"t-1","page":2}"""), run.sent)
        // Past the last step is kept on the deck.
        run.sender.update(show(page = 9))
        assertEquals("""{"v":1,"t":"page","deck":"t-1","page":3}""", run.sent.last())
    }

    @Test
    fun aThemeOrLanguageChangeResendsTheDeckUnderTheSameId() = runTest {
        val run = Run(this)
        run.sender.connected()
        run.sender.update(show())
        advanceUntilIdle()
        run.sent.clear()
        run.sender.update(show(dark = true))
        advanceUntilIdle()
        assertEquals(listOf("deck"), types(run.sent))
        assertTrue(run.sent[0].contains("\"theme\":\"dark\""))
        assertEquals("t-1", deckOf(run.sent[0]))
        run.sender.update(show(dark = true, language = "ru"))
        advanceUntilIdle()
        assertEquals(listOf("deck", "deck"), types(run.sent))
        assertEquals(listOf("dish", "step-1"), run.loads)
    }

    @Test
    fun newContentTakesANewIdAndEverythingAgain() = runTest {
        val run = Run(this)
        run.sender.connected()
        run.sender.update(show())
        advanceUntilIdle()
        run.sent.clear()
        run.sender.update(show(deck = deck.copy(title = "Edited"), page = 1))
        advanceUntilIdle()
        assertEquals(listOf("deck", "picture", "picture", "picture"), types(run.sent))
        assertTrue(run.sent.all { deckOf(it) == "t-2" })
        assertTrue(run.sent[0].contains("\"page\":1"))
        run.sent.clear()
        run.sender.update(show(deck = deck.copy(title = "Edited"), page = 1, key = "files-2"))
        advanceUntilIdle()
        assertEquals("t-3", deckOf(run.sent[0]))
    }

    @Test
    fun needResendsDeckAndPicturesWithoutReadingThemAgain() = runTest {
        val run = Run(this)
        run.sender.connected()
        run.sender.update(show(page = 1))
        advanceUntilIdle()
        run.sent.clear()
        run.sender.onReceiverMessage("""{"v":1,"t":"need","deck":"t-1"}""")
        advanceUntilIdle()
        assertEquals(listOf("deck", "picture", "picture", "picture"), types(run.sent))
        assertTrue(run.sent[0].contains("\"page\":1"))
        run.sent.clear()
        run.sender.onReceiverMessage("""{"v":1,"t":"need","deck":null}""")
        advanceUntilIdle()
        assertEquals(4, run.sent.size)
        assertEquals(listOf("dish", "step-1"), run.loads)
    }

    @Test
    fun needForAnotherDeckAndUnknownMessagesAreIgnored() = runTest {
        val run = Run(this)
        run.sender.connected()
        run.sender.update(show())
        advanceUntilIdle()
        run.sent.clear()
        run.sender.onReceiverMessage("""{"v":1,"t":"need","deck":"someone-else"}""")
        run.sender.onReceiverMessage("""{"v":1,"t":"hello"}""")
        run.sender.onReceiverMessage("not json")
        advanceUntilIdle()
        assertEquals(emptyList<String>(), run.sent)
    }

    @Test
    fun readyResendsTheDeckOrSaysTheReceiverCantReadUs() = runTest {
        val run = Run(this)
        run.sender.connected()
        run.sender.update(show())
        advanceUntilIdle()
        run.sent.clear()
        run.sender.onReceiverMessage("""{"v":1,"t":"ready","versions":[1]}""")
        assertEquals(listOf("deck"), types(run.sent))
        assertEquals(0, run.incompatible)
        run.sender.onReceiverMessage("""{"v":2,"t":"ready","versions":[2]}""")
        assertEquals(1, run.incompatible)
    }

    @Test
    fun aReconnectSendsEverythingAgain() = runTest {
        val run = Run(this)
        run.sender.connected()
        run.sender.update(show(page = 2))
        advanceUntilIdle()
        run.sender.disconnected()
        run.sent.clear()
        run.sender.update(show(page = 3))
        assertEquals(emptyList<String>(), run.sent)
        run.sender.connected()
        advanceUntilIdle()
        assertEquals(listOf("deck", "picture", "picture", "picture"), types(run.sent))
        assertTrue(run.sent[0].contains("\"page\":3"))
    }

    @Test
    fun droppingMidPicturesSendsNoMore() = runTest {
        val run = Run(this)
        run.sender.connected()
        run.sender.update(show())
        run.sender.disconnected()
        advanceUntilIdle()
        assertEquals(listOf("deck"), types(run.sent))
    }

    @Test
    fun stopIsTheLastMessageAndTheNextShowingStartsAfresh() = runTest {
        val run = Run(this)
        run.sender.connected()
        run.sender.update(show())
        run.sender.stop()
        advanceUntilIdle()
        assertEquals(listOf("deck", "stop"), types(run.sent))
        assertEquals("""{"v":1,"t":"stop"}""", run.sent.last())
        run.sender.update(show(page = 1))
        run.sender.onReceiverMessage("""{"v":1,"t":"need","deck":null}""")
        advanceUntilIdle()
        assertEquals(2, run.sent.size)
        run.sender.connected()
        advanceUntilIdle()
        assertNotEquals("t-1", deckOf(run.sent[2]))
        assertEquals("deck", type(run.sent[2]))
    }

    @Test
    fun aLongRecipeIsSplitIntoStepsMessagesInOrder() = runTest {
        val run = Run(this, emptyMap())
        val long = deck.copy(steps = List(60) { "Step text ".repeat(150) + it })
        run.sender.connected()
        run.sender.update(CastShow(long, 0, false, "en-GB", emptyList(), texts))
        advanceUntilIdle()
        assertEquals("deck", type(run.sent[0]))
        assertTrue(run.sent.size > 1)
        assertTrue(run.sent.drop(1).all { type(it) == "steps" })
    }
}
