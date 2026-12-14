# Groceries: plan

Order the shopping list online, and recommend where to buy it. Norway first. Started 2026-12-12.
Steps 1–3 below are written (branch `grocery-order`); everything after follows the design, drawn on `src/pages/grocery.html` (proposals in `brief.md`, 12 Dec; (1) to (16) decided by the owner the same day, "Decided on the design" below; (17), the Norwegian wording, still a draft).

## Done

1. **Stores and countries** (`shared/.../grocery/`, iOS `Grocery/`, fixture `grocery_providers.json`, `iosApp/GroceryCheck/`): Norway, Meny and Oda; store search links for everyone.
   - **Links** (checked on the sites 2026-12-14): Meny's search is `https://meny.no/sok?query=<name>&expanded=products` (its Next.js page reads only `query`, so the old `?q=` showed an empty search; `expanded=products` opens the products tab, as its own search box does); Oda's is `https://oda.com/no/search/products/?q=<name>`. "Open" on a matched row goes, in order, to the shop's page for the product's EAN where the shop opens one that way (`productUrlTemplate`; Meny `https://meny.no/varer/p-<ean>`, only for a valid EAN-13 or EAN-8 with its check digit, because Kassalapp's Meny links resolve by their trailing number, which can be stale and open another product; Oda has none, its pages being by Oda's own ids), else Kassalapp's link for the product, else a search for the shopping list's own name (what the person wrote, never Kassalapp's product name). A row with no product searches its query (the list's name unless the person searched again). One rule: `GroceryOrderLine.openUrl` / `GroceryProvider.productUrl`, iOS the same names, fixture `productUrls` and `session` in `grocery_providers.json`.
2. **Remembered choice**: `AppSettings.groceryCountryCode` / `groceryProviderId` on both platforms, carried by backups.
3. **Catalog lookup on the server**: `searchGroceryCatalog` (Kassalapp, `KASSAL_API_KEY` in Secret Manager), only for accounts on the home-worker tester list (`acceptsGroceryCatalog` on `getBalance`). Store-filtered search, both price shapes, prices older than 30 days shown as unknown.

## Added by the owner (2026-12-12)

### A. Where to buy it: a recommendation

The shopping list gets a recommendation of how to split it between shops, delivery or not:

> The best is to buy milk, bread and eggs at Kiwi, and coffee and cheese at Meny. Dish soap wasn't found. Saved: 84,50 kr.

- **Shops are chains, never places**: Kiwi, Rema 1000, Coop (Extra, Prix, Mega, Obs), Meny, Spar, Joker, Bunnpris, Oda... (only some publish current prices today: "Open questions" below). The app has no location (CLAUDE.md "No location"), so nothing near the person is looked up or implied; the person ticks the chains they shop at.
- **Prices**: Kassalapp. A barcode lookup gives one product's price in every chain at once, so a list entry is matched to a product (by its barcode when the pantry has one, else by name), then priced in every chain. Only fresh prices (30 days) count; a chain with no fresh price for an entry doesn't get that entry. Online prices may differ from the shelf price: say so once, plainly.
- **The split**: the cheapest assignment using at most N shops (the person picks 1, 2 or 3; default 2), every entry going to the cheapest of the chosen shops that has it. Small enough to try every combination of chains.
- **Saved**: against buying everything that was priced at the cheapest single one of the person's shops that has all of it; shown only above zero and only when the plan uses 2 or more shops (simplified by the owner, C.7 below).
- **Not priced**: entries no chosen chain has a recent price for (not found or too old), one group of names only (C.9 below).
- **Same product or a like one**: first version compares the same product (same barcode) across chains. A cheaper like product (a store brand) is a later, separate decision.
- **Who gets it**: only accounts on the tester list, like the catalog (the free Kassalapp key allows 60 calls a minute). Everyone else sees nothing of it. Opening it to everyone needs a paid key and the privacy changes (below).
- **Server**: a new callable (or `searchGroceryCatalog` extended) that takes the list's names / barcodes and the chosen chains and returns per-entry prices per chain; the split itself is a pure rule on the phone (shared Kotlin + Swift port, one fixture), so changing shops or N re-plans without calls.

### B. Design first

No app UI is written until the screens are designed and the owner has approved them: a new page `docs/design/src/pages/grocery.html` in the design system (`docs/design/src/CONVENTIONS.md`), covering the shopping list's entry point, the recommendation, ordering online from one shop, the Settings card, and their states (tester / not, loading, nothing found, rate limited, offline, stale prices, one shop vs several). Decisions go to `docs/design/brief.md` as "Proposed, awaiting the owner".

### C. Decided on the design (2026-12-12)

