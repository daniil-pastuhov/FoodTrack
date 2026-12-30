package com.foodtracker.recipe

import kotlinx.datetime.LocalDate
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive

/*
 * A written recipe and a menu, the same shape on Android, iOS and the server (camelCase when
 * serialised). iOS mirrors these by hand, so a change here is ported there and to `functions/`.
 */

/** Who wrote a recipe. Local to the apps: the server never sends it, the app sets it. */
@Serializable
enum class RecipeSource {
    @SerialName("server") SERVER,
    @SerialName("device") DEVICE,

    /** The person's own recipe, typed or pasted in the app ([OwnRecipeText]): never written by a
     *  model (a tidied one was only restructured on this device). */
    @SerialName("own") OWN,

    /** Read from the person's photos ([ImportedFrom] in [Recipe.imported]): by our server, or on
     *  this device ([ImportedFrom.onDevice]). An older version reads the column as "device" and the
     *  payload's source as the default, so the row still opens there. */
    @SerialName("imported") IMPORTED
}

/**
 * Local only: what makes a saved recipe the person's own ([Recipe.own]). [text] is the recipe as
 * they wrote it, always kept: the source of truth. [ingredients] is "Ingredients found" as they
 * left it (what the recipe is suggested for while it is not tidied); [removed] and [added] are the
 * person's changes to what [findOwnIngredients] found, kept so editing the text later doesn't bring
 * a removed name back. [tidied]: the recipe's ingredients and steps were restructured from [text]
 * by the phone's model and checked by the person. Never sent anywhere.
 */
@Serializable
data class OwnRecipeText(
    val text: String,
    val ingredients: List<String> = emptyList(),
    val removed: List<String> = emptyList(),
    val added: List<String> = emptyList(),
    val tidied: Boolean = false
)

@Serializable
data class RecipeIngredient(
    /** "4 slices", "100 g", or empty for "salt, pepper" and the like. */
    val amount: String = "",
    val name: String,
    /** True for something the person has, ticked or not; the rest is to have or to buy. */
    val fromPantry: Boolean = false,
    /** Server recipes: the index of this ingredient's item in the request's `ingredients`, when
     *  it is one (functions/CONTRACT.md "Recipe"). Null in answers from older servers, saved
     *  rows from before it, and recipes the phone wrote. */
    val pantryIndex: Int? = null,
    /** The same in the request's `optionalIngredients`, as sent. */
    val optionalIndex: Int? = null,
    /** Server recipes: the server found this non-pantry ingredient to be only a staple (water,
     *  oil, salt, pepper, sugar, spices). False when it didn't, and wherever nobody said. */
    val staple: Boolean = false,
    /** Server recipes: the index of this ingredient in the request's `staples`, as sent, when it
     *  is one of the person's staples (functions/CONTRACT.md "Recipe"). Never from the pantry. */
    val stapleIndex: Int? = null,
    /** Local only: the person's staple this ingredient is, for the "Your staple" chip and for
     *  leaving it out of "Add to shopping list". Set by the app when the recipe arrives
     *  ([withStapleNames], or by name for the phone's own recipes), overwriting anything a reply
     *  carried; kept in a saved recipe's payload. */
    val stapleName: String? = null
)

