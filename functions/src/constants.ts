/** Fixed facts the backend relies on. Runtime-tunable values live in `config/runtime` (see RuntimeConfig in model.ts). */

export const ANDROID_PACKAGE = "com.foodtracker.android";
export const IOS_BUNDLE_ID = "com.foodbest.ios";

/**
 * Firebase app ids (App Check `appId`) of the two clients, from the committed
 * androidApp/google-services.json and iosApp/FoodTracker/GoogleService-Info.plist. verifyPurchase
 * accepts Play purchases only from the Android app and App Store purchases only from the iOS app.
 */
export const ANDROID_FIREBASE_APP_ID = "1:1035101174561:android:8a5a6e0a9fca3573f0dc60";
export const IOS_FIREBASE_APP_ID = "1:1035101174561:ios:27d1027b9220f5d1f0dc60";

/**
 * Namespace of the purchase account token: UUIDv5(PURCHASE_TOKEN_NAMESPACE, uid). Clients set it as
 * Play's obfuscatedAccountId and Apple's appAccountToken (see CONTRACT.md). Never change it: every
 * purchase made with the old value would stop matching.
 */
export const PURCHASE_TOKEN_NAMESPACE = "6f2b3c1e-8d4a-4b7e-9c35-2a1f0e7d5b48";

/**
 * App Check replay protection on generateRecipe, verifyPurchase, mergeBalance, deleteAccount and
 * registerAppleSignIn: each call must carry a fresh
 * limited-use token, which the server consumes (both clients request limited-use tokens for every
 * callable). The function's service account needs the "Firebase App Check Token Verifier" role
 * (roles/firebaseappcheck.tokenVerifier). A replayed token arrives with `alreadyConsumed: true`
 * and is refused in index.ts; the framework itself lets it through.
 */
export const CONSUME_APP_CHECK_TOKENS = true;

/** Region of every function. Clients must call the callables in this region. */
export const REGION = "europe-west1";

/** Credits per unit of each consumable product. The store's signed quantity multiplies these. */
export const PRODUCT_CREDITS: Readonly<Record<string, number>> = {
  recipes_10: 10,
  recipes_50: 50,
  recipes_100: 100,
};

/**
 * What a generation is: a recipe or a menu written from the pantry, or a recipe read from photos
 * (`importRecipe`, CONTRACT.md "Recipe import"). Every generation shares the reservation, settle,
 * recovery (getGeneration) and sweeper; an import has its own prompt, checks and price.
 */
export type GenerationKind = "recipe" | "menu" | "import";

/** Days of a menu set (`generateRecipe` `days`); a request without `days` is a DEFAULT_MENU_DAYS menu. */
export const MENU_DAYS = [1, 2, 3, 4] as const;
export type MenuDays = (typeof MENU_DAYS)[number];
export const DEFAULT_MENU_DAYS: MenuDays = 3;
/** Courses of a menu set (`generateRecipe` `courses`): 1 is the main course alone (coursesFor). */
export const MENU_COURSES = [1, 2, 3] as const;
export type MenuCourses = (typeof MENU_COURSES)[number];

/**
 * The priced variants of a request: a recipe, or a menu of D days and C courses (`menu3x2` is a
 * 3-day 2-course menu, which the wire table also calls `menu2`): 4 x 3 = 12 menu variants.
 */
export type CostKey = "recipe" | `menu${MenuDays}x${MenuCourses}`;
export const COST_KEYS: readonly CostKey[] = [
  "recipe",
  ...MENU_DAYS.flatMap((d) => MENU_COURSES.map((c): CostKey => `menu${d}x${c}`)),
];

/** Credits of a menu set, keyed by days, then courses, as strings (the wire's `costs.menuSets`). */
export type MenuSetCosts = Readonly<Record<`${MenuDays}`, Readonly<Record<`${MenuCourses}`, number>>>>;

/**
 * The table in force, exactly as sent to clients (CONTRACT.md "Costs"). `menu2` and `menu3` are
 * the 3-day row of `menuSets`, kept for clients from before menu sets; build a table with
 * costsOf so they can never disagree.
 */
export interface Costs {
  readonly recipe: number;
  readonly menu2: number;
  readonly menu3: number;
  readonly menuSets: MenuSetCosts;
  /**
   * A single recipe with a generated picture of the dish (`generateRecipe` `image: "dish"`,
   * CONTRACT.md "Capability `acceptsRecipeImage`"). Absent when pictures are off: turned off in
   * `config/runtime.costs` (`recipeImage: 0`), the provider is "off", or the selected provider and
   * model have no per-image price (model.ts parseRuntimeConfig). The apps offer a picture only
   * while the table has this key.
   */
  readonly recipeImage?: number;
  /**
   * A single recipe with a picture of the dish and pictures of up to `image.maxStepImages` of its
   * steps (`image: "steps"`), the whole price. Absent when that level is off: whenever
   * `recipeImage` is absent, `recipeImageSteps: 0`, or `maxStepImages` is 0.
   */
  readonly recipeImageSteps?: number;
  /**
   * A recipe read from photos (`importRecipe`, CONTRACT.md "Capability `acceptsRecipeImport`").
   * Present only while the import is on (`config/runtime.import.enabled`) and priced
   * (`config/runtime.costs.recipeImport`, default DEFAULT_RECIPE_IMPORT_COST; 0 turns it off);
   * model.ts parseRuntimeConfig adds it last, so it never appears while the import is off. The apps
   * offer the server's reader only while the table has this key and a response said
   * `acceptsRecipeImport`.
   */
  readonly recipeImport?: number;
}

