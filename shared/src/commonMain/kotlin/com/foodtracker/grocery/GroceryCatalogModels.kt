package com.foodtracker.grocery

import com.foodtracker.match.NameSimilarity
import com.foodtracker.model.ShoppingListEntry
import kotlin.math.round

data class GroceryProductCandidate(
    val id: String,
    val name: String,
    val brand: String? = null,
    val ean: String? = null,
    val imageUrl: String? = null,
    val priceNok: Double? = null,
    val unitPriceLabel: String? = null,
    val url: String
)

sealed interface GroceryMatchOutcome {
    data class Matched(val candidates: List<GroceryProductCandidate>) : GroceryMatchOutcome
    data class SearchFallback(val searchUrl: String) : GroceryMatchOutcome
    data object Offline : GroceryMatchOutcome
    data object RateLimited : GroceryMatchOutcome
}

/**
 * Ranks [candidates] against [entryName] using [NameSimilarity.score] (exact > substring > Jaccard),
 * preserving the API's order when scores tie.
 */
fun rankGroceryCandidates(
    entryName: String,
    candidates: List<GroceryProductCandidate>
): List<GroceryProductCandidate> {
    if (candidates.size <= 1) return candidates
    return candidates
        .mapIndexed { index, candidate -> Triple(candidate, NameSimilarity.score(entryName, candidate.name), index) }
        .sortedWith(compareByDescending<Triple<GroceryProductCandidate, Double, Int>> { it.second }.thenBy { it.third })
        .map { it.first }
}

/**
 * Formats a NOK amount concisely (`"24,90 kr"` / `"24.90 kr"` via caller's decimal separator):
 * rounded to øre half to even ([round]; iOS `.toNearestOrEven`), no grouping, a negative or
 * non-finite amount shown as 0.
 */
fun formatNok(amount: Double, decimalComma: Boolean = true): String {
    val cents = if (amount.isFinite()) round(amount * 100.0).toLong().coerceIn(0L, MAX_NOK_CENTS) else 0L
    val whole = cents / 100L
    val frac = (cents % 100L).toString().padStart(2, '0')
    val sep = if (decimalComma) ',' else '.'
    return "$whole$sep$frac kr"
}

/** 10^13 øre: far above any basket, and well inside a Double's exact integers and a Long. */
private const val MAX_NOK_CENTS = 10_000_000_000_000L

/** Client seam for resolving shopping list entries against a grocery chain's catalog. */
interface GroceryCatalogClient {
    /** Whether server-backed catalog lookup is currently enabled for this install/account. */
    fun isCatalogAvailable(): Boolean = false

    suspend fun lookupEntry(
        entry: ShoppingListEntry,
        provider: GroceryProvider,
        queryOverride: String? = null
    ): GroceryMatchOutcome
}

/** Used when Kassalapp is not enabled (non-testers, signed-out installs, sideloaded builds). */
object FallbackGroceryCatalogClient : GroceryCatalogClient {
    override fun isCatalogAvailable(): Boolean = false

    override suspend fun lookupEntry(
        entry: ShoppingListEntry,
        provider: GroceryProvider,
        queryOverride: String?
    ): GroceryMatchOutcome = GroceryMatchOutcome.SearchFallback(
        provider.searchUrl(queryOverride?.takeIf { it.isNotBlank() } ?: entry.productName)
    )
}
