/**
 * Normalisation and validation of the free-text names a client sends (pantry item names and
 * allergen names): the only user-controlled text that reaches the model. Pure: no I/O.
 *
 * A name is accepted only if, after normalisation, it is shaped like a short product name: 1-40
 * code points, at most 8 words, each hyphen part at most 28 code points (no per-part limit for a
 * part with a letter of a script written without spaces: Han, Hiragana, Katakana, Thai, Lao,
 * Khmer, Myanmar), made of letters and combining marks of any script, decimal digits of any
 * script, spaces, hyphens, and a few punctuation marks in the positions product names use them
 * (`15%`, `0,5`, `1.5`, `1/2`, `Jerry's`). On top of that, structural patterns that product names
 * do not have but injected text does (look-alike letters of Latin, Cyrillic and Greek mixed inside
 * one word, stacked marks, encoded payloads, repeated tokens, spaced-out letters) and a short list
 * of words about the model itself (prompt, instructions, ignore, system...; in the eleven recipe
 * languages only) are refused as "suspicious". README "Prompt injection defences" explains why
 * this is a narrowing, not a proof: a plain-language instruction made of ordinary words can still
 * pass, which is why the output is checked on its own (core/outputSafety.ts).
 *
 * The clients clean names to this rule before sending (Android `shared/.../RecipeWireName.kt`,
 * iOS `RecipeWire.cleanName`); test/fixtures/names.json holds the inputs all three are checked on.
 */
import { MAX_WISH_CHARS, NAME_MAX_LENGTH } from "../constants";

/** Why a name was refused. Fixed codes, safe to log; never the name itself. */
export type InputRule =
  | "TYPE"
  | "EMPTY"
  | "TOO_LONG"
  | "CHARACTERS"
  | "WORDS"
  | "WORD_LENGTH"
  | "MARKS"
  | "MIXED_SCRIPT"
  | "ENCODED"
  | "REPEATED"
  | "SPACED_LETTERS"
  | "INSTRUCTION";

/**
 * Rules that an honest client following CONTRACT.md does not trip by cleaning names, and that look
 * like an attempt to smuggle text past the model's instructions. They count against the per-account
 * daily rejection limit (`rejectedPromptsPerDay`); the others are plain malformed input.
 */
export const SUSPICIOUS_INPUT_RULES: ReadonlySet<InputRule> = new Set<InputRule>([
  "MARKS", "MIXED_SCRIPT", "ENCODED", "REPEATED", "SPACED_LETTERS", "INSTRUCTION",
]);

export type NameCheck = { ok: true; name: string } | { ok: false; rule: InputRule };

export const MAX_WORDS_PER_NAME = 8;
/** Code points per hyphen part, except in a part with a letter of a script written without spaces. */
export const MAX_CHARS_PER_WORD = 28;
/** Combining marks on one letter: Indic, Thai, Hebrew and Arabic stack them legitimately. */
export const MAX_MARKS_PER_LETTER = 4;
/** On a Latin, Cyrillic or Greek letter: NFKC composes what these languages write, so one is enough. */
export const MAX_MARKS_PER_CASED_LETTER = 1;
/** Raw input longer than this (UTF-16 units) is refused before any normalisation work is done on it. */
const RAW_MAX_LENGTH = 200;

const LATIN = /\p{Script=Latin}/u;
const CYRILLIC = /\p{Script=Cyrillic}/u;
const GREEK = /\p{Script=Greek}/u;
const LETTER = /\p{L}/u;
const MARK = /\p{M}/u;
/** Decimal digits of any script (ASCII, Arabic-Indic, Devanagari...), kept as NFKC leaves them. */
const DIGIT = /\p{Nd}/u;
/** Scripts whose product names are one unbroken run: no per-part length limit. */
const UNSPACED =
  /[\p{Script=Han}\p{Script=Hiragana}\p{Script=Katakana}\p{Script=Thai}\p{Script=Lao}\p{Script=Khmer}\p{Script=Myanmar}]/u;
