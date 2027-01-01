package com.foodtracker.android.ui.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.foodtracker.android.ui.theme.LarderTheme
import com.github.takahirom.roborazzi.RoborazziActivity
import com.github.takahirom.roborazzi.registerRoborazziActivityToRobolectricIfNeeded
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Time slider's track outside the chosen range is the design's outline-variant, so it is
 *  seen on its card. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecipeTimeSliderTest {

    private val compose = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain
        .outerRule(object : TestWatcher() {
            override fun starting(description: Description) = registerRoborazziActivityToRobolectricIfNeeded()
        })
        .around(compose)

    @Test
    fun theTrackIsSeenOnTheCardInLight() = assertTrackIsSeen()

    @Test
    @Config(qualifiers = "night")
    fun theTrackIsSeenOnTheCardInDark() = assertTrackIsSeen()

    private fun assertTrackIsSeen() {
        var track = Color.Unspecified
        var outlineVariant = Color.Unspecified
        var card = Color.Unspecified
        compose.setContent {
            LarderTheme {
                track = timeSliderColors().inactiveTrackColor
                outlineVariant = MaterialTheme.colorScheme.outlineVariant
                card = MaterialTheme.colorScheme.surface
            }
        }
        compose.waitForIdle()
        assertEquals(outlineVariant, track)
        assertNotEquals(card, track)
    }
}
