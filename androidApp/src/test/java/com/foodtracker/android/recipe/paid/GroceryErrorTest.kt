package com.foodtracker.android.recipe.paid

import com.foodtracker.grocery.GroceryCallError
import com.google.firebase.functions.FirebaseFunctionsException.Code
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/** How a grocery callable's failure reads (functions/CONTRACT.md "`priceGroceryList`"): busy keeps
 *  what was priced, offline and the rest are screen errors. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GroceryErrorTest {

    @Test
    fun theLimitIsBusyWhateverTheCode() {
        assertEquals(GroceryCallError.RATE_LIMITED, groceryErrorOf(Code.RESOURCE_EXHAUSTED, "RATE_LIMITED", null))
        assertEquals(GroceryCallError.RATE_LIMITED, groceryErrorOf(Code.RESOURCE_EXHAUSTED, null, null))
        assertEquals(GroceryCallError.RATE_LIMITED, groceryErrorOf(Code.UNAVAILABLE, "RATE_LIMITED", null))
    }

    @Test
    fun aCatalogThatIsOffOrNotForThisAccountIsUnavailableNotOffline() {
        assertEquals(GroceryCallError.UNAVAILABLE, groceryErrorOf(Code.UNAVAILABLE, "CATALOG_UNAVAILABLE", null))
        assertEquals(GroceryCallError.UNAVAILABLE, groceryErrorOf(Code.PERMISSION_DENIED, "CATALOG_UNAVAILABLE", null))
        assertEquals(GroceryCallError.UNAVAILABLE, groceryErrorOf(Code.INVALID_ARGUMENT, "INVALID_REQUEST", null))
        assertEquals(GroceryCallError.UNAVAILABLE, groceryErrorOf(Code.UNAUTHENTICATED, null, null))
        assertEquals(GroceryCallError.UNAVAILABLE, groceryErrorOf(Code.INTERNAL, null, null))
    }

    @Test
    fun noConnectionIsOffline() {
        assertEquals(GroceryCallError.OFFLINE, groceryErrorOf(Code.UNAVAILABLE, null, null))
        assertEquals(GroceryCallError.OFFLINE, groceryErrorOf(Code.DEADLINE_EXCEEDED, null, null))
        assertEquals(GroceryCallError.OFFLINE, groceryErrorOf(Code.INTERNAL, null, IOException("reset")))
    }
}
