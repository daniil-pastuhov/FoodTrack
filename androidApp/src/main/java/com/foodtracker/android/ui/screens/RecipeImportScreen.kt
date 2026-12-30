package com.foodtracker.android.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.foodtracker.android.R
import com.foodtracker.android.camera.CameraPreviewView
import com.foodtracker.android.camera.CameraScanMode
import com.foodtracker.android.recipe.AndroidImportPhotoStore
import com.foodtracker.android.recipe.ImportPhotoPreparer
import com.foodtracker.android.ui.design.LarderButton
import com.foodtracker.android.ui.design.LarderButtonStyle
import com.foodtracker.android.ui.design.LarderCallout
import com.foodtracker.android.ui.design.LarderCalloutKind
import com.foodtracker.android.ui.design.LarderDivider
import com.foodtracker.android.ui.design.LarderGroup
import com.foodtracker.android.ui.design.LarderIcon
import com.foodtracker.android.ui.design.LarderIconButton
import com.foodtracker.android.ui.design.LarderIcons
import com.foodtracker.android.ui.design.LarderPrimaryAction
import com.foodtracker.android.ui.design.LarderSegmented
import com.foodtracker.android.ui.design.LarderSheet
import com.foodtracker.android.ui.design.LarderTopBar
import com.foodtracker.android.ui.design.SectionHeader
import com.foodtracker.android.ui.navigation.LocalReviewPrompter
import com.foodtracker.android.ui.theme.LarderRadius
import com.foodtracker.android.ui.theme.LarderSpace
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.android.util.languageDisplayName
import com.foodtracker.recipe.AccountKind
import com.foodtracker.recipe.AccountState
import com.foodtracker.recipe.ImportAction
import com.foodtracker.recipe.ImportBatch
import com.foodtracker.recipe.ImportDeviceRead
import com.foodtracker.recipe.ImportFailure
import com.foodtracker.recipe.ImportLanguage
import com.foodtracker.recipe.ImportPhoto
import com.foodtracker.recipe.ImportProblem
import com.foodtracker.recipe.ImportProgress
import com.foodtracker.recipe.ImportTerms
import com.foodtracker.recipe.ImportTray
import com.foodtracker.recipe.ImportedFrom
import com.foodtracker.recipe.OnDeviceAvailability
import com.foodtracker.recipe.PaidUiState
import com.foodtracker.recipe.Recipe
import com.foodtracker.recipe.RecipeEvent
import com.foodtracker.recipe.RecipeIngredient
import com.foodtracker.recipe.RecipeSource
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.recipe.RecipeUiState
import com.foodtracker.recipe.ServerAsk
import com.foodtracker.recipe.ServerIssue
import com.foodtracker.recipe.importCheckOffers
import com.foodtracker.recipe.importFallbackTitle
import com.foodtracker.recipe.importLanguageOf
import com.foodtracker.recipe.importPrivacyIsServer
import kotlinx.coroutines.launch
import java.io.File

/*
 * "Import from photos" (owner's decisions 2026-12-06; design docs/design/src/pages/import.html):
 * the camera with its numbered tray ([RecipeImportCameraScreen]), the review of the photos with
 * the language and the readers ([RecipeImportScreen]), and the phone's read, always checked before
 * it is saved ([RecipeImportCheckScreen]). The rules are shared (RecipeImport.kt).
 */

// --- Wording ------------------------------------------------------------------------------------

/** A failure's title (null for a one-line message) and text, with what it took said as the reply
 *  said it ([ImportProblem.taken]). Never a refund promise. */
internal fun importProblemText(resources: Resources, problem: ImportProblem): Pair<String?, String> {
    val taken = if (problem.taken > 0) {
        resources.getQuantityString(R.plurals.recipe_import_used, problem.taken, problem.taken)
    } else {
        resources.getString(R.string.recipe_import_nothing_taken)
    }
    fun with(body: Int) = resources.getString(body) + " " + taken
    return when (problem.failure) {
        ImportFailure.NO_RECIPE -> resources.getString(R.string.recipe_import_no_recipe_title) to with(R.string.recipe_import_no_recipe_body)
        ImportFailure.UNREADABLE -> {
            val count = problem.unreadPhotos.size.coerceAtLeast(1)
            resources.getQuantityString(R.plurals.recipe_import_unreadable_title, count, photoNumbers(problem.unreadPhotos)) to
                with(R.string.recipe_import_unreadable_body)
        }
        ImportFailure.SEVERAL -> resources.getString(R.string.recipe_import_several_title) to with(R.string.recipe_import_several_body)
        ImportFailure.REFUSED -> resources.getString(R.string.recipe_import_refused_title) to with(R.string.recipe_import_refused_body)
        ImportFailure.TOO_LARGE -> resources.getString(R.string.recipe_import_too_large_title) to with(R.string.recipe_import_too_large_body)
        ImportFailure.UNAVAILABLE -> resources.getString(R.string.recipe_import_unavailable_title) to with(R.string.recipe_import_unavailable_body)
        ImportFailure.UPLOAD_FAILED -> null to with(R.string.recipe_import_upload_failed)
        ImportFailure.FAILED -> null to with(R.string.recipe_import_failed)
        ImportFailure.LIMIT_TODAY -> null to resources.getString(R.string.recipe_failed_limit_today)
        ImportFailure.TROUBLE_TODAY -> null to resources.getString(R.string.recipe_failed_trouble_today)
        ImportFailure.BUSY -> null to resources.getString(R.string.recipe_failed_server_busy)
        ImportFailure.RATE_LIMITED -> null to resources.getString(R.string.recipe_failed_rate_limited)
        ImportFailure.LANGUAGE_NEEDS_UPDATE -> null to resources.getString(R.string.recipe_language_needs_update)
    }
}

