import Foundation

/// A printed date read off a pack: the day, the text it came from, and how sure the parser is.
/// Days are plain year/month/day, so the rule doesn't depend on a time zone.
public struct OcrDay: Hashable, Comparable, CustomStringConvertible {
    public let year: Int
    public let month: Int
    public let day: Int

    public init(year: Int, month: Int, day: Int) {
        self.year = year
        self.month = month
        self.day = day
    }

    /// Midnight of the day in the gregorian calendar of the device's time zone, as the app's
    /// other dates are.
    public var date: Date? {
        var components = DateComponents(year: year, month: month, day: day)
        components.calendar = Calendar(identifier: .gregorian)
        components.timeZone = TimeZone.current
        return components.date
    }

    /// yyyy-MM-dd, the fixture's form.
    public var description: String {
        String(format: "%04d-%02d-%02d", year, month, day)
    }

    public static func < (lhs: OcrDay, rhs: OcrDay) -> Bool {
        (lhs.year, lhs.month, lhs.day) < (rhs.year, rhs.month, rhs.day)
    }
}

public struct DateOcrResult: Equatable {
    public let day: OcrDay
    public let rawMatch: String
    public let confidence: Double
    public let formatDescription: String
    /// Read on a line with a keyword, or just below one (see `DateOcrParser.parseCandidates`).
    public let nearKeyword: Bool
}

/// The printed-date rule, a faithful port of `shared`'s `DateOcrParser` (the reference): change
/// both. Checked against shared/src/androidHostTest/fixtures/date_ocr.json by
/// `iosApp/DateOcrCheck/check.sh`. Works in UTF-16 code units, as the Kotlin does.
public enum DateOcrParser {
    /// Words printed beside an expiry date, in the app's languages and the usual abbreviations
    /// (en, es, de, fr, sv, da, nb, ru). Matched against the lower-cased line, never inside a
    /// longer word, though a digit may follow ("EXP24.11.26"). "Ø" and "Ö" are also taken as O or
    /// 0, as text recognition often reads them.
    static let keywordWords: [String] = [
        // en, and the codes printed in several languages
        #"exp"#, #"bb"#, #"bbd"#, #"b[b8]f"#, #"best\s*before"#, #"best\s*by"#, #"use\s*by"#, #"expires?"#, #"val"#, #"venc"#,
        // es
        #"cad"#, #"caducidad"#, #"consumir\s*(?:pref(?:erentemente)?\.?\s*)?antes"#, #"fecha\s*de\s*caducidad"#,
        // de
        #"mhd"#, #"mindestens\s*haltbar"#, #"haltbar\s*bis"#, #"verbrauchen\s*bis"#, #"verbrauchsdatum"#,
        // fr
        #"[àa]\s*cons(?:ommer|umer)?"#, #"dlc"#, #"ddm"#, #"dluo"#,
        // sv
        #"b[äa]st\s*f[öo0]re"#, #"f[öo0]rbrukas\s*f[öo0]re"#, #"sista\s*f[öo]rbrukningsdag"#,
        // da
        #"bedst\s*f[øo0]r"#, #"mindst\s*holdbar"#, #"sidste\s*anvendelsesdato"#, #"anvendes\s*inden"#,
        // nb
        #"best\s*f[øo0]r"#, #"siste\s*forbruksdag"#,
        // ru
        #"годен\s*до"#, #"годна\s*до"#, #"употребить\s*до"#, #"срок\s*годности"#,
    ]

