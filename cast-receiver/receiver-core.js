// The receiver's rules, without the DOM or the Cast framework, so node can test them
// (cast-receiver/test/receiver-core.test.mjs). Protocol: cast-receiver/PROTOCOL.md. The receiver
// holds no translation and no recipe rule: it keeps what the phone sent and says which page to draw.

/** The protocol versions this receiver reads. */
export const VERSIONS = [1];
export const NAMESPACE = "urn:x-cast:com.foodtracker.recipe";

/** Budgets, the same as the senders' (shared/.../recipe/RecipeCastWire.kt). */
export const PICTURE_MAX_BYTES = 100000;
export const PICTURES_MAX = 4;
export const PICTURES_MAX_TOTAL_BYTES = 300000;
export const PICTURE_PART_CHARS = 40000;
export const PICTURE_TYPES = ["image/jpeg", "image/png", "image/webp"];
/** A picture with no part for this long after the deck or its last part is given up. */
export const PICTURE_WAIT_MS = 30000;
/** Most steps a deck may announce. */
export const STEPS_MAX = 500;

/**
 * Every phone gone without "stop" (its screen turned off, the app in the background, Wi-Fi lost):
 * the recipe stays on the screen this long, so a phone that comes back finds it there (and
 * resends the deck), then the end screen shows. PROTOCOL.md, "Lifecycle".
 */
export const AWAY_KEEP_MS = 30 * 60 * 1000;
/**
 * The screen is kept awake while a recipe shows and something happened (a message from a phone, a
 * move on the screen) within this long; after that the device's own screensaver may take over, so
 * a phone forgotten in the background doesn't keep a TV on for ever.
 */
export const KEEP_AWAKE_MS = 2 * 60 * 60 * 1000;

/** A swipe: at least this far sideways (CSS pixels of the screen), clearly more sideways than up or down, and quick. */
export const SWIPE_MIN_PX = 60;
export const SWIPE_MAX_MS = 1000;
/** A tap moves less than this. */
export const TAP_MAX_PX = 24;

/**
 * The page a key moves by: the d-pad's left and right and the media keys' previous and next track
 * (KeyboardEvent.key values), 0 for any other key. PROTOCOL.md, "Moving between pages".
 */
export function keyMove(key) {
  switch (key) {
    case "ArrowLeft": case "MediaTrackPrevious": return -1;
    case "ArrowRight": case "MediaTrackNext": return 1;
    default: return 0;
  }
}

/**
 * What a finished touch did: "next" (a swipe to the left: the next page comes in from the right, as
 * when turning a page), "previous" (a swipe to the right), "tap" or null (anything else).
 */
export function gestureOf(dx, dy, ms) {
  const ax = Math.abs(dx);
  const ay = Math.abs(dy);
  if (ax >= SWIPE_MIN_PX && ax > 1.5 * ay && ms <= SWIPE_MAX_MS) return dx < 0 ? "next" : "previous";
  if (ax < TAP_MAX_PX && ay < TAP_MAX_PX) return "tap";
  return null;
}

const DECK_ID = /^[A-Za-z0-9_-]{1,64}$/;
const PICTURE_ID = /^(dish|step-[0-9]{1,3})$/;

const str = (value, max = 10000) => (typeof value === "string" ? Array.from(value).slice(0, max).join("") : "");
const strOrNull = (value, max) => (typeof value === "string" && value.length > 0 ? str(value, max) : null);
const int = (value, min, max, fallback) => (Number.isInteger(value) ? Math.min(Math.max(value, min), max) : fallback);
const obj = (value) => (value !== null && typeof value === "object" && !Array.isArray(value) ? value : null);

function pictureRef(value) {
  const o = obj(value);
  if (!o || typeof o.id !== "string" || !PICTURE_ID.test(o.id)) return null;
  return { id: o.id, caption: strOrNull(o.caption, 200) };
}

function stepOf(value) {
  const o = obj(value) || {};
  return {
    label: str(o.label, 200),
    text: str(o.text, 4000),
    picture: pictureRef(o.picture),
    tip: strOrNull(o.tip, 4000),
  };
}