export function costsOf(recipe: number, menuSets: MenuSetCosts, recipeImage?: number, recipeImageSteps?: number): Costs {
  const row = menuSets[`${DEFAULT_MENU_DAYS}`];
  return {
    recipe, menu2: row["2"], menu3: row["3"], menuSets,
    ...(recipeImage !== undefined ? { recipeImage } : {}),
    ...(recipeImage !== undefined && recipeImageSteps !== undefined ? { recipeImageSteps } : {}),
  };
}

/** Credits of a request's variant in a table. */
export function costOf(costs: Costs, key: CostKey): number {
  if (key === "recipe") return costs.recipe;
  const [d, c] = key.slice(4).split("x") as [`${MenuDays}`, `${MenuCourses}`];
  return costs.menuSets[d][c];
}

/**
 * Credits per request. The server is the only place that decides cost: `config/runtime.costs` may
 * override this table (validated in model.ts), every response that carries `balance` also carries
 * the table in force, and the reservation stores the cost it charged, which settle uses. A menu
 * set's default is days + courses - 1 credits (one credit more per day or course added).
 */
export const DEFAULT_MENU_SETS: MenuSetCosts = {
  "1": { "1": 1, "2": 2, "3": 3 },
  "2": { "1": 2, "2": 3, "3": 4 },
  "3": { "1": 3, "2": 4, "3": 5 },
  "4": { "1": 4, "2": 5, "3": 6 },
};
/**
 * A recipe with a picture: twice a recipe by default (README "How the money works", "Recipe
 * pictures"). A `config/runtime.costs` override without `recipeImage` gets twice its own
 * `recipe` (at most COST_MAX); `recipeImage: 0` turns pictures off.
 */
export const DEFAULT_RECIPE_IMAGE_COST = 2;
/**
 * A recipe with the dish's picture and up to DEFAULT_MAX_STEP_IMAGES step pictures: three times a
 * recipe by default (at most three pictures of about USD 0.034 plus the text, against at least
 * 3 x USD 0.106 net). An override without `recipeImageSteps` gets three times its own `recipe`;
 * `recipeImageSteps: 0` turns the level off.
 */
export const DEFAULT_RECIPE_IMAGE_STEPS_COST = 3;
export const DEFAULT_COSTS: Costs = costsOf(1, DEFAULT_MENU_SETS, DEFAULT_RECIPE_IMAGE_COST, DEFAULT_RECIPE_IMAGE_STEPS_COST);

/** The picture levels of `generateRecipe` `image` (CONTRACT.md "Capability `acceptsRecipeImage`"). */
export const IMAGE_LEVELS = ["dish", "steps"] as const;
export type ImageLevel = (typeof IMAGE_LEVELS)[number];
/** Step pictures beside the dish's at most, by default (`config/runtime.image.maxStepImages`, 0 to MAX_STEP_IMAGES_LIMIT). */
export const DEFAULT_MAX_STEP_IMAGES = 2;
export const MAX_STEP_IMAGES_LIMIT = 4;
/** An override is refused (defaults used) unless every cost is an integer in [1, COST_MAX]. */
export const COST_MAX = 100;

/**
 * Timings per kind. The reservation deadline is at least the longest a live invocation can spend on
 * the LLM, and the sweeper only touches a reservation SWEEP_GRACE_MS after its deadline.
 */
export const TIMINGS: Readonly<Record<GenerationKind, { llmAbortMs: number; reservationMs: number }>> = {
  recipe: { llmAbortMs: 40_000, reservationMs: 60_000 },
  menu: { llmAbortMs: 120_000, reservationMs: 180_000 },
  // A recipe read from up to IMPORT.maxImagesLimit photos (IMPORT): the vision call reads every
  // photo and writes a whole recipe, so it gets longer than a recipe: 75 s + the judge's 15 s = 90 s
  // inside the 105 s reservation.
  import: { llmAbortMs: 75_000, reservationMs: 105_000 },
};
/**
 * The optional output judge (config/runtime `outputJudge`, README "Prompt injection defences"
 * item 5). It only classifies a validated answer, so it runs on a lite model by default: `model`,
 * the GEMINI_JUDGE_MODEL parameter's default (Gemini 3.5 Flash-Lite on Vertex AI, `global`,
 * GA, model page and "Model versions" on docs.cloud.google.com, read 2026-11-18), priced by
 * JUDGE_PRICES below, with the lowest thinking its model takes (MINIMAL for Flash-Lite;
 * adapters/gemini.ts judgeThinkingConfigFor), never the generator's GEMINI_THINKING_LEVEL.
 *
 * Its answer is a small JSON object (adapters/gemini.ts JUDGE_SCHEMA): the `verdict` that alone
 * decides, then `where`, up to `maxIssues` issue codes, a `quality` of 1 to 5 and a `note` of
 * at most `noteChars` characters, for the owner's analysis (core/judgeLog.ts). Pretty-printed that
 * is about 30 tokens of structure and at most ~60 of note. A verdict-only answer measured 7 to 14
 * output tokens (2026-11-18, thinking reported as 0), but at a 32-token limit one in 15 stopped
 * with MAX_TOKENS after 10 visible tokens, so MINIMAL ("the fewest possible tokens for thinking",
 * not none) seems to take ~20 tokens of the budget unreported: `maxOutputTokens` 160 covers all
 * of it, and an answer still cut in its note keeps its verdict (parseJudgeAnswer). Output plus
 * thinking observed above `tokenCeiling` (2 x maxOutputTokens) aborts the call, and the
 * reservation books it at `tokenCeiling` output-priced tokens (was 2,048 at LOW thinking).
 *
 * `abortMs`: measured on Vertex AI (global), the lite judge answered 14 of 15 verdict-only calls
 * in 0.7 to 1.4 s, a 4 x 3 menu of 5,230 input tokens included (the largest menu is at most
 * ~26,500), and the described answer on that menu (5,794 input, 28 output tokens) in 1.7 s; one
 * 2-day menu took 25 s. 10 s and 20 s are 6 to 12 times the usual time, so only such an outlier
 * is cut (under `enforce` an infrastructure failure, refunded; under `shadow` only logged), and
 * llmAbortMs + abortMs stays below reservationMs for both kinds (40 + 10 < 60, 120 + 20 < 180).
 */
