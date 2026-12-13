import { readFileSync } from "node:fs";
import { join } from "node:path";
import { HttpsError } from "firebase-functions/v2/https";
import { getBalance } from "../src/core/account";
import { CatalogSearchCache, searchGroceryCatalog } from "../src/core/groceryCatalog";
import { isListedTester } from "../src/core/homeWorker";
import { KassalCatalogSearcher, kassalUnitPriceLabel, parseKassalProducts } from "../src/adapters/kassal";
import { CatalogRateLimitError, type GroceryCatalogSearcher } from "../src/ports";
import { DEFAULT_COSTS, HOME_WORKER } from "../src/constants";
import { db, makeDeps, resetEmulators, type TestDeps } from "./helpers";

let deps: TestDeps;

beforeEach(async () => {
  await resetEmulators();
  deps = makeDeps();
});

async function setTesters(opts: { testers?: string[]; emails?: string[]; enabled?: boolean; url?: string }) {
  await db.collection("config").doc("runtime").set({
    homeWorker: {
      enabled: opts.enabled ?? false,
      url: opts.url ?? "",
      testers: opts.testers ?? [],
      emails: opts.emails ?? [],
      waitMs: HOME_WORKER.waitMs,
    },
  });
}

describe("isListedTester & getBalance capability gating", () => {
  test("matches uid or verified email regardless of homeWorker enabled/url", () => {
    const config = {
      homeWorker: {
        enabled: false,
        url: "",
        testers: ["tester-uid-1"],
        emails: ["owner@example.com"],
        waitMs: HOME_WORKER.waitMs,
      },
    };
    expect(isListedTester(config, { uid: "tester-uid-1" })).toBe("uid");
    expect(isListedTester(config, { uid: "other", verifiedEmail: "OWNER@example.com" })).toBe("email");
    expect(isListedTester(config, { uid: "other", verifiedEmail: null })).toBeNull();
    expect(isListedTester(config, { uid: "other", verifiedEmail: "stranger@example.com" })).toBeNull();
  });

  test("getBalance sets acceptsGroceryCatalog only for listed testers", async () => {
    await setTesters({ testers: ["uid-1"], emails: ["tester@example.com"], enabled: false, url: "" });

    const nonTester = await getBalance(deps, {
      uid: "stranger",
      signInProvider: "google.com",
      authTime: 1000,
      appId: null,
      profileClaims: false,
      providers: ["google.com"],
      issuedAt: 1000,
      verifiedEmail: "other@example.com",
    });
    expect(nonTester.acceptsGroceryCatalog).toBeUndefined();

    const byUid = await getBalance(deps, {
      uid: "uid-1",
      signInProvider: "anonymous",
      authTime: 1000,
      appId: null,
      profileClaims: false,
      providers: [],
      issuedAt: 1000,
      verifiedEmail: null,
    });
    expect(byUid.acceptsGroceryCatalog).toBe(true);
    expect(byUid.costs).toEqual(DEFAULT_COSTS);

    const byEmail = await getBalance(deps, {
      uid: "another-uid",
      signInProvider: "google.com",
      authTime: 1000,
      appId: null,
      profileClaims: false,
      providers: ["google.com"],
      issuedAt: 1000,
      verifiedEmail: "tester@example.com",
    });
    expect(byEmail.acceptsGroceryCatalog).toBe(true);
  });
});

