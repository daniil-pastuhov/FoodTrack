// The receiver's rules (receiver-core.js) fed the messages of the senders' table,
// shared/src/androidHostTest/fixtures/recipe_cast_wire.json. Run: node --test cast-receiver/test/
import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { dirname, join } from "node:path";
import { createReceiverCore, PICTURE_PART_CHARS, PICTURE_WAIT_MS, VERSIONS, NAMESPACE } from "../receiver-core.js";

const here = dirname(fileURLToPath(import.meta.url));
const fixture = JSON.parse(readFileSync(join(here, "../../shared/src/androidHostTest/fixtures/recipe_cast_wire.json"), "utf8"));
const deckCase = (name) => fixture.decks.find((c) => c.name.startsWith(name));

/** A core with a fake clock and fake URLs that remember the bytes they were made from. */
function harness() {
  let time = 0;
  const urls = new Map();
  const revoked = [];
  let n = 0;
  const core = createReceiverCore({
    makeUrl: (bytes, type) => { const url = "blob:" + (++n); urls.set(url, { bytes, type }); return url; },
    revokeUrl: (url) => revoked.push(url),
    now: () => time,
  });
  return { core, urls, revoked, advance: (ms) => { time += ms; } };
}

const bytesOf = (count) => Uint8Array.from({ length: count }, (_, i) => (i * 7 + 3) % 256);
const base64 = (bytes) => Buffer.from(bytes).toString("base64");
function pictureMessages(deck, id, bytes) {
  const data = base64(bytes);
  const parts = Math.max(1, Math.ceil(data.length / PICTURE_PART_CHARS));
  return Array.from({ length: parts }, (_, part) => ({ v: 1, t: "picture", deck, id, type: "image/jpeg", bytes: bytes.length, part, parts, data: data.slice(part * PICTURE_PART_CHARS, (part + 1) * PICTURE_PART_CHARS) }));
}

test("the constants are the senders'", () => {
  assert.equal(NAMESPACE, fixture.constants.namespace);
  assert.deepEqual(VERSIONS, [fixture.constants.protocolVersion]);
  assert.equal(PICTURE_PART_CHARS, fixture.constants.picturePartChars);
});

test("waiting until a deck comes; a sender is told the versions", () => {
  const { core } = harness();
  assert.deepEqual(core.view(), { screen: "waiting", theme: "light" });
  assert.deepEqual(core.hello(), { v: 1, t: "ready", versions: [1] });
});

test("every deck in the table draws its page", () => {
  for (const c of fixture.decks.filter((d) => d.expect)) {
    const { core } = harness();
    for (const m of c.expect) assert.deepEqual(core.handle(m), [], c.name);
    const deck = c.expect[0];
    const v = core.view();
    assert.equal(v.theme, c.dark ? "dark" : "light", c.name);
    assert.equal(v.title, deck.title, c.name);
    if (deck.page === 0) {
      assert.equal(v.screen, "overview", c.name);
      assert.equal(v.ingredients.length, deck.overview.count, c.name);
      assert.equal(v.more, deck.overview.more, c.name);
      assert.equal(v.hint, deck.stepCount > 0 ? deck.labels.hint : null, c.name);
      assert.equal(v.facts, deck.facts.join(" · "), c.name);
    } else {
      assert.equal(v.screen, "step", c.name);
      const step = deck.steps[deck.page - 1];
      assert.equal(v.label, step.label, c.name);
      assert.equal(v.text, step.text, c.name);
      assert.equal(v.number, deck.numbered ? deck.page : null, c.name);
      assert.equal(v.ingredients.length, deck.side.count, c.name);
      assert.deepEqual(v.tip, step.tip ? { label: deck.labels.tip, text: step.tip } : null, c.name);
    }
  }
});

