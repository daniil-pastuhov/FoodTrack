package com.foodtracker.android.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidSettingsRepositoryTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = context.getSharedPreferences("foodtracker_settings", Context.MODE_PRIVATE)

    @Before
    fun clear() {
        prefs.edit().clear().commit()
    }

    @Test
    fun settingsStoredBeforeGroceryOrderingStillLoad() {
        // As written by 2.5.0: no grocery keys. Everything else must survive, the choice reads as none.
        prefs.edit().putString(
            "app_settings",
            """{"expiringSoonDays":6,"storageLocations":["Fridge","Garage"],"defaultStorageLocation":"Garage",""" +
                """"theme":"DARK","onboardingCompleted":true}"""
        ).commit()

        val settings = AndroidSettingsRepository(context).getSettings()

        assertEquals(6, settings.expiringSoonDays)
        assertEquals(listOf("Fridge", "Garage"), settings.storageLocations)
        assertEquals("Garage", settings.defaultStorageLocation)
        assertTrue(settings.onboardingCompleted)
        assertNull(settings.groceryCountryCode)
        assertNull(settings.groceryProviderId)
    }

    @Test
    fun theGroceryChoiceSurvivesANewInstance() {
        val repository = AndroidSettingsRepository(context)
        repository.saveSettings(repository.getSettings().copy(groceryCountryCode = "NO", groceryProviderId = "oda_no"))

        val reloaded = AndroidSettingsRepository(context).getSettings()

        assertEquals("NO", reloaded.groceryCountryCode)
        assertEquals("oda_no", reloaded.groceryProviderId)
    }
}
