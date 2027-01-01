package com.foodtracker.android.ui

import android.os.Bundle
import android.os.Parcel
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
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
import com.foodtracker.android.ui.navigation.AddItemMode
import com.foodtracker.android.ui.navigation.HeldLink
import com.foodtracker.android.ui.navigation.ItemPrefill
import com.foodtracker.android.ui.navigation.LarderRoute
import com.foodtracker.android.ui.navigation.addItemRouteOf
import com.foodtracker.android.ui.navigation.toBundle
import com.foodtracker.model.AppSettings
import com.foodtracker.model.PantryItem
import com.foodtracker.model.ShelfLifeSource
import com.foodtracker.model.ShelfLifeSuggestion
import com.foodtracker.model.ShoppingListEntry
import com.foodtracker.recipe.OnDeviceAvailability
import com.foodtracker.recipe.OnDeviceRecipeModel
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.recipe.SavedRecipe
import com.foodtracker.recipe.SavedRecipeRepository
import com.foodtracker.repository.PantryRepository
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
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.datetime.LocalDate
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
import kotlin.coroutines.EmptyCoroutineContext

/** The add/edit form through the real root when the system recreates the activity, with a new
 *  state holder each time, as after the app was killed in the background. */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rGB-w393dp-h851dp-normal-long-notround-any-440dpi-keyshidden-nonav")
class AddItemFormRestoreTest {

    private val compose = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain
        .outerRule(object : TestWatcher() {
            override fun starting(description: Description) = registerRoborazziActivityToRobolectricIfNeeded()
        })
        .around(compose)

    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val restoration = StateRestorationTester(compose)
    private val stored = FakePantryRepository()
    private val shopping = FakeShoppingListRepository()

    // One process: read as the root is composed, replaced for the next one.
    private var screen = mutableStateOf<LarderRoute>(LarderRoute.Home)
    private var link = HeldLink()
    private lateinit var pantry: PantryStateHolder
    private lateinit var recipes: RecipeStateHolder

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun aNewItemKeepsWhatWasTypedAndIsAddedOnce() {
        show(LarderRoute.AddItem())
        type("Product name *", "Oat milk")
        type("Weight or volume (optional)", "1.5")
        tap("kg")
        tap("+2 Weeks")
        val date = LocalDate.fromEpochDays(pantry.uiState.value.today.toEpochDays() + 14)

        restoreInNewProcess()

        field("Product name *").assertTextContains("Oat milk")
        back()
        compose.onNodeWithText("Discard changes?").assertIsDisplayed()
        tap("Keep editing")
        save()
        val item = stored.itemsFlow.value.single()
        assertEquals(listOf("Oat milk", "1.5 kg", date), listOf(item.name, item.amount, item.expiryDate))
        assertEquals(LarderRoute.Home, screen.value)
    }

