package com.foodtracker.android.recipe.cast

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Debug demo of Google Cast (`--es demoCast <state>`, MainActivity), for screenshots and UI checks
 * without a Cast device: the next recipe page opened shows that state. It discovers nothing and
 * sends nothing, whatever the receiver app id and the Android version.
 *
 * - `chooser`: the chooser with two devices; `searching` / `none`: the chooser with none, still
 *   looking or after the search gave up; `connecting` / `failed`: the chooser connecting to, or
 *   failed to connect to, "Living room TV";
 * - `showing`: showing on "Living room TV" (the page from `--ei demoCastStep <n>`, else the overview);
 * - `refused`: the chooser as after ACCESS_LOCAL_NETWORK was refused on Android 17+ (one line and
 *   Open settings); nothing is asked.
 */
enum class GoogleCastDemoState { CHOOSER, SEARCHING, NONE, CONNECTING, FAILED, SHOWING, REFUSED;

    val opensChooser: Boolean get() = this != SHOWING

    companion object {
        fun of(name: String?): GoogleCastDemoState? = entries.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }
}

/** The demo's stand-in for [PlayGoogleCast]. */
internal class DemoGoogleCast(val state: GoogleCastDemoState) : GoogleCastBackend {
    private val livingRoom = CastDevice("demo-living-room", "Living room TV")
    private val kitchen = CastDevice("demo-kitchen", "Kitchen display")

    override val devices: StateFlow<List<CastDevice>> = MutableStateFlow(
        if (state == GoogleCastDemoState.SEARCHING || state == GoogleCastDemoState.NONE) emptyList() else listOf(kitchen, livingRoom)
    )

    private val _link = MutableStateFlow(
        when (state) {
            GoogleCastDemoState.CONNECTING -> CastLink.Connecting(livingRoom)
            GoogleCastDemoState.FAILED -> CastLink.Failed(livingRoom)
            GoogleCastDemoState.SHOWING -> CastLink.Connected(livingRoom, 1)
            else -> CastLink.Idle
        }
    )
    override val link: StateFlow<CastLink> = _link.asStateFlow()

    /** The device the demo connects to or shows on. */
    val device: CastDevice get() = livingRoom

    /** "No screens found" at once, without waiting for the search to give up. */
    val searchGaveUp: Boolean get() = state == GoogleCastDemoState.NONE

    override fun discover(owner: Any, mode: CastDiscovery) = Unit
    override fun connect(device: CastDevice) { _link.value = CastLink.Connecting(device) }
    override fun send(message: String) = Unit
    override fun setReceiver(onMessage: ((String) -> Unit)?) = Unit
    override fun end() { _link.value = CastLink.Idle }
    override fun clearFailure() { if (_link.value is CastLink.Failed) _link.value = CastLink.Idle }
}
