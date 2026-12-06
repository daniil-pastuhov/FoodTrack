package com.foodtracker.recipe

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/*
 * What [RecipeStateHolder] needs from the platform, as plain interfaces so it stays free of
 * Android (and constructible on iOS, should iOS ever adopt `shared`).
 */

/** Where the Recipe tab's configuration is kept: its own key, outside `AppSettings`, so the
 *  backup format is untouched. */
interface RecipeConfigRepository {
    fun get(): RecipeConfig
    fun save(config: RecipeConfig)

    /** The tab's own settings that aren't part of a request's config. */
    fun getOptions(): RecipeOptions
    fun saveOptions(options: RecipeOptions)

    /** The taste profile ([TasteProfile]): a key of its own beside the config, never inside it,
     *  so it is never part of a request's `config`. Kept as given (a definition change never
     *  rewrites it); an empty profile removes what was kept. */
    fun getTaste(): TasteProfile
    fun saveTaste(taste: TasteProfile)

    /** The last good taste quiz definition in [language] (`getTasteQuiz`'s JSON as text), or
     *  null. One per language, beside the profile; never in backups. */
    fun getTasteQuiz(language: String): String?
    fun saveTasteQuiz(language: String, json: String)

    /** The taste quiz steps the person has been through, kept apart from the answers (with or
     *  without a profile) so new questions can be told ([tasteNewSteps]). */
    fun getTasteSeen(): List<String>
    fun saveTasteSeen(seen: List<String>)
}

/**
 * Recipe settings kept beside [RecipeConfig] but never sent as part of it. Every field has a
 * default, so options saved by an older version (or none) still load. iOS: `RecipeOptions` in
 * `RecipeServices.swift`.
 */
@Serializable
data class RecipeOptions(
    /** "Send all products": the rest of the pantry goes with every route as items the recipe
     *  may use as well, while the ticked items stay the ones to use up. Off until turned on. */
    val sendAllItems: Boolean = false,
    /** The first-open introduction to the tab was shown and closed. */
    val introSeen: Boolean = false,
    /** Saved recipes and menus written without their result being shown (finished after the
     *  person left the writing screen, or recovered later), by saved id, until opened or deleted.
     *  Ids of rows gone otherwise are simply not counted ([RecipeUiState.unreadCount]). */
    val unreadSaved: Set<String> = emptySet(),
    /** The Pictures row's choice for a recipe from a pack: no pictures until the person picks a
     *  level, then remembered (what is sent is [pictureChoice]'s, which the pack may hold lower). */
    val pictureLevel: PictureLevel = PictureLevel.NONE,
    /** Results reported from this device, by request id, oldest first and at most
     *  [REPORTED_REMEMBERED]: their foot reads "You've reported this" across launches. */
    val reportedRequests: List<String> = emptyList(),
    /** "Import from photos"'s "Language of the recipe": translated into the recipe language, or
     *  (false, the default) as in the photos. Remembered; not in backups. */
    val importTranslate: Boolean = false
)

/** Recipes and menus written in the app, kept on this phone only. */
interface SavedRecipeRepository {
    /** Newest first. */
    fun getAllFlow(): Flow<List<SavedRecipe>>
    suspend fun save(recipe: SavedRecipe)
    suspend fun delete(id: String)

    /** Saved recipes' multi-select Delete: all of [ids] in one go (Room: one transaction). */
    suspend fun delete(ids: Collection<String>) = ids.forEach { delete(it) }

    /** Undo of that Delete: [recipes] back as they were, ids intact (Room: one transaction). */
    suspend fun saveAll(recipes: List<SavedRecipe>) = recipes.forEach { save(it) }

    /** Marks the saved recipe or menu [id] a favourite or not; nothing when it isn't saved. */
    suspend fun setFavorite(id: String, favorite: Boolean)
    suspend fun clearAll()
}

/** Whether the phone's own model can write a recipe now. */
enum class OnDeviceAvailability {
    /** Not this phone, this Android version or this build. */
    UNSUPPORTED,

    /** Supported, but the model has to be downloaded first. */
    DOWNLOADABLE,

    /** Supported, and the model is still downloading. */
    DOWNLOADING,
    AVAILABLE
}

/** The phone's own language model: Gemini Nano on Android, Foundation Models on iOS. */
interface OnDeviceRecipeModel {
    suspend fun availability(): OnDeviceAvailability

    /** Whether the model is known to write well in [languageCode], one of [RECIPE_LANGUAGES].
     *  Where it isn't, the route is hidden and the shared prompt is the free path. */
    fun supportsLanguage(languageCode: String): Boolean

    /** Downloads the model when [availability] said [OnDeviceAvailability.DOWNLOADABLE] or
     *  [OnDeviceAvailability.DOWNLOADING]. Returns once it is ready (true) or failed (false). */
    suspend fun download(): Boolean

    /** Runs [prompt] and returns the model's raw text. Throws when the model fails. Cancelling
     *  the caller stops it. */
    suspend fun generate(prompt: String): String
}
