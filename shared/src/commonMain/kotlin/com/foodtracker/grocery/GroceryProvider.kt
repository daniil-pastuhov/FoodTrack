package com.foodtracker.grocery

/**
 * Country-aware catalog of local grocery chains supporting online ordering, starting with Norway
 * (`NO`: Meny and Oda; Spar appended in the final step).
 *
 * Pure rules mirrored on iOS in `Grocery/GroceryProvider.swift` and verified by
 * `shared/src/androidHostTest/fixtures/grocery_providers.json`.
 */
data class GroceryCountry(
    val code: String,
    val defaultProviderId: String
)

data class GroceryProvider(
    val id: String,
    val countryCode: String,
    val displayName: String,
    val kassalChainCode: String,
    val baseUrl: String,
    val searchUrlTemplate: String,
    /** The product page by its EAN (`{ean}`), only where the shop's site is known to open one
     *  that way; null where it isn't (the catalog's own link is used there). */
    val productUrlTemplate: String? = null
) {
    /** The product page for [ean] when this shop has a [productUrlTemplate] and [ean] is a valid
     *  EAN-13 or EAN-8 (check digit included); null otherwise. */
    fun productUrl(ean: String?): String? {
        val template = productUrlTemplate ?: return null
        val code = groceryStoreEanOf(ean) ?: return null
        return template.replace("{ean}", code)
    }

    /** Store web search URL for [query], used directly for non-testers or as a fallback when no
     *  catalog match is returned. */
    fun searchUrl(query: String): String {
        val cleaned = collapseGroceryWhitespace(query)
        if (cleaned.isEmpty()) return baseUrl
        return searchUrlTemplate.replace("{query}", percentEncodeUtf8(cleaned))
    }
}

object GroceryProviderRegistry {
    val COUNTRIES: List<GroceryCountry> = listOf(
        GroceryCountry(code = "NO", defaultProviderId = "meny_no")
    )

    val MENY_NO = GroceryProvider(
        id = "meny_no",
        countryCode = "NO",
        displayName = "Meny",
        kassalChainCode = "MENY_NO",
        baseUrl = "https://meny.no",
        // meny.no's search reads only `query`; `expanded=products` opens the products tab, as its
        // own search box does. A product page opens by its EAN: /varer/p-<ean>.
        searchUrlTemplate = "https://meny.no/sok?query={query}&expanded=products",
        productUrlTemplate = "https://meny.no/varer/p-{ean}"
    )

    val ODA_NO = GroceryProvider(
        id = "oda_no",
        countryCode = "NO",
        displayName = "Oda",
        kassalChainCode = "ODA_NO",
        baseUrl = "https://oda.com",
        // Oda's product pages are by its own ids, not the EAN: no product template.
        searchUrlTemplate = "https://oda.com/no/search/products/?q={query}"
    )

    val PROVIDERS: List<GroceryProvider> = listOf(MENY_NO, ODA_NO)

    fun countryByCode(code: String?): GroceryCountry? {
        val norm = code?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return null
        return COUNTRIES.firstOrNull { it.code == norm }
    }

    /** Picks the explicit saved country if supported, otherwise falls back to [deviceRegionCode]
     *  (e.g., `"NO"`). Returns null when neither is a supported country yet. */
    fun resolveCountry(savedCountryCode: String?, deviceRegionCode: String?): GroceryCountry? =
        countryByCode(savedCountryCode) ?: countryByCode(deviceRegionCode)

    fun providersForCountry(countryCode: String?): List<GroceryProvider> {
        val norm = countryCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: return emptyList()
        return PROVIDERS.filter { it.countryCode == norm }
    }

    fun providerById(id: String?): GroceryProvider? {
        val norm = id?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return PROVIDERS.firstOrNull { it.id == norm }
    }

    fun resolveProvider(savedProviderId: String?, countryCode: String?): GroceryProvider? {
        val country = countryByCode(countryCode) ?: return null
        val saved = providerById(savedProviderId)?.takeIf { it.countryCode == country.code }
        return saved ?: providerById(country.defaultProviderId) ?: providersForCountry(country.code).firstOrNull()
    }
}

/**
 * [raw] trimmed when it is a valid EAN-13 or EAN-8: only ASCII digits, and the GS1 check digit
 * right (weights 3 and 1 from the right, the check digit excluded); null otherwise. iOS
 * `GroceryProvider.storeEan`.
 */
fun groceryStoreEanOf(raw: String?): String? {
    val code = raw?.trim() ?: return null
    if (code.length != 8 && code.length != 13) return null
    if (!code.all { it in '0'..'9' }) return null
    var sum = 0
    for (i in 0 until code.length - 1) {
        val digit = code[code.length - 2 - i] - '0'
        sum += if (i % 2 == 0) digit * 3 else digit
    }
    return code.takeIf { (10 - sum % 10) % 10 == code.last() - '0' }
}

/**
 * Every run of whitespace becomes one space, and the ends are trimmed. Whitespace is
 * [Char.isWhitespace] (Unicode Zs, Zl, Zp, tab, line feed, vertical tab, form feed, carriage
 * return and U+001C..U+001F), the same on every target; a `\s` regex would mean ASCII
 * whitespace only on the JVM, so a no-break space inside a name was kept and encoded while one
 * at the ends was trimmed. iOS `GroceryProvider.collapseWhitespace` uses this exact set.
 */
internal fun collapseGroceryWhitespace(value: String): String {
    val out = StringBuilder(value.length)
    var pendingSpace = false
    for (c in value) {
        if (c.isWhitespace()) {
            pendingSpace = out.isNotEmpty()
        } else {
            if (pendingSpace) out.append(' ')
            pendingSpace = false
            out.append(c)
        }
    }
    return out.toString()
}

private val HEX_DIGITS = "0123456789ABCDEF".toCharArray()

internal fun percentEncodeUtf8(value: String): String {
    val bytes = value.encodeToByteArray()
    val out = StringBuilder(bytes.size)
    for (b in bytes) {
        val code = b.toInt() and 0xFF
        val isUnreserved =
            (code in 'A'.code..'Z'.code) ||
                (code in 'a'.code..'z'.code) ||
                (code in '0'.code..'9'.code) ||
                code == '-'.code || code == '_'.code || code == '.'.code || code == '~'.code
        if (isUnreserved) {
            out.append(code.toChar())
        } else {
            out.append('%')
            out.append(HEX_DIGITS[code ushr 4])
            out.append(HEX_DIGITS[code and 0x0F])
        }
    }
    return out.toString()
}