/**
 * Every judge answer is kept for the owner's analysis (core/judgeLog.ts, README item 5): one
 * `judgeAnswers/{random id}` document per judged generation, never the uid, deleted by the
 * Firestore TTL policy on `judgeAnswers.expiresAt` `keepDays` after it was written
 * (docs/recipe-setup.md). The judged text only while config/runtime `outputJudgeKeepText` is on,
 * cut to `textMaxChars`.
 */
export const JUDGE_LOG = {
  collection: "judgeAnswers",
  keepDays: 90,
  textMaxChars: 200_000,
} as const;

export const JUDGE = {
  model: "gemini-3.5-flash-lite",
  maxOutputTokens: 160,
  tokenCeiling: 320,
  maxIssues: 3,
  noteChars: 200,
  abortMs: { recipe: 10_000, menu: 20_000, import: 15_000 } as Readonly<Record<GenerationKind, number>>,
} as const;

/**
 * The weekly prompt review (core/promptReview.ts, README "Weekly prompt review"): every Monday the
 * scheduled function weeklyPromptReview reads the past ISO week's `judgeAnswers`, counts them in
 * code, and sends the counts, a bounded sample of the answers that were not ok or scored low, and
 * the generator's and the judge's current instructions (built from code, never stale) to one text
 * model, which answers with advice: recurring problems, their evidence, a likely cause, and a
 * before → after wording change, kept apart for the writer's prompt and for the judge. It never
 * changes a prompt: prompts are code, and the report is advice for the owner.
 *
 * `model`: the PROMPT_REVIEW_MODEL param's default, Gemini on Vertex AI (provider "google"), the
 * recipe text's default model: the registry has no stronger Gemini tier priced. Booked at the google text
 * provider's prices (config/runtime.prices over DEFAULT_PRICES).
 *
 * The budget, per run: the input is bounded in bytes (every token covers at least one byte), so
 * at most `maxInputBytes` input tokens; output plus thinking observed above `tokenCeiling` aborts
 * the call. Worst case at the default prices: 64,000 x 1.50 + 12,000 x 7.50 = 186,000 micro-USD
 * (USD 0.19). That worst case is reserved against the day's spend ceiling before the call, like a
 * generation's, and the measured cost settled into `stats/{day}.spentMicroUsd` (and
 * `promptReviewMicroUsd`). Fewer than `minAnswers` answers in the week: no call, cost 0.
 *
 * The sample: answers whose verdict is not ok, that failed, that name an issue, or that scored
 * `lowQuality` or less, grouped by their worst code and taken round-robin, at most `perGroup` a
 * group and `maxSamples` in all, each judged text cut to `textChars` and all of them to
 * `sampleChars` characters of JSON. Reports are kept `keepDays` (TTL on `promptReviews.expiresAt`).
 */
export const PROMPT_REVIEW = {
  collection: "promptReviews",
  model: "gemini-3.8-flash",
  thinkingLevel: "LOW",
  windowDays: 7,
  minAnswers: 20,
  /** Answers read at most for one week (pages of 500); more are counted as truncated. */
  readMax: 5_000,
  lowQuality: 3,
  maxSamples: 30,
  perGroup: 6,
  textChars: 2_000,
  noteChars: 200,
  sampleChars: 32_000,
  maxInputBytes: 64_000,
  maxOutputTokens: 6_000,
  tokenCeiling: 12_000,
  abortMs: 240_000,
  /** A run marked running longer ago than this is taken as dead and may be run again. */
  staleRunMs: 10 * 60_000,
  keepDays: 365,
  /** The answer's caps: problems per list, and characters per field. */
  maxProblems: 5,
  maxExampleIds: 5,
  chars: { summary: 800, title: 120, cause: 600, before: 800, after: 1_200 },
} as const;

