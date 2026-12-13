import { readFileSync } from "node:fs";
import { join } from "node:path";
import { getBalance } from "../src/core/account";
import {
  bestMatch,
  nameScore,
  newGroceryPriceCaches,
  priceGroceryList,
} from "../src/core/groceryPrices";
import { KassalCatalogSearcher, parseKassalPricesBulk, parseKassalSearchHits } from "../src/adapters/kassal";
import { EmulatorGroceryCatalog } from "../src/emulatorFakes";
import { CatalogRateLimitError, CatalogUnavailableError, type Caller, type GroceryPriceSource } from "../src/ports";
import { GROCERY, HOME_WORKER } from "../src/constants";
import { parseRuntimeConfig } from "../src/model";
import { db, makeDeps, resetEmulators, type TestDeps } from "./helpers";

const NOW = Date.parse("2026-12-12T12:00:00Z");
const fixture = (name: string): unknown => JSON.parse(readFileSync(join(__dirname, "fixtures", name), "utf8"));
const bulkReply = fixture("kassal-prices-bulk.json");
const searchReply = fixture("kassal-search-any.json");

let deps: TestDeps;

beforeEach(async () => {
  await resetEmulators();
  deps = makeDeps();
});

const tester: Caller = { uid: "uid-1", signInProvider: "anonymous", authTime: 1, appId: null, profileClaims: false, providers: [], issuedAt: 1 };
const stranger: Caller = { ...tester, uid: "stranger" };

async function setRuntime(extra: Record<string, unknown> = {}) {
  await db.collection("config").doc("runtime").set({
    homeWorker: { enabled: false, url: "", testers: ["uid-1"], emails: [], waitMs: HOME_WORKER.waitMs },
    ...extra,
  });
}

/** A source answering from the saved Kassalapp samples, counting its calls. */
function sampleSource() {
  const calls = { search: [] as string[], bulk: [] as string[][] };
  const source: GroceryPriceSource = {
    async searchProducts(query) {
      calls.search.push(query);
      return parseKassalSearchHits(searchReply);
    },
    async pricesBulk(eans, days, nowMs) {
      expect(days).toBe(30);
      calls.bulk.push(eans);
      return parseKassalPricesBulk(bulkReply, nowMs).filter((p) => eans.includes(p.ean));
    },
  };
  return { source, calls };
}

describe("groceryChains on getBalance", () => {
  test("testers get the default list; others get nothing", async () => {
    await setRuntime();
    const t = await getBalance(deps, tester);
    expect(t.acceptsGroceryCatalog).toBe(true);
    expect(t.groceryChains).toEqual(["MENY_NO", "SPAR_NO", "JOKER_NO", "BUNNPRIS", "ODA_NO"]);
    const s = await getBalance(deps, stranger);
    expect(s.acceptsGroceryCatalog).toBeUndefined();
    expect(s.groceryChains).toBeUndefined();
  });

  test("config/runtime.grocery.chains overrides it, in the known order; invalid reads as the default", async () => {
    await setRuntime({ grocery: { chains: ["ODA_NO", "KIWI", "MENY_NO"] } });
    expect((await getBalance(deps, tester)).groceryChains).toEqual(["MENY_NO", "ODA_NO", "KIWI"]);
    expect(parseRuntimeConfig({ grocery: { chains: [] } }).grocery.chains).toEqual([]);
    for (const bad of [{ chains: ["ENGROSSNETT_NO"] }, { chains: ["ODA_NO", "ODA_NO"] }, { chains: "ODA_NO" }, [], "x"]) {
      expect(parseRuntimeConfig({ grocery: bad }).grocery.chains, JSON.stringify(bad)).toEqual([...GROCERY.defaultChains]);
    }
    expect(parseRuntimeConfig({ grocery: {} }).grocery.chains).toEqual([...GROCERY.defaultChains]);
  });
});

