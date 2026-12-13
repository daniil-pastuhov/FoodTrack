package com.foodtracker.android.viewmodel

import com.foodtracker.android.perf.FakeCategoryPreferenceRepository
import com.foodtracker.android.perf.FakeLocalProductRepository
import com.foodtracker.android.perf.FakePantryRepository
import com.foodtracker.android.perf.FakeProductNameRepository
import com.foodtracker.android.perf.FakeSettingsRepository
import com.foodtracker.android.perf.FakeShoppingListRepository
import com.foodtracker.android.perf.FakeShoppingSectionRepository
import com.foodtracker.model.AmountUnit
import com.foodtracker.model.AppSettings
import com.foodtracker.model.ItemAmount
import com.foodtracker.model.PantryItem
import com.foodtracker.util.DateUtils
import com.foodtracker.viewmodel.PantryStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.plus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

/**
 * An item's weight or volume is remembered per product from the add and edit form (by barcode and
 * by name, a choice of none included), and a new item added elsewhere takes it
 * ([PantryStateHolder.saveItem], [PantryStateHolder.rememberedAmountFor]).
 */
class ItemAmountMemoryTest {

    private class Fixture {
        val pantry = FakePantryRepository(emptyList())
        val names = FakeProductNameRepository()
        val products = FakeLocalProductRepository()
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
        val stateHolder = PantryStateHolder(
            repository = pantry,
            settingsRepository = FakeSettingsRepository(AppSettings()),
            shoppingListRepository = FakeShoppingListRepository(),
            productNameRepository = names,
            localProductRepository = products,
            categoryPreferenceRepository = FakeCategoryPreferenceRepository(),
            shoppingSectionRepository = FakeShoppingSectionRepository(),
            uncategorizedLabel = "Other",
            coroutineScope = scope,
            computationContext = EmptyCoroutineContext
        )

        fun close() = scope.cancel()
    }

    private val ml400 = ItemAmount(40000, AmountUnit.MILLILITRE)
    private val kg1 = ItemAmount(100, AmountUnit.KILOGRAM)

    private fun item(id: String, name: String, barcode: String? = null, amount: ItemAmount? = null) = PantryItem(
        id = id,
        name = name,
        barcode = barcode,
        expiryDate = DateUtils.today().plus(DatePeriod(days = 7)),
        addedDate = DateUtils.today(),
        amount = amount?.canonical
    )

    private fun test(body: suspend Fixture.() -> Unit) = runBlocking {
        val fixture = Fixture()
        try {
            fixture.body()
        } finally {
            fixture.close()
        }
    }

    @Test
    fun theFormsChoiceIsRememberedByBarcodeAndByName() = test {
        stateHolder.saveItem(item("a", "Milk", "5000", ml400), amountChosen = true)

        assertEquals(ml400, stateHolder.rememberedAmountFor("5000", null))
        assertEquals("the name alone finds it too", ml400, stateHolder.rememberedAmountFor(null, "  milk "))
        assertNull("another product has nothing", stateHolder.rememberedAmountFor("6000", "Bread"))
    }

    @Test
    fun clearingTheAmountIsRememberedAndWinsOverTheName() = test {
        stateHolder.saveItem(item("a", "Milk", null, ml400), amountChosen = true)
        // The same name under a barcode, saved without an amount: none is the barcode's choice.
        stateHolder.saveItem(item("b", "Milk", "5000", null), amountChosen = true)

        assertNull(stateHolder.rememberedAmountFor("5000", "Milk"))
        assertNull("the name's choice is none now too", stateHolder.rememberedAmountFor(null, "Milk"))
        assertEquals("", names.lastAmounts["milk"])
        assertEquals("", products.lastAmounts["5000"])
    }

    @Test
    fun theBarcodesChoiceWinsOverTheNames() = test {
        stateHolder.saveItem(item("a", "Rice", "7000", kg1), amountChosen = true)
        stateHolder.saveItem(item("b", "Rice", null, ml400), amountChosen = true)

        assertEquals(kg1, stateHolder.rememberedAmountFor("7000", "Rice"))
        assertEquals(ml400, stateHolder.rememberedAmountFor(null, "Rice"))
    }

    @Test
    fun aSaveFromElsewhereTakesTheRememberedAmountAndRemembersNothing() = test {
        stateHolder.saveItem(item("a", "Milk", "5000", ml400), amountChosen = true)

        // A batch row or a receipt line: nobody chose an amount there.
        stateHolder.saveItem(item("b", "Milk", "5000"))
        assertEquals("400 ml", pantry.getItem("b")?.amount)
        stateHolder.saveItem(item("c", "milk"))
        assertEquals("by name too", "400 ml", pantry.getItem("c")?.amount)
        stateHolder.saveItem(item("d", "Bread"))
        assertNull("nothing remembered, nothing taken", pantry.getItem("d")?.amount)
        assertNull("and nothing learnt from it", names.lastAmounts["bread"])
    }

    @Test
    fun editingFromElsewhereNeverAddsAnAmount() = test {
        stateHolder.saveItem(item("a", "Milk", null, null), amountChosen = true)
        stateHolder.saveItem(item("b", "Milk", null, ml400), amountChosen = true)
        // Saving "a" again from outside the form (an existing item) keeps what it had: none.
        stateHolder.saveItem(item("a", "Milk", null, null))
        assertNull(pantry.getItem("a")?.amount)
    }
}
