package com.foodtracker.grocery

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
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
 * "Where to buy it" ([planGroceries]) against the shared table, shared/src/androidHostTest/fixtures/
 * grocery_plan.json. The iOS port runs the same table (iosApp/GroceryCheck/check.sh).
 */
class GroceryPlanFixtureTest {

    private val root: JsonObject by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        var file: File? = null
        while (dir != null && file == null) {
            file = listOf("shared/src/androidHostTest/fixtures/grocery_plan.json", "src/androidHostTest/fixtures/grocery_plan.json")
                .map { File(dir, it) }.firstOrNull { it.isFile }
            dir = dir.parentFile
        }
        Json.parseToJsonElement((file ?: fail("grocery_plan.json not found")).readText()).jsonObject
    }

    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content
    private fun JsonElement.strings() = jsonArray.map { it.jsonPrimitive.content }
    private fun JsonElement.isNull() = this is JsonNull

    private fun headline(o: JsonObject) = GroceryHeadline(o.getValue("names").strings(), o.getValue("moreCount").jsonPrimitive.int)

    @Test
    fun ore() {
        val rows = root.getValue("ore").jsonArray.map { it.jsonObject }
        assertTrue(rows.isNotEmpty())
        for (row in rows) {
            val want = row.getValue("ore").takeUnless { it.isNull() }?.jsonPrimitive?.long
            assertEquals(want, groceryOre(row.getValue("nok").jsonPrimitive.double), "$row")
        }
        // Not in the table (JSON has no NaN or infinity).
        assertEquals(null, groceryOre(Double.NaN))
        assertEquals(null, groceryOre(Double.POSITIVE_INFINITY))
    }

    @Test
    fun plans() {
        val cases = root.getValue("cases").jsonArray.map { it.jsonObject }
        assertTrue(cases.size >= 12)
        for (case in cases) {
            val name = case.str("name")
            val items = case.getValue("items").jsonArray.map {
                val o = it.jsonObject
                GroceryPlanItem(
                    key = o.str("key"),
                    name = o.str("name"),
                    prices = o.getValue("prices").jsonObject.mapValues { (_, v) -> v.jsonPrimitive.double }
                )
            }
            val threshold = case["minExtraShopSavingNok"]?.jsonPrimitive?.double
            val request = GroceryPlanRequest(
                items = items,
                chains = case.getValue("chains").strings(),
                maxShops = case.getValue("maxShops").jsonPrimitive.int,
                minExtraShopSavingOre = threshold?.let { groceryOre(it)!! } ?: GROCERY_MIN_EXTRA_SHOP_SAVING_ORE
            )
            val plan = planGroceries(request)
            val expect = case.getValue("expect").jsonObject
            val names = items.associate { it.key to it.name }

            val groups = expect.getValue("groups").jsonArray.map { it.jsonObject }
            assertEquals(groups.map { it.str("chain") }, plan.groups.map { it.chain }, "$name chains")
            for ((want, got) in groups.zip(plan.groups)) {
                val l = "$name group ${got.chain}"
                val lines = want.getValue("items").jsonArray.map {
                    val o = it.jsonObject
                    GroceryPlanLine(o.str("key"), names.getValue(o.str("key")), o.getValue("priceOre").jsonPrimitive.long)
                }
                assertEquals(lines, got.items, "$l items")
                assertEquals(want.getValue("totalOre").jsonPrimitive.long, got.totalOre, "$l total")
                assertEquals(headline(want.getValue("headline").jsonObject), got.headline, "$l headline")
            }
            assertEquals(expect.getValue("notPriced").strings(), plan.notPriced.map { it.key }, "$name notPriced")
            assertEquals(plan.notPriced.map { names.getValue(it.key) }, plan.notPriced.map { it.name }, "$name notPriced names")
            assertEquals(headline(expect.getValue("notPricedHeadline").jsonObject), plan.notPricedHeadline, "$name notPriced headline")
            assertEquals(expect.getValue("totalOre").jsonPrimitive.long, plan.totalOre, "$name total")
            val saved = expect.getValue("saved")
            val wantSaved = if (saved.isNull()) null else saved.jsonObject.let {
                GrocerySaved(it.getValue("ore").jsonPrimitive.long, it.str("comparedWith"))
            }
            assertEquals(wantSaved, plan.saved, "$name saved")
        }
    }
}
