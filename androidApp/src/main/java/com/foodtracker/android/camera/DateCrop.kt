package com.foodtracker.android.camera

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A rectangle in pixels; [right] and [bottom] exclusive. */
data class AimRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
}

/** A crop of a camera frame's buffer, in the buffer's own (unrotated) pixels. Width and height
 *  are even, as an NV21 image needs. */
data class FrameCrop(val left: Int, val top: Int, val width: Int, val height: Int)

/**
 * The maths of reading a printed date from only what is inside the aim frame: the frame as drawn
 * over the preview, mapped onto the analysis frame, with a margin. Pure, so it is tested on the
 * JVM (DateCropTest).
 */
object DateCrop {
    /** Around the aim frame, as a share of its height on every side: Date mode's frame is
     *  shallow, so this keeps a date that touches its edge whole without reaching the next line. */
    const val DATE_MARGIN = 0.25f

    /** Barcode and Batch: the frame is drawn for a barcode, and the date is often printed beside
     *  it, so a wider margin; still never the whole picture. */
    const val BARCODE_MARGIN = 0.6f

    /**
     * Where [frame] (in the preview view's pixels, [viewWidth] × [viewHeight]) falls on a camera
     * frame whose buffer is [bufferWidth] × [bufferHeight] and must be turned [rotationDegrees]
     * clockwise to be upright, grown by [margin] × the frame's height on every side and kept
     * inside the buffer. The preview fills its view and is cut at the edges (PreviewView's
     * FILL_CENTER), and the analysis frames have the preview's aspect ratio (both 4:3), so they
     * see the same field. Null when the frame misses the picture or a size is unknown.
     */
    fun cropFor(
        frame: AimRect,
        viewWidth: Float,
        viewHeight: Float,
        bufferWidth: Int,
        bufferHeight: Int,
        rotationDegrees: Int,
        margin: Float
    ): FrameCrop? {
        if (viewWidth <= 0f || viewHeight <= 0f || bufferWidth <= 0 || bufferHeight <= 0) return null
        val turned = rotationDegrees % 180 != 0
        val uprightWidth = (if (turned) bufferHeight else bufferWidth).toFloat()
        val uprightHeight = (if (turned) bufferWidth else bufferHeight).toFloat()
        val scale = max(viewWidth / uprightWidth, viewHeight / uprightHeight)
        val offsetX = (viewWidth - uprightWidth * scale) / 2
        val offsetY = (viewHeight - uprightHeight * scale) / 2
        val grow = frame.height * margin
        val upright = AimRect(
            left = ((frame.left - grow - offsetX) / scale).coerceIn(0f, uprightWidth),
            top = ((frame.top - grow - offsetY) / scale).coerceIn(0f, uprightHeight),
            right = ((frame.right + grow - offsetX) / scale).coerceIn(0f, uprightWidth),
            bottom = ((frame.bottom + grow - offsetY) / scale).coerceIn(0f, uprightHeight)
        )
        if (upright.width < MIN_CROP_SIDE || upright.height < MIN_CROP_SIDE) return null
        val buffer = uprightToBuffer(upright, rotationDegrees, bufferWidth, bufferHeight)
        val left = buffer.left.roundToInt().coerceIn(0, bufferWidth)
        val top = buffer.top.roundToInt().coerceIn(0, bufferHeight)
        val width = (min(buffer.right.roundToInt(), bufferWidth) - left) and 1.inv()
        val height = (min(buffer.bottom.roundToInt(), bufferHeight) - top) and 1.inv()
        if (width < MIN_CROP_SIDE || height < MIN_CROP_SIDE) return null
        return FrameCrop(left, top, width, height)
    }

    /** [rect] in the upright picture, back in the buffer it was turned from by [rotationDegrees]
     *  clockwise. */
    fun uprightToBuffer(rect: AimRect, rotationDegrees: Int, bufferWidth: Int, bufferHeight: Int): AimRect =
        when (((rotationDegrees % 360) + 360) % 360) {
            // Turning 90° clockwise takes buffer (x, y) to upright (bufferHeight - y, x).
            90 -> AimRect(rect.top, bufferHeight - rect.right, rect.bottom, bufferHeight - rect.left)
            180 -> AimRect(bufferWidth - rect.right, bufferHeight - rect.bottom, bufferWidth - rect.left, bufferHeight - rect.top)
            // Turning 270° clockwise takes buffer (x, y) to upright (y, bufferWidth - x).
            270 -> AimRect(bufferWidth - rect.bottom, rect.left, bufferWidth - rect.top, rect.right)
            else -> rect
        }

    private const val MIN_CROP_SIDE = 32

    /** How close Date mode wants to be able to hold a pack and still see it sharp. */
    const val CLOSE_UP_METRES = 0.10f
    const val MAX_CLOSE_UP_ZOOM = 2f

    /**
     * Date mode's zoom for a camera that can't focus as close as [CLOSE_UP_METRES]: held at its
     * nearest sharp distance, a small date then looks as big as it would at that distance.
     * [minFocusDiopters] is the lens's LENS_INFO_MINIMUM_FOCUS_DISTANCE (1 / metres; 0 for a
     * fixed-focus lens, null when unknown): both mean no zoom. Between 1 and [MAX_CLOSE_UP_ZOOM]
     * and never past the camera's [maxZoomRatio]; under 1.2 it is not worth it and is 1.
     */
    fun closeUpZoom(minFocusDiopters: Float?, maxZoomRatio: Float): Float {
        if (minFocusDiopters == null || minFocusDiopters <= 0f) return 1f
        val nearestMetres = 1f / minFocusDiopters
        val zoom = (nearestMetres / CLOSE_UP_METRES).coerceIn(1f, min(MAX_CLOSE_UP_ZOOM, max(1f, maxZoomRatio)))
        return if (zoom < 1.2f) 1f else (zoom * 10).roundToInt() / 10f
    }
}
