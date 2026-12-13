import Foundation

/// An item's optional amount with a unit ("400 ml", "500 g", "1.5 kg"), beside its quantity (how
/// many of it). Nothing needs it: an item without one is the default, and the person can always
/// leave it empty.
///
/// Stored, backed up and remembered as one canonical text, `canonical`: the number with a full
/// stop and no trailing zeros, a space, the unit's code ("400 ml", "1.5 kg", "0.25 l"). Anything
/// else read back (a newer unit, a hand-edited backup) reads as no amount (`parse`).
///
/// A hand port of shared's `ItemAmount.kt`; both run against
/// shared/src/androidHostTest/fixtures/item_amount.json (iOS: iosApp/RecipeConfigCheck/check.sh).
/// Pure: no SwiftUI, no SwiftData, no strings files.
public struct ItemAmount: Equatable, Hashable, Sendable {
    /// Hundredths of `unit`: 40000 is 400, 150 is 1.5. Whole hundredths keep the text exact.
    public let hundredths: Int
    public let unit: AmountUnit

    public init(hundredths: Int, unit: AmountUnit) {
        self.hundredths = hundredths
        self.unit = unit
    }

    /// "400 ml", "1.5 kg": what is stored and what goes into a request.
    public var canonical: String { "\(ItemAmounts.format(hundredths, decimalSeparator: ".")) \(unit.rawValue)" }

    /// The number as the person reads it, with the app language's decimal separator.
    public func number(decimalSeparator: String) -> String {
        ItemAmounts.format(hundredths, decimalSeparator: decimalSeparator)
    }

    /// The canonical text back, or nil for nil, empty or anything not canonical-shaped.
    public static func parse(_ text: String?) -> ItemAmount? {
        guard let text, let groups = ItemAmounts.match(ItemAmounts.canonicalPattern, text),
              let unit = AmountUnit(rawValue: groups[1]) else { return nil }
        return of(groups[0], unit: unit)
    }

    /// The amount for what the form's number field says, or nil when it says nothing usable
    /// (empty, zero, not a number, or no unit). Accepts a full stop or a comma.
    public static func of(_ number: String, unit: AmountUnit?) -> ItemAmount? {
        guard let unit, let hundredths = ItemAmounts.parseNumber(number) else { return nil }
        return ItemAmount(hundredths: hundredths, unit: unit)
    }
}

/// The units an amount can have: weight and volume, metric. A count is the quantity's job.
/// The raw value is the stored code.
public enum AmountUnit: String, CaseIterable, Sendable {
    case gram = "g"
    case kilogram = "kg"
    case millilitre = "ml"
    case litre = "l"
}

/// The rules around `ItemAmount`: the form's number field and what is remembered. Android: the
/// top-level functions of `ItemAmount.kt`.
public enum ItemAmounts {
    /// The largest number an amount takes, in its own unit.
    public static let maxNumber = 99_999
    /// Digits before the separator, at most.
    public static let maxWholeDigits = 5
    /// Digits after the separator, at most.
    public static let maxDecimals = 2

    // ASCII digits only, written out: NSRegularExpression's \d matches every script's digits.
    static let canonicalPattern = "^([0-9]{1,5}(?:\\.[0-9]{1,2})?) ([a-z]{1,3})$"
    private static let numberPattern = "^([0-9]{1,5})(?:[.,]([0-9]{0,2}))?$"
    private static let typingPattern = "^(?:[0-9]{1,5}(?:[.,][0-9]{0,2})?)?$"

    /// The capture groups of a whole-string match ("" for one that took no part), or nil.
    static func match(_ pattern: String, _ text: String) -> [String]? {
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return nil }
        let whole = NSRange(text.startIndex..., in: text)
        guard let found = regex.firstMatch(in: text, options: [.anchored], range: whole),
              found.range == whole else { return nil }
        return (1..<found.numberOfRanges).map { index in
            Range(found.range(at: index), in: text).map { String(text[$0]) } ?? ""
        }
    }

    /// Whether `text` may stand in the number field while it is being typed ("", "1", "1,",
    /// "1.5"): the field refuses a keystroke that would make it anything else.
    public static func isNumberInput(_ text: String) -> Bool {
        match(typingPattern, text) != nil
    }

    /// Hundredths for "400", "1,5", "1.25", "2." (ASCII digits only), or nil for empty, zero or
    /// anything else. Surrounding spaces are ignored.
    public static func parseNumber(_ text: String) -> Int? {
        guard let groups = match(numberPattern, text.trimmingCharacters(in: .whitespaces)),
              let whole = Int(groups[0]) else { return nil }
        let fractionText = groups[1].padding(toLength: maxDecimals, withPad: "0", startingAt: 0)
        guard let fraction = Int(fractionText) else { return nil }
        let hundredths = whole * 100 + fraction
        return hundredths > 0 && hundredths <= maxNumber * 100 ? hundredths : nil
    }

    /// 40000 → "400", 150 → "1.5", 125 → "1.25", 5 → "0.05", with `decimalSeparator`.
    public static func format(_ hundredths: Int, decimalSeparator: String) -> String {
        let whole = hundredths / 100
        let fraction = hundredths % 100
        if fraction == 0 { return "\(whole)" }
        if fraction % 10 == 0 { return "\(whole)\(decimalSeparator)\(fraction / 10)" }
        return "\(whole)\(decimalSeparator)\(fraction < 10 ? "0" : "")\(fraction)"
    }

    /// What the add form starts from for a product, from what was remembered: the amount saved
    /// with its barcode (`byBarcode`) wins, else the one saved with its name (`byName`). Each is
    /// the remembered text: nil when nothing was ever chosen there, "" when the person chose none
    /// (which still wins over the other), else the canonical amount.
    public static func remembered(byBarcode: String?, byName: String?) -> ItemAmount? {
        byBarcode != nil ? ItemAmount.parse(byBarcode) : ItemAmount.parse(byName)
    }

    /// What is remembered for an amount the person saved: "" for none, so the choice of none is
    /// remembered too.
    public static func memoryText(_ amount: ItemAmount?) -> String {
        amount?.canonical ?? ""
    }
}
