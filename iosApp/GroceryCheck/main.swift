import Foundation

// Runs shared/src/androidHostTest/fixtures/grocery_providers.json and grocery_plan.json against the
// iOS port, the same sections as Android's GroceryProvidersFixtureTest and GroceryPlanFixtureTest.
// See check.sh.

var failures = 0
var checks = 0

func expect<T: Equatable>(_ actual: T, _ expected: T, _ label: String) {
    checks += 1
    if actual != expected {
        failures += 1
        print("FAIL \(label): expected \(expected), got \(actual)")
    }
}

func expectNok(_ actual: Double?, _ expected: Double?, _ label: String) {
    checks += 1
    switch (actual, expected) {
    case (nil, nil): return
    case let (a?, e?) where abs(a - e) < 1e-9: return
    default:
        failures += 1
        print("FAIL \(label): expected \(String(describing: expected)), got \(String(describing: actual))")
    }
}

typealias Obj = [String: Any]

guard let path = ProcessInfo.processInfo.environment["GROCERY_FIXTURE"],
      let data = FileManager.default.contents(atPath: path),
      let root = try? JSONSerialization.jsonObject(with: data) as? Obj else {
    print("grocery_providers.json not found or unreadable (GROCERY_FIXTURE)")
    exit(2)
}

func cases(_ key: String) -> [Obj] {
    let list = root[key] as? [Obj] ?? []
    if list.isEmpty { failures += 1; print("FAIL section \(key) is empty or missing") }
    return list
}
func str(_ o: Obj, _ key: String) -> String? { o[key] as? String }
func num(_ o: Obj, _ key: String) -> Double? { (o[key] as? NSNumber)?.doubleValue }
func has(_ o: Obj, _ key: String) -> Bool { o.keys.contains(key) }

func candidate(_ o: Obj) -> GroceryProductCandidate {
    GroceryProductCandidate(
        id: str(o, "id")!, name: str(o, "name")!, brand: str(o, "brand"), ean: str(o, "ean"),
        imageUrl: str(o, "imageUrl"), priceNok: num(o, "priceNok"), unitPriceLabel: str(o, "unitPriceLabel"),
        url: str(o, "url")!
    )
}

// providers
let providerRows = cases("providers")
expect(GroceryProviderRegistry.providers.map(\.id), providerRows.map { str($0, "id")! }, "providers ids")
for (row, p) in zip(providerRows, GroceryProviderRegistry.providers) {
    expect(p.countryCode, str(row, "countryCode")!, "\(p.id) countryCode")
    expect(p.displayName, str(row, "displayName")!, "\(p.id) displayName")
    expect(p.kassalChainCode, str(row, "kassalChainCode")!, "\(p.id) kassalChainCode")
    expect(p.baseUrl, str(row, "baseUrl")!, "\(p.id) baseUrl")
    expect(p.searchUrlTemplate, str(row, "searchUrlTemplate")!, "\(p.id) searchUrlTemplate")
    expect(p.productUrlTemplate, str(row, "productUrlTemplate"), "\(p.id) productUrlTemplate")
}

for c in cases("productUrls") {
    guard let p = GroceryProviderRegistry.provider(id: str(c, "providerId")) else {
        failures += 1; print("FAIL no provider for \(c)"); continue
    }
    expect(p.productUrl(str(c, "ean")), str(c, "expected"), "productUrl \(c)")
}

for c in cases("countryResolution") {
    let country = GroceryProviderRegistry.resolveCountry(saved: str(c, "saved"), deviceRegion: str(c, "device"))
    expect(country?.code, str(c, "expectedCountry"), "countryResolution \(c)")
    expect(country?.defaultProviderId, str(c, "expectedDefaultProvider"), "countryResolution default \(c)")
}

for c in cases("providerResolution") {
    let p = GroceryProviderRegistry.resolveProvider(saved: str(c, "saved"), country: str(c, "country"))
    expect(p?.id, str(c, "expected"), "providerResolution \(c)")
}

for c in cases("providersForCountry") {
    expect(GroceryProviderRegistry.providers(forCountry: str(c, "country")).map(\.id), c["expected"] as! [String], "providersForCountry \(c)")
}

