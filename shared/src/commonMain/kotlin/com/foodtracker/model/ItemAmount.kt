package com.foodtracker.model

/**
 * An item's optional amount with a unit ("400 ml", "500 g", "1.5 kg"), beside its quantity (how
 * many of it). Nothing needs it: an item without one is the default, and the person can always
 * leave it empty.
 *
 * Stored, backed up and remembered as one canonical text, [canonical]: the number with a full
 * stop and no trailing zeros, a space, the unit's code ("400 ml", "1.5 kg", "0.25 l"). Anything
 * else read back (a newer unit, a hand-edited backup) reads as no amount ([parse]).
 *
 * One rule on both platforms: iOS `ItemAmount` in `Models/ItemAmount.swift`, both run against
 * shared/src/androidHostTest/fixtures/item_amount.json.
 */
data class ItemAmount(
    /** Hundredths of [unit]: 40000 is 400, 150 is 1.5. Whole hundredths keep the text exact. */
    val hundredths: Long,
    val unit: AmountUnit
) {
    /** "400 ml", "1.5 kg": what is stored and what goes into a request. */
    val canonical: String get() = "${formatAmountNumber(hundredths, '.')} ${unit.code}"

    /** The number as the person reads it, with the app language's decimal separator. */
    fun number(decimalSeparator: Char): String = formatAmountNumber(hundredths, decimalSeparator)

    companion object {
        /** The canonical text back, or null for null, empty or anything not canonical-shaped. */
        fun parse(text: String?): ItemAmount? {
            val match = CANONICAL.matchEntire(text ?: return null) ?: return null
            val unit = AmountUnit.ofCode(match.groupValues[2]) ?: return null
            return of(match.groupValues[1], unit)
        }

        /** The amount for what the form's number field says, or null when it says nothing usable
         *  (empty, zero, not a number). Accepts a full stop or a comma. */
        fun of(number: String, unit: AmountUnit?): ItemAmount? {
            unit ?: return null
            val hundredths = parseAmountNumber(number) ?: return null
            return ItemAmount(hundredths, unit)
        }
    }
}

/** The units an amount can have: weight and volume, metric. A count is the quantity's job. */
enum class AmountUnit(val code: String) {
    GRAM("g"),
    KILOGRAM("kg"),
    MILLILITRE("ml"),
    LITRE("l");

    companion object {
        fun ofCode(code: String?): AmountUnit? = entries.firstOrNull { it.code == code }
    }
}

/** The largest number an amount takes, in its own unit. */
const val MAX_AMOUNT_NUMBER = 99_999

/** Digits before the separator, at most. */
const val MAX_AMOUNT_WHOLE_DIGITS = 5

/** Digits after the separator, at most. */
const val MAX_AMOUNT_DECIMALS = 2

// ASCII digits only, written out: what \d matches differs between platforms.
private val CANONICAL = Regex("""^([0-9]{1,5}(?:\.[0-9]{1,2})?) ([a-z]{1,3})$""")
private val NUMBER = Regex("""^([0-9]{1,5})(?:[.,]([0-9]{0,2}))?$""")
private val TYPING = Regex("""^(?:[0-9]{1,5}(?:[.,][0-9]{0,2})?)?$""")

/** Whether [text] may stand in the number field while it is being typed ("", "1", "1,", "1.5"):
 *  the field refuses a keystroke that would make it anything else. */
fun isAmountNumberInput(text: String): Boolean = TYPING.matches(text)

/** Hundredths for "400", "1,5", "1.25", "2." (ASCII digits only), or null for empty, zero or
 *  anything else. Surrounding spaces are ignored. */
fun parseAmountNumber(text: String): Long? {
    val match = NUMBER.matchEntire(text.trim()) ?: return null
    val whole = match.groupValues[1].toLong()
    val fraction = match.groupValues[2].padEnd(MAX_AMOUNT_DECIMALS, '0').toLong()
    val hundredths = whole * 100 + fraction
    return hundredths.takeIf { it > 0 && it <= MAX_AMOUNT_NUMBER * 100L }
}

/** 40000 → "400", 150 → "1.5", 125 → "1.25", 5 → "0.05", with [decimalSeparator]. */
fun formatAmountNumber(hundredths: Long, decimalSeparator: Char): String {
    val whole = hundredths / 100
    val fraction = hundredths % 100
    return when {
        fraction == 0L -> whole.toString()
        fraction % 10 == 0L -> "$whole$decimalSeparator${fraction / 10}"
        else -> "$whole$decimalSeparator${fraction.toString().padStart(2, '0')}"
    }
}

/**
 * What the add form starts from for a product, from what was remembered: the amount saved with
 * its barcode ([byBarcode]) wins, else the one saved with its name ([byName]). Each is the
 * remembered text: null when nothing was ever chosen there, "" when the person chose none (which
 * still wins over the other), else the canonical amount.
 */
fun rememberedAmount(byBarcode: String?, byName: String?): ItemAmount? =
    if (byBarcode != null) ItemAmount.parse(byBarcode) else ItemAmount.parse(byName)

/** What is remembered for an amount the person saved: "" for none, so the choice of none is
 *  remembered too. */
fun amountMemoryText(amount: ItemAmount?): String = amount?.canonical ?: ""