describe("Kassalapp prices-bulk and unfiltered search parsing", () => {
  test("bulk: string prices, per-store unit labels, missing unit price, absent products", () => {
    const products = parseKassalPricesBulk(bulkReply, NOW);
    // Kassalapp's all-zero placeholder (a real answer for 0000000000000) is not a barcode: left out.
    expect(products.map((p) => p.ean)).toEqual(["7038010009457", "7039610000318"]);
    expect(products[0]).toEqual({
      ean: "7038010009457",
      name: "Yoghurt Skogsbær 4x150g Tine",
      prices: [
        { chain: "JOKER_NO", priceNok: 19.9, unitPriceLabel: "33.17 kr/kg" },
        { chain: "SPAR_NO", priceNok: 28.9, unitPriceLabel: "48.17 kr/kg" },
        { chain: "MENY_NO", priceNok: 29.5, unitPriceLabel: "49.17 kr/kg" },
        { chain: "ODA_NO", priceNok: 26.5, unitPriceLabel: "44.17 kr/kg" },
        { chain: "BUNNPRIS", priceNok: 29.9, unitPriceLabel: null },
      ],
    });
    // "piece" is per piece; Oda's egg unit price is per kg.
    expect(products[1].prices).toEqual(expect.arrayContaining([
      { chain: "JOKER_NO", priceNok: 74.9, unitPriceLabel: "6.24 kr/stk" },
      { chain: "ODA_NO", priceNok: 65.5, unitPriceLabel: "79.88 kr/kg" },
    ]));
    // A price read more than 30 days ago is dropped (a safety net: `days` already does it).
    const later = parseKassalPricesBulk(bulkReply, Date.parse("2027-01-11T09:00:00Z"));
    expect(later[0].prices.map((p) => p.chain)).toEqual(["ODA_NO"]);
    // Malformed prices and EANs (a wrong check digit too) are skipped.
    expect(parseKassalPricesBulk({ data: [{ ean: "123", stores: [] }, { ean: "70380100094570", stores: [{ store: "SPAR_NO", current_price: 9 }] }, { ean: "07038010009457", stores: [{ store: "MENY_NO", current_price: "gratis" }, { store: "SPAR_NO", current_price: 12 }] }] }, NOW))
      .toEqual([{ ean: "07038010009457", name: null, prices: [{ chain: "SPAR_NO", priceNok: 12, unitPriceLabel: null }] }]);
    expect(parseKassalPricesBulk({ data: "x" }, NOW)).toEqual([]);
  });

  test("search: every chain's products with an EAN, in Kassalapp's order", () => {
    const hits = parseKassalSearchHits(searchReply);
    expect(hits).toHaveLength(9); // the Oda product without an ean is left out
    expect(hits[0]).toMatchObject({ chain: "ODA_NO", ean: "7038010068898", brand: "Tine" });
    expect(hits.map((h) => h.chain)).toContain("COOP_NO");
    // A hit whose barcode is not a valid GTIN can't be priced by it: left out.
    const data = (searchReply as { data: Record<string, unknown>[] }).data;
    const odd = { data: [{ ...data[0], ean: "0000000000000" }, { ...data[1], ean: "7038010068899" }, data[2]] };
    expect(parseKassalSearchHits(odd).map((h) => h.ean)).toEqual([data[2].ean]);
  });

  test("the adapter POSTs the EANs with days, and searches without a store filter", async () => {
    const seen: { url: string; init?: RequestInit }[] = [];
    const searcher = new KassalCatalogSearcher(
      () => "test-key",
      async (input, init) => {
        const url = String(input);
        seen.push({ url, init });
        return new Response(JSON.stringify(url.includes("prices-bulk") ? bulkReply : searchReply), { status: 200 });
      },
    );
    const bulk = await searcher.pricesBulk(["7038010009457"], 30, NOW);
    expect(bulk).toHaveLength(2);
    expect(seen[0].url).toBe("https://kassal.app/api/v1/products/prices-bulk");
    expect(seen[0].init?.method).toBe("POST");
    expect(JSON.parse(String(seen[0].init?.body))).toEqual({ eans: ["7038010009457"], days: 30 });
    expect((seen[0].init?.headers as Record<string, string>)["Content-Type"]).toBe("application/json");
    await searcher.searchProducts("yoghurt skogsbær");
    const u = new URL(seen[1].url);
    expect(u.pathname).toBe("/api/v1/products");
    expect(u.searchParams.get("search")).toBe("yoghurt skogsbær");
    expect(u.searchParams.get("size")).toBe("10");
    expect(u.searchParams.has("store")).toBe(false);
    expect(seen[1].init?.method).toBe("GET");
    // No bulk call for no EANs; 429 and failures mapped.
    expect(await searcher.pricesBulk([], 30, NOW)).toEqual([]);
    expect(seen).toHaveLength(2);
    const limited = new KassalCatalogSearcher(() => "k", async () => new Response("", { status: 429 }));
    await expect(limited.pricesBulk(["7038010009457"], 30, NOW)).rejects.toBeInstanceOf(CatalogRateLimitError);
    const down = new KassalCatalogSearcher(() => "k", async () => new Response("", { status: 500 }));
    await expect(down.searchProducts("melk")).rejects.toBeInstanceOf(CatalogUnavailableError);
    const noKey = new KassalCatalogSearcher(() => " ", async () => new Response("{}"));
    await expect(noKey.searchProducts("melk")).rejects.toBeInstanceOf(CatalogUnavailableError);
  });
});

