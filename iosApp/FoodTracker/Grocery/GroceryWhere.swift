import Foundation
import SwiftUI
import UIKit

// "Where to buy it" and ordering the shopping list online (owner's decisions 2026-12-12,
// docs/design/grocery-plan.md "C"; design docs/design/src/pages/grocery.html). The split itself is
// `GroceryPlanner.plan` (GroceryPlan.swift); this file holds what the screens show and do around
// it. Android: shared's `grocery/` and `PantryStateHolder`'s grocery state; keep them in step.
// Nothing here is kept between visits but the person's choices: the chains (AppSettings, in
// backups), "at most N shops" and the products chosen with "Not this product" (this phone only).

// MARK: Chains

/// The chains "Where to buy it" names, by Kassalapp store code. Which ones are offered is the
/// server's (`groceryChains`), never this table: it only gives names to codes.
enum GroceryChains {
    private static let names: [String: String] = [
        "MENY_NO": "Meny", "SPAR_NO": "Spar", "JOKER_NO": "Joker", "BUNNPRIS": "Bunnpris",
        "ODA_NO": "Oda", "KIWI": "Kiwi", "REMA_1000": "Rema 1000", "COOP_EXTRA": "Extra",
        "COOP_PRIX": "Prix", "COOP_MEGA": "Mega", "COOP_OBS": "Obs", "COOP_MARKED": "Coop Marked",
        "ENGROSSNETT_NO": "Engrossnett",
    ]

    /// The chain's name; an unknown code reads as its words ("NEW_CHAIN_NO" → "New Chain").
    static func name(_ code: String) -> String {
        if let known = names[code] { return known }
        var words = code.split(separator: "_").map(String.init)
        if words.count > 1, words.last == "NO" { words.removeLast() }
        return words.map { $0.prefix(1).uppercased() + $0.dropFirst().lowercased() }.joined(separator: " ")
    }

    static func monogram(_ code: String) -> String { String(name(code).prefix(1)).uppercased() }

    /// Oda only delivers: no shop to walk into, and its delivery fee is never in a price.
    static func isDeliveryOnly(_ code: String) -> Bool { code == "ODA_NO" }

    /// The online shop for the chain, when it is one the app orders from (Meny, Oda).
    static func onlineShop(_ code: String) -> GroceryProvider? {
        GroceryProviderRegistry.providers.first { $0.kassalChainCode == code }
    }

    /// The person's chains that the server offers now, in the person's order. A ticked chain the
    /// server no longer lists stays in the setting but isn't shown or priced.
    static func shown(ticked: [String]?, offered: [String]) -> [String] {
        let offeredSet = Set(offered)
        var seen = Set<String>()
        return (ticked ?? []).filter { offeredSet.contains($0) && seen.insert($0).inserted }
    }

    /// Ticks or unticks `code`, keeping the order the chains were ticked in.
    static func toggled(_ ticked: [String], _ code: String) -> [String] {
        ticked.contains(code) ? ticked.filter { $0 != code } : ticked + [code]
    }

    /// Stored as `AppSettings.groceryCountryCode` when the person chose "Not set" in Settings: no
    /// country, whatever the phone's region says (nil means never chosen). Android
    /// `GROCERY_COUNTRY_NOT_SET`.
    static let countryNotSet = "NONE"

    /// The person's grocery country: their own choice when they made one ("Not set" included),
    /// else the phone's region; nil when neither is a supported country. Android `groceryCountryOf`.
    static func country(saved: String?, deviceRegion: String?) -> GroceryCountry? {
        saved == nil ? GroceryProviderRegistry.country(code: deviceRegion) : GroceryProviderRegistry.country(code: saved)
    }

    static var deviceRegion: String? { Locale.current.region?.identifier }

    /// The shop's site as people know it: "meny.no", "oda.com".
    static func site(_ provider: GroceryProvider) -> String {
        let host = URL(string: provider.baseUrl)?.host ?? provider.baseUrl
        return host.hasPrefix("www.") ? String(host.dropFirst(4)) : host
    }

    /// A tint for the chain's monogram, the same for a chain everywhere.
    static func tint(_ code: String) -> Color {
        let tints = [LarderColor.primaryContainer, LarderColor.infoContainer, LarderColor.warningContainer]
        let sum = code.unicodeScalars.reduce(0) { $0 + Int($1.value) }
        return tints[sum % tints.count]
    }
}