@Serializable
data class Recipe(
    val title: String,
    val summary: String = "",
    val minutes: Int = 0,
    val servings: Int = DEFAULT_RECIPE_SERVINGS,
    val difficulty: RecipeDifficulty = RecipeDifficulty.EASY,
    val ingredients: List<RecipeIngredient> = emptyList(),
    val steps: List<String> = emptyList(),
    val tip: String? = null,
    val source: RecipeSource = RecipeSource.DEVICE,
    /** The items this dish was written from that were past their date when it was written, and
     *  by how many days: shown in red above the ingredients and in its shared text. Local to the
     *  apps, worked out from the request ([pastDateOf]), never from the model's text; the server
     *  never sends it, and a row saved before it existed reads as none. */
    val pastDate: List<PastDateItem> = emptyList(),
    /** Local only: the generation's request id (server recipes saved since pictures and reports
     *  came, 2026-11): what "Report this recipe" names. Null in rows saved before it, which then
     *  offer no report, and in recipes the phone wrote. Set by the app, never read from a reply. */
    val requestId: String? = null,
    /** Local only: the dish's picture kept on this device beside the saved row ([RecipePictureStore]),
     *  null without one. Set by the app when a reply with pictures is saved, never read from a reply. */
    val picture: RecipePicture? = null,
    /** Local only: the step pictures kept with it, in step order, each tied to its step. */
    val stepPictures: List<RecipeStepPicture> = emptyList(),
    /** The meal this single recipe is for, one of [RECIPE_MEAL_CHOICES]: the Saved recipes tab it
     *  shows under ([savedTabs]). From the server's reply (`Recipe.meal`, functions/CONTRACT.md),
     *  set by the app for the phone's model ([recipeMealOf]). Null for a menu's dishes, rows saved
     *  before it, and a reply without one; "any" or a value this version doesn't know reads as null. */
    @Serializable(with = RecipeMealFieldSerializer::class)
    val meal: RecipeMealType? = null,
    /** Local only: set on the person's own recipes ([RecipeSource.OWN]), null on every written
     *  one. Never read from a reply or a model's text ([withoutLocalFields]). */
    val own: OwnRecipeText? = null,
    /** Local only: set on recipes read from photos ([RecipeSource.IMPORTED]): how many photos, the
     *  first one's thumbnail, the language; on an import edited into the person's own only that it
     *  was one and the thumbnail ([importKeptOnEdit]). Never read from a reply ([withoutLocalFields]). */
    val imported: ImportedFrom? = null,
    /** Local only: the person's own photos of this saved recipe, in the order added, at most
     *  [MAX_RECIPE_PHOTOS] ([RecipePhotos.kt]): files kept beside the saved row, never sent, never
     *  in shared text or the backup file. Never read from a reply ([withoutLocalFields]). */
    val photos: List<RecipePicture> = emptyList(),
    /** Local only: the person's note on this saved recipe ([RecipeNotes.kt]): free text, at most
     *  [RECIPE_NOTE_MAX] code points, kept only on this device; never sent, never in shared text, on
     *  the big screen or in the backup file. Never read from a reply ([withoutLocalFields]). */
    val note: String? = null,
    /** Local only: the phone's model changed this recipe with the person's note and they applied it
     *  ([noteAdjustApplied]): said among its facts, and no report (our server no longer wrote what
     *  is shown). Never read from a reply ([withoutLocalFields]). */
    val adjustedOnDevice: Boolean = false
) {
    /** The same recipe with nothing local a reply or a model's text could have carried: no request
     *  id, no pictures, no own text. Applied to everything that arrives before the app sets its own. */
    fun withoutLocalFields(): Recipe =
        if (requestId == null && picture == null && stepPictures.isEmpty() && own == null && imported == null && photos.isEmpty() && note == null && !adjustedOnDevice) this
        else copy(requestId = null, picture = null, stepPictures = emptyList(), own = null, imported = null, photos = emptyList(), note = null, adjustedOnDevice = false)

    /** The person's own recipe, not (or no longer) tidied: shown as their text. */
    val isOwnText: Boolean get() = own != null && !own.tidied

    /** Whether it has any picture kept with it: the report sheet's picture reason. */
    val hasPictures: Boolean get() = picture != null || stepPictures.isNotEmpty()
}

/** A meal's wire name ("breakfast" ...) as one of [RECIPE_MEAL_CHOICES], or null for "any", a
 *  blank or a name this version doesn't know. Case and spaces around it are forgiven, since the
 *  phone's model writes it too. */
fun recipeMealOfWire(name: String?): RecipeMealType? {
    val key = name?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    return RECIPE_MEAL_CHOICES.firstOrNull { it.name.lowercase() == key }
}

