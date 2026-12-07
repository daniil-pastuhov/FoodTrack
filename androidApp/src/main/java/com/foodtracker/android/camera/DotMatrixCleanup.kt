package com.foodtracker.android.camera

import kotlin.math.roundToInt

/**
 * The second, cleaned-up look Date mode (and the date read beside a barcode) takes at the aim
 * frame's crop when the plain look found no date: dot-matrix and inkjet print come out of text
 * recognition as loose dots, so the dots are blurred into strokes first. Greyscale in, greyscale
 * out (the luma plane of the camera frame). Pure, so it is tested on the JVM (DotMatrixCleanupTest).
 *
 * The steps: a box blur of [radius] (each dot spreads over the gaps to its neighbours), then a
 * contrast stretch (2nd to 98th percentile), which turns the joined grey back into ink. No stretch
 * before the blur: sparse dots are under 2 % of a crop, so it would stretch the paper's noise.
 * Light-on-dark print is left as it is: text recognition reads it as well either way.
 *
 * Measured on the emulator against synthetic dot-matrix dates (5×7 and 7×9 dot fonts, 12 to 80 px
 * high, dark on light and light on dark, the owner's five real layouts): a blur joins dots far
 * better than a morphological closing, which made blocky glyphs (date read in one frame: plain 20 of
 * 336, closing as the second look 31, two blurs 106). The right radius is about a twentieth of the
 * print's height, which nothing in the frame says when the plain look read no text, so
 * [radiiForCrop] gives two strengths, tried in turn.
 */
object DotMatrixCleanup {

    /**
     * The radii to try, in order, on a crop whose upright height is [cropHeight]: a light blur for
     * print a small share of the crop's height, then a strong one for print that nearly fills the
     * aim frame (Date mode's crop is about one and a half times the frame's height).
     */
    fun radiiForCrop(cropHeight: Int): List<Int> {
        val light = (cropHeight / LIGHT_SHARE).roundToInt().coerceIn(MIN_RADIUS, MAX_RADIUS)
        val strong = (cropHeight / STRONG_SHARE).roundToInt().coerceIn(MIN_RADIUS, MAX_RADIUS)
        return listOf(light, strong).distinct()
    }

    private const val LIGHT_SHARE = 180f
    private const val STRONG_SHARE = 60f

    const val MIN_RADIUS = 1
    const val MAX_RADIUS = 8

    fun clean(luma: ByteArray, width: Int, height: Int, radius: Int): ByteArray {
        require(luma.size >= width * height)
        val n = width * height
        var pixels = IntArray(n) { luma[it].toInt() and 0xFF }
        pixels = boxBlur(pixels, width, height, radius.coerceIn(MIN_RADIUS, MAX_RADIUS))
        stretch(pixels)
        return ByteArray(n) { pixels[it].toByte() }
    }

    /** Below this a tilted line is read as it is. */
    const val MIN_TILT_DEGREES = 5f
    private const val MAX_TILT_DEGREES = 45f

    /**
     * How far the print is tilted, from the lines text recognition saw in the crop (each line's
     * text and its angle, ML Kit's Text.Line.angle): the angle of the longest line of three
     * characters or more, when it is between [MIN_TILT_DEGREES] and 45°; otherwise null. Text
     * recognition finds dot-matrix lines and their angle even where it can't read them.
     */
    fun tiltOf(lines: List<Pair<String, Float>>): Float? {
        val angle = lines.filter { it.first.trim().length >= 3 }.maxByOrNull { it.first.trim().length }?.second ?: return null
        return angle.takeIf { kotlin.math.abs(it) in MIN_TILT_DEGREES..MAX_TILT_DEGREES }
    }

    /**
     * [luma] turned [degrees] clockwise about its centre (as the picture is seen, y downwards),
     * same size, bilinear; what comes in at the corners is the picture's median brightness. A
     * line tilted by [tiltOf]'s angle comes out level when turned by minus that angle.
     */
    fun turn(luma: ByteArray, width: Int, height: Int, degrees: Float): ByteArray {
        val n = width * height
        val histogram = IntArray(256)
        for (i in 0 until n) histogram[luma[i].toInt() and 0xFF]++
        var median = 0
        var seen = 0
        while (median < 255 && seen + histogram[median] < n / 2) seen += histogram[median++]
        val radians = Math.toRadians(degrees.toDouble())
        val cos = kotlin.math.cos(radians).toFloat()
        val sin = kotlin.math.sin(radians).toFloat()
        val cx = (width - 1) / 2f
        val cy = (height - 1) / 2f
        val out = ByteArray(n)
        fun at(x: Int, y: Int) = luma[y * width + x].toInt() and 0xFF
        for (y in 0 until height) for (x in 0 until width) {
            // The source of (x, y): turned back by -degrees.
            val dx = x - cx
            val dy = y - cy
            val sx = cos * dx + sin * dy + cx
            val sy = -sin * dx + cos * dy + cy
            val x0 = kotlin.math.floor(sx).toInt()
            val y0 = kotlin.math.floor(sy).toInt()
            out[y * width + x] = if (x0 < 0 || y0 < 0 || x0 + 1 >= width || y0 + 1 >= height) {
                median.toByte()
            } else {
                val fx = sx - x0
                val fy = sy - y0
                val top = at(x0, y0) * (1 - fx) + at(x0 + 1, y0) * fx
                val bottom = at(x0, y0 + 1) * (1 - fx) + at(x0 + 1, y0 + 1) * fx
                (top * (1 - fy) + bottom * fy).roundToInt().coerceIn(0, 255).toByte()
            }
        }
        return out
    }

    /** Spreads the 2nd to 98th percentile over 0..255, in place; a flat picture is left alone. */
    private fun stretch(pixels: IntArray) {
        val histogram = IntArray(256)
        for (p in pixels) histogram[p]++
        val cut = pixels.size / 50
        var low = 0
        var seen = 0
        while (low < 255 && seen + histogram[low] <= cut) seen += histogram[low++]
        var high = 255
        seen = 0
        while (high > 0 && seen + histogram[high] <= cut) seen += histogram[high--]
        if (high - low < 8) return
        val span = (high - low).toFloat()
        val table = IntArray(256) { (((it - low) * 255f) / span).roundToInt().coerceIn(0, 255) }
        for (i in pixels.indices) pixels[i] = table[pixels[i]]
    }

    /** A square box blur of [radius], edges clamped, as two passes (rows, then columns), each a
     *  running sum: the same cost whatever the radius. */
    private fun boxBlur(source: IntArray, width: Int, height: Int, radius: Int): IntArray {
        val rows = IntArray(source.size)
        for (y in 0 until height) slide(source, rows, y * width, 1, width, radius)
        val out = IntArray(source.size)
        for (x in 0 until width) slide(rows, out, x, width, height, radius)
        return out
    }

    /** One line of [boxBlur]: [count] values from [start], [stride] apart. */
    private fun slide(source: IntArray, out: IntArray, start: Int, stride: Int, count: Int, radius: Int) {
        val size = 2 * radius + 1
        fun at(i: Int) = source[start + i.coerceIn(0, count - 1) * stride]
        var sum = 0
        for (i in -radius..radius) sum += at(i)
        for (i in 0 until count) {
            out[start + i * stride] = sum / size
            sum += at(i + radius + 1) - at(i - radius)
        }
    }
}