/** Says a change aloud to a screen reader (a photo taken, a photo moved), where nothing on screen
 *  says it in a place that has focus. */
@Suppress("DEPRECATION")
private fun announce(view: android.view.View, text: String) = view.announceForAccessibility(text)

/** "1", or "1, 3": photo numbers as people count them. */
internal fun photoNumbers(indices: List<Int>): String = indices.ifEmpty { listOf(0) }.joinToString(", ") { (it + 1).toString() }

/** A language's name for "Translate into German" and the device's language line. */
internal fun importLanguageName(code: String): String = languageDisplayName(code).replaceFirstChar { it.titlecase() }

// --- Camera -------------------------------------------------------------------------------------

private fun hasCamera(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/**
 * Collecting: the camera with a numbered tray, the shutter, the gallery (Android's photo picker:
 * images only, no storage permission) and Next. The camera is asked for here, in context; refused,
 * the gallery still works. Every photo is prepared on the device at once (2048 px, JPEG, metadata
 * gone: [ImportPhotoPreparer]) and only that copy is kept.
 */
@Composable
fun RecipeImportCameraScreen(stateHolder: RecipeStateHolder, onClose: () -> Unit, onNext: () -> Unit) {
    val state by stateHolder.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    val resources = context.resources
    val scope = rememberCoroutineScope()
    val store = remember { AndroidImportPhotoStore(context) }
    val photos = state.importTray.photos
    val cap = state.importCap
    var granted by remember { mutableStateOf(hasCamera(context)) }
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
        granted = hasCamera(context)
        onPauseOrDispose { }
    }

    suspend fun keepAll(prepared: List<ImportPhotoPreparer.Prepared>) {
        val kept = prepared.mapNotNull { store.keep(it.jpeg, it.width, it.height) }
        stateHolder.addImportPhotos(kept)
    }

    val room = ImportBatch.room(photos.size, cap)
    val pickMany = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(maxOf(2, cap))) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val chosen = uris.take(ImportBatch.room(stateHolder.uiState.value.importTray.photos.size, cap))
            keepAll(chosen.mapNotNull { ImportPhotoPreparer.prepare(context, it, cap) })
            busy = false
            onNext()
        }
    }
    val pickOne = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            keepAll(listOfNotNull(ImportPhotoPreparer.prepare(context, uri, cap)))
            busy = false
            onNext()
        }
    }
    val openGallery: () -> Unit = {
        val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        if (room > 1) pickMany.launch(request) else if (room == 1) pickOne.launch(request)
    }
    val shoot: () -> Unit = shoot@{
        val camera = capture ?: return@shoot
        if (busy || room <= 0) return@shoot
        busy = true
        val file = File(context.cacheDir, "import_" + System.currentTimeMillis() + ".jpg")
        camera.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(),
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    scope.launch {
                        val prepared = ImportPhotoPreparer.prepare(file, cap)
                        file.delete()
                        if (prepared != null) {
                            keepAll(listOf(prepared))
                            val number = stateHolder.uiState.value.importTray.photos.size
                            announce(view, resources.getString(R.string.recipe_import_taken, number, cap))
                        }
                        busy = false
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    file.delete()
                    busy = false
                }
            }
        )
    }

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
                Modifier.fillMaxWidth().statusBarsPadding().padding(LarderSpace.s2),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LarderIconButton(LarderIcons.X, stringResource(R.string.back_content_description), onClose, tint = Color.White)
                Text(
                    text = stringResource(R.string.recipe_import_title),
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White
                )
            }
            if (!granted) {
                ImportCameraOff(
                    modifier = Modifier.weight(1f),
                    canAsk = !asked,
                    onGallery = openGallery,
                    onAllow = { permission.launch(Manifest.permission.CAMERA) },
                    onSettings = { context.startActivity(appSettingsIntent(context)) }
                )
            } else {
                Spacer(Modifier.weight(1f))
                CameraHint(
                    text = when {
                        room <= 0 -> stringResource(R.string.recipe_import_full, cap)
                        photos.isEmpty() -> stringResource(R.string.recipe_import_camera_empty, cap)
                        else -> stringResource(R.string.recipe_import_camera_hint)
                    }
                )
            }
            CameraBar(photos = photos, cap = cap, granted = granted, busy = busy, onShoot = shoot, onGallery = openGallery, onNext = onNext)
        }
    }
}

