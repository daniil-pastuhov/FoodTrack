package com.foodtracker.recipe

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonElement

/** The pack sheet, from opening it to the store's answer. */
sealed interface BuySheet {
    /** Asking the store for its prices. */
    data object Loading : BuySheet

    /** [purchasing] while the store's payment sheet is up or the server is checking the
     *  purchase: the packs are disabled and Continue spins. */
    data class Packs(val packs: List<StorePack>, val selected: String, val purchasing: Boolean = false) : BuySheet

    /** Where recipes should live, asked before the first purchase. [signingIn] while that
     *  sign-in runs. */
    data class Choice(val packs: List<StorePack>, val selected: String, val signingIn: SignInProvider? = null) : BuySheet

    /** The store can't be reached, or purchases are off on this device. */
    data object StoreUnavailable : BuySheet

    /** App Check refused this install as a purchase started, before any money moved: recipes
     *  from packs aren't available here. Not a connection problem, so no Try again. */
    data object NotAvailableHere : BuySheet
}

/** A lasting condition of the server route (T4). */
enum class ServerIssue {
    OFFLINE,

    /** Generation is switched off on our side. Buying is hidden meanwhile. */
    PAUSED,

    /** Our server stayed too busy to take the request (every instance busy, or this account's
     *  other generation still running) for as long as the app kept asking. The request is kept,
     *  nothing was taken, and Try again sends it with its own id. */
    BUSY
}

/** Why a purchase was dropped without adding recipes. */
enum class PurchaseRejection {
    /** The server said it isn't a valid, unrefunded purchase of ours (REJECTED_PERMANENT). */
    REFUSED,

    /** This build may not redeem store purchases (STORE_MISMATCH). Nothing was recorded or
     *  consumed, so the store refunds the purchase by itself. */
    WRONG_BUILD
}

/** Where the allergen consent step was opened: before a server request (agreeing goes on to
 *  write it) or from the switch in Recipe settings (agreeing only records it). */
enum class ConsentPrompt { BEFORE_WRITING, FROM_SETTINGS }

/** A sign-in whose account already exists while this phone holds recipes: asked before the two
 *  are joined. */
data class MergePrompt(val phoneBalance: Int, val accountBalance: Int?)

sealed interface PaidEvent {
    data class RecipesAdded(val count: Int) : PaidEvent
    data object SignInFailed : PaidEvent

    /** Adding a sign-in that belongs to another account. */
    data object SignInInUse : PaidEvent
    data object AccountDeleted : PaidEvent

    /** The recipes kept on this device (an anonymous account) and what our server held for them
     *  were deleted; the device is back to never having bought. */
    data object DeviceDataDeleted : PaidEvent
    data object AccountActionFailed : PaidEvent

    /** Deleting waits for a purchase that is paid, or whose payment is under way, and not added
     *  yet: the server ties it to this account, so deleting now would leave it with nobody. */
    data object DeletionWaitsForPurchase : PaidEvent

    /** Deleting waits for a recipe that is still being written. */
    data object AccountBusy : PaidEvent

    /** A sign-in joined this install to an existing account and [moved] recipes came with it;
     *  negative when this install owed recipes after a store refund, taken from the account. */
    data class Merged(val moved: Int) : PaidEvent

    /** A request sent earlier, that the person had moved on from or the app had lost the answer
     *  to, was written after all and is now in Saved recipes. */
    data class EarlierSaved(val menu: Boolean) : PaidEvent

    /** A request sent earlier failed on the server and was counted: [taken] recipes. */
    data class EarlierRefused(val taken: Int) : PaidEvent

    /** How a claim of the free recipes for signing in ended ([WelcomeOutcome]); ALREADY is
     *  [PaidUiState.welcomeAlready] instead, a dialog. */
    data class Welcome(val outcome: WelcomeOutcome) : PaidEvent
}

data class PaidUiState(
    /** Whether this build offers the server route at all. */
    val available: Boolean = false,
    /** The last count the server reported; null before it has reported for this account. */
    val balance: Int? = null,
    val account: AccountState = AccountState(),
    val providers: Set<SignInProvider> = emptySet(),
    val sheet: BuySheet? = null,
    /** Recipes paid for in the store that the server hasn't confirmed yet. */
    val unconfirmedRecipes: Int = 0,
    /** The server is checking a purchase right now. */
    val verifying: Boolean = false,
    val paymentPending: Boolean = false,
    /** A purchase dropped for good, and why: shown until dismissed (T6). */
    val rejection: PurchaseRejection? = null,
    /** Recipes paid for in the store by another account than the one signed in now
     *  (PURCHASE_ACCOUNT_MISMATCH): kept, and added once that account signs in. */
    val elsewhereRecipes: Int = 0,
    /** The server won't take this build's store purchases (STORE_MISMATCH): buying is hidden for
     *  the rest of the run. */
    val storeRefused: Boolean = false,
    /** The server is too busy right now and the app is asking again: a calm state, not an error. */
    val serverBusy: Boolean = false,
    val issue: ServerIssue? = null,
    /** The server is writing a recipe or a menu. */
    val writing: RecipeMode? = null,
    val merge: MergePrompt? = null,
    /** A sign-in, sign-out or deletion is running. */
    val accountBusy: Boolean = false,
    val event: PaidEvent? = null,
    /** Whether the store sells any pack to this build: null until it has answered. */
    val packsOffered: Boolean? = null,
    /** What a recipe and a menu take, as the server last said. */
    val costs: RecipeCosts = RecipeCosts(),
    /** The server said `acceptsMenuDays`: the menu set's Days choice and one course a day are
     *  offered, priced from [RecipeCosts.menuSets]. */
    val menuSets: Boolean = false,
    /** The server said `acceptsTaste`: a saved taste profile goes with its requests, and the
     *  server action says so ([RecipeUiState.sendsTaste]). */
    val takesTaste: Boolean = false,
    /** The server's taste quiz version from its last reply ([RecipePaidSnapshot.tasteQuizVersion]). */
    val tasteQuizVersion: String? = null,
    /** The server said `acceptsOptionalIngredients`: "Send all products" sends the other items
     *  to it (and the menu form counts them as usable). */
    val serverTakesOptional: Boolean = false,
    /** The days of the menu being written ([writing] MENU), for the writing screen's title. */
    val writingDays: Int = DEFAULT_MENU_DAYS,
    /** The pictures the recipe being written comes with, for the writing screen's wording. */
    val writingPictures: PictureLevel = PictureLevel.NONE,
    /** The server said `acceptsRecipeImage`: the Pictures row may show, for the levels [costs] prices. */
    val takesRecipeImage: Boolean = false,
    /** The server said `acceptsReports`: the results it wrote offer "Report this recipe". */
    val takesReports: Boolean = false,
    /** The server said `acceptsWish`: "Describe what you want" may offer the server route. */
    val takesWish: Boolean = false,
    /** The server said `acceptsWishWithoutItems`: "Describe what you want" may offer it with nothing
     *  ticked too ([wishServerOffered]). */
    val takesWishWithoutItems: Boolean = false,
    /** Our server reads photos into a recipe on this install, on these terms ([importTermsOf]);
     *  null: it doesn't (or hasn't said). */
    val importTerms: ImportTerms? = null,
    /** An import our server is reading for the person now; null otherwise. */
    val importing: ImportProgress? = null,
    /** The server won't sell to this account (earlier purchases refunded after use). */
    val purchasesBlocked: Boolean = false,
    /** The account was deleted but the server could not remove Apple's link to the app
     *  (`appleLinkRemoved: false`): the person is told how, until they dismiss it. */
    val appleLinkLeft: Boolean = false,
    /** The answer to sending allergens to our server, as recorded on this phone. */
    val allergenConsent: AllergenConsentRecord? = null,
    /** The consent step on screen, and where it was opened from; null when not shown. */
    val consentPrompt: ConsentPrompt? = null,
    /** A deletion was asked for in this run, whatever came of it: no rating request follows. */
    val deletionTried: Boolean = false,
    /** The cheapest pack as the store formats its price, once the store has been asked (which
     *  the tab does anyway, to know whether to offer packs); null before, and when it couldn't. */
    val lowestPrice: String? = null,
    /** The cached `getWelcomeOffer` answer while it is under a day old, else 0 ([welcomeRecipesOf]). */
    val welcomeOffer: Int = 0,
    /** The `welcomeRecipes` beside this account's balance while under a day old; null when none
     *  arrived in the last day. */
    val welcomeAccount: Int? = null,
    /** This account's claim settled on this device: no hint for it again. */
    val welcomeClaimed: Boolean = false,
    /** A one-tap claim (signed in) is running: its button spins. */
    val welcomeClaiming: Boolean = false,
    /** The sign-in sheet before a claim; null when not shown. */
    val welcomeSheet: WelcomeSheet? = null,
    /** The claim answered ALREADY: the dialog, until closed. */
    val welcomeAlready: Boolean = false,
    /** What the last `getBalance` said about the grocery catalog, for this account only
     *  ([com.foodtracker.grocery.GroceryStateHolder]). */
    val grocery: com.foodtracker.grocery.GroceryAccess = com.foodtracker.grocery.GroceryAccess()
) {
    /** Free recipes for signing in, as the hint shows them; null for none ([welcomeHint]). */
    val welcome: WelcomeHint? get() = welcomeHint(this)

    /** Buying is offered: only once the store has shown it has packs, so there is never a Buy
     *  that leads nowhere; hidden while the server is paused, and while a payment is waiting or
     *  unconfirmed, so nobody pays twice. */
    val canBuy: Boolean
        get() = available && !purchasesBlocked && !storeRefused && packsOffered == true && issue != ServerIssue.PAUSED &&
            unconfirmedRecipes == 0 && !paymentPending

    val purchaseRejected: Boolean get() = rejection != null

    /** Deleting is held back while a purchase of this account is unconfirmed or its payment is
     *  still under way (not one refused as another account's, which isn't this account's). */
    val deletionWaitsForPurchase: Boolean get() = unconfirmedRecipes > 0 || paymentPending
}

/** Danish, which only a server that says `acceptsDanish` takes (functions/CONTRACT.md). */
private const val DANISH = "da"

/** How long a "paused" answer stands before the tab offers the server again. */
private const val PAUSE_RECHECK_MILLIS = 5 * 60_000L

/** How often the count may be asked for on resume. */
private const val BALANCE_REFRESH_MILLIS = 60_000L

/** How long to keep asking about a generation the server is still writing: past its reservation
 *  deadline (60 s for a recipe, 180 s for a menu) plus the sweeper's margin. */
private const val RECIPE_POLL_MILLIS = 150_000L

/** The same for a recipe with pictures: its reservation runs 55 s longer with the dish's picture
 *  and 105 s with step pictures (functions/src/constants.ts IMAGE.reservationExtraMs), so 115 s and
 *  165 s, plus the sweeper's minute (225 s at most): 45 s to spare even then; as long as a menu,
 *  the same on iOS. */
private const val PICTURE_POLL_MILLIS = 270_000L

/** How long an import is waited for, all told: the call itself waits up to 240 s
 *  (functions/CONTRACT.md "`importRecipe`"), then `getGeneration` is asked until this. */
private const val IMPORT_POLL_MILLIS = 330_000L
private const val MENU_POLL_MILLIS = 270_000L

private const val HELD_GENERATION_MAX_MILLIS = 24 * 60 * 60_000L

private const val RESUME_DEDUPE_MILLIS = 5_000L

/** `getGeneration` is asked at most this often (functions/CONTRACT.md: at least 3 s apart)... */
internal const val POLL_MILLIS = 3_000L

/** ...and a little less often once a menu has run for a while. */
internal const val SLOW_POLL_MILLIS = 5_000L
private const val SLOW_POLL_AFTER_MILLIS = 30_000L

/** Waits after a busy or failed answer: doubling from 3 s, never more than 30 s apart. */
private const val BACKOFF_MAX_MILLIS = 30_000L

/** The contract's per-minute limit: "back off and retry after a minute". */
internal const val RATE_LIMIT_WAIT_MILLIS = 60_000L

/** After a round of purchase checks or a recovery that couldn't reach the server, the next
 *  automatic one waits at least this long, however often the app comes to the front. */
private const val AUTO_RETRY_MILLIS = 30_000L

/** How long account calls (`mergeBalance`, `deleteAccount`) keep asking a busy server: past a
 *  menu's generation, which holds the account busy for up to ~2 minutes. */
private const val ACCOUNT_BUSY_MILLIS = 150_000L

/** How often a purchase check is asked again at once while every server instance is busy. */
private const val VERIFY_BUSY_RETRIES = 3

/** The wait before the [attempt]th repeat (0-based) after a busy or failed answer. */
internal fun backoffMillis(attempt: Int): Long =
    (POLL_MILLIS shl attempt.coerceIn(0, 4)).coerceAtMost(BACKOFF_MAX_MILLIS)

/** Errors that, when asking about a request the server may already hold, leave it held. */
private val KEEP_WHEN_ASKING = setOf(
    ServerError.RATE_LIMITED,
    ServerError.BUSY,
    ServerError.UNKNOWN,
    ServerError.USER_DAILY_LIMIT,
    ServerError.DAILY_CAP,
    ServerError.INFRA_FAILURE_LIMIT,
    ServerError.GENERATION_DISABLED,
    ServerError.INSUFFICIENT_CREDITS,
    ServerError.INVALID_REQUEST,
    ServerError.CALLABLE_MISSING
)

/** The server makes its record of a request only once it has read it (an import once its photos are
 *  re-encoded), so "never got it" is not believed of one sent less than this ago. */
internal const val ON_ITS_WAY_MILLIS = 60_000L

/** How often such a request is asked about meanwhile. */
internal const val ON_ITS_WAY_POLL_MILLIS = 5_000L

/** Whether a request last sent at [sentAt] may still arrive at the server at [now]. Never said for
 *  longer than that from [began], when asking about it began, whatever the clock did meanwhile. */
internal fun mayStillArrive(sentAt: Long?, began: Long, now: Long): Boolean =
    sentAt != null && now - sentAt < ON_ITS_WAY_MILLIS && now - began < ON_ITS_WAY_MILLIS

/** Failures of a send that don't say whether the request reached the server. Any other answer is a
 *  refusal: that send took nothing and never will. */
private val MAY_HAVE_ARRIVED = setOf(ServerError.OFFLINE, ServerError.INTERNAL, ServerError.APP_CHECK_REPLAYED)

/** Refusals that say something about the moment, not about the request: an earlier send of the same
 *  one, still arriving, may be taken all the same ([RecipePaid.sendAgain]). */
private val REFUSALS_THAT_PASS = setOf(
    ServerError.OVERLOADED,
    ServerError.RATE_LIMITED,
    ServerError.BUSY,
    ServerError.UNKNOWN,
    ServerError.USER_DAILY_LIMIT,
    ServerError.DAILY_CAP,
    ServerError.INFRA_FAILURE_LIMIT,
    ServerError.GENERATION_DISABLED,
    ServerError.INSUFFICIENT_CREDITS,
    ServerError.IMPORT_UNAVAILABLE
)

/**
 * What the person asked for, as they chose it: never what the balance, the costs or the server's
 * flags make of it, which change while a request is held (its own sparks are set aside meanwhile).
 * Two equal ones are the same ask, whatever the day. In memory only. iOS: `RecipeAsk`.
 */
internal data class RecipeAsk(
    val mode: RecipeMode,
    val courses: Int?,
    val days: Int?,
    val config: RecipeConfig,
    val language: String,
    val items: List<AskedItem>,
    val others: List<AskedItem>,
    val allergens: List<String>,
    val staples: List<String>,
    val taste: Map<String, List<String>>,
    val pictures: PictureLevel,
    val wish: String?
) {
    data class AskedItem(val name: String, val amount: String?, val expiresOn: String, val quantity: Int)
}

/** This state (the form's, or [RecipeUiState.forWishScreen]'s with [wish]) as a [RecipeAsk]. */
internal fun RecipeUiState.recipeAsk(wish: String?): RecipeAsk {
    fun asked(row: com.foodtracker.viewmodel.PantryRow) =
        RecipeAsk.AskedItem(row.item.name, row.item.amount, row.item.expiryDate.toString(), row.item.quantity)
    val menu = mode == RecipeMode.MENU
    return RecipeAsk(
        mode = mode,
        courses = courses.takeIf { menu },
        days = days.takeIf { menu },
        config = config,
        language = language,
        items = selectedRows.map(::asked),
        others = if (options.sendAllItems) otherRows.map(::asked) else emptyList(),
        allergens = allergens.filter { it.isNotBlank() },
        staples = stapleNames,
        taste = taste.answers,
        pictures = if (menu) PictureLevel.NONE else options.pictureLevel,
        wish = wish
    )
}

/**
 * Whether [held] is what [now] asks for, so it goes on under its id instead of a second request
 * being paid for. [askedHere]: the choices it was asked with in this run; null for one from an
 * earlier run, where only the requests can be compared ([fresh]: as it would be sent now), a lower
 * picture level than the chosen one counting as the same, since its own price lowers the balance.
 * iOS: `RecipeWire.heldGoesOn`.
 */
internal fun heldGoesOn(held: GenerateRequest, askedHere: RecipeAsk?, now: RecipeAsk, fresh: GenerateRequest?): Boolean {
    if (askedHere == now) return true
    if (fresh == null) return false
    if (held.sameAskAs(fresh.copy(today = held.today))) return true
    return askedHere == null && (held.image ?: PictureLevel.NONE) <= now.pictures &&
        held.sameAskAs(fresh.copy(today = held.today, image = held.image))
}

/** The English title a menu of [days] days is saved under; the app shows its own words for menus,
 *  with the day count read from the menu itself. */
fun menuSavedTitle(days: Int): String = if (days == 1) "Menu for one day" else "Menu for $days days"

/**
 * The paid route: packs, the purchase's way to the server, the account, and generation on the
 * server. Shares [RecipeStateHolder]'s state, under [RecipeUiState.paid] and the generation
 * fields.
 *
 * Rules from functions/CONTRACT.md:
 * - The count shown is what the server last reported. It changes when a result or a purchase
 *   arrives, never on a tap.
 * - A generation keeps its request id until the server gives a final answer (DONE or FAILED) or
 *   refuses it outright; a lost connection, `internal` or IN_PROGRESS keeps it, so asking again
 *   is never charged twice. The request is kept across restarts and sent again, unchanged,
 *   before anything new.
 * - A purchase is kept on the phone until the server answers GRANTED, ALREADY_GRANTED or
 *   REJECTED_PERMANENT. The app never consumes or acknowledges it: the server does.
 * - No user, App Check token or server call exists until the person starts a purchase.
 */
