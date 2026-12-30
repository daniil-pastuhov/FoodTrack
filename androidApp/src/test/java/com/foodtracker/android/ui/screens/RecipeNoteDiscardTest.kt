package com.foodtracker.android.ui.screens

import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.recipe.OnDeviceAvailability
import com.foodtracker.recipe.OnDeviceRecipeModel
import com.foodtracker.recipe.RecipeConfig
import com.foodtracker.recipe.RecipeConfigRepository
import com.foodtracker.recipe.RecipeOptions
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.recipe.SavedRecipe
import com.foodtracker.recipe.SavedRecipeRepository
import com.foodtracker.recipe.TasteProfile
import com.foodtracker.viewmodel.PantryUiState
import com.github.takahirom.roborazzi.RoborazziActivity
import com.github.takahirom.roborazzi.registerRoborazziActivityToRobolectricIfNeeded
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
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

/** Leaving a saved recipe's page with a note typed and not saved asks first, by system Back and by
 *  the bar's arrow alike; with nothing to lose it leaves at once. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecipeNoteDiscardTest {

    private val compose = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain
        .outerRule(object : TestWatcher() {
            override fun starting(description: Description) = registerRoborazziActivityToRobolectricIfNeeded()
        })
        .around(compose)

    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val saved = FakeSaved()
    private var left = 0

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun systemBackAsksAndKeepEditingKeepsTheText() {
        open(note = null)
        startNote("Less salt")
        systemBack()
        assertEquals(0, left)
        compose.onNodeWithText("Discard changes?").assertExists()
        compose.onNodeWithText("Keep editing").performClick()
        compose.onNodeWithText("Discard changes?").assertDoesNotExist()
        compose.onNodeWithText("Less salt").assertExists()
        assertEquals(0, left)

        systemBack()
        compose.onNodeWithText("Discard changes").performClick()
        compose.waitForIdle()
        assertEquals(1, left)
        assertEquals(null, saved.rows.value.single().recipe!!.note)
    }

    @Test
    fun theBarsBackAsksToo() {
        open(note = "Less salt")
        startNote("Less salt, more pepper", button = "Edit note")
        barBack()
        assertEquals(0, left)
        compose.onNodeWithText("Discard changes?").assertExists()
    }

    @Test
    fun withNothingToLoseItLeavesAtOnce() {
        open(note = "Less salt")
        startNote("Less salt ", button = "Edit note") // Saved, it would be the same note.
        barBack()
        assertEquals(1, left)
        startNoteText("Other")
        compose.onNodeWithText("Cancel").performScrollTo().performClick()
        barBack()
        assertEquals(2, left)
        compose.onNodeWithText("Discard changes?").assertDoesNotExist()
    }

    @Test
    fun aSavedNoteIsNotAskedAbout() {
        open(note = null)
        startNote("Less salt")
        compose.onNodeWithText("Save note").performScrollTo().performClick()
        barBack()
        assertEquals(1, left)
        assertEquals("Less salt", saved.rows.value.single().recipe!!.note)
    }

    /** Opened by a tap, the editor is whole above the keyboard: the caret, Save and Cancel. */
    @Test
    @Config(qualifiers = "en-rGB-w393dp-h851dp-normal-long-notround-any-440dpi-keyshidden-nonav")
    fun openedTheEditorIsAboveTheKeyboard() = assertEditorAboveKeyboard(note = null, button = "Add a note")

    @Test
    @Config(qualifiers = "en-rGB-w393dp-h851dp-normal-long-notround-any-440dpi-keyshidden-nonav")
    fun aLongNotesEndIsAboveTheKeyboard() = assertEditorAboveKeyboard(note = "Less salt next time. ".repeat(40).trim(), button = "Edit note")

    /** No room for both on a phone on its side: the caret's line stays in view. */
    @Test
    @Config(qualifiers = "en-rGB-w851dp-h393dp-normal-long-notround-any-440dpi-keyshidden-nonav")
    fun onItsSideTheCaretIsAboveTheKeyboard() {
        open(note = "Less salt next time. ".repeat(40).trim())
        compose.onNodeWithText("Edit note").performScrollTo().performClick()
        compose.showKeyboard()
        compose.onNode(hasSetTextAction()).assertCaretAboveKeyboard(compose)
    }

    private fun assertEditorAboveKeyboard(note: String?, button: String) {
        open(note)
        compose.onNodeWithText(button).performScrollTo().performClick()
        compose.showKeyboard()
        compose.onNode(hasSetTextAction()).assertCaretAboveKeyboard(compose)
        listOf("Save note", "Cancel").forEach {
            val button = compose.onNodeWithText(it).fetchSemanticsNode()
            val bottom = button.positionInRoot.y + button.size.height
            assertTrue("$it ends at $bottom, keyboard from ${compose.keyboardTop()}", bottom <= compose.keyboardTop() + 1f)
        }
    }

    private fun open(note: String?) {
        saved.rows.value = listOf(SavedRecipe.of("r", previewNoteRecipe.copy(note = note), 1L))
        val holder = RecipeStateHolder(
            pantry = MutableStateFlow(PantryUiState(isLoading = false)),
            onDeviceModel = NoModel,
            savedRecipeRepository = saved,
            configRepository = FakeConfig(),
            coroutineScope = scope
        )
        compose.setContent {
            LarderTheme { RecipeResultScreen(stateHolder = holder, savedId = "r", onBack = { left++ }, onDelete = {}) }
        }
        compose.waitForIdle()
    }

    private fun startNote(text: String, button: String = "Add a note") {
        compose.onNodeWithText(button).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).assertIsFocused()
        startNoteText(text)
    }

    private fun startNoteText(text: String) {
        compose.onNode(hasSetTextAction()).performTextReplacement(text)
        compose.waitForIdle()
    }

    private fun systemBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun barBack() {
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
    }

    private class FakeSaved : SavedRecipeRepository {
        val rows = MutableStateFlow<List<SavedRecipe>>(emptyList())
        override fun getAllFlow() = rows
        override suspend fun save(recipe: SavedRecipe) {
            rows.value = rows.value.filterNot { it.id == recipe.id } + recipe
        }
        override suspend fun delete(id: String) = Unit
        override suspend fun setFavorite(id: String, favorite: Boolean) = Unit
        override suspend fun clearAll() = Unit
    }

    private class FakeConfig : RecipeConfigRepository {
        override fun get() = RecipeConfig()
        override fun save(config: RecipeConfig) = Unit
        override fun getOptions() = RecipeOptions()
        override fun saveOptions(options: RecipeOptions) = Unit
        override fun getTaste() = TasteProfile()
        override fun saveTaste(taste: TasteProfile) = Unit
        override fun getTasteQuiz(language: String): String? = null
        override fun saveTasteQuiz(language: String, json: String) = Unit
        override fun getTasteSeen(): List<String> = emptyList()
        override fun saveTasteSeen(seen: List<String>) = Unit
    }

    private object NoModel : OnDeviceRecipeModel {
        override suspend fun availability() = OnDeviceAvailability.UNSUPPORTED
        override fun supportsLanguage(languageCode: String) = false
        override suspend fun download() = false
        override suspend fun generate(prompt: String): String = error("not asked")
    }
}