/**
 * The weekly app report (core/weeklyReport.ts, README "Weekly app report"): made by the Monday job
 * beside the prompt review, no model call. `weeklyReports/{YYYY-Www}`, kept (no TTL: a few KB of
 * totals a week, nothing about a person). Read caps: judge answers counted for the second check's
 * spend, purchases refunded in the week; `labelChars`: each field of the email's log line at most;
 * `historyWeeks`: the console's last weeks.
 */
export const WEEKLY_REPORT = {
  collection: "weeklyReports",
  judgeReadMax: 5_000,
  refundReadMax: 500,
  labelChars: 300,
  historyWeeks: 6,
} as const;

/**
 * The owner's report emails (core/reportEmail.ts, adapters/gmailSmtp.ts, README "Report emails"):
 * the weekly app report and the weekly prompt review, sent by the Monday job through the owner's own
 * Gmail over SMTP (implicit TLS on 465, TLS 1.2 at least), from and to the address in the secret
 * REPORT_EMAIL. Short timeouts and no retry, so a slow server cannot hold the job or send twice;
 * `staleSendingMs`: a send claimed longer ago than this and never recorded may be forced again by
 * hand (`--force`). `historyWeeks`: the trend table's weeks. `modelChars`: the prompt review's
 * model text is cut again to these when it is put in an email.
 */
export const REPORT_EMAIL = {
  brand: "BestBefore",
  smtpHost: "smtp.gmail.com",
  smtpPort: 465,
  connectionTimeoutMs: 10_000,
  greetingTimeoutMs: 10_000,
  socketTimeoutMs: 30_000,
  dnsTimeoutMs: 10_000,
  staleSendingMs: 10 * 60_000,
  historyWeeks: 6,
  modelChars: { summary: 800, title: 120, cause: 600, before: 800, after: 1_200, exampleId: 64, code: 40 },
  maxProblems: 5,
  maxExampleIds: 5,
} as const;

/**
 * A recipe's picture (README "Recipe pictures"): made after the text passed every check, within
 * the same reservation, so a recipe with pictures reserves `reservationExtraMs[level]` more.
 *
 * Shape: every provider is asked for `aspectRatio` (4:3, the apps' picture frame) at its 1K size
 * (Vertex: 1200 x 896; OpenAI: its nearest landscape size, adapters/image.ts).
 *
 * Calls and their time (core/recipeImage.ts): the dish's picture first, then, only when it was
 * made, the step pictures, at most `maxParallel` at once (four simultaneous calls to the Vertex
 * model gave three 429s; one recipe never sends more than two). Each attempt is aborted after
 * `abortMs`; a retryable failure (429, 5xx) is retried after a jittered backoff
 * (`retryBaseMs` x 2^(n-1) x 0.5..1.5) while at most `maxAttempts` attempts are made and at least
 * `minAttemptMs` is left of the picture's budget: `budgetMs.dish` from the start of the pictures for
 * the dish's, `budgetMs.steps` from the same start for the step pictures. The arithmetic (text 40 s +
 * judge 10 s before any picture; JUDGE.abortMs.recipe): dish 40 + 10 + 50 = 100 s inside the 115 s reservation
 * (60 + 55); steps 40 + 10 + 100 = 150 s inside the 165 s reservation (60 + 105) and the 180 s
 * function timeout. The apps wait 130 s (dish) and 190 s (steps).
 *
 * A picture provider may set longer times for its own attempts while it is the selected model
 * (`timing` on its descriptor, providers/types.ts; read through providers/registry.ts
 * imageTimingOf): `abortMs`, `budgetMs` and `reservationExtraMs`, each defaulting to the values
 * here. Only Black Forest Labs does (adapters/bfl.ts): attempt 45 s, dish 65 s, reservation +68 s.
 *
 * Delivery (adapters/imageNormalize.ts): a provider's JPEG of at most `passThroughMaxEdge` pixels on
 * its longer side and `passThroughMaxBytes` bytes is delivered as it came (its header and size read
 * without decoding); anything else is decoded and re-encoded to a JPEG of at most `maxEdge` at
 * `jpegQuality`, no metadata. A provider's answer larger than `maxInputBytes` is refused without
 * decoding, and a re-encoded picture is at most `maxOutputBytes`. Either way one picture per
 * Firestore document (1 MiB limit), and three in one response are at most 3 x 800,000 base64 bytes.
 */
export const IMAGE = {
  aspectRatio: "4:3",
  abortMs: 35_000,
  budgetMs: { dish: 50_000, steps: 100_000 } as Readonly<Record<ImageLevel, number>>,
  reservationExtraMs: { dish: 55_000, steps: 105_000 } as Readonly<Record<ImageLevel, number>>,
  minAttemptMs: 20_000,
  /**
   * The fallback is still asked with up to this much less than `minAttemptMs` left: a first attempt
   * given exactly the time that keeps `minAttemptMs` for the fallback ends a little after its timer
   * (the abort travels through the adapter), so a strict check would never ask the fallback after
   * a timeout.
   */
  handoffMs: 2_000,
  maxAttempts: 4,
  retryBaseMs: 2_000,
  maxParallel: 2,
  /** Vertex's 1K 4:3 picture (1200 x 896, about 200-260 KB at its quality 85) passes through. */
  passThroughMaxEdge: 1280,
  passThroughMaxBytes: 400_000,
  maxEdge: 1200,
  jpegQuality: 80,
  /** A provider's answer: a 1K picture is well under both (1,536 px on the long side at most). */
  maxInputBytes: 8 * 1024 * 1024,
  maxInputPixels: 1600 * 1600,
  maxOutputBytes: 600_000,
  /** The text model's `imageBrief`: plain English, these many characters at most. */
  briefMaxChars: 200,
  briefMinChars: 10,
} as const;

