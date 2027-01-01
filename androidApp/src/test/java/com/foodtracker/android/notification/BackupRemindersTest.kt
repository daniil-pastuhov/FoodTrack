package com.foodtracker.android.notification

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.foodtracker.android.perf.FakeCategoryPreferenceRepository
import com.foodtracker.android.perf.FakeLocalProductRepository
import com.foodtracker.android.perf.FakePantryRepository
import com.foodtracker.android.perf.FakeProductNameRepository
import com.foodtracker.android.perf.FakeShoppingListRepository
import com.foodtracker.android.perf.FakeShoppingSectionRepository
import com.foodtracker.android.perf.FakeStapleRepository
import com.foodtracker.android.settings.AndroidSettingsRepository
import com.foodtracker.backup.BackupDocument
import com.foodtracker.backup.BackupReadResult
import com.foodtracker.backup.BackupSerializer
import com.foodtracker.backup.RestoreMode
import com.foodtracker.model.AppSettings
import com.foodtracker.model.NotificationSettings
import com.foodtracker.model.PantryItem
import com.foodtracker.repository.PantryRepository
import com.foodtracker.util.DateUtils
import com.foodtracker.viewmodel.PantryStateHolder
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** After an import exactly the pantry's items have their reminders: none of a replaced item's,
 *  and none fired at once for a reminder whose time has passed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupRemindersTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())

    private fun item(id: String, daysOut: Int) = PantryItem(
        id = id,
        name = "Item $id",
        expiryDate = LocalDate.fromEpochDays(DateUtils.today().toEpochDays() + daysOut),
        addedDate = DateUtils.today()
    )

    private fun backup(vararg items: PantryItem, settings: AppSettings = AppSettings()) =
        BackupSerializer.encode(BackupDocument(items = items.toList(), settings = settings))

    /** The ids with an alarm set, the digest's (which has no item) left out. */
    private fun reminders() = shadowOf(alarmManager).scheduledAlarms
        .mapNotNull { alarm ->
            shadowOf(alarm.operation).savedIntent.getStringExtra(ExpiryNotificationReceiver.EXTRA_ITEM_ID)
        }
        .sorted()

    @Before
    fun setUp() {
        shadowOf(alarmManager).scheduledAlarms.toList().forEach { alarm -> alarm.operation?.let(alarmManager::cancel) }
        AndroidSettingsRepository(context).saveSettings(AppSettings())
    }

    @After
    fun tearDown() = scope.cancel()

    private suspend fun import(pantry: PantryRepository, raw: String, mode: RestoreMode): BackupReadResult {
        val stateHolder = PantryStateHolder(
            repository = pantry,
            settingsRepository = AndroidSettingsRepository(context),
            shoppingListRepository = FakeShoppingListRepository(),
            productNameRepository = FakeProductNameRepository(),
            localProductRepository = FakeLocalProductRepository(),
            categoryPreferenceRepository = FakeCategoryPreferenceRepository(),
            shoppingSectionRepository = FakeShoppingSectionRepository(),
            stapleRepository = FakeStapleRepository(),
            uncategorizedLabel = "Other",
            coroutineScope = scope,
            // Never run: what the import needs must not wait for the state's derivation.
            computationContext = StandardTestDispatcher()
        )
        return restoreBackupWithReminders(context, stateHolder, pantry, raw, mode).first
    }

    @Test
    fun replaceSetsTheRestoredItemsRemindersAndCancelsTheReplacedOnes() = runTest {
        val kefir = item("kefir", daysOut = 5)
        NotificationHelper.scheduleNotification(context, kefir)
        assertEquals(listOf("kefir"), reminders())

        import(FakePantryRepository(listOf(kefir)), backup(item("cod", 6), item("eel", 4)), RestoreMode.REPLACE)
        assertEquals(listOf("cod", "eel"), reminders())
    }

    @Test
    fun mergeSetsTheAddedItemsRemindersAndKeepsTheRest() = runTest {
        val kefir = item("kefir", daysOut = 5)
        NotificationHelper.scheduleNotification(context, kefir)

        import(FakePantryRepository(listOf(kefir)), backup(item("eel", 4)), RestoreMode.MERGE)
        assertEquals(listOf("eel", "kefir"), reminders())
    }

    @Test
    fun aReminderWhoseTimeHasPassedIsNotFired() = runTest {
        val raw = backup(item("past", -3), item("today", 0), item("later", 9))
        import(FakePantryRepository(), raw, RestoreMode.REPLACE)
        assertEquals(listOf("later"), reminders())
    }

    @Test
    fun replaceUsesTheReminderTimeItRestored() = runTest {
        val settings = AppSettings(notifications = NotificationSettings(leadDays = 3, hour = 17, minute = 30))
        import(FakePantryRepository(), backup(item("eel", 9), settings = settings), RestoreMode.REPLACE)

        val alarm = shadowOf(alarmManager).scheduledAlarms.single {
            shadowOf(it.operation).savedIntent.hasExtra(ExpiryNotificationReceiver.EXTRA_ITEM_ID)
        }
        val at = Calendar.getInstance().apply { timeInMillis = alarm.triggerAtTime }
        val day = LocalDate(at.get(Calendar.YEAR), at.get(Calendar.MONTH) + 1, at.get(Calendar.DAY_OF_MONTH))
        assertEquals(DateUtils.today().toEpochDays() + 6, day.toEpochDays())
        assertEquals(17 to 30, at.get(Calendar.HOUR_OF_DAY) to at.get(Calendar.MINUTE))
    }

    @Test
    fun aRestoreThatFailsLeavesTheRemindersAlone() = runTest {
        val kefir = item("kefir", daysOut = 5)
        NotificationHelper.scheduleNotification(context, kefir)
        val full = object : PantryRepository by FakePantryRepository(listOf(kefir)) {
            override suspend fun saveItem(item: PantryItem) = throw IllegalStateException("disk full")
        }

        for (mode in RestoreMode.entries) {
            val result = import(full, backup(item("eel", 4)), mode)
            assertTrue("$mode: $result", result is BackupReadResult.NotRestored)
            assertEquals("$mode", listOf("kefir"), reminders())
        }
    }

    @Test
    fun aFileThatCantBeReadLeavesTheRemindersAlone() = runTest {
        val kefir = item("kefir", daysOut = 5)
        NotificationHelper.scheduleNotification(context, kefir)

        val result = import(FakePantryRepository(listOf(kefir)), "not a backup", RestoreMode.REPLACE)
        assertTrue(result is BackupReadResult.Malformed)
        assertEquals(listOf("kefir"), reminders())
    }
}
