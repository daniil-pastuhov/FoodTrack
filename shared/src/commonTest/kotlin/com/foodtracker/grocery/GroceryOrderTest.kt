package com.foodtracker.grocery

import com.foodtracker.model.ShoppingListEntry
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** What grocery_providers.json can't hold (non-finite numbers, the fallback client); the table
 *  itself is run by GroceryProvidersFixtureTest. */
class GroceryOrderTest {

    private val entry = ShoppingListEntry(id = "e1", productName = "Lettmelk", addedDate = LocalDate(2026, 12, 1))

    @Test
    fun nonFiniteAmountsFormatAsZero() {
        assertEquals("0,00 kr", formatNok(Double.NaN))
        assertEquals("0,00 kr", formatNok(Double.POSITIVE_INFINITY))
        assertEquals("0,00 kr", formatNok(Double.NEGATIVE_INFINITY))
    }

    @Test
    fun whitespaceIsCollapsedWhateverItsKind() {
        assertEquals("a b c", collapseGroceryWhitespace(" a  b \u001cc\r\n"))
        // NEL and the zero-width space are not whitespace here (nor in the iOS port).
        assertEquals("a\u0085b​c", collapseGroceryWhitespace("a\u0085b​c"))
    }

    @Test
    fun fallbackClientLinksToTheStoreSearch() = runTest {
        val client = FallbackGroceryCatalogClient
        assertFalse(client.isCatalogAvailable())
        assertEquals(
            GroceryMatchOutcome.SearchFallback("https://meny.no/sok?query=Lettmelk&expanded=products"),
            client.lookupEntry(entry, GroceryProviderRegistry.MENY_NO)
        )
        assertEquals(
            GroceryMatchOutcome.SearchFallback("https://oda.com/no/search/products/?q=Tine%20melk"),
            client.lookupEntry(entry, GroceryProviderRegistry.ODA_NO, queryOverride = " Tine  melk ")
        )
        assertEquals(
            GroceryMatchOutcome.SearchFallback("https://meny.no/sok?query=Lettmelk&expanded=products"),
            client.lookupEntry(entry, GroceryProviderRegistry.MENY_NO, queryOverride = "  ")
        )
    }

    @Test
    fun aStaleSelectionIndexReadsAsNoSelection() {
        val line = GroceryOrderLine(entry = entry, outcome = GroceryMatchOutcome.Matched(emptyList()), selectedCandidateIndex = 3)
        assertEquals(null, line.selectedCandidate)
        assertEquals("https://meny.no/sok?query=Lettmelk&expanded=products", line.openUrl(GroceryProviderRegistry.MENY_NO))
    }
}
