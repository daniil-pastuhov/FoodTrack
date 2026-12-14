import Foundation

/// A country whose grocery chains the shopping list can be ordered from.
///
/// Hand-ported from `shared`'s `com.foodtracker.grocery.GroceryProvider.kt`; both run the table
/// `shared/src/androidHostTest/fixtures/grocery_providers.json` (here through
/// `iosApp/GroceryCheck/check.sh`). Change the two together.
public struct GroceryCountry: Equatable {
    public let code: String
    public let defaultProviderId: String
}

/// A grocery chain with online ordering: its Kassalapp chain code (for testers' catalog matches)
/// and its store web search, which everyone else is linked to.
public struct GroceryProvider: Equatable, Identifiable {
    public let id: String
    public let countryCode: String
    public let displayName: String
    public let kassalChainCode: String
    public let baseUrl: String
    public let searchUrlTemplate: String
    /// The product page by its EAN (`{ean}`), only where the shop's site is known to open one that
    /// way; nil where it isn't (the catalog's own link is used there).
    public var productUrlTemplate: String? = nil

    /// The product page for `ean` when this shop has a `productUrlTemplate` and `ean` is a valid
    /// EAN-13 or EAN-8 (check digit included); nil otherwise.
    public func productUrl(_ ean: String?) -> String? {
        guard let template = productUrlTemplate, let code = GroceryProvider.storeEan(ean) else { return nil }
        return template.replacingOccurrences(of: "{ean}", with: code)
    }

    /// `raw` trimmed (Kotlin's `trim()`) when it is a valid EAN-13 or EAN-8: only ASCII digits and
    /// the GS1 check digit right (weights 3 and 1 from the right, the check digit excluded); nil
    /// otherwise. Kotlin `groceryStoreEanOf`.
    static func storeEan(_ raw: String?) -> String? {
        guard let raw else { return nil }
        let code = Array(raw.unicodeScalars.drop(while: isKotlinWhitespace).reversed().drop(while: isKotlinWhitespace).reversed())
        guard code.count == 8 || code.count == 13,
              code.allSatisfy({ $0.value >= 0x30 && $0.value <= 0x39 }) else { return nil }
        let digits = code.map { Int($0.value) - 0x30 }
        var sum = 0
        for i in 0..<(digits.count - 1) {
            let digit = digits[digits.count - 2 - i]
            sum += i % 2 == 0 ? digit * 3 : digit
        }
        guard (10 - sum % 10) % 10 == digits[digits.count - 1] else { return nil }
        return String(String.UnicodeScalarView(code))
    }

    /// The store's web search for `query`: whitespace collapsed (`collapseWhitespace`), UTF-8
    /// percent-encoded except `A-Z a-z 0-9 - _ . ~`; the store's front page when nothing is left.
    public func searchUrl(_ query: String) -> String {
        let cleaned = GroceryProvider.collapseWhitespace(query)
        if cleaned.isEmpty { return baseUrl }
        return searchUrlTemplate.replacingOccurrences(of: "{query}", with: GroceryProvider.percentEncode(cleaned))
    }

    /// Every run of whitespace becomes one space, the ends trimmed. Whitespace is Kotlin's
    /// `Char.isWhitespace`: Unicode Zs, Zl, Zp, U+0009...U+000D and U+001C...U+001F. Not Swift's
    /// `isWhitespace`, which also takes U+0085 and leaves out U+001C...U+001F.
    static func collapseWhitespace(_ value: String) -> String {
        var out = String.UnicodeScalarView()
        var pendingSpace = false
        for scalar in value.unicodeScalars {
            if isKotlinWhitespace(scalar) {
                pendingSpace = !out.isEmpty
            } else {
                if pendingSpace { out.append(" ") }
                pendingSpace = false
                out.append(scalar)
            }
        }
        return String(out)
    }

