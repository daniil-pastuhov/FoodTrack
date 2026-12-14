package com.foodtracker.grocery

import com.foodtracker.model.ShoppingListEntry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeList(var entries: List<ShoppingListEntry> = GroceryDemo.entries, var chains: List<String>? = null) : GroceryListSource {
    val removed = mutableListOf<ShoppingListEntry>()
    val restored = mutableListOf<ShoppingListEntry>()
    override fun entries(): List<ShoppingListEntry> = entries
    override fun storedChains(): List<String>? = chains
    override fun saveChains(chains: List<String>) {
        this.chains = chains
    }
    override fun onlineShop(): GroceryProvider? = GroceryProviderRegistry.MENY_NO
    override fun remove(entries: List<ShoppingListEntry>) {
        removed += entries
        this.entries = this.entries - entries.toSet()
    }
    override fun restore(entries: List<ShoppingListEntry>) {
        restored += entries
    }
}

/** Answers from [GroceryDemo] by key, or the queued failures first. */
private class FakeServer : GroceryServer {
    val priceCalls = mutableListOf<List<GroceryPriceEntry>>()
    val searches = mutableListOf<Triple<String, String?, String?>>()
    val failures = ArrayDeque<GroceryCallError?>()
    var searchResult: GroceryResult<List<GroceryProductCandidate>> = GroceryResult.Ok(GroceryDemo.candidates)
    var priceOverride: (GroceryPriceEntry) -> GroceryPricedItem? = { null }

    override suspend fun priceList(entries: List<GroceryPriceEntry>): GroceryResult<GroceryPriceReply> {
        priceCalls += entries
        failures.removeFirstOrNull()?.let { return GroceryResult.Failed(it) }
        val items = entries.map { e ->
            priceOverride(e)?.let { return@map it }
            val demo = GroceryDemo.priced[e.key] ?: GroceryPricedItem(e.key, null, emptyList())
            if (e.ean == "7038010009464") {
                GroceryPricedItem(e.key, GroceryMatchedProduct("Yoghurt Skogsbær 1 kg", "Tine", e.ean), listOf(GroceryChainPrice("MENY_NO", 44.90), GroceryChainPrice("JOKER_NO", 41.90)))
            } else demo
        }
        return GroceryResult.Ok(GroceryPriceReply(GroceryDemo.chains, items))
    }

