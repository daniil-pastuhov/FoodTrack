package com.foodtracker.grocery

import com.foodtracker.model.ShoppingListEntry
import kotlinx.datetime.LocalDate

/**
 * The design page's sample list (docs/design/src/pages/grocery.html, "Two shops"): for previews,
 * the debug demo launch (`--es demoRoute groceries`) and tests. Milk, eggs, Norvegia and yoghurt
 * are Kassalapp's prices of 12 Dec 2026; the rest are samples. Never sent anywhere.
 */
object GroceryDemo {
    private val day = LocalDate(2026, 12, 12)

    val chains = listOf("MENY_NO", "SPAR_NO", "JOKER_NO", "BUNNPRIS", "ODA_NO")
    val myChains = listOf("MENY_NO", "JOKER_NO", "SPAR_NO")

    private fun entry(id: String, name: String, quantity: Int = 1, order: Double) =
        ShoppingListEntry(id = id, productName = name, quantity = quantity, addedDate = day, sortOrder = order)

    val entries = listOf(
        entry("helmelk", "Helmelk", order = 1.0),
        entry("egg", "Egg", order = 2.0),
        entry("norvegia", "Norvegia", order = 3.0),
        entry("yoghurt", "Yoghurt skogsbær", quantity = 2, order = 4.0),
        entry("kaffe", "Kaffe", order = 5.0),
        entry("brod", "Grovbrød", order = 6.0),
        entry("oppvask", "Oppvaskmiddel", order = 7.0)
    )

    private fun item(
        key: String,
        product: String,
        brand: String,
        ean: String,
        vararg prices: Pair<String, Double>
    ) = GroceryPricedItem(
        key,
        GroceryMatchedProduct(product, brand, ean),
        prices.map { (chain, nok) -> GroceryChainPrice(chain, nok, url = if (chain == "MENY_NO") "https://meny.no/varer/p-$ean" else null) }
    )

    val priced: Map<String, GroceryPricedItem> = listOf(
        item("helmelk", "Helmelk 1 l", "Tine", "7038010000065", "MENY_NO" to 27.30, "SPAR_NO" to 28.50, "JOKER_NO" to 27.90, "BUNNPRIS" to 29.90, "ODA_NO" to 24.50),
        item("egg", "Frokostegg frittgående L 12 stk", "Prior", "7039610000318", "MENY_NO" to 71.70, "SPAR_NO" to 72.90, "JOKER_NO" to 74.90, "ODA_NO" to 65.50),
        item("norvegia", "Norvegia 26 % skivet 150 g", "Tine", "7038010013966", "MENY_NO" to 39.90, "SPAR_NO" to 39.90, "JOKER_NO" to 39.90, "BUNNPRIS" to 42.90, "ODA_NO" to 35.50),
        item("yoghurt", "Yoghurt Skogsbær 4×150 g", "Tine", "7038010009457", "MENY_NO" to 29.50, "SPAR_NO" to 28.90, "JOKER_NO" to 19.90, "BUNNPRIS" to 29.90, "ODA_NO" to 26.50),
        item("kaffe", "Frokostkaffe filtermalt 250 g", "Friele", "7038010055720", "MENY_NO" to 64.90, "SPAR_NO" to 66.90, "JOKER_NO" to 69.90, "ODA_NO" to 59.90),
        item("brod", "Kneippbrød 750 g", "Bakers", "7041614000213", "MENY_NO" to 39.90, "SPAR_NO" to 41.90, "JOKER_NO" to 44.90, "ODA_NO" to 37.90),
        GroceryPricedItem("oppvask", null, emptyList())
    ).associateBy { it.key }

    val candidates = listOf(
        GroceryProductCandidate("1", "Yoghurt Skogsbær 4×150 g", "Tine", "7038010009457", priceNok = 29.50, url = "https://meny.no/varer/p-7038010009457"),
        GroceryProductCandidate("2", "Yoghurt Skogsbær 1 kg", "Tine", "7038010009464", priceNok = 44.90, url = "https://meny.no/varer/p-7038010009464"),
        GroceryProductCandidate("3", "Gresk yoghurt skogsbær 500 g", "Q", "7041110000021", priceNok = 32.90, url = "https://meny.no/varer/p-7041110000021"),
        GroceryProductCandidate("4", "Skogsbær yoghurt laktosefri 4×125 g", "Q", "7041110000038", priceNok = 27.50, url = "https://meny.no/varer/p-7041110000038")
    )

    /** Where to buy it, ready, at [myChains] and at most [maxShops] shops. */
    fun where(
        phase: WherePhase = WherePhase.READY,
        maxShops: Int = GROCERY_DEFAULT_MAX_SHOPS,
        mine: List<String> = myChains,
        priced: Map<String, GroceryPricedItem> = this.priced,
        busy: Boolean = false,
        entries: List<ShoppingListEntry> = this.entries
    ): GroceryWhereState {
        val shown = groceryShownChains(mine, chains)
        val base = GroceryWhereState(
            phase = phase,
            entries = entries,
            priced = priced.filterKeys { key -> entries.any { it.id == key } },
            offered = chains,
            chains = shown,
            busy = busy,
            maxShops = maxShops
        )
        return if (phase == WherePhase.READY) base.copy(result = groceryWhereResult(base.entries, base.priced, base.leftOut, shown, maxShops)) else base
    }
}
