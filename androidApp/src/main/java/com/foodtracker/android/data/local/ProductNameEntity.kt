package com.foodtracker.android.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

/** [normalizedName] (trimmed, lowercased) is the primary key so recording the same product
 *  name again updates its recency instead of creating a duplicate suggestion; [displayName]
 *  keeps the casing the user actually typed or the barcode lookup returned. */
@Entity(tableName = "known_product_names")
data class ProductNameEntity(
    @PrimaryKey val normalizedName: String,
    val displayName: String,
    val lastUsedAtEpochMillis: Long,
    /** The shopping-list manual position last recorded for this product name, or null if it
     *  has never been dragged to a specific spot. */
    val sortOrder: Double? = null,
    /** The shopping-list section this product was last moved to, or null for the default. */
    val shoppingSectionId: String? = null,
    /** The amount last saved for a product of this name from the add or edit form: null when
     *  never chosen, "" when the person chose none, else "400 ml". Added in version 17. */
    val lastAmount: String? = null
)
