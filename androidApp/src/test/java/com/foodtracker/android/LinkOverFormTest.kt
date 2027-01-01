package com.foodtracker.android

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.foodtracker.android.di.appModule
import com.foodtracker.android.perf.FakeCategoryPreferenceRepository
import com.foodtracker.android.perf.FakeLocalProductRepository
import com.foodtracker.android.perf.FakePantryRepository
import com.foodtracker.android.perf.FakeProductNameRepository
import com.foodtracker.android.perf.FakeSettingsRepository
import com.foodtracker.android.perf.FakeShoppingListRepository
import com.foodtracker.android.perf.FakeShoppingSectionRepository
import com.foodtracker.android.perf.FakeStapleRepository
import com.foodtracker.model.AppSettings
import com.foodtracker.model.ShoppingListEntry
import com.foodtracker.recipe.NoRecipeAccount
import com.foodtracker.recipe.NotAvailableRecipeBackend
import com.foodtracker.recipe.NotAvailableRecipeStore
import com.foodtracker.recipe.OnDeviceAvailability
import com.foodtracker.recipe.OnDeviceRecipeModel
import com.foodtracker.recipe.OwnIngredientEdits
import com.foodtracker.recipe.RecipeAccount
import com.foodtracker.recipe.RecipeBackend
import com.foodtracker.recipe.RecipeStore
import com.foodtracker.recipe.SavedRecipe
import com.foodtracker.recipe.SavedRecipeRepository
import com.foodtracker.recipe.ownRecipeOf
import com.foodtracker.repository.PantryRepository
import com.foodtracker.viewmodel.PantryStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.coroutines.EmptyCoroutineContext

