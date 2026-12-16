# Google Cast receiver: the wire protocol

"Show on the big screen" on a Chromecast, Google TV or a TV with Cast built in, without screen
mirroring (owner's decision 2026-12-09, "Chromecast should be inbuild"; docs/design/brief.md). The
phone sends the recipe, laid out and in the app's language, over one custom Cast channel to this
page, which only draws it. The second-screen way (Android `Presentation`, iOS external display
scene) stays as it is; this is a second route to the same pages.

- Receiver: this directory, a static page on its own Firebase Hosting site (`firebase.json` target
  `cast-receiver`, `.firebaserc` maps it to the site `bestbefore-f9ee1-cast`), loaded by the Cast
  device from the URL registered with the app id. No build step, no framework but Google's Web
  Receiver framework (CAF v3) from gstatic, no storage, no network of its own, no analytics.
- Senders: the encoder is `shared/src/commonMain/kotlin/com/foodtracker/recipe/RecipeCastWire.kt`
  (pure Kotlin, beside `RecipeCast.kt`, whose `CastDeck` it encodes); the iOS port follows it.
  Both run `shared/src/androidHostTest/fixtures/recipe_cast_wire.json`.
- App id: `GoogleCast.xcconfig`, `CAST_RECEIVER_APP_ID` (empty: Google Cast off in both apps).

Nothing goes to our server. The recipe (texts and pictures) goes from the phone to the Cast device
over Google Cast; the device fetches this page from our Hosting, an ordinary page load carrying
nothing about the person.

## Google's limits this rests on

| Rule | Source |
|---|---|
| A namespace "must begin with `urn:x-cast:` followed by any string" | https://developers.google.com/cast/docs/web_receiver/core_features ("Custom messages") |
| "The transport message maximum size is currently 64 KBytes"; point-to-point messaging has "a limit of 64kb" | https://developers.google.com/cast/docs/media/messages, https://developers.google.com/cast/docs/web_receiver/core_features |
| A sender's channel connects only if "the channel's namespace is present in the Web Receiver app metadata's list of supported namespaces" (so the receiver declares it in `customNamespaces` before `start()`) | https://developers.google.com/cast/docs/ios_sender/advanced |
| `disableIdleTimeout`: "If true, prevents the receiver from being closed when it becomes idle after active playback stops. This property should be used only for non-media apps." | https://developers.google.com/cast/docs/reference/caf_receiver/cast.framework.CastReceiverOptions |
| `maxInactivity`: "production Web Receiver applications should avoid setting maxInactivity and instead rely on the default value" (10 s, heartbeats) | core_features ("Idle timeout"), CastReceiverOptions |
| `skipPlayersLoad`: "prevents the receiver from loading the MPL or Shaka player libraries" | CastReceiverOptions |
| A Chromecast with Google TV goes back to ambient mode about 10 minutes after a receiver starts "regardless of the images being sent", and a custom receiver with `disableIdleTimeout=true` "makes no difference"; playing video keeps it awake (a report, not Google's documentation; confirm on a device) | https://issuetracker.google.com/issues/282046056, https://github.com/immich-app/immich/issues/33108 |
| Screen Wake Lock API: `navigator.wakeLock.request("screen")`, released when the page is hidden, HTTPS only, may be refused | https://developer.mozilla.org/en-US/docs/Web/API/Screen_Wake_Lock_API |
| iOS sender: sessions are suspended when the app goes to the background and resumed when it returns (`suspendSessionsWhenBackgrounded`, default YES); the session manager resumes once its device provider discovers the device again | GCKCastOptions, GCKSessionManager reference |
| "Published Web Receiver apps must be hosted on TLS-capable servers" | https://developers.google.com/cast/docs/web_receiver/basic |
| The framework script: `//www.gstatic.com/cast/sdk/libs/caf_receiver/v3/cast_receiver_framework.js` | web_receiver/basic |

The framework talks to the device over a WebSocket, `ws://localhost:<port-for-web-server>/v2/ipc`
(read in the framework script itself; port 8008 by default), and loads its own modules from
`https://www.gstatic.com/cast/sdk/libs/caf_receiver/`. The page's CSP therefore allows
`script-src 'self' https://www.gstatic.com` and `connect-src ws://localhost:*` (`firebase.json`).
Google documents no CSP for receivers: if a device's remote console (chrome://inspect) shows a
violation, widen only that directive and say why here.

### Content Security Policy: smart displays

On a smart display (Nest Hub) the framework always loads its touch-controls module
(`cast_receiver_framework_controls_smart_display.js`, picked by device type in the framework
script) and draws `<touch-controls>` over the page. That module styles itself with inline
`<style>` elements (in shadow roots and the document) and `style="…"` attributes, imports
`//fonts.googleapis.com/css?family=Google+Sans`, and uses `data:` SVG icons and one
`//www.gstatic.com/cast/sdk/assets/` image (all read in the module itself, 2026-12-09). With
`style-src 'self'` none of it applied: on the first real run (Nest Hub, firmware 3.80) the
controls' text, "BestBefore", "Playing BestBefore", a dot, "0:00" and its screen-reader line
"Controls are hidden.", lay unstyled over the recipe. So, widened for that alone:

- `style-src 'self' 'unsafe-inline' https://fonts.googleapis.com`: hashes can't be used, since the
  module is served from Google's moving `v3` path and its styles change without notice. Scripts
  stay strict (`script-src` has no `'unsafe-inline'`), and our own code still sets no inline
  style but the stage's transform and the step text's size through the CSSOM.
- `font-src 'self' https://fonts.gstatic.com` (Google Sans, which that stylesheet points at).
- `img-src 'self' blob: data: https://www.gstatic.com`.

The receiver also sets `uiConfig.touchScreenOptimizedApp = true`, as Google says to when no
`cast-media-player` is used (https://developers.google.com/cast/docs/web_receiver/optimize-smart-displays;
the flag gives a transparent scrim instead of an opaque one, cast.framework.ui.UiConfig, and
"has no effect" on devices without touch), and clears the controls' default buttons
(`cast.framework.ui.Controls.clearDefaultSlotAssignments()`), since there is no media for them.
Google offers no switch that removes the controls: styled, they stay hidden until the screen is
touched, and fade after a few seconds.

## Messages

One namespace, `urn:x-cast:com.foodtracker.recipe` (`CAST_NAMESPACE`), carrying JSON objects
(the receiver declares it `MessageType.JSON`; a sender sends the JSON text). Every message has
`v` (the protocol version, `1`) and `t` (its type). A receiver ignores fields it doesn't know and
types it doesn't know; a `deck` whose `v` it can't read drops what it showed and shows the neutral
screen (a sender seeing `ready.versions` without its version should not cast). Optional fields
are always present, `null` when absent.

Messages are written by one JSON writer (`CastJson`): keys in the order below, compact, integers
only, a string escaping only `"`, `\` and U+0000 to U+001F (`\b \t \n \f \r` by letter, the
others as a six-character lower-case `\u00xx`), everything else as itself in UTF-8. Sizes are
counted on that text (`castJsonBytes`, UTF-8 bytes), so a port must write the same characters
(the fixture's `jsonStrings` pins them; Swift's `JSONSerialization` escapes `/` and is not it).
Messages themselves are compared as parsed JSON.

### Phone to receiver

| `t` | Fields (in order) | When |
|---|---|---|
| `deck` | `v, t, deck, page, theme, lang, title, facts, labels {ingredients, tip, hint, touchHint}, ingredients [{amount, name, atHome}], overview {count, more}, side {count, more}, picture {id, caption} \| null, numbered, stepCount, steps [{label, text, picture {id, caption} \| null, tip}]` | First, and again whenever it changes (below) |
| `steps` | `v, t, deck, from, steps [...]` | Right after a `deck` whose steps didn't all fit, in order |
| `picture` | `v, t, deck, id, type, bytes, part, parts, data` | After the deck, one picture's parts in order, pictures in `castPictureOrder` |
| `noPicture` | `v, t, deck, id` | For every picture the deck names that won't be sent |
| `page` | `v, t, deck, page` | Previous / Next on the phone (answered: "Moving between pages") |
| `stop` | `v, t` | Stop on the phone, before ending the session |

- `deck`: the sender's id for this content and its pictures, 1 to 64 of `[A-Za-z0-9_-]`. Resent
  with the **same** id when only the page, theme or texts change (the receiver keeps the pictures
  it has); a **new** id when the recipe or its pictures change (the receiver lets the old ones go).
- `page`: 0 is the overview, n (1 to `stepCount`) is step n; the encoder keeps it on the deck
  (`castPageIn`), and so does the receiver.
- `theme`: `light` or `dark`, the phone's. `lang`: a BCP 47 tag, the page's `lang` attribute.
- Every text is already in the app's language and cut: `title` 200 code points, `facts` (at most
  4, joined with " · " on the screen) and every label and caption 100, `amount` 60, `name` 120,
  a step's `text` and `tip` 2,000. `labels.hint` ("Move between steps on your phone.") is null
  when there are no steps. `labels.touchHint` ("Tap or swipe to move between steps.") is the
  overview's hint on a screen that can be touched, null when there are no steps or the sender
  sends none (`CastWireTexts.touchHint`); the receiver then shows `hint` there too. Section labels are sent as written; the receiver upper-cases them as the
  second screen does.
- `ingredients`: only those some page lists (the overview's 16 or the side's 10, a 17th instead of
  "And 1 more", as `castOverviewIngredients` / `castSideIngredients`); `overview.count` and
  `side.count` say how many each page shows, `more` is the sender's "And 4 more" or null.
  `atHome` is the recipe's "in your pantry" mark (a check).
- `steps[i].label` is "Step i+1 of n" (also on the pages of an own text kept as written, as on the
  second screen); `numbered: false` means those pages are the person's text: no number badge, text
  up to 34 px instead of 44. `steps[i].tip` is the recipe's tip on the last step only.
- `picture` on the deck is the overview's: the AI dish picture (`caption` "made by AI" text), else
  an imported recipe's photo or the person's first own photo (`caption` null). `steps[i].picture`
  is that step's AI picture, numbered decks only. Picture ids: `dish`, `step-<index>` (0-based).
- `picture` parts: `type` is `image/jpeg`; `bytes` the picture's size; `data` standard base64
  (padding, no line breaks) cut into parts of 40,000 characters (30,000 bytes; a part's message
  is about 40 KB), `part` 0-based of `parts`.

### Receiver to phone

| `t` | Fields | When |
|---|---|---|
| `ready` | `v, t, versions` (`[1]`) | To each sender as it connects |
| `need` | `v, t, deck` (or null) | A `steps`, `page`, `picture` or `noPicture` came for a deck it doesn't have (it was reloaded, or the deck message was lost): resend the deck, then its pictures. Sent once per unknown id. |
| `page` | `v, t, deck, page` | To **every** sender: the page the screen now shows, after it moved by itself (touch, a remote's key) and in answer to each phone's `page` (one answer per request, even when nothing changed). Never a request: below. |

`castReceiverMessageOf` reads them (`CastReceiverMessage.Ready` / `Need` / `Page`; null for
anything else, a `page` without a deck id or with a page that isn't a whole number from 0: ignore it).

### Moving between pages

The screen holds the whole deck, so it moves at once and then tells the phones; the phones'
Previous / Next keep working. Whoever acted last wins, and nothing loops:

- **The receiver** answers each phone `page` with one `page` (the page it really shows, clamped
  to the deck) sent to every connected sender, the asking one included, and sends one `page` to
  every sender after each move of its own. It never sends a `page` because of a `page` it sent,
  and a `deck` message (which carries a page too) is not answered.
- **A sender** never sends a `page` (or a deck) because it received one. It counts its own
  `page` messages not yet answered (`pending`): on a receiver `page` for its deck it sets
  `pending = max(0, pending - 1)`, and when `pending` is then 0 it takes that page as its own
  (bar, framed step, the page kept on the deck for the next resend); while it is above 0 it waits
  (a later request of its own is on its way and will be answered). A `page` for another deck id
  is ignored. `pending` goes back to 0 when the session (re)connects or a new deck is sent.
- Why it settles: every request gets one answer, so once the messages stop the last one a
  sender reads is the receiver's current page and is taken. Quick taps on the phone don't flicker
  (the answers to all but the last are waited out); a tap on the phone crossing a touch on the
  screen may show the screen's page on the phone for a moment before the answer to its own
  request puts both on the phone's.

Old senders (built before this) ignore the receiver's `page`: the screen moves, their bar lags
until their next Previous / Next, which then moves the screen from where the phone thinks it is.

## Budgets and limits

| Constant (Kotlin) | Value | Why |
|---|---|---|
| `CAST_TRANSPORT_LIMIT_BYTES` | 65,536 | Google's limit, above |
| `CAST_MESSAGE_MAX_BYTES` | 60,000 | Ours, leaving room for the transport's envelope (namespace, ids) |
| `CAST_PICTURE_PART_CHARS` | 40,000 | Base64 characters a part; well under the limit |
| `CAST_PICTURE_MAX_BYTES` | 100,000 | One picture after downsizing |
| `CAST_PICTURES_MAX` | 4 | Pictures a deck (the overview's and up to 3 step pictures) |
| `CAST_PICTURES_MAX_TOTAL_BYTES` | 300,000 | All pictures of a deck |
| `CAST_PICTURE_SIZES` | 960 px q75, 800 q70, 720 q60, 560 q55 | Tried in order until a JPEG is at most 100,000 bytes; the overview's picture is 680 px wide on a 1080p screen. Never enlarge. None small enough: `noPicture` |

`castDeckMessages` puts as many steps in the `deck` as fit in 60,000 bytes and packs the rest
into `steps` messages in order. With the cuts above the deck without steps is always far under
the limit, and any one step fits a message. `castPicturePlan` takes, in order, each picture of at
most 100,000 bytes while fewer than 4 are taken and the total stays within 300,000 (a later,
smaller one can still fit); the rest get `noPicture`.

## What the receiver draws

The design of docs/design/src/pages/cast.html and `RecipeCastUi.kt`, at 960 × 540 scaled to the
screen (letterboxed), the app's colours (`LarderTokens.kt`, light and dark), the title face
Vollkorn SemiBold bundled in `fonts/` (SIL OFL, `fonts/OFL.txt`), the body in the device's own
sans-serif (Roboto on Cast devices), nothing fetched from anyone else.

- Page 0, the overview: the picture (340 × 340, its caption under it) and beside it the title, the
  facts, "INGREDIENTS" and the list (one column beside a picture, two without), and at the foot
  the hint with a phone icon. With no picture and no ingredients (an own text kept as written),
  the start of the first page's text under the title instead, faded out at the foot, so the first
  page isn't a lone title.
- Page n: the title and "Step n of m" across the top, the ingredients on a card at the left, the
  number badge (numbered decks), the text as large as fits (44 down to 22 px; 34 for an own text),
  the step's picture with its caption, and the tip under the last step.
- **A screen that can be touched** (smart displays: Nest Hub, Nest Hub Max): a row at the foot of
  every page of a deck with steps, Previous at the left and Next at the right, round, 96 px of the
  stage (about 100 px on a Nest Hub's 1024 × 600), chevron icons, no words; Next filled with the
  primary container. A target with nowhere to go (Previous on the overview, Next on the last page)
  is left out, its place kept. Always shown, never faded: nothing to discover by touching first.
  On the overview `labels.touchHint` sits between them (no phone icon); the overview's list
  tightens, then takes two columns, and a step's ingredient card tightens, when the row leaves too
  little room. A swipe anywhere moves too (left: next; right: previous; at least 60 px, clearly
  sideways, within a second); a tap moves only on Previous or Next (16 px of room around each).
  Touches are read on the window in the capture phase and hit-tested by position, never as clicks
  on our elements, because Google's `<touch-controls>` element lies over the whole page on a smart
  display (below).
- **Any other screen** (a TV): no Previous or Next, nothing that looks tappable, and the phone
  hint. The d-pad's left and right and the media keys' previous and next track move the page if
  the device hands them to the page (below); there is no third hint, since that is unconfirmed.
- Which: `CastReceiverContext.getDeviceCapabilities()` once the framework is `READY`, its
  `TOUCH_INPUT_SUPPORTED` ("Touch input support. Examples of Cast-enabled device that support touch
  input include Google Nest Hub and Google Nest Hub Max",
  https://developers.google.com/cast/docs/reference/caf_receiver/cast.framework.system; "Provides
  device capabilities information once the system is ready, otherwise it will be null. If an empty
  object is returned, the device does not expose any capabilities information",
  cast.framework.CastReceiverContext); until then, or when it says nothing, `navigator.maxTouchPoints > 0`.

**Touch and keys on Cast devices: what is documented and what was read in the framework.**
Google documents no keyboard or touch API for a custom Web Receiver that doesn't play media
(the smart-display guide, https://developers.google.com/cast/docs/web_receiver/optimize-smart-displays,
covers only the media controls' slots; `cast.framework.ui.Controls` "Provides interface for
configuring controls on touch-enabled devices"). Read in the framework script and its modules
(2026-12-09): on a smart display it puts `<touch-controls>` on `document.body`, fixed over the
whole page (z-index 1000000); with no media loaded its playback layer is turned off, but the
element still receives the touches, so ours are read on the window. On a plain Chromecast or
Google TV (device type "display, no touch, no d-pad UI") it loads `controls_key_handler`, which
listens for `keydown` on the document and acts (play, pause, seek ±10 s on left and right) only
while a media session is playing or paused: with none, it logs "Unhandled keydown event" and
leaves the key to the page. On devices with the framework's d-pad UI it loads `controls_dpad_tv`
and stops key events on its own element. Whether a given TV's remote sends key events to the page
at all (and which: `ArrowLeft` / `ArrowRight`, `MediaTrackPrevious` / `MediaTrackNext`) is not
documented and was not tried on a device: the receiver handles those four if they come, read on
the window in the capture phase (before any element's own handler).
- A picture still arriving: its frame, empty, with its caption, so the layout doesn't move when it
  lands. A picture given up (`noPicture`, a part that doesn't add up, a type it doesn't take, over
  the budget, or no part for 30 s, `PICTURE_WAIT_MS`): no frame, laid out as without one. The text
  is complete before any picture.
- A step from a later `steps` message not there yet: its page without text.
- Waiting (no deck yet, or after `stop`): a cast icon. A deck it can't read: the same. Every sender
  gone without `stop` (the phone's screen off, the app in the background, Wi-Fi lost): the recipe
  stays as it was for 30 minutes (`AWAY_KEEP_MS`; touch and keys still move it), so a phone that
  comes back finds it and resends the deck; then a broken-link icon, the recipe gone, and the app
  closes itself after 15 s (`ENDED_CLOSE_MS`) unless a phone comes back. With nothing on the
  screen, the broken-link icon comes at once. No words on these screens: the receiver has no
  translations.
- Awake: while a recipe shows and a phone's message or a move on the screen came within the last
  2 hours (`KEEP_AWAKE_MS`), the receiver keeps the device's screen on (`screenKeeper` in
  `receiver.js`): the Screen Wake Lock API where the device has it, and a muted, looping,
  almost transparent 2 px video of a canvas (a MediaStream: nothing fetched, no CSP change), because
  `disableIdleTimeout` alone doesn't stop a Chromecast with Google TV's ambient mode (above). No
  audio and no media session: senders see no media. After 2 hours with nothing happening, or at
  the end screen, it lets go and the device's own screensaver may take over.

Code: `receiver-core.js` (the rules, no DOM: node tests it with the fixture's messages,
`node --test cast-receiver/test/`, CI job `functions`), `receiver.js` (drawing, with
`textContent` only, and the Cast framework), `main.js` (starts it on a device), `index.html`,
`receiver.css`.

**Demo mode**: `demo.html` and `demo.js` draw a bundled sample (the fixture's decks, drawn stand-in
pictures sent through the same parts) without the Cast framework, on localhost only, and are not
deployed (`firebase.json` `ignore`). From the repository root:
`python3 -m http.server 8765 --bind 127.0.0.1 --directory cast-receiver`, then
`http://127.0.0.1:8765/demo.html?deck=sample&page=0&theme=dark` (`deck=sample|own|plain|many|ru`,
`page=<n>`, `theme=light|dark`, `pictures=on|none|slow`, `screen=waiting|ended|unsupported`,
`input=touch|tv`: a touch screen's Previous and Next, or a TV, the default; the demo adds an
English touch hint to the fixture's decks). `simulate=swipeLeft,tapNext,key:ArrowRight,...`
(also `swipeRight`, `tapPrevious`, `tapMiddle`) plays synthetic input after load; what the screen
would send the phones goes into the hidden `#demo-log` (`--dump-dom` in headless Chrome).

## Lifecycle

1. The person taps the Cast button (or the app's own "Show on the big screen" route picker) and
   picks a device; the sender starts a session with the app id. The device loads this page.
2. The channel connects; the receiver sends `ready`. The sender sends the `deck` messages, then
   for each picture in `castPictureOrder`: downsize (`CAST_PICTURE_SIZES`), plan
   (`castPicturePlan`), then `castPictureMessages` for each taken one in order and
   `castNoPictureMessage` for the rest. Text first, so the recipe reads at once.
3. Previous / Next on the phone: `castPageMessage` with `castPreviousPage` / `castNextPage`; the
   receiver answers. On the screen (touch, keys): the receiver moves and sends `page` to every
   phone ("Moving between pages").
4. Stop, the recipe left or deleted: the sender sends `stop`, then ends the session and stops the
   receiver app. The phone's screen turning off (on its own or with the power button) or the app
   going to the background does **not** end it (changed 2026-12-16 on the owner's report that
   showing stopped with the phone's screen): Android's session lives in Play services and goes
   on; iOS's SDK suspends it and resumes it when the app is active again (the app runs discovery
   for that while it is suspended, and gives up 20 s after coming back without it). A connected
   screen (cable, mirroring) still ends then: a stopped activity / background scene can't draw it.
5. The phone vanishing without `stop` (its screen off, the app in the background or killed, Wi-Fi
   lost): the receiver keeps the recipe for 30 minutes (`AWAY_KEEP_MS`), then shows its end screen
   and closes itself 15 s later; a sender that reconnects within either time resends the deck
   (`ready` on connect, as in 2).

## For the Android and iOS agents (hand-off)

**What a sender must do**

- Read the app id from `GoogleCast.xcconfig`: Android `BuildConfig.CAST_RECEIVER_APP_ID` (done,
  `androidApp/build.gradle.kts`); iOS: the build setting `CAST_RECEIVER_APP_ID` is already in
  every configuration through `Version.xcconfig`'s `#include` (checked with
  `xcodebuild -showBuildSettings`); put it into Info.plist yourself (e.g. a
  `CastReceiverAppID` key = `$(CAST_RECEIVER_APP_ID)`) and the Bonjour service
  `_$(CAST_RECEIVER_APP_ID)._googlecast._tcp` beside `_googlecast._tcp` in `NSBonjourServices`
  (https://developers.google.com/cast/docs/ios_sender/ios_permissions_changes). **Empty means
  off**: no Cast SDK start, no discovery, no Cast button, no Local Network prompt, nothing changed
  on the recipe page. On iOS an empty id would make the Bonjour entry `__googlecast._tcp`: leave
  the entry out (or don't start the SDK) when it is empty, and check what Info.plist ends up with.
- Use the namespace `CAST_NAMESPACE` and a plain string channel (Android `CastSession.sendMessage`,
  iOS `GCKGenericChannel` / `sendTextMessage`). Don't send before the channel is connected.
- Build the deck from the same `castDeckOf(recipe)` the second screen uses (the page's recipe with
  its "at home" marks), the same facts (`castFacts` on Android) and pictures (`CastPictures`), and
  the texts from the app's strings: `recipe_ingredients`, `recipe_tip`, `recipe_cast_hint`,
  `recipe_image_caption`, `recipe_image_steps_caption`, `recipe_cast_step` (step, of) and the
  plural `recipe_cast_more` (iOS: its twins). `lang` is the app's language tag, `dark` the
  phone's theme.
- Send in this order: the deck messages, then pictures (above). Resend the deck (same id) on a
  theme or app-language change and on `need`; resend deck and pictures on a reconnect or session
  resume (the receiver may have been reloaded); a new deck id when the recipe or its pictures
  change (an edit while showing, `castPageIn` keeping the page).
- Previous / Next: `castPageMessage`; the phone's bar ("Step 2 of 5", Previous, Next, Stop) is
  today's `CastControlBar` / `RecipeCastBar`, fed by the same page state.
- **The screen moves too (added 2026-12-09, the owner on a Nest Hub: "I need a way to control
  steps from the screen")**. Each sender must now:
  1. Read `CastReceiverMessage.Page(deckId, page)` from `castReceiverMessageOf` (iOS: port the
     new case and the fixture's new `receiverMessages` rows).
  2. Keep `pending`, the number of its own `castPageMessage`s not yet answered: +1 on each send,
     0 on (re)connect and on sending a new deck.
  3. On `Page` for its current deck id: `pending = max(0, pending - 1)`; if `pending == 0`, set
     its page to `castPageIn(page, deck)` exactly as its own Previous / Next would (the bar's
     "Step N of M", Previous / Next enabled, the framed step in the method, the page kept for the
     next deck resend), **without sending anything**: no `page`, no deck. Another deck id: ignore.
  4. Send the touch hint: `CastWireTexts(touchHint = ...)` from a new string, en "Tap or swipe
     to move between steps." (Android `recipe_cast_touch_hint` in every language, iOS its twin);
     `castDeckMessages` puts it in `labels.touchHint`. The receiver chooses which hint to show.
  5. Nothing else changes: no new button, Stop stays on the phone only.
- Stop rules (since 2026-12-16): Stop, leaving or deleting the recipe, the session ending or the
  device going away end it, with no message; the app going to the background or the phone's
  screen turning off don't (Lifecycle, 4). On stop: `castStopMessage`, then end the session
  stopping the receiver (Android `SessionManager.endCurrentSession(true)`, iOS
  `GCKSessionManager.endSessionAndStopCasting(true)`). Keep the phone awake on every recipe page
  (showing or not).
- Pictures are read off the main thread; downsizing uses `CAST_PICTURE_SIZES` (long edge, JPEG
  quality), never enlarging, metadata dropped (a fresh JPEG).
- Ignore receiver messages you don't know (`castReceiverMessageOf` returns null).

Android's `GoogleCastSender.onReceiverMessage` has a placeholder `is CastReceiverMessage.Page -> Unit`
(added only so it compiles): replace it with the steps above.

**Kotlin that exists** (`RecipeCastWire.kt`): `castDeckMessages`, `castPageMessage`,
`castStopMessage`, `castNoPictureMessage`, `castPictureMessages`, `castPictureOrder`,
`castPicturePlan`, `castReceiverMessageOf` / `CastReceiverMessage`, `castJsonBytes`, `CastJson`,
`castStepPictureId`, `CAST_DISH_PICTURE_ID`, the constants above, `CastWireTexts`,
`CastWirePictures`, `CastPictureSize`. Navigation stays `castNextPage` / `castPreviousPage` /
`castPageIn` in `RecipeCast.kt`.

**Fixture to port**: `shared/src/androidHostTest/fixtures/recipe_cast_wire.json` (read its
`_comment`), run by `RecipeCastWireFixtureTest`; the iOS port runs every section of it
(`constants`, `decks` including the split `expectShape` case, `pictures`, `messages`,
`pictureOrder`, `picturePlan`, `receiverMessages`, `jsonStrings`, `capped`), e.g. in
`iosApp/RecipeConfigCheck/check.sh` beside `recipe_cast.json`. Cut texts by Unicode code points
(Swift `unicodeScalars`), never inside one.

## Example

A deck (the fixture's first case, two of its eight ingredients and the last two of its five steps
shown here):

```json
{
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
    "hint": "Move between steps on your phone.",
    "touchHint": "Tap or swipe to move between steps."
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
}
```

Then `{"v":1,"t":"picture","deck":"r1","id":"dish","type":"image/jpeg","bytes":71234,"part":0,"parts":3,"data":"/9j/4AAQ..."}`
and its two other parts, the same for `step-4`, and later `{"v":1,"t":"page","deck":"r1","page":1}`
and `{"v":1,"t":"stop"}`.

## Versioning

`v` is 1. A change a version-1 receiver would draw wrongly (a field's meaning, a new required
field) raises it, in the receiver first (`VERSIONS` gains the new number and keeps 1 while senders
of 1 are in use), then in the senders, which cast only to a receiver whose `ready.versions` has
their version. Added optional fields and new message types need no new version: receivers ignore
what they don't know. The receiver is one page for every app version, so it is deployed before
any app that needs it.
