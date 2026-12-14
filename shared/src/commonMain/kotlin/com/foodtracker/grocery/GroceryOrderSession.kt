package com.foodtracker.grocery

import com.foodtracker.model.ShoppingListEntry

data class GroceryOrderLine(
    val entry: ShoppingListEntry,
    val included: Boolean = true,
    val searchQuery: String = entry.productName,
    val isLoading: Boolean = false,
    val outcome: GroceryMatchOutcome? = null,
    val selectedCandidateIndex: Int = 0,
    val openedInStore: Boolean = false
) {
    val candidates: List<GroceryProductCandidate>
        get() = (outcome as? GroceryMatchOutcome.Matched)?.candidates.orEmpty()

    val selectedCandidate: GroceryProductCandidate?
        get() = candidates.getOrNull(selectedCandidateIndex)

    /** The page "Open" goes to. A selected product: the shop's page for its EAN where the shop
     *  has one ([GroceryProvider.productUrl]; the catalog's link can point at another product
     *  there), else the catalog's link. No product: the search fallback, else a search for the
     *  line's query (the list's own name unless the person searched again). */
    fun openUrl(provider: GroceryProvider): String =
        selectedCandidate?.let { provider.productUrl(it.ean) ?: it.url }
            ?: (outcome as? GroceryMatchOutcome.SearchFallback)?.searchUrl
            ?: provider.searchUrl(searchQuery)

    val lineEstimatedNok: Double?
        get() = selectedCandidate?.priceNok?.let { it * entry.quantity.coerceAtLeast(1) }
}

data class GroceryOrderSession(
    val provider: GroceryProvider,
    val lines: List<GroceryOrderLine>,
    val catalogEnabled: Boolean = false
) {
    val isMatching: Boolean
        get() = lines.any { it.isLoading }

    val includedCount: Int
        get() = lines.count { it.included }

    val openedCount: Int
        get() = lines.count { it.openedInStore }

    /** Estimated NOK total across all included rows that currently have a priced selection; null if none. */
    fun estimatedTotalNok(): Double? {
        var total = 0.0
        var hasPrice = false
        for (line in lines) {
            if (!line.included) continue
            val price = line.lineEstimatedNok ?: continue
            total += price
            hasPrice = true
        }
        return if (hasPrice) total else null
    }

    /** What "Remove N ordered items" takes off the list: only the rows opened in the shop, never
     *  an unopened one (it may not have been bought). Empty when none is opened, and then the
     *  action isn't shown. */
    fun removableEntryIds(): Set<String> =
        lines.filter { it.openedInStore }.map { it.entry.id }.toSet()

    fun nextUnopenedLine(): GroceryOrderLine? =
        lines.firstOrNull { it.included && !it.openedInStore && !it.isLoading }

    fun withLineUpdated(entryId: String, transform: (GroceryOrderLine) -> GroceryOrderLine): GroceryOrderSession =
        copy(lines = lines.map { if (it.entry.id == entryId) transform(it) else it })

    fun withCandidateSelected(entryId: String, index: Int): GroceryOrderSession =
        withLineUpdated(entryId) { line ->
            if (index in line.candidates.indices) line.copy(selectedCandidateIndex = index) else line
        }

    fun withToggled(entryId: String): GroceryOrderSession =
        withLineUpdated(entryId) { line -> line.copy(included = !line.included) }

    fun withMarkedOpened(entryId: String): GroceryOrderSession =
        withLineUpdated(entryId) { line -> line.copy(openedInStore = true) }

    /** A new lookup for the line under [query] (blank keeps the entry's name): loading, the old
     *  outcome and selection dropped, the opened mark kept. */
    fun withSearching(entryId: String, query: String): GroceryOrderSession =
        withLineUpdated(entryId) { line ->
            line.copy(
                searchQuery = query.takeIf { it.isNotBlank() } ?: line.entry.productName,
                isLoading = true,
                outcome = null,
                selectedCandidateIndex = 0
            )
        }

    /** A lookup's answer for the line: loading ends and the first candidate is selected. A
     *  [GroceryMatchOutcome.Matched] list is ranked against the line's search query. */
    fun withOutcome(entryId: String, outcome: GroceryMatchOutcome): GroceryOrderSession =
        withLineUpdated(entryId) { line ->
            val ranked = if (outcome is GroceryMatchOutcome.Matched) {
                GroceryMatchOutcome.Matched(rankGroceryCandidates(line.searchQuery, outcome.candidates))
            } else outcome
            line.copy(isLoading = false, outcome = ranked, selectedCandidateIndex = 0)
        }

    companion object {
        fun create(
            entries: List<ShoppingListEntry>,
            provider: GroceryProvider,
            catalogEnabled: Boolean
        ): GroceryOrderSession = GroceryOrderSession(
            provider = provider,
            lines = entries.map { entry ->
                GroceryOrderLine(
                    entry = entry,
                    isLoading = catalogEnabled,
                    outcome = if (catalogEnabled) null else GroceryMatchOutcome.SearchFallback(provider.searchUrl(entry.productName))
                )
            },
            catalogEnabled = catalogEnabled
        )
    }
}
