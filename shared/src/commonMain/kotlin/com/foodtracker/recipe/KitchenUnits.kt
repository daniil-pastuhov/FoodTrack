package com.foodtracker.recipe

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.round

/*
 * Other measures for a recipe's amount (owner, 2026-12-06: "when user click on amount of an
 * ingredient it should be proposed alternative measurement"; design docs/design/src/pages/units.html).
 * A pure rule, local to the phone: nothing here costs sparks or reaches a server, and the stored
 * recipe is never rewritten. iOS twin: iosApp/FoodTracker/Recipe/KitchenUnits.swift; one table for
 * both, shared/src/androidHostTest/fixtures/kitchen_units.json (KitchenUnitsFixtureTest, and
 * iosApp/RecipeConfigCheck/check.sh), whose densities generate KitchenDensities.kt and its Swift
 * twin (scripts/gen_kitchen_units.py).
 *
 * It never guesses: an amount is read only when it is a number (whole, decimal with "," or ".",
 * a fraction, a unicode fraction, a mixed number or a range "2-3") followed by exactly one unit
 * word it knows, and nothing else. "1 can (400 g)", "a pinch", "2 cloves", "1 heaped tbsp", "1
 * Tasse" or "1 стакан" (cups of unknown size) are not read, so they are not tappable.
 */

enum class KitchenDimension { MASS, VOLUME }

/** A unit an amount is read in or shown in. [CUP], [TBSP] and [FL_OZ] change size by region
 *  ([KitchenUnitContext]); [KRM] (Swedish kryddmått, 1 ml) and [CL] are read, never offered. */
enum class KitchenUnit(val dimension: KitchenDimension) {
    G(KitchenDimension.MASS), KG(KitchenDimension.MASS), OZ(KitchenDimension.MASS), LB(KitchenDimension.MASS),
    ML(KitchenDimension.VOLUME), CL(KitchenDimension.VOLUME), DL(KitchenDimension.VOLUME), L(KitchenDimension.VOLUME),
    KRM(KitchenDimension.VOLUME), TSP(KitchenDimension.VOLUME), TBSP(KitchenDimension.VOLUME),
    CUP(KitchenDimension.VOLUME), FL_OZ(KitchenDimension.VOLUME)
}

/** Which size a regional unit is taken as, said beside it so a converted amount never misleads. */
enum class KitchenUnitVariant { US_CUP, METRIC_CUP, AU_TBSP, US_FL_OZ, UK_FL_OZ }

/** Where a unit we can't work out goes: "Convert to grams online". */
enum class OnlineUnitTarget { GRAMS, OUNCES, MILLILITRES, DECILITRES, CUPS }

/** An amount as read: [low] (and [high] for a range), in [unit]. */
data class ParsedKitchenAmount(val low: Double, val high: Double?, val unit: KitchenUnit)

/**
 * Who is reading: [region], the device's region (ISO 3166, "US", "GB", "AU"... or null), decides
 * which cup, tablespoon and fluid ounce an amount means and which units come first; [language], the
 * app's language (en, ru, nb, es, de, fr, sv, da; anything else reads as en), how units are written.
 */
class KitchenUnitContext(region: String?, language: String) {
    val region: String = region?.trim()?.uppercase().orEmpty()
    val language: String = language.trim().lowercase().substringBefore('-').substringBefore('_')
        .let { if (it == "no" || it == "nn") "nb" else it }
        .takeIf { it in KITCHEN_UNIT_LANGUAGES } ?: "en"

    /** The US customary system: cups, spoons and ounces first. */
    val usSystem: Boolean get() = region in US_REGIONS
    /** Cups, ounces and pounds are offered: the US system, English, or when the amount used them. */
    val imperialFriendly: Boolean get() = usSystem || language == "en"
    /** Decilitres are offered (Norway, Sweden, Denmark, Finland, Iceland, or their languages). */
    val scandinavian: Boolean get() = language in setOf("nb", "sv", "da") || region in setOf("NO", "SE", "DK", "FI", "IS")

    val cupVariant: KitchenUnitVariant get() = if (region in METRIC_CUP_REGIONS) KitchenUnitVariant.METRIC_CUP else KitchenUnitVariant.US_CUP
    val cupMl: Double get() = if (cupVariant == KitchenUnitVariant.METRIC_CUP) 250.0 else US_CUP_ML
    val tbspMl: Double get() = if (region == "AU") 20.0 else 15.0
    val flOzVariant: KitchenUnitVariant get() = if (region in IMPERIAL_FL_OZ_REGIONS) KitchenUnitVariant.UK_FL_OZ else KitchenUnitVariant.US_FL_OZ
    val flOzMl: Double get() = if (flOzVariant == KitchenUnitVariant.UK_FL_OZ) 28.4130625 else 29.5735295625

