import Foundation

/// Ordering the shopping list from a grocery chain: catalog candidates, their ranking, NOK
/// amounts and the order session's state.
///
/// Hand-ported from `shared`'s `GroceryCatalogModels.kt` and `GroceryOrderSession.kt`; both run
/// `shared/src/androidHostTest/fixtures/grocery_providers.json` (`iosApp/GroceryCheck/check.sh`).
/// Change the two together.
public struct GroceryProductCandidate: Equatable, Identifiable {
    public let id: String
    public let name: String
    public var brand: String?
    public var ean: String?
    public var imageUrl: String?
    public var priceNok: Double?
    public var unitPriceLabel: String?
    public let url: String

    public init(
        id: String,
        name: String,
        brand: String? = nil,
        ean: String? = nil,
        imageUrl: String? = nil,
        priceNok: Double? = nil,
        unitPriceLabel: String? = nil,
        url: String
    ) {
        self.id = id
        self.name = name
        self.brand = brand
        self.ean = ean
        self.imageUrl = imageUrl
        self.priceNok = priceNok
        self.unitPriceLabel = unitPriceLabel
        self.url = url
    }
}

public enum GroceryMatchOutcome: Equatable {
    case matched([GroceryProductCandidate])
    case searchFallback(String)
    case offline
    case rateLimited
}

public enum GroceryOrder {

    /// `candidates` ranked against `entryName` by `NameSimilarity.score` (exact > substring >
    /// Jaccard), keeping the catalog's order where scores tie.
    public static func rank(_ entryName: String, _ candidates: [GroceryProductCandidate]) -> [GroceryProductCandidate] {
        if candidates.count <= 1 { return candidates }
        return candidates.enumerated()
            .map { (offset: $0.offset, candidate: $0.element, score: NameSimilarity.score(entryName, $0.element.name)) }
            .sorted { $0.score != $1.score ? $0.score > $1.score : $0.offset < $1.offset }
            .map(\.candidate)
    }

    /// `"24,90 kr"` (or `"24.90 kr"`): rounded to øre half to even, as Kotlin's `round`; no
    /// grouping; a negative or non-finite amount shows as 0.
    public static func formatNok(_ amount: Double, decimalComma: Bool = true) -> String {
        var cents: Int64 = 0
        if amount.isFinite {
            let rounded = (amount * 100).rounded(.toNearestOrEven)
            cents = rounded <= 0 ? 0 : (rounded >= Double(maxCents) ? maxCents : Int64(rounded))
        }
        let whole = cents / 100
        let fraction = cents % 100
        let separator = decimalComma ? "," : "."
        return "\(whole)\(separator)\(fraction < 10 ? "0" : "")\(fraction) kr"
    }

    /// 10^13 øre, as Kotlin's `MAX_NOK_CENTS`.
    private static let maxCents: Int64 = 10_000_000_000_000
}

public struct GroceryOrderLine: Equatable {
    public let entry: ShoppingListEntry
    public var included: Bool = true
    public var searchQuery: String
    public var isLoading: Bool = false
    public var outcome: GroceryMatchOutcome?
    public var selectedCandidateIndex: Int = 0
    public var openedInStore: Bool = false

    public init(entry: ShoppingListEntry, isLoading: Bool = false, outcome: GroceryMatchOutcome? = nil) {
        self.entry = entry
        self.searchQuery = entry.productName
        self.isLoading = isLoading
        self.outcome = outcome
    }

    public var candidates: [GroceryProductCandidate] {
        if case .matched(let list) = outcome { return list }
        return []
    }

    public var selectedCandidate: GroceryProductCandidate? {
        let list = candidates
        return list.indices.contains(selectedCandidateIndex) ? list[selectedCandidateIndex] : nil
    }

    /// The page "Open" goes to. A selected product: the shop's page for its EAN where the shop has
    /// one (`GroceryProvider.productUrl`; the catalog's link can point at another product there),
    /// else the catalog's link. No product: the search fallback, else a search for the line's
    /// query (the list's own name unless the person searched again). Kotlin's `openUrl`.
    public func openUrl(_ provider: GroceryProvider) -> String {
        if let candidate = selectedCandidate { return provider.productUrl(candidate.ean) ?? candidate.url }
        if case .searchFallback(let url) = outcome { return url }
        return provider.searchUrl(searchQuery)
    }

