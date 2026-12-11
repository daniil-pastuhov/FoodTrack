/**
 * The recipe picture's providers, behind the one provider-neutral port RecipeImageGenerator
 * (ports.ts). Which one answers is chosen per call from `config/runtime.image` (over the
 * IMAGE_PROVIDER / IMAGE_MODEL parameters) by ImageRouter, so a switch of provider or model needs
 * no change to core/ and, for a provider whose credentials are already in place, no deploy.
 * Whatever a provider returns is re-encoded to the same JPEG by core/recipeImage.ts
 * (adapters/imageNormalize.ts).
 *
 * What every provider receives: only the picture prompt, the server's fixed template around the
 * text model's checked English brief (core/recipeImage.ts). The server copies nothing the person
 * typed into it (a product name the text model chose to repeat in its brief may appear), and
 * never the system instruction, a uid or any identifier of the person. Each adapter keeps
 * the provider's own safety filters on and asks for no people where the API has such a setting.
 * Error messages are fixed texts with at most an HTTP status: a provider's own error text could
 * quote the prompt.
 */
import { ApiError, FinishReason, GoogleGenAI, MediaModality, Modality, ThinkingLevel, type GenerateContentParameters, type GenerateContentResponse } from "@google/genai";
import { safetySettingsFor } from "./gemini";
import { ImageGenerationError, type GeneratedImage, type ImagePrompt, type ImageTarget, type ImageUsage, type RecipeImageGenerator } from "../ports";
import { CAPACITY_5XX as RETRYABLE_5XX, retryAfterMs } from "../providers/failure";
import type { ImageProviderDescriptor } from "../providers/types";
import { openaiModelInfo, vertexModelInfo } from "./modelProbes";
import { OPENAI_EXHAUSTED, OPENAI_SECRET } from "./openaiText";

export { ImageRouter } from "../providers/router";

/** A count from a provider's usage report: a finite non-negative integer, else 0. */
const count = (v: unknown): number => (typeof v === "number" && Number.isFinite(v) && v >= 0 ? Math.floor(v) : 0);

// --- Vertex AI (Gemini image models) -------------------------------------------------------------

/** The one SDK call the Vertex adapter uses, so tests can stand in for Vertex AI. */
export interface ImageModels {
  generateContent(params: GenerateContentParameters): Promise<GenerateContentResponse>;
}

export interface VertexImageOptions {
  project: string;
  /** Nano Banana 2.1 and Nano Banana 3 are offered on the `global` endpoint only (VERTEX_IMAGE_LOCATION). */
  location: string;
}

/** Finish reasons meaning the model's own safety system refused the picture. */
const IMAGE_SAFETY_FINISH: ReadonlySet<string> = new Set([
  FinishReason.SAFETY,
  FinishReason.PROHIBITED_CONTENT,
  FinishReason.BLOCKLIST,
  FinishReason.SPII,
  FinishReason.IMAGE_SAFETY,
  FinishReason.IMAGE_PROHIBITED_CONTENT,
]);

/**
 * The thinking level asked of a picture model, by model id (`generationConfig.thinkingConfig.
 * thinkingLevel`); a model not listed gets no thinking setting at all and thinks at its own
 * default, because it is not known that the others accept the field. Nano Banana 3 takes MINIMAL,
 * MEDIUM or HIGH (default MEDIUM; Google's "Develop with Gemini Nano Banana 3" guide, read
 * 2026-12-11: MINIMAL "for lowest-latency drafts and straightforward edits"), its thinking billed
 * as text output at USD 7.50 per 1M; a single food photograph needs no more than MINIMAL.
 */
export const VERTEX_IMAGE_THINKING: Readonly<Record<string, ThinkingLevel>> = {
  "gemini-nano-banana-3": ThinkingLevel.MINIMAL,
};

/**
 * The whole Vertex call for a picture prompt: image output only, one picture in the prompt's
 * aspect ratio (4:3: 1200 x 896) at 1K (the smallest size Nano Banana 2.1 accepts; 1K, 2K and 4K
 * only, its model page read 2026-11-17), JPEG, no people (`personGeneration: ALLOW_NONE`), and
 * the same explicit safety settings as the recipe text (adapters/gemini.ts safetySettingsFor).
 * The same call for every model, but for a thinking level where VERTEX_IMAGE_THINKING names one:
 * Nano Banana 3 (`gemini-nano-banana-3`) also takes 4:3 at 1K and answers HTTP 400 to
 * temperature, topP, topK or seed, none of which is sent here. Its model page read 2026-12-11.
 */