The owner decided proposals (1) to (16) of the design (`brief.md`, 12 Dec, same numbers); (17), the Norwegian wording, is a draft awaiting him and a translator.

1. **Chains without recent prices are not shown at all**: not in the chain lists, Settings, the recommendation, a row's prices, the empty states or the notes; no disabled rows, no text about them. Which chains count is the server's answer, never a list fixed in the app (below, "Which chains"). A ticked chain that drops off stays in the setting, neither shown nor priced, and is ticked again if it comes back; with none left, Where to buy it opens on the chain list.
2. **A second or third shop only when it saves at least 10 kr** over the best with fewer; a tie goes to the shop that already has more of the list.
3. **Every row shows its matched product**; a tap shows that product's price at every chain with recent prices (the person's shops first), "Not this product" (remembered on the phone for that name) and "Leave it out" (this visit).
4. **The way in is a "Shopping" card under the add field**, not a floating button; hidden while the list is empty or no country is set.
5. **"Where to buy it" is a pushed screen.**
6. **The headline** (left to us): names as written on the list, up to 3 a shop then "and N more"; every entry not priced is one clause, "Oppvaskmiddel wasn't found." / "Oppvaskmiddel and Tannkrem weren't found." / up to 3 names then "and N more weren't found", never a separate "has no recent price" clause; one live region, announced once when pricing ends.
7. **Saved is one short line** (the owner: "make it simpler"): "Saved 13,80 kr compared with buying it all at Joker." Baseline: the cheapest single one of the person's shops that has a price for every priced item; Saved = its total − the plan's total. Shown only when the plan uses 2 or more shops, a baseline shop exists and the saving is above zero; otherwise no Saved line at all (no partial-baseline variant, no "Total at N shops" line).
8. **"At most 1 / 2 / 3 shops"**, default 2, remembered; it and the chains re-plan on the phone without a call.
9. **"Not priced" is enough**: one group listing the names only, whether not found or without a recent price; no reason per row, nothing to tap into; never in a total.
10. **Oda is "Delivery only"**; the note says its delivery fee isn't included.
11. **Money is "13,80 kr" in every app language**, for now.
12. **Ordering online** is a sheet of one shop's part or of the whole list: Open per row (the product page in the browser), "Opened", "Open next", an estimated total, and **"Remove N ordered items"**, which counts and removes only rows opened in the shop and isn't shown while none is (an unopened row may not have been bought), with Undo; it says the app can't fill the basket. Done in code: `GroceryOrderSession.removableEntryIds()` (and the Swift port) returns the opened rows only, empty when none; fixture `grocery_providers.json`.
13. **Not a tester**: only "Order online at Meny" as search links; calls nothing, creates no account.
14. **Settings**: a "Shopping" card in Your kitchen after Staples (Country, Online shop, for testers "Chains I shop at" and a line that it is a test); the chains are a new setting beside country and shop.
15. **First use asks "Which shops do you use?"** in place, never guessing.
16. **Progress in batches of 5**; offline and a server failure are screen errors with Try again; Kassalapp's limit is a callout that keeps what was priced; nothing is kept between visits (the server caches prices 6 hours).

## Next, after the design is approved

4. Clients for the server calls (Android `RecipeFirebase` route, iOS `RecipeCredits`), the flag cleared on sign-out and account deletion; no account is ever created for this.
5. `PantryStateHolder` / `NativePantryViewModel` state and actions; the split rule (shared + Swift + fixture).
6. Screens as designed, strings in all eight languages, screenshot baselines.
7. Spar (`SPAR_NO`) in the online-order stores.
8. CLAUDE.md section.

## Before anyone but the tester list

Paid Kassalapp key; privacy policy (`docs/privacy-policy-changes.md`, bestbefore-privacy, eight languages), `store-listing/google-play/data-safety.csv`, `docs/app-privacy-apple.md`: shopping list names and barcodes go to our server and to Kassalapp.

## Open questions

Answered 2026-12-12 from Kassalapp's API page (https://kassal.app/api) and 12 live calls with the tester key (6 of them refused as malformed, 422, and so wasted: `unique` takes `1`, not `true`).

