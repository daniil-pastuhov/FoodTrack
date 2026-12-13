package com.foodtracker.android.recipe.paid

import com.foodtracker.grocery.GroceryCallError
import com.foodtracker.grocery.GroceryPriceEntry
import com.foodtracker.grocery.GroceryPriceReply
import com.foodtracker.grocery.GroceryProductCandidate
import com.foodtracker.grocery.GroceryResult
import com.foodtracker.grocery.GroceryServer
import com.foodtracker.grocery.groceryCandidatesOf
import com.foodtracker.grocery.groceryPriceReplyOf
import com.foodtracker.grocery.groceryPriceRequestJson
import com.foodtracker.grocery.grocerySearchRequestJson
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.functions.FirebaseFunctionsException
import com.google.firebase.functions.HttpsCallableOptions
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * `priceGroceryList` and `searchGroceryCatalog` (functions/CONTRACT.md), over the paid route's
 * Firebase ([RecipeFirebase]: App Check and the emulators set up on first use). An ordinary App
 * Check token, never a limited-use one: neither callable consumes it. Asked only for an account
 * that already exists; with no user it answers [GroceryCallError.UNAVAILABLE] without calling, so
 * no account is ever made for this. Nothing is logged.
 */
class FirebaseGroceryServer(private val firebase: RecipeFirebase) : GroceryServer {

    override suspend fun priceList(entries: List<GroceryPriceEntry>): GroceryResult<GroceryPriceReply> {
        if (entries.isEmpty()) return GroceryResult.Ok(GroceryPriceReply(emptyList(), emptyList()))
        return call("priceGroceryList", groceryPriceRequestJson(entries), PRICE_TIMEOUT_SECONDS, ::groceryPriceReplyOf)
    }

    override suspend fun search(chainCode: String, query: String?, ean: String?): GroceryResult<List<GroceryProductCandidate>> {
        val request = grocerySearchRequestJson(chainCode, query, ean) ?: return GroceryResult.Ok(emptyList())
        return call("searchGroceryCatalog", request, SEARCH_TIMEOUT_SECONDS, ::groceryCandidatesOf)
    }

    private suspend fun <T> call(name: String, data: JsonElement, timeoutSeconds: Long, read: (JsonElement) -> T?): GroceryResult<T> {
        // Never makes a user: these callables are for an account that already exists.
        if (firebase.auth().currentUser == null) return GroceryResult.Failed(GroceryCallError.UNAVAILABLE)
        return try {
            val options = HttpsCallableOptions.Builder().setLimitedUseAppCheckTokens(false).build()
            val callable = firebase.functions().getHttpsCallable(name, options).apply { setTimeout(timeoutSeconds, TimeUnit.SECONDS) }
            val reply = callable.call(data.toCallableData()).awaitResult().getData().toJsonElement()
            read(reply)?.let { GroceryResult.Ok(it) } ?: GroceryResult.Failed(GroceryCallError.UNAVAILABLE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFunctionsException) {
            GroceryResult.Failed(groceryErrorOf(e.code, (e.details as? Map<*, *>)?.get("reason") as? String, e.cause))
        } catch (e: FirebaseNetworkException) {
            GroceryResult.Failed(GroceryCallError.OFFLINE)
        } catch (e: IOException) {
            GroceryResult.Failed(GroceryCallError.OFFLINE)
        } catch (e: Exception) {
            GroceryResult.Failed(GroceryCallError.UNAVAILABLE)
        }
    }

    private companion object {
        /** Five entries: a name search each (cached a week) and one bulk price call. */
        const val PRICE_TIMEOUT_SECONDS = 60L
        const val SEARCH_TIMEOUT_SECONDS = 30L
    }
}

/**
 * A grocery call's failure (functions/CONTRACT.md "`priceGroceryList`"): Kassalapp's limit or the
 * function's throttle (`RATE_LIMITED`, or `resource-exhausted` without a reason) is busy; no
 * connection is offline; `CATALOG_UNAVAILABLE` (not a tester, Kassalapp down) and everything else
 * is unavailable, never retried in a loop.
 */
internal fun groceryErrorOf(code: FirebaseFunctionsException.Code, reason: String?, cause: Throwable?): GroceryCallError = when {
    reason == "RATE_LIMITED" -> GroceryCallError.RATE_LIMITED
    reason == "CATALOG_UNAVAILABLE" -> GroceryCallError.UNAVAILABLE
    code == FirebaseFunctionsException.Code.RESOURCE_EXHAUSTED -> GroceryCallError.RATE_LIMITED
    code == FirebaseFunctionsException.Code.DEADLINE_EXCEEDED -> GroceryCallError.OFFLINE
    code == FirebaseFunctionsException.Code.UNAVAILABLE && reason.isNullOrEmpty() -> GroceryCallError.OFFLINE
    code == FirebaseFunctionsException.Code.INTERNAL && (cause is IOException || cause is FirebaseNetworkException) -> GroceryCallError.OFFLINE
    else -> GroceryCallError.UNAVAILABLE
}
