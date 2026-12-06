/**
 * importRecipe (CONTRACT.md "Recipe import", README "Recipe import"): one recipe read from one
 * batch of photos. The same money path as generateRecipe (core/generation.ts): validate, refuse
 * before reserving what can be refused (too many or too large photos, a photo that is not an
 * image), reserve the price and the worst-case model spend, ask the model (the home worker first
 * for the owner's test accounts), check the answer, judge it, settle, and answer getGeneration
 * from the same generation document. What is different:
 *
 * - The price is `costs.recipeImport`; the switch is `config/runtime.import.enabled` (off by
 *   default). Off or unpriced since the client saw the table: IMPORT_UNAVAILABLE, nothing reserved.
 * - The prompt (adapters/importPrompt.ts) carries the photos and nothing of the pantry; the photos
 *   are re-encoded without metadata first (adapters/importImages.ts) and live only in memory.
 * - Only a text provider that reads images (`vision` in its descriptor) is asked: when the text
 *   switch names another one, imports go to the deploy default (importTextConfig).
 * - The checks are checkImportOutput's: the text rules of every answer, no pantry, allergen, diet or
 *   quality gate. The model's own verdicts (no recipe, several recipes, unreadable) are settled as
 *   "quality" failures: always given back, outside the content allowance, counted in
 *   infraRefundsPerDay, with their reason on the response (IMPORT_NO_RECIPE, IMPORT_SEVERAL_RECIPES,
 *   IMPORT_UNREADABLE). An answer refused for safety (a suspicious output rule, the model's own
 *   safety block, the judge) is a content failure with reason IMPORT_REFUSED: counted as a prompt
 *   rejection, given back within the account's content allowance as for every recipe.
 * - A recipe found with some photos unreadable is delivered at the full price, naming them
 *   (`unreadImages`; owner's decision 2026-12-06).
 *
 * Nothing of the photos is ever stored or logged: the generation document keeps the request's hash
 * (inputHash, which binds the requestId to the photos), the recipe, the photo count, the 0-based
 * unread photos, the photos' language and whether it was translated.
 */
import { HttpsError } from "firebase-functions/v2/https";
import { capabilitiesOf, importInputHashOf, validateImportRequest, type GenerateResponse, type ImportFailureReason, type ImportRequest } from "../contract";
import { IMPORT, JUDGE, THINKING_FACTOR, TIMINGS, DEFAULT_TEXT_SELECTION } from "../constants";
import { buildImportPrompt, importInputTokenBound } from "../adapters/importPrompt";
import { ImportPhotoError, normalizeImportPhotos } from "../adapters/importImages";
import { newCanary, type PromptImage } from "../adapters/prompt";
import { SUSPICIOUS_OUTPUT_RULES, checkImportOutput, importOutputLanguage } from "./outputSafety";
import {
  generateText,
  judgeWorstCaseMicroUsd,
  logLlmCall,
  promptHashOf,
  reserve,
  runJudge,
  settle,
  withCosts,
  type CallLedger,
  type Outcome,
  type Plan,
} from "./generation";
import { homePlanOf, type HomePlan } from "./homeWorker";
import { blockFlag } from "./buyers";
import { welcomeFlag } from "./welcome";
import { importOn, microUsd, textReservePricesOf, textSelectionOf, uidHash, type RuntimeConfig } from "../model";
import { textProviderById } from "../providers/registry";
import { GenerationError, type Caller, type Deps, type GenerationLimits, type LlmUsage, type TextTarget } from "../ports";

const visionProvider = (provider: string) => textProviderById(provider)?.vision === true;

/**
 * The config an import runs with: the text switch as set when its provider reads images; else the
 * deploy default's provider (which does), with no fallback. A fallback at a provider that doesn't
 * read images is dropped, and so is an out-of-credit default that doesn't. Nothing else changes.
 */