describe("name matching", () => {
  test("exact > substring > word overlap; ties keep the order; only listed chains", () => {
    expect(nameScore("Melk", "melk")).toBe(1);
    expect(nameScore("melk", "Lettmelk 1%")).toBe(0.9);
    expect(nameScore("tine yoghurt", "yoghurt jordbær tine")).toBeCloseTo(2 / 3);
    expect(nameScore("", "melk")).toBe(0);
    const hits = parseKassalSearchHits(searchReply);
    const m = bestMatch("Yoghurt Skogsbær 4x150g Tine", hits, ["MENY_NO", "JOKER_NO", "ODA_NO"]);
    expect(m?.product).toEqual({ name: "Yoghurt Skogsbær 4x150g Tine", brand: "Tine", ean: "7038010009457", imageUrl: expect.stringMatching(/^https:/) });
    // Coop also lists that EAN, but Coop isn't listed: only Joker's page.
    expect(Object.keys(m!.urls)).toEqual(["JOKER_NO"]);
    // Only Coop listed: Coop's products.
    expect(bestMatch("yoghurt skogsbær", hits, ["COOP_NO"])?.product.ean).toBe("7048840205851");
    expect(bestMatch("yoghurt", hits, ["KIWI"])).toBeNull();
    // A hit without a valid GTIN is never the match, however well its name fits.
    const zero = { ...hits[0], name: "melk", ean: "0000000000000" };
    const typo = { ...hits[0], name: "melk", ean: "7038010009458" };
    expect(bestMatch("melk", [zero, typo], [hits[0].chain])).toBeNull();
    expect(bestMatch("melk", [zero, typo, ...hits], ["MENY_NO", "JOKER_NO", "ODA_NO"])?.product.ean).not.toMatch(/^0+$|7038010009458/);
  });
});

