/**
 * Tester-gated grocery catalog search (`searchGroceryCatalog`).
 *
 * Only accounts on the existing home-worker testing list (`config/runtime.homeWorker.testers` or
 * `emails`) may invoke Kassalapp through this callable; non-testers are refused before any
 * external call is made so Hobby-tier quota stays protected and no public user traffic touches it.
 */
import {
  GROCERY_CHAIN_CODES,
  fail,
  type GroceryCatalogCandidate,
  type GroceryCatalogSearchResponse,
  type GroceryChainCode,
} from "../contract";
import { CatalogRateLimitError, CatalogUnavailableError, type Caller, type Deps } from "../ports";
import { isValidGtin } from "./gtin";
import { isListedTester } from "./homeWorker";

const CACHE_TTL_MS = 15 * 60_000;
const CACHE_MAX_ENTRIES = 500;
const MAX_QUERY_CHARS = 120;
const EAN_PATTERN = /^\d{8,14}$/;

interface CacheEntry {
  expiresAt: number;
  candidates: GroceryCatalogCandidate[];
}

export class CatalogSearchCache {
  private readonly entries = new Map<string, CacheEntry>();

  get(key: string, nowMs: number): GroceryCatalogCandidate[] | undefined {
    const hit = this.entries.get(key);
    if (!hit) return undefined;
    if (nowMs >= hit.expiresAt) {
      this.entries.delete(key);
      return undefined;
    }
    // Refresh LRU order.
    this.entries.delete(key);
    this.entries.set(key, hit);
    return hit.candidates;
  }

  set(key: string, candidates: GroceryCatalogCandidate[], nowMs: number): void {
    if (this.entries.has(key)) this.entries.delete(key);
    while (this.entries.size >= CACHE_MAX_ENTRIES) {
      const oldest = this.entries.keys().next().value;
      if (oldest === undefined) break;
      this.entries.delete(oldest);
    }
    this.entries.set(key, { expiresAt: nowMs + CACHE_TTL_MS, candidates });
  }
}

const defaultCache = new CatalogSearchCache();

/**
 * The request read. A well-formed `ean` that is not a valid GTIN (core/gtin.ts) is dropped, so the
 * query alone is searched; `nothing` is then true when there is no query either (answered with no
 * candidates, never refused, and Kassalapp not called).
 */
function parseSearchRequest(data: unknown): { ean?: string; query?: string; chainCode: GroceryChainCode; nothing?: true } {
  if (!data || typeof data !== "object" || Array.isArray(data)) {
    fail("invalid-argument", "INVALID_REQUEST", "Request body must be an object");
  }
  const obj = data as Record<string, unknown>;
  const rawChain = typeof obj.chainCode === "string" ? obj.chainCode.trim().toUpperCase() : "";
  if (!(GROCERY_CHAIN_CODES as readonly string[]).includes(rawChain)) {
    fail("invalid-argument", "INVALID_REQUEST", "Unsupported grocery chain");
  }
  const chainCode = rawChain as GroceryChainCode;

  let ean: string | undefined;
  if (obj.ean !== undefined && obj.ean !== null) {
    if (typeof obj.ean !== "string") {
      fail("invalid-argument", "INVALID_REQUEST", "ean must be a string");
    }
    const trimmedEan = obj.ean.trim();
    if (trimmedEan) {
      if (!EAN_PATTERN.test(trimmedEan)) {
        fail("invalid-argument", "INVALID_REQUEST", "ean must be 8 to 14 digits");
      }
      ean = trimmedEan;
    }
  }
  const eanGiven = ean !== undefined;
  if (ean !== undefined && !isValidGtin(ean)) ean = undefined;

  let query: string | undefined;
  if (obj.query !== undefined && obj.query !== null) {
    if (typeof obj.query !== "string") {
      fail("invalid-argument", "INVALID_REQUEST", "query must be a string");
    }
    const normalized = obj.query.trim().replace(/\s+/g, " ");
    if (normalized.length > MAX_QUERY_CHARS) {
      fail("invalid-argument", "INVALID_REQUEST", `query exceeds ${MAX_QUERY_CHARS} characters`);
    }
    if (normalized) query = normalized;
  }

  if (!eanGiven && !query) {
    fail("invalid-argument", "INVALID_REQUEST", "Provide ean or query");
  }
  if (!ean && !query) return { chainCode, nothing: true };
  return { ean, query, chainCode };
}

export async function searchGroceryCatalog(
  deps: Pick<Deps, "config" | "groceryCatalog" | "now">,
  caller: Caller,
  data: unknown,
  cache: CatalogSearchCache = defaultCache,
): Promise<GroceryCatalogSearchResponse> {
  const config = await deps.config();
  if (!isListedTester(config, caller)) {
    fail("permission-denied", "CATALOG_UNAVAILABLE", "Catalog search is not enabled for this account");
  }
  const { nothing, ...req } = parseSearchRequest(data);
  if (nothing) return { candidates: [] };
  if (!deps.groceryCatalog) {
    fail("unavailable", "CATALOG_UNAVAILABLE", "Catalog search is unavailable");
  }

  const nowMs = deps.now();
  const cacheKey = `${req.chainCode}:${req.ean ?? ""}:${req.query?.toLowerCase() ?? ""}`;
  const cached = cache.get(cacheKey, nowMs);
  if (cached) return { candidates: cached };

  try {
    // A candidate's barcode is passed on only when it is a valid GTIN (Kassalapp has placeholders).
    const candidates = (await deps.groceryCatalog.search({ ...req, nowMs })).map((c) =>
      c.ean !== null && !isValidGtin(c.ean) ? { ...c, ean: null } : c,
    );
    cache.set(cacheKey, candidates, nowMs);
    return { candidates };
  } catch (e) {
    if (e instanceof CatalogRateLimitError) {
      fail("resource-exhausted", "RATE_LIMITED", "Catalog rate limit reached; try again shortly");
    }
    if (e instanceof CatalogUnavailableError) {
      fail("unavailable", "CATALOG_UNAVAILABLE", "Catalog service is temporarily unavailable");
    }
    throw e;
  }
}
