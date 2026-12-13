package com.foodtracker.model

import com.foodtracker.recipe.promptItemName
import com.foodtracker.recipe.wireItemName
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
 * An item's amount against the shared table, shared/src/androidHostTest/fixtures/item_amount.json:
 * the number field, the canonical text, what is remembered, and the item's name as the recipe
 * server and the prompts get it. The iOS port runs the same table.
 */
class ItemAmountFixtureTest {

    private val root: JsonObject by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        var file: File? = null
        while (dir != null && file == null) {
            file = listOf("shared/src/androidHostTest/fixtures/item_amount.json", "src/androidHostTest/fixtures/item_amount.json")
                .map { File(dir, it) }.firstOrNull { it.isFile }
            dir = dir.parentFile
        }
        Json.parseToJsonElement((file ?: fail("item_amount.json not found")).readText()).jsonObject
    }

    private fun JsonObject.strOrNull(key: String): String? = this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
    private fun JsonObject.longOrNull(key: String): Long? = this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.long
    private fun cases(key: String) = root.getValue(key).jsonArray.map { it.jsonObject }.also { assertTrue(it.isNotEmpty()) }
    private fun amount(text: String?): ItemAmount? = text?.let { ItemAmount.parse(it) ?: fail("bad amount in the table: $it") }

    @Test
    fun constantsMatchTheTable() {
        val c = root.getValue("constants").jsonObject
        assertEquals(c.getValue("maxNumber").jsonPrimitive.int, MAX_AMOUNT_NUMBER)
        assertEquals(c.getValue("maxWholeDigits").jsonPrimitive.int, MAX_AMOUNT_WHOLE_DIGITS)
        assertEquals(c.getValue("maxDecimals").jsonPrimitive.int, MAX_AMOUNT_DECIMALS)
        assertEquals(c.getValue("units").jsonArray.map { it.jsonPrimitive.content }, AmountUnit.entries.map { it.code })
    }

    @Test
    fun numberInput() {
        for (case in cases("numberInput")) {
            val text = case.strOrNull("text")!!
            assertEquals(case.getValue("ok").jsonPrimitive.boolean, isAmountNumberInput(text), "typing \"$text\"")
        }
    }

    @Test
    fun parseNumber() {
        for (case in cases("parseNumber")) {
            val text = case.strOrNull("text")!!
            assertEquals(case.longOrNull("hundredths"), parseAmountNumber(text), "parsing \"$text\"")
        }
    }

    @Test
    fun format() {
        for (case in cases("format")) {
            val separator = case.strOrNull("separator")!!.single()
            assertEquals(case.strOrNull("text"), formatAmountNumber(case.longOrNull("hundredths")!!, separator))
        }
    }

    @Test
    fun canonical() {
        for (case in cases("canonical")) {
            val text = case.strOrNull("text")
            val parsed = ItemAmount.parse(text)
            val hundredths = case.longOrNull("hundredths")
            if (hundredths == null) {
                assertEquals(null, parsed, "reading \"$text\"")
            } else {
                assertEquals(ItemAmount(hundredths, AmountUnit.ofCode(case.strOrNull("unit"))!!), parsed, "reading \"$text\"")
                assertEquals(case.strOrNull("canonical"), parsed!!.canonical)
            }
        }
    }

    @Test
    fun remembered() {
        for (case in cases("remembered")) {
            assertEquals(
                amount(case.strOrNull("amount")),
                rememberedAmount(case.strOrNull("byBarcode"), case.strOrNull("byName")),
                case.toString()
            )
        }
    }

    @Test
    fun memoryText() {
        for (case in cases("memoryText")) {
            assertEquals(case.strOrNull("text"), amountMemoryText(amount(case.strOrNull("amount"))))
        }
    }

    @Test
    fun wireName() {
        for (case in cases("wireName")) {
            val name = case.strOrNull("name")!!
            assertEquals(case.strOrNull("wire"), wireItemName(name, amount(case.strOrNull("amount"))), "wire name of \"$name\"")
        }
    }

    @Test
    fun promptName() {
        for (case in cases("promptName")) {
            val name = case.strOrNull("name")!!
            assertEquals(case.strOrNull("prompt"), promptItemName(name, amount(case.strOrNull("amount"))))
        }
    }
}
