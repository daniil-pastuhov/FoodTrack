package com.foodtracker.android.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.recipe.RecipeUiState
import com.github.takahirom.roborazzi.RoborazziActivity
import com.github.takahirom.roborazzi.registerRoborazziActivityToRobolectricIfNeeded
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** "Describe what you want" on a small phone with the keyboard up: what is typed stays above it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rGB-w360dp-h640dp-normal-notlong-notround-any-440dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecipeWishKeyboardTest {

    private val compose = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain
        .outerRule(object : TestWatcher() {
            override fun starting(description: Description) = registerRoborazziActivityToRobolectricIfNeeded()
        })
        .around(compose)

    @Test
    fun theCaretStaysAboveTheKeyboardAsTheWishGrows() {
        var state by mutableStateOf(RecipeUiState(isLoading = false).forWishScreen())
        compose.setContent {
            LarderTheme {
                RecipeWishContent(state, 40.dp, {}, 0, { state = state.copy(wish = it) }, {}, RecipeTabActions())
            }
        }
        val wish = compose.onNode(hasSetTextAction() and hasContentDescription("What you'd like"))
        wish.performClick()
        compose.showKeyboard()
        repeat(20) {
            wish.performTextInput("Line $it\n")
            compose.waitForIdle()
            wish.assertCaretAboveKeyboard(compose)
        }
    }
}