/**
 * [Recipe.meal] as JSON: a string read through [recipeMealOfWire], anything else (a number, an
 * object, null) as none, so an odd value can never make a reply or a saved row unreadable.
 */
internal object RecipeMealFieldSerializer : KSerializer<RecipeMealType?> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("com.foodtracker.recipe.RecipeMeal", PrimitiveKind.STRING).nullable

    override fun deserialize(decoder: Decoder): RecipeMealType? {
        if (decoder is JsonDecoder) {
            val element = decoder.decodeJsonElement() as? JsonPrimitive ?: return null
            return if (element.isString) recipeMealOfWire(element.content) else null
        }
        return recipeMealOfWire(decoder.decodeString())
    }

    override fun serialize(encoder: Encoder, value: RecipeMealType?) {
        if (value == null) encoder.encodeNull() else encoder.encodeString(value.name.lowercase())
    }
}

/**
 * The meal a recipe written with [mealTypes] (the config's, empty for "Any") is saved under, from
 * the model's own [label] (null when it gave none): exactly one meal asked for is that meal; a
 * label among those asked for (or any label, when none was asked for) is the label; otherwise the
 * first asked for in [RECIPE_MEAL_CHOICES] order, or none when none was asked for. The phone's
 * model; the server applies the same rule to its own (functions/).
 */
fun recipeMealOf(mealTypes: Set<RecipeMealType>, label: RecipeMealType?): RecipeMealType? {
    val asked = orderedMeals(mealTypes)
    val valid = label?.takeIf { it != RecipeMealType.ANY }
    return when {
        asked.size == 1 -> asked.single()
        asked.isEmpty() -> valid
        valid != null && valid in asked -> valid
        else -> asked.first()
    }
}

/** A picture kept on this device with a saved recipe: [file] is its name in that saved recipe's
 *  own folder ([RECIPE_PICTURE_DISH] or [recipeStepPictureFile]); [width] and [height] in pixels,
 *  as the server said. */
@Serializable
data class RecipePicture(val file: String, val width: Int, val height: Int)

/** A step's picture: [step] is the 0-based index into [Recipe.steps]. */
@Serializable
data class RecipeStepPicture(val step: Int, val picture: RecipePicture)

/** The dish picture's file name in a saved recipe's folder. */
const val RECIPE_PICTURE_DISH = "dish.jpg"

/** Step [step]'s picture file name in a saved recipe's folder. */
fun recipeStepPictureFile(step: Int): String = "step-$step.jpg"

/** Whether [name] is one this app writes ([RECIPE_PICTURE_DISH], [recipeStepPictureFile]): only
 *  such a name is ever opened, so a saved payload can't point outside its folder. */
fun isRecipePictureFile(name: String): Boolean =
    name == RECIPE_PICTURE_DISH || name == IMPORT_THUMBNAIL_FILE || Regex("step-[0-9]{1,2}\\.jpg").matches(name) || isRecipePhotoFile(name)

/** Each ingredient's [RecipeIngredient.stapleName]: the staple at its [RecipeIngredient.stapleIndex]
 *  in [staples] (the request's `staples`, as sent), null otherwise. iOS: `RecipeWire.withStapleNames`. */
fun Recipe.withStapleNames(staples: List<String>): Recipe =
    copy(ingredients = ingredients.map { it.copy(stapleName = it.stapleIndex?.let(staples::getOrNull)) })

/** [Recipe.withStapleNames] for every dish of the menu. */
fun Menu.withStapleNames(staples: List<String>): Menu =
    copy(days = days.map { day -> day.copy(courses = day.courses.map { it.copy(recipe = it.recipe.withStapleNames(staples)) }) })

/** An item past its date, as it was when a recipe was written: [daysOver] days after its date. */
@Serializable
data class PastDateItem(val name: String, val daysOver: Int)