test("an overview with nothing but a title shows the start of the first page", () => {
  const own = deckCase("the person's own text").expect[0];
  const plain = { ...own, page: 0, ingredients: [], overview: { count: 0, more: null }, side: { count: 0, more: null }, picture: null,
    stepCount: 1, steps: [{ label: "Step 1 of 1", text: "My test recipe\ncook water\nadd lemon\nmix all", picture: null, tip: null }] };
  const { core } = harness();
  core.handle(plain);
  assert.equal(core.view().preview, "My test recipe\ncook water\nadd lemon\nmix all");
  // Anything else on the overview and there is no preview.
  const { core: other } = harness();
  other.handle({ ...own, page: 0 });
  assert.equal(other.view().preview, null);
  const { core: withItems } = harness();
  withItems.handle({ ...plain, ingredients: own.ingredients, overview: own.overview });
  assert.equal(withItems.view().preview, null);
});

test("the overview: one column beside a picture still arriving, two once it won't come", () => {
  const { core } = harness();
  const deck = deckCase("overview with the AI dish picture").expect[0];
  core.handle(deck);
  let v = core.view();
  assert.deepEqual(v.picture, { id: "dish", url: null, caption: deck.picture.caption });
  assert.equal(v.columns, 1);
  core.handle({ v: 1, t: "noPicture", deck: "r1", id: "dish" });
  v = core.view();
  assert.equal(v.picture, null);
  assert.equal(v.columns, 2);
});

test("a picture's parts become one picture, in any order, and only with every byte", () => {
  for (const c of fixture.pictures) {
    const { core, urls } = harness();
    core.handle(deckCase("overview with the AI dish picture").expect[0]);
    const id = c.id === "dish" ? "dish" : "step-4";
    const bytes = bytesOf(c.bytes);
    const messages = c.expect ? c.expect : pictureMessages("r1", id, bytes);
    for (const m of [...messages].reverse()) core.handle(m);
    if (id !== "dish") core.handle({ v: 1, t: "page", deck: "r1", page: 5 });
    const v = core.view();
    assert.ok(v.picture && v.picture.url, c.name);
    assert.deepEqual(urls.get(v.picture.url).bytes, bytes, c.name);
    assert.equal(urls.get(v.picture.url).type, "image/jpeg", c.name);
  }
});

test("a picture that doesn't add up is given up", () => {
  const deck = deckCase("overview with the AI dish picture").expect[0];
  const cases = {
    "wrong size": (m) => ({ ...m, bytes: m.bytes + 1 }),
    "not a picture type": (m) => ({ ...m, type: "text/html" }),
    "too large": (m) => ({ ...m, bytes: 100001 }),
    "bad base64": (m) => ({ ...m, data: "!!!!" }),
    "part out of range": (m) => ({ ...m, part: 7 }),
  };
  for (const [name, spoil] of Object.entries(cases)) {
    const { core } = harness();
    core.handle(deck);
    for (const m of pictureMessages("r1", "dish", bytesOf(300))) core.handle(spoil(m));
    assert.equal(core.view().picture, null, name);
  }
  const { core } = harness();
  core.handle(deck);
  core.handle(pictureMessages("r1", "elsewhere", bytesOf(300))[0]);
  assert.deepEqual(core.view().picture, { id: "dish", url: null, caption: deck.picture.caption }, "an id the deck doesn't name is ignored");
});

test("a picture that stops arriving is given up after the wait", () => {
  const { core, advance } = harness();
  core.handle(deckCase("overview with the AI dish picture").expect[0]);
  const parts = pictureMessages("r1", "dish", bytesOf(100000));
  core.handle(parts[0]);
  advance(PICTURE_WAIT_MS - 1);
  assert.equal(core.tick(), false);
  advance(1);
  assert.equal(core.tick(), true);
  assert.equal(core.view().picture, null);
  core.handle(parts[1]);
  assert.equal(core.view().picture, null, "parts after giving up change nothing");
});

