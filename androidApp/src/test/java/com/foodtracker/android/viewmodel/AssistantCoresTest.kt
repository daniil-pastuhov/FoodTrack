package com.foodtracker.android.viewmodel

import com.foodtracker.android.perf.FakeCategoryPreferenceRepository
import com.foodtracker.android.perf.FakeLocalProductRepository
import com.foodtracker.android.perf.FakePantryRepository
import com.foodtracker.android.perf.FakeProductNameRepository
import com.foodtracker.android.perf.FakeSettingsRepository
import com.foodtracker.android.perf.FakeShoppingListRepository
import com.foodtracker.android.perf.FakeShoppingSectionRepository
import com.foodtracker.model.PantryItem
import com.foodtracker.model.ShoppingListEntry
import com.foodtracker.util.DateUtils
import com.foodtracker.viewmodel.PantryStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

/** PantryStateHolder's suspend cores for the assistant actions, and the launch-based functions
 *  that are now thin wrappers over them. */
class AssistantCoresTest {

    private val today = DateUtils.today()
    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val pantry = FakePantryRepository()
    private val shopping = FakeShoppingListRepository()
    private val names = FakeProductNameRepository()
    private val holder = PantryStateHolder(
        repository = pantry,
        settingsRepository = FakeSettingsRepository(),
        shoppingListRepository = shopping,
        productNameRepository = names,
        localProductRepository = FakeLocalProductRepository(),
        categoryPreferenceRepository = FakeCategoryPreferenceRepository(),
        shoppingSectionRepository = FakeShoppingSectionRepository(),
        uncategorizedLabel = "Other",
        coroutineScope = scope,
        computationContext = EmptyCoroutineContext
    )

    @After
    fun tearDown() = scope.cancel()

    private fun item(id: String, name: String, quantity: Int = 1, essential: Boolean = true) =
        PantryItem(id = id, name = name, expiryDate = today, addedDate = today, quantity = quantity, essential = essential)

    private fun listed() = shopping.entriesFlow.value.map { it.productName }

    @Test
    fun addShoppingListEntriesNowReturnsHowManyWereAdded() = runTest {
        shopping.entriesFlow.value = listOf(ShoppingListEntry(id = "e", productName = "Milk", addedDate = today))
        assertEquals(2, holder.addShoppingListEntriesNow(listOf(" milk ", "Eggs", "eggs", "Tea", " ")))
        assertEquals(listOf("Milk", "Eggs", "Tea"), listed())
        assertEquals(listOf("Eggs", "Tea"), names.namesFlow.value)
    }

    @Test
    fun theWrapperStillReportsTheCountAndSkipsAnEmptyList() {
        var reported: Int? = null
        holder.addShoppingListEntries(listOf("Eggs", "Tea")) { reported = it }
        assertEquals(2, reported)
        reported = null
        holder.addShoppingListEntries(listOf(" ", "")) { reported = it }
        assertNull(reported)
    }

    @Test
    fun decrementQuantityNowSaysWhatItDid() = runTest {
        pantry.itemsFlow.value = listOf(item("m", "Milk", quantity = 2), item("b", "Bread"), item("c", "Cream", essential = false))
        val removed = mutableListOf<String>()

        val milk = holder.decrementQuantityNow("m") { removed += it.id }!!
        assertEquals(PantryStateHolder.Decremented(item("m", "Milk", quantity = 2), false, 1, false), milk)

        val bread = holder.decrementQuantityNow("b") { removed += it.id }!!
        assertEquals(PantryStateHolder.Decremented(item("b", "Bread"), true, 0, true), bread)

        val cream = holder.decrementQuantityNow("c") { removed += it.id }!!
        assertEquals(PantryStateHolder.Decremented(item("c", "Cream", essential = false), true, 0, false), cream)

        assertEquals(listOf("b", "c"), removed)
        assertEquals(listOf("Bread"), listed())
        assertNull(holder.decrementQuantityNow("gone"))
    }

    @Test
    fun anEssentialItemAlreadyOnTheListIsNotCountedAsAdded() = runTest {
        pantry.itemsFlow.value = listOf(item("b", "Bread"))
        shopping.entriesFlow.value = listOf(ShoppingListEntry(id = "e", productName = "bread", addedDate = today))
        assertEquals(false, holder.decrementQuantityNow("b")!!.addedToShoppingList)
        assertEquals(listOf("bread"), listed())
    }

