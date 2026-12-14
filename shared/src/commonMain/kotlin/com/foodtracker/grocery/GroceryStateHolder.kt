package com.foodtracker.grocery

import com.foodtracker.model.ShoppingListEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the grocery screens need of the shopping list and the settings (Android:
 *  [com.foodtracker.viewmodel.PantryStateHolder] through `PantryGroceryList`). */
interface GroceryListSource {
    /** The list's entries in the order it shows them. */
    fun entries(): List<ShoppingListEntry>

    /** The person's chains as stored ([com.foodtracker.model.AppSettings.groceryChains]). */
    fun storedChains(): List<String>?
    fun saveChains(chains: List<String>)

    /** The online shop chosen in Settings, or null without a country. */
    fun onlineShop(): GroceryProvider?

    /** Takes entries off the list through its ordinary delete path. */
    fun remove(entries: List<ShoppingListEntry>)

    /** Puts removed entries back (their sections and order). */
    fun restore(entries: List<ShoppingListEntry>)
}

enum class WherePhase {
    /** No chain of the person's is listed: "Which shops do you use?", nothing priced yet. */
    CHOOSE_CHAINS,
    PRICING,
    READY,

    /** No connection: a screen error, nothing kept. */
    OFFLINE,

    /** Our server or the catalog failed: a screen error, nothing kept. */
    FAILED
}

/** The Where to buy it screen while it is open. Nothing of it outlives the visit. */
data class GroceryWhereState(
    val phase: WherePhase,
    /** The list at opening, in its order. */
    val entries: List<ShoppingListEntry>,
    /** Answers so far, by entry id. */
    val priced: Map<String, GroceryPricedItem> = emptyMap(),
    /** The chains the server priced at (the last reply's), or the balance's before any reply. */
    val offered: List<String> = emptyList(),
    /** The person's chains the server lists, in their order. */
    val chains: List<String> = emptyList(),
    /** Kassalapp's limit stopped pricing part-way: what was priced is kept, the rest wait. */
    val busy: Boolean = false,
    /** "Leave it out of the comparison", for this visit. */
    val leftOut: Set<String> = emptySet(),
    /** Entries being priced again after "Not this product". */
    val repricing: Set<String> = emptySet(),
    val maxShops: Int = GROCERY_DEFAULT_MAX_SHOPS,
    /** The plan, once pricing has ended (READY). */
    val result: GroceryWhereResult? = null
) {
    /** Entries answered, for "5 of 7". */
    val done: Int get() = entries.count { it.id in priced }

    /** Entries not answered yet (left waiting by [busy]). */
    val pending: List<ShoppingListEntry> get() = entries.filter { it.id !in priced }
}

/** The order sheet: one shop's part of the plan ([fromPlan]) or the whole list. */
data class GroceryOrderState(val session: GroceryOrderSession, val fromPlan: Boolean) {
    /** No connection while matching: every row searches the shop instead. */
    val offline: Boolean get() = session.lines.any { it.outcome is GroceryMatchOutcome.Offline }
}

enum class GroceryChooserFor { WHERE, ORDER }

/** "Which Yoghurt skogsbær?": another product for one list name, searched at [chainCode]. */
data class GroceryChooserState(
    val entry: ShoppingListEntry,
    val target: GroceryChooserFor,
    val chainCode: String,
    val query: String,
    val loading: Boolean = true,
    val candidates: List<GroceryProductCandidate> = emptyList(),
    val selected: Int? = null,
    val error: GroceryCallError? = null
)

sealed interface GroceryEvent {
    /** A row couldn't be priced again after "Not this product"; the old match stays. */
    data class RepriceFailed(val error: GroceryCallError) : GroceryEvent
}

data class GroceryUiState(
    val access: GroceryAccess = GroceryAccess(),
    val where: GroceryWhereState? = null,
    val order: GroceryOrderState? = null,
    val chooser: GroceryChooserState? = null,
    val event: GroceryEvent? = null
)

/**
 * Where to buy it, ordering online and the product chooser (docs/design/src/pages/grocery.html).
 * Apart from [com.foodtracker.viewmodel.PantryStateHolder], which is the list's and the settings'
 * owner and already large: everything here lives only while a screen is open, talks to our server,
 * and is kept nowhere but the two small choices in [GroceryPrefs] (the number of shops, and a
 * product chosen for a name). Calls are made only while [GroceryAccess.catalog] says so.
 */
