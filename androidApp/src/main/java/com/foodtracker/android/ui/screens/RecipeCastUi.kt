package com.foodtracker.android.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import com.foodtracker.android.ui.design.LarderSheet
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalConfiguration
import com.foodtracker.android.recipe.cast.CastDevice
import com.foodtracker.android.recipe.cast.CastDiscovery
import com.foodtracker.android.recipe.cast.CastLink
import com.foodtracker.android.recipe.cast.CastShow
import com.foodtracker.android.recipe.cast.DemoGoogleCast
import com.foodtracker.android.recipe.cast.GoogleCast
import com.foodtracker.android.recipe.cast.GoogleCastDemoState
import com.foodtracker.android.recipe.cast.GoogleCastSender
import com.foodtracker.android.recipe.cast.GoogleCastState
import com.foodtracker.android.recipe.cast.ACCESS_LOCAL_NETWORK
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.foodtracker.android.recipe.cast.castPictureJpeg
import com.foodtracker.recipe.CAST_DISH_PICTURE_ID
import com.foodtracker.recipe.CastWirePictures
import com.foodtracker.recipe.CastWireTexts
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import android.view.View
import androidx.compose.ui.platform.LocalView
import java.util.WeakHashMap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.foodtracker.android.R
import com.foodtracker.android.recipe.RecipeCastDemo
import com.foodtracker.android.recipe.RecipeCastPresentation
import com.foodtracker.android.recipe.rememberCastDisplay
import com.foodtracker.android.ui.design.LarderButton
import com.foodtracker.android.ui.design.LarderButtonStyle
import com.foodtracker.android.ui.design.LarderCallout
import com.foodtracker.android.ui.design.LarderCalloutKind
import com.foodtracker.android.ui.design.LarderDivider
import com.foodtracker.android.ui.design.LarderIcon
import com.foodtracker.android.ui.design.LarderIcons
import com.foodtracker.android.ui.theme.LarderRadius
import com.foodtracker.android.ui.theme.LarderSpace
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.android.ui.theme.LocalIsDarkTheme
import com.foodtracker.recipe.CastDeck
import com.foodtracker.recipe.CastIngredient
import com.foodtracker.recipe.CastIngredients
import com.foodtracker.recipe.castNextPage
import com.foodtracker.recipe.castOverviewIngredients
import com.foodtracker.recipe.castPageIn
import com.foodtracker.recipe.castPreviousPage
import com.foodtracker.recipe.castSideIngredients
import kotlin.math.min

/*
 * "Show on the big screen" (2026-12-06, docs/design/src/pages/cast.html): a saved recipe on the
 * screen the phone is already connected or mirroring to, one page at a time, moved from the phone.
 * Rules: shared/.../recipe/RecipeCast.kt; the display: recipe/RecipeCastDisplay.kt. Nothing is
 * sent anywhere: the system draws the window on that screen.
 */

/** The pictures the big screen shows: the dish's (AI, captioned), else an imported recipe's photo,
 *  else the person's first own photo ("Your photos"; both theirs, no caption), and the step pictures by step index (0-based). Files, or painters
 *  in previews. */
internal data class CastPictures(
    val dish: Any? = null,
    val dishMadeByAi: Boolean = true,
    val steps: Map<Int, Any> = emptyMap()
)

/** What the big screen draws now. */
internal data class CastFrame(
    val deck: CastDeck,
    val page: Int,
    val pictures: CastPictures,
    /** "15 min", "2 servings": the overview's facts line. */
    val facts: List<String>,
    val dark: Boolean
)

/** The phone side of showing a recipe: whether a screen is there, the page shown (null while not
 *  showing) and the actions. [deviceName] names the Cast device it shows on (null on a connected
 *  display). */
