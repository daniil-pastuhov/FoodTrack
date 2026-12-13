package com.foodtracker.android.data.local

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Proves MIGRATION_1_2 upgrades a real version-1 database in place — the shape an existing
 * user's device actually has — without dropping the `pantry_items` table, so app updates
 * don't wipe pantry data (see AppModule.kt: this replaced a destructive-fallback migration).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FoodTrackerMigrationTest {

    private lateinit var dbFile: File

    @After
    fun tearDown() {
        dbFile.delete()
    }

    @Test
    fun migrate1To2PreservesExistingPantryItemsAndAddsShoppingList() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        dbFile = context.getDatabasePath("migration-test.db")
        dbFile.delete()

        // Build the version-1 schema by hand (id/name/.../notes, no `essential` column,
        // no shopping_list_entries table) and seed one row, exactly as a real v1 install would have.
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL(
                """
                CREATE TABLE pantry_items (
                    id TEXT NOT NULL PRIMARY KEY,
                    name TEXT NOT NULL,
                    brand TEXT,
                    barcode TEXT,
                    imageUrl TEXT,
                    expiryDateEpochDays INTEGER NOT NULL,
                    addedDateEpochDays INTEGER NOT NULL,
                    storageLocation TEXT NOT NULL,
                    category TEXT,
                    status TEXT NOT NULL,
                    notes TEXT
                )
                """.trimIndent()
            )
            db.insert(
                "pantry_items",
                null,
                ContentValues().apply {
                    put("id", "existing-item")
                    put("name", "Cheddar Cheese")
                    put("brand", null as String?)
                    put("barcode", null as String?)
                    put("imageUrl", null as String?)
                    put("expiryDateEpochDays", 20000)
                    put("addedDateEpochDays", 19990)
                    put("storageLocation", "Fridge")
                    put("category", null as String?)
                    put("status", "ACTIVE")
                    put("notes", null as String?)
                }
            )
            db.version = 1
        }

        val db = Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                FoodTrackerDatabase.MIGRATION_1_2,
                FoodTrackerDatabase.MIGRATION_2_3,
                FoodTrackerDatabase.MIGRATION_3_4,
                FoodTrackerDatabase.MIGRATION_4_5,
                FoodTrackerDatabase.MIGRATION_5_6,
                FoodTrackerDatabase.MIGRATION_6_7,
                FoodTrackerDatabase.MIGRATION_7_8,
                FoodTrackerDatabase.MIGRATION_8_9,
                FoodTrackerDatabase.MIGRATION_9_10,
                FoodTrackerDatabase.MIGRATION_10_11,
                FoodTrackerDatabase.MIGRATION_11_12,
                FoodTrackerDatabase.MIGRATION_12_13,
                FoodTrackerDatabase.MIGRATION_13_14,
                FoodTrackerDatabase.MIGRATION_14_15, FoodTrackerDatabase.MIGRATION_15_16, FoodTrackerDatabase.MIGRATION_16_17
            )
            .build()

        val migratedItem = db.pantryDao().getById("existing-item")
        assertNotNull("existing pantry item must survive the migration", migratedItem)
        assertEquals("Cheddar Cheese", migratedItem!!.name)
        assertTrue("essential must default to true for pre-existing rows", migratedItem.essential)
        assertTrue(
            "notifications must stay on for pre-existing rows",
            migratedItem.notificationsEnabled
        )

        val shoppingList = db.shoppingListDao().getAllFlow().first()
        assertEquals(0, shoppingList.size)

        db.close()
    }

    @Test
    fun migrate2To3DropsStatusAndBackfillsQuantity() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        dbFile = context.getDatabasePath("migration-test-2-3.db")
        dbFile.delete()

        // Build the version-2 schema by hand (still has the never-used `status` column,
        // no `quantity`/shopping-list `category`) and seed one row, as a real v2 install would have.
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL(
                """
                CREATE TABLE pantry_items (
                    id TEXT NOT NULL PRIMARY KEY,
                    name TEXT NOT NULL,
                    brand TEXT,
                    barcode TEXT,
                    imageUrl TEXT,
                    expiryDateEpochDays INTEGER NOT NULL,
                    addedDateEpochDays INTEGER NOT NULL,
                    storageLocation TEXT NOT NULL,
                    category TEXT,
                    status TEXT NOT NULL,
                    notes TEXT,
                    essential INTEGER NOT NULL DEFAULT 1
                )
                """.trimIndent()
            )
            db.insert(
                "pantry_items",
                null,
                ContentValues().apply {
                    put("id", "existing-item")
                    put("name", "Cheddar Cheese")
                    put("brand", null as String?)
                    put("barcode", null as String?)
                    put("imageUrl", null as String?)
                    put("expiryDateEpochDays", 20000)
                    put("addedDateEpochDays", 19990)
                    put("storageLocation", "Fridge")
                    put("category", null as String?)
                    put("status", "ACTIVE")
                    put("notes", null as String?)
                    put("essential", 1)
                }
            )
            db.execSQL(
                """
                CREATE TABLE shopping_list_entries (
                    id TEXT NOT NULL PRIMARY KEY,
                    productName TEXT NOT NULL,
                    barcode TEXT,
                    addedDateEpochDays INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.version = 2
        }

        val db = Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                FoodTrackerDatabase.MIGRATION_2_3,
                FoodTrackerDatabase.MIGRATION_3_4,
                FoodTrackerDatabase.MIGRATION_4_5,
                FoodTrackerDatabase.MIGRATION_5_6,
                FoodTrackerDatabase.MIGRATION_6_7,
                FoodTrackerDatabase.MIGRATION_7_8,
                FoodTrackerDatabase.MIGRATION_8_9,
                FoodTrackerDatabase.MIGRATION_9_10,
                FoodTrackerDatabase.MIGRATION_10_11,
                FoodTrackerDatabase.MIGRATION_11_12,
                FoodTrackerDatabase.MIGRATION_12_13,
                FoodTrackerDatabase.MIGRATION_13_14,
                FoodTrackerDatabase.MIGRATION_14_15, FoodTrackerDatabase.MIGRATION_15_16, FoodTrackerDatabase.MIGRATION_16_17
            )
            .build()

        val migratedItem = db.pantryDao().getById("existing-item")
        assertNotNull("existing pantry item must survive the migration", migratedItem)
        assertEquals("Cheddar Cheese", migratedItem!!.name)
        assertEquals("quantity must default to 1 for pre-existing rows", 1, migratedItem.quantity)

        db.close()
    }

    @Test
    fun migrate4To5AddsSortOrderAndBackfillsExistingOrder() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        dbFile = context.getDatabasePath("migration-test-4-5.db")
        dbFile.delete()

        // Build the version-4 schema by hand (no sortOrder column on either table) and seed
        // three shopping list rows out of insertion order, exactly as a real v4 install would
        // have accumulated them.
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL(
                """
                CREATE TABLE pantry_items (
                    id TEXT NOT NULL PRIMARY KEY,
                    name TEXT NOT NULL,
                    brand TEXT,
                    barcode TEXT,
                    imageUrl TEXT,
                    expiryDateEpochDays INTEGER NOT NULL,
                    addedDateEpochDays INTEGER NOT NULL,
                    storageLocation TEXT NOT NULL,
                    category TEXT,
                    quantity INTEGER NOT NULL DEFAULT 1,
                    notes TEXT,
                    essential INTEGER NOT NULL DEFAULT 1
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE shopping_list_entries (
                    id TEXT NOT NULL PRIMARY KEY,
                    productName TEXT NOT NULL,
                    barcode TEXT,
                    category TEXT,
                    quantity INTEGER NOT NULL DEFAULT 1,
                    addedDateEpochDays INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE known_product_names (
                    normalizedName TEXT NOT NULL PRIMARY KEY,
                    displayName TEXT NOT NULL,
                    lastUsedAtEpochMillis INTEGER NOT NULL
                )
                """.trimIndent()
            )
            // Inserted oldest-first, so pre-migration order (addedDateEpochDays DESC) is
            // Milk (20002), Eggs (20001), Bread (20000) — the reverse of insertion order.
            listOf(
                Triple("bread", "Bread", 20000),
                Triple("eggs", "Eggs", 20001),
                Triple("milk", "Milk", 20002)
            ).forEach { (id, name, addedDateEpochDays) ->
                db.insert(
                    "shopping_list_entries",
                    null,
                    ContentValues().apply {
                        put("id", id)
                        put("productName", name)
                        put("barcode", null as String?)
                        put("category", null as String?)
                        put("quantity", 1)
                        put("addedDateEpochDays", addedDateEpochDays)
                    }
                )
            }
            db.version = 4
        }

        val db = Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                FoodTrackerDatabase.MIGRATION_4_5,
                FoodTrackerDatabase.MIGRATION_5_6,
                FoodTrackerDatabase.MIGRATION_6_7,
                FoodTrackerDatabase.MIGRATION_7_8,
                FoodTrackerDatabase.MIGRATION_8_9,
                FoodTrackerDatabase.MIGRATION_9_10,
                FoodTrackerDatabase.MIGRATION_10_11,
                FoodTrackerDatabase.MIGRATION_11_12,
                FoodTrackerDatabase.MIGRATION_12_13,
                FoodTrackerDatabase.MIGRATION_13_14,
                FoodTrackerDatabase.MIGRATION_14_15, FoodTrackerDatabase.MIGRATION_15_16, FoodTrackerDatabase.MIGRATION_16_17
            )
            .build()

        val migrated = db.shoppingListDao().getAllFlow().first()
        assertEquals(
            "sortOrder must reproduce the pre-migration addedDateEpochDays DESC order",
            listOf("milk", "eggs", "bread"),
            migrated.map { it.id }
        )

        db.close()
    }

    @Test
    fun migrate5To6BackfillsKnownProductNamesFromInventory() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        dbFile = context.getDatabasePath("migration-test-5-6.db")
        dbFile.delete()

        // Build the version-5 schema by hand and seed pantry items — including a duplicate
        // name (two "Milk" rows) and a name that's already known from prior shopping-list
        // activity, with an existing sortOrder that must survive untouched.
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL(
                """
                CREATE TABLE pantry_items (
                    id TEXT NOT NULL PRIMARY KEY,
                    name TEXT NOT NULL,
                    brand TEXT,
                    barcode TEXT,
                    imageUrl TEXT,
                    expiryDateEpochDays INTEGER NOT NULL,
                    addedDateEpochDays INTEGER NOT NULL,
                    storageLocation TEXT NOT NULL,
                    category TEXT,
                    quantity INTEGER NOT NULL DEFAULT 1,
                    notes TEXT,
                    essential INTEGER NOT NULL DEFAULT 1
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE shopping_list_entries (
                    id TEXT NOT NULL PRIMARY KEY,
                    productName TEXT NOT NULL,
                    barcode TEXT,
                    category TEXT,
                    quantity INTEGER NOT NULL DEFAULT 1,
                    addedDateEpochDays INTEGER NOT NULL,
                    sortOrder REAL NOT NULL DEFAULT 0
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE known_product_names (
                    normalizedName TEXT NOT NULL PRIMARY KEY,
                    displayName TEXT NOT NULL,
                    lastUsedAtEpochMillis INTEGER NOT NULL,
                    sortOrder REAL DEFAULT NULL
                )
                """.trimIndent()
            )
            listOf(
                Triple("item-1", "Milk", 20000),
                Triple("item-2", "Milk", 20005), // duplicate name, later date should win
                Triple("item-3", "Eggs", 20001)
            ).forEach { (id, name, addedDateEpochDays) ->
                db.insert(
                    "pantry_items",
                    null,
                    ContentValues().apply {
                        put("id", id)
                        put("name", name)
                        put("brand", null as String?)
                        put("barcode", null as String?)
                        put("imageUrl", null as String?)
                        put("expiryDateEpochDays", 20100)
                        put("addedDateEpochDays", addedDateEpochDays)
                        put("storageLocation", "Fridge")
                        put("category", null as String?)
                        put("quantity", 1)
                        put("notes", null as String?)
                        put("essential", 1)
                    }
                )
            }
            // "eggs" is already known with a manually-dragged sortOrder — the backfill must
            // leave it alone rather than clobbering it.
            db.insert(
                "known_product_names",
                null,
                ContentValues().apply {
                    put("normalizedName", "eggs")
                    put("displayName", "Eggs")
                    put("lastUsedAtEpochMillis", 123L)
                    put("sortOrder", 7.0)
                }
            )
            db.version = 5
        }

        val db = Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                FoodTrackerDatabase.MIGRATION_5_6,
                FoodTrackerDatabase.MIGRATION_6_7,
                FoodTrackerDatabase.MIGRATION_7_8,
                FoodTrackerDatabase.MIGRATION_8_9,
                FoodTrackerDatabase.MIGRATION_9_10,
                FoodTrackerDatabase.MIGRATION_10_11,
                FoodTrackerDatabase.MIGRATION_11_12,
                FoodTrackerDatabase.MIGRATION_12_13,
                FoodTrackerDatabase.MIGRATION_13_14,
                FoodTrackerDatabase.MIGRATION_14_15, FoodTrackerDatabase.MIGRATION_15_16, FoodTrackerDatabase.MIGRATION_16_17
            )
            .build()

        val knownNames = db.productNameDao().getRecentNamesFlow().first()
        assertTrue("backfilled inventory name must be suggested", knownNames.contains("Milk"))

        assertEquals(
            "pre-existing known name's sortOrder must survive the backfill untouched",
            7.0,
            db.productNameDao().getSortOrder("eggs")
        )

        db.close()
    }

    @Test
    fun migrate6To7BackfillsLocalProductsFromInventory() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        dbFile = context.getDatabasePath("migration-test-6-7.db")
        dbFile.delete()

        // Build the version-6 schema by hand (no local_products table yet) and seed pantry
        // items, including one with no barcode (must be skipped) and a duplicate barcode
        // (INSERT OR IGNORE keeps the first row it sees).
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL(
                """
                CREATE TABLE pantry_items (
                    id TEXT NOT NULL PRIMARY KEY,
                    name TEXT NOT NULL,
                    brand TEXT,
                    barcode TEXT,
                    imageUrl TEXT,
                    expiryDateEpochDays INTEGER NOT NULL,
                    addedDateEpochDays INTEGER NOT NULL,
                    storageLocation TEXT NOT NULL,
                    category TEXT,
                    quantity INTEGER NOT NULL DEFAULT 1,
                    notes TEXT,
                    essential INTEGER NOT NULL DEFAULT 1
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE shopping_list_entries (
                    id TEXT NOT NULL PRIMARY KEY,
                    productName TEXT NOT NULL,
                    barcode TEXT,
                    category TEXT,
                    quantity INTEGER NOT NULL DEFAULT 1,
                    addedDateEpochDays INTEGER NOT NULL,
                    sortOrder REAL NOT NULL DEFAULT 0
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE known_product_names (
                    normalizedName TEXT NOT NULL PRIMARY KEY,
                    displayName TEXT NOT NULL,
                    lastUsedAtEpochMillis INTEGER NOT NULL,
                    sortOrder REAL DEFAULT NULL
                )
                """.trimIndent()
            )
            listOf(
                Triple("item-1", "Custom Snack", "0000001111111"),
                Triple("item-2", "No Barcode Item", null),
                Triple("item-3", "Duplicate Barcode Item", "0000001111111")
            ).forEach { (id, name, barcode) ->
                db.insert(
                    "pantry_items",
                    null,
                    ContentValues().apply {
                        put("id", id)
                        put("name", name)
                        put("brand", null as String?)
                        put("barcode", barcode)
                        put("imageUrl", null as String?)
                        put("expiryDateEpochDays", 20100)
                        put("addedDateEpochDays", 20000)
                        put("storageLocation", "Fridge")
                        put("category", null as String?)
                        put("quantity", 1)
                        put("notes", null as String?)
                        put("essential", 1)
                    }
                )
            }
            db.version = 6
        }

        val db = Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                FoodTrackerDatabase.MIGRATION_6_7,
                FoodTrackerDatabase.MIGRATION_7_8,
                FoodTrackerDatabase.MIGRATION_8_9,
                FoodTrackerDatabase.MIGRATION_9_10,
                FoodTrackerDatabase.MIGRATION_10_11,
                FoodTrackerDatabase.MIGRATION_11_12,
                FoodTrackerDatabase.MIGRATION_12_13,
                FoodTrackerDatabase.MIGRATION_13_14,
                FoodTrackerDatabase.MIGRATION_14_15, FoodTrackerDatabase.MIGRATION_15_16, FoodTrackerDatabase.MIGRATION_16_17
            )
            .build()

        val cached = db.localProductDao().getByBarcode("0000001111111")
        assertNotNull("pantry item with a barcode must be backfilled into the local cache", cached)
        assertEquals("Custom Snack", cached!!.name)

        db.close()
    }

    @Test
    fun migrate8To9BackfillsShelfLifeFromInventory() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        dbFile = context.getDatabasePath("migration-test-8-9.db")
        dbFile.delete()

        // Version-8 schema by hand, seeded so each barcode exercises one branch of the
        // backfill's WHERE/ORDER BY: a plain one, one whose newest row is the value that must
        // win, one whose only span is negative, and one whose only span is implausibly long.
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL(
                """
                CREATE TABLE pantry_items (
                    id TEXT NOT NULL PRIMARY KEY,
                    name TEXT NOT NULL,
                    brand TEXT,
                    barcode TEXT,
                    imageUrl TEXT,
                    expiryDateEpochDays INTEGER NOT NULL,
                    addedDateEpochDays INTEGER NOT NULL,
                    storageLocation TEXT NOT NULL,
                    category TEXT,
                    quantity INTEGER NOT NULL DEFAULT 1,
                    notes TEXT,
                    essential INTEGER NOT NULL DEFAULT 1
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE shopping_list_entries (
                    id TEXT NOT NULL PRIMARY KEY,
                    productName TEXT NOT NULL,
                    barcode TEXT,
                    category TEXT,
                    quantity INTEGER NOT NULL DEFAULT 1,
                    addedDateEpochDays INTEGER NOT NULL,
                    sortOrder REAL NOT NULL DEFAULT 0
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE known_product_names (
                    normalizedName TEXT NOT NULL PRIMARY KEY,
                    displayName TEXT NOT NULL,
                    lastUsedAtEpochMillis INTEGER NOT NULL,
                    sortOrder REAL DEFAULT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE local_products (
                    barcode TEXT NOT NULL PRIMARY KEY,
                    name TEXT NOT NULL,
                    brand TEXT,
                    imageUrl TEXT,
                    category TEXT
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE category_preferences (
                    originName TEXT NOT NULL PRIMARY KEY,
                    displayName TEXT NOT NULL,
                    sortOrder REAL NOT NULL DEFAULT 0,
                    enabled INTEGER NOT NULL DEFAULT 1
                )
                """.trimIndent()
            )

            fun seedProduct(barcode: String) = db.insert(
                "local_products",
                null,
                ContentValues().apply {
                    put("barcode", barcode)
                    put("name", "Product $barcode")
                    put("brand", "Brand")
                    put("imageUrl", "https://example.invalid/$barcode.png")
                    put("category", "Dairy")
                }
            )

            fun seedItem(id: String, barcode: String, addedDay: Int, expiryDay: Int) = db.insert(
                "pantry_items",
                null,
                ContentValues().apply {
                    put("id", id)
                    put("name", "Item $id")
                    put("brand", null as String?)
                    put("barcode", barcode)
                    put("imageUrl", null as String?)
                    put("expiryDateEpochDays", expiryDay)
                    put("addedDateEpochDays", addedDay)
                    put("storageLocation", "Fridge")
                    put("category", null as String?)
                    put("quantity", 1)
                    put("notes", null as String?)
                    put("essential", 1)
                }
            )

            listOf("1111", "2222", "3333", "4444", "5555").forEach(::seedProduct)
            seedItem("a", "1111", addedDay = 20000, expiryDay = 20014)          // 14 days
            seedItem("b", "2222", addedDay = 20000, expiryDay = 20030)          // older, 30 days
            seedItem("c", "2222", addedDay = 20050, expiryDay = 20055)          // newest, 5 days
            seedItem("d", "3333", addedDay = 20000, expiryDay = 19990)          // added expired
            seedItem("e", "4444", addedDay = 20000, expiryDay = 20000 + 4000)   // implausible
            // 5555 has no pantry item at all.
            db.version = 8
        }

        val db = Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                FoodTrackerDatabase.MIGRATION_8_9,
                FoodTrackerDatabase.MIGRATION_9_10,
                FoodTrackerDatabase.MIGRATION_10_11,
                FoodTrackerDatabase.MIGRATION_11_12,
                FoodTrackerDatabase.MIGRATION_12_13,
                FoodTrackerDatabase.MIGRATION_13_14,
                FoodTrackerDatabase.MIGRATION_14_15, FoodTrackerDatabase.MIGRATION_15_16, FoodTrackerDatabase.MIGRATION_16_17
            )
            .build()
        val dao = db.localProductDao()

        assertEquals(
            "a single past purchase must seed that barcode's shelf life",
            14,
            dao.getShelfLifeDays("1111")
        )
        assertEquals(
            "the most recently added purchase wins over older ones",
            5,
            dao.getShelfLifeDays("2222")
        )
        assertNull(
            "an item added already expired says nothing about a fresh one's shelf life",
            dao.getShelfLifeDays("3333")
        )
        assertNull(
            "an implausibly long span must not be seeded - the app would refuse to learn it",
            dao.getShelfLifeDays("4444")
        )
        assertNull("a barcode never added has nothing to learn from", dao.getShelfLifeDays("5555"))

        // The backfill must not disturb the cached product details it writes alongside.
        val untouched = dao.getByBarcode("1111")
        assertNotNull(untouched)
        assertEquals("Product 1111", untouched!!.name)
        assertEquals("Brand", untouched.brand)

        db.close()
    }

    @Test
    fun migrate11To12AddsStorageLocationToCachedProductsWithoutTouchingThem() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        dbFile = context.getDatabasePath("migration-test-11-12.db")
        dbFile.delete()

        // Build a version-11 database with Room itself (so every other table matches the
        // schema exactly), then strip local_products back to its v11 shape and seed a row.
        Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .build()
            .apply { openHelper.writableDatabase }
            .close()
        SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("DROP TABLE local_products")
            db.execSQL(
                """
                CREATE TABLE local_products (
                    barcode TEXT NOT NULL PRIMARY KEY,
                    name TEXT NOT NULL,
                    brand TEXT,
                    imageUrl TEXT,
                    category TEXT,
                    shelfLifeDays INTEGER,
                    nutriScore TEXT,
                    novaGroup INTEGER,
                    allergens TEXT,
                    ingredients TEXT
                )
                """.trimIndent()
            )
            db.insert(
                "local_products",
                null,
                ContentValues().apply {
                    put("barcode", "1111")
                    put("name", "Peas")
                    put("brand", "Brand")
                    put("shelfLifeDays", 30)
                    put("nutriScore", "a")
                }
            )
            stripToVersion12(db)
            db.version = 11
        }

        val db = Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                FoodTrackerDatabase.MIGRATION_11_12,
                FoodTrackerDatabase.MIGRATION_12_13,
                FoodTrackerDatabase.MIGRATION_13_14,
                FoodTrackerDatabase.MIGRATION_14_15, FoodTrackerDatabase.MIGRATION_15_16, FoodTrackerDatabase.MIGRATION_16_17
            )
            .build()
        val dao = db.localProductDao()

        val migrated = dao.getByBarcode("1111")
        assertNotNull("cached product must survive the migration", migrated)
        assertEquals("Peas", migrated!!.name)
        assertEquals(30, migrated.shelfLifeDays)
        assertEquals("a", migrated.nutriScore)
        assertNull("no location is known until the product is added again", migrated.storageLocation)

        dao.updateStorageLocation("1111", "Freezer")
        assertEquals("Freezer", dao.getStorageLocation("1111"))

        db.close()
    }

    /** Takes a database Room created at the current version back to the version-13 shape: no
     *  `saved_recipes`. */
    private fun stripToVersion13(db: SQLiteDatabase) {
        stripToVersion14(db)
        db.execSQL("DROP TABLE saved_recipes")
    }

    /** Takes a database Room created at the current version back to the version-14 shape: no
     *  `staples`. */
    private fun stripToVersion14(db: SQLiteDatabase) {
        stripToVersion15(db)
        db.execSQL("DROP TABLE staples")
    }

    /** Takes a database Room created at the current version back to the version-16 shape: no
     *  `amount` on pantry items, no `lastAmount` on cached products or known names. Each is
     *  dropped only where it is there, since some tests rebuild those tables in an older shape. */
    private fun stripToVersion16(db: SQLiteDatabase) {
        // Rebuilt without the column rather than ALTER TABLE ... DROP COLUMN, which the test's
        // SQLite doesn't have. None of these tables has an index of its own.
        fun dropIfPresent(table: String, column: String) {
            val columns = db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
                val name = cursor.getColumnIndexOrThrow("name")
                generateSequence { if (cursor.moveToNext()) cursor.getString(name) else null }.toList()
            }
            if (column !in columns) return
            val create = db.rawQuery("SELECT sql FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf(table))
                .use { it.moveToFirst(); it.getString(0) }
            val without = create.replace(Regex(""",\s*`?$column`?\s+TEXT"""), "")
            check(without != create) { "no $column in $create" }
            val kept = (columns - column).joinToString()
            db.execSQL("ALTER TABLE $table RENAME TO ${table}_v17")
            db.execSQL(without)
            db.execSQL("INSERT INTO $table ($kept) SELECT $kept FROM ${table}_v17")
            db.execSQL("DROP TABLE ${table}_v17")
        }
        dropIfPresent("pantry_items", "amount")
        dropIfPresent("local_products", "lastAmount")
        dropIfPresent("known_product_names", "lastAmount")
    }

    /** Takes a database Room created at the current version back to the version-15 shape:
     *  `saved_recipes` without `favorite` (recreated, since older SQLite can't drop a column). */
    private fun stripToVersion15(db: SQLiteDatabase) {
        stripToVersion16(db)
        db.execSQL("DROP TABLE saved_recipes")
        db.execSQL(
            """
            CREATE TABLE saved_recipes (
                id TEXT NOT NULL PRIMARY KEY,
                kind TEXT NOT NULL,
                title TEXT NOT NULL,
                payload TEXT NOT NULL,
                createdAtEpochMillis INTEGER NOT NULL,
                source TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX index_saved_recipes_createdAtEpochMillis ON saved_recipes (createdAtEpochMillis)")
    }

    /** Takes a database Room created at the current version back to the version-12 shape of
     *  the tables MIGRATION_12_13 changes: no `shopping_sections`, and the two tables it adds a
     *  column to recreated without it. */
    private fun stripToVersion12(db: SQLiteDatabase) {
        stripToVersion13(db)
        db.execSQL("DROP TABLE shopping_sections")
        db.execSQL("DROP TABLE shopping_list_entries")
        db.execSQL(
            """
            CREATE TABLE shopping_list_entries (
                id TEXT NOT NULL PRIMARY KEY,
                productName TEXT NOT NULL,
                barcode TEXT,
                category TEXT,
                quantity INTEGER NOT NULL,
                addedDateEpochDays INTEGER NOT NULL,
                sortOrder REAL NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("DROP TABLE known_product_names")
        db.execSQL(
            """
            CREATE TABLE known_product_names (
                normalizedName TEXT NOT NULL PRIMARY KEY,
                displayName TEXT NOT NULL,
                lastUsedAtEpochMillis INTEGER NOT NULL,
                sortOrder REAL
            )
            """.trimIndent()
        )
    }

    @Test
    fun migrate12To13TurnsShoppingCategoriesIntoSections() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        dbFile = context.getDatabasePath("migration-test-12-13.db")
        dbFile.delete()

        Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .build()
            .apply { openHelper.writableDatabase }
            .close()
        SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            stripToVersion12(db)
            fun preference(origin: String, display: String, order: Double, enabled: Boolean = true) =
                db.insert("category_preferences", null, ContentValues().apply {
                    put("originName", origin)
                    put("displayName", display)
                    put("sortOrder", order)
                    put("enabled", if (enabled) 1 else 0)
                })
            preference("", "Other", Double.MAX_VALUE)
            preference("Dairy", "Dairy", 0.0)
            preference("en:milks", "Dairy", 3.0) // renamed onto the same display name
            preference("Bakery", "Bread", 1.0) // renamed
            preference("Snacks", "Snacks", 2.0, enabled = false)

            fun entry(id: String, name: String, category: String?, sortOrder: Double) =
                db.insert("shopping_list_entries", null, ContentValues().apply {
                    put("id", id)
                    put("productName", name)
                    if (category != null) put("category", category) else putNull("category")
                    put("quantity", 1)
                    put("addedDateEpochDays", 20000)
                    put("sortOrder", sortOrder)
                })
            entry("e1", "Milk", "Dairy", 1.0)
            entry("e2", "Oat milk", "en:milks", 2.0)
            entry("e3", "Baguette", "Bakery", 3.0)
            entry("e4", "Chips", "Snacks", 4.0)
            entry("e5", "Soap", null, 5.0)
            entry("e6", "Tofu", "Asian aisle", 6.0) // no preference row: shown under its raw value
            entry("e7", "Молоко", "Dairy", 7.0) // non-ASCII: SQLite's LOWER() can't fold it
            entry("e8", "Salt", "", 8.0) // empty category is the Other bucket, not a section
            entry("e9", "Socks", "Clothing", 9.0) // ties with "Asian aisle" on order: alphabetical

            db.insert("known_product_names", null, ContentValues().apply {
                put("normalizedName", "milk")
                put("displayName", "Milk")
                put("lastUsedAtEpochMillis", 1L)
                put("sortOrder", 1.0)
            })
            db.insert("known_product_names", null, ContentValues().apply {
                put("normalizedName", "молоко")
                put("displayName", "Молоко")
                put("lastUsedAtEpochMillis", 1L)
            })
            db.insert("known_product_names", null, ContentValues().apply {
                put("normalizedName", "soap")
                put("displayName", "Soap")
                put("lastUsedAtEpochMillis", 1L)
            })
            db.version = 12
        }

        val db = Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .addMigrations(FoodTrackerDatabase.MIGRATION_12_13, FoodTrackerDatabase.MIGRATION_13_14, FoodTrackerDatabase.MIGRATION_14_15, FoodTrackerDatabase.MIGRATION_15_16, FoodTrackerDatabase.MIGRATION_16_17)
            .build()

        val sections = db.shoppingSectionDao().getAll()
        assertEquals(
            "the default section plus one per displayed category, in the category order",
            listOf("", "Dairy", "Bread", "Asian aisle", "Clothing"),
            sections.map { it.name }
        )
        assertEquals(com.foodtracker.model.DEFAULT_SHOPPING_SECTION_ID, sections.first().id)
        assertTrue(sections.none { it.collapsed })
        val idByName = sections.associate { it.name to it.id }

        val entries = db.shoppingListDao().getAllFlow().first().associateBy { it.id }
        assertEquals("every entry survives", 9, entries.size)
        assertEquals(idByName["Dairy"], entries.getValue("e1").sectionId)
        assertEquals("merged origins share one section", idByName["Dairy"], entries.getValue("e2").sectionId)
        assertEquals("a renamed category keeps its new name", idByName["Bread"], entries.getValue("e3").sectionId)
        assertNull("a disabled category was the Other bucket", entries.getValue("e4").sectionId)
        assertNull("no category stays in the default section", entries.getValue("e5").sectionId)
        assertEquals(idByName["Asian aisle"], entries.getValue("e6").sectionId)
        assertNull("an empty category stays in the default section", entries.getValue("e8").sectionId)
        assertEquals(idByName["Clothing"], entries.getValue("e9").sectionId)
        assertEquals("Milk", entries.getValue("e1").productName)
        assertEquals(1.0, entries.getValue("e1").sortOrder, 0.0)

        val names = db.productNameDao()
        assertEquals("the product remembers its section", idByName["Dairy"], names.getSectionId("milk"))
        assertEquals("and keeps its position", 1.0, names.getSortOrder("milk")!!, 0.0)
        assertEquals("matched Unicode-aware, like the app writes it", idByName["Dairy"], names.getSectionId("молоко"))
        assertNull(names.getSectionId("soap"))

        db.close()
    }

    @Test
    fun migrate13To14AddsSavedRecipesAndKeepsEveryExistingRow() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        dbFile = context.getDatabasePath("migration-test-13-14.db")
        dbFile.delete()

        Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .build()
            .apply { openHelper.writableDatabase }
            .close()
        SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            stripToVersion13(db)
            db.insert("pantry_items", null, ContentValues().apply {
                put("id", "milk")
                put("name", "Milk")
                put("expiryDateEpochDays", 20000)
                put("addedDateEpochDays", 19990)
                put("storageLocation", "Fridge")
                put("quantity", 2)
                put("essential", 1)
                put("notificationsEnabled", 1)
            })
            db.insert("shopping_list_entries", null, ContentValues().apply {
                put("id", "e1")
                put("productName", "Bread")
                put("quantity", 1)
                put("addedDateEpochDays", 20000)
                put("sortOrder", 1.0)
            })
            db.version = 13
        }

        val db = Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .addMigrations(FoodTrackerDatabase.MIGRATION_13_14, FoodTrackerDatabase.MIGRATION_14_15, FoodTrackerDatabase.MIGRATION_15_16, FoodTrackerDatabase.MIGRATION_16_17)
            .build()

        val milk = db.pantryDao().getById("milk")
        assertNotNull("pantry items survive the migration", milk)
        assertEquals("Milk", milk!!.name)
        assertEquals(2, milk.quantity)
        assertEquals("Bread", db.shoppingListDao().getAllFlow().first().single().productName)

        val recipes = RoomSavedRecipeRepository(db.savedRecipeDao())
        assertTrue("the new table starts empty", recipes.getAllFlow().first().isEmpty())
        val saved = com.foodtracker.recipe.SavedRecipe.of(
            "r1",
            com.foodtracker.recipe.Recipe(title = "Toast", steps = listOf("Toast it.")),
            5L
        )
        recipes.save(saved)
        assertEquals(listOf(saved), recipes.getAllFlow().first())

        db.close()
    }

    @Test
    fun migrate14To15AddsStaplesWithoutTouchingOtherTables() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        dbFile = context.getDatabasePath("migration-test-14-15.db")
        dbFile.delete()

        Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .build()
            .apply { openHelper.writableDatabase }
            .close()
        SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            stripToVersion14(db)
            db.insert("pantry_items", null, ContentValues().apply {
                put("id", "milk")
                put("name", "Milk")
                put("expiryDateEpochDays", 20000)
                put("addedDateEpochDays", 19990)
                put("storageLocation", "Fridge")
                put("quantity", 2)
                put("essential", 1)
                put("notificationsEnabled", 1)
            })
            db.insert("shopping_list_entries", null, ContentValues().apply {
                put("id", "e1")
                put("productName", "Bread")
                put("quantity", 1)
                put("addedDateEpochDays", 20000)
                put("sortOrder", 1.0)
            })
            db.insert("saved_recipes", null, ContentValues().apply {
                put("id", "r1")
                put("kind", "recipe")
                put("title", "Toast")
                put("payload", """{"title":"Toast","steps":["Toast it."]}""")
                put("createdAtEpochMillis", 5L)
                put("source", "device")
            })
            db.version = 14
        }

        val db = Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .addMigrations(FoodTrackerDatabase.MIGRATION_14_15, FoodTrackerDatabase.MIGRATION_15_16, FoodTrackerDatabase.MIGRATION_16_17)
            .build()

        val milk = db.pantryDao().getById("milk")
        assertNotNull("pantry items survive the migration", milk)
        assertEquals("Milk", milk!!.name)
        assertEquals(2, milk.quantity)
        assertEquals("Bread", db.shoppingListDao().getAllFlow().first().single().productName)
        val saved = RoomSavedRecipeRepository(db.savedRecipeDao()).getAllFlow().first().single()
        assertEquals("r1", saved.id)
        assertEquals("Toast", saved.recipe?.title)

        val staples = RoomStapleRepository(db.stapleDao())
        assertTrue("the new table starts empty", staples.getAll().isEmpty())
        val salt = com.foodtracker.model.Staple("staple_1", "Salt", "salt", 1_763_300_000_000L)
        val own = com.foodtracker.model.Staple("staple_2", "Smoked paprika", null, 1_763_300_100_000L)
        staples.upsertAll(listOf(salt, own))
        assertEquals(listOf(salt, own), staples.getAll())
        assertEquals(listOf(salt, own), staples.getStaplesFlow().first())

        db.close()
    }

    @Test
    fun migrate15To16AddsFavoriteOffForEveryExistingSavedRecipe() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        dbFile = context.getDatabasePath("migration-test-15-16.db")
        dbFile.delete()

        Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .build()
            .apply { openHelper.writableDatabase }
            .close()
        SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            stripToVersion15(db)
            db.insert("pantry_items", null, ContentValues().apply {
                put("id", "milk")
                put("name", "Milk")
                put("expiryDateEpochDays", 20000)
                put("addedDateEpochDays", 19990)
                put("storageLocation", "Fridge")
                put("quantity", 2)
                put("essential", 1)
                put("notificationsEnabled", 1)
            })
            db.insert("staples", null, ContentValues().apply {
                put("id", "staple_1")
                put("name", "Salt")
                put("presetId", "salt")
                put("addedAtEpochMillis", 1L)
            })
            db.insert("saved_recipes", null, ContentValues().apply {
                put("id", "r1")
                put("kind", "recipe")
                put("title", "Toast")
                // A row saved before meals existed: no "meal" in its payload.
                put("payload", """{"title":"Toast","steps":["Toast it."]}""")
                put("createdAtEpochMillis", 5L)
                put("source", "device")
            })
            db.insert("saved_recipes", null, ContentValues().apply {
                put("id", "m1")
                put("kind", "menu")
                put("title", "Menu")
                put("payload", """{"days":[{"date":"2026-11-20","courses":[{"course":"main","recipe":{"title":"Stew","steps":["Cook."]}}]}]}""")
                put("createdAtEpochMillis", 7L)
                put("source", "server")
            })
            db.version = 15
        }

        val db = Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .addMigrations(FoodTrackerDatabase.MIGRATION_15_16, FoodTrackerDatabase.MIGRATION_16_17)
            .build()

        val milk = db.pantryDao().getById("milk")
        assertNotNull("pantry items survive the migration", milk)
        assertEquals(2, milk!!.quantity)
        assertEquals(listOf("Salt"), RoomStapleRepository(db.stapleDao()).getAll().map { it.name })

        val repo = RoomSavedRecipeRepository(db.savedRecipeDao())
        val rows = repo.getAllFlow().first()
        assertEquals(listOf("m1", "r1"), rows.map { it.id })
        assertTrue("every existing row starts as no favourite", rows.none { it.favorite })
        assertEquals("Toast", rows.single { it.id == "r1" }.recipe?.title)
        assertNull("an old row has no meal, so it shows only under All", rows.single { it.id == "r1" }.meal)
        assertEquals("Stew", rows.single { it.id == "m1" }.menu?.days?.single()?.courses?.single()?.recipe?.title)

        repo.setFavorite("r1", true)
        assertEquals(true, repo.getAllFlow().first().single { it.id == "r1" }.favorite)

        db.close()
    }

    @Test
    fun migrate16To17AddsNoAmountToEveryItemAndRemembersNothingYet() = runTest {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        dbFile = context.getDatabasePath("migration-test-16-17.db")
        dbFile.delete()

        Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .build()
            .apply { openHelper.writableDatabase }
            .close()
        SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            stripToVersion16(db)
            db.insert("pantry_items", null, ContentValues().apply {
                put("id", "milk")
                put("name", "Milk")
                put("barcode", "5000")
                put("expiryDateEpochDays", 20000)
                put("addedDateEpochDays", 19990)
                put("storageLocation", "Fridge")
                put("category", "Dairy")
                put("quantity", 2)
                put("notes", "Opened")
                put("essential", 0)
                put("notificationsEnabled", 1)
            })
            db.insert("local_products", null, ContentValues().apply {
                put("barcode", "5000")
                put("name", "Milk")
                put("shelfLifeDays", 7)
                put("storageLocation", "Fridge")
            })
            db.insert("known_product_names", null, ContentValues().apply {
                put("normalizedName", "milk")
                put("displayName", "Milk")
                put("lastUsedAtEpochMillis", 3L)
                put("shoppingSectionId", "dairy")
            })
            db.version = 16
        }

        val db = Room.databaseBuilder(context, FoodTrackerDatabase::class.java, dbFile.absolutePath)
            .addMigrations(FoodTrackerDatabase.MIGRATION_16_17)
            .build()

        val milk = db.pantryDao().getById("milk")!!.toDomain()
        assertEquals("Milk", milk.name)
        assertEquals(2, milk.quantity)
        assertEquals("Opened", milk.notes)
        assertEquals(false, milk.essential)
        assertEquals("Dairy", milk.category)
        assertNull("an existing item has no amount", milk.amount)
        assertNull(milk.itemAmount)

        val products = RoomLocalProductRepository(db.localProductDao())
        assertEquals(7, products.getShelfLifeDays("5000"))
        assertEquals("Fridge", products.getStorageLocation("5000"))
        assertNull("nothing is remembered for a barcode yet", products.getLastAmount("5000"))
        val names = RoomProductNameRepository(db.productNameDao())
        assertEquals("dairy", names.getSectionId("Milk"))
        assertNull("nothing is remembered for a name yet", names.getLastAmount("Milk"))

        // The new columns take what they are given.
        db.pantryDao().upsert(milk.copy(amount = "1 l").toEntity())
        assertEquals("1 l", db.pantryDao().getById("milk")!!.amount)
        products.recordLastAmount("5000", "1 l")
        assertEquals("1 l", products.getLastAmount("5000"))
        names.recordLastAmount("Milk", "")
        assertEquals("", names.getLastAmount("milk"))
        assertEquals("the section stays when an amount is remembered", "dairy", names.getSectionId("Milk"))

        db.close()
    }
}
