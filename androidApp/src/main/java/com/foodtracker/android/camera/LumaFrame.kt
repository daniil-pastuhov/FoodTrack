package com.foodtracker.android.camera

import android.graphics.ImageFormat
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage

/** The brightness of part of a camera frame, copied out so the frame can be closed at once. */
class LumaFrame(val luma: ByteArray, val width: Int, val height: Int, val rotationDegrees: Int) {

    /** [pixels] (this frame's own by default, or a cleaned copy) as a grey NV21 image, turned
     *  upright by ML Kit. */
    fun toInputImage(pixels: ByteArray = luma): InputImage {
        val size = width * height
        val nv21 = ByteArray(size + size / 2)
        System.arraycopy(pixels, 0, nv21, 0, size)
        nv21.fill(NEUTRAL_CHROMA, size, nv21.size)
        return InputImage.fromByteArray(nv21, width, height, rotationDegrees, InputImage.IMAGE_FORMAT_NV21)
    }

    private companion object {
        const val NEUTRAL_CHROMA: Byte = 128.toByte()
    }
}

/** [crop] of this frame's luma plane (the whole frame when null, trimmed to even sides), or null
 *  when the frame isn't YUV_420_888, ImageAnalysis's own format. */
fun ImageProxy.lumaFrame(crop: FrameCrop?): LumaFrame? {
    if (format != ImageFormat.YUV_420_888) return null
    val area = crop ?: FrameCrop(0, 0, width and 1.inv(), height and 1.inv())
    if (area.width <= 0 || area.height <= 0) return null
    val plane = planes[0]
    val buffer = plane.buffer
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    val out = ByteArray(area.width * area.height)
    val row = if (pixelStride == 1) null else ByteArray((area.width - 1) * pixelStride + 1)
    for (y in 0 until area.height) {
        val start = (area.top + y) * rowStride + area.left * pixelStride
        buffer.position(start)
        if (row == null) {
            buffer.get(out, y * area.width, area.width)
        } else {
            buffer.get(row, 0, row.size)
            for (x in 0 until area.width) out[y * area.width + x] = row[x * pixelStride]
        }
    }
    buffer.rewind()
    return LumaFrame(out, area.width, area.height, imageInfo.rotationDegrees)
}
