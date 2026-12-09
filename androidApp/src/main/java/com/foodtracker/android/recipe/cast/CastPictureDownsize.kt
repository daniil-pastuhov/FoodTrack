package com.foodtracker.android.recipe.cast

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.foodtracker.recipe.CAST_PICTURE_MAX_BYTES
import com.foodtracker.recipe.CAST_PICTURE_SIZES
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A picture made small enough for the Cast channel (cast-receiver/PROTOCOL.md, "Budgets"): each of
 * [CAST_PICTURE_SIZES] in turn (long edge, JPEG quality), never enlarging a picture already
 * smaller, until [encode] gives at most [CAST_PICTURE_MAX_BYTES]; null when none does or the
 * picture can't be read. [encode] makes a fresh JPEG of the picture at width × height.
 */
fun castDownsize(width: Int, height: Int, encode: (width: Int, height: Int, quality: Int) -> ByteArray?): ByteArray? {
    if (width <= 0 || height <= 0) return null
    val longEdge = max(width, height)
    for (size in CAST_PICTURE_SIZES) {
        val scale = minOf(1.0, size.longEdge.toDouble() / longEdge)
        val w = max(1, (width * scale).roundToInt())
        val h = max(1, (height * scale).roundToInt())
        val bytes = encode(w, h, size.quality) ?: continue
        if (bytes.size <= CAST_PICTURE_MAX_BYTES) return bytes
    }
    return null
}

/**
 * [file] (a recipe picture, an imported page's photo or the person's own photo, all already
 * upright JPEGs written by the app) as a fresh JPEG for the Cast channel, without its metadata.
 * Slow: call it off the main thread.
 */
fun castPictureJpeg(file: File): ByteArray? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val width = bounds.outWidth
    val height = bounds.outHeight
    if (width <= 0 || height <= 0) return null
    // Decode no larger than needed for the first try's long edge.
    val longEdge = max(width, height)
    var sample = 1
    while (longEdge / (sample * 2) >= CAST_PICTURE_SIZES.first().longEdge) sample *= 2
    val source = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    try {
        castDownsize(width, height) { w, h, quality ->
            val scaled = if (w == source.width && h == source.height) source else Bitmap.createScaledBitmap(source, w, h, true)
            try {
                ByteArrayOutputStream().use { out ->
                    if (scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)) out.toByteArray() else null
                }
            } finally {
                if (scaled !== source) scaled.recycle()
            }
        }
    } finally {
        source.recycle()
    }
}.getOrNull()
