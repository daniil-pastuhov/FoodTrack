package com.foodtracker.android.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasText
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
import com.foodtracker.model.PantryItem
import com.foodtracker.recipe.Menu
import com.foodtracker.recipe.MenuCourse
import com.foodtracker.recipe.MenuCourseKind
import com.foodtracker.recipe.MenuDay
import com.foodtracker.recipe.OnDeviceAvailability
import com.foodtracker.recipe.OnDeviceRecipeModel
import com.foodtracker.recipe.Recipe
import com.foodtracker.recipe.RecipeMealType
import com.foodtracker.recipe.RecipeOptions
import com.foodtracker.recipe.RecipeSource
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.recipe.SavedRecipe
import com.foodtracker.recipe.SavedRecipeKind
import com.foodtracker.recipe.SavedRecipeRepository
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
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

/** The Recipes tab, a menu's page and Recipe settings through the real root: Back from a screen
 *  opened from them returns to the same place; opened any other way they start afresh. */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rGB-w393dp-h851dp-normal-long-notround-any-440dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecipesBackTest {

    private val compose = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain
        .outerRule(object : TestWatcher() {
            override fun starting(description: Description) = registerRoborazziActivityToRobolectricIfNeeded()
        })
        .around(compose)

    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val screen = mutableStateOf<LarderRoute>(LarderRoute.Recipe)
    private val saved = Saved((1..30).map(::soup) + menu())

    /** What the phone's model answers, once completed. */
    private val reply = CompletableDeferred<String>()

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun backFromARecipeKeepsTheSearchTheTabAndTheScroll() {
        showRoot()
        searchAndScroll()
        val before = scroll()
        assertTrue("the row is below the fold", before > 0f)
        compose.onNodeWithText("Soup 16").performClick()
        compose.waitForIdle()
        assertEquals(LarderRoute.RecipeResult("soup-16"), screen.value)
        back()
        assertEquals(LarderRoute.Recipe, screen.value)
        assertEquals(before, scroll())
        toTop()
        compose.onNode(hasSetTextAction()).assertTextIs("soup")
        // Dinner only: the breakfast soups stay out.
        list().performScrollToNode(hasText("Soup 2"))
        compose.onAllNodesWithText("Soup 3").assertCountEquals(0)
    }

    @Test
    fun aRecipeDeletedOnItsPageIsGoneAndUndoBringsItBack() {
        showRoot()
        searchAndScroll()
        compose.onNodeWithText("Soup 16").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Delete", substring = true).performClick()
        compose.waitForIdle()
        assertEquals(LarderRoute.Recipe, screen.value)
        compose.onAllNodesWithText("Soup 16").assertCountEquals(0)
        compose.onNodeWithText("Undo").performClick()
        compose.waitForIdle()
        list().performScrollToNode(hasText("Soup 16"))
        compose.onNodeWithText("Soup 16").assertIsDisplayed()
    }

    @Test
    fun anotherTabAndBackStartsAfresh() {
        showRoot()
        searchAndScroll()
        show(LarderRoute.Shopping)
        show(LarderRoute.Recipe)
        assertAfresh()
    }

    @Test
    fun aTabLeftFromARecipeStartsAfreshToo() {
        showRoot()
        searchAndScroll()
        show(LarderRoute.RecipeResult("soup-16"))
        show(LarderRoute.Home)
        show(LarderRoute.Recipe)
        assertAfresh()
    }

    @Test
    fun selectionDoesNotComeBack() {
        showRoot()
        list().performScrollToNode(hasText("Soup 1"))
        compose.onNodeWithText("Soup 1").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("Select all").assertIsDisplayed()
        // A widget's Recipe ideas opens the form over it.
        show(LarderRoute.RecipeForm)
        back()
        assertEquals(LarderRoute.Recipe, screen.value)
        compose.onAllNodesWithText("Select all").assertCountEquals(0)
    }

    @Test
    fun theReadySnackbarOpensTheTabFromItsTop() {
        showRoot()
        show(LarderRoute.RecipeForm)
        compose.onNodeWithContentDescription("Generate on this device", substring = true).performScrollTo().performClick()
        compose.waitForIdle()
        back()
        searchAndScroll()
        reply.complete("""{"title":"New stew","minutes":20,"servings":2,"ingredients":[{"name":"Item 1","amount":"1"}],"steps":["Cook it."]}""")
        compose.waitForIdle()
        show(LarderRoute.RecipeResult("soup-16"))
        compose.onNodeWithText("Recipes").performClick()
        compose.waitForIdle()
        assertEquals(LarderRoute.Recipe, screen.value)
        assertAfresh()
        list().performScrollToNode(hasText("New stew"))
    }

    @Test
    fun backFromADishKeepsTheMenusScroll() {
        screen.value = LarderRoute.RecipeResult("menu")
        showRoot()
        compose.onNodeWithText("Dish 4").performScrollTo()
        val before = scroll()
        assertTrue("the day is below the fold", before > 0f)
        compose.onNodeWithText("Dish 4").performClick()
        compose.waitForIdle()
        assertTrue(screen.value is LarderRoute.MenuDish)
        back()
        assertEquals(LarderRoute.RecipeResult("menu"), screen.value)
        assertEquals(before, scroll())
        // Left and opened again, it starts from the top.
        back()
        show(LarderRoute.RecipeResult("menu"))
        assertEquals(0f, scroll())
    }

    @Test
    fun backFromTheTasteProfileKeepsRecipeSettingsScroll() {
        showRoot()
        show(LarderRoute.RecipeSettings)
        page().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 900f) }
        compose.waitForIdle()
        val before = scroll()
        assertTrue(before > 0f)
        show(LarderRoute.TasteProfile)
        back()
        assertEquals(LarderRoute.RecipeSettings, screen.value)
        assertEquals(before, scroll())
        back()
        assertEquals(LarderRoute.Recipe, screen.value)
        show(LarderRoute.RecipeSettings)
        assertEquals(0f, scroll())
    }

    /** "soup" searched under Dinner, the list scrolled to a row far down. */
    private fun searchAndScroll() {
        list().performScrollToNode(hasSetTextAction())
        compose.onNode(hasSetTextAction()).performTextInput("soup")
        compose.waitForIdle()
        list().performScrollToNode(hasText("Dinner"))
        compose.onNodeWithText("Dinner").performClick()
        compose.waitForIdle()
        list().performScrollToNode(hasText("Soup 16"))
        // Clear of the floating tab bar, which would take the tap.
        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 500f) }
        compose.waitForIdle()
    }

    private fun assertAfresh() {
        assertEquals(0f, scroll())
        list().performScrollToNode(hasSetTextAction())
        compose.onNode(hasSetTextAction()).assertTextIs("")
        // A breakfast one: every tab's rows are listed.
        list().performScrollToNode(hasText("Soup 3"))
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertTextIs(text: String) =
        assertEquals(text, fetchSemanticsNode().config[SemanticsProperties.EditableText].text)

    private fun toTop() {
        list().performScrollToNode(hasSetTextAction())
        compose.waitForIdle()
    }

    private fun show(route: LarderRoute) {
        compose.runOnIdle { screen.value = route }
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnUiThread { (compose.activity as ComponentActivity).onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun list() = page()

    /** The screen's own page: the one thing on it that scrolls up and down. */
    private fun page() = compose.onNode(
        hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
    )

    private fun scroll(): Float = page().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    private fun showRoot() {
        val shopping = FakeShoppingListRepository()
        val day = LocalDate(2030, 1, 1)
        val pantry = PantryStateHolder(
            repository = FakePantryRepository((1..3).map { PantryItem(id = "$it", name = "Item $it", expiryDate = day, addedDate = day) }),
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
            savedRecipeRepository = saved,
            configRepository = AndroidRecipeConfigRepository(ApplicationProvider.getApplicationContext())
                .apply { saveOptions(RecipeOptions(introSeen = true)) },
            coroutineScope = scope
        )
        compose.setContent { FoodTrackerRoot(pantry, recipes, currentScreenState = screen) }
        compose.waitForIdle()
    }

    /** Every third soup is for breakfast, the others for dinner. */
    private fun soup(number: Int) = SavedRecipe(
        id = "soup-$number",
        kind = SavedRecipeKind.RECIPE,
        title = "Soup $number",
        createdAtEpochMillis = 1_000L - number,
        source = RecipeSource.DEVICE,
        recipe = Recipe(
            title = "Soup $number",
            steps = listOf("Boil."),
            meal = if (number % 3 == 0) RecipeMealType.BREAKFAST else RecipeMealType.DINNER
        )
    )

    private fun menu() = SavedRecipe(
        id = "menu",
        kind = SavedRecipeKind.MENU,
        title = "Menu",
        createdAtEpochMillis = 1L,
        source = RecipeSource.SERVER,
        menu = Menu(
            days = (1..4).map { day ->
                MenuDay(
                    date = LocalDate(2030, 1, day),
                    courses = listOf(
                        MenuCourse(MenuCourseKind.STARTER, Recipe(title = "Starter $day", summary = "Small.")),
                        MenuCourse(MenuCourseKind.MAIN, Recipe(title = "Dish $day", summary = "Large.")),
                        MenuCourse(MenuCourseKind.DESSERT, Recipe(title = "Sweet $day", summary = "Sweet."))
                    )
                )
            }
        )
    )

    private inner class Model : OnDeviceRecipeModel {
        override suspend fun availability() = OnDeviceAvailability.AVAILABLE
        override fun supportsLanguage(languageCode: String) = true
        override suspend fun download() = true
        override suspend fun generate(prompt: String): String = reply.await()
    }

    private class Saved(rows: List<SavedRecipe>) : SavedRecipeRepository {
        private val all = MutableStateFlow(rows)
        override fun getAllFlow(): Flow<List<SavedRecipe>> = all
        override suspend fun save(recipe: SavedRecipe) = all.update { it + recipe }
        override suspend fun delete(id: String) = all.update { rows -> rows.filterNot { it.id == id } }
        override suspend fun setFavorite(id: String, favorite: Boolean) = Unit
        override suspend fun clearAll() = all.update { emptyList() }
    }
}
