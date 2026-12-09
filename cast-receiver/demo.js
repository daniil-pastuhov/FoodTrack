// Demo mode (demo.html, never deployed: firebase.json's ignore leaves it out): draws a bundled
// sample deck without the Cast framework, so the page can be looked at in a browser. Runs only on
// localhost. Query: deck=sample|own|plain|many|ru, input=touch|tv, page=<n>, theme=light|dark, pictures=on|none|slow
// (slow: the pictures never come), screen=waiting|ended|unsupported. The decks are the messages
// of shared/src/androidHostTest/fixtures/recipe_cast_wire.json (sample, own, many, ru).
import { PICTURE_PART_CHARS } from "./receiver-core.js";
import { attachInput, browserCore, render, scaleStage } from "./receiver.js";

const DECKS = {
  "sample": {
    "v": 1,
    "t": "deck",
    "deck": "r1",
    "page": 0,
    "theme": "light",
    "lang": "en-GB",
    "title": "Spinach and yoghurt eggs on sourdough toast",
    "facts": [
      "15 min",
      "2 servings"
    ],
    "labels": {
      "ingredients": "Ingredients",
      "tip": "Tip",
      "hint": "Move between steps on your phone."
    },
    "ingredients": [
      {
        "amount": "4 slices",
        "name": "Sourdough bread",
        "atHome": true
      },
      {
        "amount": "100 g",
        "name": "Baby spinach",
        "atHome": true
      },
      {
        "amount": "150 g",
        "name": "Greek yoghurt",
        "atHome": true
      },
      {
        "amount": "4",
        "name": "Free-range eggs",
        "atHome": true
      },
      {
        "amount": "1 clove",
        "name": "Garlic",
        "atHome": false
      },
      {
        "amount": "1 tbsp",
        "name": "Olive oil",
        "atHome": false
      },
      {
        "amount": "1 pinch",
        "name": "Chilli flakes",
        "atHome": false
      },
      {
        "amount": "",
        "name": "Salt and pepper",
        "atHome": false
      }
    ],
    "overview": {
      "count": 8,
      "more": null
    },
    "side": {
      "count": 8,
      "more": null
    },
    "picture": {
      "id": "dish",
      "caption": "Picture made by AI"
    },
    "numbered": true,
    "stepCount": 5,
    "steps": [
      {
        "label": "Step 1 of 5",
        "text": "Stir the grated garlic and a pinch of salt into the yoghurt and leave it at room temperature.",
        "picture": null,
        "tip": null
      },
      {
        "label": "Step 2 of 5",
        "text": "Toast the bread. Day-old sourdough toasts better than fresh.",
        "picture": null,
        "tip": null
      },
      {
        "label": "Step 3 of 5",
        "text": "Warm the oil in a pan, add the spinach and turn it for a minute until it wilts. Season.",
        "picture": null,
        "tip": null
      },
      {
        "label": "Step 4 of 5",
        "text": "Fry or poach the eggs to your liking.",
        "picture": null,
        "tip": null
      },
      {
        "label": "Step 5 of 5",
        "text": "Spread the yoghurt on the toast, pile on the spinach, top with the eggs and finish with chilli flakes.",
        "picture": {
          "id": "step-4",
          "caption": "Picture of this step made by AI"
        },
        "tip": "Check the bread before using it: one day past a best-before date is usually fine, but not if there is any mould."
      }
    ]
  },
  "own": {
    "v": 1,
    "t": "deck",
    "deck": "own-7",
    "page": 1,
    "theme": "light",
    "lang": "en-GB",
    "title": "Gran's scones",
    "facts": [],
    "labels": {
      "ingredients": "Ingredients",
      "tip": "Tip",
      "hint": "Move between steps on your phone."
    },
    "ingredients": [
      {
        "amount": "",
        "name": "Self-raising flour",
        "atHome": false
      },
      {
        "amount": "",
        "name": "Butter",
        "atHome": true
      },
      {
        "amount": "",
        "name": "Milk",
        "atHome": true
      }
    ],
    "overview": {
      "count": 3,
      "more": null
    },
    "side": {
      "count": 3,
      "more": null
    },
    "picture": {
      "id": "dish",
      "caption": null
    },
    "numbered": false,
    "stepCount": 2,
    "steps": [
      {
        "label": "Step 1 of 2",
        "text": "Rub 100 g cold butter into 250 g self-raising flour.\nStir in 2 tbsp sugar.",
        "picture": null,
        "tip": null
      },
      {
        "label": "Step 2 of 2",
        "text": "Make a well, pour in 150 ml milk and bring it together with a knife.",
        "picture": null,
        "tip": null
      }
    ]
  },
  "many": {
    "v": 1,
    "t": "deck",
    "deck": "m20",
    "page": 1,
    "theme": "light",
    "lang": "en-GB",
    "title": "Big stew",
    "facts": [
      "2 h 30 min",
      "8 servings",
      "x",
      "y"
    ],
    "labels": {
      "ingredients": "Ingredients",
      "tip": "Tip",
      "hint": "Move between steps on your phone."
    },
    "ingredients": [
      {
        "amount": "",
        "name": "Item 1",
        "atHome": true
      },
      {
        "amount": "2 g",
        "name": "Item 2",
        "atHome": false
      },
      {
        "amount": "3 g",
        "name": "Item 3",
        "atHome": true
      },
      {
        "amount": "",
        "name": "Item 4",
        "atHome": false
      },
      {
        "amount": "5 g",
        "name": "Item 5",
        "atHome": true
      },
      {
        "amount": "6 g",
        "name": "Item 6",
        "atHome": false
      },
      {
        "amount": "",
        "name": "Item 7",
        "atHome": true
      },
      {
        "amount": "8 g",
        "name": "Item 8",
        "atHome": false
      },
      {
        "amount": "9 g",
        "name": "Item 9",
        "atHome": true
      },
      {
        "amount": "",
        "name": "Item 10",
        "atHome": false
      },
      {
        "amount": "11 g",
        "name": "Item 11",
        "atHome": true
      },
      {
        "amount": "12 g",
        "name": "Item 12",
        "atHome": false
      },
      {
        "amount": "",
        "name": "Item 13",
        "atHome": true
      },
      {
        "amount": "14 g",
        "name": "Item 14",
        "atHome": false
      },
      {
        "amount": "15 g",
        "name": "Item 15",
        "atHome": true
      },
      {
        "amount": "",
        "name": "Item 16",
        "atHome": false
      }
    ],
    "overview": {
      "count": 16,
      "more": "And 4 more"
    },
    "side": {
      "count": 10,
      "more": "And 10 more"
    },
    "picture": null,
    "numbered": true,
    "stepCount": 1,
    "steps": [
      {
        "label": "Step 1 of 1",
        "text": "Cook it all.",
        "picture": null,
        "tip": null
      }
    ]
  },
  "ru": {
    "v": 1,
    "t": "deck",
    "deck": "ru-1",
    "page": 2,
    "theme": "dark",
    "lang": "ru",
    "title": "🍳 \"Сырники\" \\ щщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщщ",
    "facts": [
      "30 мин",
      "4 порции"
    ],
    "labels": {
      "ingredients": "Ингредиенты",
      "tip": "Совет",
      "hint": "Листайте шаги на телефоне."
    },
    "ingredients": [
      {
        "amount": "200 г200 г200 г200 г200 г200 г200 г200 г200 г200 г200 г200 г",
        "name": "Творогоооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооооо",
        "atHome": true
      }
    ],
    "overview": {
      "count": 1,
      "more": null
    },
    "side": {
      "count": 1,
      "more": null
    },
    "picture": {
      "id": "dish",
      "caption": "Изображение создано ИИ"
    },
    "numbered": true,
    "stepCount": 2,
    "steps": [
      {
        "label": "Шаг 1 из 2",
        "text": "Смешайте\u0007творог\tс яйцом.\nДобавьте муку\u0000\u001f\f\b.",
        "picture": {
          "id": "step-0",
          "caption": "Изображение шага создано ИИ"
        },
        "tip": null
      },
      {
        "label": "Шаг 2 из 2",
        "text": "жжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжжж",
        "picture": {
          "id": "step-1",
          "caption": "Изображение шага создано ИИ"
        },
        "tip": "Подавайте со сметаной."
      }
    ]
  }
};