    /** Grams or millilitres in one [unit]. */
    fun base(unit: KitchenUnit): Double = when (unit) {
        KitchenUnit.G -> 1.0
        KitchenUnit.KG -> 1000.0
        KitchenUnit.OZ -> 28.349523125
        KitchenUnit.LB -> 453.59237
        KitchenUnit.ML -> 1.0
        KitchenUnit.CL -> 10.0
        KitchenUnit.DL -> 100.0
        KitchenUnit.L -> 1000.0
        KitchenUnit.KRM -> 1.0
        KitchenUnit.TSP -> 5.0
        KitchenUnit.TBSP -> tbspMl
        KitchenUnit.CUP -> cupMl
        KitchenUnit.FL_OZ -> flOzMl
    }

    /** The size [unit] is taken as, when it depends on the region (or is the Australian spoon). */
    fun variant(unit: KitchenUnit): KitchenUnitVariant? = when (unit) {
        KitchenUnit.CUP -> cupVariant
        KitchenUnit.FL_OZ -> flOzVariant
        KitchenUnit.TBSP -> if (region == "AU") KitchenUnitVariant.AU_TBSP else null
        else -> null
    }

    companion object {
        const val US_CUP_ML = 236.5882365
        val US_REGIONS = setOf("US", "LR", "MM", "PR")
        val METRIC_CUP_REGIONS = setOf("AU", "NZ", "CA", "ZA")
        val IMPERIAL_FL_OZ_REGIONS = setOf("GB", "IE")
    }
}

/** The app languages units are written in. */
val KITCHEN_UNIT_LANGUAGES = setOf("en", "ru", "nb", "es", "de", "fr", "sv", "da")

/** One other measure: [text] ready to show ("125 g", "1½ cups"), [approximate] when it is a
 *  typical value or the rounding moved it more than 2 % ("about"), [byWeight] when it went through
 *  a density, [variant] the cup, spoon or fluid ounce it means. */
data class KitchenUnitRow(
    val unit: KitchenUnit,
    val text: String,
    val approximate: Boolean,
    val byWeight: Boolean,
    val variant: KitchenUnitVariant? = null
)

/** What a tap on an amount offers: [rows] in order, then [online] when the other dimension has no
 *  value for this ingredient; [density] the table entry used (null without one); [readAs] the size
 *  the amount's own cup, spoon or fluid ounce was read as. */
data class KitchenConversion(
    val amount: ParsedKitchenAmount,
    val rows: List<KitchenUnitRow>,
    val online: OnlineUnitTarget?,
    val density: KitchenDensity?,
    val readAs: KitchenUnitVariant?
)

/** A row of the density table (KitchenDensities.kt, generated): [liquid] foods are poured, so
 *  fluid ounces are offered for them. */
data class KitchenDensity(val id: String, val gramsPerMl: Double, val liquid: Boolean, val names: List<String>)

// ---------------------------------------------------------------------------------------------
// Reading

private val UNICODE_FRACTIONS = mapOf(
    '½' to "1/2", '⅓' to "1/3", '⅔' to "2/3", '¼' to "1/4", '¾' to "3/4", '⅕' to "1/5", '⅖' to "2/5",
    '⅗' to "3/5", '⅘' to "4/5", '⅙' to "1/6", '⅚' to "5/6", '⅛' to "1/8", '⅜' to "3/8", '⅝' to "5/8", '⅞' to "7/8"
)

