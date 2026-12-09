package com.foodtracker.android.recipe.cast

/*
 * Google Cast ("Show on the big screen" on a Chromecast, Google TV or a TV with Cast built in;
 * owner's decision 2026-12-09, protocol in cast-receiver/PROTOCOL.md) on Android, decided here
 * and nowhere else:
 *
 * - OFF without a receiver app id (GoogleCast.xcconfig's CAST_RECEIVER_APP_ID, BuildConfig; empty is
 *   how the app ships until the owner registers one) or without usable Google Play services (the
 *   Cast framework runs in it; a sideloaded build on a phone without it simply has no Cast);
 * - NEEDS_PERMISSION on Android 17 (API 37) and later until the person has granted
 *   ACCESS_LOCAL_NETWORK: Android 17 blocks the local network for apps targeting 37 without it,
 *   and the Cast SDK's discovery then finds nothing
 *   (https://developer.android.com/privacy-and-security/local-network-permission). The owner
 *   decided on 9 Dec to ask for it ("yes, ask permission"), in context, on the tap of "Show on the
 *   big screen", never at launch. Until it is granted nothing of the Cast SDK starts;
 * - ON otherwise.
 *
 * OFF means nothing of Cast runs: CastContext is never asked for (it reads the OptionsProvider
 * named in the manifest only then), and the recipe page is exactly as without Cast.
 */

/** The first Android release whose local network needs ACCESS_LOCAL_NETWORK (for apps targeting it). */
const val LOCAL_NETWORK_PERMISSION_SDK = 37

/** android.permission.ACCESS_LOCAL_NETWORK (API 37), spelled out so older compile paths need no constant. */
const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

/** Whether Google Cast may run on this install now. */
enum class GoogleCastState {
    /** No Cast at all: no id, or no Play services. */
    OFF,

    /** Android 17+ without ACCESS_LOCAL_NETWORK: the button shows, its tap asks, nothing of Cast runs. */
    NEEDS_PERMISSION,

    /** Cast runs: discovery while a recipe page is on screen. */
    ON
}

/**
 * The one rule. [playServicesUsable] is asked only with an app id, and [localNetworkGranted] only
 * on Android 17+ with Play services usable, so an install with no app id touches nothing for Cast.
 */
fun googleCastState(
    appId: String,
    sdkInt: Int,
    playServicesUsable: () -> Boolean,
    localNetworkGranted: () -> Boolean
): GoogleCastState = when {
    appId.isBlank() -> GoogleCastState.OFF
    !playServicesUsable() -> GoogleCastState.OFF
    sdkInt >= LOCAL_NETWORK_PERMISSION_SDK && !localNetworkGranted() -> GoogleCastState.NEEDS_PERMISSION
    else -> GoogleCastState.ON
}
