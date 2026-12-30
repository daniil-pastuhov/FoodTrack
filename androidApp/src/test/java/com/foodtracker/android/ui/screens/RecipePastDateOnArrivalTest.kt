package com.foodtracker.android.ui.screens

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.model.ExpiryStatus
import com.foodtracker.model.PantryItem
import com.foodtracker.recipe.ImportedFrom
import com.foodtracker.recipe.OnDeviceAvailability
import com.foodtracker.recipe.OnDeviceRecipeModel
import com.foodtracker.recipe.OwnRecipeText
import com.foodtracker.recipe.PastDateItem
import com.foodtracker.recipe.Recipe
import com.foodtracker.recipe.RecipeConfig
import com.foodtracker.recipe.RecipeConfigRepository
import com.foodtracker.recipe.RecipeIngredient
import com.foodtracker.recipe.RecipeOptions
import com.foodtracker.recipe.RecipeSource
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.recipe.SavedRecipe
import com.foodtracker.recipe.SavedRecipeRepository
import com.foodtracker.recipe.TasteProfile
import com.foodtracker.viewmodel.PantryRow
import com.foodtracker.viewmodel.PantryUiState
import com.github.takahirom.roborazzi.RoborazziActivity
import com.github.takahirom.roborazzi.registerRoborazziActivityToRobolectricIfNeeded
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.datetime.LocalDate
import org.junit.After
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

/** The red past-date warning on a recipe that has just arrived: the person's own and an imported one
 *  had no ticked items to store a warning from, so theirs is the pantry's as it is now; one written
 *  from ticked items keeps the warning it was written with. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecipePastDateOnArrivalTest {

    private val compose = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain
        .outerRule(object : TestWatcher() {
            override fun starting(description: Description) = registerRoborazziActivityToRobolectricIfNeeded()
        })
        .around(compose)

    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val saved = FakeSaved()

    @After
    fun tearDown() = scope.cancel()

    private val milk = Recipe(title = "Pancakes", ingredients = listOf(RecipeIngredient(name = "milk")), steps = listOf("Whisk."))

    @Test
    fun anImportedRecipeWarnsFromThePantryAtOnce() {
        open(milk.copy(source = RecipeSource.IMPORTED, imported = ImportedFrom(photos = 1)))
        compose.onNodeWithText("(1 day over)", substring = true).assertExists()
    }

    @Test
    fun anOwnRecipeWarnsFromThePantryAtOnce() {
        open(Recipe(title = "Pancakes", source = RecipeSource.OWN, own = OwnRecipeText("Milk and flour", listOf("milk"))))
        compose.onNodeWithText("(1 day over)", substring = true).assertExists()
    }

    @Test
    fun aWrittenRecipeKeepsTheWarningItWasWrittenWith() {
        open(milk.copy(source = RecipeSource.SERVER, pastDate = listOf(PastDateItem("Ham", 2))))
        compose.onNodeWithText("(2 days over)", substring = true).assertExists()
        compose.onNodeWithText("(1 day over)", substring = true).assertDoesNotExist()
    }

    /** [recipe] as it has just arrived, with Milk a day past its date in the pantry. */
    private fun open(recipe: Recipe) {
        saved.rows.value = listOf(SavedRecipe.of("r", recipe, 1L))
        val day = LocalDate(2030, 1, 1)
        val row = PantryRow(
            item = PantryItem(id = "1", name = "Milk", expiryDate = day, addedDate = day),
            daysRemaining = -1,
            status = ExpiryStatus.compute(-1, 3),
            categoryDisplayName = null,
            sortName = "milk"
        )
        val holder = RecipeStateHolder(
            pantry = MutableStateFlow(PantryUiState(isLoading = false, allRows = listOf(row))),
            onDeviceModel = NoModel,
            savedRecipeRepository = saved,
            configRepository = FakeConfig(),
            coroutineScope = scope
        )
        compose.setContent {
            LarderTheme { RecipeResultScreen(stateHolder = holder, savedId = "r", onBack = {}, onDelete = {}, justWritten = true) }
        }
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
