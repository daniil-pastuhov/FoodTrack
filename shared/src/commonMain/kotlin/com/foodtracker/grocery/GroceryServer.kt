package com.foodtracker.grocery

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * The grocery callables (functions/CONTRACT.md "`priceGroceryList`", "`searchGroceryCatalog`"),
 * for the owner's test accounts only. The apps call them only while [GroceryAccess.catalog] is
 * true: the account's latest `getBalance` said `acceptsGroceryCatalog`, and a Firebase user already
 * exists (none is ever made for this). Everyone else gets the store search links, built on the
 * phone. Android: `FirebaseGroceryServer`; builds without the paid route: [NoGroceryServer].
 */
interface GroceryServer {
    /** Prices of 1 to 10 entries at every chain in `groceryChains` (the apps send
     *  [GROCERY_PRICE_BATCH] at a time). */
    suspend fun priceList(entries: List<GroceryPriceEntry>): GroceryResult<GroceryPriceReply>

    /** Product matches for one line at one chain (`chainCode` one of the online shops'
     *  [GroceryProvider.kassalChainCode]). */
    suspend fun search(chainCode: String, query: String?, ean: String?): GroceryResult<List<GroceryProductCandidate>>
}

/** Builds that can't reach our server (sideloaded, forks): nothing is ever called. */
object NoGroceryServer : GroceryServer {
    override suspend fun priceList(entries: List<GroceryPriceEntry>): GroceryResult<GroceryPriceReply> =
        GroceryResult.Failed(GroceryCallError.UNAVAILABLE)

    override suspend fun search(chainCode: String, query: String?, ean: String?): GroceryResult<List<GroceryProductCandidate>> =
        GroceryResult.Failed(GroceryCallError.UNAVAILABLE)
}

/** What the paid route last learned from `getBalance` (functions/CONTRACT.md "Capability
 *  `acceptsGroceryCatalog`"): [catalog] only for a tester's existing account; [chains], the codes
 *  with recent prices in display order, kept from the last reply that carried them. */
data class GroceryAccess(val catalog: Boolean = false, val chains: List<String> = emptyList())

/** One entry of a `priceGroceryList` request: [key] the entry's own id, echoed back. */
data class GroceryPriceEntry(val key: String, val name: String, val ean: String? = null)

data class GroceryMatchedProduct(
    val name: String,
    val brand: String? = null,
    val ean: String? = null,
    val imageUrl: String? = null
)

/** One chain's price for one product: the price of one, NOK; [url] the product's page there, or
 *  null (link to the chain's search instead). */
data class GroceryChainPrice(
    val chain: String,
    val priceNok: Double,
    val unitPriceLabel: String? = null,
    val url: String? = null
)

/** One entry's answer: the matched product (null: nothing found) and its recent prices. */
data class GroceryPricedItem(
    val key: String,
    val product: GroceryMatchedProduct?,
    val prices: List<GroceryChainPrice>
)

data class GroceryPriceReply(val chains: List<String>, val items: List<GroceryPricedItem>)

enum class GroceryCallError {
    /** No connection, or the call timed out. */
    OFFLINE,

    /** Kassalapp's limit, or the function's throttle: try again in a minute. */
    RATE_LIMITED,

    /** Anything else: not a tester (any more), the catalog down, a malformed reply. */
    UNAVAILABLE
}

sealed interface GroceryResult<out T> {
    data class Ok<T>(val value: T) : GroceryResult<T>
    data class Failed(val error: GroceryCallError) : GroceryResult<Nothing>
}

/** Entries per `priceGroceryList` call (the contract allows 10; 5 shows progress). */
const val GROCERY_PRICE_BATCH = 5

/** The contract's caps on a name (after whitespace runs become one space) and a key. */
const val GROCERY_NAME_MAX = 120
const val GROCERY_KEY_MAX = 64

/** A barcode as the contract takes it (8 to 14 digits), else null. */
fun groceryEanOf(raw: String?): String? = raw?.trim()?.takeIf { it.length in 8..14 && it.all { c -> c in '0'..'9' } }

/** A name as sent: whitespace collapsed, cut at [GROCERY_NAME_MAX] characters (never inside a
 *  surrogate pair). */
fun groceryWireName(name: String): String {
    val cleaned = collapseGroceryWhitespace(name)
    if (cleaned.length <= GROCERY_NAME_MAX) return cleaned
    var end = GROCERY_NAME_MAX
    if (cleaned[end - 1].isHighSurrogate()) end--
    return cleaned.substring(0, end).trimEnd()
}

