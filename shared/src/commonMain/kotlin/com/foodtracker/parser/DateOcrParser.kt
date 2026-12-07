package com.foodtracker.parser

import com.foodtracker.util.DateUtils
import kotlinx.datetime.LocalDate

data class DateOcrResult(
    val date: LocalDate,
    val rawMatch: String,
    val confidence: Float,
    val formatDescription: String,
    /** Read on a line with a keyword, or just below one (see [DateOcrParser.parseCandidates]). */
    val nearKeyword: Boolean = false
)

object DateOcrParser {

    /**
     * Words printed beside an expiry date, in the app's languages and the usual abbreviations
     * (en, es, de, fr, sv, da, nb, ru). Matched against the lower-cased line, never inside a
     * longer word; a letter-aware boundary rather than `\b`, which treats "ø", "ä" or Cyrillic
     * as non-letters on the JVM. A digit may follow ("EXP24.11.26"). "Ø" and "Ö" are also taken
     * as O or 0, as text recognition often reads them. iOS has a faithful port (see CLAUDE.md,
     * "Barcode/OCR pipeline"); both follow shared/src/androidHostTest/fixtures/date_ocr.json.
     */
    private val KEYWORD_PATTERN = Regex(
        "(?<![\\p{L}\\p{N}])(" + listOf(
            // en, and the codes printed in several languages
            "exp", "bb", "bbd", "b[b8]f", "best\\s*before", "best\\s*by", "use\\s*by", "expires?", "val", "venc",
            // es
            "cad", "caducidad", "consumir\\s*(?:pref(?:erentemente)?\\.?\\s*)?antes", "fecha\\s*de\\s*caducidad",
            // de
            "mhd", "mindestens\\s*haltbar", "haltbar\\s*bis", "verbrauchen\\s*bis", "verbrauchsdatum",
            // fr
            "[àa]\\s*cons(?:ommer|umer)?", "dlc", "ddm", "dluo",
            // sv
            "b[äa]st\\s*f[öo0]re", "f[öo0]rbrukas\\s*f[öo0]re", "sista\\s*f[öo]rbrukningsdag",
            // da
            "bedst\\s*f[øo0]r", "mindst\\s*holdbar", "sidste\\s*anvendelsesdato", "anvendes\\s*inden",
            // nb
            "best\\s*f[øo0]r", "siste\\s*forbruksdag",
            // ru
            "годен\\s*до", "годна\\s*до", "употребить\\s*до", "срок\\s*годности"
        ).joinToString("|") + ")(?!\\p{L})"
    )

    private fun hasKeyword(line: String): Boolean = KEYWORD_PATTERN.containsMatchIn(line.lowercase())

    /**
     * Month abbreviations and names, looked up by their first three letters and then whole
     * (`findMonth`): en, es, de, fr, sv, da, nb, ru. "juin" and "juil" share "jui", so both are
     * listed whole.
     */
    private val MONTH_NAMES = mapOf(
        "jan" to 1, "ene" to 1, "janv" to 1, "янв" to 1,
        "feb" to 2, "fev" to 2, "fév" to 2, "фев" to 2,
        "mar" to 3, "mrz" to 3, "mär" to 3, "мар" to 3,
        "apr" to 4, "avr" to 4, "abr" to 4, "апр" to 4,
        "may" to 5, "mai" to 5, "maj" to 5, "мая" to 5, "май" to 5,
        "jun" to 6, "juin" to 6, "июн" to 6,
        "jul" to 7, "juil" to 7, "juillet" to 7, "июл" to 7,
        "aug" to 8, "août" to 8, "aout" to 8, "aoû" to 8, "ago" to 8, "авг" to 8,
        "sep" to 9, "sept" to 9, "сен" to 9,
        "oct" to 10, "okt" to 10, "окт" to 10,
        "nov" to 11, "ноя" to 11,
        "dec" to 12, "dez" to 12, "déc" to 12, "dic" to 12, "des" to 12, "дек" to 12
    )

    /** Below this a candidate is never used: not by the scanner, not in a vote. */
    const val MIN_CONFIDENCE = 0.65f