@Stable
internal class RecipeCastController(
    val available: Boolean,
    val page: Int?,
    val lastPage: Int,
    val start: () -> Unit,
    val stop: () -> Unit,
    val next: () -> Unit,
    val previous: () -> Unit,
    val deviceName: String? = null
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Where the recipe is shown: a display the phone drives (a Presentation), or a Cast device. */
private enum class CastTarget { DISPLAY, GOOGLE }

/** How long the chooser looks before it says no screen was found (it keeps looking). */
private const val CAST_SEARCH_MILLIS = 10_000L

private val noCastDevices = MutableStateFlow<List<CastDevice>>(emptyList())
private val noCastLink = MutableStateFlow<CastLink>(CastLink.Idle)

/**
 * Google Cast for this page (recipe/cast/GoogleCastGate.kt): [state] as it is now (asked again on
 * resume and after the permission request), [backend] only while it is ON; a debug demo's stand-in
 * in place of both.
 */
@Stable
private class GoogleCastAccess(val demo: GoogleCastDemoState?, initial: GoogleCastState) {
    var state by mutableStateOf(initial)
}

@Composable
private fun rememberGoogleCastAccess(): GoogleCastAccess {
    val context = LocalContext.current
    return remember {
        val demo = GoogleCastDemoState.of(RecipeCastDemo.takeGoogle())
        GoogleCastAccess(
            demo,
            when (demo) {
                null -> GoogleCast.state(context)
                GoogleCastDemoState.REFUSED -> GoogleCastState.NEEDS_PERMISSION
                else -> GoogleCastState.ON
            }
        )
    }
}

/**
 * Shows [deck] on a big screen while asked to, and ends it cleanly: when the screen goes, the
 * recipe changes to one with nothing to show, or this leaves the composition (the recipe left or
 * deleted); a connected display also when the activity stops (the phone's screen off, the app in
 * the background), while a Google Cast session goes on then and ends only on Stop, leaving the
 * page or the session ending. Keeps the phone awake while the page is on screen ([KeepScreenOn]).
 *
 * Two ways, one button: a display the phone already drives (a cable, screen mirroring) wins and
 * starts at once, as before Google Cast; otherwise, where Google Cast is on
 * (recipe/cast/GoogleCastGate.kt) and a device for our receiver has been found, the button opens
 * the chooser, which this also draws ([CastChooserSheet]). Showing on a Cast device sends the
 * deck through [GoogleCastSender] (cast-receiver/PROTOCOL.md); Stop sends "stop" and ends the
 * session, stopping our receiver on the TV.
 */
@Composable
internal fun rememberRecipeCast(deck: CastDeck?, pictures: CastPictures, facts: List<String>): RecipeCastController {
    val display = rememberCastDisplay()
    val access = rememberGoogleCastAccess()
    val context = LocalContext.current
    val google = remember(access.state) {
        when {
            access.demo == GoogleCastDemoState.REFUSED -> null
            access.demo != null -> DemoGoogleCast(access.demo)
            access.state == GoogleCastState.ON -> GoogleCast.backend(context)
            else -> null
        }
    }
    val activity = context.findActivity() as? ComponentActivity
    var target by remember { mutableStateOf<CastTarget?>(null) }
    var page by remember { mutableStateOf<Int?>(null) }
    var chooser by remember { mutableStateOf(false) }
    // Android 17+: ACCESS_LOCAL_NETWORK refused (or "don't ask again"); the chooser says so.
    var localNetworkOff by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<CastDevice?>(null) }
    var failed by remember { mutableStateOf<CastDevice?>(null) }
    var shownOn by remember { mutableStateOf<CastDevice?>(null) }
    val displayReady = display != null && activity != null
    val devices by (google?.devices ?: noCastDevices).collectAsState()
    val link by (google?.link ?: noCastLink).collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    val onScreen = lifecycleState.isAtLeast(Lifecycle.State.STARTED)

    // What goes to a Cast device: the app's texts and language, the phone's theme.
    val resources = context.resources
    val language = LocalConfiguration.current.locales[0].toLanguageTag()
    val texts = remember(resources, language) { castWireTexts(resources) }
    val dark = LocalIsDarkTheme.current
    val currentPictures by rememberUpdatedState(pictures)
    val scope = rememberCoroutineScope()
    val sender = remember(google) {
        google?.let { backend ->
            GoogleCastSender(
                scope = scope,
                send = backend::send,
                loadPicture = { id -> castPictureFileOf(currentPictures, id)?.let { withContext(Dispatchers.Default) { castPictureJpeg(it) } } },
                // A receiver that can't read our messages: said as a failed connection.
                onIncompatible = {
                    val device = shownOn ?: pending
                    backend.end()
                    if (device != null) failed = device
                },
                // The Cast screen moved by itself (touch, a remote): the bar and the framed step follow.
                onPage = { screenPage -> if (target == CastTarget.GOOGLE) page = screenPage }
            )
        }
    }

    fun endGoogle() {
        sender?.stop()
        google?.end()
        pending = null
        shownOn = null
        if (target == CastTarget.GOOGLE) {
            target = null
            page = null
        }
    }

    fun stopAll() {
        if (target == CastTarget.GOOGLE || pending != null) endGoogle()
        target = null
        page = null
    }

    DisposableEffect(google, sender) {
        google?.setReceiver(sender?.let { it::onReceiverMessage })
        onDispose { google?.setReceiver(null) }
    }

    // Discovery only while this page is on screen, harder while the chooser is open.
    val discovery = when {
        google == null || deck == null || !onScreen || target == CastTarget.GOOGLE -> CastDiscovery.OFF
        chooser -> CastDiscovery.CHOOSER
        else -> CastDiscovery.PAGE
    }
    val discoveryOwner = remember { Any() }
    DisposableEffect(google, discovery) {
        google?.discover(discoveryOwner, discovery)
        onDispose { google?.discover(discoveryOwner, CastDiscovery.OFF) }
    }

    // Debug demos: a connected display starts at demoCastStep; a demoCast state opens itself.
    LaunchedEffect(displayReady, deck != null) {
        if (displayReady && deck != null && google !is DemoGoogleCast) {
            RecipeCastDemo.take()?.let { target = CastTarget.DISPLAY; page = castPageIn(it, deck) }
        }
    }
    LaunchedEffect(access.demo, deck != null) {
        if (access.demo == GoogleCastDemoState.REFUSED && deck != null) {
            localNetworkOff = true
            chooser = true
        }
    }
    LaunchedEffect(google, deck != null) {
        val demo = google as? DemoGoogleCast ?: return@LaunchedEffect
        if (deck == null) return@LaunchedEffect
        when (demo.state) {
            GoogleCastDemoState.SHOWING -> {
                shownOn = demo.device
                target = CastTarget.GOOGLE
                page = castPageIn(RecipeCastDemo.take() ?: 0, deck)
            }
            GoogleCastDemoState.CONNECTING -> { chooser = true; pending = demo.device }
            GoogleCastDemoState.FAILED -> { chooser = true; failed = demo.device }
            else -> chooser = true
        }
    }

    // The session as it goes.
    LaunchedEffect(link) {
        when (val current = link) {
            is CastLink.Connected -> if (pending != null || target == CastTarget.GOOGLE) {
                shownOn = current.device
                pending = null
                failed = null
                chooser = false
                if (target != CastTarget.GOOGLE) {
                    target = CastTarget.GOOGLE
                    page = 0
                }
                // A start or a resume: the receiver may have nothing, so everything again.
                sender?.connected()
            }
            is CastLink.Connecting -> if (target == CastTarget.GOOGLE) sender?.disconnected()
            is CastLink.Failed -> {
                if (pending != null) {
                    failed = current.device
                    pending = null
                }
                if (target == CastTarget.GOOGLE) endGoogle()
            }
            CastLink.Idle -> if (target == CastTarget.GOOGLE) {
                sender?.disconnected()
                shownOn = null
                target = null
                page = null
            }
        }
    }

    // The display went, or the recipe has nothing to show any more.
    LaunchedEffect(displayReady, deck == null) {
        if (target == CastTarget.DISPLAY && (!displayReady || deck == null)) {
            target = null
            page = null
        }
        if (deck == null && (target == CastTarget.GOOGLE || chooser)) {
            chooser = false
            localNetworkOff = false
            endGoogle()
        }
    }

    val shown = if (target != null && deck != null) page?.let { castPageIn(it, deck) } else null

    // What the Cast device shows follows the page, the theme and the language.
    val wirePictures = remember(pictures) { castWirePicturesOf(pictures) }
    val show = if (target == CastTarget.GOOGLE && shown != null && deck != null) {
        CastShow(deck, shown, dark, language, facts, texts, wirePictures, pictureKey = pictures)
    } else {
        null
    }
    LaunchedEffect(sender, show) { show?.let { sender?.update(it) } }

    val stopAllNow by rememberUpdatedState(::stopAll)
    // The activity stopped (the phone's screen off, another app): a display the phone drives can't
    // be drawn on by a stopped activity, and the system turns it off with the phone's screen, so
    // that showing ends. A Google Cast session goes on: the Cast device draws the recipe itself
    // and the session lives in Play services; it ends on Stop, when the page is left, or when the
    // session goes (CastLink.Idle).
    val stopDisplayNow by rememberUpdatedState {
        if (target == CastTarget.DISPLAY) {
            target = null
            page = null
        }
    }
    // Back from Settings (or anywhere): the permission may have changed; a grant turns the
    // refused chooser into a searching one.
    val recheck by rememberUpdatedState {
        if (access.demo == null) {
            access.state = GoogleCast.state(context)
            if (access.state == GoogleCastState.ON) localNetworkOff = false
        }
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> stopDisplayNow()
                Lifecycle.Event.ON_RESUME -> recheck()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // Left (the recipe closed or deleted): a Cast device leaves our receiver too.
    DisposableEffect(google, sender) {
        onDispose { stopAllNow() }
    }

    // The phone stays awake on every recipe page, showing or not: people cook from it.
    KeepScreenOn()
    val showing = shown != null

    // The frame is snapshot state, so the big screen's own composition follows each change.
    val frame = remember { mutableStateOf<CastFrame?>(null) }
    SideEffect {
        frame.value = if (target == CastTarget.DISPLAY && shown != null && deck != null) CastFrame(deck, shown, pictures, facts, dark) else null
    }
    val onDisplay = target == CastTarget.DISPLAY && showing
    DisposableEffect(onDisplay, display?.displayId, activity) {
        if (!onDisplay || display == null || activity == null) return@DisposableEffect onDispose { }
        var closing = false
        val presentation = RecipeCastPresentation(activity, display) {
            frame.value?.let { RecipeCastFrameContent(it) }
        }
        // The system closes it when the display goes; that ends showing.
        presentation.setOnDismissListener {
            if (!closing) {
                target = null
                page = null
            }
        }
        val shownOk = runCatching { presentation.show() }.isSuccess
        if (!shownOk) {
            target = null
            page = null
        }
        onDispose {
            closing = true
            if (shownOk) runCatching { presentation.dismiss() }
        }
    }

    // The chooser: Cast devices by name, searching, none found, connecting, failed.
    var searchGaveUp by remember { mutableStateOf(false) }
    val noDevices = devices.isEmpty()
    // Keyed on the backend too: a grant of Nearby devices starts the search afresh.
    LaunchedEffect(chooser, noDevices, google) {
        searchGaveUp = (google as? DemoGoogleCast)?.searchGaveUp == true
        if (chooser && noDevices && !searchGaveUp) {
            delay(CAST_SEARCH_MILLIS)
            searchGaveUp = true
        }
    }
    if (chooser && (google != null || localNetworkOff)) {
        val connecting = pending?.let { (link as? CastLink.Connecting)?.device ?: it }
        CastChooserSheet(
            state = CastChooserState(devices, searchGaveUp, connecting, failed, localNetworkOff = localNetworkOff && google == null),
            onPick = { device ->
                failed = null
                google?.clearFailure()
                pending = device
                google?.connect(device)
            },
            onDismiss = {
                chooser = false
                failed = null
                localNetworkOff = false
                if (pending != null) endGoogle()
                google?.clearFailure()
            },
            onOpenSettings = { runCatching { context.startActivity(appSettingsIntent(context)) } }
        )
    }

    // Android 17+: asked on the tap of "Show on the big screen", never before; the system's own
    // prompt, nothing of ours in front of it. Granted: Cast starts and the chooser opens searching.
    val registryOwner = LocalActivityResultRegistryOwner.current
    val askLocalNetwork = if (registryOwner != null) {
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
            access.state = GoogleCast.state(context)
            localNetworkOff = access.state != GoogleCastState.ON
            failed = null
            chooser = true
        }
    } else {
        null
    }

    val needsPermission = access.state == GoogleCastState.NEEDS_PERMISSION
    val available = deck != null && (displayReady || (google != null && devices.isNotEmpty()) || needsPermission)
    return RecipeCastController(
        available = available,
        page = shown,
        lastPage = deck?.lastPage ?: 0,
        start = {
            when {
                displayReady && deck != null -> {
                    target = CastTarget.DISPLAY
                    page = 0
                }
                google != null && deck != null -> {
                    failed = null
                    chooser = true
                }
                needsPermission && deck != null -> {
                    if (askLocalNetwork != null && access.demo == null) {
                        askLocalNetwork.launch(ACCESS_LOCAL_NETWORK)
                    } else {
                        localNetworkOff = true
                        chooser = true
                    }
                }
            }
        },
        stop = ::stopAll,
        next = { deck?.let { d -> page = castNextPage(shown ?: 0, d) } },
        previous = { deck?.let { d -> page = castPreviousPage(shown ?: 0, d) } },
        deviceName = if (target == CastTarget.GOOGLE && shown != null) shownOn?.name else null
    )
}

