package com.foodtracker.android.ui.screens

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.foodtracker.android.ui.theme.LarderTheme
import com.github.takahirom.roborazzi.RoborazziActivity
import com.github.takahirom.roborazzi.registerRoborazziActivityToRobolectricIfNeeded
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A finger that starts on the Time slider and moves up or down scrolls the page and leaves the
 *  time alone; a sideways drag, a tap and TalkBack's adjust still set it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rGB-w393dp-h851dp-normal-long-notround-any-440dpi-keyshidden-nonav")
class RecipeTimeSliderScrollTest {

    private val compose = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain
        .outerRule(object : TestWatcher() {
            override fun starting(description: Description) = registerRoborazziActivityToRobolectricIfNeeded()
        })
        .around(compose)

    private val scroll = ScrollState(0)
    private var time by mutableStateOf<Pair<Int?, Int?>>(null to 30)
    private var stored = 0

    @Test
    fun aVerticalSwipeScrollsAndLeavesTheTime() {
        show(null to 30)
        swipe(x = 0.8f, dy = -150f)
        assertLeft(null to 30)
        assertTrue("the page scrolled", scroll.value > 0)
        swipe(x = 0.3f, dy = 100f)
        assertLeft(null to 30)
    }

    @Test
    fun aSlantedSwipeScrollsAndLeavesTheTime() {
        show(null to 30)
        swipe(x = 0.6f, dy = -150f, dx = 40f)
        assertLeft(null to 30)
        assertTrue("the page scrolled", scroll.value > 0)
    }

    /** Its first move passes the threshold both ways at once. */
    @Test
    fun aFastSlantedFlickLeavesTheTime() {
        show(null to 30)
        swipe(x = 0.6f, dy = -150f, dx = 60f, steps = 3)
        assertLeft(null to 30)
    }

    /** What it goes back to is the time as it is now, not as it was when the slider first showed. */
    @Test
    fun aFastSlantedFlickAfterAChangeLeavesTheNewTime() {
        show(null to 30)
        tap(60)
        swipe(x = 0.3f, dy = -150f, dx = 60f, steps = 3)
        assertEquals(null to 60, time)
        assertEquals(1, stored)
    }

    @Test
    fun aTouchThatStopsAFlingLeavesTheTime() {
        show(null to 30)
        compose.mainClock.autoAdvance = false
        slider {
            down(Offset(width * 0.8f, trackY))
            repeat(4) { moveBy(Offset(0f, -20.dp.toPx())) }
            up()
        }
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        assertTrue("still flinging", scroll.isScrollInProgress)
        slider { down(Offset(width * 0.8f, trackY)); up() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertLeft(null to 30)
    }

    @Test
    fun aSidewaysDragSetsTheTime() {
        show(null to 30)
        slider { dragFrom(xOf(30), Offset(xOf(60) - xOf(30), 4.dp.toPx())) }
        // Material leaves out the first few dp of a drag, so a step short of 60 is right.
        assertTrue("the longest time followed the finger: $time", time == (null to 55) || time == (null to 60))
        assertEquals(1, stored)
        assertEquals(0, scroll.value)
    }

    @Test
    fun aTapSetsTheTime() {
        show(null to 30)
        tap(60)
        assertEquals(null to 60, time)
    }

    /** The handles are where they were for the next touch: 65 is nearer to 60 than to 20. */
    @Test
    fun aTapAfterASwipeMovesTheNearerHandle() {
        show(20 to 60)
        swipe(x = 0.98f, dy = -60f)
        assertLeft(20 to 60)
        tap(65)
        assertEquals(20 to 65, time)
    }

    /** The same with both handles in one place, where the slider would keep the swipe's place. */
    @Test
    fun aTapAfterASwipeMovesTheUpperOfTwoHandlesInOnePlace() {
        show(30 to 30)
        swipe(x = 0.9f, dy = -60f)
        assertLeft(30 to 30)
        tap(50)
        assertEquals(30 to 50, time)
    }

    @Test
    fun talkBackSetsTheTimeAfterASwipe() {
        show(null to 30)
        swipe(x = 0.8f, dy = -100f)
        compose.onNodeWithContentDescription("Longest", substring = true, ignoreCase = true)
            .performSemanticsAction(SemanticsActions.SetProgress) { it(45f) }
        compose.waitForIdle()
        assertEquals(null to 45, time)
    }

    private fun show(start: Pair<Int?, Int?>) {
        time = start
        compose.setContent {
            LarderTheme {
                Column(Modifier.verticalScroll(scroll).padding(16.dp)) {
                    Spacer(Modifier.height(300.dp))
                    Box(Modifier.testTag("time")) {
                        TimeControl(time.first, time.second) { min, max ->
                            stored++
                            time = min to max
                        }
                    }
                    Spacer(Modifier.height(1500.dp))
                }
            }
        }
        compose.waitForIdle()
    }

    private fun assertLeft(expected: Pair<Int?, Int?>) {
        assertEquals(expected, time)
        assertEquals("nothing stored", 0, stored)
    }

    /** From [x] of the slider's width, moved by [dx] and [dy] dp. */
    private fun swipe(x: Float, dy: Float, dx: Float = 0f, steps: Int = 20) {
        slider { dragFrom(width * x, Offset(dx.dp.toPx(), dy.dp.toPx()), steps) }
    }

    private fun tap(minutes: Int) = slider { down(Offset(xOf(minutes), trackY)); up() }

    /** Touches given in the slider's own bounds. */
    private fun slider(block: SliderTouch.() -> Unit) {
        val box = compose.onNodeWithTag("time").fetchSemanticsNode().boundsInRoot
        val handle = compose.onNodeWithContentDescription("Longest", substring = true, ignoreCase = true)
            .fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("time").performTouchInput { SliderTouch(this, handle.center.y - box.top).block() }
        compose.waitForIdle()
    }

    private class SliderTouch(private val scope: TouchInjectionScope, val trackY: Float) : TouchInjectionScope by scope {
        override val width: Int get() = scope.width

        /** Where [minutes] sits between the ends of the track, 10 to 120. */
        fun xOf(minutes: Int): Float {
            val inset = 2.dp.toPx()
            return inset + (width - 2 * inset) * (minutes - 10) / 110f
        }

        fun dragFrom(x: Float, by: Offset, steps: Int = 20) {
            down(Offset(x, trackY))
            repeat(steps) { moveBy(by / steps.toFloat()) }
            // Held still before it is let go, so nothing flings on.
            repeat(10) { move(delayMillis = 20) }
            up()
        }
    }
}