/** Shortcut, widget and notification taps reaching the real activity while its add form, an own
 *  recipe or a recipe's note is open. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rGB-w393dp-h851dp-normal-long-notround-any-440dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LinkOverFormTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    // Not an ActivityScenario: it knows its activity by the intent, which onNewIntent replaces.
    private lateinit var activity: ActivityController<MainActivity>
    private val shopping = FakeShoppingListRepository()
    private val recipes = Saved()

    @Before
    fun openTheAddForm() {
        val pantry = FakePantryRepository()
        startKoin {
            androidContext(context)
            // The app's own graph, with memory for the database and nothing that calls out.
            modules(appModule, module {
                single<PantryRepository> { pantry }
                single {
                    PantryStateHolder(
                        repository = pantry,
                        settingsRepository = FakeSettingsRepository(AppSettings(onboardingCompleted = true)),
                        shoppingListRepository = shopping,
                        productNameRepository = FakeProductNameRepository(),
                        localProductRepository = FakeLocalProductRepository(),
                        categoryPreferenceRepository = FakeCategoryPreferenceRepository(),
                        shoppingSectionRepository = FakeShoppingSectionRepository(entries = shopping),
                        stapleRepository = FakeStapleRepository(),
                        uncategorizedLabel = "Other",
                        coroutineScope = scope,
                        computationContext = EmptyCoroutineContext
                    )
                }
                single<SavedRecipeRepository> { recipes }
                single<OnDeviceRecipeModel> { NoModel }
                single<RecipeBackend> { NotAvailableRecipeBackend }
                single<RecipeStore> { NotAvailableRecipeStore }
                single<RecipeAccount> { NoRecipeAccount }
            })
        }
        activity = Robolectric.buildActivity(MainActivity::class.java, shortcut(MainActivity.SHORTCUT_ADD_ITEM)).setup()
        compose.waitForIdle()
        compose.onNodeWithText(SAVE, substring = true).assertIsDisplayed()
    }

    @After
    fun tearDown() {
        activity.pause().stop().destroy()
        stopKoin()
        scope.cancel()
    }

    @Test
    fun aFormWithChangesAsksAndKeepEditingDropsTheLink() {
        type("Oat milk")
        send(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText(QUESTION).assertIsDisplayed()

        compose.onNodeWithText("Keep editing").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(QUESTION).assertDoesNotExist()
        compose.onNodeWithText("Oat milk").assertExists()

        // Left later on, the form goes where it always did, not where the link pointed.
        activity.get().onBackPressedDispatcher.onBackPressed()
        compose.waitForIdle()
        compose.onNodeWithText("Discard changes").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(SAVE, substring = true).assertDoesNotExist()
        compose.onNodeWithText(SHOPPING_EMPTY).assertDoesNotExist()
    }

    @Test
    fun discardGoesWhereTheLinkPointed() {
        type("Oat milk")
        send(Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_SHOPPING_LIST, true))
        compose.onNodeWithText(SHOPPING_EMPTY).assertDoesNotExist()
        compose.onNodeWithText("Discard changes").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(SHOPPING_EMPTY).assertExists()
        compose.onNodeWithText(QUESTION).assertDoesNotExist()
    }

    @Test
    fun discardForAddItemOpensAnEmptyForm() {
        type("Oat milk")
        send(shortcut(MainActivity.SHORTCUT_ADD_ITEM))
        compose.onNodeWithText("Discard changes").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(SAVE, substring = true).assertIsDisplayed()
        compose.onNodeWithText("Oat milk").assertDoesNotExist()
        // Nothing typed in the new one: the next link just opens.
        send(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText(SHOPPING_EMPTY).assertExists()
    }

    @Test
    fun anUntouchedFormGoesAtOnce() {
        send(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText(QUESTION).assertDoesNotExist()
        compose.onNodeWithText(SHOPPING_EMPTY).assertExists()
    }

    @Test
    fun aFormRestoredByTheTapThatBroughtTheAppBackAsksFirst() {
        type("Oat milk")
        restoreWith(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText(QUESTION).assertIsDisplayed()
        compose.onNodeWithText("Oat milk").assertExists()

        compose.onNodeWithText("Discard changes").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(SHOPPING_EMPTY).assertExists()
    }

    @Test
    fun anUntouchedRestoredFormLetsTheLinkGoOn() {
        restoreWith(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText(QUESTION).assertDoesNotExist()
        compose.onNodeWithText(SHOPPING_EMPTY).assertExists()
    }

    @Test
    fun scanningAfterAShoppingEntrysFormStartsFromNothing() {
        // The camera refused earlier: the scanner offers "Type it in" at once.
        shadowOf(context.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.CAMERA, true)
        shopping.entriesFlow.value = listOf(
            ShoppingListEntry(id = "e", productName = "Oat milk", addedDate = LocalDate(2026, 12, 1))
        )
        send(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText("Oat milk").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(SAVE, substring = true).assertIsDisplayed()
        compose.onNodeWithText("Oat milk").assertExists()

        send(shortcut(MainActivity.SHORTCUT_SCAN))
        compose.onNodeWithText("Type it in").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(SAVE, substring = true).assertIsDisplayed()
        compose.onNodeWithText("Oat milk").assertDoesNotExist()
    }

    @Test
    fun anIntentToNoScreenAsksNothing() {
        type("Oat milk")
        send(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
        compose.onNodeWithText(QUESTION).assertDoesNotExist()
        compose.onNodeWithText("Oat milk").assertExists()
    }

    @Test
    fun anOwnRecipeAsksAndKeepEditingDropsTheLink() {
        openOwnRecipe()
        type("Pancakes")
        send(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText(QUESTION).assertIsDisplayed()
        compose.onNodeWithText("Keep editing").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Pancakes").assertExists()

        // Saved afterwards, it opens on its page, not where the link pointed.
        compose.onAllNodes(hasSetTextAction())[1].performTextInput("Flour and milk")
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        assertEquals("Pancakes", recipes.rows.value.single().title)
        compose.onNodeWithText(SHOPPING_EMPTY).assertDoesNotExist()
        // And with nothing unsaved the next link just opens.
        send(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText(QUESTION).assertDoesNotExist()
        compose.onNodeWithText(SHOPPING_EMPTY).assertExists()
    }

    @Test
    fun discardingAnOwnRecipeFollowsTheLatestLink() {
        openOwnRecipe()
        type("Pancakes")
        // Back has already asked when the links come: still one question.
        activity.get().onBackPressedDispatcher.onBackPressed()
        compose.waitForIdle()
        send(shortcut(MainActivity.SHORTCUT_ADD_ITEM))
        send(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText("Discard changes").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(SHOPPING_EMPTY).assertExists()
        compose.onNodeWithText(QUESTION).assertDoesNotExist()
        assertEquals(emptyList<SavedRecipe>(), recipes.rows.value)
    }

    @Test
    fun anEditedOwnRecipeAsksOnlyOnceChanged() {
        recipes.rows.value = listOf(SavedRecipe.of("r", ownRecipe, 1L))
        openRecipe()
        compose.onNodeWithContentDescription("Edit").performClick()
        compose.waitForIdle()
        type("Big ")
        send(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText("Discard changes").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(SHOPPING_EMPTY).assertExists()
        assertEquals("Pancakes", recipes.rows.value.single().title)

        openRecipe()
        compose.onNodeWithContentDescription("Edit").performClick()
        compose.waitForIdle()
        send(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText(QUESTION).assertDoesNotExist()
        compose.onNodeWithText(SHOPPING_EMPTY).assertExists()
    }

    @Test
    fun aHalfWrittenNoteAsksAndDiscardFollowsTheLink() {
        recipes.rows.value = listOf(SavedRecipe.of("r", ownRecipe, 1L))
        openRecipe()
        compose.onNodeWithText("Add a note").performScrollTo().performClick()
        compose.waitForIdle()
        type("Less salt")
        send(Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_SHOPPING_LIST, true))
        compose.onNodeWithText(QUESTION).assertIsDisplayed()
        compose.onNodeWithText("Keep editing").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Less salt").assertExists()

        send(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText("Discard changes").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(SHOPPING_EMPTY).assertExists()
        assertEquals(null, recipes.rows.value.single().recipe!!.note)
    }

    @Test
    fun aSavedNoteLetsTheLinkGoOn() {
        recipes.rows.value = listOf(SavedRecipe.of("r", ownRecipe, 1L))
        openRecipe()
        compose.onNodeWithText("Add a note").performScrollTo().performClick()
        compose.waitForIdle()
        type("Less salt")
        compose.onNodeWithText("Save note").performScrollTo().performClick()
        compose.waitForIdle()
        send(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText(QUESTION).assertDoesNotExist()
        compose.onNodeWithText(SHOPPING_EMPTY).assertExists()
        assertEquals("Less salt", recipes.rows.value.single().recipe!!.note)
    }

    @Test
    fun aHalfWrittenNoteUnderTheUnchangedEditorAsks() {
        openEditorOverANote()
        send(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText(QUESTION).assertIsDisplayed()
        compose.onNodeWithText("Keep editing").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Less salt").assertExists()

        compose.onNodeWithContentDescription("Edit").performClick()
        compose.waitForIdle()
        send(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText("Discard changes").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(SHOPPING_EMPTY).assertExists()
        // Both gone: the next link just opens.
        send(shortcut(MainActivity.SHORTCUT_ADD_ITEM))
        compose.onNodeWithText(QUESTION).assertDoesNotExist()
        compose.onNodeWithText(SAVE, substring = true).assertIsDisplayed()
    }

    @Test
    fun aChangedEditorOverAHalfWrittenNoteAsksForEach() {
        openEditorOverANote()
        type("Big ")
        send(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText("Discard changes").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Less salt").assertExists()
        compose.onNodeWithText(QUESTION).assertIsDisplayed()
        compose.onNodeWithText("Discard changes").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(SHOPPING_EMPTY).assertExists()
        send(shortcut(MainActivity.SHORTCUT_ADD_ITEM))
        compose.onNodeWithText(SAVE, substring = true).assertIsDisplayed()
    }

    /** Left by Back instead, the note holds up no link later on. */
    @Test
    fun aNoteDiscardedWithBackNoLongerHoldsLinksUp() {
        openEditorOverANote()
        repeat(2) {
            activity.get().onBackPressedDispatcher.onBackPressed()
            compose.waitForIdle()
        }
        compose.onNodeWithText("Discard changes").performClick()
        compose.waitForIdle()
        send(shortcut(MainActivity.SHORTCUT_SHOPPING_LIST))
        compose.onNodeWithText(SHOPPING_EMPTY).assertExists()
    }

    private fun openEditorOverANote() {
        recipes.rows.value = listOf(SavedRecipe.of("r", ownRecipe, 1L))
        openRecipe()
        compose.onNodeWithText("Add a note").performScrollTo().performClick()
        compose.waitForIdle()
        type("Less salt")
        compose.onNodeWithContentDescription("Edit").performClick()
        compose.waitForIdle()
    }

    private val ownRecipe = ownRecipeOf("Pancakes", null, "Flour and milk", OwnIngredientEdits(), null)

    /** The Recipes tab, past its introduction, from wherever the app is. */
    private fun openRecipes() {
        send(Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_DASHBOARD, true))
        compose.onNodeWithText("Recipes").performClick()
        compose.waitForIdle()
        if (compose.onAllNodesWithText("Got it").fetchSemanticsNodes().isNotEmpty()) {
            compose.onNodeWithText("Got it").performClick()
            compose.waitForIdle()
        }
    }

    private fun openOwnRecipe() {
        openRecipes()
        compose.onNodeWithText("Write down my own").performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun openRecipe() {
        openRecipes()
        compose.onNodeWithText("Pancakes").performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun type(name: String) {
        compose.onAllNodes(hasSetTextAction())[0].performTextInput(name) // The name is the first field.
        compose.waitForIdle()
    }

    private fun shortcut(name: String) =
        Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_SHORTCUT, name)

    /** As the system delivers it to the running singleTop activity. */
    private fun send(intent: Intent) {
        activity.newIntent(intent)
        compose.waitForIdle()
    }

    /** The activity made again from its saved state, with the tap's intent before it is on screen. */
    private fun restoreWith(intent: Intent) {
        val saved = Bundle()
        activity.pause().stop().saveInstanceState(saved).destroy()
        activity = Robolectric.buildActivity(MainActivity::class.java, shortcut(MainActivity.SHORTCUT_ADD_ITEM))
            .create(saved).start().restoreInstanceState(saved).postCreate(saved)
            .newIntent(intent).resume().visible()
        compose.waitForIdle()
    }

    private object NoModel : OnDeviceRecipeModel {
        override suspend fun availability() = OnDeviceAvailability.UNSUPPORTED
        override fun supportsLanguage(languageCode: String) = false
        override suspend fun download() = false
        override suspend fun generate(prompt: String): String = error("no model")
    }

    private class Saved : SavedRecipeRepository {
        val rows = MutableStateFlow(emptyList<SavedRecipe>())
        override fun getAllFlow() = rows
        override suspend fun save(recipe: SavedRecipe) {
            rows.value = rows.value.filterNot { it.id == recipe.id } + recipe
        }
        override suspend fun delete(id: String) = Unit
        override suspend fun setFavorite(id: String, favorite: Boolean) = Unit
        override suspend fun clearAll() = Unit
    }

    private companion object {
        const val QUESTION = "Discard changes?"
        const val SAVE = "Save to "
        const val SHOPPING_EMPTY = "Your shopping list is empty"
    }
}
