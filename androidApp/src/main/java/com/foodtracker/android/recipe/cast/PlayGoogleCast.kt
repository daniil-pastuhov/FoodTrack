package com.foodtracker.android.recipe.cast

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.foodtracker.android.BuildConfig
import com.foodtracker.recipe.CAST_NAMESPACE
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Google Cast's options, read by the framework from the manifest's OPTIONS_PROVIDER_CLASS_NAME
 * meta-data the first time [CastContext] is asked for, which only [GoogleCast.backend] does, and
 * only when [googleCastState] is ON (developers.google.com/cast/docs/android_sender/integrate).
 *
 * - No media session and no media notification: [CastMediaOptions] with neither (left unset, the
 *   23.0.0 builder fills in a default with both, whatever its reference page says), and no
 *   reconnection service or saved-session resume. A session does go on while the app is in the
 *   background or the phone's screen is off (the connection is Play services'; the recipe page
 *   doesn't end it on ON_STOP), and a drop in that time is resumed by the framework when it can;
 *   none of these is needed for that: the reconnection service is a foreground service that would
 *   keep reconnecting after Wi-Fi comes back with the app gone, and a saved-session resume would
 *   bring a session back into a later run that no recipe page asked for. That is why the
 *   manifest removes the framework's ReconnectionService and MediaIntentReceiver (its
 *   FOREGROUND_SERVICE stays: WorkManager already declares it). Nothing on the phone shows while
 *   it runs in the background (no notification): the TV shows the recipe, and the receiver
 *   lets its screen sleep two hours after the last move and leaves the recipe 30 minutes after
 *   every phone has gone (cast-receiver/PROTOCOL.md, "Lifecycle").
 * - Ending the session stops our receiver app, so the TV leaves the recipe.
 * (developers.google.com/android/reference/com/google/android/gms/cast/framework/CastOptions.Builder)
 */
class CastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions = CastOptions.Builder()
        .setReceiverApplicationId(BuildConfig.CAST_RECEIVER_APP_ID)
        .setCastMediaOptions(CastMediaOptions.Builder().setNotificationOptions(null).setMediaSessionEnabled(false).build())
        .setEnableReconnectionService(false)
        .setResumeSavedSession(false)
        .setStopReceiverApplicationWhenEndingSession(true)
        .setSessionTransferEnabled(false)
        .build()

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

/** The process's one way to Google Cast: [state] now, and the backend only while it is ON. */
object GoogleCast {
    private var playServices: Boolean? = null
    private var instance: GoogleCastBackend? = null

    /** Tests only: stands in for BuildConfig.CAST_RECEIVER_APP_ID, so tests don't depend on GoogleCast.xcconfig. */
    @androidx.annotation.VisibleForTesting
    internal var appIdOverride: String? = null

    /** Tests only: stands in for [state] (RecipeCastGoogleFlowTest). */
    @androidx.annotation.VisibleForTesting
    internal var stateOverride: GoogleCastState? = null

    /** Tests only: stands in for Play services' Cast once [state] is ON (RecipeCastGoogleFlowTest). */
    @androidx.annotation.VisibleForTesting
    internal var override: GoogleCastBackend? = null

    /** Makes the real backend; tests count its calls (nothing may reach CastContext unless ON). */
    @androidx.annotation.VisibleForTesting
    internal var factory: (Context) -> GoogleCastBackend = { PlayGoogleCast(it) }

    /** Main thread. Asked again whenever it may have changed (the permission, on resume). */
    fun state(context: Context): GoogleCastState = stateOverride ?: googleCastState(
        appId = appIdOverride ?: BuildConfig.CAST_RECEIVER_APP_ID,
        sdkInt = Build.VERSION.SDK_INT,
        playServicesUsable = { playServices ?: playServicesUsable(context).also { playServices = it } },
        localNetworkGranted = { localNetworkGranted(context) }
    )

    /** Main thread. Null unless [state] is ON; the first call then starts the framework (asynchronously). */
    fun backend(context: Context): GoogleCastBackend? {
        if (state(context) != GoogleCastState.ON) return null
        override?.let { return it }
        return instance ?: factory(context.applicationContext).also { instance = it }
    }

    @androidx.annotation.VisibleForTesting
    internal fun resetForTests() {
        playServices = null
        instance = null
        stateOverride = null
        appIdOverride = null
        override = null
        factory = { PlayGoogleCast(it) }
    }

    private fun localNetworkGranted(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

    private fun playServicesUsable(context: Context): Boolean = runCatching {
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
    }.getOrDefault(false)
}

/**
 * [GoogleCastBackend] on Play services' Cast framework and androidx.mediarouter. [CastContext]
 * comes asynchronously (getSharedInstance(Context, Executor)); if it fails (the Cast module can't
 * load: ModuleUnavailableException, or anything else) Cast stays quietly empty: no device is ever
 * listed, so the page shows no Cast button.
 *
 * Discovery is MediaRouter's for the framework's merged selector (our app id only): REQUEST_DISCOVERY
 * while a recipe page is on screen, with PERFORM_ACTIVE_SCAN added while the chooser is open, and
 * no callback at all otherwise. Picking a device selects its route, which the framework turns into
 * a session (the way its own MediaRouteChooserDialog does).
 */
internal class PlayGoogleCast(private val context: Context) : GoogleCastBackend {
    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    private val _link = MutableStateFlow<CastLink>(CastLink.Idle)
    override val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()
    override val link: StateFlow<CastLink> = _link.asStateFlow()