export function importTextConfig(config: RuntimeConfig): RuntimeConfig {
  const t = textSelectionOf(config);
  const deployDefault: TextTarget = config.providerDefaults?.text ?? { provider: DEFAULT_TEXT_SELECTION.provider, model: DEFAULT_TEXT_SELECTION.model };
  const primaryOk = visionProvider(t.provider);
  const primary: TextTarget = primaryOk ? { provider: t.provider, model: t.model } : deployDefault;
  const fallbackOk = primaryOk && t.fallbackModel !== "" && visionProvider(t.fallbackProvider || t.provider);
  const text = { ...primary, fallbackProvider: fallbackOk ? t.fallbackProvider : "", fallbackModel: fallbackOk ? t.fallbackModel : "" };
  const defaults = config.providerDefaults;
  const providerDefaults = defaults && !visionProvider(defaults.text.provider) ? { ...defaults, text: { ...primary } } : defaults;
  return { ...config, text, ...(providerDefaults ? { providerDefaults } : {}) };
}

/** What one import costs and may spend (generation.ts Plan). `config`: importTextConfig's. */
export function importPlanFor(req: ImportRequest, config: RuntimeConfig, judgeModel: string = JUDGE.model): Plan {
  const maxOutputTokens = IMPORT.maxOutputTokens;
  const hardTokenCeiling = THINKING_FACTOR * maxOutputTokens;
  const judge = config.outputJudge === "off" ? 0 : judgeWorstCaseMicroUsd(config, maxOutputTokens, judgeModel);
  const on = importOn(config);
  return {
    costKey: "recipeImport",
    cost: config.costs.recipeImport ?? 0,
    limits: { maxOutputTokens, hardTokenCeiling },
    reservedMicroUsd: microUsd(textReservePricesOf(config), importInputTokenBound(req), hardTokenCeiling) + judge,
    inputHash: importInputHashOf(req),
    ...(on ? {} : { refuse: { code: "unavailable" as const, reason: "IMPORT_UNAVAILABLE" as const, message: "Recipe import is not available" } }),
  };
}

const MODEL_VERDICTS: Readonly<Record<"no_recipe" | "several_recipes" | "unreadable", ImportFailureReason>> = {
  no_recipe: "IMPORT_NO_RECIPE",
  several_recipes: "IMPORT_SEVERAL_RECIPES",
  unreadable: "IMPORT_UNREADABLE",
};

/**
 * The model call and every check on its answer, without reservation or settle (the import's
 * runGenerator). Exported for the tests.
 */
export async function runImport(
  deps: Pick<Deps, "generator" | "judge" | "judgeLog" | "logger" | "homeWorker">,
  uid: string,
  req: ImportRequest,
  images: readonly PromptImage[],
  limits: GenerationLimits,
  config: RuntimeConfig,
  home: HomePlan | null = null,
): Promise<Outcome> {
  const ledger: CallLedger = { parts: [], fallback: false };
  return withCosts(await runImportChecked(deps, uid, req, images, limits, config, ledger, home), ledger, config);
}

