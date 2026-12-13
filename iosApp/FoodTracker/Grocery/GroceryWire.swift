import Foundation

// The grocery catalog's callables, for the owner's test accounts only (functions/CONTRACT.md
// "`priceGroceryList`" and "`searchGroceryCatalog`"; source of truth functions/src/contract.ts).
// Android: `GroceryPriceRequest` / `GroceryPriceReply` in shared's `RecipePaidServices.kt`, read in
// `FirebaseRecipeBackend.kt`. Replies are read leniently: an entry that can't be read is left out
// rather than failing the call.

/// One shopping list entry to price: the client's own key (echoed back), the name as written and,
/// when known, a barcode (the pantry's, or the person's "Not this product" choice).
struct GroceryPriceEntry: Encodable, Equatable, Sendable {
    let key: String
    let name: String
    var ean: String?

    /// 8 to 14 digits, as the server takes them; anything else is left out of the request.
    static func validEan(_ value: String?) -> String? {
        guard let value else { return nil }
        let trimmed = value.trimmingCharacters(in: .whitespaces)
        guard (8...14).contains(trimmed.count), trimmed.allSatisfy({ $0.isASCII && $0.isNumber }) else { return nil }
        return trimmed
    }

    /// At most 120 characters after collapsing whitespace, as the server's limit.
    static func wireName(_ value: String) -> String {
        String(GroceryProvider.collapseWhitespace(value).prefix(120))
    }
}

struct GroceryPriceRequest: Encodable, Sendable {
    let entries: [GroceryPriceEntry]
}

/// The matched product of a priced entry. `brand` and `imageUrl` are null for a barcode alone.
struct GroceryPricedProduct: Decodable, Equatable, Sendable {
    var name: String?
    var brand: String?
    var ean: String?
    var imageUrl: String?

    enum CodingKeys: String, CodingKey { case name, brand, ean, imageUrl }

    init(name: String?, brand: String? = nil, ean: String? = nil, imageUrl: String? = nil) {
        self.name = name
        self.brand = brand
        self.ean = ean
        self.imageUrl = imageUrl
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try? c.decodeIfPresent(String.self, forKey: .name)
        brand = try? c.decodeIfPresent(String.self, forKey: .brand)
        ean = try? c.decodeIfPresent(String.self, forKey: .ean)
        imageUrl = try? c.decodeIfPresent(String.self, forKey: .imageUrl)
    }

    /// "Helmelk 1 l · Tine": the product's name, then its brand when it has one.
    var label: String {
        [name, brand].compactMap { $0?.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }.joined(separator: " · ")
    }
}

/// A recent price (last 30 days) of the matched product at one chain.
struct GroceryChainPrice: Decodable, Equatable, Sendable {
    let chain: String
    let priceNok: Double
    var unitPriceLabel: String?
    /// The product's page at that chain when the server saw one (https only); else nil.
    var url: String?

    enum CodingKeys: String, CodingKey { case chain, priceNok, unitPriceLabel, url }

    init(chain: String, priceNok: Double, unitPriceLabel: String? = nil, url: String? = nil) {
        self.chain = chain
        self.priceNok = priceNok
        self.unitPriceLabel = unitPriceLabel
        self.url = url
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        chain = try c.decode(String.self, forKey: .chain)
        priceNok = try c.decode(Double.self, forKey: .priceNok)
        guard priceNok.isFinite, priceNok >= 0 else {
            throw DecodingError.dataCorruptedError(forKey: .priceNok, in: c, debugDescription: "not a price")
        }
        unitPriceLabel = try? c.decodeIfPresent(String.self, forKey: .unitPriceLabel)
        let link = try? c.decodeIfPresent(String.self, forKey: .url)
        url = link.flatMap { $0.lowercased().hasPrefix("https://") ? $0 : nil }
    }
}

struct GroceryPricedItem: Decodable, Equatable, Sendable {
    let key: String
    var product: GroceryPricedProduct?
    var prices: [GroceryChainPrice]