export function vertexImageParams(prompt: ImagePrompt, model: string): GenerateContentParameters {
  const thinkingLevel = Object.hasOwn(VERTEX_IMAGE_THINKING, model) ? VERTEX_IMAGE_THINKING[model] : undefined;
  return {
    model,
    contents: [{ role: "user", parts: [{ text: prompt.text }] }],
    config: {
      responseModalities: [Modality.IMAGE],
      candidateCount: 1,
      imageConfig: {
        aspectRatio: prompt.aspectRatio,
        imageSize: "1K",
        personGeneration: "ALLOW_NONE",
        imageOutputOptions: { mimeType: "image/jpeg", compressionQuality: 85 },
      },
      safetySettings: safetySettingsFor(false),
      ...(thinkingLevel ? { thinkingConfig: { thinkingLevel } } : {}),
    },
  };
}

export class VertexImageGenerator implements RecipeImageGenerator {
  private models: ImageModels | undefined;

  constructor(private readonly options: VertexImageOptions, models?: ImageModels) {
    this.models = models;
  }

  async generate(prompt: ImagePrompt, target: ImageTarget, signal: AbortSignal): Promise<GeneratedImage> {
    this.models ??= new GoogleGenAI({ vertexai: true, project: this.options.project, location: this.options.location }).models;
    const params = vertexImageParams(prompt, target.model);
    let res: GenerateContentResponse;
    try {
      res = await this.models.generateContent({ ...params, config: { ...params.config, abortSignal: signal } });
    } catch (e) {
      if (signal.aborted) throw new ImageGenerationError("infra", "timeout", true);
      // A refused request (4xx, 429 RESOURCE_EXHAUSTED included) was not billed; a network failure
      // or 5xx may have been. 429 and the passing 5xx are worth another attempt.
      const status = e instanceof ApiError ? Number(e.status) || 0 : 0;
      throw new ImageGenerationError(
        "infra",
        `Vertex AI ${status || "error"}`,
        !(status >= 400 && status < 500),
        status === 429 || RETRYABLE_5XX.has(status),
        status || undefined,
      );
    }
    if (res.promptFeedback?.blockReason) throw new ImageGenerationError("safety", "prompt blocked", false);
    const candidate = res.candidates?.[0];
    const finish = candidate?.finishReason ? String(candidate.finishReason) : null;
    if (finish && IMAGE_SAFETY_FINISH.has(finish)) throw new ImageGenerationError("safety", `finish ${finish.slice(0, 40)}`, true);
    const part = candidate?.content?.parts?.find((p) => p.inlineData?.data && (p.inlineData.mimeType ?? "").startsWith("image/"));
    if (!part?.inlineData?.data) throw new ImageGenerationError("infra", `no image${finish ? ` (finish ${finish.slice(0, 40)})` : ""}`, true);
    const usage = vertexImageUsage(res);
    return {
      bytes: Buffer.from(part.inlineData.data, "base64"),
      mimeType: part.inlineData.mimeType ?? "",
      model: res.modelVersion ?? target.model,
      ...(usage ? { usage } : {}),
    };
  }
}

/**
 * The token counts of a Vertex answer (`usageMetadata`): the image tokens from
 * `candidatesTokensDetails` (modality IMAGE; all of `candidatesTokenCount` without details), the
 * rest of the candidates' tokens and `thoughtsTokenCount` as text output. Undefined without a
 * positive `candidatesTokenCount` (the flat price is booked then).
 */
export function vertexImageUsage(res: GenerateContentResponse): ImageUsage | undefined {
  const u = res.usageMetadata;
  const candidates = count(u?.candidatesTokenCount);
  if (!u || candidates === 0) return undefined;
  const details = u.candidatesTokensDetails;
  const image = Array.isArray(details) && details.length > 0
    ? details.filter((d) => d.modality === MediaModality.IMAGE).reduce((s, d) => s + count(d.tokenCount), 0)
    : candidates;
  return {
    inputTokens: count(u.promptTokenCount),
    outputTextTokens: Math.max(0, candidates - image) + count(u.thoughtsTokenCount),
    outputImageTokens: image,
  };
}

