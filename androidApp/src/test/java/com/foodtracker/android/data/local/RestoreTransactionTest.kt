package com.foodtracker.android.data.local

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.foodtracker.android.R
import com.foodtracker.android.perf.FakeSettingsRepository
import com.foodtracker.android.ui.backupImportMessage
import com.foodtracker.backup.BackupDocument
import com.foodtracker.backup.BackupReadResult
import com.foodtracker.backup.BackupSerializer
import com.foodtracker.backup.RestoreMode
import com.foodtracker.backup.RestoreSummary
import com.foodtracker.model.AppSettings
import com.foodtracker.model.CachedProduct
import com.foodtracker.model.CategoryPreference
import com.foodtracker.model.PantryItem
import com.foodtracker.model.ShoppingListEntry
import com.foodtracker.model.ShoppingSection
import com.foodtracker.model.Staple
import com.foodtracker.viewmodel.PantryStateHolder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A restore on the real database, on real threads and with the state holder's collectors running:
 *  all of it or none of it, and never a deadlock. The transaction is the one AppModule passes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RestoreTransactionTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val settings = FakeSettingsRepository(AppSettings(allergens = setOf("milk"), onboardingCompleted = true))
    private lateinit var db: FoodTrackerDatabase
    private lateinit var holder: PantryStateHolder

    private fun item(id: String, name: String) = PantryItem(
        id = id,
        name = name,
        expiryDate = LocalDate(2030, 1, 10),
        addedDate = LocalDate(2030, 1, 1)
    )

    private fun entry(id: String, name: String) = ShoppingListEntry(id = id, productName = name, addedDate = LocalDate(2030, 1, 1))

    private val backup = BackupSerializer.encode(
        BackupDocument(
            // "a" is on the device too, under another name.
            items = listOf(item("a", "Cod"), item("c", "Eel")),
            shoppingList = listOf(entry("s2", "Tea")),
            shoppingSections = listOf(ShoppingSection("bakery", "Bakery", 1.0)),
            categoryPreferences = listOf(CategoryPreference("Fish", "Fish")),
            products = listOf(CachedProduct(barcode = "222", name = "Eel")),
            knownProductNames = listOf("Cod", "Eel"),
            staples = listOf(Staple("oil", "Oil", null, 1)),
            settings = AppSettings(expiringSoonDays = 9)
        )
    )

    @Before
    fun setUp() = runBlocking {
        db = Room.databaseBuilder(context, FoodTrackerDatabase::class.java, "restore-test.db").build()
        RoomPantryRepository(db.pantryDao()).saveItems(listOf(item("a", "Milk"), item("b", "Kefir")))
        RoomShoppingListRepository(db.shoppingListDao()).addEntry(entry("s1", "Bread"))
        RoomShoppingSectionRepository(db.shoppingSectionDao()).upsert(ShoppingSection("dairy", "Dairy", 1.0))
        RoomCategoryPreferenceRepository(db.categoryPreferenceDao()).upsertAll(listOf(CategoryPreference("Dairy", "Meieri")))
        RoomLocalProductRepository(db.localProductDao()).saveAll(listOf(CachedProduct(barcode = "111", name = "Milk")))
        RoomProductNameRepository(db.productNameDao()).recordName("Milk")
        RoomStapleRepository(db.stapleDao()).upsert(Staple("salt", "Salt", "salt", 1))
        holder = PantryStateHolder(
            repository = RoomPantryRepository(db.pantryDao()),
            settingsRepository = settings,
            shoppingListRepository = RoomShoppingListRepository(db.shoppingListDao()),
            productNameRepository = RoomProductNameRepository(db.productNameDao()),
            localProductRepository = RoomLocalProductRepository(db.localProductDao()),
            categoryPreferenceRepository = RoomCategoryPreferenceRepository(db.categoryPreferenceDao()),
            shoppingSectionRepository = RoomShoppingSectionRepository(db.shoppingSectionDao()),
            stapleRepository = RoomStapleRepository(db.stapleDao()),
            uncategorizedLabel = "Other",
            coroutineScope = scope,
            databaseTransaction = { block -> db.withTransaction { block() } }
        )
        // Loaded, and "Other" registered: nothing else writes from here on.
        withTimeout(TIMEOUT) {
            holder.uiState.first { state -> !state.isLoading && state.categoryPreferences.any { it.originName == "" } }
        }
        Unit
    }

    @After
    fun tearDown() {
        scope.cancel()
        db.close()
        context.deleteDatabase("restore-test.db")
    }

    private suspend fun restore(mode: RestoreMode): Pair<BackupReadResult, RestoreSummary> = withTimeout(TIMEOUT) {
        val done = CompletableDeferred<Pair<BackupReadResult, RestoreSummary>>()
        holder.restoreBackup(backup, mode) { result, summary -> done.complete(result to summary) }
        done.await()
    }

    /** Every stored row, as the backup would export it. */
    private suspend fun stored(): Map<String, Set<String>> = mapOf(
        "items" to RoomPantryRepository(db.pantryDao()).getItemsFlow().first().map { "${it.id}=${it.name}" }.toSet(),
        "shopping" to RoomShoppingListRepository(db.shoppingListDao()).getEntriesFlow().first().map { it.productName }.toSet(),
        "sections" to RoomShoppingSectionRepository(db.shoppingSectionDao()).getAll().map { it.id }.toSet(),
        "categories" to RoomCategoryPreferenceRepository(db.categoryPreferenceDao()).getPreferencesFlow().first().map { it.displayName }.toSet(),
        "products" to RoomLocalProductRepository(db.localProductDao()).getAll().map { it.name }.toSet(),
        "names" to RoomProductNameRepository(db.productNameDao()).getKnownNamesFlow().first().toSet(),
        "staples" to RoomStapleRepository(db.stapleDao()).getAll().map { it.name }.toSet()
    )

    /** The last table a restore writes refuses its rows, so everything before it has gone through. */
    private fun failAtTheEnd() = db.openHelper.writableDatabase.execSQL(
        "CREATE TRIGGER refuse BEFORE INSERT ON known_product_names BEGIN SELECT RAISE(ABORT, 'disk full'); END"
    )

    @Test
    fun aReplaceThatFailsHalfWayLeavesEverythingAsItWas() = runBlocking {
        val before = stored()
        assertEquals(setOf("a=Milk", "b=Kefir"), before["items"])
        failAtTheEnd()

        val (result, summary) = restore(RestoreMode.REPLACE)

        assertTrue("$result", result is BackupReadResult.NotRestored)
        assertTrue(summary.isEmpty)
        assertEquals(context.getString(R.string.backup_import_failed), backupImportMessage(context, result, summary))
        assertEquals(before, stored())
        assertEquals(setOf("milk"), settings.getSettings().allergens)
        assertEquals(setOf("milk"), holder.uiState.value.settings.allergens)
    }

    @Test
    fun aMergeThatFailsHalfWayAddsNothing() = runBlocking {
        val before = stored()
        failAtTheEnd()

        val (result, summary) = restore(RestoreMode.MERGE)

        assertTrue("$result", result is BackupReadResult.NotRestored)
        assertEquals(context.getString(R.string.backup_import_failed), backupImportMessage(context, result, summary))
        assertEquals(before, stored())
        assertEquals(setOf("milk"), settings.getSettings().allergens)
    }

    @Test
    fun everyOtherOutcomeKeepsItsOwnMessage() {
        fun message(result: BackupReadResult, summary: RestoreSummary = RestoreSummary()) =
            backupImportMessage(context, result, summary)
        val read = BackupReadResult.Success(BackupDocument())

        assertEquals(context.getString(R.string.backup_import_malformed), message(BackupReadResult.Malformed))
        assertEquals(context.getString(R.string.backup_import_unsupported), message(BackupReadResult.UnsupportedVersion(99)))
        assertEquals(context.getString(R.string.backup_import_empty), message(read))
        assertEquals(
            context.resources.getQuantityString(R.plurals.backup_import_success, 2, 2),
            message(read, RestoreSummary(itemsRestored = 2))
        )
    }

    @Test
    fun aReplaceLeavesExactlyTheBackup() = runBlocking {
        val (result, summary) = restore(RestoreMode.REPLACE)

        assertTrue("$result", result is BackupReadResult.Success)
        assertEquals(2, summary.itemsRestored)
        val after = stored()
        assertEquals(setOf("a=Cod", "c=Eel"), after["items"])
        assertEquals(setOf("Tea"), after["shopping"])
        assertEquals(setOf("default", "bakery"), after["sections"])
        assertEquals(setOf("Eel"), after["products"])
        assertEquals(setOf("Cod", "Eel"), after["names"])
        assertEquals(setOf("Oil"), after["staples"])
        assertEquals(9, settings.getSettings().expiringSoonDays)
    }

    /** The rows and the category preferences change in one commit, so a collector may pair the old
     *  rows with the new preferences: that must not register the old rows' categories again.
     *  Repeated, because it is a race. */
    @Test
    fun aReplaceDoesNotBringTheOldCategoriesBack() = runBlocking {
        val shopping = RoomShoppingListRepository(db.shoppingListDao())
        val categories = RoomCategoryPreferenceRepository(db.categoryPreferenceDao())
        repeat(15) { round ->
            RoomPantryRepository(db.pantryDao()).saveItem(item("old", "Old").copy(category = "Old item"))
            shopping.addEntry(entry("old", "Old").copy(category = "Old entry"))
            withTimeout(TIMEOUT) {
                holder.uiState.first { state ->
                    state.categoryPreferences.map { it.originName }.containsAll(listOf("Old item", "Old entry"))
                }
            }

            restore(RestoreMode.REPLACE)
            withTimeout(TIMEOUT) { holder.uiState.first { state -> state.items.none { it.id == "old" } } }
            delay(200)

            val origins = categories.getPreferencesFlow().first().map { it.originName }.toSet()
            assertEquals("round $round", emptySet<String>(), origins intersect setOf("Old item", "Old entry"))
        }
    }

    @Test
    fun aMergeKeepsWhatIsThere() = runBlocking {
        val (_, summary) = restore(RestoreMode.MERGE)

        assertEquals(1, summary.itemsRestored)
        val after = stored()
        assertEquals(setOf("a=Milk", "b=Kefir", "c=Eel"), after["items"])
        assertEquals(setOf("Bread", "Tea"), after["shopping"])
    }

    @Test
    fun writersAndCollectorsRunningBesideARestoreDontBlockIt() = runBlocking {
        val shopping = RoomShoppingListRepository(db.shoppingListDao())
        val writers = List(4) { w ->
            scope.launch { repeat(25) { shopping.addEntry(entry("w$w-$it", "Writer $w $it")) } }
        }
        repeat(5) {
            assertTrue(restore(RestoreMode.REPLACE).first is BackupReadResult.Success)
            assertTrue(restore(RestoreMode.MERGE).first is BackupReadResult.Success)
        }
        withTimeout(TIMEOUT) {
            writers.forEach { it.join() }
            holder.uiState.first { state -> state.items.map { it.id }.toSet() == setOf("a", "c") }
        }
        assertEquals(setOf("a=Cod", "c=Eel"), stored()["items"])
    }

    private companion object {
        const val TIMEOUT = 30_000L
    }
}
