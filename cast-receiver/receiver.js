// The page on the Cast device: draws what receiver-core.js says, and connects it to the Cast
// framework (index.html) or to the bundled sample (demo.html, demo.js). Writes text with
// textContent only; no storage, no network of its own. Protocol: cast-receiver/PROTOCOL.md.
import { NAMESPACE, createReceiverCore, gestureOf, keyMove } from "./receiver-core.js";

/** The size the big screen is designed at, scaled to the screen as the second screen does. */
const WIDTH = 960;
const HEIGHT = 540;
/**
 * Once the end screen shows (every phone gone without "stop" and the recipe's AWAY_KEEP_MS over,
 * or gone with nothing on the screen), it shows this long, then the app closes.
 */
export const ENDED_CLOSE_MS = 15000;

const SVG = "http://www.w3.org/2000/svg";
/** Lucide icons (ISC licence), as the apps draw them. */
const ICONS = {
  cast: [["path", { d: "M2 8V6a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-6" }], ["path", { d: "M2 12a9 9 0 0 1 8 8" }], ["path", { d: "M2 16a5 5 0 0 1 4 4" }], ["line", { x1: "2", x2: "2.01", y1: "20", y2: "20" }]],
  smartphone: [["rect", { width: "14", height: "20", x: "5", y: "2", rx: "2", ry: "2" }], ["path", { d: "M12 18h.01" }]],
  check: [["path", { d: "M20 6 9 17l-5-5" }]],
  chevronLeft: [["path", { d: "m15 18-6-6 6-6" }]],
  chevronRight: [["path", { d: "m9 18 6-6-6-6" }]],
  lightbulb: [["path", { d: "M15 14c.2-1 .7-1.7 1.5-2.5 1-.9 1.5-2.2 1.5-3.5A6 6 0 0 0 6 8c0 1 .2 2.2 1.5 3.5.7.7 1.3 1.5 1.5 2.5" }], ["path", { d: "M9 18h6" }], ["path", { d: "M10 22h4" }]],
  unlink: [["path", { d: "m18.84 12.25 1.72-1.71h-.02a5.004 5.004 0 0 0-.12-7.07 5.006 5.006 0 0 0-6.95 0l-1.72 1.71" }], ["path", { d: "m5.17 11.75-1.71 1.71a5.004 5.004 0 0 0 .12 7.07 5.006 5.006 0 0 0 6.95 0l1.71-1.71" }], ["line", { x1: "8", x2: "8", y1: "2", y2: "5" }], ["line", { x1: "2", x2: "5", y1: "8", y2: "8" }], ["line", { x1: "16", x2: "16", y1: "19", y2: "22" }], ["line", { x1: "19", x2: "22", y1: "16", y2: "16" }]],
};

function icon(name, size, className) {
  const svg = document.createElementNS(SVG, "svg");
  svg.setAttribute("viewBox", "0 0 24 24");
  svg.setAttribute("width", String(size));
  svg.setAttribute("height", String(size));
  svg.setAttribute("fill", "none");
  svg.setAttribute("stroke", "currentColor");
  svg.setAttribute("stroke-width", "2");
  svg.setAttribute("stroke-linecap", "round");
  svg.setAttribute("stroke-linejoin", "round");
  svg.setAttribute("aria-hidden", "true");
  if (className) svg.setAttribute("class", className);
  for (const [tag, attrs] of ICONS[name]) {
    const el = document.createElementNS(SVG, tag);
    for (const [k, v] of Object.entries(attrs)) el.setAttribute(k, v);
    svg.appendChild(el);
  }
  return svg;
}

function el(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text != null) node.textContent = text;
  return node;
}

function ingredientList(list, more, small, columns) {
  const box = el("div", "ingredients" + (small ? " small" : "") + (columns === 2 ? " two" : ""));
  const amounts = list.some((i) => i.amount.length > 0);
  for (const i of list) {
    const row = el("div", "ingredient");
    if (amounts) row.appendChild(el("span", "amount", i.amount));
    row.appendChild(el("span", "name", i.name));
    if (i.atHome) {
      const mark = el("span", "home");
      mark.appendChild(icon("check", small ? 14 : 16));
      row.appendChild(mark);
    }
    box.appendChild(row);
  }
  if (more) box.appendChild(el("div", "more", more));
  return box;
}

