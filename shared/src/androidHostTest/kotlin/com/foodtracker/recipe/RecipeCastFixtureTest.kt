package com.foodtracker.recipe

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * "Show on the big screen"'s rules against the shared table, shared/src/androidHostTest/fixtures/
 * recipe_cast.json: what a recipe becomes on the big screen (pages, the ingredients beside a step
 * and on the first page, the person's own text as pages) and moving between pages. The iOS port
 * runs the same table (iosApp/RecipeConfigCheck/check.sh).
 */
class RecipeCastFixtureTest {

    private val root: JsonObject by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        var file: File? = null
        while (dir != null && file == null) {
            file = listOf("shared/src/androidHostTest/fixtures/recipe_cast.json", "src/androidHostTest/fixtures/recipe_cast.json")
                .map { File(dir, it) }.firstOrNull { it.isFile }
            dir = dir.parentFile
        }
        Json.parseToJsonElement((file ?: fail("recipe_cast.json not found")).readText()).jsonObject
    }

    private fun JsonObject.opt(key: String): JsonElement? = this[key]?.takeUnless { it is JsonNull }

    /** The table's placeholders for long texts, expanded as its comment says. */
    private fun expand(text: String): String = text
        .replace("LINE200A", "a".repeat(200))
        .replace("LINE200B", "b".repeat(200))
        .replace("LINE100", "c".repeat(100))
        .replace("SENT250", "x".repeat(249) + ".")
        .replace("SENT50", "y".repeat(49) + ".")
        .replace("WORDS500", List(100) { "lorem" }.joinToString(" "))
        .replace("WORD400", "w".repeat(400))

    private fun recipeOf(o: JsonObject): Recipe {
        val ingredients = when (val value = o.getValue("ingredients")) {
            is JsonArray -> value.map { it.jsonObject }.map {
                RecipeIngredient(
                    amount = it.getValue("amount").jsonPrimitive.content,
                    name = it.getValue("name").jsonPrimitive.content,
                    fromPantry = it.getValue("fromPantry").jsonPrimitive.boolean
                )
            }
            else -> List(value.jsonPrimitive.int) { RecipeIngredient(name = "Item ${it + 1}") }
        }
        val ownText = o.opt("ownText")?.jsonPrimitive?.content?.let(::expand)
        return Recipe(
            title = o.getValue("title").jsonPrimitive.content,
            ingredients = ingredients,
            steps = o.getValue("steps").jsonArray.map { expand(it.jsonPrimitive.content) },
            tip = o.opt("tip")?.jsonPrimitive?.content,
            source = if (ownText != null) RecipeSource.OWN else RecipeSource.SERVER,
            own = ownText?.let { OwnRecipeText(text = it, tidied = o.opt("tidied")?.jsonPrimitive?.booleanOrNull == true) }
        )
    }

    @Test
    fun limits() {
        val limits = root.getValue("limits").jsonObject
        assertEquals(CAST_SIDE_INGREDIENTS, limits.getValue("side").jsonPrimitive.int)
        assertEquals(CAST_OVERVIEW_INGREDIENTS, limits.getValue("overview").jsonPrimitive.int)
        assertEquals(CAST_PAGE_CHARS, limits.getValue("pageChars").jsonPrimitive.int)
    }

    @Test
    fun decks() = root.getValue("decks").jsonArray.map { it.jsonObject }.forEach { case ->
        val name = case.getValue("name").jsonPrimitive.content
        val deck = castDeckOf(recipeOf(case.getValue("recipe").jsonObject))
        val expect = case.opt("expect")?.jsonObject
        if (expect == null) {
            assertNull(deck, name)
            return@forEach
        }
        assertNotNull(deck, name)
        expect.opt("title")?.let { assertEquals(it.jsonPrimitive.content, deck.title, name) }
        expect.opt("ingredients")?.let { rows ->
            assertEquals(
                rows.jsonArray.map { row -> row.jsonArray.let { CastIngredient(it[0].jsonPrimitive.content, it[1].jsonPrimitive.content, it[2].jsonPrimitive.boolean) } },
                deck.ingredients,
                name
            )
        }
        expect.opt("steps")?.let { steps -> assertEquals(steps.jsonArray.map { expand(it.jsonPrimitive.content) }, deck.steps, name) }
        expect.opt("stepLengths")?.let { lengths -> assertEquals(lengths.jsonArray.map { it.jsonPrimitive.int }, deck.steps.map { it.length }, name) }
        if (expect.containsKey("tip")) assertEquals(expect.opt("tip")?.jsonPrimitive?.content, deck.tip, name)
        assertEquals(expect.getValue("pageCount").jsonPrimitive.int, deck.pageCount, name)
        assertEquals(expect.getValue("numbered").jsonPrimitive.boolean, deck.numbered, "$name numbered")
        expect.opt("side")?.jsonArray?.let { assertEquals(listOf(it[0].jsonPrimitive.int, it[1].jsonPrimitive.int), castSideIngredients(deck).let { s -> listOf(s.shown.size, s.more) }, "$name side") }
        expect.opt("overview")?.jsonArray?.let { assertEquals(listOf(it[0].jsonPrimitive.int, it[1].jsonPrimitive.int), castOverviewIngredients(deck).let { s -> listOf(s.shown.size, s.more) }, "$name overview") }
        deck.steps.forEach { assertTrue(it.length <= CAST_PAGE_CHARS || !deck.title.startsWith("Long"), "$name: a page over the limit") }
    }

    @Test
    fun navigation() = root.getValue("navigation").jsonArray.map { it.jsonObject }.forEach { case ->
        val deck = CastDeck("T", emptyList(), List(case.getValue("steps").jsonPrimitive.int) { "Step $it" }, null)
        val page = case.getValue("page").jsonPrimitive.int
        assertEquals(case.getValue("next").jsonPrimitive.int, castNextPage(page, deck), "next from $page")
        assertEquals(case.getValue("previous").jsonPrimitive.int, castPreviousPage(page, deck), "previous from $page")
        assertEquals(case.getValue("in").jsonPrimitive.int, castPageIn(page, deck), "in from $page")
    }
}
