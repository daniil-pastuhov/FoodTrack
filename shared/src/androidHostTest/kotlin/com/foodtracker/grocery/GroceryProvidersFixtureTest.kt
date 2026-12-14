package com.foodtracker.grocery

import com.foodtracker.model.ShoppingListEntry
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The grocery ordering rules against the shared table, shared/src/androidHostTest/fixtures/
 * grocery_providers.json: the provider registry, country and provider resolution, store search
 * links, product links by EAN, candidate ranking, NOK formatting and the order session's transitions. The iOS port runs
 * the same table (iosApp/GroceryCheck/check.sh).
 */
class GroceryProvidersFixtureTest {

    private val root: JsonObject by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        var file: File? = null
        while (dir != null && file == null) {
            file = listOf("shared/src/androidHostTest/fixtures/grocery_providers.json", "src/androidHostTest/fixtures/grocery_providers.json")
                .map { File(dir, it) }.firstOrNull { it.isFile }
            dir = dir.parentFile
        }
        Json.parseToJsonElement((file ?: fail("grocery_providers.json not found")).readText()).jsonObject
    }

    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.strOrNull(key: String): String? = this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
    private fun JsonObject.doubleOrNull(key: String): Double? = this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.double
    private fun JsonElement.strings() = jsonArray.map { it.jsonPrimitive.content }
    private fun cases(key: String) = root.getValue(key).jsonArray.map { it.jsonObject }.also { assertTrue(it.isNotEmpty(), key) }

    private fun candidate(o: JsonObject) = GroceryProductCandidate(
        id = o.str("id"),
        name = o.str("name"),
        brand = o.strOrNull("brand"),
        ean = o.strOrNull("ean"),
        imageUrl = o.strOrNull("imageUrl"),
        priceNok = o.doubleOrNull("priceNok"),
        unitPriceLabel = o.strOrNull("unitPriceLabel"),
        url = o.str("url")
    )

    private fun assertNok(expected: Double?, actual: Double?, label: String) {
        if (expected == null) {
            assertNull(actual, label)
        } else {
            assertNotNull(actual, label)
            assertTrue(abs(expected - actual) < 1e-9, "$label: expected $expected, got $actual")
        }
    }

    @Test
    fun registryMatchesTheTable() {
        val expected = cases("providers")
        assertEquals(expected.map { it.str("id") }, GroceryProviderRegistry.PROVIDERS.map { it.id })
        for ((row, provider) in expected.zip(GroceryProviderRegistry.PROVIDERS)) {
            assertEquals(row.str("countryCode"), provider.countryCode)
            assertEquals(row.str("displayName"), provider.displayName)
            assertEquals(row.str("kassalChainCode"), provider.kassalChainCode)
            assertEquals(row.str("baseUrl"), provider.baseUrl)
            assertEquals(row.str("searchUrlTemplate"), provider.searchUrlTemplate)
            assertEquals(row.strOrNull("productUrlTemplate"), provider.productUrlTemplate)
        }
    }

    @Test
    fun productUrls() {
        for (case in cases("productUrls")) {
            val provider = GroceryProviderRegistry.providerById(case.str("providerId")) ?: fail("no provider in $case")
            assertEquals(case.strOrNull("expected"), provider.productUrl(case.strOrNull("ean")), "$case")
        }
    }

    @Test
    fun countryResolution() {
        for (case in cases("countryResolution")) {
            val country = GroceryProviderRegistry.resolveCountry(case.strOrNull("saved"), case.strOrNull("device"))
            assertEquals(case.strOrNull("expectedCountry"), country?.code, "$case")
            assertEquals(case.strOrNull("expectedDefaultProvider"), country?.defaultProviderId, "$case")
        }
    }

    @Test
    fun providerResolution() {
        for (case in cases("providerResolution")) {
            val provider = GroceryProviderRegistry.resolveProvider(case.strOrNull("saved"), case.strOrNull("country"))
            assertEquals(case.strOrNull("expected"), provider?.id, "$case")
        }
    }

    @Test
    fun providersForCountry() {
        for (case in cases("providersForCountry")) {
            val ids = GroceryProviderRegistry.providersForCountry(case.strOrNull("country")).map { it.id }
            assertEquals(case.getValue("expected").strings(), ids, "$case")
        }
    }

    @Test
    fun searchUrls() {
        for (case in cases("searchUrls")) {
            val provider = GroceryProviderRegistry.providerById(case.str("providerId")) ?: fail("no provider in $case")
            assertEquals(case.str("expected"), provider.searchUrl(case.str("query")), "$case")
        }
    }

    @Test
    fun ranking() {
        for (case in cases("ranking")) {
            val ranked = rankGroceryCandidates(case.str("entryName"), case.getValue("candidates").jsonArray.map { candidate(it.jsonObject) })
            assertEquals(case.getValue("expectedOrder").strings(), ranked.map { it.id }, "$case")
        }
    }

    @Test
    fun formatNok() {
        for (case in cases("formatNok")) {
            val amount = case.getValue("amount").jsonPrimitive.double
            assertEquals(case.str("expected"), formatNok(amount, case.getValue("decimalComma").jsonPrimitive.boolean), "$case")
        }
    }

    @Test
    fun session() {
        for (case in cases("session")) {
            val name = case.str("name")
            val provider = GroceryProviderRegistry.providerById(case.str("providerId")) ?: fail("no provider in $name")
            val entries = case.getValue("entries").jsonArray.map {
                val e = it.jsonObject
                ShoppingListEntry(
                    id = e.str("id"),
                    productName = e.str("name"),
                    quantity = e.getValue("quantity").jsonPrimitive.int,
                    addedDate = LocalDate(2026, 12, 1)
                )
            }
            var session: GroceryOrderSession? = null
            for ((stepIndex, step) in case.getValue("steps").jsonArray.map { it.jsonObject }.withIndex()) {
                val op = step.str("op")
                val label = "$name, step $stepIndex ($op)"
                session = if (op == "create") {
                    GroceryOrderSession.create(entries, provider, case.getValue("catalogEnabled").jsonPrimitive.boolean)
                } else {
                    val current = session ?: fail("$label: no session yet")
                    val id = step.str("entryId")
                    when (op) {
                        "toggle" -> current.withToggled(id)
                        "open" -> current.withMarkedOpened(id)
                        "select" -> current.withCandidateSelected(id, step.getValue("index").jsonPrimitive.int)
                        "search" -> current.withSearching(id, step.str("query"))
                        "matched" -> current.withOutcome(id, GroceryMatchOutcome.Matched(step.getValue("candidates").jsonArray.map { candidate(it.jsonObject) }))
                        "fallback" -> current.withOutcome(id, GroceryMatchOutcome.SearchFallback(step.str("searchUrl")))
                        "offline" -> current.withOutcome(id, GroceryMatchOutcome.Offline)
                        "rateLimited" -> current.withOutcome(id, GroceryMatchOutcome.RateLimited)
                        else -> fail("$label: unknown op")
                    }
                }
                checkExpectations(session, step.getValue("expect").jsonObject, label)
            }
        }
    }

    private fun checkExpectations(session: GroceryOrderSession, expect: JsonObject, label: String) {
        expect["isMatching"]?.let { assertEquals(it.jsonPrimitive.boolean, session.isMatching, "$label isMatching") }
        expect["includedCount"]?.let { assertEquals(it.jsonPrimitive.int, session.includedCount, "$label includedCount") }
        expect["openedCount"]?.let { assertEquals(it.jsonPrimitive.int, session.openedCount, "$label openedCount") }
        if ("estimatedTotalNok" in expect) assertNok(expect.doubleOrNull("estimatedTotalNok"), session.estimatedTotalNok(), "$label total")
        if ("estimatedTotalText" in expect) {
            assertEquals(expect.strOrNull("estimatedTotalText"), session.estimatedTotalNok()?.let { formatNok(it) }, "$label total text")
        }
        expect["removable"]?.let { assertEquals(it.strings().toSet(), session.removableEntryIds(), "$label removable") }
        if ("nextUnopened" in expect) assertEquals(expect.strOrNull("nextUnopened"), session.nextUnopenedLine()?.entry?.id, "$label nextUnopened")
        val lines = expect["lines"]?.jsonArray?.map { it.jsonObject } ?: return
        if (lines.isEmpty()) assertTrue(session.lines.isEmpty(), "$label lines")
        for (want in lines) {
            val id = want.str("id")
            val line = session.lines.firstOrNull { it.entry.id == id } ?: fail("$label: no line $id")
            val l = "$label line $id"
            want["included"]?.let { assertEquals(it.jsonPrimitive.boolean, line.included, "$l included") }
            want["loading"]?.let { assertEquals(it.jsonPrimitive.boolean, line.isLoading, "$l loading") }
            want["opened"]?.let { assertEquals(it.jsonPrimitive.boolean, line.openedInStore, "$l opened") }
            if ("selected" in want) assertEquals(want.strOrNull("selected"), line.selectedCandidate?.id, "$l selected")
            want["candidateIds"]?.let { assertEquals(it.strings(), line.candidates.map { c -> c.id }, "$l candidates") }
            want["searchQuery"]?.let { assertEquals(it.jsonPrimitive.content, line.searchQuery, "$l searchQuery") }
            if ("lineEstimatedNok" in want) assertNok(want.doubleOrNull("lineEstimatedNok"), line.lineEstimatedNok, "$l estimate")
            want["openUrl"]?.let { assertEquals(it.jsonPrimitive.content, line.openUrl(session.provider), "$l openUrl") }
        }
    }
}
