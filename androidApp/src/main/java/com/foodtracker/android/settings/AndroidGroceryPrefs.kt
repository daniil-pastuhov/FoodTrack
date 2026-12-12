package com.foodtracker.android.settings

import android.content.Context
import com.foodtracker.grocery.GROCERY_DEFAULT_MAX_SHOPS
import com.foodtracker.grocery.GroceryChosenProduct
import com.foodtracker.grocery.GroceryPrefs
import com.foodtracker.grocery.groceryEanOf
import com.foodtracker.grocery.groceryNameKey
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Where to buy it's two small choices, in a file of their own: never in `AppSettings`, so never in
 * the backup file. "At most N shops", and the product chosen for a list name with "Not this
 * product" (its barcode is sent with that name's next pricing request, nothing else).
 */
class AndroidGroceryPrefs(context: Context) : GroceryPrefs {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override var maxShops: Int
        get() = prefs.getInt(KEY_MAX_SHOPS, GROCERY_DEFAULT_MAX_SHOPS).coerceIn(1, 3)
        set(value) {
            prefs.edit().putInt(KEY_MAX_SHOPS, value.coerceIn(1, 3)).apply()
        }

    private fun chosen(): Map<String, GroceryChosenProduct> {
        val raw = prefs.getString(KEY_CHOSEN, null) ?: return emptyMap()
        return runCatching { JSON.decodeFromString(CHOSEN, raw) }.getOrDefault(emptyMap())
    }

    override fun chosenProduct(listName: String): GroceryChosenProduct? =
        chosen()[groceryNameKey(listName)]?.takeIf { groceryEanOf(it.ean) != null }

    override fun choose(listName: String, product: GroceryChosenProduct) {
        // The newest choices are kept, a few hundred at most.
        val updated = (chosen() - groceryNameKey(listName)).entries.toList().takeLast(MAX_CHOSEN - 1)
            .associate { it.key to it.value } + (groceryNameKey(listName) to product)
        prefs.edit().putString(KEY_CHOSEN, JSON.encodeToString(CHOSEN, updated)).apply()
    }

    private companion object {
        const val PREFS_NAME = "grocery_prefs"
        const val KEY_MAX_SHOPS = "max_shops"
        const val KEY_CHOSEN = "chosen_products"
        const val MAX_CHOSEN = 300
        val JSON = Json { ignoreUnknownKeys = true }
        val CHOSEN = MapSerializer(String.serializer(), GroceryChosenProduct.serializer())
    }
}