/** `priceGroceryList`'s request. */
fun groceryPriceRequestJson(entries: List<GroceryPriceEntry>): JsonObject = JsonObject(
    mapOf(
        "entries" to JsonArray(
            entries.map { entry ->
                JsonObject(
                    buildMap {
                        put("key", JsonPrimitive(entry.key))
                        put("name", JsonPrimitive(groceryWireName(entry.name)))
                        groceryEanOf(entry.ean)?.let { put("ean", JsonPrimitive(it)) }
                    }
                )
            }
        )
    )
)

/** `searchGroceryCatalog`'s request; null when it has neither a query nor a barcode. */
fun grocerySearchRequestJson(chainCode: String, query: String?, ean: String?): JsonObject? {
    val q = query?.let(::groceryWireName)?.takeIf { it.isNotEmpty() }
    val code = groceryEanOf(ean)
    if (q == null && code == null) return null
    return JsonObject(
        buildMap {
            put("chainCode", JsonPrimitive(chainCode))
            q?.let { put("query", JsonPrimitive(it)) }
            code?.let { put("ean", JsonPrimitive(it)) }
        }
    )
}

private fun JsonElement?.stringOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private fun JsonElement?.httpsOrNull(): String? = stringOrNull()?.takeIf { it.startsWith("https://") }

private fun JsonElement?.priceOrNull(): Double? =
    (this as? JsonPrimitive)?.takeUnless { it.isString || it == JsonNull }?.doubleOrNull?.takeIf { it.isFinite() && it >= 0 }

/**
 * `priceGroceryList`'s reply, read leniently: an item without a key is dropped, a product without
 * a name reads as none, a price that isn't a finite amount of zero or more (or at a chain the reply
 * doesn't list) is dropped, links only when https. Null when it isn't the contract's shape at all.
 */
fun groceryPriceReplyOf(json: JsonElement): GroceryPriceReply? {
    val reply = json as? JsonObject ?: return null
    val chains = (reply["chains"] as? JsonArray)?.mapNotNull { it.stringOrNull() }?.distinct() ?: return null
    val items = (reply["items"] as? JsonArray ?: return null).mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        val key = item["key"].stringOrNull() ?: return@mapNotNull null
        val product = (item["product"] as? JsonObject)?.let { p ->
            p["name"].stringOrNull()?.let { name ->
                GroceryMatchedProduct(name, p["brand"].stringOrNull(), groceryEanOf(p["ean"].stringOrNull()), p["imageUrl"].httpsOrNull())
            }
        }
        val prices = (item["prices"] as? JsonArray).orEmpty().mapNotNull { pe ->
            val price = pe as? JsonObject ?: return@mapNotNull null
            val chain = price["chain"].stringOrNull()?.takeIf { it in chains } ?: return@mapNotNull null
            val nok = price["priceNok"].priceOrNull() ?: return@mapNotNull null
            GroceryChainPrice(chain, nok, price["unitPriceLabel"].stringOrNull(), price["url"].httpsOrNull())
        }.distinctBy { it.chain }
        GroceryPricedItem(key, product, if (product == null) emptyList() else prices)
    }
    return GroceryPriceReply(chains, items)
}

/** `searchGroceryCatalog`'s reply: candidates with a name and an https [GroceryProductCandidate.url];
 *  null when it isn't the contract's shape. */
fun groceryCandidatesOf(json: JsonElement): List<GroceryProductCandidate>? {
    val list = (json as? JsonObject)?.get("candidates") as? JsonArray ?: return null
    return list.mapNotNull { element ->
        val c = element as? JsonObject ?: return@mapNotNull null
        val name = c["name"].stringOrNull() ?: return@mapNotNull null
        val url = c["url"].httpsOrNull() ?: return@mapNotNull null
        GroceryProductCandidate(
            id = c["id"].stringOrNull() ?: url,
            name = name,
            brand = c["brand"].stringOrNull(),
            ean = groceryEanOf(c["ean"].stringOrNull()),
            imageUrl = c["imageUrl"].httpsOrNull(),
            priceNok = c["priceNok"].priceOrNull(),
            unitPriceLabel = c["unitPriceLabel"].stringOrNull(),
            url = url
        )
    }.distinctBy { it.url }
}

// --- Chains ------------------------------------------------------------------------------------

/** Kassalapp's chain codes as people know them. A code not here (a chain the server starts listing
 *  later) is shown from its code: "REMA_1000" → "Rema 1000". */
