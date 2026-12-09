package com.foodtracker.recipe

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Google Cast's wire (RecipeCastWire.kt, cast-receiver/PROTOCOL.md) against the table both
 * platforms run, shared/src/androidHostTest/fixtures/recipe_cast_wire.json: the deck, steps,
 * picture, page, stop and noPicture messages, the picture plan and order, the receiver's messages,
 * the JSON writer's exact characters and the code-point cut. The iOS port runs the same table, and
 * cast-receiver/test/receiver-core.test.mjs feeds its messages to the receiver.
 */
class RecipeCastWireFixtureTest {

    private val root: JsonObject by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        var file: File? = null
        while (dir != null && file == null) {
            file = listOf("shared/src/androidHostTest/fixtures/recipe_cast_wire.json", "src/androidHostTest/fixtures/recipe_cast_wire.json")
                .map { File(dir, it) }.firstOrNull { it.isFile }
            dir = dir.parentFile
        }
        Json.parseToJsonElement((file ?: fail("recipe_cast_wire.json not found")).readText()).jsonObject
    }

    private fun JsonObject.opt(key: String): JsonElement? = this[key]?.takeUnless { it is JsonNull }
    private fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content
    private fun JsonObject.num(key: String): Int = getValue(key).jsonPrimitive.int
    private fun parse(message: String): JsonElement = Json.parseToJsonElement(message)

    private fun recipeOf(o: JsonObject): Recipe {
        val ingredients = o.getValue("ingredients").jsonArray.map { it.jsonObject }.map {
            RecipeIngredient(amount = it.str("amount"), name = it.str("name"), fromPantry = it.getValue("fromPantry").jsonPrimitive.boolean)
        }
        val repeat = o.opt("stepsRepeat")?.jsonObject
        val steps = if (repeat != null) {
            List(repeat.num("count")) { repeat.str("prefix").replace("{n}", "${it + 1}") + repeat.str("unit").repeat(repeat.num("times")) }
        } else {
            o.getValue("steps").jsonArray.map { it.jsonPrimitive.content }
        }
        val ownText = o.opt("ownText")?.jsonPrimitive?.content
        return Recipe(
            title = o.str("title"),
            ingredients = ingredients,
            steps = steps,
            tip = o.opt("tip")?.jsonPrimitive?.content,
            source = if (ownText != null) RecipeSource.OWN else RecipeSource.SERVER,
            own = ownText?.let { OwnRecipeText(text = it, tidied = o.opt("tidied")?.jsonPrimitive?.booleanOrNull == true) }
        )
    }

    private fun textsOf(name: String): CastWireTexts {
        val t = root.getValue("texts").jsonObject.getValue(name).jsonObject
        return CastWireTexts(
            ingredients = t.str("ingredients"),
            tip = t.str("tip"),
            hint = t.str("hint"),
            dishCaption = t.str("dishCaption"),
            stepCaption = t.str("stepCaption"),
            stepLabel = { step, of -> t.str("stepLabel").replace("{step}", "$step").replace("{of}", "$of") },
            more = { count -> t.str("more").replace("{count}", "$count") },
            touchHint = t.opt("touchHint")?.jsonPrimitive?.content
        )
    }

    private fun picturesOf(o: JsonObject?): CastWirePictures = if (o == null) CastWirePictures() else CastWirePictures(
        dish = o.getValue("dish").jsonPrimitive.boolean,
        dishMadeByAi = o.getValue("dishMadeByAi").jsonPrimitive.boolean,
        steps = o.getValue("steps").jsonArray.map { it.jsonPrimitive.int }.toSet()
    )

    private fun bytesOf(count: Int): ByteArray = ByteArray(count) { ((it * 7 + 3) % 256).toByte() }

    @Test
    fun constants() {
        val c = root.getValue("constants").jsonObject
        assertEquals(CAST_PROTOCOL_VERSION, c.num("protocolVersion"))
        assertEquals(CAST_NAMESPACE, c.str("namespace"))
        assertEquals(CAST_TRANSPORT_LIMIT_BYTES, c.num("transportLimitBytes"))
        assertEquals(CAST_MESSAGE_MAX_BYTES, c.num("messageMaxBytes"))
        assertEquals(CAST_PICTURE_PART_CHARS, c.num("picturePartChars"))
        assertEquals(CAST_PICTURE_MAX_BYTES, c.num("pictureMaxBytes"))
        assertEquals(CAST_PICTURES_MAX, c.num("picturesMax"))
        assertEquals(CAST_PICTURES_MAX_TOTAL_BYTES, c.num("picturesMaxTotalBytes"))
        assertEquals(CAST_STEP_MAX_CHARS, c.num("stepMaxChars"))
        assertEquals(CAST_TITLE_MAX_CHARS, c.num("titleMaxChars"))
        assertEquals(CAST_LABEL_MAX_CHARS, c.num("labelMaxChars"))
        assertEquals(CAST_AMOUNT_MAX_CHARS, c.num("amountMaxChars"))
        assertEquals(CAST_NAME_MAX_CHARS, c.num("nameMaxChars"))
        assertEquals(CAST_FACTS_MAX, c.num("factsMax"))
        assertEquals(CAST_PICTURE_TYPE, c.str("pictureType"))
        assertEquals(CAST_DISH_PICTURE_ID, c.str("dishPictureId"))
        assertEquals(c.str("stepPictureId").replace("{index}", "3"), castStepPictureId(3))
        assertEquals(
            c.getValue("pictureSizes").jsonArray.map { it.jsonObject.let { s -> CastPictureSize(s.num("longEdge"), s.num("quality")) } },
            CAST_PICTURE_SIZES
        )
        // A part's message stays under our own limit, which stays under Google's.
        assertTrue(castJsonBytes(castPictureMessages("x".repeat(64), "step-99", ByteArray(30_000)).first()) < CAST_MESSAGE_MAX_BYTES)
        assertTrue(CAST_MESSAGE_MAX_BYTES < CAST_TRANSPORT_LIMIT_BYTES)
    }

    @Test
    fun decks() = root.getValue("decks").jsonArray.map { it.jsonObject }.forEach { case ->
        val name = case.str("name")
        val deck = castDeckOf(recipeOf(case.getValue("recipe").jsonObject)) ?: fail("$name: no deck")
        val messages = castDeckMessages(
            deckId = case.str("deckId"),
            deck = deck,
            page = case.num("page"),
            dark = case.getValue("dark").jsonPrimitive.boolean,
            language = case.str("lang"),
            facts = case.getValue("facts").jsonArray.map { it.jsonPrimitive.content },
            texts = textsOf(case.str("texts")),
            pictures = picturesOf(case.opt("pictures")?.jsonObject)
        )
        messages.forEach { assertTrue(castJsonBytes(it) <= CAST_MESSAGE_MAX_BYTES, "$name: a message over the limit") }
        case.opt("expect")?.let { assertEquals(it.jsonArray.toList(), messages.map(::parse), name) }
        case.opt("expectShape")?.let { shape ->
            val got = messages.map { parse(it).jsonObject }.map { m ->
                if (m.str("t") == "deck") listOf("deck", m.num("stepCount"), m.getValue("steps").jsonArray.size)
                else listOf("steps", m.num("from"), m.getValue("steps").jsonArray.size)
            }
            val want = shape.jsonArray.map { it.jsonObject }.map { s ->
                if (s.str("t") == "deck") listOf("deck", s.num("stepCount"), s.num("steps")) else listOf("steps", s.num("from"), s.num("steps"))
            }
            assertEquals(want, got, name)
        }
    }

    @Test
    fun pictures() = root.getValue("pictures").jsonArray.map { it.jsonObject }.forEach { case ->
        val name = case.str("name")
        val bytes = bytesOf(case.num("bytes"))
        val messages = castPictureMessages(case.str("deckId"), case.str("id"), bytes).map { parse(it).jsonObject }
        messages.forEach { assertTrue(castJsonBytes(it.toString()) <= CAST_MESSAGE_MAX_BYTES, "$name: a part over the limit") }
        case.opt("expect")?.let { assertEquals(it.jsonArray.toList(), messages, name) }
        case.opt("expectShape")?.let { shape ->
            assertEquals(
                shape.jsonArray.toList(),
                messages.map { m -> JsonObject(m.filterKeys { it != "data" } + ("dataLength" to JsonPrimitive(m.str("data").length))) },
                name
            )
        }
        assertEquals(importBase64(bytes), messages.joinToString("") { it.str("data") }, "$name: the parts joined")
    }

    @Test
    fun messages() = root.getValue("messages").jsonArray.map { it.jsonObject }.forEach { case ->
        val message = when (case.str("call")) {
            "page" -> castPageMessage(case.str("deckId"), case.num("page"))
            "stop" -> castStopMessage()
            "noPicture" -> castNoPictureMessage(case.str("deckId"), case.str("id"))
            else -> fail("unknown call")
        }
        assertEquals(case.getValue("expect"), parse(message), case.str("name"))
    }

    @Test
    fun pictureOrder() = root.getValue("pictureOrder").jsonArray.map { it.jsonObject }.forEach { case ->
        val deck = CastDeck("T", emptyList(), List(case.num("steps")) { "Step $it" }, null, numbered = case.getValue("numbered").jsonPrimitive.boolean)
        assertEquals(
            case.getValue("expect").jsonArray.map { it.jsonPrimitive.content },
            castPictureOrder(deck, picturesOf(case.getValue("pictures").jsonObject)),
            case.str("name")
        )
    }

    @Test
    fun picturePlan() = root.getValue("picturePlan").jsonArray.map { it.jsonObject }.forEach { case ->
        val sizes = case.getValue("sizes").jsonArray.map { it.jsonArray }.map { pair ->
            pair[0].jsonPrimitive.content to (pair[1] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.int
        }
        assertEquals(case.getValue("expect").jsonArray.map { it.jsonPrimitive.content }, castPicturePlan(sizes), case.str("name"))
    }

    @Test
    fun receiverMessages() = root.getValue("receiverMessages").jsonArray.map { it.jsonObject }.forEach { case ->
        val text = case.str("text")
        val expect = case.opt("expect")?.jsonObject
        val got = castReceiverMessageOf(text)
        when (expect?.str("type")) {
            null -> assertEquals(null, got, text)
            "ready" -> assertEquals(CastReceiverMessage.Ready(expect.getValue("versions").jsonArray.map { it.jsonPrimitive.int }), got, text)
            "need" -> assertEquals(CastReceiverMessage.Need(expect.opt("deck")?.jsonPrimitive?.content), got, text)
            "page" -> assertEquals(CastReceiverMessage.Page(expect.str("deck"), expect.num("page")), got, text)
            else -> fail("unknown type")
        }
    }

    @Test
    fun jsonStrings() = root.getValue("jsonStrings").jsonArray.map { it.jsonObject }.forEach { case ->
        assertEquals(case.str("expect"), CastJson.string(case.str("input")))
    }

    @Test
    fun cappedTexts() = root.getValue("capped").jsonArray.map { it.jsonObject }.forEach { case ->
        assertEquals(case.str("expect"), castCut(case.str("input"), case.num("max")), case.str("input"))
    }
}
