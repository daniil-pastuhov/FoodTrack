/**
 * Kassalapp REST adapter (https://kassal.app/api/v1) for Norwegian grocery product matching.
 * Used only for callers on the owner's testing list (core/groceryCatalog.ts).
 *
 * Two reply shapes (checked against the live API, 2026-12-12; samples in
 * test/fixtures/kassal-search.json and kassal-ean.json):
 * - `GET /products?search=&size=&store=<code>`: `data` is an array of products, each with
 *   `current_price` a number, `current_unit_price` a number or null, `weight_unit` and
 *   `updated_at` (the time of the price), `ean` and `store.code`.
 * - `GET /products/ean/{ean}`: `data` is `{ ean, products: [...] }`; each product's
 *   `current_price` is `{ price, unit_price, date }` (or null), and has no `ean` of its own.
 * Neither says what a unit price is per: it is per litre for volumes and per kilogram for weights
 * (the product's `weight_unit`), which is how the label is made.
 * - `POST /products/prices-bulk` with `{ eans, days }` (priceGroceryList; sample in
 *   test/fixtures/kassal-prices-bulk.json): `data` is a list of products found, each
 *   `{ ean, name, weight, weight_unit, stores: [{ store, name, current_price, current_unit_price,
 *   current_unit_price_unit, last_checked }], price_history }`, with `current_price` a **string**
 *   ("74.90") and `current_unit_price_unit` what the unit price is per (`kg`, `l`, `piece`). A
 *   chain without a price inside `days` is left out of `stores`; a product without any is left out.
 *   No brand, picture or page: those come from the name search.
 */
import { GROCERY } from "../constants";
import type { GroceryCatalogCandidate, GroceryChainCode } from "../contract";
import { isValidGtin } from "../core/gtin";
import {
  CatalogRateLimitError,
  CatalogUnavailableError,
  type GroceryBulkProduct,
  type GroceryCatalogSearcher,
  type GroceryCatalogSearchRequest,
  type GroceryPriceSource,
  type GroceryProductHit,
  type GroceryStorePrice,
} from "../ports";

const KASSAL_BASE_URL = "https://kassal.app/api/v1";
const REQUEST_TIMEOUT_MS = 8_000;
const MAX_CANDIDATES = 8;
/** Asked per search: the store filter is upstream, so a few more than we return is plenty. */
const SEARCH_PAGE_SIZE = 10;
/** A price older than this is shown as unknown: Kassalapp keeps prices it no longer refreshes. */
export const KASSAL_PRICE_MAX_AGE_MS = 30 * 24 * 60 * 60_000;

type FetchLike = (input: string | URL, init?: RequestInit) => Promise<Response>;

/** `weight_unit` → what the unit price is per. Anything else gets no label. */
const UNIT_LABELS: Record<string, string> = {
  ml: "l",
  cl: "l",
  dl: "l",
  l: "l",
  g: "kg",
  kg: "kg",
  stk: "stk",
  pcs: "stk",
  piece: "stk",
};

/**
 * Kassalapp's barcode when it is a valid GTIN (core/gtin.ts), else null: its data holds
 * placeholders such as 0000000000000 shared by unrelated products, and codes with a wrong check
 * digit, neither of which may be looked up or priced as that product.
 */
function gtinOf(ean: string | null): string | null {
  return ean !== null && isValidGtin(ean) ? ean : null;
}

function finiteNonNegative(v: unknown): number | null {
  return typeof v === "number" && Number.isFinite(v) && v >= 0 ? v : null;
}

function matchesChain(store: unknown, chainCode: GroceryChainCode): boolean {
  if (!store || typeof store !== "object") return false;
  const code = (store as Record<string, unknown>).code;
  return typeof code === "string" && code.trim().toUpperCase() === chainCode;
}

interface PriceFacts {
  price: number | null;
  unitPrice: number | null;
  /** When the price was read, ms since the epoch; null when the reply doesn't say. */
  at: number | null;
}

function timeOf(v: unknown): number | null {
  if (typeof v !== "string" || !v.trim()) return null;
  const t = Date.parse(v);
  return Number.isFinite(t) ? t : null;
}

/** Both shapes: `current_price` an object (EAN) or a number (search). */
function priceFactsOf(p: Record<string, unknown>): PriceFacts {
  const cp = p.current_price;
  if (cp && typeof cp === "object") {
    const o = cp as Record<string, unknown>;
    return {
      price: finiteNonNegative(o.price),
      unitPrice: finiteNonNegative(o.unit_price) ?? finiteNonNegative(p.current_unit_price),
      at: timeOf(o.date) ?? timeOf(p.updated_at),
    };
  }
  return {
    price: finiteNonNegative(cp),
    unitPrice: finiteNonNegative(p.current_unit_price),
    at: timeOf(p.updated_at),
  };
}

