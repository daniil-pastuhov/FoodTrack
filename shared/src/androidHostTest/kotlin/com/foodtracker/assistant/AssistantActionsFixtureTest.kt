package com.foodtracker.assistant

import com.foodtracker.model.MAX_ITEM_QUANTITY
import com.foodtracker.model.Staple
import com.foodtracker.util.DateUtils
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The assistant actions' rules against the shared table, shared/src/androidHostTest/fixtures/
 * assistant_actions.json: cleaning a said name, splitting a shopping request, finding a staple and
 * a pantry item, the new item's location, quantity and date. The iOS port runs the same table.
 */
class AssistantActionsFixtureTest {

    private val root: JsonObject by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        var file: File? = null
        while (dir != null && file == null) {
            file = listOf("shared/src/androidHostTest/fixtures/assistant_actions.json", "src/androidHostTest/fixtures/assistant_actions.json")
                .map { File(dir, it) }.firstOrNull { it.isFile }
            dir = dir.parentFile
        }
        Json.parseToJsonElement((file ?: fail("assistant_actions.json not found")).readText()).jsonObject
    }

    private val today: LocalDate get() = LocalDate.parse(root.str("today"))

    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonObject.strOrNull(key: String): String? = this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
    private fun JsonElement.strings() = jsonArray.map { it.jsonPrimitive.content }
    private fun cases(element: JsonElement) = element.jsonArray.map { it.jsonObject }.also { assertTrue(it.isNotEmpty()) }

    @Test
    fun constantsMatchTheTable() {
        val c = root.getValue("constants").jsonObject
        assertEquals(c.getValue("nameMax").jsonPrimitive.int, ASSISTANT_NAME_MAX)
        assertEquals(c.getValue("namesMax").jsonPrimitive.int, ASSISTANT_NAMES_MAX)
        assertEquals(c.getValue("defaultExpiryDays").jsonPrimitive.int, ASSISTANT_DEFAULT_EXPIRY_DAYS)
        assertEquals(c.getValue("maxQuantity").jsonPrimitive.int, MAX_ITEM_QUANTITY)
        assertEquals(c.getValue("plausibleYears").jsonPrimitive.int, DateUtils.MAX_PLAUSIBLE_EXPIRY_YEARS)
    }

    @Test
    fun names() {
        for (case in cases(root.getValue("names"))) {
            assertEquals(case.strOrNull("out"), assistantName(case.str("in")), case.str("name"))
        }
    }

    @Test
    fun shoppingNames() {
        for (case in cases(root.getValue("shoppingNames"))) {
            val out = case.getValue("out").jsonObject
            val expected = when (val kind = out.str("kind")) {
                "ok" -> AssistantNames.Ok(out.getValue("names").strings())
                "empty" -> AssistantNames.Empty
                "tooMany" -> AssistantNames.TooMany(out.getValue("count").jsonPrimitive.int)
                "tooLong" -> AssistantNames.TooLong(out.getValue("index").jsonPrimitive.int)
                else -> fail("unknown kind $kind")
            }
            assertEquals(expected, assistantShoppingNames(case.getValue("in").strings()), case.str("name"))
        }
    }

    private fun staple(o: JsonObject) =
        Staple(o.str("id"), o.str("name"), o.strOrNull("presetId"), o["addedAtEpochMillis"]?.jsonPrimitive?.long ?: 0L)

    @Test
    fun staples() {
        val section = root.getValue("staples").jsonObject
        for (case in cases(section.getValue("cases"))) {
            val name = case.str("name")
            val staples = (case["staples"] ?: section.getValue("staples")).jsonArray.map { staple(it.jsonObject) }
            val result = findStaple(case.str("said"), staples, case.getValue("shopping").strings(), case.str("language"))
            val out = case.getValue("out").jsonObject
            when (out.str("kind")) {
                "none" -> assertEquals(StapleMatch.None, result, name)
                "several" -> assertEquals(StapleMatch.Several(out.getValue("count").jsonPrimitive.int), result, name)
                "found" -> {
                    val found = result as? StapleMatch.Found ?: fail("$name: expected found, got $result")
                    assertEquals(out.str("id"), found.staple.id, name)
                    assertEquals(out.str("shown"), found.shownName, name)
                    assertEquals(out.getValue("alreadyOut").jsonPrimitive.boolean, found.alreadyOut, name)
                }
                else -> fail("$name: unknown kind")
            }
        }
    }

    private fun item(o: JsonObject) =
        AssistantItem(o.str("id"), o.str("name"), LocalDate.parse(o.str("expiry")), LocalDate.parse(o.str("added")))

    @Test
    fun items() {
        val section = root.getValue("items").jsonObject
        for (case in cases(section.getValue("cases"))) {
            val name = case.str("name")
            val items = (case["items"] ?: section.getValue("items")).jsonArray.map { item(it.jsonObject) }
            val result = findPantryItem(case.str("said"), items)
            val out = case.getValue("out").jsonObject
            when (out.str("kind")) {
                "none" -> assertEquals(ItemMatch.None, result, name)
                "several" -> assertEquals(ItemMatch.Several(out.getValue("names").jsonPrimitive.int), result, name)
                "found" -> assertEquals(out.str("id"), (result as? ItemMatch.Found ?: fail("$name: expected found, got $result")).item.id, name)
                else -> fail("$name: unknown kind")
            }
        }
    }

    @Test
    fun locations() {
        val section = root.getValue("locations").jsonObject
        val shown = section.getValue("shownNames").jsonObject.mapValues { it.value.jsonPrimitive.content }
        for (case in cases(section.getValue("cases"))) {
            val locations = (case["locations"] ?: section.getValue("locations")).strings()
            val fallback = case.strOrNull("fallback") ?: section.str("fallback")
            val out = case.getValue("out").jsonObject
            assertEquals(
                LocationChoice(out.str("location"), out.getValue("recognised").jsonPrimitive.boolean),
                assistantLocation(case.strOrNull("said"), locations, shown, fallback),
                case.str("name")
            )
        }
    }

    @Test
    fun newItem() {
        for (case in cases(root.getValue("newItem"))) {
            val day = case.strOrNull("today")?.let { LocalDate.parse(it) } ?: today
            val out = case.getValue("out").jsonObject
            val expected = when (val kind = out.str("kind")) {
                "ok" -> NewItemCheck.Ok(
                    out.getValue("quantity").jsonPrimitive.int,
                    LocalDate.parse(out.str("expiry")),
                    out.getValue("expiryAssumed").jsonPrimitive.boolean
                )
                "quantityOutOfRange" -> NewItemCheck.QuantityOutOfRange
                "dateImplausible" -> NewItemCheck.DateImplausible
                else -> fail("unknown kind $kind")
            }
            val expiry = case.strOrNull("expiry")?.let { LocalDate.parse(it) }
            assertEquals(expected, assistantNewItem(case.getValue("quantity").jsonPrimitive.int, expiry, day), case.str("name"))
        }
    }
}