    private var cast: CastContext? = null
    private var router: MediaRouter? = null
    private var selector: MediaRouteSelector? = null
    private val wishes = mutableMapOf<Any, CastDiscovery>()
    private val mode: CastDiscovery get() = wishes.values.maxOrNull() ?: CastDiscovery.OFF
    private var callbackFlags: Int? = null
    private var receiver: ((String) -> Unit)? = null
    private var pending: CastDevice? = null
    private var connections = 0

    init {
        runCatching {
            CastContext.getSharedInstance(context, ContextCompat.getMainExecutor(context))
                .addOnSuccessListener { ready(it) }
        }
    }

    private fun ready(castContext: CastContext) {
        runCatching {
            cast = castContext
            router = MediaRouter.getInstance(context)
            selector = castContext.mergedSelector
            castContext.sessionManager.addSessionManagerListener(sessions, CastSession::class.java)
            applyDiscovery()
        }.onFailure { cast = null }
    }

    private val routes = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refresh()
    }

    private fun refresh() {
        val router = router ?: return
        val selector = selector ?: return
        _devices.value = router.routes
            .filter { !it.isDefaultOrBluetooth && it.isEnabled && it.matchesSelector(selector) }
            .map { CastDevice(it.id, it.name.trim().ifEmpty { it.id }) }
            .distinctBy { it.id }
            .sortedBy { it.name.lowercase() }
    }

    override fun discover(owner: Any, mode: CastDiscovery) {
        if (mode == CastDiscovery.OFF) wishes.remove(owner) else wishes[owner] = mode
        applyDiscovery()
    }

    private fun applyDiscovery() {
        val router = router ?: return
        val selector = selector ?: return
        val flags = when (mode) {
            CastDiscovery.OFF -> null
            CastDiscovery.PAGE -> MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY
            CastDiscovery.CHOOSER -> MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY or MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN
        }
        if (flags == callbackFlags) return
        router.removeCallback(routes)
        callbackFlags = flags
        if (flags != null) {
            router.addCallback(selector, routes, flags)
            refresh()
        } else {
            _devices.value = emptyList()
        }
    }

    override fun connect(device: CastDevice) {
        pending = device
        val route = router?.routes?.firstOrNull { it.id == device.id }
        if (route == null) {
            _link.value = CastLink.Failed(device)
            return
        }
        _link.value = CastLink.Connecting(device)
        runCatching { route.select() }.onFailure { _link.value = CastLink.Failed(device) }
    }

    override fun send(message: String) {
        val session = cast?.sessionManager?.currentCastSession ?: return
        if (!session.isConnected) return
        runCatching { session.sendMessage(CAST_NAMESPACE, message) }
    }

    override fun setReceiver(onMessage: ((String) -> Unit)?) {
        receiver = onMessage
    }

    override fun end() {
        pending = null
        runCatching { cast?.sessionManager?.endCurrentSession(true) }
        if (_link.value !is CastLink.Failed) _link.value = CastLink.Idle
    }

    override fun clearFailure() {
        if (_link.value is CastLink.Failed) _link.value = CastLink.Idle
    }

    private fun deviceOf(session: CastSession): CastDevice {
        val device = runCatching { session.castDevice }.getOrNull()
        return pending?.takeIf { device == null } ?: CastDevice(device?.deviceId ?: "", device?.friendlyName?.trim().orEmpty().ifEmpty { pending?.name.orEmpty() })
    }

    private fun attach(session: CastSession) {
        runCatching {
            session.setMessageReceivedCallbacks(CAST_NAMESPACE) { _, namespace, message ->
                if (namespace == CAST_NAMESPACE) receiver?.invoke(message)
            }
        }
        connections++
        _link.value = CastLink.Connected(deviceOf(session), connections)
    }

    private val sessions = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) {
            _link.value = CastLink.Connecting(deviceOf(session))
        }

        override fun onSessionStarted(session: CastSession, sessionId: String) = attach(session)

        override fun onSessionStartFailed(session: CastSession, error: Int) {
            _link.value = CastLink.Failed(deviceOf(session))
            pending = null
        }

        override fun onSessionEnding(session: CastSession) = Unit

        override fun onSessionEnded(session: CastSession, error: Int) {
            if (_link.value !is CastLink.Failed) _link.value = CastLink.Idle
            pending = null
        }

        override fun onSessionResuming(session: CastSession, sessionId: String) {
            _link.value = CastLink.Connecting(deviceOf(session))
        }

        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) = attach(session)

        override fun onSessionResumeFailed(session: CastSession, error: Int) {
            _link.value = CastLink.Idle
        }

        override fun onSessionSuspended(session: CastSession, reason: Int) {
            _link.value = CastLink.Connecting(deviceOf(session))
        }
    }
}