// The person's own text with nothing else: no ingredients, no picture, three short lines (as on
// the first real Nest Hub run). Not a fixture case: the overview's text preview is the receiver's.
DECKS.plain = {
  ...DECKS.own, deck: "plain-1", title: "My test", ingredients: [],
  overview: { count: 0, more: null }, side: { count: 0, more: null }, picture: null, stepCount: 1,
  steps: [{ label: "Step 1 of 1", text: "My test recipe\ncook water\nadd lemon\nmix all", picture: null, tip: null }],
};

/** A drawn stand-in for a picture (never a real one), as a JPEG's base64. */
function standIn(hue, label) {
  const canvas = document.createElement("canvas");
  canvas.width = 640;
  canvas.height = 640;
  const g = canvas.getContext("2d");
  g.fillStyle = "hsl(" + hue + ", 35%, 72%)";
  g.fillRect(0, 0, 640, 640);
  g.fillStyle = "hsl(" + hue + ", 20%, 96%)";
  g.beginPath(); g.arc(320, 320, 230, 0, Math.PI * 2); g.fill();
  g.fillStyle = "hsl(" + ((hue + 40) % 360) + ", 45%, 52%)";
  g.beginPath(); g.arc(320, 320, 150, 0, Math.PI * 2); g.fill();
  g.fillStyle = "rgba(0,0,0,0.55)";
  g.font = "bold 44px sans-serif";
  g.textAlign = "center";
  g.fillText(label, 320, 600);
  return canvas.toDataURL("image/jpeg", 0.8).split(",")[1];
}