// --- OpenAI (GPT Image models, Image API) --------------------------------------------------------

export const OPENAI_IMAGES_URL = "https://api.openai.com/v1/images/generations";

export interface OpenAIImageOptions {
  /** The API key, read only when this provider is called (adapters/secretManager.ts). */
  apiKey: () => Promise<string>;
  fetch?: typeof fetch;
  /** `quality`: low, medium or high (the price in DEFAULT_IMAGE_PRICES assumes medium). */
  quality?: "low" | "medium" | "high";
}

/** The response body's parts the adapter reads (the rest is ignored). */
interface OpenAIImagesResponse {
  data?: { b64_json?: string }[];
  output_format?: string;
  usage?: {
    input_tokens?: number;
    output_tokens?: number;
    output_tokens_details?: { image_tokens?: number; text_tokens?: number };
  };
  error?: { code?: string | null; type?: string | null };
}

/**
 * The models that take any WIDTHxHEIGHT (both divisible by 16, ratio 1:3 to 3:1), as the API
 * reference lists them (read 2026-11-17), and GPT-Image-2.6 Sunburst and Flare, which the image
 * generation guide says take custom dimensions too (multiples of 16, 655,360 to 8,294,400 pixels;
 * read 2026-11-18). Every other GPT Image model takes only 1024x1024, 1536x1024 and 1024x1536 (or
 * "auto").
 */
const OPENAI_FREE_SIZE_MODELS: ReadonlySet<string> = new Set([
  "gpt-image-2",
  "gpt-image-2-2026-04-21",
  "gpt-image-2.5-sunburst",
  "gpt-image-2.5-sunburst-2026-09-08",
  "gpt-image-2.5-flare",
  "gpt-image-2.5-flare-2026-09-08",
  "gpt-image-2.6-sunburst",
  "gpt-image-2.6-flare",
]);

/**
 * The `size` for an aspect ratio: 4:3 exactly (1024x768, about 1K like the other providers) where
 * the model takes any size, else the nearest landscape standard size, 1536x1024 (3:2).
 */
export function openAISize(model: string, aspectRatio: ImagePrompt["aspectRatio"]): string {
  if (aspectRatio === "4:3") return OPENAI_FREE_SIZE_MODELS.has(model) ? "1024x768" : "1536x1024";
  return "1024x1024";
}

/**
 * The request body of POST /v1/images/generations (OpenAI API reference, "Create image", read
 * 2026-11-17, and again 2026-11-18 for GPT-Image-2.6): one JPEG in the prompt's shape (openAISize),
 * compression 85, moderation "auto" (the stricter of the two). GPT-Image-2.6's `complexity` is
 * left out (the model's default, `high`; "no separate fee", but it can add latency): to be
 * compared once the option is tried live. No `safety_identifier` and no `user`: OpenAI gets no identifier of the
 * person.
 */
export function openAIImageBody(prompt: ImagePrompt, model: string, quality: "low" | "medium" | "high"): Record<string, unknown> {
  return {
    model,
    prompt: prompt.text,
    n: 1,
    size: openAISize(model, prompt.aspectRatio),
    quality,
    output_format: "jpeg",
    output_compression: 85,
    moderation: "auto",
  };
}

const MODERATION = /moderation|safety|content_policy/i;

export class OpenAIImageGenerator implements RecipeImageGenerator {
  constructor(private readonly options: OpenAIImageOptions) {}

