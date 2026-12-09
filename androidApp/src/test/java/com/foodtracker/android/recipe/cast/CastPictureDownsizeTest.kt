package com.foodtracker.android.recipe.cast

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.foodtracker.recipe.CAST_PICTURE_MAX_BYTES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.random.Random

/** A picture for the Cast channel: PROTOCOL.md's ladder (960 q75, 800 q70, 720 q60, 560 q55), never enlarging. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CastPictureDownsizeTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun triesEachSizeInTurnUntilOneIsSmallEnough() {
        val tries = mutableListOf<Triple<Int, Int, Int>>()
        val result = castDownsize(1200, 900) { w, h, q ->
            tries += Triple(w, h, q)
            ByteArray(if (q == 60) CAST_PICTURE_MAX_BYTES else CAST_PICTURE_MAX_BYTES + 1)
        }
        assertEquals(listOf(Triple(960, 720, 75), Triple(800, 600, 70), Triple(720, 540, 60)), tries)
        assertEquals(CAST_PICTURE_MAX_BYTES, result!!.size)
    }

    @Test
    fun neverEnlargesAndGivesUpWhenNothingFits() {
        val tries = mutableListOf<Triple<Int, Int, Int>>()
        val result = castDownsize(600, 800) { w, h, q -> tries += Triple(w, h, q); ByteArray(CAST_PICTURE_MAX_BYTES + 1) }
        assertNull(result)
        assertEquals(listOf(Triple(600, 800, 75), Triple(600, 800, 70), Triple(540, 720, 60), Triple(420, 560, 55)), tries)
        assertNull(castDownsize(0, 10) { _, _, _ -> ByteArray(1) })
    }

    @Test
    fun aLargePhotoBecomesAFreshJpegWithinTheBudget() {
        val bitmap = Bitmap.createBitmap(2400, 1800, Bitmap.Config.ARGB_8888)
        // Noise, so the JPEG is not trivially small.
        val random = Random(1)
        for (y in 0 until 1800 step 6) for (x in 0 until 2400 step 6) {
            bitmap.setPixel(x, y, Color.rgb(random.nextInt(256), random.nextInt(256), random.nextInt(256)))
        }
        val file = File(folder.root, "dish.jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        val jpeg = castPictureJpeg(file)
        assertNotNull(jpeg)
        assertTrue(jpeg!!.size <= CAST_PICTURE_MAX_BYTES)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        assertTrue(maxOf(bounds.outWidth, bounds.outHeight) <= 960)
        assertEquals(4f / 3f, bounds.outWidth.toFloat() / bounds.outHeight, 0.01f)
        // A JPEG's start of image.
        assertEquals(0xFF.toByte(), jpeg[0])
        assertEquals(0xD8.toByte(), jpeg[1])
    }

    @Test
    fun anUnreadableFileIsNoPicture() {
        val file = File(folder.root, "broken.jpg").apply { writeText("not a picture") }
        assertNull(castPictureJpeg(file))
        assertNull(castPictureJpeg(File(folder.root, "missing.jpg")))
    }
}