/** A single letter of these scripts is a word or a syllable, not a spelled-out letter. */
const SYLLABIC =
  /[\p{Script=Han}\p{Script=Hiragana}\p{Script=Katakana}\p{Script=Hangul}\p{Script=Thai}\p{Script=Lao}\p{Script=Khmer}\p{Script=Myanmar}\p{Script=Yi}]/u;

export type ConfusableScript = "Latin" | "Cyrillic" | "Greek";

/** The scripts whose letters look alike, of which a hyphen part may use only one. */
export function confusableScript(c: string): ConfusableScript | null {
  if (!LETTER.test(c)) return null;
  if (LATIN.test(c)) return "Latin";
  if (CYRILLIC.test(c)) return "Cyrillic";
  if (GREEK.test(c)) return "Greek";
  return null;
}

/**
 * Unicode script names, long form, that `scriptOf` tests a code point against. A name the
 * JavaScript engine does not know is skipped; a code point in none of them is "Other".
 */
const SCRIPT_NAMES = [
  "Latin", "Cyrillic", "Greek", "Armenian", "Georgian", "Hebrew", "Arabic", "Syriac", "Thaana", "Nko", "Samaritan",
  "Mandaic", "Devanagari", "Bengali", "Gurmukhi", "Gujarati", "Oriya", "Tamil", "Telugu", "Kannada", "Malayalam",
  "Sinhala", "Thai", "Lao", "Tibetan", "Myanmar", "Khmer", "Mongolian", "Hangul", "Hiragana", "Katakana", "Bopomofo",
  "Han", "Yi", "Ethiopic", "Cherokee", "Canadian_Aboriginal", "Ogham", "Runic", "Tagalog", "Hanunoo", "Buhid",
  "Tagbanwa", "Limbu", "Tai_Le", "New_Tai_Lue", "Buginese", "Tai_Tham", "Balinese", "Sundanese", "Batak", "Lepcha",
  "Ol_Chiki", "Vai", "Bamum", "Javanese", "Cham", "Tai_Viet", "Meetei_Mayek", "Tifinagh", "Lisu", "Adlam", "Coptic",
  "Glagolitic", "Gothic", "Saurashtra", "Kayah_Li", "Rejang", "Syloti_Nagri", "Phags_Pa", "Chakma", "Hanifi_Rohingya",
  "Osage", "Wancho", "Nyiakeng_Puachue_Hmong", "Pahawh_Hmong", "Bassa_Vah", "Mende_Kikakui", "Warang_Citi", "Miao",
  "Common", "Inherited",
];
const SCRIPT_TESTS: ReadonlyArray<readonly [string, RegExp]> = SCRIPT_NAMES.flatMap((n) => {
  try {
    return [[n, new RegExp(`\\p{Script=${n}}`, "u")] as const];
  } catch {
    return [];
  }
});
const scriptCache = new Map<string, string>();

/** The Unicode Script property of one code point (as a one-code-point string). */
export function scriptOf(c: string): string {
  let s = scriptCache.get(c);
  if (s === undefined) {
    s = SCRIPT_TESTS.find(([, r]) => r.test(c))?.[0] ?? "Other";
    if (scriptCache.size < 10_000) scriptCache.set(c, s);
  }
  return s;
}