  async generate(prompt: ImagePrompt, target: ImageTarget, signal: AbortSignal): Promise<GeneratedImage> {
    let key: string;
    try {
      key = await this.options.apiKey();
    } catch {
      throw new ImageGenerationError("config", "OpenAI API key unavailable", false);
    }
    if (!key) throw new ImageGenerationError("config", "OpenAI API key unavailable", false);
    const doFetch = this.options.fetch ?? fetch;
    let res: Response;
    try {
      res = await doFetch(OPENAI_IMAGES_URL, {
        method: "POST",
        headers: { authorization: `Bearer ${key}`, "content-type": "application/json" },
        body: JSON.stringify(openAIImageBody(prompt, target.model, this.options.quality ?? "medium")),
        signal,
      });
    } catch {
      if (signal.aborted) throw new ImageGenerationError("infra", "timeout", true);
      throw new ImageGenerationError("infra", "OpenAI unreachable", true);
    }
    let body: OpenAIImagesResponse;
    try {
      body = (await res.json()) as OpenAIImagesResponse;
    } catch {
      if (signal.aborted) throw new ImageGenerationError("infra", "timeout", true);
      throw new ImageGenerationError("infra", `OpenAI ${res.status} unreadable`, res.ok);
    }
    if (!res.ok) {
      const code = `${body.error?.code ?? ""} ${body.error?.type ?? ""}`;
      if (res.status === 400 && MODERATION.test(code)) throw new ImageGenerationError("safety", "OpenAI moderation", false);
      if (res.status === 401 || res.status === 403) throw new ImageGenerationError("config", `OpenAI ${res.status}`, false);
      // An exhausted account (a 402, or a 429 whose code says the credit, a spending limit or the
      // usage limit is used up: OPENAI_EXHAUSTED) made nothing and was not billed: the core asks
      // the fallback, or the default provider (README "Adding a provider").
      if (res.status === 402 || (res.status === 429 && OPENAI_EXHAUSTED.test(code))) {
        throw new ImageGenerationError("out_of_credit", `OpenAI ${res.status}`, false, false, res.status);
      }
      // A refused request is not billed; a 5xx may have been. A rate limit (429) and the passing
      // 5xx are worth another attempt, after at least the pause the provider asked for.
      const retryable = res.status === 429 || RETRYABLE_5XX.has(res.status);
      const wait = retryable ? retryAfterMs(res.headers?.get?.("retry-after"), Date.now()) : undefined;
      throw new ImageGenerationError("infra", `OpenAI ${res.status}`, res.status >= 500, retryable, res.status, wait);
    }
    const b64 = body.data?.[0]?.b64_json;
    if (typeof b64 !== "string" || !b64) throw new ImageGenerationError("infra", "OpenAI no image", true);
    const usage = openAIImageUsage(body);
    return { bytes: Buffer.from(b64, "base64"), mimeType: `image/${body.output_format ?? "jpeg"}`, model: target.model, ...(usage ? { usage } : {}) };
  }
}

/** The token counts of an OpenAI answer (`usage`); undefined without a positive `output_tokens`. */
function openAIImageUsage(body: OpenAIImagesResponse): ImageUsage | undefined {
  const u = body.usage;
  const out = count(u?.output_tokens);
  if (!u || out === 0) return undefined;
  const d = u.output_tokens_details;
  const image = d && d.image_tokens !== undefined ? count(d.image_tokens) : out;
  return { inputTokens: count(u.input_tokens), outputTextTokens: Math.max(0, out - image), outputImageTokens: image };
}

// --- The descriptors (providers/registry.ts) ------------------------------------------------------

/**
 * Vertex AI's Gemini image models (provider id "vertex"). Prices, USD per delivered picture, read
 * 2026-11-17 (Google's Gemini and Vertex AI pricing pages):
 * - gemini-nano-banana-2.1: 1,120 image tokens at USD 30 per 1M (0.0336) plus its thinking, billed
 *   as text output at USD 7.50 per 1M: 1,037 thinking tokens measured (0.0078), so about USD
 *   0.0415 a picture. Its thinking has no enforceable limit; 0.06 covers about 3,500 thinking
 *   tokens.
 * - gemini-3.1-flash-lite-image: the same 1,120 image tokens at USD 30 per 1M, no thinking
 *   measured (USD 0.0336); 0.04 leaves room.
 * - gemini-nano-banana-3 (GA 2026-12-08; pricing page read 2026-12-11): the same token rates as
 *   Nano Banana 2.1 and the same 1,120 image tokens a 1K picture (0.0336), plus its thinking
 *   billed as text output. Measured 2026-12-11, ten dish prompts each (1152 x 864 answers): at
 *   MINIMAL (VERTEX_IMAGE_THINKING, what is sent) 296-392 thinking tokens, USD 0.0366 a picture on
 *   average (at most 0.0368), 8.8 s; at its default MEDIUM 664-1,447, USD 0.0415 (at most
 *   0.0447), 10.7 s. 0.06 as for Nano Banana 2.1.
 * Token rates (booked instead when the answer reports counts): Nano Banana 2.1 and 3 1.50 / 7.50 /
 * 30; Flash-Lite Image 0.25 / 1.50 / 30.
 */