/**
 * The recipe text's default provider and model, when neither the TEXT_PROVIDER / GEMINI_MODEL
 * parameters nor `config/runtime.text` say otherwise: Gemini on Vertex AI (adapters/gemini.ts),
 * no fallback. An out-of-credit failure of another provider falls back to these defaults.
 */
export const DEFAULT_TEXT_SELECTION = {
  provider: "google",
  model: "gemini-3.8-flash",
  fallbackProvider: "",
  fallbackModel: "",
} as const;

/**
 * A picture provider's id: one of the adapters in providers/registry.ts (vertex, openai), or "off"
 * (no pictures). Checked at run time against the registry (model.ts validImageSelection).
 */
export type ImageProvider = string;

/**
 * The picture's default provider, model and fallback model, when neither the IMAGE_PROVIDER /
 * IMAGE_MODEL / IMAGE_FALLBACK_MODEL parameters nor `config/runtime.image` say otherwise
 * (owner's decision 2026-11-17): Vertex AI's Gemini 3.1 Flash-Lite Image (`gemini-3.1-flash-lite-image`:
 * 1K only, 4:3 accepted, `global` only; about 3 s a picture, no thinking), and Nano Banana 2.1
 * (`gemini-nano-banana-2.1`: 1K/2K/4K, `global` only; about 15 s, thinks) as the fallback, at the
 * same provider (model pages on docs.cloud.google.com, read 2026-11-17). An empty
 * `fallbackModel` means no fallback.
 */
export const DEFAULT_IMAGE_SELECTION = {
  provider: "vertex",
  model: "gemini-3.1-flash-lite-image",
  fallbackModel: "gemini-nano-banana-2.1",
  maxStepImages: 2,
} as const;

// The pictures' prices (USD per delivered picture, and the token rates of the models that report
// token counts) are in each provider's adapter (adapters/image.ts vertexImage / openaiImage),
// collected by providers/registry.ts defaultImagePrices / imageTokenPricesOf;
// `config/runtime.prices.imageUsdPerImage` adds to or overrides them, and a provider and model with
// no price make no pictures (the costs table then has no `recipeImage`), so switching to an
// unpriced model can never spend unbooked money.

/** generateRecipe's function timeout; covers the menu path, the longest one. */
export const GENERATE_TIMEOUT_SECONDS = 180;
export const SWEEP_GRACE_MS = 60_000;

/**
 * maxOutputTokens per request, sized from the schema and the validation limits: one dish at
 * "stepByStep" (up to 15 steps), 12 servings and a language that tokenises badly is about 1,800
 * output tokens of JSON; a recipe gets ~2x that. A menu is days x courses dishes plus ~1,000 a day
 * for the day wrappers, `uses` lists and slack, rounded up (the 3-day figures are those from
 * before menu sets: 6 x 1,800 + 3,000 ~ 14,000 and 9 x 1,800 + 3,000 ~ 20,000). The exception is
 * 4 days of 3 courses, 12 x 1,800 + 2,400 = 24,000 (600 a day): held there so that its worst case
 * with the output judge on still fits the per-user daily spend ceiling (README "Spend
 * ceilings"). Thinking may come on top (see THINKING_FACTOR).
 *
 * | days | 1 course | 2 courses | 3 courses |
 * |---|---|---|---|
 * | 1 | 3,000 | 5,000 | 7,000 |
 * | 2 | 5,500 | 9,500 | 13,000 |
 * | 3 | 8,500 | 14,000 | 20,000 |
 * | 4 | 11,500 | 19,000 | 24,000 |
 */
export const MAX_OUTPUT_TOKENS: Readonly<Record<CostKey, number>> = {
  recipe: 4096,
  menu1x1: 3_000,
  menu1x2: 5_000,
  menu1x3: 7_000,
  menu2x1: 5_500,
  menu2x2: 9_500,
  menu2x3: 13_000,
  menu3x1: 8_500,
  menu3x2: 14_000,
  menu3x3: 20_000,
  menu4x1: 11_500,
  menu4x2: 19_000,
  menu4x3: 24_000,
};

/**
 * Thinking tokens are reported to be able to exceed maxOutputTokens, and Gemini 3+ offers no
 * enforceable thinking-token bound (thinking_level is a tier, thinking_budget is deprecated for 3+
 * and was a soft limit before). So the worst case of one call is assumed to be
 * THINKING_FACTOR x maxOutputTokens of output-priced tokens, and a stream observed past that
 * ceiling is aborted as an infrastructure failure.
 */
export const THINKING_FACTOR = 2;

/**
 * Vertex AI list price in USD per 1M tokens for the default model (gemini-3.8-flash, standard
 * tier, prompts <= 200k): 1.50 input, 7.50 output, thinking billed as output. This is the price
 * from 2027-01-01; the introductory 0.75 / 3.75 until then makes these estimates conservative.
 * `config/runtime.prices` overrides it. Update both when the model or Google's price changes.
 * These are the "google" text provider's prices (adapters/gemini.ts googleText) and the output
 * judge's, whichever provider writes the recipe; another text provider's prices are in its adapter.
 */