/** Screens holding [KeepScreenOn] now, per root view (main thread only). */
private val keepScreenOnHolders = WeakHashMap<View, Int>()

/**
 * Keeps the phone's screen on while this is in the composition and its window is shown (View.keepScreenOn:
 * FLAG_KEEP_SCREEN_ON only while the view is visible). Counted per view, so two recipe pages
 * crossing in a transition don't turn it off for each other.
 */
@Composable
internal fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        keepScreenOnHolders[view] = (keepScreenOnHolders[view] ?: 0) + 1
        view.keepScreenOn = true
        onDispose {
            val left = (keepScreenOnHolders[view] ?: 1) - 1
            if (left > 0) {
                keepScreenOnHolders[view] = left
            } else {
                keepScreenOnHolders.remove(view)
                view.keepScreenOn = false
            }
        }
    }
}

/** The texts a Cast device shows that are not the recipe's own, from the app's strings. */
internal fun castWireTexts(resources: android.content.res.Resources): CastWireTexts = CastWireTexts(
    ingredients = resources.getString(R.string.recipe_ingredients),
    tip = resources.getString(R.string.recipe_tip),
    hint = resources.getString(R.string.recipe_cast_hint),
    dishCaption = resources.getString(R.string.recipe_image_caption),
    stepCaption = resources.getString(R.string.recipe_image_steps_caption),
    stepLabel = { step, of -> resources.getString(R.string.recipe_cast_step, step, of) },
    more = { count -> resources.getQuantityString(R.plurals.recipe_cast_more, count, count) },
    touchHint = resources.getString(R.string.recipe_cast_touch_hint)
)

