import Foundation

// The scanner's date parsing before this change (CameraScannerViewController.extractDate and
// TextualMonthDate, as of origin/main ca023400), kept only so measure.sh can compare.

enum ExpiryDatePlausibility {
    static let maxYearsFromToday = 10
    static func isPlausible(_ date: Date, today: Date = Date()) -> Bool {
        let calendar = Calendar(identifier: .gregorian)
        let currentYear = calendar.component(.year, from: today)
        let year = calendar.component(.year, from: date)
        return ((currentYear - maxYearsFromToday)...(currentYear + maxYearsFromToday)).contains(year)
    }
}

enum OldDateParser {
    static func extractDate(from lines: [String]) -> Date? {
        let formats = [
            "dd.MM.yyyy", "dd/MM/yyyy", "dd-MM-yyyy",
            "yyyy-MM-dd",
            "dd.MM.yy", "dd/MM/yy",
            "dd MMM yyyy", "dd MMM yy",
            "MM/yy", "MM/yyyy", "MM.yy", "MM.yyyy", "MM-yy", "MM-yyyy"
        ]
        // Month/year-only formats have no day component, so DateFormatter defaults to the
        // 1st of the month; expiry dates are conventionally the last day of the printed month.
        let monthYearOnlyFormats: Set<String> = ["MM/yy", "MM/yyyy", "MM.yy", "MM.yyyy", "MM-yy", "MM-yyyy"]

        for line in lines {
            // A month written as a word in any of the app's languages ("15 DÉC 2026", "15. MÄR 27",
            // "15 ОКТ 2026"); DateFormatter's "MMM" below reads only English ones.
            if let date = TextualMonthDate.parse(line) { return date }
            // Check for date pattern
            let datePatterns = [
                "\\b(\\d{1,2})[\\.\\/\\-](\\d{1,2})[\\.\\/\\-](\\d{2,4})\\b",
                "\\b(20\\d{2})[\\.\\/\\-](\\d{1,2})[\\.\\/\\-](\\d{1,2})\\b",
                "\\b(\\d{1,2})\\s+([A-Za-z]{3})\\.?\\s+(\\d{2,4})\\b",
                "\\b(0[1-9]|1[0-2])[\\.\\/\\-](20\\d{2}|\\d{2})\\b"
            ]

            for pattern in datePatterns {
                guard let regex = try? NSRegularExpression(pattern: pattern) else { continue }
                let nsString = line as NSString
                let matches = regex.matches(in: line, range: NSRange(location: 0, length: nsString.length))

                for match in matches {
                    let matchedStr = nsString.substring(with: match.range)
                    for format in formats {
                        let formatter = DateFormatter()
                        formatter.dateFormat = format
                        formatter.locale = Locale(identifier: "en_US_POSIX")
                        if format.contains("yy") && !format.contains("yyyy") {
                            // en_US_POSIX parses two-digit years literally (e.g. "26" -> year 26 AD)
                            // instead of inferring a century, unlike locale-aware formatters. Pin the
                            // pivot so every 00-99 value maps to 2000-2099, the only plausible range
                            // for a scanned grocery expiry date.
                            formatter.twoDigitStartDate = Calendar(identifier: .gregorian)
                                .date(from: DateComponents(year: 2000, month: 1, day: 1))
                        }
                        // ICU is lenient about digit count, so a "yyyy" format happily parses
                        // "29.07.27" as year 27 AD (and it is tried before the "yy" variant that
                        // applies the century pivot). Reject implausible years so the match
                        // falls through to the next format instead of storing a bogus date.
                        if let parsed = formatter.date(from: matchedStr), ExpiryDatePlausibility.isPlausible(parsed) {
                            if monthYearOnlyFormats.contains(format) {
                                return lastDayOfMonth(containing: parsed)
                            }
                            return parsed
                        }
                    }
                }
            }
        }

        return nil
    }

    static func lastDayOfMonth(containing date: Date) -> Date {
        let calendar = Calendar(identifier: .gregorian)
        guard let range = calendar.range(of: .day, in: .month, for: date),
              let firstOfMonth = calendar.date(from: calendar.dateComponents([.year, .month], from: date)) else {
            return date
        }
        return calendar.date(byAdding: .day, value: range.count - 1, to: firstOfMonth) ?? date
    }

}

/// A date whose month is a word in any of the app's languages, for `extractDate`.
enum TextualMonthDate {
    /// Month abbreviations and names by their first three letters, then whole: en, es, de, fr,
    /// sv, da, nb, ru. The same table as `shared`'s `DateOcrParser.MONTH_NAMES`; change both.
    static let monthNames: [String: Int] = [
        "jan": 1, "ene": 1, "janv": 1, "янв": 1,
        "feb": 2, "fev": 2, "fév": 2, "фев": 2,
        "mar": 3, "mrz": 3, "mär": 3, "мар": 3,
        "apr": 4, "avr": 4, "abr": 4, "апр": 4,
        "may": 5, "mai": 5, "maj": 5, "мая": 5, "май": 5,
        "jun": 6, "juin": 6, "июн": 6,
        "jul": 7, "juil": 7, "juillet": 7, "июл": 7,
        "aug": 8, "août": 8, "aout": 8, "aoû": 8, "ago": 8, "авг": 8,
        "sep": 9, "sept": 9, "сен": 9,
        "oct": 10, "okt": 10, "окт": 10,
        "nov": 11, "ноя": 11,
        "dec": 12, "dez": 12, "déc": 12, "dic": 12, "des": 12, "дек": 12,
    ]

    private static let regex = try? NSRegularExpression(
        pattern: #"\b(\d{1,2})\.?\s+(\p{L}{3,10})\.?\s+(\d{2,4})\b"#)

    /// "DD MMM YYYY" (or YY) with the month as a word in any of the app's languages.
    static func parse(_ line: String) -> Date? {
        guard let regex else { return nil }
        let ns = line as NSString
        for match in regex.matches(in: line, range: NSRange(location: 0, length: ns.length)) {
            let word = ns.substring(with: match.range(at: 2)).lowercased()
            guard let day = Int(ns.substring(with: match.range(at: 1))),
                  let month = monthNames[String(word.prefix(3))] ?? monthNames[word],
                  var year = Int(ns.substring(with: match.range(at: 3))) else { continue }
            if year < 100 { year += 2000 } else if !(2000...2099).contains(year) { continue }
            var components = DateComponents(year: year, month: month, day: day)
            components.calendar = Calendar(identifier: .gregorian)
            guard components.isValidDate, let date = components.date,
                  ExpiryDatePlausibility.isPlausible(date) else { continue }
            return date
        }
        return nil
    }
}