@Serializable
enum class MenuCourseKind {
    @SerialName("starter") STARTER,
    @SerialName("main") MAIN,
    @SerialName("dessert") DESSERT
}

@Serializable
data class MenuCourse(
    val course: MenuCourseKind,
    val recipe: Recipe
)

@Serializable
data class MenuDay(
    val date: LocalDate,
    /** Names of the dated items this day uses, so the order of the days makes sense. */
    val uses: List<String> = emptyList(),
    val courses: List<MenuCourse> = emptyList()
)

@Serializable
data class Menu(
    val days: List<MenuDay>,
    /** Every item past its date the menu was written from (see [Recipe.pastDate]): the warning
     *  under the menu's title. Each course's own recipe carries its day's share. */
    val pastDate: List<PastDateItem> = emptyList(),
    /** Local only: the generation's request id, as for [Recipe.requestId]. */
    val requestId: String? = null
)

/** The [items] (as sent, `expiresOn` `YYYY-MM-DD`) that are past their date on [today], in the
 *  order given. An item without a date, or with one that can't be read, is not. */
fun pastDateOf(items: List<WireIngredient>, today: LocalDate): List<PastDateItem> = items.mapNotNull { item ->
    val date = item.expiresOn?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null
    val over = today.toEpochDays() - date.toEpochDays()
    if (over > 0) PastDateItem(item.name, over.toInt()) else null
}

/** Whether this dish says which request item each pantry ingredient is ([RecipeIngredient.pantryIndex],
 *  [RecipeIngredient.optionalIndex]): answers from servers before those fields don't. */
val Recipe.hasItemIndices: Boolean get() = ingredients.any { it.pantryIndex != null || it.optionalIndex != null }

/**
 * The items past their date on [today] that this server dish uses, exactly, by its ingredients'
 * indices into the request's [ticked] and [optional] items (in the request's order, each once).
 * An index outside the lists is ignored. iOS: `RecipeWire.pastDateByIndex`.
 */
fun Recipe.pastDateByIndex(ticked: List<WireIngredient>, optional: List<WireIngredient>, today: LocalDate): List<PastDateItem> {
    val tickedUsed = ingredients.mapNotNullTo(HashSet()) { it.pantryIndex }
    val optionalUsed = ingredients.mapNotNullTo(HashSet()) { it.optionalIndex }
    val used = ticked.filterIndexed { i, _ -> i in tickedUsed } + optional.filterIndexed { i, _ -> i in optionalUsed }
    return pastDateOf(used, today).distinctBy { it.name.lowercase() }
}

/**
 * A server menu whose dishes carry item indices, with exact past-date warnings: each course gets
 * the past-date items it uses itself ([pastDateByIndex]), and the menu every one any course uses.
 * Null when no dish carries indices (an older server): then [withPastDate] works it out from the
 * days' `uses`.
 */
fun Menu.withPastDateByIndex(ticked: List<WireIngredient>, optional: List<WireIngredient>, today: LocalDate): Menu? {
    if (days.none { day -> day.courses.any { it.recipe.hasItemIndices } }) return null
    val days = days.map { day ->
        day.copy(courses = day.courses.map { it.copy(recipe = it.recipe.copy(pastDate = it.recipe.pastDateByIndex(ticked, optional, today))) })
    }
    val all = days.flatMap { day -> day.courses.flatMap { it.recipe.pastDate } }.distinctBy { it.name.lowercase() }
    return copy(days = days, pastDate = all)
}

/**
 * A server menu with its past-date warnings, for answers without item indices: each day's courses get the past-date items among
 * that day's `uses` (the server's own reading of which items the day uses, by the names sent),
 * and the menu all of [ticked] plus the [optional] ones a day uses. The ticked ones are listed for
 * the whole menu even when no day names them, since they were asked to be used.
 */
