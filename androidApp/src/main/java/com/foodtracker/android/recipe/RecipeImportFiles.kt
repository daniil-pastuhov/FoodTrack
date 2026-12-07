package com.foodtracker.android.recipe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.foodtracker.recipe.IMPORT_JPEG_QUALITIES
import com.foodtracker.recipe.IMPORT_MAX_EDGE
import com.foodtracker.recipe.IMPORT_THUMBNAIL_EDGE
import com.foodtracker.recipe.IMPORT_THUMBNAIL_FILE
import com.foodtracker.recipe.MAX_IMPORT_IMAGES_LIMIT
import com.foodtracker.recipe.ImportPhoto
import com.foodtracker.recipe.ImportPhotoStore
import com.foodtracker.recipe.ImportTextReader
import com.foodtracker.recipe.RecipePicture
import com.foodtracker.recipe.importPhotoBudget
import com.foodtracker.recipe.importScaledSize
import com.foodtracker.android.camera.MlKitModel
import com.foodtracker.android.camera.MlKitModels
import com.foodtracker.android.camera.ModelReadiness
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.UUID
import kotlin.coroutines.resume

/**
 * The photos of "Import from photos" on this device (owner's decisions 2026-12-06): under
 * [Context.getNoBackupFilesDir], so never in Auto Backup or a device transfer. `tray/<id>.jpg` are the
 * photos taken or picked, as prepared ([ImportPhotoPreparer]: JPEG, 2048 px at most, metadata
 * gone); `staged/<requestId>/<n>.jpg` the copies an import was sent with, kept until it settles so a
 * recovery sends the very same bytes. The first photo's thumbnail goes beside the saved row in
 * `recipe_pictures/<savedId>/photo.jpg` ([RecipePictureFiles], also out of backups).
 */