function pictureBox(picture, className) {
  const box = el("figure", className);
  const frame = el("div", "frame");
  if (picture.url) {
    const img = document.createElement("img");
    img.src = picture.url;
    img.alt = "";
    frame.appendChild(img);
  } else {
    frame.classList.add("arriving");
  }
  box.appendChild(frame);
  if (picture.caption) box.appendChild(el("figcaption", "caption", picture.caption));
  return box;
}

function overview(v) {
  const page = el("div", "page overview");
  const top = el("div", "top");
  if (v.picture) top.appendChild(pictureBox(v.picture, "dish"));
  const main = el("div", "main");
  main.appendChild(el("h1", "title", v.title));
  if (v.facts) main.appendChild(el("p", "facts", v.facts));
  if (v.ingredients.length > 0) {
    main.appendChild(el("h2", "section", v.labels.ingredients));
    main.appendChild(ingredientList(v.ingredients, v.more, false, v.columns));
  }
  if (v.preview) {
    // Nothing else to show (the person's own text, no ingredients, no picture): the start of the
    // text, so the first page isn't a lone title.
    const text = el("div", "preview");
    text.appendChild(el("p", null, v.preview));
    main.appendChild(text);
  }
  top.appendChild(main);
  page.appendChild(top);
  if (v.nav) {
    // A screen that can be touched: the hint between Previous and Next, no phone icon.
    page.appendChild(navRow(v.nav, v.hint ? el("p", "nav-hint", v.hint) : null));
  } else if (v.hint) {
    const hint = el("p", "hint");
    hint.appendChild(icon("smartphone", 22));
    hint.appendChild(el("span", null, v.hint));
    page.appendChild(hint);
  }
  return page;
}

/**
 * Previous and Next on a screen that can be touched: two large round targets (96 px of the 960 x
 * 540 stage, about 100 px on a Nest Hub), icons only, at the foot of the page where they cover
 * nothing; one at the first or last page is left out (its place kept, so the other doesn't move).
 * They are not buttons the browser presses: touches are read on the window ([attachInput]), as
 * Google's own touch layer may lie over the page.
 */
function navRow(nav, middle) {
  const row = el("div", "nav");
  const button = (name, on, iconName) => {
    const b = el("div", "nav-button " + name + (on ? "" : " absent"));
    b.appendChild(icon(iconName, 48));
    return b;
  };
  row.appendChild(button("previous", nav.previous, "chevronLeft"));
  row.appendChild(middle || el("div", "nav-space"));
  row.appendChild(button("next", nav.next, "chevronRight"));
  return row;
}

function step(v) {
  const page = el("div", "page step");
  const head = el("div", "head");
  head.appendChild(el("p", "recipe", v.title));
  head.appendChild(el("p", "position", v.label));
  page.appendChild(head);
  const body = el("div", "body");
  if (v.ingredients.length > 0) {
    const side = el("aside", "side");
    side.appendChild(el("h2", "section", v.labels.ingredients));
    side.appendChild(ingredientList(v.ingredients, v.more, true, 1));
    body.appendChild(side);
  }
  const main = el("div", "main");
  if (v.number != null) main.appendChild(el("div", "number", String(v.number)));
  const text = el("div", "text" + (v.numbered ? "" : " own"));
  text.appendChild(el("p", null, v.text ?? ""));
  main.appendChild(text);
  if (v.picture) main.appendChild(pictureBox(v.picture, "step-picture"));
  if (v.tip) {
    const tip = el("div", "tip");
    tip.appendChild(icon("lightbulb", 22));
    const words = el("div");
    words.appendChild(el("p", "tip-title", v.tip.label));
    words.appendChild(el("p", "tip-text", v.tip.text));
    tip.appendChild(words);
    main.appendChild(tip);
  }
  body.appendChild(main);
  page.appendChild(body);
  if (v.nav) page.appendChild(navRow(v.nav, null));
  return page;
}