// MARK: Choices kept on this phone

/// "At most N shops" and the products chosen with "Not this product", by list name. Kept in
/// `UserDefaults` under their own keys: not in `AppSettings`, not in backups, never sent except
/// as the barcode of the next price request for that name.
struct GroceryPreferences {
    private let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    private enum Key {
        static let maxShops = "com.foodtracker.grocery.max_shops"
        static let choices = "com.foodtracker.grocery.product_choices"
    }

    static let defaultMaxShops = 2
    static let maxShopChoices = [1, 2, 3]
    /// The most names remembered; the oldest choice goes first.
    static let maxChoices = 200

    var maxShops: Int {
        get {
            let stored = defaults.integer(forKey: Key.maxShops)
            return Self.maxShopChoices.contains(stored) ? stored : Self.defaultMaxShops
        }
        nonmutating set {
            defaults.set(Self.maxShopChoices.contains(newValue) ? newValue : Self.defaultMaxShops, forKey: Key.maxShops)
        }
    }

    struct ProductChoice: Codable, Equatable {
        let ean: String
        let name: String
        var brand: String?
        var chosenAt: Date = Date()
    }

    /// The list name as a key: whitespace collapsed, lower-cased.
    static func key(_ name: String) -> String { GroceryProvider.collapseWhitespace(name).lowercased() }

    private var choices: [String: ProductChoice] {
        get {
            defaults.data(forKey: Key.choices).flatMap { try? JSONDecoder().decode([String: ProductChoice].self, from: $0) } ?? [:]
        }
        nonmutating set {
            defaults.set(try? JSONEncoder().encode(newValue), forKey: Key.choices)
        }
    }

    func choice(for name: String) -> ProductChoice? { choices[Self.key(name)] }

    func remember(_ choice: ProductChoice, for name: String) {
        var all = choices
        all[Self.key(name)] = choice
        if all.count > Self.maxChoices {
            let oldest = all.sorted { $0.value.chosenAt < $1.value.chosenAt }.prefix(all.count - Self.maxChoices)
            for (key, _) in oldest { all.removeValue(forKey: key) }
        }
        choices = all
    }
}

// MARK: The catalog

/// Where prices and matches come from: our server for the owner's test accounts
/// (`RecipeCredits`), or a demo with fixed data that sends nothing.
@MainActor
protocol GroceryCatalog: AnyObject {
    /// `priceGroceryList` and `searchGroceryCatalog` may be called (`acceptsGroceryCatalog`).
    var catalogAvailable: Bool { get }
    /// The chains with recent prices, in the server's order.
    var offeredChains: [String] { get }
    func price(_ entries: [GroceryPriceEntry]) async throws -> GroceryPriceReply
    func search(chainCode: String, query: String?, ean: String?) async throws -> [GroceryProductCandidate]
}

enum GroceryCatalogs {
    /// The catalog the screens use: our server through `credits`, or in a Debug demo launch
    /// (`-demoRoute groceries`) the demo, which sends nothing.
    @MainActor
    static func current(_ credits: RecipeCredits) -> GroceryCatalog {
        #if DEBUG
        if let demo = GroceryDemoCatalog.shared { return demo }
        #endif
        return credits
    }
}

extension RecipeCredits: GroceryCatalog {
    var catalogAvailable: Bool { groceryCatalogAvailable }
    var offeredChains: [String] { groceryChains }
    func price(_ entries: [GroceryPriceEntry]) async throws -> GroceryPriceReply { try await priceGroceryList(entries) }
    func search(chainCode: String, query: String?, ean: String?) async throws -> [GroceryProductCandidate] {
        try await searchGroceryCatalog(chainCode: chainCode, query: query, ean: ean)
    }
}

/// What went wrong asking for prices: no connection and the server's failure are screen errors
/// with Try again; Kassalapp's limit (busy) keeps what was priced.
enum GroceryFailure: Equatable {
    case offline, server, busy

    init(_ error: Error) {
        switch error as? RecipeServerError {
        case .offline?: self = .offline
        case .rateLimited?, .serversBusy?: self = .busy
        default: self = .server
        }
    }
}

/// The price of one priced entry: its matched product, and a recent price per chain (of one).
struct GroceryEntryPrices: Equatable {
    var product: GroceryPricedProduct?
    var prices: [String: GroceryChainPrice]
}