    override suspend fun search(chainCode: String, query: String?, ean: String?): GroceryResult<List<GroceryProductCandidate>> {
        searches += Triple(chainCode, query, ean)
        return searchResult
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class GroceryStateHolderTest {

    private val list = FakeList(chains = GroceryDemo.myChains)
    private val server = FakeServer()
    private val prefs = InMemoryGroceryPrefs()
    private val access = MutableStateFlow(GroceryAccess(catalog = true, chains = GroceryDemo.chains))

    private fun TestScope.holder() = GroceryStateHolder(list, server, access, prefs, backgroundScope)

    private fun run(block: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { block() }

    @Test
    fun pricesInBatchesOfFiveAndPlansTheDesignsTwoShops() = run {
        val holder = holder()
        holder.openWhere()

        assertEquals(listOf(5, 2), server.priceCalls.map { it.size })
        val where = holder.uiState.value.where!!
        assertEquals(WherePhase.READY, where.phase)
        assertEquals(7, where.done)
        val plan = where.result!!.plan
        assertEquals(listOf("MENY_NO", "JOKER_NO"), plan.groups.map { it.chain })
        assertEquals(24370L, plan.groups[0].totalOre)
        assertEquals(listOf("Yoghurt skogsbær"), plan.groups[1].items.map { it.name })
        assertEquals(3980L, plan.groups[1].totalOre, "2 × 19,90 kr")
        assertEquals(GrocerySaved(1380L, "JOKER_NO"), plan.saved)
        assertEquals(listOf("Oppvaskmiddel"), plan.notPriced.map { it.name })
    }

    @Test
    fun aBarcodeFromThePantryOrARememberedChoiceGoesWithItsEntry() = run {
        list.entries = listOf(
            GroceryDemo.entries[0].copy(barcode = "7038010000065"),
            GroceryDemo.entries[1].copy(barcode = "not-a-barcode"),
            GroceryDemo.entries[3]
        )
        prefs.choose("  yoghurt   SKOGSBÆR ", GroceryChosenProduct("7038010009464", "Yoghurt Skogsbær 1 kg"))
        holder().openWhere()
        assertEquals(listOf("7038010000065", null, "7038010009464"), server.priceCalls.single().map { it.ean })
    }

    @Test
    fun theFirstVisitAsksForTheChainsAndPricesNothingUntilThen() = run {
        list.chains = null
        val holder = holder()
        holder.openWhere()
        assertEquals(WherePhase.CHOOSE_CHAINS, holder.uiState.value.where!!.phase)
        assertTrue(server.priceCalls.isEmpty())

        holder.saveChains(setOf("JOKER_NO", "MENY_NO"))
        assertEquals(listOf("MENY_NO", "JOKER_NO"), list.chains, "in the server's order when ticked together")
        assertEquals(WherePhase.READY, holder.uiState.value.where!!.phase)
        assertEquals(2, server.priceCalls.size)
    }

    @Test
    fun aChainTheServerDroppedStaysInTheSettingButIsNeitherShownNorPriced() = run {
        list.chains = listOf("KIWI", "JOKER_NO")
        val holder = holder()
        holder.openWhere()
        assertEquals(listOf("JOKER_NO"), holder.uiState.value.where!!.chains)

        holder.saveChains(setOf("JOKER_NO", "SPAR_NO"))
        assertEquals(listOf("KIWI", "JOKER_NO", "SPAR_NO"), list.chains)

        // Only a dropped chain left: back to the chain list, nothing planned.
        list.chains = listOf("KIWI")
        holder.openWhere()
        assertEquals(WherePhase.CHOOSE_CHAINS, holder.uiState.value.where!!.phase)
    }

    @Test
    fun shopsAndChainsReplanWithoutANewCall() = run {
        val holder = holder()
        holder.openWhere()
        val calls = server.priceCalls.size

        holder.setMaxShops(1)
        val one = holder.uiState.value.where!!.result!!.plan
        assertEquals(listOf("JOKER_NO"), one.groups.map { it.chain })
        assertNull(one.saved)
        assertEquals(1, prefs.maxShops)

        holder.setMaxShops(2)
        holder.saveChains(setOf("MENY_NO", "SPAR_NO"))
        assertEquals(listOf("MENY_NO"), holder.uiState.value.where!!.result!!.plan.groups.map { it.chain })
        assertEquals(calls, server.priceCalls.size)
    }

    @Test
    fun leavingAnEntryOutTakesItOutOfThePlanForThisVisit() = run {
        val holder = holder()
        holder.openWhere()
        holder.leaveOut("yoghurt")
        val plan = holder.uiState.value.where!!.result!!.plan
        assertEquals(listOf("MENY_NO"), plan.groups.map { it.chain })
        assertFalse(plan.notPriced.any { it.key == "yoghurt" })

        holder.closeWhere()
        holder.openWhere()
        assertTrue(holder.uiState.value.where!!.leftOut.isEmpty(), "nothing kept between visits")
    }

    @Test
    fun busyKeepsWhatWasPricedAndTryAgainPricesOnlyTheRest() = run {
        server.failures += null
        server.failures += GroceryCallError.RATE_LIMITED
        val holder = holder()
        holder.openWhere()
        val busy = holder.uiState.value.where!!
        assertTrue(busy.busy)
        assertEquals(WherePhase.READY, busy.phase)
        assertEquals(5, busy.done)
        assertEquals(listOf("Grovbrød", "Oppvaskmiddel"), busy.result!!.plan.notPriced.map { it.name })

        holder.retryWhere()
        assertEquals(listOf("brod", "oppvask"), server.priceCalls.last().map { it.key })
        assertFalse(holder.uiState.value.where!!.busy)
        assertEquals(7, holder.uiState.value.where!!.done)
    }

    @Test
    fun offlineAndAServerFailureAreScreenErrorsThatKeepNothing() = run {
        server.failures += null
        server.failures += GroceryCallError.OFFLINE
        val holder = holder()
        holder.openWhere()
        assertEquals(WherePhase.OFFLINE, holder.uiState.value.where!!.phase)
        assertTrue(holder.uiState.value.where!!.priced.isEmpty())

        server.failures += GroceryCallError.UNAVAILABLE
        holder.retryWhere()
        assertEquals(WherePhase.FAILED, holder.uiState.value.where!!.phase)

        holder.retryWhere()
        assertEquals(WherePhase.READY, holder.uiState.value.where!!.phase)
    }

    @Test
    fun withoutTheCatalogNothingOpensAndNothingIsCalled() = run {
        access.value = GroceryAccess()
        val holder = holder()
        holder.openWhere()
        assertNull(holder.uiState.value.where)
        holder.openOrderForList()
        val order = holder.uiState.value.order!!
        assertTrue(order.session.lines.all { it.outcome is GroceryMatchOutcome.SearchFallback })
        assertEquals("https://meny.no/sok?query=Helmelk&expanded=products", holder.openOrderLine("helmelk"))
        assertTrue(server.priceCalls.isEmpty() && server.searches.isEmpty())
    }

    @Test
    fun notThisProductIsRememberedAndPricesThatRowAgain() = run {
        val holder = holder()
        holder.openWhere()
        holder.openChooserForRow("yoghurt", "JOKER_NO")
        val chooser = holder.uiState.value.chooser!!
        assertEquals("MENY_NO", chooser.chainCode, "Joker has no online shop: the first of the person's that has")
        assertEquals(Triple("MENY_NO", "Yoghurt skogsbær", null), server.searches.single())
        assertEquals(0, chooser.selected, "the current product is selected")

        holder.selectCandidate(1)
        holder.useChosen()
        assertNull(holder.uiState.value.chooser)
        assertEquals("7038010009464", prefs.chosenProduct("Yoghurt skogsbær")?.ean)
        assertEquals("7038010009464", server.priceCalls.last().single().ean)
        val row = holder.uiState.value.where!!.priced["yoghurt"]!!
        assertEquals("Yoghurt Skogsbær 1 kg", row.product?.name)
    }

    @Test
    fun orderingAShopsPartRemovesOnlyOpenedRowsWithUndo() = run {
        val holder = holder()
        holder.openWhere()
        holder.openOrderForChain("JOKER_NO")
        assertNull(holder.uiState.value.order, "Joker has no online shop")

        holder.openOrderForChain("MENY_NO")
        val order = holder.uiState.value.order!!
        assertEquals(5, order.session.lines.size)
        assertEquals(24370L, groceryOre(order.session.estimatedTotalNok()!!))
        assertTrue(order.session.removableEntryIds().isEmpty())

        assertEquals("https://meny.no/varer/p-7038010000065", holder.openOrderLine("helmelk"))
        holder.openOrderLine("egg")
        assertEquals("norvegia", holder.uiState.value.order!!.session.nextUnopenedLine()?.entry?.id)

        val removed = holder.removeOrdered()
        assertEquals(listOf("helmelk", "egg"), removed.map { it.id })
        assertEquals(removed, list.removed)
        assertNull(holder.uiState.value.order)
        holder.restoreRemoved(removed)
        assertEquals(removed, list.restored)
    }

    @Test
    fun aShopsPartOpensTheEansPageElseASearchForTheListsOwnName() = run {
        server.priceOverride = { e ->
            when (e.key) {
                // No EAN and no page at Meny: a search for what the person wrote, not the catalog's name.
                "helmelk" -> GroceryPricedItem(e.key, GroceryMatchedProduct("Tine Lettmelk 1 l", "Tine", null), listOf(GroceryChainPrice("MENY_NO", 20.0)))
                // An EAN and a stale page: the EAN's page.
                "egg" -> GroceryPricedItem(e.key, GroceryMatchedProduct("Egg 12 stk", "Prior", "7039610000318"), listOf(GroceryChainPrice("MENY_NO", 70.0, url = "https://meny.no/varer/egg/stale-123")))
                // No usable EAN, a page: the page.
                "norvegia" -> GroceryPricedItem(e.key, GroceryMatchedProduct("Norvegia", "Tine", null), listOf(GroceryChainPrice("MENY_NO", 40.0, url = "https://meny.no/varer/ost/norvegia-456")))
                else -> null
            }
        }
        val holder = holder()
        holder.openWhere()
        holder.openOrderForChain("MENY_NO")
        assertEquals("https://meny.no/sok?query=Helmelk&expanded=products", holder.openOrderLine("helmelk"))
        assertEquals("https://meny.no/varer/p-7039610000318", holder.openOrderLine("egg"))
        assertEquals("https://meny.no/varer/ost/norvegia-456", holder.openOrderLine("norvegia"))
    }

    @Test
    fun theWholeListIsMatchedAtTheShopForATester() = run {
        server.searchResult = GroceryResult.Ok(emptyList())
        val holder = holder()
        holder.openOrderForList()
        assertEquals(7, server.searches.size)
        assertTrue(server.searches.all { it.first == "MENY_NO" })
        assertTrue(holder.uiState.value.order!!.session.lines.none { it.isLoading })

        server.searchResult = GroceryResult.Failed(GroceryCallError.OFFLINE)
        holder.openOrderForList()
        assertTrue(holder.uiState.value.order!!.offline)
        assertEquals("https://meny.no/sok?query=Kaffe&expanded=products", holder.openOrderLine("kaffe"))
    }

    @Test
    fun aRowThatCantBePricedAgainKeepsItsMatchAndSaysSo() = run {
        val holder = holder()
        holder.openWhere()
        holder.openChooserForRow("yoghurt", "MENY_NO")
        holder.selectCandidate(1)
        server.failures += GroceryCallError.OFFLINE
        holder.useChosen()
        assertEquals("Yoghurt Skogsbær 4×150 g", holder.uiState.value.where!!.priced["yoghurt"]?.product?.name)
        assertEquals(GroceryEvent.RepriceFailed(GroceryCallError.OFFLINE), holder.uiState.value.event)
    }
}

class GroceryWireTest {

    @Test
    fun aPriceRequestCarriesNamesAsSentAndOnlyValidBarcodes() {
        val json = groceryPriceRequestJson(
            listOf(GroceryPriceEntry("e1", "  Lett \n melk ", "7038010001239"), GroceryPriceEntry("e2", "x".repeat(130), "12ab"))
        )
        val entries = json["entries"]!!.jsonArray.map { it.jsonObject }
        assertEquals(JsonPrimitive("Lett melk"), entries[0]["name"])
        assertEquals(JsonPrimitive("7038010001239"), entries[0]["ean"])
        assertEquals(120, (entries[1]["name"] as JsonPrimitive).content.length)
        assertNull(entries[1]["ean"])
        assertNull(grocerySearchRequestJson("MENY_NO", " ", null), "neither a query nor a barcode")
    }

    @Test
    fun aPriceReplyIsReadLeniently() {
        val reply = Json.parseToJsonElement(
            """{"chains":["MENY_NO","ODA_NO"],"items":[
              {"key":"e2","product":{"name":"Frokostegg","brand":null,"ean":"7039610000318","imageUrl":"http://x"},
               "prices":[{"chain":"MENY_NO","priceNok":71.7,"unitPriceLabel":"5.98 kr/stk","url":null},
                         {"chain":"KIWI","priceNok":60},{"chain":"ODA_NO","priceNok":-1},{"chain":"ODA_NO","priceNok":"65.5"}]},
              {"key":"e1","product":null,"prices":[]},
              {"product":{"name":"no key"}}]}"""
        )
        val parsed = groceryPriceReplyOf(reply)!!
        assertEquals(listOf("MENY_NO", "ODA_NO"), parsed.chains)
        assertEquals(2, parsed.items.size)
        val egg = parsed.items[0]
        assertNull(egg.product!!.imageUrl, "https only")
        assertEquals(listOf(GroceryChainPrice("MENY_NO", 71.7, "5.98 kr/stk", null)), egg.prices)
        assertNull(parsed.items[1].product)
        assertNull(groceryPriceReplyOf(JsonObject(mapOf("items" to JsonArray(emptyList())))))
    }

    @Test
    fun searchCandidatesNeedANameAndAnHttpsPage() {
        val reply = Json.parseToJsonElement(
            """{"candidates":[{"id":"1","name":"Lettmelk","url":"https://meny.no/a","priceNok":null,"ean":"7038010001239"},
              {"id":"2","name":"No page","url":"http://meny.no/b"},{"id":"3","url":"https://meny.no/c"},
              {"id":"4","name":"Again","url":"https://meny.no/a"}]}"""
        )
        val candidates = groceryCandidatesOf(reply)!!
        assertEquals(listOf("Lettmelk"), candidates.map { it.name })
        assertNull(candidates[0].priceNok)
    }

    @Test
    fun chainsAreNamedAndTheSettingKeepsWhatDroppedOff() {
        assertEquals("Meny", groceryChainName("MENY_NO"))
        assertEquals("Rema 1000", groceryChainName("REMA_1000"))
        assertEquals("Cool Shop", groceryChainName("COOL_SHOP_NO"))
        assertTrue(groceryChainIsDeliveryOnly("ODA_NO"))
        assertEquals(GroceryProviderRegistry.ODA_NO, groceryOnlineShopOf("ODA_NO"))
        assertNull(groceryOnlineShopOf("JOKER_NO"))
        assertEquals(listOf("JOKER_NO", "MENY_NO"), groceryShownChains(listOf("KIWI", "JOKER_NO", "MENY_NO"), GroceryDemo.chains))
        assertEquals(listOf("KIWI", "MENY_NO", "ODA_NO"), groceryChainsAfter(listOf("KIWI", "JOKER_NO", "MENY_NO"), GroceryDemo.chains, setOf("MENY_NO", "ODA_NO")))
    }

    @Test
    fun theCountryIsTheChoiceElseTheRegionAndNotSetMeansNone() {
        assertEquals("NO", groceryCountryOf(null, "NO")?.code)
        assertNull(groceryCountryOf(null, "SE"))
        assertNull(groceryCountryOf(GROCERY_COUNTRY_NOT_SET, "NO"), "Not set, even in Norway")
        assertEquals("NO", groceryCountryOf("NO", "GB")?.code)
    }

    @Test
    fun aSecondShopUnderTheFloorIsSaidInOneQuietLine() {
        val entries = GroceryDemo.entries.take(2)
        val priced = mapOf(
            "helmelk" to GroceryPricedItem("helmelk", GroceryMatchedProduct("Helmelk"), listOf(GroceryChainPrice("MENY_NO", 30.0), GroceryChainPrice("JOKER_NO", 27.0))),
            "egg" to GroceryPricedItem("egg", GroceryMatchedProduct("Egg"), listOf(GroceryChainPrice("MENY_NO", 70.0), GroceryChainPrice("JOKER_NO", 71.2)))
        )
        val result = groceryWhereResult(entries, priced, emptySet(), listOf("MENY_NO", "JOKER_NO"), 2)
        assertEquals(1, result.plan.groups.size)
        assertEquals(120L, result.secondShopWouldSaveOre)
        assertNull(groceryWhereResult(entries, priced, emptySet(), listOf("MENY_NO", "JOKER_NO"), 1).secondShopWouldSaveOre)
    }

    @Test
    fun theCardShowsOnlyWithEntriesAndACountry() {
        val settings = com.foodtracker.model.AppSettings()
        assertNull(groceryCardOf(settings, "NO", GroceryAccess(), listIsEmpty = true))
        assertNull(groceryCardOf(settings, "GB", GroceryAccess(), listIsEmpty = false))
        val plain = assertNotNull(groceryCardOf(settings, "NO", GroceryAccess(), listIsEmpty = false))
        assertFalse(plain.compares)
        assertEquals("meny_no", plain.shop.id)
        val tester = groceryCardOf(settings.copy(groceryChains = listOf("JOKER_NO", "KIWI")), "NO", GroceryAccess(true, GroceryDemo.chains), false)!!
        assertTrue(tester.compares)
        assertEquals(listOf("JOKER_NO"), tester.chains)
    }
}
