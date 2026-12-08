package com.foodtracker.android.appfunctions

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.foodtracker.android.notification.NotificationHelper
import com.foodtracker.android.perf.FakeCategoryPreferenceRepository
import com.foodtracker.android.perf.FakeLocalProductRepository
import com.foodtracker.android.perf.FakePantryRepository
import com.foodtracker.android.perf.FakeProductNameRepository
import com.foodtracker.android.perf.FakeSettingsRepository
import com.foodtracker.android.perf.FakeShoppingListRepository
import com.foodtracker.android.perf.FakeShoppingSectionRepository
import com.foodtracker.android.perf.FakeStapleRepository
import com.foodtracker.model.AppSettings
import com.foodtracker.model.PantryItem
import com.foodtracker.model.ShoppingListEntry
import com.foodtracker.model.ShoppingSection
import com.foodtracker.model.Staple
import com.foodtracker.util.DateUtils
import com.foodtracker.viewmodel.PantryStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toJavaLocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.coroutines.EmptyCoroutineContext

/** The assistant actions (AssistantActions), run against the state holder over in-memory fakes,
 *  as the AppFunctions shell runs them. */
@RunWith(RobolectricTestRunner::class)
// The plain Application: FoodTrackerApp would start the real Koin graph.
@Config(sdk = [34], application = Application::class)
class AssistantActionsTest {

