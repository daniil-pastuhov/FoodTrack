package com.foodtracker.android.ui.screens

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import com.foodtracker.model.AppSettings
import com.foodtracker.recipe.ImportPhoto
import com.foodtracker.recipe.ImportPhotoStore
import com.foodtracker.recipe.ImportTextReader
import com.foodtracker.recipe.NoImportPhotoStore
import com.foodtracker.recipe.OnDeviceAvailability
import com.foodtracker.recipe.OnDeviceRecipeModel
import com.foodtracker.recipe.RecipeOptions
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

/** "Import from photos" through the real root: the photos wait until they are sent or discarded,
 *  whichever way the camera and the review are left. */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rGB-w393dp-h851dp-normal-long-notround-any-440dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImportPhotosKeptTest {

    private val compose = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain
        .outerRule(object : TestWatcher() {
            override fun starting(description: Description) = registerRoborazziActivityToRobolectricIfNeeded()
        })
        .around(compose)

    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val screen = mutableStateOf<LarderRoute>(LarderRoute.Recipe)

    private lateinit var recipes: RecipeStateHolder

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun backFromTheCameraOpenedFromTheReviewKeepsThePhotos() {
        openReviewWithPhotos()
        compose.onNodeWithText("Add photos").performClick()
        compose.waitForIdle()
        assertEquals(LarderRoute.RecipeImportCamera, screen.value)
        back()
        assertReviewWithBothPhotos()
    }

    @Test
    fun theCamerasCloseKeepsThePhotosToo() {
        openReviewWithPhotos()
        compose.onNodeWithText("Add photos").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        assertReviewWithBothPhotos()
    }

    @Test
    fun anImportLeftFromTheReviewIsThereWhenOpenedAgain() {
        openReviewWithPhotos()
        back()
        assertEquals(LarderRoute.Recipe, screen.value)
        openImport()
        assertReviewWithBothPhotos()
    }

    @Test
    fun theCameraWithNothingTakenLeavesTheImport() {
        showRoot()
        openImport()
        assertEquals(LarderRoute.RecipeImportCamera, screen.value)
        back()
        assertEquals(LarderRoute.Recipe, screen.value)
        openImport()
        assertEquals(LarderRoute.RecipeImportCamera, screen.value)
    }

    @Test
    fun photosWrittenDownAsAnOwnRecipeAreDoneWith() {
        openReviewWithPhotos()
        compose.onNodeWithContentDescription("Read on this device", substring = true).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Write it down from the text found").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()
        assertEquals(LarderRoute.RecipeResult::class, screen.value::class)
        assertEquals(0, recipes.uiState.value.importTray.photos.size)
    }

    private fun openReviewWithPhotos() {
        showRoot()
        openImport()
        recipes.addImportPhotos(listOf(ImportPhoto("p1", 100, 100, 3), ImportPhoto("p2", 100, 100, 3)))
        compose.waitForIdle()
        compose.onNodeWithText("Next (2)").performClick()
        compose.waitForIdle()
        assertReviewWithBothPhotos()
    }

    private fun openImport() {
        compose.onNodeWithText("Import from photos").performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun assertReviewWithBothPhotos() {
        assertEquals(LarderRoute.RecipeImport, screen.value)
        assertEquals(listOf("p1", "p2"), recipes.uiState.value.importTray.photos.map { it.id })
    }

    private fun back() {
        compose.runOnUiThread { (compose.activity as ComponentActivity).onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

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
        recipes = RecipeStateHolder(
            pantry = pantry.uiState,
            onDeviceModel = Model,
            savedRecipeRepository = NothingSaved,
            configRepository = AndroidRecipeConfigRepository(ApplicationProvider.getApplicationContext())
                .apply { saveOptions(RecipeOptions(introSeen = true)) },
            coroutineScope = scope,
            importPhotos = Photos,
            importTextReader = PageText
        )
        compose.setContent { FoodTrackerRoot(pantry, recipes, currentScreenState = screen) }
        compose.waitForIdle()
    }

    private object Model : OnDeviceRecipeModel {
        override suspend fun availability() = OnDeviceAvailability.AVAILABLE
        override fun supportsLanguage(languageCode: String) = true
        override suspend fun download() = true
        override suspend fun generate(prompt: String): String = error("not asked")
    }

    private object Photos : ImportPhotoStore by NoImportPhotoStore {
        override suspend fun read(photoId: String) = byteArrayOf(1)
    }

    private object PageText : ImportTextReader {
        override suspend fun read(jpeg: ByteArray) = "Leek pie\n3 leeks"
    }

    private object NothingSaved : SavedRecipeRepository {
        override fun getAllFlow(): Flow<List<SavedRecipe>> = flowOf(emptyList())
        override suspend fun save(recipe: SavedRecipe) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun setFavorite(id: String, favorite: Boolean) = Unit
        override suspend fun clearAll() = Unit
    }
}