fun Menu.withPastDate(ticked: List<PastDateItem>, optional: List<PastDateItem>): Menu {
    val all = (ticked + optional).distinctBy { it.name.lowercase() }
    val days = days.map { day ->
        val used = day.uses.mapTo(HashSet()) { it.lowercase() }
        val items = all.filter { it.name.lowercase() in used }
        day.copy(courses = day.courses.map { it.copy(recipe = it.recipe.copy(pastDate = items)) })
    }
    val usedAnywhere = days.flatMap { day -> day.courses.flatMap { it.recipe.pastDate } }
    return copy(days = days, pastDate = (ticked + usedAnywhere).distinctBy { it.name.lowercase() })
}

@Serializable
enum class SavedRecipeKind {
    @SerialName("recipe") RECIPE,
    @SerialName("menu") MENU
}

/** A recipe or a menu kept on this phone. Exactly one of [recipe] and [menu] is set, as [kind]
 *  says. */
data class SavedRecipe(
    val id: String,
    val kind: SavedRecipeKind,
    val title: String,
    val createdAtEpochMillis: Long,
    val source: RecipeSource,
    val recipe: Recipe? = null,
    val menu: Menu? = null,
    /** Marked a favourite in Saved recipes: kept in its own column beside the payload, so it
     *  survives Undo of a delete and is never part of what a reply or a model carried. */
    val favorite: Boolean = false
) {
    /** The meal tab a recipe shows under ([Recipe.meal]); never for a menu. */
    val meal: RecipeMealType? get() = if (kind == SavedRecipeKind.RECIPE) recipe?.meal else null

    /** How many dishes this holds: one for a recipe, every course of every day for a menu. */
    val dishCount: Int get() = menu?.days?.sumOf { it.courses.size } ?: 1

    /** The generation's request id, for a report; null in rows saved before it was kept. */
    val requestId: String? get() = recipe?.requestId ?: menu?.requestId

    companion object {
        fun of(id: String, recipe: Recipe, createdAtEpochMillis: Long) = SavedRecipe(
            id = id,
            kind = SavedRecipeKind.RECIPE,
            title = recipe.title,
            createdAtEpochMillis = createdAtEpochMillis,
            source = recipe.source,
            recipe = recipe
        )

        fun of(id: String, title: String, menu: Menu, createdAtEpochMillis: Long) = SavedRecipe(
            id = id,
            kind = SavedRecipeKind.MENU,
            title = title,
            createdAtEpochMillis = createdAtEpochMillis,
            source = RecipeSource.SERVER,
            menu = menu
        )
    }
}

/** The JSON a saved recipe's payload and a server reply use. Unknown keys are skipped, so a
 *  newer server or an older row still reads. Nulls are written out, because a missing
 *  `maxMinutes` would read back as the 30-minute default rather than "any time". */
val RecipeJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    coerceInputValues = true
}

/** A saved row's payload: the recipe or the menu, as JSON. */
fun SavedRecipe.payloadJson(): String = when (kind) {
    SavedRecipeKind.RECIPE -> RecipeJson.encodeToString(Recipe.serializer(), requireNotNull(recipe))
    SavedRecipeKind.MENU -> RecipeJson.encodeToString(Menu.serializer(), requireNotNull(menu))
}

/** Reads a saved row back, or null when its payload can't be read, so one bad row can't take
 *  the whole list down. */
fun savedRecipeFromPayload(
    id: String,
    kind: SavedRecipeKind,
    title: String,
    createdAtEpochMillis: Long,
    source: RecipeSource,
    payload: String,
    favorite: Boolean = false
): SavedRecipe? = runCatching {
    when (kind) {
        SavedRecipeKind.RECIPE -> SavedRecipe(
            id, kind, title, createdAtEpochMillis, source,
            recipe = RecipeJson.decodeFromString(Recipe.serializer(), payload).copy(source = source),
            favorite = favorite
        )
        SavedRecipeKind.MENU -> SavedRecipe(
            id, kind, title, createdAtEpochMillis, source,
            menu = RecipeJson.decodeFromString(Menu.serializer(), payload),
            favorite = favorite
        )
    }
}.getOrNull()