async function runImportChecked(
  deps: Pick<Deps, "generator" | "judge" | "judgeLog" | "logger" | "homeWorker">,
  uid: string,
  req: ImportRequest,
  images: readonly PromptImage[],
  limits: GenerationLimits,
  config: RuntimeConfig,
  ledger: CallLedger,
  home: HomePlan | null,
): Promise<Outcome> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), TIMINGS.import.llmAbortMs + (home && deps.homeWorker ? home.waitMs : 0));
  const canary = newCanary();
  const prompt = buildImportPrompt(req, canary, images);
  let usage: LlmUsage | undefined;
  let checked: Extract<ReturnType<typeof checkImportOutput>, { outcome: "recipe" }>;
  try {
    const result = await generateText(deps, uid, req, prompt, controller.signal, limits, config, ledger, home);
    usage = result.usage;
    if (controller.signal.aborted) return { ok: false, failureClass: "infra", reason: "timeout", usage };
    const check = checkImportOutput(result.output, { req, canary, systemInstruction: prompt.systemInstruction });
    if (!check.ok) {
      const suspicious = SUSPICIOUS_OUTPUT_RULES.has(check.rule);
      return {
        ok: false,
        failureClass: "content",
        reason: `output rule ${check.rule}`,
        usage,
        ...(suspicious ? { rejection: `OUTPUT_${check.rule}`, importReason: "IMPORT_REFUSED" as const } : {}),
      };
    }
    if (check.outcome !== "recipe") {
      // The model's own verdict on the photos: nothing to deliver, always given back.
      const importReason = MODEL_VERDICTS[check.outcome];
      return {
        ok: false,
        failureClass: "quality",
        reason: `import ${check.outcome}`,
        usage,
        importReason,
        ...(importReason === "IMPORT_UNREADABLE" ? { importUnread: check.unreadImages } : {}),
      };
    }
    checked = check;
  } catch (e) {
    const u = e instanceof GenerationError ? e.usage : undefined;
    if (controller.signal.aborted) return { ok: false, failureClass: "infra", reason: "timeout", usage: u };
    if (e instanceof GenerationError) {
      return {
        ok: false,
        failureClass: e.failureClass,
        reason: e.message,
        usage: u,
        ...(e.safety ? { rejection: e.safety, importReason: "IMPORT_REFUSED" as const } : {}),
      };
    }
    deps.logger.error("Generator threw unexpectedly", { error: String(e).slice(0, 200) });
    return { ok: false, failureClass: "infra", reason: "generator error" };
  } finally {
    clearTimeout(timer);
  }
  const imported = { photos: req.images.length, unreadImages: checked.unreadImages, sourceLanguage: checked.sourceLanguage, translated: checked.translated };
  if (config.outputJudge === "off") return { ok: true, recipe: checked.recipe, usage, imported };
  const judged = await runJudge(deps, uid, req, config, { recipe: checked.recipe }, usage, ledger, { promptHash: promptHashOf(prompt, canary), gateRule: null }, importOutputLanguage(req, checked.sourceLanguage));
  if (judged.ok) return { ...judged, imported };
  return judged.failureClass === "content" && judged.rejection ? { ...judged, importReason: "IMPORT_REFUSED" } : judged;
}

/** The callable: see the file comment. */
export async function importRecipe(deps: Deps, caller: Caller, data: unknown): Promise<GenerateResponse> {
  const config = await deps.config();
  const req = validateImportRequest(data, config.import.maxImages);
  let images: PromptImage[];
  try {
    images = await normalizeImportPhotos(req.images);
  } catch (e) {
    if (!(e instanceof ImportPhotoError)) throw e;
    deps.logger.info("import_photo_refused", { uidHash: uidHash(caller.uid), kind: e.kind, photo: e.index });
    if (e.kind === "too_large") {
      throw new HttpsError("invalid-argument", "A photo is too large", {
        reason: "IMPORT_TOO_LARGE", maxImages: config.import.maxImages, maxImageBytes: IMPORT.maxImageBytes, maxTotalBytes: IMPORT.maxTotalBytes,
      });
    }
    throw new HttpsError("invalid-argument", "A photo could not be read as an image", { reason: "INVALID_REQUEST", field: `images[${e.index}]` });
  }
  const icfg = importTextConfig(config);
  // The owner's own test accounts: the home server reads the photos first (core/homeWorker.ts).
  const home = deps.homeWorker ? homePlanOf(config, caller, req) : null;
  const plan: Plan = { ...importPlanFor(req, icfg, deps.judge.model), ...(home ? { homeWaitMs: home.waitMs } : {}) };
  const reservation = await reserve(deps, caller.uid, req, config, plan);
  const flags = async (user: Parameters<typeof blockFlag>[1]) => ({ ...capabilitiesOf(config), ...(await blockFlag(deps.db, user, config)), ...(await welcomeFlag(deps, config)) });
  if (!reservation.reserved) return { ...reservation.response, ...(await flags(reservation.user)) };
  const started = deps.now();
  const outcome = await runImport(deps, caller.uid, req, images, plan.limits, icfg, home);
  const durationMs = deps.now() - started;
  const settled = await settle(deps, caller.uid, req.requestId, outcome, icfg);
  logLlmCall(deps, caller.uid, { kind: "import", cost: plan.cost, reservedMicroUsd: plan.reservedMicroUsd, photos: req.images.length }, outcome, settled, durationMs);
  return { ...settled.response, ...(await flags(settled.user)) };
}
