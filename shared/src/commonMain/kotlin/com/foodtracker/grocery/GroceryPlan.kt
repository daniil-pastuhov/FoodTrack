package com.foodtracker.grocery

import kotlin.math.round

/**
 * "Where to buy it" (owner's decisions 2026-12-12, docs/design/grocery-plan.md "A" and "C"): how to
 * split the shopping list between at most [GroceryPlanRequest.maxShops] of the person's chains.
 * A pure rule; the iOS port is Grocery/GroceryPlan.swift, both run against
 * shared/src/androidHostTest/fixtures/grocery_plan.json. No wording here: the UI words the result.
 *
 * Money is whole øre ([Long]): each price is rounded half-even to øre once, on the way in.
 *
 * The rule:
 * - Only the person's chains count (codes, first occurrence kept). An item with no price at any of
 *   them is not priced.
 * - Every set of 1..maxShops chains is tried. The most items covered wins first (an item is
 *   covered when one chain of the set prices it); the items the best sets can't cover are not
 *   priced either. Each covered item goes to its cheapest chain in the set; a tie goes to the
 *   tied chain holding more items (counting the items it is the only cheapest for, then ties in
 *   list order), then to the earlier chain in the person's list.
 * - Among sets of one size covering that many items: the lowest total, then the set whose shops
 *   hold more items (the groups' sizes, largest first, compared in turn), then the person's chain
 *   order (the chains' positions, earliest first, compared in turn).
 * - The fewest shops that cover that many items is the start; a set of k shops replaces it only
 *   when it costs at least [GroceryPlanRequest.minExtraShopSavingOre] (and more than 0) less than
 *   the cheapest set of every smaller size.
 * - Saved: against the cheapest single chain (then the earlier one) that prices every item of the
 *   plan; only when the plan uses 2 shops or more and the saving is above zero.
 */
data class GroceryPlanItem(
    val key: String,
    /** As written on the shopping list. */
    val name: String,
    /** Chain code → price in NOK. Chains outside the person's list are ignored. */
    val prices: Map<String, Double>
)

data class GroceryPlanRequest(
    val items: List<GroceryPlanItem>,
    /** The person's chains, in their order, already filtered to the chains with recent prices. */
    val chains: List<String>,
    /** 1, 2 or 3; below 1 reads as 1. */
    val maxShops: Int,
    val minExtraShopSavingOre: Long = GROCERY_MIN_EXTRA_SHOP_SAVING_ORE
)

data class GroceryPlanLine(val key: String, val name: String, val priceOre: Long)

data class GroceryPlanGroup(
    val chain: String,
    val items: List<GroceryPlanLine>,
    val totalOre: Long
) {
    val headline: GroceryHeadline get() = groceryHeadline(items.map { it.name })
}

data class GroceryNotPriced(val key: String, val name: String)

data class GrocerySaved(val ore: Long, val comparedWith: String)

/** The first up to [GROCERY_HEADLINE_NAMES] names in list order, and how many more there are. */
data class GroceryHeadline(val names: List<String>, val moreCount: Int)

data class GroceryPlan(
    /** By number of items (most first), then the person's chain order. */
    val groups: List<GroceryPlanGroup>,
    /** In list order. */
    val notPriced: List<GroceryNotPriced>,
    val totalOre: Long,
    val saved: GrocerySaved?
) {
    val notPricedHeadline: GroceryHeadline get() = groceryHeadline(notPriced.map { it.name })
}

const val GROCERY_MIN_EXTRA_SHOP_SAVING_ORE = 1_000L
const val GROCERY_HEADLINE_NAMES = 3

/** NOK to whole øre, half-even; null for a price that isn't a finite amount of zero or more. */
fun groceryOre(nok: Double): Long? {
    if (!nok.isFinite() || nok < 0) return null
    return round(nok * 100).toLong()
}

fun groceryHeadline(names: List<String>): GroceryHeadline =
    GroceryHeadline(names.take(GROCERY_HEADLINE_NAMES), (names.size - GROCERY_HEADLINE_NAMES).coerceAtLeast(0))

private class Candidate(
    val chains: List<Int>,
    /** Per chain of the set (same order), the indices of the priced items it gets. */
    val assigned: List<List<Int>>,
    val covered: Int,
    val total: Long
) {
    val sizesDesc: List<Int> = assigned.map { it.size }.sortedDescending()
}

