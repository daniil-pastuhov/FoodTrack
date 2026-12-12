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
 */
import type { GroceryCatalogCandidate, GroceryChainCode } from "../contract";
import {
  CatalogRateLimitError,
  CatalogUnavailableError,
  type GroceryCatalogSearcher,
  type GroceryCatalogSearchRequest,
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
};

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
      ean: textOf(p.ean) ?? replyEan,
      imageUrl: httpsUrlOf(p.image),
      priceNok: stale ? null : facts.price,
      unitPriceLabel: stale ? null : kassalUnitPriceLabel(facts.unitPrice, p.weight_unit),
      url,
    });
    if (out.length >= MAX_CANDIDATES) break;
  }
  return out;
}

export class KassalCatalogSearcher implements GroceryCatalogSearcher {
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

  private async fetchEndpoint(
    url: string,
    key: string,
    chainCode: GroceryChainCode,
    nowMs: number,
  ): Promise<GroceryCatalogCandidate[]> {
    let res: Response;
    try {
      res = await this.fetchImpl(url, {
        method: "GET",
        headers: {
          Authorization: `Bearer ${key}`,
          Accept: "application/json",
        },
        signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
      });
    } catch (e) {
      throw new CatalogUnavailableError(e instanceof Error ? e.message : "Kassalapp request failed");
    }
    if (res.status === 429) throw new CatalogRateLimitError();
    if (res.status === 404) return [];
    if (!res.ok) throw new CatalogUnavailableError(`Kassalapp HTTP ${res.status}`);
    let json: unknown;
    try {
      json = await res.json();
    } catch {
      throw new CatalogUnavailableError("Invalid Kassalapp JSON");
    }
    return parseKassalProducts(json, chainCode, nowMs);
  }
}