    /** A date read only by the forgiving step ([extractForgivingDates]): beside a keyword, and
     *  without one. Never [SINGLE_FRAME_CONFIDENCE], so such a read always needs a second frame. */
    const val FORGIVING_KEYWORD_CONFIDENCE = 0.90f
    const val FORGIVING_CONFIDENCE = 0.66f

    /** A candidate at least this sure, beside a keyword, is accepted from one frame (see
     *  [com.foodtracker.viewmodel.DateReadVote]). */
    const val SINGLE_FRAME_CONFIDENCE = 0.95f

    /**
     * Parses a list of recognized text lines from OCR and returns the highest confidence
     * expiration date found (the first of equals, so with no keyword the first date wins).
     */
    fun parseBestDate(lines: List<String>, referenceYear: Int = DateUtils.today().year): DateOcrResult? =
        parseCandidates(lines, referenceYear).maxByOrNull { it.confidence }

    /**
     * Every date the lines read, one per date (its best reading), in the order they first
     * appear. A line is near a keyword when it has one, the line above has one, or one is split
     * over the line above and this one or over the two lines above ("BEST" / "FØR" / "24.04 18").
     */
    fun parseCandidates(lines: List<String>, referenceYear: Int = DateUtils.today().year): List<DateOcrResult> {
        val candidates = mutableListOf<DateOcrResult>()

        for (lineIndex in lines.indices) {
            val line = lines[lineIndex]
            val previous = lines.getOrNull(lineIndex - 1)
            val beforePrevious = lines.getOrNull(lineIndex - 2)
            val hasKeywordNearby = hasKeyword(line) ||
                (previous != null && (hasKeyword(previous) || hasKeyword("$previous $line"))) ||
                (previous != null && beforePrevious != null &&
                    !hasKeyword(beforePrevious) && hasKeyword("$beforePrevious $previous"))

            // Try different matchers on line
            extractDatesFromText(line, hasKeywordNearby, referenceYear, candidates)
            extractForgivingDates(line, hasKeywordNearby, referenceYear, candidates)

            // A date whose groups came back as lines of their own ("11." / "11." / "25", wide
            // gaps in dot-matrix print): this line and the one or two above it joined, read only by
            // the forgiving step and only beside a keyword.
            if (previous != null && FRAGMENT.matches(line)) {
                val keywordBefore = { index: Int -> lines.getOrNull(index)?.let(::hasKeyword) == true }
                if (FRAGMENT_END.containsMatchIn(previous)) {
                    val joined = "$previous $line"
                    if (hasKeyword(joined) || keywordBefore(lineIndex - 2)) {
                        extractForgivingDates(joined, true, referenceYear, candidates, forgivenOnly = true)
                    }
                }
                if (beforePrevious != null && FRAGMENT.matches(previous) && FRAGMENT_END.containsMatchIn(beforePrevious)) {
                    val joined = "$beforePrevious $previous $line"
                    if (hasKeyword(joined) || keywordBefore(lineIndex - 3)) {
                        extractForgivingDates(joined, true, referenceYear, candidates, forgivenOnly = true)
                    }
                }
            }
        }

        val best = LinkedHashMap<LocalDate, DateOcrResult>()
        for (candidate in candidates) {
            val kept = best[candidate.date]
            if (kept == null || candidate.confidence > kept.confidence) best[candidate.date] = candidate
        }
        return best.values.toList()
    }

