/**
 * The photos of a recipe import (importRecipe), made safe and bounded before any model sees them:
 * each is decoded and written again as a JPEG, turned upright by its EXIF orientation, at most
 * IMPORT.maxEdge pixels on its longer side, sRGB on white, with no metadata at all (no EXIF, no GPS,
 * no ICC, no XMP), at IMPORT.jpegQuality; one still over IMPORT.maxNormalizedBytes is written once
 * more at IMPORT.retryEdge / IMPORT.retryQuality. So no location or camera data reaches a
 * provider, and every photo has a bounded size and token count (IMPORT.inputTokensPerImage).
 *
 * Everything happens in memory: nothing is written to disk, Firestore or a log, and the bytes are
 * dropped when the call ends. A photo over IMPORT.maxInputPixels is refused without decoding it
 * (IMPORT_TOO_LARGE), one that can't be decoded is INVALID_REQUEST. Photos are processed one after
 * another (sharp with one thread and no cache, as adapters/imageNormalize.ts), so an instance holds
 * one decoded photo at a time.
 */
import { IMPORT } from "../constants";
import type { ImportImageInput } from "../contract";
import type { PromptImage } from "./prompt";

type Sharp = typeof import("sharp");
let sharpModule: Promise<Sharp> | undefined;

function loadSharp(): Promise<Sharp> {
  sharpModule ??= import("sharp").then((m) => {
    const sharp = ((m as unknown as { default?: Sharp }).default ?? m) as Sharp;
    sharp.cache(false);
    sharp.concurrency(1);
    return sharp;
  });
  return sharpModule;
}

/** Why a photo was refused: "too_large" (over IMPORT.maxInputPixels) or "undecodable". Never the bytes. */
export class ImportPhotoError extends Error {
  constructor(readonly kind: "too_large" | "undecodable", readonly index: number) {
    super(`photo ${index} ${kind}`);
  }
}

async function encode(sharp: Sharp, bytes: Buffer, edge: number, quality: number): Promise<Buffer> {
  return sharp(bytes, { limitInputPixels: IMPORT.maxInputPixels, failOn: "error", animated: false })
    .rotate()
    .resize({ width: edge, height: edge, fit: "inside", withoutEnlargement: true })
    .toColourspace("srgb")
    .flatten({ background: "#ffffff" })
    .jpeg({ quality, chromaSubsampling: "4:2:0" })
    .toBuffer();
}

/** One photo, re-encoded (see the file comment). `index`: its 0-based place, for the error. */
export async function normalizeImportPhoto(img: ImportImageInput, index: number): Promise<PromptImage> {
  const sharp = await loadSharp();
  let width: number | undefined;
  let height: number | undefined;
  try {
    ({ width, height } = await sharp(img.bytes, { limitInputPixels: false, animated: false }).metadata());
  } catch {
    throw new ImportPhotoError("undecodable", index);
  }
  if (!width || !height) throw new ImportPhotoError("undecodable", index);
  if (width * height > IMPORT.maxInputPixels) throw new ImportPhotoError("too_large", index);
  try {
    let data = await encode(sharp, img.bytes, IMPORT.maxEdge, IMPORT.jpegQuality);
    if (data.length > IMPORT.maxNormalizedBytes) data = await encode(sharp, img.bytes, IMPORT.retryEdge, IMPORT.retryQuality);
    if (data.length > IMPORT.maxNormalizedBytes) throw new ImportPhotoError("too_large", index);
    return { mimeType: "image/jpeg", data };
  } catch (e) {
    if (e instanceof ImportPhotoError) throw e;
    throw new ImportPhotoError("undecodable", index);
  }
}

/** Every photo, one after another, in order. */
export async function normalizeImportPhotos(images: readonly ImportImageInput[]): Promise<PromptImage[]> {
  const out: PromptImage[] = [];
  for (const [i, img] of images.entries()) out.push(await normalizeImportPhoto(img, i));
  return out;
}
