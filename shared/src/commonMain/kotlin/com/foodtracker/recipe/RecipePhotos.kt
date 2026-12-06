package com.foodtracker.recipe

/*
 * The person's own photos on a saved recipe (owner, 2026-12-06: "User should have an option to add
 * his local photo to recipe (up to 4)"; design docs/design/src/pages/photos.html). Taken with the
 * camera or picked in the system's photo picker, prepared on the phone (EXIF upright, 2048 px at
 * most, a fresh JPEG with no metadata: the import's preparer), kept only on this device beside the
 * saved row (Android: `recipe_pictures/<savedId>/mine-<token>.jpg`, out of Auto Backup and device
 * transfer) and named in the payload's local [Recipe.photos]. Never sent anywhere: not with a
 * report, not in shared text, not in the app's backup file. iOS mirrors these rules by hand
 * (`RecipePhotos` in `Recipe/RecipePhotos.swift`, checked by `iosApp/RecipeConfigCheck/check.sh`).
 */

/** The most photos one saved recipe keeps. */
const val MAX_RECIPE_PHOTOS = 4

/** The file name prefix of the person's own photos in a saved recipe's folder. */
const val RECIPE_PHOTO_PREFIX = "mine-"

private val RECIPE_PHOTO_FILE = Regex("mine-[a-z0-9]{8,40}\\.jpg")

/** Whether [name] is one of the person's own photos as this app names them ([recipePhotoFileName]):
 *  only such a name is ever opened or swept, so a payload can't point outside its folder. */
fun isRecipePhotoFile(name: String): Boolean = RECIPE_PHOTO_FILE.matches(name)

/** The file name of a new photo; [token] is random (lower-case letters and digits, 8 to 40), so a
 *  photo removed and still held for Undo is never overwritten by the next one. */
fun recipePhotoFileName(token: String): String = "$RECIPE_PHOTO_PREFIX$token.jpg"

/** Which saved rows take photos: every single recipe, whoever wrote it (our server, the phone's
 *  model, the person, an import); not a menu, and not one dish of a menu (it has no row). */
fun recipePhotosOffered(saved: SavedRecipe?): Boolean = saved != null && saved.kind == SavedRecipeKind.RECIPE && saved.recipe != null

/** How many more photos [count] leaves room for. */
fun recipePhotoRoom(count: Int): Int = (MAX_RECIPE_PHOTOS - count).coerceAtLeast(0)

/** [added] appended in the order given, after the ones there: a name already there is skipped, and
 *  nothing past [MAX_RECIPE_PHOTOS] is kept (the platform deletes what wasn't kept). */
fun Recipe.withPhotosAdded(added: List<RecipePicture>): Recipe {
    val names = photos.mapTo(HashSet()) { it.file }
    val fresh = added.filter { isRecipePhotoFile(it.file) && names.add(it.file) }.take(recipePhotoRoom(photos.size))
    if (fresh.isEmpty()) return this
    return copy(photos = photos + fresh)
}

/** A photo taken off a recipe, with where it was, for Undo ([withPhotoRestored]). */
data class RemovedPhoto(val photo: RecipePicture, val index: Int)

/** The recipe without the photo named [file], and what was removed; null when it isn't there. */
fun Recipe.withoutPhoto(file: String): Pair<Recipe, RemovedPhoto>? {
    val index = photos.indexOfFirst { it.file == file }
    if (index < 0) return null
    return copy(photos = photos.filterIndexed { i, _ -> i != index }) to RemovedPhoto(photos[index], index)
}

/** Undo of [withoutPhoto]: the photo back where it was (or last, when fewer are there now), unless
 *  it is there already or the recipe is full again. */
fun Recipe.withPhotoRestored(removed: RemovedPhoto): Recipe {
    if (photos.any { it.file == removed.photo.file } || photos.size >= MAX_RECIPE_PHOTOS) return this
    val list = photos.toMutableList()
    list.add(removed.index.coerceIn(0, list.size), removed.photo)
    return copy(photos = list)
}

/**
 * The saved row's thumbnail: the person's first photo, else the dish picture our server made, else
 * an imported recipe's kept page photo; null for none (the row keeps its icon). The person's photo
 * wins because it is the dish they really made and chose to keep (proposed, brief.md 2026-12-06).
 */
fun savedThumbnailOf(recipe: Recipe?): RecipePicture? =
    recipe?.photos?.firstOrNull() ?: recipe?.picture ?: recipe?.imported?.thumbnail

/** The own photos each saved recipe names, by saved id: what the launch sweep keeps in each folder. */
fun recipePhotosKept(saved: List<SavedRecipe>): Map<String, Set<String>> =
    saved.associate { row -> row.id to (row.recipe?.photos?.mapTo(HashSet()) { it.file } ?: emptySet()) }