/** Which of [pictures] can go to a Cast device: files only (previews' painters never do). */
internal fun castWirePicturesOf(pictures: CastPictures): CastWirePictures = CastWirePictures(
    dish = pictures.dish is File,
    dishMadeByAi = pictures.dishMadeByAi,
    steps = pictures.steps.filterValues { it is File }.keys
)

/** The file behind picture [id] ("dish", "step-<index>") of [pictures], or null. */
internal fun castPictureFileOf(pictures: CastPictures, id: String): File? = when {
    id == CAST_DISH_PICTURE_ID -> pictures.dish as? File
    id.startsWith("step-") -> id.removePrefix("step-").toIntOrNull()?.let { pictures.steps[it] as? File }
    else -> null
}

@Composable
private fun RecipeCastFrameContent(frame: CastFrame) = LarderTheme(darkTheme = frame.dark) {
    RecipeCastScreen(frame.deck, frame.page, frame.pictures, frame.facts)
}

// --- The phone ---------------------------------------------------------------------------------

/** "Show on the big screen": under a saved recipe's facts, only while a screen is connected. */
@Composable
internal fun CastShowButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    LarderButton(
        text = stringResource(R.string.recipe_cast_show),
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        style = LarderButtonStyle.Outline,
        leadingIcon = LarderIcons.Cast
    )
}

/** Where the big screen is: "Ingredients" on the overview, else "Step 2 of 5". */
@Composable
internal fun castPositionLabel(page: Int, lastPage: Int): String =
    if (page == 0) stringResource(R.string.recipe_ingredients) else stringResource(R.string.recipe_cast_step, page, lastPage)