export const DEFAULT_PRICES = { inputUsdPerMTok: 1.5, outputUsdPerMTok: 7.5 } as const;

/**
 * The output judge's own prices, USD per 1M tokens, by Vertex AI model id (standard tier, global
 * endpoint, prompts <= 200k, thinking billed as output; cloud.google.com/vertex-ai/generative-ai/pricing,
 * read 2026-11-18): the judge is reserved and booked at these, not at the generator's.
 * `config/runtime.prices.textUsdPerMTok["google/<model>"]` overrides an entry or prices another
 * model (model.ts judgePricesOf); a judge model with neither is booked at `prices` (the
 * generator's, as before the judge had its own), so switching the judge to an unlisted Flash model
 * never books less than it costs. Update an entry when Google's price changes.
 */
export const JUDGE_PRICES: Readonly<Record<string, { inputUsdPerMTok: number; outputUsdPerMTok: number }>> = {
  "gemini-3.5-flash-lite": { inputUsdPerMTok: 0.3, outputUsdPerMTok: 2.5 },
  "gemini-3.1-flash-lite": { inputUsdPerMTok: 0.25, outputUsdPerMTok: 1.5 },
};

/**
 * How long a finished generation doc is kept for idempotent retries. Firestore TTL deletes it some
 * time after this (Google documents "typically within 24 hours" of expiry, not a guarantee), so the
 * idempotency window is at least 7 days after the generation finished, and no more is promised.
 */
export const GENERATION_TTL_MS = 7 * 24 * 60 * 60 * 1000;

/**
 * Input-caused failures (safety block, MAX_TOKENS, invalid output) are refunded once per this many
 * credits the account has paid for over its lifetime (net of store refunds), minimum one once it has
 * paid for anything. Later ones are charged.
 */
export const CREDITS_PER_CONTENT_REFUND = 10;

/**
 * Infrastructure failures whose usage is unknown (timeouts, mid-stream errors, token-ceiling aborts,
 * invocations the sweeper settles) cost the worst case, so refunding them for ever would make timing
 * out on purpose free. They are refunded once per this many credits paid over the account's life
 * (net of store refunds), minimum one once it has paid for anything; later ones are charged.
 * Failures with known usage (an error before the model produced anything) are always refunded.
 */
export const CREDITS_PER_TIMEOUT_REFUND = 10;

export const MAX_INGREDIENTS = 30;
/**
 * Names in one request when it carries `optionalIngredients`: the ticked ingredients and the kept
 * optional ones together. The same as MAX_INGREDIENTS, so the model never sees more names than in
 * the largest request without optional items.
 */
export const MAX_TOTAL_INGREDIENTS = 30;
/**
 * Code points of names (ticked and kept optional together) in a request that carries optional
 * items. Chosen so that its worst-case input bound, with the extra instruction lines and the
 * second data block, stays below the worst case of the largest request without them
 * (30 names of 40 code points): README "Spend ceilings" shows the arithmetic, and
 * test/optionalIngredients.test.ts checks it.
 */
export const MAX_OPTIONAL_NAME_CHARS = 1050;
/**
 * Entries of `staples` in one request (the names of the basics a person always has at home,
 * CONTRACT.md "Staples"): a longer list is INVALID_REQUEST, and at most this many are kept. Its own
 * budget, apart from MAX_TOTAL_INGREDIENTS: staples never use up room meant for pantry items.
 */
export const MAX_STAPLES = 20;
/**
 * Code points of the kept staples' names together; an entry that does not fit is skipped and a
 * later, shorter one may still be kept. Chosen so that the largest request of every kind, with
 * every staple at its longest in 4-byte characters, still fits the per-user daily spend ceiling
 * (README "Spend ceilings"; test/staples.test.ts checks it). The apps cap at 400 as well.
 */
export const MAX_STAPLE_NAME_CHARS = 400;
/**
 * Code points of a request's `wish` after normalising and trimming (CONTRACT.md "Wish"): longer is
 * WISH_REFUSED. A wish is on a single recipe only, so the largest menu's worst case is unchanged;
 * the largest recipe with a wish this long in 4-byte characters still fits the per-user daily
 * spend ceiling (README "Spend ceilings"; test/wish.test.ts checks it). The apps cap at 300 too.
 */
export const MAX_WISH_CHARS = 300;
export const MAX_ALLERGENS = 20;
export const NAME_MAX_LENGTH = 40;
export const LANGUAGES = ["en", "nb", "ru", "de", "es", "fr", "it", "pl", "sv", "uk", "da"] as const;

/** deleteAccount requires a sign-in at most this old (non-anonymous accounts). */
export const RECENT_SIGN_IN_SECONDS = 5 * 60;

/**
 * The Cloud KMS key that wraps the data keys of stored Sign in with Apple refresh tokens
 * (adapters/envelope.ts): projects/<project>/locations/<KMS_LOCATION>/keyRings/<KMS_KEY_RING>/cryptoKeys/<KMS_APPLE_TOKEN_KEY>.
 * Created before deploy (docs/recipe-setup.md); only the functions' service account may use it.
 */