    private fun extractDatesFromText(
        text: String,
        hasKeywordNearby: Boolean,
        referenceYear: Int,
        out: MutableList<DateOcrResult>
    ) {
        // Pattern 1: DD/MM/YYYY or DD.MM.YYYY or DD-MM-YYYY
        // e.g. 24.11.2026 or 24/11/26
        val dmyRegex = Regex("""\b(\d{1,2})[\.\/\-](\d{1,2})[\.\/\-](\d{2,4})\b""")
        for (match in dmyRegex.findAll(text)) {
            val d = match.groupValues[1].toIntOrNull() ?: continue
            val m = match.groupValues[2].toIntOrNull() ?: continue
            val yRaw = match.groupValues[3].toIntOrNull() ?: continue
            val y = normalizeYear(yRaw, referenceYear) ?: continue

            if (isValidDate(y, m, d, referenceYear)) {
                val conf = if (hasKeywordNearby) 0.95f else 0.70f
                out.add(DateOcrResult(LocalDate(y, m, d), match.value, conf, "DD.MM.YY(YY)", hasKeywordNearby))
            }
        }

        // Pattern 2: YYYY-MM-DD or YYYY.MM.DD or YYYY/MM/DD (ISO standard)
        val ymdRegex = Regex("""\b(20\d{2})[\.\/\-](\d{1,2})[\.\/\-](\d{1,2})\b""")
        for (match in ymdRegex.findAll(text)) {
            val y = match.groupValues[1].toIntOrNull() ?: continue
            val m = match.groupValues[2].toIntOrNull() ?: continue
            val d = match.groupValues[3].toIntOrNull() ?: continue

            if (isValidDate(y, m, d, referenceYear)) {
                val conf = if (hasKeywordNearby) 0.98f else 0.75f
                out.add(DateOcrResult(LocalDate(y, m, d), match.value, conf, "YYYY-MM-DD", hasKeywordNearby))
            }
        }

        // Pattern 3: DD MMM YYYY or DD MMM YY (e.g. 15 NOV 2026 or 28 OCT 25)
        // Letters of any script, so "déc", "mär", "okt." and "октября" are read as well as
        // "NOV" (a month is known by its first three letters, see findMonth).
        val textualMonthRegex = Regex("""\b(\d{1,2})\.?\s+(\p{L}{3,10})\.?\s+(\d{2,4})\b""")
        for (match in textualMonthRegex.findAll(text)) {
            val d = match.groupValues[1].toIntOrNull() ?: continue
            val monthStr = match.groupValues[2].lowercase()
            val m = findMonth(monthStr) ?: continue
            val yRaw = match.groupValues[3].toIntOrNull() ?: continue
            val y = normalizeYear(yRaw, referenceYear) ?: continue

            if (isValidDate(y, m, d, referenceYear)) {
                val conf = if (hasKeywordNearby) 0.99f else 0.85f
                out.add(DateOcrResult(LocalDate(y, m, d), match.value, conf, "DD MMM YYYY", hasKeywordNearby))
            }
        }

        // Pattern 4: MMM DD YYYY (e.g. NOV 15 2026)
        val monthFirstRegex = Regex("""(?<![\p{L}\p{N}])(\p{L}{3,10})\.?\s+(\d{1,2}),?\s+(\d{2,4})\b""")
        for (match in monthFirstRegex.findAll(text)) {
            val monthStr = match.groupValues[1].lowercase()
            val m = findMonth(monthStr) ?: continue
            val d = match.groupValues[2].toIntOrNull() ?: continue
            val yRaw = match.groupValues[3].toIntOrNull() ?: continue
            val y = normalizeYear(yRaw, referenceYear) ?: continue

            if (isValidDate(y, m, d, referenceYear)) {
                val conf = if (hasKeywordNearby) 0.99f else 0.85f
                out.add(DateOcrResult(LocalDate(y, m, d), match.value, conf, "MMM DD YYYY", hasKeywordNearby))
            }
        }

        // Pattern 5: DDMMYYYY with no separator at all (e.g. 01122026)
        val compactDmyRegex = Regex("""\b(\d{2})(\d{2})(20\d{2})\b""")
        for (match in compactDmyRegex.findAll(text)) {
            val d = match.groupValues[1].toIntOrNull() ?: continue
            val m = match.groupValues[2].toIntOrNull() ?: continue
            val y = match.groupValues[3].toIntOrNull() ?: continue

            if (isValidDate(y, m, d, referenceYear)) {
                val conf = if (hasKeywordNearby) 0.90f else 0.60f
                out.add(DateOcrResult(LocalDate(y, m, d), match.value, conf, "DDMMYYYY", hasKeywordNearby))
            }
        }

        // Pattern 6: MM/YY or MM/YYYY (Common on canned items & long shelf-life). Never the end or
        // the start of a longer date: "02.26" in "31.02.26" is no February.
        val monthYearOnlyRegex = Regex("""(?<![0-9][./\-])\b(0[1-9]|1[0-2])[./\-](20\d{2}|\d{2})\b(?![./\-][0-9])""")
        for (match in monthYearOnlyRegex.findAll(text)) {
            val m = match.groupValues[1].toIntOrNull() ?: continue
            val yRaw = match.groupValues[2].toIntOrNull() ?: continue
            val y = normalizeYear(yRaw, referenceYear) ?: continue

            if (m in 1..12 && DateUtils.isPlausibleExpiryYear(y, referenceYear)) {
                val lastDay = daysInMonth(y, m)
                // Slightly lower confidence because of no day specified
                val conf = if (hasKeywordNearby) 0.85f else 0.55f
                out.add(DateOcrResult(LocalDate(y, m, lastDay), match.value, conf, "MM/YY", hasKeywordNearby))
            }
        }
    }

