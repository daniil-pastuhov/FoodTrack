package com.foodtracker.android.recipe

import android.app.Presentation
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * The second screen a saved recipe can be shown on ("Show on the big screen", 2026-12-06): a
 * presentation display the system already drives (a TV or monitor on a cable, Miracast / Smart
 * View and other wireless displays, Android 16+ connected displays). Nothing is discovered or
 * asked for: it is only there once the person has connected one, and it goes when they
 * disconnect it. Built-in displays (a foldable's other screen, which Android 16 may also mark for
 * presentations) are never offered. Debug builds: `adb shell settings put global
 * overlay_display_devices 1920x1080/320` simulates one.
 */
@Composable
fun rememberCastDisplay(): Display? {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(DisplayManager::class.java) }
    var display by remember(manager) { mutableStateOf(castDisplayOf(manager)) }
    DisposableEffect(manager) {
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) { display = castDisplayOf(manager) }
            override fun onDisplayRemoved(displayId: Int) { display = castDisplayOf(manager) }
            override fun onDisplayChanged(displayId: Int) { display = castDisplayOf(manager) }
        }
        manager?.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        display = castDisplayOf(manager)
        onDispose { manager?.unregisterDisplayListener(listener) }
    }
    return display
}

/** The first external presentation display, or null. */
internal fun castDisplayOf(manager: DisplayManager?): Display? =
    manager?.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)?.firstOrNull { display ->
        display.isValid &&
            display.displayId != Display.DEFAULT_DISPLAY &&
            display.state != Display.STATE_OFF &&
            (Build.VERSION.SDK_INT < 37 || !display.isInternal)
    }

/**
 * The recipe on [display]: a [Presentation] (a window on that display, never touched) whose
 * Compose content follows the phone's state. Its context is the display's, so sizes and density
 * are the big screen's own.
 */
class RecipeCastPresentation(
    private val activity: ComponentActivity,
    display: Display,
    private val content: @Composable () -> Unit
) : Presentation(activity, display) {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = ComposeView(context).apply {
            setViewTreeLifecycleOwner(activity)
            setViewTreeViewModelStoreOwner(activity)
            setViewTreeSavedStateRegistryOwner(activity)
            setContent(content)
        }
        window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(activity)
            decor.setViewTreeViewModelStoreOwner(activity)
            decor.setViewTreeSavedStateRegistryOwner(activity)
        }
        setContentView(view)
    }
}

/**
 * Debug demo (`--ei demoCastStep <n>`, MainActivity): the next saved recipe opened while a
 * screen is connected starts showing at page n (0 the overview) without a tap, for screenshots.
 */
object RecipeCastDemo {
    @Volatile var startPage: Int? = null

    /** Google Cast's demo state (`--es demoCast <state>`, recipe/cast/DemoGoogleCast.kt). */
    @Volatile var google: String? = null

    fun take(): Int? = startPage.also { startPage = null }

    fun takeGoogle(): String? = google.also { google = null }
}
