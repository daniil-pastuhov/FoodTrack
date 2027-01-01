package com.foodtracker.android.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.RoborazziActivity
import com.github.takahirom.roborazzi.registerRoborazziActivityToRobolectricIfNeeded
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The wide recipe form's right column: the actions at its foot while the form has room above
 *  them, else scrolling with it, so every option can be reached. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecipeWideFormTest {

    private val compose = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain
        .outerRule(object : TestWatcher() {
            override fun starting(description: Description) = registerRoborazziActivityToRobolectricIfNeeded()
        })
        .around(compose)

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    fun withLargeTextInALowWindowTheOptionsAndTheActionsScrollTogether() {
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent { RecipeTabTabletLargeTextPreview() }
        compose.onNodeWithText("More options").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Share prompt").performScrollTo().assertIsDisplayed()
        // One scroll: the actions' end moves the options out of view.
        compose.onNodeWithText("Buy sparks").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Difficulty").assertIsNotDisplayed()
    }

    @Test
    @Config(qualifiers = "w820dp-h1180dp-port-mdpi")
    fun withRoomTheActionsStayAtTheFoot() {
        compose.setContent { RecipeTabTabletPreview() }
        compose.onNodeWithText("Other ways").assertIsDisplayed()
        compose.onNodeWithText("Share prompt").assertIsDisplayed()
        compose.onNodeWithText("More options").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Share prompt").assertIsDisplayed()
    }

    @Test
    fun theRoomTheFormNeedsGrowsWithTheText() {
        assertTrue(actionsStayAtFoot(paneHeight = 560.dp, actionsHeight = 400.dp, fontScale = 1f))
        assertFalse(actionsStayAtFoot(paneHeight = 559.dp, actionsHeight = 400.dp, fontScale = 1f))
        assertFalse(actionsStayAtFoot(paneHeight = 560.dp, actionsHeight = 400.dp, fontScale = 1.5f))
        assertFalse(actionsStayAtFoot(paneHeight = 300.dp, actionsHeight = 400.dp, fontScale = 1f))
    }
}
