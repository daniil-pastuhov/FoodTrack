package com.foodtracker.android.recipe

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.foodtracker.recipe.IMPORT_MAX_EDGE
import com.foodtracker.recipe.IMPORT_THUMBNAIL_EDGE
import com.foodtracker.recipe.IMPORT_THUMBNAIL_FILE
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/** The import's photo files: the tray, the staged copies a request is sent with, the thumbnail
 *  beside the saved row, the sweep; and preparing a photo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImportPhotoFilesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private var now = 100_000_000L

    private fun store() = AndroidImportPhotoStore(File(folder.root, "import"), File(folder.root, "pictures")) { now }

    private fun jpeg(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        return out.toByteArray()
    }

    @Test
    fun keepsReadsStagesAndUnstages() = runBlocking<Unit> {
        val store = store()
        val bytes = byteArrayOf(1, 2, 3)
        val photo = store.keep(bytes, 10, 20)!!
        assertEquals(3, photo.bytes)
        assertArrayEquals(bytes, store.read(photo.id))
        assertTrue(store.stage("req1", listOf(bytes, byteArrayOf(4))))
        assertEquals(listOf(listOf<Byte>(1, 2, 3), listOf<Byte>(4)), store.staged("req1")!!.map { it.toList() })
        store.unstage("req1")
        assertNull(store.staged("req1"))
        store.discard(listOf(photo.id))
        assertNull(store.read(photo.id))
    }

    @Test
    fun neverAPathOutsideItsFolders() = runBlocking<Unit> {
        val store = store()
        assertNull(store.read("../secrets"))
        assertFalse(store.stage("../x", listOf(byteArrayOf(1))))
        assertNull(store.staged("../x"))
        assertNull(store.trayFile("a/b"))
    }

    @Test
    fun theSweepSparesWhatIsKeptAndWhatIsNew() = runBlocking<Unit> {
        val store = store()
        val old = store.keep(byteArrayOf(1), 1, 1)!!
        val kept = store.keep(byteArrayOf(2), 1, 1)!!
        store.stage("held", listOf(byteArrayOf(3)))
        store.stage("gone", listOf(byteArrayOf(4)))
        // Written "long ago" as far as the sweep can tell.
        File(folder.root, "import").walk().forEach { it.setLastModified(now - 20 * 60 * 1000L) }
        val fresh = store.keep(byteArrayOf(5), 1, 1)!!
        File(folder.root, "import/tray/" + fresh.id + ".jpg").setLastModified(now)
        store.sweep(setOf(kept.id), setOf("held"))
        assertNull(store.read(old.id))
        assertNotNull(store.read(kept.id))
        assertNotNull("a photo just taken may belong to a tray not yet known", store.read(fresh.id))
        assertNotNull(store.staged("held"))
        assertNull(store.staged("gone"))
    }

    @Test
    fun theThumbnailIsASquareBesideTheSavedRow() = runBlocking<Unit> {
        val picture = store().thumbnail("saved1", jpeg(400, 300))!!
        assertEquals(IMPORT_THUMBNAIL_FILE, picture.file)
        val file = File(folder.root, "pictures/saved1/" + IMPORT_THUMBNAIL_FILE)
        assertTrue(file.isFile)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        assertEquals(IMPORT_THUMBNAIL_EDGE, bounds.outWidth)
        assertEquals(IMPORT_THUMBNAIL_EDGE, bounds.outHeight)
    }

    @Test
    fun aPhotoIsPreparedAtMost2048PxAsAFreshJpeg() = runBlocking<Unit> {
        val source = folder.newFile("big.jpg").apply { writeBytes(jpeg(3000, 1500)) }
        val prepared = ImportPhotoPreparer.prepare(source, 6)!!
        assertEquals(IMPORT_MAX_EDGE, prepared.width)
        assertEquals(1024, prepared.height)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(prepared.jpeg, 0, prepared.jpeg.size, bounds)
        assertEquals(IMPORT_MAX_EDGE, bounds.outWidth)
    }
}