test("the total budget: no fourth 100,000-byte picture", () => {
  const { core } = harness();
  const deck = structuredClone(deckCase("overview with the AI dish picture").expect[0]);
  deck.steps.forEach((s, i) => { s.picture = { id: "step-" + i, caption: "AI" }; });
  core.handle(deck);
  for (const id of ["dish", "step-0", "step-1", "step-2"]) for (const m of pictureMessages("r1", id, bytesOf(100000))) core.handle(m);
  core.handle({ v: 1, t: "page", deck: "r1", page: 3 });
  assert.equal(core.view().picture, null);
  core.handle({ v: 1, t: "page", deck: "r1", page: 2 });
  assert.ok(core.view().picture.url);
});

test("the same deck again keeps its pictures; a new one lets them go", () => {
  const { core, revoked } = harness();
  const deck = deckCase("overview with the AI dish picture").expect[0];
  core.handle(deck);
  for (const m of pictureMessages("r1", "dish", bytesOf(300))) core.handle(m);
  const url = core.view().picture.url;
  core.handle({ ...deck, theme: "dark" });
  assert.equal(core.view().picture.url, url);
  assert.equal(core.view().theme, "dark");
  core.handle({ ...deck, deck: "r2" });
  assert.deepEqual(revoked, [url]);
  assert.equal(core.view().picture.url, null);
});

test("pages move, kept on the deck", () => {
  const { core } = harness();
  core.handle(deckCase("overview with the AI dish picture").expect[0]);
  core.handle({ v: 1, t: "page", deck: "r1", page: 3 });
  assert.equal(core.view().label, "Step 3 of 5");
  core.handle({ v: 1, t: "page", deck: "r1", page: 99 });
  assert.equal(core.view().label, "Step 5 of 5");
  core.handle({ v: 1, t: "page", deck: "r1", page: 0 });
  assert.equal(core.view().screen, "overview");
});

test("a message for a deck it doesn't have asks for the deck, once", () => {
  const { core } = harness();
  assert.deepEqual(core.handle({ v: 1, t: "page", deck: "gone", page: 2 }), [{ v: 1, t: "need", deck: "gone" }]);
  assert.deepEqual(core.handle({ v: 1, t: "picture", deck: "gone", id: "dish" }), []);
  assert.equal(core.view().screen, "waiting");
});

test("steps that come in later messages fill in", () => {
  const { core } = harness();
  const deck = structuredClone(deckCase("overview with the AI dish picture").expect[0]);
  const rest = deck.steps.splice(2);
  core.handle({ ...deck, page: 4 });
  assert.equal(core.view().text, null);
  assert.equal(core.view().label, "");
  core.handle({ v: 1, t: "steps", deck: "r1", from: 2, steps: rest });
  assert.equal(core.view().text, rest[1].text);
  assert.equal(core.view().label, "Step 4 of 5");
});

test("stop, the end, and versions it can't read", () => {
  const { core, revoked } = harness();
  core.handle(deckCase("overview with the AI dish picture").expect[0]);
  for (const m of pictureMessages("r1", "dish", bytesOf(300))) core.handle(m);
  core.handle({ v: 1, t: "stop" });
  assert.equal(core.view().screen, "waiting");
  assert.equal(revoked.length, 1);
  core.handle(deckCase("a step page, dark").expect[0]);
  core.end();
  assert.deepEqual(core.view(), { screen: "ended", theme: "dark" });
  core.handle({ v: 2, t: "deck", deck: "x", title: "New" });
  assert.equal(core.view().screen, "unsupported");
  core.handle({ v: 2, t: "page", deck: "x", page: 1 });
  assert.equal(core.view().screen, "unsupported");
});

test("unknown fields and types are ignored", () => {
  const { core } = harness();
  const deck = deckCase("a step page, dark").expect[0];
  core.handle({ ...deck, future: { anything: true }, steps: deck.steps.map((s) => ({ ...s, extra: 1 })) });
  assert.equal(core.view().text, deck.steps[4].text);
  assert.deepEqual(core.handle({ v: 1, t: "somethingNew", deck: "r1" }), []);
  assert.deepEqual(core.handle("not an object"), []);
  assert.deepEqual(core.handle({ v: 1, t: "deck", deck: "bad id!" }), []);
  assert.equal(core.view().text, deck.steps[4].text);
});