    static let keywordRegex = regex(#"(?<![\p{L}\p{N}])("# + keywordWords.joined(separator: "|") + #")(?!\p{L})"#)

    static func hasKeyword(_ line: String) -> Bool {
        let lower = line.lowercased()
        return keywordRegex.firstMatch(in: lower, range: NSRange(location: 0, length: (lower as NSString).length)) != nil
    }

    /// Month abbreviations and names by their first three letters, then whole: en, es, de, fr,
    /// sv, da, nb, ru. "juin" and "juil" share "jui", so both are listed whole.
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

    /// Below this a candidate is never used: not by the scanner, not in a vote.
    public static let minConfidence = 0.65
    /// A date read only by the forgiving step: beside a keyword, and without one. Never
    /// `singleFrameConfidence`, so such a read always needs a second frame.
    static let forgivingKeywordConfidence = 0.90
    static let forgivingConfidence = 0.66
    /// A candidate at least this sure, beside a keyword, is accepted from one frame (`DateReadVote`).
    public static let singleFrameConfidence = 0.95

    /// As `DateUtils.MAX_PLAUSIBLE_EXPIRY_YEARS` and `ExpiryDatePlausibility.maxYearsFromToday`.
    static let maxPlausibleYears = 10

    /// The highest-confidence date in the lines (the first of equals), or nil.
    public static func parseBestDate(_ lines: [String], referenceYear: Int) -> DateOcrResult? {
        var best: DateOcrResult?
        for candidate in parseCandidates(lines, referenceYear: referenceYear)
        where best == nil || candidate.confidence > best!.confidence {
            best = candidate
        }
        return best
    }

    /// Every date the lines read, one per date (its best reading), in the order they first
    /// appear. A line is near a keyword when it has one, the line above has one, or one is split
    /// over the line above and this one or over the two lines above ("BEST" / "FØR" / "24.04 18").
    public static func parseCandidates(_ lines: [String], referenceYear: Int) -> [DateOcrResult] {
        var candidates: [DateOcrResult] = []
        for (index, line) in lines.enumerated() {
            let previous = index >= 1 ? lines[index - 1] : nil
            let beforePrevious = index >= 2 ? lines[index - 2] : nil
            var nearby = hasKeyword(line)
            if !nearby, let previous {
                nearby = hasKeyword(previous) || hasKeyword("\(previous) \(line)")
            }
            if !nearby, let previous, let beforePrevious {
                nearby = !hasKeyword(beforePrevious) && hasKeyword("\(beforePrevious) \(previous)")
            }
            extractDates(line, keywordNearby: nearby, referenceYear: referenceYear, into: &candidates)
            extractForgivingDates(line, keywordNearby: nearby, referenceYear: referenceYear, into: &candidates)

            // A date whose groups came back as lines of their own ("11." / "11." / "25", wide
            // gaps in dot-matrix print): this line and the one or two above it joined, read only by
            // the forgiving step and only beside a keyword.
            if let previous, isFragment(line) {
                func keywordBefore(_ i: Int) -> Bool { i >= 0 && hasKeyword(lines[i]) }
                if endsInFragment(previous) {
                    let joined = "\(previous) \(line)"
                    if hasKeyword(joined) || keywordBefore(index - 2) {
                        extractForgivingDates(joined, keywordNearby: true, referenceYear: referenceYear,
                                              into: &candidates, forgivenOnly: true)
                    }
                }
                if let beforePrevious, isFragment(previous), endsInFragment(beforePrevious) {
                    let joined = "\(beforePrevious) \(previous) \(line)"
                    if hasKeyword(joined) || keywordBefore(index - 3) {
                        extractForgivingDates(joined, keywordNearby: true, referenceYear: referenceYear,
                                              into: &candidates, forgivenOnly: true)
                    }
                }
            }
        }
        var best: [DateOcrResult] = []
        for candidate in candidates {
            if let index = best.firstIndex(where: { $0.day == candidate.day }) {
                if candidate.confidence > best[index].confidence { best[index] = candidate }
            } else {
                best.append(candidate)
            }
        }
        return best
    }

    // MARK: The strict patterns

    static let dmy = regex(#"\b(\d{1,2})[\.\/\-](\d{1,2})[\.\/\-](\d{2,4})\b"#)
    static let ymd = regex(#"\b(20\d{2})[\.\/\-](\d{1,2})[\.\/\-](\d{1,2})\b"#)
    static let textualMonth = regex(#"\b(\d{1,2})\.?\s+(\p{L}{3,10})\.?\s+(\d{2,4})\b"#)
    static let monthFirst = regex(#"(?<![\p{L}\p{N}])(\p{L}{3,10})\.?\s+(\d{1,2}),?\s+(\d{2,4})\b"#)
    static let compactDmy = regex(#"\b(\d{2})(\d{2})(20\d{2})\b"#)
    /// Never the end or the start of a longer date: "02.26" in "31.02.26" is no February.
    static let monthYearOnly = regex(#"(?<![0-9][./\-])\b(0[1-9]|1[0-2])[./\-](20\d{2}|\d{2})\b(?![./\-][0-9])"#)

    static func extractDates(_ text: String, keywordNearby k: Bool, referenceYear: Int, into out: inout [DateOcrResult]) {
        func add(_ y: Int, _ m: Int, _ d: Int, _ raw: String, _ confidence: Double, _ format: String) {
            out.append(DateOcrResult(day: OcrDay(year: y, month: m, day: d), rawMatch: raw,
                                     confidence: confidence, formatDescription: format, nearKeyword: k))
        }
        for g in matches(dmy, text) {
            guard let d = Int(g[1]), let m = Int(g[2]), let yRaw = Int(g[3]),
                  let y = normalizeYear(yRaw), isValidDate(y, m, d, referenceYear) else { continue }
            add(y, m, d, g[0], k ? 0.95 : 0.70, "DD.MM.YY(YY)")
        }
        for g in matches(ymd, text) {
            guard let y = Int(g[1]), let m = Int(g[2]), let d = Int(g[3]), isValidDate(y, m, d, referenceYear) else { continue }
            add(y, m, d, g[0], k ? 0.98 : 0.75, "YYYY-MM-DD")
        }
        for g in matches(textualMonth, text) {
            guard let d = Int(g[1]), let m = findMonth(g[2].lowercased()), let yRaw = Int(g[3]),
                  let y = normalizeYear(yRaw), isValidDate(y, m, d, referenceYear) else { continue }
            add(y, m, d, g[0], k ? 0.99 : 0.85, "DD MMM YYYY")
        }
        for g in matches(monthFirst, text) {
            guard let m = findMonth(g[1].lowercased()), let d = Int(g[2]), let yRaw = Int(g[3]),
                  let y = normalizeYear(yRaw), isValidDate(y, m, d, referenceYear) else { continue }
            add(y, m, d, g[0], k ? 0.99 : 0.85, "MMM DD YYYY")
        }
        for g in matches(compactDmy, text) {
            guard let d = Int(g[1]), let m = Int(g[2]), let y = Int(g[3]), isValidDate(y, m, d, referenceYear) else { continue }
            add(y, m, d, g[0], k ? 0.90 : 0.60, "DDMMYYYY")
        }
        for g in matches(monthYearOnly, text) {
            guard let m = Int(g[1]), let yRaw = Int(g[2]), let y = normalizeYear(yRaw),
                  (1...12).contains(m), isPlausibleYear(y, referenceYear) else { continue }
            add(y, m, daysInMonth(y, m), g[0], k ? 0.85 : 0.55, "MM/YY")
        }
    }

    // MARK: The forgiving step: dot-matrix and inkjet dates as text recognition reads them

    /// Characters text recognition reads for digits in dot-matrix and inkjet print, and the digit
    /// each stands for. Only ever mapped inside a date-shaped token, at most `maxMisreads` of them.
    static let misreads: [UInt16: UInt16] = {
        let pairs: [(Character, Character)] = [
            ("O", "0"), ("o", "0"), ("D", "0"), ("Q", "0"),
            ("I", "1"), ("l", "1"), ("|", "1"),
            ("S", "5"), ("B", "8"), ("Z", "2"), ("G", "6"),
        ]
        var map: [UInt16: UInt16] = [:]
        for (from, to) in pairs { map[from.utf16.first!] = to.utf16.first! }
        return map
    }()
    static let maxMisreads = 2
    static let strongSeparators: Set<Character> = [".", "/", "-"]
    static let digitClass = "[0-9OoDQIl|SBZG]"
    /// A separator: one punctuation mark with spaces around it, or spaces alone.
    static let separator = "(?: *[./,:-] *| +)"

    /// A line that is only one group of a date and maybe its separator ("11.", "25").
    static let fragment = regex("^ *\(digitClass){1,4} *[./,-]? *$")
    /// A line ending in such a group ("BEST FØR: 11.").
    static let fragmentEnd = regex("(?:^|[^0-9OoDQIl|SBZG])\(digitClass){1,4} *[./,-]? *$")

    static func isFragment(_ line: String) -> Bool {
        fragment.firstMatch(in: line, range: NSRange(location: 0, length: (line as NSString).length)) != nil
    }
    static func endsInFragment(_ line: String) -> Bool {
        fragmentEnd.firstMatch(in: line, range: NSRange(location: 0, length: (line as NSString).length)) != nil
    }

    // Anchored at the token's start by `.anchored` (the Kotlin's "^" on the rest of the line).
    static let threeGroups = regex("(\(digitClass){1,2})(\(separator))(\(digitClass){1,2})(\(separator))(\(digitClass){4}|\(digitClass){2})")
    static let dayThenMonthYear = regex("(\(digitClass){2})(\(separator))(\(digitClass){4})")
    static let dayMonthThenYear = regex("(\(digitClass){4})(\(separator))(\(digitClass){2})")
    static let sixDigits = regex("(\(digitClass){6})")

    static func isAsciiDigit(_ u: UInt16) -> Bool { u >= 0x30 && u <= 0x39 }
    static func isDigitLike(_ u: UInt16) -> Bool { isAsciiDigit(u) || misreads[u] != nil }
    static func isLetter(_ u: UInt16) -> Bool {
        guard let scalar = Unicode.Scalar(u) else { return false }
        return Character(scalar).isLetter
    }

    /// A token may start at `index`: not inside a longer number, and a token starting with a
    /// misread letter not inside a word.
    static func mayStart(_ text: [UInt16], at index: Int) -> Bool {
        guard index > 0 else { return true }
        let before = text[index - 1]
        if isDigitLike(before) { return false }
        return isAsciiDigit(text[index]) || !isLetter(before)
    }

    /// A token may end before `end`, the mirror of `mayStart`.
    static func mayEnd(_ text: [UInt16], at end: Int) -> Bool {
        guard end < text.count else { return true }
        let after = text[end]
        if isDigitLike(after) { return false }
        return isAsciiDigit(text[end - 1]) || !isLetter(after)
    }

    /// `groups` as digits, or nil when one has no real digit or there are too many misreads.
    static func digitsOf(_ groups: [String]) -> [String]? {
        if groups.contains(where: { !$0.utf16.contains(where: isAsciiDigit) }) { return nil }
        let misread = groups.reduce(0) { $0 + $1.utf16.filter { !isAsciiDigit($0) }.count }
        if misread > maxMisreads { return nil }
        return groups.map { group in
            String(utf16CodeUnits: group.utf16.map { misreads[$0] ?? $0 }, count: group.utf16.count)
        }
    }

    /// Dates as dot-matrix and inkjet print come out of text recognition: a space for a separator
    /// ("24.04 18", "24. 04 18"; spaces alone, "24 04 18", only beside a keyword), a comma or a
    /// colon for a dot (never two colons, nor a colon with a space alone: those are times), a
    /// separator missing ("24.0418", "2404.18", "240418", only beside a keyword), and the usual
    /// misread characters inside the token (`misreads`). Every group needs a real digit, and the
    /// token can't be part of a longer number. What the strict patterns read the same way scores as
    /// they do; anything forgiven scores `forgivingKeywordConfidence` or `forgivingConfidence`.
    /// `forgivenOnly`: lines joined by `parseCandidates`, never scored as a clean read.
    static func extractForgivingDates(_ text: String, keywordNearby k: Bool, referenceYear: Int, into out: inout [DateOcrResult],
                                      forgivenOnly: Bool = false) {
        let forgiven = k ? forgivingKeywordConfidence : forgivingConfidence
        func add(_ day: String, _ month: String, _ year: String, _ raw: String, _ confidence: Double) {
            guard let yRaw = Int(year), let y = normalizeYear(yRaw), let m = Int(month), let d = Int(day),
                  isValidDate(y, m, d, referenceYear) else { return }
            out.append(DateOcrResult(day: OcrDay(year: y, month: m, day: d), rawMatch: raw,
                                     confidence: confidence, formatDescription: "DD.MM.YY~", nearKeyword: k))
        }
        let units = Array(text.utf16)
        let ns = text as NSString
        for start in units.indices {
            guard isDigitLike(units[start]), mayStart(units, at: start) else { continue }
            let rest = NSRange(location: start, length: units.count - start)
            func find(_ regex: NSRegularExpression) -> [String]? {
                guard let match = regex.firstMatch(in: text, options: .anchored, range: rest),
                      mayEnd(units, at: start + match.range.length) else { return nil }
                return (0..<match.numberOfRanges).map { index in
                    let range = match.range(at: index)
                    return range.location == NSNotFound ? "" : ns.substring(with: range)
                }
            }

            if let g = find(threeGroups), let digits = digitsOf([g[1], g[3], g[5]]) {
                let (day, sep1, month, sep2, year) = (g[1], g[2], g[3], g[4], g[5])
                let p1 = sep1.trimmingCharacters(in: .whitespaces).first
                let p2 = sep2.trimmingCharacters(in: .whitespaces).first
                let allowed: Bool
                if p1 == nil && p2 == nil {
                    allowed = k
                } else if p1 == ":" && p2 == ":" {
                    allowed = false
                } else if p1 == nil || p2 == nil {
                    allowed = strongSeparators.contains((p1 ?? p2)!)
                } else {
                    allowed = true
                }
                if allowed {
                    let clean = !forgivenOnly && digits == [day, month, year] && sep1.utf16.count == 1 && sep2.utf16.count == 1
                        && p1.map(strongSeparators.contains) == true && p2.map(strongSeparators.contains) == true
                    let confidence = !clean ? forgiven : (k ? 0.95 : 0.70)
                    add(digits[0], digits[1], digits[2], g[0], confidence)
                }
            }

            guard k else { continue }
            for (regex, _) in [(dayThenMonthYear, 2), (dayMonthThenYear, 4)] {
                guard let g = find(regex), !g[2].contains(":"),
                      let joined = digitsOf([g[1], g[3]])?.joined() else { continue }
                let digits = Array(joined)
                add(String(digits[0..<2]), String(digits[2..<4]), String(digits[4..<6]), g[0], forgiven)
            }
            if let g = find(sixDigits), let joined = digitsOf([g[0]])?.first {
                let digits = Array(joined)
                add(String(digits[0..<2]), String(digits[2..<4]), String(digits[4..<6]), g[0], forgiven)
            }
        }
    }

    // MARK: Dates

    static func findMonth(_ word: String) -> Int? {
        monthNames[String(word.prefix(3))] ?? monthNames[word]
    }

    static func normalizeYear(_ raw: Int) -> Int? {
        if (2000...2099).contains(raw) { return raw }
        if (0...99).contains(raw) { return raw <= 50 ? 2000 + raw : 1900 + raw }
        return nil
    }

    static func isPlausibleYear(_ year: Int, _ referenceYear: Int) -> Bool {
        ((referenceYear - maxPlausibleYears)...(referenceYear + maxPlausibleYears)).contains(year)
    }

    static func isValidDate(_ year: Int, _ month: Int, _ day: Int, _ referenceYear: Int) -> Bool {
        isPlausibleYear(year, referenceYear) && (1...12).contains(month) && (1...daysInMonth(year, month)).contains(day)
    }

    static func daysInMonth(_ year: Int, _ month: Int) -> Int {
        switch month {
        case 1, 3, 5, 7, 8, 10, 12: return 31
        case 4, 6, 9, 11: return 30
        case 2: return (year % 4 == 0 && year % 100 != 0) || year % 400 == 0 ? 29 : 28
        default: return 30
        }
    }

    // MARK: Regex helpers

    static func regex(_ pattern: String) -> NSRegularExpression {
        // The patterns are constants; one that doesn't compile is a programming error.
        try! NSRegularExpression(pattern: pattern)
    }

    /// Every match's groups, the whole match first; a group that took no part is "".
    static func matches(_ regex: NSRegularExpression, _ text: String) -> [[String]] {
        let ns = text as NSString
        return regex.matches(in: text, range: NSRange(location: 0, length: ns.length)).map { match in
            (0..<match.numberOfRanges).map { index in
                let range = match.range(at: index)
                return range.location == NSNotFound ? "" : ns.substring(with: range)
            }
        }
    }
}