// MARK: Where to buy it

@MainActor
final class GroceryWhereModel: ObservableObject {
    /// Entries are priced 5 at a time, so the progress moves (`priceGroceryList` takes up to 10).
    static let batchSize = 5
    /// A shop's group shows this many rows, then "Show all N".
    static let groupRows = 5

    let catalog: GroceryCatalog
    private let preferences: GroceryPreferences

    /// The shopping list as it is now (removed entries leave the plan; quantities follow).
    @Published private(set) var entries: [ShoppingListEntry]
    /// By entry id. Absent: not asked yet (still to come, or left over by the limit).
    @Published private(set) var priced: [String: GroceryEntryPrices] = [:]
    @Published private(set) var isPricing = false
    /// Entries asked for in this run of pricing, and how many have come back.
    @Published private(set) var progressTotal = 0
    @Published private(set) var progressDone = 0
    @Published private(set) var failure: GroceryFailure?
    /// Left out of the comparison for this visit.
    @Published private(set) var leftOut: Set<String> = []
    @Published private(set) var maxShops: Int
    /// The chains ticked in Settings, in the person's order (nil: never chosen).
    @Published private(set) var ticked: [String]?
    /// The first use's "Which shops do you use?" (or the chain list again after every ticked
    /// chain dropped off the server's list).
    @Published var askingForChains: Bool
    /// What is ticked on that list, before "Find where to buy it".
    @Published var draftChains: [String]
    /// Set when pricing ends, for the one live-region announcement.
    @Published private(set) var finishedAt: Date?

    private var task: Task<Void, Never>?

    init(catalog: GroceryCatalog, entries: [ShoppingListEntry], ticked: [String]?, preferences: GroceryPreferences = GroceryPreferences()) {
        self.catalog = catalog
        self.preferences = preferences
        self.entries = entries
        self.ticked = ticked
        maxShops = preferences.maxShops
        let shown = GroceryChains.shown(ticked: ticked, offered: catalog.offeredChains)
        askingForChains = shown.isEmpty
        draftChains = shown
    }

    // MARK: What the screen shows

    var offeredChains: [String] { catalog.offeredChains }
    var shownChains: [String] { GroceryChains.shown(ticked: ticked, offered: offeredChains) }

    /// Entries in the comparison: on the list, not left out.
    var comparedEntries: [ShoppingListEntry] { entries.filter { !leftOut.contains($0.id) } }

    /// The plan, and "A second shop would save 4,20 kr." when it uses one shop though more were
    /// allowed and a second would save something under the 10 kr floor (Android
    /// `groceryWhereResult`). An entry's price at a chain is the price of one × its quantity;
    /// an entry with no matched product is not priced.
    var result: (plan: GroceryPlan, secondShopWouldSaveOre: Int?) {
        let chains = shownChains
        let items = comparedEntries.map { entry -> GroceryPlanItem in
            let quantity = Double(max(entry.quantity, 1))
            var prices: [String: Double] = [:]
            if let known = priced[entry.id], known.product != nil {
                for (chain, price) in known.prices where chains.contains(chain) { prices[chain] = price.priceNok * quantity }
            }
            return GroceryPlanItem(key: entry.id, name: entry.productName, prices: prices)
        }
        let request = GroceryPlanRequest(items: items, chains: chains, maxShops: maxShops)
        let plan = GroceryPlanner.plan(request)
        var wouldSave: Int?
        if plan.groups.count == 1 && maxShops >= 2 && chains.count >= 2 {
            var freer = request
            freer.minExtraShopSavingOre = 1
            let other = GroceryPlanner.plan(freer)
            let saving = plan.totalOre - other.totalOre
            if other.groups.count >= 2 && saving > 0 && saving < request.minExtraShopSavingOre { wouldSave = saving }
        }
        return (plan, wouldSave)
    }

    /// Entries the busy limit left unasked: their clause says "not priced yet".
    var hasUnasked: Bool { comparedEntries.contains { priced[$0.id] == nil } }

    func entry(_ id: String) -> ShoppingListEntry? { entries.first { $0.id == id } }

    func prices(of id: String) -> GroceryEntryPrices? { priced[id] }

    // MARK: Actions

