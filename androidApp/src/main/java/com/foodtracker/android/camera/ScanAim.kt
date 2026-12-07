package com.foodtracker.android.camera

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Where the scanner's aim frame is drawn over the camera preview, so the printed date is read
 * from inside it only (see [DateCrop]). Both bounds are in window pixels, written from layout on
 * the main thread and read on the analyzer thread. The scanner provides one through
 * [LocalScanAim]; without one (the recipe cameras) nothing is cropped.
 */
class ScanAim {
    @Volatile private var preview: AimRect? = null
    @Volatile private var frame: AimRect? = null

    fun setPreviewBounds(bounds: AimRect?) {
        preview = bounds
    }

    fun setFrameBounds(bounds: AimRect?) {
        frame = bounds
    }

    /** The frame in the preview's own pixels, and the preview's size; null while either is
     *  unknown or the frame isn't shown. */
    fun frameInPreview(): Placement? {
        val preview = preview ?: return null
        val frame = frame ?: return null
        if (preview.width <= 0f || preview.height <= 0f) return null
        return Placement(
            AimRect(frame.left - preview.left, frame.top - preview.top, frame.right - preview.left, frame.bottom - preview.top),
            preview.width,
            preview.height
        )
    }

    data class Placement(val frame: AimRect, val viewWidth: Float, val viewHeight: Float)
}

val LocalScanAim = staticCompositionLocalOf<ScanAim?> { null }