    public var lineEstimatedNok: Double? {
        guard let price = selectedCandidate?.priceNok else { return nil }
        return price * Double(max(entry.quantity, 1))
    }
}

public struct GroceryOrderSession: Equatable {
    public let provider: GroceryProvider
    public var lines: [GroceryOrderLine]
    public var catalogEnabled: Bool = false

    public static func create(entries: [ShoppingListEntry], provider: GroceryProvider, catalogEnabled: Bool) -> GroceryOrderSession {
        GroceryOrderSession(
            provider: provider,
            lines: entries.map { entry in
                GroceryOrderLine(
                    entry: entry,
                    isLoading: catalogEnabled,
                    outcome: catalogEnabled ? nil : .searchFallback(provider.searchUrl(entry.productName))
                )
            },
            catalogEnabled: catalogEnabled
        )
    }

    public var isMatching: Bool { lines.contains { $0.isLoading } }
    public var includedCount: Int { lines.filter(\.included).count }
    public var openedCount: Int { lines.filter(\.openedInStore).count }

    /// The estimated total of the included lines that have a priced selection; nil if none.
    public var estimatedTotalNok: Double? {
        var total = 0.0
        var hasPrice = false
        for line in lines where line.included {
            guard let price = line.lineEstimatedNok else { continue }
            total += price
            hasPrice = true
        }
        return hasPrice ? total : nil
    }

    /// What "Remove N ordered items" takes off the list: only the lines opened in the shop, never
    /// an unopened one (it may not have been bought). Empty when none is opened, and then the
    /// action isn't shown.
    public var removableEntryIds: Set<String> {
        Set(lines.filter(\.openedInStore).map(\.entry.id))
    }

    public var nextUnopenedLine: GroceryOrderLine? {
        lines.first { $0.included && !$0.openedInStore && !$0.isLoading }
    }

    public func withLineUpdated(_ entryId: String, _ transform: (GroceryOrderLine) -> GroceryOrderLine) -> GroceryOrderSession {
        var copy = self
        copy.lines = lines.map { $0.entry.id == entryId ? transform($0) : $0 }
        return copy
    }

    public func withCandidateSelected(_ entryId: String, index: Int) -> GroceryOrderSession {
        withLineUpdated(entryId) { line in
            guard line.candidates.indices.contains(index) else { return line }
            var next = line
            next.selectedCandidateIndex = index
            return next
        }
    }

    public func withToggled(_ entryId: String) -> GroceryOrderSession {
        withLineUpdated(entryId) { line in
            var next = line
            next.included.toggle()
            return next
        }
    }

    public func withMarkedOpened(_ entryId: String) -> GroceryOrderSession {
        withLineUpdated(entryId) { line in
            var next = line
            next.openedInStore = true
            return next
        }
    }

    /// A new lookup under `query` (blank keeps the entry's name): loading, the old outcome and
    /// selection dropped, the opened mark kept.
    public func withSearching(_ entryId: String, query: String) -> GroceryOrderSession {
        withLineUpdated(entryId) { line in
            var next = line
            let blank = query.unicodeScalars.allSatisfy(GroceryProvider.isKotlinWhitespace)
            next.searchQuery = blank ? line.entry.productName : query
            next.isLoading = true
            next.outcome = nil
            next.selectedCandidateIndex = 0
            return next
        }
    }

    /// A lookup's answer: loading ends, the first candidate is selected, and a matched list is
    /// ranked against the line's search query.
    public func withOutcome(_ entryId: String, _ outcome: GroceryMatchOutcome) -> GroceryOrderSession {
        withLineUpdated(entryId) { line in
            var next = line
            if case .matched(let list) = outcome {
                next.outcome = .matched(GroceryOrder.rank(line.searchQuery, list))
            } else {
                next.outcome = outcome
            }
            next.isLoading = false
            next.selectedCandidateIndex = 0
            return next
        }
    }
}