for c in cases("searchUrls") {
    guard let p = GroceryProviderRegistry.provider(id: str(c, "providerId")) else {
        failures += 1; print("FAIL no provider for \(c)"); continue
    }
    expect(p.searchUrl(str(c, "query")!), str(c, "expected")!, "searchUrl \(str(c, "query")!.unicodeScalars.map { String($0.value, radix: 16) })")
}

for c in cases("ranking") {
    let ranked = GroceryOrder.rank(str(c, "entryName")!, (c["candidates"] as! [Obj]).map(candidate))
    expect(ranked.map(\.id), c["expectedOrder"] as! [String], "ranking \(str(c, "entryName")!)")
}

for c in cases("formatNok") {
    expect(GroceryOrder.formatNok(num(c, "amount")!, decimalComma: c["decimalComma"] as! Bool), str(c, "expected")!, "formatNok \(c)")
}
// Not in the table (JSON has no NaN or infinity): Kotlin's GroceryOrderTest.
expect(GroceryOrder.formatNok(.nan), "0,00 kr", "formatNok NaN")
expect(GroceryOrder.formatNok(.infinity), "0,00 kr", "formatNok +inf")
expect(GroceryOrder.formatNok(-.infinity), "0,00 kr", "formatNok -inf")

func check(_ session: GroceryOrderSession, _ want: Obj, _ label: String) {
    if let v = want["isMatching"] as? Bool { expect(session.isMatching, v, "\(label) isMatching") }
    if let v = want["includedCount"] as? Int { expect(session.includedCount, v, "\(label) includedCount") }
    if let v = want["openedCount"] as? Int { expect(session.openedCount, v, "\(label) openedCount") }
    if has(want, "estimatedTotalNok") { expectNok(session.estimatedTotalNok, num(want, "estimatedTotalNok"), "\(label) total") }
    if has(want, "estimatedTotalText") {
        expect(session.estimatedTotalNok.map { GroceryOrder.formatNok($0) }, str(want, "estimatedTotalText"), "\(label) total text")
    }
    if let v = want["removable"] as? [String] { expect(session.removableEntryIds, Set(v), "\(label) removable") }
    if has(want, "nextUnopened") { expect(session.nextUnopenedLine?.entry.id, str(want, "nextUnopened"), "\(label) nextUnopened") }
    guard let lines = want["lines"] as? [Obj] else { return }
    if lines.isEmpty { expect(session.lines.count, 0, "\(label) lines") }
    for w in lines {
        let id = str(w, "id")!
        guard let line = session.lines.first(where: { $0.entry.id == id }) else {
            failures += 1; print("FAIL \(label): no line \(id)"); continue
        }
        let l = "\(label) line \(id)"
        if let v = w["included"] as? Bool { expect(line.included, v, "\(l) included") }
        if let v = w["loading"] as? Bool { expect(line.isLoading, v, "\(l) loading") }
        if let v = w["opened"] as? Bool { expect(line.openedInStore, v, "\(l) opened") }
        if has(w, "selected") { expect(line.selectedCandidate?.id, str(w, "selected"), "\(l) selected") }
        if let v = w["candidateIds"] as? [String] { expect(line.candidates.map(\.id), v, "\(l) candidates") }
        if let v = w["searchQuery"] as? String { expect(line.searchQuery, v, "\(l) searchQuery") }
        if has(w, "lineEstimatedNok") { expectNok(line.lineEstimatedNok, num(w, "lineEstimatedNok"), "\(l) estimate") }
        if let v = w["openUrl"] as? String { expect(line.openUrl(session.provider), v, "\(l) openUrl") }
    }
}

for c in cases("session") {
    let name = str(c, "name")!
    let provider = GroceryProviderRegistry.provider(id: str(c, "providerId"))!
    let entries = (c["entries"] as! [Obj]).map {
        ShoppingListEntry(id: str($0, "id")!, productName: str($0, "name")!, quantity: $0["quantity"] as! Int)
    }
    var session: GroceryOrderSession?
    for (index, step) in (c["steps"] as! [Obj]).enumerated() {
        let op = str(step, "op")!
        let label = "\(name), step \(index) (\(op))"
        if op == "create" {
            session = GroceryOrderSession.create(entries: entries, provider: provider, catalogEnabled: c["catalogEnabled"] as! Bool)
        } else {
            guard let current = session else { failures += 1; print("FAIL \(label): no session"); break }
            let id = str(step, "entryId")!
            switch op {
            case "toggle": session = current.withToggled(id)
            case "open": session = current.withMarkedOpened(id)
            case "select": session = current.withCandidateSelected(id, index: step["index"] as! Int)
            case "search": session = current.withSearching(id, query: str(step, "query")!)
            case "matched": session = current.withOutcome(id, .matched((step["candidates"] as! [Obj]).map(candidate)))
            case "fallback": session = current.withOutcome(id, .searchFallback(str(step, "searchUrl")!))
            case "offline": session = current.withOutcome(id, .offline)
            case "rateLimited": session = current.withOutcome(id, .rateLimited)
            default: failures += 1; print("FAIL \(label): unknown op")
            }
        }
        check(session!, step["expect"] as? Obj ?? [:], label)
    }
}

