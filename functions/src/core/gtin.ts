/**
 * The barcode rule of the grocery callables (README "Grocery catalog"): a GTIN-8, -12, -13 or -14
 * whose last digit is the GS1 mod-10 check digit of the others, and not all zeros. Kassalapp
 * answers a made-up barcode (0000000000000 is one of its placeholders) with an unrelated product,
 * so a code that fails this rule is treated as no barcode at all: matched by name, never looked
 * up or priced by it.
 */

const GTIN_LENGTHS = new Set([8, 12, 13, 14]);

/** The GS1 check digit of [body] (digits only): weights 3, 1, 3... from the right. */
export function gtinCheckDigit(body: string): number {
  let sum = 0;
  for (let i = 0; i < body.length; i++) {
    const digit = body.charCodeAt(body.length - 1 - i) - 48;
    sum += digit * (i % 2 === 0 ? 3 : 1);
  }
  return (10 - (sum % 10)) % 10;
}

/** True for a GTIN-8/12/13/14 with a right check digit that is not all zeros. */
export function isValidGtin(code: string): boolean {
  if (!/^\d+$/.test(code) || !GTIN_LENGTHS.has(code.length)) return false;
  if (/^0+$/.test(code)) return false;
  return gtinCheckDigit(code.slice(0, -1)) === code.charCodeAt(code.length - 1) - 48;
}
