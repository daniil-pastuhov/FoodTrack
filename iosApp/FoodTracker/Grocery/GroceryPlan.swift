import Foundation

// "Where to buy it" (owner's decisions 2026-12-12, docs/design/grocery-plan.md "A" and "C"): how to
// split the shopping list between at most `maxShops` of the person's chains. A hand port of
// shared/.../grocery/GroceryPlan.kt (the rule is described there); both run against
// shared/src/androidHostTest/fixtures/grocery_plan.json (iosApp/GroceryCheck/check.sh).
// Money is whole øre (Int): each price is rounded half-even to øre once, on the way in.

struct GroceryPlanItem: Equatable {
    let key: String
    /// As written on the shopping list.
    let name: String
    /// Chain code → price in NOK. Chains outside the person's list are ignored.
    let prices: [String: Double]
}

struct GroceryPlanRequest: Equatable {
    let items: [GroceryPlanItem]
    /// The person's chains, in their order, already filtered to the chains with recent prices.
    let chains: [String]
    /// 1, 2 or 3; below 1 reads as 1.
    let maxShops: Int
    var minExtraShopSavingOre: Int = GroceryPlanner.minExtraShopSavingOre
}

struct GroceryPlanLine: Equatable {
    let key: String
    let name: String
    let priceOre: Int
}

struct GroceryHeadline: Equatable {
    let names: [String]
    let moreCount: Int
}

struct GroceryPlanGroup: Equatable {
    let chain: String
    let items: [GroceryPlanLine]
    let totalOre: Int
    var headline: GroceryHeadline { GroceryPlanner.headline(items.map(\.name)) }
}

struct GroceryNotPriced: Equatable {
    let key: String
    let name: String
}

struct GrocerySaved: Equatable {
    let ore: Int
    let comparedWith: String
}

struct GroceryPlan: Equatable {
    /// By number of items (most first), then the person's chain order.
    let groups: [GroceryPlanGroup]
    /// In list order.
    let notPriced: [GroceryNotPriced]
    let totalOre: Int
    let saved: GrocerySaved?
    var notPricedHeadline: GroceryHeadline { GroceryPlanner.headline(notPriced.map(\.name)) }
}

enum GroceryPlanner {
    static let minExtraShopSavingOre = 1_000
    static let headlineNames = 3

    /// NOK to whole øre, half-even; nil for a price that isn't a finite amount of zero or more.
    static func ore(_ nok: Double) -> Int? {
        guard nok.isFinite, nok >= 0 else { return nil }
        return Int((nok * 100).rounded(.toNearestOrEven))
    }

    static func headline(_ names: [String]) -> GroceryHeadline {
        GroceryHeadline(names: Array(names.prefix(headlineNames)), moreCount: max(0, names.count - headlineNames))
    }

    private struct Candidate {
        let chains: [Int]
        /// Per chain of the set (same order), the indices of the priced items it gets.
        let assigned: [[Int]]
        let covered: Int
        let total: Int
        var sizesDesc: [Int] { assigned.map(\.count).sorted(by: >) }
    }