    /// Prices every entry not priced yet, 5 at a time. Leaving the screen cancels it.
    func start() {
        guard !askingForChains, task == nil else { return }
        let missing = comparedEntries.filter { priced[$0.id] == nil }
        guard !missing.isEmpty else {
            finishedAt = Date()
            return
        }
        failure = nil
        isPricing = true
        progressTotal = missing.count
        progressDone = 0
        task = Task { [weak self] in
            await self?.price(missing)
        }
    }

    private func price(_ missing: [ShoppingListEntry]) async {
        defer {
            isPricing = false
            task = nil
            finishedAt = Date()
        }
        var index = 0
        while index < missing.count {
            if Task.isCancelled { return }
            let batch = Array(missing[index..<min(index + Self.batchSize, missing.count)])
            do {
                let reply = try await catalog.price(batch.map(wireEntry))
                if Task.isCancelled { return }
                take(reply, for: batch)
                progressDone += batch.count
            } catch {
                if Task.isCancelled { return }
                failure = GroceryFailure(error)
                return
            }
            index += Self.batchSize
        }
    }

    private func wireEntry(_ entry: ShoppingListEntry) -> GroceryPriceEntry {
        let chosen = preferences.choice(for: entry.productName)?.ean
        return GroceryPriceEntry(
            key: entry.id,
            name: GroceryPriceEntry.wireName(entry.productName),
            ean: GroceryPriceEntry.validEan(chosen) ?? GroceryPriceEntry.validEan(entry.barcode)
        )
    }

    private func take(_ reply: GroceryPriceReply, for batch: [ShoppingListEntry]) {
        let offered = Set(reply.chains ?? offeredChains)
        for entry in batch {
            let item = reply.items.first { $0.key == entry.id }
            var prices: [String: GroceryChainPrice] = [:]
            for price in item?.prices ?? [] where offered.contains(price.chain) && prices[price.chain] == nil {
                prices[price.chain] = price
            }
            priced[entry.id] = GroceryEntryPrices(product: item?.product, prices: prices)
        }
    }

    /// Try again: only what isn't priced yet.
    func retry() {
        task?.cancel()
        task = nil
        failure = nil
        start()
    }

    func stop() {
        task?.cancel()
        task = nil
        isPricing = false
    }

    func setMaxShops(_ value: Int) {
        guard GroceryPreferences.maxShopChoices.contains(value) else { return }
        maxShops = value
        preferences.maxShops = value
    }

    /// The person's chains, from "Your shops" or the first use's list: saved in Settings, then
    /// re-planned with the prices already here (the server priced every chain it offers).
    func setChains(_ chains: [String], save: ([String]) -> Void) {
        // Kept: a ticked chain the server doesn't list now, ticked again if it comes back.
        let hidden = (ticked ?? []).filter { !offeredChains.contains($0) }
        let stored = chains + hidden.filter { !chains.contains($0) }
        ticked = stored
        save(stored)
        draftChains = shownChains
    }

    /// "Find where to buy it" on the first use's list.
    func confirmChains(save: ([String]) -> Void) {
        guard !draftChains.isEmpty else { return }
        setChains(draftChains, save: save)
        askingForChains = false
        start()
    }

    /// The list changed under the screen: removed entries leave the plan, new ones aren't asked
    /// for until the next visit (or Try again).
    func listChanged(_ list: [ShoppingListEntry]) {
        let current = Dictionary(list.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let next = entries.compactMap { current[$0.id] }
        if next != entries { entries = next }
    }

    func leaveOut(_ id: String) { leftOut.insert(id) }
    func putBack(_ id: String) { leftOut.remove(id) }

    /// "Not this product": remembered for the name on this phone, then that entry is priced again
    /// with the chosen barcode.
    func choose(_ candidate: GroceryProductCandidate, for id: String) {
        guard let entry = entry(id), let ean = GroceryPriceEntry.validEan(candidate.ean) else { return }
        preferences.remember(
            GroceryPreferences.ProductChoice(ean: ean, name: candidate.name, brand: candidate.brand),
            for: entry.productName
        )
        priced.removeValue(forKey: id)
        retry()
    }

    /// Where "Not this product" searches: the person's online shop (Meny or Oda), which is what
    /// `searchGroceryCatalog` takes.
    func searchChain(onlineShop: GroceryProvider?) -> GroceryProvider {
        onlineShop ?? GroceryProviderRegistry.menyNo
    }
}

// MARK: Ordering online

/// The order sheet: one shop's part of the plan, or the whole list. Opened marks live while the
/// sheet is open; "Remove N ordered items" takes only the opened rows (`removableEntryIds`).
@MainActor
final class GroceryOrderModel: ObservableObject, Identifiable {
    enum Source: Equatable {
        /// A shop's part from Where to buy it: prices known, nothing asked.
        case plan
        /// The whole list for a tester: each row matched at the shop with `searchGroceryCatalog`.
        case list
        /// Everyone else: each row is a search on the shop's site, nothing asked.
        case searchLinks
    }