/** Unit words in the app and recipe languages, as [unitKey] writes them. */
private val UNIT_WORDS: Map<String, KitchenUnit> = buildMap {
    fun put(unit: KitchenUnit, vararg words: String) = words.forEach { put(unitKey(it), unit) }
    put(KitchenUnit.G, "g", "gr", "gram", "grams", "gramm", "gramme", "grammes", "gramo", "gramos", "grammo", "grammi",
        "gramy", "gramów", "г", "гр", "грамм", "грамма", "граммов", "грам", "грами", "грамів")
    put(KitchenUnit.KG, "kg", "kilo", "kilos", "kilogram", "kilograms", "kilogramm", "kilogramme", "kilogrammes",
        "kilogramo", "kilogramos", "кг", "килограмм", "килограмма", "килограммов", "кілограм", "кілограми", "кілограмів")
    put(KitchenUnit.ML, "ml", "millilitre", "millilitres", "milliliter", "milliliters", "mililitro", "mililitros",
        "millilitro", "millilitri", "mililitr", "mililitry", "mililitrów", "мл", "миллилитр", "миллилитра",
        "миллилитров", "мілілітр", "мілілітри", "мілілітрів")
    put(KitchenUnit.CL, "cl", "centilitre", "centilitres", "centiliter", "centiliters", "centilitro", "centilitros", "centilitri")
    put(KitchenUnit.DL, "dl", "decilitre", "decilitres", "deciliter", "deciliters", "desiliter", "decilitro",
        "decilitros", "decilitri", "decylitr", "дл", "децилитр", "децилитра", "децилитров")
    put(KitchenUnit.L, "l", "litre", "litres", "liter", "liters", "litro", "litros", "litri", "litr", "litry",
        "litrów", "л", "литр", "литра", "литров", "літр", "літри", "літрів")
    put(KitchenUnit.KRM, "krm", "kryddmått")
    put(KitchenUnit.TSP, "tsp", "tsps", "teaspoon", "teaspoons", "ts", "tsk", "tl", "teskje", "teskjeer", "tesked",
        "teskedar", "teske", "teskeer", "teelöffel", "cdta", "cdita", "cucharadita", "cucharaditas", "c. à c.",
        "cuillère à café", "cuillères à café", "cuillere a cafe", "cucchiaino", "cucchiaini", "łyżeczka",
        "łyżeczki", "łyżeczek", "ч. л.", "чайная ложка", "чайные ложки", "чайных ложек", "чайной ложки",
        "чайна ложка", "чайні ложки", "чайних ложок")
    put(KitchenUnit.TBSP, "tbsp", "tbsps", "tbs", "tbl", "tablespoon", "tablespoons", "ss", "msk", "spsk", "el",
        "esslöffel", "spiseskje", "spiseskjeer", "matsked", "matskedar", "spiseske", "spiseskeer", "cda",
        "cucharada", "cucharadas", "c. à s.", "cuillère à soupe", "cuillères à soupe", "cuillere a soupe",
        "cucchiaio", "cucchiai", "łyżka", "łyżki", "łyżek", "ст. л.", "столовая ложка", "столовые ложки",
        "столовых ложек", "столовой ложки", "столова ложка", "столові ложки", "столових ложок")
    put(KitchenUnit.CUP, "cup", "cups", "us cup", "us cups", "taza", "tazas")
    put(KitchenUnit.FL_OZ, "fl oz", "fl. oz.", "fluid ounce", "fluid ounces", "fl ounce")
    put(KitchenUnit.OZ, "oz", "ounce", "ounces", "onza", "onzas", "once", "onces", "oncia", "унция", "унции", "унций")
    put(KitchenUnit.LB, "lb", "lbs", "pound", "pounds", "libra", "libras")
}

/** A unit word as it is looked up: lower case, every "." a space, runs of spaces one. */
private fun unitKey(word: String): String =
    word.lowercase().replace('.', ' ').split(' ').filter { it.isNotEmpty() }.joinToString(" ")

// ASCII digits only ([0-9], not \d), so both platforms read the same characters.
private const val NUMBER = "([0-9]+ [0-9]+/[0-9]+|[0-9]+/[0-9]+|[0-9]+(?:[.,][0-9]+)?)"
private val AMOUNT_PATTERN = Regex("^$NUMBER(?: ?[-–—] ?$NUMBER)? ?([^0-9].*)$")

/** [text] with unicode fractions as "n/d" (a whole number before one gets a space), the fraction
 *  slash as "/", every kind of space one plain space, lower case, trimmed. */
private fun normalizeAmount(text: String): String {
    val out = StringBuilder()
    for (c in text) {
        val fraction = UNICODE_FRACTIONS[c]
        when {
            fraction != null -> {
                if (out.isNotEmpty() && out.last() in '0'..'9') out.append(' ')
                out.append(fraction)
            }
            c == '⁄' -> out.append('/')
            c.isWhitespace() || c == ' ' || c == ' ' || c == ' ' -> out.append(' ')
            else -> out.append(c)
        }
    }
    return out.toString().lowercase().split(' ').filter { it.isNotEmpty() }.joinToString(" ")
}

/** A number as [AMOUNT_PATTERN] captured it, or null when it can't be told what it means ("1,000":
 *  a thousand or one; "1/0"). */
