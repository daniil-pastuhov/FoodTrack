package com.foodtracker.android.notification

import android.content.Context
import com.foodtracker.backup.BackupReadResult
import com.foodtracker.backup.RestoreMode
import com.foodtracker.backup.RestoreSummary
import com.foodtracker.repository.PantryRepository
import com.foodtracker.viewmodel.PantryStateHolder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * [PantryStateHolder.restoreBackup], then the reminders of the pantry it leaves: a replaced
 * item's are cancelled, and every item's still to come are set, as when the app opens (one whose
 * time has passed isn't fired now). Goes on when the caller's scope ends, as the restore does:
 * leaving the screen half-way must not keep the old reminders.
 */
internal suspend fun restoreBackupWithReminders(
    context: Context,
    stateHolder: PantryStateHolder,
    repository: PantryRepository,
    raw: String,
    mode: RestoreMode
): Pair<BackupReadResult, RestoreSummary> = withContext(NonCancellable + Dispatchers.IO) {
    val replaced = if (mode == RestoreMode.REPLACE) repository.getItemsFlow().first() else emptyList()
    val restored = CompletableDeferred<Pair<BackupReadResult, RestoreSummary>>()
    stateHolder.restoreBackup(raw, mode) { result, summary -> restored.complete(result to summary) }
    val outcome = restored.await()
    if (outcome.first is BackupReadResult.Success) {
        // Only when the restore did replace them.
        if (outcome.second.settingsRestored) replaced.forEach { NotificationHelper.cancelNotification(context, it.id) }
        NotificationHelper.restoreReminders(context, repository)
    }
    outcome
}