    let id = UUID()
    let source: Source
    @Published private(set) var session: GroceryOrderSession
    /// No connection while matching: every row left searches the shop's site.
    @Published private(set) var offline = false
    private let catalog: GroceryCatalog?
    private let preferences: GroceryPreferences
    private var task: Task<Void, Never>?

    var provider: GroceryProvider { session.provider }

    /// A shop's part: each row the matched product at its price there, opening the product's
    /// page, or a search for it on the shop's site when the server saw no page.
    init(part entries: [ShoppingListEntry], prices: [String: GroceryEntryPrices], chain: String, provider: GroceryProvider) {
        source = .plan
        catalog = nil
        preferences = GroceryPreferences()
        let lines = entries.map { entry -> GroceryOrderLine in
            let known = prices[entry.id]
            let price = known?.prices[chain]
            let productName = known?.product?.name ?? entry.productName
            let candidate = GroceryProductCandidate(
                id: entry.id, name: productName, brand: known?.product?.brand, ean: known?.product?.ean,
                imageUrl: known?.product?.imageUrl, priceNok: price?.priceNok, unitPriceLabel: price?.unitPriceLabel,
                // Open prefers the EAN's page (GroceryOrderLine.openUrl); without a page, a search
                // for the list's own name, not the catalog's.
                url: price?.url ?? provider.searchUrl(entry.productName)
            )
            return GroceryOrderLine(entry: entry, outcome: .matched([candidate]))
        }
        session = GroceryOrderSession(provider: provider, lines: lines, catalogEnabled: true)
    }

    /// The whole list: matched at the shop when the catalog may be asked, else search links.
    init(list entries: [ShoppingListEntry], provider: GroceryProvider, catalog: GroceryCatalog?, preferences: GroceryPreferences = GroceryPreferences()) {
        let enabled = catalog?.catalogAvailable == true
        source = enabled ? .list : .searchLinks
        self.catalog = enabled ? catalog : nil
        self.preferences = preferences
        session = GroceryOrderSession.create(entries: entries, provider: provider, catalogEnabled: enabled)
    }

    /// Matches the rows, 5 at a time, each as it comes. Closing the sheet cancels it.
    func start() {
        guard source == .list, task == nil, let catalog else { return }
        let lines = session.lines
        let provider = session.provider
        task = Task { [weak self] in
            var index = 0
            while index < lines.count {
                guard let self, !Task.isCancelled else { return }
                let batch = Array(lines[index..<min(index + GroceryWhereModel.batchSize, lines.count)])
                let results = await withTaskGroup(of: (String, Result<[GroceryProductCandidate], Error>).self) { group in
                    for line in batch {
                        let name = line.entry.productName
                        let chosen = self.preferences.choice(for: name)?.ean
                        let ean = GroceryPriceEntry.validEan(chosen) ?? GroceryPriceEntry.validEan(line.entry.barcode)
                        group.addTask { @MainActor in
                            do {
                                let found = try await catalog.search(
                                    chainCode: provider.kassalChainCode, query: GroceryPriceEntry.wireName(name), ean: ean
                                )
                                return (line.entry.id, .success(found))
                            } catch {
                                return (line.entry.id, .failure(error))
                            }
                        }
                    }
                    var out: [(String, Result<[GroceryProductCandidate], Error>)] = []
                    for await result in group { out.append(result) }
                    return out
                }
                if Task.isCancelled { return }
                var stop = false
                for (entryId, result) in results {
                    switch result {
                    case .success(let found):
                        let line = self.session.lines.first { $0.entry.id == entryId }
                        self.session = self.session.withOutcome(
                            entryId, found.isEmpty ? .searchFallback(provider.searchUrl(line?.entry.productName ?? "")) : .matched(found)
                        )
                        self.selectRemembered(entryId)
                    case .failure(let error):
                        switch GroceryFailure(error) {
                        case .offline:
                            self.offline = true
                            stop = true
                            self.session = self.session.withOutcome(entryId, .offline)
                        case .busy:
                            stop = true
                            self.session = self.session.withOutcome(entryId, .rateLimited)
                        case .server:
                            let line = self.session.lines.first { $0.entry.id == entryId }
                            self.session = self.session.withOutcome(entryId, .searchFallback(provider.searchUrl(line?.entry.productName ?? "")))
                        }
                    }
                }
                if stop {
                    // The rest search the shop's site, as rows the catalog couldn't match.
                    for line in self.session.lines where line.isLoading {
                        self.session = self.session.withOutcome(line.entry.id, self.offline ? .offline : .rateLimited)
                    }
                    return
                }
                index += GroceryWhereModel.batchSize
            }
            self?.task = nil
        }
    }

