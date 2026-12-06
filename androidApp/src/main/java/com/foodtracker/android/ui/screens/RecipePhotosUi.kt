package com.foodtracker.android.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil.compose.AsyncImage
import com.foodtracker.android.R
import com.foodtracker.android.camera.CameraPreviewView
import com.foodtracker.android.camera.CameraScanMode
import com.foodtracker.android.recipe.ImportPhotoPreparer
import com.foodtracker.android.recipe.RecipePictureFiles
import com.foodtracker.android.ui.design.LarderButton
import com.foodtracker.android.ui.design.LarderButtonStyle
import com.foodtracker.android.ui.design.LarderDivider
import com.foodtracker.android.ui.design.LarderGroup
import com.foodtracker.android.ui.design.LarderIcon
import com.foodtracker.android.ui.design.LarderIconButton
import com.foodtracker.android.ui.design.LarderIcons
import com.foodtracker.android.ui.design.LarderListItem
import com.foodtracker.android.ui.design.LarderSheet
import com.foodtracker.android.ui.design.LarderSnackbar
import com.foodtracker.android.ui.design.SectionHeader
import com.foodtracker.android.ui.navigation.LocalLarderSnackbars
import com.foodtracker.android.ui.theme.LarderRadius
import com.foodtracker.android.ui.theme.LarderSpace
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.recipe.MAX_RECIPE_PHOTOS
import com.foodtracker.recipe.Recipe
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.recipe.recipePhotoRoom
import kotlinx.coroutines.launch
import java.io.File

/*
 * The person's own photos on a saved recipe (owner, 2026-12-06: "User should have an option to add
 * his local photo to recipe (up to 4)"; design docs/design/src/pages/photos.html; rules in shared
 * RecipePhotos.kt): the "Your photos" section at the end of the recipe, the Add sheet (camera or
 * the system photo picker), a one-shot camera, and the full-size view with Remove and Undo. The
 * photos are prepared like an import's (ImportPhotoPreparer: upright, 2048 px, a fresh JPEG with no
 * metadata), kept only beside the saved row (RecipePictureFiles) and never sent anywhere.
 */

/** Debug demo launches only (MainActivity, `demoPhotoViewer`, `demoPhotoSheet`, `demoPhotoAdding`):
 *  what the section opens with, taken once. */
internal object RecipePhotosDemo {
    @Volatile var viewerAt: Int? = null
    @Volatile var sheet: Boolean = false
    @Volatile var adding: Boolean = false
}

private fun hasCameraPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/**
 * The section of saved recipe [savedId] ([recipe] as stored), with everything it opens. Adding
 * writes each prepared photo beside the row, then hands it to [RecipeStateHolder.addRecipePhotos];
 * what isn't kept is deleted. Removing is immediate, with Undo.
 */
