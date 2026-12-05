package com.foodtracker.android.notification

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationManagerCompat

/**
 * Clears, once, what the shop reminders left on a phone that used them. That feature (a
 * geofence around each saved shop that posted the shopping list) was in 2.2.4 and older, and
 * went with its location permissions.
 *
 * Google Play services keeps geofences across an app update and fires them through the
 * PendingIntent they were registered with. Cancelling that PendingIntent needs no permission and
 * no location library: nothing can be delivered through it any more (Play services drops a
 * registration whose PendingIntent is cancelled), and the receiver it named is gone anyway. The
 * update also takes away the location grant, since the app no longer declares it. The rest is
 * tidying: a reminder still in the notification shade, the reminders' channel in system settings
 * and their rate-limit file.
 *
 * Runs from [com.foodtracker.android.FoodTrackerApp.onCreate], which an update reaches before the
 * app is opened (MY_PACKAGE_REPLACED starts the process for [ReminderRestoreReceiver]).
 */
object RetiredStoreReminders {

    /** As the old StoreGeofenceManager made its PendingIntent: same target, request code and flags. */
    internal const val GEOFENCE_RECEIVER = "com.foodtracker.android.location.StoreGeofenceReceiver"
    internal const val GEOFENCE_REQUEST_CODE = -2000
    internal const val CHANNEL_ID = "foodtracker_store_channel"
    internal const val NOTIFICATION_ID = -2000
    internal const val PREFS_NAME = "foodtracker_store_reminders"

    private const val DONE_PREFS = "foodtracker_settings"
    private const val KEY_DONE = "retired_store_reminders_cleared"

    fun clearOnce(context: Context) {
        val prefs = context.getSharedPreferences(DONE_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DONE, false)) return
        clear(context)
        prefs.edit().putBoolean(KEY_DONE, true).apply()
    }

    internal fun clear(context: Context) {
        geofenceIntent(context, PendingIntent.FLAG_NO_CREATE)?.cancel()
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getSystemService(NotificationManager::class.java)?.deleteNotificationChannel(CHANNEL_ID)
        }
        context.deleteSharedPreferences(PREFS_NAME)
    }

    /** The old version's geofence PendingIntent; [extraFlags] FLAG_NO_CREATE only looks it up. */
    internal fun geofenceIntent(context: Context, extraFlags: Int): PendingIntent? =
        PendingIntent.getBroadcast(
            context,
            GEOFENCE_REQUEST_CODE,
            Intent().setClassName(context.packageName, GEOFENCE_RECEIVER),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE or extraFlags
        )
}