    func stop() {
        task?.cancel()
        task = nil
    }

    /// The candidate the person chose for this name before, when the match lists it.
    private func selectRemembered(_ entryId: String) {
        guard let line = session.lines.first(where: { $0.entry.id == entryId }),
              let chosen = preferences.choice(for: line.entry.productName),
              let index = line.candidates.firstIndex(where: { $0.ean == chosen.ean }) else { return }
        session = session.withCandidateSelected(entryId, index: index)
    }

    /// "Change the product" on a matched row: chosen for this order, and remembered for the name.
    func choose(_ candidate: GroceryProductCandidate, for entryId: String) {
        guard let line = session.lines.first(where: { $0.entry.id == entryId }) else { return }
        if let index = line.candidates.firstIndex(of: candidate) {
            session = session.withCandidateSelected(entryId, index: index)
        } else {
            session = session.withOutcome(entryId, .matched([candidate] + line.candidates))
        }
        if let ean = GroceryPriceEntry.validEan(candidate.ean) {
            preferences.remember(GroceryPreferences.ProductChoice(ean: ean, name: candidate.name, brand: candidate.brand), for: line.entry.productName)
        }
    }

    func toggle(_ entryId: String) { session = session.withToggled(entryId) }

    /// The row's link, and the row is marked opened.
    func open(_ entryId: String) -> URL? {
        guard let line = session.lines.first(where: { $0.entry.id == entryId }), !line.isLoading else { return nil }
        session = session.withMarkedOpened(entryId)
        return URL(string: line.openUrl(session.provider))
    }

    /// Rows the catalog matched nothing for (searched on the shop's site instead), in list order.
    var notFoundNames: [String] {
        guard source == .list, !offline else { return [] }
        return session.lines.compactMap { line in
            switch line.outcome {
            case .searchFallback?, .rateLimited?: return line.entry.productName
            default: return nil
            }
        }
    }
}

// MARK: Demo (Debug only)

#if DEBUG
/// `-demoRoute groceries` (and `-demoGroceryState …`): a catalog with fixed prices that sends
/// nothing. The products and prices are the design page's (Kassalapp's of 12 Dec 2026 for milk,
/// eggs, Norvegia and yoghurt; samples for the rest).
@MainActor
final class GroceryDemoCatalog: GroceryCatalog {
    static var shared: GroceryDemoCatalog?

    var catalogAvailable: Bool
    var offeredChains = ["MENY_NO", "SPAR_NO", "JOKER_NO", "BUNNPRIS", "ODA_NO"]
    /// `busy`, `offline` or `failed`: what the second batch answers.
    var failAfterFirstBatch: GroceryFailure?
    /// Seconds each batch takes (`loading` keeps it going).
    var delay: Double = 0.4
    /// `nothing`: no product is found anywhere.
    var findsNothing = false
    private var batches = 0

    init(tester: Bool) {
        catalogAvailable = tester
    }

    private struct Product {
        let words: [String]
        let name: String
        let brand: String?
        let ean: String
        let prices: [String: Double]
    }

