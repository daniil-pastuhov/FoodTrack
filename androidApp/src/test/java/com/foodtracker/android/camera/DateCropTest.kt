package com.foodtracker.android.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class DateCropTest {

    @Test
    fun unturnedFrameWithTheViewsAspect() {
        val crop = DateCrop.cropFor(AimRect(100f, 100f, 300f, 200f), 400f, 300f, 1600, 1200, 0, margin = 0f)
        assertEquals(FrameCrop(400, 400, 800, 400), crop)
    }

    @Test
    fun portraitPhoneTurnsTheCropIntoTheBuffer() {
        // Buffer 1600 × 1200 turned 90° is 1200 × 1600 upright, shown 1:4 in a 300 × 400 view.
        val crop = DateCrop.cropFor(AimRect(50f, 150f, 250f, 250f), 300f, 400f, 1600, 1200, 90, margin = 0f)
        // Upright (200, 600)-(1000, 1000) is buffer x 600..1000, y 200..1000: wide becomes tall.
        assertEquals(FrameCrop(600, 200, 400, 800), crop)
    }

    @Test
    fun previewCutAtTheSidesIsAllowedFor() {
        // A taller view than the picture: FILL_CENTER scales to its height and cuts the sides.
        val crop = DateCrop.cropFor(AimRect(0f, 0f, 300f, 600f), 300f, 600f, 1200, 1600, 0, margin = 0f)
        assertEquals(FrameCrop(200, 0, 800, 1600), crop)
    }

    @Test
    fun marginGrowsTheCropAndStaysInsideThePicture() {
        val crop = DateCrop.cropFor(AimRect(100f, 10f, 300f, 110f), 400f, 300f, 1600, 1200, 0, margin = 0.25f)!!
        // 25 view pixels on each side, 100 buffer pixels; the top is cut at the picture's edge.
        assertEquals(300, crop.left)
        assertEquals(0, crop.top)
        assertEquals(1000, crop.width)
        assertEquals(540, crop.height)
    }

    @Test
    fun sidesAreEven() {
        val crop = DateCrop.cropFor(AimRect(10.3f, 20.7f, 211.1f, 121.9f), 400f, 300f, 1601, 1201, 0, margin = 0.1f)!!
        assertEquals(0, crop.width % 2)
        assertEquals(0, crop.height % 2)
    }

    @Test
    fun nothingToCropWithoutSizesOrOutsideThePicture() {
        assertNull(DateCrop.cropFor(AimRect(0f, 0f, 10f, 10f), 0f, 300f, 1600, 1200, 0, 0f))
        assertNull(DateCrop.cropFor(AimRect(0f, 0f, 10f, 10f), 400f, 300f, 0, 1200, 0, 0f))
        assertNull(DateCrop.cropFor(AimRect(500f, 400f, 600f, 500f), 400f, 300f, 1600, 1200, 0, 0f))
    }

    /** Every turn maps back onto the buffer region that turning forward would bring there. */
    @Test
    fun uprightToBufferUndoesEveryTurn() {
        val random = Random(7)
        for (rotation in listOf(0, 90, 180, 270)) {
            repeat(50) {
                val bufferWidth = 1600
                val bufferHeight = 1200
                val x0 = random.nextInt(0, bufferWidth - 10).toFloat()
                val y0 = random.nextInt(0, bufferHeight - 10).toFloat()
                val buffer = AimRect(x0, y0, x0 + random.nextInt(1, bufferWidth - x0.toInt()), y0 + random.nextInt(1, bufferHeight - y0.toInt()))
                val upright = turn(buffer, rotation, bufferWidth, bufferHeight)
                assertEquals("$rotation", buffer, DateCrop.uprightToBuffer(upright, rotation, bufferWidth, bufferHeight))
            }
        }
    }

    /** Turns [rect] clockwise by [rotation] the way ML Kit makes a frame upright. */
    private fun turn(rect: AimRect, rotation: Int, w: Int, h: Int): AimRect {
        fun point(x: Float, y: Float): Pair<Float, Float> = when (rotation) {
            90 -> (h - y) to x
            180 -> (w - x) to (h - y)
            270 -> y to (w - x)
            else -> x to y
        }
        val a = point(rect.left, rect.top)
        val b = point(rect.right, rect.bottom)
        return AimRect(minOf(a.first, b.first), minOf(a.second, b.second), maxOf(a.first, b.first), maxOf(a.second, b.second))
    }

    @Test
    fun closeUpZoomOnlyForLensesThatCantFocusClose() {
        assertEquals(1f, DateCrop.closeUpZoom(null, 8f))
        assertEquals(1f, DateCrop.closeUpZoom(0f, 8f)) // fixed focus
        assertEquals(1f, DateCrop.closeUpZoom(10f, 8f)) // 10 cm
        assertEquals(1f, DateCrop.closeUpZoom(9f, 8f)) // 11 cm: under 1.2, not worth it
        assertEquals(1.4f, DateCrop.closeUpZoom(7f, 8f)) // 14 cm
        assertEquals(2f, DateCrop.closeUpZoom(5f, 8f)) // 20 cm
        assertEquals(2f, DateCrop.closeUpZoom(3f, 8f)) // 33 cm: never past 2
        assertEquals(1.5f, DateCrop.closeUpZoom(3f, 1.5f)) // never past the camera's own
        assertTrue(DateCrop.closeUpZoom(5f, 1f) == 1f)
    }
}