/** The bar at the foot of the page while showing: where it is, Stop, and Previous / Next. */
@Composable
internal fun CastControlBar(
    page: Int,
    lastPage: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    /** The Cast device shown on ("On Living room TV"); null on a connected display. */
    deviceName: String? = null
) {
    val title = deviceName?.let { stringResource(R.string.recipe_cast_on_device, it) } ?: stringResource(R.string.recipe_cast_showing)
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.fillMaxWidth().semantics { paneTitle = title }) {
        Column {
            LarderDivider()
            Column(
                modifier = Modifier.navigationBarsPadding().padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s3),
                verticalArrangement = Arrangement.spacedBy(LarderSpace.s3)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3)) {
                    LarderIcon(LarderIcons.Cast, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = castPositionLabel(page, lastPage),
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    LarderButton(stringResource(R.string.recipe_cast_stop), onStop, style = LarderButtonStyle.Text)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3)) {
                    LarderButton(
                        text = stringResource(R.string.recipe_cast_previous),
                        onClick = onPrevious,
                        modifier = Modifier.weight(1f),
                        style = LarderButtonStyle.Outline,
                        enabled = page > 0,
                        leadingIcon = LarderIcons.ChevronLeft
                    )
                    LarderButton(
                        text = stringResource(R.string.recipe_cast_next),
                        onClick = onNext,
                        modifier = Modifier.weight(1f),
                        enabled = page < lastPage,
                        leadingIcon = LarderIcons.ChevronRight
                    )
                }
            }
        }
    }
}

/** The button for [cast], while a screen is there and nothing is shown yet. */
internal fun castActionOf(cast: RecipeCastController): (@Composable () -> Unit)? =
    if (cast.available && cast.page == null) ({ CastShowButton(cast.start) }) else null


// --- Choosing a Cast device ----------------------------------------------------------------------

/** What the chooser shows: the devices found, whether the search has given up so far, the device
 *  being connected to and the one that just failed. */
internal data class CastChooserState(
    val devices: List<CastDevice>,
    val searchGaveUp: Boolean = false,
    val connecting: CastDevice? = null,
    val failed: CastDevice? = null,
    /** Android 17+, ACCESS_LOCAL_NETWORK refused: one plain line and Open settings instead of devices. */
    val localNetworkOff: Boolean = false
)

/** "Choose a screen": the Cast devices that can show the recipe, by name. Never connects by
 *  itself, even to the only one. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun CastChooserSheet(
    state: CastChooserState,
    onPick: (CastDevice) -> Unit,
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit = {}
) {
    LarderSheet(onDismissRequest = onDismiss, title = stringResource(R.string.recipe_cast_choose)) {
        CastChooserContent(state, onPick, onDismiss, onOpenSettings)
    }
}

@Composable
internal fun CastChooserContent(
    state: CastChooserState,
    onPick: (CastDevice) -> Unit,
    onCancel: () -> Unit,
    onOpenSettings: () -> Unit = {}
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(LarderSpace.s3)) {
        if (state.localNetworkOff) {
            Text(
                text = stringResource(R.string.recipe_cast_local_network_off),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant
            )
            Row(modifier = Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2)) {
                LarderButton(text = stringResource(R.string.recipe_cancel), onClick = onCancel, style = LarderButtonStyle.Text)
                LarderButton(text = stringResource(R.string.camera_off_open_settings), onClick = onOpenSettings)
            }
            return@Column
        }
        state.failed?.let {
            LarderCallout(
                kind = LarderCalloutKind.Error,
                message = stringResource(R.string.recipe_cast_failed, it.name),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        if (state.devices.isEmpty()) {
            if (state.searchGaveUp) {
                Text(
                    text = stringResource(R.string.recipe_cast_none_found),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = colors.primary, strokeWidth = 2.dp)
                    Text(stringResource(R.string.recipe_cast_searching), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(LarderRadius.lg)).background(colors.surfaceContainer)) {
                state.devices.forEachIndexed { index, device ->
                    if (index > 0) LarderDivider()
                    CastDeviceRow(
                        device = device,
                        connecting = state.connecting == device,
                        enabled = state.connecting == null,
                        onClick = { onPick(device) }
                    )
                }
            }
        }
        LarderButton(
            text = stringResource(R.string.recipe_cancel),
            onClick = onCancel,
            modifier = Modifier.align(Alignment.End),
            style = LarderButtonStyle.Text
        )
    }
}

@Composable
private fun CastDeviceRow(device: CastDevice, connecting: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s3),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3)
    ) {
        LarderIcon(LarderIcons.Cast, contentDescription = null, tint = if (enabled || connecting) colors.primary else colors.onSurfaceVariant)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = device.name,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled || connecting) colors.onSurface else colors.onSurfaceVariant
            )
            if (connecting) {
                Text(
                    text = stringResource(R.string.recipe_cast_connecting, device.name),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
        }
        if (connecting) CircularProgressIndicator(modifier = Modifier.size(20.dp), color = colors.primary, strokeWidth = 2.dp)
    }
}

/** The overview's facts: time and servings where the recipe gives them. */
internal fun castFacts(resources: android.content.res.Resources, recipe: com.foodtracker.recipe.Recipe): List<String> = listOfNotNull(
    recipe.minutes.takeIf { it > 0 }?.let { recipeDurationLabel(resources, it) },
    recipe.servings.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.recipe_servings_count, it, it) }
)

