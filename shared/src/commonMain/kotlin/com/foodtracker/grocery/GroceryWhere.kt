package com.foodtracker.grocery

import com.foodtracker.model.AppSettings
import com.foodtracker.model.ShoppingListEntry
import com.foodtracker.viewmodel.PantryUiState
import com.foodtracker.viewmodel.ShoppingRow

/**
 * "Where to buy it" and the shopping list's Shopping card, as pure rules over the state the
 * [GroceryStateHolder] keeps (docs/design/src/pages/grocery.html; owner's decisions 2026-12-12,
 * docs/design/grocery-plan.md "C"). The split itself is [planGroceries].
 */

/** The shopping list's Shopping card: shown while the list has entries and a country is set. */
data class GroceryCard(
    /** The online shop in Settings ("Order online at Meny"). */
    val shop: GroceryProvider,
    /** Where to buy it is offered: a tester's existing account ([GroceryAccess.catalog]). */
    val compares: Boolean,
    /** The person's chains the server lists now, in their order; empty before they chose. */
    val chains: List<String>
)

fun groceryCardOf(settings: AppSettings, deviceRegion: String?, access: GroceryAccess, listIsEmpty: Boolean): GroceryCard? {
    if (listIsEmpty) return null
    val country = groceryCountryOf(settings.groceryCountryCode, deviceRegion) ?: return null
    val shop = GroceryProviderRegistry.resolveProvider(settings.groceryProviderId, country.code) ?: return null
    return GroceryCard(shop, access.catalog, if (access.catalog) groceryShownChains(settings.groceryChains, access.chains) else emptyList())
}

/** The list's entries in the order the list shows them (sections in order, each in its own
 *  order), a collapsed section's entries included where its rows would be. */
fun groceryEntriesInListOrder(state: PantryUiState): List<ShoppingListEntry> {
    val shown = state.shoppingRows.filterIsInstance<ShoppingRow.Item>().map { it.entry }
    val shownIds = shown.mapTo(HashSet()) { it.id }
    val bySection = state.shoppingList.filter { it.id !in shownIds }.groupBy { it.sectionId }
    val out = ArrayList<ShoppingListEntry>(state.shoppingList.size)
    val placed = HashSet<String?>()
    for (row in state.shoppingRows) {
        when (row) {
            is ShoppingRow.Header -> {
                placed += row.section.id
                // A collapsed section has its header and no rows: its entries go here.
                bySection[row.section.id]?.sortedBy { it.sortOrder }?.let(out::addAll)
            }
            is ShoppingRow.Item -> out += row.entry
        }
    }
    bySection.filterKeys { it !in placed }.values.flatten().sortedBy { it.sortOrder }.let(out::addAll)
    return out.distinctBy { it.id }
}

/** A plan and the one quiet line it may carry. */
data class GroceryWhereResult(
    val plan: GroceryPlan,
    /** "A second shop would save 4,20 kr.": the plan uses one shop though more were allowed, and a
     *  second would save more than nothing but less than the 10 kr floor (øre); else null. */
    val secondShopWouldSaveOre: Long? = null
)

/**
 * The plan for [entries] (list order) from what was [priced] (by entry id), leaving out [leftOut],
 * at the person's [chains] (already the shown ones), at most [maxShops] shops. An entry's price at
 * a chain is the price of one × its quantity on the list. Entries not priced yet (busy) and those
 * with no product or no recent price at the chains are not priced.
 */
fun groceryWhereResult(
    entries: List<ShoppingListEntry>,
    priced: Map<String, GroceryPricedItem>,
    leftOut: Set<String>,
    chains: List<String>,
    maxShops: Int
): GroceryWhereResult {
    val items = entries.filter { it.id !in leftOut }.map { entry ->
        val item = priced[entry.id]
        val prices = if (item?.product == null) emptyMap() else item.prices
            .filter { it.chain in chains }
            .associate { it.chain to it.priceNok * entry.quantity.coerceAtLeast(1) }
        GroceryPlanItem(entry.id, entry.productName, prices)
    }
    val request = GroceryPlanRequest(items, chains, maxShops)
    val plan = planGroceries(request)
    var wouldSave: Long? = null
    if (plan.groups.size == 1 && maxShops >= 2 && chains.size >= 2) {
        val freer = planGroceries(request.copy(minExtraShopSavingOre = 1))
        val saving = plan.totalOre - freer.totalOre
        if (freer.groups.size >= 2 && saving > 0 && saving < request.minExtraShopSavingOre) wouldSave = saving
    }
    return GroceryWhereResult(plan, wouldSave)
}

/** A row's prices, one of each at every chain the reply lists: the person's [mine] first, then the
 *  rest ("Not one of your shops"), each part cheapest first. */
fun groceryRowPrices(item: GroceryPricedItem, mine: List<String>): Pair<List<GroceryChainPrice>, List<GroceryChainPrice>> {
    val sorted = item.prices.sortedBy { it.priceNok }
    return sorted.filter { it.chain in mine } to sorted.filter { it.chain !in mine }
}

/** Which chain "Not this product" searches: the row's own when it is an online shop, else the
 *  first of the person's that is, else the online shop in Settings. */
fun groceryChooserChain(rowChain: String?, mine: List<String>, settingsShop: GroceryProvider?): String =
    rowChain?.takeIf { groceryOnlineShopOf(it) != null }
        ?: mine.firstOrNull { groceryOnlineShopOf(it) != null }
        ?: settingsShop?.kassalChainCode
        ?: GroceryProviderRegistry.MENY_NO.kassalChainCode

/** The shopping list and settings as [GroceryStateHolder] uses them. */
class PantryGroceryList(
    private val pantry: com.foodtracker.viewmodel.PantryStateHolder,
    private val deviceRegion: () -> String?
) : GroceryListSource {
    override fun entries(): List<ShoppingListEntry> = groceryEntriesInListOrder(pantry.uiState.value)
    override fun storedChains(): List<String>? = pantry.uiState.value.settings.groceryChains
    override fun saveChains(chains: List<String>) = pantry.setGroceryChains(chains)
    override fun onlineShop(): GroceryProvider? {
        val settings = pantry.uiState.value.settings
        val country = groceryCountryOf(settings.groceryCountryCode, deviceRegion()) ?: return null
        return GroceryProviderRegistry.resolveProvider(settings.groceryProviderId, country.code)
    }
    override fun remove(entries: List<ShoppingListEntry>) = entries.forEach { pantry.deleteShoppingListEntry(it.id) }
    override fun restore(entries: List<ShoppingListEntry>) = entries.forEach { pantry.restoreShoppingListEntry(it) }
}