function still(name) {
  const page = el("div", "page still");
  page.appendChild(icon(name, 96, "still-icon"));
  return page;
}

/** The step's text as large as fits: 44 down to 22 (34 for the person's own text), as on the second screen. */
function fitText(stage) {
  const box = stage.querySelector(".text");
  if (!box) return;
  const max = box.classList.contains("own") ? 34 : 44;
  for (let size = max; size >= 22; size--) {
    box.style.fontSize = size + "px";
    if (box.scrollHeight <= box.clientHeight + 1) break;
  }
}

/** Draws [view] into #stage. */
export function render(view) {
  const root = document.documentElement;
  root.dataset.theme = view.theme === "dark" ? "dark" : "light";
  if (view.lang) root.lang = view.lang; else root.removeAttribute("lang");
  const stage = document.getElementById("stage");
  let page;
  switch (view.screen) {
    case "overview": page = overview(view); break;
    case "step": page = step(view); break;
    case "ended": page = still("unlink"); break;
    default: page = still("cast"); break; // waiting, or a version this page can't read
  }
  stage.replaceChildren(page);
  fitText(stage);
  fitLists(stage);
}

/**
 * The overview's ingredients and a step's ingredient card, when they don't fit (a touch screen's
 * Previous and Next take the foot of the page): tighter first, then (overview) in two columns.
 */
function fitLists(stage) {
  const overflows = (box) => box.scrollHeight > box.clientHeight + 1;
  const main = stage.querySelector(".overview .main");
  if (main) {
    const page = stage.querySelector(".overview");
    const list = main.querySelector(".ingredients");
    if (list && overflows(list)) page.classList.add("tight");
    if (list && overflows(list) && !list.classList.contains("two")) list.classList.add("two");
    if (list && overflows(list)) page.classList.add("tighter");
  }
  const side = stage.querySelector(".step .side");
  if (side && overflows(side)) side.classList.add("tight");
}

/** Keeps the 960 x 540 stage scaled to the window, letterboxed. */
export function scaleStage() {
  const stage = document.getElementById("stage");
  const fit = () => {
    const scale = Math.min(window.innerWidth / WIDTH, window.innerHeight / HEIGHT);
    stage.style.transform = "translate(-50%, -50%) scale(" + scale + ")";
  };
  window.addEventListener("resize", fit);
  fit();
}

/** A core whose pictures become blob URLs. */
export function browserCore() {
  return createReceiverCore({
    makeUrl: (bytes, type) => URL.createObjectURL(new Blob([bytes], { type })),
    revokeUrl: (url) => URL.revokeObjectURL(url),
  });
}

/**
 * The screen's own moves: on a touch screen a swipe anywhere, or a tap on Previous or Next; on any
 * screen the d-pad's left and right and the media keys' previous and next (receiver-core.js,
 * keyMove). Read on the window, in the capture phase, so they arrive whatever lies over the page
 * (Google's touch layer on a smart display is its own element over ours). [onMove] gets -1 or 1.
 */
export function attachInput(onMove) {
  let start = null;
  window.addEventListener("pointerdown", (event) => {
    if (!event.isPrimary) return;
    start = { x: event.clientX, y: event.clientY, at: event.timeStamp };
  }, true);
  window.addEventListener("pointercancel", () => { start = null; }, true);
  window.addEventListener("pointerup", (event) => {
    if (!event.isPrimary || !start) return;
    const gesture = gestureOf(event.clientX - start.x, event.clientY - start.y, event.timeStamp - start.at);
    const from = start;
    start = null;
    if (gesture === "next") onMove(1);
    else if (gesture === "previous") onMove(-1);
    else if (gesture === "tap") {
      if (hits(".nav .previous:not(.absent)", from)) onMove(-1);
      else if (hits(".nav .next:not(.absent)", from)) onMove(1);
    }
  }, true);
  window.addEventListener("keydown", (event) => {
    const delta = keyMove(event.key);
    if (delta !== 0) onMove(delta);
  }, true);
}