/** A step's frame while it is the one on the big screen ([fill] and a 2dp [outline]), drawn
 *  around it (8dp out) so the page doesn't move. */
internal fun Modifier.markedStep(fill: androidx.compose.ui.graphics.Color, outline: androidx.compose.ui.graphics.Color): Modifier = drawBehind {
    val out = 8.dp.toPx()
    val topLeft = androidx.compose.ui.geometry.Offset(-out, -out)
    val box = androidx.compose.ui.geometry.Size(size.width + out * 2, size.height + out * 2)
    val corner = androidx.compose.ui.geometry.CornerRadius(LarderRadius.md.toPx())
    drawRoundRect(color = fill, topLeft = topLeft, size = box, cornerRadius = corner)
    drawRoundRect(color = outline, topLeft = topLeft, size = box, cornerRadius = corner, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
}

// --- The big screen ----------------------------------------------------------------------------

/** The size the big screen is drawn at, then scaled to the screen whatever its size or density. */
private const val CAST_WIDTH = 960f
private const val CAST_HEIGHT = 540f

/**
 * The recipe on the big screen, for reading across a kitchen: page 0 the overview, page n step n
 * with the ingredients beside it. Drawn at 960 × 540 and scaled to fit (letterboxed on the
 * background), the phone's text size left out: the distance does that work. Not interactive.
 */
@Composable
internal fun RecipeCastScreen(deck: CastDeck, page: Int, pictures: CastPictures, facts: List<String>, modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).clearAndSetSemantics { },
        contentAlignment = Alignment.Center
    ) {
        val scale = min(maxWidth.value / CAST_WIDTH, maxHeight.value / CAST_HEIGHT)
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density * scale, fontScale = 1f)) {
            Box(modifier = Modifier.requiredSize(CAST_WIDTH.dp, CAST_HEIGHT.dp).padding(horizontal = 40.dp, vertical = 28.dp)) {
                if (page <= 0 || deck.steps.isEmpty()) CastOverview(deck, pictures, facts) else CastStep(deck, castPageIn(page, deck), pictures)
            }
        }
    }
}

@Composable
private fun CastOverview(deck: CastDeck, pictures: CastPictures, facts: List<String>) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxSize()) {
        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
            pictures.dish?.let { dish ->
                Column(modifier = Modifier.width(340.dp)) {
                    RecipePictureImage(dish, stringResource(R.string.recipe_image_desc, deck.title))
                    if (pictures.dishMadeByAi) {
                        Text(
                            text = stringResource(R.string.recipe_image_caption),
                            modifier = Modifier.padding(top = 8.dp),
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 16.sp, lineHeight = 21.sp),
                            color = colors.onSurfaceVariant
                        )
                    }
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = deck.title,
                    style = MaterialTheme.typography.headlineSmall.copy(fontSize = 40.sp, lineHeight = 46.sp),
                    color = colors.onBackground,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                if (facts.isNotEmpty()) {
                    Text(
                        text = facts.joinToString(" · "),
                        modifier = Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 22.sp, lineHeight = 28.sp),
                        color = colors.onSurfaceVariant
                    )
                }
                if (deck.ingredients.isNotEmpty()) {
                    CastSectionLabel(stringResource(R.string.recipe_ingredients), Modifier.padding(top = 20.dp, bottom = 8.dp))
                    CastIngredientColumns(castOverviewIngredients(deck), columns = if (pictures.dish != null) 1 else 2)
                }
            }
        }
        if (deck.steps.isNotEmpty()) {
            Row(modifier = Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LarderIcon(LarderIcons.Smartphone, contentDescription = null, size = 22.dp, tint = colors.onSurfaceVariant)
                Text(
                    text = stringResource(R.string.recipe_cast_hint),
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 24.sp),
                    color = colors.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CastStep(deck: CastDeck, page: Int, pictures: CastPictures) {
    val colors = MaterialTheme.colorScheme
    val stepIndex = page - 1
    val stepPicture = if (deck.numbered) pictures.steps[stepIndex] else null
    val tip = deck.tip?.takeIf { page == deck.lastPage }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Text(
                text = deck.title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp),
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.recipe_cast_step, page, deck.lastPage),
                // The body face: the title face's old-style figures read "1" as "I" from across a room.
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
                color = colors.primary
            )
        }
        Row(modifier = Modifier.weight(1f).padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
            if (deck.ingredients.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .width(290.dp)
                        .fillMaxHeight()
                        .background(colors.surfaceContainer, RoundedCornerShape(LarderRadius.lg))
                        .padding(20.dp)
                ) {
                    CastSectionLabel(stringResource(R.string.recipe_ingredients), Modifier.padding(bottom = 10.dp))
                    CastIngredientColumns(castSideIngredients(deck), columns = 1, small = true)
                }
            }
            Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (deck.numbered) {
                    Box(
                        modifier = Modifier.size(56.dp).background(colors.primaryContainer, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = page.toString(),
                            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
                            color = colors.onPrimaryContainer
                        )
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    BasicText(
                        text = deck.steps[stepIndex],
                        style = MaterialTheme.typography.bodyLarge.copy(color = colors.onBackground, lineHeight = 1.3.em()),
                        autoSize = TextAutoSize.StepBased(minFontSize = 22.sp, maxFontSize = if (deck.numbered) 44.sp else 34.sp, stepSize = 1.sp)
                    )
                }
                stepPicture?.let { picture ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
                        RecipePictureImage(picture, stringResource(R.string.recipe_image_step_desc, page), Modifier.width(200.dp))
                        Text(
                            text = stringResource(R.string.recipe_image_steps_caption),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 16.sp, lineHeight = 21.sp),
                            color = colors.onSurfaceVariant
                        )
                    }
                }
                tip?.let {
                    LarderCallout(
                        kind = LarderCalloutKind.Info,
                        icon = LarderIcons.Lightbulb,
                        title = stringResource(R.string.recipe_tip),
                        message = it
                    )
                }
            }
        }
    }
}