@Composable
private fun CameraHint(text: String) {
    Text(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = LarderSpace.s6, vertical = LarderSpace.s3)
            .semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium,
        color = Color.White,
        textAlign = TextAlign.Center
    )
}

@Composable
private fun CameraBar(
    photos: List<ImportPhoto>,
    cap: Int,
    granted: Boolean,
    busy: Boolean,
    onShoot: () -> Unit,
    onGallery: () -> Unit,
    onNext: () -> Unit
) {
    val room = ImportBatch.room(photos.size, cap)
    Column(
        Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).navigationBarsPadding().padding(vertical = LarderSpace.s3),
        verticalArrangement = Arrangement.spacedBy(LarderSpace.s3)
    ) {
        if (photos.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = LarderSpace.s4),
                horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2)
            ) {
                itemsIndexed(photos, key = { _, photo -> photo.id }) { index, photo ->
                    PhotoTile(photo, index, photos.size, Modifier.size(56.dp), unread = false)
                }
            }
        }
        // The shutter in the middle whatever is beside it; Next only once there is a photo.
        Box(Modifier.fillMaxWidth().padding(horizontal = LarderSpace.s4)) {
            LarderIconButton(
                LarderIcons.Images,
                stringResource(R.string.recipe_import_gallery),
                onGallery,
                modifier = Modifier.align(Alignment.CenterStart),
                enabled = room > 0 && !busy,
                tint = Color.White
            )
            val shutterLabel = stringResource(R.string.recipe_import_take, photos.size + 1)
            val canShoot = granted && room > 0 && !busy
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(72.dp)
                    .clip(CircleShape)
                    .border(4.dp, Color.White, CircleShape)
                    .padding(6.dp)
                    .clip(CircleShape)
                    .background(if (canShoot) Color.White else Color.White.copy(alpha = 0.3f))
                    .clickable(enabled = canShoot, role = Role.Button, onClick = onShoot)
                    .semantics { contentDescription = shutterLabel }
            )
            if (photos.isNotEmpty()) {
                LarderButton(
                    text = stringResource(R.string.recipe_import_next, photos.size),
                    onClick = onNext,
                    modifier = Modifier.align(Alignment.CenterEnd),
                    enabled = !busy,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
internal fun ImportCameraOff(
    modifier: Modifier,
    canAsk: Boolean,
    onGallery: () -> Unit,
    onAllow: () -> Unit,
    onSettings: () -> Unit,
    /** What still works: the import's photos of a recipe, or one photo for a saved recipe. */
    body: String = stringResource(R.string.recipe_import_camera_off_body)
) {
    Column(
        modifier.fillMaxWidth().padding(LarderSpace.s6),
        verticalArrangement = Arrangement.spacedBy(LarderSpace.s3, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        LarderIcon(LarderIcons.CameraOff, contentDescription = null, size = 40.dp, tint = Color.White)
        Text(stringResource(R.string.camera_off_title), style = MaterialTheme.typography.titleLarge, color = Color.White, textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodyLarge, color = Color.White, textAlign = TextAlign.Center)
        LarderButton(text = stringResource(R.string.recipe_import_choose_gallery), onClick = onGallery, leadingIcon = LarderIcons.Images)
        LarderButton(
            text = stringResource(if (canAsk) R.string.camera_off_allow else R.string.camera_off_open_settings),
            onClick = if (canAsk) onAllow else onSettings,
            style = LarderButtonStyle.Outline
        )
    }
}

/** A photo of the tray: the picture (from its prepared file), its number, and a red ring when our
 *  server couldn't read it. One image element to a screen reader: "Photo 2 of 3". */
@Composable
private fun PhotoTile(photo: ImportPhoto, index: Int, count: Int, modifier: Modifier, unread: Boolean) {
    val context = LocalContext.current
    val file = remember(photo.id) { AndroidImportPhotoStore(context).trayFile(photo.id)?.takeIf { it.isFile } }
    val label = stringResource(R.string.recipe_import_photo, index + 1, count)
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(LarderRadius.md)
    Box(
        modifier
            .clip(shape)
            .background(scheme.surfaceContainerHighest)
            .then(if (unread) Modifier.border(3.dp, scheme.error, shape) else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        LarderIcon(LarderIcons.Image, contentDescription = null, tint = scheme.onSurfaceVariant)
        if (file != null) {
            AsyncImage(model = file, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Box(
            Modifier
                .align(Alignment.TopStart)
                .padding(LarderSpace.s1)
                .size(22.dp)
                .clip(CircleShape)
                .background(if (unread) scheme.error else scheme.inverseSurface),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = (index + 1).toString(),
                style = MaterialTheme.typography.labelSmall,
                color = if (unread) scheme.onError else scheme.inverseOnSurface
            )
        }
    }
}

// --- Review ---------------------------------------------------------------------------------------

/** What the review screen does; previews pass none. */
internal class ImportScreenActions(
    val onRemove: (Int) -> Unit = {},
    val onMove: (Int, Boolean) -> Unit = { _, _ -> },
    val onAddPhotos: () -> Unit = {},
    val onTranslate: (Boolean) -> Unit = {},
    val onServer: () -> Unit = {},
    val onDevice: () -> Unit = {},
    val onBuy: () -> Unit = {},
    val onWriteOwn: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onDismissProblem: () -> Unit = {}
)

/**
 * The photos in page order, the language, the privacy sentence and the readers
 * ([RecipeUiState.importActions]): our server first while it can read, "Try on this device first"
 * under Other ways; otherwise the phone; Buy where buying helps. While our server reads, the
 * reading screen; the person may leave, and the recipe waits on the Recipes tab.
 */
@Composable
fun RecipeImportScreen(
    stateHolder: RecipeStateHolder,
    bottomClearance: Dp,
    onBack: () -> Unit,
    onAddPhotos: () -> Unit,
    onDeviceRead: () -> Unit,
    onWriteOwn: () -> Unit
) {
    val state by stateHolder.uiState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(stateHolder) {
        stateHolder.refresh()
        stateHolder.onRecipeTabShown()
        stateHolder.setOnScreen(true)
        onPauseOrDispose { stateHolder.setOnScreen(false) }
    }
    RecipeEventEffect(
        state = state,
        stateHolder = stateHolder,
        onRetryDevice = stateHolder::readImportOnDevice,
        onRetryServer = stateHolder::importOnServer,
        onImportScreen = true
    )
    RecipeImportContent(
        state = state,
        bottom = bottomClearance,
        onBack = onBack,
        actions = ImportScreenActions(
            onRemove = stateHolder::removeImportPhoto,
            onMove = stateHolder::moveImportPhoto,
            onAddPhotos = onAddPhotos,
            onTranslate = stateHolder::setImportTranslate,
            onServer = stateHolder::importOnServer,
            onDevice = {
                stateHolder.readImportOnDevice()
                onDeviceRead()
            },
            onBuy = stateHolder::openPacks,
            onWriteOwn = onWriteOwn,
            onRetry = { stateHolder.retryServer(ServerAsk.IMPORT) },
            onDismissProblem = { stateHolder.showImportProblem(null) }
        )
    )
    RecipePaidOverlays(state, stateHolder)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecipeImportContent(state: RecipeUiState, bottom: Dp, onBack: () -> Unit, actions: ImportScreenActions) {
    val view = LocalView.current
    val resources = LocalContext.current.resources
    var reordering by rememberSaveable { mutableStateOf(false) }
    val tray = state.importTray
    val photos = tray.photos
    val paid = state.paid
    val perRow = if (LocalDensity.current.fontScale >= 1.5f) 2 else 3
    Scaffold(
        topBar = { LarderTopBar(title = stringResource(R.string.recipe_import_title), onBack = onBack) },
        containerColor = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()), contentAlignment = Alignment.TopCenter) {
            val progress = paid.importing
            if (progress != null) {
                ImportReading(progress, bottom)
                return@Box
            }
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = LarderSpace.s4, end = LarderSpace.s4, top = LarderSpace.s2, bottom = bottom),
                verticalArrangement = Arrangement.spacedBy(LarderSpace.s3)
            ) {
                tray.problem?.takeIf { it.isCallout }?.let { problem ->
                    val (title, body) = importProblemText(resources, problem)
                    LarderCallout(kind = LarderCalloutKind.Error, title = title, message = body, onDismiss = actions.onDismissProblem)
                }
                ImportIssueCallout(state, actions)
                SectionHeader(
                    text = stringResource(R.string.recipe_import_photos) + " · " + stringResource(R.string.recipe_import_count, photos.size, state.importCap),
                    first = true,
                    trailing = if (photos.size > 1) ({
                        LarderButton(
                            text = stringResource(R.string.recipe_import_reorder),
                            onClick = { reordering = true },
                            style = LarderButtonStyle.Text,
                            maxLines = 1
                        )
                    }) else null
                )
                val unread = tray.problem?.takeIf { it.failure == ImportFailure.UNREADABLE }?.unreadPhotos.orEmpty()
                val canAdd = ImportBatch.room(photos.size, state.importCap) > 0
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2),
                    verticalArrangement = Arrangement.spacedBy(LarderSpace.s2),
                    maxItemsInEachRow = perRow
                ) {
                    val tileModifier = Modifier.weight(1f).aspectRatio(0.75f)
                    photos.forEachIndexed { index, photo ->
                        Box(tileModifier) {
                            PhotoTile(photo, index, photos.size, Modifier.fillMaxSize(), unread = index in unread)
                            LarderIconButton(
                                icon = LarderIcons.X,
                                contentDescription = stringResource(R.string.recipe_import_remove, index + 1),
                                onClick = { actions.onRemove(index) },
                                modifier = Modifier.align(Alignment.TopEnd),
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    if (canAdd) {
                        Box(
                            tileModifier
                                .clip(RoundedCornerShape(LarderRadius.md))
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(LarderRadius.md))
                                .clickable(role = Role.Button, onClick = actions.onAddPhotos),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(LarderSpace.s2)) {
                                LarderIcon(LarderIcons.Camera, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text(
                                    stringResource(R.string.recipe_import_add),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                    // Keeps the last row's tiles their width.
                    val shown = photos.size + if (canAdd) 1 else 0
                    repeat((perRow - shown % perRow) % perRow) { Spacer(tileModifier) }
                }
                SectionHeader(text = stringResource(R.string.recipe_import_language))
                LarderSegmented(
                    options = ImportLanguage.entries,
                    selected = importLanguageOf(tray.translate),
                    onSelect = { actions.onTranslate(it == ImportLanguage.TRANSLATE) },
                    label = {
                        when (it) {
                            ImportLanguage.AS_IN_PHOTOS -> stringResource(R.string.recipe_import_keep_language)
                            ImportLanguage.TRANSLATE -> stringResource(R.string.recipe_import_translate, importLanguageName(state.language))
                        }
                    },
                    fill = true
                )
                ImportPrivacy(importPrivacyIsServer(paid.available, paid.importTerms))
                ImportReaders(state, actions)
            }
        }
    }
    if (reordering) {
        ReorderSheet(
            photos = photos,
            onMove = { index, up ->
                val to = if (up) index - 1 else index + 1
                actions.onMove(index, up)
                announce(view, resources.getString(R.string.recipe_import_moved, index + 1, to + 1))
            },
            onDismiss = { reordering = false }
        )
    }
}

/** Offline or paused: what the readers below still do. */
@Composable
private fun ImportIssueCallout(state: RecipeUiState, actions: ImportScreenActions) {
    val paid = state.paid
    if (paid.importTerms == null || !paid.available) return
    when (paid.issue) {
        ServerIssue.OFFLINE, ServerIssue.BUSY -> LarderCallout(
            kind = LarderCalloutKind.Info,
            title = stringResource(R.string.recipe_offline_title),
            message = if (state.importDeviceReady) stringResource(R.string.recipe_import_offline_body) else null,
            actionLabel = stringResource(R.string.recipe_try_again),
            onAction = actions.onRetry
        )
        ServerIssue.PAUSED -> LarderCallout(
            kind = LarderCalloutKind.Info,
            title = stringResource(R.string.recipe_paused_title),
            message = stringResource(R.string.recipe_paused_body_none)
        )
        null -> Unit
    }
}

@Composable
private fun ImportPrivacy(server: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2), modifier = Modifier.padding(top = LarderSpace.s2)) {
        LarderIcon(LarderIcons.ShieldCheck, contentDescription = null, size = 18.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = stringResource(if (server) R.string.recipe_import_privacy else R.string.recipe_import_privacy_device),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** The readers: the primary, its caption, then Other ways, as the form's action group. */
@Composable
private fun ColumnScope.ImportReaders(state: RecipeUiState, actions: ImportScreenActions) {
    val readers = state.importActions
    val terms = state.paid.importTerms
    val ready = state.importTray.photos.isNotEmpty() && !state.isImporting
    val free = stringResource(R.string.recipe_cost_free)
    if (readers.tooFew && terms != null) {
        val balance = state.paid.balance ?: 0
        LarderCallout(
            kind = LarderCalloutKind.Info,
            message = stringResource(
                R.string.recipe_import_too_few,
                pluralStringResource(R.plurals.recipe_cost_recipes, terms.cost, terms.cost),
                pluralStringResource(R.plurals.recipe_cost_recipes, balance, balance)
            )
        )
    }
    when (readers.primary) {
        ImportAction.SERVER -> LarderPrimaryAction(
            text = stringResource(R.string.recipe_import_go),
            icon = LarderIcons.Sparkles,
            onClick = actions.onServer,
            cost = terms?.let { pluralStringResource(R.plurals.recipe_cost_recipes, it.cost, it.cost) },
            enabled = ready,
            modifier = Modifier.fillMaxWidth()
        )
        ImportAction.DEVICE -> {
            LarderPrimaryAction(
                text = stringResource(R.string.recipe_import_device),
                icon = LarderIcons.Smartphone,
                onClick = actions.onDevice,
                cost = free,
                enabled = ready,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = stringResource(R.string.recipe_import_device_caption),
                modifier = Modifier.fillMaxWidth().padding(horizontal = LarderSpace.s2),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        ImportAction.BUY -> LarderPrimaryAction(
            text = stringResource(R.string.recipe_buy),
            icon = LarderIcons.Ticket,
            onClick = actions.onBuy,
            modifier = Modifier.fillMaxWidth()
        )
        ImportAction.WRITE_OWN, null -> Unit
    }
    if (readers.secondary.isEmpty()) return
    val tiles = otherWayTiles()
    SectionHeader(text = stringResource(R.string.recipe_other_ways))
    LarderGroup {
        readers.secondary.forEachIndexed { index, way ->
            if (index > 0) LarderDivider()
            when (way) {
                ImportAction.DEVICE -> RouteRow(
                    icon = LarderIcons.Smartphone,
                    title = stringResource(R.string.recipe_import_device_first),
                    supporting = freeLine(free, stringResource(R.string.recipe_import_device_caption)),
                    onClick = actions.onDevice,
                    enabled = ready,
                    tiles = tiles
                )
                ImportAction.BUY -> RouteRow(
                    icon = LarderIcons.Ticket,
                    title = stringResource(R.string.recipe_buy),
                    supporting = null,
                    onClick = actions.onBuy,
                    tiles = tiles,
                    chevron = true
                )
                ImportAction.WRITE_OWN -> RouteRow(
                    icon = LarderIcons.NotebookPen,
                    title = stringResource(R.string.recipe_import_write_own),
                    supporting = freeLine(free, null),
                    onClick = actions.onWriteOwn,
                    tiles = tiles,
                    chevron = true
                )
                ImportAction.SERVER -> Unit
            }
        }
    }
}

/** Our server reading: sending, then reading; no Stop (it goes on once it has the photos). */
@Composable
private fun ImportReading(progress: ImportProgress, bottom: Dp) {
    Writing(
        title = stringResource(if (progress.sending) R.string.recipe_import_sending else R.string.recipe_import_reading),
        body = pluralStringResource(R.plurals.recipe_import_fact_photos, progress.photos, progress.photos) + ". " +
            stringResource(R.string.recipe_import_reading_body),
        bottom = bottom
    )
}

/** Reorder without dragging: Move up and Move down on every photo, each move read out. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReorderSheet(photos: List<ImportPhoto>, onMove: (Int, Boolean) -> Unit, onDismiss: () -> Unit) {
    LarderSheet(onDismissRequest = onDismiss, title = stringResource(R.string.recipe_import_reorder_title)) {
        Text(
            text = stringResource(R.string.recipe_import_reorder_note),
            modifier = Modifier.padding(bottom = LarderSpace.s3),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LarderGroup {
            photos.forEachIndexed { index, photo ->
                if (index > 0) LarderDivider()
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = LarderSpace.s3, vertical = LarderSpace.s2),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3)
                ) {
                    PhotoTile(photo, index, photos.size, Modifier.size(56.dp), unread = false)
                    Text(
                        stringResource(R.string.recipe_import_photo, index + 1, photos.size),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    LarderIconButton(LarderIcons.ArrowUp, stringResource(R.string.recipe_import_move_up, index + 1), { onMove(index, true) }, enabled = index > 0)
                    LarderIconButton(LarderIcons.ArrowDown, stringResource(R.string.recipe_import_move_down, index + 1), { onMove(index, false) }, enabled = index < photos.lastIndex)
                }
            }
        }
        LarderButton(
            text = stringResource(R.string.recipe_done),
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth().padding(vertical = LarderSpace.s4)
        )
    }
}

// --- Check the result (the phone's read) -----------------------------------------------------------

/**
 * The phone's read, never saved unchecked: being read (Stop), the recipe to check (Save, "Not
 * right? Read it on our server" while it can, Edit), or why it couldn't (failed, a language it
 * doesn't read), with our server's reader and "Write it down from the text found".
 */
@Composable
fun RecipeImportCheckScreen(
    stateHolder: RecipeStateHolder,
    bottomClearance: Dp,
    onBack: () -> Unit,
    onSaved: (String) -> Unit,
    onServerRead: () -> Unit,
    onWriteOwn: (String) -> Unit,
    onEdit: (String) -> Unit
) {
    val state by stateHolder.uiState.collectAsStateWithLifecycle()
    val reviewPrompter = LocalReviewPrompter.current
    val resources = LocalContext.current.resources
    LifecycleResumeEffect(stateHolder) {
        stateHolder.setOnScreen(true)
        onPauseOrDispose { stateHolder.setOnScreen(false) }
    }
    RecipeImportCheckContent(
        state = state,
        bottom = bottomClearance,
        onBack = {
            stateHolder.stopImportRead()
            stateHolder.dismissImportRead()
            onBack()
        },
        onStop = {
            stateHolder.stopImportRead()
            onBack()
        },
        onSave = {
            stateHolder.saveImportRead()?.let { id ->
                // Leaving a recipe just read is a good moment, as for one just written.
                reviewPrompter?.onRecipeEvent(RecipeEvent.Written(id))
                onSaved(id)
            }
        },
        onServer = {
            stateHolder.dismissImportRead()
            stateHolder.importOnServer()
            onServerRead()
        },
        onWriteOwn = { onWriteOwn(stateHolder.importTextForOwnRecipe()) },
        onEdit = {
            val ready = stateHolder.uiState.value.importTray.device as? ImportDeviceRead.Ready
            if (ready != null) onEdit(importReadAsText(resources, ready.recipe))
        }
    )
}

/** The read recipe as text for the own-recipe editor: its title, then ingredients and method. */
internal fun importReadAsText(resources: Resources, recipe: Recipe): String =
    recipe.title + "\n\n" + com.foodtracker.recipe.importRecipeAsText(recipe, resources.getString(R.string.recipe_ingredients), resources.getString(R.string.recipe_method))

@Composable
internal fun RecipeImportCheckContent(
    state: RecipeUiState,
    bottom: Dp,
    onBack: () -> Unit,
    onStop: () -> Unit,
    onSave: () -> Unit,
    onServer: () -> Unit,
    onWriteOwn: () -> Unit,
    onEdit: () -> Unit
) {
    val read = state.importTray.device
    val offers = importCheckOffers(state.importActions)
    val cost = state.paid.importTerms?.cost
    Scaffold(
        topBar = { LarderTopBar(title = stringResource(R.string.own_recipe_review_title), onBack = onBack) },
        containerColor = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()), contentAlignment = Alignment.TopCenter) {
            when (read) {
                null, ImportDeviceRead.Reading -> Writing(
                    title = stringResource(R.string.recipe_import_reading_device),
                    body = stringResource(R.string.recipe_import_reading_device_body),
                    bottom = bottom,
                    onStop = onStop
                )
                is ImportDeviceRead.Ready -> Box(Modifier.widthIn(max = 640.dp)) {
                    RecipeDocument(
                        recipe = read.recipe,
                        topContent = {
                            LarderCallout(
                                kind = LarderCalloutKind.Info,
                                message = stringResource(R.string.recipe_import_check_note),
                                modifier = Modifier.padding(bottom = LarderSpace.s4)
                            )
                        },
                        endContent = {
                            Column(
                                Modifier.fillMaxWidth().padding(top = LarderSpace.s4, bottom = bottom),
                                verticalArrangement = Arrangement.spacedBy(LarderSpace.s2)
                            ) {
                                LarderButton(text = stringResource(R.string.own_recipe_save_recipe), onClick = onSave, modifier = Modifier.fillMaxWidth())
                                if (offers.server && cost != null) {
                                    LarderButton(
                                        text = stringResource(R.string.recipe_import_on_server) + " · " + pluralStringResource(R.plurals.recipe_cost_recipes, cost, cost),
                                        onClick = onServer,
                                        style = LarderButtonStyle.Outline,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                LarderButton(
                                    text = stringResource(R.string.own_recipe_edit),
                                    onClick = onEdit,
                                    style = LarderButtonStyle.Text,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    )
                }
                is ImportDeviceRead.Failed, is ImportDeviceRead.Language -> {
                    val language = (read as? ImportDeviceRead.Language)?.language
                    val text = when (read) {
                        is ImportDeviceRead.Failed -> read.text
                        is ImportDeviceRead.Language -> read.text
                    }
                    Column(
                        Modifier.widthIn(max = 640.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(LarderSpace.s6),
                        verticalArrangement = Arrangement.spacedBy(LarderSpace.s3, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        LarderIcon(LarderIcons.Smartphone, contentDescription = null, size = 40.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = if (language != null) {
                                stringResource(R.string.recipe_import_device_language, importLanguageName(language))
                            } else {
                                stringResource(R.string.recipe_import_device_failed_title)
                            },
                            style = MaterialTheme.typography.titleLarge,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.semantics { heading() }
                        )
                        Text(
                            text = if (language != null) {
                                stringResource(R.string.recipe_import_device_language_body, importLanguageName(language))
                            } else {
                                stringResource(R.string.recipe_import_device_failed_body)
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        if (offers.server && cost != null) {
                            LarderPrimaryAction(
                                text = stringResource(R.string.recipe_import_server_action),
                                icon = LarderIcons.Sparkles,
                                onClick = onServer,
                                cost = pluralStringResource(R.plurals.recipe_cost_recipes, cost, cost),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (text.isNotBlank()) {
                            LarderGroup {
                                RouteRow(
                                    icon = LarderIcons.NotebookPen,
                                    title = stringResource(R.string.recipe_import_from_text),
                                    supporting = AnnotatedString(stringResource(R.string.recipe_import_from_text_body)),
                                    onClick = onWriteOwn,
                                    tiles = otherWayTiles(),
                                    chevron = true
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The editor's draft from what the phone read: its first line as the name, the text as it is. */
internal fun ownDraftFromImport(text: String): OwnDraft = OwnDraft(name = importFallbackTitle(text).orEmpty(), text = text)

// --- Previews (fixed data: no files, no dates) ---------------------------------------------------

private val previewPhotos = (1..3).map { ImportPhoto("preview$it", 1536, 2048, 400_000) }

private fun importPreviewState(
    photos: List<ImportPhoto> = previewPhotos,
    balance: Int? = 12,
    device: Boolean = true,
    terms: ImportTerms? = ImportTerms(6, 2),
    issue: ServerIssue? = null,
    importing: ImportProgress? = null,
    problem: ImportProblem? = null,
    read: ImportDeviceRead? = null,
    translate: Boolean = false
) = RecipeUiState(
    isLoading = false,
    onDeviceAvailability = if (device) OnDeviceAvailability.AVAILABLE else OnDeviceAvailability.UNSUPPORTED,
    onDeviceSupportsLanguage = true,
    paid = if (balance == null) {
        PaidUiState()
    } else {
        PaidUiState(
            available = true,
            balance = balance,
            account = AccountState(AccountKind.ANONYMOUS),
            importTerms = terms,
            issue = issue,
            importing = importing,
            packsOffered = true
        )
    },
    importTray = ImportTray(photos = photos, translate = translate, device = read, problem = problem)
)

@Composable
private fun ImportPreview(state: RecipeUiState) = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) {
        RecipeImportContent(state, 24.dp, {}, ImportScreenActions())
    }
}

/** Our server reads, the device can try first: the design's review screen. */
@PreviewLightDark
@Composable
internal fun RecipeImportReviewPreview() = ImportPreview(importPreviewState())

/** The pack doesn't cover it and the device can read: the device leads, Buy under it. */
@Preview
@Composable
internal fun RecipeImportShortPreview() = ImportPreview(importPreviewState(balance = 1))

/** Neither reader can: the too-few callout, Buy as the primary, Type it in yourself. */
@Preview
@Composable
internal fun RecipeImportNoReaderPreview() = ImportPreview(importPreviewState(balance = 1, device = false))

/** A device without spark packs: free, read on this device. */
@Preview
@Composable
internal fun RecipeImportDeviceOnlyPreview() = ImportPreview(importPreviewState(balance = null))

@Preview
@Composable
internal fun RecipeImportOfflinePreview() = ImportPreview(importPreviewState(issue = ServerIssue.OFFLINE))

@Preview
@Composable
internal fun RecipeImportPausedPreview() = ImportPreview(importPreviewState(issue = ServerIssue.PAUSED))

/** Photo 2 couldn't be read: its tile marked, the callout above. */
@PreviewLightDark
@Composable
internal fun RecipeImportUnreadablePreview() = ImportPreview(importPreviewState(problem = ImportProblem(ImportFailure.UNREADABLE, listOf(1))))

@Preview
@Composable
internal fun RecipeImportRefusedPreview() = ImportPreview(importPreviewState(problem = ImportProblem(ImportFailure.REFUSED, taken = 2)))

@Preview
@Composable
internal fun RecipeImportReadingPreview() = ImportPreview(importPreviewState(importing = ImportProgress(3)))

@Preview(fontScale = 1.5f, widthDp = 320, heightDp = 1400)
@Composable
internal fun RecipeImportLargeTextPreview() = ImportPreview(importPreviewState(translate = true))

@Preview(widthDp = 820, heightDp = 1180)
@Composable
internal fun RecipeImportTabletPreview() = ImportPreview(importPreviewState())

internal val previewImportRead = Recipe(
    title = "Gran's leek pie",
    servings = 0,
    ingredients = listOf(
        RecipeIngredient(amount = "3", name = "leeks"),
        RecipeIngredient(amount = "250 g", name = "flour"),
        RecipeIngredient(amount = "", name = "cold butter")
    ),
    steps = listOf("Rub the butter into the flour, chill.", "Soften the leeks.", "Fill, add eggs and cream, bake 35 min."),
    source = RecipeSource.IMPORTED,
    imported = ImportedFrom(photos = 2, onDevice = true)
)

@Composable
private fun CheckPreview(state: RecipeUiState) = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) {
        RecipeImportCheckContent(state, 24.dp, {}, {}, {}, {}, {}, {})
    }
}

@PreviewLightDark
@Composable
internal fun RecipeImportCheckPreview() = CheckPreview(importPreviewState(read = ImportDeviceRead.Ready(previewImportRead, "Gran's leek pie")))

@Preview
@Composable
internal fun RecipeImportCheckFailedPreview() = CheckPreview(importPreviewState(read = ImportDeviceRead.Failed("Gran's leek pie\n3 leeks")))

@Preview
@Composable
internal fun RecipeImportCheckLanguagePreview() = CheckPreview(importPreviewState(read = ImportDeviceRead.Language("de", "Lauchkuchen")))

@Preview
@Composable
internal fun RecipeImportCheckReadingPreview() = CheckPreview(importPreviewState(read = ImportDeviceRead.Reading))

/** A recipe our server read, as it arrives: translated, one photo unread, an allergen matched. */
@PreviewLightDark
@Composable
internal fun RecipeImportedResultPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) {
        RecipeDocument(
            recipe = previewImportRead.copy(
                requestId = "preview",
                imported = ImportedFrom(photos = 3, sourceLanguage = "de", translated = true, unreadPhotos = listOf(2))
            ),
            allergens = listOf("Eggs"),
            justWritten = true
        )
    }
}