@Composable
internal fun RecipePhotosHost(stateHolder: RecipeStateHolder, savedId: String, recipe: Recipe) {
    val context = LocalContext.current
    val resources = context.resources
    val scope = rememberCoroutineScope()
    val snackbars = LocalLarderSnackbars.current
    val root = remember(context) { RecipePictureFiles.root(context) }
    val photos = recipe.photos
    val files = remember(savedId, photos) { photos.map { RecipePictureFiles.file(context, savedId, it) } }
    var adding by remember { mutableStateOf(RecipePhotosDemo.adding.also { RecipePhotosDemo.adding = false }) }
    var sheet by rememberSaveable { mutableStateOf(RecipePhotosDemo.sheet.also { RecipePhotosDemo.sheet = false }) }
    var camera by rememberSaveable { mutableStateOf(false) }
    var viewerAt by rememberSaveable { mutableStateOf(RecipePhotosDemo.viewerAt.also { RecipePhotosDemo.viewerAt = null }) }
    val room = recipePhotoRoom(photos.size)

    fun add(prepared: List<ImportPhotoPreparer.Prepared?>) {
        scope.launch {
            val kept = prepared.filterNotNull().mapNotNull { RecipePictureFiles.keepPhoto(root, savedId, it.jpeg, it.width, it.height) }
            val dropped = stateHolder.addRecipePhotos(savedId, kept)
            if (dropped.isNotEmpty()) RecipePictureFiles.discardPhotos(root, savedId, dropped)
            adding = false
            if (kept.size < prepared.size) snackbars.show(resources.getString(R.string.recipe_photos_failed), null, null)
        }
    }

    fun prepareAll(uris: List<Uri>) {
        val chosen = uris.take(recipePhotoRoom(stateHolder.savedRecipe(savedId)?.recipe?.photos?.size ?: MAX_RECIPE_PHOTOS))
        if (chosen.isEmpty()) return
        adding = true
        scope.launch { add(chosen.map { ImportPhotoPreparer.prepare(context, it, MAX_RECIPE_PHOTOS) }) }
    }

    // The system photo picker: images only, no storage permission, never more than the room left.
    val pickMany = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_RECIPE_PHOTOS)) { uris: List<Uri> -> prepareAll(uris) }
    val pickOne = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? -> prepareAll(listOfNotNull(uri)) }
    val openGallery: () -> Unit = {
        val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        val left = recipePhotoRoom(stateHolder.savedRecipe(savedId)?.recipe?.photos?.size ?: MAX_RECIPE_PHOTOS)
        if (left > 1) pickMany.launch(request) else if (left == 1) pickOne.launch(request)
    }

    RecipePhotosSection(
        photos = files.map { it ?: Unit },
        adding = adding,
        onAdd = { sheet = true },
        onOpen = { viewerAt = it }
    )

    if (sheet) {
        AddPhotoSheet(
            room = room,
            onTake = { sheet = false; camera = true },
            onGallery = { sheet = false; openGallery() },
            onDismiss = { sheet = false }
        )
    }
    if (camera) {
        RecipePhotoCamera(
            onClose = { camera = false },
            onGallery = { camera = false; openGallery() },
            onTaken = { file ->
                camera = false
                adding = true
                scope.launch {
                    val prepared = ImportPhotoPreparer.prepare(file, MAX_RECIPE_PHOTOS)
                    file.delete()
                    add(listOf(prepared))
                }
            }
        )
    }
    viewerAt?.let { start ->
        if (photos.isEmpty()) {
            viewerAt = null
        } else {
            RecipePhotoViewer(
                photos = files.map { it ?: Unit },
                start = start.coerceIn(0, photos.lastIndex),
                onRemove = remove@{ index ->
                    val name = photos.getOrNull(index)?.file ?: return@remove null
                    val removed = stateHolder.removeRecipePhoto(savedId, name) ?: return@remove null
                    val undo = { stateHolder.restoreRecipePhoto(savedId, removed) }
                    if (photos.size > 1) return@remove undo
                    // The last one: the view closes and the recipe's own snackbar offers Undo.
                    viewerAt = null
                    snackbars.show(resources.getString(R.string.recipe_photo_removed), resources.getString(R.string.undo_action), undo)
                    null
                },
                onClose = { pendingUndo ->
                    viewerAt = null
                    // Closed while "Photo removed" still showed: Undo stays within reach.
                    if (pendingUndo != null) {
                        snackbars.show(resources.getString(R.string.recipe_photo_removed), resources.getString(R.string.undo_action), pendingUndo)
                    }
                }
            )
        }
    }
}

/**
 * "Your photos": the header, then either the empty line and Add a photo, or the tiles (4 a row, 2
 * at large text) with the Add tile while there is room; the line at 4; the note on where they are,
 * always. [photos] are files, or painters in previews (Unit: a file that is missing). Never the
 * "made by AI" caption: these are the person's own.
 */