    enum CodingKeys: String, CodingKey { case key, product, prices }

    init(key: String, product: GroceryPricedProduct?, prices: [GroceryChainPrice]) {
        self.key = key
        self.product = product
        self.prices = prices
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        key = try c.decode(String.self, forKey: .key)
        product = try? c.decodeIfPresent(GroceryPricedProduct.self, forKey: .product)
        prices = (try? c.decodeIfPresent(GroceryLenientList<GroceryChainPrice>.self, forKey: .prices))?.values ?? []
    }
}

struct GroceryPriceReply: Decodable, Sendable {
    /// The chains in force when the call was answered: these, not the last `getBalance`'s.
    var chains: [String]?
    var items: [GroceryPricedItem]

    enum CodingKeys: String, CodingKey { case chains, items }

    init(chains: [String]?, items: [GroceryPricedItem]) {
        self.chains = chains
        self.items = items
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        chains = (try? c.decodeIfPresent(WireCodeList.self, forKey: .chains))?.value
        items = (try? c.decodeIfPresent(GroceryLenientList<GroceryPricedItem>.self, forKey: .items))?.values ?? []
    }
}

struct GroceryCatalogSearchRequest: Encodable, Sendable {
    let chainCode: String
    var query: String?
    var ean: String?
}

struct GroceryCatalogSearchReply: Decodable, Sendable {
    let candidates: [GroceryProductCandidate]

    private struct WireCandidate: Decodable {
        let id: String
        let name: String
        var brand: String?
        var ean: String?
        var imageUrl: String?
        var priceNok: Double?
        var unitPriceLabel: String?
        let url: String

        enum CodingKeys: String, CodingKey { case id, name, brand, ean, imageUrl, priceNok, unitPriceLabel, url }

        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            id = try c.decode(String.self, forKey: .id)
            name = try c.decode(String.self, forKey: .name)
            brand = try? c.decodeIfPresent(String.self, forKey: .brand)
            ean = try? c.decodeIfPresent(String.self, forKey: .ean)
            imageUrl = try? c.decodeIfPresent(String.self, forKey: .imageUrl)
            let price = try? c.decodeIfPresent(Double.self, forKey: .priceNok)
            priceNok = price.flatMap { $0.isFinite && $0 >= 0 ? $0 : nil }
            unitPriceLabel = try? c.decodeIfPresent(String.self, forKey: .unitPriceLabel)
            url = try c.decode(String.self, forKey: .url)
            guard url.lowercased().hasPrefix("https://") else {
                throw DecodingError.dataCorruptedError(forKey: .url, in: c, debugDescription: "not https")
            }
        }
    }

    enum CodingKeys: String, CodingKey { case candidates }

    init(candidates: [GroceryProductCandidate]) {
        self.candidates = candidates
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let wire = (try? c.decodeIfPresent(GroceryLenientList<WireCandidate>.self, forKey: .candidates))?.values ?? []
        candidates = wire.map {
            GroceryProductCandidate(
                id: $0.id, name: $0.name, brand: $0.brand, ean: $0.ean, imageUrl: $0.imageUrl,
                priceNok: $0.priceNok, unitPriceLabel: $0.unitPriceLabel, url: $0.url
            )
        }
    }
}

/// A list whose unreadable entries are left out.
struct GroceryLenientList<Element: Decodable & Sendable>: Decodable, Sendable {
    let values: [Element]

    private struct Entry: Decodable {
        let value: Element?
        init(from decoder: Decoder) throws {
            value = try? Element(from: decoder)
        }
    }

    init(from decoder: Decoder) throws {
        values = (try decoder.singleValueContainer().decode([Entry].self)).compactMap(\.value)
    }
}

/// Plain values only; declared in GroceryOrderSession.swift, which the check scripts compile alone.
extension GroceryProductCandidate: @unchecked Sendable {}
