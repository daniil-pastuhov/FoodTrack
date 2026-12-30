package com.foodtracker.backup

import com.foodtracker.model.AppSettings
import com.foodtracker.model.CachedProduct
import com.foodtracker.model.CategoryPreference
import com.foodtracker.model.PantryItem
import com.foodtracker.model.ShoppingListEntry
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupSerializerTest {

    private val document = BackupDocument(
        exportedAtEpochMillis = 1_758_600_000_000L,
        items = listOf(
            PantryItem(
                id = "item-1",
                name = "Milk",
                brand = "Tine",
                barcode = "7038010000000",
                expiryDate = LocalDate(2026, 10, 1),
                addedDate = LocalDate(2026, 9, 23),
                storageLocation = "Fridge",
                category = "Dairy",
                quantity = 2,
                notes = "Top shelf",
                essential = true
            )
        ),
        shoppingList = listOf(
            ShoppingListEntry(id = "s-1", productName = "Bread", addedDate = LocalDate(2026, 9, 23))
        ),
        categoryPreferences = listOf(
            CategoryPreference("Dairy", "Meieri", sortOrder = 2.0, enabled = true, defaultShelfLifeDays = 10)
        ),
        products = listOf(
            CachedProduct("7038010000000", "Milk", "Tine", null, "Dairy", shelfLifeDays = 8)
        ),
        knownProductNames = listOf("Milk", "Bread"),
        settings = AppSettings(expiringSoonDays = 5)
    )

    @Test
    fun aDocumentRoundTripsThroughJsonUnchanged() {
        val decoded = BackupSerializer.decode(BackupSerializer.encode(document))
        assertEquals(document, assertIs<BackupReadResult.Success>(decoded).document)
    }

    @Test
    fun everyFieldSurvivesTheRoundTrip() {
        // A backup is the only copy of this data, so a field silently dropped by the format is
        // data loss rather than a cosmetic bug.
        val decoded = assertIs<BackupReadResult.Success>(
            BackupSerializer.decode(BackupSerializer.encode(document))
        ).document
        assertEquals("Top shelf", decoded.items.single().notes)
        assertEquals(2, decoded.items.single().quantity)
        assertEquals(10, decoded.categoryPreferences.single().defaultShelfLifeDays)
        assertEquals(8, decoded.products.single().shelfLifeDays)
        assertEquals(5, decoded.settings.expiringSoonDays)
        assertEquals(listOf("Milk", "Bread"), decoded.knownProductNames)
    }

    @Test
    fun anItemsAmountAndAProductsRememberedAmountSurviveAndOlderFilesReadNone() {
        val withAmounts = document.copy(
            items = document.items.map { it.copy(amount = "1 l") },
            products = document.products.map { it.copy(lastAmount = "") }
        )
        val json = BackupSerializer.encode(withAmounts)
        assertTrue(json.contains("\"amount\": \"1 l\""), json)
        val decoded = assertIs<BackupReadResult.Success>(BackupSerializer.decode(json)).document
        assertEquals("1 l", decoded.items.single().amount)
        assertEquals("", decoded.products.single().lastAmount, "a choice of none is kept as one")

        // A file from before amounts: no "amount", no "lastAmount".
        val older = BackupSerializer.encode(document).replace(Regex(""",\s*"(amount|lastAmount)": [^,\n]*"""), "")
        assertFalse(older.contains("mount\""), older)
        val read = assertIs<BackupReadResult.Success>(BackupSerializer.decode(older)).document
        assertNull(read.items.single().amount)
        assertNull(read.items.single().itemAmount)
        assertNull(read.products.single().lastAmount)
    }

    @Test
    fun defaultsAreWrittenOutRatherThanOmitted() {
        // The file is read by a different app version, possibly on the other platform, where an
        // absent field is indistinguishable from one deliberately set to its default.
        val json = BackupSerializer.encode(BackupDocument())
        assertTrue(json.contains("\"version\""), json)
        assertTrue(json.contains("\"settings\""), json)
    }

    @Test
    fun aMalformedFileIsReportedAsSuchRatherThanThrowing() {
        assertIs<BackupReadResult.Malformed>(BackupSerializer.decode("not json at all"))
        assertIs<BackupReadResult.Malformed>(BackupSerializer.decode(""))
        assertIs<BackupReadResult.Malformed>(BackupSerializer.decode("{\"items\": \"wrong type\"}"))
    }

    @Test
    fun jsonThatIsNotABackupIsMalformed() {
        // Every version of both apps has written "exportedAtEpochMillis"; without it the file is
        // someone else's, whatever else it holds.
        listOf(
            "{}",
            """{"hello":"world"}""",
            """{"version":1}""",
            """{"version":1,"items":[],"settings":{}}""",
            """{"exportedAtEpochMillis":null}""",
            """{"exportedAtEpochMillis":"yesterday"}""",
            "[]"
        ).forEach { assertIs<BackupReadResult.Malformed>(BackupSerializer.decode(it), it) }
    }

    @Test
    fun aBackupFromTheFirstVersionWithBackupsStillReads() {
        // The keys 1.2.1 wrote, and only those.
        val first = """{"version":1,"exportedAtEpochMillis":1758600000000,"items":[],"shoppingList":[],
            "categoryPreferences":[],"products":[],"knownProductNames":["Milk"],"settings":{"expiringSoonDays":5}}"""
        val decoded = assertIs<BackupReadResult.Success>(BackupSerializer.decode(first)).document
        assertEquals(listOf("Milk"), decoded.knownProductNames)
        assertEquals(5, decoded.settings.expiringSoonDays)
    }

    @Test
    fun aNewerBackupIsRefusedRatherThanPartiallyRead() {
        // Reading it with fields we don't understand would restore a subset and call it a
        // success, which is the one outcome worse than refusing.
        val future = BackupSerializer.encode(document.copy(version = BackupDocument.CURRENT_VERSION + 1))
        val result = assertIs<BackupReadResult.UnsupportedVersion>(BackupSerializer.decode(future))
        assertEquals(BackupDocument.CURRENT_VERSION + 1, result.version)
    }

    @Test
    fun unknownFieldsFromAnOlderOrSiblingVersionAreIgnored() {
        val withExtra = """{"version":1,"exportedAtEpochMillis":0,"somethingNew":42}"""
        assertIs<BackupReadResult.Success>(BackupSerializer.decode(withExtra))
    }

    @Test
    fun aBackupWrittenWithTheRemovedShopRemindersStillRestores() {
        // Version 1 files from 2.2.4 and older carry the shop reminders' settings (every file
        // has them, since defaults are written out). They are skipped; the rest is restored.
        val old = """{"version":1,"exportedAtEpochMillis":0,
            "items":[{"id":"i1","name":"Milk","expiryDate":"2026-10-01","addedDate":"2026-09-23"}],
            "shoppingList":[{"id":"s1","productName":"Bread","addedDate":"2026-09-23"}],
            "settings":{"expiringSoonDays":5,"onboardingCompleted":true,
                "stores":[{"id":"s1","label":"Rema","latitude":59.91,"longitude":10.75,"radiusMeters":150.0}],
                "storeRemindersEnabled":true}}"""

        val decoded = assertIs<BackupReadResult.Success>(BackupSerializer.decode(old)).document

        assertEquals("Milk", decoded.items.single().name)
        assertEquals("Bread", decoded.shoppingList.single().productName)
        assertEquals(5, decoded.settings.expiringSoonDays)
        assertTrue(decoded.settings.onboardingCompleted)
    }

    @Test
    fun emptinessIsDistinguishedFromBeingBroken() {
        assertTrue(BackupDocument().isEmpty)
        assertFalse(document.isEmpty)
        // An empty-but-valid backup is a real thing (a fresh install that exported immediately).
        val decoded = assertIs<BackupReadResult.Success>(
            BackupSerializer.decode(BackupSerializer.encode(BackupDocument()))
        )
        assertTrue(decoded.document.isEmpty)
    }

    @Test
    fun theSuggestedFileNameIsStamped() {
        assertEquals("foodtracker-backup-2026-09-23.json", BackupSerializer.suggestedFileName("2026-09-23"))
    }

    @Test
    fun aRestoreSummaryKnowsWhenNothingHappened() {
        assertTrue(RestoreSummary().isEmpty)
        assertFalse(RestoreSummary(itemsRestored = 1).isEmpty)
        assertFalse(RestoreSummary(sectionsRestored = 1).isEmpty)
        assertFalse(RestoreSummary(namesRestored = 1).isEmpty)
        // settingsRestored alone is not "something restored" - replacing settings with identical
        // ones would otherwise report success on an empty file.
        assertTrue(RestoreSummary(settingsRestored = true).isEmpty)
    }

    @Test
    fun staplesRoundTripAndAnUnknownPresetIsKeptAsItIs() {
        val withStaples = document.copy(
            staples = listOf(
                com.foodtracker.model.Staple("staple_1763300000000_123", "Salt", "salt", 1_763_300_000_000L),
                com.foodtracker.model.Staple("staple_2", "Smoked paprika", null, 1_763_300_100_000L),
                com.foodtracker.model.Staple("staple_3", "Truffle oil", "truffle_oil", 1_763_300_200_000L)
            )
        )
        val encoded = BackupSerializer.encode(withStaples)
        assertTrue(encoded.contains("\"staples\""), encoded)
        assertTrue(encoded.contains("\"presetId\": null"), "written out in full: $encoded")
        val decoded = assertIs<BackupReadResult.Success>(BackupSerializer.decode(encoded)).document
        assertEquals(withStaples.staples, decoded.staples)
        assertFalse(decoded.isEmpty)
        assertFalse(BackupDocument(staples = withStaples.staples).isEmpty, "staples alone are worth restoring")
    }

    @Test
    fun aBackupFromBeforeStaplesReadsAsNone() {
        val old = BackupSerializer.encode(document).replace(Regex(",\\s*\"staples\":\\s*\\[\\s*]"), "")
        assertFalse(old.contains("staples"), old)
        val decoded = assertIs<BackupReadResult.Success>(BackupSerializer.decode(old)).document
        assertEquals(emptyList(), decoded.staples)
    }

    @Test
    fun aStapleWithoutPresetIdReadsAsAnOwnEntry() {
        val raw = """{"version":1,"exportedAtEpochMillis":0,"staples":[{"id":"a","name":"Honey","addedAtEpochMillis":5}]}"""
        val decoded = assertIs<BackupReadResult.Success>(BackupSerializer.decode(raw)).document
        assertEquals(listOf(com.foodtracker.model.Staple("a", "Honey", null, 5)), decoded.staples)
    }

    @Test
    fun theChainsShoppedAtTravelInTheBackupAndOlderFilesHaveNone() {
        val withChains = BackupDocument(settings = AppSettings(groceryCountryCode = "NO", groceryChains = listOf("MENY_NO", "KIWI")))
        val decoded = assertIs<BackupReadResult.Success>(BackupSerializer.decode(BackupSerializer.encode(withChains))).document
        assertEquals(listOf("MENY_NO", "KIWI"), decoded.settings.groceryChains)

        val older = """{"version":1,"exportedAtEpochMillis":0,"settings":{"groceryCountryCode":"NO"}}"""
        val olderDecoded = assertIs<BackupReadResult.Success>(BackupSerializer.decode(older)).document
        assertEquals(null, olderDecoded.settings.groceryChains)
    }
}
