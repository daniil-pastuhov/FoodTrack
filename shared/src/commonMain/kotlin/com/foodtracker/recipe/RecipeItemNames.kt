package com.foodtracker.recipe

import com.foodtracker.model.ItemAmount
import com.foodtracker.model.PantryItem

/*
 * A pantry item's amount ("400 ml") goes with its name wherever the item is listed for a recipe,
 * so the recipe can size its portions to what is there. iOS: `RecipeWire.itemName` and
 * `RecipeWire.promptItemName` in Recipe/RecipeWire.swift; both run against
 * shared/src/androidHostTest/fixtures/item_amount.json.
 */

/**
 * An item's name as the recipe server gets it: [cleanWireName]'s name, then its amount after a
 * space ("Milk 400 ml", "Beef mince 1.5 kg"). The server's name rules (functions/CONTRACT.md
 * "Name rules") have no brackets, and every server deployed so far takes a name like this, so no
 * capability is needed. When the two together would not pass as they are (past 40 code points or
 * 8 words), the name goes alone: the amount is left out, never part of the name. Null when the
 * name cleans to nothing.
 */
fun wireItemName(name: String, amount: ItemAmount?): String? {
    val base = cleanWireName(name) ?: return null
    if (amount == null) return base
    val joined = "$base ${amount.canonical}"
    return if (cleanWireName(joined) == joined) joined else base
}

/** [wireItemName] for a pantry item. */
fun wireItemName(item: PantryItem): String? = wireItemName(item.name, item.itemAmount)

/** An item's name in a prompt a model reads (the shared prompt, the phone's model): "Milk (400 ml)",
 *  or the name as it is without an amount. */
fun promptItemName(name: String, amount: ItemAmount?): String =
    if (amount == null) name else "$name (${amount.canonical})"
