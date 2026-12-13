package com.foodtracker.model

import kotlin.test.Test
import kotlinx.serialization.json.Json
import kotlin.test.assertEquals

class AppSettingsTest {

    private val settings = AppSettings(
        storageLocations = listOf("Fridge", "Freezer", "Pantry"),
        defaultStorageLocation = "Pantry"
    )

    @Test
    fun testNewItemUsesTheRememberedLocation() {
        assertEquals("Freezer", settings.copy(lastUsedStorageLocation = "Freezer").storageLocationForNewItem())
    }

    @Test
    fun testNewItemFallsBackToTheDefaultWhenNothingIsRememberedYet() {
        assertEquals("Pantry", settings.storageLocationForNewItem())
    }

    @Test
    fun testNewItemIgnoresTheRememberedLocationWhenTheFeatureIsOff() {
        val off = settings.copy(rememberLastStorageLocation = false, lastUsedStorageLocation = "Freezer")
        assertEquals("Pantry", off.storageLocationForNewItem())
    }

    @Test
    fun testNewItemIgnoresARememberedLocationThatNoLongerExists() {
        assertEquals("Pantry", settings.copy(lastUsedStorageLocation = "Garage").storageLocationForNewItem())
    }

    @Test
    fun testSettingsSavedBeforeOnboardingExistedReadAsNotCompleted() {
        val saved = Json.decodeFromString<AppSettings>("""{"expiringSoonDays":5}""")

        assertEquals(5, saved.expiringSoonDays)
        assertEquals(false, saved.onboardingCompleted)
    }

    @Test
    fun testOnboardingCompletedSurvivesASerializationRoundTrip() {
        val done = settings.copy(onboardingCompleted = true)

        assertEquals(true, Json.decodeFromString<AppSettings>(Json.encodeToString(done)).onboardingCompleted)
    }

    @Test
    fun testSettingsSavedWithTheRemovedShopRemindersStillLoad() {
        // Settings are persisted as JSON in prefs, and an install that used the shop reminders
        // has their fields in it (2.2.4 and older). They must be skipped, never reset
        // the rest of the settings to defaults.
        val legacy = """{"expiringSoonDays":5,"defaultStorageLocation":"Fridge","onboardingCompleted":true,""" +
            """"stores":[{"id":"s1","label":"Rema","latitude":59.91,"longitude":10.75,"radiusMeters":150.0}],""" +
            """"storeRemindersEnabled":true}"""

        val decoded = AppSettingsJson.decodeFromString<AppSettings>(legacy)

        assertEquals(5, decoded.expiringSoonDays)
        assertEquals("Fridge", decoded.defaultStorageLocation)
        assertEquals(true, decoded.onboardingCompleted)
        assertEquals(false, "stores" in AppSettingsJson.encodeToString(decoded))
    }

    @Test
    fun testSettingsSavedBeforeGroceryOrderingLoadWithoutAChoice() {
        val legacy = """{"expiringSoonDays":4,"defaultStorageLocation":"Freezer","onboardingCompleted":true}"""

        val decoded = AppSettingsJson.decodeFromString<AppSettings>(legacy)

        assertEquals(4, decoded.expiringSoonDays)
        assertEquals("Freezer", decoded.defaultStorageLocation)
        assertEquals(null, decoded.groceryCountryCode)
        assertEquals(null, decoded.groceryProviderId)
        assertEquals(false, "grocery" in AppSettingsJson.encodeToString(decoded))
    }

    @Test
    fun testGroceryChoiceSurvivesASerializationRoundTrip() {
        val chosen = settings.copy(groceryCountryCode = "NO", groceryProviderId = "oda_no")

        val decoded = AppSettingsJson.decodeFromString<AppSettings>(AppSettingsJson.encodeToString(chosen))

        assertEquals("NO", decoded.groceryCountryCode)
        assertEquals("oda_no", decoded.groceryProviderId)
    }

    @Test
    fun testChainsShoppedAtKeepTheirOrderAndAreAbsentUntilChosen() {
        assertEquals(false, "groceryChains" in AppSettingsJson.encodeToString(settings))
        val chosen = settings.copy(groceryChains = listOf("JOKER_NO", "MENY_NO"))
        val decoded = AppSettingsJson.decodeFromString<AppSettings>(AppSettingsJson.encodeToString(chosen))
        assertEquals(listOf("JOKER_NO", "MENY_NO"), decoded.groceryChains)
    }
}