@Composable
internal fun RecipePhotosSection(photos: List<Any>, adding: Boolean, onAdd: () -> Unit, onOpen: (Int) -> Unit) {
    SectionHeader(stringResource(R.string.recipe_photos_header))
    if (photos.isEmpty() && !adding) {
        Text(
            stringResource(R.string.recipe_photos_empty, MAX_RECIPE_PHOTOS),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LarderButton(
            text = stringResource(R.string.recipe_photos_add),
            onClick = onAdd,
            style = LarderButtonStyle.Outline,
            leadingIcon = LarderIcons.Camera,
            modifier = Modifier.padding(top = LarderSpace.s3).fillMaxWidth()
        )
    } else {
        val large = LocalDensity.current.fontScale >= 1.3f
        val columns = if (large) 2 else 4
        val cells: List<Any?> = photos + if (photos.size < MAX_RECIPE_PHOTOS) listOf(null) else emptyList()
        Column(verticalArrangement = Arrangement.spacedBy(LarderSpace.s3)) {
            cells.chunked(columns).forEachIndexed { row, chunk ->
                Row(horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3)) {
                    chunk.forEachIndexed { column, cell ->
                        val index = row * columns + column
                        val modifier = Modifier.weight(1f).aspectRatio(1f)
                        if (cell == null) AddPhotoTile(adding, onAdd, modifier) else PhotoTile(cell, index, photos.size, modifier) { onOpen(index) }
                    }
                    repeat(columns - chunk.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (photos.size >= MAX_RECIPE_PHOTOS) {
            Text(
                stringResource(R.string.recipe_photos_full, MAX_RECIPE_PHOTOS),
                modifier = Modifier.padding(top = LarderSpace.s3),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    Row(
        Modifier.padding(top = LarderSpace.s3),
        horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2)
    ) {
        LarderIcon(LarderIcons.Smartphone, contentDescription = null, size = 16.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
        Text(
            stringResource(R.string.recipe_photos_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun PhotoTile(model: Any, index: Int, count: Int, modifier: Modifier, onClick: () -> Unit) {
    val label = stringResource(R.string.recipe_photo_desc, index + 1, count)
    Box(
        modifier
            .clip(RoundedCornerShape(LarderRadius.md))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        LarderIcon(LarderIcons.Image, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        PhotoImage(model, ContentScale.Crop, Modifier.fillMaxSize())
    }
}

@Composable
private fun PhotoImage(model: Any, scale: ContentScale, modifier: Modifier) {
    when (model) {
        is Painter -> Image(painter = model, contentDescription = null, contentScale = scale, modifier = modifier)
        is File -> AsyncImage(model = model, contentDescription = null, contentScale = scale, modifier = modifier)
        else -> Unit
    }
}

@Composable
private fun AddPhotoTile(adding: Boolean, onAdd: () -> Unit, modifier: Modifier) {
    val label = stringResource(if (adding) R.string.recipe_photos_adding else R.string.recipe_photos_add)
    val shape = RoundedCornerShape(LarderRadius.md)
    Column(
        modifier
            .clip(shape)
            .border(1.5.dp, MaterialTheme.colorScheme.outline, shape)
            .clickable(enabled = !adding, role = Role.Button, onClick = onAdd)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                if (adding) liveRegion = LiveRegionMode.Polite
            }
            .padding(LarderSpace.s2),
        verticalArrangement = Arrangement.spacedBy(LarderSpace.s1, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (adding) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
        } else {
            LarderIcon(LarderIcons.Plus, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(
                stringResource(R.string.recipe_photos_add),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                textAlign = TextAlign.Center
            )
        }
    }
}

/** "Add a photo": the camera or the system photo picker, and how many more fit. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddPhotoSheet(room: Int, onTake: () -> Unit, onGallery: () -> Unit, onDismiss: () -> Unit) {
    LarderSheet(onDismissRequest = onDismiss, title = stringResource(R.string.recipe_photos_add)) {
        AddPhotoSheetBody(room, onTake, onGallery)
    }
}

@Composable
internal fun AddPhotoSheetBody(room: Int, onTake: () -> Unit, onGallery: () -> Unit) {
    LarderGroup {
        LarderListItem(
            title = stringResource(R.string.recipe_photos_take),
            leading = { LarderIcon(LarderIcons.Camera, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            onClick = onTake
        )
        LarderDivider()
        LarderListItem(
            title = stringResource(R.string.recipe_import_gallery),
            leading = { LarderIcon(LarderIcons.Images, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            onClick = onGallery
        )
    }
    Text(
        pluralStringResource(R.plurals.recipe_photos_room, room, room),
        modifier = Modifier.padding(top = LarderSpace.s3, bottom = LarderSpace.s6),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/**
 * One photo with the camera, over everything: the import's camera (asked for here, in context),
 * the gallery at hand, and the import's "The camera is off" when refused, the gallery still
 * working. [onTaken] gets the full-size file, which it deletes once prepared.
 */
@Composable
internal fun RecipePhotoCamera(onClose: () -> Unit, onGallery: () -> Unit, onTaken: (File) -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasCameraPermission(context)) }
    var asked by rememberSaveable { mutableStateOf(false) }
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var busy by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) {
        if (!granted && !asked) {
            asked = true
            permission.launch(Manifest.permission.CAMERA)
        }
    }
    LifecycleResumeEffect(Unit) {
        granted = hasCameraPermission(context)
        onPauseOrDispose { }
    }
    val shoot: () -> Unit = shoot@{
        val camera = capture ?: return@shoot
        if (busy) return@shoot
        busy = true
        val file = File(context.cacheDir, "recipe_photo_" + System.currentTimeMillis() + ".jpg")
        camera.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(),
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) = onTaken(file)

                override fun onError(exception: ImageCaptureException) {
                    file.delete()
                    busy = false
                }
            }
        )
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (granted) {
                CameraPreviewView(
                    mode = CameraScanMode.PHOTO,
                    onBarcodeFound = {},
                    onDateFound = {},
                    dateReadIntervalMillis = { null },
                    onImageCaptureReady = { capture = it },
                    modifier = Modifier.fillMaxSize()
                )
            }
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).statusBarsPadding().padding(LarderSpace.s2),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LarderIconButton(LarderIcons.X, stringResource(R.string.recipe_close), onClose, tint = Color.White)
                    Text(
                        text = stringResource(R.string.recipe_photos_add),
                        modifier = Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White
                    )
                }
                if (!granted) {
                    ImportCameraOff(
                        modifier = Modifier.weight(1f),
                        canAsk = !asked,
                        onGallery = onGallery,
                        onAllow = { permission.launch(Manifest.permission.CAMERA) },
                        onSettings = { context.startActivity(appSettingsIntent(context)) },
                        body = stringResource(R.string.recipe_photo_camera_off_body)
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                    Box(
                        Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).navigationBarsPadding().padding(LarderSpace.s4)
                    ) {
                        LarderIconButton(
                            LarderIcons.Images,
                            stringResource(R.string.recipe_import_gallery),
                            onGallery,
                            modifier = Modifier.align(Alignment.CenterStart),
                            enabled = !busy,
                            tint = Color.White
                        )
                        val shutter = stringResource(R.string.recipe_photo_shutter)
                        Box(
                            Modifier
                                .align(Alignment.Center)
                                .size(72.dp)
                                .clip(CircleShape)
                                .border(4.dp, Color.White, CircleShape)
                                .padding(6.dp)
                                .clip(CircleShape)
                                .background(if (!busy && capture != null) Color.White else Color.White.copy(alpha = 0.3f))
                                .clickable(enabled = !busy && capture != null, role = Role.Button, onClick = shoot)
                                .semantics { contentDescription = shutter }
                        )
                    }
                }
            }
        }
    }
}

/**
 * The full-size view: black, each photo fitted whole, swipe between them, and Previous / Next too
 * (a swipe is never the only way); "2 of 3" in the bar; Remove at once (the caller offers Undo).
 * With reduced motion the buttons change the photo without sliding.
 */
@Composable
internal fun RecipePhotoViewer(photos: List<Any>, start: Int, onRemove: (Int) -> (() -> Unit)?, onClose: (pendingUndo: (() -> Unit)?) -> Unit) {
    // Over the root's snackbar host, so the view has its own for "Photo removed" and Undo.
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val message = stringResource(R.string.recipe_photo_removed)
    val undoLabel = stringResource(R.string.undo_action)
    val close = { onClose(pending) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        RecipePhotoViewerContent(
            photos = photos,
            start = start,
            onRemove = { index ->
                val undo = onRemove(index)
                if (undo != null) {
                    pending = undo
                    scope.launch {
                        snackbar.currentSnackbarData?.dismiss()
                        val result = snackbar.showSnackbar(message, undoLabel, duration = SnackbarDuration.Long)
                        if (pending === undo) pending = null
                        if (result == SnackbarResult.ActionPerformed) undo()
                    }
                }
            },
            onClose = close,
            snackbar = snackbar
        )
    }
}

@Composable
internal fun RecipePhotoViewerContent(
    photos: List<Any>,
    start: Int,
    onRemove: (Int) -> Unit,
    onClose: () -> Unit,
    snackbar: SnackbarHostState = remember { SnackbarHostState() }
) {
    val pager = rememberPagerState(initialPage = start) { photos.size }
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotion()
    val page = pager.currentPage.coerceIn(0, (photos.size - 1).coerceAtLeast(0))
    fun go(to: Int) {
        scope.launch { if (reducedMotion) pager.scrollToPage(to) else pager.animateScrollToPage(to) }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), key = { photos.getOrNull(it)?.hashCode() ?: it }) { index ->
            val label = stringResource(R.string.recipe_photo_desc, index + 1, photos.size)
            Box(Modifier.fillMaxSize().semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                photos.getOrNull(index)?.let { PhotoImage(it, ContentScale.Fit, Modifier.fillMaxSize()) }
            }
        }
        Row(
            Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).statusBarsPadding().padding(LarderSpace.s2),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LarderIconButton(LarderIcons.X, stringResource(R.string.recipe_close), onClose, tint = Color.White)
            Text(
                text = stringResource(R.string.recipe_photo_count, page + 1, photos.size),
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                textAlign = TextAlign.Center
            )
            LarderIconButton(LarderIcons.Trash2, stringResource(R.string.recipe_photo_remove), { onRemove(page) }, tint = Color.White)
        }
        SnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = LarderSpace.s4, end = LarderSpace.s4, bottom = 88.dp)
        ) { data -> LarderSnackbar(data) }
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(LarderSpace.s4),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (page > 0) {
                LarderIconButton(LarderIcons.ChevronLeft, stringResource(R.string.recipe_photo_previous), { go(page - 1) }, tint = Color.White,
                    modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), CircleShape))
            } else {
                Spacer(Modifier.size(48.dp))
            }
            if (page < photos.lastIndex) {
                LarderIconButton(LarderIcons.ChevronRight, stringResource(R.string.recipe_photo_next), { go(page + 1) }, tint = Color.White,
                    modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), CircleShape))
            }
        }
    }
}

