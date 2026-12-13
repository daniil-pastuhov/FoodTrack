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
    val searchUrlTemplate: String
) {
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
        searchUrlTemplate = "https://meny.no/sok?q={query}"
    )

    val ODA_NO = GroceryProvider(
        id = "oda_no",
        countryCode = "NO",
        displayName = "Oda",
        kassalChainCode = "ODA_NO",
        baseUrl = "https://oda.com",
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
