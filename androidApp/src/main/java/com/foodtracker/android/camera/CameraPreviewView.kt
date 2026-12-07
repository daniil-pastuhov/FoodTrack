package com.foodtracker.android.camera

import android.hardware.camera2.CameraCharacteristics
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.concurrent.futures.await
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.foodtracker.viewmodel.BACKGROUND_DATE_READ_INTERVAL_MILLIS
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

enum class CameraScanMode {
    BARCODE,
    DATE_OCR,
    PHOTO,

    /**
     * Keeps the camera live and queues each scanned product instead of stopping to fill in a
     * form, for unpacking a whole shop. Uses the same analyzer as [BARCODE], which reads the
     * printed date alongside the barcode (see `ScanFrameAnalyzer`); only what the screen does
     * with each result differs.
     */
    BATCH,

    /**
     * Photographs a till receipt and reads every product line off it in one pass, filling the
     * same queue [BATCH] does.
     *
     * Runs no live analyzer, like [PHOTO]: a receipt has to be read from one stable,
     * fully-framed still rather than from the stream. See `ReceiptTextRecognizer`.
     */
    RECEIPT
}

@Composable
fun CameraPreviewView(
    mode: CameraScanMode,
    onBarcodeFound: (String) -> Unit,
    onDateFound: (LocalDate) -> Unit,
    /** Barcode and Batch: how long to leave between printed-date reads on the barcode's frames,
     *  null for none. Called on the analyzer thread. */
    dateReadIntervalMillis: () -> Long? = { BACKGROUND_DATE_READ_INTERVAL_MILLIS },
    /** Raised when an ML Kit model arrives from Play services while the scanner is open
     *  (see [MlKitModels]): the camera is bound again with fresh analyzers. */
    analyzerGeneration: Int = 0,
    onImageCaptureReady: (ImageCapture) -> Unit = {},
    torchEnabled: Boolean = false,
    onTorchAvailabilityChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    // The scanner's aim frame, so the date is read from inside it only (null: the whole frame).
    val aim = LocalScanAim.current

    val previewView = remember { PreviewView(context) }
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    val imageCapture = remember { ImageCapture.Builder().build() }
    var camera by remember { mutableStateOf<Camera?>(null) }
    // Kept so teardown can unbind without blocking on the provider future again.
    var boundProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    // ML Kit delivers each frame's result on the main thread some time after the frame was
    // taken, so one can land after the scanner has closed or moved to another mode - and be
    // published by a screen that has already cleared its scan state. Both are read on the main
    // thread, as is onDispose, so checking them at delivery is enough.
    val currentMode by rememberUpdatedState(mode)
    val currentDateReadInterval by rememberUpdatedState(dateReadIntervalMillis)
    var disposed by remember { mutableStateOf(false) }
    // The analyzers of the current binding: each holds ML Kit clients, closed when a new binding
    // replaces it or the camera goes (each waits for its reads still running).
    val boundAnalyzers = remember { mutableListOf<AutoCloseable>() }
    fun closeBoundAnalyzers() {
        boundAnalyzers.forEach { it.close() }
        boundAnalyzers.clear()
    }
    fun deliverable(analyzerMode: CameraScanMode) = !disposed && currentMode == analyzerMode

    // The analyzer thread belongs to this composable, not to the process: without this, every
    // visit to the scanner left one behind. The use cases go too - they are bound to the host
    // Activity's lifecycle, which outlives this composable, so closing the scanner (or the
    // Add/Edit scan overlay) would otherwise leave the camera running behind the screen.
    DisposableEffect(Unit) {
        onDispose {
            disposed = true
            boundProvider?.unbindAll()
            closeBoundAnalyzers()
            cameraExecutor.shutdown()
        }
    }

    LaunchedEffect(mode, analyzerGeneration) {
        try {
            val cameraProvider = ProcessCameraProvider.getInstance(context).await()
            boundProvider = cameraProvider

            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }

            val created = mutableListOf<AutoCloseable>()
            fun <A> analyzer(analyzer: A): ImageAnalysis where A : ImageAnalysis.Analyzer, A : AutoCloseable {
                created += analyzer
                return ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setResolutionSelector(analysisResolution(mode))
                    .build()
                    .apply { setAnalyzer(cameraExecutor, analyzer) }
            }
            val margin = if (mode == CameraScanMode.DATE_OCR) DateCrop.DATE_MARGIN else DateCrop.BARCODE_MARGIN
            val crop = { width: Int, height: Int, rotation: Int ->
                aim?.frameInPreview()?.let { placement ->
                    DateCrop.cropFor(placement.frame, placement.viewWidth, placement.viewHeight, width, height, rotation, margin)
                }
            }

            val imageAnalysis = when (mode) {
                // The barcode and Date mode's own date reader on the same frames; what
                // ScannerScreen does with each result differs by mode.
                CameraScanMode.BARCODE, CameraScanMode.BATCH -> analyzer(
                    ScanFrameAnalyzer(
                        barcodes = BarcodeAnalyzer { barcode -> if (deliverable(mode)) onBarcodeFound(barcode) },
                        dates = TextOcrAnalyzer(crop) { result -> if (deliverable(mode)) onDateFound(result.date) },
                        dateReadIntervalMillis = { currentDateReadInterval() }
                    )
                )
                CameraScanMode.DATE_OCR ->
                    analyzer(TextOcrAnalyzer(crop) { result -> if (deliverable(mode)) onDateFound(result.date) })
                // Both capture a still and process it afterwards, so neither wants a
                // frame-by-frame analyzer running behind the preview - and an ImageAnalysis
                // bound with nothing attached still costs a stream, so don't bind one at all.
                CameraScanMode.PHOTO, CameraScanMode.RECEIPT -> null
            }

            cameraProvider.unbindAll()
            closeBoundAnalyzers()
            boundAnalyzers += created
            val boundCamera = cameraProvider.bindToLifecycle(
                lifecycleOwner,
                CameraSelector.DEFAULT_BACK_CAMERA,
                *listOfNotNull(preview, imageAnalysis, imageCapture).toTypedArray()
            )
            camera = boundCamera
            onTorchAvailabilityChanged(boundCamera.cameraInfo.hasFlashUnit())
            onImageCaptureReady(imageCapture)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    LaunchedEffect(camera, torchEnabled) {
        camera?.cameraControl?.enableTorch(torchEnabled)
    }

    // Date mode: a modest zoom where the lens can't focus close, and focus and exposure on the
    // aim frame, asked again every few seconds as the pack moves. Barcode and Batch: focus and
    // exposure on the frame once, then the camera's own continuous focus.
    LaunchedEffect(camera, mode) {
        val bound = camera ?: return@LaunchedEffect
        val zoom = if (mode == CameraScanMode.DATE_OCR) closeUpZoom(bound) else 1f
        runCatching { bound.cameraControl.setZoomRatio(zoom) }
        if (mode == CameraScanMode.PHOTO || mode == CameraScanMode.RECEIPT) return@LaunchedEffect
        // The frame's place is known once the screen has been laid out.
        var waited = 0L
        while (aim != null && aim.frameInPreview() == null && waited < AIM_LAYOUT_WAIT_MILLIS) {
            delay(100)
            waited += 100
        }
        do {
            focusOnAim(bound, previewView, aim)
            if (mode != CameraScanMode.DATE_OCR) break
            delay(DATE_REFOCUS_MILLIS)
        } while (true)
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier.fillMaxSize().onGloballyPositioned { coordinates ->
            aim?.setPreviewBounds(coordinates.boundsInWindow().let { AimRect(it.left, it.top, it.right, it.bottom) })
        }
    )
}

private const val AIM_LAYOUT_WAIT_MILLIS = 1_000L

/** How often Date mode asks for focus on the aim frame again; also how long each request holds. */
private const val DATE_REFOCUS_MILLIS = 4_000L

/** The analysis frames: the preview's 4:3, so they see what it shows (see [DateCrop.cropFor]),
 *  and big enough that the aim frame's crop holds a small printed date sharp (CameraX's own
 *  default is 640 × 480). Date mode reads only the crop, so it can take more. */
private fun analysisResolution(mode: CameraScanMode): ResolutionSelector =
    ResolutionSelector.Builder()
        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
        .setResolutionStrategy(
            ResolutionStrategy(
                if (mode == CameraScanMode.DATE_OCR) Size(1600, 1200) else Size(1280, 960),
                ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
            )
        )
        .build()

@OptIn(ExperimentalCamera2Interop::class)
private fun closeUpZoom(camera: Camera): Float {
    val diopters = runCatching {
        Camera2CameraInfo.from(camera.cameraInfo).getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
    }.getOrNull()
    val maxZoom = camera.cameraInfo.zoomState.value?.maxZoomRatio ?: 1f
    return DateCrop.closeUpZoom(diopters, maxZoom)
}

/** Focus and exposure on the aim frame's centre (the preview's centre without one), for
 *  [DATE_REFOCUS_MILLIS]; after that the camera goes back to its continuous focus. */
private fun focusOnAim(camera: Camera, previewView: PreviewView, aim: ScanAim?) {
    val frame = aim?.frameInPreview()?.frame
    val x = frame?.centerX ?: (previewView.width / 2f)
    val y = frame?.centerY ?: (previewView.height / 2f)
    if (previewView.width == 0 || previewView.height == 0) return
    val point = previewView.meteringPointFactory.createPoint(x, y)
    val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
        .setAutoCancelDuration(DATE_REFOCUS_MILLIS, TimeUnit.MILLISECONDS)
        .build()
    if (camera.cameraInfo.isFocusMeteringSupported(action)) runCatching { camera.cameraControl.startFocusAndMetering(action) }
}
