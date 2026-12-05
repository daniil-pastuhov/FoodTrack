package com.foodtracker.android.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.foodtracker.android.settings.AndroidSettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A phone upgraded from a version with the shop reminders: their geofence PendingIntent,
 *  channel and files are cleared, and the settings they wrote still load. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RetiredStoreRemindersTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val notifications = context.getSystemService(NotificationManager::class.java)

    @Test
    fun theOldGeofenceIntentChannelAndFileAreCleared() {
        // What the old version left: its geofence PendingIntent, channel and rate-limit file.
        val old = RetiredStoreReminders.geofenceIntent(context, 0)
        assertNotNull(old)
        notifications.createNotificationChannel(
            NotificationChannel(RetiredStoreReminders.CHANNEL_ID, "Shopping reminders", NotificationManager.IMPORTANCE_DEFAULT)
        )
        context.getSharedPreferences(RetiredStoreReminders.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putLong("last_notified_millis", 1L).commit()

        RetiredStoreReminders.clear(context)

        assertNull(RetiredStoreReminders.geofenceIntent(context, PendingIntent.FLAG_NO_CREATE))
        assertNull(notifications.getNotificationChannel(RetiredStoreReminders.CHANNEL_ID))
        assertFalse(
            context.getSharedPreferences(RetiredStoreReminders.PREFS_NAME, Context.MODE_PRIVATE).contains("last_notified_millis")
        )
    }

    @Test
    fun clearingTwiceOrWithNothingLeftIsHarmless() {
        RetiredStoreReminders.clear(context)
        RetiredStoreReminders.clear(context)
        RetiredStoreReminders.clearOnce(context)
        assertNull(RetiredStoreReminders.geofenceIntent(context, PendingIntent.FLAG_NO_CREATE))
    }

    @Test
    fun settingsSavedWithShopsStillLoad() {
        // Written by the old version, shops and all: dropping the feature must not reset the rest.
        context.getSharedPreferences("foodtracker_settings", Context.MODE_PRIVATE).edit()
            .putString(
                "app_settings",
                """{"expiringSoonDays":5,"onboardingCompleted":true,""" +
                    """"stores":[{"id":"s1","label":"Rema","latitude":59.91,"longitude":10.75}],"storeRemindersEnabled":true}"""
            )
            .commit()

        val settings = AndroidSettingsRepository(context).getSettings()

        assertEquals(5, settings.expiringSoonDays)
        assertTrue(settings.onboardingCompleted)
    }
}
