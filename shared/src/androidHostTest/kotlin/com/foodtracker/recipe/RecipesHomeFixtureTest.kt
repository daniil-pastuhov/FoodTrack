package com.foodtracker.recipe

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * The Recipes screen's rules against the shared table, shared/src/androidHostTest/fixtures/
 * recipes_home.json: name folding and matching, the ingredient finder, the editor's removals and
 * additions, suggestions and their order, search, and the wish's trimming and counter. iOS runs the
 * same table against its hand port.
 */
class RecipesHomeFixtureTest {

    private val root: JsonObject by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        var file: File? = null
        while (dir != null && file == null) {
            file = listOf("shared/src/androidHostTest/fixtures/recipes_home.json", "src/androidHostTest/fixtures/recipes_home.json")
                .map { File(dir, it) }.firstOrNull { it.isFile }
            dir = dir.parentFile
        }
        Json.parseToJsonElement((file ?: fail("recipes_home.json not found")).readText()).jsonObject
    }

    private fun JsonElement.str(): String = jsonPrimitive.content
    private fun JsonElement.strings(): List<String> = jsonArray.map { it.str() }
    private fun JsonObject.opt(key: String): JsonElement? = this[key]?.takeUnless { it is JsonNull }

    @Test
    fun fold() {
        root.getValue("fold").jsonArray.forEach { case ->
            val o = case.jsonObject
            assertEquals(o.getValue("out").str(), foldName(o.getValue("in").str()), o.getValue("in").str())
        }
    }

    @Test
    fun namesMatch() {
        root.getValue("namesMatch").jsonArray.forEach { case ->
            val o = case.jsonObject
            val ingredient = o.getValue("ingredient").str()
            val item = o.getValue("item").str()
            assertEquals(o.getValue("match").jsonPrimitive.boolean, namesMatch(ingredient, item), "$ingredient ~ $item")
        }
    }

    @Test
    fun findIngredients() {
        root.getValue("findIngredients").jsonArray.forEach { case ->
            val o = case.jsonObject
            assertEquals(o.getValue("found").strings(), findOwnIngredients(o.getValue("text").str()), o.getValue("name").str())
        }
    }

    @Test
    fun ownEdits() {
        root.getValue("ownEdits").jsonArray.forEachIndexed { index, case ->
            val o = case.jsonObject
            val text = o.getValue("text").str()
            var edits = OwnIngredientEdits()
            o.getValue("steps").jsonArray.forEach { step ->
                val (op, name) = step.strings()
                edits = if (op == "remove") edits.remove(name) else edits.add(name, findOwnIngredients(text))
            }
            val finalText = o.opt("laterText")?.str() ?: text
            assertEquals(o.getValue("ingredients").strings(), edits.ingredients(finalText), "case $index")
        }
    }

    private fun savedOf(o: JsonObject): SavedRecipe {
        val id = o.getValue("id").str()
        val at = o.opt("createdAt")?.jsonPrimitive?.long ?: 0L
        val favorite = o.opt("favorite")?.jsonPrimitive?.booleanOrNull ?: false
        if (o.opt("menu")?.jsonPrimitive?.booleanOrNull == true) {
            return SavedRecipe.of(id, o.getValue("title").str(), Menu(emptyList()), at).copy(favorite = favorite)
        }
        val own = o.opt("own")?.jsonObject
        val recipe = if (own != null) {
            Recipe(title = o.getValue("title").str(), source = RecipeSource.OWN, own = OwnRecipeText(own.getValue("text").str(), own.getValue("ingredients").strings()))
        } else {
            Recipe(
                title = o.getValue("title").str(),
                steps = listOf("a"),
                ingredients = o.getValue("ingredients").jsonArray.map { i ->
                    val io = i.jsonObject
                    val name = io.getValue("name").str()
                    RecipeIngredient(name = name, stapleName = if (io.opt("staple")?.jsonPrimitive?.boolean == true) name else null)
                }
            )
        }
        return SavedRecipe.of(id, recipe, at).copy(favorite = favorite)
    }

    @Test
    fun suggestions() {
        val s = root.getValue("suggestions").jsonObject
        val items = s.getValue("items").jsonArray.map { val o = it.jsonObject; HomeItem(o.getValue("id").str(), o.getValue("name").str(), o.getValue("days").jsonPrimitive.int) }
        val saved = s.getValue("saved").jsonArray.map { savedOf(it.jsonObject) }
        val got = recipeSuggestions(saved, items, s.getValue("staples").strings())
        val expected = s.getValue("expected").jsonArray.map { val o = it.jsonObject; listOf(o.getValue("id").str(), o.getValue("matched").str(), o.getValue("total").str(), o.getValue("soonest").str()) }
        assertEquals(expected, got.map { listOf(it.saved.id, it.atHome.matched.toString(), it.atHome.total.toString(), it.atHome.soonest?.id ?: "") })
    }

    @Test
    fun search() {
        val s = root.getValue("search").jsonObject
        val saved = s.getValue("saved").jsonArray.map { savedOf(it.jsonObject) }
        s.getValue("cases").jsonArray.forEach { case ->
            val o = case.jsonObject
            assertEquals(o.getValue("ids").strings(), searchSaved(saved, o.getValue("query").str()).map { it.id }, o.getValue("query").str())
        }
    }

    private fun JsonObject.textOf(plain: String, repeat: String): String? =
        opt(plain)?.str() ?: (opt(repeat) as? JsonArray)?.let { r -> r[0].str().repeat(r[1].jsonPrimitive.int) }

    @Test
    fun wish() {
        root.getValue("wish").jsonArray.forEach { case ->
            val o = case.jsonObject
            val raw = o.textOf("raw", "rawRepeat")!!
            assertEquals(o.textOf("wire", "wireRepeat"), wireWish(raw), raw.take(20))
            assertEquals(o.opt("counter")?.str(), wishCounter(raw), raw.take(20))
        }
    }

    @Test
    fun wishServer() {
        root.getValue("wishServer").jsonArray.forEach { case ->
            val o = case.jsonObject
            val can = o.getValue("canWrite").jsonPrimitive.boolean
            val takes = o.getValue("takesWish").jsonPrimitive.boolean
            val ticks = o.getValue("hasTicks").jsonPrimitive.boolean
            val withoutItems = o.getValue("takesWithoutItems").jsonPrimitive.boolean
            assertEquals(o.getValue("offered").jsonPrimitive.boolean, wishServerOffered(can, takes, ticks, withoutItems), "$can $takes $ticks $withoutItems")
        }
    }

    @Test
    fun wishIdea() {
        root.getValue("wishIdea").jsonArray.forEach { case ->
            val o = case.jsonObject
            val seed = o.getValue("seed").jsonPrimitive.int
            val count = o.getValue("count").jsonPrimitive.int
            assertEquals(o.getValue("expected").jsonPrimitive.int, wishIdeaIndex(seed, count), "$seed $count")
        }
    }

    @Test
    fun ownMarks() {
        val s = root.getValue("ownMarks").jsonObject
        val items = s.getValue("items").strings().map { HomeItem(it, it, 0) }
        val staples = s.getValue("staples").strings()
        s.getValue("cases").jsonArray.forEach { case ->
            val o = case.jsonObject
            val name = o.getValue("name").str()
            assertEquals(o.getValue("atHome").jsonPrimitive.boolean, ownIngredientAtHome(name, items, staples), name)
        }
    }

    private fun pastPairs(list: List<PastDateItem>): List<String> = list.map { "${it.name} ${it.daysOver}" }
    private fun JsonElement.expectedPairs(): List<String> = jsonArray.map { p -> "${p.jsonArray[0].str()} ${p.jsonArray[1].jsonPrimitive.int}" }

    @Test
    fun livePastDate() {
        val s = root.getValue("livePastDate").jsonObject
        val items = s.getValue("items").jsonArray.map { val o = it.jsonObject; HomeItem(o.getValue("id").str(), o.getValue("name").str(), o.getValue("days").jsonPrimitive.int) }
        val staples = s.getValue("staples").strings()
        s.getValue("recipes").jsonArray.forEach { case ->
            val o = case.jsonObject
            val own = o.opt("own")?.jsonObject
            val base = if (own != null) {
                Recipe(title = "x", source = RecipeSource.OWN, own = OwnRecipeText(own.getValue("text").str(), own.getValue("ingredients").strings()))
            } else {
                Recipe(
                    title = "x",
                    steps = listOf("a"),
                    ingredients = o.getValue("ingredients").jsonArray.map { i ->
                        val io = i.jsonObject
                        val name = io.getValue("name").str()
                        RecipeIngredient(name = name, stapleName = if (io.opt("staple")?.jsonPrimitive?.boolean == true) name else null)
                    }
                )
            }
            val stored = o.opt("storedPastDate")?.jsonArray?.map { p -> PastDateItem(p.jsonArray[0].str(), p.jsonArray[1].jsonPrimitive.int) }.orEmpty()
            val recipe = base.copy(pastDate = stored)
            assertEquals(o.getValue("expected").expectedPairs(), pastPairs(recipe.withLivePastDate(items, staples).pastDate), o.getValue("name").str())
            assertEquals(stored, recipe.pastDate, "the stored warning is left as it was")
        }
        val m = s.getValue("menu").jsonObject
        val kinds = listOf(MenuCourseKind.MAIN, MenuCourseKind.STARTER, MenuCourseKind.DESSERT)
        val menu = Menu(
            m.getValue("days").jsonArray.mapIndexed { index, dishes ->
                MenuDay(
                    date = kotlinx.datetime.LocalDate(2026, 12, index + 1),
                    courses = dishes.jsonArray.mapIndexed { c, names ->
                        MenuCourse(kinds[c % 3], Recipe(title = "d$index$c", steps = listOf("a"), ingredients = names.strings().map { RecipeIngredient(name = it) }))
                    }
                )
            }
        )
        val live = menu.withLivePastDate(items, staples)
        assertEquals(m.getValue("expectedDays").jsonArray.map { it.expectedPairs() }, live.days.map { pastPairs(it.pastDateShare()) }, "menu days")
        assertEquals(m.getValue("expectedMenu").expectedPairs(), pastPairs(live.pastDate), "menu")
    }
}