    // ---- The forgiving step: dot-matrix and inkjet dates as text recognition reads them -----

    /** Characters text recognition reads for digits in dot-matrix and inkjet print, and the digit
     *  each stands for. Only ever mapped inside a date-shaped token, at most [MAX_MISREADS] of them. */
    private val MISREADS = mapOf(
        'O' to '0', 'o' to '0', 'D' to '0', 'Q' to '0',
        'I' to '1', 'l' to '1', '|' to '1',
        'S' to '5', 'B' to '8', 'Z' to '2', 'G' to '6'
    )
    private const val MAX_MISREADS = 2
    private const val STRONG_SEPARATORS = "./-"
    private const val D = "[0-9OoDQIl|SBZG]"

    /** A separator: one punctuation mark with spaces around it, or spaces alone. */
    private const val S = "(?: *[./,:-] *| +)"

    /** A line that is only one group of a date and maybe its separator ("11.", "25"). */
    private val FRAGMENT = Regex("^ *$D{1,4} *[./,-]? *$")
    /** A line ending in such a group ("BEST FØR: 11."). */
    private val FRAGMENT_END = Regex("(?:^|[^0-9OoDQIl|SBZG])$D{1,4} *[./,-]? *$")

    private val THREE_GROUPS = Regex("^($D{1,2})($S)($D{1,2})($S)($D{4}|$D{2})")
    private val DAY_THEN_MONTH_YEAR = Regex("^($D{2})($S)($D{4})")
    private val DAY_MONTH_THEN_YEAR = Regex("^($D{4})($S)($D{2})")
    private val SIX_DIGITS = Regex("^($D{6})")

    private fun Char.isAsciiDigit() = this in '0'..'9'
    private fun Char.isDigitLike() = isAsciiDigit() || this in MISREADS

    /** A token may start at [index]: not inside a longer number, and a token starting with a
     *  misread letter not inside a word. */
    private fun mayStartAt(text: String, index: Int): Boolean {
        val before = text.getOrNull(index - 1) ?: return true
        if (before.isDigitLike()) return false
        return text[index].isAsciiDigit() || !before.isLetter()
    }

    /** A token may end before [end], the mirror of [mayStartAt]. */
    private fun mayEndAt(text: String, end: Int): Boolean {
        val after = text.getOrNull(end) ?: return true
        if (after.isDigitLike()) return false
        return text[end - 1].isAsciiDigit() || !after.isLetter()
    }

    /** [groups] as digits, or null when one has no real digit or there are too many misreads. */
    private fun digitsOf(groups: List<String>): List<String>? {
        if (groups.any { group -> group.none { it.isAsciiDigit() } }) return null
        if (groups.sumOf { group -> group.count { !it.isAsciiDigit() } } > MAX_MISREADS) return null
        return groups.map { group -> group.map { MISREADS[it] ?: it }.joinToString("") }
    }

