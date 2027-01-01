package com.foodtracker.android.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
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
import org.robolectric.annotation.GraphicsMode

/** At the largest text and display size (336dp wide, font scale 2) the add form's date and the
 *  settings' switches and rows wrap between words, never inside one. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], fontScale = 2f)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LargestTextTest {

    private val compose = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain
        .outerRule(object : TestWatcher() {
            override fun starting(description: Description) = registerRoborazziActivityToRobolectricIfNeeded()
        })
        .around(compose)

    @Test
    @Config(qualifiers = "en-rGB-w336dp-h748dp-640dpi")
    fun settingsInEnglish() = assertWholeWords { SettingsLargestTextPreview() }

    @Test
    @Config(qualifiers = "de-rDE-w336dp-h748dp-640dpi")
    fun settingsInGerman() = assertWholeWords { SettingsLargestTextPreview() }

    @Test
    @Config(qualifiers = "ru-rRU-w336dp-h748dp-640dpi")
    fun settingsInRussian() = assertWholeWords { SettingsLargestTextPreview() }

    @Test
    @Config(qualifiers = "de-rDE-w336dp-h748dp-640dpi")
    fun dateInGerman() = assertWholeWords { AddItemDateCardLargestTextPreview() }

    @Test
    @Config(qualifiers = "ru-rRU-w336dp-h748dp-640dpi")
    fun dateInRussian() = assertWholeWords { AddItemDateCardLargestTextPreview() }

    private fun assertWholeWords(content: @Composable () -> Unit) {
        compose.setContent(content)
        val layouts = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes()
            .flatMap { node ->
                mutableListOf<TextLayoutResult>().also { node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(it) }
            }
        assertTrue("no texts found", layouts.isNotEmpty())
        assertEquals(emptyList<String>(), layouts.mapNotNull(::brokenWord))
    }

    /** The text with "|" at its line ends when a line ends inside a word, else null. */
    private fun brokenWord(layout: TextLayoutResult): String? {
        val text = layout.layoutInput.text.text
        if (text in WIDER_THAN_THE_SCREEN) return null
        val ends = (0 until layout.lineCount - 1).map(layout::getLineEnd)
        if (ends.none { it in 1 until text.length && !text[it - 1].isWhitespace() && text[it - 1] != '-' }) return null
        return (listOf(0) + ends + text.length).zipWithNext { from, to -> text.substring(from, to) }.joinToString("|")
    }

    private companion object {
        /** Section titles of one word that has a line to itself and is still too long for it. */
        val WIDER_THAN_THE_SCREEN = setOf("Benachrichtigungen")
    }
}