    @Test
    fun anEditWaitsForThePantryAndSavesToTheSameItem() {
        stored.itemsFlow.value = listOf(milk)
        show(LarderRoute.AddItem(AddItemMode.Edit(milk.id)))
        field("Product name *").performScrollTo().performTextReplacement("Skimmed milk")

        val loaded = CompletableDeferred<Unit>()
        restoreInNewProcess(object : PantryRepository by stored {
            override fun getItemsFlow(): Flow<List<PantryItem>> = flow {
                loaded.await()
                emitAll(stored.itemsFlow)
            }
        })
        compose.onAllNodesWithText("Save to", substring = true).assertCountEquals(0)
        loaded.complete(Unit)
        compose.waitForIdle()

        field("Product name *").assertTextContains("Skimmed milk")
        compose.onNodeWithText("Update", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(listOf(milk.copy(name = "Skimmed milk")), stored.itemsFlow.value)
    }

    @Test
    fun anUntouchedFormIsStillLeftWithoutAsking() {
        stored.itemsFlow.value = listOf(milk)
        show(LarderRoute.AddItem(AddItemMode.Edit(milk.id)))
        restoreInNewProcess()
        back()
        compose.onAllNodesWithText("Discard changes?").assertCountEquals(0)
        assertEquals(LarderRoute.Home, screen.value)
    }

    @Test
    fun aShoppingEntryBringsItsQuantity() {
        shopping.entriesFlow.value = listOf(bananas)
        show(LarderRoute.Shopping)
        tap("Bananas")
        restoreInNewProcess()
        // As MainActivity does for the entry the form was filling in.
        pantry.beginScanForShoppingListEntry(bananas.id)
        save()
        assertEquals(listOf("Bananas" to 12), stored.itemsFlow.value.map { it.name to it.quantity })
        assertEquals(emptyList<ShoppingListEntry>(), shopping.entriesFlow.value)
    }

    @Test
    fun aShoppingEntrysQuantityIsNotAChange() {
        shopping.entriesFlow.value = listOf(bananas)
        show(LarderRoute.Shopping)
        tap("Bananas")
        back()
        compose.onAllNodesWithText("Discard changes?").assertCountEquals(0)
        assertEquals(LarderRoute.Shopping, screen.value)
        assertEquals(listOf(bananas), shopping.entriesFlow.value)
    }

    @Test
    fun aShoppingEntrysQuantityStaysWithinTheForms() {
        // An imported list can ask for up to 999.
        shopping.entriesFlow.value = listOf(bananas.copy(quantity = 150))
        show(LarderRoute.Shopping)
        tap("Bananas")
        save()
        assertEquals(listOf(99), stored.itemsFlow.value.map { it.quantity })
    }

    @Test
    fun anItemGoneFromThePantryFallsBackToHome() {
        stored.itemsFlow.value = listOf(milk)
        show(LarderRoute.AddItem(AddItemMode.Edit(milk.id)))
        stored.itemsFlow.value = emptyList()
        restoreInNewProcess()
        assertEquals(LarderRoute.Home, screen.value)
    }

    @Test
    fun aLinkWaitingForAFormThatCannotComeBackGoesOn() {
        stored.itemsFlow.value = listOf(milk)
        show(LarderRoute.AddItem(AddItemMode.Edit(milk.id)))
        stored.itemsFlow.value = emptyList()
        link = HeldLink().apply {
            formRestored(HeldLink.Form.Item)
            open { screen.value = LarderRoute.Shopping }
        }
        restoreInNewProcess()
        assertEquals(LarderRoute.Shopping, screen.value)
    }

    @Test
    fun aFormThatDidNotComeBackNeverFillsTheNextOne() {
        show(LarderRoute.AddItem())
        type("Product name *", "Oat milk")
        // A widget or notification opened the app instead, before the form was on screen again.
        restoreInNewProcess(opensOn = LarderRoute.Home)
        open(LarderRoute.AddItem())
        compose.onAllNodesWithText("Oat milk").assertCountEquals(0)
    }

    @Test
    fun theRouteSurvivesTheSavedState() {
        val day = LocalDate(2026, 12, 29)
        val full = ItemPrefill(
            "7038010000", "Milk", "Tine", "file:///a b.jpg", day, "Dairy", 12,
            ShelfLifeSuggestion(day, ShelfLifeSource.REMEMBERED, 14)
        )
        listOf(
            AddItemMode.New,
            AddItemMode.Edit("item_1"),
            AddItemMode.Prefilled(ItemPrefill()),
            AddItemMode.Prefilled(full),
            AddItemMode.Prefilled(full.copy(suggestion = ShelfLifeSuggestion(day, ShelfLifeSource.DETECTED)))
        ).map { LarderRoute.AddItem(it) }.forEach { assertEquals(it, saved(it)) }
    }

    private val milk by lazy {
        PantryItem(
            id = "m", name = "Milk", expiryDate = LocalDate(2027, 1, 20), addedDate = LocalDate(2026, 12, 1),
            storageLocation = "Fridge", category = "Dairy", quantity = 2, amount = "400 ml"
        )
    }

    private val bananas = ShoppingListEntry("b", "Bananas", quantity = 12, addedDate = LocalDate(2026, 12, 1))

    private fun show(route: LarderRoute) {
        startProcess(stored)
        restoration.setContent { FoodTrackerRoot(pantry, recipes, currentScreenState = screen, heldLink = link) }
        compose.waitForIdle()
        open(route)
    }

    private fun open(route: LarderRoute) {
        compose.runOnIdle { screen.value = route }
        compose.waitForIdle()
    }

    private fun restoreInNewProcess(
        repository: PantryRepository = stored,
        opensOn: LarderRoute = saved(screen.value as LarderRoute.AddItem)
    ) {
        startProcess(repository)
        screen = mutableStateOf(opensOn)
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
    }

    private fun startProcess(repository: PantryRepository) {
        pantry = pantryOf(repository)
        recipes = recipesOf(pantry)
    }

    /** [route] written to a bundle and read back, through the bytes another process would get. */
    private fun saved(route: LarderRoute.AddItem): LarderRoute.AddItem {
        val parcel = Parcel.obtain()
        parcel.writeBundle(route.toBundle())
        parcel.setDataPosition(0)
        return addItemRouteOf(parcel.readBundle(Bundle::class.java.classLoader)!!).also { parcel.recycle() }
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasContentDescription(label))

    private fun type(label: String, text: String) = field(label).performScrollTo().performTextInput(text)

    private fun tap(label: String) {
        compose.onNodeWithText(label).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun save() {
        compose.onNodeWithText("Save to", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun back() {
        compose.runOnUiThread { (compose.activity as ComponentActivity).onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun pantryOf(repository: PantryRepository): PantryStateHolder {
        return PantryStateHolder(
            repository = repository,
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

    private fun recipesOf(pantry: PantryStateHolder) = RecipeStateHolder(
        pantry = pantry.uiState,
        onDeviceModel = NoModel,
        savedRecipeRepository = NothingSaved,
        configRepository = AndroidRecipeConfigRepository(ApplicationProvider.getApplicationContext()),
        coroutineScope = scope
    )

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