internal class RecipePaid(
    private val state: MutableStateFlow<RecipeUiState>,
    backend: RecipeBackend,
    private val store: RecipeStore,
    private val account: RecipeAccount,
    private val repository: RecipePaidRepository,
    private val savedRecipeRepository: SavedRecipeRepository,
    private val scope: CoroutineScope,
    private val nowMillis: () -> Long,
    private val newSavedId: () -> String,
    private val newRequestId: () -> String,
    private val today: () -> LocalDate,
    /** Waits the given milliseconds before asking the server again. */
    private val pollDelay: suspend (Long) -> Unit,
    /** Whether the person is on the Recipe tab's writing screen right now. */
    private val isOnScreen: () -> Boolean = { true },
    /** Keeps [id] as unread in Saved recipes. */
    private val markUnread: (String) -> Unit = {},
    /** A reply that carries a balance has just been applied (its `tasteQuizVersion` with it). */
    private val onTermsReply: () -> Unit = {},
    /** Where a reply's pictures are kept, beside the saved row. */
    private val pictureStore: RecipePictureStore = NoRecipePictureStore,
    /** A result saved with fewer pictures than asked for: its quiet lines, for when it is shown. */
    private val onPictureNotice: (savedId: String, notice: PictureNotice) -> Unit = { _, _ -> },
    /** A result a tap brought that was asked for before the person's last changes: its quiet line,
     *  for when it is shown. */
    private val onBeforeChanges: (savedId: String) -> Unit = {},
    /** A report of [requestId] was received by the server: remembered on this device. */
    private val onReported: (requestId: String) -> Unit = {},
    /** The app's language, for a report's `app.language`. */
    private val appLanguage: () -> String = { "en" },
    /** Where the photos of an import are kept on this device until it settles. */
    private val importPhotos: ImportPhotoStore = NoImportPhotoStore,
    /** An import was read and saved (on screen or not): the tray empties. */
    private val onImported: () -> Unit = {}
) {
    /** Every call goes through this, so each reply tells the App Check gate what it found. */
    private val backend: RecipeBackend = AttestationObservingBackend(backend) { noteAttestation(it) }

    /** What App Check has said this run ([AttestationGate]): in memory only. */
    private val gate = MutableStateFlow(AttestationGate())

    /** Set by a reply's terms, so [publish] calls [onTermsReply] once they are on screen. */
    @kotlin.concurrent.Volatile
    private var termsArrived = false

    /** What is kept on the phone. Changed only through [persist], atomically: purchases, the
     *  generation and the count are updated from different coroutines on a multi-threaded
     *  dispatcher, and a plain read-modify-write would lose one of them. */
    private val snapshots = MutableStateFlow(repository.get())
    private val snapshot: RecipePaidSnapshot get() = snapshots.value
    private val purchaseLock = Mutex()
    private val generationLock = Mutex()
    private var pendingMerge: PendingMerge? = null
    private var pausedAt: Long? = null
    private var balanceAskedAt: Long? = null
    private var resumedAt: Long? = null

    /** Set when an automatic purchase check or recovery couldn't reach the server; the next one
     *  waits [AUTO_RETRY_MILLIS]. */
    private var verifyFailedAt: Long? = null
    private var recoveryFailedAt: Long? = null

    /** Purchases the server refused as from the wrong store this run: not sent again. */
    private val wrongStoreTokens = mutableSetOf<String>()

    /** Set when the store turns out to sell this build nothing and nothing is held: the route
     *  hides for the rest of the run, and the free routes stay. App Check refusals hide it only
     *  for a while ([gate]). */
    private var hiddenForRun = false

    private val available: Boolean get() = backend.isAvailable && store.isSupported && !hiddenForRun && !gate.value.hidden

    private var probingPacks = false

    /** Set when the server turns out to predate `getGeneration`: polls go through
     *  `generateRecipe` again for the rest of the run, as they used to. */
    private var getGenerationMissing = false

    /** The request the last [generate] of this run stored, and what it was asked with. The ticks and
     *  the mode aren't kept across launches, so only of one asked in this run can it be said that
     *  the form changed since ([askNow]). */
    private var askedThisRun: Pair<String, RecipeAsk>? = null

    /** Whether the account a tap was made with ([key], null for none yet) is no longer this one:
     *  signed out, deleted or joined into another. A tap that waited then sends nothing new. */
    private fun accountLeft(key: String?): Boolean = key != null && account.state.value.purchaseKey != key

    private enum class HeldFor { MINE, ANOTHER, UNKNOWN }

    /** Whether a held request may still be asked about and sent: only for the account it was sent for
     *  ([sentFor]; null from an older version goes on as it did). [HeldFor.ANOTHER]: joined into
     *  another one since, where it would be written, and charged, anew: let go.
     *  [HeldFor.UNKNOWN]: no account known yet: kept, and nothing asked. */
    private fun heldFor(sentFor: String?): HeldFor = when {
        !accountLeft(sentFor) -> HeldFor.MINE
        account.state.value.purchaseKey == null -> HeldFor.UNKNOWN
        else -> HeldFor.ANOTHER
    }

    private fun askedHere(held: GenerateRequest): RecipeAsk? = askedThisRun?.takeIf { it.first == held.requestId }?.second

    /** The last request sent (not only asked about) in this run, and when a send of it was lost: null
     *  when each one was answered ([onItsWay]). */
    private var lastSent: Pair<String, Long?>? = null

    /** When [requestId] was last sent without an answer: in this run, else as it was stored. */
    private fun sentAt(requestId: String): Long? {
        lastSent?.let { if (it.first == requestId) return it.second }
        val kept = snapshot
        return kept.pendingImport?.takeIf { it.requestId == requestId }?.sinceMillis
            ?: kept.pendingSinceMillis.takeIf { kept.pendingGeneration?.requestId == requestId }
    }

    /** One send of [requestId], noted before it goes (kept for a relaunch) and again once its answer
     *  is lost, as nothing then says when it arrived. [before]: an earlier send's time still open. */
    private suspend fun sending(requestId: String, before: Long?, call: suspend () -> ServerResult<GenerateReply>): ServerResult<GenerateReply> {
        val now = nowMillis()
        persist {
            when (requestId) {
                it.pendingGeneration?.requestId -> it.copy(pendingSinceMillis = now)
                it.pendingImport?.requestId -> it.copy(pendingImport = it.pendingImport?.copy(sinceMillis = now))
                else -> it
            }
        }
        lastSent = requestId to now
        var lost = true
        return try {
            call().also { lost = it is ServerResult.Err && it.error in MAY_HAVE_ARRIVED }
        } finally {
            lastSent = requestId to if (lost) nowMillis() else before
        }
    }

    /** Whether the server may only not have made its record of [requestId] yet ([mayStillArrive]),
     *  asked about since [began]. */
    private fun onItsWay(requestId: String, began: Long): Boolean = mayStillArrive(sentAt(requestId), began, nowMillis())

    /**
     * [requestId] sent once more under its id, as the server doesn't know it. [onFresh] true: a refusal
     * is final, nothing is held for it. When an earlier send may still be arriving, a refusal of this
     * one isn't: the request is asked about until it can't be, and what the server then has of it is
     * returned instead ([onFresh] false).
     */
    private suspend fun sendAgain(requestId: String, onFresh: (Boolean) -> Unit, call: suspend () -> ServerResult<GenerateReply>): ServerResult<GenerateReply> {
        val before = sentAt(requestId)
        val began = nowMillis()
        val arriving = onItsWay(requestId, began)
        onFresh(!arriving)
        val sent = sending(requestId, before, call)
        if (arriving && sent is ServerResult.Err && sent.error in REFUSALS_THAT_PASS) {
            while (onItsWay(requestId, began)) {
                pollDelay(ON_ITS_WAY_POLL_MILLIS)
                val polled = backend.getGeneration(requestId)
                if (polled !is ServerResult.Err || polled.error != ServerError.UNKNOWN_REQUEST) return polled
            }
        }
        onFresh(true)
        return sent
    }

    /** The generation still waiting for its answer, unless it is too old to ask about or was sent for
     *  another account ([heldFor]). */
    private fun held(): GenerateRequest? {
        val request = snapshot.pendingGeneration ?: return null
        val since = snapshot.pendingSinceMillis
        if (since == null || nowMillis() - since > HELD_GENERATION_MAX_MILLIS || heldFor(snapshot.pendingFor) == HeldFor.ANOTHER) {
            persist { it.copy(pendingGeneration = null, pendingSinceMillis = null) }
            return null
        }
        return request
    }

    private fun updatePaid(transform: (PaidUiState) -> PaidUiState) {
        if (demo) return
        state.update { it.copy(paid = transform(it.paid)) }
    }

    /** A debug demo launch shows a made-up paid state: nothing real may overwrite it. */
    private var demo = false

    /** Debug demo launches only: shows [paid] and stops the real route from changing it. */
    fun showDemo(paid: PaidUiState) {
        state.update { it.copy(paid = paid) }
        demo = true
    }

    private fun persist(transform: (RecipePaidSnapshot) -> RecipePaidSnapshot) {
        publish(snapshots.updateAndGet(transform))
    }

    private fun publish(kept: RecipePaidSnapshot) {
        if (demo) return
        val key = account.state.value.purchaseKey
        val now = nowMillis()
        updatePaid {
            it.copy(
                welcomeOffer = welcomeRecipesOf(kept.welcomeOffer, now),
                welcomeAccount = kept.welcomeAccount?.takeIf { answer -> isWelcomeAnswerFresh(answer, now) }?.recipes,
                welcomeClaimed = key != null && key in kept.welcomeClaimed,
                available = shown(it.packsOffered),
                balance = kept.balance,
                // The menu set's table only while the server says it writes them, and the picture
                // prices only while it says it reads `image`.
                costs = (kept.costs ?: RecipeCosts()).let { costs -> if (kept.serverTakesMenuDays) costs else costs.copy(menuSets = emptyMap()) }
                    .let { costs -> if (kept.serverTakesRecipeImage) costs else costs.copy(recipeImage = null, recipeImageSteps = null) },
                purchasesBlocked = kept.purchasesBlocked,
                unconfirmedRecipes = kept.unverified.filterNot { purchase -> purchase.isElsewhere(key) }.sumOf { purchase -> purchase.recipes },
                elsewhereRecipes = kept.unverified.filter { purchase -> purchase.isElsewhere(key) }.sumOf { purchase -> purchase.recipes },
                paymentPending = kept.paymentPending,
                allergenConsent = kept.allergenConsent,
                menuSets = kept.serverTakesMenuDays,
                takesTaste = kept.serverTakesTaste,
                tasteQuizVersion = kept.tasteQuizVersion,
                serverTakesOptional = kept.serverTakesOptional,
                takesRecipeImage = kept.serverTakesRecipeImage,
                takesReports = kept.serverTakesReports,
                takesWish = kept.serverTakesWish,
                takesWishWithoutItems = kept.serverTakesWishWithoutItems,
                grocery = com.foodtracker.grocery.GroceryAccess(
                    catalog = kept.groceryCatalog && account.state.value.kind != AccountKind.NONE,
                    chains = kept.groceryChains
                ),
                importTerms = importTermsOf(kept.serverTakesImport, kept.maxImportImages, kept.costs?.recipeImport)
                    ?: if (kept.balance == null) kept.importOffer?.terms(nowMillis()) else null
            )
        }
        if (termsArrived) {
            termsArrived = false
            onTermsReply()
        }
    }

    /** Refused as another account's, and that account (or none) is still the one here. */
    private fun UnverifiedPurchase.isElsewhere(key: String?): Boolean = refusedFor != null && (key == null || refusedFor == key)

    /** What a reply that carries a balance says besides it: the costs, the block, which is
     *  `true` or absent (never `false`), so absent lifts it, and whether the server reads optional
     *  items and the multi-choice config, likewise. */
    private fun RecipePaidSnapshot.withTerms(
        costs: JsonElement?,
        blocked: JsonElement?,
        optional: JsonElement?,
        multiChoice: JsonElement?,
        danish: JsonElement?,
        menuDays: JsonElement?,
        taste: JsonElement?,
        tasteVersion: JsonElement?,
        welcomeAccepted: JsonElement?,
        welcomeRecipes: JsonElement?,
        staples: JsonElement?,
        recipeImage: JsonElement?,
        reports: JsonElement?,
        wish: JsonElement? = null,
        recipeImport: JsonElement? = null,
        maxImport: JsonElement? = null,
        wishWithoutItems: JsonElement? = null
    ): RecipePaidSnapshot =
        also { termsArrived = true }.copy(
            costs = recipeCostsOf(costs) ?: this.costs,
            purchasesBlocked = purchasesBlockedOf(blocked),
            serverTakesOptional = acceptsOptionalIngredientsOf(optional),
            serverTakesMultiChoice = acceptsMultiChoiceConfigOf(multiChoice),
            serverTakesDanish = acceptsDanishOf(danish),
            serverTakesMenuDays = acceptsMenuDaysOf(menuDays),
            serverTakesTaste = acceptsTasteOf(taste),
            serverTakesStaples = acceptsStaplesOf(staples),
            serverTakesRecipeImage = acceptsRecipeImageOf(recipeImage),
            serverTakesReports = acceptsReportsOf(reports),
            serverTakesWish = acceptsWishOf(wish),
            serverTakesWishWithoutItems = acceptsWishWithoutItemsOf(wishWithoutItems),
            serverTakesImport = acceptsRecipeImportOf(recipeImport),
            maxImportImages = maxImportImagesOf(maxImport),
            tasteQuizVersion = tasteQuizVersionOf(tasteVersion) ?: tasteQuizVersion,
            welcomeAccount = welcomeAccountAnswerOf(acceptsWelcomeOf(welcomeAccepted), welcomeRecipesFieldOf(welcomeRecipes), nowMillis())
        )

    /** Whether the route is on screen: only once the store has shown it sells this build a
     *  pack, unless something is held already (a count, a purchase, a payment, a generation),
     *  which always shows, so an unreachable store never hides what was paid for. */
    private fun shown(packsOffered: Boolean?): Boolean = available && (packsOffered == true || !holdsNothing())

    fun start() {
        updatePaid { it.copy(available = shown(it.packsOffered)) }
        // Not even the account is looked at on a build without the paid route.
        if (!available) return
        updatePaid { it.copy(account = account.state.value, providers = account.providers) }
        publish(snapshot)
        scope.launch {
            account.state.collect { current ->
                if (current.kind == AccountKind.NONE && (snapshot.balance != null || snapshot.groceryCatalog)) {
                    persist { it.copy(balance = null, groceryCatalog = false, groceryChains = emptyList()) }
                }
                updatePaid { it.copy(account = current) }
                publish(snapshot)
                // Another account is here now: a purchase refused as someone else's may be its.
                if (current.purchaseKey != null && snapshot.unverified.any { it.refusedFor != null && it.refusedFor != current.purchaseKey }) {
                    scope.launch { resubmitPurchases() }
                }
            }
        }
        scope.launch { store.updates.collect { onStoreUpdate(it) } }
        // One writer, in order, always ending on the latest snapshot; it also corrects the UI
        // should two publishes have crossed.
        scope.launch {
            snapshots.drop(1).collect { kept ->
                repository.save(kept)
                publish(kept)
            }
        }
    }

    private fun markUnavailable() {
        if (demo) return
        hiddenForRun = true
        hideRoute()
    }

    private fun hideRoute() {
        // The menu has no free route, so the tab goes back to a single recipe.
        state.update { it.copy(mode = RecipeMode.RECIPE, paid = it.paid.copy(available = false, sheet = null, writing = null)) }
    }

    /** What a call found about App Check: the [ATTESTATION_REFUSALS_TO_HIDE]th refusal in a row
     *  hides the route, and a reply past App Check while hidden brings it back. */
    private fun noteAttestation(signal: AttestationSignal) {
        if (demo) return
        val now = nowMillis()
        when (signal) {
            AttestationSignal.NONE -> Unit
            AttestationSignal.REFUSED -> {
                val before = gate.getAndUpdate { it.refused(now) }
                if (!before.hidden && before.refused(now).hidden) hideRoute()
            }
            AttestationSignal.ACCEPTED -> {
                val before = gate.getAndUpdate { it.accepted() }
                if (before.hidden) {
                    updatePaid { it.copy(available = shown(it.packsOffered)) }
                    publish(snapshot)
                }
            }
        }
    }

    /**
     * While App Check has the route hidden: one quiet call that needs App Check and takes nothing,
     * at most every [ATTESTATION_RECHECK_MILLIS]. `getBalance` for an account; without one,
     * `getWelcomeOffer`, and only when the Recipe tab is shown ([fromTab]), the one moment that
     * call is made; never an account created for it.
     */
    private fun recheckAttestation(fromTab: Boolean) {
        if (demo || !backend.isAvailable || !store.isSupported || hiddenForRun) return
        val hasAccount = account.state.value.kind != AccountKind.NONE
        if (!hasAccount && !fromTab) return
        val now = nowMillis()
        var due = false
        gate.update { current ->
            due = current.recheckDue(now)
            if (due) current.rechecking(now) else current
        }
        if (!due) return
        scope.launch {
            if (hasAccount) {
                refreshBalance()
            } else {
                try {
                    backend.getWelcomeTerms()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Unit
                }
            }
        }
    }

    // --- Resume ------------------------------------------------------------------------------

    fun resume() {
        recheckAttestation(fromTab = false)
        if (!available || demo) return
        pausedAt?.let { at ->
            if (nowMillis() - at >= PAUSE_RECHECK_MILLIS) {
                pausedAt = null
                updatePaid { if (it.issue == ServerIssue.PAUSED) it.copy(issue = null) else it }
            }
        }
        // The app's resume and the tab's own both land here; once is enough.
        val last = resumedAt
        if (last == null || nowMillis() - last >= RESUME_DEDUPE_MILLIS) {
            resumedAt = nowMillis()
            if (state.value.paid.packsOffered == null) scope.launch { probePacks() }
            if (waitedEnough(verifyFailedAt)) scope.launch { resubmitPurchases() }
            if (held() != null && state.value.paid.writing == null && waitedEnough(recoveryFailedAt)) {
                scope.launch { recoverGeneration() }
            }
            if (heldImport() != null && state.value.paid.importing == null && waitedEnough(recoveryFailedAt)) {
                scope.launch { recoverImport() }
            }
        }
        val asked = balanceAskedAt
        if (account.state.value.kind != AccountKind.NONE && (asked == null || nowMillis() - asked >= BALANCE_REFRESH_MILLIS)) {
            scope.launch { refreshBalance() }
        }
    }

    private fun waitedEnough(failedAt: Long?): Boolean = failedAt == null || nowMillis() - failedAt >= AUTO_RETRY_MILLIS

    private suspend fun refreshBalance(): Boolean {
        if (account.state.value.kind == AccountKind.NONE) return false
        balanceAskedAt = nowMillis()
        return when (val result = backend.getBalance()) {
            is ServerResult.Ok -> {
                persist { it.copy(balance = result.value.balance, costs = result.value.costs ?: it.costs, purchasesBlocked = result.value.purchasesBlocked, serverTakesOptional = result.value.acceptsOptional, serverTakesMultiChoice = result.value.acceptsMultiChoice, serverTakesDanish = result.value.acceptsDanish, serverTakesMenuDays = result.value.acceptsMenuDays, serverTakesTaste = result.value.acceptsTaste, serverTakesStaples = result.value.acceptsStaples, serverTakesRecipeImage = result.value.acceptsRecipeImage, serverTakesReports = result.value.acceptsReports, serverTakesWish = result.value.acceptsWish, serverTakesWishWithoutItems = result.value.acceptsWishWithoutItems, serverTakesImport = result.value.acceptsRecipeImport, maxImportImages = result.value.maxImportImages, tasteQuizVersion = result.value.tasteQuizVersion ?: it.tasteQuizVersion).withBalanceWelcome(result.value).withGrocery(result.value).also { termsArrived = true } }
                updatePaid { if (it.issue == ServerIssue.BUSY && held() == null) it.copy(issue = null) else it }
                updatePaid { if (it.issue == ServerIssue.OFFLINE) it.copy(issue = null) else it }
                true
            }
            is ServerResult.Err -> {
                handleCommonError(result.error)
                false
            }
        }
    }

    /** What every call does with these errors, whatever it was doing. */
    private suspend fun handleCommonError(error: ServerError) {
        when (error) {
            ServerError.OFFLINE -> updatePaid { if (it.issue == null) it.copy(issue = ServerIssue.OFFLINE) else it }
            ServerError.ACCOUNT_CLOSED -> {
                // Deleted or merged away elsewhere: start over as someone without an account.
                runCatching { account.signOut() }
                persist { it.copy(balance = null, pendingGeneration = null, pendingImport = null, groceryCatalog = false, groceryChains = emptyList()) }
            }
            // Counted by the App Check gate as the reply came back (noteAttestation).
            else -> Unit
        }
    }

    // --- Purchases ---------------------------------------------------------------------------

    /** Asks the store whether it sells this build any pack, so Buy is shown only when it does.
     *  An unreachable store is asked again on a later resume. */
    private suspend fun probePacks() {
        if (probingPacks) return
        probingPacks = true
        try {
            val packs = runCatching { store.packs() }.getOrNull() ?: return
            noteLowestPrice(packs)
            noteOffered(packs.any { it.productId in RECIPE_PACKS })
        } finally {
            probingPacks = false
        }
    }

    /** The cheapest pack's price as the store formats it, for the Recipe introduction. */
    private fun noteLowestPrice(packs: List<StorePack>) {
        val lowest = packs.filter { it.productId in RECIPE_PACKS }.minByOrNull { it.priceMicros }?.price
        if (lowest != null) updatePaid { it.copy(lowestPrice = lowest) }
    }

    /** No packs for this build (a debug or sideloaded build Play has no products for): with
     *  nothing bought, the whole route hides; with recipes held, they stay usable, without Buy. */
    private fun noteOffered(offered: Boolean) {
        updatePaid { it.copy(packsOffered = offered, available = shown(offered)) }
        if (!offered && holdsNothing()) markUnavailable()
        // The tab asked for the offer before the store had said whether it sells packs here.
        if (offered && welcomeWanted) scope.launch { askWelcome(force = false) }
    }

    private fun holdsNothing(): Boolean =
        (snapshot.balance ?: 0) <= 0 && snapshot.unverified.isEmpty() && !snapshot.paymentPending && snapshot.pendingGeneration == null

    fun openPacks() {
        val paid = state.value.paid
        if (!paid.canBuy) return
        updatePaid { it.copy(sheet = BuySheet.Loading) }
        // The sheet shows what a menu takes: with no costs from the server yet, ask for them.
        if (snapshot.costs == null && account.state.value.kind != AccountKind.NONE) scope.launch { refreshBalance() }
        scope.launch {
            val packs = runCatching { store.packs() }.getOrNull()
                ?.filter { it.productId in RECIPE_PACKS }
                ?.sortedBy { it.recipes }
            packs?.let(::noteLowestPrice)
            if (packs != null && packs.isEmpty()) {
                // The store answered and sells this build nothing: Buy goes, rather than a sheet
                // whose Try again could never work.
                noteOffered(false)
                updatePaid { it.copy(sheet = null) }
                return@launch
            }
            updatePaid { current ->
                // Closed while the store answered.
                if (current.sheet != BuySheet.Loading) return@updatePaid current
                if (packs.isNullOrEmpty()) {
                    current.copy(sheet = BuySheet.StoreUnavailable)
                } else {
                    val selected = packs.firstOrNull { it.productId == DEFAULT_PACK }?.productId ?: packs.first().productId
                    current.copy(sheet = BuySheet.Packs(packs, selected))
                }
            }
        }
    }

    fun selectPack(productId: String) {
        updatePaid { current ->
            when (val sheet = current.sheet) {
                is BuySheet.Packs -> if (sheet.purchasing) current else current.copy(sheet = sheet.copy(selected = productId))
                else -> current
            }
        }
    }

    fun continuePurchase() {
        val sheet = state.value.paid.sheet as? BuySheet.Packs ?: return
        if (sheet.purchasing) return
        val checking = sheet.copy(purchasing = true)
        updatePaid { it.copy(sheet = checking) }
        scope.launch {
            // Before any account or payment: a build App Check refuses could take the money and
            // then never be let in to add the recipes.
            if (backend.attest() == Attestation.FAILED) {
                // Said as it is, not as a store or connection problem: nothing was charged, and
                // the free routes still work. One App Check refusal like any other: the third in
                // a row hides the route for a while.
                val stillOpen = state.value.paid.sheet == checking
                noteAttestation(AttestationSignal.REFUSED)
                if (stillOpen) updatePaid { it.copy(sheet = BuySheet.NotAvailableHere) }
                return@launch
            }
            // Closed while that was asked.
            if (state.value.paid.sheet != checking) return@launch
            if (account.state.value.kind == AccountKind.NONE) {
                updatePaid { it.copy(sheet = BuySheet.Choice(sheet.packs, sheet.selected)) }
            } else {
                launchStore(sheet.packs, sheet.selected)
            }
        }
    }

    fun backToPacks() {
        updatePaid { current ->
            when (val sheet = current.sheet) {
                is BuySheet.Choice -> if (sheet.signingIn != null) current else current.copy(sheet = BuySheet.Packs(sheet.packs, sheet.selected))
                else -> current
            }
        }
    }

    fun buyWithoutAccount() {
        val sheet = state.value.paid.sheet as? BuySheet.Choice ?: return
        if (sheet.signingIn != null) return
        updatePaid { it.copy(sheet = BuySheet.Packs(sheet.packs, sheet.selected, purchasing = true)) }
        scope.launch {
            if (account.ensureUser()) {
                persist { it.copy(balance = it.balance ?: 0) }
                launchStore(sheet.packs, sheet.selected)
            } else {
                updatePaid { it.copy(sheet = BuySheet.StoreUnavailable) }
            }
        }
    }

    fun buyWithAccount(provider: SignInProvider) {
        val sheet = state.value.paid.sheet as? BuySheet.Choice ?: return
        if (sheet.signingIn != null) return
        // A sign-in made here while the offer shows claims it too; quietly, since the person is
        // buying: only a grant is said.
        val claims = state.value.paid.welcome?.kind == WelcomeKind.SIGN_IN
        updatePaid { it.copy(sheet = sheet.copy(signingIn = provider)) }
        scope.launch {
            when (val result = account.signIn(provider)) {
                SignInResult.SignedIn -> {
                    if (claims) {
                        scope.launch {
                            val outcome = claim(signedInNow = true)
                            if (outcome is WelcomeOutcome.Granted) updatePaid { it.copy(event = PaidEvent.Welcome(outcome)) }
                        }
                    } else {
                        refreshBalance()
                    }
                    launchStore(sheet.packs, sheet.selected)
                }
                is SignInResult.NeedsMerge -> {
                    // Only possible with an anonymous user, which the choice is never shown for;
                    // handled the same way as from Recipe settings all the same.
                    updatePaid { it.copy(sheet = null) }
                    offerMerge(result.merge)
                }
                SignInResult.Cancelled -> updatePaid { it.copy(sheet = sheet.copy(signingIn = null)) }
                SignInResult.InUse, SignInResult.Failed ->
                    updatePaid { it.copy(sheet = sheet.copy(signingIn = null), event = PaidEvent.SignInFailed) }
            }
        }
    }

    private fun launchStore(packs: List<StorePack>, selected: String) {
        updatePaid { it.copy(sheet = BuySheet.Packs(packs, selected, purchasing = true)) }
        scope.launch {
            val opened = runCatching { store.buy(selected) }.getOrDefault(false)
            if (!opened) updatePaid { it.copy(sheet = BuySheet.StoreUnavailable) }
        }
    }

    fun dismissPacks() {
        // A purchase under way carries on: its outcome shows on the tab.
        updatePaid { it.copy(sheet = null) }
    }

    fun dismissRejected() {
        updatePaid { it.copy(rejection = null) }
    }

    fun retryPurchases() {
        scope.launch { resubmitPurchases() }
    }

    private suspend fun onStoreUpdate(update: StoreUpdate) {
        when (update) {
            is StoreUpdate.Purchases -> purchaseLock.withLock {
                val completed = update.purchases.filterNot { it.pending }
                val pending = update.purchases.any { it.pending }
                persist { current ->
                    current.copy(
                        unverified = current.unverified + completed.toUnverified(current.unverified),
                        // A completed one is usually the pending one clearing.
                        paymentPending = pending || (current.paymentPending && completed.isEmpty())
                    )
                }
                if (pending && completed.isEmpty()) updatePaid { it.copy(sheet = null) }
                verifyAll()
            }
            StoreUpdate.Cancelled -> updatePaid { current ->
                val sheet = current.sheet as? BuySheet.Packs
                if (sheet != null) current.copy(sheet = sheet.copy(purchasing = false)) else current
            }
            StoreUpdate.AlreadyOwned -> {
                // A purchase of this pack is still in the store, unconsumed: send it.
                updatePaid { it.copy(sheet = null) }
                resubmitPurchases()
            }
            StoreUpdate.Unavailable -> updatePaid { it.copy(sheet = BuySheet.StoreUnavailable) }
        }
    }

    private fun List<StorePurchase>.toUnverified(known: List<UnverifiedPurchase>): List<UnverifiedPurchase> =
        filter { purchase -> purchase.token !in wrongStoreTokens && known.none { it.token == purchase.token } }
            .distinctBy { it.token }
            .map { UnverifiedPurchase(it.token, it.recipes) }

    /** Asks the store what it still holds and sends every purchase the server hasn't confirmed. */
    private suspend fun resubmitPurchases() = purchaseLock.withLock {
        if (!available) return@withLock
        val held = runCatching { store.purchases() }.getOrNull()
        if (held != null) {
            persist { current ->
                current.copy(
                    unverified = current.unverified + held.filterNot { it.pending }.toUnverified(current.unverified),
                    paymentPending = held.any { it.pending }
                )
            }
        }
        verifyAll()
    }

    /** Sends every unconfirmed purchase. Called with [purchaseLock] held. */
    private suspend fun verifyAll() {
        if (snapshot.unverified.none { it.refusedFor == null || it.refusedFor != account.state.value.purchaseKey }) {
            closePurchasingSheet()
            return
        }
        // A purchase made, then the app reinstalled or signed out: it still needs someone to
        // belong to.
        if (account.state.value.kind == AccountKind.NONE && !account.ensureUser()) {
            closePurchasingSheet()
            return
        }
        val key = account.state.value.purchaseKey
        updatePaid { it.copy(verifying = true) }
        var reachedServer = true
        purchases@ for (purchase in snapshot.unverified.filterNot { it.isElsewhere(key) }) {
            var attempt = 0
            while (true) {
                val result = try {
                    backend.verifyPurchase(purchase.token)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ServerResult.Err(ServerError.OFFLINE)
                }
                if (result is ServerResult.Err && result.error == ServerError.OVERLOADED && attempt < VERIFY_BUSY_RETRIES) {
                    // Every instance busy: nothing was recorded. The same purchase again, later.
                    pollDelay(backoffMillis(attempt++))
                    continue
                }
                when (result) {
                    is ServerResult.Ok -> {
                        val reply = result.value
                        purchasesApplied++
                        val settled = reply.status != VerifyStatus.RETRY
                        persist { current ->
                            current.copy(
                                unverified = if (settled) current.unverified.filterNot { it.token == purchase.token } else current.unverified,
                                balance = reply.balance ?: current.balance
                            ).withTerms(reply.costs, reply.purchasesBlocked, reply.acceptsOptionalIngredients, reply.acceptsMultiChoiceConfig, reply.acceptsDanish, reply.acceptsMenuDays, reply.acceptsTaste, reply.tasteQuizVersion, reply.acceptsWelcome, reply.welcomeRecipes, reply.acceptsStaples, reply.acceptsRecipeImage, reply.acceptsReports, reply.acceptsWish, reply.acceptsRecipeImport, reply.maxImportImages, reply.acceptsWishWithoutItems)
                        }
                        when (reply.status) {
                            VerifyStatus.GRANTED -> updatePaid { it.copy(event = PaidEvent.RecipesAdded(purchase.recipes)) }
                            VerifyStatus.REJECTED_PERMANENT -> updatePaid { it.copy(rejection = PurchaseRejection.REFUSED) }
                            VerifyStatus.ALREADY_GRANTED, VerifyStatus.RETRY -> Unit
                        }
                    }
                    is ServerResult.Err -> when (result.error) {
                        ServerError.STORE_MISMATCH -> {
                            // A build that may not redeem this store's purchases: none of them
                            // will go through, so buying stops here. Nothing was recorded and the
                            // app never consumes, so the store refunds it by itself.
                            wrongStoreTokens += purchase.token
                            persist { current -> current.copy(unverified = current.unverified.filterNot { it.token == purchase.token }) }
                            updatePaid { it.copy(storeRefused = true, sheet = null, rejection = PurchaseRejection.WRONG_BUILD) }
                        }
                        ServerError.PURCHASE_ACCOUNT_MISMATCH -> {
                            // Another account bought it: kept, unconsumed, for that account to
                            // add once it signs in here (it is sent again then).
                            persist { current ->
                                current.copy(unverified = current.unverified.map { if (it.token == purchase.token) it.copy(refusedFor = key.orEmpty()) else it })
                            }
                        }
                        // Nothing more will get through for now: the rest wait for later.
                        ServerError.OFFLINE, ServerError.RATE_LIMITED, ServerError.OVERLOADED -> {
                            reachedServer = false
                            break@purchases
                        }
                        else -> {
                            handleCommonError(result.error)
                            if (!available) break@purchases
                        }
                    }
                }
                break
            }
            if (state.value.paid.storeRefused) break
        }
        verifyFailedAt = if (reachedServer) null else nowMillis()
        updatePaid { it.copy(verifying = false) }
        closePurchasingSheet()
    }

    private fun closePurchasingSheet() {
        updatePaid { current ->
            val sheet = current.sheet
            if (sheet is BuySheet.Packs && sheet.purchasing) current.copy(sheet = null) else current
        }
    }

    // --- Account -----------------------------------------------------------------------------

    fun signIn(provider: SignInProvider) {
        if (state.value.paid.accountBusy) return
        // Any sign-in made while the offer shows claims it, with the same outcomes as its sheet.
        val claims = state.value.paid.welcome?.kind == WelcomeKind.SIGN_IN
        updatePaid { it.copy(accountBusy = true) }
        scope.launch {
            when (val result = account.signIn(provider)) {
                SignInResult.SignedIn -> {
                    updatePaid { it.copy(accountBusy = false) }
                    if (claims) claimAfterSigningIn() else refreshBalance()
                }
                is SignInResult.NeedsMerge -> {
                    claimAfterMerge = claims
                    offerMerge(result.merge)
                }
                SignInResult.InUse -> updatePaid { it.copy(accountBusy = false, event = PaidEvent.SignInInUse) }
                SignInResult.Cancelled -> updatePaid { it.copy(accountBusy = false) }
                SignInResult.Failed -> updatePaid { it.copy(accountBusy = false, event = PaidEvent.SignInFailed) }
            }
        }
    }

    private suspend fun offerMerge(merge: PendingMerge) {
        val phone = snapshot.balance ?: 0
        if (phone <= 0) {
            // Nothing on this phone to lose or to ask about. Joined all the same: below zero
            // (a store refund of recipes already used) the debt has to move with the person
            // (functions/CONTRACT.md, mergeBalance), and at zero it carries over the purchases
            // this install made, which the server ties to it.
            pendingMerge = merge
            finishMerge()
        } else {
            pendingMerge = merge
            updatePaid { it.copy(accountBusy = false, merge = MergePrompt(phone, merge.accountBalance)) }
        }
    }

    fun confirmMerge() {
        if (pendingMerge == null) return
        updatePaid { it.copy(merge = null, accountBusy = true) }
        scope.launch { finishMerge() }
    }

    private suspend fun finishMerge() {
        val merge = pendingMerge ?: return
        pendingMerge = null
        // Busy (every instance taken, or this install's own generation still being written):
        // nothing has moved, so it is asked again after a while.
        when (val result = whileBusy(setOf(ServerError.OVERLOADED, ServerError.BUSY)) { account.completeMerge(merge) }) {
            is ServerResult.Ok -> {
                val reply = result.value
                persist { it.copy(balance = reply.balance, costs = reply.costs ?: it.costs, purchasesBlocked = reply.purchasesBlocked, serverTakesOptional = reply.acceptsOptional, serverTakesMultiChoice = reply.acceptsMultiChoice, serverTakesDanish = reply.acceptsDanish, serverTakesMenuDays = reply.acceptsMenuDays, serverTakesTaste = reply.acceptsTaste, serverTakesStaples = reply.acceptsStaples, serverTakesRecipeImage = reply.acceptsRecipeImage, serverTakesReports = reply.acceptsReports, serverTakesWish = reply.acceptsWish, serverTakesWishWithoutItems = reply.acceptsWishWithoutItems, serverTakesImport = reply.acceptsRecipeImport, maxImportImages = reply.maxImportImages, tasteQuizVersion = reply.tasteQuizVersion ?: it.tasteQuizVersion, welcomeAccount = welcomeAccountAnswerOf(reply.acceptsWelcome, reply.welcomeRecipes, nowMillis())).also { termsArrived = true } }
                val event = if (reply.moved != 0) PaidEvent.Merged(reply.moved) else null
                updatePaid { it.copy(accountBusy = false, merge = null, event = event ?: it.event) }
                if (claimAfterMerge) {
                    claimAfterMerge = false
                    claimAfterSigningIn()
                }
            }
            is ServerResult.Err -> {
                claimAfterMerge = false
                runCatching { account.cancelMerge(merge) }
                handleCommonError(result.error)
                updatePaid { it.copy(accountBusy = false, merge = null, event = PaidEvent.SignInFailed) }
            }
        }
    }

    /** [call], asked again with growing waits while it fails with one of [busy], for up to
     *  [ACCOUNT_BUSY_MILLIS]. */
    private suspend fun <T> whileBusy(busy: Set<ServerError>, call: suspend () -> ServerResult<T>): ServerResult<T> {
        val deadline = nowMillis() + ACCOUNT_BUSY_MILLIS
        var attempt = 0
        while (true) {
            val result = call()
            if (result !is ServerResult.Err || result.error !in busy || nowMillis() >= deadline) return result
            pollDelay(backoffMillis(attempt++))
        }
    }

    fun cancelMerge() {
        val merge = pendingMerge ?: return
        pendingMerge = null
        claimAfterMerge = false
        updatePaid { it.copy(merge = null, accountBusy = false) }
        scope.launch { account.cancelMerge(merge) }
    }

    fun signOut() {
        if (state.value.paid.accountBusy) return
        updatePaid { it.copy(accountBusy = true) }
        scope.launch {
            runCatching { account.signOut() }
            // A generation or an import sent for this account must not be sent again for the next one.
            persist { it.copy(balance = null, pendingGeneration = null, pendingImport = null, groceryCatalog = false, groceryChains = emptyList()) }
            updatePaid { it.copy(accountBusy = false, issue = null) }
        }
    }

    /** Deletes the account from our server: a signed-in one, or the anonymous one that keeps
     *  this device's recipes (no fresh sign-in needed). Only when there is one: someone who never
     *  started a purchase has nothing on the server, and no user is made to delete. */
    fun deleteAccount() {
        val kind = account.state.value.kind
        if (state.value.paid.accountBusy || kind == AccountKind.NONE) return
        updatePaid { it.copy(deletionTried = true) }
        // A purchase paid for but not added yet is tied to this account on the server
        // (PURCHASE_ACCOUNT_MISMATCH for anyone else): deleting now would strand it.
        if (state.value.paid.deletionWaitsForPurchase) {
            updatePaid { it.copy(event = PaidEvent.DeletionWaitsForPurchase) }
            return
        }
        updatePaid { it.copy(accountBusy = true) }
        scope.launch {
            val signedIn = kind == AccountKind.SIGNED_IN
            val deleted = if (signedIn) PaidEvent.AccountDeleted else PaidEvent.DeviceDataDeleted
            var reauthenticated = false
            if (signedIn && account.needsFreshSignIn()) {
                if (!account.reauthenticateForDeletion()) {
                    updatePaid { it.copy(accountBusy = false) }
                    return@launch
                }
                reauthenticated = true
            }
            // Every instance busy: asked again shortly; a generation still being written answers
            // BUSY, which the person is told to wait for.
            val delete = suspend { whileBusy(setOf(ServerError.OVERLOADED)) { backend.deleteAccount() } }
            var result = delete()
            if (result is ServerResult.Err && result.error == ServerError.RECENT_SIGN_IN_REQUIRED && signedIn && !reauthenticated) {
                if (!account.reauthenticateForDeletion()) {
                    updatePaid { it.copy(accountBusy = false) }
                    return@launch
                }
                result = delete()
            }
            when (result) {
                is ServerResult.Ok -> {
                    runCatching { account.signOut() }
                    persist { it.copy(balance = null, pendingGeneration = null, pendingImport = null, groceryCatalog = false, groceryChains = emptyList()) }
                    // Only when the server says Apple's link stayed is the person told how to
                    // remove it themselves.
                    val appleLeft = appleLinkLeftBehind(result.value)
                    updatePaid { it.copy(accountBusy = false, issue = null, event = deleted, appleLinkLeft = appleLeft) }
                }
                is ServerResult.Err -> {
                    if (result.error == ServerError.ACCOUNT_CLOSED) {
                        handleCommonError(result.error)
                        updatePaid { it.copy(accountBusy = false, event = deleted) }
                    } else {
                        if (result.error == ServerError.OFFLINE) handleCommonError(result.error)
                        val event = if (result.error == ServerError.BUSY) PaidEvent.AccountBusy else PaidEvent.AccountActionFailed
                        updatePaid { it.copy(accountBusy = false, event = event) }
                    }
                }
            }
        }
    }

    fun consumeEvent() {
        updatePaid { it.copy(event = null) }
    }

    fun dismissAppleLinkNotice() {
        updatePaid { it.copy(appleLinkLeft = false) }
    }

    // --- Free recipes for signing in (WelcomeRecipes.kt) --------------------------------------

    private var welcomeAsking = false

    /** The Recipe tab has been shown in this run (only then is the offer asked, never at launch):
     *  ask as soon as the store says it sells packs here. */
    private var welcomeWanted = false

    /** A sign-in made while the offer showed needed its account joined first: claim after. */
    private var claimAfterMerge = false
    private val claimLock = Mutex()

    /** Purchase checks whose balance was applied in this run: a claim answered after one of them
     *  doesn't apply its own, older balance. */
    @kotlin.concurrent.Volatile
    private var purchasesApplied = 0

    /**
     * The Recipe tab was shown: the cached answer is shown at once (as long as it is under a day
     * old), and asked again when the last ask is 15 minutes old ([shouldAskWelcomeOffer]). Only on
     * installs that can buy, and only while signed out ([welcomeOfferAskable]). Failures are silent.
     * Called only when the Recipe tab itself is shown ([RecipeStateHolder.onRecipeTabShown]): this
     * is the one call made before a sign-in or a purchase, and never at launch.
     */
    fun onTabShown() {
        recheckAttestation(fromTab = true)
        if (!available || demo) return
        welcomeWanted = true
        publish(snapshot)
        scope.launch { askWelcome(force = false) }
    }

    private suspend fun askWelcome(force: Boolean) {
        if (demo) return
        val now = nowMillis()
        if (!welcomeWanted && !force) return
        if (!shouldAskWelcomeOffer(welcomeOfferAskable(state.value.paid), snapshot.welcomeOffer, snapshot.welcomeAskedAtMillis, now, force)) return
        if (welcomeAsking && !force) return
        welcomeAsking = true
        // Kept with the snapshot, so a failing server isn't asked again on every cold start.
        persist { it.copy(welcomeAskedAtMillis = now) }
        try {
            val result = try {
                backend.getWelcomeTerms()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ServerResult.Err(ServerError.OFFLINE)
            }
            when {
                result is ServerResult.Ok -> persist {
                    val reply = result.value
                    it.copy(
                        welcomeOffer = WelcomeAnswer(reply.recipes.coerceIn(0, WELCOME_MAX_RECIPES), nowMillis()),
                        importOffer = ImportOfferAnswer(reply.acceptsRecipeImport, reply.maxImportImages, reply.recipeImportCost, nowMillis())
                    )
                }
                // An older server has no free recipes: an answer of 0.
                result is ServerResult.Err && result.error == ServerError.CALLABLE_MISSING -> persist { it.copy(welcomeOffer = WelcomeAnswer(0, nowMillis())) }
                // The last answer stands until it is a day old; nothing is said.
                else -> publish(snapshot)
            }
        } finally {
            welcomeAsking = false
        }
    }

    /**
     * The hint was tapped (form, How recipes work, Buy sheet, Recipe settings). Signed in, it claims
     * at once. Signed out, the offer is asked once more, so the sheet's number is current, and the
     * sign-in sheet opens (a plain one, no promise, if that answer was 0); an open pack sheet closes.
     */
    fun openWelcome() {
        val paid = state.value.paid
        val hint = paid.welcome ?: return
        if (hint.kind == WelcomeKind.CLAIM) {
            updatePaid { it.copy(sheet = null) }
            claimWelcome()
            return
        }
        if (paid.welcomeSheet != null || paid.accountBusy) return
        scope.launch {
            withTimeoutOrNull(WELCOME_SHEET_WAIT_MILLIS) { askWelcome(force = true) }
            updatePaid { it.copy(sheet = null, welcomeSheet = WelcomeSheet(it.welcomeOffer)) }
        }
    }

    /** The sign-in sheet's button: signs in, then claims once (only when the sheet named a number). */
    fun welcomeSignIn(provider: SignInProvider) {
        val sheet = state.value.paid.welcomeSheet ?: return
        if (sheet.signingIn || sheet.adding || state.value.paid.accountBusy) return
        updatePaid { it.copy(welcomeSheet = sheet.copy(signingIn = true, signInFailed = false)) }
        scope.launch {
            when (val result = account.signIn(provider)) {
                SignInResult.SignedIn -> {
                    if (sheet.recipes > 0) {
                        updatePaid { current -> current.copy(welcomeSheet = current.welcomeSheet?.copy(signingIn = false, adding = true)) }
                        claimAfterSigningIn()
                    } else {
                        updatePaid { it.copy(welcomeSheet = null) }
                        refreshBalance()
                    }
                }
                is SignInResult.NeedsMerge -> {
                    // This device's recipes and the account are joined first (asked when there are
                    // some), then the claim.
                    updatePaid { it.copy(welcomeSheet = null) }
                    claimAfterMerge = sheet.recipes > 0
                    offerMerge(result.merge)
                }
                // Nothing at all: the sheet stays as it was.
                SignInResult.Cancelled -> updatePaid { current -> current.copy(welcomeSheet = current.welcomeSheet?.copy(signingIn = false)) }
                SignInResult.InUse, SignInResult.Failed ->
                    updatePaid { current -> current.copy(welcomeSheet = current.welcomeSheet?.copy(signingIn = false, signInFailed = true), event = PaidEvent.SignInFailed) }
            }
        }
    }

    /** "Not now", or the sheet swiped away. A sign-in or claim under way carries on, and its
     *  outcome shows where the person is. */
    fun dismissWelcomeSheet() {
        updatePaid { it.copy(welcomeSheet = null) }
    }

    /** Signed in without having claimed: one tap claims, with no sheet. Also the Try again of a
     *  claim that didn't reach our server (safe: it answers ALREADY the second time). */
    fun claimWelcome() {
        val paid = state.value.paid
        if (paid.welcomeClaiming || paid.welcomeClaimed || account.state.value.kind != AccountKind.SIGNED_IN) return
        updatePaid { it.copy(welcomeClaiming = true) }
        scope.launch {
            val outcome = claim(signedInNow = false)
            updatePaid { it.copy(welcomeClaiming = false) }
            outcome?.let(::report)
        }
    }

    fun dismissWelcomeAlready() {
        updatePaid { it.copy(welcomeAlready = false) }
    }

    /** Claims for the account just signed in to and says how it went; the sheet closes after. */
    private suspend fun claimAfterSigningIn() {
        updatePaid { it.copy(welcomeClaiming = true) }
        val outcome = claim(signedInNow = true)
        updatePaid { it.copy(welcomeClaiming = false, welcomeSheet = null) }
        if (outcome == null || outcome == WelcomeOutcome.NotReached) refreshBalance()
        outcome?.let(::report)
    }

    private fun report(outcome: WelcomeOutcome) {
        updatePaid { if (outcome == WelcomeOutcome.Already) it.copy(welcomeAlready = true) else it.copy(event = PaidEvent.Welcome(outcome)) }
    }

    /**
     * `claimWelcome` once for the signed-in account, unless it settled on this device already. The
     * reply's balance and terms are kept as from any reply that carries a balance; GRANTED and
     * ALREADY mark this account as claimed here. Null when there was nothing to claim.
     */
    private suspend fun claim(signedInNow: Boolean): WelcomeOutcome? = claimLock.withLock {
        val current = account.state.value
        val key = current.purchaseKey
        if (current.kind != AccountKind.SIGNED_IN) return@withLock null
        // Settled for this account on this device already (signed out and in again, say): no call,
        // but the person, promised free recipes, is told plainly that it has had them.
        if (key != null && key in snapshot.welcomeClaimed) return@withLock WelcomeOutcome.Already
        val purchasesBefore = purchasesApplied
        val result = try {
            whileBusy(setOf(ServerError.OVERLOADED)) { backend.claimWelcome() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ServerResult.Err(ServerError.OFFLINE)
        }
        val outcome = welcomeOutcomeOf(result, signedInNow)
        when (result) {
            is ServerResult.Ok -> {
                val reply = result.value.balance
                // A purchase confirmed while the claim was out (the first purchase's account choice
                // claims alongside it) carries the later, larger balance: the claim's, worked out
                // before it, must not overwrite it. The count is asked for again instead.
                val purchaseMeanwhile = purchasesApplied != purchasesBefore
                persist {
                    it.copy(
                        balance = if (purchaseMeanwhile) it.balance else reply.balance,
                        costs = reply.costs ?: it.costs,
                        purchasesBlocked = reply.purchasesBlocked,
                        serverTakesOptional = reply.acceptsOptional,
                        serverTakesMultiChoice = reply.acceptsMultiChoice,
                        serverTakesDanish = reply.acceptsDanish,
                        serverTakesMenuDays = reply.acceptsMenuDays,
                        serverTakesTaste = reply.acceptsTaste,
                        serverTakesStaples = reply.acceptsStaples, serverTakesRecipeImage = reply.acceptsRecipeImage, serverTakesReports = reply.acceptsReports, serverTakesWish = reply.acceptsWish, serverTakesWishWithoutItems = reply.acceptsWishWithoutItems, serverTakesImport = reply.acceptsRecipeImport, maxImportImages = reply.maxImportImages,
                        tasteQuizVersion = reply.tasteQuizVersion ?: it.tasteQuizVersion
                    ).withBalanceWelcome(reply).also { termsArrived = true }
                }
                balanceAskedAt = nowMillis()
                if (purchaseMeanwhile) refreshBalance()
            }
            is ServerResult.Err -> when (result.error) {
                ServerError.CALLABLE_MISSING -> persist { it.copy(welcomeAccount = WelcomeAnswer(0, nowMillis())) }
                ServerError.ACCOUNT_CLOSED -> handleCommonError(result.error)
                else -> Unit
            }
        }
        if (welcomeClaimSettled(outcome) && key != null) persist { it.copy(welcomeClaimed = (it.welcomeClaimed + key).distinct()) }
        outcome
    }

    /** `getBalance`'s grocery terms (functions/CONTRACT.md "Capability `acceptsGroceryCatalog`"):
     *  only that reply carries them, so only it sets or withdraws them. */
    private fun RecipePaidSnapshot.withGrocery(reply: BalanceReply): RecipePaidSnapshot = copy(
        groceryCatalog = reply.acceptsGroceryCatalog,
        groceryChains = if (reply.acceptsGroceryCatalog) reply.groceryChains ?: groceryChains else emptyList()
    )

    private fun RecipePaidSnapshot.withBalanceWelcome(reply: BalanceReply): RecipePaidSnapshot =
        copy(welcomeAccount = welcomeAccountAnswerOf(reply.acceptsWelcome, reply.welcomeRecipes, nowMillis()))

    // --- Allergen consent (AllergenConsent.kt) -----------------------------------------------

    /** The allergen list in Settings changed: a refusal is forgotten once it is empty. */
    fun onAllergensChanged(hasAllergens: Boolean) {
        val current = snapshot.allergenConsent
        val next = allergenConsentAfterListChange(current, hasAllergens)
        if (next != current) persist { it.copy(allergenConsent = next) }
    }

    /** "Agree and continue": recorded with the time and the wording's version; from the Recipe
     *  tab the request then goes ahead. */
    fun agreeToAllergenConsent() {
        val prompt = state.value.paid.consentPrompt ?: return
        persist { it.copy(allergenConsent = AllergenConsentRecord(agreed = true, atMillis = nowMillis(), version = ALLERGEN_CONSENT_VERSION)) }
        updatePaid { it.copy(consentPrompt = null) }
        if (prompt == ConsentPrompt.BEFORE_WRITING) {
            val wish = consentWish
            val wishSelection = consentWishSelection
            consentWish = null
            consentWishSelection = emptySet()
            generate(wish, wishSelection)
        }
    }

    /** "Cancel": recorded as a refusal, so the step isn't shown on every tap; the server route
     *  stays blocked while allergens are set, and the free routes are there. */
    fun declineAllergenConsent() {
        if (state.value.paid.consentPrompt == null) return
        persist { it.copy(allergenConsent = AllergenConsentRecord(agreed = false, atMillis = nowMillis(), version = ALLERGEN_CONSENT_VERSION)) }
        updatePaid { it.copy(consentPrompt = null) }
    }

    /** Recipe settings' switch: off withdraws at once; on shows the consent step first. */
    fun setAllergenConsent(on: Boolean) {
        if (on) {
            if (!allergenConsentGiven(snapshot.allergenConsent)) updatePaid { it.copy(consentPrompt = ConsentPrompt.FROM_SETTINGS) }
        } else {
            persist { it.copy(allergenConsent = AllergenConsentRecord(agreed = false, atMillis = nowMillis(), version = ALLERGEN_CONSENT_VERSION)) }
        }
    }

    // --- Report this recipe (RecipePictures.kt) ----------------------------------------------

    /**
     * Opens the report sheet for saved result [savedId], only where its foot offers it
     * ([RecipeUiState.reportFoot]): nothing is made for it, no account and no call. [asDish]: a dish
     * of a menu, which reports that menu's generation in the recipe's own words.
     */
    fun openReport(savedId: String, asDish: Boolean = false) {
        val current = state.value
        val saved = current.saved.firstOrNull { it.id == savedId } ?: return
        val requestId = saved.requestId ?: return
        if (current.reportFoot(saved) != ReportFoot.AVAILABLE || current.report != null) return
        state.update {
            it.copy(
                report = ReportSheet(
                    savedId = savedId,
                    requestId = requestId,
                    menu = saved.kind == SavedRecipeKind.MENU && !asDish,
                    hasPictures = saved.recipe?.hasPictures == true,
                    reportId = newRequestId()
                )
            )
        }
    }

    fun chooseReportReason(reason: ReportReason) {
        state.update { current ->
            val sheet = current.report ?: return@update current
            if (sheet.status == ReportStatus.SENDING || reason !in sheet.reasons) current
            else current.copy(report = sheet.copy(reason = reason, reasonMissing = false))
        }
    }

    fun setReportNote(note: String) {
        state.update { current ->
            val sheet = current.report ?: return@update current
            if (sheet.status == ReportStatus.SENDING) current else current.copy(report = sheet.copy(note = cutReportNote(note)))
        }
    }

    /** Cancel, or the sheet swiped away. A report already on its way still lands. */
    fun dismissReport() {
        state.update { it.copy(report = null) }
    }

    /**
     * Send report, and its Try again: the same report id every time, so the server stores it once.
     * Without a reason, "Choose a reason." and nothing is sent. Received: remembered here, the sheet
     * closes and [RecipeUiState.reportSent] is raised for the snackbar.
     */
    fun sendReport() {
        val sheet = state.value.report ?: return
        if (sheet.status == ReportStatus.SENDING || sheet.status == ReportStatus.LIMIT || sheet.status == ReportStatus.UNKNOWN) return
        val reason = sheet.reason
        if (reason == null) {
            state.update { it.copy(report = it.report?.copy(reasonMissing = true)) }
            return
        }
        // A demo shows the states; nothing is ever sent from one.
        if (demo) return
        state.update { it.copy(report = it.report?.copy(status = ReportStatus.SENDING)) }
        scope.launch {
            val report = RecipeReport(sheet.reportId, sheet.requestId, reason, reportNoteToSend(sheet.note), appLanguage())
            val result = try {
                whileBusy(setOf(ServerError.OVERLOADED)) { backend.reportRecipe(report) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ServerResult.Err(ServerError.OFFLINE)
            }
            fun ifStillOpen(transform: (ReportSheet) -> ReportSheet) =
                state.update { current -> current.report?.takeIf { it.reportId == sheet.reportId }?.let { current.copy(report = transform(it)) } ?: current }
            when (result) {
                is ServerResult.Ok -> {
                    onReported(sheet.requestId)
                    state.update { current ->
                        current.copy(report = current.report?.takeUnless { it.reportId == sheet.reportId }, reportSent = true)
                    }
                }
                is ServerResult.Err -> {
                    if (result.error == ServerError.ACCOUNT_CLOSED) handleCommonError(result.error)
                    ifStillOpen {
                        when (result.error) {
                            ServerError.REPORT_LIMIT -> it.copy(status = ReportStatus.LIMIT)
                            ServerError.UNKNOWN_REQUEST -> it.copy(status = ReportStatus.UNKNOWN)
                            // The id was taken for another result (functions/CONTRACT.md
                            // reportRecipe): Try again goes as a new report.
                            ServerError.INVALID_REQUEST -> it.copy(status = ReportStatus.FAILED, reportId = newRequestId())
                            else -> it.copy(status = ReportStatus.FAILED)
                        }
                    }
                }
            }
        }
    }

    // --- Generation --------------------------------------------------------------------------

    /** A request ready to send, with the items left out of it because the server refused their
     *  names earlier in this run; or why none can be sent. */
    private sealed interface Built {
        data class Ready(val request: GenerateRequest, val leftOut: List<String>) : Built
        data class Blocked(val event: RecipeEvent) : Built
    }

    /**
     * Names the server refused in this run (lower case, as sent). Left out of later requests
     * without asking: sending one again would be refused again, and repeated refusals of the
     * suspicious kind lock the account for the day (USER_DAILY_LIMIT).
     */
    private val refusedIngredients = mutableSetOf<String>()
    private val refusedAllergens = mutableSetOf<String>()

    private fun buildRequest(current: RecipeUiState, wish: String? = null): Built {
        val leftOut = mutableListOf<String>()
        val ingredients = current.selectedRows
            .mapNotNull { row ->
                // The amount goes after the name ("Milk 400 ml") when it has one: wireItemName.
                wireItemName(row.item)?.let { name ->
                    if (name.lowercase() in refusedIngredients) {
                        leftOut += name
                        null
                    } else {
                        WireIngredient(name, row.item.expiryDate.toString(), row.item.quantity.coerceIn(0, 9999))
                    }
                }
            }
            .take(MAX_REQUEST_INGREDIENTS)
        // A wish with nothing ticked goes with `ingredients: []` (generate only asks for it from a
        // server that says acceptsWishWithoutItems); ticked items whose every name failed stay blocked.
        val wishWithoutItems = wish != null && current.mode != RecipeMode.MENU && current.selectedRows.isEmpty()
        if (ingredients.isEmpty() && !wishWithoutItems) {
            return Built.Blocked(leftOut.firstOrNull()?.let { RecipeEvent.IngredientNotSent(it) } ?: RecipeEvent.ServerFailed)
        }
        // Never sent without an allergen the person set, or with part of one cut away: a recipe
        // written without it could be unsafe. More than the server takes stops the request too,
        // rather than leaving some out.
        val allergens = current.allergens.filter { it.isNotBlank() }.map { raw ->
            cleanAllergenName(raw) ?: return Built.Blocked(RecipeEvent.AllergenNotSent(raw.trim()))
        }.distinctBy { it.lowercase() }
        if (allergens.size > MAX_REQUEST_ALLERGENS) {
            return Built.Blocked(RecipeEvent.TooManyAllergens(allergens.size, MAX_REQUEST_ALLERGENS))
        }
        allergens.firstOrNull { it.lowercase() in refusedAllergens }?.let { return Built.Blocked(RecipeEvent.AllergenNotSent(it)) }
        // "Send all products": the rest of the pantry as items the recipe may use, soonest first,
        // capped as the server caps them; only to a server that reads them. A name the server
        // would refuse is simply left out there, so it never stops the request.
        val optional = if (current.options.sendAllItems && snapshot.serverTakesOptional) {
            optionalWireIngredients(
                ingredients,
                current.otherRows.mapNotNull { row ->
                    wireItemName(row.item)
                        ?.takeUnless { it.lowercase() in refusedIngredients }
                        ?.let { WireIngredient(it, row.item.expiryDate.toString(), row.item.quantity.coerceIn(0, 9999)) }
                }
            )
        } else {
            emptyList()
        }
        // Every selected diet, or no request: a legacy server can't take some combinations, and a
        // recipe that ignores one could contain something the person excluded.
        val config = wireConfigFor(current.config, current.language, snapshot.serverTakesMultiChoice)
            ?: return Built.Blocked(RecipeEvent.DietsNeedServerUpdate)
        // Danish only to a server that writes it; never another language in its place.
        if (config.language == DANISH && !snapshot.serverTakesDanish) return Built.Blocked(RecipeEvent.LanguageNeedsServerUpdate)
        val menu = current.mode == RecipeMode.MENU
        val request = GenerateRequest(
            requestId = newRequestId(),
            kind = if (menu) WireKind.MENU else WireKind.RECIPE,
            courses = if (menu) current.menuCourses else null,
            // The legacy shape whenever it says the same: no `days` for 3, and none at all before
            // the server said it reads it (menuDays is then 3 anyway).
            days = if (menu && snapshot.serverTakesMenuDays) current.menuDays.takeIf { it != DEFAULT_MENU_DAYS } else null,
            config = config,
            ingredients = ingredients,
            optionalIngredients = optional.ifEmpty { null },
            allergens = allergens,
            today = today().toString(),
            // Built only past the consent step (generate), so allergens here were agreed to.
            allergenConsent = allergenConsentFlag(allergens),
            // Only to a server that reads it, and never anything for an empty profile.
            taste = wireTasteFor(current.taste, current.tasteDefinition, snapshot.serverTakesTaste),
            // Names only, and only to a server that reads them; never one already in the request.
            staples = if (snapshot.serverTakesStaples) stapleWireNames(current.stapleNames, ingredients, optional, refusedIngredients).ifEmpty { null } else null,
            // Pictures: a single recipe only, the level the pack covers ([pictureChoice]), and only
            // to a server that reads `image` and prices that level.
            image = if (menu || !snapshot.serverTakesRecipeImage) null else current.pictures.sent.takeIf { it != PictureLevel.NONE },
            // "Describe what you want": a single recipe only, and only ever asked for (generate)
            // when the server reads it; never left out instead.
            wish = if (menu) null else wish
        )
        return Built.Ready(request, leftOut)
    }

    /** The wish of the request waiting behind the allergen consent step, so "Agree and continue"
     *  sends what was asked, with the wish's ticks ([consentWishSelection]). */
    private var consentWish: String? = null
    private var consentWishSelection: Set<String> = emptySet()

    /** The wish of the last server ask (null: the form's), from [generate], or from the held
     *  request [retry] or a recovery sends: a "Try again" after a failure that settled it builds
     *  anew with this ([RecipeStateHolder.generateAgainOnServer]), so leaving "Describe what you
     *  want" never drops it. In memory only; the held request itself keeps its wish across launches. */
    var lastWish: String? = null
        private set

    /** The wish's own ticks that went with [lastWish] (item ids), so a Try again resends the same
     *  items; worked out from the held request's items after a recovery. */
    var lastWishSelection: Set<String> = emptySet()
        private set

    /** The item ids [request]'s ingredients came from, as [buildRequest] names them. */
    private fun wishSelectionOf(request: GenerateRequest): Set<String> =
        state.value.rows.filter { row ->
            val name = wireItemName(row.item)
            request.ingredients.any { it.name == name && it.expiresOn == row.item.expiryDate.toString() }
        }.mapTo(LinkedHashSet()) { it.id }

    /** The last request a recovery said took something for nothing ([PaidEvent.EarlierRefused]),
     *  for a tap that waited for it ([generate]). */
    private var announcedId: String? = null

    /** The last request a recovery got its answer for, and what was saved of it (null: written, and
     *  charged, but nothing came with it), for a tap that waited for it ([openCollected]). */
    private class Collected(val requestId: String, val saved: SavedRecipe?)

    private var collected: Collected? = null

    /** Requests of this run that were written, recipes and imports: a tap that waited for one sends
     *  nothing new. iOS: `RecipeViewModel.writtenRequests`. */
    private val written = mutableSetOf<String>()

    /** The last import that failed, and why, for a tap on the same photos that waited for it. */
    private var failedImport: Pair<String, ImportProblem>? = null

    /**
     * Whether [requestId], held when the button was tapped, was written while the tap waited. Then
     * nothing is sent. One a recovery fetched is the tap's result: opened where the person is still on
     * the writing screen (unread and announced already otherwise). One another tap has shown already
     * ends this one quietly. [beforeChanges] as in [send].
     */
    private fun openCollected(requestId: String, beforeChanges: Boolean): Boolean {
        if (requestId !in written) return false
        val earlier = collected?.takeIf { it.requestId == requestId }
        if (earlier == null) {
            updatePaid { it.copy(writing = null, importing = null, serverBusy = false) }
            return true
        }
        collected = null
        val saved = earlier.saved
        if (beforeChanges && saved != null) onBeforeChanges(saved.id)
        val event = when {
            saved == null -> RecipeEvent.ServerFailed
            isOnScreen() -> RecipeEvent.Written(saved.id, snapshot.balance)
            else -> null
        }
        state.update { current ->
            current.copy(
                saved = if (saved == null) current.saved else listOf(saved) + current.saved.filterNot { it.id == saved.id },
                event = event ?: current.event,
                paid = current.paid.copy(
                    writing = null,
                    importing = null,
                    serverBusy = false,
                    // Opened: no need to say where it is.
                    event = current.paid.event.takeUnless { event != null && it is PaidEvent.EarlierSaved }
                )
            )
        }
        return true
    }

    /** Whether the person can still be said to ask for a held request ([askNow]). */
    private enum class AskNow { SAME, CHANGED }

    /**
     * Whether what [held] came from, the form or the wish with its own ticks, still asks for the
     * same ([heldGoesOn]). Only then is it sent again where the server never got it: a changed one
     * is asked about, and what the screen shows now goes as a new request. One from an earlier run
     * counts as unchanged: the ticks, the mode and the wish it was asked with are gone. An empty
     * wish says a wish asked in this run was taken back.
     */
    private fun askNow(held: GenerateRequest): AskNow {
        val asked = askedHere(held) ?: return AskNow.SAME
        val current = state.value.let { it.copy(paid = it.paid.copy(issue = null, writing = null)) }
        val wish = if (held.wish != null) wireWish(current.wish) ?: return AskNow.CHANGED else null
        val from = if (wish != null) current.forWishScreen() else current
        val fresh = (buildRequest(from, wish) as? Built.Ready)?.request
        return if (heldGoesOn(held, asked, from.recipeAsk(wish), fresh)) AskNow.SAME else AskNow.CHANGED
    }

    /** [wish]: "Describe what you want"'s, already through [wireWish]; null from the form. A
     *  wish goes only to a server that reads it, as a single recipe: otherwise nothing is sent. */
    fun generate(wish: String? = null, wishSelection: Set<String> = emptySet()) {
        // "Describe what you want" is always one recipe, whatever the form's mode, with its own
        // ticks ([RecipeUiState.forWishScreen]); none is allowed only where the server says so.
        val current = state.value.let { if (wish != null) it.forWishScreen(wishSelection) else it }
        if (current.isBusy || !current.paid.available) return
        if (current.selectedRows.isEmpty() && (wish == null || !snapshot.serverTakesWishWithoutItems)) return
        if (wish != null && !snapshot.serverTakesWish) return
        if (current.paid.issue == ServerIssue.PAUSED) return
        lastWish = wish
        lastWishSelection = if (wish != null) current.selectedIds else emptySet()
        // With one held, how that went is asked first: its own sparks may be the ones missing.
        if ((current.paid.balance ?: 0) < current.serverCost && held() == null) {
            openPacks()
            return
        }
        // Allergens are health data: sent only with the person's consent, and never left out
        // instead (a recipe written without them could be unsafe).
        when (allergenConsentStep(current.allergens.any { it.isNotBlank() }, snapshot.allergenConsent)) {
            AllergenConsentStep.ASK -> {
                consentWish = wish
                consentWishSelection = wishSelection
                updatePaid { it.copy(consentPrompt = ConsentPrompt.BEFORE_WRITING) }
                return
            }
            AllergenConsentStep.DECLINED -> {
                state.update { it.copy(event = RecipeEvent.AllergenConsentDeclined) }
                return
            }
            AllergenConsentStep.NOT_NEEDED, AllergenConsentStep.GRANTED -> Unit
        }
        val built = when (val result = buildRequest(current, wish)) {
            is Built.Blocked -> {
                state.update { it.copy(event = result.event) }
                return
            }
            is Built.Ready -> result
        }
        val fresh = built.request
        val ask = current.recipeAsk(wish)
        // What this tap asks for may be on its way already, held by a recovery that has the lock.
        val heldAtTap = held()
        val accountAtTap = account.state.value.purchaseKey
        val atTap = heldAtTap?.takeIf { heldGoesOn(it, askedHere(it), ask, fresh) }
        updatePaid { it.copy(writing = current.mode, writingDays = fresh.days ?: DEFAULT_MENU_DAYS, writingPictures = fresh.image ?: PictureLevel.NONE) }
        state.update { it.copy(event = null) }
        scope.launch {
            generationLock.withLock {
                val held = held()
                // Written while this waited: one tap never leads to two paid recipes.
                if (heldAtTap != null && held?.requestId != heldAtTap.requestId && openCollected(heldAtTap.requestId, beforeChanges = atTap == null)) return@withLock
                if (atTap != null && held?.requestId != atTap.requestId) {
                    // Settled while this waited, without a result: what it took was announced. One
                    // that took nothing is said here.
                    val silent = announcedId != atTap.requestId && !accountLeft(accountAtTap)
                    state.update { it.copy(event = if (silent) RecipeEvent.ServerFailed else it.event, paid = it.paid.copy(writing = null, serverBusy = false)) }
                    return@withLock
                }
                val goesOn = held?.takeIf { heldGoesOn(it, askedHere(it), ask, fresh) }
                if (held != null && goesOn == null) {
                    // An earlier one never got its answer, or the form changed while it was
                    // held: the server goes on with it and charges it if it is written, so it is
                    // settled before anything new. The server would answer BUSY to a new one
                    // meanwhile anyway. Only asked about: one the server never got is let go, not
                    // started and paid for beside the new one. One that was written is this tap's
                    // result: the new one waits for another tap, or this one would pay for both.
                    when (val earlier = send(held, interactive = false, beforeChanges = true, mayStart = { false })) {
                        Sent.WRITTEN -> return@withLock
                        Sent.SETTLED, Sent.DROPPED_BUSY -> Unit
                        Sent.KEPT_BUSY, Sent.KEPT_OFFLINE -> {
                            val issue = if (earlier == Sent.KEPT_BUSY) ServerIssue.BUSY else ServerIssue.OFFLINE
                            updatePaid { it.copy(writing = null, serverBusy = false, issue = if (it.issue == ServerIssue.PAUSED) it.issue else issue) }
                            return@withLock
                        }
                    }
                }
                // One held still, and asked for again, is only asked about: that goes on.
                if (goesOn == null && accountLeft(accountAtTap)) {
                    updatePaid { it.copy(writing = null, serverBusy = false) }
                    return@withLock
                }
                // A recovery this waited for may have had a name refused that this one carries too:
                // built again without it rather than refused a second time.
                var next = built
                if (goesOn == null && (fresh.ingredients.any { it.name.lowercase() in refusedIngredients } ||
                    fresh.allergens.any { it.lowercase() in refusedAllergens })
                ) {
                    when (val rebuilt = buildRequest(current, wish)) {
                        is Built.Blocked -> {
                            state.update { it.copy(event = rebuilt.event, paid = it.paid.copy(writing = null, serverBusy = false)) }
                            return@withLock
                        }
                        is Built.Ready -> next = rebuilt
                    }
                }
                val request = goesOn ?: next.request
                if (heldAtTap != null && goesOn == null &&
                    (snapshot.balance ?: 0) < (snapshot.costs ?: RecipeCosts()).of(request.kind, request.courses, request.days, request.image)
                ) {
                    // The earlier one is settled, and what is left doesn't cover this one.
                    updatePaid { it.copy(writing = null, serverBusy = false) }
                    openPacks()
                    return@withLock
                }
                if (goesOn == null) persist { it.copy(pendingGeneration = request, pendingSinceMillis = nowMillis(), pendingFor = account.state.value.purchaseKey) }
                askedThisRun = request.requestId to ask
                updatePaid { it.copy(writing = if (request.kind == WireKind.MENU) RecipeMode.MENU else RecipeMode.RECIPE, writingDays = request.days ?: DEFAULT_MENU_DAYS, writingPictures = request.image ?: PictureLevel.NONE) }
                // Already sent once with these inputs: asked about, not started again.
                send(request, interactive = true, start = goesOn == null, leftOut = next.leftOut)
            }
        }
    }

    /**
     * The offline callout's Try again, on [screen]. The held request goes on under its own id while
     * what it came from is unchanged ([askNow], [sameImport]). Otherwise what is on the screen now
     * is asked for as a new request ([generate], [importRecipe]), which first asks about the held
     * one, free: if the server has its result, that is shown and nothing new is sent.
     */
    fun retry(screen: ServerAsk = ServerAsk.FORM) {
        val current = state.value
        if (current.isBusy || !current.paid.available) return
        val held = held()
        val heldImport = heldImport()
        val tray = current.importTray
        val forTray = screen == ServerAsk.IMPORT && tray.photos.isNotEmpty()
        if (heldImport != null && (held == null || forTray)) {
            retryImport(heldImport, screen)
            return
        }
        if (held != null && forTray) {
            // A recipe is held, but the screen shows photos: they are what is asked for.
            updatePaid { it.copy(issue = null) }
            importRecipe(tray.photos, tray.translate)
            return
        }
        if (held == null) {
            scope.launch {
                if (account.state.value.kind == AccountKind.NONE) {
                    updatePaid { it.copy(issue = null) }
                } else {
                    refreshBalance()
                }
            }
            return
        }
        val draft = wireWish(current.wish)
        // The form's request held while "Describe what you want" shows another one.
        val otherScreen = screen == ServerAsk.WISH && held.wish == null && draft != null
        // A wish's draft belongs to its own screen: elsewhere the held wish goes on as it was asked.
        val same = askedHere(held) == null || (held.wish != null && screen != ServerAsk.WISH) ||
            (!otherScreen && askNow(held) == AskNow.SAME)
        if (!same) {
            val asksWish = held.wish != null || otherScreen
            val canAsk = if (asksWish) {
                draft != null && (current.forWishScreen().selectedRows.isNotEmpty() || snapshot.serverTakesWishWithoutItems)
            } else {
                current.selectedRows.isNotEmpty()
            }
            if (canAsk) {
                updatePaid { it.copy(issue = null) }
                if (asksWish) generate(draft, current.wishSelection) else generate()
                return
            }
            // Nothing to ask for now: the held one is only asked about, below.
        }
        lastWish = held.wish
        lastWishSelection = if (held.wish != null) wishSelectionOf(held) else emptySet()
        updatePaid { it.copy(writing = if (held.kind == WireKind.MENU) RecipeMode.MENU else RecipeMode.RECIPE, writingDays = held.days ?: DEFAULT_MENU_DAYS, writingPictures = held.image ?: PictureLevel.NONE, issue = null) }
        scope.launch {
            generationLock.withLock {
                // A recovery in the background may have settled it while this waited for the lock.
                val still = held()
                if (still == null || still.requestId != held.requestId) {
                    if (!openCollected(held.requestId, beforeChanges = !same)) updatePaid { it.copy(writing = null) }
                } else {
                    send(still, interactive = true, beforeChanges = !same, mayStart = { same })
                }
            }
        }
    }

    private suspend fun recoverGeneration() {
        if (!generationLock.tryLock()) return
        try {
            val held = held() ?: return
            if (heldFor(snapshot.pendingFor) == HeldFor.UNKNOWN) return
            lastWish = held.wish
            lastWishSelection = if (held.wish != null) wishSelectionOf(held) else emptySet()
            // Changed since it was asked: its result is fetched, but it is never started unasked.
            recoveryFailedAt = if (send(held, interactive = false, mayStart = { askNow(held) == AskNow.SAME }).settled) null else nowMillis()
        } finally {
            generationLock.unlock()
        }
    }

    // --- Import from photos (RecipeImport.kt) ------------------------------------------------

    /** The import still waiting for its answer, as [held]. */
    private fun heldImport(): PendingImport? {
        val pending = snapshot.pendingImport ?: return null
        if (nowMillis() - pending.sinceMillis > HELD_GENERATION_MAX_MILLIS || heldFor(pending.sentFor) == HeldFor.ANOTHER) {
            dropImport(pending)
            return null
        }
        return pending
    }

    /** The request id of the import still held, so its photos are kept by a sweep. */
    val heldImportId: String? get() = snapshot.pendingImport?.requestId

    private fun dropImport(pending: PendingImport) {
        persist { if (it.pendingImport?.requestId == pending.requestId) it.copy(pendingImport = null) else it }
        scope.launch { runCatching { importPhotos.unstage(pending.requestId) } }
    }

    /**
     * Our server reads [photos] (in page order) into one recipe in the recipe language, translated
     * there when [translate], for [ImportTerms.cost] sparks. Only while it can ([importActions]):
     * nothing happens otherwise, and a pack too small opens the pack sheet. The photos are staged
     * under a new request id first, so a recovery sends the very same bytes with it.
     */
    fun importRecipe(photos: List<ImportPhoto>, translate: Boolean) {
        val current = state.value
        val terms = current.paid.importTerms ?: return
        if (!current.paid.available || current.paid.importing != null || current.paid.writing != null) return
        if (current.paid.issue == ServerIssue.PAUSED) return
        if (!ImportBatch.canRead(photos.size, terms.maxImages)) return
        // With something held, how that went is asked first: its own sparks may be the ones missing.
        if ((current.paid.balance ?: 0) < terms.cost && held() == null && heldImport() == null) {
            openPacks()
            return
        }
        val language = current.language
        if (language == DANISH && !snapshot.serverTakesDanish) {
            state.update { it.copy(event = RecipeEvent.ImportFailed(ImportProblem(ImportFailure.LANGUAGE_NEEDS_UPDATE))) }
            return
        }
        val importAtTap = heldImport()
        val recipeAtTap = held()?.requestId
        val accountAtTap = account.state.value.purchaseKey
        updatePaid { it.copy(importing = ImportProgress(photos.size, sending = true)) }
        state.update { it.copy(event = null) }
        scope.launch {
            // Compared now: once it has settled, its staged photos are gone.
            val otherPhotos = importAtTap != null && otherImport(importAtTap, readPhotos(photos), language, translate)
            generationLock.withLock {
                if (importAtTap != null && heldImport()?.requestId != importAtTap.requestId) {
                    // Settled by a recovery while this waited: never paid for twice. Photos still in
                    // review are others than the ones it read, which went with it.
                    if (openCollected(importAtTap.requestId, beforeChanges = state.value.importTray.photos.isNotEmpty())) return@withLock
                    if (!otherPhotos) {
                        // These very photos, and no recipe came of them: said, unless what it took
                        // was announced, and not sent again by this tap. Other photos go on below.
                        val problem = failedImport?.takeIf { it.first == importAtTap.requestId }?.second ?: ImportProblem(ImportFailure.FAILED)
                        val silent = announcedId == importAtTap.requestId || accountLeft(accountAtTap)
                        finishImport(true, if (silent) null else RecipeEvent.ImportFailed(problem))
                        return@withLock
                    }
                }
                if (recipeAtTap != null && held()?.requestId != recipeAtTap && openCollected(recipeAtTap, beforeChanges = true)) return@withLock
                // Something sent earlier and never answered is settled first: the server would
                // answer BUSY to a new one meanwhile anyway. A recipe is only asked about, never
                // started by a tap that asks for the photos. One that was written is this tap's
                // result, as in [generate]: the photos wait in review for another tap.
                held()?.let { recipe ->
                    val settled = send(recipe, interactive = false, beforeChanges = true, mayStart = { false })
                    if (settled == Sent.WRITTEN) {
                        finishImport(true, null)
                        return@withLock
                    }
                    if (settled == Sent.KEPT_BUSY || settled == Sent.KEPT_OFFLINE) {
                        finishImport(true, null, if (settled == Sent.KEPT_BUSY) ServerIssue.BUSY else ServerIssue.OFFLINE)
                        return@withLock
                    }
                }
                val bytes = readPhotos(photos)
                heldImport()?.let { earlier ->
                    // These very photos, sent before and not answered: the same request goes on.
                    if (sameImport(earlier, bytes, language, translate)) {
                        sendImport(earlier, interactive = true)
                        return@withLock
                    }
                    // Other photos: asked about, never sent; kept, and these held back, while the
                    // server can't say how it went, and held back too once it was read.
                    val settled = sendImport(earlier, interactive = false, beforeChanges = true, mayStart = { false })
                    if (settled == Sent.WRITTEN) {
                        finishImport(true, null)
                        return@withLock
                    }
                    if (settled == Sent.KEPT_BUSY || settled == Sent.KEPT_OFFLINE) {
                        finishImport(true, null, if (settled == Sent.KEPT_BUSY) ServerIssue.BUSY else ServerIssue.OFFLINE)
                        return@withLock
                    }
                }
                if (accountLeft(accountAtTap)) {
                    finishImport(true, null)
                    return@withLock
                }
                if ((snapshot.balance ?: 0) < terms.cost) {
                    finishImport(true, null)
                    openPacks()
                    return@withLock
                }
                val requestId = newRequestId()
                val kept = bytes.all { it != null } && try {
                    importPhotos.stage(requestId, bytes.filterNotNull())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
                if (!kept) {
                    finishImport(true, RecipeEvent.ImportFailed(ImportProblem(ImportFailure.FAILED)))
                    return@withLock
                }
                val pending = PendingImport(requestId, photos.size, language, translate, nowMillis(), sentFor = account.state.value.purchaseKey)
                persist { it.copy(pendingImport = pending) }
                sendImport(pending, interactive = true, start = true)
            }
        }
    }

    /** Only on the import's own screen does a Try again send photos: anywhere else the held import is
     *  asked about, and a tray left behind starts nothing. */
    private fun retryImport(pending: PendingImport, screen: ServerAsk) {
        if (state.value.paid.importing != null) return
        val tray = state.value.importTray
        updatePaid { it.copy(importing = ImportProgress(pending.photos, sending = false), issue = null) }
        scope.launch {
            val changed = generationLock.withLock {
                val still = heldImport()
                if (still == null || still.requestId != pending.requestId) {
                    val otherPhotos = screen == ServerAsk.IMPORT && state.value.importTray.photos.isNotEmpty()
                    if (!openCollected(pending.requestId, beforeChanges = otherPhotos)) updatePaid { it.copy(importing = null) }
                    false
                } else if (screen != ServerAsk.IMPORT) {
                    sendImport(still, interactive = true, emptiesTray = false, mayStart = { false })
                    false
                } else if (trayStillAsks(still, tray)) {
                    sendImport(still, interactive = true)
                    false
                } else {
                    updatePaid { it.copy(importing = null) }
                    true
                }
            }
            // The photos on the screen, not the ones sent before: they go as a new request.
            if (changed) importRecipe(tray.photos, tray.translate)
        }
    }

    private suspend fun readPhotos(photos: List<ImportPhoto>): List<ByteArray?> = photos.map { photo ->
        try {
            importPhotos.read(photo.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun stagedPhotos(pending: PendingImport): List<ByteArray>? = try {
        importPhotos.staged(pending.requestId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Whether [pending] was sent with exactly these photos, in this order, asked the same way. */
    private suspend fun sameImport(pending: PendingImport, photos: List<ByteArray?>, language: String, translate: Boolean): Boolean {
        if (pending.language != language || pending.translate != translate || pending.photos != photos.size) return false
        val staged = stagedPhotos(pending) ?: return false
        return staged.size == photos.size && staged.indices.all { staged[it].contentEquals(photos[it]) }
    }

    /** Whether [pending] was surely sent with other photos than these, or asked another way: false when
     *  its staged photos are gone, so nothing can say. */
    private suspend fun otherImport(pending: PendingImport, photos: List<ByteArray?>, language: String, translate: Boolean): Boolean =
        pending.language != language || pending.translate != translate || pending.photos != photos.size ||
            (stagedPhotos(pending) != null && !sameImport(pending, photos, language, translate))

    /** [sameImport] for the review screen's [tray]. An empty tray (the screen left, or a relaunch)
     *  says nothing about the photos sent before. */
    private suspend fun trayStillAsks(pending: PendingImport, tray: ImportTray): Boolean =
        tray.photos.isEmpty() || sameImport(pending, readPhotos(tray.photos), state.value.language, tray.translate)

    /**
     * The person removed [photo] from the review screen (its file still there): an import held with
     * it loses its staged copy, so nothing can upload it afterwards, in this run or the next. The
     * request stays held, as the server may have read it already.
     */
    fun importPhotoRemoved(photo: ImportPhoto): Job {
        photosRemoved++
        removing.update { it + 1 }
        return scope.launch {
            try {
                val pending = heldImport() ?: return@launch
                val removed = readPhotos(listOf(photo)).single()
                // Not one of those sent. Unsure (a file that can't be read) counts as sent.
                val sent = stagedPhotos(pending)
                if (removed != null && sent != null && sent.none { it.contentEquals(removed) }) return@launch
                importPhotos.unstage(pending.requestId)
            } finally {
                removing.update { it - 1 }
            }
        }
    }

    /** Removals still being carried out, and how many there were in this run ([askImport]). */
    private val removing = MutableStateFlow(0)
    private var photosRemoved = 0

    private suspend fun recoverImport() {
        if (!generationLock.tryLock()) return
        try {
            val pending = heldImport() ?: return
            if (heldFor(pending.sentFor) == HeldFor.UNKNOWN) return
            // The photos on the review screen changed since: its result is fetched, but it isn't sent.
            recoveryFailedAt = if (sendImport(pending, interactive = false, mayStart = { trayStillAsks(pending, state.value.importTray) }).settled) null else nowMillis()
        } finally {
            generationLock.unlock()
        }
    }

    /**
     * [send]'s twin for an import: \`importRecipe\` to [start] it, \`getGeneration\` after, the same
     * request again (same id, same staged photos) only when the server says it never got it, and
     * never without [mayStart]. [beforeChanges] as in [send]; the photos in review stay then, as
     * they do without [emptiesTray], unless they are the very ones just read.
     */
    private suspend fun sendImport(
        pending: PendingImport,
        interactive: Boolean,
        start: Boolean = false,
        beforeChanges: Boolean = false,
        emptiesTray: Boolean = interactive,
        mayStart: suspend () -> Boolean = { true }
    ): Sent {
        val opens = interactive || beforeChanges
        val cost = snapshot.costs?.recipeImport ?: state.value.paid.importTerms?.cost ?: 0
        val began = nowMillis()
        val deadline = began + IMPORT_POLL_MILLIS
        var starting = start
        var failures = 0
        var accountBusy = false
        fun busy(on: Boolean) {
            if (interactive && state.value.paid.serverBusy != on) updatePaid { it.copy(serverBusy = on) }
        }
        fun dropped(): Sent {
            dropImport(pending)
            return Sent.SETTLED
        }
        while (true) {
            when (heldFor(pending.sentFor)) {
                HeldFor.MINE -> Unit
                // Joined into another account: never asked about or sent there, and let go.
                HeldFor.ANOTHER -> {
                    finishImport(interactive, null)
                    return dropped()
                }
                HeldFor.UNKNOWN -> {
                    // Signed out: forgotten already.
                    if (snapshot.pendingImport?.requestId != pending.requestId) {
                        finishImport(interactive, null)
                        return dropped()
                    }
                    finishImport(interactive, null, ServerIssue.OFFLINE)
                    return Sent.KEPT_OFFLINE
                }
            }
            var fresh = starting
            if (interactive) updatePaid { paid -> paid.importing?.let { paid.copy(importing = it.copy(sending = false)) } ?: paid }
            val result = try {
                askImport(pending, starting, mayStart) { fresh = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ServerResult.Err(ServerError.OFFLINE)
            }
            // Joined meanwhile: let go above, whatever this said.
            if (result is ServerResult.Err && heldFor(pending.sentFor) == HeldFor.ANOTHER) continue
            when (result) {
                is ServerResult.Ok -> {
                    val reply = result.value
                    busy(false)
                    fun applied(it: RecipePaidSnapshot, settled: Boolean): RecipePaidSnapshot =
                        (if (settled) it.copy(pendingImport = null, balance = reply.balance) else it)
                            .withTerms(reply.costs, reply.purchasesBlocked, reply.acceptsOptionalIngredients, reply.acceptsMultiChoiceConfig, reply.acceptsDanish, reply.acceptsMenuDays, reply.acceptsTaste, reply.tasteQuizVersion, reply.acceptsWelcome, reply.welcomeRecipes, reply.acceptsStaples, reply.acceptsRecipeImage, reply.acceptsReports, reply.acceptsWish, reply.acceptsRecipeImport, reply.maxImportImages, reply.acceptsWishWithoutItems)
                    when (reply.status) {
                        GenerateStatus.DONE -> {
                            // Compared before the staged copies go: photos still in review that were just
                            // read go with a recovered import too, or Read would pay for them again.
                            val tray = state.value.importTray
                            val sameTray = tray.photos.isNotEmpty() && tray.device == null && trayStillAsks(pending, tray)
                            val saved = savedFromImport(pending, reply)
                            written += pending.requestId
                            if (saved == null) {
                                persist { applied(it, settled = true) }
                                runCatching { importPhotos.unstage(pending.requestId) }
                                if (!opens) collected = Collected(pending.requestId, null)
                                finishImport(opens, RecipeEvent.ImportFailed(ImportProblem(ImportFailure.FAILED, taken = if (reply.charged) cost else 0)))
                                return Sent.WRITTEN
                            }
                            // Saved, and its photos out of review, before it stops being held: a tap
                            // meanwhile still finds it, and never pays for them again.
                            savedRecipeRepository.save(saved)
                            if (emptiesTray || (sameTray && state.value.importTray == tray)) onImported()
                            persist { applied(it, settled = true) }
                            val shown = opens && isOnScreen()
                            if (!shown) markUnread(saved.id)
                            if (beforeChanges) onBeforeChanges(saved.id)
                            updatePaid { if (it.issue == ServerIssue.OFFLINE || it.issue == ServerIssue.BUSY) it.copy(issue = null) else it }
                            when {
                                shown -> state.update { current ->
                                    current.copy(
                                        saved = listOf(saved) + current.saved.filterNot { it.id == saved.id },
                                        event = RecipeEvent.Written(saved.id, reply.balance),
                                        paid = current.paid.copy(importing = null, serverBusy = false)
                                    )
                                }
                                opens -> state.update { current ->
                                    current.copy(
                                        saved = listOf(saved) + current.saved.filterNot { it.id == saved.id },
                                        event = RecipeEvent.SavedUnread(menu = false, recipesLeft = reply.balance),
                                        paid = current.paid.copy(importing = null, serverBusy = false)
                                    )
                                }
                                else -> {
                                    collected = Collected(pending.requestId, saved)
                                    updatePaid { it.copy(event = PaidEvent.EarlierSaved(menu = false)) }
                                }
                            }
                            runCatching { importPhotos.unstage(pending.requestId) }
                            return Sent.WRITTEN
                        }
                        GenerateStatus.IN_PROGRESS -> {
                            starting = false
                            failures = 0
                            persist { applied(it, settled = false) }
                            if (nowMillis() >= deadline) {
                                finishImport(interactive, null, ServerIssue.OFFLINE)
                                return Sent.KEPT_OFFLINE
                            }
                            pollDelay(if (nowMillis() - began < SLOW_POLL_AFTER_MILLIS) POLL_MILLIS else SLOW_POLL_MILLIS)
                        }
                        GenerateStatus.FAILED -> {
                            persist { applied(it, settled = true) }
                            runCatching { importPhotos.unstage(pending.requestId) }
                            updatePaid { if (it.issue == ServerIssue.OFFLINE || it.issue == ServerIssue.BUSY) it.copy(issue = null) else it }
                            val problem = importProblemOfReply(reply.reason, unreadImagesOf(reply.unreadImages, pending.photos), reply.charged, cost)
                            failedImport = pending.requestId to problem
                            if (!interactive && reply.charged) {
                                announcedId = pending.requestId
                                updatePaid { it.copy(event = PaidEvent.EarlierRefused(cost)) }
                            }
                            finishImport(interactive, RecipeEvent.ImportFailed(problem))
                            return Sent.SETTLED
                        }
                    }
                }
                is ServerResult.Err if result.error == ServerError.OVERLOADED || (fresh && result.error == ServerError.BUSY) -> {
                    busy(true)
                    accountBusy = result.error == ServerError.BUSY
                    if (nowMillis() >= deadline) {
                        if (fresh) {
                            dropImport(pending)
                            finishImport(interactive, RecipeEvent.ImportFailed(ImportProblem(if (accountBusy) ImportFailure.BUSY else ImportFailure.FAILED)))
                            return Sent.DROPPED_BUSY
                        }
                        finishImport(interactive, null, ServerIssue.BUSY)
                        return Sent.KEPT_BUSY
                    }
                    if (fresh) starting = true
                    pollDelay(backoffMillis(failures++))
                }
                // Unknown so soon after it was sent, and not to be sent again: it may still be arriving,
                // and be charged then. Asked again until it can't be, before it is let go.
                is ServerResult.Err if !fresh && result.error == ServerError.UNKNOWN_REQUEST && onItsWay(pending.requestId, began) ->
                    pollDelay(ON_ITS_WAY_POLL_MILLIS)
                is ServerResult.Err if !fresh && result.error in KEEP_WHEN_ASKING -> {
                    if (nowMillis() >= deadline) {
                        finishImport(interactive, null, ServerIssue.OFFLINE)
                        return Sent.KEPT_OFFLINE
                    }
                    pollDelay(if (result.error == ServerError.RATE_LIMITED) RATE_LIMIT_WAIT_MILLIS else backoffMillis(failures++))
                }
                is ServerResult.Err -> when (result.error) {
                    // Kept, with its id and its photos: asking again can't charge twice.
                    ServerError.OFFLINE -> {
                        finishImport(interactive, null, ServerIssue.OFFLINE)
                        return Sent.KEPT_OFFLINE
                    }
                    ServerError.INTERNAL, ServerError.APP_CHECK_REPLAYED, ServerError.NO_USER -> {
                        finishImport(interactive, RecipeEvent.ImportFailed(ImportProblem(ImportFailure.FAILED)))
                        return Sent.KEPT_OFFLINE
                    }
                    // Counted by the App Check gate (noteAttestation); kept, so Try again sends it again.
                    ServerError.UNAUTHENTICATED -> {
                        finishImport(interactive, RecipeEvent.ImportFailed(ImportProblem(ImportFailure.FAILED)))
                        return Sent.KEPT_OFFLINE
                    }
                    ServerError.INSUFFICIENT_CREDITS -> {
                        finishImport(interactive, null)
                        refreshBalance()
                        if (interactive) openPacks()
                        return dropped()
                    }
                    ServerError.GENERATION_DISABLED -> {
                        pausedAt = nowMillis()
                        finishImport(interactive, null, ServerIssue.PAUSED)
                        return dropped()
                    }
                    // Switched off since the app last looked (or a server without the callable):
                    // our server's reader hides until a reply offers it again.
                    ServerError.IMPORT_UNAVAILABLE, ServerError.CALLABLE_MISSING -> {
                        persist { it.copy(serverTakesImport = false, importOffer = null) }
                        refreshBalance()
                        finishImport(interactive, RecipeEvent.ImportFailed(ImportProblem(ImportFailure.UNAVAILABLE)))
                        return dropped()
                    }
                    ServerError.ACCOUNT_CLOSED -> {
                        handleCommonError(ServerError.ACCOUNT_CLOSED)
                        finishImport(interactive, RecipeEvent.ImportFailed(ImportProblem(ImportFailure.FAILED)))
                        return dropped()
                    }
                    ServerError.INVALID_REQUEST -> {
                        // Danish to a server rolled back to one that doesn't write it: asked again.
                        if (pending.language == DANISH) refreshBalance()
                        finishImport(interactive, RecipeEvent.ImportFailed(ImportProblem(ImportFailure.FAILED)))
                        return dropped()
                    }
                    else -> {
                        val problem = importProblemOfError(result.error) ?: ImportProblem(ImportFailure.FAILED)
                        finishImport(interactive, RecipeEvent.ImportFailed(problem))
                        return dropped()
                    }
                }
            }
        }
    }

    /** One call for [pending]: \`importRecipe\` to [start] it (from its staged photos), \`getGeneration\`
     *  after; \`importRecipe\` again, same id and photos, when the server never got it. */
    private suspend fun askImport(pending: PendingImport, start: Boolean, mayStart: suspend () -> Boolean, onFresh: (Boolean) -> Unit): ServerResult<GenerateReply> {
        suspend fun sendPhotos(again: Boolean): ServerResult<GenerateReply> {
            while (true) {
                // A photo just removed takes the staged copies with it first ([importPhotoRemoved]).
                removing.first { it == 0 }
                val asRemoved = photosRemoved
                // Gone (the app's files were cleared, or a photo of it removed): nothing to send it
                // with. Never sent with other photos under this id.
                val photos = importPhotos.staged(pending.requestId) ?: return ServerResult.Err(ServerError.UNKNOWN_REQUEST)
                val request = ImportRequest(pending.requestId, photos.map { ImportImageWire(data = importBase64(it)) }, pending.language, pending.translate)
                // One removed while these were read: looked at again, never sent as they were.
                if (photosRemoved != asRemoved) continue
                // Joined into another account meanwhile: not sent for it.
                if (accountLeft(pending.sentFor)) return ServerResult.Err(ServerError.UNKNOWN_REQUEST)
                return if (again) sendAgain(pending.requestId, onFresh) { backend.importRecipe(request) }
                else sending(pending.requestId, null) { backend.importRecipe(request) }
            }
        }
        if (start) return sendPhotos(again = false)
        if (getGenerationMissing && mayStart()) return sendPhotos(again = true)
        val polled = backend.getGeneration(pending.requestId)
        if (polled is ServerResult.Err) {
            // Never uploaded without mayStart, not even to a server that can't be asked otherwise:
            // what it has of it isn't known, so it stays held.
            if (polled.error == ServerError.CALLABLE_MISSING && !mayStart()) return ServerResult.Err(ServerError.OFFLINE)
            when (polled.error) {
                ServerError.UNKNOWN_REQUEST -> {
                    if (!mayStart() || importPhotos.staged(pending.requestId) == null) return polled
                    return sendPhotos(again = true)
                }
                ServerError.CALLABLE_MISSING -> {
                    getGenerationMissing = true
                    return sendPhotos(again = true)
                }
                else -> Unit
            }
        }
        return polled
    }

    private fun finishImport(interactive: Boolean, event: RecipeEvent?, issue: ServerIssue? = null) {
        state.update { current ->
            val paid = current.paid.let { paid ->
                val withIssue = when {
                    issue == ServerIssue.PAUSED -> paid.copy(issue = ServerIssue.PAUSED)
                    issue != null && interactive && paid.issue == null -> paid.copy(issue = issue)
                    else -> paid
                }
                if (interactive) withIssue.copy(importing = null, serverBusy = false) else withIssue
            }
            current.copy(paid = paid, event = if (interactive && event != null) event else current.event)
        }
    }

    private suspend fun savedFromImport(pending: PendingImport, reply: GenerateReply): SavedRecipe? {
        val recipe = reply.recipe?.withoutLocalFields() ?: return null
        val id = newSavedId()
        // The first photo, as the row's thumbnail; never in a backup.
        val thumbnail = try {
            importPhotos.staged(pending.requestId)?.firstOrNull()?.let { importPhotos.thumbnail(id, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val imported = ImportedFrom(
            photos = pending.photos,
            onDevice = false,
            sourceLanguage = importSourceLanguageOf(reply.sourceLanguage),
            translated = purchasesBlockedOf(reply.translated),
            unreadPhotos = unreadImagesOf(reply.unreadImages, pending.photos),
            thumbnail = thumbnail
        )
        return SavedRecipe.of(
            id,
            recipe.copy(source = RecipeSource.IMPORTED, pastDate = emptyList(), requestId = pending.requestId, imported = imported),
            nowMillis()
        )
    }

    /** How a [send] ended. */
    private enum class Sent {
        /** Written, and charged: no longer held. */
        WRITTEN,

        /** Failed, refused or never there: no longer held. */
        SETTLED,

        /** Kept, with its id: the connection was lost, or the server gave no final answer in time. */
        KEPT_OFFLINE,

        /** Kept, with its id: the server holds it but stayed too busy to say how it went. */
        KEPT_BUSY,

        /** Dropped: the server stayed too busy to take it at all, so it holds nothing for it
         *  and nothing was taken. Never kept, or it would be started later unasked. */
        DROPPED_BUSY;

        /** The server gave its final answer. */
        val settled: Boolean get() = this == WRITTEN || this == SETTLED
    }

    /**
     * Sends [request] until the server gives a final answer, polling while it says IN_PROGRESS
     * and backing off while it is busy. [interactive] runs are the ones the person is watching:
     * they report events and clear the writing state. Any other run (a recovery) saves what
     * arrives and says so with a [PaidEvent]; an earlier request settled before a new one is such a
     * run until it turns out to be written ([beforeChanges]).
     */
    private suspend fun send(
        request: GenerateRequest,
        interactive: Boolean,
        start: Boolean = false,
        /** Items left out of [request] because the server refused their names: told with the result. */
        leftOut: List<String> = emptyList(),
        /** Already sent once with a refused item left out: a second refusal isn't retried. */
        retried: Boolean = false,
        /** Asked about by a tap that asks for something else now: a result is opened as an
         *  [interactive] one is, with the line that it is from before the last changes. */
        beforeChanges: Boolean = false,
        /** False for a request the person has moved on from: its answer is fetched, but it is never
         *  started, and let go when the server never got it. Asked at the moment it would be sent. */
        mayStart: suspend () -> Boolean = { true }
    ): Sent {
        // What a charged failure takes (the text's share, never the pictures'), before a reply can
        // bring new costs.
        val cost = (snapshot.costs ?: RecipeCosts()).of(request.kind, request.courses, request.days)
        val began = nowMillis()
        val deadline = began + when {
            request.kind == WireKind.MENU -> MENU_POLL_MILLIS
            request.image != null -> PICTURE_POLL_MILLIS
            else -> RECIPE_POLL_MILLIS
        }
        val menu = request.kind == WireKind.MENU
        val opens = interactive || beforeChanges
        val sentFor = snapshot.pendingFor
        var starting = start
        var failures = 0
        // Whether the last busy answer was this account's other generation (BUSY) rather than
        // every server instance (OVERLOADED): told apart when the wait runs out.
        var accountBusy = false
        fun busy(on: Boolean) {
            if (interactive && state.value.paid.serverBusy != on) updatePaid { it.copy(serverBusy = on) }
        }
        fun letGo(): Sent {
            persist { if (it.pendingGeneration?.requestId == request.requestId) it.copy(pendingGeneration = null, pendingSinceMillis = null) else it }
            finish(interactive, null)
            return Sent.SETTLED
        }
        while (true) {
            when (heldFor(sentFor)) {
                HeldFor.MINE -> Unit
                // Joined into another account: never asked about or sent there, and let go.
                HeldFor.ANOTHER -> return letGo()
                HeldFor.UNKNOWN -> {
                    // Signed out: forgotten already.
                    if (snapshot.pendingGeneration?.requestId != request.requestId) return letGo()
                    finish(interactive, null, ServerIssue.OFFLINE)
                    return Sent.KEPT_OFFLINE
                }
            }
            var fresh = starting
            val result = try {
                ask(request, sentFor, starting, mayStart) { fresh = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ServerResult.Err(ServerError.OFFLINE)
            }
            // Joined meanwhile: let go above, whatever this said.
            if (result is ServerResult.Err && heldFor(sentFor) == HeldFor.ANOTHER) continue
            when (result) {
                is ServerResult.Ok -> {
                    val reply = result.value
                    busy(false)
                    when (reply.status) {
                        GenerateStatus.DONE -> {
                            val saved = savedFrom(request, reply)
                            written += request.requestId
                            if (saved == null) {
                                // The contract promises the content with DONE; without it there is
                                // nothing to show, and asking again with this id returns the same.
                                persist { it.copy(pendingGeneration = null, balance = reply.balance).withTerms(reply.costs, reply.purchasesBlocked, reply.acceptsOptionalIngredients, reply.acceptsMultiChoiceConfig, reply.acceptsDanish, reply.acceptsMenuDays, reply.acceptsTaste, reply.tasteQuizVersion, reply.acceptsWelcome, reply.welcomeRecipes, reply.acceptsStaples, reply.acceptsRecipeImage, reply.acceptsReports, reply.acceptsWish, reply.acceptsRecipeImport, reply.maxImportImages, reply.acceptsWishWithoutItems) }
                                if (!opens) collected = Collected(request.requestId, null)
                                finish(opens, RecipeEvent.ServerFailed)
                                return Sent.WRITTEN
                            }
                            savedRecipeRepository.save(saved)
                            // Shown on arrival only to someone still on the writing screen; a
                            // recovery, or a result that came after they left, waits in Saved
                            // recipes as unread.
                            val shown = opens && isOnScreen()
                            if (!shown) markUnread(saved.id)
                            if (beforeChanges) onBeforeChanges(saved.id)
                            persist { it.copy(pendingGeneration = null, balance = reply.balance).withTerms(reply.costs, reply.purchasesBlocked, reply.acceptsOptionalIngredients, reply.acceptsMultiChoiceConfig, reply.acceptsDanish, reply.acceptsMenuDays, reply.acceptsTaste, reply.tasteQuizVersion, reply.acceptsWelcome, reply.welcomeRecipes, reply.acceptsStaples, reply.acceptsRecipeImage, reply.acceptsReports, reply.acceptsWish, reply.acceptsRecipeImport, reply.maxImportImages, reply.acceptsWishWithoutItems) }
                            updatePaid { if (it.issue == ServerIssue.OFFLINE || it.issue == ServerIssue.BUSY) it.copy(issue = null) else it }
                            if (shown) {
                                state.update { current ->
                                    current.copy(
                                        saved = listOf(saved) + current.saved.filterNot { it.id == saved.id },
                                        event = RecipeEvent.Written(saved.id, reply.balance, leftOut),
                                        paid = current.paid.copy(writing = null)
                                    )
                                }
                            } else if (opens) {
                                state.update { current ->
                                    current.copy(
                                        saved = listOf(saved) + current.saved.filterNot { it.id == saved.id },
                                        event = RecipeEvent.SavedUnread(menu, reply.balance, leftOut),
                                        paid = current.paid.copy(writing = null)
                                    )
                                }
                            } else {
                                collected = Collected(request.requestId, saved)
                                updatePaid { it.copy(event = PaidEvent.EarlierSaved(menu)) }
                            }
                            return Sent.WRITTEN
                        }
                        GenerateStatus.IN_PROGRESS -> {
                            // Whatever the first call was, the rest only ask.
                            starting = false
                            failures = 0
                            // The balance it reports is held, not spent: the count waits for the
                            // result. The costs and the block stand as they are.
                            persist { it.withTerms(reply.costs, reply.purchasesBlocked, reply.acceptsOptionalIngredients, reply.acceptsMultiChoiceConfig, reply.acceptsDanish, reply.acceptsMenuDays, reply.acceptsTaste, reply.tasteQuizVersion, reply.acceptsWelcome, reply.welcomeRecipes, reply.acceptsStaples, reply.acceptsRecipeImage, reply.acceptsReports, reply.acceptsWish, reply.acceptsRecipeImport, reply.maxImportImages, reply.acceptsWishWithoutItems) }
                            if (nowMillis() >= deadline) {
                                finish(interactive, null, ServerIssue.OFFLINE)
                                return Sent.KEPT_OFFLINE
                            }
                            pollDelay(if (nowMillis() - began < SLOW_POLL_AFTER_MILLIS) POLL_MILLIS else SLOW_POLL_MILLIS)
                        }
                        GenerateStatus.FAILED -> {
                            persist { it.copy(pendingGeneration = null, balance = reply.balance).withTerms(reply.costs, reply.purchasesBlocked, reply.acceptsOptionalIngredients, reply.acceptsMultiChoiceConfig, reply.acceptsDanish, reply.acceptsMenuDays, reply.acceptsTaste, reply.tasteQuizVersion, reply.acceptsWelcome, reply.welcomeRecipes, reply.acceptsStaples, reply.acceptsRecipeImage, reply.acceptsReports, reply.acceptsWish, reply.acceptsRecipeImport, reply.maxImportImages, reply.acceptsWishWithoutItems) }
                            updatePaid { if (it.issue == ServerIssue.OFFLINE || it.issue == ServerIssue.BUSY) it.copy(issue = null) else it }
                            if (!interactive && reply.charged) {
                                announcedId = request.requestId
                                updatePaid { it.copy(event = PaidEvent.EarlierRefused(cost)) }
                            }
                            finish(interactive, if (reply.charged) RecipeEvent.ServerRefused(cost) else RecipeEvent.ServerFailed)
                            return Sent.SETTLED
                        }
                    }
                }
                // Every server instance busy (no reason, HTTP 429), or on a first send this
                // account's other generation still running: this call took nothing. The same
                // request, same id, again after a growing wait; the person sees a calm "busy"
                // state rather than an error.
                is ServerResult.Err if result.error == ServerError.OVERLOADED || (fresh && result.error == ServerError.BUSY) -> {
                    busy(true)
                    accountBusy = result.error == ServerError.BUSY
                    if (nowMillis() >= deadline) {
                        if (fresh) {
                            // Refused as it was started: the server holds nothing for this id.
                            // Dropped, so it is never started later without the person asking.
                            persist { it.copy(pendingGeneration = null, pendingSinceMillis = null) }
                            finish(interactive, if (accountBusy) RecipeEvent.ServerBusy else RecipeEvent.ServerFailedLater)
                            return Sent.DROPPED_BUSY
                        }
                        // Asking about one the server holds: kept, as it may still be written.
                        finish(interactive, null, ServerIssue.BUSY)
                        return Sent.KEPT_BUSY
                    }
                    // Known not to be on the server: the next try starts it again directly.
                    if (fresh) starting = true
                    pollDelay(backoffMillis(failures++))
                }
                // Unknown so soon after it was sent, and not to be sent again: it may still be arriving,
                // and be charged then. Asked again until it can't be, before it is let go.
                is ServerResult.Err if !fresh && result.error == ServerError.UNKNOWN_REQUEST && onItsWay(request.requestId, began) ->
                    pollDelay(ON_ITS_WAY_POLL_MILLIS)
                // Asking about a request the server may already hold (a poll, a recovery): a limit or
                // a refusal on that call says nothing about the request, which may still be
                // written and charged. Keep it and ask again later, as for a lost connection.
                is ServerResult.Err if !fresh && result.error in KEEP_WHEN_ASKING -> {
                    if (nowMillis() >= deadline) {
                        finish(interactive, null, ServerIssue.OFFLINE)
                        return Sent.KEPT_OFFLINE
                    }
                    pollDelay(if (result.error == ServerError.RATE_LIMITED) RATE_LIMIT_WAIT_MILLIS else backoffMillis(failures++))
                }
                is ServerResult.Err -> when (result.error) {
                    // Kept, with its id: asking again can't charge twice.
                    ServerError.OFFLINE -> {
                        finish(interactive, null, ServerIssue.OFFLINE)
                        return Sent.KEPT_OFFLINE
                    }
                    // A replayed App Check token was already asked again once with a fresh one; the
                    // request is kept like any other failure that can't have charged.
                    ServerError.INTERNAL, ServerError.APP_CHECK_REPLAYED, ServerError.NO_USER -> {
                        finish(interactive, RecipeEvent.ServerFailed)
                        return Sent.KEPT_OFFLINE
                    }
                    // A request kept from before the consent step, sent without the flag: dropped
                    // (nothing was charged); Try again builds it anew, past the step.
                    ServerError.ALLERGEN_CONSENT_REQUIRED -> {
                        persist { it.copy(pendingGeneration = null, pendingSinceMillis = null) }
                        finish(interactive, RecipeEvent.ServerFailed)
                        return Sent.SETTLED
                    }
                    // Asked about only (mayStart = false), and the server never got it: nothing was
                    // or will be taken for it.
                    ServerError.UNKNOWN_REQUEST -> {
                        persist { it.copy(pendingGeneration = null, pendingSinceMillis = null) }
                        val refused = request.allergens.isNotEmpty() &&
                            allergenConsentStep(state.value.allergens.any { it.isNotBlank() }, snapshot.allergenConsent) == AllergenConsentStep.DECLINED
                        finish(interactive, if (refused) RecipeEvent.AllergenConsentDeclined else null)
                        return Sent.SETTLED
                    }
                    ServerError.REQUEST_ID_REUSED -> {
                        // The id is bound to other inputs: never send it again. Try again builds
                        // a new request with a new id.
                        persist { it.copy(pendingGeneration = null, pendingSinceMillis = null) }
                        finish(interactive, RecipeEvent.ServerFailed)
                        return Sent.SETTLED
                    }
                    ServerError.USER_DAILY_LIMIT, ServerError.DAILY_CAP -> {
                        persist { it.copy(pendingGeneration = null) }
                        finish(interactive, RecipeEvent.ServerLimitToday)
                        return Sent.SETTLED
                    }
                    // Nothing was charged and no model was called; the form stays as it is, and
                    // the next try is a new request with a new id.
                    ServerError.NOT_ENOUGH_ITEMS -> {
                        persist { it.copy(pendingGeneration = null, pendingSinceMillis = null) }
                        finish(interactive, RecipeEvent.NotEnoughItems(menu, request.days ?: DEFAULT_MENU_DAYS))
                        return Sent.SETTLED
                    }
                    ServerError.INFRA_FAILURE_LIMIT -> {
                        persist { it.copy(pendingGeneration = null) }
                        finish(interactive, RecipeEvent.ServerTroubleToday)
                        return Sent.SETTLED
                    }
                    // The level asked for isn't made now: nothing was reserved. The table is asked
                    // for again, which withdraws the level, and the next tap is a new request.
                    // The description itself was refused before anything was reserved: nothing
                    // taken, and the next try (another description) is a new request.
                    ServerError.WISH_REFUSED -> {
                        persist { it.copy(pendingGeneration = null, pendingSinceMillis = null) }
                        finish(interactive, RecipeEvent.WishRefused)
                        return Sent.SETTLED
                    }
                    ServerError.IMAGE_UNAVAILABLE -> {
                        persist { it.copy(pendingGeneration = null, pendingSinceMillis = null) }
                        refreshBalance()
                        finish(interactive, RecipeEvent.PicturesUnavailable)
                        return Sent.SETTLED
                    }
                    // Counted by the App Check gate (noteAttestation); kept, so Try again sends it again.
                    ServerError.UNAUTHENTICATED -> {
                        finish(interactive, RecipeEvent.ServerFailed)
                        return Sent.KEPT_OFFLINE
                    }
                    ServerError.INSUFFICIENT_CREDITS -> {
                        persist { it.copy(pendingGeneration = null) }
                        finish(interactive, null)
                        refreshBalance()
                        if (interactive) openPacks()
                        return Sent.SETTLED
                    }
                    ServerError.GENERATION_DISABLED -> {
                        persist { it.copy(pendingGeneration = null) }
                        pausedAt = nowMillis()
                        finish(interactive, null, ServerIssue.PAUSED)
                        return Sent.SETTLED
                    }
                    ServerError.ACCOUNT_CLOSED -> {
                        handleCommonError(ServerError.ACCOUNT_CLOSED)
                        finish(interactive, RecipeEvent.ServerFailed)
                        return Sent.SETTLED
                    }
                    ServerError.INVALID_REQUEST -> {
                        persist { it.copy(pendingGeneration = null, pendingSinceMillis = null) }
                        val refused = result.refusedName
                        val refusedIndex = refused?.index ?: -1
                        when (refused?.list) {
                            RefusedList.ALLERGEN -> {
                                // Never dropped: a recipe written without it could be unsafe.
                                val allergen = request.allergens.getOrNull(refusedIndex)
                                if (allergen != null) refusedAllergens += allergen.lowercase()
                                finish(interactive, allergen?.let { RecipeEvent.AllergenNotSent(it) } ?: RecipeEvent.ServerFailedLater)
                                return Sent.SETTLED
                            }
                            RefusedList.INGREDIENT -> {
                                val ingredient = request.ingredients.getOrNull(refusedIndex)
                                if (ingredient == null) {
                                    finish(interactive, RecipeEvent.ServerFailedLater)
                                    return Sent.SETTLED
                                }
                                val refusedKey = ingredient.name.lowercase()
                                refusedIngredients += refusedKey
                                // Every row of that name: another carton of the same milk would be
                                // refused just the same.
                                val rest = request.ingredients.filterNot { it.name.lowercase() == refusedKey }
                                // Once, and only while the person waits: repeated refusals lock the
                                // account for the day, so this never loops.
                                if (!interactive || retried || rest.isEmpty()) {
                                    finish(interactive, RecipeEvent.IngredientNotSent(ingredient.name))
                                    return Sent.SETTLED
                                }
                                // Other inputs: a new id (REQUEST_ID_REUSED otherwise).
                                val again = request.copy(requestId = newRequestId(), ingredients = rest)
                                persist { it.copy(pendingGeneration = again, pendingSinceMillis = nowMillis()) }
                                askedHere(request)?.let { askedThisRun = again.requestId to it }
                                return send(again, interactive, start = true, leftOut = leftOut + ingredient.name, retried = true)
                            }
                            null -> {
                                // The multi-choice config sent to a server that was rolled back
                                // to one that doesn't read it: the balance's capability flags
                                // are asked again, so Try again sends the legacy values. Likewise
                                // Danish to a server that doesn't write it: the next try is held.
                                // A menu's days, or one course a day, to a server rolled back to one
                                // that writes only 3-day menus of 2 or 3: the flag goes at once, so
                                // the next try is a 3-day menu, and is asked for again.
                                // A taste profile likewise: the flag goes, so the next try is
                                // sent without it.
                                val menuSet = request.days != null || request.courses == 1
                                if (menuSet) persist { it.copy(serverTakesMenuDays = false) }
                                if (request.taste != null) persist { it.copy(serverTakesTaste = false) }
                                // Staples likewise: the next try goes without them.
                                if (request.staples != null) persist { it.copy(serverTakesStaples = false) }
                                // Pictures likewise: hidden until a reply says acceptsRecipeImage again.
                                if (request.image != null) persist { it.copy(serverTakesRecipeImage = false) }
                                // A wish likewise: "Describe what you want" offers no server route
                                // until a reply says acceptsWish again. A wish with no items clears
                                // only acceptsWishWithoutItems: one with items still goes.
                                if (request.wish != null) {
                                    if (request.ingredients.isEmpty()) {
                                        persist { it.copy(serverTakesWishWithoutItems = false) }
                                    } else {
                                        persist { it.copy(serverTakesWish = false) }
                                    }
                                }
                                if (request.config.isMultiChoice || request.config.language == DANISH || menuSet || request.taste != null || request.staples != null || request.image != null || request.wish != null) refreshBalance()
                                finish(interactive, RecipeEvent.ServerFailed)
                                return Sent.SETTLED
                            }
                        }
                    }
                    else -> {
                        // On a first send: the per-minute limit, a reason this app doesn't know
                        // yet. Refused before anything was held; asking again at once won't help.
                        persist { it.copy(pendingGeneration = null) }
                        val event = if (result.error == ServerError.RATE_LIMITED) RecipeEvent.ServerRateLimited else RecipeEvent.ServerFailedLater
                        finish(interactive, event)
                        return Sent.SETTLED
                    }
                }
            }
        }
    }

    /**
     * One call for [request]: `generateRecipe` to [start] it (a fresh limited-use App Check
     * token, which is a Play Integrity request), `getGeneration` for everything after, so polls
     * and recoveries spend none. Falls back to `generateRecipe`, same id and inputs, when the
     * server never got the request or predates `getGeneration`. Unless [wanted] a request the
     * server never got isn't sent, and one it can't be asked about stays held, as with no connection.
     * Whatever asks for it, nothing is sent whose allergens no longer stand ([allergensStand]), or for
     * another account than [sentFor].
     */
    private suspend fun ask(request: GenerateRequest, sentFor: String?, start: Boolean, wanted: suspend () -> Boolean, onFresh: (Boolean) -> Unit): ServerResult<GenerateReply> {
        val mayStart: suspend () -> Boolean = { wanted() && allergensStand(request) && !accountLeft(sentFor) }
        if (start) {
            if (allergensStand(request) && !accountLeft(sentFor)) return sending(request.requestId, null) { backend.generate(request) }
            onFresh(false)
        }
        if (getGenerationMissing && mayStart()) return sending(request.requestId, sentAt(request.requestId)) { backend.generate(request) }
        val polled = backend.getGeneration(request.requestId)
        if (polled is ServerResult.Err) {
            when (polled.error) {
                ServerError.UNKNOWN_REQUEST -> {
                    if (!mayStart()) return polled
                    // The server never got it: this send starts it, and may be refused as one.
                    return sendAgain(request.requestId, onFresh) { backend.generate(request) }
                }
                ServerError.CALLABLE_MISSING -> {
                    if (!mayStart()) return ServerResult.Err(ServerError.OFFLINE)
                    getGenerationMissing = true
                    return sending(request.requestId, sentAt(request.requestId)) { backend.generate(request) }
                }
                else -> Unit
            }
        }
        return polled
    }

    /** Asked at the moment of sending. The list in Settings is known only once the pantry has loaded. */
    private suspend fun allergensStand(request: GenerateRequest): Boolean {
        val now = state.first { !it.isLoading }.allergens
        return allergensStand(request.allergens, now, snapshot.allergenConsent)
    }

    private fun finish(interactive: Boolean, event: RecipeEvent?, issue: ServerIssue? = null) {
        state.update { current ->
            val paid = current.paid.let { paid ->
                val withIssue = when {
                    issue == ServerIssue.PAUSED -> paid.copy(issue = ServerIssue.PAUSED)
                    issue != null && interactive && paid.issue == null -> paid.copy(issue = issue)
                    else -> paid
                }
                if (interactive) withIssue.copy(writing = null, serverBusy = false) else withIssue
            }
            current.copy(paid = paid, event = if (interactive && event != null) event else current.event)
        }
    }

    private suspend fun savedFrom(request: GenerateRequest, reply: GenerateReply): SavedRecipe? {
        val created = nowMillis()
        // The past-date warning comes from what was sent and its dates on the day it was asked
        // for, never from the model's text.
        val asked = runCatching { LocalDate.parse(request.today) }.getOrElse { today() }
        val tickedPast = pastDateOf(request.ingredients, asked)
        val optional = request.optionalIngredients.orEmpty()
        // Which of the person's staples an ingredient is, from its index into what was sent.
        val staples = request.staples.orEmpty()
        return when (request.kind) {
            // `fromPantry` is the server's (it checks the model's claim against what was sent); the
            // phone's own matching is only for recipes the phone wrote (parseRecipeReply).
            // The warning names exactly the past-date items the dish uses, by the ingredients'
            // item indices; an answer without them (an older server) names every ticked one.
            WireKind.RECIPE -> reply.recipe?.withoutLocalFields()?.let { recipe ->
                val past = if (recipe.hasItemIndices) recipe.pastDateByIndex(request.ingredients, optional, asked) else tickedPast
                val id = newSavedId()
                // The pictures go to their folder before the row exists, so the row never names one
                // that isn't there; only for a request that asked for them.
                val kept = request.image?.let { _ ->
                    reply.pictures?.takeUnless { it.isEmpty }?.let { pictures ->
                        try {
                            pictureStore.save(id, pictures, recipe.steps.size)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            SavedPictures()
                        }
                    }
                } ?: SavedPictures()
                pictureNoticeOf(request.image, purchasesBlockedOf(reply.imageFailed), purchasesBlockedOf(reply.stepImagesFailed), kept.dish != null)
                    ?.let { onPictureNotice(id, it) }
                SavedRecipe.of(
                    id,
                    recipe.copy(source = RecipeSource.SERVER, pastDate = past, requestId = request.requestId, picture = kept.dish, stepPictures = kept.steps)
                        .withStapleNames(staples),
                    created
                )
            }
            WireKind.MENU -> reply.menu?.takeIf { it.days.isNotEmpty() }?.let { menu ->
                val plain = Menu(
                    menu.days.map { day ->
                        // A menu's dishes have no meal: the menu is its own tab in Saved recipes.
                        day.copy(courses = day.courses.map { it.copy(recipe = it.recipe.withoutLocalFields().copy(source = RecipeSource.SERVER, meal = null)) })
                    },
                    requestId = request.requestId
                )
                val serverMenu = plain.withPastDateByIndex(request.ingredients, optional, asked)
                    ?: plain.withPastDate(tickedPast, pastDateOf(optional, asked))
                SavedRecipe.of(newSavedId(), menuSavedTitle(serverMenu.days.size), serverMenu.withStapleNames(staples), created)
            }
        }
    }

    private companion object {
        /** The pack the sheet selects first, as the design has it. */
        const val DEFAULT_PACK = "recipes_50"

        /** How long opening the sign-in sheet waits for the offer to be asked again. */
        const val WELCOME_SHEET_WAIT_MILLIS = 4_000L
    }
}
