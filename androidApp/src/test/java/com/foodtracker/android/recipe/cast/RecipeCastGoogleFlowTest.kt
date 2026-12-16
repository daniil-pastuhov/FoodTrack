package com.foodtracker.android.recipe.cast

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.github.takahirom.roborazzi.RoborazziActivity
import com.github.takahirom.roborazzi.registerRoborazziActivityToRobolectricIfNeeded
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.foodtracker.android.ui.screens.CastControlBar
import com.foodtracker.android.ui.screens.CastPictures
import com.foodtracker.android.ui.screens.castActionOf
import com.foodtracker.android.ui.screens.rememberRecipeCast
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.recipe.CastDeck
import com.foodtracker.recipe.CastIngredient
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import org.junit.Assert.assertFalse
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The recipe page with Google Cast on a fake backend: the button, the chooser, the bar naming the
 *  device, Previous / Next, Stop ending the session; discovery only while the page is there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecipeCastGoogleFlowTest {

    private val compose = createAndroidComposeRule<RoborazziActivity>()

    @get:org.junit.Rule
    val rules: TestRule = RuleChain
        .outerRule(object : TestWatcher() {
            override fun starting(description: Description) = registerRoborazziActivityToRobolectricIfNeeded()
        })
        .around(compose)

    private val tv = CastDevice("tv", "Living room TV")

    private class FakeBackend(devices: List<CastDevice>) : GoogleCastBackend {
        override val devices = MutableStateFlow(devices)
        override val link = MutableStateFlow<CastLink>(CastLink.Idle)
        val modes = mutableListOf<CastDiscovery>()
        val sent = mutableListOf<String>()
        val connects = mutableListOf<CastDevice>()
        var ends = 0
        var listener: ((String) -> Unit)? = null
        override fun discover(owner: Any, mode: CastDiscovery) { modes += mode }
        override fun connect(device: CastDevice) { connects += device; link.value = CastLink.Connecting(device) }
        override fun send(message: String) { sent += message }
        override fun setReceiver(onMessage: ((String) -> Unit)?) { listener = onMessage }
        override fun end() { ends++; link.value = CastLink.Idle }
        override fun clearFailure() { if (link.value is CastLink.Failed) link.value = CastLink.Idle }
    }

    private val deck = CastDeck(
        title = "Eggs on toast",
        ingredients = listOf(CastIngredient("2", "Eggs", true)),
        steps = listOf("Toast the bread.", "Fry the eggs."),
        tip = null
    )

    @After
    fun tearDown() {
        GoogleCast.resetForTests()
    }

    /** Stands in for the system's permission prompt: records what was asked and answers at once. */
    private class FakePrompt(val answer: () -> Boolean) : ActivityResultRegistry() {
        val asked = mutableListOf<Any?>()
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            asked += input
            dispatchResult(requestCode, answer())
        }
    }

    private fun page(fake: FakeBackend) {
        GoogleCast.stateOverride = GoogleCastState.ON
        GoogleCast.override = fake
        content(null)
    }

    private fun content(prompt: FakePrompt?) {
        compose.setContent {
            LarderTheme {
                val owner = prompt?.let { p -> object : ActivityResultRegistryOwner { override val activityResultRegistry: ActivityResultRegistry = p } }
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides (owner ?: LocalActivityResultRegistryOwner.current!!)) {
                    val cast = rememberRecipeCast(deck, CastPictures(), listOf("15 min"))
                    Column {
                        castActionOf(cast)?.invoke()
                        cast.page?.let { CastControlBar(it, cast.lastPage, cast.previous, cast.next, cast.stop, deviceName = cast.deviceName) }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    /** Android 17+ without ACCESS_LOCAL_NETWORK; [made] counts the backends made (CastContext). */
    private var made = 0

    private fun needsPermission(fake: FakeBackend, answer: () -> Boolean): FakePrompt {
        GoogleCast.stateOverride = GoogleCastState.NEEDS_PERMISSION
        GoogleCast.factory = { made++; fake }
        val prompt = FakePrompt(answer)
        content(prompt)
        return prompt
    }

    private val offLine = "The Nearby devices permission is off, so this phone can't find TVs or screens. You can turn it on in Settings."

    @Test
    fun android17AsksOnTheTapAndAGrantOpensTheChooserSearching() {
        val fake = FakeBackend(listOf(tv))
        val prompt = needsPermission(fake) { GoogleCast.stateOverride = GoogleCastState.ON; true }
        // The button is there before any device can be found; nothing of Cast has started.
        assertTrue(prompt.asked.isEmpty())
        assertEquals(0, made)
        assertTrue(fake.modes.isEmpty())
        compose.onNodeWithText("Show on the big screen").performClick()
        compose.waitForIdle()
        assertEquals(listOf<Any?>(ACCESS_LOCAL_NETWORK), prompt.asked)
        assertEquals(1, made)
        assertEquals(CastDiscovery.CHOOSER, fake.modes.last())
        compose.onNodeWithText("Choose a screen").assertExists()
        compose.onNodeWithText("Living room TV").assertExists()
        compose.onNodeWithText(offLine).assertDoesNotExist()
    }

    @Test
    fun android17RefusedSaysSoWithOpenSettingsAndStartsNothing() {
        val fake = FakeBackend(listOf(tv))
        val prompt = needsPermission(fake) { false }
        compose.onNodeWithText("Show on the big screen").performClick()
        compose.waitForIdle()
        assertEquals(1, prompt.asked.size)
        compose.onNodeWithText(offLine).assertExists()
        compose.onNodeWithText("Open settings").assertExists()
        assertEquals(0, made)
        assertTrue(fake.modes.isEmpty())

        // Turned on in Settings, back in the app: the same chooser now searches.
        GoogleCast.stateOverride = GoogleCastState.ON
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertEquals(1, made)
        compose.onNodeWithText(offLine).assertDoesNotExist()
    }

    @Test
    fun alreadyGrantedAsksNothing() {
        val fake = FakeBackend(listOf(tv))
        GoogleCast.stateOverride = GoogleCastState.ON
        GoogleCast.factory = { made++; fake }
        val prompt = FakePrompt { error("not asked") }
        content(prompt)
        compose.onNodeWithText("Show on the big screen").performClick()
        compose.waitForIdle()
        assertTrue(prompt.asked.isEmpty())
        compose.onNodeWithText("Living room TV").assertExists()
    }

    @Test
    fun withoutThePermissionNoBackendIsMade() {
        GoogleCast.stateOverride = GoogleCastState.NEEDS_PERMISSION
        GoogleCast.factory = { made++; FakeBackend(emptyList()) }
        assertNull(GoogleCast.backend(ApplicationProvider.getApplicationContext()))
        GoogleCast.stateOverride = GoogleCastState.OFF
        assertNull(GoogleCast.backend(ApplicationProvider.getApplicationContext()))
        assertEquals(0, made)
    }

    private fun type(message: String) = Regex("\"t\":\"(\\w+)\"").find(message)!!.groupValues[1]

    @Test
    fun noDeviceNoButton() {
        val fake = FakeBackend(emptyList())
        page(fake)
        compose.onNodeWithText("Show on the big screen").assertDoesNotExist()
        assertEquals(CastDiscovery.PAGE, fake.modes.last())
    }

    @Test
    fun chooseShowMoveAndStop() {
        val fake = FakeBackend(listOf(tv))
        page(fake)
        compose.onNodeWithText("Show on the big screen").performClick()
        compose.waitForIdle()
        assertEquals(CastDiscovery.CHOOSER, fake.modes.last())
        // One device: still chosen by the person, never connected by itself.
        assertTrue(fake.connects.isEmpty())
        compose.onNodeWithText("Living room TV").performClick()
        compose.waitForIdle()
        assertEquals(listOf(tv), fake.connects)
        compose.onNodeWithText("Connecting to Living room TV…").assertExists()

        fake.link.value = CastLink.Connected(tv, 1)
        compose.waitForIdle()
        compose.onNodeWithText("On Living room TV").assertExists()
        assertEquals("deck", type(fake.sent.first()))
        assertEquals(CastDiscovery.OFF, fake.modes.last())

        compose.onNodeWithText("Next").performClick()
        compose.waitForIdle()
        assertTrue(fake.sent.last().contains("\"t\":\"page\""))
        assertTrue(fake.sent.last().contains("\"page\":1"))

        compose.onNodeWithText("Stop").performClick()
        compose.waitForIdle()
        assertEquals("""{"v":1,"t":"stop"}""", fake.sent.last())
        assertEquals(1, fake.ends)
        compose.onNodeWithText("On Living room TV").assertDoesNotExist()
    }

    @Test
    fun aFailedConnectionIsSaidInTheChooser() {
        val fake = FakeBackend(listOf(tv))
        page(fake)
        compose.onNodeWithText("Show on the big screen").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Living room TV").performClick()
        compose.waitForIdle()
        fake.link.value = CastLink.Failed(tv)
        compose.waitForIdle()
        compose.onNodeWithText("Couldn't connect to Living room TV.").assertExists()
        assertTrue(fake.sent.isEmpty())
    }

    @Test
    fun theDeviceGoingEndsTheShowing() {
        val fake = FakeBackend(listOf(tv))
        page(fake)
        compose.onNodeWithText("Show on the big screen").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Living room TV").performClick()
        compose.waitForIdle()
        fake.link.value = CastLink.Connected(tv, 1)
        compose.waitForIdle()
        compose.onNodeWithText("On Living room TV").assertExists()
        fake.link.value = CastLink.Idle
        compose.waitForIdle()
        compose.onNodeWithText("On Living room TV").assertDoesNotExist()
        compose.onNodeWithText("Show on the big screen").assertExists()
    }

    @Test
    fun aMoveOnTheScreenMovesTheBarAndSendsNothing() {
        val fake = FakeBackend(listOf(tv))
        page(fake)
        compose.onNodeWithText("Show on the big screen").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Living room TV").performClick()
        compose.waitForIdle()
        fake.link.value = CastLink.Connected(tv, 1)
        compose.waitForIdle()
        compose.onNodeWithText("Ingredients").assertExists()
        val deckId = Regex("\"deck\":\"([^\"]+)\"").find(fake.sent.first())!!.groupValues[1]
        val before = fake.sent.size
        compose.runOnUiThread { fake.listener!!.invoke("""{"v":1,"t":"page","deck":"$deckId","page":2}""") }
        compose.waitForIdle()
        compose.onNodeWithText("Step 2 of 2").assertExists()
        assertEquals(before, fake.sent.size)
        // Previous on the phone goes on from the screen's page.
        compose.onNodeWithText("Previous").performClick()
        compose.waitForIdle()
        assertTrue(fake.sent.last().contains("\"page\":1"))
    }

    @Test
    fun aReconnectResendsTheDeck() {
        val fake = FakeBackend(listOf(tv))
        page(fake)
        compose.onNodeWithText("Show on the big screen").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Living room TV").performClick()
        compose.waitForIdle()
        fake.link.value = CastLink.Connected(tv, 1)
        compose.waitForIdle()
        val first = fake.sent.size
        fake.link.value = CastLink.Connecting(tv)
        compose.waitForIdle()
        fake.link.value = CastLink.Connected(tv, 2)
        compose.waitForIdle()
        assertEquals(listOf("deck"), fake.sent.drop(first).map(::type))
        compose.onNodeWithText("On Living room TV").assertExists()
    }

    private fun showOnTv(fake: FakeBackend) {
        page(fake)
        compose.onNodeWithText("Show on the big screen").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Living room TV").performClick()
        compose.waitForIdle()
        fake.link.value = CastLink.Connected(tv, 1)
        compose.waitForIdle()
        compose.onNodeWithText("On Living room TV").assertExists()
    }

    @Test
    fun theShowingGoesOnWhileThePhonesScreenIsOff() {
        val fake = FakeBackend(listOf(tv))
        showOnTv(fake)
        // The screen turned off (or another app came up): the activity stops, the session stays.
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.waitForIdle()
        assertEquals(0, fake.ends)
        assertTrue(fake.sent.none { type(it) == "stop" })
        // A drop while it was off, resumed by the framework: everything again, then back on screen.
        fake.link.value = CastLink.Connecting(tv)
        fake.link.value = CastLink.Connected(tv, 2)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        compose.onNodeWithText("On Living room TV").assertExists()
        assertEquals("deck", type(fake.sent.last { type(it) != "page" }))
        compose.onNodeWithText("Next").performClick()
        compose.waitForIdle()
        assertTrue(fake.sent.last().contains("\"page\":1"))
    }

    @Test
    fun theSessionEndingWhileTheScreenIsOffEndsTheShowing() {
        val fake = FakeBackend(listOf(tv))
        showOnTv(fake)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        fake.link.value = CastLink.Idle
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        compose.onNodeWithText("On Living room TV").assertDoesNotExist()
    }

    @Test
    fun theScreenStaysOnWhileARecipePageIsThere() {
        GoogleCast.stateOverride = GoogleCastState.OFF
        var view: View? = null
        var pages by mutableStateOf(2)
        compose.setContent {
            LarderTheme {
                view = LocalView.current
                // Two pages at once, as in a transition: the first one going doesn't turn it off.
                if (pages >= 1) rememberRecipeCast(deck, CastPictures(), emptyList())
                if (pages >= 2) rememberRecipeCast(null, CastPictures(), emptyList())
            }
        }
        compose.waitForIdle()
        assertTrue(view!!.keepScreenOn)
        pages = 1
        compose.waitForIdle()
        assertTrue(view!!.keepScreenOn)
        pages = 0
        compose.waitForIdle()
        assertFalse(view!!.keepScreenOn)
    }
}
