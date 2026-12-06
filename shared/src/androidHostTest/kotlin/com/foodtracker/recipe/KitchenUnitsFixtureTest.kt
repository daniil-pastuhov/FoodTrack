package com.foodtracker.recipe

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * "Other measures" against the shared table, shared/src/androidHostTest/fixtures/kitchen_units.json:
 * reading amounts, matching names to the density table, and what a tap offers in a region and
 * language. iOS runs the same table against its hand port (iosApp/RecipeConfigCheck/check.sh).
 */
class KitchenUnitsFixtureTest {

    private val root: JsonObject by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        var file: File? = null
        while (dir != null && file == null) {
            file = listOf("shared/src/androidHostTest/fixtures/kitchen_units.json", "src/androidHostTest/fixtures/kitchen_units.json")
                .map { File(dir, it) }.firstOrNull { it.isFile }
            dir = dir.parentFile
        }
        Json.parseToJsonElement((file ?: fail("kitchen_units.json not found")).readText()).jsonObject
    }

    private fun JsonElement.str(): String = jsonPrimitive.content
    private fun JsonObject.opt(key: String): JsonElement? = this[key]?.takeUnless { it is JsonNull }

    @Test
    fun generatedTableIsTheFixture() {
        val entries = root.getValue("densities").jsonArray.map { it.jsonObject }
        assertEquals(entries.map { it.getValue("id").str() }, KITCHEN_DENSITIES.map { it.id })
        entries.zip(KITCHEN_DENSITIES).forEach { (entry, density) ->
            assertEquals(entry.getValue("gramsPerMl").jsonPrimitive.double, density.gramsPerMl, density.id)
            assertEquals(entry.getValue("liquid").jsonPrimitive.boolean, density.liquid, density.id)
            val names = entry.getValue("names").jsonObject.entries.sortedBy { it.key }.flatMap { (_, v) -> v.jsonArray.map { it.str() } }
            assertEquals(names, density.names, density.id)
        }
        val ignored = root.getValue("ignoredWords").jsonObject.entries.sortedBy { it.key }.flatMap { (_, v) -> v.jsonArray.map { it.str() } }
        assertEquals(ignored, KITCHEN_IGNORED_WORDS)
    }

    @Test
    fun everyValueFollowsFromItsSource() {
        val portionMl = mapOf("cup" to 236.588, "tbsp" to 14.7868, "tsp" to 4.92892, "fl oz" to 29.5735)
        root.getValue("densities").jsonArray.map { it.jsonObject }.forEach { entry ->
            val source = entry.getValue("source").jsonObject
            val (amount, unit) = source.getValue("portion").str().split(" ", limit = 2)
            val expected = source.getValue("grams").jsonPrimitive.double / (amount.toDouble() * portionMl.getValue(unit))
            assertEquals(Math.round(expected * 10000) / 10000.0, entry.getValue("gramsPerMl").jsonPrimitive.double, entry.getValue("id").str())
            assertTrue(source.getValue("fdcId").jsonPrimitive.content.isNotEmpty())
        }
    }

    @Test
    fun everyNameIsOneFoodOnly() {
        val owner = mutableMapOf<String, String>()
        KITCHEN_DENSITIES.forEach { density ->
            density.names.forEach { name ->
                val key = kitchenNameKey(name)
                assertTrue(key.isNotEmpty(), density.id + ": '" + name + "' has no words")
                val other = owner.put(key, density.id)
                assertTrue(other == null || other == density.id, "'" + name + "' is both " + density.id + " and " + other)
            }
        }
    }

    @Test
    fun parse() {
        root.getValue("parse").jsonArray.forEach { case ->
            val o = case.jsonObject
            val text = o.getValue("in").str()
            val expected = o.opt("out")?.jsonObject
            val parsed = parseKitchenAmount(text)
            if (expected == null) {
                assertNull(parsed, text)
            } else {
                val actual = parsed ?: fail("'" + text + "' not read")
                assertEquals(expected.getValue("low").jsonPrimitive.double, actual.low, 1e-9, text)
                assertEquals(expected.opt("high")?.jsonPrimitive?.doubleOrNull, actual.high, text)
                assertEquals(expected.getValue("unit").str(), actual.unit.name, text)
            }
        }
    }

    @Test
    fun match() {
        root.getValue("match").jsonArray.forEach { case ->
            val o = case.jsonObject
            val name = o.getValue("name").str()
            assertEquals(o.opt("id")?.str(), kitchenDensityFor(name)?.id, name)
        }
    }

    @Test
    fun convert() {
        root.getValue("convert").jsonArray.forEach { case ->
            val o = case.jsonObject
            val label = listOf("amount", "name", "region", "language").joinToString(" / ") { o.getValue(it).str() }
            val actual = convertKitchenAmount(o.getValue("amount").str(), o.getValue("name").str(), KitchenUnitContext(o.opt("region")?.str(), o.getValue("language").str()))
            val expected = o.opt("out")?.jsonObject
            if (expected == null) {
                assertNull(actual, label)
                return@forEach
            }
            actual ?: fail(label + ": nothing offered")
            val rows = expected.getValue("rows").jsonArray.map { it.jsonObject }
            assertEquals(
                rows.map { listOf(it.getValue("unit").str(), it.getValue("text").str(), it.getValue("approximate").str(), it.getValue("byWeight").str(), it.opt("variant")?.str()) },
                actual.rows.map { listOf(it.unit.name, it.text, it.approximate.toString(), it.byWeight.toString(), it.variant?.name) },
                label
            )
            assertEquals(expected.opt("online")?.str(), actual.online?.name, label)
            assertEquals(expected.opt("density")?.str(), actual.density?.id, label)
            assertEquals(expected.opt("readAs")?.str(), actual.readAs?.name, label)
        }
    }
}