fun planGroceries(request: GroceryPlanRequest): GroceryPlan {
    val chains = request.chains.distinct()
    val maxShops = request.maxShops.coerceAtLeast(1).coerceAtMost(chains.size)
    // prices[item][chain] in øre, null where that chain has none.
    val prices: List<List<Long?>> = request.items.map { item ->
        chains.map { chain -> item.prices[chain]?.let(::groceryOre) }
    }
    val pricedIdx = request.items.indices.filter { i -> prices[i].any { it != null } }

    val bestBySize = HashMap<Int, Candidate>()
    var maxCovered = 0
    for (k in 1..maxShops) {
        for (set in combinations(chains.size, k)) {
            val c = evaluate(set, pricedIdx, prices)
            if (c.covered > maxCovered) {
                maxCovered = c.covered
                bestBySize.clear()
            }
            if (c.covered < maxCovered) continue
            val best = bestBySize[k]
            if (best == null || better(c, best)) bestBySize[k] = c
        }
    }

    var chosen: Candidate? = null
    var cheapestSmaller = Long.MAX_VALUE
    if (maxCovered > 0) {
        for (k in 1..maxShops) {
            val best = bestBySize[k] ?: continue
            if (chosen == null) {
                chosen = best
            } else {
                val saving = cheapestSmaller - best.total
                if (saving > 0 && saving >= request.minExtraShopSavingOre) chosen = best
            }
            cheapestSmaller = minOf(cheapestSmaller, best.total)
        }
    }

    val coveredItems = chosen?.assigned?.flatten()?.toSet().orEmpty()
    val groups = chosen?.let { c ->
        c.chains.indices
            .filter { c.assigned[it].isNotEmpty() }
            .sortedWith(compareByDescending<Int> { c.assigned[it].size }.thenBy { c.chains[it] })
            .map { pos ->
                val chain = c.chains[pos]
                val lines = c.assigned[pos].sorted().map { i ->
                    val item = request.items[i]
                    GroceryPlanLine(item.key, item.name, prices[i][chain]!!)
                }
                GroceryPlanGroup(chains[chain], lines, lines.sumOf { it.priceOre })
            }
    }.orEmpty()
    val notPriced = request.items.indices
        .filter { it !in coveredItems }
        .map { GroceryNotPriced(request.items[it].key, request.items[it].name) }
    val total = groups.sumOf { it.totalOre }

    var saved: GrocerySaved? = null
    if (groups.size >= 2) {
        var baseline: Pair<Int, Long>? = null
        for (chain in chains.indices) {
            val each = coveredItems.map { prices[it][chain] }
            if (each.any { it == null }) continue
            val sum = each.sumOf { it!! }
            if (baseline == null || sum < baseline.second) baseline = chain to sum
        }
        if (baseline != null && baseline.second - total > 0) {
            saved = GrocerySaved(baseline.second - total, chains[baseline.first])
        }
    }
    return GroceryPlan(groups, notPriced, total, saved)
}

private fun evaluate(set: List<Int>, pricedIdx: List<Int>, prices: List<List<Long?>>): Candidate {
    val counts = IntArray(set.size)
    val assignment = HashMap<Int, Int>() // item → position in set
    val ties = ArrayList<Pair<Int, List<Int>>>()
    var total = 0L
    for (i in pricedIdx) {
        var min: Long? = null
        for (chain in set) {
            val p = prices[i][chain] ?: continue
            if (min == null || p < min) min = p
        }
        if (min == null) continue
        total += min
        val cheapest = set.indices.filter { prices[i][set[it]] == min }
        if (cheapest.size == 1) {
            assignment[i] = cheapest[0]
            counts[cheapest[0]]++
        } else {
            ties += i to cheapest
        }
    }
    for ((i, tied) in ties) {
        // tied is in set order, which is the person's chain order: maxBy keeps the first on equal counts.
        val pos = tied.maxBy { counts[it] }
        assignment[i] = pos
        counts[pos]++
    }
    val assigned = set.indices.map { pos -> assignment.filterValues { it == pos }.keys.sorted() }
    return Candidate(set, assigned, assignment.size, total)
}

/** Whether [a] beats [b] (same size, same number covered). */
private fun better(a: Candidate, b: Candidate): Boolean {
    if (a.total != b.total) return a.total < b.total
    val sizes = compareLists(a.sizesDesc, b.sizesDesc)
    if (sizes != 0) return sizes > 0
    return compareLists(a.chains, b.chains) < 0
}

private fun compareLists(a: List<Int>, b: List<Int>): Int {
    for (i in 0 until minOf(a.size, b.size)) {
        if (a[i] != b[i]) return a[i].compareTo(b[i])
    }
    return a.size.compareTo(b.size)
}

/** Every k-subset of 0 until n, as ascending index lists, in lexicographic order. */
private fun combinations(n: Int, k: Int): List<List<Int>> {
    val out = ArrayList<List<Int>>()
    fun go(start: Int, acc: MutableList<Int>) {
        if (acc.size == k) { out += acc.toList(); return }
        for (i in start until n) {
            acc += i
            go(i + 1, acc)
            acc.removeAt(acc.size - 1)
        }
    }
    if (k in 1..n) go(0, ArrayList())
    return out
}
