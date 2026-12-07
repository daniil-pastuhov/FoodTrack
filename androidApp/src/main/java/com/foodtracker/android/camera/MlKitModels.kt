package com.foodtracker.android.camera

import android.content.Context
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.OptionalModuleApi
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The ML Kit vision models the app uses. They are the Google Play services ("unbundled") flavour:
 * the models live in Play services, not in the APK, which keeps ~26 MB of native code per ABI and
 * ~4.5 MB of models out of the app. Play fetches them when the app is installed (the manifest's
 * `com.google.mlkit.vision.DEPENDENCIES`: barcode, ocr, ica), or on first use; until one is there,
 * its client returns nothing. The scanner therefore asks [prepareModel] first and says so while a
 * model is still on its way ("Getting the scanner ready…"), and when it can't come (no Play
 * services, Play services too old, no connection after a few tries), with typing by hand still there.
 */
enum class MlKitModel { BARCODE, TEXT, LABELS }

/** Where a model stands, as the scanner shows it. */
sealed interface ModelReadiness {
    /** Asking Play services; quick, so shown as the ordinary scanner. */
    data object Checking : ModelReadiness

    /** Asked for and on its way. */
    data object Preparing : ModelReadiness

    data object Ready : ModelReadiness

    data class Failed(val reason: ModelFailure) : ModelReadiness
}

enum class ModelFailure {
    /** Play services is there but the model didn't arrive after [ModelPreparation.ATTEMPTS]
     *  tries (usually no connection). Temporary: Try again, or the next time the scanner opens. */
    NOT_DOWNLOADED,

    /** Play services is out of date; the person can update it. */
    PLAY_SERVICES_OUTDATED,

    /** Play services is turned off; the person can turn it on. */
    PLAY_SERVICES_DISABLED,

    /** No Play services on this phone (a sideloaded build on a phone without Google): nothing
     *  the app can fetch the model through. */
    NO_PLAY_SERVICES
}

/** What one check of a model found. */
internal sealed interface ModelCheck {
    data object Available : ModelCheck
    data object Missing : ModelCheck
    data class PlayServicesProblem(val failure: ModelFailure) : ModelCheck
}

/** Play services' side of [prepareModel], a seam for tests. */
internal interface ModelSource {
    suspend fun check(): ModelCheck

    /** Asks for the model now and returns once the install ends: true when it completed. Calls
     *  [onUpdate] each time more of it has been downloaded. */
    suspend fun install(onUpdate: () -> Unit): Boolean
}

internal object ModelPreparation {
    /** Tries before the scanner says it can't get ready (owner, 2026-12-07: a failure only after
     *  several attempts, and never remembered). */
    const val ATTEMPTS = 3

    /** Waits between tries. */
    val RETRY_DELAYS_MILLIS = listOf(3_000L, 10_000L)

    /** An install that downloads nothing for this long counts as a failed try: Play services keeps
     *  a request pending (seen on an emulator: about a minute of "pending" before each "failed")
     *  while it waits for a connection that may not come. A download that moves is never cut off. */
    const val QUIET_MILLIS = 20_000L
}

/**
 * Makes sure [source]'s model is on the device, reporting each step to [emit] and ending on
 * [ModelReadiness.Ready] or [ModelReadiness.Failed]: a Play services problem fails at once, a
 * model that doesn't arrive is asked for again, [ModelPreparation.ATTEMPTS] times in all.
 */
internal suspend fun prepareModel(source: ModelSource, emit: (ModelReadiness) -> Unit): ModelReadiness {
    emit(ModelReadiness.Checking)
    for (attempt in 0 until ModelPreparation.ATTEMPTS) {
        when (val check = source.check()) {
            ModelCheck.Available -> return ModelReadiness.Ready.also(emit)
            is ModelCheck.PlayServicesProblem -> return ModelReadiness.Failed(check.failure).also(emit)
            ModelCheck.Missing -> Unit
        }
        emit(ModelReadiness.Preparing)
        val completed = installQuietTimeout(source)
        if (completed && source.check() == ModelCheck.Available) return ModelReadiness.Ready.also(emit)
        ModelPreparation.RETRY_DELAYS_MILLIS.getOrNull(attempt)?.let { delay(it) }
    }
    return ModelReadiness.Failed(ModelFailure.NOT_DOWNLOADED).also(emit)
}

