package com.foodtracker.android.camera

import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.foodtracker.parser.DateOcrParser
import com.foodtracker.parser.DateOcrResult
import com.foodtracker.viewmodel.DateReadVote
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Date mode's reader, and the date reader beside the barcode ([ScanFrameAnalyzer]). Each frame:
 * only the aim frame's crop ([crop], [DateCrop]; the whole frame without one), read as it is, and
 * when that reads no date, read again cleaned up for dot-matrix print ([DotMatrixCleanup]: a light
 * blur, then, still with no date, a strong one), and when the print is tilted, all of that once more
 * on the crop turned level. The dates each frame reads vote
 * ([DateReadVote]): [onDateDetected] hears a date only once two frames agree, or one frame is sure
 * of it beside a keyword. One frame at a time; frames that arrive meanwhile are dropped.
 */
class TextOcrAnalyzer(
    /** The crop of a frame [bufferWidth] × [bufferHeight] turned [rotation] to be upright, or null
     *  for the whole frame. Called on the analyzer thread. */
    private val crop: (bufferWidth: Int, bufferHeight: Int, rotation: Int) -> FrameCrop? = { _, _, _ -> null },
    private val onDateDetected: (DateOcrResult) -> Unit
) : ImageAnalysis.Analyzer, AutoCloseable {

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val cleanups = Executors.newSingleThreadExecutor()
    private val client = InFlightClient {
        recognizer.close()
        cleanups.shutdown()
    }
    private val reading = AtomicBoolean(false)

    /** Main thread only, where the reads are delivered. */
    private val vote = DateReadVote()

    override fun analyze(imageProxy: ImageProxy) {
        if (!reading.compareAndSet(false, true)) {
            imageProxy.close()
            return
        }
        val frame = cropOf(imageProxy)
        imageProxy.close()
        val task = frame?.let(::process)
        if (task == null) reading.set(false) else task.addOnCompleteListener { reading.set(false) }
    }

    /** The luma of [imageProxy]'s aim-frame crop, copied so the frame can be closed. */
    fun cropOf(imageProxy: ImageProxy): LumaFrame? = runCatching {
        imageProxy.lumaFrame(crop(imageProxy.width, imageProxy.height, imageProxy.imageInfo.rotationDegrees))
    }.getOrNull()

    /** Reads [frame], cleaned up when the plain read finds no date, and votes; null once
     *  [close]d. */
    fun process(frame: LumaFrame): Task<*>? = client.start {
        readFrame(frame, mayLevel = true).addOnSuccessListener { candidates ->
            vote.add(candidates, SystemClock.elapsedRealtime())?.let(onDateDetected)
        }
    }

    /**
     * [frame] read as it is, then cleaned up ([DotMatrixCleanup.radiiForCrop], light then strong)
     * while no date is read; then, still none and the lines it saw tilted
     * ([DotMatrixCleanup.tiltOf]), the same again on the crop turned level, once.
     */
    private fun readFrame(frame: LumaFrame, mayLevel: Boolean): Task<List<DateOcrResult>> {
        val uprightHeight = if (frame.rotationDegrees % 180 == 0) frame.height else frame.width
        val seen = mutableListOf<Pair<String, Float>>()
        return attempt(frame, listOf(null) + DotMatrixCleanup.radiiForCrop(uprightHeight), seen)
            .continueWithTask(cleanups) { read ->
                val candidates = read.result
                val tilt = if (candidates.isEmpty() && mayLevel) DotMatrixCleanup.tiltOf(seen) else null
                if (tilt == null) return@continueWithTask Tasks.forResult(candidates)
                val level = DotMatrixCleanup.turn(frame.luma, frame.width, frame.height, -tilt)
                readFrame(LumaFrame(level, frame.width, frame.height, frame.rotationDegrees), mayLevel = false)
            }
    }

    /** One read of [frame], plain for a null radius or cleaned up, then the next of [radii] while
     *  no date is read; the lines read are added to [seen]. Clean-ups run on [cleanups]. */
    private fun attempt(frame: LumaFrame, radii: List<Int?>, seen: MutableList<Pair<String, Float>>): Task<List<DateOcrResult>> {
        val radius = radii.first()
        val pixels = if (radius == null) frame.luma else DotMatrixCleanup.clean(frame.luma, frame.width, frame.height, radius)
        return recognizer.process(frame.toInputImage(pixels)).continueWithTask(cleanups) { read ->
            val text = read.result
            text.textBlocks.flatMap { it.lines }.forEach { seen += it.text to it.angle }
            val candidates = candidatesOf(text)
            if (candidates.isNotEmpty() || radii.size == 1) Tasks.forResult(candidates) else attempt(frame, radii.drop(1), seen)
        }
    }

    private fun candidatesOf(text: Text): List<DateOcrResult> {
        val lines = text.textBlocks.flatMap { it.lines }.map { it.text }
        if (lines.isEmpty()) return emptyList()
        return DateOcrParser.parseCandidates(lines).filter { it.confidence >= DateOcrParser.MIN_CONFIDENCE }
    }

    /** Releases the ML Kit recognizer, once any read still running has finished. */
    override fun close() = client.close()
}