export const KMS_LOCATION = "europe-west1";
export const KMS_KEY_RING = "recipe";
export const KMS_APPLE_TOKEN_KEY = "apple-refresh-token";

/** Bound to each stored Apple token as additional authenticated data, with the uid. */
export const appleTokenContext = (uid: string) => `foodtracker/apple-refresh-token/v1/${uid}`;

/** How many `mergedInto` hops a refund follows to find the account that now holds a purchase's credits. */
export const MERGE_CHAIN_MAX = 5;

/** Play purchases granted more recently than this are left to the live verifyPurchase call to consume. */
export const CONSUME_RETRY_MIN_AGE_MS = 60_000;
/** After this many failed consumes the sweeper stops retrying and logs `play_consume_gave_up`. */
export const CONSUME_MAX_ATTEMPTS = 50;
/** Documents the sweeper reads per page, and the most pages per run, for each of its queues. */
export const SWEEP_PAGE = 100;
export const SWEEP_MAX_PAGES = 10;

/** Apple: "Respond within 12 hours of receiving the CONSUMPTION_REQUEST notification." */
export const CONSUMPTION_ANSWER_WINDOW_MS = 12 * 60 * 60 * 1000;

/** How long `config/runtime` is cached in memory per instance. */
export const CONFIG_CACHE_MS = 30_000;

/** Days of production credit grants (net of refunds) the revenue-aware daily spend ceiling looks at. */
export const REVENUE_WINDOW_DAYS = 7;

/** How far back the daily Voided Purchases poll looks (the API allows up to 30 days). */
export const VOIDED_POLL_WINDOW_MS = 3 * 24 * 60 * 60 * 1000;

/**
 * A recipe read from photos (importRecipe, README "Recipe import", CONTRACT.md "Recipe import").
 *
 * Transport: the photos travel inside the callable's JSON as base64 (a callable's body may be up to
 * 32 MB on Cloud Functions 2nd gen; `maxTotalBytes` of photos is about 16 MB of base64). The phone
 * downscales first (longest side 2048 px, JPEG); the server accepts JPEG, PNG and WebP (by their
 * magic bytes, whatever the declared type), refuses HEIC/HEIF and anything else as INVALID_REQUEST,
 * and refuses more than the runtime cap (`config/runtime.import.maxImages`, default
 * `maxImagesDefault`, at most `maxImagesLimit`), a photo over `maxImageBytes`, all of them over
 * `maxTotalBytes` or a photo over `maxInputPixels` as IMPORT_TOO_LARGE, before anything is
 * reserved.
 *
 * Every photo is then decoded and re-encoded in memory (adapters/importImages.ts): turned upright,
 * scaled to at most `maxEdge` on its longer side, a JPEG at `jpegQuality` (`retryQuality` and
 * `retryEdge` when that is still over `maxNormalizedBytes`), with no metadata, so no EXIF or
 * location reaches a provider and every photo has a bounded size and token count. Nothing is
 * written anywhere; the bytes are dropped when the call ends.
 *
 * Tokens: every vision model counts a photo of at most 2048 px at under `inputTokensPerImage`
 * (Gemini 3 at its default high media resolution about 1,120; Claude about 1,600 at 1568 px;
 * OpenAI at high detail about 765), so the reservation books that per photo plus the prompt's
 * bytes. `maxOutputTokens`: a long cookbook recipe of 60 ingredients and 40 steps is about 6,000
 * tokens of JSON; output plus thinking above 2 x that aborts the call (THINKING_FACTOR).
 *
 * The answer's bounds (core/outputSafety.ts checkImportOutput): at most `maxIngredients`
 * ingredients and `maxSteps` steps of at most `stepChars` characters each.
 */
export const IMPORT = {
  maxImagesDefault: 6,
  maxImagesLimit: 8,
  maxImageBytes: 4 * 1024 * 1024,
  maxTotalBytes: 12 * 1024 * 1024,
  maxInputPixels: 40_000_000,
  maxEdge: 2048,
  jpegQuality: 82,
  retryEdge: 1600,
  retryQuality: 72,
  // 8 photos at this size are 9.6 MB of base64: under the Claude CLI's 10 MB piped-input cap
  // (home-worker/server.mjs), so a tester's import can always reach the home server.
  maxNormalizedBytes: 900_000,
  inputTokensPerImage: 3_000,
  maxOutputTokens: 8_192,
  maxIngredients: 80,
  maxSteps: 40,
  stepChars: 1_000,
} as const;
/**
 * "Where to buy it" (README "Grocery catalog", CONTRACT.md `priceGroceryList`): the Kassalapp
 * store codes the owner may list in `config/runtime.grocery.chains` (in the order the apps show
 * them), the list in force while that is absent or invalid (the five chains measured with recent
 * prices on 2026-12-12, docs/design/grocery-plan.md), and priceGroceryList's bounds and caches.
 * Engrossnett (wholesale) is never offered.
 */