// grocery_plan.json: "Where to buy it" (Grocery/GroceryPlan.swift), Android's GroceryPlanFixtureTest.
if let planPath = ProcessInfo.processInfo.environment["GROCERY_PLAN_FIXTURE"],
   let planData = FileManager.default.contents(atPath: planPath),
   let planRoot = try? JSONSerialization.jsonObject(with: planData) as? Obj {
    func headline(_ o: Obj) -> GroceryHeadline {
        GroceryHeadline(names: o["names"] as! [String], moreCount: o["moreCount"] as! Int)
    }
    for row in planRoot["ore"] as? [Obj] ?? [] {
        expect(GroceryPlanner.ore(num(row, "nok")!), (row["ore"] as? NSNumber)?.intValue, "ore \(row)")
    }
    expect(GroceryPlanner.ore(.nan), nil, "ore NaN")
    expect(GroceryPlanner.ore(.infinity), nil, "ore +inf")
    let planCases = planRoot["cases"] as? [Obj] ?? []
    expect(planCases.count >= 12, true, "plan cases")
    for c in planCases {
        let name = str(c, "name")!
        let items = (c["items"] as! [Obj]).map { o in
            GroceryPlanItem(key: str(o, "key")!, name: str(o, "name")!,
                            prices: (o["prices"] as! [String: NSNumber]).mapValues(\.doubleValue))
        }
        let names = Dictionary(uniqueKeysWithValues: items.map { ($0.key, $0.name) })
        let request = GroceryPlanRequest(
            items: items, chains: c["chains"] as! [String], maxShops: c["maxShops"] as! Int,
            minExtraShopSavingOre: num(c, "minExtraShopSavingNok").map { GroceryPlanner.ore($0)! } ?? GroceryPlanner.minExtraShopSavingOre
        )
        let plan = GroceryPlanner.plan(request)
        let want = c["expect"] as! Obj
        let groups = want["groups"] as! [Obj]
        expect(plan.groups.map(\.chain), groups.map { str($0, "chain")! }, "\(name) chains")
        for (w, g) in zip(groups, plan.groups) {
            let l = "\(name) group \(g.chain)"
            let lines = (w["items"] as! [Obj]).map {
                GroceryPlanLine(key: str($0, "key")!, name: names[str($0, "key")!]!, priceOre: $0["priceOre"] as! Int)
            }
            expect(g.items, lines, "\(l) items")
            expect(g.totalOre, w["totalOre"] as! Int, "\(l) total")
            expect(g.headline, headline(w["headline"] as! Obj), "\(l) headline")
        }
        expect(plan.notPriced.map(\.key), want["notPriced"] as! [String], "\(name) notPriced")
        expect(plan.notPriced.map(\.name), plan.notPriced.map { names[$0.key]! }, "\(name) notPriced names")
        expect(plan.notPricedHeadline, headline(want["notPricedHeadline"] as! Obj), "\(name) notPriced headline")
        expect(plan.totalOre, want["totalOre"] as! Int, "\(name) total")
        let saved = (want["saved"] as? Obj).map { GrocerySaved(ore: $0["ore"] as! Int, comparedWith: str($0, "comparedWith")!) }
        expect(plan.saved, saved, "\(name) saved")
    }
} else {
    failures += 1
    print("FAIL grocery_plan.json not found or unreadable (GROCERY_PLAN_FIXTURE)")
}

if failures > 0 {
    print("\(failures) of \(checks) checks failed")
    exit(1)
}
print("grocery: all \(checks) checks passed")
