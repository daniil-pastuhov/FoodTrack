package com.foodtracker.recipe

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The person's own photos on a saved recipe (RecipePhotos.kt). iOS checks the same cases in
 *  iosApp/RecipeConfigCheck (`RecipePhotos`). */
class RecipePhotosTest {

    private fun photo(n: Int) = RecipePicture(recipePhotoFileName("abcdef0$n"), 100, 80)
    private val recipe = Recipe(title = "Leek pie")

    @Test
    fun namesAreTheAppsOwnOnly() {
        assertEquals("mine-abcdef01.jpg", photo(1).file)
        assertTrue(isRecipePhotoFile("mine-0123456789abcdef0123456789abcdef.jpg"))
        assertTrue(isRecipePictureFile("mine-abcdef01.jpg"), "opened like the other pictures of the folder")
        listOf("mine-.jpg", "mine-abc.jpg", "mine-ABCDEFGH.jpg", "mine-abcdefgh.png", "../mine-abcdefgh.jpg", "dish.jpg", "photo.jpg", "mine-abcdefgh.jpg.part")
            .forEach { assertFalse(isRecipePhotoFile(it), it) }
    }

    @Test
    fun everySingleRecipeTakesPhotosNeverAMenu() {
        RecipeSource.entries.forEach { source ->
            assertTrue(recipePhotosOffered(SavedRecipe.of("a", recipe.copy(source = source), 1L)), source.name)
        }
        val menu = SavedRecipe.of("m", "Menu", Menu(days = emptyList()), 1L)
        assertFalse(recipePhotosOffered(menu))
        assertFalse(recipePhotosOffered(null))
    }

    @Test
    fun addsInOrderUpToFourSkippingOnesThere() {
        assertEquals(4, recipePhotoRoom(0))
        assertEquals(1, recipePhotoRoom(3))
        assertEquals(0, recipePhotoRoom(4))
        assertEquals(0, recipePhotoRoom(7))

        val two = recipe.withPhotosAdded(listOf(photo(1), photo(2)))
        assertEquals(listOf(photo(1), photo(2)), two.photos)
        val full = two.withPhotosAdded(listOf(photo(2), photo(3), photo(4), photo(5)))
        assertEquals(listOf(1, 2, 3, 4).map(::photo), full.photos, "a repeat is skipped, the fifth not kept")
        assertSame(full, full.withPhotosAdded(listOf(photo(6))))
        assertSame(recipe, recipe.withPhotosAdded(listOf(RecipePicture("dish.jpg", 1, 1))), "only the app's own names")
    }

    @Test
    fun removeAndUndoPutItBackWhereItWas() {
        val three = recipe.copy(photos = listOf(photo(1), photo(2), photo(3)))
        val (without, removed) = three.withoutPhoto(photo(2).file)!!
        assertEquals(listOf(photo(1), photo(3)), without.photos)
        assertEquals(RemovedPhoto(photo(2), 1), removed)
        assertEquals(three.photos, without.withPhotoRestored(removed).photos)
        assertNull(three.withoutPhoto("mine-zzzzzzzz.jpg"))

        // Fewer there by now: last. Full again, or there already: unchanged.
        val one = recipe.copy(photos = listOf(photo(1)))
        assertEquals(listOf(photo(1), photo(3)), one.withPhotoRestored(RemovedPhoto(photo(3), 2)).photos)
        val full = recipe.copy(photos = listOf(1, 4, 5, 6).map(::photo))
        assertSame(full, full.withPhotoRestored(removed))
        assertSame(three, three.withPhotoRestored(removed))
    }

    @Test
    fun theRowsThumbnailIsThePersonsFirstPhotoThenTheDishThenTheImportsPage() {
        val dish = RecipePicture(RECIPE_PICTURE_DISH, 1200, 896)
        val page = RecipePicture(IMPORT_THUMBNAIL_FILE, 256, 256)
        assertNull(savedThumbnailOf(null))
        assertNull(savedThumbnailOf(recipe))
        assertEquals(page, savedThumbnailOf(recipe.copy(imported = ImportedFrom(thumbnail = page))))
        assertEquals(dish, savedThumbnailOf(recipe.copy(picture = dish, imported = ImportedFrom(thumbnail = page))))
        assertEquals(photo(2), savedThumbnailOf(recipe.copy(picture = dish, photos = listOf(photo(2), photo(1)))))
    }

    @Test
    fun photosAreLocalNeverFromAReplyAndKeptInThePayload() {
        val withPhotos = recipe.copy(photos = listOf(photo(1)))
        assertEquals(emptyList(), withPhotos.withoutLocalFields().photos)
        val saved = SavedRecipe.of("a", withPhotos, 1L)
        val back = savedRecipeFromPayload("a", saved.kind, saved.title, 1L, saved.source, saved.payloadJson())!!
        assertEquals(listOf(photo(1)), back.recipe!!.photos)
        // A row saved before photos reads as none.
        val old = savedRecipeFromPayload("b", SavedRecipeKind.RECIPE, "Old", 1L, RecipeSource.SERVER, """{"title":"Old"}""")!!
        assertEquals(emptyList(), old.recipe!!.photos)
    }

    @Test
    fun theSweepKeepsWhatEachRowNames() {
        val rows = listOf(
            SavedRecipe.of("a", recipe.copy(photos = listOf(photo(1), photo(2))), 1L),
            SavedRecipe.of("b", recipe, 2L),
            SavedRecipe.of("m", "Menu", Menu(days = emptyList()), 3L)
        )
        assertEquals(mapOf("a" to setOf(photo(1).file, photo(2).file), "b" to emptySet(), "m" to emptySet()), recipePhotosKept(rows))
    }
}