class GroceryStateHolder(
    private val list: GroceryListSource,
    private val server: GroceryServer,
    access: Flow<GroceryAccess>,
    private val prefs: GroceryPrefs,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
) {
    private val _uiState = MutableStateFlow(GroceryUiState())
    val uiState: StateFlow<GroceryUiState> = _uiState.asStateFlow()

    private var pricingJob: Job? = null
    private var orderJob: Job? = null
    private var chooserJob: Job? = null

    /** A debug demo launch: nothing is called, and the access stays as shown. */
    private var demo = false

    init {
        scope.launch {
            access.collect { latest ->
                if (demo) return@collect
                _uiState.update { it.copy(access = latest) }
                // The chains the server lists changed under an open screen: shown chains follow.
                updateWhere { where -> where.withChains(offered = where.offeredOr(latest.chains)) }
            }
        }
    }

    private val access: GroceryAccess get() = _uiState.value.access

    private fun updateWhere(transform: (GroceryWhereState) -> GroceryWhereState) {
        _uiState.update { state -> state.where?.let { state.copy(where = transform(it)) } ?: state }
    }

    private fun GroceryWhereState.offeredOr(balanceChains: List<String>): List<String> =
        if (priced.isEmpty()) balanceChains else offered

    /** [chains] recomputed from the setting and [offered]; the plan again when it is ready. */
    private fun GroceryWhereState.withChains(offered: List<String> = this.offered): GroceryWhereState {
        val shown = groceryShownChains(list.storedChains(), offered)
        return copy(offered = offered, chains = shown).replanned()
    }

    private fun GroceryWhereState.replanned(): GroceryWhereState =
        if (phase == WherePhase.READY) copy(result = groceryWhereResult(entries, priced, leftOut, chains, maxShops)) else this

    // --- Where to buy it ---------------------------------------------------------------------

    /** Opens Where to buy it on the list as it is now: the chain list first when none of the
     *  person's chains is listed, else pricing at once. */
    fun openWhere() {
        if (!access.catalog && !demo) return
        pricingJob?.cancel()
        val offered = access.chains
        val chains = groceryShownChains(list.storedChains(), offered)
        val where = GroceryWhereState(
            phase = if (chains.isEmpty()) WherePhase.CHOOSE_CHAINS else WherePhase.PRICING,
            entries = list.entries(),
            offered = offered,
            chains = chains,
            maxShops = prefs.maxShops.coerceIn(1, 3)
        )
        _uiState.update { it.copy(where = where) }
        if (where.phase == WherePhase.PRICING) price(where.entries)
    }

    /** Leaving the screen: pricing stops, and nothing is kept. */
    fun closeWhere() {
        pricingJob?.cancel()
        _uiState.update { it.copy(where = null, chooser = it.chooser?.takeIf { c -> c.target != GroceryChooserFor.WHERE }) }
    }

    /** Try again: after busy only what wasn't priced; after an error, everything afresh. */
    fun retryWhere() {
        val where = _uiState.value.where ?: return
        when {
            where.busy -> {
                updateWhere { it.copy(phase = WherePhase.PRICING, busy = false, result = null) }
                price(where.pending)
            }
            where.phase == WherePhase.OFFLINE || where.phase == WherePhase.FAILED -> openWhere()
        }
    }

    private fun price(entries: List<ShoppingListEntry>) {
        if (demo) return
        pricingJob?.cancel()
        pricingJob = scope.launch {
            for (batch in entries.chunked(GROCERY_PRICE_BATCH)) {
                when (val result = server.priceList(batch.map(::priceEntryOf))) {
                    is GroceryResult.Ok -> {
                        val answers = result.value.items.associateBy { it.key }
                        updateWhere { where ->
                            // An entry the reply left out is answered as not found.
                            val got = batch.associate { e -> e.id to (answers[keyOf(e)]?.copy(key = e.id) ?: GroceryPricedItem(e.id, null, emptyList())) }
                            where.copy(priced = where.priced + got).withChains(offered = result.value.chains)
                        }
                    }
                    is GroceryResult.Failed -> {
                        when (result.error) {
                            GroceryCallError.RATE_LIMITED -> updateWhere { it.copy(phase = WherePhase.READY, busy = true).replanned() }
                            GroceryCallError.OFFLINE -> updateWhere { it.copy(phase = WherePhase.OFFLINE, priced = emptyMap(), result = null) }
                            GroceryCallError.UNAVAILABLE -> updateWhere { it.copy(phase = WherePhase.FAILED, priced = emptyMap(), result = null) }
                        }
                        return@launch
                    }
                }
            }
            updateWhere { it.copy(phase = WherePhase.READY, busy = false).replanned() }
        }
    }

    /** The key an entry goes by on the wire: its id when the contract takes it, else a stand-in. */
    private fun keyOf(entry: ShoppingListEntry): String =
        entry.id.takeIf { it.length in 1..GROCERY_KEY_MAX } ?: "k${entry.id.hashCode().toUInt()}"

    private fun priceEntryOf(entry: ShoppingListEntry): GroceryPriceEntry =
        GroceryPriceEntry(keyOf(entry), entry.productName, prefs.chosenProduct(entry.productName)?.ean ?: groceryEanOf(entry.barcode))

    /** "At most 1 / 2 / 3 shops": remembered, re-planned on the phone without a call. */
    fun setMaxShops(count: Int) {
        val value = count.coerceIn(1, 3)
        prefs.maxShops = value
        updateWhere { it.copy(maxShops = value).replanned() }
    }

    /** The chain list's Done (first use, Change, or Settings): saved at once. On first use, with a
     *  chain now shown, pricing starts. */
    fun saveChains(ticked: Set<String>) {
        val offered = _uiState.value.where?.offered ?: access.chains
        list.saveChains(groceryChainsAfter(list.storedChains(), offered, ticked))
        val where = _uiState.value.where ?: return
        val updated = where.withChains()
        when {
            updated.chains.isEmpty() -> updateWhere { updated.copy(phase = WherePhase.CHOOSE_CHAINS, result = null) }
            where.phase == WherePhase.CHOOSE_CHAINS -> {
                updateWhere { updated.copy(phase = WherePhase.PRICING) }
                price(updated.entries)
            }
            else -> updateWhere { updated }
        }
    }

    /** "Leave it out of the comparison", for this visit. */
    fun leaveOut(entryId: String) {
        updateWhere { it.copy(leftOut = it.leftOut + entryId).replanned() }
    }

    // --- Not this product --------------------------------------------------------------------

    /** "Not this product" on a row of Where to buy it ([rowChain]: the shop it went to, if any). */
    fun openChooserForRow(entryId: String, rowChain: String?) {
        val where = _uiState.value.where ?: return
        val entry = where.entries.firstOrNull { it.id == entryId } ?: return
        val chain = groceryChooserChain(rowChain, where.chains, list.onlineShop())
        openChooser(GroceryChooserState(entry, GroceryChooserFor.WHERE, chain, entry.productName))
    }

    /** A row's product tapped in the order sheet: the same chooser, at the order's shop. */
    fun openChooserForOrderLine(entryId: String) {
        val order = _uiState.value.order ?: return
        val line = order.session.lines.firstOrNull { it.entry.id == entryId } ?: return
        openChooser(GroceryChooserState(line.entry, GroceryChooserFor.ORDER, order.session.provider.kassalChainCode, line.entry.productName))
    }

    private fun openChooser(state: GroceryChooserState) {
        _uiState.update { it.copy(chooser = state) }
        searchChooser(state.query)
    }

    fun searchChooser(query: String) {
        val chooser = _uiState.value.chooser ?: return
        chooserJob?.cancel()
        _uiState.update { it.copy(chooser = chooser.copy(query = query, loading = !demo, candidates = if (demo) chooser.candidates else emptyList(), selected = if (demo) chooser.selected else null, error = null)) }
        if (demo || query.isBlank()) {
            _uiState.update { s -> s.copy(chooser = s.chooser?.copy(loading = false)) }
            return
        }
        chooserJob = scope.launch {
            val result = server.search(chooser.chainCode, query, null)
            _uiState.update { state ->
                val current = state.chooser ?: return@update state
                when (result) {
                    is GroceryResult.Ok -> {
                        // Where to buy it prices by barcode: a product without one can't be compared.
                        val usable = result.value
                            .let { if (current.target == GroceryChooserFor.WHERE) it.filter { c -> c.ean != null } else it }
                            .let { rankGroceryCandidates(query, it) }
                        val currentEan = currentEanOf(current)
                        val selected = usable.indexOfFirst { it.ean != null && it.ean == currentEan }.takeIf { it >= 0 }
                        state.copy(chooser = current.copy(loading = false, candidates = usable, selected = selected))
                    }
                    is GroceryResult.Failed -> state.copy(chooser = current.copy(loading = false, error = result.error))
                }
            }
        }
    }

    private fun currentEanOf(chooser: GroceryChooserState): String? = when (chooser.target) {
        GroceryChooserFor.WHERE -> _uiState.value.where?.priced?.get(chooser.entry.id)?.product?.ean
        GroceryChooserFor.ORDER -> _uiState.value.order?.session?.lines?.firstOrNull { it.entry.id == chooser.entry.id }?.selectedCandidate?.ean
    }

    fun selectCandidate(index: Int) {
        _uiState.update { state -> state.copy(chooser = state.chooser?.let { c -> if (index in c.candidates.indices) c.copy(selected = index) else c }) }
    }

    fun closeChooser() {
        chooserJob?.cancel()
        _uiState.update { it.copy(chooser = null) }
    }

    /** "Use this product": remembered on this phone for the list name, then the row priced again
     *  (Where to buy it) or the line switched to it (the order sheet). */
    fun useChosen() {
        val chooser = _uiState.value.chooser ?: return
        val candidate = chooser.selected?.let { chooser.candidates.getOrNull(it) } ?: return
        candidate.ean?.let { prefs.choose(chooser.entry.productName, GroceryChosenProduct(it, candidate.name, candidate.brand)) }
        closeChooser()
        when (chooser.target) {
            GroceryChooserFor.WHERE -> reprice(chooser.entry, candidate)
            GroceryChooserFor.ORDER -> _uiState.update { state ->
                val order = state.order ?: return@update state
                state.copy(order = order.copy(session = order.session.withLineUpdated(chooser.entry.id) { line ->
                    line.copy(
                        isLoading = false,
                        outcome = GroceryMatchOutcome.Matched(listOf(candidate) + line.candidates.filter { it.url != candidate.url }),
                        selectedCandidateIndex = 0
                    )
                }))
            }
        }
    }

    private fun reprice(entry: ShoppingListEntry, candidate: GroceryProductCandidate) {
        val ean = candidate.ean ?: return
        if (demo) return
        updateWhere { it.copy(repricing = it.repricing + entry.id) }
        scope.launch {
            val result = server.priceList(listOf(GroceryPriceEntry(keyOf(entry), entry.productName, ean)))
            when (result) {
                is GroceryResult.Ok -> {
                    val item = result.value.items.firstOrNull { it.key == keyOf(entry) }?.copy(key = entry.id)
                        ?: GroceryPricedItem(entry.id, null, emptyList())
                    updateWhere {
                        it.copy(priced = it.priced + (entry.id to item), repricing = it.repricing - entry.id).withChains(offered = result.value.chains)
                    }
                }
                is GroceryResult.Failed -> {
                    updateWhere { it.copy(repricing = it.repricing - entry.id) }
                    _uiState.update { it.copy(event = GroceryEvent.RepriceFailed(result.error)) }
                }
            }
        }
    }

    fun consumeEvent() {
        _uiState.update { it.copy(event = null) }
    }

    // --- Ordering online ---------------------------------------------------------------------

    /** "Order Meny's part online": that shop's rows of the plan, matched and priced already. */
    fun openOrderForChain(chain: String) {
        val where = _uiState.value.where ?: return
        val shop = groceryOnlineShopOf(chain) ?: return
        val group = where.result?.plan?.groups?.firstOrNull { it.chain == chain } ?: return
        val lines = group.items.mapNotNull { line ->
            val entry = where.entries.firstOrNull { it.id == line.key } ?: return@mapNotNull null
            val item = where.priced[entry.id] ?: return@mapNotNull null
            val product = item.product ?: return@mapNotNull null
            val price = item.prices.firstOrNull { it.chain == chain }
            GroceryOrderLine(
                entry = entry,
                outcome = GroceryMatchOutcome.Matched(
                    listOf(
                        GroceryProductCandidate(
                            id = product.ean ?: product.name,
                            name = product.name,
                            brand = product.brand,
                            ean = product.ean,
                            imageUrl = product.imageUrl,
                            priceNok = price?.priceNok,
                            unitPriceLabel = price?.unitPriceLabel,
                            // Open prefers the EAN's page (GroceryOrderLine.openUrl); without a
                            // page, a search for the list's own name, not the catalog's.
                            url = price?.url ?: shop.searchUrl(entry.productName)
                        )
                    )
                )
            )
        }
        orderJob?.cancel()
        _uiState.update { it.copy(order = GroceryOrderState(GroceryOrderSession(shop, lines, catalogEnabled = true), fromPlan = true)) }
    }

    /** "Order online at Meny" from the list: every entry, at the shop in Settings. A tester's rows
     *  are matched at that shop as they arrive; everyone else's are search links made on the phone,
     *  with nothing called. */
    fun openOrderForList() {
        val shop = list.onlineShop() ?: return
        val entries = list.entries()
        val catalog = access.catalog && !demo
        val session = GroceryOrderSession.create(entries, shop, catalog)
        orderJob?.cancel()
        _uiState.update { it.copy(order = GroceryOrderState(session, fromPlan = false)) }
        if (!catalog) return
        orderJob = scope.launch {
            for (batch in entries.chunked(GROCERY_PRICE_BATCH)) {
                val outcomes = coroutineScope {
                    batch.map { entry -> async { entry.id to lookup(entry, shop) } }.awaitAll()
                }
                _uiState.update { state ->
                    val order = state.order ?: return@update state
                    state.copy(order = order.copy(session = outcomes.fold(order.session) { s, (id, outcome) -> s.withOutcome(id, outcome) }))
                }
            }
        }
    }

    private suspend fun lookup(entry: ShoppingListEntry, shop: GroceryProvider): GroceryMatchOutcome {
        val chosen = prefs.chosenProduct(entry.productName)
        return when (val result = server.search(shop.kassalChainCode, entry.productName, chosen?.ean ?: groceryEanOf(entry.barcode))) {
            is GroceryResult.Ok ->
                if (result.value.isEmpty()) GroceryMatchOutcome.SearchFallback(shop.searchUrl(entry.productName))
                else GroceryMatchOutcome.Matched(result.value)
            is GroceryResult.Failed -> when (result.error) {
                GroceryCallError.OFFLINE -> GroceryMatchOutcome.Offline
                GroceryCallError.RATE_LIMITED -> GroceryMatchOutcome.RateLimited
                GroceryCallError.UNAVAILABLE -> GroceryMatchOutcome.SearchFallback(shop.searchUrl(entry.productName))
            }
        }
    }

    fun toggleOrderLine(entryId: String) {
        _uiState.update { state -> state.order?.let { state.copy(order = it.copy(session = it.session.withToggled(entryId))) } ?: state }
    }

    /** Open (or Open again, Open next): marks the row opened and gives the page to open. */
    fun openOrderLine(entryId: String): String? {
        val order = _uiState.value.order ?: return null
        val line = order.session.lines.firstOrNull { it.entry.id == entryId } ?: return null
        if (line.isLoading) return null
        _uiState.update { state -> state.order?.let { state.copy(order = it.copy(session = it.session.withMarkedOpened(entryId))) } ?: state }
        return line.openUrl(order.session.provider)
    }

    fun closeOrder() {
        orderJob?.cancel()
        _uiState.update { it.copy(order = null, chooser = it.chooser?.takeIf { c -> c.target != GroceryChooserFor.ORDER }) }
    }

    /** "Remove N ordered items from the list": only the rows opened in the shop, through the
     *  list's ordinary delete path. The sheet closes; the removed entries come back for Undo. */
    fun removeOrdered(): List<ShoppingListEntry> {
        val order = _uiState.value.order ?: return emptyList()
        val ids = order.session.removableEntryIds()
        val removed = order.session.lines.map { it.entry }.filter { it.id in ids }
        closeOrder()
        if (removed.isNotEmpty()) list.remove(removed)
        return removed
    }

    fun restoreRemoved(entries: List<ShoppingListEntry>) {
        if (entries.isNotEmpty()) list.restore(entries)
    }

    /** Debug demo launches only: shows [state] and calls nothing. */
    fun showDemo(state: GroceryUiState) {
        demo = true
        pricingJob?.cancel()
        orderJob?.cancel()
        _uiState.value = state
    }
}