    @Test
    fun theDecrementWrapperBehavesAsBefore() {
        pantry.itemsFlow.value = listOf(item("m", "Milk", quantity = 2), item("b", "Bread"))
        val removed = mutableListOf<String>()
        holder.decrementQuantity("m") { gone, _ -> removed += gone.id }
        holder.decrementQuantity("b") { gone, _ -> removed += gone.id }
        assertEquals(listOf(item("m", "Milk", quantity = 1)), pantry.itemsFlow.value)
        assertEquals(listOf("b"), removed)
        assertEquals(listOf("Bread"), listed())
    }

    @Test
    fun undoingTheLastUnitKeepsAnEntryThatWasThereBefore() {
        val own = ShoppingListEntry(id = "e", productName = "bread", addedDate = today, quantity = 3)
        val bread = item("b", "Bread")
        pantry.itemsFlow.value = listOf(bread)
        shopping.entriesFlow.value = listOf(own)

        holder.decrementQuantity("b") { gone, added -> holder.restoreItem(gone, removedFromShoppingList = added) }
        assertEquals(listOf(bread), pantry.itemsFlow.value)
        assertEquals(listOf(own), shopping.entriesFlow.value)

        holder.moveToShoppingList("b") { gone, added -> holder.restoreItem(gone, removedFromShoppingList = added) }
        assertEquals(listOf(bread), pantry.itemsFlow.value)
        assertEquals(listOf(own), shopping.entriesFlow.value)
    }

    @Test
    fun undoingTheLastUnitTakesBackTheEntryItAdded() {
        val bread = item("b", "Bread")
        pantry.itemsFlow.value = listOf(bread)
        val listedAtRemoval = mutableListOf<List<String>>()

        holder.decrementQuantity("b") { gone, added ->
            listedAtRemoval += listed()
            holder.restoreItem(gone, removedFromShoppingList = added)
        }
        holder.moveToShoppingList("b") { gone, added ->
            listedAtRemoval += listed()
            holder.restoreItem(gone, removedFromShoppingList = added)
        }
        assertEquals(listOf(listOf("Bread"), listOf("Bread")), listedAtRemoval)
        assertEquals(listOf(bread), pantry.itemsFlow.value)
        assertEquals(emptyList<String>(), listed())
    }

    @Test
    fun aSaveTakesTheEntryItsFormWasFillingInEvenWhenTheFormGoesFirst() = runTest {
        // The form's route goes, and with it the entry id, before the save's coroutine runs.
        val queued = PantryStateHolder(
            repository = pantry,
            settingsRepository = FakeSettingsRepository(),
            shoppingListRepository = shopping,
            productNameRepository = names,
            localProductRepository = FakeLocalProductRepository(),
            categoryPreferenceRepository = FakeCategoryPreferenceRepository(),
            shoppingSectionRepository = FakeShoppingSectionRepository(),
            uncategorizedLabel = "Other",
            coroutineScope = backgroundScope,
            computationContext = EmptyCoroutineContext
        )
        shopping.entriesFlow.value = listOf("Milk", "Eggs").map { ShoppingListEntry(id = it, productName = it, addedDate = today) }

        queued.beginScanForShoppingListEntry("Milk")
        queued.saveItem(item("m", "Milk"))
        queued.clearScanState()
        testScheduler.runCurrent()
        assertEquals(listOf("Eggs"), listed())

        // A form left without saving: the next new item takes nothing off the list.
        queued.beginScanForShoppingListEntry("Eggs")
        queued.clearScanState()
        queued.saveItem(item("t", "Tea"))
        testScheduler.runCurrent()
        assertEquals(listOf("Eggs"), listed())
        assertEquals(listOf("m", "t"), pantry.itemsFlow.value.map { it.id })
    }

    @Test
    fun saveNewItemQuietlySavesRemembersAndLeavesTheScanAlone() = runTest {
        shopping.entriesFlow.value = listOf(ShoppingListEntry(id = "e", productName = "Salmon", addedDate = today))
        holder.beginScanForShoppingListEntry("e")
        val salmon = item("s", "Salmon").copy(storageLocation = "Fridge")
        holder.saveNewItemQuietly(salmon)
        assertEquals(listOf(salmon), pantry.itemsFlow.value)
        assertEquals("Fridge", holder.uiState.value.settings.lastUsedStorageLocation)
        assertEquals(listOf("Salmon"), names.namesFlow.value)
        assertEquals("e", holder.uiState.value.scanningShoppingListEntryId)
        assertEquals(listOf("Salmon"), listed())
        assertNull(holder.uiState.value.homeConfirmation)
    }
}