private fun Double.em() = androidx.compose.ui.unit.TextUnit(this.toFloat(), androidx.compose.ui.unit.TextUnitType.Em)

@Composable
private fun CastSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        modifier = modifier,
        style = MaterialTheme.typography.labelLarge.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun CastIngredientColumns(list: CastIngredients, columns: Int, small: Boolean = false) {
    val rows = if (columns <= 1) list.shown.map { listOf(it) } else list.shown.chunked(columns)
    val amounts = list.shown.any { it.amount.isNotEmpty() }
    Column(verticalArrangement = Arrangement.spacedBy(if (small) 6.dp else 8.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                row.forEach { CastIngredientRow(it, small, amounts, Modifier.weight(1f)) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (list.more > 0) {
            Text(
                text = pluralStringResource(R.plurals.recipe_cast_more, list.more, list.more),
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = if (small) 18.sp else 20.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CastIngredientRow(ingredient: CastIngredient, small: Boolean, amounts: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val size = if (small) 18.sp else 22.sp
    val line = if (small) 23.sp else 28.sp
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (ingredient.amount.isNotEmpty()) {
            Text(
                text = ingredient.amount,
                modifier = Modifier.width(if (small) 72.dp else 92.dp),
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = size, lineHeight = line, fontWeight = FontWeight.Bold),
                color = colors.onBackground,
                maxLines = 2
            )
        } else if (amounts) {
            Spacer(Modifier.width(if (small) 72.dp else 92.dp))
        }
        Text(
            text = ingredient.name,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = size, lineHeight = line),
            color = colors.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (ingredient.atHome) {
            Box(
                modifier = Modifier.padding(top = 3.dp).size(if (small) 20.dp else 24.dp)
                    .background(LarderTheme.colors.successContainer, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                LarderIcon(LarderIcons.Check, contentDescription = null, size = if (small) 14.dp else 16.dp, tint = LarderTheme.colors.onSuccessContainer)
            }
        }
    }
}

// --- Previews (fixed sample data; a drawn stand-in, never a real picture) ------------------------

private val previewDeck = CastDeck(
    title = "Spinach and yoghurt eggs on sourdough toast",
    ingredients = listOf(
        CastIngredient("4 slices", "Sourdough bread", true),
        CastIngredient("100 g", "Baby spinach", true),
        CastIngredient("150 g", "Greek yoghurt", true),
        CastIngredient("4", "Free-range eggs", true),
        CastIngredient("1 clove", "Garlic", false),
        CastIngredient("1 tbsp", "Olive oil", false),
        CastIngredient("1 pinch", "Chilli flakes", false),
        CastIngredient("", "Salt and pepper", false)
    ),
    steps = listOf(
        "Stir the grated garlic and a pinch of salt into the yoghurt and leave it at room temperature.",
        "Toast the bread. Day-old sourdough toasts better than fresh.",
        "Warm the oil in a pan, add the spinach and turn it for a minute until it wilts. Season.",
        "Fry or poach the eggs to your liking.",
        "Spread the yoghurt on the toast, pile on the spinach, top with the eggs and finish with chilli flakes."
    ),
    tip = "Check the bread before using it: one day past a best-before date is usually fine, but not if there is any mould."
)

private val previewFacts = listOf("15 min", "2 servings")

@Preview(widthDp = 960, heightDp = 540)
@Composable
internal fun RecipeCastOverviewPreview() = LarderTheme {
    RecipeCastScreen(previewDeck, 0, CastPictures(dish = SampleDishPainter()), previewFacts)
}

@Preview(widthDp = 960, heightDp = 540)
@Composable
internal fun RecipeCastOverviewNoPicturePreview() = LarderTheme {
    RecipeCastScreen(previewDeck, 0, CastPictures(), previewFacts)
}

@Preview(widthDp = 960, heightDp = 540)
@Composable
internal fun RecipeCastStepPreview() = LarderTheme {
    RecipeCastScreen(previewDeck, 2, CastPictures(), previewFacts)
}

@Preview(widthDp = 960, heightDp = 540)
@Composable
internal fun RecipeCastLastStepPicturePreview() = LarderTheme {
    RecipeCastScreen(previewDeck, 5, CastPictures(dish = SampleDishPainter(), steps = mapOf(4 to SampleDishPainter(step = 4))), previewFacts)
}

/** A 4K TV at a low density, or a small monitor: the same layout scaled, letterboxed when not 16:9. */
@Preview(widthDp = 640, heightDp = 480)
@Composable
internal fun RecipeCastFourByThreePreview() = LarderTheme {
    RecipeCastScreen(
        previewDeck.copy(ingredients = previewDeck.ingredients + List(6) { CastIngredient("", "Extra ${it + 1}", false) }),
        1,
        CastPictures(),
        previewFacts
    )
}

@Preview(widthDp = 960, heightDp = 540)
@Composable
internal fun RecipeCastOwnTextPreview() = LarderTheme {
    RecipeCastScreen(
        CastDeck(
            title = "Gran's scones",
            ingredients = listOf(CastIngredient("", "Self-raising flour", false), CastIngredient("", "Butter", true), CastIngredient("", "Milk", true)),
            steps = listOf(
                "Rub 100 g cold butter into 250 g self-raising flour until it looks like breadcrumbs.\nStir in 2 tbsp sugar and a pinch of salt.",
                "Make a well, pour in 150 ml milk and bring it together with a knife. Don't knead."
            ),
            tip = null,
            numbered = false
        ),
        1,
        CastPictures(),
        emptyList()
    )
}

@Preview(widthDp = 960, heightDp = 540, locale = "ru")
@Composable
internal fun RecipeCastRussianPreview() = LarderTheme {
    RecipeCastScreen(
        CastDeck(
            title = "Яйца со шпинатом и йогуртом на тосте из хлеба на закваске",
            ingredients = listOf(
                CastIngredient("4 ломтика", "Хлеб на закваске", true),
                CastIngredient("100 г", "Молодой шпинат", true),
                CastIngredient("150 г", "Греческий йогурт", true),
                CastIngredient("1 зубчик", "Чеснок", false)
            ),
            steps = listOf(
                "Смешайте тёртый чеснок и щепотку соли с йогуртом.",
                "Разогрейте масло на сковороде, добавьте шпинат и помешивайте минуту, пока он не опадёт. Посолите."
            ),
            tip = null
        ),
        2,
        CastPictures(),
        listOf("15 мин", "2 порции")
    )
}

@PreviewLightDark
@Composable
internal fun CastControlBarPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(verticalArrangement = Arrangement.spacedBy(LarderSpace.s4)) {
            CastShowButton(onClick = {}, modifier = Modifier.padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s2))
            CastControlBar(page = 0, lastPage = 5, onPrevious = {}, onNext = {}, onStop = {})
            CastControlBar(page = 2, lastPage = 5, onPrevious = {}, onNext = {}, onStop = {})
            CastControlBar(page = 5, lastPage = 5, onPrevious = {}, onNext = {}, onStop = {})
        }
    }
}

@Preview(locale = "ru", fontScale = 1.5f, widthDp = 360)
@Composable
internal fun CastControlBarLargeRussianPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(verticalArrangement = Arrangement.spacedBy(LarderSpace.s4)) {
            CastShowButton(onClick = {}, modifier = Modifier.padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s2))
            CastControlBar(page = 2, lastPage = 5, onPrevious = {}, onNext = {}, onStop = {})
        }
    }
}


