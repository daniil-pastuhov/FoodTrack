package com.foodtracker.android

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShortcutActivityTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun handsTheShortcutToTheRunningAppWithoutClearingIt() {
        // As the launcher starts a static shortcut.
        val tap = Intent(context, ShortcutActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra(MainActivity.EXTRA_SHORTCUT, MainActivity.SHORTCUT_SCAN)
        val activity = Robolectric.buildActivity(ShortcutActivity::class.java, tap).create().get()

        val started = shadowOf(activity).nextStartedActivity
        assertEquals(ComponentName(context, MainActivity::class.java), started.component)
        assertEquals(MainActivity.SHORTCUT_SCAN, started.getStringExtra(MainActivity.EXTRA_SHORTCUT))
        assertEquals(0, started.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK)
        assertTrue(activity.isFinishing)
    }

    @Test
    fun everyShortcutGoesThroughIt() {
        val targets = mutableListOf<String?>()
        context.resources.getXml(R.xml.shortcuts).use { xml ->
            while (xml.next() != XmlPullParser.END_DOCUMENT) {
                if (xml.eventType == XmlPullParser.START_TAG && xml.name == "intent") {
                    targets += xml.getAttributeValue("http://schemas.android.com/apk/res/android", "targetClass")
                }
            }
        }
        assertEquals(List(3) { ShortcutActivity::class.java.name }, targets)
    }
}
