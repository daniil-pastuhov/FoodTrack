package com.foodtracker.android.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.foodtracker.android.perf.FakeCategoryPreferenceRepository
import com.foodtracker.android.perf.FakeLocalProductRepository
import com.foodtracker.android.perf.FakePantryRepository
import com.foodtracker.android.perf.FakeProductNameRepository
import com.foodtracker.android.perf.FakeSettingsRepository
import com.foodtracker.android.perf.FakeShoppingListRepository
import com.foodtracker.android.perf.FakeShoppingSectionRepository
import com.foodtracker.android.perf.FakeStapleRepository
import com.foodtracker.android.settings.AndroidRecipeConfigRepository
import com.foodtracker.android.ui.FoodTrackerRoot
import com.foodtracker.android.ui.navigation.LarderRoute
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.model.AppSettings
import com.foodtracker.model.ExpiryStatus
import com.foodtracker.model.PantryItem
import com.foodtracker.recipe.OnDeviceAvailability
import com.foodtracker.recipe.OnDeviceRecipeModel
import com.foodtracker.recipe.PaidUiState
import com.foodtracker.recipe.RecipeMode
import com.foodtracker.recipe.RecipeOptions
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.recipe.RecipeUiState
import com.foodtracker.recipe.SavedRecipe
import com.foodtracker.recipe.SavedRecipeRepository
import com.foodtracker.recipe.ServerIssue
import com.foodtracker.viewmodel.PantryRow
import com.foodtracker.viewmodel.PantryStateHolder
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziActivity
import com.github.takahirom.roborazzi.registerRoborazziActivityToRobolectricIfNeeded
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.datetime.LocalDate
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
import kotlin.coroutines.EmptyCoroutineContext

/** The recipe form comes back where it was scrolled, from a screen opened from it and after a
 *  write that failed, unless the failure is only told by the callout at its top. */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rGB-w393dp-h851dp-normal-long-notround-any-440dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecipeFormScrollTest {

    private val compose = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain
        .outerRule(object : TestWatcher() {
            override fun starting(description: Description) = registerRoborazziActivityToRobolectricIfNeeded()
        })
        .around(compose)

    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val screen = mutableStateOf<LarderRoute>(LarderRoute.RecipeForm)

    /** What the phone's model answers, once completed. */
    private val reply = CompletableDeferred<String>()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun backFromMoreOptionsKeepsTheScroll() {
        showRoot()
        val before = scrollToEnd()
        compose.onNodeWithText("More options").performClick()
        compose.waitForIdle()
        assertEquals(LarderRoute.RecipeSettings, screen.value)
        back()
        assertEquals(LarderRoute.RecipeForm, screen.value)
        assertEquals(before, scroll())
    }

    @Test
    fun openedAfreshStartsFromTheTop() {
        showRoot()
        scrollToEnd()
        back()
        assertEquals(LarderRoute.Recipe, screen.value)
        compose.runOnIdle { screen.value = LarderRoute.RecipeForm }
        compose.waitForIdle()
        assertEquals(0f, scroll())
    }

    @Test
    fun aFailedWriteOnThePhoneKeepsTheScrollAndSaysSo() {
        showRoot()
        val before = scrollToEnd()
        compose.onNodeWithContentDescription("Generate on this device", substring = true).performClick()
        compose.onNodeWithText("Writing on this device").assertIsDisplayed()
        reply.complete("not a recipe")
        compose.waitForIdle()
        compose.onNodeWithText("Couldn't write the recipe on this device.").assertIsDisplayed()
        assertEquals(before, scroll())
    }

    @Test
    fun aFailedServerWriteKeepsTheScroll() {
        val state = showForm()
        val before = scrollToEnd()
        endServerWrite(state, issue = null)
        assertEquals(before, scroll())
    }

    @Test
    fun aServerWriteThatEndsInACalloutShowsIt() {
        val state = showForm()
        scrollToEnd()
        endServerWrite(state, issue = ServerIssue.OFFLINE)
        compose.onNodeWithText("No connection").assertIsDisplayed()
        assertEquals(0f, scroll())
    }

    @Test
    fun aCalloutThatAppearsWithoutAWriteDoesNotMoveTheForm() {
        val state = showForm()
        scrollToEnd()
        compose.runOnIdle { state.value = state.value.let { it.copy(paid = it.paid.copy(issue = ServerIssue.OFFLINE)) } }
        compose.waitForIdle()
        assertTrue(scroll() > 0f)
    }

    private fun endServerWrite(state: MutableState<RecipeUiState>, issue: ServerIssue?) {
        val before = state.value
        compose.runOnIdle { state.value = before.copy(paid = before.paid.copy(writing = RecipeMode.RECIPE)) }
        compose.onNodeWithText("Writing your recipe").assertIsDisplayed()
        compose.runOnIdle { state.value = before.copy(paid = before.paid.copy(issue = issue)) }
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnUiThread { (compose.activity as ComponentActivity).onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** Scrolls to the buttons at the form's end; the scroll there. */
    private fun scrollToEnd(): Float {
        compose.onNodeWithText("Share prompt").performScrollTo()
        page().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 5_000f) }
        compose.waitForIdle()
        return scroll().also { assertTrue("the form is longer than the screen", it > 0f) }
    }

    /** The form's own page: the one thing on it that scrolls up and down. */
    private fun page() = compose.onNode(
        hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
    )

    private fun scroll(): Float = page().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    /** The form alone, over a state the test changes. */
    private fun showForm(): MutableState<RecipeUiState> {
        val state = mutableStateOf(formState())
        compose.setContent { LarderTheme { RecipeTabContent(state.value, 24.dp, RecipeTabActions(), onBack = {}) } }
        compose.waitForIdle()
        return state
    }

    private fun formState(): RecipeUiState {
        val day = LocalDate(2030, 1, 1)
        val rows = (1..5).map {
            PantryRow(
                item = PantryItem(id = "$it", name = "Item $it", expiryDate = day, addedDate = day),
                daysRemaining = 30,
                status = ExpiryStatus.compute(30, 3),
                categoryDisplayName = null,
                sortName = "item $it"
            )
        }
        return RecipeUiState(isLoading = false, rows = rows, paid = PaidUiState(available = true, balance = 12))
    }

    private fun showRoot() {
        val shopping = FakeShoppingListRepository()
        val day = LocalDate(2030, 1, 1)
        val pantry = PantryStateHolder(
            repository = FakePantryRepository((1..5).map { PantryItem(id = "$it", name = "Item $it", expiryDate = day, addedDate = day) }),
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
        val recipes = RecipeStateHolder(
            pantry = pantry.uiState,
            onDeviceModel = Model(),
            savedRecipeRepository = NothingSaved,
            configRepository = AndroidRecipeConfigRepository(ApplicationProvider.getApplicationContext())
                .apply { saveOptions(RecipeOptions(introSeen = true)) },
            coroutineScope = scope
        )
        compose.setContent { FoodTrackerRoot(pantry, recipes, currentScreenState = screen) }
        compose.waitForIdle()
    }

    private inner class Model : OnDeviceRecipeModel {
        override suspend fun availability() = OnDeviceAvailability.AVAILABLE
        override fun supportsLanguage(languageCode: String) = true
        override suspend fun download() = true
        override suspend fun generate(prompt: String): String = reply.await()
    }

    private object NothingSaved : SavedRecipeRepository {
        override fun getAllFlow(): Flow<List<SavedRecipe>> = flowOf(emptyList())
        override suspend fun save(recipe: SavedRecipe) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun setFavorite(id: String, favorite: Boolean) = Unit
        override suspend fun clearAll() = Unit
    }
}