    static func isKotlinWhitespace(_ scalar: Unicode.Scalar) -> Bool {
        switch scalar.value {
        case 0x09...0x0D, 0x1C...0x1F: return true
        default:
            switch scalar.properties.generalCategory {
            case .spaceSeparator, .lineSeparator, .paragraphSeparator: return true
            default: return false
            }
        }
    }

    private static let hexDigits = Array("0123456789ABCDEF".utf8)

    static func percentEncode(_ value: String) -> String {
        var out = [UInt8]()
        out.reserveCapacity(value.utf8.count)
        for byte in value.utf8 {
            let unreserved = (byte >= 0x41 && byte <= 0x5A) || (byte >= 0x61 && byte <= 0x7A) ||
                (byte >= 0x30 && byte <= 0x39) || byte == 0x2D || byte == 0x5F || byte == 0x2E || byte == 0x7E
            if unreserved {
                out.append(byte)
            } else {
                out.append(0x25)
                out.append(hexDigits[Int(byte >> 4)])
                out.append(hexDigits[Int(byte & 0x0F)])
            }
        }
        return String(decoding: out, as: UTF8.self)
    }
}

/// The chains on offer, by country (Norway: Meny and Oda first; Spar later).
public enum GroceryProviderRegistry {
    public static let countries: [GroceryCountry] = [
        GroceryCountry(code: "NO", defaultProviderId: "meny_no")
    ]

    public static let menyNo = GroceryProvider(
        id: "meny_no",
        countryCode: "NO",
        displayName: "Meny",
        kassalChainCode: "MENY_NO",
        baseUrl: "https://meny.no",
        // meny.no's search reads only `query`; `expanded=products` opens the products tab, as its
        // own search box does. A product page opens by its EAN: /varer/p-<ean>.
        searchUrlTemplate: "https://meny.no/sok?query={query}&expanded=products",
        productUrlTemplate: "https://meny.no/varer/p-{ean}"
    )

    public static let odaNo = GroceryProvider(
        id: "oda_no",
        countryCode: "NO",
        displayName: "Oda",
        kassalChainCode: "ODA_NO",
        baseUrl: "https://oda.com",
        // Oda's product pages are by its own ids, not the EAN: no product template.
        searchUrlTemplate: "https://oda.com/no/search/products/?q={query}"
    )

    public static let providers: [GroceryProvider] = [menyNo, odaNo]

    /// Kotlin's `trim()` then `uppercase()` / `lowercase()`; nil when nothing is left.
    private static func normalized(_ value: String?, upper: Bool) -> String? {
        guard let value else { return nil }
        let trimmed = String(String.UnicodeScalarView(
            value.unicodeScalars.drop(while: GroceryProvider.isKotlinWhitespace)
                .reversed().drop(while: GroceryProvider.isKotlinWhitespace).reversed()
        ))
        if trimmed.isEmpty { return nil }
        return upper ? trimmed.uppercased() : trimmed.lowercased()
    }

    public static func country(code: String?) -> GroceryCountry? {
        guard let norm = normalized(code, upper: true) else { return nil }
        return countries.first { $0.code == norm }
    }

    /// The saved country if supported, otherwise the device's region (e.g. `"NO"`); nil when
    /// neither is a supported country yet.
    public static func resolveCountry(saved: String?, deviceRegion: String?) -> GroceryCountry? {
        country(code: saved) ?? country(code: deviceRegion)
    }

    public static func providers(forCountry code: String?) -> [GroceryProvider] {
        guard let norm = normalized(code, upper: true) else { return [] }
        return providers.filter { $0.countryCode == norm }
    }

    public static func provider(id: String?) -> GroceryProvider? {
        guard let norm = normalized(id, upper: false) else { return nil }
        return providers.first { $0.id == norm }
    }

    /// The saved chain when it belongs to `country`, else the country's default (or its first).
    public static func resolveProvider(saved: String?, country code: String?) -> GroceryProvider? {
        guard let country = country(code: code) else { return nil }
        if let saved = provider(id: saved), saved.countryCode == country.code { return saved }
        return provider(id: country.defaultProviderId) ?? providers(forCountry: country.code).first
    }
}