private fun readNumber(text: String): Double? {
    val parts = text.split(' ')
    if (parts.size == 2) {
        val whole = parts[0].toIntOrNull() ?: return null
        val fraction = readNumber(parts[1]) ?: return null
        return if (fraction < 1.0) whole + fraction else null
    }
    if ('/' in text) {
        val pieces = text.split('/')
        val n = pieces[0].toIntOrNull() ?: return null
        val d = pieces[1].toIntOrNull() ?: return null
        return if (d == 0 || n == 0) null else n.toDouble() / d
    }
    val separator = text.indexOfFirst { it == ',' || it == '.' }
    if (separator >= 0) {
        val integer = text.substring(0, separator)
        val decimals = text.substring(separator + 1)
        // "1,000" or "1.250": a thousands separator in some languages, a decimal one in others.
        if (decimals.length == 3 && integer != "0") return null
        return "$integer.$decimals".toDoubleOrNull()
    }
    return text.toIntOrNull()?.toDouble()
}

/** [amount] read as a number (or range) and one known unit, or null: never a guess. */
fun parseKitchenAmount(amount: String): ParsedKitchenAmount? {
    val text = normalizeAmount(amount)
    if (text.isEmpty() || text.length > 60) return null
    val match = AMOUNT_PATTERN.matchEntire(text) ?: return null
    val low = readNumber(match.groupValues[1]) ?: return null
    val high = match.groupValues[2].takeIf { it.isNotEmpty() }?.let { readNumber(it) ?: return null }
    val unit = UNIT_WORDS[unitKey(match.groupValues[3])] ?: return null
    if (low <= 0.0 || low > 100_000.0) return null
    if (high != null && (high <= low || high > 100_000.0)) return null
    return ParsedKitchenAmount(low, high, unit)
}

// ---------------------------------------------------------------------------------------------
// Matching an ingredient to the density table

private val IGNORED_KEYS: Set<String> by lazy { KITCHEN_IGNORED_WORDS.map(::foldName).toSet() }

/** [name] as the table is matched: its words ([nameWords]: folded, little words and numbers
 *  dropped) less the words that don't change a density ("melted", "cold"...), each once, sorted.
 *  Exact: "almond flour" is not "flour", "flour, sifted" is not "flour" (sifted flour is lighter). */
fun kitchenNameKey(name: String): String =
    nameWords(name).filter { it !in IGNORED_KEYS }.toSortedSet().joinToString(" ")

private val DENSITY_BY_KEY: Map<String, KitchenDensity> by lazy {
    buildMap { KITCHEN_DENSITIES.forEach { d -> d.names.forEach { n -> kitchenNameKey(n).takeIf { it.isNotEmpty() }?.let { put(it, d) } } } }
}

/** The table's entry for an ingredient named [name] in any of the languages, or null. */
fun kitchenDensityFor(name: String): KitchenDensity? = kitchenNameKey(name).takeIf { it.isNotEmpty() }?.let { DENSITY_BY_KEY[it] }

// ---------------------------------------------------------------------------------------------
// Converting

/**
 * What a tap on [amount] of [name] offers in [context], or null when the amount isn't read (then it
 * isn't tappable). Within a dimension by arithmetic; across (volume to weight and back) only through
 * the density table, else one [KitchenConversion.online] target.
 */