- **Bulk price lookup: yes.** `POST /api/v1/products/prices-bulk`, body `{ "eans": [...], "days": 30, "aggregation": "min" }`, at most 100 EANs a call and `days` at most 90 on the free key (365 on a paid one). Per EAN it returns `name`, `weight`, `weight_unit`, `stores` (each `store` code, `name`, `current_price` **as a string** ("74.90"), `current_unit_price`, `current_unit_price_unit`, `last_checked`) and a day-by-day `price_history`. Two things measured: a chain with no price inside `days` is **left out of `stores`** (eggs: Kiwi has a price from 2023-04-13 on the EAN endpoint and is absent from the bulk reply), and a product with no store priced inside `days` is left out of the reply altogether (Q Lettmelk 1,75 l, 7041110000014, which Meny's search lists). So `days: 30` does the 30-day rule upstream. Of 100 EANs asked, 9 came back (`meta.found_products`); 91 were guesses that don't exist.
  So pricing a list is one call per 100 entries. Matching a name to a product still takes one search per entry that has no barcode (`GET /products?search=`), so a list of n entries costs about n + 1 calls (entries with a barcode from the pantry cost nothing to match).
- **Limits: 60 calls a minute *and* 10,000 a month** on the free ("Hobby") key, which is also **not for commercial use**. The monthly quota is the tighter one: 10 testers pricing a 20-entry list twice a day is about 12,600 calls a month. The server caches: a name's match for a week, prices for 6 hours (Kassalapp's own advice; its prices update once a day from about 09:00). The paid key ("Bedrift", 750 kr a month excl. VAT) has no limits and is needed before anyone but the testers, for the commercial-use clause as much as the quota.
- **`/physical-stores`**: single shops (address, position, opening hours, phone, chain `group`), searchable by text, chain, or `lat` / `lng` / `km`. Not used: the app has no location, and the recommendation is by chain. It could later let someone pick "their" Meny by name, which nothing here needs.
- **Price comparison endpoints**: `GET /products/ean/{ean}` (one product in every chain, with each chain's last price and its date, stale ones included) and `GET /products/find-by-url/compare` (other chains' prices for a store's product URL). The bulk call replaces both for the recommendation.
- **Which chains have fresh prices (≤ 30 days), measured 2026-12-12** on 6 everyday products found (Prior eggs 12, Tine Kulturmelk 1 l, Tine Helmelk 1 l, Tine Yoghurt skogsbær 4×150 g, Tine Norvegia skivet 150 g, Tine Hel Tinemelk ½ l), every price dated today:

  | Chain (code) | Fresh prices |
  | --- | --- |
  | Meny (`MENY_NO`) | 6 of 6 |
  | Spar (`SPAR_NO`) | 6 of 6 |
  | Oda (`ODA_NO`) | 6 of 6 (plus Tine lett økologisk, which only Oda had) |
  | Joker (`JOKER_NO`) | 5 of 6 |
  | Bunnpris (`BUNNPRIS`) | 4 of 6 |
  | Engrossnett (`ENGROSSNETT_NO`, wholesale) | 1 of 6 |
  | Kiwi (`KIWI`) | 0: its egg price is from 2023-04-13 |
  | Rema 1000, Coop (Extra, Prix, Mega, Obs) | 0: not in any of the 6 replies; Coop's products in name searches carry 2024-05-05 prices |

  Kassalapp's own page warns that Rema 1000, Kiwi and Coop "may show old last-known prices". Search spells product names differently from barcodes (the fixture's "Lettmelk 0,5l Tine", 7038010000737, comes back from the bulk call as "Kulturmelk 1000g Tine"), so a name match is shown to the person, never assumed.

### What this changes in the plan

- **Which chains (decided 12 Dec: only those with recent prices, the rest not shown at all; the server says which):** the server returns `groceryChains` (chain codes in display order) beside `acceptsGroceryCatalog` on `getBalance`, the call testers already make; the list is one Firestore value, `config/runtime.grocery.chains`, set by the owner with `npm run admin` (no deploy, no app release), starting from the measured five: Meny, Spar, Joker, Bunnpris, Oda. The phone keeps the last answer; a ticked chain that drops off it stays in the setting but is neither shown nor priced, and is ticked again if it comes back; with none of the person's chains left, Where to buy it opens on the chain list as at first use. `priceGroceryList` refuses a chain not on the list and never returns its prices. A weekly job that re-measures the list (a few known EANs through `prices-bulk`) can replace the hand-set value later; not needed for the testers. Engrossnett (wholesale) is never on it.
- The owner's sample sentence names a chain without recent prices; with today's data it would read e.g. "The best is to buy helmelk, egg, Norvegia and 2 more at Meny, and yoghurt at Joker." Meny, Spar and Joker are all NorgesGruppen and differ by a few kroner, so savings will often be small; Oda (delivery only) is usually cheapest on dairy, and its delivery fee is not in any price.
- **Server (proposed)**: the new callable (`priceGroceryList`) matches entries without a barcode by search (cached), then prices every matched EAN with one `prices-bulk` call at `days: 30` and returns, per entry, the matched product and a price per chain; it never returns a stale price. It answers in batches of at most 10 entries per call so the phone can show progress and a long list never holds one call past its timeout.
- **Not yet known**: how often a typed name ("melk") matches the product the person means. The design shows each match and lets the person change it before trusting a total.
