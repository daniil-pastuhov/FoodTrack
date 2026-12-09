package com.foodtracker.android.recipe.cast

import kotlinx.coroutines.flow.StateFlow

/** A Cast device that can run our receiver, as the chooser lists it. */
data class CastDevice(val id: String, val name: String)

/** The Cast session as the recipe page sees it. */
sealed interface CastLink {
    /** No session. */
    data object Idle : CastLink

    /** Starting a session on [device], or getting it back after a drop (suspended). */
    data class Connecting(val device: CastDevice) : CastLink

    /** Our receiver runs on [device] and the channel is up. [connection] counts each start or
     *  resume, so a new one is told apart from the last (the receiver may have been reloaded). */
    data class Connected(val device: CastDevice, val connection: Int) : CastLink

    /** The session on [device] could not start. */
    data class Failed(val device: CastDevice) : CastLink
}

/** How hard to look for devices: not at all, while a recipe page that offers the button is on
 *  screen (the system's low-power discovery), or while the chooser is open (an active scan). */
enum class CastDiscovery { OFF, PAGE, CHOOSER }

/**
 * The seam between the recipe page and Google's Cast framework ([PlayGoogleCast]); demo launches
 * use [DemoGoogleCast], tests a fake. Main thread only.
 */
interface GoogleCastBackend {
    /** Devices found for our receiver app id, by name. */
    val devices: StateFlow<List<CastDevice>>

    val link: StateFlow<CastLink>

    /** How hard [owner] (one recipe page) wants to look; [CastDiscovery.OFF] withdraws it. The
     *  hardest wish of all owners applies, so a page being left can't stop the next one's. */
    fun discover(owner: Any, mode: CastDiscovery)

    /** Starts a session on [device]; [link] follows. */
    fun connect(device: CastDevice)

    /** Sends [message] on our channel (cast-receiver/PROTOCOL.md); nothing while not connected. */
    fun send(message: String)

    /** What the receiver sends us, or null to stop listening. */
    fun setReceiver(onMessage: ((String) -> Unit)?)

    /** Ends the session and stops our receiver app on the device (also cancels one starting). */
    fun end()

    /** Forgets a failure, so the chooser no longer shows it. */
    fun clearFailure()
}