describe("searchGroceryCatalog", () => {
  test("refuses callers not on the tester list before touching upstream", async () => {
    await setTesters({ testers: ["uid-1"] });
    let calls = 0;
    const groceryCatalog: GroceryCatalogSearcher = {
      async search() {
        calls++;
        return [];
      },
    };

    await expect(
      searchGroceryCatalog(
        { ...deps, groceryCatalog },
        { uid: "stranger", signInProvider: "anonymous", authTime: 1, appId: null, profileClaims: false, providers: [], issuedAt: 1 },
        { query: "melk", chainCode: "MENY_NO" },
        new CatalogSearchCache(),
      ),
    ).rejects.toMatchObject({ code: "permission-denied" });
    expect(calls).toBe(0);
  });

  test("searches for listed testers and caches results within TTL", async () => {
    await setTesters({ emails: ["tester@example.com"] });
    let calls = 0;
    const groceryCatalog: GroceryCatalogSearcher = {
      async search(req) {
        calls++;
        expect(req.nowMs).toBe(deps.now());
        return [
          {
            id: "1",
            name: `${req.query} Tine`,
            brand: "Tine",
            ean: "7038010001239",
            imageUrl: "https://bilder.ngdata.no/melk.jpg",
            priceNok: 24.9,
            unitPriceLabel: "24.90 kr/l",
            url: "https://meny.no/varer/melk",
          },
        ];
      },
    };
    const cache = new CatalogSearchCache();
    const caller = {
      uid: "u-email",
      signInProvider: "google.com",
      authTime: 1,
      appId: null,
      profileClaims: false,
      providers: ["google.com"],
      issuedAt: 1,
      verifiedEmail: "TESTER@example.com",
    };

    const first = await searchGroceryCatalog({ ...deps, groceryCatalog }, caller, { query: "Melk", chainCode: "MENY_NO" }, cache);
    const second = await searchGroceryCatalog({ ...deps, groceryCatalog }, caller, { query: "melk", chainCode: "MENY_NO" }, cache);
    expect(calls).toBe(1);
    expect(first).toEqual(second);
    expect(first.candidates).toHaveLength(1);

    // Advance past 15-minute TTL.
    deps.clock.advance(16 * 60_000);
    await searchGroceryCatalog({ ...deps, groceryCatalog }, caller, { query: "melk", chainCode: "MENY_NO" }, cache);
    expect(calls).toBe(2);
  });

  test("validates chainCode, ean, and query, and maps 429 rate limit", async () => {
    await setTesters({ testers: ["uid-1"] });
    const caller = { uid: "uid-1", signInProvider: "anonymous", authTime: 1, appId: null, profileClaims: false, providers: [], issuedAt: 1 };
    const groceryCatalog: GroceryCatalogSearcher = {
      async search() {
        throw new CatalogRateLimitError();
      },
    };
    const d = { ...deps, groceryCatalog };

    await expect(searchGroceryCatalog(d, caller, { query: "melk", chainCode: "UNKNOWN" }, new CatalogSearchCache())).rejects.toBeInstanceOf(HttpsError);
    await expect(searchGroceryCatalog(d, caller, { ean: "abc", chainCode: "ODA_NO" }, new CatalogSearchCache())).rejects.toMatchObject({ code: "invalid-argument" });
    await expect(searchGroceryCatalog(d, caller, { chainCode: "ODA_NO" }, new CatalogSearchCache())).rejects.toMatchObject({ code: "invalid-argument" });
    await expect(searchGroceryCatalog(d, caller, { query: "melk", chainCode: "ODA_NO" }, new CatalogSearchCache())).rejects.toMatchObject({ code: "resource-exhausted" });
  });
});

describe("searchGroceryCatalog and the GS1 check", () => {
  const caller = { uid: "uid-1", signInProvider: "anonymous", authTime: 1, appId: null, profileClaims: false, providers: [], issuedAt: 1 };

  test("an ean that fails the check is dropped: the query alone is searched, or nothing is asked", async () => {
    await setTesters({ testers: ["uid-1"] });
    const seen: { ean?: string; query?: string }[] = [];
    const groceryCatalog: GroceryCatalogSearcher = {
      async search(req) {
        seen.push({ ean: req.ean, query: req.query });
        return [
          { id: "1", name: "Melk", brand: null, ean: "0000000000000", imageUrl: null, priceNok: 20, unitPriceLabel: null, url: "https://meny.no/a" },
          { id: "2", name: "Melk 2", brand: null, ean: "7038010001230", imageUrl: null, priceNok: 21, unitPriceLabel: null, url: "https://meny.no/b" },
          { id: "3", name: "Melk 3", brand: null, ean: "7038010001239", imageUrl: null, priceNok: 22, unitPriceLabel: null, url: "https://meny.no/c" },
        ];
      },
    };
    const d = { ...deps, groceryCatalog };

    // With a query: searched by name, the bad barcode never sent; placeholder and wrong-check
    // barcodes in the answer come back as null, the products kept.
    for (const ean of ["0000000000000", "7038010001230", "123456789"]) {
      const res = await searchGroceryCatalog(d, caller, { ean, query: "melk", chainCode: "MENY_NO" }, new CatalogSearchCache());
      expect(res.candidates.map((c) => c.ean)).toEqual([null, null, "7038010001239"]);
    }
    expect(seen).toEqual([{ query: "melk" }, { query: "melk" }, { query: "melk" }]);

    // Without a query: no candidates, not refused, Kassalapp not called.
    expect(await searchGroceryCatalog(d, caller, { ean: "00000000", chainCode: "ODA_NO" }, new CatalogSearchCache())).toEqual({ candidates: [] });
    expect(seen).toHaveLength(3);

    // A valid barcode is looked up as before.
    await searchGroceryCatalog(d, caller, { ean: "7038010001239", chainCode: "ODA_NO" }, new CatalogSearchCache());
    expect(seen[3]).toEqual({ ean: "7038010001239", query: undefined });
  });
});