private val CHAIN_NAMES = mapOf(
    "MENY_NO" to "Meny",
    "SPAR_NO" to "Spar",
    "JOKER_NO" to "Joker",
    "BUNNPRIS" to "Bunnpris",
    "ODA_NO" to "Oda",
    "KIWI" to "Kiwi",
    "REMA_1000" to "Rema 1000",
    "COOP_EXTRA" to "Coop Extra",
    "COOP_PRIX" to "Coop Prix",
    "COOP_MEGA" to "Coop Mega",
    "COOP_OBS" to "Obs",
    "COOP_MARKED" to "Coop Marked",
    "ENGROSSNETT_NO" to "Engrossnett"
)

/** The chains that deliver only, with no shop to walk into. */
private val DELIVERY_ONLY = setOf("ODA_NO")

fun groceryChainName(code: String): String = CHAIN_NAMES[code] ?: code
    .removeSuffix("_NO")
    .split('_')
    .filter { it.isNotEmpty() }
    .joinToString(" ") { word -> word.lowercase().replaceFirstChar { it.uppercase() } }
    .ifEmpty { code }

fun groceryChainIsDeliveryOnly(code: String): Boolean = code in DELIVERY_ONLY

/** The online shop of [code], when the app can order from it (Meny, Oda). */
fun groceryOnlineShopOf(code: String): GroceryProvider? =
    GroceryProviderRegistry.PROVIDERS.firstOrNull { it.kassalChainCode == code }

/** The person's chains that the server lists now, in the person's order. A chain that dropped off
 *  stays in the setting ([stored]) but isn't shown or priced. */
fun groceryShownChains(stored: List<String>?, offered: List<String>): List<String> =
    stored.orEmpty().filter { it in offered }.distinct()

/**
 * The setting after the chain list closed with [ticked]: the stored order kept, chains the server
 * no longer lists kept (ticked again if they come back), unticked shown chains dropped, newly
 * ticked ones added in the server's order.
 */
fun groceryChainsAfter(stored: List<String>?, offered: List<String>, ticked: Set<String>): List<String> {
    val kept = stored.orEmpty().distinct().filter { it !in offered || it in ticked }
    return kept + offered.filter { it in ticked && it !in kept }
}

// --- Country ---------------------------------------------------------------------------------

/** Stored as [com.foodtracker.model.AppSettings.groceryCountryCode] when the person chose "Not set"
 *  in Settings: no country, whatever the phone's region says (null means never chosen). */
const val GROCERY_COUNTRY_NOT_SET = "NONE"

/** The person's grocery country: their own choice when they made one ("Not set" included), else
 *  the phone's [deviceRegion]; null when neither is a supported country. */
fun groceryCountryOf(savedCountryCode: String?, deviceRegion: String?): GroceryCountry? =
    if (savedCountryCode == null) GroceryProviderRegistry.countryByCode(deviceRegion)
    else GroceryProviderRegistry.countryByCode(savedCountryCode)

// --- Remembered on the phone -------------------------------------------------------------------

/** "Not this product": the product chosen for a list name, remembered on this phone only (never in
 *  the backup file), and sent as that entry's `ean` in the next pricing request. */
@Serializable
data class GroceryChosenProduct(val ean: String, val name: String, val brand: String? = null)

/** What the grocery screens keep on this phone, apart from the settings and the backup file. */
interface GroceryPrefs {
    /** "At most 1 / 2 / 3 shops": 1..3, 2 until changed. */
    var maxShops: Int
    fun chosenProduct(listName: String): GroceryChosenProduct?
    fun choose(listName: String, product: GroceryChosenProduct)
}

const val GROCERY_DEFAULT_MAX_SHOPS = 2

/** The key a choice is remembered under: the list name, whitespace collapsed, lower-cased. */
fun groceryNameKey(listName: String): String = collapseGroceryWhitespace(listName).lowercase()

class InMemoryGroceryPrefs : GroceryPrefs {
    override var maxShops: Int = GROCERY_DEFAULT_MAX_SHOPS
        set(value) {
            field = value.coerceIn(1, 3)
        }
    private val chosen = mutableMapOf<String, GroceryChosenProduct>()
    override fun chosenProduct(listName: String): GroceryChosenProduct? = chosen[groceryNameKey(listName)]
    override fun choose(listName: String, product: GroceryChosenProduct) {
        chosen[groceryNameKey(listName)] = product
    }
}