describe("priceGroceryList", () => {
  test("refuses non-testers before any upstream call", async () => {
    await setRuntime();
    const { source, calls } = sampleSource();
    await expect(priceGroceryList({ ...deps, groceryPrices: source }, stranger, { entries: [{ key: "a", name: "melk" }] }, newGroceryPriceCaches()))
      .rejects.toMatchObject({ code: "permission-denied", details: { reason: "CATALOG_UNAVAILABLE" } });
    await expect(priceGroceryList({ ...deps, groceryPrices: source }, stranger, "garbage", newGroceryPriceCaches()))
      .rejects.toMatchObject({ code: "permission-denied" });
    expect(calls.search).toEqual([]);
    expect(calls.bulk).toEqual([]);
  });

  test("validates the request", async () => {
    await setRuntime();
    const { source, calls } = sampleSource();
    const d = { ...deps, groceryPrices: source };
    const entry = { key: "a", name: "melk" };
    const bad: unknown[] = [
      null, [], {}, { entries: [] }, { entries: Array.from({ length: 11 }, (_, i) => ({ key: `k${i}`, name: "melk" })) },
      { entries: [{ name: "melk" }] }, { entries: [{ key: "", name: "melk" }] }, { entries: [{ key: "x".repeat(65), name: "melk" }] },
      { entries: [entry, entry] }, { entries: [{ key: "a" }] }, { entries: [{ key: "a", name: "m".repeat(121) }] },
      { entries: [{ key: "a", name: "melk", ean: "1234567" }] }, { entries: [{ key: "a", name: "melk", ean: 7038010009457 }] },
      { entries: [{ key: "a", name: "  " }] }, { entries: ["melk"] },
    ];
    for (const b of bad) {
      await expect(priceGroceryList(d, tester, b, newGroceryPriceCaches()), JSON.stringify(b)).rejects.toMatchObject({ code: "invalid-argument", details: { reason: "INVALID_REQUEST" } });
    }
    expect(calls.search).toEqual([]);
    // Whitespace runs are one space; 120 characters after that is fine; a name may be empty with an ean.
    const ok = await priceGroceryList(d, tester, { entries: [{ key: "a", name: ` ${"m".repeat(60)}   ${"m".repeat(59)} ` }, { key: "b", name: "", ean: "7038010009457" }] }, newGroceryPriceCaches());
    expect(ok.items.map((i) => i.key)).toEqual(["a", "b"]);
    expect(calls.search).toEqual([`${"m".repeat(60)} ${"m".repeat(59)}`]);
  });

  test("an EAN is priced as given; a name is matched; one bulk call; listed chains only, in their order", async () => {
    await setRuntime({ grocery: { chains: ["MENY_NO", "JOKER_NO", "ODA_NO"] } });
    const { source, calls } = sampleSource();
    const res = await priceGroceryList(
      { ...deps, groceryPrices: source },
      tester,
      { entries: [
        { key: "eggs", name: "Egg", ean: "7039610000318" },
        { key: "yog", name: "Yoghurt Skogsbær 4x150g Tine" },
        { key: "stale", name: "melk", ean: "7041110000019" },
      ] },
      newGroceryPriceCaches(),
    );
    expect(calls.search).toEqual(["Yoghurt Skogsbær 4x150g Tine"]);
    expect(calls.bulk).toEqual([["7039610000318", "7038010009457", "7041110000019"]]);
    expect(res.chains).toEqual(["MENY_NO", "JOKER_NO", "ODA_NO"]);
    expect(res.items).toEqual([
      {
        key: "eggs",
        // From the bulk answer alone: no brand, picture or pages.
        product: { name: "Frokostegg Frittgående L 12stk Prior", brand: null, ean: "7039610000318", imageUrl: null },
        prices: [
          { chain: "MENY_NO", priceNok: 71.7, unitPriceLabel: "5.98 kr/stk", url: null },
          { chain: "JOKER_NO", priceNok: 74.9, unitPriceLabel: "6.24 kr/stk", url: null },
          { chain: "ODA_NO", priceNok: 65.5, unitPriceLabel: "79.88 kr/kg", url: null },
        ],
      },
      {
        key: "yog",
        // The search's Joker product (the best name), priced at every listed chain; Spar and
        // Bunnpris have prices too but aren't listed. Only Joker's page was in the search.
        product: { name: "Yoghurt Skogsbær 4x150g Tine", brand: "Tine", ean: "7038010009457", imageUrl: expect.stringMatching(/^https:/) },
        prices: [
          { chain: "MENY_NO", priceNok: 29.5, unitPriceLabel: "49.17 kr/kg", url: null },
          { chain: "JOKER_NO", priceNok: 19.9, unitPriceLabel: "33.17 kr/kg", url: expect.stringMatching(/^https:\/\/joker\.no\//) },
          { chain: "ODA_NO", priceNok: 26.5, unitPriceLabel: "44.17 kr/kg", url: null },
        ],
      },
      // No recent price anywhere: nothing known.
      { key: "stale", product: null, prices: [] },
    ]);
  });

  test("an EAN that fails the GS1 check counts as none: the name is matched, the EAN never reaches Kassalapp", async () => {
    await setRuntime({ grocery: { chains: ["MENY_NO", "JOKER_NO", "ODA_NO"] } });
    const { source, calls } = sampleSource();
    const res = await priceGroceryList(
      { ...deps, groceryPrices: source },
      tester,
      { entries: [
        { key: "zero", name: "Yoghurt Skogsbær 4x150g Tine", ean: "0000000000000" },
        { key: "typo", name: "", ean: "7038010009458" },
        { key: "len", name: "", ean: "123456789" },
        { key: "eggs", name: "", ean: "7039610000318" },
      ] },
      newGroceryPriceCaches(),
    );
    // One name search; nameless entries with a bad barcode search nothing.
    expect(calls.search).toEqual(["Yoghurt Skogsbær 4x150g Tine"]);
    expect(calls.bulk).toEqual([["7038010009457", "7039610000318"]]);
    expect(calls.bulk.flat()).not.toContain("0000000000000");
    expect(calls.bulk.flat()).not.toContain("7038010009458");
    expect(res.items.map((i) => [i.key, i.product?.ean ?? null])).toEqual([
      ["zero", "7038010009457"],
      ["typo", null],
      ["len", null],
      ["eggs", "7039610000318"],
    ]);
    expect(res.items[0].prices.map((p) => p.chain)).toEqual(["MENY_NO", "JOKER_NO", "ODA_NO"]);
    expect(res.items[2]).toEqual({ key: "len", product: null, prices: [] });

    // Only bad barcodes and no names: answered as not found, Kassalapp not called at all.
    const fresh = sampleSource();
    const none = await priceGroceryList({ ...deps, groceryPrices: fresh.source }, tester, { entries: [{ key: "a", name: "", ean: "00000000" }] }, newGroceryPriceCaches());
    expect(none.items).toEqual([{ key: "a", product: null, prices: [] }]);
    expect(fresh.calls).toEqual({ search: [], bulk: [] });
  });

  test("a matched product keeps the pages the search saw at listed chains", async () => {
    await setRuntime({ grocery: { chains: ["JOKER_NO", "BUNNPRIS"] } });
    const { source } = sampleSource();
    const res = await priceGroceryList({ ...deps, groceryPrices: source }, tester, { entries: [{ key: "y", name: "Yoghurt Skogsbær 4x150g Tine" }] }, newGroceryPriceCaches());
    expect(res.items[0].prices).toEqual([
      { chain: "JOKER_NO", priceNok: 19.9, unitPriceLabel: "33.17 kr/kg", url: expect.stringMatching(/^https:\/\/joker\.no\//) },
      { chain: "BUNNPRIS", priceNok: 29.9, unitPriceLabel: null, url: null },
    ]);
  });

  test("nothing found at a listed chain: product null, no bulk call; an empty chain list asks nothing", async () => {
    await setRuntime({ grocery: { chains: ["KIWI"] } });
    const { source, calls } = sampleSource();
    const res = await priceGroceryList({ ...deps, groceryPrices: source }, tester, { entries: [{ key: "y", name: "yoghurt" }] }, newGroceryPriceCaches());
    expect(res).toEqual({ chains: ["KIWI"], items: [{ key: "y", product: null, prices: [] }] });
    expect(calls.bulk).toEqual([]);

    await setRuntime({ grocery: { chains: [] } });
    deps.clock.advance(60 * 60_000); // past the config cache
    const none = await priceGroceryList({ ...makeDeps(), groceryPrices: source }, tester, { entries: [{ key: "y", name: "yoghurt" }] }, newGroceryPriceCaches());
    expect(none).toEqual({ chains: [], items: [{ key: "y", product: null, prices: [] }] });
    expect(calls.search).toEqual(["yoghurt"]);
  });

  test("caches matches for a week and prices for 6 hours", async () => {
    await setRuntime();
    const { source, calls } = sampleSource();
    const caches = newGroceryPriceCaches();
    const d = { ...deps, groceryPrices: source };
    const req = { entries: [{ key: "y", name: "Yoghurt Skogsbær 4x150g Tine" }, { key: "e", name: "", ean: "7039610000318" }] };
    const first = await priceGroceryList(d, tester, req, caches);
    const second = await priceGroceryList(d, tester, { entries: [{ key: "other", name: "yoghurt  skogsbær 4x150g TINE" }, { key: "e", name: "", ean: "7039610000318" }] }, caches);
    expect(calls.search).toHaveLength(1);
    expect(calls.bulk).toHaveLength(1);
    expect(second.items[0].prices).toEqual(first.items[0].prices);

    deps.clock.advance(GROCERY.priceCacheMs + 1);
    await priceGroceryList(d, tester, req, caches);
    expect(calls.search).toHaveLength(1);
    expect(calls.bulk).toEqual([["7038010009457", "7039610000318"], ["7038010009457", "7039610000318"]]);

    deps.clock.advance(GROCERY.matchCacheMs);
    await priceGroceryList(d, tester, req, caches);
    expect(calls.search).toHaveLength(2);

    // An EAN with no recent price is remembered too; only the new one is asked.
    await priceGroceryList(d, tester, { entries: [{ key: "s", name: "", ean: "7041110000019" }, { key: "e", name: "", ean: "7039610000318" }] }, caches);
    expect(calls.bulk.slice(-1)).toEqual([["7041110000019"]]);
    const asked = calls.bulk.length;
    await priceGroceryList(d, tester, { entries: [{ key: "s", name: "", ean: "7041110000019" }] }, caches);
    expect(calls.bulk).toHaveLength(asked);
  });

  test("maps the rate limit and an unreachable catalog", async () => {
    await setRuntime();
    const limited: GroceryPriceSource = {
      async searchProducts() { throw new CatalogRateLimitError(); },
      async pricesBulk() { return []; },
    };
    await expect(priceGroceryList({ ...deps, groceryPrices: limited }, tester, { entries: [{ key: "a", name: "melk" }] }, newGroceryPriceCaches()))
      .rejects.toMatchObject({ code: "resource-exhausted", details: { reason: "RATE_LIMITED" } });
    const down: GroceryPriceSource = {
      async searchProducts() { return []; },
      async pricesBulk() { throw new CatalogUnavailableError("down"); },
    };
    await expect(priceGroceryList({ ...deps, groceryPrices: down }, tester, { entries: [{ key: "a", name: "", ean: "7039610000318" }] }, newGroceryPriceCaches()))
      .rejects.toMatchObject({ code: "unavailable", details: { reason: "CATALOG_UNAVAILABLE" } });
    const { groceryPrices: _none, ...without } = { ...deps, groceryPrices: undefined };
    void _none;
    await expect(priceGroceryList(without, tester, { entries: [{ key: "a", name: "melk" }] }, newGroceryPriceCaches()))
      .rejects.toMatchObject({ code: "unavailable", details: { reason: "CATALOG_UNAVAILABLE" } });
  });

  test("the emulator fake: fixed prices, nothing, fail rate", async () => {
    await setRuntime();
    const fake = new EmulatorGroceryCatalog();
    const d = { ...deps, groceryPrices: fake };
    const res = await priceGroceryList(d, tester, { entries: [{ key: "m", name: "Melk" }, { key: "n", name: "nothing" }, { key: "z", name: "", ean: "0001234567895" }] }, newGroceryPriceCaches());
    expect(res.items[0].product?.name).toBe("Melk (Emulator)");
    expect(res.items[0].prices.map((p) => p.chain)).toEqual(
      ["MENY_NO", "SPAR_NO", "JOKER_NO", "BUNNPRIS", "ODA_NO"].filter((c) => !(c === "BUNNPRIS" && Number(res.items[0].product!.ean.slice(-1)) % 2 === 1)),
    );
    expect(res.items[0].prices.every((p) => p.url?.startsWith("https://"))).toBe(true);
    expect(res.items.slice(1)).toEqual([{ key: "n", product: null, prices: [] }, { key: "z", product: null, prices: [] }]);
    const again = await priceGroceryList(d, tester, { entries: [{ key: "m", name: "melk" }] }, newGroceryPriceCaches());
    expect(again.items[0].prices).toEqual(res.items[0].prices);
    await expect(priceGroceryList(d, tester, { entries: [{ key: "f", name: "fail rate" }] }, newGroceryPriceCaches())).rejects.toMatchObject({ code: "resource-exhausted" });
  });
});
