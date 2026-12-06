package com.foodtracker.android.recipe

import com.foodtracker.recipe.RECIPE_PICTURE_DISH
import com.foodtracker.recipe.RecipePicture
import com.foodtracker.recipe.isRecipePhotoFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The person's own photos beside a saved row: kept whole under a new name each time, opened only
 *  by the app's own names, discarded when not kept, and swept once no row names them. */
class RecipePhotoFilesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private var now = 100_000_000L

    @Test
    fun keepsEachPhotoUnderANewNameBesideItsRow() = runBlocking<Unit> {
        val root = folder.root
        val first = RecipePictureFiles.keepPhoto(root, "saved1", byteArrayOf(1, 2), 30, 40)!!
        val second = RecipePictureFiles.keepPhoto(root, "saved1", byteArrayOf(3), 30, 40)!!
        assertTrue(isRecipePhotoFile(first.file))
        assertNotEquals(first.file, second.file)
        assertEquals(30, first.width)
        assertArrayEquals(byteArrayOf(1, 2), RecipePictureFiles.file(root, "saved1", first.file)!!.readBytes())
        assertFalse(File(root, "saved1").listFiles()!!.any { it.name.endsWith(".part") })
        assertNull(RecipePictureFiles.keepPhoto(root, "../evil", byteArrayOf(1), 1, 1))
        assertNull(RecipePictureFiles.file(root, "saved1", "../saved1/" + first.file))

        RecipePictureFiles.discardPhotos(root, "saved1", listOf(second, RecipePicture(RECIPE_PICTURE_DISH, 1, 1)))
        assertNull(RecipePictureFiles.file(root, "saved1", second.file))
        assertTrue(RecipePictureFiles.file(root, "saved1", first.file)!!.isFile)
    }

    @Test
    fun theSweepRemovesOnlyPhotosNoRowNamesOnceOld() = runBlocking<Unit> {
        val root = folder.root
        val store = AndroidRecipePictureStore(root) { now }
        val kept = RecipePictureFiles.keepPhoto(root, "a", byteArrayOf(1), 1, 1)!!
        val removed = RecipePictureFiles.keepPhoto(root, "a", byteArrayOf(2), 1, 1)!!
        val dish = File(root, "a/" + RECIPE_PICTURE_DISH).apply { writeBytes(byteArrayOf(9)) }
        val half = File(root, "a/mine-abcdef0123.jpg.part").apply { writeBytes(byteArrayOf(7)) }
        File(root, "a").listFiles()!!.forEach { it.setLastModified(now - 60_000) }

        // Removed a minute ago: Undo may still want it.
        store.sweepPhotos(mapOf("a" to setOf(kept.file)))
        assertTrue(RecipePictureFiles.file(root, "a", removed.file)!!.isFile)

        now += 20 * 60_000L
        store.sweepPhotos(mapOf("a" to setOf(kept.file)))
        assertNull(RecipePictureFiles.file(root, "a", removed.file))
        assertFalse(half.exists())
        assertTrue(RecipePictureFiles.file(root, "a", kept.file)!!.isFile)
        assertTrue("the AI picture is the row's, not a photo", dish.isFile)
    }
}
