package com.foodtracker.android

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import com.foodtracker.recipe.RecipeAccount
import com.foodtracker.recipe.RecipeBackend
import com.foodtracker.recipe.RecipeStore
import com.foodtracker.recipe.SavedRecipe
import com.foodtracker.recipe.SavedRecipeRepository
import com.foodtracker.repository.PantryRepository
import com.foodtracker.viewmodel.PantryStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.datetime.LocalDate
import org.junit.After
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

/** Shortcut, widget and notification taps reaching the real activity while its add form is open. */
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
                single<SavedRecipeRepository> { NothingSaved }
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

    private object NothingSaved : SavedRecipeRepository {
        override fun getAllFlow() = flowOf(emptyList<SavedRecipe>())
        override suspend fun save(recipe: SavedRecipe) = Unit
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