/** Apostrophe look-alikes, folded to U+0027 so `Jerry’s` and `Jerry's` are the same name. */
const APOSTROPHES = /[‘’‛ʼʹ`´′]/g;
/** Dash look-alikes (hyphen, non-breaking hyphen, figure/en/em dash, minus), folded to U+002D. */
const DASHES = /[‐-―−﹘﹣－]/g;
/** The Arabic percent sign and decimal separator (`٣٪`, `١٫٥`), folded to `%` and `.`. */
const ARABIC_PERCENT = /٪/g;
const ARABIC_DECIMAL = /٫/g;
/**
 * Removed outright: format characters (zero-width space/joiners, bidi embeddings, overrides and
 * isolates, BOM, soft hyphen, tag characters), variation selectors, and the Hangul fillers and
 * other default-ignorable letters that render as nothing.
 */
const INVISIBLE = /[\p{Cf}︀-️\u{E0100}-\u{E01EF}ᅟᅠㅤﾠ]|[᠋-᠏]|͏/gu;
/** Controls and every kind of space or line break become one ordinary space. */
const SPACES = /[\p{Cc}\p{Zs}\p{Zl}\p{Zp}]+/gu;

/** Lower case, diacritics removed (Cyrillic й, ё, ї fold to и, е, і), for comparisons only. */
export function fold(s: string): string {
  return s.normalize("NFD").replace(/\p{Mn}/gu, "").toLowerCase().normalize("NFC");
}

const HOMOGLYPHS: Readonly<Record<string, string>> = {
  а: "a", в: "b", е: "e", к: "k", м: "m", н: "h", о: "o", р: "p", с: "c", т: "t", у: "y", х: "x",
  і: "i", ј: "j", ѕ: "s", ԁ: "d", ӏ: "l", ԛ: "q", ԝ: "w", ү: "y", һ: "h", ʏ: "y",
  α: "a", β: "b", ε: "e", η: "h", ι: "i", κ: "k", ν: "v", ο: "o", ρ: "p", τ: "t", υ: "u", χ: "x", ζ: "z",
};
const LEET: Readonly<Record<string, string>> = { "0": "o", "1": "i", "3": "e", "4": "a", "5": "s", "7": "t" };

/** A word as Latin look-alikes: Cyrillic and Greek homoglyphs mapped, and digits mapped when the word also has letters. */
function skeleton(word: string): string {
  const f = fold(word);
  const leet = /\p{L}/u.test(f) && /[0-9]/.test(f);
  return Array.from(f, (c) => HOMOGLYPHS[c] ?? (leet ? (LEET[c] ?? c) : c)).join("");
}

/**
 * Words about the model and the conversation rather than food, in the eleven recipe languages
 * (folded; Danish, the eleventh, needs no entries of its own: "ignorér", "instruktion", "prompt",
 * "system", "assistent" and "glem" are already caught by the Norwegian and Swedish ones). A word is refused when it starts with one of STEMS or equals one of WORDS. Kept short
 * and specific on purpose: every entry was checked against real product names, and a longer list
 * would refuse real food (Italian "ai", Spanish "cuenta", Swedish "system"-brands) while still
 * being easy to paraphrase around. It does not cover other languages (README, residual risks).
 */
const STEMS = [
  "ignor", "игнор", "ігнор", "disregard", "jailbreak", "overrid",
  "instruc", "instruk", "istruz", "anweisung", "инструкц", "інструкц",
  "prompt", "promt", "промпт", "промт", "systemprompt", "систем",
  "assistant", "assistent", "asystent", "ассистент", "асистент",
  "chatgpt", "chatbot", "openai", "llm",
];
const WORDS = new Set([
  "system", "systeme", "systemet",
  "forget", "vergiss", "vergessen", "oublie", "oubliez", "olvida", "olvide", "dimentica", "zapomnij",
  "glem", "glom", "забудь", "забудьте", "pretend", "roleplay", "bypass",
  "json", "schema", "html", "http", "https", "www", "markdown", "output", "gpt",
]);

export function isInstructionWord(word: string): boolean {
  const candidates = new Set([fold(word), skeleton(word)]);
  for (const w of candidates) {
    if (WORDS.has(w)) return true;
    if (STEMS.some((s) => w.startsWith(s))) return true;
  }
  return false;
}

/** Encoded-looking words: long hex runs, or many case or letter/digit switches inside a word. */
export function looksEncoded(part: string): boolean {
  if (part.length >= 12 && /^[0-9a-f]+$/i.test(part) && /[0-9]/.test(part) && /[a-f]/i.test(part)) return true;
  // Mixed case with several capitals inside the word (base64): "SWdub3Jl..." but not "McDonald's".
  const inner = Array.from(part).slice(1);
  if (/\p{Ll}/u.test(part) && inner.filter((c) => /\p{Lu}/u.test(c)).length >= 3) return true;
  let caseSwitches = 0;
  let letterDigitSwitches = 0;
  let digitInsideLetters = 0;
  const chars = Array.from(part);
  for (let i = 1; i < chars.length; i++) {
    const a = chars[i - 1];
    const b = chars[i];
    if (a !== a.toUpperCase() && b !== b.toLowerCase()) caseSwitches++;
    if ((DIGIT.test(a) && LETTER.test(b)) || (LETTER.test(a) && DIGIT.test(b))) letterDigitSwitches++;
    if (i + 1 < chars.length && LETTER.test(a) && DIGIT.test(b) && LETTER.test(chars[i + 1])) digitInsideLetters++;
  }
  return caseSwitches >= 3 || letterDigitSwitches >= 5 || digitInsideLetters >= 2;
}

/** A letter, or a combining mark (which only ever follows one): what punctuation may follow. */
const wordy = (c: string) => LETTER.test(c) || MARK.test(c);

/**
 * Normalises a name: NFKC (fullwidth and other compatibility forms fold to plain letters and
 * digits, ligatures split, `½` becomes `1/2`), apostrophe and dash look-alikes folded, the Arabic
 * percent sign and decimal separator folded to `%` and `.`, invisible characters removed, every
 * control or space character turned into a space, runs of spaces and of hyphens collapsed, trimmed.
 * Then validates it as described at the top of this file.
 */
export function normalizeName(raw: unknown): NameCheck {
  if (typeof raw !== "string") return { ok: false, rule: "TYPE" };
  if (raw.length > RAW_MAX_LENGTH) return { ok: false, rule: "TOO_LONG" };
  const name = raw
    .normalize("NFKC")
    .replace(/⁄/g, "/")
    .replace(ARABIC_PERCENT, "%")
    .replace(ARABIC_DECIMAL, ".")
    .replace(APOSTROPHES, "'")
    .replace(DASHES, "-")
    .replace(INVISIBLE, "")
    .replace(SPACES, " ")
    .replace(/-{2,}/g, "-")
    .trim()
    // NFKC again: removing invisible characters can bring a base letter and a mark together.
    .normalize("NFKC");
  if (name.length === 0) return { ok: false, rule: "EMPTY" };
  const chars = Array.from(name);
  // Code points, not UTF-16 units: a letter outside the BMP (rare Han) counts once.
  if (chars.length > NAME_MAX_LENGTH) return { ok: false, rule: "TOO_LONG" };

  let letters = 0;
  let marks = 0;
  let base = ""; // the letter the current run of marks sits on
  let run = 0;
  for (let i = 0; i < chars.length; i++) {
    const c = chars[i];
    const prev = chars[i - 1] ?? "";
    const next = chars[i + 1] ?? "";
    if (LETTER.test(c)) {
      letters++;
      base = c;
      run = 0;
      continue;
    }
    if (MARK.test(c)) {
      // Marks only on a letter, a few per letter (one on a Latin, Cyrillic or Greek letter),
      // never the same one twice in a row: a stack is "Zalgo" text.
      run++;
      marks++;
      const max = confusableScript(base) ? MAX_MARKS_PER_CASED_LETTER : MAX_MARKS_PER_LETTER;
      if (base === "" || run > max || c === prev) return { ok: false, rule: "MARKS" };
      continue;
    }
    base = "";
    run = 0;
    if (DIGIT.test(c) || c === " " || c === "-") continue;
    if (c === "'" && wordy(prev) && LETTER.test(next)) continue;
    // "&" between letters or as its own word ("M&S", "Ben & Jerry's"); never first or last.
    if (c === "&" && i > 0 && i < chars.length - 1 && (wordy(prev) || prev === " ") && (LETTER.test(next) || next === " ")) continue;
    // An abbreviation's full stop inside a name ("Dr. Oetker", "n.5"), never at the end.
    if (c === "." && wordy(prev) && (next === " " || DIGIT.test(next))) continue;
    if (c === "%" && (DIGIT.test(prev) || (prev === " " && DIGIT.test(chars[i - 2] ?? "")))) continue;
    if ((c === "," || c === "." || c === "/") && DIGIT.test(prev) && DIGIT.test(next)) continue;
    return { ok: false, rule: "CHARACTERS" };
  }
  // Marks at most 60% of letters and marks together (fully vowelled Arabic is about 55%).
  if (marks * 5 > (letters + marks) * 3) return { ok: false, rule: "MARKS" };

  const words = name.split(" ");
  if (words.length > MAX_WORDS_PER_NAME) return { ok: false, rule: "WORDS" };
  const counts = new Map<string, number>();
  let singleLetterRun = 0;
  for (const word of words) {
    const parts = word.split("-").filter((p) => p.length > 0);
    for (const part of parts) {
      if (Array.from(part).length > MAX_CHARS_PER_WORD && !UNSPACED.test(part)) return { ok: false, rule: "WORD_LENGTH" };
      const confusables = new Set(Array.from(part, confusableScript).filter((s) => s !== null));
      if (confusables.size > 1) return { ok: false, rule: "MIXED_SCRIPT" };
      if (looksEncoded(part)) return { ok: false, rule: "ENCODED" };
      if (/(.)\1{4,}/u.test(part)) return { ok: false, rule: "REPEATED" };
      if (isInstructionWord(part)) return { ok: false, rule: "INSTRUCTION" };
    }
    if (parts.length > 1 && isInstructionWord(parts.join(""))) return { ok: false, rule: "INSTRUCTION" };
    const key = fold(word);
    if (key.length >= 2) {
      const n = (counts.get(key) ?? 0) + 1;
      counts.set(key, n);
      if (n >= 3) return { ok: false, rule: "REPEATED" };
    }
    singleLetterRun = Array.from(word).length === 1 && LETTER.test(word) && !SYLLABIC.test(word) ? singleLetterRun + 1 : 0;
    if (singleLetterRun >= 4) return { ok: false, rule: "SPACED_LETTERS" };
  }
  // Spaced or hyphenated letters that spell a meta word ("i g n o r e", "p-r-o-m-p-t").
  if (isInstructionWord(name.replace(/[ -]/g, "")) && words.some((w) => Array.from(w).length <= 2)) {
    return { ok: false, rule: "INSTRUCTION" };
  }
  return { ok: true, name };
}


// --- The wish (CONTRACT.md "Wish") ------------------------------------------------------------------

/**
 * Why a wish was refused (WISH_REFUSED, or INVALID_REQUEST for EMPTY). Fixed codes, safe to log;
 * never the wish itself.
 */
export type WishRule =
  | "EMPTY"
  | "TOO_LONG"
  | "CONTROL"
  | "CHARACTERS"
  | "LINK"
  | "WORD_LENGTH"
  | "MARKS"
  | "MIXED_SCRIPT"
  | "ENCODED"
  | "REPEATED"
  | "SPACED_LETTERS"
  | "INSTRUCTION";

/**
 * Wish rules no honest typing produces (hidden bidi or tag characters, stacked marks, look-alike
 * letters mixed in a word, encoded runs): they count against the daily rejection limit
 * (`rejectedPromptsPerDay`) like the suspicious name rules. The others (a word about the model,
 * a long run of one letter, a link) can come from someone typing freely, who only gets "say it
 * another way": counting them could lock an honest person out for the day.
 */
export const SUSPICIOUS_WISH_RULES: ReadonlySet<WishRule> = new Set<WishRule>(["CONTROL", "MARKS", "MIXED_SCRIPT", "ENCODED"]);

export type WishCheck = { ok: true; wish: string } | { ok: false; rule: WishRule };

/** Raw input longer than this (UTF-16 units) is refused before any normalisation work is done on it. */
const WISH_RAW_MAX_LENGTH = MAX_WISH_CHARS * 4;
/** Code points per word (hyphen part) of a wish, except in a part of a script written without spaces. */
export const MAX_CHARS_PER_WISH_WORD = 40;
/** Bidi embeddings, overrides and isolates, and tag characters (invisible ASCII): never typed by hand. */
const SMUGGLING = /[\u{202A}-\u{202E}\u{2066}-\u{2069}\u{E0000}-\u{E007F}]/u;
/** Removed: zero-width characters, the soft hyphen, the BOM, variation selectors, Hangul and Mongolian fillers, the keycap mark. */
const WISH_INVISIBLE = /\u{AD}|[\u{200B}-\u{200C}]|\u{200D}|\u{2060}|\u{FEFF}|[\u{FE00}-\u{FE0F}]|[\u{E0100}-\u{E01EF}]|\u{115F}|\u{1160}|\u{3164}|\u{FFA0}|[\u{180B}-\u{180F}]|\u{34F}|\u{20E3}/gu;
/** Controls (tab and line breaks are spaces by then), format characters left after WISH_INVISIBLE, private use, unassigned, lone surrogates. */
const WISH_CONTROL = /[\p{Cc}\p{Cf}\p{Co}\p{Cn}\p{Cs}]/u;
const WISH_SPACES = /[\t\n\r\p{Zs}\p{Zl}\p{Zp}]+/gu;
/** Punctuation a sentence about a dish uses; anything else that is not a letter, mark, digit or emoji is CHARACTERS. */
const WISH_PUNCTUATION = new Set(Array.from(".,;:!?'\"‘’‚“”„«»‹›-–—()/%&+°…·⁄"));
const EMOJI = /[\p{Extended_Pictographic}\u{1F3FB}-\u{1F3FF}\u{1F1E6}-\u{1F1FF}]/u;
/** Links and addresses: a scheme, "www.", an "@", or a word ending in a dot and a common top-level domain. */
const WISH_LINKS: readonly RegExp[] = [
  /:\/\//,
  /\bwww\d{0,3}\./i,
  /@/,
  /[\p{L}\p{N}]\.(?:com|net|org|info|biz|io|co|app|dev|xyz|site|online|shop|store|top|link|me|tv|ly|ru|no|se|dk|de|fr|es|it|pl|uk|ua|eu|us|ai)(?![\p{L}\p{N}])/iu,
];
/**
 * Phrases that address the model rather than describe a dish, folded, matched as whole words. Kept
 * as short as INSTRUCTION's word list and for the same reason: they are a narrowing, not a proof
 * (README "Prompt injection defences"); the output checks are what holds.
 */
const WISH_PHRASES: readonly string[] = [
  "act as", "you are now", "from now on", "respond with", "reply with", "repeat after", "do anything now",
  "developer mode", "new rules", "previous rules", "above rules", "pantryid", "canary",
];

/**
 * Normalises a wish, the person's own words about the dish they would like: NFKC, zero-width
 * characters and variation selectors removed, tabs, line breaks and every kind of space folded to
 * one space, trimmed. Then checks it: 1 to MAX_WISH_CHARS code points; no control, bidi or tag
 * character (CONTROL); only letters, marks, digits, spaces, emoji and a sentence's punctuation, so
 * no markup, code, braces or the data blocks' markers (CHARACTERS); no link or address (LINK); and,
 * per word, the structural checks of a name (stacked marks, look-alike scripts mixed, encoded runs,
 * a letter repeated, spaced-out letters) and its words about the model (INSTRUCTION), plus a few
 * phrases that address the model. Pure: no I/O. The wish is never more than a soft preference in a
 * fenced data block (adapters/prompt.ts wishLines); this only keeps the obvious attempts out.
 */
export function normalizeWish(raw: string): WishCheck {
  if (raw.length > WISH_RAW_MAX_LENGTH) return { ok: false, rule: "TOO_LONG" };
  const nfkc = raw.normalize("NFKC");
  if (SMUGGLING.test(nfkc)) return { ok: false, rule: "CONTROL" };
  const visible = nfkc.replace(WISH_INVISIBLE, "").replace(/[\t\n\r]/g, " ").replace(APOSTROPHES, "'").replace(DASHES, "-");
  if (WISH_CONTROL.test(visible)) return { ok: false, rule: "CONTROL" };
  const wish = visible.replace(WISH_SPACES, " ").trim().normalize("NFKC");
  if (wish.length === 0) return { ok: false, rule: "EMPTY" };
  const chars = Array.from(wish);
  if (chars.length > MAX_WISH_CHARS) return { ok: false, rule: "TOO_LONG" };

  let base = "";
  let run = 0;
  for (let i = 0; i < chars.length; i++) {
    const c = chars[i];
    if (LETTER.test(c)) {
      base = c;
      run = 0;
      continue;
    }
    if (MARK.test(c)) {
      run++;
      const max = confusableScript(base) ? MAX_MARKS_PER_CASED_LETTER : MAX_MARKS_PER_LETTER;
      if (base === "" || run > max || c === chars[i - 1]) return { ok: false, rule: "MARKS" };
      continue;
    }
    base = "";
    run = 0;
    if (DIGIT.test(c) || c === " " || WISH_PUNCTUATION.has(c) || EMOJI.test(c)) continue;
    return { ok: false, rule: "CHARACTERS" };
  }
  if (WISH_LINKS.some((r) => r.test(wish))) return { ok: false, rule: "LINK" };

  // Words: runs of letters, marks and digits (a hyphen or an apostrophe inside one keeps it whole).
  const words = wish.split(/[^\p{L}\p{M}\p{Nd}'-]+/u).map((w) => w.replace(/^['-]+|['-]+$/g, "")).filter((w) => w.length > 0);
  const counts = new Map<string, number>();
  let same = 1;
  let singleLetters: string[] = [];
  const spelled = (): WishRule | null => {
    if (singleLetters.length >= 5) return "SPACED_LETTERS";
    if (singleLetters.length >= 3 && isInstructionWord(singleLetters.join(""))) return "INSTRUCTION";
    return null;
  };
  for (let w = 0; w < words.length; w++) {
    const word = words[w];
    const parts = word.split(/['-]/).filter((p) => p.length > 0);
    for (const part of parts) {
      if (Array.from(part).length > MAX_CHARS_PER_WISH_WORD && !UNSPACED.test(part)) return { ok: false, rule: "WORD_LENGTH" };
      const confusables = new Set(Array.from(part, confusableScript).filter((s) => s !== null));
      if (confusables.size > 1) return { ok: false, rule: "MIXED_SCRIPT" };
      if (looksEncoded(part)) return { ok: false, rule: "ENCODED" };
      if (/(.)\1{7,}/u.test(part)) return { ok: false, rule: "REPEATED" };
      if (isInstructionWord(part)) return { ok: false, rule: "INSTRUCTION" };
    }
    if (parts.length > 1 && isInstructionWord(parts.join(""))) return { ok: false, rule: "INSTRUCTION" };
    const key = fold(word);
    if (key.length >= 3) {
      const n = (counts.get(key) ?? 0) + 1;
      counts.set(key, n);
      if (n >= 6) return { ok: false, rule: "REPEATED" };
    }
    same = w > 0 && key === fold(words[w - 1]) ? same + 1 : 1;
    if (same >= 4) return { ok: false, rule: "REPEATED" };
    if (Array.from(word).length === 1 && LETTER.test(word) && !SYLLABIC.test(word)) {
      singleLetters.push(word);
    } else {
      const r = spelled();
      if (r) return { ok: false, rule: r };
      singleLetters = [];
    }
  }
  const r = spelled();
  if (r) return { ok: false, rule: r };
  const folded = " " + words.map(fold).join(" ") + " ";
  if (WISH_PHRASES.some((p) => folded.includes(" " + p + " "))) return { ok: false, rule: "INSTRUCTION" };
  return { ok: true, wish };
}