class AndroidImportPhotoStore(
    private val root: File,
    private val pictureRoot: File,
    private val nowMillis: () -> Long = System::currentTimeMillis
) : ImportPhotoStore {

    constructor(context: Context) : this(File(context.noBackupFilesDir, DIR), RecipePictureFiles.root(context))

    private val tray get() = File(root, "tray")
    private val staged get() = File(root, "staged")

    /** The tray's file for [photoId]: the app's own ids only. */
    fun trayFile(photoId: String): File? = if (SAFE_ID.matches(photoId)) File(tray, "$photoId.jpg") else null

    /** Keeps [jpeg] as a new tray photo; null when it couldn't be written. */
    suspend fun keep(jpeg: ByteArray, width: Int, height: Int): ImportPhoto? = withContext(Dispatchers.IO) {
        val id = "p" + UUID.randomUUID().toString().replace("-", "")
        val file = trayFile(id) ?: return@withContext null
        if (!tray.isDirectory && !tray.mkdirs()) return@withContext null
        if (!writeWhole(file, jpeg)) return@withContext null
        ImportPhoto(id, width, height, jpeg.size)
    }

    override suspend fun read(photoId: String): ByteArray? = withContext(Dispatchers.IO) {
        trayFile(photoId)?.takeIf { it.isFile }?.readBytes()
    }

    override suspend fun stage(requestId: String, photos: List<ByteArray>): Boolean = withContext(Dispatchers.IO) {
        if (!SAFE_ID.matches(requestId)) return@withContext false
        val folder = File(staged, requestId)
        folder.deleteRecursively()
        if (!folder.mkdirs()) return@withContext false
        val ok = photos.withIndex().all { (index, bytes) -> writeWhole(File(folder, "$index.jpg"), bytes) }
        if (!ok) folder.deleteRecursively()
        ok
    }

    override suspend fun staged(requestId: String): List<ByteArray>? = withContext(Dispatchers.IO) {
        if (!SAFE_ID.matches(requestId)) return@withContext null
        val files = File(staged, requestId).listFiles { file -> file.name.endsWith(".jpg") } ?: return@withContext null
        files.sortedBy { it.name.removeSuffix(".jpg").toIntOrNull() ?: Int.MAX_VALUE }.map { it.readBytes() }.takeIf { it.isNotEmpty() }
    }

    override suspend fun unstage(requestId: String) {
        withContext(Dispatchers.IO) { if (SAFE_ID.matches(requestId)) File(staged, requestId).deleteRecursively() }
    }

    override suspend fun thumbnail(savedId: String, jpeg: ByteArray): RecipePicture? = withContext(Dispatchers.Default) {
        val folder = RecipePictureFiles.folder(pictureRoot, savedId) ?: return@withContext null
        val square = squareThumbnail(jpeg, IMPORT_THUMBNAIL_EDGE) ?: return@withContext null
        withContext(Dispatchers.IO) {
            if (!folder.isDirectory && !folder.mkdirs()) return@withContext null
            if (writeWhole(File(folder, IMPORT_THUMBNAIL_FILE), square)) RecipePicture(IMPORT_THUMBNAIL_FILE, IMPORT_THUMBNAIL_EDGE, IMPORT_THUMBNAIL_EDGE) else null
        }
    }

    override suspend fun discard(photoIds: Collection<String>) {
        withContext(Dispatchers.IO) { photoIds.forEach { id -> trayFile(id)?.delete() } }
    }

    override suspend fun sweep(keepPhotos: Set<String>, keepRequests: Set<String>) {
        withContext(Dispatchers.IO) {
            val now = nowMillis()
            tray.listFiles()?.forEach { file ->
                if (file.name.removeSuffix(".jpg") !in keepPhotos && now - file.lastModified() >= SWEEP_GRACE_MILLIS) file.delete()
            }
            staged.listFiles()?.forEach { folder ->
                if (folder.name !in keepRequests && now - folder.lastModified() >= SWEEP_GRACE_MILLIS) folder.deleteRecursively()
            }
        }
    }

    private fun writeWhole(file: File, bytes: ByteArray): Boolean = runCatching {
        val part = File(file.parentFile, file.name + ".part")
        part.writeBytes(bytes)
        part.renameTo(file) || run { part.delete(); false }
    }.getOrDefault(false)

    companion object {
        const val DIR = "recipe_import"
        private val SAFE_ID = Regex("[A-Za-z0-9_-]{1,100}")

        /** Photos written in the last minutes may belong to a tray or an import just starting. */
        private const val SWEEP_GRACE_MILLIS = 10 * 60 * 1000L
    }
}

/**
 * A photo as an import sends it: decoded at no more than it needs, turned upright from its EXIF
 * orientation, scaled so its longer side is at most [IMPORT_MAX_EDGE] ([importScaledSize]) and
 * written as a fresh JPEG, which carries none of the original's metadata (location, camera, time),
 * at the best quality that fits its share of the budget ([importPhotoBudget]).
 */
object ImportPhotoPreparer {
    data class Prepared(val jpeg: ByteArray, val width: Int, val height: Int)

    suspend fun prepare(context: Context, uri: Uri, cap: Int): Prepared? = withContext(Dispatchers.Default) {
        runCatching {
            val resolver = context.contentResolver
            val orientation = resolver.openInputStream(uri)?.use(::orientationOf) ?: ExifInterface.ORIENTATION_NORMAL
            val bitmap = decodeSampled({ resolver.openInputStream(uri) }, IMPORT_MAX_EDGE) ?: return@runCatching null
            encode(upright(bitmap, orientation), cap)
        }.getOrNull()
    }

    suspend fun prepare(file: File, cap: Int): Prepared? = withContext(Dispatchers.Default) {
        runCatching {
            val orientation = file.inputStream().use(::orientationOf)
            val bitmap = decodeSampled({ file.inputStream() }, IMPORT_MAX_EDGE) ?: return@runCatching null
            encode(upright(bitmap, orientation), cap)
        }.getOrNull()
    }