// Google Cast's chooser and bar (fixed sample devices; a demo launch shows them on a phone).
private val previewDevices = listOf(CastDevice("kitchen", "Kitchen display"), CastDevice("living-room", "Living room TV"))

@Composable
private fun PreviewChooserSheet(state: CastChooserState) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(modifier = Modifier.padding(LarderSpace.s4)) {
            Text(stringResource(R.string.recipe_cast_choose), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = LarderSpace.s3))
            CastChooserContent(state, onPick = {}, onCancel = {})
        }
    }
}

@Preview(widthDp = 360)
@Composable
internal fun CastChooserDevicesPreview() = LarderTheme {
    Column(verticalArrangement = Arrangement.spacedBy(LarderSpace.s4)) {
        PreviewChooserSheet(CastChooserState(previewDevices))
        PreviewChooserSheet(CastChooserState(previewDevices, connecting = previewDevices[1]))
    }
}

@Preview(widthDp = 360)
@Composable
internal fun CastChooserProblemsPreview() = LarderTheme {
    Column(verticalArrangement = Arrangement.spacedBy(LarderSpace.s4)) {
        PreviewChooserSheet(CastChooserState(emptyList()))
        PreviewChooserSheet(CastChooserState(emptyList(), searchGaveUp = true))
        PreviewChooserSheet(CastChooserState(previewDevices, failed = previewDevices[1]))
    }
}

/** Android 17+, Nearby devices refused: the line and Open settings in place of devices. */
@Preview(widthDp = 360)
@Composable
internal fun CastChooserRefusedPreview() = LarderTheme {
    PreviewChooserSheet(CastChooserState(emptyList(), localNetworkOff = true))
}

@Preview(widthDp = 360)
@Composable
internal fun CastControlBarDevicePreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) {
        CastControlBar(page = 2, lastPage = 5, onPrevious = {}, onNext = {}, onStop = {}, deviceName = "Living room TV")
    }
}
