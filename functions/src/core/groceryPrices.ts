/**
 * "Where to buy it" (`priceGroceryList`, CONTRACT.md; README "Grocery catalog"): the prices of a
 * few shopping list entries at the chains in `config/runtime.grocery.chains`, for the owner's test
 * accounts only (the `isListedTester` gate of searchGroceryCatalog, checked before anything else).
 * The phone splits the list between chains itself; the server only supplies prices.
 *
 * Per entry: its `ean` as given when it is a valid GTIN (core/gtin.ts; one that isn't counts as no
 * `ean`), else the best match of one unfiltered name search among products
 * at a listed chain that have a valid GTIN (nameScore: exact > substring > word overlap; ties keep
 * Kassalapp's order). Then one prices-bulk call for every EAN of the batch not cached yet, at
 * `days: 30`, so only recent prices come back. Matches are cached per instance for a week (a name
 * that matched nothing for 6 hours), each EAN's prices for 6 hours. No Firestore write, nothing
 * logged about the entries.
 */
import { GROCERY } from "../constants";
import {
  fail,
  type GroceryChainPrice,
  type GroceryPriceEntry,
  type GroceryPriceResponse,
  type GroceryPricedItem,
  type GroceryPricedProduct,
} from "../contract";
import {
  CatalogRateLimitError,
  CatalogUnavailableError,
  type Caller,
  type Deps,
  type GroceryBulkProduct,
  type GroceryProductHit,
} from "../ports";
import { isValidGtin } from "./gtin";
import { isListedTester } from "./homeWorker";

const EAN_PATTERN = /^\d{8,14}$/;

/** Case-folded, every run of non-letters and non-digits one space (NameSimilarity.normalize). */
export function normalizeProductName(s: string): string {
  return s.trim().toLowerCase().replace(/[^\p{L}\p{N}]+/gu, " ").trim();
}

/**
 * A port of the apps' NameSimilarity.score (shared/.../match/NameSimilarity.kt): 1 for the same
 * name, 0.9 when one contains the other, else the Jaccard overlap of their words.
 */
export function nameScore(a: string, b: string): number {
  const na = normalizeProductName(a);
  const nb = normalizeProductName(b);
  if (!na || !nb) return 0;
  if (na === nb) return 1;
  if (na.includes(nb) || nb.includes(na)) return 0.9;
  const ta = new Set(na.split(" ").filter(Boolean));
  const tb = new Set(nb.split(" ").filter(Boolean));
  const union = new Set([...ta, ...tb]);
  if (union.size === 0) return 0;
  let both = 0;
  for (const t of ta) if (tb.has(t)) both++;
  return both / union.size;
}

/** The match a name search gives: the product and its pages at the chains the search saw it at. */
export interface NameMatch {
  product: GroceryPricedProduct;
  urls: Record<string, string>;
}

/**
 * The best hit for [name] among [hits] at one of [chains] with a valid GTIN (ties: the first), with
 * every listed chain's page for that EAN; null when there is none.
 */
export function bestMatch(name: string, hits: readonly GroceryProductHit[], chains: readonly string[]): NameMatch | null {
  let best: GroceryProductHit | null = null;
  let bestScore = -1;
  for (const h of hits) {
    if (!chains.includes(h.chain) || !isValidGtin(h.ean)) continue;
    const score = nameScore(name, h.name);
    if (score > bestScore) {
      best = h;
      bestScore = score;
    }
  }
  if (!best) return null;
  const urls: Record<string, string> = {};
  for (const h of hits) if (h.ean === best.ean && h.url && chains.includes(h.chain) && !urls[h.chain]) urls[h.chain] = h.url;
  return { product: { name: best.name, brand: best.brand, ean: best.ean, imageUrl: best.imageUrl }, urls };
}

/** A bounded map with a time to live per entry (oldest dropped first). */
export class TtlCache<T> {
  private readonly entries = new Map<string, { expiresAt: number; value: T }>();

  constructor(private readonly maxEntries: number = GROCERY.cacheMaxEntries) {}

  get(key: string, nowMs: number): { value: T } | undefined {
    const hit = this.entries.get(key);
    if (!hit) return undefined;
    if (nowMs >= hit.expiresAt) {
      this.entries.delete(key);
      return undefined;
    }
    return { value: hit.value };
  }

  set(key: string, value: T, ttlMs: number, nowMs: number): void {
    this.entries.delete(key);
    while (this.entries.size >= this.maxEntries) {
      const oldest = this.entries.keys().next().value;
      if (oldest === undefined) break;
      this.entries.delete(oldest);
    }
    this.entries.set(key, { expiresAt: nowMs + ttlMs, value });
  }
}

export interface GroceryPriceCaches {
  /** Key: the listed chains and the normalised name. */
  matches: TtlCache<NameMatch | null>;
  /** Key: the EAN; null when the bulk call had no recent price for it. */
  prices: TtlCache<GroceryBulkProduct | null>;
}

export const newGroceryPriceCaches = (): GroceryPriceCaches => ({ matches: new TtlCache(), prices: new TtlCache() });
const defaultCaches = newGroceryPriceCaches();