/** The deck message as the receiver keeps it: every field checked, unknown ones dropped. */
function deckOf(m) {
  const labels = obj(m.labels) || {};
  const overview = obj(m.overview) || {};
  const side = obj(m.side) || {};
  const ingredients = (Array.isArray(m.ingredients) ? m.ingredients : []).slice(0, 40).map((i) => {
    const o = obj(i) || {};
    return { amount: str(o.amount, 120), name: str(o.name, 240), atHome: o.atHome === true };
  });
  const stepCount = int(m.stepCount, 0, STEPS_MAX, 0);
  const steps = new Array(stepCount).fill(null);
  (Array.isArray(m.steps) ? m.steps : []).slice(0, stepCount).forEach((s, i) => { steps[i] = stepOf(s); });
  return {
    id: m.deck,
    theme: m.theme === "dark" ? "dark" : "light",
    lang: typeof m.lang === "string" && /^[A-Za-z0-9-]{1,35}$/.test(m.lang) ? m.lang : "",
    title: str(m.title, 400),
    facts: (Array.isArray(m.facts) ? m.facts : []).filter((f) => typeof f === "string" && f.length > 0).slice(0, 4).map((f) => str(f, 200)),
    labels: {
      ingredients: str(labels.ingredients, 200),
      tip: str(labels.tip, 200),
      hint: strOrNull(labels.hint, 200),
      touchHint: strOrNull(labels.touchHint, 200),
    },
    ingredients,
    overview: { count: int(overview.count, 0, ingredients.length, ingredients.length), more: strOrNull(overview.more, 200) },
    side: { count: int(side.count, 0, ingredients.length, ingredients.length), more: strOrNull(side.more, 200) },
    picture: pictureRef(m.picture),
    numbered: m.numbered !== false,
    steps,
  };
}

/** The ids of the pictures [deck] names. */
function namedPictures(deck) {
  const ids = new Set();
  if (deck.picture) ids.add(deck.picture.id);
  if (deck.numbered) deck.steps.forEach((s) => { if (s && s.picture) ids.add(s.picture.id); });
  return ids;
}

function base64Bytes(text) {
  if (!/^[A-Za-z0-9+/]*={0,2}$/.test(text) || text.length % 4 !== 0) return null;
  try {
    const binary = atob(text);
    const bytes = new Uint8Array(binary.length);
    for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
    return bytes;
  } catch {
    return null;
  }
}

/**
 * The receiver's state. [makeUrl] turns a picture's bytes and type into a URL the page can show
 * (a blob URL in the browser), [revokeUrl] lets one go, [now] is the clock in milliseconds.
 * [handle] takes one message (already parsed JSON) and returns the messages to send back: a
 * "page" among them goes to every sender, anything else to the one that sent [m]. [move] is the
 * screen's own Previous or Next. [setTouch] says the screen can be touched. [view] says what to draw.
 */