    static func plan(_ request: GroceryPlanRequest) -> GroceryPlan {
        var chains: [String] = []
        for c in request.chains where !chains.contains(c) { chains.append(c) }
        let maxShops = min(max(request.maxShops, 1), chains.count)
        let prices: [[Int?]] = request.items.map { item in
            chains.map { chain in item.prices[chain].flatMap(ore) }
        }
        let pricedIdx = request.items.indices.filter { i in prices[i].contains { $0 != nil } }

        var bestBySize: [Int: Candidate] = [:]
        var maxCovered = 0
        if maxShops >= 1 {
            for k in 1...maxShops {
                for set in combinations(chains.count, k) {
                    let c = evaluate(set, pricedIdx, prices)
                    if c.covered > maxCovered {
                        maxCovered = c.covered
                        bestBySize.removeAll()
                    }
                    if c.covered < maxCovered { continue }
                    if let best = bestBySize[k], !better(c, best) { continue }
                    bestBySize[k] = c
                }
            }
        }

        var chosen: Candidate?
        var cheapestSmaller = Int.max
        if maxCovered > 0 {
            for k in 1...maxShops {
                guard let best = bestBySize[k] else { continue }
                if chosen == nil {
                    chosen = best
                } else {
                    let saving = cheapestSmaller - best.total
                    if saving > 0 && saving >= request.minExtraShopSavingOre { chosen = best }
                }
                cheapestSmaller = min(cheapestSmaller, best.total)
            }
        }

        let coveredItems = Set(chosen?.assigned.flatMap { $0 } ?? [])
        var groups: [GroceryPlanGroup] = []
        if let c = chosen {
            let positions = c.chains.indices
                .filter { !c.assigned[$0].isEmpty }
                .sorted { a, b in
                    c.assigned[a].count != c.assigned[b].count
                        ? c.assigned[a].count > c.assigned[b].count
                        : c.chains[a] < c.chains[b]
                }
            groups = positions.map { pos in
                let chain = c.chains[pos]
                let lines = c.assigned[pos].sorted().map { i in
                    GroceryPlanLine(key: request.items[i].key, name: request.items[i].name, priceOre: prices[i][chain]!)
                }
                return GroceryPlanGroup(chain: chains[chain], items: lines, totalOre: lines.reduce(0) { $0 + $1.priceOre })
            }
        }
        let notPriced = request.items.indices
            .filter { !coveredItems.contains($0) }
            .map { GroceryNotPriced(key: request.items[$0].key, name: request.items[$0].name) }
        let total = groups.reduce(0) { $0 + $1.totalOre }

        var saved: GrocerySaved?
        if groups.count >= 2 {
            var baseline: (chain: Int, sum: Int)?
            for chain in chains.indices {
                let each = coveredItems.map { prices[$0][chain] }
                if each.contains(where: { $0 == nil }) { continue }
                let sum = each.reduce(0) { $0 + $1! }
                if baseline == nil || sum < baseline!.sum { baseline = (chain, sum) }
            }
            if let b = baseline, b.sum - total > 0 {
                saved = GrocerySaved(ore: b.sum - total, comparedWith: chains[b.chain])
            }
        }
        return GroceryPlan(groups: groups, notPriced: notPriced, totalOre: total, saved: saved)
    }

    private static func evaluate(_ set: [Int], _ pricedIdx: [Int], _ prices: [[Int?]]) -> Candidate {
        var counts = Array(repeating: 0, count: set.count)
        var assignment: [Int: Int] = [:] // item → position in set
        var ties: [(item: Int, tied: [Int])] = []
        var total = 0
        for i in pricedIdx {
            var minPrice: Int?
            for chain in set {
                guard let p = prices[i][chain] else { continue }
                if minPrice == nil || p < minPrice! { minPrice = p }
            }
            guard let m = minPrice else { continue }
            total += m
            let cheapest = set.indices.filter { prices[i][set[$0]] == m }
            if cheapest.count == 1 {
                assignment[i] = cheapest[0]
                counts[cheapest[0]] += 1
            } else {
                ties.append((i, cheapest))
            }
        }
        for (i, tied) in ties {
            // tied is in set order, the person's chain order: the first wins on equal counts.
            var pos = tied[0]
            for t in tied.dropFirst() where counts[t] > counts[pos] { pos = t }
            assignment[i] = pos
            counts[pos] += 1
        }
        let assigned = set.indices.map { pos in assignment.filter { $0.value == pos }.keys.sorted() }
        return Candidate(chains: set, assigned: assigned, covered: assignment.count, total: total)
    }

    /// Whether `a` beats `b` (same size, same number covered).
    private static func better(_ a: Candidate, _ b: Candidate) -> Bool {
        if a.total != b.total { return a.total < b.total }
        let sizes = compare(a.sizesDesc, b.sizesDesc)
        if sizes != 0 { return sizes > 0 }
        return compare(a.chains, b.chains) < 0
    }

    private static func compare(_ a: [Int], _ b: [Int]) -> Int {
        for (x, y) in zip(a, b) where x != y { return x < y ? -1 : 1 }
        return a.count == b.count ? 0 : (a.count < b.count ? -1 : 1)
    }

    /// Every k-subset of 0..<n, as ascending index lists, in lexicographic order.
    private static func combinations(_ n: Int, _ k: Int) -> [[Int]] {
        guard k >= 1, k <= n else { return [] }
        var out: [[Int]] = []
        var acc: [Int] = []
        func go(_ start: Int) {
            if acc.count == k { out.append(acc); return }
            for i in start..<n {
                acc.append(i)
                go(i + 1)
                acc.removeLast()
            }
        }
        go(0)
        return out
    }
}