describe("KassalCatalogSearcher & parseKassalProducts", () => {
  const NOW = Date.parse("2026-12-12T12:00:00Z");
  const fixture = (name: string): unknown => JSON.parse(readFileSync(join(__dirname, "fixtures", name), "utf8"));
  const searchReply = fixture("kassal-search-meny.json");
  const eanReply = fixture("kassal-ean.json");

  test("parses a store-filtered search reply: unit labels, staleness, unknown units", () => {
    expect(parseKassalProducts(searchReply, "MENY_NO", NOW)).toEqual([
      {
        id: "25101",
        name: "Lettmelk 1% 1,75l Q",
        brand: "Q-meieriene",
        // Its check digit is wrong (…0019 would be right): listed, but without a barcode.
        ean: null,
        imageUrl: "https://bilder.ngdata.no/7041110000014/meny/large.jpg",
        priceNok: 34.9,
        unitPriceLabel: "19.94 kr/l",
        url: "https://meny.no/varer/meieri-egg/melk/lettmelk/lettmelk-1-175l-q-7041110000014",
      },
      {
        id: "25102",
        name: "Egg 12stk Prior",
        brand: "Prior",
        ean: "7039610000318",
        imageUrl: "https://bilder.ngdata.no/7039610000318/meny/large.jpg",
        priceNok: 49.9,
        unitPriceLabel: "4.16 kr/stk",
        url: "https://meny.no/varer/meieri-egg/egg/egg-12stk-prior-7039610000318",
      },
      {
        // updated_at 2024: kept, price unknown.
        id: "25103",
        name: "Lettmelk 0,5l Tine",
        brand: "Tine",
        ean: "7038010000737",
        imageUrl: "https://bilder.ngdata.no/7038010000737/meny/large.jpg",
        priceNok: null,
        unitPriceLabel: null,
        url: "https://meny.no/varer/meieri-egg/melk/lettmelk/lettmelk-05l-tine-7038010000737",
      },
      {
        // weight_unit "pk": a price but no unit label.
        id: "25104",
        name: "Lettmelk Laktosefri 6x1l Tine",
        brand: "Tine",
        ean: "7038010053122",
        imageUrl: null,
        priceNok: 159,
        unitPriceLabel: null,
        url: "https://meny.no/varer/meieri-egg/melk/lettmelk/lettmelk-laktosefri-6x1l-tine-7038010053122",
      },
    ]);
    // The client-side store filter stays as a safety net.
    expect(parseKassalProducts(searchReply, "ODA_NO", NOW)).toEqual([]);
  });

  test("parses an EAN reply: object prices, the reply's ean, the chosen store only", () => {
    expect(parseKassalProducts(eanReply, "MENY_NO", NOW)).toEqual([
      {
        id: "25596",
        name: "Yoghurt Skogsbær 4x150g Tine",
        brand: "Tine",
        ean: "7038010009457",
        imageUrl: "https://bilder.ngdata.no/7038010009457/meny/large.jpg",
        priceNok: 29.5,
        unitPriceLabel: "49.17 kr/kg",
        url: "https://meny.no/Varer/meieri-egg/yoghurter/yoghurt/yoghurt-skogsbaer-7038010009457",
      },
    ]);
    expect(parseKassalProducts(eanReply, "ODA_NO", NOW)).toMatchObject([
      { id: "32662", ean: "7038010009457", priceNok: 26.5, unitPriceLabel: "44.17 kr/kg", url: "https://oda.com/no/products/76-tine-yoghurt-skogsbaer-4x150g/" },
    ]);
  });

  test("a price goes stale 30 days after its date, by the given clock", () => {
    const priceDate = Date.parse("2026-12-12T08:00:29Z");
    const at = (ms: number) => parseKassalProducts(eanReply, "MENY_NO", ms)[0];
    expect(at(priceDate + 30 * 86_400_000)).toMatchObject({ priceNok: 29.5, unitPriceLabel: "49.17 kr/kg" });
    expect(at(priceDate + 30 * 86_400_000 + 1)).toMatchObject({ priceNok: null, unitPriceLabel: null });
    // No date at all: the price is kept.
    const undated = { data: [{ id: 1, name: "Melk", url: "https://meny.no/1", current_price: 20, current_unit_price: 20, weight_unit: "L", store: { code: "MENY_NO" } }] };
    expect(parseKassalProducts(undated, "MENY_NO", NOW)).toMatchObject([{ priceNok: 20, unitPriceLabel: "20.00 kr/l" }]);
  });

  test("unit labels by weight_unit", () => {
    expect(kassalUnitPriceLabel(19.94, "ml")).toBe("19.94 kr/l");
    expect(kassalUnitPriceLabel(31.9, "l")).toBe("31.90 kr/l");
    expect(kassalUnitPriceLabel(49.17, "g")).toBe("49.17 kr/kg");
    expect(kassalUnitPriceLabel(44.17, "kg")).toBe("44.17 kr/kg");
    expect(kassalUnitPriceLabel(4.16, "stk")).toBe("4.16 kr/stk");
    expect(kassalUnitPriceLabel(4.16, "pcs")).toBe("4.16 kr/stk");
    expect(kassalUnitPriceLabel(26.5, "pk")).toBeNull();
    expect(kassalUnitPriceLabel(26.5, null)).toBeNull();
    expect(kassalUnitPriceLabel(null, "l")).toBeNull();
  });

  test("searches with the store filter, and falls back from an EAN the store lacks", async () => {
    const requestedUrls: string[] = [];
    const searcher = new KassalCatalogSearcher(
      () => "test-key",
      async (input) => {
        const url = String(input);
        requestedUrls.push(url);
        if (url.includes("/products/ean/")) return new Response(JSON.stringify(eanReply), { status: 200 });
        return new Response(JSON.stringify(searchReply), { status: 200 });
      },
    );

    // The barcode has an Oda product: answered from the EAN lookup alone, no search.
    const oda = await searcher.search({ ean: "7038010009457", query: "Yoghurt", chainCode: "ODA_NO", nowMs: NOW });
    expect(requestedUrls).toEqual(["https://kassal.app/api/v1/products/ean/7038010009457"]);
    expect(oda.map((c) => c.id)).toEqual(["32662"]);

    requestedUrls.length = 0;
    const meny = await searcher.search({ ean: "7038010009457", query: "Lett melk", chainCode: "MENY_NO", nowMs: NOW });
    expect(requestedUrls).toHaveLength(1);
    expect(meny.map((c) => c.id)).toEqual(["25596"]);

    // A barcode with no Meny product: Meny's search, with the store filter.
    const noMenyEan = { data: { ean: "7038010009457", products: (eanReply as { data: { products: unknown[] } }).data.products.slice(1) } };
    const fallback = new KassalCatalogSearcher(
      () => "test-key",
      async (input) => {
        const url = String(input);
        requestedUrls.push(url);
        return new Response(JSON.stringify(url.includes("/products/ean/") ? noMenyEan : searchReply), { status: 200 });
      },
    );
    requestedUrls.length = 0;
    const results = await fallback.search({ ean: "7038010009457", query: "Lett melk", chainCode: "MENY_NO", nowMs: NOW });
    expect(requestedUrls).toHaveLength(2);
    const searchUrl = new URL(requestedUrls[1]);
    expect(searchUrl.pathname).toBe("/api/v1/products");
    expect(searchUrl.searchParams.get("search")).toBe("Lett melk");
    expect(searchUrl.searchParams.get("store")).toBe("MENY_NO");
    expect(searchUrl.searchParams.get("size")).toBe("10");
    expect(results.map((c) => c.id)).toEqual(["25101", "25102", "25103", "25104"]);
  });

  test("maps 429 to the rate limit and 404 to nothing", async () => {
    const limited = new KassalCatalogSearcher(() => "k", async () => new Response("", { status: 429 }));
    await expect(limited.search({ query: "melk", chainCode: "ODA_NO", nowMs: NOW })).rejects.toBeInstanceOf(CatalogRateLimitError);
    const missing = new KassalCatalogSearcher(() => "k", async () => new Response("", { status: 404 }));
    expect(await missing.search({ ean: "7038010009457", chainCode: "ODA_NO", nowMs: NOW })).toEqual([]);
  });
});