/** Whether the point lies on [selector]'s element, with a little room around it for a wet finger. */
function hits(selector, point) {
  const target = document.querySelector(selector);
  if (!target) return false;
  const r = target.getBoundingClientRect();
  const room = 16;
  return point.x >= r.left - room && point.x <= r.right + room && point.y >= r.top - room && point.y <= r.bottom + room;
}

/**
 * Whether this Cast device can be touched: the framework's device capabilities once the system is
 * ready ("TOUCH_INPUT_SUPPORTED: Touch input support. Examples ... Google Nest Hub and Google Nest
 * Hub Max", cast.framework.system.DeviceCapabilities), else, while it says nothing, the browser's own
 * maxTouchPoints.
 */
function canTouch(context, framework) {
  let caps = null;
  try { caps = context.getDeviceCapabilities(); } catch { caps = null; }
  const key = (framework.system.DeviceCapabilities && framework.system.DeviceCapabilities.TOUCH_INPUT_SUPPORTED) || "touch_input_supported";
  if (caps && Object.keys(caps).length > 0) return caps[key] === true;
  return (navigator.maxTouchPoints || 0) > 0;
}

/**
 * Keeps the Cast device's screen on while [set] says so. disableIdleTimeout keeps the framework from
 * closing a receiver with no media, but a Chromecast with Google TV still goes to its ambient
 * screensaver about 10 minutes after a receiver starts unless media plays (reported on Google's
 * issue tracker, 282046056: "regardless of the images being sent", "disableIdleTimeout=true ...
 * makes no difference"; video playback does keep it awake). So, both best effort and silent where
 * the device doesn't offer them: the Screen Wake Lock API (re-asked whenever the page is visible
 * again, as the lock goes with visibility), and a muted, looping video of a tiny canvas drawn
 * once a second (a MediaStream, so nothing is fetched and no media-src is needed), kept on screen
 * in a corner at almost no opacity, since a playing visible video is what holds the device's
 * screen lock while media plays. No audio, no media session: senders see no media.
 */
function screenKeeper() {
  let want = false;
  let sentinel = null;
  let asking = false;
  let video = null;
  let canvas = null;
  let frame = 0;

  async function lock() {
    const api = navigator.wakeLock;
    if (!want || sentinel || asking || document.visibilityState !== "visible" || !api || typeof api.request !== "function") return;
    asking = true;
    try {
      const got = await api.request("screen");
      if (!want) { got.release().catch(() => {}); return; }
      sentinel = got;
      got.addEventListener("release", () => { if (sentinel === got) sentinel = null; });
    } catch {
      sentinel = null;
    } finally {
      asking = false;
    }
  }

  function unlock() {
    const held = sentinel;
    sentinel = null;
    if (held) held.release().catch(() => {});
  }

  function startVideo() {
    if (video) return;
    try {
      canvas = document.createElement("canvas");
      canvas.width = 2;
      canvas.height = 2;
      if (typeof canvas.captureStream !== "function") { canvas = null; return; }
      const v = document.createElement("video");
      v.muted = true;
      v.loop = true;
      v.playsInline = true;
      v.setAttribute("aria-hidden", "true");
      Object.assign(v.style, { position: "fixed", right: "0", bottom: "0", width: "2px", height: "2px", opacity: "0.01", pointerEvents: "none" });
      draw();
      v.srcObject = canvas.captureStream(1);
      document.body.appendChild(v);
      video = v;
      const playing = v.play();
      if (playing && typeof playing.catch === "function") playing.catch(() => {});
    } catch {
      stopVideo();
    }
  }

  function draw() {
    const g = canvas && canvas.getContext("2d");
    if (!g) return;
    frame = (frame + 1) % 2;
    g.fillStyle = frame ? "#000" : "#010101";
    g.fillRect(0, 0, 2, 2);
  }

  function stopVideo() {
    if (video) {
      try { const tracks = video.srcObject ? video.srcObject.getTracks() : []; for (const t of tracks) t.stop(); } catch { /* gone */ }
      video.srcObject = null;
      video.remove();
    }
    video = null;
    canvas = null;
  }

  document.addEventListener("visibilitychange", () => { if (want) lock(); });

  return {
    /** Called every second with whether the screen should stay on. */
    set(on) {
      want = on === true;
      if (want) { lock(); startVideo(); draw(); } else { unlock(); stopVideo(); }
    },
  };
}