/** `"19.94 kr/l"`: two decimals, a dot, then per litre, kilogram or piece. */
export function kassalUnitPriceLabel(unitPrice: number | null, weightUnit: unknown): string | null {
  if (unitPrice === null || typeof weightUnit !== "string") return null;
  const per = UNIT_LABELS[weightUnit.trim().toLowerCase()];
  return per ? `${unitPrice.toFixed(2)} kr/${per}` : null;
}

function httpsUrlOf(v: unknown): string | null {
  if (typeof v !== "string") return null;
  const trimmed = v.trim();
  if (!trimmed.startsWith("https://")) return null;
  try {
    const u = new URL(trimmed);
    return u.protocol === "https:" ? u.toString() : null;
  } catch {
    return null;
  }
}

function textOf(v: unknown): string | null {
  return typeof v === "string" && v.trim() ? v.trim() : null;
}

/**
 * Candidates for [chainCode] from either reply shape, in Kassalapp's order. A price read more than
 * [KASSAL_PRICE_MAX_AGE_MS] before [nowMs] is dropped (`priceNok` and `unitPriceLabel` null); the
 * product stays. A price with no date is kept.
 */
export function parseKassalProducts(
  rawBody: unknown,
  chainCode: GroceryChainCode,
  nowMs: number = Date.now(),
): GroceryCatalogCandidate[] {
  if (!rawBody || typeof rawBody !== "object") return [];
  const data = (rawBody as Record<string, unknown>).data;
  let list: unknown[] = [];
  let replyEan: string | null = null;
  if (Array.isArray(data)) {
    list = data;
  } else if (data && typeof data === "object") {
    const d = data as Record<string, unknown>;
    if (Array.isArray(d.products)) list = d.products;
    replyEan = textOf(d.ean);
  }

  const seenUrls = new Set<string>();
  const out: GroceryCatalogCandidate[] = [];
  for (const item of list) {
    if (!item || typeof item !== "object") continue;
    const p = item as Record<string, unknown>;
    // Kept as a safety net: the search already asks Kassalapp for this store only.
    if (!matchesChain(p.store, chainCode)) continue;
    const name = textOf(p.name) ?? "";
    const url = httpsUrlOf(p.url);
    if (!name || !url || seenUrls.has(url)) continue;
    seenUrls.add(url);
    const facts = priceFactsOf(p);
    const stale = facts.at !== null && nowMs - facts.at > KASSAL_PRICE_MAX_AGE_MS;
    out.push({
      id: p.id !== undefined && p.id !== null ? String(p.id) : url,
      name,
      brand: textOf(p.brand),
      ean: gtinOf(textOf(p.ean) ?? replyEan),
      imageUrl: httpsUrlOf(p.image),
      priceNok: stale ? null : facts.price,
      unitPriceLabel: stale ? null : kassalUnitPriceLabel(facts.unitPrice, p.weight_unit),
      url,
    });
    if (out.length >= MAX_CANDIDATES) break;
  }
  return out;
}

function chainOf(store: unknown): string | null {
  const code = typeof store === "string" ? store : store && typeof store === "object" ? (store as Record<string, unknown>).code : null;
  return typeof code === "string" && code.trim() ? code.trim().toUpperCase() : null;
}

/** `"74.90"` or 74.9: a finite price ≥ 0, else null. */
function priceOf(v: unknown): number | null {
  if (typeof v === "number") return finiteNonNegative(v);
  if (typeof v !== "string" || !/^\s*\d+(\.\d+)?\s*$/.test(v)) return null;
  return finiteNonNegative(Number(v));
}

/**
 * Every product of an unfiltered name search that has a valid GTIN and a chain, in Kassalapp's
 * order; stale prices don't matter here (the bulk call decides what is recent).
 */
export function parseKassalSearchHits(rawBody: unknown): GroceryProductHit[] {
  if (!rawBody || typeof rawBody !== "object") return [];
  const data = (rawBody as Record<string, unknown>).data;
  if (!Array.isArray(data)) return [];
  const out: GroceryProductHit[] = [];
  for (const item of data) {
    if (!item || typeof item !== "object") continue;
    const p = item as Record<string, unknown>;
    const ean = gtinOf(textOf(p.ean));
    const name = textOf(p.name);
    const chain = chainOf(p.store);
    if (!ean || !name || !chain) continue;
    out.push({ name, brand: textOf(p.brand), ean, imageUrl: httpsUrlOf(p.image), chain, url: httpsUrlOf(p.url) });
  }
  return out;
}

/**
 * The products of a prices-bulk answer. A store price that is not a number, or read more than
 * [KASSAL_PRICE_MAX_AGE_MS] before [nowMs] (a safety net: `days` already leaves those out), is
 * dropped; one chain's first price wins.
 */
