package com.foodtracker.android.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.system.measureNanoTime

/** The dot-joining step on synthetic dot-matrix print (dots drawn on a grid, as a carton's
 *  inkjet prints them). Whether text recognition then reads it was measured on the emulator (see DotMatrixCleanup). */
class DotMatrixCleanupTest {

    private val width = 240
    private val height = 80

    private fun canvas(background: Int) = IntArray(width * height) { background }

    private fun IntArray.dot(cx: Int, cy: Int, radius: Int, ink: Int) {
        for (y in cy - radius..cy + radius) for (x in cx - radius..cx + radius) {
            if (x in 0 until width && y in 0 until height && (x - cx) * (x - cx) + (y - cy) * (y - cy) <= radius * radius) {
                this[y * width + x] = ink
            }
        }
    }

    private fun IntArray.bytes() = ByteArray(size) { this[it].toByte() }
    private fun ByteArray.at(x: Int, y: Int) = this[y * width + x].toInt() and 0xFF

    /** A row of dots 8 px apart, 2 px radius: 4 px of paper between neighbours, joined by a blur
     *  of about half the dot pitch. */
    private fun dottedRow(background: Int, ink: Int) = canvas(background).apply {
        for (x in 20..220 step 8) dot(x, 40, 2, ink)
    }

    @Test
    fun dotsJoinIntoAStroke() {
        val cleaned = DotMatrixCleanup.clean(dottedRow(230, 30).bytes(), width, height, radius = 3)
        for (x in 24..212 step 8) assertTrue("gap at $x", cleaned.at(x, 40) < 130)
        assertTrue("paper stays paper", cleaned.at(120, 10) > 200)
    }

    @Test
    fun withoutCleanUpTheGapsArePaper() {
        val raw = dottedRow(230, 30).bytes()
        for (x in 24..212 step 8) assertTrue(raw.at(x, 40) > 200)
    }

    @Test
    fun lightPrintOnDarkJoinsToo() {
        val cleaned = DotMatrixCleanup.clean(dottedRow(25, 220).bytes(), width, height, radius = 3)
        for (x in 24..212 step 8) assertTrue("gap at $x", cleaned.at(x, 40) > 125)
        assertTrue("background stays dark", cleaned.at(120, 10) < 55)
    }

    @Test
    fun aDottedRingKeepsItsHole() {
        val ring = canvas(230).apply {
            for (step in 0 until 24) {
                val angle = step * Math.PI * 2 / 24
                dot((120 + 25 * cos(angle)).toInt(), (40 + 25 * sin(angle)).toInt(), 2, 30)
            }
        }
        val cleaned = DotMatrixCleanup.clean(ring.bytes(), width, height, radius = 3)
        assertTrue("hole", cleaned.at(120, 40) > 200)
        assertTrue("ring joined", cleaned.at(145, 40) < 130)
    }

    @Test
    fun sizeIsKeptAndAFlatPictureSurvives() {
        val cleaned = DotMatrixCleanup.clean(canvas(128).bytes(), width, height, radius = 3)
        assertEquals(width * height, cleaned.size)
        assertTrue(cleaned.all { (it.toInt() and 0xFF) == 128 })
    }

    @Test
    fun aLightThenAStrongBlurForTheCrop() {
        assertEquals(listOf(2, 6), DotMatrixCleanup.radiiForCrop(360))
        assertEquals(listOf(2, 7), DotMatrixCleanup.radiiForCrop(440))
        assertEquals(listOf(1, 2), DotMatrixCleanup.radiiForCrop(100))
        assertEquals(listOf(1), DotMatrixCleanup.radiiForCrop(40))
        assertEquals(listOf(6, DotMatrixCleanup.MAX_RADIUS), DotMatrixCleanup.radiiForCrop(1000))
    }

    @Test
    fun theLongestLineSaysTheTilt() {
        assertEquals(22f, DotMatrixCleanup.tiltOf(listOf("T51" to 3f, "21.09.17 13:32" to 22f, "ab" to 40f)))
        assertEquals(null, DotMatrixCleanup.tiltOf(listOf("21.09.17" to 3f)))
        assertEquals(null, DotMatrixCleanup.tiltOf(listOf("21.09.17" to 80f)))
        assertEquals(null, DotMatrixCleanup.tiltOf(listOf("ab" to 20f)))
        assertEquals(-30f, DotMatrixCleanup.tiltOf(listOf("BEST FOR" to -30f)))
    }

    @Test
    fun aTiltedRowComesOutLevel() {
        // A dark bar through the centre tilted 20° clockwise (y downwards), then turned by -20°.
        val tilted = canvas(230).apply {
            val angle = Math.toRadians(20.0)
            for (t in -90..90) {
                val x = (120 + t * cos(angle)).toInt()
                val y = (40 + t * sin(angle)).toInt()
                dot(x, y, 2, 30)
            }
        }
        assertTrue("tilted: off the row at x=190", tilted.bytes().at(190, 40) > 200)
        val level = DotMatrixCleanup.turn(tilted.bytes(), width, height, -20f)
        for (x in 60..180 step 20) assertTrue("level at $x", level.at(x, 40) < 100)
        assertTrue("above the row is paper", level.at(120, 20) > 200)
    }

    /** Not a gate (machines differ): prints what a Date-mode-sized crop costs on the JVM. */
    @Test
    fun costOfADateModeCrop() {
        val w = 1000
        val h = 440
        val pixels = ByteArray(w * h) { ((it * 31) % 251).toByte() }
        repeat(10) { DotMatrixCleanup.clean(pixels, w, h, 5) }
        val nanos = measureNanoTime { repeat(20) { DotMatrixCleanup.clean(pixels, w, h, 5) } }
        println("DotMatrixCleanup ${w}x$h radius 5: ${nanos / 20 / 1_000_000} ms per crop (JVM, warmed up)")
    }
}
