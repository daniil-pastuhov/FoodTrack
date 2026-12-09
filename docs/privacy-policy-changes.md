# Privacy policy for recipe packs

The policy is hosted outside this repo, at https://daniil-pastuhov.github.io/bestbefore-privacy/
(a language chooser and one page per app language: en, ru, nb, es, de, fr, sv, da), from the
repository `daniil-pastuhov/bestbefore-privacy`, where `build.py` holds the text of every
language, the support, delete and About pages.

That repository is the only description of the policy; this file does not repeat it. Change it
together with any change to what the backend stores, sends or keeps (`functions/src`,
`functions/README.md` "Firestore" and "Profile data"), in all eight languages. Merged so far:

| PR | Merged | What it added |
|---|---|---|
| [#1](https://github.com/daniil-pastuhov/bestbefore-privacy/pull/1) | 2026-11-14 | Paid server recipes |
| [#2](https://github.com/daniil-pastuhov/bestbefore-privacy/pull/2) | 2026-11-14 | The opt-in "Send all products" setting |
| [#3](https://github.com/daniil-pastuhov/bestbefore-privacy/pull/3) | 2026-11-15 | Eight languages, support and delete pages, About page |
| [#4](https://github.com/daniil-pastuhov/bestbefore-privacy/pull/4) | 2026-11-15 | Google may log recipe requests to detect abuse |
| [#5](https://github.com/daniil-pastuhov/bestbefore-privacy/pull/5) | 2026-11-16 | Taste profile, free recipes for signing in, menu sets |
| [#6](https://github.com/daniil-pastuhov/bestbefore-privacy/pull/6) | 2026-11-17 | Staples (2.1.1) |

## Pending: to publish with the release that ships them

Not in the policy yet. Open a pull request in `bestbefore-privacy` with these, in all eight
languages, and merge it when the release that offers them goes out, not before (the live apps
don't offer them). Checked against `functions/README.md` "Recipe pictures" and "Reports" and
`functions/CONTRACT.md` `reportRecipe`.

- **Google Cast ("Show on the big screen" on a Chromecast or Google TV; owner's decision 2026-12-09,
  docs/recipe-setup.md step 14, cast-receiver/PROTOCOL.md).** The recipe you show (title,
  ingredients, steps, tip and its pictures) goes from your phone to the Cast device on your
  network over Google Cast; nothing goes to our server. The Cast device loads our display page
  from Google's Firebase Hosting: an ordinary page request that carries nothing about you or the
  recipe (like any web page, it reaches Google's servers with the device's network address). The
  Google Cast library in the app sends Google its own anonymous diagnostics (discovery and session
  events, device and app information; https://developers.google.com/cast/docs/android_sender/data_disclosure,
  and on iOS the SDK's NutritionLabel.txt). iOS asks for Local Network access the first time Cast is
  used. Publish with the first release whose Google Cast is on (an id in GoogleCast.xcconfig).
- **Recipe pictures.** If you ask for pictures with a recipe from a pack, our server has an image
  model make them (Google's, on Vertex AI, by default) from a short description of the dish that
  our recipe model writes and our server checks. Our server copies nothing you typed into the
  picture request, and it contains no allergens, no taste answers and no identifier of you or
  your device; because the recipe model saw your items, the description may name a food from
  them (for example "a bowl of tomato soup"). The
  pictures are sent to your device with the recipe and kept on our server with it for 7 days for
  retries, then deleted; on your device they stay with the saved recipe until you delete it (they
  are not in the app's backup file, nor in Android's cloud backup). (If the provider is ever switched, for example to OpenAI,
  the policy must name it before the switch: functions/README.md "What a new provider means for
  privacy". The picture switches offer OpenAI already, listed but not switchable until its
  approval flag is turned on.)
- **Black Forest Labs, if pictures are switched to FLUX** (functions/README.md "FLUX by Black Forest
  Labs"). **Owner's decision, 2026-11-18: switching does not wait for this wording.** The code's
  approval flag is on and the FLUX picture option (`bfl/flux-3-image-klein`) can be switched as soon as the functions are
  deployed. The owner's reasoning: no user data goes to the picture model; the picture is
  generated for a generated recipe (the fixed template and the dish brief), which is not user
  data. The wording below is kept, to publish when the policy is next changed. Wording to add to the recipe pictures paragraph and the processor list: "Pictures may
  instead be made by Black Forest Labs (BFL GmbH, Freiburg, Germany), on its servers in the EU. It
  receives the same short English description of the dish and nothing else: no items you typed,
  allergens, taste answers, account or device identifier, or IP address (the request comes from our
  server). Black Forest Labs' terms allow it to keep these descriptions and the pictures made from
  them and to use them to train and improve its models; they state no retention period." Re-read
  the App Privacy / Data safety answers then (no new data type is expected: the description is
  not personal data, and nothing of the person is sent).
- **OpenAI, only if the recipe text (or its fallback) is ever switched to OpenAI** (functions/README.md
  "OpenAI for the recipe text"; the adapter is in, `openaiText`, listed but not switchable:
  `privacy.approved: false`). This one is user data, unlike the pictures: the request carries the
  ticked items (names, dates, quantities), the other items with "Send all products" on, the names
  of the staples, the recipe settings, the taste answers and, after the consent step, the
  allergens (health data, GDPR Art. 9). The policy must name OpenAI (OpenAI, L.L.C. / OpenAI
  Ireland Ltd., as the contract says) as a processor of recipe requests before the flag is turned
  on, with where it processes: the United States by default (no EU data residency is set up).
  Checked on OpenAI's "Your data" page (read 2026-11-19): API data is not used for training by
  default; abuse-monitoring logs are kept up to 30 days; the adapter sends `store: false`, so no
  response is stored for later retrieval, and no identifier of the person, device or account (no
  `user`, no `safety_identifier`). Wording to add to the paid recipes paragraph and the
  processor list: "Recipes from packs may instead be written by OpenAI, in the United States. It
  receives the same request as Google's model would (the items you chose, your recipe settings,
  your taste answers and, if you gave consent, your allergens) and nothing that identifies you or
  your device; OpenAI does not use it to train its models and keeps it for up to 30 days to detect
  abuse." **The allergen consent covers Google only**: its wording (`recipe_allergen_consent_body`,
  both apps, eight languages) says the list goes "to our server and to Google's AI model", so a
  consent given to it does not cover OpenAI. Before OpenAI may write recipes the wording must name
  it too (or say "our AI provider" and the policy name them), in both apps and all eight languages,
  with `ALLERGEN_CONSENT_VERSION` / `AllergenConsent.version` raised so everyone is asked again,
  and that version shipped and live before the approval flag is turned on. Re-read the App Privacy
  / Data safety answers then: no new data type, but a new recipient of the health data and the
  user content.
- **Reports.** If you report a recipe or menu from a pack ("Report this recipe"), we receive the
  reason you chose, any note you write (up to 500 characters), your app's platform, version and
  language, and keep it under your account together with a copy of the reported recipe or menu
  (and its pictures) taken from our server, for 90 days, then delete it. Reports are read by us,
  never sent to an AI model, and change nothing in your balance. If you delete your account, your
  reports (the reason, your note and the copy of the reported recipe or menu) are kept until they
  expire, up to 90 days, but no longer linked to it. Recipes written on your device
  can't be reported and never leave it.

- **Import from photos** ("Recipe from photos", the New recipe sheet's fourth choice; server
  `importRecipe`, off until `config/runtime.import.enabled` is turned on). Prepared in
  `bestbefore-privacy` on the branch `recipe-import`, all eight languages, as a pull request to
  merge when the release that offers the import goes out, and before `import.enabled` is turned
  on for anyone but the owner (functions/README.md "Recipe import", "Before switching it on").
  Checked against that section, functions/CONTRACT.md `importRecipe` and the apps' photo
  preparation (`ImportPhotoPreparer` on both). What it adds: "What the app stores" (the small copy
  of an imported recipe's first photo, not in an exported backup or Android's cloud backup; photos
  a person asks our server to read as the second request they send themselves); "Camera" (also
  photographs recipes to import; the gallery picker gives only the photos picked; photos for an
  import kept in the app's own storage, outside any backup, until the recipe is saved or they are
  removed); "Recipes" (Import from photos read on the phone, free, nothing sent, "Try on this
  device first" included, or by our server, paid, only when the person chooses it); "Recipes from
  our server" (a new paragraph: only the photos, at most 8, the language and the translate choice
  and a request number are sent, no pantry, staples, allergens, taste profile or other
  preferences; photos turned upright, shrunk and re-saved without metadata on the phone and again
  on the server; read by Google's Gemini on Vertex AI's global endpoint under the same terms,
  Google may log the request, photos included, for abuse detection; handled in memory only, never
  stored, logged or returned; the request hash, from which the photos can't be recovered, and the
  recipe for 7 days with the number of photos, the unread ones, the photos' language and whether it
  was translated; the phone keeps the recipe and a small copy of the first photo; photos show
  everything in the frame, so photograph only the recipe and crop screenshots); a report of an
  imported recipe copies the recipe, never the photos; a kept judge copy can be an imported recipe,
  never its photos; the usage log line counts the photos and gives the failure reason, never the
  photos; the processor list (Gemini also reads the photos) and the contract legal basis. Last
  updated date 6 December 2026 (set it to the merge date if it goes out later). The home worker
  (the owner's own test accounts) is not in the policy and changes nothing for other people.

- **Output judge answers, only if `outputJudgeKeepText` is ever turned on** (functions/README.md
  "Prompt injection defences" item 5). With the judge on (`shadow` or `enforce`), our server
  asks Google's model on Vertex AI, a second time, to check the recipe it wrote, and keeps that
  check's answer for 90 days: codes, a score and a short note, with no account, device or request
  identifier and nothing you typed, so it needs no policy line. Keeping the checked recipe text
  with it does: wording to add before turning `outputJudgeKeepText` on: "To improve how recipes
  are written, we may keep a copy of a recipe or menu our server wrote, without anything that
  links it to you or your account, for 90 days, then delete it." The checked text is the
  generated recipe only (it may name foods from your items), never the items, allergens or
  settings you sent.

## Store forms that must say the same

The answers, ready to paste, are in [store-listing/app-store/README.md](../store-listing/app-store/README.md),
section 5; App Privacy step by step in [app-privacy-apple.md](app-privacy-apple.md), Play's form as
`store-listing/google-play/data-safety.csv`. In short, for someone who starts a purchase (nothing of this for anyone else), all
linked to the user, none used for tracking, purpose App Functionality:

| What | App Store App Privacy | Play Data safety |
|---|---|---|
| Packs bought, the refund record, consumption shared with Apple on consent | Purchases > Purchase History | Financial info > Purchase history |
| Firebase user id; buyer identifiers | Identifiers > User ID | Personal info > User IDs |
| Email, when signed in | Contact Info > Email Address | Personal info > Email address |
| Google account name (and photo link), Google sign-in only | Contact Info > Name | Personal info > Name |
| Ticked items (all pantry items with "Send all products" on), the staples' names, settings, the recipe returned (and its pictures, once shipped) | User Content > Other User Content | App activity > Other user-generated content |
| A report's reason and note, with a copy of the reported result (once shipped) | User Content > Other User Content | App activity > Other user-generated content |
| Photos of a recipe a person asks our server to read (Import from photos, once shipped): handled in memory, never stored by us | Photos or Videos (see docs/app-privacy-apple.md) | Photos and videos > Photos, processed ephemerally, optional |
| Allergens, only after the consent step | Health & Fitness > Health | Health and fitness > Health info (not ephemeral) |
| App Check, IP-based rate limiting, request logs | no extra type (**Check**): the server stores no device identifier or IP address; Google's request logs keep the IP for 30 days | Device or other IDs (already declared): add Fraud prevention, security and compliance |
| Crash reports (everyone, release builds) | Diagnostics > Crash Data, Other Diagnostic Data; Identifiers > Device ID; not linked | Crash logs, Diagnostics, Device or other IDs; required, purpose Analytics |

The apps ask Apple for the email only, and the server clears the name and photo Google supplies
from the account's main record, but Firebase Authentication keeps a copy in the Google provider
entry until the account is deleted, so the name is declared for Google sign-ins. The allergen
list is declared as health data on both stores (and in `iosApp/FoodTracker/PrivacyInfo.xcprivacy`).