// --- Previews (fixed sample data) -------------------------------------------------------------

@Composable
private fun SectionPreview(photos: Int, adding: Boolean = false) = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(Modifier.widthIn(max = 640.dp).padding(LarderSpace.s4)) {
            RecipePhotosSection(List(photos) { SampleDishPainter(it, 1200f, 1600f) }, adding, onAdd = {}, onOpen = {})
        }
    }
}

@PreviewLightDark
@Composable
internal fun RecipePhotosEmptyPreview() = SectionPreview(0)

@PreviewLightDark
@Composable
internal fun RecipePhotosSomePreview() = SectionPreview(3)

@Preview
@Composable
internal fun RecipePhotosFullPreview() = SectionPreview(4)

@Preview
@Composable
internal fun RecipePhotosAddingPreview() = SectionPreview(2, adding = true)

@Preview(fontScale = 1.5f)
@Composable
internal fun RecipePhotosLargeTextPreview() = SectionPreview(3)

@Preview(locale = "ru")
@Composable
internal fun RecipePhotosRussianPreview() = SectionPreview(2)

@PreviewLightDark
@Composable
internal fun AddPhotoSheetPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(LarderSpace.s4)) {
            Text(stringResource(R.string.recipe_photos_add), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = LarderSpace.s3))
            AddPhotoSheetBody(room = 2, onTake = {}, onGallery = {})
        }
    }
}

@Preview(heightDp = 700)
@Composable
internal fun RecipePhotoViewerPreview() = LarderTheme {
    RecipePhotoViewerContent(List(3) { SampleDishPainter(it, 1200f, 1600f) }, start = 1, onRemove = {}, onClose = {})
}

@Preview(heightDp = 700)
@Composable
internal fun RecipePhotoCameraOffPreview() = LarderTheme {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        ImportCameraOff(
            modifier = Modifier.fillMaxSize(),
            canAsk = false,
            onGallery = {},
            onAllow = {},
            onSettings = {},
            body = stringResource(R.string.recipe_photo_camera_off_body)
        )
    }
}