export const GROCERY = {
  knownChains: ["MENY_NO", "SPAR_NO", "JOKER_NO", "BUNNPRIS", "ODA_NO", "KIWI", "COOP_NO"],
  defaultChains: ["MENY_NO", "SPAR_NO", "JOKER_NO", "BUNNPRIS", "ODA_NO"],
  /** Entries one priceGroceryList call may carry (the apps send 5 at a time, for progress). */
  maxEntries: 10,
  maxKeyChars: 64,
  maxNameChars: 120,
  /** Kassalapp's `days`: only prices read in this many days come back (at most 90 on the free key). */
  priceDays: 30,
  /** Products asked per name search (no store filter: every chain's). */
  searchPageSize: 10,
  /** A bulk price answer per EAN, absent ones included (Kassalapp updates prices once a day). */
  priceCacheMs: 6 * 60 * 60_000,
  /** A name's match to a product. */
  matchCacheMs: 7 * 24 * 60 * 60_000,
  /** A name that matched nothing is asked again sooner. */
  noMatchCacheMs: 6 * 60 * 60_000,
  cacheMaxEntries: 2_000,
} as const;

/** The import model's verdict on the photos (adapters/importPrompt.ts, the schema's enum). */
export const IMPORT_OUTCOMES = ["recipe", "no_recipe", "several_recipes", "unreadable"] as const;
export type ImportOutcome = (typeof IMPORT_OUTCOMES)[number];
/** What a recipe read from photos costs by default (README "Recipe import", the arithmetic). */
export const DEFAULT_RECIPE_IMPORT_COST = 2;
/** importRecipe's function timeout: the home worker's longest wait, then the normal provider (HOME_WORKER). */
export const IMPORT_TIMEOUT_SECONDS = 300;

/**
 * The home worker (README "Home worker"): recipe text for the owner's own test accounts only,
 * written by a small HTTP server on the owner's computer (home-worker/server.mjs), reached through
 * a tunnel at the https address `config/runtime.homeWorker.url`. Only a request from a listed
 * account (a uid in `testers`, or a verified email in `emails`), while `enabled` and with a
 * `url`, is sent there (POST <url>`path`); the call waits at most `waitMs` (config, within
 * `maxWaitMs`), and on any failure the normal text provider writes the recipe as if the server did
 * not exist. A recipe with pictures gets its text there too; its pictures come from the picture
 * router as for everyone. Each wait comes on top of TIMINGS (the text's abort and the
 * reservation's deadline are lengthened by it).
 *
 * The bounds (functionTimeoutSeconds 300 is generateRecipe's timeout; the apps wait for the
 * callable and then poll getGeneration until 150 s for a recipe and 270 s for a menu or a recipe
 * with pictures from the first send; a generation still IN_PROGRESS after that is never charged
 * twice: Android recovers it later, iOS's "Try again" sends the same request id). The worst case is
 * the server's whole wait and then the normal provider's whole time:
 * - recipe: wait + text 40 + judge 10 = at most 170 s with the 120 s maximum (inside 300 s, past the
 *   apps' 150 s); the default 90 s ends by 140 s.
 * - menu: wait + text 120 + judge 20 + 10 s = 300 s with the 150 s maximum; up to 120 s it ends by
 *   260 s, inside the apps' 270 s.
 * - recipeImage (dish or steps): wait + text 40 + judge 10 + the pictures' budget (dish 50 s, steps
 *   100 s; a provider's own timing may lengthen it, imageTimingOf) + 10 s: with the 110 s maximum
 *   at most 270 s with step pictures, inside the apps' 270 s and the 300 s.
 * - import (a recipe read from photos, importRecipe): wait + text 75 + judge 15 + 10 s = at most
 *   220 s with the 120 s maximum, inside the 300 s; the default 90 s ends by 190 s, inside the
 *   apps' 240 s (CONTRACT.md "Recipe import").
 * test/homeWorker.test.ts checks this arithmetic for every picture provider.
 * - `serverMarginMs`: the server is told to give up this much before the call stops waiting.
 * - `maxResultChars`: the longest answer text accepted (a 4 x 3 menu is about 60 000 characters of
 *   JSON); `maxResponseBytes`: the most of a response body read at all. `maxTesters` / `maxEmails`:
 *   the most uids / emails in the lists; `maxUrlChars`: the longest url.
 * - `secretName`: the Secret Manager secret holding the bearer secret sent to the server, read at
 *   run time (adapters/secretManager.ts SecretReader, like a provider's key: never bound with
 *   defineSecret, so a deploy never needs it); under `minSecretChars` characters it is never sent.
 */
export const HOME_WORKER = {
  path: "/v1/text",
  secretName: "HOME_WORKER_SECRET",
  minSecretChars: 32,
  functionTimeoutSeconds: 300,
  // Measured through the CLI (Sonnet, 2026-11-23): a plain recipe 7 to 55 s; a 3-day 2-course
  // menu 22 s (17 s at effort low), both passing the output checks (README "Home worker").
  waitMs: { recipe: 90_000, menu: 90_000, recipeImage: 90_000, import: 90_000 } as Readonly<Record<"recipe" | "menu" | "recipeImage" | "import", number>>,
  minWaitMs: 1_000,
  maxWaitMs: { recipe: 120_000, menu: 150_000, recipeImage: 110_000, import: 120_000 } as Readonly<Record<"recipe" | "menu" | "recipeImage" | "import", number>>,
  serverMarginMs: 2_000,
  maxResultChars: 200_000,
  maxResponseBytes: 1024 * 1024,
  maxTesters: 20,
  maxEmails: 20,
  maxUrlChars: 300,
} as const;