/** On a Cast device: the custom channel, idle and disconnect handling, then start. */
export function startOnCastDevice() {
  const framework = globalThis.cast && globalThis.cast.framework;
  scaleStage();
  const core = browserCore();
  render(core.view());
  if (!framework) return; // Opened outside a Cast device: the waiting screen only.
  const context = framework.CastReceiverContext.getInstance();
  const keeper = screenKeeper();
  let closing = null;
  const closeSoon = () => { if (!closing) closing = setTimeout(() => context.stop(), ENDED_CLOSE_MS); };
  const sendersNow = () => { try { return context.getSenders().length; } catch { return 0; } };
  const send = (senderId, message) => {
    try { context.sendCustomMessage(NAMESPACE, senderId, message); } catch { /* the sender has gone */ }
  };
  // A "page" goes to every sender: each one's bar follows the screen (PROTOCOL.md, "Moving between pages").
  const sendAll = (message) => {
    let senders = [];
    try { senders = context.getSenders(); } catch { senders = []; }
    for (const sender of senders) send(sender.id, message);
  };
  context.addCustomMessageListener(NAMESPACE, (event) => {
    let data = event.data;
    if (typeof data === "string") { try { data = JSON.parse(data); } catch { return; } }
    for (const reply of core.handle(data)) {
      if (reply.t === "page") sendAll(reply); else send(event.senderId, reply);
    }
    render(core.view());
  });
  attachInput((delta) => {
    const message = core.move(delta);
    if (!message) return;
    render(core.view());
    sendAll(message);
  });
  const decideTouch = () => {
    core.setTouch(canTouch(context, framework));
    render(core.view());
  };
  decideTouch();
  context.addEventListener(framework.system.EventType.READY, decideTouch);
  context.addEventListener(framework.system.EventType.SENDER_CONNECTED, (event) => {
    if (closing) { clearTimeout(closing); closing = null; }
    core.senderBack();
    send(event.senderId, core.hello());
  });
  // A phone that goes without "stop" (its screen off, the app in the background, Wi-Fi lost) may
  // come back: the recipe stays for AWAY_KEEP_MS, and a phone that reconnects resends the deck.
  context.addEventListener(framework.system.EventType.SENDER_DISCONNECTED, () => {
    if (sendersNow() > 0) return;
    if (core.sendersGone()) {
      render(core.view());
      closeSoon();
    }
  });
  setInterval(() => {
    if (core.tick()) render(core.view());
    if (core.ended && sendersNow() === 0) closeSoon();
    keeper.set(core.awake());
  }, 1000);
  const options = new framework.CastReceiverOptions();
  // No media: "If true, prevents the receiver from being closed when it becomes idle ... should be
  // used only for non-media apps" (CastReceiverOptions reference). maxInactivity stays the default,
  // as production receivers should.
  options.disableIdleTimeout = true;
  options.skipPlayersLoad = true;
  options.customNamespaces = { [NAMESPACE]: framework.system.MessageType.JSON };
  // Smart displays (Nest Hub): the framework always draws its own touch controls over the page.
  // "If you are not using a cast-media-player element, you need to set touchScreenOptimizedApp
  // property to true" (developers.google.com/cast/docs/web_receiver/optimize-smart-displays): that
  // makes its scrim transparent over our page. With no media there is nothing for its buttons to
  // do, so its default slot assignments are cleared ("It is required to remove all default buttons
  // before assigning control buttons to slots", same page; cast.framework.ui.Controls reference).
  // On a TV and other devices without touch this has no effect (cast.framework.ui.UiConfig).
  const ui = new framework.ui.UiConfig();
  ui.touchScreenOptimizedApp = true;
  options.uiConfig = ui;
  try { framework.ui.Controls.getInstance().clearDefaultSlotAssignments(); } catch { /* no touch controls here */ }
  context.start(options);
}