export function parsePriceRequest(data: unknown): GroceryPriceEntry[] {
  if (!data || typeof data !== "object" || Array.isArray(data)) fail("invalid-argument", "INVALID_REQUEST", "Request body must be an object");
  const entries = (data as Record<string, unknown>).entries;
  if (!Array.isArray(entries) || entries.length < 1 || entries.length > GROCERY.maxEntries) {
    fail("invalid-argument", "INVALID_REQUEST", `entries must be a list of 1 to ${GROCERY.maxEntries}`);
  }
  const keys = new Set<string>();
  return entries.map((raw) => {
    if (!raw || typeof raw !== "object" || Array.isArray(raw)) fail("invalid-argument", "INVALID_REQUEST", "Each entry must be an object");
    const e = raw as Record<string, unknown>;
    if (typeof e.key !== "string" || !e.key || e.key.length > GROCERY.maxKeyChars) {
      fail("invalid-argument", "INVALID_REQUEST", `key must be 1 to ${GROCERY.maxKeyChars} characters`);
    }
    if (keys.has(e.key)) fail("invalid-argument", "INVALID_REQUEST", "Each key once");
    keys.add(e.key);
    if (typeof e.name !== "string") fail("invalid-argument", "INVALID_REQUEST", "name must be a string");
    const name = e.name.trim().replace(/\s+/g, " ");
    if (name.length > GROCERY.maxNameChars) fail("invalid-argument", "INVALID_REQUEST", `name exceeds ${GROCERY.maxNameChars} characters`);
    let ean: string | undefined;
    if (e.ean !== undefined && e.ean !== null) {
      if (typeof e.ean !== "string" || !EAN_PATTERN.test(e.ean.trim())) fail("invalid-argument", "INVALID_REQUEST", "ean must be 8 to 14 digits");
      ean = e.ean.trim();
    } else if (!name) {
      fail("invalid-argument", "INVALID_REQUEST", "Each entry needs a name or an ean");
    }
    // A barcode that is not a valid GTIN (old, odd or made up) counts as none: the name is matched
    // instead, or, with no name, the entry is answered as not found. Never the whole request refused.
    if (ean !== undefined && !isValidGtin(ean)) ean = undefined;
    return ean ? { key: e.key, name, ean } : { key: e.key, name };
  });
}

export async function priceGroceryList(
  deps: Pick<Deps, "config" | "groceryPrices" | "now">,
  caller: Caller,
  data: unknown,
  caches: GroceryPriceCaches = defaultCaches,
): Promise<GroceryPriceResponse> {
  const config = await deps.config();
  if (!isListedTester(config, caller)) {
    fail("permission-denied", "CATALOG_UNAVAILABLE", "Grocery prices are not enabled for this account");
  }
  const entries = parsePriceRequest(data);
  const chains = [...config.grocery.chains];
  const empty = (key: string): GroceryPricedItem => ({ key, product: null, prices: [] });
  if (chains.length === 0) return { chains, items: entries.map((e) => empty(e.key)) };
  const source = deps.groceryPrices;
  if (!source) fail("unavailable", "CATALOG_UNAVAILABLE", "Grocery prices are unavailable");

  const nowMs = deps.now();
  try {
    // 1. A product per entry: the given EAN, else the name's (cached) match.
    const chainsKey = chains.join(",");
    const matches = await Promise.all(
      entries.map(async (e): Promise<{ ean: string | null; match: NameMatch | null }> => {
        if (e.ean) return { ean: e.ean, match: null };
        if (!e.name) return { ean: null, match: null };
        const key = `${chainsKey}|${normalizeProductName(e.name)}`;
        const cached = caches.matches.get(key, nowMs);
        if (cached) return { ean: cached.value?.product.ean ?? null, match: cached.value };
        const match = bestMatch(e.name, await source.searchProducts(e.name), chains);
        caches.matches.set(key, match, match ? GROCERY.matchCacheMs : GROCERY.noMatchCacheMs, nowMs);
        return { ean: match?.product.ean ?? null, match };
      }),
    );

    // 2. One bulk call for the EANs not priced in the last 6 hours.
    const byEan = new Map<string, GroceryBulkProduct | null>();
    const ask: string[] = [];
    for (const { ean } of matches) {
      if (!ean || byEan.has(ean) || ask.includes(ean)) continue;
      const cached = caches.prices.get(ean, nowMs);
      if (cached) byEan.set(ean, cached.value);
      else ask.push(ean);
    }
    if (ask.length > 0) {
      const found = await source.pricesBulk(ask, GROCERY.priceDays, nowMs);
      for (const ean of ask) {
        const p = found.find((f) => f.ean === ean) ?? null;
        byEan.set(ean, p);
        caches.prices.set(ean, p, GROCERY.priceCacheMs, nowMs);
      }
    }

    // 3. Per entry: the product and its prices at the listed chains, in their order.
    const items = entries.map((e, i): GroceryPricedItem => {
      const { ean, match } = matches[i];
      if (!ean) return empty(e.key);
      const bulk = byEan.get(ean) ?? null;
      const product: GroceryPricedProduct | null =
        match?.product ?? (bulk ? { name: bulk.name ?? e.name, brand: null, ean, imageUrl: null } : null);
      if (!product) return empty(e.key);
      const prices: GroceryChainPrice[] = [];
      for (const chain of chains) {
        const p = bulk?.prices.find((x) => x.chain === chain);
        if (p) prices.push({ chain, priceNok: p.priceNok, unitPriceLabel: p.unitPriceLabel, url: match?.urls[chain] ?? null });
      }
      return { key: e.key, product, prices };
    });
    return { chains, items };
  } catch (e) {
    if (e instanceof CatalogRateLimitError) fail("resource-exhausted", "RATE_LIMITED", "Catalog rate limit reached; try again shortly");
    if (e instanceof CatalogUnavailableError) fail("unavailable", "CATALOG_UNAVAILABLE", "Catalog service is temporarily unavailable");
    throw e;
  }
}