    private val today: LocalDate = DateUtils.today()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())

    private val shopping = FakeShoppingListRepository()
    private val pantryRepo = FakePantryRepository()
    private val staples = FakeStapleRepository()
    private val productNames = FakeProductNameRepository()
    private val sections = FakeShoppingSectionRepository(emptyList(), shopping)
    private var settings = AppSettings()
    private var language = "en"
    private var clock = 1_000L

    private val holder: PantryStateHolder by lazy {
        PantryStateHolder(
            repository = pantryRepo,
            settingsRepository = FakeSettingsRepository(settings),
            shoppingListRepository = shopping,
            productNameRepository = productNames,
            localProductRepository = FakeLocalProductRepository(),
            categoryPreferenceRepository = FakeCategoryPreferenceRepository(),
            shoppingSectionRepository = sections,
            stapleRepository = staples,
            uncategorizedLabel = "Other",
            coroutineScope = scope,
            computationContext = EmptyCoroutineContext
        )
    }

    private val actions: AssistantActions by lazy {
        AssistantActions(
            context = context,
            pantry = holder,
            pantryRepository = pantryRepo,
            shoppingListRepository = shopping,
            stapleRepository = staples,
            today = { today },
            language = { language },
            locationName = { mapOf("Fridge" to "Kjøleskap", "Freezer" to "Fryser", "Pantry" to "Spiskammers")[it] ?: it },
            nowMillis = { clock++ }
        )
    }

    private val alarms get() = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms

    @After
    fun tearDown() = scope.cancel()

    private fun entry(name: String) = ShoppingListEntry(id = "e_$name", productName = name, addedDate = today)

    private fun item(id: String, name: String, quantity: Int = 1, expiry: LocalDate = today, essential: Boolean = true) =
        PantryItem(id = id, name = name, expiryDate = expiry, addedDate = today, quantity = quantity, essential = essential)

    private fun <T> AssistantOutcome<T>.done(): T = (this as AssistantOutcome.Done<T>).value

    private fun listed() = shopping.entriesFlow.value.map { it.productName }

    // Add to the shopping list

    @Test
    fun namesAreSplitAndEachIsAddedOnce() = runTest {
        val result = actions.addToShoppingList(listOf("Milk, eggs", "milk; Bread")).done()
        assertEquals(ShoppingListAddition(added = 3, alreadyListed = 0), result)
        assertEquals(listOf("Milk", "eggs", "Bread"), listed())
    }

    @Test
    fun aNameAlreadyOnTheListIsCountedNotAdded() = runTest {
        shopping.entriesFlow.value = listOf(entry("Milk"))
        val result = actions.addToShoppingList(listOf("milk", "Butter")).done()
        assertEquals(ShoppingListAddition(added = 1, alreadyListed = 1), result)
        assertEquals(listOf("Milk", "Butter"), listed())
    }

    @Test
    fun thirtyOneNamesAreRefusedAndNothingIsAdded() = runTest {
        val outcome = actions.addToShoppingList((1..31).map { "Item $it" })
        assertTrue(outcome is AssistantOutcome.Invalid)
        assertEquals(emptyList<String>(), listed())
    }

    @Test
    fun aNameOfOneHundredAndOneCodePointsIsRefused() = runTest {
        val outcome = actions.addToShoppingList(listOf("Tea", "a".repeat(101)))
        assertTrue(outcome is AssistantOutcome.Invalid)
        assertEquals(emptyList<String>(), listed())
    }

    @Test
    fun anAddedNameGoesBackToItsRememberedSectionAndPlace() = runTest {
        sections.sectionsFlow.value = listOf(ShoppingSection(id = "dairy", name = "Dairy", sortOrder = 1.0))
        productNames.sectionIds["oat milk"] = "dairy"
        productNames.recordSortOrder("Oat milk", 0.5)
        actions.addToShoppingList(listOf("Oat milk"))
        val added = shopping.entriesFlow.value.single()
        assertEquals("dairy", added.sectionId)
        assertEquals(0.5, added.sortOrder, 0.0)
        assertTrue("Oat milk" in productNames.namesFlow.value)
    }

    // Staple ran out

    @Test
    fun aPresetSaidInAnotherLanguageIsFoundAndListedUnderItsShownName() = runTest {
        staples.staplesFlow.value = listOf(Staple(id = "s1", name = "Salt", presetId = "salt"))
        val result = actions.markStapleRanOut("Соль").done()
        assertEquals(StapleRanOut(staple = "Salt", alreadyListed = false), result)
        assertEquals(listOf("Salt"), listed())
    }

    @Test
    fun theStapleIsListedInTheAppsLanguage() = runTest {
        language = "nb"
        staples.staplesFlow.value = listOf(Staple(id = "s1", name = "Eggs", presetId = "eggs"))
        assertEquals("Egg", actions.markStapleRanOut("eggs").done().staple)
        assertEquals(listOf("Egg"), listed())
    }

    @Test
    fun anOwnStapleIsFoundByItsSingular() = runTest {
        staples.staplesFlow.value = listOf(Staple(id = "s1", name = "Tinned tomatoes"))
        assertEquals("Tinned tomatoes", actions.markStapleRanOut("tinned tomato").done().staple)
    }

    @Test
    fun aStapleAlreadyOnTheListWritesNothing() = runTest {
        staples.staplesFlow.value = listOf(Staple(id = "s1", name = "Salt", presetId = "salt"))
        shopping.entriesFlow.value = listOf(entry("salt"))
        val result = actions.markStapleRanOut("salt").done()
        assertTrue(result.alreadyListed)
        assertEquals(listOf("salt"), listed())
    }

    @Test
    fun aNameThatIsNoStapleIsNotFoundAndWritesNothing() = runTest {
        staples.staplesFlow.value = listOf(Staple(id = "s1", name = "Salt", presetId = "salt"))
        val outcome = actions.markStapleRanOut("caviar")
        assertTrue(outcome is AssistantOutcome.NotFound)
        assertEquals(emptyList<String>(), listed())
    }

    // Add a pantry item

    @Test
    fun omittedValuesGetTheFormsDefaults() = runTest {
        val result = actions.addPantryItem("Greek yogurt", expiry = null, quantity = 0, storageLocation = null).done()
        val saved = pantryRepo.itemsFlow.value.single()
        assertEquals("Greek yogurt", saved.name)
        assertEquals(1, saved.quantity)
        assertEquals(today.plus(7, DateTimeUnit.DAY), saved.expiryDate)
        assertEquals(settings.storageLocationForNewItem(), saved.storageLocation)
        assertTrue(saved.essential)
        assertTrue(saved.notificationsEnabled)
        assertTrue(result.expiryDateAssumed)
        assertFalse(result.storageLocationRecognised)
        assertEquals(today.plus(7, DateTimeUnit.DAY).toJavaLocalDate(), result.expiryDate)
        assertEquals("Spiskammers", result.storageLocation)
    }

    @Test
    fun theRememberedLocationIsTheFallback() = runTest {
        settings = AppSettings(lastUsedStorageLocation = "Freezer")
        actions.addPantryItem("Peas", null, 0, null)
        assertEquals("Freezer", pantryRepo.itemsFlow.value.single().storageLocation)
    }

    @Test
    fun aLocationIsMatchedByItsShownNameOrKeyInAnyCase() = runTest {
        val shown = actions.addPantryItem("Milk", null, 2, "kjøleskap").done()
        assertTrue(shown.storageLocationRecognised)
        assertEquals("Kjøleskap", shown.storageLocation)
        val key = actions.addPantryItem("Ice cream", null, 0, "the freezer").done()
        assertTrue(key.storageLocationRecognised)
        assertEquals(listOf("Fridge", "Freezer"), pantryRepo.itemsFlow.value.map { it.storageLocation })
    }

    @Test
    fun anUnknownLocationFallsBackAndSaysSo() = runTest {
        val result = actions.addPantryItem("Cheese", null, 0, "garage").done()
        assertFalse(result.storageLocationRecognised)
        assertEquals(settings.storageLocationForNewItem(), pantryRepo.itemsFlow.value.single().storageLocation)
    }

    @Test
    fun aGivenDateAndQuantityAreKept() = runTest {
        val date = today.minus(1, DateTimeUnit.DAY)
        val result = actions.addPantryItem("Bread", date, 3, null).done()
        assertFalse(result.expiryDateAssumed)
        assertEquals(date, pantryRepo.itemsFlow.value.single().expiryDate)
        assertEquals(3, result.quantity)
    }

    @Test
    fun aQuantityOutsideOneToNinetyNineOrADateElevenYearsOutIsRefused() = runTest {
        assertTrue(actions.addPantryItem("Rice", null, 100, null) is AssistantOutcome.Invalid)
        assertTrue(actions.addPantryItem("Rice", null, -1, null) is AssistantOutcome.Invalid)
        assertTrue(actions.addPantryItem("Rice", today.plus(11, DateTimeUnit.YEAR), 1, null) is AssistantOutcome.Invalid)
        assertTrue(actions.addPantryItem("   ", null, 1, null) is AssistantOutcome.Invalid)
        assertEquals(emptyList<PantryItem>(), pantryRepo.itemsFlow.value)
    }

    @Test
    fun anAddedItemIsRememberedAndGetsItsReminder() = runTest {
        actions.addPantryItem("Salmon", null, 0, "Fridge")
        val saved = pantryRepo.itemsFlow.value.single()
        assertEquals("Fridge", holder.uiState.value.settings.lastUsedStorageLocation)
        assertTrue("Salmon" in productNames.namesFlow.value)
        assertEquals(1, alarms.size)
        assertNull(holder.uiState.value.homeConfirmation)
        assertTrue(saved.id.startsWith("item_"))
    }

    @Test
    fun aScanInProgressAndTheEntryItFillsInAreLeftAlone() = runTest {
        shopping.entriesFlow.value = listOf(entry("Salmon"))
        holder.beginScanForShoppingListEntry("e_Salmon")
        actions.addPantryItem("Salmon", null, 0, null)
        assertEquals("e_Salmon", holder.uiState.value.scanningShoppingListEntryId)
        assertEquals(listOf("Salmon"), listed())
    }

    // Use one

    @Test
    fun usingOneOfThreeLeavesTwo() = runTest {
        pantryRepo.itemsFlow.value = listOf(item("m", "Milk", quantity = 3))
        val result = actions.useOne("milk").done()
        assertEquals(PantryItemUsed(name = "Milk", remaining = 2, removed = false, addedToShoppingList = false), result)
        assertEquals(2, pantryRepo.itemsFlow.value.single().quantity)
    }

    @Test
    fun theLastUnitOfAnEssentialItemGoesToTheShoppingListAndItsReminderIsCancelled() = runTest {
        val bread = item("b", "Bread", expiry = today.plus(5, DateTimeUnit.DAY))
        pantryRepo.itemsFlow.value = listOf(bread)
        NotificationHelper.scheduleNotification(context, bread)
        assertEquals(1, alarms.size)
        val result = actions.useOne("bread").done()
        assertEquals(PantryItemUsed(name = "Bread", remaining = 0, removed = true, addedToShoppingList = true), result)
        assertEquals(emptyList<PantryItem>(), pantryRepo.itemsFlow.value)
        assertEquals(listOf("Bread"), listed())
        assertEquals(0, alarms.size)
    }

    @Test
    fun theLastUnitOfAnItemThatIsNotEssentialIsOnlyRemoved() = runTest {
        pantryRepo.itemsFlow.value = listOf(item("c", "Cream", essential = false))
        val result = actions.useOne("cream").done()
        assertTrue(result.removed)
        assertFalse(result.addedToShoppingList)
        assertEquals(emptyList<String>(), listed())
    }

    @Test
    fun aNameMatchingSeveralItemsIsRefusedWithACountAndNoNames() = runTest {
        pantryRepo.itemsFlow.value = listOf(item("w", "Whole milk"), item("o", "Oat milk"))
        val outcome = actions.useOne("milk") as AssistantOutcome.Invalid
        assertTrue(outcome.message.startsWith("2 "))
        assertFalse(outcome.message.contains("Whole", ignoreCase = true))
        assertFalse(outcome.message.contains("Oat", ignoreCase = true))
        assertEquals(listOf(1, 1), pantryRepo.itemsFlow.value.map { it.quantity })
    }

    @Test
    fun ofTwoItemsOfOneNameTheOneExpiringFirstIsUsed() = runTest {
        pantryRepo.itemsFlow.value = listOf(
            item("late", "Milk", quantity = 2, expiry = today.plus(9, DateTimeUnit.DAY)),
            item("soon", "Milk", quantity = 2, expiry = today.plus(2, DateTimeUnit.DAY))
        )
        actions.useOne("Milk")
        assertEquals(mapOf("late" to 2, "soon" to 1), pantryRepo.itemsFlow.value.associate { it.id to it.quantity })
    }

    @Test
    fun aPartOfANameFindsTheOneItemThatHasIt() = runTest {
        pantryRepo.itemsFlow.value = listOf(item("w", "Whole milk", quantity = 2), item("b", "Bread"))
        assertEquals("Whole milk", actions.useOne("milk").done().name)
    }

    @Test
    fun aNameThatMatchesNothingIsNotFound() = runTest {
        pantryRepo.itemsFlow.value = listOf(item("b", "Bread"))
        assertTrue(actions.useOne("caviar") is AssistantOutcome.NotFound)
        assertEquals(1, pantryRepo.itemsFlow.value.single().quantity)
    }
}
