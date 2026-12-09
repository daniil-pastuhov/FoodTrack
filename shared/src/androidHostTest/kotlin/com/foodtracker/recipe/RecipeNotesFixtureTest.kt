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
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Recipe notes' rules against the shared table, shared/src/androidHostTest/fixtures/recipe_notes.json:
 * the note's input rule, where "Adjust the recipe with this note" is offered, the prompt, the reply
 * guard, the changes "Check the result" shows, apply and undo. The iOS port runs the same table
 * (iosApp/RecipeConfigCheck/check.sh).
 */
class RecipeNotesFixtureTest {

    private val root: JsonObject by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        var file: File? = null
        while (dir != null && file == null) {
            file = listOf("shared/src/androidHostTest/fixtures/recipe_notes.json", "src/androidHostTest/fixtures/recipe_notes.json")
                .map { File(dir, it) }.firstOrNull { it.isFile }
            dir = dir.parentFile
        }
        Json.parseToJsonElement((file ?: fail("recipe_notes.json not found")).readText()).jsonObject
    }

    private fun list(key: String): List<JsonObject> = root.getValue(key).jsonArray.map { it.jsonObject }.also { assertTrue(it.isNotEmpty(), "$key has cases") }

    /** {{s*n}}: s repeated n times. */
    private fun expand(text: String): String = Regex("\\{\\{(.+?)\\*(\\d+)\\}\\}").replace(text) { it.groupValues[1].repeat(it.groupValues[2].toInt()) }

    private fun expand(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(element.mapValues { expand(it.value) })
        is JsonArray -> JsonArray(element.map { expand(it) })
        is JsonPrimitive -> if (element.isString) JsonPrimitive(expand(element.content)) else element
        else -> element
    }

    private fun JsonObject.opt(key: String): JsonElement? = this[key]?.takeUnless { it is JsonNull }

    private fun recipeOf(case: JsonObject): Recipe {
        val base = when (val r = case.getValue("recipe")) {
            is JsonPrimitive -> root.getValue("recipes").jsonObject.getValue(r.content).jsonObject
            else -> r.jsonObject
        }
        val with = case["with"]?.jsonObject ?: JsonObject(emptyMap())
        val json = expand(JsonObject(base + with)) as JsonObject
        val recipe = RecipeJson.decodeFromJsonElement(Recipe.serializer(), json)
        val pictures = case["stepPictures"]?.jsonArray?.map { it.jsonPrimitive.int } ?: emptyList()
        return recipe.copy(stepPictures = pictures.map { RecipeStepPicture(it, RecipePicture(recipeStepPictureFile(it), 96, 96)) })
    }

    private fun replyOf(case: JsonObject): String = expand(case.getValue("reply").jsonPrimitive.content)

    private fun ingredientOf(o: JsonObject) = RecipeIngredient(
        amount = expand(o.getValue("amount").jsonPrimitive.content),
        name = expand(o.getValue("name").jsonPrimitive.content),
        fromPantry = o.opt("fromPantry")?.jsonPrimitive?.boolean ?: false,
        pantryIndex = o.opt("pantryIndex")?.jsonPrimitive?.int,
        optionalIndex = o.opt("optionalIndex")?.jsonPrimitive?.int,
        staple = o.opt("staple")?.jsonPrimitive?.boolean ?: false,
        stapleIndex = o.opt("stapleIndex")?.jsonPrimitive?.int,
        stapleName = o.opt("stapleName")?.jsonPrimitive?.content
    )

    @Test
    fun noteInput() {
        for (case in list("noteInput")) {
            val raw = expand(case.getValue("raw").jsonPrimitive.content)
            val what = raw.take(30)
            assertEquals(case.getValue("inputPoints").jsonPrimitive.int, codePointCount(recipeNoteInput(raw)), "input: $what")
            assertEquals(case.opt("clean")?.jsonPrimitive?.content?.let(::expand), cleanRecipeNote(raw), "clean: $what")
            assertEquals(case.opt("counter")?.jsonPrimitive?.content, recipeNoteCounter(raw), "counter: $what")
        }
    }

    @Test
    fun offered() {
        val recipe = Recipe(title = "R")
        for (case in list("offered")) {
            val saved = when (case.getValue("kind").jsonPrimitive.content) {
                "recipe" -> SavedRecipe.of("a", recipe, 0)
                "menu" -> SavedRecipe.of("b", "Menu", Menu(days = emptyList()), 0)
                else -> null
            }
            assertEquals(case.getValue("expected").jsonPrimitive.boolean, recipeNotesOffered(saved), "offered: $case")
        }
    }

    @Test
    fun adjustOffered() {
        for (case in list("adjustOffered")) {
            assertEquals(
                case.getValue("expected").jsonPrimitive.boolean,
                noteAdjustOffered(recipeOf(case), case.getValue("ready").jsonPrimitive.boolean),
                "adjustOffered: ${case.getValue("name")}"
            )
        }
    }

    @Test
    fun servingsNote() {
        for (case in list("servingsNote")) {
            val note = case.getValue("note").jsonPrimitive.content
            assertEquals(case.getValue("expected").jsonPrimitive.boolean, noteAboutServings(note), "servingsNote: $note")
        }
    }

    @Test
    fun prompt() {
        for (case in list("prompt")) {
            val recipe = recipeOf(case)
            assertEquals(case.getValue("expectedJson").jsonPrimitive.content, noteAdjustRecipeJson(recipe), "recipe JSON: ${case.getValue("name")}")
            assertEquals(case.getValue("expected").jsonPrimitive.content, buildNoteAdjustPrompt(recipe, recipe.note.orEmpty()), "prompt: ${case.getValue("name")}")
        }
    }

    @Test
    fun replies() {
        for (case in list("replies")) {
            val name = case.getValue("name").jsonPrimitive.content
            val original = recipeOf(case)
            val result = checkNoteAdjustReply(replyOf(case), original, original.note.orEmpty())
            when (case.getValue("outcome").jsonPrimitive.content) {
                "refused" -> assertEquals(NoteAdjustReply.Refused, result, name)
                "unchanged" -> assertEquals(NoteAdjustReply.Unchanged, result, name)
                else -> {
                    val proposal = (result as? NoteAdjustReply.Changed)?.recipe ?: fail("$name: $result")
                    val expected = case.getValue("expected").jsonObject
                    assertEquals(expected.opt("title")?.jsonPrimitive?.content ?: original.title, proposal.title, "$name: title")
                    assertEquals(expected.getValue("servings").jsonPrimitive.int, proposal.servings, "$name: servings")
                    assertEquals(expected.getValue("minutes").jsonPrimitive.int, proposal.minutes, "$name: minutes")
                    assertEquals(expected.getValue("ingredients").jsonArray.map { ingredientOf(it.jsonObject) }, proposal.ingredients, "$name: ingredients")
                    assertEquals(expected.getValue("steps").jsonArray.map { expand(it.jsonPrimitive.content) }, proposal.steps, "$name: steps")
                    assertEquals(expected.opt("tip")?.jsonPrimitive?.content, proposal.tip, "$name: tip")
                    assertEquals(
                        expected.getValue("stepPictures").jsonArray.map { pair -> pair.jsonArray.let { it[0].jsonPrimitive.int to it[1].jsonPrimitive.int } },
                        proposal.stepPictures.map { it.picture.file.removePrefix("step-").removeSuffix(".jpg").toInt() to it.step },
                        "$name: stepPictures"
                    )
                    // Never anything else: the rest is the original's.
                    assertEquals(original.copy(ingredients = proposal.ingredients, steps = proposal.steps, tip = proposal.tip, servings = proposal.servings, minutes = proposal.minutes, stepPictures = proposal.stepPictures), proposal, "$name: the rest kept")
                }
            }
        }
    }

    private fun line(i: RecipeIngredient?) = listOf(i?.amount.orEmpty(), i?.name.orEmpty()).filter { it.isNotEmpty() }.joinToString(" ")

    @Test
    fun diff() {
        for (case in list("diff")) {
            val name = case.getValue("name").jsonPrimitive.content
            val original = recipeOf(case)
            val proposal = (checkNoteAdjustReply(replyOf(case), original, original.note.orEmpty()) as? NoteAdjustReply.Changed)?.recipe ?: fail("$name: not changed")
            val diff = noteAdjustDiff(original, proposal)
            fun kind(k: NoteDiffKind) = k.name.lowercase()
            assertEquals(
                case.getValue("ingredients").jsonArray.map { it.jsonPrimitive.content },
                diff.ingredients.map {
                    when (it.kind) {
                        NoteDiffKind.CHANGED -> "changed: ${line(it.before)} -> ${line(it.after)}"
                        NoteDiffKind.REMOVED -> "removed: ${line(it.before)}"
                        else -> "${kind(it.kind)}: ${line(it.after)}"
                    }
                },
                "$name: ingredients"
            )
            assertEquals(
                case.getValue("steps").jsonArray.map { it.jsonPrimitive.content },
                diff.steps.map {
                    when (it.kind) {
                        NoteDiffKind.CHANGED -> "changed: ${it.before} -> ${it.after}"
                        NoteDiffKind.REMOVED -> "removed: ${it.before}"
                        else -> "${kind(it.kind)}: ${it.after}"
                    }
                },
                "$name: steps"
            )
            fun ints(key: String) = case.opt(key)?.jsonArray?.let { it[0].jsonPrimitive.int to it[1].jsonPrimitive.int }
            assertEquals(ints("servings"), diff.servings, "$name: servings")
            assertEquals(ints("minutes"), diff.minutes, "$name: minutes")
            assertEquals(case.opt("tip")?.jsonArray?.let { it[0].jsonPrimitive.contentOrNullValue() to it[1].jsonPrimitive.contentOrNullValue() }, diff.tip, "$name: tip")
            assertEquals(case.getValue("changes").jsonPrimitive.int, diff.changeCount, "$name: changes")
        }
    }

    private fun JsonPrimitive.contentOrNullValue(): String? = if (this is JsonNull) null else content

    @Test
    fun applyAndUndo() {
        for (case in list("apply")) {
            val name = case.getValue("name").jsonPrimitive.content
            val original = recipeOf(case)
            val saved = SavedRecipe.of("s", original, 1L).copy(favorite = true)
            assertEquals(case.getValue("before").jsonObject.opt("reportableRequestId")?.jsonPrimitive?.content, saved.reportableRequestId, "$name: before")
            val proposal = (checkNoteAdjustReply(replyOf(case), original, original.note.orEmpty()) as? NoteAdjustReply.Changed)?.recipe ?: fail("$name: not changed")
            val applied = noteAdjustApplied(proposal)
            val after = saved.copy(recipe = applied)
            val expected = case.getValue("applied").jsonObject
            assertEquals(expected.getValue("title").jsonPrimitive.content, applied.title, "$name: title")
            assertEquals(expected.opt("note")?.jsonPrimitive?.content, applied.note, "$name: note")
            assertEquals(expected.getValue("adjustedOnDevice").jsonPrimitive.boolean, applied.adjustedOnDevice, "$name: adjusted")
            assertEquals(expected.opt("requestId")?.jsonPrimitive?.content, applied.requestId, "$name: requestId")
            assertEquals(expected.opt("reportableRequestId")?.jsonPrimitive?.content, after.reportableRequestId, "$name: reportable")
            assertEquals(expected.getValue("meal").jsonPrimitive.content, applied.meal?.name?.lowercase(), "$name: meal")
            assertEquals(expected.getValue("source").jsonPrimitive.content, applied.source.name.lowercase(), "$name: source")
            assertEquals(expected.getValue("picture").jsonPrimitive.boolean, applied.picture != null, "$name: picture")
            // Undo: the recipe and its note as they were, whatever photos the row has now.
            val photo = RecipePicture(recipePhotoFileName("abcdefgh"), 10, 10)
            assertEquals(original.copy(photos = listOf(photo)), noteAdjustUndone(applied.copy(photos = listOf(photo)), original), "$name: undo")
            // Nothing local survives an arrival.
            assertEquals(null, applied.copy(note = "x").withoutLocalFields().note, "$name: note stripped")
            assertEquals(false, applied.withoutLocalFields().adjustedOnDevice, "$name: adjusted stripped")
        }
    }
}
