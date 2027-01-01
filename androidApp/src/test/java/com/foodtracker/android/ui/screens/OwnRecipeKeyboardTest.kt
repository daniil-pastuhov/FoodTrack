package com.foodtracker.android.ui.screens

import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.foodtracker.android.ui.theme.LarderTheme
import com.github.takahirom.roborazzi.RoborazziActivity
import com.github.takahirom.roborazzi.registerRoborazziActivityToRobolectricIfNeeded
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
import org.robolectric.annotation.GraphicsMode

/** "Write down my own" with the keyboard up: what is typed stays above it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rGB-w393dp-h851dp-normal-long-notround-any-440dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OwnRecipeKeyboardTest {

    private val compose = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain
        .outerRule(object : TestWatcher() {
            override fun starting(description: Description) = registerRoborazziActivityToRobolectricIfNeeded()
        })
        .around(compose)

    @Test
    fun theCaretStaysAboveTheKeyboardAsTheTextGrows() {
        open()
        val text = compose.onNode(hasSetTextAction() and hasContentDescription("The recipe, in your own words"))
        text.performClick()
        compose.showKeyboard()
        repeat(30) {
            text.performTextInput("Line $it\n")
            compose.waitForIdle()
            text.assertCaretAboveKeyboard(compose)
        }
    }

    @Test
    fun theAddedIngredientStaysAboveTheKeyboard() {
        open(text = "Boil the water. ".repeat(40))
        compose.onNodeWithText("Add").performScrollTo().performClick()
        val field = compose.onNode(hasSetTextAction() and hasContentDescription("An ingredient"))
        field.performScrollTo().performClick()
        compose.showKeyboard()
        field.assertCaretAboveKeyboard(compose)
    }

    /** A tap low in a text longer than the page: the keyboard would come up over that line. */
    @Test
    fun aTapInALongTextKeepsTheCaretInView() {
        open(text = "Boil the water.\n".repeat(100))
        val text = compose.onNode(hasSetTextAction() and hasContentDescription("The recipe, in your own words"))
        text.performTouchInput { click(Offset(centerX, 1_200f)) }
        text.assertIsFocused()
        compose.showKeyboard()
        text.assertCaretAboveKeyboard(compose)
    }

    private fun open(text: String = "") {
        var draft by mutableStateOf(OwnDraft(name = "Soup", text = text))
        compose.setContent {
            LarderTheme {
                OwnRecipeEditor(
                    draft = draft,
                    homeItems = emptyList(),
                    canTidy = false,
                    tidy = null,
                    bottom = 40.dp,
                    onBack = {},
                    onName = {},
                    onMeal = {},
                    onText = { draft = draft.copy(text = it) },
                    onEdits = {},
                    onTidy = {},
                    onSave = {}
                )
            }
        }
        compose.waitForIdle()
    }
}

/** The keyboard's height in the tests, the navigation bar's 24 dp included; lower on a phone on its side. */
private val AndroidComposeTestRule<*, RoborazziActivity>.keyboardPx: Int
    get() = if (activity.resources.configuration.screenHeightDp < 500) dp(230) else dp(320)

private fun AndroidComposeTestRule<*, RoborazziActivity>.dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()

/** Tells the content what the system does when the keyboard comes up. */
internal fun AndroidComposeTestRule<*, RoborazziActivity>.showKeyboard() {
    runOnUiThread {
        val content = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, dp(24)))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboardPx))
            .setVisible(WindowInsetsCompat.Type.ime(), true)
            .build()
        ViewCompat.dispatchApplyWindowInsets(content, insets)
    }
    waitForIdle()
}

/** The keyboard's top edge, in the content's pixels. */
internal fun AndroidComposeTestRule<*, RoborazziActivity>.keyboardTop(): Float =
    (activity.findViewById<ViewGroup>(android.R.id.content).height - keyboardPx).toFloat()

/** The caret's line is whole between the page's top and the keyboard. */
internal fun SemanticsNodeInteraction.assertCaretAboveKeyboard(compose: AndroidComposeTestRule<*, RoborazziActivity>) {
    val node = fetchSemanticsNode()
    val layouts = mutableListOf<TextLayoutResult>()
    compose.runOnIdle { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) }
    val caret = layouts.single().getCursorRect(node.config[SemanticsProperties.TextSelectionRange].end)
    val top = node.positionInRoot.y + caret.top
    val bottom = node.positionInRoot.y + caret.bottom
    assertTrue("caret at $top..$bottom, keyboard from ${compose.keyboardTop()}", top >= 0f && bottom <= compose.keyboardTop() + 1f)
}