function binaryLength(base64) {
  const padding = base64.endsWith("==") ? 2 : base64.endsWith("=") ? 1 : 0;
  return base64.length / 4 * 3 - padding;
}

function pictureMessages(deck, id, data) {
  const parts = Math.max(1, Math.ceil(data.length / PICTURE_PART_CHARS));
  return Array.from({ length: parts }, (_, part) => ({
    v: 1, t: "picture", deck, id, type: "image/jpeg", bytes: binaryLength(data), part, parts,
    data: data.slice(part * PICTURE_PART_CHARS, (part + 1) * PICTURE_PART_CHARS),
  }));
}

function run() {
  if (!["localhost", "127.0.0.1", "[::1]"].includes(location.hostname)) return;
  scaleStage();
  const query = new URLSearchParams(location.search);
  const core = browserCore();
  const screen = query.get("screen");
  if (screen === "waiting") { render(core.view()); return; }
  if (screen === "unsupported") { core.handle({ v: 99, t: "deck", deck: "x" }); render(core.view()); return; }
  const deck = structuredClone(DECKS[query.get("deck")] || DECKS.sample);
  if (query.has("page")) deck.page = Number(query.get("page"));
  if (query.get("theme")) deck.theme = query.get("theme");
  // The fixture's decks predate the touch hint; a sender sends its own (PROTOCOL.md).
  deck.labels = { touchHint: "Tap or swipe to move between steps.", ...deck.labels };
  // input=touch: a screen that can be touched (Nest Hub); tv (default): a TV, keys only.
  core.setTouch(query.get("input") === "touch");
  core.handle(deck);
  if (screen === "ended") { core.end(); render(core.view()); return; }
  render(core.view());
  const pictures = query.get("pictures") || "on";
  const ids = [deck.picture && deck.picture.id, ...deck.steps.map((s) => s.picture && s.picture.id)].filter(Boolean);
  if (pictures === "slow") return;
  ids.forEach((id, i) => {
    if (pictures === "none") core.handle({ v: 1, t: "noPicture", deck: deck.deck, id });
    else for (const m of pictureMessages(deck.deck, id, standIn(30 + i * 70, id))) core.handle(m);
  });
  render(core.view());
  setInterval(() => { if (core.tick()) render(core.view()); }, 1000);
  // What the screen would tell the phones, kept out of sight for --dump-dom.
  const log = document.createElement("pre");
  log.id = "demo-log";
  log.hidden = true;
  document.body.appendChild(log);
  attachInput((delta) => {
    const message = core.move(delta);
    if (!message) return;
    render(core.view());
    log.textContent += JSON.stringify(message) + "\n";
  });
  // simulate=a,b,...: synthetic input after load (swipeLeft, swipeRight, tapNext, tapPrevious,
  // tapMiddle, key:<KeyboardEvent.key>), to try the handlers in headless Chrome.
  const actions = (query.get("simulate") || "").split(",").filter(Boolean);
  setTimeout(() => actions.forEach(simulate), 300);
}

function simulate(action) {
  const target = document.getElementById("stage");
  const pointer = (type, x, y) => target.dispatchEvent(new PointerEvent(type, { bubbles: true, composed: true, isPrimary: true, pointerId: 1, pointerType: "touch", clientX: x, clientY: y }));
  const centre = (selector) => {
    const r = document.querySelector(selector).getBoundingClientRect();
    return [r.left + r.width / 2, r.top + r.height / 2];
  };
  const w = window.innerWidth;
  const h = window.innerHeight;
  if (action.startsWith("key:")) {
    target.dispatchEvent(new KeyboardEvent("keydown", { key: action.slice(4), bubbles: true }));
    return;
  }
  const [x0, y0, x1, y1] = {
    swipeLeft: [w * 0.7, h / 2, w * 0.3, h / 2 + 10],
    swipeRight: [w * 0.3, h / 2, w * 0.7, h / 2 - 10],
    tapNext: [...centre(".nav .next"), ...centre(".nav .next")],
    tapPrevious: [...centre(".nav .previous"), ...centre(".nav .previous")],
    tapMiddle: [w / 2, h / 2, w / 2 + 3, h / 2 + 2],
  }[action] || [0, 0, 0, 0];
  pointer("pointerdown", x0, y0);
  pointer("pointerup", x1, y1);
}

run();
