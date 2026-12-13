import { gtinCheckDigit, isValidGtin } from "../src/core/gtin";

describe("isValidGtin (GS1 mod-10)", () => {
  test("real codes of every GTIN length pass", () => {
    for (const code of [
      "96385074", // GTIN-8 (EAN-8)
      "036000291452", // GTIN-12 (UPC-A)
      "7038010009457", // GTIN-13 (EAN-13), Kassalapp sample
      "7039610000318",
      "4006381333931",
      "10614141000415", // GTIN-14
      "07038010009457", // an EAN-13 written as GTIN-14
      "0001234567895",
    ]) {
      expect(isValidGtin(code), code).toBe(true);
    }
  });

  test("a wrong check digit fails", () => {
    for (const code of ["96385075", "036000291453", "7038010009458", "7041110000014", "70380100094570", "0001234567890"]) {
      expect(isValidGtin(code), code).toBe(false);
    }
  });

  test("all zeros fail at every length, though the arithmetic holds", () => {
    expect(gtinCheckDigit("000000000000")).toBe(0);
    for (const n of [8, 12, 13, 14]) expect(isValidGtin("0".repeat(n))).toBe(false);
  });

  test("not a GTIN length or not digits fails", () => {
    for (const code of ["", "1234567", "123456789", "1234567890", "12345678901", "123456789012345", "7038010009457 ", "703801000945a", "-703801000945", "７０３８０１０００９４５７"]) {
      expect(isValidGtin(code), JSON.stringify(code)).toBe(false);
    }
  });

  test("the check digit, weights 3 and 1 from the right", () => {
    expect(gtinCheckDigit("703801000945")).toBe(7);
    expect(gtinCheckDigit("9638507")).toBe(4);
    expect(gtinCheckDigit("03600029145")).toBe(2);
    expect(gtinCheckDigit("1061414100041")).toBe(5);
  });
});
