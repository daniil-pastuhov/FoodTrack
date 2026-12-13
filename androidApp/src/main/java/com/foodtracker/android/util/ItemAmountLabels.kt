package com.foodtracker.android.util

import android.content.res.Resources
import androidx.annotation.StringRes
import com.foodtracker.android.R
import com.foodtracker.model.AmountUnit
import com.foodtracker.model.ItemAmount
import java.text.DecimalFormatSymbols
import java.util.Locale

/** The unit as the app's language writes it ("ml", "мл"). */
@StringRes
fun AmountUnit.labelRes(): Int = when (this) {
    AmountUnit.GRAM -> R.string.item_amount_unit_g
    AmountUnit.KILOGRAM -> R.string.item_amount_unit_kg
    AmountUnit.MILLILITRE -> R.string.item_amount_unit_ml
    AmountUnit.LITRE -> R.string.item_amount_unit_l
}

/** The decimal separator of [locale]: "1,5" or "1.5". */
fun amountDecimalSeparator(locale: Locale): Char = DecimalFormatSymbols.getInstance(locale).decimalSeparator

/** "400 ml", "1,5 kg": an item's amount as it is shown, in the app's language. */
fun itemAmountLabel(resources: Resources, locale: Locale, amount: ItemAmount): String =
    "${amount.number(amountDecimalSeparator(locale))} ${resources.getString(amount.unit.labelRes())}"