export const vertexImage: ImageProviderDescriptor = {
  kind: "image",
  id: "vertex",
  label: "Google Gemini image models on Vertex AI",
  processing: "Google Cloud Vertex AI (location VERTEX_IMAGE_LOCATION, global by default)",
  privacy: { approved: true, missing: "" },
  usdPerImage: {
    "gemini-nano-banana-2.1": 0.06,
    "gemini-3.1-flash-lite-image": 0.04,
    "gemini-nano-banana-3": 0.06,
  },
  tokenPrices: {
    "gemini-nano-banana-2.1": { input: 1.5, outputText: 7.5, outputImage: 30 },
    "gemini-3.1-flash-lite-image": { input: 0.25, outputText: 1.5, outputImage: 30 },
    "gemini-nano-banana-3": { input: 1.5, outputText: 7.5, outputImage: 30 },
  },
  params: [
    {
      name: "VERTEX_IMAGE_LOCATION",
      default: "global",
      description: "Vertex AI location of the picture models (gemini-3.1-flash-lite-image, gemini-nano-banana-2.1 and gemini-nano-banana-3 are offered on global only).",
    },
  ],
  create: (ctx) => new VertexImageGenerator({ project: ctx.project, location: ctx.param("VERTEX_IMAGE_LOCATION") }),
  modelInfo: (ctx, model, signal) => vertexModelInfo({ project: ctx.project, location: ctx.param("VERTEX_IMAGE_LOCATION"), model, signal, ...(ctx.fetch ? { fetch: ctx.fetch } : {}) }),
};

/**
 * OpenAI's GPT Image models (provider id "openai"), Images API. gpt-image-2.6-flare, one of the two
 * replacements OpenAI names for gpt-image-1-mini (shut down 2026-12-01; deprecations page, read
 * 2026-11-18), the one for "fast iteration"; Sunburst, the other, is for detailed visual work at
 * the same token rates and the same token counts (the guide's calculator treats the two alike).
 * Price (OpenAI's pricing page and the image generation guide's calculator, read 2026-11-18): USD
 * 30 per 1M image output tokens; a "medium" 1024x768 picture is 993 output tokens (USD 0.0298;
 * low 563, high 1,204), plus the prompt's text input at USD 5 per 1M (the fixed head and tail and
 * a brief of at most 200 characters: about 250 tokens, USD 0.0013), so about USD 0.031; 0.035
 * leaves room. Token rates: text input 5, image output 30;
 * OpenAI lists no text output rate for the model, so output text is priced as image output. Not
 * tried live, and not yet switchable: OpenAI is not in the privacy policy's processor list.
 */
export const openaiImage: ImageProviderDescriptor = {
  kind: "image",
  id: "openai",
  label: "OpenAI GPT Image (Images API)",
  processing: "OpenAI, United States (no EU-only processing by default)",
  // Owner's decision needed before this flips: README "What a new provider means for privacy".
  privacy: { approved: false, missing: "OpenAI is not yet named in the privacy policy's processor list (a code change turns this on)" },
  // The same key as the recipe text (adapters/openaiText.ts).
  secret: OPENAI_SECRET,
  usdPerImage: { "gpt-image-2.6-flare": 0.035 },
  tokenPrices: { "gpt-image-2.6-flare": { input: 5, outputText: 30, outputImage: 30 } },
  create: (ctx) => new OpenAIImageGenerator({ apiKey: () => ctx.secret(), ...(ctx.fetch ? { fetch: ctx.fetch } : {}) }),
  modelInfo: async (ctx, model, signal) => openaiModelInfo({ model, apiKey: await ctx.secret(), signal, ...(ctx.fetch ? { fetch: ctx.fetch } : {}) }),
};