    /**
     * Dates as dot-matrix and inkjet print come out of text recognition: a space for a separator
     * ("24.04 18", "24. 04 18"; spaces alone, "24 04 18", only beside a keyword), a comma or a
     * colon for a dot (never two colons, nor a colon with a space alone: those are times), a
     * separator missing ("24.0418", "2404.18", "240418", only beside a keyword), and the usual
     * misread characters inside the token ([MISREADS]). Every group needs a real digit, and the
     * token can't be part of a longer number. What the strict patterns read the same way scores as
     * they do; anything forgiven scores [FORGIVING_KEYWORD_CONFIDENCE] or [FORGIVING_CONFIDENCE].
     */
    private fun extractForgivingDates(
        text: String,
        hasKeywordNearby: Boolean,
        referenceYear: Int,
        out: MutableList<DateOcrResult>,
        /** Lines joined by [parseCandidates]: never scored as a clean read. */
        forgivenOnly: Boolean = false
    ) {
        val forgivenConfidence = if (hasKeywordNearby) FORGIVING_KEYWORD_CONFIDENCE else FORGIVING_CONFIDENCE
        fun add(day: String, month: String, year: String, raw: String, confidence: Float) {
            val y = normalizeYear(year.toInt(), referenceYear) ?: return
            val m = month.toInt()
            val d = day.toInt()
            if (isValidDate(y, m, d, referenceYear)) {
                out.add(DateOcrResult(LocalDate(y, m, d), raw, confidence, "DD.MM.YY~", hasKeywordNearby))
            }
        }
        for (start in text.indices) {
            if (!text[start].isDigitLike() || !mayStartAt(text, start)) continue
            val rest = text.substring(start)

            THREE_GROUPS.find(rest)?.takeIf { mayEndAt(text, start + it.value.length) }?.let { match ->
                val (day, sep1, month, sep2, year) = match.destructured
                val digits = digitsOf(listOf(day, month, year)) ?: return@let
                val p1 = sep1.trim().firstOrNull()
                val p2 = sep2.trim().firstOrNull()
                val allowed = when {
                    p1 == null && p2 == null -> hasKeywordNearby
                    p1 == ':' && p2 == ':' -> false
                    p1 == null || p2 == null -> (p1 ?: p2!!) in STRONG_SEPARATORS
                    else -> true
                }
                if (!allowed) return@let
                val clean = !forgivenOnly && digits == listOf(day, month, year) && sep1.length == 1 && sep2.length == 1 &&
                    p1 != null && p1 in STRONG_SEPARATORS && p2 != null && p2 in STRONG_SEPARATORS
                val confidence = when {
                    !clean -> forgivenConfidence
                    hasKeywordNearby -> 0.95f
                    else -> 0.70f
                }
                add(digits[0], digits[1], digits[2], match.value, confidence)
            }

            if (!hasKeywordNearby) continue
            for ((regex, split) in listOf(DAY_THEN_MONTH_YEAR to 2, DAY_MONTH_THEN_YEAR to 4)) {
                val match = regex.find(rest)?.takeIf { mayEndAt(text, start + it.value.length) } ?: continue
                val (first, separator, second) = match.destructured
                if (':' in separator) continue
                val joined = digitsOf(listOf(first, second))?.joinToString("") ?: continue
                add(joined.substring(0, 2), joined.substring(2, 4), joined.substring(4, 6), match.value, forgivenConfidence)
            }
            SIX_DIGITS.find(rest)?.takeIf { mayEndAt(text, start + it.value.length) }?.let { match ->
                val digits = digitsOf(listOf(match.value))?.single() ?: return@let
                add(digits.substring(0, 2), digits.substring(2, 4), digits.substring(4, 6), match.value, forgivenConfidence)
            }
        }
    }

    private fun findMonth(str: String): Int? {
        val prefix = str.take(3)
        return MONTH_NAMES[prefix] ?: MONTH_NAMES[str]
    }

    private fun normalizeYear(rawYear: Int, referenceYear: Int): Int? {
        return when {
            rawYear in 2000..2099 -> rawYear
            rawYear in 0..99 -> {
                // If rawYear is 26, it's 2026. If rawYear is 99, it's 1999.
                if (rawYear <= 50) 2000 + rawYear else 1900 + rawYear
            }
            else -> null
        }
    }

    private fun isValidDate(year: Int, month: Int, day: Int, referenceYear: Int): Boolean {
        // Expiration dates should be somewhat plausible (within ±MAX_PLAUSIBLE_EXPIRY_YEARS of now)
        if (!DateUtils.isPlausibleExpiryYear(year, referenceYear)) return false
        if (month !in 1..12) return false
        if (day !in 1..daysInMonth(year, month)) return false
        return true
    }

    private fun daysInMonth(year: Int, month: Int): Int {
        return when (month) {
            1, 3, 5, 7, 8, 10, 12 -> 31
            4, 6, 9, 11 -> 30
            2 -> if (isLeapYear(year)) 29 else 28
            else -> 30
        }
    }

    private fun isLeapYear(year: Int): Boolean {
        return (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)
    }
}