fun convertKitchenAmount(amount: String, name: String, context: KitchenUnitContext): KitchenConversion? {
    val parsed = parseKitchenAmount(amount) ?: return null
    val density = kitchenDensityFor(name)
    val source = parsed.unit
    val lowBase = parsed.low * context.base(source)
    val highBase = parsed.high?.let { it * context.base(source) }
    val volume = source.dimension == KitchenDimension.VOLUME
    val imperial = context.imperialFriendly || source in setOf(KitchenUnit.CUP, KitchenUnit.FL_OZ, KitchenUnit.OZ, KitchenUnit.LB)

    // Fluid ounces only for what is poured: never "8 fl oz" of flour. Unknown foods keep them.
    fun volumeTargets(ml: Double, pourable: Boolean): List<KitchenUnit> {
        val metric = buildList {
            add(if (ml < 1000) KitchenUnit.ML else KitchenUnit.L)
            if ((context.scandinavian || source == KitchenUnit.DL) && ml in 50.0..2000.0) add(KitchenUnit.DL)
        }
        val spoons = buildList {
            if (ml in 7.5..120.0) add(KitchenUnit.TBSP)
            if (ml in 1.2..30.0) add(KitchenUnit.TSP)
        }
        val us = buildList {
            if (imperial && ml >= context.cupMl / 4 - 0.01 && ml <= 2000) add(KitchenUnit.CUP)
            if (pourable && (context.usSystem || source == KitchenUnit.FL_OZ) && ml in 15.0..1000.0) add(KitchenUnit.FL_OZ)
        }
        return if (context.usSystem) us + spoons + metric else metric + spoons + us
    }

    fun massTargets(g: Double): List<KitchenUnit> {
        val metric = listOf(if (g < 1000) KitchenUnit.G else KitchenUnit.KG)
        val us = if (imperial) listOf(if (g < 453.59237) KitchenUnit.OZ else KitchenUnit.LB) else emptyList()
        return if (context.usSystem) us + metric else metric + us
    }

    val rows = mutableListOf<KitchenUnitRow>()
    fun add(unit: KitchenUnit, low: Double, high: Double?, byWeight: Boolean) {
        if (unit == source || rows.any { it.unit == unit }) return
        val (text, moved) = formatKitchenValue(unit, low, high, context) ?: return
        rows += KitchenUnitRow(unit, text, approximate = byWeight || moved, byWeight = byWeight, variant = context.variant(unit))
    }

    var online: OnlineUnitTarget? = null
    if (volume) {
        volumeTargets(lowBase, pourable = density?.liquid ?: true).forEach { add(it, lowBase, highBase, byWeight = false) }
        if (density != null) {
            val grams = lowBase * density.gramsPerMl
            massTargets(grams).forEach { add(it, grams, highBase?.times(density.gramsPerMl), byWeight = true) }
        } else {
            online = if (context.usSystem) OnlineUnitTarget.OUNCES else OnlineUnitTarget.GRAMS
        }
    } else {
        massTargets(lowBase).forEach { add(it, lowBase, highBase, byWeight = false) }
        if (density != null) {
            val ml = lowBase / density.gramsPerMl
            volumeTargets(ml, pourable = density.liquid).forEach { add(it, ml, highBase?.div(density.gramsPerMl), byWeight = true) }
        } else {
            online = when {
                context.imperialFriendly -> OnlineUnitTarget.CUPS
                context.scandinavian -> OnlineUnitTarget.DECILITRES
                else -> OnlineUnitTarget.MILLILITRES
            }
        }
    }
    return KitchenConversion(parsed, rows, online, density, context.variant(source))
}

// ---------------------------------------------------------------------------------------------
// Rounding and writing

private const val EPSILON = 1e-9

/** Grams or millilitres rounded for the kitchen: halves under 5, whole under 20, fives under 250,
 *  tens to 1000. */
private fun roundSmallMetric(v: Double): Double = when {
    v < 5 -> round(v * 2) / 2
    v < 20 -> round(v)
    v < 250 -> round(v / 5) * 5
    else -> round(v / 10) * 10
}

/** [v] (a value in [unit]) rounded as the kitchen measures it; 0 means too small to say. */
private fun roundIn(unit: KitchenUnit, v: Double): Double = when (unit) {
    KitchenUnit.G, KitchenUnit.ML -> roundSmallMetric(v)
    KitchenUnit.KG, KitchenUnit.L -> round(v * 20) / 20
    KitchenUnit.DL -> round(v * 2) / 2
    KitchenUnit.TSP -> round(v * 4) / 4
    KitchenUnit.TBSP -> round(v * 2) / 2
    KitchenUnit.CUP -> {
        val quarters = round(v * 4) / 4
        val thirds = round(v * 3) / 3
        if (abs(thirds - v) < abs(quarters - v) - EPSILON) thirds else quarters
    }
    KitchenUnit.FL_OZ, KitchenUnit.OZ -> if (v < 4) round(v * 2) / 2 else round(v)
    KitchenUnit.LB -> round(v * 4) / 4
    KitchenUnit.CL, KitchenUnit.KRM -> round(v)
}

private val FRACTION_UNITS = setOf(KitchenUnit.TSP, KitchenUnit.TBSP, KitchenUnit.CUP, KitchenUnit.FL_OZ, KitchenUnit.OZ, KitchenUnit.LB)

/** [low] (and [high]) grams or millilitres written in [unit]: the text and whether rounding moved
 *  it more than 2 %; null when it rounds to nothing. */