    private fun orientationOf(stream: InputStream): Int =
        runCatching { ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
            .getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    internal fun decodeSampled(open: () -> InputStream?, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return open()?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    private fun upright(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun encode(bitmap: Bitmap, cap: Int): Prepared? {
        val (width, height) = importScaledSize(bitmap.width, bitmap.height)
        val scaled = if (width == bitmap.width && height == bitmap.height) bitmap else Bitmap.createScaledBitmap(bitmap, width, height, true)
        val budget = importPhotoBudget(cap)
        for (quality in IMPORT_JPEG_QUALITIES) {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (out.size() <= budget) return Prepared(out.toByteArray(), width, height)
        }
        // Still too large at the lowest quality: a smaller picture rather than none.
        val half = Bitmap.createScaledBitmap(scaled, maxOf(1, width / 2), maxOf(1, height / 2), true)
        val out = ByteArrayOutputStream()
        half.compress(Bitmap.CompressFormat.JPEG, IMPORT_JPEG_QUALITIES.last(), out)
        return Prepared(out.toByteArray(), half.width, half.height).takeIf { out.size() <= budget }
    }
}

/** The first photo, centre-cropped to a square of [edge] pixels, as JPEG; null when it can't be read. */
internal fun squareThumbnail(jpeg: ByteArray, edge: Int): ByteArray? {
    val bitmap = ImportPhotoPreparer.decodeSampled({ jpeg.inputStream() }, edge * 2) ?: return null
    val side = minOf(bitmap.width, bitmap.height)
    val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
    val scaled = Bitmap.createScaledBitmap(square, edge, edge, true)
    val out = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
    return out.toByteArray()
}

/**
 * Reads the text off a prepared photo with ML Kit's on-device Latin model, blocks top to bottom;
 * nothing leaves the phone. Empty when nothing could be read. The model comes from Google Play
 * services: a read first waits for it ([MlKitModels.prepare], quick once it is there) and is empty
 * when it can't come, which the import shows as a read that failed.
 */
class MlKitImportTextReader(context: Context) : ImportTextReader {
    private val appContext = context.applicationContext
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    override suspend fun read(jpeg: ByteArray): String {
        if (MlKitModels.prepare(appContext, MlKitModel.TEXT) != ModelReadiness.Ready) return ""
        val bitmap = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) } ?: return ""
        return suspendCancellableCoroutine { continuation ->
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { text ->
                    val blocks = text.textBlocks.sortedWith(compareBy({ it.boundingBox?.top ?: 0 }, { it.boundingBox?.left ?: 0 }))
                    continuation.resume(blocks.joinToString("\n") { block -> block.lines.joinToString("\n") { it.text } })
                }
                .addOnFailureListener { continuation.resume("") }
        }
    }
}


/**
 * Debug demo launches only (MainActivity, `--es demoRoute recipeImport`): recipe pages drawn in
 * code and kept as the tray's photos, so the screens show real thumbnails. Nothing is sent.
 */
object ImportDemo {
    private val pages = listOf(
        listOf("Gran's leek pie", "", "250 g flour", "125 g cold butter", "3 leeks", "2 eggs", "150 ml cream"),
        listOf("1. Rub the butter into", "the flour, add water,", "chill 30 min.", "2. Soften the leeks", "in butter, 10 min."),
        listOf("3. Line the tin, fill,", "pour over the eggs", "beaten with the cream.", "4. Bake at 190 C", "for 35 min.")
    )

    suspend fun photos(store: AndroidImportPhotoStore, count: Int): List<ImportPhoto> = withContext(Dispatchers.Default) {
        (0 until count.coerceIn(1, MAX_IMPORT_IMAGES_LIMIT)).mapNotNull { index ->
            val bitmap = Bitmap.createBitmap(768, 1024, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bitmap)
            canvas.drawColor(android.graphics.Color.rgb(246, 238, 222))
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.rgb(60, 52, 44)
                textSize = 48f
            }
            pages[index % pages.size].forEachIndexed { line, text -> canvas.drawText(text, 64f, 140f + line * 72f, paint) }
            val out = java.io.ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
            bitmap.recycle()
            store.keep(out.toByteArray(), 768, 1024)
        }
    }
}
