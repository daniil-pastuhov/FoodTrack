package com.foodtracker.android.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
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
import com.foodtracker.android.ui.navigation.LarderRoute
import com.foodtracker.model.AppSettings
import com.foodtracker.recipe.OnDeviceAvailability
import com.foodtracker.recipe.OnDeviceRecipeModel
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.recipe.SavedRecipe
import com.foodtracker.recipe.SavedRecipeRepository
import com.foodtracker.viewmodel.PantryStateHolder
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziActivity
import com.github.takahirom.roborazzi.registerRoborazziActivityToRobolectricIfNeeded
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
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
import kotlin.coroutines.EmptyCoroutineContext

/** Settings through the real root: Back from a screen opened from it returns to the same place;
 *  leaving it for another tab still starts it from the top. */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rGB-w393dp-h851dp-normal-long-notround-any-440dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsScrollTest {

    private val compose = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain
        .outerRule(object : TestWatcher() {
            override fun starting(description: Description) = registerRoborazziActivityToRobolectricIfNeeded()
        })
        .around(compose)

    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val screen = mutableStateOf<LarderRoute>(LarderRoute.Settings)

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun backFromStaplesKeepsTheScroll() = keepsScroll("Manage staples", LarderRoute.Staples)

    @Test
    fun backFromCategoriesKeepsTheScroll() = keepsScroll("Manage categories", LarderRoute.Categories)

    @Test
    fun backFromHelpKeepsTheScroll() = keepsScroll("How it works", LarderRoute.Help)

    @Test
    fun anotherTabAndBackStartsFromTheTop() {
        showRoot()
        compose.onNodeWithText("Manage staples").performScrollTo()
        assertTrue(scroll() > 0f)
        compose.runOnIdle { screen.value = LarderRoute.Shopping }
        compose.waitForIdle()
        compose.runOnIdle { screen.value = LarderRoute.Settings }
        compose.waitForIdle()
        assertEquals(0f, scroll())
    }

    @Test
    fun aTabLeftAfterStaplesIsForgottenToo() {
        showRoot()
        bringIntoReach("Manage staples")
        compose.onNodeWithText("Manage staples").performClick()
        compose.waitForIdle()
        assertEquals(LarderRoute.Staples, screen.value)
        compose.runOnIdle { screen.value = LarderRoute.Home }
        compose.waitForIdle()
        compose.runOnIdle { screen.value = LarderRoute.Settings }
        compose.waitForIdle()
        assertEquals(0f, scroll())
    }

    private fun keepsScroll(row: String, opens: LarderRoute) {
        showRoot()
        bringIntoReach(row)
        val before = scroll()
        assertTrue("the row is below the fold", before > 0f)
        compose.onNodeWithText(row).performClick()
        compose.waitForIdle()
        assertEquals(opens, screen.value)
        compose.runOnUiThread { (compose.activity as ComponentActivity).onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(LarderRoute.Settings, screen.value)
        assertEquals(before, scroll())
    }

    /** Scrolls [row] into view and on, clear of the floating tab bar that would take the tap. */
    private fun bringIntoReach(row: String) {
        compose.onNodeWithText(row).performScrollTo()
        page().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 600f) }
        compose.waitForIdle()
    }

    /** Settings' own page: the one thing on it that scrolls up and down. */
    private fun page() = compose.onNode(
        hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
    )

    private fun scroll(): Float = page().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun showRoot() {
        val shopping = FakeShoppingListRepository()
        val pantry = PantryStateHolder(
            repository = FakePantryRepository(),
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
            onDeviceModel = NoModel,
            savedRecipeRepository = NothingSaved,
            configRepository = AndroidRecipeConfigRepository(ApplicationProvider.getApplicationContext()),
            coroutineScope = scope
        )
        compose.setContent { FoodTrackerRoot(pantry, recipes, currentScreenState = screen) }
        compose.waitForIdle()
    }

    private object NoModel : OnDeviceRecipeModel {
        override suspend fun availability() = OnDeviceAvailability.UNSUPPORTED
        override fun supportsLanguage(languageCode: String) = false
        override suspend fun download() = false
        override suspend fun generate(prompt: String): String = error("no model")
    }

    private object NothingSaved : SavedRecipeRepository {
        override fun getAllFlow(): Flow<List<SavedRecipe>> = flowOf(emptyList())
        override suspend fun save(recipe: SavedRecipe) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun setFavorite(id: String, favorite: Boolean) = Unit
        override suspend fun clearAll() = Unit
    }
}
