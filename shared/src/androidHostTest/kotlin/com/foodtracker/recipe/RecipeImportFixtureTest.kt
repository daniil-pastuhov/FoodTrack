package com.foodtracker.recipe

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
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
import kotlin.test.fail

/**
 * "Import from photos"'s rules against the shared table, shared/src/androidHostTest/fixtures/
 * recipe_import.json: which reader leads, the entry row, the reply's fields, failures, the batch,
 * preparing a photo, the language guess and the phone's read. The iOS port runs the same table.
 */
class RecipeImportFixtureTest {

    private val root: JsonObject by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        var file: File? = null
        while (dir != null && file == null) {
            file = listOf("shared/src/androidHostTest/fixtures/recipe_import.json", "src/androidHostTest/fixtures/recipe_import.json")
                .map { File(dir, it) }.firstOrNull { it.isFile }
            dir = dir.parentFile
        }
        Json.parseToJsonElement((file ?: fail("recipe_import.json not found")).readText()).jsonObject
    }

    private fun cases(key: String) = root.getValue(key).jsonArray.map { it.jsonObject }
    private fun JsonObject.opt(key: String): JsonElement? = this[key]?.takeUnless { it is JsonNull }
    private fun JsonObject.str(key: String): String? = opt(key)?.jsonPrimitive?.content
    private fun JsonObject.strings(key: String): List<String> = getValue(key).jsonArray.map { it.jsonPrimitive.content }
    private fun JsonObject.ints(key: String): List<Int> = getValue(key).jsonArray.map { it.jsonPrimitive.int }
    private fun JsonObject.flag(key: String): Boolean = getValue(key).jsonPrimitive.boolean
    private fun JsonObject.terms(): ImportTerms? = opt("cost")?.jsonPrimitive?.intOrNull?.let { ImportTerms(DEFAULT_MAX_IMPORT_IMAGES, it) }

    @Test
    fun importActions() = cases("importActions").forEachIndexed { i, o ->
        val actions = importActions(
            paidAvailable = o.flag("paid"),
            terms = o.terms(),
            balance = o.getValue("balance").jsonPrimitive.int,
            issue = o.str("issue")?.let(ServerIssue::valueOf),
            deviceReady = o.flag("device"),
            canBuy = o.flag("canBuy")
        )
        assertEquals(o.str("primary"), actions.primary?.name, "case $i primary")
        assertEquals(o.strings("secondary"), actions.secondary.map { it.name }, "case $i secondary")
        assertEquals(o.flag("tooFew"), actions.tooFew, "case $i tooFew")
    }

    @Test
    fun importEntry() = cases("importEntry").forEachIndexed { i, o ->
        assertEquals(o.str("out"), importEntry(o.flag("paid"), o.terms(), o.flag("device")).name, "case $i")
    }

    @Test
    fun maxImportImages() = cases("maxImportImages").forEach { o ->
        assertEquals(o.opt("out")?.jsonPrimitive?.int, maxImportImagesOf(o.opt("in")), "undefined")
    }

    @Test
    fun unreadImages() = cases("unreadImages").forEach { o ->
        assertEquals(o.ints("out"), unreadImagesOf(o.opt("in"), o.getValue("photos").jsonPrimitive.int), "undefined")
    }

    @Test
    fun problemOfReply() = cases("problemOfReply").forEach { o ->
        val problem = importProblemOfReply(o.str("reason"), o.ints("unread"), o.flag("charged"), o.getValue("cost").jsonPrimitive.int)
        assertEquals(ImportProblem(ImportFailure.valueOf(o.str("failure")!!), o.ints("unreadPhotos"), o.getValue("taken").jsonPrimitive.int), problem, o.str("reason"))
    }

    @Test
    fun batch() = cases("batch").forEachIndexed { i, o ->
        val photos = o.strings("photos")
        val out = when (o.str("op")) {
            "add" -> ImportBatch.add(photos, o.strings("added"), o.getValue("cap").jsonPrimitive.int)
            "remove" -> ImportBatch.remove(photos, o.getValue("index").jsonPrimitive.int)
            "moveUp" -> ImportBatch.moveUp(photos, o.getValue("index").jsonPrimitive.int)
            "moveDown" -> ImportBatch.moveDown(photos, o.getValue("index").jsonPrimitive.int)
            else -> fail("unknown op")
        }
        assertEquals(o.strings("out"), out, "case $i")
    }

    @Test
    fun scaledSize() = cases("scaledSize").forEach { o ->
        val (w, h) = importScaledSize(o.getValue("width").jsonPrimitive.int, o.getValue("height").jsonPrimitive.int)
        assertEquals(o.ints("out"), listOf(w, h))
    }

    @Test
    fun photoBudget() = cases("photoBudget").forEach { o ->
        assertEquals(o.getValue("out").jsonPrimitive.int, importPhotoBudget(o.getValue("cap").jsonPrimitive.int))
    }

    @Test
    fun guessLanguage() = cases("guessLanguage").forEach { o ->
        assertEquals(o.str("out"), guessTextLanguage(o.str("text")!!), o.str("text"))
    }

    @Test
    fun deviceReadsLanguage() = cases("deviceReadsLanguage").forEachIndexed { i, o ->
        val supports = o.strings("supports").toSet()
        assertEquals(o.flag("out"), importDeviceReadsLanguage(o.str("language"), o.str("recipeLanguage")!!, o.flag("translate")) { it in supports }, "case $i")
    }

    @Test
    fun parseRead() = cases("parseRead").forEachIndexed { i, o ->
        val photos = o.getValue("photos").jsonPrimitive.int
        val recipe = parseImportReadReply(o.str("reply")!!, o.str("text")!!, photos)
        val title = o.str("title")
        if (title == null) {
            assertNull(recipe, "case $i")
        } else {
            assertNotNull(recipe, "case $i")
            assertEquals(title, recipe.title)
            assertEquals(o.getValue("ingredients").jsonPrimitive.int, recipe.ingredients.size)
            assertEquals(o.getValue("steps").jsonPrimitive.int, recipe.steps.size)
            assertEquals(RecipeSource.IMPORTED, recipe.source)
            assertEquals(ImportedFrom(photos = photos, onDevice = true), recipe.imported)
        }
    }

    /** With "text" the import after Edit: the person's own text, laid out when it also has "ingredients". */
    @Test
    fun allergenMatches() = cases("allergenMatches").forEach { o ->
        fun names(key: String) = if (key in o) o.strings(key) else emptyList()
        val rows = Recipe("Pie", ingredients = names("ingredients").map { RecipeIngredient(name = it) }, steps = listOf("Bake."))
        val recipe = o.str("text")?.let { text ->
            ownRecipeOf("Pie", null, text, OwnIngredientEdits(names("removed"), names("added")), rows.takeIf { "ingredients" in o })
        } ?: rows
        assertEquals(o.strings("out"), importAllergenMatches(recipe, o.strings("allergens")), o.str("about"))
    }
}