export function parseKassalPricesBulk(rawBody: unknown, nowMs: number = Date.now()): GroceryBulkProduct[] {
  if (!rawBody || typeof rawBody !== "object") return [];
  const data = (rawBody as Record<string, unknown>).data;
  if (!Array.isArray(data)) return [];
  const out: GroceryBulkProduct[] = [];
  for (const item of data) {
    if (!item || typeof item !== "object") continue;
    const p = item as Record<string, unknown>;
    const ean = gtinOf(textOf(p.ean));
    if (!ean) continue;
    const prices: GroceryStorePrice[] = [];
    const seen = new Set<string>();
    for (const st of Array.isArray(p.stores) ? p.stores : []) {
      if (!st || typeof st !== "object") continue;
      const o = st as Record<string, unknown>;
      const chain = chainOf(o.store);
      const priceNok = priceOf(o.current_price);
      if (!chain || priceNok === null || seen.has(chain)) continue;
      const at = timeOf(o.last_checked);
      if (at !== null && nowMs - at > KASSAL_PRICE_MAX_AGE_MS) continue;
      seen.add(chain);
      const unitPrice = finiteNonNegative(o.current_unit_price);
      prices.push({
        chain,
        priceNok,
        unitPriceLabel: kassalUnitPriceLabel(unitPrice, o.current_unit_price_unit) ?? kassalUnitPriceLabel(unitPrice, p.weight_unit),
      });
    }
    out.push({ ean, name: textOf(p.name), prices });
  }
  return out;
}

export class KassalCatalogSearcher implements GroceryCatalogSearcher, GroceryPriceSource {
  constructor(
    private readonly apiKey: () => string,
    private readonly fetchImpl: FetchLike = fetch,
  ) {}

  async search(req: GroceryCatalogSearchRequest): Promise<GroceryCatalogCandidate[]> {
    const key = this.apiKey().trim();
    if (!key) throw new CatalogUnavailableError("KASSAL_API_KEY is not configured");
    const nowMs = req.nowMs ?? Date.now();

    if (req.ean) {
      const byEan = await this.fetchEndpoint(
        `${KASSAL_BASE_URL}/products/ean/${encodeURIComponent(req.ean)}`,
        key,
        req.chainCode,
        nowMs,
      );
      if (byEan.length > 0 || !req.query) return byEan;
    }
    if (req.query) {
      const params = new URLSearchParams({
        search: req.query,
        size: String(SEARCH_PAGE_SIZE),
        store: req.chainCode,
      });
      return this.fetchEndpoint(`${KASSAL_BASE_URL}/products?${params.toString()}`, key, req.chainCode, nowMs);
    }
    return [];
  }

  async searchProducts(query: string): Promise<GroceryProductHit[]> {
    const key = this.key();
    const params = new URLSearchParams({ search: query, size: String(GROCERY.searchPageSize) });
    const json = await this.request(`${KASSAL_BASE_URL}/products?${params.toString()}`, key);
    return json === null ? [] : parseKassalSearchHits(json);
  }

  async pricesBulk(eans: string[], days: number, nowMs: number): Promise<GroceryBulkProduct[]> {
    if (eans.length === 0) return [];
    const key = this.key();
    const json = await this.request(`${KASSAL_BASE_URL}/products/prices-bulk`, key, { eans, days });
    return json === null ? [] : parseKassalPricesBulk(json, nowMs);
  }

  private key(): string {
    const key = this.apiKey().trim();
    if (!key) throw new CatalogUnavailableError("KASSAL_API_KEY is not configured");
    return key;
  }

  private async fetchEndpoint(
    url: string,
    key: string,
    chainCode: GroceryChainCode,
    nowMs: number,
  ): Promise<GroceryCatalogCandidate[]> {
    const json = await this.request(url, key);
    return json === null ? [] : parseKassalProducts(json, chainCode, nowMs);
  }

  /** GET, or POST with a JSON [body]; null for a 404. */
  private async request(url: string, key: string, body?: unknown): Promise<unknown> {
    let res: Response;
    try {
      res = await this.fetchImpl(url, {
        method: body === undefined ? "GET" : "POST",
        headers: {
          Authorization: `Bearer ${key}`,
          Accept: "application/json",
          ...(body === undefined ? {} : { "Content-Type": "application/json" }),
        },
        ...(body === undefined ? {} : { body: JSON.stringify(body) }),
        signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
      });
    } catch (e) {
      throw new CatalogUnavailableError(e instanceof Error ? e.message : "Kassalapp request failed");
    }
    if (res.status === 429) throw new CatalogRateLimitError();
    if (res.status === 404) return null;
    if (!res.ok) throw new CatalogUnavailableError(`Kassalapp HTTP ${res.status}`);
    try {
      return await res.json();
    } catch {
      throw new CatalogUnavailableError("Invalid Kassalapp JSON");
    }
  }
}