    private static let products: [Product] = [
        Product(words: ["helmelk", "melk", "milk"], name: "Helmelk 1 l", brand: "Tine", ean: "7038010000058",
                prices: ["MENY_NO": 27.3, "SPAR_NO": 27.9, "JOKER_NO": 27.9, "BUNNPRIS": 28.9, "ODA_NO": 24.5]),
        Product(words: ["egg", "eggs"], name: "Frokostegg frittgående L 12 stk", brand: "Prior", ean: "7039610000318",
                prices: ["MENY_NO": 71.7, "SPAR_NO": 74.9, "JOKER_NO": 74.9, "ODA_NO": 65.5]),
        Product(words: ["norvegia", "cheese", "ost"], name: "Norvegia 26 % skivet 150 g", brand: "Tine", ean: "7038010009204",
                prices: ["MENY_NO": 39.9, "SPAR_NO": 39.9, "JOKER_NO": 39.9, "BUNNPRIS": 42.9, "ODA_NO": 35.5]),
        Product(words: ["yoghurt", "skogsbær"], name: "Yoghurt Skogsbær 4×150 g", brand: "Tine", ean: "7038010009457",
                prices: ["MENY_NO": 29.5, "SPAR_NO": 28.9, "JOKER_NO": 19.9, "BUNNPRIS": 29.9, "ODA_NO": 26.5]),
        Product(words: ["kaffe", "coffee"], name: "Frokostkaffe filtermalt 250 g", brand: "Friele", ean: "7310050001234",
                prices: ["MENY_NO": 64.9, "SPAR_NO": 69.9, "JOKER_NO": 69.9, "ODA_NO": 59.9]),
        Product(words: ["grovbrød", "brød", "bread"], name: "Kneippbrød 750 g", brand: "Bakers", ean: "7041614000012",
                prices: ["MENY_NO": 39.9, "SPAR_NO": 44.9, "JOKER_NO": 44.9, "ODA_NO": 37.9]),
    ]

    private static func product(for name: String, ean: String?) -> Product? {
        if let ean, let byEan = products.first(where: { $0.ean == ean }) { return byEan }
        let lower = name.lowercased()
        return products.first { $0.words.contains { lower.contains($0) } }
    }

    func price(_ entries: [GroceryPriceEntry]) async throws -> GroceryPriceReply {
        try? await Task.sleep(for: .seconds(delay))
        batches += 1
        if batches > 1, let failure = failAfterFirstBatch {
            switch failure {
            case .busy: throw RecipeServerError.rateLimited
            case .offline: throw RecipeServerError.offline
            case .server: throw RecipeServerError.catalogUnavailable
            }
        }
        return GroceryPriceReply(chains: offeredChains, items: entries.map { entry in
            guard !findsNothing, let product = Self.product(for: entry.name, ean: entry.ean) else {
                return GroceryPricedItem(key: entry.key, product: nil, prices: [])
            }
            return GroceryPricedItem(
                key: entry.key,
                product: GroceryPricedProduct(name: product.name, brand: product.brand, ean: product.ean),
                prices: offeredChains.compactMap { chain in
                    product.prices[chain].map { GroceryChainPrice(chain: chain, priceNok: $0, url: chain == "MENY_NO" ? "https://meny.no/varer/p-\(product.ean)" : nil) }
                }
            )
        })
    }

    func search(chainCode: String, query: String?, ean: String?) async throws -> [GroceryProductCandidate] {
        try? await Task.sleep(for: .seconds(delay))
        let name = query ?? ""
        guard let product = Self.product(for: name, ean: ean) else { return [] }
        let base = GroceryProductCandidate(
            id: product.ean, name: product.name, brand: product.brand, ean: product.ean,
            priceNok: product.prices[chainCode], url: "https://meny.no/varer/p-\(product.ean)"
        )
        if product.ean == "7038010009457" {
            return [
                base,
                GroceryProductCandidate(id: "y2", name: "Yoghurt Skogsbær 1 kg", brand: "Tine", ean: "7038010009464", priceNok: 44.9, url: "https://meny.no/varer/p-7038010009464"),
                GroceryProductCandidate(id: "y3", name: "Gresk yoghurt skogsbær 500 g", brand: "Q", ean: "7038010009471", priceNok: 32.9, url: "https://meny.no/varer/p-7038010009471"),
                GroceryProductCandidate(id: "y4", name: "Skogsbær yoghurt laktosefri 4×125 g", brand: "Q", ean: "7038010009488", priceNok: 27.5, url: "https://meny.no/varer/p-7038010009488"),
            ]
        }
        return [base]
    }
}
#endif