export function createReceiverCore({ makeUrl, revokeUrl = () => {}, now = () => Date.now() }) {
  let screen = "waiting";
  let deck = null;
  let page = 0;
  let theme = "light";
  /** id -> { state: "arriving" | "ready" | "gone", parts, total, bytes, type, url, at } */
  let pictures = new Map();
  let lastNeed = null;
  /** The screen can be touched: it draws Previous and Next and the senders' touch hint. */
  let touch = false;
  /** When every sender went (without "stop"), or null while one is connected. */
  let awaySince = null;
  /** The last message from a sender or move on the screen. */
  let lastActivity = now();

  const pageMessage = () => ({ v: 1, t: "page", deck: deck.id, page });

  function release(ids) {
    for (const id of ids) {
      const p = pictures.get(id);
      if (p && p.url) revokeUrl(p.url);
      pictures.delete(id);
    }
  }

  function clear() {
    release([...pictures.keys()]);
    deck = null;
    page = 0;
    lastNeed = null;
  }

  function need(id) {
    if (lastNeed === id) return [];
    lastNeed = id;
    return [{ v: 1, t: "need", deck: id ?? null }];
  }

  function readyBytes() {
    let total = 0;
    let count = 0;
    for (const p of pictures.values()) if (p.state === "ready") { total += p.bytes; count++; }
    return { total, count };
  }

  function onDeck(m) {
    if (typeof m.deck !== "string" || !DECK_ID.test(m.deck)) return [];
    const next = deckOf(m);
    const named = namedPictures(next);
    if (!deck || deck.id !== next.id) {
      release([...pictures.keys()]);
    } else {
      release([...pictures.keys()].filter((id) => !named.has(id)));
    }
    const at = now();
    for (const id of named) if (!pictures.has(id)) pictures.set(id, { state: "arriving", parts: [], total: 0, bytes: 0, type: "", url: null, at });
    deck = next;
    theme = next.theme;
    page = int(m.page, 0, next.steps.length, 0);
    screen = "deck";
    lastNeed = null;
    return [];
  }

  function onSteps(m) {
    if (!deck || m.deck !== deck.id) return need(typeof m.deck === "string" ? m.deck : null);
    const from = int(m.from, 0, deck.steps.length, deck.steps.length);
    (Array.isArray(m.steps) ? m.steps : []).forEach((s, i) => {
      if (from + i < deck.steps.length) deck.steps[from + i] = stepOf(s);
    });
    // A step picture named only now (it came in a "steps" message).
    const at = now();
    for (const id of namedPictures(deck)) if (!pictures.has(id)) pictures.set(id, { state: "arriving", parts: [], total: 0, bytes: 0, type: "", url: null, at });
    return [];
  }

  function onPage(m) {
    if (!deck || m.deck !== deck.id) return need(typeof m.deck === "string" ? m.deck : null);
    page = int(m.page, 0, deck.steps.length, page);
    // One answer to each "page", with the page really shown, for every sender: the one that asked
    // counts it as the answer to its request, the others follow. Never a request of its own.
    return [pageMessage()];
  }

  /**
   * The screen's own move ([delta] -1 or 1: touch, a remote's key): the "page" message for every
   * sender, or null when nothing moved (no deck, or already at the first or last page).
   */
  function move(delta) {
    if (screen !== "deck" || !deck || (delta !== 1 && delta !== -1)) return null;
    lastActivity = now();
    const next = Math.min(Math.max(page + delta, 0), deck.steps.length);
    if (next === page) return null;
    page = next;
    return pageMessage();
  }

  function giveUp(id) {
    const p = pictures.get(id);
    if (!p) return;
    if (p.url) revokeUrl(p.url);
    pictures.set(id, { state: "gone", parts: [], total: 0, bytes: 0, type: "", url: null, at: now() });
  }

  function onNoPicture(m) {
    if (!deck || m.deck !== deck.id) return need(typeof m.deck === "string" ? m.deck : null);
    if (pictures.has(m.id)) giveUp(m.id);
    return [];
  }

  function onPicture(m) {
    if (!deck || m.deck !== deck.id) return need(typeof m.deck === "string" ? m.deck : null);
    const p = pictures.get(m.id);
    if (!p || p.state !== "arriving") return [];
    const bytes = int(m.bytes, 0, Number.MAX_SAFE_INTEGER, -1);
    const parts = int(m.parts, 0, 1000, -1);
    const part = int(m.part, -1, 1000, -1);
    const expectedParts = Math.max(1, Math.ceil(Math.ceil(bytes / 3) * 4 / PICTURE_PART_CHARS));
    const ok = PICTURE_TYPES.includes(m.type) && bytes > 0 && bytes <= PICTURE_MAX_BYTES && parts === expectedParts &&
      part >= 0 && part < parts && typeof m.data === "string" && m.data.length <= PICTURE_PART_CHARS &&
      (p.total === 0 || (p.total === parts && p.bytes === bytes && p.type === m.type));
    if (!ok) { giveUp(m.id); return []; }
    if (p.total === 0) { p.total = parts; p.bytes = bytes; p.type = m.type; p.parts = new Array(parts).fill(null); }
    p.parts[part] = m.data;
    p.at = now();
    if (p.parts.some((x) => x === null)) return [];
    const data = base64Bytes(p.parts.join(""));
    const { total, count } = readyBytes();
    if (!data || data.length !== p.bytes || count >= PICTURES_MAX || total + p.bytes > PICTURES_MAX_TOTAL_BYTES) { giveUp(m.id); return []; }
    let url = null;
    try { url = makeUrl(data, p.type); } catch { url = null; }
    if (!url) { giveUp(m.id); return []; }
    pictures.set(m.id, { state: "ready", parts: [], total: p.total, bytes: p.bytes, type: p.type, url, at: p.at });
    return [];
  }

  /** One message from a sender (parsed JSON); returns the messages to send back to it. */
  function handle(m) {
    if (!obj(m) || typeof m.t !== "string") return [];
    lastActivity = now();
    awaySince = null; // Only a connected sender sends.
    if (m.v !== 1) {
      // A deck this version can't read: drop what was shown and stay neutral.
      if (m.t === "deck") { clear(); screen = "unsupported"; }
      return [];
    }
    switch (m.t) {
      case "deck": return onDeck(m);
      case "steps": return onSteps(m);
      case "page": return onPage(m);
      case "picture": return onPicture(m);
      case "noPicture": return onNoPicture(m);
      case "stop": clear(); screen = "waiting"; return [];
      default: return [];
    }
  }

  /**
   * Pictures that stopped arriving are given up, and a recipe left [AWAY_KEEP_MS] with no phone
   * makes way for the end screen; true when the view changed.
   */
  function tick() {
    let changed = false;
    const t = now();
    if (awaySince !== null && t - awaySince >= AWAY_KEEP_MS) {
      awaySince = null;
      end();
      return true;
    }
    for (const [id, p] of pictures) {
      if (p.state === "arriving" && t - p.at >= PICTURE_WAIT_MS) { giveUp(id); changed = true; }
    }
    return changed;
  }

  /** The end screen: the recipe goes. */
  function end() {
    clear();
    screen = "ended";
    awaySince = null;
  }

  /**
   * Every sender has gone without "stop". A recipe on the screen stays for [AWAY_KEEP_MS] (the
   * phone's screen off, the app in the background: it comes back and resends the deck); anything
   * else ends at once. True when the end screen shows now.
   */
  function sendersGone() {
    if (screen !== "deck" || !deck) { end(); return true; }
    if (awaySince === null) awaySince = now();
    return false;
  }

  /** A sender connected (again): the recipe is no longer waiting for one. */
  function senderBack() {
    awaySince = null;
    lastActivity = now();
  }

  /** Whether the screen should be kept awake: a recipe shows and something happened lately. */
  function awake() {
    return screen === "deck" && deck !== null && now() - lastActivity < KEEP_AWAKE_MS;
  }

  /** What a sender is told when it connects. */
  function hello() {
    return { v: 1, t: "ready", versions: VERSIONS.slice() };
  }

  function pictureView(ref) {
    if (!ref) return null;
    const p = pictures.get(ref.id);
    if (!p || p.state === "gone") return null;
    return { id: ref.id, url: p.state === "ready" ? p.url : null, caption: ref.caption };
  }

  /** What to draw now. */
  function view() {
    if (screen !== "deck" || !deck) return { screen, theme };
    const shown = Math.min(page, deck.steps.length);
    const steps = deck.steps.length;
    const base = {
      theme: deck.theme,
      lang: deck.lang,
      title: deck.title,
      labels: deck.labels,
      // Previous and Next on a screen that can be touched, while there is somewhere to go.
      nav: touch && steps > 0 ? { previous: shown > 0, next: shown < steps } : null,
    };
    if (shown === 0) {
      const picture = pictureView(deck.picture);
      const ingredients = deck.ingredients.slice(0, deck.overview.count);
      const first = deck.steps[0];
      return {
        ...base,
        screen: "overview",
        facts: deck.facts.join(" · "),
        ingredients,
        more: deck.overview.more,
        picture,
        // An overview with no ingredients and no picture shows the start of the first page instead.
        preview: !picture && ingredients.length === 0 && first && first.text ? first.text : null,
        columns: picture ? 1 : 2,
        hint: steps > 0 ? (touch && deck.labels.touchHint) || deck.labels.hint : null,
      };
    }
    const step = deck.steps[shown - 1];
    return {
      ...base,
      screen: "step",
      page: shown,
      pageCount: deck.steps.length + 1,
      label: step ? step.label : "",
      number: deck.numbered ? shown : null,
      text: step ? step.text : null,
      numbered: deck.numbered,
      ingredients: deck.ingredients.slice(0, deck.side.count),
      more: deck.side.more,
      picture: deck.numbered && step ? pictureView(step.picture) : null,
      tip: step && step.tip ? { label: deck.labels.tip, text: step.tip } : null,
    };
  }

  return {
    handle, tick, end, hello, view, move, sendersGone, senderBack, awake,
    get ended() { return screen === "ended"; },
    get away() { return awaySince !== null; },
    setTouch(value) { touch = value === true; },
    get deckId() { return deck ? deck.id : null; },
  };
}