fun formatKitchenValue(unit: KitchenUnit, low: Double, high: Double?, context: KitchenUnitContext): Pair<String, Boolean>? {
    val base = context.base(unit)
    val exactLow = low / base
    val roundedLow = roundIn(unit, exactLow)
    if (roundedLow <= 0.0) return null
    var moved = abs(roundedLow - exactLow) / exactLow > 0.02
    val lowText = writeNumber(unit, roundedLow, context.language)
    var shown = roundedLow
    val numberText = if (high != null) {
        val exactHigh = high / base
        val roundedHigh = roundIn(unit, exactHigh)
        moved = moved || abs(roundedHigh - exactHigh) / exactHigh > 0.02
        val highText = writeNumber(unit, roundedHigh, context.language)
        if (highText == lowText) lowText else { shown = roundedHigh; lowText + "–" + highText }
    } else lowText
    return numberText + " " + kitchenUnitLabel(unit, shown, context.language) to moved
}

private val FRACTION_GLYPHS = listOf(0.25 to "¼", 1.0 / 3 to "⅓", 0.5 to "½", 2.0 / 3 to "⅔", 0.75 to "¾")

private fun writeNumber(unit: KitchenUnit, value: Double, language: String): String {
    if (unit in FRACTION_UNITS) {
        val whole = floor(value + EPSILON)
        val rest = value - whole
        if (rest < 0.01) return whole.toLong().toString()
        val glyph = FRACTION_GLYPHS.firstOrNull { abs(it.first - rest) < 0.01 }?.second
        if (glyph != null) return (if (whole > 0) whole.toLong().toString() else "") + glyph
    }
    return writeDecimal(value, language)
}

/** Up to two decimals, trailing zeros dropped, with the language's decimal comma (a point in English). */
fun writeDecimal(value: Double, language: String): String {
    val hundredths = round(value * 100).toLong()
    val whole = hundredths / 100
    val rest = hundredths % 100
    if (rest == 0L) return whole.toString()
    val decimals = rest.toString().padStart(2, '0').trimEnd('0')
    return whole.toString() + (if (language == "en") "." else ",") + decimals
}

/** [unit] written in [language] for the number [value] (its plural, where the word has one). */
fun kitchenUnitLabel(unit: KitchenUnit, value: Double, language: String): String {
    val ru = language == "ru"
    return when (unit) {
        KitchenUnit.G -> if (ru) "г" else "g"
        KitchenUnit.KG -> if (ru) "кг" else "kg"
        KitchenUnit.ML -> if (ru) "мл" else "ml"
        KitchenUnit.CL -> if (ru) "сл" else "cl"
        KitchenUnit.DL -> if (ru) "дл" else "dl"
        KitchenUnit.L -> if (ru) "л" else "l"
        KitchenUnit.KRM -> "krm"
        KitchenUnit.TSP -> when (language) { "ru" -> "ч. л."; "nb" -> "ts"; "es" -> "cdta."; "de" -> "TL"; "fr" -> "c. à c."; "sv", "da" -> "tsk"; else -> "tsp" }
        KitchenUnit.TBSP -> when (language) { "ru" -> "ст. л."; "nb" -> "ss"; "es" -> "cda."; "de" -> "EL"; "fr" -> "c. à s."; "sv" -> "msk"; "da" -> "spsk"; else -> "tbsp" }
        KitchenUnit.FL_OZ -> "fl oz"
        KitchenUnit.OZ -> if (ru) "унц." else "oz"
        KitchenUnit.CUP -> when (language) {
            "ru" -> russianPlural(value, "чашка", "чашки", "чашек")
            "nb" -> if (value <= 1) "kopp" else "kopper"
            "es" -> if (value <= 1) "taza" else "tazas"
            "de" -> if (value <= 1) "Cup" else "Cups"
            "fr" -> if (value < 2) "tasse" else "tasses"
            "sv" -> if (value <= 1) "kopp" else "koppar"
            "da" -> if (value <= 1) "kop" else "kopper"
            else -> if (value <= 1) "cup" else "cups"
        }
        KitchenUnit.LB -> if (ru) russianPlural(value, "фунт", "фунта", "фунтов") else "lb"
    }
}

/** The Russian form for [value]: a fraction takes the genitive singular ("½ чашки"). */
private fun russianPlural(value: Double, one: String, few: String, many: String): String {
    if (abs(value - round(value)) > EPSILON) return few
    val n = round(value).toLong()
    val mod10 = n % 10
    val mod100 = n % 100
    return when {
        mod10 == 1L && mod100 != 11L -> one
        mod10 in 2..4 && mod100 !in 12..14 -> few
        else -> many
    }
}