/** [ModelSource.install], given up on after [ModelPreparation.QUIET_MILLIS] without an update. */
private suspend fun installQuietTimeout(source: ModelSource): Boolean = coroutineScope {
    var heard = false
    val install = async {
        source.install { heard = true }
    }
    var result: Boolean? = null
    do {
        heard = false
        result = withTimeoutOrNull(ModelPreparation.QUIET_MILLIS) { install.await() }
    } while (result == null && heard)
    if (result == null) install.cancel()
    result ?: false
}

/** The real [ModelSource]: Google Play services' ModuleInstallClient. */
internal class PlayServicesModelSource(context: Context, private val model: MlKitModel) : ModelSource {
    private val appContext = context.applicationContext
    private val modules = ModuleInstall.getClient(appContext)

    override suspend fun check(): ModelCheck {
        playServicesProblem(appContext)?.let { return ModelCheck.PlayServicesProblem(it) }
        return suspendCancellableCoroutine { continuation ->
            modules.areModulesAvailable(MlKitModels.api(model))
                .addOnSuccessListener { continuation.resume(if (it.areModulesAvailable()) ModelCheck.Available else ModelCheck.Missing) }
                // Play services answered with an error: try again, as for a missing model.
                .addOnFailureListener { continuation.resume(ModelCheck.Missing) }
        }
    }

    override suspend fun install(onUpdate: () -> Unit): Boolean = suspendCancellableCoroutine { continuation ->
        val done = AtomicBoolean(false)
        lateinit var listener: InstallStatusListener
        fun finish(completed: Boolean) {
            if (done.compareAndSet(false, true)) {
                modules.unregisterListener(listener)
                continuation.resume(completed)
            }
        }
        var downloaded = 0L
        listener = InstallStatusListener { update: ModuleInstallStatusUpdate ->
            when (update.installState) {
                InstallState.STATE_COMPLETED -> finish(true)
                InstallState.STATE_FAILED, InstallState.STATE_CANCELED -> finish(false)
                else -> {
                    // Only bytes that moved count: Play services also reports a pending request
                    // that is going nowhere.
                    val bytes = update.progressInfo?.bytesDownloaded ?: 0L
                    if (bytes > downloaded) {
                        downloaded = bytes
                        onUpdate()
                    }
                }
            }
        }
        val request = ModuleInstallRequest.newBuilder()
            .addApi(MlKitModels.api(model))
            .setListener(listener)
            .build()
        modules.installModules(request)
            .addOnSuccessListener { if (it.areModulesAlreadyInstalled()) finish(true) }
            .addOnFailureListener { finish(false) }
        continuation.invokeOnCancellation {
            if (done.compareAndSet(false, true)) modules.unregisterListener(listener)
        }
    }
}

/** Play services' state as a reason the models can't come, or null when it is usable. */
internal fun playServicesProblem(context: Context): ModelFailure? =
    when (GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)) {
        ConnectionResult.SUCCESS, ConnectionResult.SERVICE_UPDATING -> null
        ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED -> ModelFailure.PLAY_SERVICES_OUTDATED
        ConnectionResult.SERVICE_DISABLED -> ModelFailure.PLAY_SERVICES_DISABLED
        else -> ModelFailure.NO_PLAY_SERVICES
    }

object MlKitModels {
    // Clients kept only as the OptionalModuleApi that names each model to ModuleInstallClient;
    // the ones that read live in the analyzers and recognisers.
    private val barcodeApi by lazy { BarcodeScanning.getClient() }
    private val textApi by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val labelsApi by lazy { ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS) }

    internal fun api(model: MlKitModel): OptionalModuleApi = when (model) {
        MlKitModel.BARCODE -> barcodeApi
        MlKitModel.TEXT -> textApi
        MlKitModel.LABELS -> labelsApi
    }

    /** [prepareModel] against Play services. */
    suspend fun prepare(context: Context, model: MlKitModel, emit: (ModelReadiness) -> Unit = {}): ModelReadiness =
        prepareModel(PlayServicesModelSource(context, model), emit)

    /**
     * Asks Play services for [models] now, without waiting or telling anyone: the scanner calls it
     * when it opens, so the models a mode doesn't need yet (the date reader beside the barcode,
     * the photo labeller) are on their way before they are wanted. Does nothing without Play
     * services; failures are quiet, since every user checks again.
     */
    fun requestQuietly(context: Context, models: Collection<MlKitModel>) {
        if (models.isEmpty() || playServicesProblem(context.applicationContext) != null) return
        val request = ModuleInstallRequest.newBuilder().apply { models.forEach { addApi(api(it)) } }.build()
        runCatching { ModuleInstall.getClient(context.applicationContext).installModules(request) }
    }
}
