package com.foodtracker.recipe

import com.foodtracker.model.AppSettings
import com.foodtracker.model.ExpiryStatus
import com.foodtracker.model.PantryItem
import com.foodtracker.viewmodel.PantryRow
import com.foodtracker.viewmodel.PantryUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Most tests send allergens: the person agreed to that long ago. */
private val agreed = AllergenConsentRecord(agreed = true, atMillis = 0, version = ALLERGEN_CONSENT_VERSION)

private class PaidConfigRepository : RecipeConfigRepository {
    var stored = RecipeConfig()
    var storedOptions = RecipeOptions()
    override fun get(): RecipeConfig = stored
    override fun save(config: RecipeConfig) {
        stored = config
    }
    override fun getOptions(): RecipeOptions = storedOptions
    override fun saveOptions(options: RecipeOptions) {
        storedOptions = options
    }
    var storedTaste = TasteProfile()
    override fun getTaste(): TasteProfile = storedTaste
    override fun saveTaste(taste: TasteProfile) {
        storedTaste = taste
    }
    val storedQuizzes = mutableMapOf<String, String>()
    override fun getTasteQuiz(language: String): String? = storedQuizzes[language]
    override fun saveTasteQuiz(language: String, json: String) {
        storedQuizzes[language] = json
    }
    var storedSeen: List<String> = emptyList()
    override fun getTasteSeen(): List<String> = storedSeen
    override fun saveTasteSeen(seen: List<String>) {
        storedSeen = seen
    }
}

private class PaidSavedRepository : SavedRecipeRepository {
    val rows = MutableStateFlow<List<SavedRecipe>>(emptyList())
    override fun getAllFlow(): Flow<List<SavedRecipe>> = rows.map { list -> list.sortedByDescending { it.createdAtEpochMillis } }
    override suspend fun save(recipe: SavedRecipe) {
        rows.value = rows.value.filterNot { it.id == recipe.id } + recipe
    }
    override suspend fun delete(id: String) {
        rows.value = rows.value.filterNot { it.id == id }
    }
    override suspend fun setFavorite(id: String, favorite: Boolean) {
        rows.value = rows.value.map { if (it.id == id) it.copy(favorite = favorite) else it }
    }
    override suspend fun clearAll() {
        rows.value = emptyList()
    }
}

private object NoModel : OnDeviceRecipeModel {
    override suspend fun availability(): OnDeviceAvailability = OnDeviceAvailability.UNSUPPORTED
    override fun supportsLanguage(languageCode: String): Boolean = false
    override suspend fun download(): Boolean = false
    override suspend fun generate(prompt: String): String = error("not here")
}

/** The server, answering from queues; an empty queue repeats the last answer. */
private class FakeBackend(var available: Boolean = true) : RecipeBackend {
    override val isAvailable: Boolean get() = available
    val generated = mutableListOf<GenerateRequest>()
    val generateReplies = ArrayDeque<ServerResult<GenerateReply>>()
    var generateGate: CompletableDeferred<Unit>? = null
    val verified = mutableListOf<String>()
    val verifyReplies = ArrayDeque<ServerResult<VerifyReply>>()
    var balance: ServerResult<Int> = ServerResult.Ok(0)
    var balanceCosts: RecipeCosts? = null
    var balanceBlocked = false
    /** Whether getBalance says the server reads optional items. */
    var balanceOptional = false
    /** Whether getBalance says the server reads the multi-choice config. */
    var balanceMultiChoice = false
    var balanceDanish = false
    var balanceMenuDays = false
    var balanceTaste = false
    var balanceTasteVersion: String? = null
    var balanceStaples = false
    var balanceImage = false
    var balanceReports = false
    var balanceWish = false
    var balanceWishWithoutItems = false
    var balanceGrocery = false
    var balanceGroceryChains: List<String>? = null
    var balanceImport = false
    var balanceMaxImport: Int? = null
    val imported = mutableListOf<ImportRequest>()
    val importReplies = ArrayDeque<ServerResult<GenerateReply>>()
    val reports = mutableListOf<RecipeReport>()
    val reportReplies = ArrayDeque<ServerResult<Unit>>()
    val tasteQuizReplies = ArrayDeque<ServerResult<kotlinx.serialization.json.JsonElement>>()
    val tasteQuizAsked = mutableListOf<String>()
    var balanceCalls = 0
    val deleteReplies = ArrayDeque<ServerResult<DeleteReply>>()
    var deleteCalls = 0
    var attestation = Attestation.OK
    var attests = 0
    var welcomeOffer: ServerResult<Int> = ServerResult.Err(ServerError.CALLABLE_MISSING)
    var welcomeCalls = 0

    override suspend fun getWelcomeOffer(): ServerResult<Int> {
        welcomeCalls++
        return welcomeOffer
    }

    /** Null: a server that predates getGeneration. */
    var polls: ArrayDeque<ServerResult<GenerateReply>>? = null
    val polled = mutableListOf<String>()

    /** Holds the answers of `getGeneration` back until it completes. */
    var pollGate: CompletableDeferred<Unit>? = null

    override suspend fun getGeneration(requestId: String): ServerResult<GenerateReply> {
        val replies = polls ?: return ServerResult.Err(ServerError.CALLABLE_MISSING)
        polled += requestId
        pollGate?.await()
        return replies.removeFirst()
    }

    override suspend fun attest(): Attestation {
        attests++
        return attestation
    }

    override suspend fun generate(request: GenerateRequest): ServerResult<GenerateReply> {
        generated += request
        generateGate?.await()
        return generateReplies.removeFirst()
    }
    override suspend fun verifyPurchase(purchaseToken: String): ServerResult<VerifyReply> {
        verified += purchaseToken
        return verifyReplies.removeFirst()
    }
    override suspend fun getBalance(): ServerResult<BalanceReply> {
        balanceCalls++
        return when (val current = balance) {
            is ServerResult.Ok -> ServerResult.Ok(BalanceReply(current.value, balanceCosts, balanceBlocked, balanceOptional, balanceMultiChoice, balanceDanish, balanceMenuDays, balanceTaste, balanceTasteVersion, acceptsStaples = balanceStaples, acceptsRecipeImage = balanceImage, acceptsReports = balanceReports, acceptsWish = balanceWish, acceptsRecipeImport = balanceImport, maxImportImages = balanceMaxImport, acceptsWishWithoutItems = balanceWishWithoutItems, acceptsGroceryCatalog = balanceGrocery, groceryChains = balanceGroceryChains))
            is ServerResult.Err -> current
        }
    }
    override suspend fun getTasteQuiz(language: String): ServerResult<kotlinx.serialization.json.JsonElement> {
        tasteQuizAsked += language
        return tasteQuizReplies.removeFirstOrNull() ?: ServerResult.Err(ServerError.OFFLINE)
    }
    override suspend fun deleteAccount(): ServerResult<DeleteReply> {
        deleteCalls++
        return deleteReplies.removeFirst()
    }
    override suspend fun reportRecipe(report: RecipeReport): ServerResult<Unit> {
        reports += report
        return reportReplies.removeFirstOrNull() ?: ServerResult.Ok(Unit)
    }
    override suspend fun importRecipe(request: ImportRequest): ServerResult<GenerateReply> {
        imported += request
        return importReplies.removeFirst()
    }
}

/** The import's photos in memory, as the files would be. */
private class FakeImportPhotoStore : ImportPhotoStore {
    val tray = mutableMapOf<String, ByteArray>()
    val staged = mutableMapOf<String, List<ByteArray>>()
    val thumbnails = mutableListOf<String>()
    val discarded = mutableListOf<String>()
    override suspend fun read(photoId: String): ByteArray? = tray[photoId]
    override suspend fun stage(requestId: String, photos: List<ByteArray>): Boolean {
        staged[requestId] = photos
        return true
    }
    /** What a read of the staged photos waits for once it has them; null for nothing. */
    var onStaged: () -> CompletableDeferred<Unit>? = { null }
    override suspend fun staged(requestId: String): List<ByteArray>? = staged[requestId].also { onStaged()?.await() }
    /** What dropping the staged photos waits for; null for nothing. */
    var unstageGate: CompletableDeferred<Unit>? = null
    override suspend fun unstage(requestId: String) {
        unstageGate?.await()
        staged.remove(requestId)
    }
    override suspend fun thumbnail(savedId: String, jpeg: ByteArray): RecipePicture? {
        thumbnails += savedId
        return RecipePicture(IMPORT_THUMBNAIL_FILE, 256, 256)
    }
    override suspend fun discard(photoIds: Collection<String>) {
        discarded += photoIds
        photoIds.forEach(tray::remove)
    }
    override suspend fun sweep(keepPhotos: Set<String>, keepRequests: Set<String>) = Unit
}

/** Keeps what it is given in memory, as the files would be. */
private class FakePictureStore : RecipePictureStore {
    val kept = mutableMapOf<String, SavedPictures>()
    var sweptWith: Set<String>? = null
    var fails = false
    override suspend fun save(savedId: String, pictures: ReplyPictures, steps: Int): SavedPictures {
        if (fails) throw IllegalStateException("disk full")
        val saved = SavedPictures(
            pictures.dish?.let { RecipePicture(RECIPE_PICTURE_DISH, it.width, it.height) },
            pictures.forSteps(steps).map { RecipeStepPicture(it.step, RecipePicture(recipeStepPictureFile(it.step), it.picture.width, it.picture.height)) }
        )
        kept[savedId] = saved
        return saved
    }
    override suspend fun sweep(keep: Set<String>) {
        sweptWith = keep
    }
}

private class FakeStore : RecipeStore {
    override val isSupported: Boolean = true
    override val updates = MutableSharedFlow<StoreUpdate>(extraBufferCapacity = 8)
    var packs: List<StorePack>? = listOf(
        StorePack("recipes_10", 10, "£1.99", 1_990_000, "GBP"),
        StorePack("recipes_50", 50, "£7.99", 7_990_000, "GBP"),
        StorePack("recipes_100", 100, "£12.99", 12_990_000, "GBP")
    )
    var held: List<StorePurchase>? = emptyList()
    val bought = mutableListOf<String>()
    var opens = true
    override suspend fun packs(): List<StorePack>? = packs
    override suspend fun buy(productId: String): Boolean {
        bought += productId
        return opens
    }
    override suspend fun purchases(): List<StorePurchase>? = held
}

private class FakeMerge(override val accountBalance: Int?) : PendingMerge

private class FakeAccount(
    kind: AccountKind = AccountKind.NONE,
    carried: Set<SignInProvider> = if (kind == AccountKind.SIGNED_IN) setOf(SignInProvider.GOOGLE) else emptySet()
) : RecipeAccount {
    val mutableState = MutableStateFlow(AccountState(kind, carried, purchaseKey = if (kind == AccountKind.NONE) null else "key-$kind"))
    override val state: StateFlow<AccountState> = mutableState
    /** As on Android: Google only, never Apple. */
    override val providers: Set<SignInProvider> = setOf(SignInProvider.GOOGLE)
    var anonymousCreated = 0
    var canCreate = true
    val signInResults = ArrayDeque<SignInResult>()
    var mergeResult: ServerResult<MergeReply> = ServerResult.Ok(MergeReply(0))

    /** Answers before [mergeResult], one per call. */
    val mergeQueue = ArrayDeque<ServerResult<MergeReply>>()
    var merged = 0
    var cancelledMerges = 0
    var freshSignInNeeded = false
    var reauthResults = ArrayDeque<Boolean>()
    var reauths = 0
    /** The sign-ins asked for, in order. */
    val signIns = mutableListOf<SignInProvider>()
    var signOuts = 0

    override suspend fun ensureUser(): Boolean {
        if (mutableState.value.kind != AccountKind.NONE) return true
        if (!canCreate) return false
        anonymousCreated++
        mutableState.value = AccountState(AccountKind.ANONYMOUS, purchaseKey = "key-anon-$anonymousCreated")
        return true
    }
    override suspend fun signIn(provider: SignInProvider): SignInResult {
        signIns += provider
        val result = signInResults.removeFirst()
        if (result == SignInResult.SignedIn) {
            mutableState.value = AccountState(AccountKind.SIGNED_IN, mutableState.value.providers + provider, "a@b.c", "key-signed-in")
        }
        return result
    }
    override suspend fun completeMerge(merge: PendingMerge): ServerResult<MergeReply> {
        merged++
        val result = mergeQueue.removeFirstOrNull() ?: mergeResult
        if (result is ServerResult.Ok) mutableState.value = AccountState(AccountKind.SIGNED_IN, setOf(SignInProvider.GOOGLE), purchaseKey = "key-merged")
        return result
    }
    override suspend fun cancelMerge(merge: PendingMerge) {
        cancelledMerges++
    }
    override fun needsFreshSignIn(): Boolean = freshSignInNeeded
    override suspend fun reauthenticateForDeletion(): Boolean {
        reauths++
        return reauthResults.removeFirst()
    }
    override suspend fun signOut() {
        signOuts++
        mutableState.value = AccountState()
    }
}

private val sampleRecipe = Recipe(title = "Spinach toast", minutes = 10, steps = listOf("Toast."))

private fun done(balance: Int, recipe: Recipe? = sampleRecipe, menu: Menu? = null, acceptsOptional: Boolean = false) =
    ServerResult.Ok(
        GenerateReply(
            GenerateStatus.DONE,
            recipe = recipe,
            menu = menu,
            balance = balance,
            charged = true,
            acceptsOptionalIngredients = if (acceptsOptional) JsonPrimitive(true) else null
        )
    )

private fun sampleMenu(courses: Int): Menu = Menu(
    (0 until 3).map { day ->
        MenuDay(
            date = LocalDate(2026, 11, 4 + day),
            uses = listOf("bread"),
            courses = MenuCourseKind.entries.take(courses).map { MenuCourse(it, sampleRecipe.copy(title = "Dish $day $it")) }
        )
    }
)

@OptIn(ExperimentalCoroutinesApi::class)
class RecipePaidTest {

    private val today = LocalDate(2026, 11, 4)

    private fun row(id: String, days: Int, name: String = id.replaceFirstChar { it.uppercase() }): PantryRow {
        val item = PantryItem(
            id = id,
            name = name,
            expiryDate = LocalDate.fromEpochDays(today.toEpochDays() + days),
            addedDate = today,
            quantity = 2
        )
        return PantryRow(item, days, ExpiryStatus.compute(days, 3), null, id)
    }

    private val pantry = MutableStateFlow(
        PantryUiState(
            isLoading = false,
            allRows = listOf(row("bread", -1), row("spinach", 0), row("yoghurt", 1, "Greek yoghurt (2%)"), row("milk", 2)),
            settings = AppSettings(allergens = setOf("peanuts"))
        )
    )
    private val backend = FakeBackend()
    private val store = FakeStore()
    private var account = FakeAccount()
    private val saved = PaidSavedRepository()
    private val configRepository = PaidConfigRepository()
    private val pictureStore = FakePictureStore()
    private val importStore = FakeImportPhotoStore()
    private var paidRepository = InMemoryRecipePaidRepository(RecipePaidSnapshot(allergenConsent = agreed))
    private var now = 1_000_000L
    private var nextRequest = 0
    private var nextSaved = 0
    private var polls = 0

    /** Every wait the paid route asked for, in milliseconds. */
    private val waits = mutableListOf<Long>()

    /** Called at each wait, before the clock moves on. */
    private var onWait: (RecipeStateHolder?) -> Unit = {}
    private var current: RecipeStateHolder? = null

    /** On the writing screen, as the person is when they ask for something. */
    private fun TestScope.holder() = makeHolder().also { current = it; it.setOnScreen(true) }

    private fun TestScope.makeHolder() = RecipeStateHolder(
        pantry = pantry,
        onDeviceModel = NoModel,
        savedRecipeRepository = saved,
        configRepository = configRepository,
        backend = backend,
        store = store,
        account = account,
        paidRepository = paidRepository,
        coroutineScope = backgroundScope,
        nowMillis = { now },
        newId = { "saved${nextSaved++}" },
        newRequestId = { "req${nextRequest++}" },
        today = { today },
        pictureStore = pictureStore,
        importPhotos = importStore,
        pollDelay = { millis ->
            polls++
            waits += millis
            onWait(current)
            now += millis
        }
    )

    private fun runUnconfined(block: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { block() }

    private fun withBalance(balance: Int, kind: AccountKind = AccountKind.ANONYMOUS) {
        account = FakeAccount(kind)
        paidRepository = InMemoryRecipePaidRepository(RecipePaidSnapshot(allergenConsent = agreed, balance = balance))
        backend.balance = ServerResult.Ok(balance)
    }

    // --- Availability ----------------------------------------------------------------------

    @Test
    fun aBuildThatCantAttestHidesThePaidRouteAndNeverCallsAnything() = runUnconfined {
        backend.available = false
        val holder = holder()
        holder.refresh()
        holder.openPacks()
        holder.setMode(RecipeMode.MENU)

        val state = holder.uiState.value
        assertFalse(state.paidRouteAvailable)
        assertNull(state.paid.sheet)
        assertEquals(RecipeMode.RECIPE, state.mode, "no menu without the server")
        assertEquals(0, backend.balanceCalls)
        assertEquals(0, account.anonymousCreated)
    }

    @Test
    fun nobodyIsCreatedOrCalledBeforeAPurchaseStarts() = runUnconfined {
        val holder = holder()
        holder.refresh()
        holder.onAppResume()

        assertTrue(holder.uiState.value.paidRouteAvailable)
        assertEquals(0, account.anonymousCreated)
        assertEquals(0, backend.balanceCalls)
        assertTrue(backend.verified.isEmpty())
        assertNull(holder.uiState.value.paid.balance)
    }

    // --- Buying ------------------------------------------------------------------------------

    @Test
    fun theFirstPurchaseAsksWhereRecipesLiveThenGoesToTheStoreWithoutAnAccount() = runUnconfined {
        val holder = holder()
        holder.openPacks()
        val packs = assertIs<BuySheet.Packs>(holder.uiState.value.paid.sheet)
        assertEquals("recipes_50", packs.selected, "the middle pack is chosen first")
        holder.selectPack("recipes_10")
        holder.continuePurchase()
        assertIs<BuySheet.Choice>(holder.uiState.value.paid.sheet)
        assertEquals(0, account.anonymousCreated, "the choice comes before anyone exists")

        holder.buyWithoutAccount()
        assertEquals(1, account.anonymousCreated)
        assertEquals(listOf("recipes_10"), store.bought)
        assertTrue(assertIs<BuySheet.Packs>(holder.uiState.value.paid.sheet).purchasing)
    }

    @Test
    fun laterPurchasesGoStraightToTheStore() = runUnconfined {
        withBalance(2)
        val holder = holder()
        holder.openPacks()
        holder.continuePurchase()
        assertEquals(listOf("recipes_50"), store.bought)
    }

    @Test
    fun buyingInAnAccountSignsInFirstAndAFailedSignInStaysOnTheChoice() = runUnconfined {
        val holder = holder()
        holder.openPacks()
        holder.continuePurchase()
        account.signInResults += SignInResult.Failed
        holder.buyWithAccount(SignInProvider.GOOGLE)
        assertEquals(PaidEvent.SignInFailed, holder.uiState.value.paid.event)
        assertIs<BuySheet.Choice>(holder.uiState.value.paid.sheet)
        assertTrue(store.bought.isEmpty())

        backend.balance = ServerResult.Ok(38)
        account.signInResults += SignInResult.SignedIn
        holder.buyWithAccount(SignInProvider.GOOGLE)
        assertEquals(listOf("recipes_50"), store.bought)
        assertEquals(38, holder.uiState.value.paid.balance, "the account's own count shows")
    }

    @Test
    fun aStoreThatCantBeReachedShowsInTheSheet() = runUnconfined {
        val holder = holder()
        store.packs = null
        holder.openPacks()
        assertEquals(BuySheet.StoreUnavailable, holder.uiState.value.paid.sheet)
    }

    @Test
    fun aStoreThatSellsThisBuildNothingHidesTheRouteWhenNothingIsHeld() = runUnconfined {
        store.packs = emptyList()
        val holder = holder()
        holder.openPacks()
        holder.setMode(RecipeMode.MENU)

        val state = holder.uiState.value
        assertFalse(state.paidRouteAvailable, "a debug build Play has no products for keeps the free routes only")
        assertFalse(state.paid.canBuy)
        assertNull(state.paid.sheet)
        assertEquals(RecipeMode.RECIPE, state.mode)
        assertEquals(0, account.anonymousCreated)
    }

    @Test
    fun recipesHeldStayUsableWithoutBuyWhenTheStoreSellsNothing() = runUnconfined {
        withBalance(5)
        store.packs = emptyList()
        val holder = holder()

        val paid = holder.uiState.value.paid
        assertTrue(paid.available)
        assertEquals(false, paid.packsOffered)
        assertFalse(paid.canBuy, "no Buy that leads nowhere")
        assertTrue(holder.uiState.value.canGenerateOnServer)
    }

    @Test
    fun buyWaitsForTheStoreToAnswerAndIsAskedAgainOnALaterResume() = runUnconfined {
        store.packs = null
        val holder = holder()
        assertFalse(holder.uiState.value.paidRouteAvailable, "nothing held and no packs known: nothing to show yet")
        assertFalse(holder.uiState.value.paid.canBuy, "unknown packs: no Buy yet")

        store.packs = listOf(StorePack("recipes_10", 10, "£1.99", 1_990_000, "GBP"))
        now += 10_000
        holder.onAppResume()
        assertTrue(holder.uiState.value.paidRouteAvailable)
        assertTrue(holder.uiState.value.paid.canBuy)
    }

    @Test
    fun recipesHeldStayOnScreenWhileTheStoreCantBeReached() = runUnconfined {
        withBalance(4)
        store.packs = null
        val holder = holder()

        assertTrue(holder.uiState.value.paidRouteAvailable)
        assertEquals(4, holder.uiState.value.paid.balance)
        assertFalse(holder.uiState.value.paid.canBuy)
    }

    @Test
    fun aPurchaseAppCheckRefusesIsSaidAsItIsAndTheThirdInARowHidesTheRoute() = runUnconfined {
        backend.attestation = Attestation.FAILED
        val holder = holder()
        repeat(2) { attempt ->
            holder.openPacks()
            holder.continuePurchase()
            val state = holder.uiState.value
            assertTrue(state.paidRouteAvailable, "refusal ${attempt + 1}: the route stays")
            // Said as it is, not as a store or connection problem.
            assertEquals(BuySheet.NotAvailableHere, state.paid.sheet)
            holder.dismissPacks()
            assertNull(holder.uiState.value.paid.sheet)
        }
        holder.openPacks()
        holder.continuePurchase()

        val state = holder.uiState.value
        assertEquals(3, backend.attests)
        assertFalse(state.paidRouteAvailable, "the third in a row hides it")
        assertEquals(BuySheet.NotAvailableHere, state.paid.sheet)
        assertEquals(0, account.anonymousCreated)
        assertTrue(store.bought.isEmpty())
        holder.dismissPacks()
        assertNull(holder.uiState.value.paid.sheet)
    }

    @Test
    fun anAttestationThatCouldNotBeAskedLetsThePurchaseGoOn() = runUnconfined {
        withBalance(0)
        backend.attestation = Attestation.UNKNOWN
        val holder = holder()
        holder.openPacks()
        holder.continuePurchase()

        assertTrue(holder.uiState.value.paidRouteAvailable)
        assertEquals(listOf("recipes_50"), store.bought)
    }

    @Test
    fun aGrantedPurchaseAddsTheServersCountAndClosesTheSheet() = runUnconfined {
        withBalance(0)
        val holder = holder()
        holder.openPacks()
        holder.continuePurchase()
        backend.verifyReplies += ServerResult.Ok(VerifyReply(VerifyStatus.GRANTED, 50))
        store.updates.emit(StoreUpdate.Purchases(listOf(StorePurchase("tok", listOf("recipes_50"), 1, pending = false))))

        val paid = holder.uiState.value.paid
        assertEquals(listOf("tok"), backend.verified)
        assertEquals(50, paid.balance)
        assertEquals(PaidEvent.RecipesAdded(50), paid.event)
        assertNull(paid.sheet)
        assertEquals(0, paid.unconfirmedRecipes)
        assertTrue(paidRepository.get().unverified.isEmpty())
    }

    @Test
    fun aPurchaseTheServerCantConfirmYetIsKeptAcrossARestartAndSentAgain() = runUnconfined {
        withBalance(0)
        val first = holder()
        backend.verifyReplies += ServerResult.Ok(VerifyReply(VerifyStatus.RETRY, 0))
        store.updates.emit(StoreUpdate.Purchases(listOf(StorePurchase("tok", listOf("recipes_50"), 1, pending = false))))
        assertEquals(50, first.uiState.value.paid.unconfirmedRecipes)
        assertFalse(first.uiState.value.paid.canBuy, "no second purchase while one is unconfirmed")

        // The server unreachable at the next launch: still shown, still kept.
        backend.verifyReplies += ServerResult.Err(ServerError.OFFLINE)
        val second = holder()
        assertEquals(50, second.uiState.value.paid.unconfirmedRecipes, "shown straight away after a restart")
        // Sent again at launch: the new holder resumes as it starts.
        assertEquals(50, second.uiState.value.paid.unconfirmedRecipes)

        backend.verifyReplies += ServerResult.Ok(VerifyReply(VerifyStatus.ALREADY_GRANTED, 50))
        second.retryPurchases()
        assertEquals(listOf("tok", "tok", "tok"), backend.verified, "the same token every time")
        assertEquals(0, second.uiState.value.paid.unconfirmedRecipes)
        assertEquals(50, second.uiState.value.paid.balance)
        assertTrue(second.uiState.value.paid.canBuy)
    }

    @Test
    fun aRejectedPurchaseIsDroppedAndExplained() = runUnconfined {
        withBalance(0)
        val holder = holder()
        backend.verifyReplies += ServerResult.Ok(VerifyReply(VerifyStatus.REJECTED_PERMANENT, 0))
        store.updates.emit(StoreUpdate.Purchases(listOf(StorePurchase("refunded", listOf("recipes_10"), 1, pending = false))))

        assertTrue(holder.uiState.value.paid.purchaseRejected)
        assertEquals(0, holder.uiState.value.paid.unconfirmedRecipes)
        holder.dismissRejectedPurchase()
        assertFalse(holder.uiState.value.paid.purchaseRejected)
    }

    @Test
    fun aPendingPaymentIsNeverSentAndHidesBuyingUntilItClears() = runUnconfined {
        withBalance(0)
        val holder = holder()
        holder.openPacks()
        holder.continuePurchase()
        store.updates.emit(StoreUpdate.Purchases(listOf(StorePurchase("wait", listOf("recipes_10"), 1, pending = true))))

        assertTrue(holder.uiState.value.paid.paymentPending)
        assertNull(holder.uiState.value.paid.sheet)
        assertTrue(backend.verified.isEmpty())
        assertFalse(holder.uiState.value.paid.canBuy)

        backend.verifyReplies += ServerResult.Ok(VerifyReply(VerifyStatus.GRANTED, 10))
        store.updates.emit(StoreUpdate.Purchases(listOf(StorePurchase("wait", listOf("recipes_10"), 1, pending = false))))
        assertFalse(holder.uiState.value.paid.paymentPending)
        assertEquals(10, holder.uiState.value.paid.balance)
    }

    @Test
    fun aHeldPurchaseFoundAtLaunchIsSentEvenWithoutAUser() = runUnconfined {
        store.held = listOf(StorePurchase("old", listOf("recipes_100"), 2, pending = false))
        backend.verifyReplies += ServerResult.Ok(VerifyReply(VerifyStatus.GRANTED, 200))
        backend.balance = ServerResult.Ok(200)
        val holder = holder()
        // The launch itself resubmits it.

        assertEquals(1, account.anonymousCreated, "someone has to own what was paid for")
        assertEquals(200, holder.uiState.value.paid.balance)
        assertEquals(PaidEvent.RecipesAdded(200), holder.uiState.value.paid.event)
    }

    @Test
    fun cancellingInTheStoreGoesBackToThePacks() = runUnconfined {
        withBalance(1)
        val holder = holder()
        holder.openPacks()
        holder.continuePurchase()
        store.updates.emit(StoreUpdate.Cancelled)
        assertFalse(assertIs<BuySheet.Packs>(holder.uiState.value.paid.sheet).purchasing)
    }

    // --- Generating on the server --------------------------------------------------------------

    @Test
    fun aRecipeIsSentCleanedAndTheCountDropsOnlyWhenItArrives() = runUnconfined {
        withBalance(12)
        val holder = holder()
        val gate = CompletableDeferred<Unit>()
        backend.generateGate = gate
        backend.generateReplies += done(11)
        holder.generateOnServer()

        assertEquals(RecipeMode.RECIPE, holder.uiState.value.paid.writing)
        assertEquals(12, holder.uiState.value.paid.balance, "nothing drops while it is being written")
        val request = backend.generated.single()
        assertEquals(WireKind.RECIPE, request.kind)
        assertNull(request.courses)
        assertEquals(listOf("Bread", "Spinach", "Greek yoghurt 2%"), request.ingredients.map { it.name })
        assertEquals("2026-11-03", request.ingredients.first().expiresOn)
        assertEquals(2, request.ingredients.first().quantity)
        assertEquals(listOf("peanuts"), request.allergens)
        assertEquals("en", request.config.language, "the server needs a language code")
        assertEquals("2026-11-04", request.today)

        gate.complete(Unit)
        val state = holder.uiState.value
        assertEquals(11, state.paid.balance)
        assertNull(state.paid.writing)
        val event = assertIs<RecipeEvent.Written>(state.event)
        assertEquals(11, event.recipesLeft)
        assertEquals(RecipeSource.SERVER, saved.rows.value.single().recipe?.source)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun aLostConnectionKeepsTheRequestAndTryAgainReusesItsId() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()

        assertEquals(ServerIssue.OFFLINE, holder.uiState.value.paid.issue)
        assertEquals(5, holder.uiState.value.paid.balance)
        assertEquals("req0", paidRepository.get().pendingGeneration?.requestId)

        backend.generateReplies += ServerResult.Err(ServerError.INTERNAL)
        holder.retryServer()
        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)

        holder.consumeEvent()
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertEquals(listOf("req0", "req0", "req0"), backend.generated.map { it.requestId })
        assertEquals(4, holder.uiState.value.paid.balance)
        assertNull(holder.uiState.value.paid.issue)
    }

    @Test
    fun anUnansweredRequestIsAskedAboutAgainAfterARestartAndSavedIfItWasWritten() = runUnconfined {
        withBalance(5)
        val first = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        first.generateOnServer()

        backend.generateReplies += done(4)
        backend.balance = ServerResult.Ok(4)
        val second = holder()
        second.onAppResume()
        assertEquals(listOf("req0", "req0"), backend.generated.map { it.requestId })
        assertEquals(1, saved.rows.value.size, "paid for, so it is kept")
        assertEquals(4, second.uiState.value.paid.balance)
        assertNull(second.uiState.value.event, "a recovery in the background doesn't open anything")
        assertEquals(PaidEvent.EarlierSaved(menu = false), second.uiState.value.paid.event, "but says it arrived")
    }

    @Test
    fun tryAgainDuringABackgroundRecoveryDoesntSendTheSettledRequestAgain() = runUnconfined {
        withBalance(5)
        val first = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        first.generateOnServer()

        // The next launch asks about it in the background, and the answer takes a while.
        val gate = CompletableDeferred<Unit>()
        backend.generateGate = gate
        backend.generateReplies += done(4)
        backend.balance = ServerResult.Ok(4)
        val second = holder()
        second.retryServer()
        gate.complete(Unit)

        assertEquals(listOf("req0", "req0"), backend.generated.map { it.requestId }, "sent once at launch, not again by Try again")
        assertEquals(1, saved.rows.value.size)
        assertNull(second.uiState.value.paid.writing)
    }

    @Test
    fun aNewAskShowsTheHeldOneThatWasWrittenAndPaysOnce() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        holder.updateConfig { it.copy(servings = 4) }

        backend.polls!! += done(4)
        backend.generateReplies += done(3, sampleRecipe.copy(title = "Second"))
        holder.generateOnServer()
        assertEquals(listOf("req0"), backend.polled, "asked about, never sent again")
        assertEquals(listOf("req0"), backend.generated.map { it.requestId }, "one tap, one paid recipe")
        val row = saved.rows.value.single()
        val after = holder.uiState.value
        assertEquals(4, after.paid.balance)
        assertEquals(row.id, assertIs<RecipeEvent.Written>(after.event).savedId, "shown, not just saved")
        assertNull(after.paid.event)
        assertNull(after.paid.writing)
        assertEquals(0, after.unreadCount)
        assertEquals(setOf(row.id), after.beforeChanges, "with the line that it is from before the changes")
        assertEquals(4, after.config.servings, "what was changed stays")

        holder.pictureNoticeSeen(row.id)
        assertTrue(holder.uiState.value.beforeChanges.isEmpty(), "not again once it was left")
        holder.consumeEvent()
        holder.generateOnServer()
        assertEquals(2, backend.generated.size, "another tap asks for the changes")
        assertTrue(backend.generated[0].requestId != backend.generated[1].requestId)
        assertEquals(4, backend.generated.last().config.servings)
        assertEquals(3, holder.uiState.value.paid.balance)
        assertTrue(holder.uiState.value.beforeChanges.isEmpty())
    }

    @Test
    fun aHeldRequestOlderThanADayIsDropped() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        now += 25 * 60 * 60_000L
        holder.onAppResume()
        assertNull(paidRepository.get().pendingGeneration)
        assertEquals(1, backend.generated.size)
    }

    @Test
    fun inProgressIsPolledWithTheSameIdAndItsHeldBalanceIsNotShown() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4, charged = true))
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4, charged = true))
        backend.generateReplies += done(4)
        holder.generateOnServer()

        assertEquals(2, polls)
        assertEquals(listOf("req0", "req0", "req0"), backend.generated.map { it.requestId })
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
    }

    @Test
    fun aFailedGenerationNeedsANewIdAndSaysNothingWasTaken() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 5, charged = false))
        holder.generateOnServer()
        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
        assertNull(paidRepository.get().pendingGeneration)

        holder.consumeEvent()
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertEquals(listOf("req0", "req1"), backend.generated.map { it.requestId })
    }

    @Test
    fun aRefusalThatWasCountedSaysSo() = runUnconfined {
        withBalance(12)
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 11, charged = true))
        holder.generateOnServer()
        assertEquals(RecipeEvent.ServerRefused(1), holder.uiState.value.event)
        assertEquals(11, holder.uiState.value.paid.balance)
    }

    @Test
    fun aPausedServerHidesBuyingAndTheServerRouteForAWhile() = runUnconfined {
        withBalance(12)
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.GENERATION_DISABLED)
        holder.generateOnServer()

        val state = holder.uiState.value
        assertEquals(ServerIssue.PAUSED, state.paid.issue)
        assertFalse(state.paid.canBuy)
        assertFalse(state.canGenerateOnServer)
        assertEquals(12, state.paid.balance, "nothing was taken")
        assertNull(paidRepository.get().pendingGeneration)
        holder.generateOnServer()
        assertEquals(1, backend.generated.size, "not asked again while paused")

        now += 5 * 60_000L
        holder.onAppResume()
        assertNull(holder.uiState.value.paid.issue)
    }

    @Test
    fun tooFewRecipesOpensThePacksInsteadOfCalling() = runUnconfined {
        withBalance(0)
        val holder = holder()
        holder.generateOnServer()
        assertTrue(backend.generated.isEmpty())
        assertIs<BuySheet.Packs>(holder.uiState.value.paid.sheet)
    }

    @Test
    fun theServerSayingTooFewDropsTheRequestAndOpensThePacks() = runUnconfined {
        withBalance(3)
        val holder = holder()
        backend.balance = ServerResult.Ok(0)
        backend.generateReplies += ServerResult.Err(ServerError.INSUFFICIENT_CREDITS)
        holder.generateOnServer()
        assertEquals(0, holder.uiState.value.paid.balance)
        assertIs<BuySheet>(holder.uiState.value.paid.sheet)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun aMenuCostsWhatItsCoursesTakeAndIsSentWithThem() = runUnconfined {
        withBalance(4)
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        holder.setCourses(3)
        assertEquals(5, holder.uiState.value.serverCost)
        assertFalse(holder.uiState.value.canGenerateOnServer, "four left is not enough for three courses")
        holder.generateOnServer()
        assertTrue(backend.generated.isEmpty())
        holder.dismissPacks()
        holder.setCourses(2)
        assertEquals(4, holder.uiState.value.serverCost)
        assertTrue(holder.uiState.value.canGenerateOnServer, "but it is for two")
        holder.setMode(RecipeMode.RECIPE)
        assertEquals(1, holder.uiState.value.serverCost)

        backend.balance = ServerResult.Ok(9)
        paidRepository.save(RecipePaidSnapshot(allergenConsent = agreed, balance = 9))
        val rich = holder()
        rich.setMode(RecipeMode.MENU)
        rich.setCourses(2)
        backend.generateReplies += done(6, recipe = null, menu = sampleMenu(2))
        rich.generateOnServer()

        val request = backend.generated.single()
        assertEquals(WireKind.MENU, request.kind)
        assertEquals(2, request.courses)
        val menu = saved.rows.value.single()
        assertEquals(SavedRecipeKind.MENU, menu.kind)
        assertEquals(6, menu.dishCount)
        assertTrue(menu.menu!!.days.all { day -> day.courses.all { it.recipe.source == RecipeSource.SERVER } })
        assertEquals(6, rich.uiState.value.paid.balance)
    }

    @Test
    fun aRefusedMenuCountsWhatItsCoursesTake() = runUnconfined {
        withBalance(9)
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        holder.setCourses(3)
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 4, charged = true))
        holder.generateOnServer()
        assertEquals(RecipeEvent.ServerRefused(5), holder.uiState.value.event)
    }

    @Test
    fun costsComeFromTheServerAndAreKept() = runUnconfined {
        withBalance(20)
        val holder = holder()
        assertEquals(RecipeCosts(1, 4, 5), holder.uiState.value.paid.costs, "the defaults before the server has said")

        val costs = buildJsonObject {
            put("recipe", 2)
            put("menu2", 6)
            put("menu3", 8)
        }
        backend.generateReplies += ServerResult.Ok(
            GenerateReply(GenerateStatus.DONE, recipe = sampleRecipe, balance = 18, charged = true, costs = costs)
        )
        holder.generateOnServer()

        assertEquals(RecipeCosts(2, 6, 8), holder.uiState.value.paid.costs)
        assertEquals(RecipeCosts(2, 6, 8), paidRepository.get().costs, "kept for the next launch")
        assertEquals(2, holder.uiState.value.serverCost)
        holder.setMode(RecipeMode.MENU)
        holder.setCourses(2)
        assertEquals(6, holder.uiState.value.serverCost)

        val again = holder()
        assertEquals(RecipeCosts(2, 6, 8), again.uiState.value.paid.costs)
    }

    @Test
    fun aRefusalCountsWhatTheServerLastSaidItCosts() = runUnconfined {
        account = FakeAccount(AccountKind.ANONYMOUS)
        paidRepository = InMemoryRecipePaidRepository(RecipePaidSnapshot(allergenConsent = agreed, balance = 10, costs = RecipeCosts(recipe = 2)))
        backend.balance = ServerResult.Ok(10)
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 8, charged = true))
        holder.generateOnServer()
        assertEquals(RecipeEvent.ServerRefused(2), holder.uiState.value.event)
    }

    @Test
    fun costsFromGetBalanceReplaceTheKeptOnes() = runUnconfined {
        withBalance(7)
        backend.balanceCosts = RecipeCosts(1, 3, 4)
        val holder = holder()
        holder.onAppResume()
        assertEquals(RecipeCosts(1, 3, 4), holder.uiState.value.paid.costs)
    }

    @Test
    fun costsAreReadLeniently() {
        assertNull(recipeCostsOf(null))
        assertNull(recipeCostsOf(JsonPrimitive(3)))
        assertEquals(RecipeCosts(1, 4, 5), recipeCostsOf(buildJsonObject { }))
        val odd = buildJsonObject {
            put("recipe", "two")
            put("menu2", 0)
            put("menu3", 6.0)
            put("extra", 9)
        }
        assertEquals(RecipeCosts(1, 4, 6), recipeCostsOf(odd), "bad fields keep their defaults, whole doubles count")
        assertEquals(RecipeCosts(1, 4, 5), recipeCostsOf(buildJsonObject { put("menu2", -4); put("menu3", 5.5) }))
        assertEquals(RecipeCosts(1, 4, 5), recipeCostsOf(buildJsonObject { put("recipe", 1_000_000) }))
    }

    @Test
    fun aReasonThisAppDoesntKnowSaysTryLaterAndTakesNothing() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.fromReason("TOO_MANY_FAILURES_TODAY", ServerError.INTERNAL))
        holder.generateOnServer()

        assertEquals(RecipeEvent.ServerFailedLater, holder.uiState.value.event)
        assertEquals(5, holder.uiState.value.paid.balance)
        assertNull(paidRepository.get().pendingGeneration, "refused before anything was held")
        assertTrue(holder.uiState.value.paidRouteAvailable)
    }

    @Test
    fun reasonsAreMatchedOnlyToTheContractsOwn() {
        assertEquals(ServerError.DAILY_CAP, ServerError.fromReason("DAILY_CAP", ServerError.INTERNAL))
        assertEquals(ServerError.INTERNAL, ServerError.fromReason(null, ServerError.INTERNAL))
        assertEquals(ServerError.OFFLINE, ServerError.fromReason("", ServerError.OFFLINE))
        assertEquals(ServerError.UNKNOWN, ServerError.fromReason("SOMETHING_NEW", ServerError.INTERNAL))
        assertEquals(ServerError.UNKNOWN, ServerError.fromReason("OFFLINE", ServerError.INTERNAL), "the client's own names aren't reasons")
    }

    @Test
    fun thePerMinuteLimitSaysTooManyInAShortTime() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.RATE_LIMITED)
        holder.generateOnServer()
        assertEquals(RecipeEvent.ServerRateLimited, holder.uiState.value.event)
        assertEquals(5, holder.uiState.value.paid.balance, "nothing taken")
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun anotherRecipeStillBeingWrittenForTheWholeWaitSaysSo() = runUnconfined {
        withBalance(5)
        val holder = holder()
        repeat(100) { backend.generateReplies += ServerResult.Err(ServerError.BUSY) }
        holder.generateOnServer()

        val state = holder.uiState.value
        assertEquals(RecipeEvent.ServerBusy, state.event)
        assertEquals(5, state.paid.balance, "nothing taken")
        assertNull(state.paid.writing)
        assertNull(paidRepository.get().pendingGeneration, "refused as it was started: not kept")
    }

    @Test
    fun oneOrTwoAppCheckRefusalsKeepTheRouteAndTryAgainWorks() = runUnconfined {
        withBalance(5)
        val holder = holder()
        repeat(2) { attempt ->
            backend.generateReplies += ServerResult.Err(ServerError.UNAUTHENTICATED)
            if (attempt == 0) holder.generateOnServer() else holder.retryServer()
            assertTrue(holder.uiState.value.paidRouteAvailable, "refusal ${attempt + 1}: the route stays")
            assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
            assertEquals("req0", paidRepository.get().pendingGeneration?.requestId, "kept: refused before anything was reserved")
            holder.consumeEvent()
        }
        backend.generateReplies += done(4)
        holder.retryServer()

        assertTrue(holder.uiState.value.paidRouteAvailable)
        assertEquals(4, holder.uiState.value.paid.balance)
        assertNull(paidRepository.get().pendingGeneration)
        assertEquals(listOf("req0", "req0", "req0"), backend.generated.map { it.requestId })
    }

    @Test
    fun theThirdAppCheckRefusalInARowHidesTheRoute() = runUnconfined {
        withBalance(5)
        val holder = holder()
        repeat(3) { attempt ->
            backend.generateReplies += ServerResult.Err(ServerError.UNAUTHENTICATED)
            if (attempt == 0) holder.generateOnServer() else holder.retryServer()
            assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
            holder.consumeEvent()
        }
        assertFalse(holder.uiState.value.paidRouteAvailable)
        assertNull(holder.uiState.value.paid.writing)
    }

    @Test
    fun aReplyPastAppCheckCountsTheRefusalsFromZero() = runUnconfined {
        withBalance(5)
        val holder = holder()
        repeat(2) {
            backend.generateReplies += ServerResult.Err(ServerError.UNAUTHENTICATED)
            holder.generateOnServer()
            holder.consumeEvent()
        }
        // A business error is a reply past App Check too.
        backend.generateReplies += ServerResult.Err(ServerError.USER_DAILY_LIMIT)
        holder.retryServer()
        holder.consumeEvent()
        repeat(2) {
            backend.generateReplies += ServerResult.Err(ServerError.UNAUTHENTICATED)
            holder.generateOnServer()
            holder.consumeEvent()
        }
        assertTrue(holder.uiState.value.paidRouteAvailable, "two in a row since the reply")
        backend.generateReplies += ServerResult.Err(ServerError.UNAUTHENTICATED)
        holder.retryServer()
        assertFalse(holder.uiState.value.paidRouteAvailable)
    }

    @Test
    fun aSignInRequiredIsNotAnAppCheckRefusal() = runUnconfined {
        withBalance(5)
        val holder = holder()
        repeat(3) {
            backend.generateReplies += ServerResult.Err(ServerError.NO_USER)
            holder.generateOnServer()
            assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
            holder.consumeEvent()
        }
        assertTrue(holder.uiState.value.paidRouteAvailable)
    }

    /** Refusals in a row from the balance until the route hides, as a phone App Check stopped
     *  trusting would get; the clock is left where it hid. */
    private fun TestScope.hiddenByAppCheck(): RecipeStateHolder {
        backend.balance = ServerResult.Err(ServerError.UNAUTHENTICATED)
        val holder = holder()
        var resumes = 0
        while (holder.uiState.value.paidRouteAvailable) {
            assertTrue(resumes++ < 3, "hidden by the third refusal")
            now += 60_000L
            holder.onAppResume()
        }
        assertEquals(3, backend.balanceCalls)
        return holder
    }

    @Test
    fun whileHiddenTheRouteIsReCheckedOnResumeAtMostEveryTenMinutesAndComesBack() = runUnconfined {
        withBalance(5)
        val holder = hiddenByAppCheck()
        val hiddenAt = now
        val calls = backend.balanceCalls

        now = hiddenAt + ATTESTATION_RECHECK_MILLIS - 1
        holder.onAppResume()
        holder.onRecipeTabShown()
        assertEquals(calls, backend.balanceCalls, "not before ten minutes")

        // Still refused: hidden, and the next re-check waits ten minutes from this one.
        now = hiddenAt + ATTESTATION_RECHECK_MILLIS
        holder.onAppResume()
        assertEquals(calls + 1, backend.balanceCalls)
        assertFalse(holder.uiState.value.paidRouteAvailable)
        now += ATTESTATION_RECHECK_MILLIS - 1
        holder.onRecipeTabShown()
        assertEquals(calls + 1, backend.balanceCalls)

        backend.balance = ServerResult.Ok(5)
        now += 1
        holder.onRecipeTabShown()
        assertEquals(calls + 2, backend.balanceCalls)
        assertTrue(holder.uiState.value.paidRouteAvailable, "back once a reply gets past App Check")
        assertEquals(5, holder.uiState.value.paid.balance)

        // Counted from zero again: one refusal doesn't hide it.
        backend.generateReplies += ServerResult.Err(ServerError.UNAUTHENTICATED)
        holder.generateOnServer()
        assertTrue(holder.uiState.value.paidRouteAvailable)
    }

    @Test
    fun withoutAnAccountTheReCheckIsTheWelcomeOfferAndOnlyWhenTheTabIsShown() = runUnconfined {
        backend.attestation = Attestation.FAILED
        val holder = holder()
        repeat(3) {
            holder.openPacks()
            holder.continuePurchase()
            holder.dismissPacks()
        }
        assertFalse(holder.uiState.value.paidRouteAvailable)
        val asked = backend.welcomeCalls

        now += ATTESTATION_RECHECK_MILLIS
        holder.onAppResume()
        assertEquals(asked, backend.welcomeCalls, "getWelcomeOffer is never asked from the app's resume")
        backend.welcomeOffer = ServerResult.Ok(3)
        holder.onRecipeTabShown()
        assertTrue(backend.welcomeCalls > asked)
        assertTrue(holder.uiState.value.paidRouteAvailable)
        assertEquals(0, account.anonymousCreated, "no account made for it")
        assertEquals(0, backend.balanceCalls)
    }

    // --- Account ---------------------------------------------------------------------------

    @Test
    fun signingInWithAnAccountThatHasRecipesAsksBeforeJoiningThem() = runUnconfined {
        withBalance(12)
        val holder = holder()
        account.signInResults += SignInResult.NeedsMerge(FakeMerge(accountBalance = 38))
        holder.signIn(SignInProvider.GOOGLE)
        assertEquals(MergePrompt(12, 38), holder.uiState.value.paid.merge)
        assertEquals(0, account.merged, "nothing moves before the person agrees")

        account.mergeResult = ServerResult.Ok(MergeReply(50, 12))
        holder.confirmMerge()
        assertEquals(1, account.merged)
        assertEquals(50, holder.uiState.value.paid.balance)
        assertNull(holder.uiState.value.paid.merge)
        assertFalse(holder.uiState.value.paid.accountBusy)
    }

    @Test
    fun cancellingTheJoinLeavesThePhonesRecipesWhereTheyAre() = runUnconfined {
        withBalance(12)
        val holder = holder()
        account.signInResults += SignInResult.NeedsMerge(FakeMerge(accountBalance = 38))
        holder.signIn(SignInProvider.GOOGLE)
        holder.cancelMerge()
        assertEquals(1, account.cancelledMerges)
        assertEquals(0, account.merged)
        assertEquals(12, holder.uiState.value.paid.balance)
        assertEquals(AccountKind.ANONYMOUS, holder.uiState.value.paid.account.kind)
    }

    @Test
    fun withNothingOnThePhoneTheJoinNeedsNoQuestion() = runUnconfined {
        withBalance(0)
        val holder = holder()
        account.mergeResult = ServerResult.Ok(MergeReply(38))
        account.signInResults += SignInResult.NeedsMerge(FakeMerge(accountBalance = 38))
        holder.signIn(SignInProvider.GOOGLE)
        assertNull(holder.uiState.value.paid.merge)
        assertEquals(1, account.merged)
        assertEquals(38, holder.uiState.value.paid.balance)
    }

    @Test
    fun aFailedJoinSaysSoAndKeepsThePhonesCount() = runUnconfined {
        withBalance(12)
        val holder = holder()
        account.signInResults += SignInResult.NeedsMerge(FakeMerge(accountBalance = null))
        holder.signIn(SignInProvider.GOOGLE)
        assertEquals(MergePrompt(12, null), holder.uiState.value.paid.merge)
        account.mergeResult = ServerResult.Err(ServerError.MERGE_NOT_ALLOWED)
        holder.confirmMerge()
        assertEquals(PaidEvent.SignInFailed, holder.uiState.value.paid.event)
        assertEquals(12, holder.uiState.value.paid.balance)
        assertEquals(1, account.merged, "a refusal isn't asked again")
        assertEquals(1, account.cancelledMerges, "the account signed in for the join is let go")
    }

    @Test
    fun linkingAnAnonymousInstallKeepsItsCountAndAddingATakenSignInIsExplained() = runUnconfined {
        withBalance(12)
        val holder = holder()
        backend.balance = ServerResult.Ok(12)
        account.signInResults += SignInResult.SignedIn
        holder.signIn(SignInProvider.GOOGLE)
        assertEquals(AccountKind.SIGNED_IN, holder.uiState.value.paid.account.kind)
        assertEquals(12, holder.uiState.value.paid.balance)

        account.signInResults += SignInResult.InUse
        holder.signIn(SignInProvider.GOOGLE)
        assertEquals(PaidEvent.SignInInUse, holder.uiState.value.paid.event)
    }

    @Test
    fun signingOutForgetsTheCountAndAnyHeldRequest() = runUnconfined {
        withBalance(12, AccountKind.SIGNED_IN)
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        holder.signOut()
        assertEquals(1, account.signOuts)
        assertNull(holder.uiState.value.paid.balance)
        assertNull(paidRepository.get().pendingGeneration, "never sent again for someone else")
        assertNull(holder.uiState.value.paid.issue)
    }

    @Test
    fun theGroceryCatalogFollowsGetBalanceAndGoesWithTheAccount() = runUnconfined {
        withBalance(12, AccountKind.SIGNED_IN)
        backend.balanceGrocery = true
        backend.balanceGroceryChains = listOf("MENY_NO", "JOKER_NO")
        val holder = holder()
        holder.refresh()
        assertEquals(com.foodtracker.grocery.GroceryAccess(true, listOf("MENY_NO", "JOKER_NO")), holder.uiState.value.paid.grocery)

        // A reply without the chains keeps the last ones; one without the flag withdraws both.
        backend.balanceGroceryChains = null
        holder.onAppResume()
        holder.refresh()
        backend.balanceGrocery = false
        holder.signOut()
        assertEquals(com.foodtracker.grocery.GroceryAccess(), holder.uiState.value.paid.grocery)
        assertFalse(paidRepository.get().groceryCatalog, "signed out: no tester's catalog for whoever comes next")
        assertEquals(emptyList(), paidRepository.get().groceryChains)
    }

    @Test
    fun aBalanceWithoutTheGroceryFlagWithdrawsIt() = runUnconfined {
        account = FakeAccount(AccountKind.ANONYMOUS)
        paidRepository = InMemoryRecipePaidRepository(
            RecipePaidSnapshot(allergenConsent = agreed, balance = 3, groceryCatalog = true, groceryChains = listOf("MENY_NO"))
        )
        backend.balance = ServerResult.Ok(3)
        val holder = holder()
        holder.refresh()
        assertFalse(holder.uiState.value.paid.grocery.catalog)
        assertFalse(paidRepository.get().groceryCatalog)
    }

    @Test
    fun deletingAnAccountSignsInAgainFirstWhenTheLastSignInIsOld() = runUnconfined {
        withBalance(12, AccountKind.SIGNED_IN)
        account.freshSignInNeeded = true
        val holder = holder()

        account.reauthResults += false
        holder.deleteAccount()
        assertEquals(0, backend.deleteCalls, "a cancelled sign-in deletes nothing")
        assertEquals(12, holder.uiState.value.paid.balance)

        account.reauthResults += true
        backend.deleteReplies += ServerResult.Ok(DeleteReply())
        holder.deleteAccount()
        assertEquals(1, backend.deleteCalls)
        assertEquals(1, account.signOuts)
        assertNull(holder.uiState.value.paid.balance)
        assertEquals(PaidEvent.AccountDeleted, holder.uiState.value.paid.event)
    }

    @Test
    fun androidOffersGoogleOnlyEvenToAnAccountThatCarriesApple() = runUnconfined {
        withBalance(12, AccountKind.SIGNED_IN)
        account = FakeAccount(AccountKind.SIGNED_IN, setOf(SignInProvider.GOOGLE, SignInProvider.APPLE))
        val holder = holder()
        val paid = holder.uiState.value.paid
        assertEquals(setOf(SignInProvider.GOOGLE), paid.providers, "no Apple sign-in to start or add")
        assertEquals(setOf(SignInProvider.GOOGLE, SignInProvider.APPLE), paid.account.providers, "but the account shows what it carries")
        assertEquals(AccountKind.SIGNED_IN, paid.account.kind)
        assertEquals(12, paid.balance)
    }

    @Test
    fun anAccountWithAppleAttachedIsDeletedAfterSigningInAgainWithGoogle() = runUnconfined {
        withBalance(12, AccountKind.SIGNED_IN)
        account = FakeAccount(AccountKind.SIGNED_IN, setOf(SignInProvider.GOOGLE, SignInProvider.APPLE))
        val holder = holder()
        // Recent enough on the phone's clock, but the server disagrees: signed in again once.
        backend.deleteReplies += ServerResult.Err(ServerError.RECENT_SIGN_IN_REQUIRED)
        backend.deleteReplies += ServerResult.Ok(DeleteReply())
        account.reauthResults += true
        holder.deleteAccount()
        assertEquals(1, account.reauths)
        assertEquals(2, backend.deleteCalls)
        assertEquals(emptyList(), account.signIns, "re-authentication isn't a new sign-in, and never Apple")
        assertEquals(1, account.signOuts)
        assertNull(holder.uiState.value.paid.balance)
        assertEquals(PaidEvent.AccountDeleted, holder.uiState.value.paid.event)
        assertFalse(holder.uiState.value.paid.accountBusy)
    }

    @Test
    fun anAppleAttachedAccountWhoseLastSignInIsRecentIsDeletedWithoutAskingAgain() = runUnconfined {
        withBalance(3, AccountKind.SIGNED_IN)
        account = FakeAccount(AccountKind.SIGNED_IN, setOf(SignInProvider.GOOGLE, SignInProvider.APPLE))
        val holder = holder()
        backend.deleteReplies += ServerResult.Ok(DeleteReply())
        holder.deleteAccount()
        assertEquals(0, account.reauths, "Apple attached no longer forces a sign-in on Android")
        assertEquals(1, backend.deleteCalls)
        assertEquals(PaidEvent.AccountDeleted, holder.uiState.value.paid.event)
    }

    @Test
    fun deletingRetriesOnceAfterTheServerAsksForAFreshSignIn() = runUnconfined {
        withBalance(12, AccountKind.SIGNED_IN)
        val holder = holder()
        backend.deleteReplies += ServerResult.Err(ServerError.RECENT_SIGN_IN_REQUIRED)
        backend.deleteReplies += ServerResult.Ok(DeleteReply())
        account.reauthResults += true
        holder.deleteAccount()
        assertEquals(1, account.reauths)
        assertEquals(2, backend.deleteCalls)
        assertEquals(PaidEvent.AccountDeleted, holder.uiState.value.paid.event)
    }

    @Test
    fun pollsAskWithoutStartingAgain() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4, charged = true))
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4, charged = true))
        backend.polls!! += done(4)
        holder.generateOnServer()

        assertEquals(listOf("req0"), backend.generated.map { it.requestId }, "one generateRecipe, one limited-use token")
        assertEquals(listOf("req0", "req0"), backend.polled)
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
        assertEquals(4, holder.uiState.value.paid.balance)
    }

    @Test
    fun aHeldRequestIsAskedAboutAtLaunchNotStartedAgain() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque()
        val first = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        first.generateOnServer()

        backend.polls!! += done(4)
        val second = holder()
        second.onAppResume()

        assertEquals(listOf("req0"), backend.generated.map { it.requestId }, "only the first send")
        assertEquals(listOf("req0"), backend.polled)
        assertEquals(1, saved.rows.value.size)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun aRequestTheServerNeverGotIsSentAgainWithTheSameIdAndInputs() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        holder.consumeEvent()

        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.generateReplies += done(4)
        holder.retryServer()

        assertEquals(listOf("req0", "req0"), backend.generated.map { it.requestId })
        assertEquals(backend.generated[0], backend.generated[1])
        assertEquals(listOf("req0"), backend.polled)
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
    }

    @Test
    fun anOlderServerWithoutGetGenerationIsPolledTheOldWay() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4, charged = true))
        backend.generateReplies += done(4)
        holder.generateOnServer()

        assertEquals(listOf("req0", "req0"), backend.generated.map { it.requestId })
        assertTrue(backend.polled.isEmpty())
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
    }

    @Test
    fun aLimitOnAPollKeepsTheHeldRequestAndAsksAgain() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4, charged = true))
        backend.polls!! += ServerResult.Err(ServerError.RATE_LIMITED)
        backend.polls!! += ServerResult.Err(ServerError.fromReason("SOMETHING_NEW", ServerError.INTERNAL))
        backend.polls!! += done(4)
        holder.generateOnServer()

        assertEquals(listOf("req0"), backend.generated.map { it.requestId })
        assertEquals(3, backend.polled.size, "asked again after each, never dropped")
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
        assertEquals(1, saved.rows.value.size, "the recipe that was charged arrives")
    }

    @Test
    fun aLimitOnAPollPastTheDeadlineKeepsTheRequestForLater() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4, charged = true))
        repeat(80) { backend.polls!! += ServerResult.Err(ServerError.RATE_LIMITED) }
        holder.generateOnServer()

        assertEquals("req0", paidRepository.get().pendingGeneration?.requestId, "still held: it may yet be written")
        assertNull(holder.uiState.value.paid.writing)
    }

    @Test
    fun aRefusalOnTheFirstSendOfARequestTheServerNeverGotStillDropsIt() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        holder.consumeEvent()

        now += ON_ITS_WAY_MILLIS
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.generateReplies += ServerResult.Err(ServerError.USER_DAILY_LIMIT)
        holder.retryServer()
        assertEquals(RecipeEvent.ServerLimitToday, holder.uiState.value.event)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun anAppCheckRefusalWithRecipesHeldKeepsThemAndOnlyStopsBuying() = runUnconfined {
        withBalance(5)
        backend.attestation = Attestation.FAILED
        val holder = holder()
        holder.openPacks()
        holder.continuePurchase()

        val state = holder.uiState.value
        assertTrue(state.paidRouteAvailable, "what was paid for stays")
        assertEquals(5, state.paid.balance)
        assertEquals(BuySheet.NotAvailableHere, state.paid.sheet)
        assertTrue(store.bought.isEmpty())
    }

    // --- Send all products -------------------------------------------------------------------

    @Test
    fun sendAllProductsSendsTheRestOnlyToAServerThatSaysItReadsThem() = runUnconfined {
        withBalance(5)
        val holder = holder()
        holder.setSendAllItems(true)

        // No reply has said so yet: only the ticked items go.
        backend.generateReplies += done(4, acceptsOptional = true)
        holder.generateOnServer()
        assertNull(backend.generated.last().optionalIngredients)

        // That reply said so: the rest goes too, soonest first, with dates and quantities.
        backend.generateReplies += done(3, acceptsOptional = true)
        holder.generateOnServer()
        assertEquals(
            listOf(WireIngredient("Milk", "2026-11-06", 2)),
            backend.generated.last().optionalIngredients
        )
        assertEquals(listOf("Bread", "Spinach", "Greek yoghurt 2%"), backend.generated.last().ingredients.map { it.name })

        // A reply without the flag (a rolled-back server) withdraws it.
        backend.generateReplies += done(2)
        holder.generateOnServer()
        backend.generateReplies += done(1)
        holder.generateOnServer()
        assertNull(backend.generated.last().optionalIngredients)
    }

    @Test
    fun anItemsWeightOrVolumeGoesAfterItsNameTickedAndOptional() = runUnconfined {
        withBalance(5)
        pantry.value = pantry.value.copy(
            allRows = listOf(
                row("beef", 0, "Beef mince").let { it.copy(item = it.item.copy(amount = "500 g")) },
                row("rice", 1, "Rice"),
                row("oil", 2, "Filippo Berio extra virgin olive oil").let { it.copy(item = it.item.copy(amount = "500 ml")) },
                row("milk", 4, "Milk").let { it.copy(item = it.item.copy(amount = "1.5 l")) }
            )
        )
        val holder = holder()
        holder.setSendAllItems(true)
        backend.generateReplies += done(4, acceptsOptional = true)
        holder.generateOnServer()
        backend.generateReplies += done(3, acceptsOptional = true)
        holder.generateOnServer()

        // The name rules have no brackets, so the amount follows after a space; a name too long
        // to take it goes alone.
        assertEquals(
            listOf("Beef mince 500 g", "Rice", "Filippo Berio extra virgin olive oil"),
            backend.generated.last().ingredients.map { it.name }
        )
        assertEquals(listOf("Milk 1.5 l"), backend.generated.last().optionalIngredients?.map { it.name })
    }

    @Test
    fun theFlagFromTheBalanceCountsTooAndOffSendsNothingExtra() = runUnconfined {
        withBalance(5)
        backend.balanceOptional = true
        val holder = holder()
        holder.refresh()
        backend.generateReplies += done(4, acceptsOptional = true)
        holder.generateOnServer()
        assertNull(backend.generated.last().optionalIngredients, "the setting is off")

        holder.setSendAllItems(true)
        backend.generateReplies += done(3, acceptsOptional = true)
        holder.generateOnServer()
        assertEquals(listOf("Milk"), backend.generated.last().optionalIngredients?.map { it.name })
    }

    @Test
    fun theOptionalItemsArePartOfWhatARetryMustMatch() = runUnconfined {
        val base = GenerateRequest("a", WireKind.RECIPE, null, WireConfig(), listOf(WireIngredient("Bread", null, 1)), emptyList(), "2026-11-04")
        assertTrue(base.sameAskAs(base.copy(requestId = "b")))
        assertFalse(base.sameAskAs(base.copy(optionalIngredients = listOf(WireIngredient("Milk", null, 1)))))
    }

    @Test
    fun aServerRecipeIsSavedWithTheTickedItemsPastTheirDateOnTheDayAsked() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += done(4)
        holder.generateOnServer()
        // Bread was a day past its date on the day it was asked for; the model's text plays no part.
        assertEquals(listOf(PastDateItem("Bread", 1)), saved.rows.value.single().recipe?.pastDate)
    }

    @Test
    fun aServerRecipesMealIsSavedWithIt() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.DONE, recipe = sampleRecipe.copy(meal = RecipeMealType.DINNER), balance = 4, charged = true))
        holder.generateOnServer()
        assertEquals(RecipeMealType.DINNER, saved.rows.value.single().meal)
    }

    @Test
    fun aRepliesMealIsReadAndAnUnknownOneIsNone() {
        fun meal(value: String) = RecipeJson.decodeFromString(
            GenerateReply.serializer(),
            """{"status":"DONE","balance":4,"charged":true,"recipe":{"title":"Soup","steps":["Cook."],"meal":$value}}"""
        ).recipe?.meal
        assertEquals(RecipeMealType.LUNCH, meal("\"lunch\""))
        assertNull(meal("\"elevenses\""))
        assertNull(meal("\"any\""))
        assertNull(meal("null"))
    }

    @Test
    fun theCheapestPackPriceIsKnownOnceTheStoreHasBeenAsked() = runUnconfined {
        val unreachable = store.packs
        store.packs = null
        val holder = holder()
        assertNull(holder.uiState.value.paid.lowestPrice, "no answer from the store, no price")
        store.packs = unreachable
        now += 10_000 // past the resume de-duplication
        holder.refresh()
        assertEquals("£1.99", holder.uiState.value.paid.lowestPrice)
        assertEquals(0, account.anonymousCreated, "asking the store creates nobody")
        assertEquals(0, backend.balanceCalls)
    }

    @Test
    fun aBlockedBuyerKeepsTheirRecipesButCantBuy() = runUnconfined {
        withBalance(6)
        backend.balanceBlocked = true
        val holder = holder()
        holder.onAppResume()

        val paid = holder.uiState.value.paid
        assertTrue(paid.purchasesBlocked)
        assertTrue(paid.available)
        assertFalse(paid.canBuy)
        assertTrue(holder.uiState.value.canGenerateOnServer, "the balance stays usable")
        holder.openPacks()
        assertNull(holder.uiState.value.paid.sheet, "no pack sheet")
        assertTrue(paidRepository.get().purchasesBlocked, "kept with the balance")
        assertTrue(holder().uiState.value.paid.purchasesBlocked, "and after a restart")
    }

    @Test
    fun aPurchaseThatStillArrivesForABlockedBuyerIsVerified() = runUnconfined {
        account = FakeAccount(AccountKind.ANONYMOUS)
        paidRepository = InMemoryRecipePaidRepository(RecipePaidSnapshot(allergenConsent = agreed, balance = 0, purchasesBlocked = true, paymentPending = true))
        val holder = holder()
        backend.verifyReplies += ServerResult.Ok(
            VerifyReply(VerifyStatus.GRANTED, 10, purchasesBlocked = kotlinx.serialization.json.JsonPrimitive(true))
        )
        store.updates.emit(StoreUpdate.Purchases(listOf(StorePurchase("tok", listOf("recipes_10"), 1, pending = false))))

        assertEquals(listOf("tok"), backend.verified)
        assertEquals(10, holder.uiState.value.paid.balance)
        assertTrue(holder.uiState.value.paid.purchasesBlocked)
    }

    @Test
    fun theBlockIsLiftedWhenTheServerStopsSayingIt() = runUnconfined {
        withBalance(6)
        paidRepository = InMemoryRecipePaidRepository(RecipePaidSnapshot(allergenConsent = agreed, balance = 6, purchasesBlocked = true))
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.DONE, recipe = sampleRecipe, balance = 5, charged = true))
        holder.generateOnServer()
        assertFalse(holder.uiState.value.paid.purchasesBlocked, "absent means not blocked")
    }

    @Test
    fun purchasesBlockedIsReadLeniently() {
        assertTrue(purchasesBlockedOf(kotlinx.serialization.json.JsonPrimitive(true)))
        assertFalse(purchasesBlockedOf(null))
        assertFalse(purchasesBlockedOf(kotlinx.serialization.json.JsonPrimitive(false)))
        assertFalse(purchasesBlockedOf(kotlinx.serialization.json.JsonPrimitive("true")))
        assertFalse(purchasesBlockedOf(kotlinx.serialization.json.JsonPrimitive(1)))
        assertFalse(purchasesBlockedOf(buildJsonObject { }))
    }

    @Test
    fun aDeletionWhileARecipeIsBeingWrittenSaysToWait() = runUnconfined {
        withBalance(12, AccountKind.SIGNED_IN)
        val holder = holder()
        backend.deleteReplies += ServerResult.Err(ServerError.BUSY)
        holder.deleteAccount()
        assertEquals(PaidEvent.AccountBusy, holder.uiState.value.paid.event)
        assertEquals(0, account.signOuts)
        assertEquals(12, holder.uiState.value.paid.balance)
    }

    @Test
    fun aRequestIdBoundToOtherInputsIsDroppedAndTheNextAskGetsANewOne() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.REQUEST_ID_REUSED)
        holder.generateOnServer()

        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
        assertNull(paidRepository.get().pendingGeneration)
        assertEquals(5, holder.uiState.value.paid.balance, "nothing was taken")
        holder.consumeEvent()
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertEquals(listOf("req0", "req1"), backend.generated.map { it.requestId })
    }

    @Test
    fun aReplayedAppCheckTokenKeepsTheRouteAndTheRequest() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.APP_CHECK_REPLAYED)
        holder.generateOnServer()

        assertTrue(holder.uiState.value.paidRouteAvailable, "not a build that can't attest")
        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
        assertEquals("req0", paidRepository.get().pendingGeneration?.requestId, "kept: it can't have been charged twice")
    }

    @Test
    fun dailyLimitsSayTomorrowAndTakeNothing() = runUnconfined {
        withBalance(5)
        val holder = holder()
        for (error in listOf(ServerError.USER_DAILY_LIMIT, ServerError.DAILY_CAP)) {
            backend.generateReplies += ServerResult.Err(error)
            holder.generateOnServer()
            assertEquals(RecipeEvent.ServerLimitToday, holder.uiState.value.event, "$error")
            assertNull(paidRepository.get().pendingGeneration)
            holder.consumeEvent()
        }
        backend.generateReplies += ServerResult.Err(ServerError.INFRA_FAILURE_LIMIT)
        holder.generateOnServer()
        assertEquals(RecipeEvent.ServerTroubleToday, holder.uiState.value.event)
        assertEquals(5, holder.uiState.value.paid.balance)
        assertTrue(holder.uiState.value.paidRouteAvailable)
    }

    @Test
    fun aSpendingCeilingPausesLikeTheKillSwitch() = runUnconfined {
        withBalance(12)
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        backend.generateReplies += ServerResult.Err(ServerError.GENERATION_DISABLED)
        holder.generateOnServer()
        assertEquals(ServerIssue.PAUSED, holder.uiState.value.paid.issue)
        assertEquals(12, holder.uiState.value.paid.balance)
    }

    @Test
    fun aFailedDeletionKeepsTheAccount() = runUnconfined {
        withBalance(12, AccountKind.SIGNED_IN)
        val holder = holder()
        backend.deleteReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.deleteAccount()
        assertEquals(PaidEvent.AccountActionFailed, holder.uiState.value.paid.event)
        assertEquals(0, account.signOuts)
        assertEquals(12, holder.uiState.value.paid.balance)
    }

    @Test
    fun anAccountClosedElsewhereStartsOverWithoutOne() = runUnconfined {
        withBalance(12, AccountKind.SIGNED_IN)
        val holder = holder()
        backend.balance = ServerResult.Err(ServerError.ACCOUNT_CLOSED)
        now += 60_000
        holder.onAppResume()
        assertEquals(1, account.signOuts)
        assertNull(holder.uiState.value.paid.balance)
    }

    // --- Clear all data ----------------------------------------------------------------------

    @Test
    fun clearAllResetsTheFormAndSavedRecipesButNotWhatWasBought() = runUnconfined {
        withBalance(12)
        paidRepository.save(RecipePaidSnapshot(allergenConsent = agreed, balance = 12, unverified = listOf(UnverifiedPurchase("tok", 10))))
        val config = PaidConfigRepository().apply { stored = RecipeConfig(servings = 6, language = "de") }
        val holder = RecipeStateHolder(
            pantry = pantry, onDeviceModel = NoModel, savedRecipeRepository = saved, configRepository = config,
            backend = backend, store = store, account = account, paidRepository = paidRepository,
            coroutineScope = backgroundScope, today = { today }
        )
        saved.save(SavedRecipe.of("a", sampleRecipe, 1L))
        holder.setMode(RecipeMode.MENU)
        holder.clearAll()

        assertEquals(RecipeConfig(), config.stored)
        assertEquals(RecipeConfig(), holder.uiState.value.config)
        assertEquals(RecipeMode.RECIPE, holder.uiState.value.mode)
        assertTrue(saved.rows.value.isEmpty())
        assertEquals(12, paidRepository.get().balance)
        assertEquals(1, paidRepository.get().unverified.size)
    }

    @Test
    fun wireNamesKeepWhatTheServerAcceptsAndNothingElse() {
        assertEquals("Ben & Jerry's", cleanWireName("Ben & Jerry's"))
        assertEquals("Хлеб на закваске", cleanWireName("  Хлеб на закваске! "))
        assertEquals("semi-skimmed", cleanWireName("semi-skimmed"))
        assertNull(cleanWireName("🍞 ,."))
        assertEquals("abcdefghijklmnopqrstuvwxyzab", cleanWireName("abcdefghijklmnopqrstuvwxyzab cdefghijklmnopqrstuvwxyz"), "cut at a word end")
    }

    // --- Final contract: merge -------------------------------------------------------------

    @Test
    fun aNegativePhoneBalanceIsJoinedWithoutAskingAndTheDebtCostsAndBlockAreApplied() = runUnconfined {
        withBalance(-3)
        val holder = holder()
        account.mergeResult = ServerResult.Ok(MergeReply(balance = 35, moved = -3, costs = RecipeCosts(1, 3, 4), purchasesBlocked = true))
        account.signInResults += SignInResult.NeedsMerge(FakeMerge(accountBalance = 38))
        holder.signIn(SignInProvider.GOOGLE)

        val paid = holder.uiState.value.paid
        assertNull(paid.merge, "nothing to ask: the debt has to move")
        assertEquals(1, account.merged)
        assertEquals(35, paid.balance)
        assertEquals(RecipeCosts(1, 3, 4), paid.costs)
        assertTrue(paid.purchasesBlocked)
        assertEquals(PaidEvent.Merged(-3), paid.event)
    }

    @Test
    fun aJoinThatMovedRecipesSaysHowMany() = runUnconfined {
        withBalance(12)
        val holder = holder()
        account.signInResults += SignInResult.NeedsMerge(FakeMerge(accountBalance = 38))
        holder.signIn(SignInProvider.GOOGLE)
        account.mergeResult = ServerResult.Ok(MergeReply(balance = 50, moved = 12))
        holder.confirmMerge()
        assertEquals(PaidEvent.Merged(12), holder.uiState.value.paid.event)
        assertFalse(holder.uiState.value.paid.purchasesBlocked, "absent means not blocked")
    }

    @Test
    fun aBusyServerOnJoiningIsAskedAgainWithGrowingWaitsNotDropped() = runUnconfined {
        withBalance(0)
        val holder = holder()
        account.mergeQueue += ServerResult.Err(ServerError.OVERLOADED)
        account.mergeQueue += ServerResult.Err(ServerError.BUSY)
        account.mergeResult = ServerResult.Ok(MergeReply(38))
        account.signInResults += SignInResult.NeedsMerge(FakeMerge(accountBalance = 38))
        holder.signIn(SignInProvider.GOOGLE)
        assertEquals(3, account.merged)
        assertEquals(listOf(3_000L, 6_000L), waits)
        assertEquals(0, account.cancelledMerges)
        assertEquals(38, holder.uiState.value.paid.balance)
    }

    @Test
    fun aJoinThatStaysBusyGivesUpAfterAWhileWithoutLoopingTightly() = runUnconfined {
        withBalance(0)
        val holder = holder()
        account.mergeResult = ServerResult.Err(ServerError.OVERLOADED)
        account.signInResults += SignInResult.NeedsMerge(FakeMerge(accountBalance = 38))
        holder.signIn(SignInProvider.GOOGLE)
        assertTrue(account.merged in 3..12, "asked a bounded number of times: ${account.merged}")
        assertTrue(waits.all { it >= 3_000L })
        assertEquals(1, account.cancelledMerges)
        assertEquals(PaidEvent.SignInFailed, holder.uiState.value.paid.event)
    }

    // --- Final contract: purchases ---------------------------------------------------------

    @Test
    fun aPurchaseFromTheWrongStoreIsDroppedBuyingHiddenAndNotSentAgain() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.verifyReplies += ServerResult.Err(ServerError.STORE_MISMATCH)
        val purchase = StorePurchase("tok", listOf("recipes_10"), 1, pending = false)
        store.updates.emit(StoreUpdate.Purchases(listOf(purchase)))

        val paid = holder.uiState.value.paid
        assertEquals(PurchaseRejection.WRONG_BUILD, paid.rejection)
        assertTrue(paid.storeRefused)
        assertFalse(paid.canBuy)
        assertEquals(0, paid.unconfirmedRecipes)
        assertTrue(paidRepository.get().unverified.isEmpty())
        assertEquals(5, paid.balance, "nothing granted")

        // Play still holds it (never consumed): a later resume doesn't send it again.
        store.held = listOf(purchase)
        now += 120_000
        holder.onAppResume()
        assertEquals(listOf("tok"), backend.verified)
    }

    @Test
    fun aPurchaseOfAnotherAccountIsKeptAndSentAgainOnlyWhenAnotherAccountSignsIn() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.verifyReplies += ServerResult.Err(ServerError.PURCHASE_ACCOUNT_MISMATCH)
        store.updates.emit(StoreUpdate.Purchases(listOf(StorePurchase("tok", listOf("recipes_10"), 1, pending = false))))

        var paid = holder.uiState.value.paid
        assertEquals(10, paid.elsewhereRecipes)
        assertEquals(0, paid.unconfirmedRecipes, "not \"being confirmed\": it waits for its own account")
        assertNull(paid.rejection, "neither granted nor rejected")
        assertNull(paid.event)
        assertEquals(1, paidRepository.get().unverified.size, "kept")

        now += 120_000
        holder.onAppResume()
        assertEquals(listOf("tok"), backend.verified, "not sent again for the same account")

        backend.verifyReplies += ServerResult.Ok(VerifyReply(VerifyStatus.GRANTED, 15))
        account.mutableState.value = AccountState(AccountKind.SIGNED_IN, setOf(SignInProvider.GOOGLE), "a@b.c", "key-buyer")
        paid = holder.uiState.value.paid
        assertEquals(listOf("tok", "tok"), backend.verified, "sent again for the account now signed in")
        assertEquals(0, paid.elsewhereRecipes)
        assertEquals(15, paid.balance)
    }

    @Test
    fun aBusyServerOnAPurchaseIsAskedAgainAFewTimesThenLeftForLater() = runUnconfined {
        withBalance(0)
        val holder = holder()
        repeat(10) { backend.verifyReplies += ServerResult.Err(ServerError.OVERLOADED) }
        store.updates.emit(StoreUpdate.Purchases(listOf(StorePurchase("tok", listOf("recipes_10"), 1, pending = false))))
        assertEquals(4, backend.verified.size, "the first try and three more")
        assertEquals(listOf(3_000L, 6_000L, 12_000L), waits)
        assertEquals(10, holder.uiState.value.paid.unconfirmedRecipes, "still kept")

        // Coming back to the app at once doesn't send it again; after a while it does.
        now += 5_000
        holder.onAppResume()
        assertEquals(4, backend.verified.size)
        now += 30_000
        backend.verifyReplies.clear()
        backend.verifyReplies += ServerResult.Ok(VerifyReply(VerifyStatus.GRANTED, 10))
        holder.onAppResume()
        assertEquals(5, backend.verified.size)
        assertEquals(10, holder.uiState.value.paid.balance)
    }

    // --- Final contract: busy server, polling ----------------------------------------------

    @Test
    fun aBusyServerOnAFirstSendIsAskedAgainWithTheSameIdAndShowsACalmState() = runUnconfined {
        withBalance(5)
        val holder = holder()
        val busySeen = mutableListOf<Boolean>()
        onWait = { busySeen += it?.uiState?.value?.paid?.serverBusy == true }
        backend.generateReplies += ServerResult.Err(ServerError.OVERLOADED)
        backend.generateReplies += ServerResult.Err(ServerError.OVERLOADED)
        backend.generateReplies += done(4)
        holder.generateOnServer()

        assertEquals(listOf("req0", "req0", "req0"), backend.generated.map { it.requestId })
        assertEquals(listOf(3_000L, 6_000L), waits)
        assertEquals(listOf(true, true), busySeen, "busy, trying again, while it waits")
        val state = holder.uiState.value
        assertIs<RecipeEvent.Written>(state.event)
        assertFalse(state.paid.serverBusy)
        assertNull(state.paid.issue)
        assertEquals(4, state.paid.balance)
    }

    @Test
    fun aServerTooBusyEverToTakeARequestDropsItSoItIsNeverStartedUnasked() = runUnconfined {
        withBalance(5)
        val holder = holder()
        repeat(100) { backend.generateReplies += ServerResult.Err(ServerError.OVERLOADED) }
        holder.generateOnServer()

        val state = holder.uiState.value
        assertEquals(RecipeEvent.ServerFailedLater, state.event, "try later, nothing taken")
        assertNull(state.paid.issue)
        assertNull(state.paid.writing)
        assertFalse(state.paid.serverBusy)
        assertNull(paidRepository.get().pendingGeneration, "the server holds nothing for it: not kept")
        assertTrue(backend.generated.size <= 10, "backed off: ${backend.generated.size} calls")
        assertTrue(waits.all { it in 3_000L..30_000L })

        val calls = backend.generated.size
        now += 120_000
        holder.onAppResume()
        assertEquals(calls, backend.generated.size, "nothing is started in the background")
    }

    @Test
    fun aHeldRequestTheServerStaysTooBusyToAnswerForIsKeptAndFetchedOnTryAgain() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4, charged = true))
        repeat(100) { backend.polls!! += ServerResult.Err(ServerError.OVERLOADED) }
        holder.generateOnServer()

        val state = holder.uiState.value
        assertEquals(ServerIssue.BUSY, state.paid.issue)
        assertNull(state.event, "not an error")
        assertEquals("req0", paidRepository.get().pendingGeneration?.requestId, "the server holds it: kept with its id")

        backend.polls!!.clear()
        backend.polls!! += done(4)
        holder.retryServer()
        assertEquals(listOf("req0"), backend.generated.map { it.requestId }, "fetched, never started again")
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
        assertNull(holder.uiState.value.paid.issue)
    }

    @Test
    fun anEarlierRequestTheServerNeverGotIsLetGoAndOnlyTheNewOneSent() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        holder.updateConfig { it.copy(servings = 4) }

        now += ON_ITS_WAY_MILLIS
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertEquals(listOf("req0", "req1"), backend.generated.map { it.requestId }, "the old ask is never started beside the new one")
        assertEquals(4, backend.generated.last().config.servings)
        assertNull(paidRepository.get().pendingGeneration)
        assertEquals(1, saved.rows.value.size)
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
    }

    @Test
    fun aBusyAnswerWhileAskingAboutAHeldRequestKeepsItAndBacksOff() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4, charged = true))
        backend.polls!! += ServerResult.Err(ServerError.OVERLOADED)
        backend.polls!! += ServerResult.Err(ServerError.OVERLOADED)
        backend.polls!! += done(4)
        holder.generateOnServer()
        assertEquals(listOf(3_000L, 3_000L, 6_000L), waits)
        assertEquals(listOf("req0"), backend.generated.map { it.requestId }, "only asked about, never started again")
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
    }

    @Test
    fun pollsAreNeverCloserThanThreeSecondsAndSlowDownForALongMenu() = runUnconfined {
        withBalance(10)
        backend.polls = ArrayDeque()
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 5, charged = true))
        repeat(20) { backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 5, charged = true)) }
        backend.polls!! += done(5, recipe = null, menu = sampleMenu(3))
        holder.generateOnServer()
        assertTrue(waits.all { it >= POLL_MILLIS })
        assertEquals(SLOW_POLL_MILLIS, waits.last())
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
    }

    @Test
    fun aBlockOrNewCostsOnAPollApplyAtOnceButTheHeldBalanceDoesnt() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        val costs = buildJsonObject {
            put("recipe", 2)
            put("menu2", 4)
            put("menu3", 5)
        }
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 3, charged = true, costs = costs, purchasesBlocked = JsonPrimitive(true)))
        var seen: PaidUiState? = null
        onWait = { seen = it?.uiState?.value?.paid }
        backend.polls!! += done(3)
        holder.generateOnServer()
        assertEquals(true, seen?.purchasesBlocked)
        assertEquals(2, seen?.costs?.recipe)
        assertEquals(5, seen?.balance, "the held balance isn't shown")
        assertFalse(holder.uiState.value.paid.purchasesBlocked, "the final reply has no block: lifted")
    }

    @Test
    fun anEarlierRequestThatFailedAndWasChargedIsAnnounced() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        holder.updateConfig { it.copy(servings = 4) }

        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 4, charged = true))
        backend.generateReplies += done(3)
        holder.generateOnServer()
        assertEquals(PaidEvent.EarlierRefused(1), holder.uiState.value.paid.event)
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
    }

    @Test
    fun anEarlierRequestThatStaysBusyHoldsTheNewOneBackAndSaysBusy() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        holder.updateConfig { it.copy(servings = 4) }
        repeat(100) { backend.polls!! += ServerResult.Err(ServerError.OVERLOADED) }
        holder.generateOnServer()
        assertEquals(listOf("req0"), backend.generated.map { it.requestId }, "the new one isn't sent past the earlier one")
        assertEquals(ServerIssue.BUSY, holder.uiState.value.paid.issue)
        assertEquals("req0", paidRepository.get().pendingGeneration?.requestId)
    }

    @Test
    fun backoffDoublesFromThreeSecondsUpToThirty() {
        assertEquals(listOf(3_000L, 6_000L, 12_000L, 24_000L, 30_000L, 30_000L), (0..5).map(::backoffMillis))
    }

    @Test
    fun wireNamesKeepEveryScriptAndFoldFractions() {
        assertEquals("किवी", cleanWireName("किवी"), "every script is sent as written")
        assertEquals("1/2 lemon", cleanWireName("½ lemon"))
        assertNull(cleanWireName("🍋"))
    }

    @Test
    fun itemsAndAllergensInOtherScriptsAreSentAsWritten() = runUnconfined {
        withBalance(5)
        pantry.value = pantry.value.copy(
            allRows = listOf(row("feta", -1, "Φέτα ΠΟΠ"), row("tofu", 0, "豆腐"), row("milk", 1, "חלב 3%")),
            settings = AppSettings(allergens = setOf("φιστίκια", "花生"))
        )
        val holder = holder()
        backend.generateReplies += done(4)
        holder.generateOnServer()

        assertEquals(listOf("Φέτα ΠΟΠ", "豆腐", "חלב 3%"), backend.generated.single().ingredients.map { it.name })
        assertEquals(setOf("φιστίκια", "花生"), backend.generated.single().allergens.toSet())
    }

    // --- Refused names -------------------------------------------------------------------------

    private fun refusedIngredient(index: Int, rule: String = "INSTRUCTION") =
        ServerResult.Err(ServerError.INVALID_REQUEST, RefusedName(RefusedList.INGREDIENT, index, rule))

    @Test
    fun aRefusedIngredientIsLeftOutOnceWithANewIdAndThePersonIsTold() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += refusedIngredient(1)
        backend.generateReplies += done(4)
        holder.generateOnServer()

        assertEquals(listOf("req0", "req1"), backend.generated.map { it.requestId }, "a changed request needs a new id")
        assertEquals(listOf("Bread", "Greek yoghurt 2%"), backend.generated[1].ingredients.map { it.name })
        assertEquals(backend.generated[0].allergens, backend.generated[1].allergens)
        val event = assertIs<RecipeEvent.Written>(holder.uiState.value.event)
        assertEquals(listOf("Spinach"), event.leftOut)
        assertEquals(4, holder.uiState.value.paid.balance)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun everyRowOfARefusedNameIsLeftOut() = runUnconfined {
        withBalance(5)
        pantry.value = pantry.value.copy(allRows = listOf(row("bread", -1), row("milk1", 0, "Milk"), row("milk2", 1, "milk")))
        val holder = holder()
        backend.generateReplies += refusedIngredient(1)
        backend.generateReplies += done(4)
        holder.generateOnServer()

        assertEquals(listOf("Bread"), backend.generated[1].ingredients.map { it.name }, "the other carton would be refused too")
        assertEquals(listOf("Milk"), assertIs<RecipeEvent.Written>(holder.uiState.value.event).leftOut)
    }

    @Test
    fun aSecondRefusalIsNotRetriedAgain() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += refusedIngredient(0)
        backend.generateReplies += refusedIngredient(0)
        holder.generateOnServer()

        assertEquals(2, backend.generated.size, "one retry, never a loop")
        assertEquals(RecipeEvent.IngredientNotSent("Spinach"), holder.uiState.value.event)
        assertNull(holder.uiState.value.paid.writing)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun aRefusedNameIsLeftOutOfLaterRequestsWithoutAskingAgain() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += refusedIngredient(0)
        backend.generateReplies += done(4)
        holder.generateOnServer()
        holder.consumeEvent()

        backend.generateReplies += done(3)
        holder.generateOnServer()
        assertEquals(3, backend.generated.size)
        assertEquals(listOf("Spinach", "Greek yoghurt 2%"), backend.generated[2].ingredients.map { it.name })
        assertEquals(listOf("Bread"), assertIs<RecipeEvent.Written>(holder.uiState.value.event).leftOut)
    }

    @Test
    fun theOnlyItemRefusedIsNotRetried() = runUnconfined {
        withBalance(5)
        pantry.value = pantry.value.copy(allRows = listOf(row("bread", -1)))
        val holder = holder()
        backend.generateReplies += refusedIngredient(0)
        holder.generateOnServer()

        assertEquals(1, backend.generated.size)
        assertEquals(RecipeEvent.IngredientNotSent("Bread"), holder.uiState.value.event)

        holder.consumeEvent()
        holder.generateOnServer()
        assertEquals(1, backend.generated.size, "known refused: nothing left to send")
        assertEquals(RecipeEvent.IngredientNotSent("Bread"), holder.uiState.value.event)
    }

    @Test
    fun theRetryIsKeptAsPendingWhileItIsOut() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += refusedIngredient(1)
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()

        val pending = paidRepository.get().pendingGeneration
        assertEquals("req1", pending?.requestId)
        assertEquals(listOf("Bread", "Greek yoghurt 2%"), pending?.ingredients?.map { it.name })
    }

    /** An earlier request still waiting for its answer, different from what the form asks now. */
    private fun heldBread() = GenerateRequest(
        requestId = "held",
        kind = WireKind.RECIPE,
        config = legacyWireConfig(RecipeConfig(), "en")!!,
        ingredients = listOf(WireIngredient("Bread", "2026-11-03", 2), WireIngredient("Milk", "2026-11-06", 1)),
        allergens = listOf("peanuts"),
        today = "2026-11-04"
    )

    @Test
    fun aRefusalWhileNobodyWaitsIsNotRetried() = runUnconfined {
        withBalance(5)
        paidRepository = InMemoryRecipePaidRepository(RecipePaidSnapshot(allergenConsent = agreed, balance = 5, pendingGeneration = heldBread(), pendingSinceMillis = now))
        // The recovery on opening the tab finds the server never got it, and sends it.
        backend.polls = ArrayDeque(listOf(ServerResult.Err(ServerError.UNKNOWN_REQUEST)))
        backend.generateReplies += refusedIngredient(0)
        holder()

        assertEquals(listOf("held"), backend.generated.map { it.requestId }, "no new generation started in the background")
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun aNameRefusedWhileSettlingAnEarlierRequestIsLeftOutOfTheNewOne() = runUnconfined {
        withBalance(5)
        paidRepository = InMemoryRecipePaidRepository(RecipePaidSnapshot(allergenConsent = agreed, balance = 5, pendingGeneration = heldBread(), pendingSinceMillis = now))
        // The recovery on opening the tab sends it, as the server never got it; Generate waits for
        // that to settle, and that is where Bread is refused.
        backend.polls = ArrayDeque(listOf(ServerResult.Err(ServerError.UNKNOWN_REQUEST)))
        backend.generateReplies += refusedIngredient(0)
        backend.generateReplies += done(4)
        val gate = CompletableDeferred<Unit>()
        backend.generateGate = gate
        val holder = holder()
        assertEquals(1, backend.generated.size)
        holder.generateOnServer()
        gate.complete(Unit)

        assertEquals(2, backend.generated.size)
        assertEquals(listOf("Spinach", "Greek yoghurt 2%"), backend.generated[1].ingredients.map { it.name })
        assertEquals(listOf("Bread"), assertIs<RecipeEvent.Written>(holder.uiState.value.event).leftOut)
    }

    @Test
    fun aRefusedAllergenIsNeverDroppedAndStopsTheRequest() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.INVALID_REQUEST, RefusedName(RefusedList.ALLERGEN, 0, "INSTRUCTION"))
        holder.generateOnServer()

        assertEquals(1, backend.generated.size, "never sent again without it")
        assertEquals(RecipeEvent.AllergenNotSent("peanuts"), holder.uiState.value.event)
        assertNull(holder.uiState.value.paid.writing)
        assertEquals(5, holder.uiState.value.paid.balance)
        assertNull(paidRepository.get().pendingGeneration)

        holder.consumeEvent()
        holder.generateOnServer()
        assertEquals(1, backend.generated.size, "known refused: not sent at all")
        assertEquals(RecipeEvent.AllergenNotSent("peanuts"), holder.uiState.value.event)
    }

    @Test
    fun moreAllergensThanTheServerTakesStopTheRequestRatherThanDropAny() = runUnconfined {
        withBalance(5)
        val many = (1..MAX_REQUEST_ALLERGENS + 1).map { "allergen $it" }.toSet()
        pantry.value = pantry.value.copy(settings = AppSettings(allergens = many))
        val holder = holder()
        holder.generateOnServer()

        assertTrue(backend.generated.isEmpty(), "never sent with one left out")
        assertEquals(RecipeEvent.TooManyAllergens(MAX_REQUEST_ALLERGENS + 1, MAX_REQUEST_ALLERGENS), holder.uiState.value.event)
        assertNull(holder.uiState.value.paid.writing)
        assertEquals(5, holder.uiState.value.paid.balance)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun allergensThatCleanToTheSameNameAreSentAndCountedOnce() = runUnconfined {
        withBalance(5)
        val many = (1..MAX_REQUEST_ALLERGENS).map { "allergen $it" }.toSet()
        // A fullwidth copy and one with a zero-width space clean to names already in the list.
        pantry.value = pantry.value.copy(settings = AppSettings(allergens = many + "\uFF41llergen 1" + "aller\u200Bgen 2"))
        val holder = holder()
        holder.generateOnServer()

        assertEquals(1, backend.generated.size, "not refused as too many")
        assertEquals(many, backend.generated[0].allergens.toSet())
        assertEquals(MAX_REQUEST_ALLERGENS, backend.generated[0].allergens.size)
    }

    @Test
    fun exactlyAsManyAllergensAsTheServerTakesAreAllSent() = runUnconfined {
        withBalance(5)
        val many = (1..MAX_REQUEST_ALLERGENS).map { "allergen $it" }.toSet()
        pantry.value = pantry.value.copy(settings = AppSettings(allergens = many))
        val holder = holder()
        holder.generateOnServer()

        assertEquals(1, backend.generated.size)
        assertEquals(many, backend.generated[0].allergens.toSet())
    }

    @Test
    fun anAllergenCleaningWouldDropOrShortenIsNeverSentWithout() = runUnconfined {
        withBalance(5)
        for (allergen in listOf("Schalenfruchtunverträglichkeit", "Жq", "one two three four five six seven eight nine")) {
            pantry.value = pantry.value.copy(settings = AppSettings(allergens = setOf("milk", allergen)))
            val holder = holder()
            holder.generateOnServer()

            assertTrue(backend.generated.isEmpty(), allergen)
            assertEquals(RecipeEvent.AllergenNotSent(allergen), holder.uiState.value.event, allergen)
        }
    }

    @Test
    fun anInvalidRequestWithoutAFieldIsNotRetried() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.INVALID_REQUEST)
        holder.generateOnServer()
        assertEquals(1, backend.generated.size)
        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
    }

    @Test
    fun refusedFieldsAreReadFromTheContractsDetails() {
        assertEquals(RefusedName(RefusedList.INGREDIENT, 3, "SCRIPT"), refusedNameOf("ingredients[3].name", "SCRIPT"))
        assertEquals(RefusedName(RefusedList.ALLERGEN, 0, "INSTRUCTION"), refusedNameOf("allergens[0]", "INSTRUCTION"))
        assertNull(refusedNameOf("config.servings", null))
        assertNull(refusedNameOf(null, "SCRIPT"))
        assertNull(refusedNameOf("ingredients[x].name", "SCRIPT"))
    }

    @Test
    fun aPurchaseRefusedAsAnotherAccountsWithNoUserKeyIsStillShownAsElsewhere() = runUnconfined {
        withBalance(5)
        account.mutableState.value = AccountState(AccountKind.ANONYMOUS)
        val holder = holder()
        backend.verifyReplies += ServerResult.Err(ServerError.PURCHASE_ACCOUNT_MISMATCH)
        store.updates.emit(StoreUpdate.Purchases(listOf(StorePurchase("tok", listOf("recipes_10"), 1, pending = false))))
        assertEquals(10, holder.uiState.value.paid.elsewhereRecipes)
        assertEquals(0, holder.uiState.value.paid.unconfirmedRecipes)
        now += 120_000
        holder.onAppResume()
        assertEquals(listOf("tok"), backend.verified, "not sent again")
    }

    @Test
    fun aRateLimitWhileAskingAboutAHeldRequestWaitsAMinute() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4, charged = true))
        backend.polls!! += ServerResult.Err(ServerError.RATE_LIMITED)
        backend.polls!! += done(4)
        holder.generateOnServer()
        assertEquals(listOf(POLL_MILLIS, RATE_LIMIT_WAIT_MILLIS), waits)
    }

    @Test
    fun theClientsOwnNamesAreNeverReadAsServerReasons() {
        for (name in listOf("OVERLOADED", "OFFLINE", "UNAUTHENTICATED", "CALLABLE_MISSING", "UNKNOWN")) {
            assertEquals(ServerError.UNKNOWN, ServerError.fromReason(name, ServerError.INTERNAL), name)
        }
        assertEquals(ServerError.STORE_MISMATCH, ServerError.fromReason("STORE_MISMATCH", ServerError.INTERNAL))
        assertEquals(ServerError.ALLERGEN_CONSENT_REQUIRED, ServerError.fromReason("ALLERGEN_CONSENT_REQUIRED", ServerError.INTERNAL))
    }

    // --- Allergen consent ------------------------------------------------------------------

    private fun withoutConsent(balance: Int = 12, record: AllergenConsentRecord? = null) {
        withBalance(balance)
        paidRepository = InMemoryRecipePaidRepository(RecipePaidSnapshot(balance = balance, allergenConsent = record))
    }

    @Test
    fun allergensAreNotSentBeforeTheConsentStepAndAreSentWithTheFlagAfterIt() = runUnconfined {
        withoutConsent()
        val holder = holder()
        holder.generateOnServer()
        assertTrue(backend.generated.isEmpty(), "nothing goes to the server before the step")
        assertEquals(ConsentPrompt.BEFORE_WRITING, holder.uiState.value.paid.consentPrompt)
        assertNull(holder.uiState.value.paid.writing)

        backend.generateReplies += done(11)
        now = 5_000_000L
        holder.agreeToAllergenConsent()
        val request = backend.generated.single()
        assertEquals(listOf("peanuts"), request.allergens)
        assertEquals(true, request.allergenConsent)
        assertNull(holder.uiState.value.paid.consentPrompt)
        assertEquals(AllergenConsentRecord(agreed = true, atMillis = 5_000_000L, version = ALLERGEN_CONSENT_VERSION), paidRepository.get().allergenConsent)
        assertEquals(paidRepository.get().allergenConsent, holder.uiState.value.paid.allergenConsent)
    }

    @Test
    fun aRefusalIsRememberedAndBlocksTheServerWithoutAskingOnEveryTap() = runUnconfined {
        withoutConsent()
        val holder = holder()
        holder.generateOnServer()
        holder.declineAllergenConsent()
        assertNull(holder.uiState.value.paid.consentPrompt)
        assertEquals(false, paidRepository.get().allergenConsent?.agreed)

        holder.generateOnServer()
        assertNull(holder.uiState.value.paid.consentPrompt, "not asked again after a refusal")
        assertEquals(RecipeEvent.AllergenConsentDeclined, holder.uiState.value.event)
        assertTrue(backend.generated.isEmpty(), "never sent with the allergens left out either")
    }

    @Test
    fun emptyingTheAllergenListForgetsARefusalSoNewAllergensAreAskedAbout() = runUnconfined {
        withoutConsent(record = AllergenConsentRecord(agreed = false, atMillis = 1, version = ALLERGEN_CONSENT_VERSION))
        val holder = holder()
        pantry.value = pantry.value.copy(settings = AppSettings(allergens = emptySet()))
        assertNull(paidRepository.get().allergenConsent)

        // No allergens: no step, no flag.
        backend.generateReplies += done(11)
        holder.generateOnServer()
        assertEquals(emptyList(), backend.generated.single().allergens)
        assertNull(backend.generated.single().allergenConsent)

        pantry.value = pantry.value.copy(settings = AppSettings(allergens = setOf("sesame")))
        holder.generateOnServer()
        assertEquals(ConsentPrompt.BEFORE_WRITING, holder.uiState.value.paid.consentPrompt)
        assertEquals(1, backend.generated.size)
    }

    @Test
    fun aConsentSurvivesAnEmptiedListAndANewerWordingAsksAgain() = runUnconfined {
        withoutConsent(record = AllergenConsentRecord(agreed = true, atMillis = 1, version = ALLERGEN_CONSENT_VERSION - 1))
        val holder = holder()
        pantry.value = pantry.value.copy(settings = AppSettings(allergens = emptySet()))
        assertEquals(true, paidRepository.get().allergenConsent?.agreed, "a consent is not forgotten with the list")
        pantry.value = pantry.value.copy(settings = AppSettings(allergens = setOf("peanuts")))
        holder.generateOnServer()
        assertEquals(ConsentPrompt.BEFORE_WRITING, holder.uiState.value.paid.consentPrompt, "an older wording is asked again")
        assertTrue(backend.generated.isEmpty())
    }

    @Test
    fun withdrawingInRecipeSettingsBlocksAndTurningItBackOnAsksFirst() = runUnconfined {
        withBalance(12)
        val holder = holder()
        holder.setAllergenConsent(false)
        assertEquals(false, paidRepository.get().allergenConsent?.agreed)
        holder.generateOnServer()
        assertEquals(RecipeEvent.AllergenConsentDeclined, holder.uiState.value.event)
        assertTrue(backend.generated.isEmpty())

        holder.setAllergenConsent(true)
        assertEquals(ConsentPrompt.FROM_SETTINGS, holder.uiState.value.paid.consentPrompt)
        assertEquals(false, paidRepository.get().allergenConsent?.agreed, "the switch alone is not a consent")
        holder.agreeToAllergenConsent()
        assertEquals(true, paidRepository.get().allergenConsent?.agreed)
        assertTrue(backend.generated.isEmpty(), "agreeing from settings writes nothing")
    }

    @Test
    fun aKeptRequestTheServerRefusesForWantOfConsentIsDropped() = runUnconfined {
        withBalance(12)
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.ALLERGEN_CONSENT_REQUIRED)
        holder.generateOnServer()
        assertNull(paidRepository.get().pendingGeneration)
        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
        assertEquals(12, holder.uiState.value.paid.balance)
    }

    // --- Deleting the recipes kept on this device (anonymous) ---------------------------------

    @Test
    fun recipesOnThisDeviceAreDeletedFromTheServerWithoutASignIn() = runUnconfined {
        withBalance(7)
        account.freshSignInNeeded = true
        val holder = holder()
        backend.deleteReplies += ServerResult.Ok(DeleteReply())
        holder.deleteAccount()

        val paid = holder.uiState.value.paid
        assertEquals(1, backend.deleteCalls)
        assertEquals(0, account.reauths, "an anonymous user has no sign-in to repeat")
        assertEquals(1, account.signOuts)
        assertEquals(AccountKind.NONE, paid.account.kind, "back to never having bought")
        assertNull(paid.balance)
        assertNull(paidRepository.get().balance)
        assertEquals(PaidEvent.DeviceDataDeleted, paid.event)
        assertFalse(paid.accountBusy)
        assertFalse(paid.appleLinkLeft)
        assertTrue(paid.deletionTried)
        assertEquals(0, account.anonymousCreated, "no user is made again")
    }

    @Test
    fun anInstallWithNoRecipesLeftCanStillDeleteItsData() = runUnconfined {
        for (balance in listOf(0, -3)) {
            withBalance(balance)
            backend.deleteCalls = 0
            val holder = holder()
            backend.deleteReplies += ServerResult.Ok(DeleteReply())
            holder.deleteAccount()
            assertEquals(1, backend.deleteCalls, "balance $balance")
            assertEquals(PaidEvent.DeviceDataDeleted, holder.uiState.value.paid.event)
        }
    }

    @Test
    fun withNoUserThereIsNothingToDeleteAndNoUserIsMade() = runUnconfined {
        val holder = holder()
        holder.deleteAccount()
        assertEquals(0, backend.deleteCalls)
        assertEquals(0, account.anonymousCreated)
        assertNull(holder.uiState.value.paid.event)
        assertFalse(holder.uiState.value.paid.deletionTried)
    }

    @Test
    fun deletionWaitsWhileAPurchaseIsUnconfirmedOrItsPaymentIsUnderWay() = runUnconfined {
        for (kind in listOf(AccountKind.ANONYMOUS, AccountKind.SIGNED_IN)) {
            for (snapshot in listOf(
                RecipePaidSnapshot(allergenConsent = agreed, balance = 4, unverified = listOf(UnverifiedPurchase("tok", 10))),
                RecipePaidSnapshot(allergenConsent = agreed, balance = 4, paymentPending = true)
            )) {
                account = FakeAccount(kind)
                paidRepository = InMemoryRecipePaidRepository(snapshot)
                backend.deleteCalls = 0
                backend.balance = ServerResult.Ok(4)
                // Still unconfirmed whenever it is asked about.
                backend.verifyReplies.clear()
                repeat(4) { backend.verifyReplies += ServerResult.Err(ServerError.OFFLINE) }
                store.held = null
                val holder = holder()
                assertTrue(holder.uiState.value.paid.deletionWaitsForPurchase, "$kind $snapshot")
                holder.deleteAccount()
                val paid = holder.uiState.value.paid
                assertEquals(0, backend.deleteCalls, "a paid purchase tied to this account would be stranded")
                assertEquals(PaidEvent.DeletionWaitsForPurchase, paid.event)
                assertEquals(0, account.signOuts)
                assertEquals(0, account.reauths)
                assertEquals(4, paid.balance)
                assertTrue(paid.deletionTried, "no rating request after trying either")
            }
        }
    }

    @Test
    fun aPurchaseBelongingToAnotherAccountDoesNotHoldDeletionBack() = runUnconfined {
        account = FakeAccount(AccountKind.ANONYMOUS)
        paidRepository = InMemoryRecipePaidRepository(
            RecipePaidSnapshot(allergenConsent = agreed, balance = 2, unverified = listOf(UnverifiedPurchase("tok", 10, refusedFor = "key-ANONYMOUS")))
        )
        store.held = null
        val holder = holder()
        assertEquals(10, holder.uiState.value.paid.elsewhereRecipes)
        assertFalse(holder.uiState.value.paid.deletionWaitsForPurchase)
        backend.deleteReplies += ServerResult.Ok(DeleteReply())
        holder.deleteAccount()
        assertEquals(1, backend.deleteCalls)
        assertEquals(PaidEvent.DeviceDataDeleted, holder.uiState.value.paid.event)
    }

    @Test
    fun deletingRecipesOnThisDeviceWhileOneIsWrittenOrOfflineKeepsThem() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.deleteReplies += ServerResult.Err(ServerError.BUSY)
        holder.deleteAccount()
        assertEquals(PaidEvent.AccountBusy, holder.uiState.value.paid.event)
        holder.consumePaidEvent()

        backend.deleteReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.deleteAccount()
        val paid = holder.uiState.value.paid
        assertEquals(PaidEvent.AccountActionFailed, paid.event)
        assertEquals(ServerIssue.OFFLINE, paid.issue)
        assertEquals(0, account.signOuts)
        assertEquals(AccountKind.ANONYMOUS, paid.account.kind)
        assertEquals(5, paid.balance)
        assertFalse(paid.accountBusy)
    }

    @Test
    fun anInstallAlreadyDeletedElsewhereEndsUpWithoutAUser() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.deleteReplies += ServerResult.Err(ServerError.ACCOUNT_CLOSED)
        holder.deleteAccount()
        assertEquals(PaidEvent.DeviceDataDeleted, holder.uiState.value.paid.event)
        assertEquals(AccountKind.NONE, holder.uiState.value.paid.account.kind)
        assertNull(holder.uiState.value.paid.balance)
    }

    // --- Apple's link after deletion -------------------------------------------------------

    @Test
    fun theAppleInstructionShowsOnlyWhenTheServerSaysTheLinkStayed() = runUnconfined {
        withBalance(3, AccountKind.SIGNED_IN)
        account = FakeAccount(AccountKind.SIGNED_IN, setOf(SignInProvider.GOOGLE, SignInProvider.APPLE))
        val holder = holder()
        backend.deleteReplies += ServerResult.Ok(DeleteReply(appleLinkRemoved = false))
        holder.deleteAccount()
        assertEquals(PaidEvent.AccountDeleted, holder.uiState.value.paid.event)
        assertTrue(holder.uiState.value.paid.appleLinkLeft)
        holder.dismissAppleLinkNotice()
        assertFalse(holder.uiState.value.paid.appleLinkLeft)
    }

    @Test
    fun aRemovedOrAbsentAppleLinkSaysNothingExtra() = runUnconfined {
        for (reply in listOf(DeleteReply(appleLinkRemoved = true), DeleteReply())) {
            withBalance(3, AccountKind.SIGNED_IN)
            account = FakeAccount(AccountKind.SIGNED_IN, setOf(SignInProvider.GOOGLE, SignInProvider.APPLE))
            val holder = holder()
            backend.deleteReplies += ServerResult.Ok(reply)
            holder.deleteAccount()
            assertEquals(PaidEvent.AccountDeleted, holder.uiState.value.paid.event)
            assertFalse(holder.uiState.value.paid.appleLinkLeft, "$reply")
        }
    }

    // --- Multi-choice config, NOT_ENOUGH_ITEMS, exact past-date warnings ----------------------

    private fun withMultiChoiceServer(balance: Int, takes: Boolean) {
        withBalance(balance)
        paidRepository = InMemoryRecipePaidRepository(
            RecipePaidSnapshot(allergenConsent = agreed, balance = balance, serverTakesMultiChoice = takes)
        )
        backend.balanceMultiChoice = takes
    }

    @Test
    fun aServerThatSaysSoGetsTheMultiChoiceConfig() = runUnconfined {
        withMultiChoiceServer(5, takes = true)
        val holder = holder()
        holder.updateConfig {
            it.copy(minMinutes = 20, maxMinutes = 45, mealTypes = setOf(RecipeMealType.DINNER, RecipeMealType.LUNCH), diets = setOf(RecipeDiet.GLUTEN_FREE, RecipeDiet.VEGETARIAN))
        }
        backend.generateReplies += done(4)
        holder.generateOnServer()
        val config = backend.generated.single().config
        assertEquals(WireConfig(minMinutes = 20, maxMinutes = 45, mealTypes = listOf(RecipeMealType.LUNCH, RecipeMealType.DINNER), diets = listOf(RecipeDiet.VEGETARIAN, RecipeDiet.GLUTEN_FREE), language = "en"), config)
        val json = RecipeJson.encodeToString(GenerateRequest.serializer(), backend.generated.single())
        assertTrue(json.contains("\"mealType\":null") && json.contains("\"diet\":null"), "an old server refuses it rather than reading part of it: $json")
    }

    @Test
    fun aServerThatDoesntGetsTheClosestLegacyValues() = runUnconfined {
        withMultiChoiceServer(5, takes = false)
        val holder = holder()
        holder.updateConfig {
            it.copy(minMinutes = 20, maxMinutes = 45, mealTypes = setOf(RecipeMealType.DINNER, RecipeMealType.LUNCH), diets = setOf(RecipeDiet.VEGETARIAN, RecipeDiet.DAIRY_FREE))
        }
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertEquals(
            WireConfig(maxMinutes = 30, mealType = RecipeMealType.ANY, diet = RecipeDiet.VEGAN, language = "en"),
            backend.generated.single().config
        )
    }

    @Test
    fun glutenFreeWithAnotherDietIsNeverSentToAServerThatCantTakeBoth() = runUnconfined {
        withMultiChoiceServer(5, takes = false)
        val holder = holder()
        holder.updateConfig { it.copy(diets = setOf(RecipeDiet.VEGETARIAN, RecipeDiet.GLUTEN_FREE)) }
        holder.generateOnServer()
        assertEquals(RecipeEvent.DietsNeedServerUpdate, holder.uiState.value.event)
        assertTrue(backend.generated.isEmpty())
        assertEquals(5, holder.uiState.value.paid.balance)
    }

    @Test
    fun aMultiChoiceRequestRefusedAsInvalidAsksForTheServersFlagsAgain() = runUnconfined {
        withMultiChoiceServer(5, takes = true)
        val holder = holder()
        holder.updateConfig { it.copy(diets = setOf(RecipeDiet.VEGETARIAN, RecipeDiet.GLUTEN_FREE)) }
        // A server rolled back to one that reads only the legacy config.
        backend.balanceMultiChoice = false
        backend.generateReplies += ServerResult.Err(ServerError.INVALID_REQUEST)
        val before = backend.balanceCalls
        holder.generateOnServer()
        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
        assertEquals(before + 1, backend.balanceCalls)
        holder.consumeEvent()
        holder.generateOnServer()
        assertEquals(RecipeEvent.DietsNeedServerUpdate, holder.uiState.value.event, "the next try knows the server can't take both")
        assertEquals(1, backend.generated.size)
    }

    // --- Danish, only to a server that says acceptsDanish ---------------------------------------

    private fun withDanishServer(balance: Int, takes: Boolean) {
        withBalance(balance)
        paidRepository = InMemoryRecipePaidRepository(
            RecipePaidSnapshot(allergenConsent = agreed, balance = balance, serverTakesDanish = takes)
        )
        backend.balanceDanish = takes
    }

    @Test
    fun danishIsNeverSentToAServerThatDoesntWriteIt() = runUnconfined {
        withDanishServer(5, takes = false)
        val holder = holder()
        holder.updateConfig { it.copy(language = "da") }
        holder.generateOnServer()
        assertEquals(RecipeEvent.LanguageNeedsServerUpdate, holder.uiState.value.event)
        assertTrue(backend.generated.isEmpty(), "never another language in its place")
        assertEquals(5, holder.uiState.value.paid.balance)
    }

    @Test
    fun aServerThatSaysSoGetsDanish() = runUnconfined {
        withDanishServer(5, takes = true)
        val holder = holder()
        holder.updateConfig { it.copy(language = "da") }
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertEquals("da", backend.generated.single().config.language)
    }

    @Test
    fun aDanishRequestRefusedAsInvalidAsksForTheServersFlagsAgain() = runUnconfined {
        withDanishServer(5, takes = true)
        val holder = holder()
        holder.updateConfig { it.copy(language = "da") }
        // A server rolled back to one from before Danish.
        backend.balanceDanish = false
        backend.generateReplies += ServerResult.Err(ServerError.INVALID_REQUEST)
        val before = backend.balanceCalls
        holder.generateOnServer()
        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
        assertEquals(before + 1, backend.balanceCalls)
        assertFalse(paidRepository.get().serverTakesDanish)
        holder.consumeEvent()
        holder.generateOnServer()
        assertEquals(RecipeEvent.LanguageNeedsServerUpdate, holder.uiState.value.event, "the next try knows the server doesn't write Danish")
        assertEquals(1, backend.generated.size)
    }

    @Test
    fun notEnoughItemsTakesNothingAndTheNextTryIsANewRequest() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.NOT_ENOUGH_ITEMS)
        holder.generateOnServer()
        assertEquals(RecipeEvent.NotEnoughItems(menu = false), holder.uiState.value.event)
        assertEquals(5, holder.uiState.value.paid.balance)
        assertNull(paidRepository.get().pendingGeneration)
        holder.consumeEvent()
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertEquals(2, backend.generated.size)
        assertTrue(backend.generated[0].requestId != backend.generated[1].requestId)
    }

    @Test
    fun aMenuThatHasNotEnoughSaysSo() = runUnconfined {
        withBalance(10)
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        backend.generateReplies += ServerResult.Err(ServerError.NOT_ENOUGH_ITEMS)
        holder.generateOnServer()
        assertEquals(RecipeEvent.NotEnoughItems(menu = true), holder.uiState.value.event)
    }

    @Test
    fun withItemIndicesTheWarningNamesOnlyWhatTheDishUses() = runUnconfined {
        withBalance(5)
        val holder = holder()
        // Bread (index 0) is past its date; this dish uses only the spinach (index 1).
        val usesSpinach = sampleRecipe.copy(ingredients = listOf(RecipeIngredient("100 g", "spinach", fromPantry = true, pantryIndex = 1)))
        backend.generateReplies += done(4, recipe = usesSpinach)
        holder.generateOnServer()
        assertEquals(emptyList<PastDateItem>(), saved.rows.value.single().recipe?.pastDate)

        val usesBread = sampleRecipe.copy(ingredients = listOf(RecipeIngredient("2", "bread", fromPantry = true, pantryIndex = 0)))
        backend.generateReplies += done(3, recipe = usesBread)
        holder.consumeEvent()
        holder.generateOnServer()
        assertEquals(setOf<List<PastDateItem>?>(emptyList(), listOf(PastDateItem("Bread", 1))), saved.rows.value.mapTo(HashSet()) { it.recipe?.pastDate })
    }

    // --- Every reply that carries a balance says whether the server writes Danish -------------

    private fun danishFlag(says: Boolean) = if (says) JsonPrimitive(true) else null

    private fun withDanishFlag(balance: Int, takes: Boolean) {
        withBalance(balance)
        paidRepository = InMemoryRecipePaidRepository(RecipePaidSnapshot(allergenConsent = agreed, balance = balance, serverTakesDanish = takes))
        // getBalance keeps saying the old value, so only the reply under test can change it.
        backend.balanceDanish = takes
    }

    private fun TestScope.generateReplySetsDanish(status: GenerateStatus, before: Boolean) {
        withDanishFlag(5, takes = before)
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(
            GenerateReply(status, recipe = sampleRecipe.takeIf { status == GenerateStatus.DONE }, balance = 4, charged = status == GenerateStatus.DONE, acceptsDanish = danishFlag(!before))
        )
        holder.generateOnServer()
        assertEquals(1, backend.generated.size)
        assertEquals(!before, paidRepository.get().serverTakesDanish, "$status: from $before")
    }

    @Test
    fun aWrittenRecipeSaysTheServerNowWritesDanish() = runUnconfined { generateReplySetsDanish(GenerateStatus.DONE, before = false) }

    @Test
    fun aWrittenRecipeFromARolledBackServerClearsDanish() = runUnconfined { generateReplySetsDanish(GenerateStatus.DONE, before = true) }

    @Test
    fun aFailedGenerationSaysTheServerNowWritesDanish() = runUnconfined { generateReplySetsDanish(GenerateStatus.FAILED, before = false) }

    @Test
    fun aFailedGenerationFromARolledBackServerClearsDanish() = runUnconfined { generateReplySetsDanish(GenerateStatus.FAILED, before = true) }

    @Test
    fun aGenerationStillBeingWrittenSaysTheServerWritesDanish() = runUnconfined {
        withDanishFlag(5, takes = false)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4, charged = true, acceptsDanish = JsonPrimitive(true)))
        // The poll is lost: what IN_PROGRESS said is what stays.
        backend.polls!! += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()

        assertEquals(listOf("req0"), backend.polled)
        assertTrue(paidRepository.get().serverTakesDanish)
    }

    @Test
    fun aPollsAnswerSaysTheServerWritesDanish() = runUnconfined {
        withDanishFlag(5, takes = false)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4, charged = true))
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.DONE, recipe = sampleRecipe, balance = 4, charged = true, acceptsDanish = JsonPrimitive(true)))
        holder.generateOnServer()

        assertEquals(listOf("req0"), backend.polled)
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
        assertTrue(paidRepository.get().serverTakesDanish)
    }

    private suspend fun TestScope.verifyReplySetsDanish(before: Boolean) {
        account = FakeAccount(AccountKind.ANONYMOUS)
        paidRepository = InMemoryRecipePaidRepository(RecipePaidSnapshot(allergenConsent = agreed, balance = 0, serverTakesDanish = before))
        backend.balanceDanish = before
        val holder = holder()
        backend.verifyReplies += ServerResult.Ok(VerifyReply(VerifyStatus.GRANTED, 10, acceptsDanish = danishFlag(!before)))
        store.updates.emit(StoreUpdate.Purchases(listOf(StorePurchase("tok", listOf("recipes_10"), 1, pending = false))))

        assertEquals(listOf("tok"), backend.verified)
        assertEquals(10, holder.uiState.value.paid.balance)
        assertEquals(!before, paidRepository.get().serverTakesDanish, "from $before")
    }

    @Test
    fun aVerifiedPurchaseSaysTheServerNowWritesDanish() = runUnconfined { verifyReplySetsDanish(before = false) }

    @Test
    fun aVerifiedPurchaseFromARolledBackServerClearsDanish() = runUnconfined { verifyReplySetsDanish(before = true) }

    private fun TestScope.mergeReplySetsDanish(before: Boolean) {
        withDanishFlag(-3, takes = before)
        val holder = holder()
        account.mergeResult = ServerResult.Ok(MergeReply(balance = 35, moved = -3, acceptsDanish = !before))
        account.signInResults += SignInResult.NeedsMerge(FakeMerge(accountBalance = 38))
        holder.signIn(SignInProvider.GOOGLE)

        assertEquals(35, holder.uiState.value.paid.balance)
        assertEquals(!before, paidRepository.get().serverTakesDanish, "from $before")
    }

    @Test
    fun aJoinSaysTheServerNowWritesDanish() = runUnconfined { mergeReplySetsDanish(before = false) }

    @Test
    fun aJoinWithARolledBackServerClearsDanish() = runUnconfined { mergeReplySetsDanish(before = true) }

    @Test
    fun onlyAJsonTrueSaysAServerTakesSomething() {
        val readers = listOf(::acceptsDanishOf, ::acceptsMultiChoiceConfigOf, ::acceptsOptionalIngredientsOf, ::purchasesBlockedOf)
        val no = listOf(null, kotlinx.serialization.json.JsonNull, JsonPrimitive(false), JsonPrimitive("true"), JsonPrimitive(1), JsonPrimitive(0), buildJsonObject { put("value", true) })
        for (read in readers) {
            assertTrue(read(JsonPrimitive(true)), "$read: true")
            for (value in no) assertFalse(read(value), "$read: $value")
        }
    }

    // --- Menu sets: days and one course, only to a server that says acceptsMenuDays ----------

    /** The server's default table (functions/CONTRACT.md "Costs"). */
    private val menuSetTable: Map<Int, Map<Int, Int>> = (1..4).associateWith { days -> (1..3).associateWith { courses -> days + courses - 1 } }

    private fun withMenuSets(balance: Int, takes: Boolean, table: Map<Int, Map<Int, Int>> = menuSetTable) {
        withBalance(balance)
        paidRepository = InMemoryRecipePaidRepository(
            RecipePaidSnapshot(
                allergenConsent = agreed,
                balance = balance,
                costs = RecipeCosts(menuSets = if (takes) table else emptyMap()),
                serverTakesMenuDays = takes
            )
        )
        backend.balanceMenuDays = takes
        backend.balanceCosts = RecipeCosts(menuSets = if (takes) table else emptyMap())
    }

    private fun menuOf(days: Int, courses: Int): Menu = Menu(
        (0 until days).map { day ->
            MenuDay(
                date = LocalDate(2026, 11, 4 + day),
                uses = listOf("bread"),
                courses = (if (courses == 1) listOf(MenuCourseKind.MAIN) else MenuCourseKind.entries.take(courses))
                    .map { MenuCourse(it, sampleRecipe.copy(title = "Dish $day $it")) }
            )
        }
    )

    @Test
    fun beforeTheServerSaysSoEveryMenuIsAThreeDayOneOfTwoOrThreeCourses() = runUnconfined {
        withMenuSets(10, takes = false)
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        holder.setDays(2)
        holder.setCourses(1)
        val state = holder.uiState.value
        assertEquals(emptyList(), state.menuDayOptions, "no Days choice")
        assertEquals(listOf(2, 3), state.menuCourseOptions)
        assertEquals(3, state.menuDays)
        assertEquals(3, state.menuCourses)
        assertEquals(5, state.serverCost, "menu3")

        backend.generateReplies += done(5, recipe = null, menu = menuOf(3, 3))
        holder.generateOnServer()
        val sent = backend.generated.single()
        assertNull(sent.days)
        assertEquals(3, sent.courses)
        val json = RecipeJson.encodeToString(GenerateRequest.serializer(), sent)
        assertFalse("\"days\"" in json, "the legacy request: $json")
    }

    @Test
    fun aServerThatWritesMenuSetsGetsTheDaysAndOneCourse() = runUnconfined {
        withMenuSets(10, takes = true)
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        assertEquals(listOf(1, 2, 3, 4), holder.uiState.value.menuDayOptions)
        assertEquals(listOf(1, 2, 3), holder.uiState.value.menuCourseOptions)
        holder.setDays(1)
        holder.setCourses(1)
        val state = holder.uiState.value
        assertEquals(1, state.menuDays)
        assertEquals(1, state.menuCourses)
        assertEquals(1, state.serverCost, "menuSets 1 x 1")

        backend.generateReplies += done(9, recipe = null, menu = menuOf(1, 1))
        holder.generateOnServer()
        val sent = backend.generated.single()
        assertEquals(1, sent.days)
        assertEquals(1, sent.courses)
        assertTrue("\"days\":1" in RecipeJson.encodeToString(GenerateRequest.serializer(), sent))
        val written = holder.uiState.value.saved.single()
        assertEquals(1, written.menu!!.days.size)
        assertEquals("Menu for one day", written.title)
    }

    @Test
    fun threeDaysIsStillTheLegacyRequestToAServerThatWritesMenuSets() = runUnconfined {
        withMenuSets(10, takes = true)
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        holder.setDays(4)
        holder.setDays(3)
        holder.setCourses(2)
        assertEquals(4, holder.uiState.value.serverCost, "menuSets 3 x 2")
        backend.generateReplies += done(6, recipe = null, menu = menuOf(3, 2))
        holder.generateOnServer()
        assertNull(backend.generated.single().days, "3 is never sent")
        assertEquals(2, backend.generated.single().courses)
    }

    @Test
    fun aCombinationWithoutAPriceIsNotOffered() = runUnconfined {
        // A table without 4 days and without one course for 3 days.
        withMenuSets(10, takes = true, table = mapOf(1 to mapOf(1 to 1, 2 to 2), 2 to mapOf(2 to 3), 3 to mapOf(2 to 4, 3 to 5)))
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        holder.setCourses(2)
        assertEquals(listOf(1, 2, 3), holder.uiState.value.menuDayOptions, "no price for 4 days")
        holder.setDays(4)
        assertEquals(3, holder.uiState.value.menuDays)
        holder.setDays(1)
        assertEquals(listOf(1, 2), holder.uiState.value.menuCourseOptions, "1 day has no third course")
        holder.setCourses(1)
        assertEquals(1, holder.uiState.value.menuCourses)
        assertEquals(listOf(1), holder.uiState.value.menuDayOptions, "one course only for 1 day")
    }

    @Test
    fun aMenuSetRefusedAsInvalidClearsTheFlag() = runUnconfined {
        withMenuSets(10, takes = true)
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        holder.setDays(2)
        // The server was rolled back: it refuses `days`, and its balance no longer says it takes them.
        backend.balanceMenuDays = false
        backend.balanceCosts = RecipeCosts()
        backend.generateReplies += ServerResult.Err(ServerError.INVALID_REQUEST)
        holder.generateOnServer()

        assertEquals(2, backend.generated.single().days)
        assertFalse(paidRepository.get().serverTakesMenuDays)
        assertFalse(holder.uiState.value.paid.menuSets)
        assertEquals(emptyList(), holder.uiState.value.menuDayOptions)
        assertEquals(3, holder.uiState.value.menuDays)
        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)

        // Try again: a 3-day menu, the legacy request.
        holder.consumeEvent()
        backend.generateReplies += done(5, recipe = null, menu = menuOf(3, 3))
        holder.generateOnServer()
        assertNull(backend.generated.last().days)
    }

    @Test
    fun oneCourseRefusedAsInvalidClearsTheFlagToo() = runUnconfined {
        withMenuSets(10, takes = true)
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        holder.setCourses(1)
        backend.balanceMenuDays = false
        backend.generateReplies += ServerResult.Err(ServerError.INVALID_REQUEST)
        holder.generateOnServer()

        assertEquals(1, backend.generated.single().courses)
        assertNull(backend.generated.single().days)
        assertFalse(paidRepository.get().serverTakesMenuDays)
        assertEquals(listOf(2, 3), holder.uiState.value.menuCourseOptions)
        assertEquals(2, holder.uiState.value.menuCourses, "one course falls back to two, as on iOS")
        assertEquals(3, holder.uiState.value.menuDays)
    }

    private fun menuState(days: Int, courses: Int, sets: Boolean, table: Map<Int, Map<Int, Int>> = menuSetTable) = RecipeUiState(
        mode = RecipeMode.MENU,
        days = days,
        courses = courses,
        paid = PaidUiState(available = true, balance = 20, menuSets = sets, costs = RecipeCosts(menuSets = if (sets) table else emptyMap()))
    )

    @Test
    fun theMenuAskedForFallsBackAsOnIos() {
        fun asked(state: RecipeUiState) = state.menuDays to state.menuCourses
        // Without the capability: 3 days, the chosen courses if 2 or 3, else 2.
        assertEquals(3 to 3, asked(menuState(4, 3, sets = false)))
        assertEquals(3 to 2, asked(menuState(1, 2, sets = false)))
        assertEquals(3 to 2, asked(menuState(2, 1, sets = false)))
        assertEquals(4, menuState(2, 1, sets = false).serverCost, "menu2")
        // With it: the chosen pair when priced...
        assertEquals(4 to 1, asked(menuState(4, 1, sets = true)))
        assertEquals(4, menuState(4, 1, sets = true).serverCost)
        // ...else 3 days with the chosen courses when priced...
        val noFourDays = menuSetTable - 4
        assertEquals(3 to 1, asked(menuState(4, 1, sets = true, table = noFourDays)))
        // ...else 3 days of 2 courses.
        val noOneCourse = menuSetTable.mapValues { (_, row) -> row - 1 }
        assertEquals(3 to 2, asked(menuState(4, 1, sets = true, table = noOneCourse)))
        assertEquals(4, menuState(4, 1, sets = true, table = noOneCourse).serverCost)
    }

    @Test
    fun aBalanceThatSaysSoTurnsMenuSetsOnWithTheirPrices() = runUnconfined {
        withMenuSets(10, takes = false)
        backend.balanceMenuDays = true
        backend.balanceCosts = RecipeCosts(menuSets = menuSetTable)
        val holder = holder()
        holder.onAppResume()
        assertTrue(paidRepository.get().serverTakesMenuDays)
        holder.setMode(RecipeMode.MENU)
        holder.setDays(4)
        holder.setCourses(3)
        assertEquals(6, holder.uiState.value.serverCost)
    }

    @Test
    fun theWritingScreenAndNotEnoughItemsFollowTheDays() = runUnconfined {
        withMenuSets(10, takes = true)
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        holder.setDays(2)
        backend.generateGate = CompletableDeferred()
        backend.generateReplies += ServerResult.Err(ServerError.NOT_ENOUGH_ITEMS)
        holder.generateOnServer()
        assertEquals(RecipeMode.MENU, holder.uiState.value.paid.writing)
        assertEquals(2, holder.uiState.value.paid.writingDays)
        backend.generateGate!!.complete(Unit)
        assertEquals(RecipeEvent.NotEnoughItems(menu = true, days = 2), holder.uiState.value.event)
    }

    @Test
    fun menuSetCostsAreReadLenientlyAndToleratedAbsent() {
        val reply = buildJsonObject {
            put("recipe", 1)
            put("menu2", 4)
            put("menu3", 5)
            put("future", 9)
            put("menuSets", buildJsonObject {
                put("1", buildJsonObject { put("1", 1); put("2", 2); put("3", 3); put("4", 4) })
                put("2", buildJsonObject { put("2", "3"); put("3", 4.0) })
                put("9", buildJsonObject { put("2", 7) })
                put("x", JsonPrimitive(true))
                put("3", JsonPrimitive(5))
            })
        }
        val costs = recipeCostsOf(reply)!!
        assertEquals(mapOf(1 to mapOf(1 to 1, 2 to 2, 3 to 3), 2 to mapOf(3 to 4)), costs.menuSets)
        assertEquals(1, costs.menuSet(1, 1))
        assertNull(costs.menuSet(2, 2), "a string isn't a price")
        assertEquals(4, costs.menuSet(3, 2), "3 days falls back to menu2")
        assertEquals(5, costs.menuSet(3, 3))
        assertNull(costs.menuSet(3, 1), "no flat price for one course")
        assertNull(costs.menuSet(4, 2))
        assertEquals(1..5, costs.menuSetRange)

        val older = recipeCostsOf(buildJsonObject { put("recipe", 1); put("menu2", 3); put("menu3", 4) })!!
        assertEquals(emptyMap(), older.menuSets)
        assertNull(older.menuSetRange)
        assertEquals(3, older.of(WireKind.MENU, 2))
        assertEquals(4, older.of(WireKind.MENU, 3, days = null))
        // Before any table: the 1 / 4 / 5 fallback, 3-day only.
        assertNull(RecipeCosts().menuSet(2, 2))
        assertEquals(5, RecipeCosts().menuSet(3, 3))
    }

    @Test
    fun theTablesPriceWinsOverTheFlatThreeDayOne() {
        val costs = RecipeCosts(menu2 = 4, menu3 = 5, menuSets = mapOf(3 to mapOf(2 to 7, 3 to 9)))
        assertEquals(7, costs.menuSet(3, 2))
        assertEquals(9, costs.menuSet(3, 3))
        assertEquals(9, costs.of(WireKind.MENU, 3, days = null), "a request without days is a 3-day one, priced by the table")
    }

    @Test
    fun daysChosenBeforeTheServerOffersThemAreNotKept() = runUnconfined {
        withMenuSets(10, takes = false)
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        holder.setDays(1)
        assertFalse(holder.uiState.value.paid.menuSets)
        assertEquals(DEFAULT_MENU_DAYS, holder.uiState.value.days, "no Days choice yet, so nothing is chosen")

        backend.balanceMenuDays = true
        backend.balanceCosts = RecipeCosts(menuSets = menuSetTable)
        // Later on: the balance is asked for again, and now says the server writes menu sets.
        now += 24 * 60 * 60 * 1000L
        holder.onAppResume()
        assertTrue(holder.uiState.value.paid.menuSets)
        assertEquals(3, holder.uiState.value.menuDays, "the server's flag doesn't pick a day count nobody chose")
    }

    @Test
    fun aTableKeptWhileTheServerNoLongerSaysItWritesMenuSetsIsNotShown() = runUnconfined {
        withBalance(10)
        val table = mapOf(1 to mapOf(1 to 1), 4 to mapOf(3 to 9), 3 to mapOf(2 to 7, 3 to 8))
        paidRepository = InMemoryRecipePaidRepository(
            RecipePaidSnapshot(allergenConsent = agreed, balance = 10, costs = RecipeCosts(menuSets = table), serverTakesMenuDays = false)
        )
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        val state = holder.uiState.value
        assertEquals(emptyMap(), state.paid.costs.menuSets)
        assertNull(state.paid.costs.menuSetRange, "the packs text says what a 3-day menu takes")
        assertEquals(5, state.serverCost, "menu3, not the stale table's 8")
    }

    private fun TestScope.generateReplySetsMenuDays(before: Boolean) {
        withMenuSets(5, takes = before)
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(
            GenerateReply(GenerateStatus.DONE, recipe = sampleRecipe, balance = 4, charged = true, acceptsMenuDays = if (before) null else JsonPrimitive(true))
        )
        holder.generateOnServer()
        assertEquals(1, backend.generated.size)
        assertEquals(!before, paidRepository.get().serverTakesMenuDays, "from $before")
        assertEquals(!before, holder.uiState.value.paid.menuSets)
    }

    @Test
    fun aWrittenRecipeSaysTheServerNowWritesMenuSets() = runUnconfined { generateReplySetsMenuDays(before = false) }

    @Test
    fun aWrittenRecipeFromARolledBackServerClearsMenuSets() = runUnconfined { generateReplySetsMenuDays(before = true) }

    @Test
    fun aRefusedMenuSetCountsWhatItsDaysAndCoursesTake() = runUnconfined {
        withMenuSets(20, takes = true)
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        holder.setDays(4)
        holder.setCourses(3)
        assertEquals(6, holder.uiState.value.serverCost)
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 14, charged = true, acceptsMenuDays = JsonPrimitive(true)))
        holder.generateOnServer()
        assertEquals(4, backend.generated.single().days)
        assertEquals(RecipeEvent.ServerRefused(6), holder.uiState.value.event, "4 x 3 from the table, not the 3-day price")

        holder.consumeEvent()
        holder.setDays(1)
        holder.setCourses(1)
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 13, charged = true, acceptsMenuDays = JsonPrimitive(true)))
        holder.generateOnServer()
        assertEquals(1, backend.generated.last().days)
        assertEquals(RecipeEvent.ServerRefused(1), holder.uiState.value.event, "1 x 1")
    }

    @Test
    fun aRequestKeptByAnOlderVersionStillReads() {
        val kept = """{"requestId":"r","kind":"menu","courses":3,"config":{"difficulty":"easy","servings":2,"maxMinutes":30,"language":"en"},"ingredients":[],"allergens":[],"today":"2026-11-04"}"""
        val request = RecipeJson.decodeFromString(GenerateRequest.serializer(), kept)
        assertNull(request.days)
        assertEquals(5, RecipeCosts().of(request.kind, request.courses, request.days))
    }

    @Test
    fun aMenuSavedBeforeMenuSetsStillLoadsWithThreeDays() {
        val payload = RecipeJson.encodeToString(Menu.serializer(), sampleMenu(3))
            // As an older version wrote it: no pastDate, nothing new.
            .replace(",\"pastDate\":[]", "")
        val saved = savedRecipeFromPayload("old", SavedRecipeKind.MENU, "Menu for three days", 1L, RecipeSource.SERVER, payload)!!
        assertEquals(3, saved.menu!!.days.size)
        assertEquals(9, saved.dishCount)
        assertEquals("Menu for 2 days", menuSavedTitle(2))
        assertEquals("Menu for one day", menuSavedTitle(1))
    }

    // --- Unread saved recipes --------------------------------------------------------------------

    @Test
    fun aResultShownOnArrivalIsRead() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
        assertEquals(0, holder.uiState.value.unreadCount)
        assertEquals(emptySet(), configRepository.storedOptions.unreadSaved)
    }

    @Test
    fun aResultThatArrivesAfterThePersonLeftIsUnreadUntilOpened() = runUnconfined {
        withBalance(5)
        val holder = holder()
        backend.generateGate = CompletableDeferred()
        backend.generateReplies += done(4)
        holder.generateOnServer()
        // Left for another tab while it was being written.
        holder.setOnScreen(false)
        backend.generateGate!!.complete(Unit)

        val state = holder.uiState.value
        assertEquals(RecipeEvent.SavedUnread(menu = false, recipesLeft = 4), state.event)
        val id = state.saved.single().id
        assertTrue(state.isUnread(id))
        assertEquals(1, state.unreadCount)
        assertEquals(setOf(id), configRepository.storedOptions.unreadSaved, "kept beside the options")
        assertNull(paidRepository.get().pendingGeneration)

        holder.setOnScreen(true)
        holder.markSavedRead(id)
        assertEquals(0, holder.uiState.value.unreadCount)
        assertEquals(emptySet(), configRepository.storedOptions.unreadSaved)
    }

    @Test
    fun aRecoveredGenerationIsUnreadAndDeletingItRemovesIt() = runUnconfined {
        withBalance(5)
        paidRepository = InMemoryRecipePaidRepository(
            RecipePaidSnapshot(
                allergenConsent = agreed,
                balance = 5,
                pendingGeneration = GenerateRequest(
                    "held", WireKind.MENU, courses = 2, config = WireConfig(language = "en"),
                    ingredients = listOf(WireIngredient("Bread", "2026-11-03", 1)), allergens = listOf("peanuts"), allergenConsent = true, today = "2026-11-04"
                ),
                pendingSinceMillis = now
            )
        )
        backend.generateReplies += done(1, recipe = null, menu = sampleMenu(2))
        val holder = holder()
        holder.onAppResume()

        val state = holder.uiState.value
        assertEquals(PaidEvent.EarlierSaved(menu = true), state.paid.event)
        assertEquals(1, state.unreadCount)
        val id = state.saved.single().id
        holder.deleteSaved(id)
        assertEquals(0, holder.uiState.value.unreadCount)
        assertEquals(emptySet(), configRepository.storedOptions.unreadSaved)
    }

    @Test
    fun theBadgeCountsOnlyUnreadIdsThatAreStillSaved() = runUnconfined {
        configRepository.storedOptions = RecipeOptions(unreadSaved = setOf("gone", "saved0"))
        saved.rows.value = listOf(SavedRecipe.of("saved0", sampleRecipe, 1L))
        val holder = holder()
        assertEquals(1, holder.uiState.value.unreadCount)
        holder.clearAll()
        assertEquals(0, holder.uiState.value.unreadCount)
        assertEquals(emptySet(), configRepository.storedOptions.unreadSaved)
    }

    // --- Taste profile: only when saved, and only to a server that says acceptsTaste ---------

    private val someTaste = TasteProfile(mapOf("cuisines" to listOf("nordic", "italian"), "heat" to listOf("medium"), "avoid" to listOf("olives")))

    private fun withTasteServer(balance: Int, takes: Boolean, taste: TasteProfile = someTaste) {
        withBalance(balance)
        paidRepository = InMemoryRecipePaidRepository(RecipePaidSnapshot(allergenConsent = agreed, balance = balance, serverTakesTaste = takes))
        // getBalance keeps saying the old value, so only the reply under test can change it.
        backend.balanceTaste = takes
        configRepository.storedTaste = taste
    }

    @Test
    fun aSavedProfileGoesToAServerThatReadsIt() = runUnconfined {
        withTasteServer(5, takes = true)
        val holder = holder()
        assertTrue(holder.uiState.value.sendsTaste, "the server action says it uses the profile")
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertEquals(someTaste.answers, backend.generated.single().taste)
    }

    @Test
    fun aMenuCarriesTheProfileToo() = runUnconfined {
        withTasteServer(10, takes = true)
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.DONE, menu = sampleMenu(2), balance = 5, charged = true, acceptsTaste = JsonPrimitive(true)))
        holder.generateOnServer()
        assertEquals(WireKind.MENU, backend.generated.single().kind)
        assertEquals(someTaste.answers, backend.generated.single().taste)
    }

    @Test
    fun aServerThatDoesntReadItGetsTheRequestWithoutIt() = runUnconfined {
        withTasteServer(5, takes = false)
        val holder = holder()
        assertFalse(holder.uiState.value.sendsTaste)
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertNull(backend.generated.single().taste, "no error and nothing blocked: just not sent")
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
    }

    @Test
    fun anEmptyProfileIsNeverSent() = runUnconfined {
        withTasteServer(5, takes = true, taste = TasteProfile())
        val holder = holder()
        assertFalse(holder.uiState.value.sendsTaste)
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertNull(backend.generated.single().taste)
    }

    @Test
    fun aProfileSavedOrClearedNowGoesWithTheNextRequest() = runUnconfined {
        withTasteServer(5, takes = true, taste = TasteProfile())
        val holder = holder()
        holder.saveTaste(TasteProfile(mapOf("methods" to listOf("oven"))))
        assertEquals(TasteProfile(mapOf("methods" to listOf("oven"))), configRepository.storedTaste)
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertEquals(mapOf("methods" to listOf("oven")), backend.generated.last().taste)

        holder.consumeEvent()
        holder.clearTaste()
        assertTrue(configRepository.storedTaste.isEmpty)
        backend.generateReplies += done(3)
        holder.generateOnServer()
        assertNull(backend.generated.last().taste)
        assertEquals(2, backend.generated.size)
    }

    @Test
    fun aHeldGenerationIsSentAgainWithTheProfileItWasAskedWith() = runUnconfined {
        withTasteServer(5, takes = true)
        backend.polls = ArrayDeque(listOf(ServerResult.Err(ServerError.UNKNOWN_REQUEST), ServerResult.Err(ServerError.UNKNOWN_REQUEST)))
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        assertEquals(someTaste.answers, paidRepository.get().pendingGeneration?.taste, "kept as sent")
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.retryServer()
        assertEquals(backend.generated[0], backend.generated[1], "same id, same inputs")

        // The profile cleared since: what goes now is a new request without it.
        now += ON_ITS_WAY_MILLIS
        holder.saveTaste(TasteProfile())
        backend.generateReplies += done(4)
        holder.retryServer()
        assertEquals(3, backend.generated.size)
        assertNull(backend.generated.last().taste)
        assertTrue(backend.generated.last().requestId != backend.generated[0].requestId)
    }

    @Test
    fun aRequestWithTheProfileRefusedAsInvalidClearsTheFlagAndAsksAgain() = runUnconfined {
        withTasteServer(5, takes = true)
        val holder = holder()
        // A server rolled back to one from before taste profiles.
        backend.balanceTaste = false
        backend.generateReplies += ServerResult.Err(ServerError.INVALID_REQUEST)
        val before = backend.balanceCalls
        holder.generateOnServer()
        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
        assertEquals(before + 1, backend.balanceCalls)
        assertFalse(paidRepository.get().serverTakesTaste)
        assertFalse(holder.uiState.value.paid.takesTaste)
        holder.consumeEvent()
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertNull(backend.generated.last().taste, "the next try goes without it")
    }

    @Test
    fun anInvalidRequestWithoutTheProfileLeavesTheFlag() = runUnconfined {
        withTasteServer(5, takes = true, taste = TasteProfile())
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.INVALID_REQUEST)
        holder.generateOnServer()
        assertTrue(paidRepository.get().serverTakesTaste)
    }

    private fun tasteFlag(says: Boolean) = if (says) JsonPrimitive(true) else null

    private fun TestScope.generateReplySetsTaste(status: GenerateStatus, before: Boolean) {
        withTasteServer(5, takes = before)
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(
            GenerateReply(status, recipe = sampleRecipe.takeIf { status == GenerateStatus.DONE }, balance = 4, charged = status == GenerateStatus.DONE, acceptsTaste = tasteFlag(!before))
        )
        holder.generateOnServer()
        assertEquals(1, backend.generated.size)
        assertEquals(!before, paidRepository.get().serverTakesTaste, "$status: from $before")
        assertEquals(!before, holder.uiState.value.paid.takesTaste)
    }

    @Test
    fun aWrittenRecipeSaysTheServerNowReadsTaste() = runUnconfined { generateReplySetsTaste(GenerateStatus.DONE, before = false) }

    @Test
    fun aWrittenRecipeFromARolledBackServerClearsTaste() = runUnconfined { generateReplySetsTaste(GenerateStatus.DONE, before = true) }

    @Test
    fun aFailedGenerationSaysTheServerNowReadsTaste() = runUnconfined { generateReplySetsTaste(GenerateStatus.FAILED, before = false) }

    @Test
    fun aPollsAnswerSaysTheServerReadsTaste() = runUnconfined {
        withTasteServer(5, takes = false)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4, charged = true))
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.DONE, recipe = sampleRecipe, balance = 4, charged = true, acceptsTaste = JsonPrimitive(true)))
        holder.generateOnServer()
        assertTrue(paidRepository.get().serverTakesTaste)
    }

    @Test
    fun theBalanceSaysWhetherTheServerReadsTaste() = runUnconfined {
        withTasteServer(5, takes = false)
        backend.balanceTaste = true
        val holder = holder()
        holder.onAppResume()
        assertTrue(paidRepository.get().serverTakesTaste)
    }

    private suspend fun TestScope.verifyReplySetsTaste(before: Boolean) {
        account = FakeAccount(AccountKind.ANONYMOUS)
        paidRepository = InMemoryRecipePaidRepository(RecipePaidSnapshot(allergenConsent = agreed, balance = 0, serverTakesTaste = before))
        backend.balanceTaste = before
        val holder = holder()
        backend.verifyReplies += ServerResult.Ok(VerifyReply(VerifyStatus.GRANTED, 10, acceptsTaste = tasteFlag(!before)))
        store.updates.emit(StoreUpdate.Purchases(listOf(StorePurchase("tok", listOf("recipes_10"), 1, pending = false))))
        assertEquals(10, holder.uiState.value.paid.balance)
        assertEquals(!before, paidRepository.get().serverTakesTaste, "from $before")
    }

    @Test
    fun aVerifiedPurchaseSaysTheServerNowReadsTaste() = runUnconfined { verifyReplySetsTaste(before = false) }

    @Test
    fun aVerifiedPurchaseFromARolledBackServerClearsTaste() = runUnconfined { verifyReplySetsTaste(before = true) }

    private fun TestScope.mergeReplySetsTaste(before: Boolean) {
        withTasteServer(-3, takes = before)
        val holder = holder()
        account.mergeResult = ServerResult.Ok(MergeReply(balance = 35, moved = -3, acceptsTaste = !before))
        account.signInResults += SignInResult.NeedsMerge(FakeMerge(accountBalance = 38))
        holder.signIn(SignInProvider.GOOGLE)
        assertEquals(35, holder.uiState.value.paid.balance)
        assertEquals(!before, paidRepository.get().serverTakesTaste, "from $before")
    }

    @Test
    fun aJoinSaysTheServerNowReadsTaste() = runUnconfined { mergeReplySetsTaste(before = false) }

    @Test
    fun aJoinWithARolledBackServerClearsTaste() = runUnconfined { mergeReplySetsTaste(before = true) }

    @Test
    fun onlyAJsonTrueSaysAServerReadsTaste() {
        assertTrue(acceptsTasteOf(JsonPrimitive(true)))
        for (value in listOf(null, kotlinx.serialization.json.JsonNull, JsonPrimitive(false), JsonPrimitive("true"), JsonPrimitive(1))) {
            assertFalse(acceptsTasteOf(value), "$value")
        }
    }

    @Test
    fun theGateFollowsThePackAndTheSavedProfile() = runUnconfined {
        withTasteServer(0, takes = true, taste = TasteProfile())
        val holder = holder()
        holder.refresh()
        assertEquals(TasteEntry.PROMO, holder.uiState.value.tasteEntry)
        holder.saveTaste(TasteProfile(mapOf("heat" to listOf("hot"))))
        assertEquals(TasteEntry.QUIZ, holder.uiState.value.tasteEntry, "a saved profile can always be changed")
    }

    @Test
    fun withoutThePaidRouteThereIsNoRow() = runUnconfined {
        backend.available = false
        configRepository.storedTaste = someTaste
        val holder = holder()
        assertEquals(TasteEntry.HIDDEN, holder.uiState.value.tasteEntry)
        assertFalse(holder.uiState.value.sendsTaste)
    }

    @Test
    fun clearAllForgetsTheProfile() = runUnconfined {
        withTasteServer(5, takes = true)
        val holder = holder()
        holder.clearAll()
        assertTrue(configRepository.storedTaste.isEmpty)
        assertTrue(holder.uiState.value.taste.isEmpty)
        assertEquals(RecipeConfig(), configRepository.stored, "never inside the config")
    }

    // --- Taste quiz: fetched only to open it, cached per language, never swapped while open ----

    private fun quizReply(json: String = TasteQuizFixture.json()) = ServerResult.Ok(TasteQuizFixture.element(json))

    @Test
    fun withACachedDefinitionTheQuizOpensAtOnceAndTheRefreshWaitsForTheNextOpen() = runUnconfined {
        withTasteServer(5, takes = true)
        configRepository.storedQuizzes["en"] = TasteQuizFixture.json(version = "v1")
        val holder = holder()
        backend.tasteQuizReplies += quizReply(TasteQuizFixture.json(version = "v2"))
        holder.openTasteQuiz()
        val shown = assertIs<TasteQuizScreen.Ready>(holder.uiState.value.tasteQuiz)
        assertEquals("v1", shown.quiz.version, "never swapped under the person's fingers")
        assertEquals(listOf("en"), backend.tasteQuizAsked, "refreshed in the background")
        assertTrue(configRepository.storedQuizzes.getValue("en").contains("v2"))
        holder.closeTasteQuiz()
        backend.tasteQuizReplies += quizReply(TasteQuizFixture.json(version = "v2"))
        holder.openTasteQuiz()
        assertEquals("v2", assertIs<TasteQuizScreen.Ready>(holder.uiState.value.tasteQuiz).quiz.version, "applied on the next open")
    }

    @Test
    fun withoutACacheTheQuizLoadsAndFailsToRetry() = runUnconfined {
        withTasteServer(5, takes = true)
        val holder = holder()
        backend.tasteQuizReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.openTasteQuiz()
        assertEquals(TasteQuizScreen.Failed, holder.uiState.value.tasteQuiz)
        backend.tasteQuizReplies += quizReply()
        holder.retryTasteQuiz()
        assertIs<TasteQuizScreen.Ready>(holder.uiState.value.tasteQuiz)
        assertEquals("v1", holder.uiState.value.tasteDefinition?.version, "the summary has its labels now")
        assertTrue("en" in configRepository.storedQuizzes)
    }

    @Test
    fun anUndecodableDefinitionIsCouldntLoadAndKeepsTheLastGoodOne() = runUnconfined {
        withTasteServer(5, takes = true)
        val holder = holder()
        backend.tasteQuizReplies += ServerResult.Ok(TasteQuizFixture.element("""{"version":"v9","steps":[{"id":"x","kind":"wheel"}]}"""))
        holder.openTasteQuiz()
        assertEquals(TasteQuizScreen.Failed, holder.uiState.value.tasteQuiz, "no good cache: couldn't load")
        assertTrue(configRepository.storedQuizzes.isEmpty())

        holder.closeTasteQuiz()
        configRepository.storedQuizzes["en"] = TasteQuizFixture.json(version = "v1")
        val second = holder()
        backend.tasteQuizReplies += ServerResult.Ok(TasteQuizFixture.element("""{"nonsense":true}"""))
        second.openTasteQuiz()
        assertEquals("v1", assertIs<TasteQuizScreen.Ready>(second.uiState.value.tasteQuiz).quiz.version)
        assertTrue(configRepository.storedQuizzes.getValue("en").contains("v1"), "the good cache stays")
        assertEquals("v1", second.uiState.value.tasteDefinition?.version)
    }

    @Test
    fun theQuizIsAskedForOnlyWhenTheGateSaysQuiz() = runUnconfined {
        withTasteServer(0, takes = true, taste = TasteProfile())
        val holder = holder()
        holder.openTasteQuiz()
        assertNull(holder.uiState.value.tasteQuiz, "the promo, which calls nothing")
        assertTrue(backend.tasteQuizAsked.isEmpty())

        withTasteServer(5, takes = false)
        val older = holder()
        older.openTasteQuiz()
        assertEquals(TasteEntry.HIDDEN, older.uiState.value.tasteEntry, "a server without it: no row")
        assertTrue(backend.tasteQuizAsked.isEmpty())
    }

    @Test
    fun withoutAnAccountNothingIsCreatedToFetchIt() = runUnconfined {
        withTasteServer(0, takes = true)
        account = FakeAccount(AccountKind.NONE)
        val holder = holder()
        holder.openTasteQuiz()
        assertEquals(TasteQuizScreen.Failed, holder.uiState.value.tasteQuiz)
        assertTrue(backend.tasteQuizAsked.isEmpty())
        assertEquals(0, account.anonymousCreated)
    }

    @Test
    fun theQuizOpensAtTheFirstNewQuestionAndLeavingMarksItSeen() = runUnconfined {
        val drinks = """{"id":"drinks","tone":"like","kind":"multi","question":"What do you drink?","groups":[{"options":[{"id":"tea","label":"Tea"}]}]}"""
        val all = TasteQuizFixture.ALL
        val saved = TasteProfile(mapOf("cuisines" to listOf("italian")), "v1")
        withTasteServer(5, takes = true, taste = saved)
        configRepository.storedSeen = listOf("cuisines", "heat", "flavours", "favourites", "avoid", "methods")
        configRepository.storedQuizzes["en"] = TasteQuizFixture.json(all.take(2) + drinks + all.drop(2), version = "v2")
        val holder = holder()
        assertEquals(1, holder.uiState.value.tasteNewQuestions)
        assertTrue(holder.uiState.value.tasteBadge)
        assertFalse(holder.uiState.value.tasteRowDot, "with a profile the row says it in words")
        holder.openTasteQuiz()
        assertEquals(2, assertIs<TasteQuizScreen.Ready>(holder.uiState.value.tasteQuiz).startStep)
        holder.closeTasteQuiz(visited = listOf("drinks"))
        assertEquals(0, holder.uiState.value.tasteNewQuestions)
        assertFalse(holder.uiState.value.tasteBadge)
        assertEquals(saved, configRepository.storedTaste, "answers untouched")
        assertTrue("drinks" in configRepository.storedSeen)
    }

    @Test
    fun withRecipesButNeverOpenedTheDotShowsUntilOpenedAndLeft() = runUnconfined {
        withTasteServer(5, takes = true, taste = TasteProfile())
        configRepository.storedQuizzes["en"] = TasteQuizFixture.json()
        val holder = holder()
        assertTrue(holder.uiState.value.tasteBadge)
        assertTrue(holder.uiState.value.tasteRowDot)
        holder.openTasteQuiz()
        assertEquals(0, assertIs<TasteQuizScreen.Ready>(holder.uiState.value.tasteQuiz).startStep)
        // Left at step 2 without saving anything: those two are seen, the rest stay new.
        holder.closeTasteQuiz(visited = listOf("cuisines", "heat"))
        assertEquals(listOf("cuisines", "heat"), configRepository.storedSeen, "kept without a profile")
        assertTrue(holder.uiState.value.tasteBadge)
        holder.openTasteQuiz()
        holder.closeTasteQuiz(visited = TasteQuizFixture.quiz().steps.map { it.id })
        assertFalse(holder.uiState.value.tasteBadge)
        assertFalse(holder().uiState.value.tasteBadge, "read back on the next start")
    }

    @Test
    fun clearingTheProfileDoesntBringTheDotBack() = runUnconfined {
        withTasteServer(5, takes = true, taste = TasteProfile(mapOf("heat" to listOf("hot"))))
        configRepository.storedSeen = TasteQuizFixture.quiz().steps.map { it.id }
        configRepository.storedQuizzes["en"] = TasteQuizFixture.json()
        val holder = holder()
        holder.clearTaste()
        assertFalse(holder.uiState.value.tasteBadge)
        assertFalse(holder.uiState.value.tasteRowDot)
        assertEquals(TasteQuizFixture.quiz().steps.map { it.id }, configRepository.storedSeen)
    }

    @Test
    fun thePromoCaseNeverHasTheDot() = runUnconfined {
        withTasteServer(0, takes = true, taste = TasteProfile())
        configRepository.storedQuizzes["en"] = TasteQuizFixture.json()
        assertFalse(holder().uiState.value.tasteBadge)
    }

    // --- tasteQuizVersion: a quiet fetch so the dot can tell ----------------------------------

    @Test
    fun aNewVersionInABalanceReplyFetchesTheQuizOnceQuietly() = runUnconfined {
        withTasteServer(5, takes = true, taste = TasteProfile())
        configRepository.storedQuizzes["en"] = TasteQuizFixture.json(version = "v1")
        backend.balanceTasteVersion = "v2"
        backend.tasteQuizReplies += quizReply(TasteQuizFixture.json(version = "v2"))
        // Opening the tab asks for the balance, whose reply carries the version.
        val holder = holder()
        assertEquals(listOf("en"), backend.tasteQuizAsked)
        assertEquals("v2", holder.uiState.value.tasteDefinition?.version)
        assertNull(holder.uiState.value.tasteQuiz, "nothing opened")
        now += 120_000
        holder.onAppResume()
        assertEquals(1, backend.tasteQuizAsked.size, "once per version and language")
    }

    @Test
    fun theSameVersionFetchesNothing() = runUnconfined {
        withTasteServer(5, takes = true, taste = TasteProfile())
        configRepository.storedQuizzes["en"] = TasteQuizFixture.json(version = "v1")
        backend.balanceTasteVersion = "v1"
        holder().onAppResume()
        assertTrue(backend.tasteQuizAsked.isEmpty())
    }

    @Test
    fun withNothingCachedTheVersionFetchesItAndAFailureIsSilentAndRetried() = runUnconfined {
        withTasteServer(5, takes = true, taste = TasteProfile())
        backend.balanceTasteVersion = "v1"
        backend.tasteQuizReplies += ServerResult.Err(ServerError.OFFLINE)
        val holder = holder()
        assertEquals(1, backend.tasteQuizAsked.size)
        assertNull(holder.uiState.value.event)
        assertNull(holder.uiState.value.tasteQuiz)
        backend.tasteQuizReplies += quizReply(TasteQuizFixture.json(version = "v1"))
        now += 120_000
        holder.onAppResume()
        assertEquals(2, backend.tasteQuizAsked.size, "a later reply tries again")
        assertEquals("v1", holder.uiState.value.tasteDefinition?.version)
    }

    @Test
    fun thePromoCaseAndNoAccountNeverFetch() = runUnconfined {
        withTasteServer(0, takes = true, taste = TasteProfile())
        backend.balanceTasteVersion = "v1"
        holder().onAppResume()
        assertTrue(backend.tasteQuizAsked.isEmpty(), "promo")

        withTasteServer(5, takes = true, taste = TasteProfile(mapOf("heat" to listOf("hot"))))
        account = FakeAccount(AccountKind.NONE)
        backend.balanceTasteVersion = "v1"
        holder().onAppResume()
        assertTrue(backend.tasteQuizAsked.isEmpty(), "no account")
    }

    @Test
    fun aQuietFetchNeverSwapsAnOpenQuiz() = runUnconfined {
        withTasteServer(5, takes = true, taste = TasteProfile())
        configRepository.storedQuizzes["en"] = TasteQuizFixture.json(version = "v1")
        val holder = holder()
        backend.tasteQuizReplies += quizReply(TasteQuizFixture.json(version = "v1"))
        holder.openTasteQuiz()
        backend.balanceTasteVersion = "v2"
        backend.tasteQuizReplies += quizReply(TasteQuizFixture.json(version = "v2"))
        now += 120_000
        holder.onAppResume()
        assertEquals("v1", assertIs<TasteQuizScreen.Ready>(holder.uiState.value.tasteQuiz).quiz.version)
    }

    @Test
    fun repliesCarryTheQuizVersion() {
        assertEquals("v3", tasteQuizVersionOf(JsonPrimitive("v3")))
        for (value in listOf(null, JsonPrimitive(3), JsonPrimitive(true), JsonPrimitive(""), kotlinx.serialization.json.JsonNull)) {
            assertNull(tasteQuizVersionOf(value), "$value")
        }
    }

    @Test
    fun theSummaryFollowsTheCachedDefinitionOfTheAppsLanguage() = runUnconfined {
        withTasteServer(5, takes = true, taste = TasteProfile(mapOf("cuisines" to listOf("italian", "nordic"), "heat" to listOf("hot"))))
        configRepository.storedQuizzes["en"] = TasteQuizFixture.json()
        var language = "en"
        val holder = RecipeStateHolder(
            pantry = pantry, onDeviceModel = NoModel, savedRecipeRepository = saved, configRepository = configRepository,
            backend = backend, store = store, account = account, paidRepository = paidRepository, appLanguage = { language },
            coroutineScope = backgroundScope, nowMillis = { now }
        )
        assertEquals(TasteSummary(listOf("Italian", "Nordic"), "Hot", 0), holder.uiState.value.tasteSummary)
        language = "de"
        holder.refresh()
        assertEquals(TasteSummary(emptyList(), null, 3), holder.uiState.value.tasteSummary, "N answers until German is fetched")
        assertEquals(3, holder.uiState.value.taste.count, "nothing lost")
    }

    // --- Staples: names only, only to a server that says acceptsStaples ------------------------

    private fun withStaplesServer(balance: Int, takes: Boolean, vararg names: String, shopping: List<String> = emptyList()) {
        withBalance(balance)
        paidRepository = InMemoryRecipePaidRepository(RecipePaidSnapshot(allergenConsent = agreed, balance = balance, serverTakesStaples = takes))
        backend.balanceStaples = takes
        pantry.value = pantry.value.copy(
            staples = names.mapIndexed { i, name -> com.foodtracker.model.Staple("s$i", name, null, i.toLong()) },
            shoppingList = shopping.mapIndexed { i, name -> com.foodtracker.model.ShoppingListEntry("e$i", name, addedDate = today) }
        )
    }

    @Test
    fun theStaplesGoToAServerThatReadsThemWithoutOnesOutOrTicked() = runUnconfined {
        withStaplesServer(5, takes = true, "Salt", "  Olive oil ", "bread", "Eggs", shopping = listOf("eggs"))
        val holder = holder()
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertEquals(listOf("Salt", "Olive oil"), backend.generated.single().staples, "Eggs is out, Bread is ticked")
    }

    @Test
    fun aServerThatDoesntReadStaplesGetsTheRequestWithoutThem() = runUnconfined {
        withStaplesServer(5, takes = false, "Salt")
        val holder = holder()
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertNull(backend.generated.single().staples, "no error and nothing blocked: just not sent")
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
    }

    @Test
    fun noStaplesNoField() = runUnconfined {
        withStaplesServer(5, takes = true)
        val holder = holder()
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertNull(backend.generated.single().staples)
    }

    @Test
    fun aMenuCarriesTheStaplesToo() = runUnconfined {
        withStaplesServer(10, takes = true, "Salt")
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.DONE, menu = sampleMenu(2), balance = 5, charged = true, acceptsStaples = JsonPrimitive(true)))
        holder.generateOnServer()
        assertEquals(listOf("Salt"), backend.generated.single().staples)
    }

    @Test
    fun aRequestWithStaplesRefusedAsInvalidWithoutAFieldClearsTheFlagAndAsksAgain() = runUnconfined {
        withStaplesServer(5, takes = true, "Salt")
        val holder = holder()
        backend.balanceStaples = false
        backend.generateReplies += ServerResult.Err(ServerError.INVALID_REQUEST)
        val before = backend.balanceCalls
        holder.generateOnServer()
        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
        assertEquals(before + 1, backend.balanceCalls)
        assertFalse(paidRepository.get().serverTakesStaples)
        holder.consumeEvent()
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertNull(backend.generated.last().staples, "the next try goes without them")
    }

    @Test
    fun anInvalidRequestWithoutStaplesLeavesTheFlag() = runUnconfined {
        withStaplesServer(5, takes = true)
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.INVALID_REQUEST)
        holder.generateOnServer()
        assertTrue(paidRepository.get().serverTakesStaples)
    }

    @Test
    fun aRefusedIngredientsRetryKeepsTheStaples() = runUnconfined {
        withStaplesServer(5, takes = true, "Salt")
        val holder = holder()
        backend.generateReplies += refusedIngredient(0)
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertEquals(2, backend.generated.size)
        assertEquals(backend.generated[0].staples, backend.generated[1].staples)
        assertTrue(backend.generated[0].requestId != backend.generated[1].requestId)
    }

    @Test
    fun aHeldGenerationIsSentAgainWithTheStaplesItWasAskedWith() = runUnconfined {
        withStaplesServer(5, takes = true, "Salt")
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        assertEquals(listOf("Salt"), paidRepository.get().pendingGeneration?.staples)
        backend.generateReplies += done(4)
        holder.retryServer()
        assertEquals(backend.generated[0], backend.generated[1], "same id, same inputs")
    }

    @Test
    fun aRecipesStapleIndicesBecomeTheStaplesNames() = runUnconfined {
        withStaplesServer(5, takes = true, "Salt", "Olive oil")
        val holder = holder()
        val recipe = sampleRecipe.copy(
            ingredients = listOf(
                RecipeIngredient("2", "Bread", fromPantry = true, pantryIndex = 0),
                RecipeIngredient("1 tbsp", "olive oil", stapleIndex = 1),
                RecipeIngredient("", "Pepper", staple = true)
            )
        )
        backend.generateReplies += done(4, recipe = recipe)
        holder.generateOnServer()
        val written = saved.rows.value.single().recipe!!
        assertEquals(listOf(null, "Olive oil", null), written.ingredients.map { it.stapleName })
    }

    @Test
    fun aMenusStapleIndicesBecomeTheStaplesNamesInEveryDish() = runUnconfined {
        withStaplesServer(10, takes = true, "Salt")
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        val dish = sampleRecipe.copy(ingredients = listOf(RecipeIngredient("", "salt", stapleIndex = 0, staple = true)))
        val menu = Menu(
            (0 until 3).map { day ->
                MenuDay(date = LocalDate(2026, 11, 4 + day), uses = listOf("bread"), courses = listOf(MenuCourse(MenuCourseKind.MAIN, dish)))
            }
        )
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.DONE, menu = menu, balance = 5, charged = true))
        holder.generateOnServer()
        val written = saved.rows.value.single().menu!!
        assertTrue(written.days.all { day -> day.courses.single().recipe.ingredients.single().stapleName == "Salt" })
    }

    @Test
    fun repliesThatCarryABalanceSetAndWithdrawTheStaplesFlag() = runUnconfined {
        withStaplesServer(5, takes = false, "Salt")
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.DONE, recipe = sampleRecipe, balance = 4, charged = true, acceptsStaples = JsonPrimitive(true)))
        holder.generateOnServer()
        assertTrue(paidRepository.get().serverTakesStaples)
        holder.consumeEvent()
        backend.generateReplies += done(3)
        holder.generateOnServer()
        assertEquals(listOf("Salt"), backend.generated.last().staples)
        assertFalse(paidRepository.get().serverTakesStaples, "its absence in a later reply withdraws it")
    }

    // --- Pictures: only to a server that says acceptsRecipeImage and prices the level ---------

    private val pictureCosts = RecipeCosts(recipeImage = 2, recipeImageSteps = 3)
    private val picture = PictureBytes(ByteArray(16) { it.toByte() }, 1200, 896)

    private fun withPicturesServer(balance: Int, takes: Boolean = true, level: PictureLevel = PictureLevel.DISH, costs: RecipeCosts = pictureCosts) {
        withBalance(balance)
        paidRepository = InMemoryRecipePaidRepository(
            RecipePaidSnapshot(allergenConsent = agreed, balance = balance, costs = costs, serverTakesRecipeImage = takes, serverTakesReports = true)
        )
        backend.balanceCosts = costs
        backend.balanceImage = takes
        backend.balanceReports = true
        configRepository.storedOptions = configRepository.storedOptions.copy(pictureLevel = level)
    }

    private fun donePictures(
        balance: Int,
        dish: PictureBytes? = picture,
        steps: List<StepPictureBytes> = emptyList(),
        imageFailed: Boolean = false,
        stepsFailed: Boolean = false,
        recipe: Recipe = sampleRecipe.copy(steps = listOf("Toast.", "Fry.", "Serve."))
    ) = ServerResult.Ok(
        GenerateReply(
            GenerateStatus.DONE,
            recipe = recipe,
            balance = balance,
            charged = true,
            costs = buildJsonObject { put("recipe", 1); put("recipeImage", 2); put("recipeImageSteps", 3) },
            acceptsRecipeImage = JsonPrimitive(true),
            acceptsReports = JsonPrimitive(true),
            imageFailed = if (imageFailed) JsonPrimitive(true) else null,
            stepImagesFailed = if (stepsFailed) JsonPrimitive(true) else null,
            pictures = ReplyPictures(dish, steps)
        )
    )

    @Test
    fun theChosenLevelIsSentAndItsPriceIsOnTheButton() = runUnconfined {
        withPicturesServer(5, level = PictureLevel.DISH)
        val holder = holder()
        assertEquals(PictureLevel.DISH, holder.uiState.value.pictures.sent)
        assertEquals(2, holder.uiState.value.serverCost)
        backend.generateReplies += donePictures(3)
        holder.generateOnServer()
        assertEquals(PictureLevel.DISH, backend.generated.single().image)
        val written = saved.rows.value.single().recipe!!
        assertEquals(RecipePicture(RECIPE_PICTURE_DISH, 1200, 896), written.picture)
        assertEquals(backend.generated.single().requestId, written.requestId, "kept for a report")
        assertTrue(holder.uiState.value.pictureNotices.isEmpty())
    }

    @Test
    fun aShortPackSendsTheLevelItCoversAndTheButtonSaysSo() = runUnconfined {
        withPicturesServer(2, level = PictureLevel.STEPS)
        val holder = holder()
        val choice = holder.uiState.value.pictures
        assertEquals(PictureLevel.DISH, choice.sent)
        assertEquals(PictureShort.DISH_ONLY, choice.short)
        assertEquals(2, holder.uiState.value.serverCost)
        backend.generateReplies += donePictures(0)
        holder.generateOnServer()
        assertEquals(PictureLevel.DISH, backend.generated.single().image)
        assertEquals(PictureLevel.STEPS, configRepository.storedOptions.pictureLevel, "the choice is kept")
    }

    @Test
    fun noPicturesWithoutTheFlagOrForAMenu() = runUnconfined {
        withPicturesServer(10, takes = false)
        val holder = holder()
        assertFalse(holder.uiState.value.pictures.shown)
        assertEquals(1, holder.uiState.value.serverCost)
        backend.generateReplies += done(9)
        holder.generateOnServer()
        assertNull(backend.generated.single().image)
        holder.consumeEvent()
        withPicturesServer(10)
        val menuHolder = holder()
        menuHolder.setMode(RecipeMode.MENU)
        assertFalse(menuHolder.uiState.value.pictures.shown)
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.DONE, menu = sampleMenu(2), balance = 5, charged = true))
        menuHolder.generateOnServer()
        assertNull(backend.generated.last().image)
        assertEquals(backend.generated.last().requestId, saved.rows.value.first { it.menu != null }.menu!!.requestId)
    }

    @Test
    fun choosingALevelRemembersItAndClosesTheSheet() = runUnconfined {
        withPicturesServer(5, level = PictureLevel.NONE)
        val holder = holder()
        holder.openPictures()
        assertTrue(holder.uiState.value.picturesSheet)
        holder.setPictureLevel(PictureLevel.STEPS)
        assertFalse(holder.uiState.value.picturesSheet)
        assertEquals(PictureLevel.STEPS, configRepository.storedOptions.pictureLevel)
        assertEquals(3, holder.uiState.value.serverCost)
    }

    @Test
    fun aLevelThePackDoesntCoverCantBeChosen() = runUnconfined {
        withPicturesServer(2, level = PictureLevel.NONE)
        val holder = holder()
        holder.openPictures()
        holder.setPictureLevel(PictureLevel.STEPS)
        assertEquals(PictureLevel.NONE, configRepository.storedOptions.pictureLevel)
        assertTrue(holder.uiState.value.picturesSheet)
    }

    @Test
    fun stepPicturesAreKeptWithTheirSteps() = runUnconfined {
        withPicturesServer(5, level = PictureLevel.STEPS)
        val holder = holder()
        backend.generateReplies += donePictures(2, steps = listOf(StepPictureBytes(2, picture), StepPictureBytes(9, picture)))
        holder.generateOnServer()
        assertEquals(PictureLevel.STEPS, backend.generated.single().image)
        assertEquals(listOf(2), saved.rows.value.single().recipe!!.stepPictures.map { it.step }, "a step that isn't there is dropped")
    }

    @Test
    fun failedPicturesLeaveANoticeForTheResultThatArrived() = runUnconfined {
        withPicturesServer(5, level = PictureLevel.STEPS)
        val holder = holder()
        backend.generateReplies += donePictures(3, dish = null, imageFailed = true, stepsFailed = true)
        holder.generateOnServer()
        val id = saved.rows.value.single().id
        assertEquals(PictureNotice(dishFailed = true, stepsFailed = true), holder.uiState.value.pictureNotices[id])
        assertNull(saved.rows.value.single().recipe!!.picture)
        holder.pictureNoticeSeen(id)
        assertTrue(holder.uiState.value.pictureNotices.isEmpty(), "not again when it is opened later")
    }

    @Test
    fun aStepsRecipeWithNoStepWorthAPictureSaysNothing() = runUnconfined {
        withPicturesServer(5, level = PictureLevel.STEPS)
        val holder = holder()
        backend.generateReplies += donePictures(2)
        holder.generateOnServer()
        assertTrue(holder.uiState.value.pictureNotices.isEmpty())
    }

    @Test
    fun picturesThatCantBeKeptStillSaveTheRecipe() = runUnconfined {
        withPicturesServer(5, level = PictureLevel.DISH)
        pictureStore.fails = true
        val holder = holder()
        backend.generateReplies += donePictures(3)
        holder.generateOnServer()
        val row = saved.rows.value.single()
        assertNull(row.recipe!!.picture)
        assertEquals(PictureNotice(dishFailed = true, stepsFailed = false), holder.uiState.value.pictureNotices[row.id])
    }

    @Test
    fun aRecoveredGenerationBringsItsPicturesToo() = runUnconfined {
        withPicturesServer(5, level = PictureLevel.DISH)
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        val held = paidRepository.get().pendingGeneration
        assertEquals(PictureLevel.DISH, held?.image)
        backend.polls = ArrayDeque(listOf(donePictures(3)))
        now += 60_000
        holder.onAppResume()
        assertEquals(listOf(held!!.requestId), backend.polled)
        val row = saved.rows.value.single()
        assertEquals(RECIPE_PICTURE_DISH, row.recipe!!.picture?.file)
        assertEquals(held.requestId, row.recipe!!.requestId)
    }

    @Test
    fun aChargedFailureWithPicturesCountsOnlyTheTextsShare() = runUnconfined {
        // The server gives every picture share back when the text fails (functions/CONTRACT.md).
        for ((level, textPrice) in listOf(PictureLevel.DISH to 1, PictureLevel.STEPS to 1, PictureLevel.STEPS to 2)) {
            withPicturesServer(8, level = level, costs = pictureCosts.copy(recipe = textPrice))
            val holder = holder()
            backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 8 - textPrice, charged = true))
            holder.generateOnServer()
            assertEquals(level, backend.generated.last().image)
            assertEquals(RecipeEvent.ServerRefused(textPrice), holder.uiState.value.event)
            assertEquals(8 - textPrice, holder.uiState.value.paid.balance)
        }
    }

    @Test
    fun anEarlierRequestWithPicturesThatFailedCountsOnlyTheTextsShare() = runUnconfined {
        withPicturesServer(8, level = PictureLevel.STEPS)
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        backend.polls = ArrayDeque(listOf(ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 7, charged = true))))
        now += 60_000
        holder.onAppResume()
        assertEquals(PaidEvent.EarlierRefused(1), holder.uiState.value.paid.event)
    }

    @Test
    fun aRequestWithPicturesRefusedAsInvalidClearsTheFlagAndAsksAgain() = runUnconfined {
        withPicturesServer(5, level = PictureLevel.DISH)
        val holder = holder()
        backend.balanceImage = false
        backend.generateReplies += ServerResult.Err(ServerError.INVALID_REQUEST)
        val before = backend.balanceCalls
        holder.generateOnServer()
        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
        assertEquals(before + 1, backend.balanceCalls)
        assertFalse(paidRepository.get().serverTakesRecipeImage)
        assertFalse(holder.uiState.value.pictures.shown)
        holder.consumeEvent()
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertNull(backend.generated.last().image, "the next try goes without pictures")
    }

    @Test
    fun imageUnavailableTakesNothingAndRefreshesTheTable() = runUnconfined {
        withPicturesServer(5, level = PictureLevel.DISH)
        val holder = holder()
        backend.balanceCosts = RecipeCosts()
        backend.generateReplies += ServerResult.Err(ServerError.IMAGE_UNAVAILABLE)
        holder.generateOnServer()
        assertEquals(RecipeEvent.PicturesUnavailable, holder.uiState.value.event)
        assertNull(paidRepository.get().pendingGeneration)
        assertEquals(5, holder.uiState.value.paid.balance)
        assertFalse(holder.uiState.value.pictures.shown, "the level is gone with the new table")
        holder.consumeEvent()
        backend.generateReplies += done(4)
        holder.generateOnServer()
        val again = backend.generated.last()
        assertNull(again.image)
        assertTrue(again.requestId != backend.generated.first().requestId, "a new request")
    }

    @Test
    fun aRecipeWithPicturesIsAskedAboutForLonger() = runUnconfined {
        withPicturesServer(5, level = PictureLevel.DISH)
        val holder = holder()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 5, charged = true, acceptsRecipeImage = JsonPrimitive(true)))
        backend.polls = ArrayDeque(List(200) { ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 5, charged = true, acceptsRecipeImage = JsonPrimitive(true))) })
        val began = now
        holder.generateOnServer()
        assertTrue(now - began >= 200_000, "past a plain recipe's 150 s: ${now - began}")
        assertEquals(ServerIssue.OFFLINE, holder.uiState.value.paid.issue)
    }

    @Test
    fun theWritingScreenKnowsThePicturesAsked() = runUnconfined {
        withPicturesServer(5, level = PictureLevel.STEPS)
        val holder = holder()
        backend.generateGate = CompletableDeferred()
        backend.generateReplies += donePictures(2)
        holder.generateOnServer()
        assertEquals(PictureLevel.STEPS, holder.uiState.value.paid.writingPictures)
        backend.generateGate!!.complete(Unit)
    }

    @Test
    fun theOldPicturesAreSweptOnceTheSavedListIsRead() = runUnconfined {
        saved.rows.value = listOf(SavedRecipe.of("kept", sampleRecipe, 1))
        holder()
        assertEquals(setOf("kept"), pictureStore.sweptWith)
    }

    // --- Report this recipe ----------------------------------------------------------------

    private suspend fun TestScope.reportable(): Pair<RecipeStateHolder, SavedRecipe> {
        withPicturesServer(5, level = PictureLevel.DISH)
        val holder = holder()
        backend.generateReplies += donePictures(3)
        holder.generateOnServer()
        holder.consumeEvent()
        return holder to saved.rows.value.single()
    }

    @Test
    fun aServerResultCanBeReportedWithAReasonAndANote() = runUnconfined {
        val (holder, row) = reportable()
        assertEquals(ReportFoot.AVAILABLE, holder.uiState.value.reportFoot(row))
        holder.openReport(row.id)
        val sheet = holder.uiState.value.report!!
        assertTrue(ReportReason.PICTURE in sheet.reasons, "it has a picture")
        holder.sendReport()
        assertTrue(holder.uiState.value.report!!.reasonMissing, "Choose a reason.")
        assertTrue(backend.reports.isEmpty())
        holder.chooseReportReason(ReportReason.UNSAFE)
        holder.setReportNote("  Leaves rice out overnight.  ")
        holder.sendReport()
        val sent = backend.reports.single()
        assertEquals(RecipeReport(sheet.reportId, row.requestId!!, ReportReason.UNSAFE, "Leaves rice out overnight.", "en"), sent)
        assertNull(holder.uiState.value.report)
        assertTrue(holder.uiState.value.reportSent)
        assertEquals(ReportFoot.REPORTED, holder.uiState.value.reportFoot(row))
        assertEquals(listOf(row.requestId), configRepository.storedOptions.reportedRequests, "remembered across launches")
    }

    @Test
    fun aFailedReportIsSentAgainWithTheSameId() = runUnconfined {
        val (holder, row) = reportable()
        holder.openReport(row.id)
        holder.chooseReportReason(ReportReason.OTHER)
        backend.reportReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.sendReport()
        assertEquals(ReportStatus.FAILED, holder.uiState.value.report!!.status)
        holder.sendReport()
        assertEquals(2, backend.reports.size)
        assertEquals(backend.reports[0].reportId, backend.reports[1].reportId)
        assertTrue(holder.uiState.value.reportSent)
    }

    @Test
    fun theReportLimitIsSaidAndNotRetried() = runUnconfined {
        val (holder, row) = reportable()
        holder.openReport(row.id)
        holder.chooseReportReason(ReportReason.OFFENSIVE)
        backend.reportReplies += ServerResult.Err(ServerError.REPORT_LIMIT)
        holder.sendReport()
        assertEquals(ReportStatus.LIMIT, holder.uiState.value.report!!.status)
        holder.sendReport()
        assertEquals(1, backend.reports.size)
        assertEquals(ReportFoot.AVAILABLE, holder.uiState.value.reportFoot(row))
    }

    @Test
    fun noReportForAPhoneRecipeAnOldRowOrWithoutAnAccount() = runUnconfined {
        withPicturesServer(5)
        saved.rows.value = listOf(
            SavedRecipe.of("phone", sampleRecipe.copy(source = RecipeSource.DEVICE), 1),
            SavedRecipe.of("old", sampleRecipe.copy(source = RecipeSource.SERVER), 2)
        )
        val holder = holder()
        saved.rows.value.forEach { row ->
            assertEquals(ReportFoot.HIDDEN, holder.uiState.value.reportFoot(row), row.id)
            holder.openReport(row.id)
            assertNull(holder.uiState.value.report)
        }
        account = FakeAccount(AccountKind.NONE)
        val signedOut = holder()
        val server = SavedRecipe.of("new", sampleRecipe.copy(source = RecipeSource.SERVER, requestId = "req"), 3)
        assertEquals(ReportFoot.HIDDEN, signedOut.uiState.value.reportFoot(server))
        assertEquals(0, account.anonymousCreated, "never an account for a report")
    }

    @Test
    fun aResultTheServerCantReportAnyMoreSaysSoWithoutTryAgain() = runUnconfined {
        val (holder, row) = reportable()
        holder.openReport(row.id)
        holder.chooseReportReason(ReportReason.OTHER)
        backend.reportReplies += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        holder.sendReport()
        assertEquals(ReportStatus.UNKNOWN, holder.uiState.value.report!!.status)
        holder.sendReport()
        assertEquals(1, backend.reports.size, "nothing sent again")
        assertEquals(ReportFoot.AVAILABLE, holder.uiState.value.reportFoot(row), "not remembered as reported")
    }

    @Test
    fun aReportIdRefusedForAnotherResultIsReplacedOnTryAgain() = runUnconfined {
        val (holder, row) = reportable()
        holder.openReport(row.id)
        holder.chooseReportReason(ReportReason.OTHER)
        backend.reportReplies += ServerResult.Err(ServerError.INVALID_REQUEST)
        holder.sendReport()
        assertEquals(ReportStatus.FAILED, holder.uiState.value.report!!.status)
        holder.sendReport()
        assertEquals(2, backend.reports.size)
        assertTrue(backend.reports[0].reportId != backend.reports[1].reportId)
    }

    @Test
    fun theNoteStopsAt500() = runUnconfined {
        val (holder, row) = reportable()
        holder.openReport(row.id)
        holder.setReportNote("x".repeat(700))
        assertEquals(REPORT_NOTE_MAX, holder.uiState.value.report!!.note.length)
    }
    // --- Describe what you want: the wish, only to a server that says acceptsWish -------------

    private fun withWishServer(balance: Int, takes: Boolean, withoutItems: Boolean = false) {
        withBalance(balance)
        paidRepository = InMemoryRecipePaidRepository(
            RecipePaidSnapshot(allergenConsent = agreed, balance = balance, serverTakesWish = takes, serverTakesWishWithoutItems = withoutItems)
        )
        backend.balanceWish = takes
        backend.balanceWishWithoutItems = withoutItems
    }

    /** A holder whose wish cooks with spinach: the wish's own ticks start empty (2026-12-07). */
    private fun TestScope.wishHolder() = holder().also { it.toggleWishItem("spinach") }

    @Test
    fun theWishGoesToAServerThatReadsIt() = runUnconfined {
        withWishServer(5, takes = true)
        val holder = wishHolder()
        assertTrue(holder.uiState.value.paid.takesWish)
        backend.generateReplies += done(4)
        holder.generateOnServer("  something warm, no oven ")
        val sent = backend.generated.single()
        assertEquals("something warm, no oven", sent.wish)
        assertEquals(WireKind.RECIPE, sent.kind)
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
    }

    @Test
    fun theFormNeverSendsAWish() = runUnconfined {
        withWishServer(5, takes = true)
        val holder = wishHolder()
        holder.setWish("something warm")
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertNull(backend.generated.single().wish, "the draft belongs to its own screen")
    }

    @Test
    fun aServerThatDoesntReadWishesIsNeverSentOneWithoutIt() = runUnconfined {
        withWishServer(5, takes = false)
        val holder = wishHolder()
        holder.generateOnServer("something warm")
        assertTrue(backend.generated.isEmpty(), "nothing sent rather than the wish left out")
        val wishState = holder.uiState.value.copy(forWish = true)
        assertFalse(wishState.canGenerateOnServer)
        assertTrue(wishState.actions.primary != RecipeAction.SERVER)
    }

    @Test
    fun anEmptyWishSendsNothing() = runUnconfined {
        withWishServer(5, takes = true)
        val holder = wishHolder()
        holder.generateOnServer("   ")
        assertTrue(backend.generated.isEmpty())
    }

    @Test
    fun aWishIsAlwaysOneRecipeEvenInMenuMode() = runUnconfined {
        withWishServer(10, takes = true)
        val holder = wishHolder()
        holder.setMode(RecipeMode.MENU)
        backend.generateReplies += done(9)
        holder.generateOnServer("something warm")
        val sent = backend.generated.single()
        assertEquals(WireKind.RECIPE, sent.kind)
        assertNull(sent.courses)
        assertEquals(RecipeMode.MENU, holder.uiState.value.mode, "the form keeps its own mode")
    }

    @Test
    fun aRefusedWishSaysSoAndTakesNothing() = runUnconfined {
        withWishServer(5, takes = true)
        val holder = wishHolder()
        backend.generateReplies += ServerResult.Err(ServerError.WISH_REFUSED)
        holder.generateOnServer("something odd")
        assertEquals(RecipeEvent.WishRefused, holder.uiState.value.event)
        assertNull(paidRepository.get().pendingGeneration)
        assertTrue(paidRepository.get().serverTakesWish, "the capability stays")
        holder.consumeEvent()
        backend.generateReplies += done(4)
        holder.generateOnServer("something warm")
        assertTrue(backend.generated[0].requestId != backend.generated[1].requestId, "a new request id next time")
    }

    @Test
    fun aWishRefusedAsInvalidWithoutAFieldClearsTheFlag() = runUnconfined {
        withWishServer(5, takes = true)
        val holder = wishHolder()
        backend.balanceWish = false
        backend.generateReplies += ServerResult.Err(ServerError.INVALID_REQUEST)
        val before = backend.balanceCalls
        holder.generateOnServer("something warm")
        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
        assertFalse(paidRepository.get().serverTakesWish)
        assertEquals(before + 1, backend.balanceCalls)
    }

    @Test
    fun aKeptWishRequestIsAskedAboutWithTheSameWish() = runUnconfined {
        withWishServer(5, takes = true)
        val holder = wishHolder()
        holder.setWish("something warm")
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer("something warm")
        val held = paidRepository.get().pendingGeneration
        assertEquals("something warm", held?.wish)
        backend.generateReplies += done(4)
        holder.retryServer(ServerAsk.WISH)
        assertEquals(held?.requestId, backend.generated.last().requestId)
        assertEquals("something warm", backend.generated.last().wish)
    }

@Test
    fun aFailedWishRequestTriedAgainFromAnotherScreenKeepsItsWish() = runUnconfined {
        withWishServer(5, takes = true)
        val holder = wishHolder()
        // The reply says acceptsWish, as a server that reads wishes does beside every balance.
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 5, charged = false, acceptsWish = JsonPrimitive(true)))
        holder.generateOnServer("something warm")
        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
        assertNull(paidRepository.get().pendingGeneration)
        holder.consumeEvent()
        // The wish screen is gone (its draft with it); the snackbar's Try again is on the Recipes screen.
        holder.setWish("")
        assertEquals("something warm", holder.lastServerWish)
        backend.generateReplies += done(4)
        holder.generateAgainOnServer()
        assertEquals(2, backend.generated.size)
        assertEquals("something warm", backend.generated.last().wish)
        assertTrue(backend.generated[0].requestId != backend.generated[1].requestId)
    }

    @Test
    fun aFormRequestTriedAgainCarriesNoEarlierWish() = runUnconfined {
        withWishServer(5, takes = true)
        val holder = wishHolder()
        backend.generateReplies += done(4)
        holder.generateOnServer("something warm")
        holder.consumeEvent()
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 4, charged = false))
        holder.generateOnServer()
        holder.consumeEvent()
        assertNull(holder.lastServerWish)
        backend.generateReplies += done(3)
        holder.generateAgainOnServer()
        assertNull(backend.generated.last().wish)
    }

    @Test
    fun aHeldWishRequestKeepsItsWishAcrossARelaunch() = runUnconfined {
        withWishServer(5, takes = true)
        val holder = wishHolder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer("something warm")
        val held = paidRepository.get().pendingGeneration
        assertEquals("something warm", held?.wish)
        // What the app keeps on disk, read back by the next launch.
        val stored = RecipeJson.encodeToString(RecipePaidSnapshot.serializer(), paidRepository.get())
        paidRepository = InMemoryRecipePaidRepository(RecipeJson.decodeFromString(RecipePaidSnapshot.serializer(), stored))
        val relaunched = holder()
        assertEquals("something warm", paidRepository.get().pendingGeneration?.wish)
        backend.generateReplies += done(4)
        relaunched.retryServer()
        assertEquals(held?.requestId, backend.generated.last().requestId)
        assertEquals("something warm", backend.generated.last().wish)
        assertEquals("something warm", relaunched.lastServerWish)
    }

    @Test
    fun theWishWaitsBehindTheAllergenConsent() = runUnconfined {
        withWishServer(5, takes = true)
        paidRepository = InMemoryRecipePaidRepository(RecipePaidSnapshot(balance = 5, serverTakesWish = true))
        pantry.value = pantry.value.copy(settings = pantry.value.settings.copy(allergens = setOf("Peanuts")))
        val holder = wishHolder()
        holder.generateOnServer("something warm")
        assertEquals(ConsentPrompt.BEFORE_WRITING, holder.uiState.value.paid.consentPrompt)
        assertTrue(backend.generated.isEmpty())
        backend.generateReplies += done(4)
        holder.agreeToAllergenConsent()
        assertEquals("something warm", backend.generated.single().wish)
    }

    // --- The wish's own ticks, and a wish with none (2026-12-07) --------------------------------

    @Test
    fun theWishsTicksAreItsOwnAndStartEmpty() = runUnconfined {
        withWishServer(5, takes = true)
        val holder = holder()
        val form = holder.uiState.value.selectedIds
        assertEquals(3, form.size, "the form's three pre-ticks")
        assertTrue(holder.uiState.value.forWishScreen().selectedIds.isEmpty(), "never the form's")
        holder.toggleWishItem("milk")
        assertEquals(setOf("milk"), holder.uiState.value.forWishScreen().selectedIds)
        assertEquals(form, holder.uiState.value.selectedIds, "the form's ticks stay as they were")
        backend.generateReplies += done(4)
        holder.generateOnServer("something warm")
        assertEquals(listOf("Milk"), backend.generated.single().ingredients.map { it.name })
        holder.setWish("warm")
        holder.startWish()
        assertEquals("", holder.uiState.value.wish)
        assertTrue(holder.uiState.value.wishSelection.isEmpty())
    }

    @Test
    fun aWishWithNothingTickedGoesWithNoItemsToAServerThatSaysSo() = runUnconfined {
        withWishServer(5, takes = true, withoutItems = true)
        val holder = holder()
        assertTrue(holder.uiState.value.paid.takesWishWithoutItems)
        assertTrue(holder.uiState.value.forWishScreen().canGenerateOnServer)
        backend.generateReplies += done(4)
        holder.generateOnServer("something warm")
        val sent = backend.generated.single()
        assertEquals("something warm", sent.wish)
        assertEquals(WireKind.RECIPE, sent.kind)
        assertTrue(sent.ingredients.isEmpty(), "no item made up")
        assertNull(sent.optionalIngredients, "Send all products is off: nothing from the pantry")
        assertTrue("\"ingredients\":[]" in RecipeJson.encodeToString(GenerateRequest.serializer(), sent))
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
    }

    @Test
    fun aWishWithNothingTickedIsNeverSentToAServerWithoutTheFlag() = runUnconfined {
        withWishServer(5, takes = true, withoutItems = false)
        val holder = holder()
        val wish = holder.uiState.value.forWishScreen()
        assertFalse(wish.canGenerateOnServer, "the server isn't offered")
        assertTrue(wish.actions.primary != RecipeAction.SERVER)
        holder.generateOnServer("something warm")
        assertTrue(backend.generated.isEmpty(), "nothing sent rather than items made up")
        holder.toggleWishItem("milk")
        assertTrue(holder.uiState.value.forWishScreen().canGenerateOnServer, "with an item ticked it is")
    }

    @Test
    fun theFormStillNeedsATickWhateverTheServerSays() = runUnconfined {
        withWishServer(5, takes = true, withoutItems = true)
        val holder = holder()
        holder.selectItems(emptyList())
        holder.generateOnServer()
        assertTrue(backend.generated.isEmpty())
    }

    @Test
    fun withSendAllOnAWishWithNothingTickedSendsThePantryAsOptionalOnly() = runUnconfined {
        withWishServer(5, takes = true, withoutItems = true)
        paidRepository = InMemoryRecipePaidRepository(
            RecipePaidSnapshot(allergenConsent = agreed, balance = 5, serverTakesWish = true, serverTakesWishWithoutItems = true, serverTakesOptional = true)
        )
        backend.balanceOptional = true
        val holder = holder()
        holder.setSendAllItems(true)
        backend.generateReplies += done(4)
        holder.generateOnServer("something warm")
        val sent = backend.generated.single()
        assertTrue(sent.ingredients.isEmpty())
        assertEquals(listOf("Bread", "Spinach", "Greek yoghurt 2%", "Milk"), sent.optionalIngredients?.map { it.name })
    }

    @Test
    fun aNoItemsWishRefusedAsInvalidClearsOnlyTheNewFlag() = runUnconfined {
        withWishServer(5, takes = true, withoutItems = true)
        val holder = holder()
        backend.balanceWishWithoutItems = false
        backend.generateReplies += ServerResult.Err(ServerError.INVALID_REQUEST)
        val before = backend.balanceCalls
        holder.generateOnServer("something warm")
        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
        assertFalse(paidRepository.get().serverTakesWishWithoutItems)
        assertTrue(paidRepository.get().serverTakesWish, "a wish with items still goes")
        assertEquals(before + 1, backend.balanceCalls)
        holder.toggleWishItem("milk")
        assertTrue(holder.uiState.value.forWishScreen().canGenerateOnServer)
    }

    @Test
    fun aWishWithItemsRefusedAsInvalidStillClearsAcceptsWish() = runUnconfined {
        withWishServer(5, takes = true, withoutItems = true)
        val holder = wishHolder()
        backend.balanceWish = false
        backend.balanceWishWithoutItems = false
        backend.generateReplies += ServerResult.Err(ServerError.INVALID_REQUEST)
        holder.generateOnServer("something warm")
        assertFalse(paidRepository.get().serverTakesWish)
    }

    @Test
    fun aFailedWishTriedAgainResendsTheSameTicks() = runUnconfined {
        withWishServer(5, takes = true)
        val holder = holder()
        holder.toggleWishItem("milk")
        backend.generateReplies += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 5, charged = false, acceptsWish = JsonPrimitive(true)))
        holder.generateOnServer("something warm")
        holder.consumeEvent()
        // The screen is opened afresh meanwhile: its draft and ticks are gone.
        holder.startWish()
        backend.generateReplies += done(4)
        holder.generateAgainOnServer()
        assertEquals(listOf("Milk"), backend.generated.last().ingredients.map { it.name })
        assertEquals("something warm", backend.generated.last().wish)
    }

    @Test
    fun aHeldNoItemsWishIsAskedAboutUnchanged() = runUnconfined {
        withWishServer(5, takes = true, withoutItems = true)
        val holder = holder()
        holder.setWish("something warm")
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer("something warm")
        val held = paidRepository.get().pendingGeneration
        assertTrue(held!!.ingredients.isEmpty())
        backend.generateReplies += done(4)
        holder.retryServer(ServerAsk.WISH)
        assertEquals(held.requestId, backend.generated.last().requestId)
        assertTrue(backend.generated.last().ingredients.isEmpty())
    }

    // --- Try again after a change ------------------------------------------------------------------

    /** A request held after "No connection", with a server that knows `getGeneration`. */
    private fun TestScope.heldForm(balance: Int = 5): RecipeStateHolder {
        withBalance(balance)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        assertEquals(ServerIssue.OFFLINE, holder.uiState.value.paid.issue)
        // Long enough ago that the server's "never got it" is final.
        now += ON_ITS_WAY_MILLIS
        return holder
    }

    @Test
    fun tryAgainAfterTheTicksChangedSendsTheTicksOnTheScreenAndNeverTheOldOnes() = runUnconfined {
        val holder = heldForm()
        val old = backend.generated.single()
        val untick = holder.uiState.value.selectedIds.first()
        val gone = holder.uiState.value.rows.first { it.id == untick }.item.name
        holder.toggleItem(untick)
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.generateReplies += done(4)
        holder.retryServer()

        assertEquals(listOf(old.requestId), backend.polled, "asked about first, free")
        assertEquals(2, backend.generated.size, "the old one is not started")
        val sent = backend.generated.last()
        assertTrue(sent.requestId != old.requestId)
        assertFalse(gone in sent.ingredients.map { it.name })
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
        assertNull(paidRepository.get().pendingGeneration)
        assertNull(holder.uiState.value.paid.issue)
    }

    @Test
    fun tryAgainOnAChangedFormShowsTheHeldRequestThatWasWrittenAndSendsNothing() = runUnconfined {
        val holder = heldForm()
        holder.updateConfig { it.copy(servings = 4) }
        backend.polls!! += done(4)
        backend.generateReplies += done(3, sampleRecipe.copy(title = "Second"))
        holder.retryServer()

        assertEquals(1, backend.generated.size)
        val row = saved.rows.value.single()
        assertEquals(row.id, assertIs<RecipeEvent.Written>(holder.uiState.value.event).savedId)
        assertEquals(setOf(row.id), holder.uiState.value.beforeChanges)
        assertEquals(4, holder.uiState.value.paid.balance)
        assertNull(holder.uiState.value.paid.issue)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun anUnchangedFormsHeldRequestSaysNothingAboutChanges() = runUnconfined {
        val holder = heldForm()
        backend.polls!! += done(4)
        holder.retryServer()
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
        assertTrue(holder.uiState.value.beforeChanges.isEmpty())
    }

    @Test
    fun aHeldMenuThatWasWrittenIsShownAndTheChangedOneWaits() = runUnconfined {
        withBalance(20)
        backend.polls = ArrayDeque()
        val holder = holder()
        holder.setMode(RecipeMode.MENU)
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        val courses = if (holder.uiState.value.courses == 3) 2 else 3
        holder.setCourses(courses)
        backend.polls!! += done(16, recipe = null, menu = sampleMenu(2))
        backend.generateReplies += done(11, recipe = null, menu = sampleMenu(3))
        holder.generateOnServer()
        assertEquals(1, backend.generated.size)
        val row = saved.rows.value.single()
        assertTrue(row.menu != null)
        assertEquals(setOf(row.id), holder.uiState.value.beforeChanges)
        assertEquals(16, holder.uiState.value.paid.balance)
        assertEquals(courses, holder.uiState.value.courses)
    }

    @Test
    fun aHeldWishThatWasWrittenIsShownAndTheChangedOneWaits() = runUnconfined {
        withWishServer(5, takes = true, withoutItems = true)
        backend.polls = ArrayDeque()
        val holder = holder()
        holder.setWish("something warm")
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer("something warm")
        holder.toggleWishItem("milk")
        holder.setWish("something cold")
        backend.polls!! += done(4)
        backend.generateReplies += done(3)
        holder.retryServer(ServerAsk.WISH)
        assertEquals(1, backend.generated.size)
        assertEquals(setOf(saved.rows.value.single().id), holder.uiState.value.beforeChanges)
        assertEquals("something cold", holder.uiState.value.wish)
        assertEquals(setOf("milk"), holder.uiState.value.wishSelection)
    }

    @Test
    fun withNothingTickedTheHeldRequestThatWasWrittenIsShown() = runUnconfined {
        val holder = heldForm()
        holder.uiState.value.selectedIds.toList().forEach(holder::toggleItem)
        backend.polls!! += done(4)
        holder.retryServer()
        val row = saved.rows.value.single()
        assertEquals(row.id, assertIs<RecipeEvent.Written>(holder.uiState.value.event).savedId)
        assertEquals(setOf(row.id), holder.uiState.value.beforeChanges)
    }

    @Test
    fun afterARelaunchAnotherAskShowsTheHeldOneThatWasWritten() = runUnconfined {
        heldForm()
        backend.polls!! += ServerResult.Err(ServerError.OFFLINE)
        val after = holder()
        backend.polls!!.clear()
        after.updateConfig { it.copy(servings = 4) }
        backend.polls!! += done(4)
        backend.generateReplies += done(3)
        after.generateOnServer()
        assertEquals(1, backend.generated.size)
        assertEquals(setOf(saved.rows.value.single().id), after.uiState.value.beforeChanges)
    }

    @Test
    fun aHeldRequestThatArrivesAfterThePersonLeftIsUnreadAndStillSaysItIsFromBefore() = runUnconfined {
        val holder = heldForm()
        now += 10 * 60_000L
        holder.updateConfig { it.copy(servings = 4) }
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4))
        backend.polls!! += done(4)
        backend.generateReplies += done(3)
        onWait = { it?.setOnScreen(false) }
        holder.generateOnServer()
        val after = holder.uiState.value
        val row = saved.rows.value.single()
        assertEquals(1, backend.generated.size)
        assertEquals(RecipeEvent.SavedUnread(menu = false, recipesLeft = 4), after.event)
        assertTrue(after.isUnread(row.id))
        assertEquals(setOf(row.id), after.beforeChanges, "for when it is opened")
        assertNull(after.paid.writing)
    }

    @Test
    fun aHeldRequestWrittenButSentWithoutItsRecipeStillStopsTheNewOne() = runUnconfined {
        val holder = heldForm()
        holder.updateConfig { it.copy(servings = 4) }
        backend.polls!! += done(4, recipe = null)
        backend.generateReplies += done(3)
        holder.generateOnServer()
        assertEquals(1, backend.generated.size, "charged already by this tap")
        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
        assertNull(holder.uiState.value.paid.writing)
        assertNull(paidRepository.get().pendingGeneration, "and never stands in the way of the next tap")
    }

    @Test
    fun aHeldRequestThatFailedFreeLetsTheNewOneGo() = runUnconfined {
        val holder = heldForm()
        holder.updateConfig { it.copy(servings = 4) }
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 5, charged = false))
        backend.generateReplies += done(4)
        holder.generateOnServer()
        assertEquals(2, backend.generated.size)
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
        assertTrue(holder.uiState.value.beforeChanges.isEmpty())
    }

    @Test
    fun signingOutWhileTheHeldRequestIsAskedAboutSendsNothingNew() = runUnconfined {
        val holder = heldForm()
        holder.updateConfig { it.copy(servings = 4) }
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 5, charged = false))
        backend.generateReplies += done(4)
        val gate = CompletableDeferred<Unit>()
        backend.pollGate = gate
        holder.generateOnServer()
        holder.signOut()
        gate.complete(Unit)
        assertEquals(1, backend.generated.size)
        assertNull(holder.uiState.value.paid.writing)
        assertNull(holder.uiState.value.paid.sheet)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun theNewRequestWaitsWithItsAllergensOnceTheConsentIsWithdrawnMeanwhile() = runUnconfined {
        val holder = heldForm()
        holder.updateConfig { it.copy(servings = 4) }
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 5))
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 5, charged = false))
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.generateReplies += done(4)
        onWait = { it?.setAllergenConsent(false) }
        holder.generateOnServer()
        assertEquals(1, backend.generated.size)
        assertNull(holder.uiState.value.paid.writing)
    }

    @Test
    fun aChangedFormStillOfflineKeepsTheHeldRequest() = runUnconfined {
        val holder = heldForm()
        holder.updateConfig { it.copy(servings = 4) }
        backend.polls!! += ServerResult.Err(ServerError.OFFLINE)
        holder.retryServer()

        assertEquals(1, backend.generated.size, "nothing new past one that may be on the server")
        assertEquals("req0", paidRepository.get().pendingGeneration?.requestId)
        assertEquals(ServerIssue.OFFLINE, holder.uiState.value.paid.issue)
        assertNull(holder.uiState.value.paid.writing)
    }

    @Test
    fun aFormChangedAndChangedBackGoesOnWithTheSameRequest() = runUnconfined {
        val holder = heldForm()
        val servings = holder.uiState.value.config.servings
        holder.updateConfig { it.copy(servings = servings + 2) }
        holder.updateConfig { it.copy(servings = servings) }
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.generateReplies += done(4)
        holder.retryServer()
        assertEquals(backend.generated[0], backend.generated[1])
    }

    @Test
    fun picturesAskedForAreNotAChangeWhileOffline() = runUnconfined {
        val costs = RecipeCosts(recipeImage = 2)
        withBalance(5)
        paidRepository = InMemoryRecipePaidRepository(RecipePaidSnapshot(allergenConsent = agreed, balance = 5, costs = costs, serverTakesRecipeImage = true))
        backend.balanceCosts = costs
        backend.balanceImage = true
        backend.polls = ArrayDeque()
        val holder = holder()
        holder.setPictureLevel(PictureLevel.DISH)
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        assertEquals(PictureLevel.DISH, backend.generated.single().image)
        backend.polls!! += done(3)
        holder.retryServer()
        assertEquals(1, backend.generated.size, "the same request, asked about")
        assertEquals(1, saved.rows.value.size)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun withNothingTickedAnyMoreTryAgainOnlyAsksAboutTheHeldRequest() = runUnconfined {
        val holder = heldForm()
        holder.uiState.value.selectedIds.toList().forEach(holder::toggleItem)
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        holder.retryServer()
        assertEquals(1, backend.generated.size)
        assertNull(paidRepository.get().pendingGeneration)
        assertNull(holder.uiState.value.paid.issue)
        assertNull(holder.uiState.value.paid.writing)
    }

    @Test
    fun aRecoveryNeverStartsWhatTheFormNoLongerAsksFor() = runUnconfined {
        val holder = heldForm()
        holder.updateConfig { it.copy(servings = 4) }
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        now += 10 * 60_000L
        holder.onAppResume()
        assertEquals(listOf("req0"), backend.polled)
        assertEquals(1, backend.generated.size)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun tryAgainAfterTheWishOrItsTicksChangedSendsWhatTheScreenShows() = runUnconfined {
        withWishServer(5, takes = true, withoutItems = true)
        backend.polls = ArrayDeque()
        val holder = holder()
        holder.setWish("something warm")
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer("something warm")
        holder.toggleWishItem("milk")
        holder.setWish("something cold")
        now += ON_ITS_WAY_MILLIS
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.generateReplies += done(4)
        holder.retryServer(ServerAsk.WISH)
        assertEquals(2, backend.generated.size)
        assertEquals("something cold", backend.generated.last().wish)
        assertEquals(listOf("Milk"), backend.generated.last().ingredients.map { it.name })
        assertTrue(backend.generated[0].requestId != backend.generated[1].requestId)
    }

    @Test
    fun tryAgainOnTheWishScreenSendsTheWishNotTheFormsHeldRequest() = runUnconfined {
        withWishServer(5, takes = true, withoutItems = true)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        holder.startWish()
        holder.setWish("something warm")
        now += ON_ITS_WAY_MILLIS
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.generateReplies += done(4)
        holder.retryServer(ServerAsk.WISH)
        assertEquals(2, backend.generated.size)
        assertEquals("something warm", backend.generated.last().wish)
    }

    /** The app back in front with something held: no answer about that, but the balance as it is now. */
    private fun RecipeStateHolder.balanceNow(balance: Int) {
        backend.balance = ServerResult.Ok(balance)
        backend.polls = ArrayDeque(listOf(ServerResult.Err(ServerError.OFFLINE)))
        now += 10 * 60_000L
        onAppResume()
        backend.polls = ArrayDeque()
        assertEquals(balance, uiState.value.paid.balance)
    }

    /** The held request's own sparks are set aside on the server, which a balance asked for meanwhile
     *  shows: with them the pictures that could be sent now go too. */
    private fun TestScope.heldWithPictures(): RecipeStateHolder {
        val costs = RecipeCosts(recipeImage = 2, recipeImageSteps = 3)
        withBalance(3)
        paidRepository = InMemoryRecipePaidRepository(RecipePaidSnapshot(allergenConsent = agreed, balance = 3, costs = costs, serverTakesRecipeImage = true))
        backend.balanceCosts = costs
        backend.balanceImage = true
        backend.polls = ArrayDeque()
        val holder = holder()
        holder.setPictureLevel(PictureLevel.STEPS)
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        assertEquals(PictureLevel.STEPS, backend.generated.single().image)
        now += ON_ITS_WAY_MILLIS
        return holder
    }

    @Test
    fun aBalanceLoweredByTheHeldRequestIsNoChangeOfTheForm() = runUnconfined {
        val holder = heldWithPictures()
        holder.balanceNow(1)
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.generateReplies += done(0)
        holder.retryServer()
        assertEquals(2, backend.generated.size)
        assertEquals(backend.generated[0], backend.generated[1], "the same request, its pictures included")
        assertNull(holder.uiState.value.paid.sheet)
    }

    @Test
    fun generateWithABalanceLoweredByTheHeldRequestFetchesItAndPaysOnce() = runUnconfined {
        val holder = heldWithPictures()
        holder.balanceNow(0)
        backend.polls!! += done(0)
        holder.generateOnServer()
        assertNull(holder.uiState.value.paid.sheet, "no packs offered for sparks the held request has taken")
        assertEquals(1, backend.generated.size)
        assertEquals(1, saved.rows.value.size)
    }

    @Test
    fun withTooFewSparksTheHeldRequestIsAskedAboutBeforeThePacksOpen() = runUnconfined {
        val holder = heldForm(balance = 1)
        holder.balanceNow(0)
        holder.updateConfig { it.copy(servings = 4) }
        backend.polls!! += done(0)
        holder.retryServer()
        assertEquals(1, saved.rows.value.size, "what was paid for arrives first")
        assertEquals(1, backend.generated.size)
        assertNull(holder.uiState.value.paid.sheet, "nothing over the recipe that just arrived")
        assertNull(holder.uiState.value.paid.writing)
        assertNull(paidRepository.get().pendingGeneration)
        holder.generateOnServer()
        assertTrue(holder.uiState.value.paid.sheet != null, "the packs at the next tap, for the new one")
    }

    @Test
    fun afterARelaunchTryAgainGoesOnWithTheHeldRequest() = runUnconfined {
        withBalance(9)
        backend.polls = ArrayDeque()
        val before = holder()
        before.setMode(RecipeMode.MENU)
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        before.generateOnServer()
        val held = backend.generated.single()
        assertEquals(WireKind.MENU, held.kind)

        // The recovery at launch finds no connection; the form is back at its defaults.
        backend.polls!! += ServerResult.Err(ServerError.OFFLINE)
        val after = holder()
        after.onAppResume()
        assertEquals(RecipeMode.RECIPE, after.uiState.value.mode)
        backend.polls!!.clear()
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        after.retryServer()
        assertEquals(listOf(held, held), backend.generated, "nothing else asked for, nothing dropped")
        assertEquals(held, paidRepository.get().pendingGeneration)
    }

    @Test
    fun tryAgainOnTheFormSendsAHeldWishAsItWasAskedNotTheDraft() = runUnconfined {
        withWishServer(5, takes = true, withoutItems = true)
        backend.polls = ArrayDeque()
        val holder = holder()
        holder.setWish("something warm")
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer("something warm")
        now += ON_ITS_WAY_MILLIS
        holder.setWish("something cold")
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.generateReplies += done(4)
        holder.retryServer()
        assertEquals(backend.generated[0], backend.generated[1])
    }

    @Test
    fun aRequestJustSentIsAskedAboutAgainBeforeItIsLetGo() = runUnconfined {
        val holder = heldForm()
        now -= ON_ITS_WAY_MILLIS
        holder.updateConfig { it.copy(servings = 4) }
        // Still arriving at first: the server has its record a few seconds later.
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.polls!! += done(4)
        backend.generateReplies += done(3, sampleRecipe.copy(title = "Second"))
        var writing = 0
        onWait = { if (it?.uiState?.value?.paid?.writing != null) writing++ }
        holder.retryServer()
        assertEquals(2, writing, "the writing screen stays while it waits")
        assertEquals(1, saved.rows.value.size, "charged, so never lost")
        assertEquals(1, backend.generated.size, "and not paid for beside a new one")
    }

    @Test
    fun aRequestTheServerStillDoesntKnowAfterAMinuteIsLetGo() = runUnconfined {
        val holder = heldForm()
        now -= ON_ITS_WAY_MILLIS
        holder.updateConfig { it.copy(servings = 4) }
        repeat(20) { backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST) }
        backend.generateReplies += done(4)
        holder.retryServer()
        assertEquals((ON_ITS_WAY_MILLIS / ON_ITS_WAY_POLL_MILLIS).toInt() + 1, backend.polled.size)
        assertEquals(2, backend.generated.size)
        assertEquals(1, saved.rows.value.size)
    }

    @Test
    fun aRefusalWhileTheFirstSendMayStillArriveIsNotFinal() = runUnconfined {
        val holder = heldForm()
        now -= ON_ITS_WAY_MILLIS
        // The lost send arrives between: its own sparks are the ones the second one is refused for.
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.generateReplies += ServerResult.Err(ServerError.INSUFFICIENT_CREDITS)
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.polls!! += done(0)
        holder.retryServer()
        assertEquals(1, saved.rows.value.size, "charged, so never lost")
        assertNull(holder.uiState.value.paid.sheet)
        assertEquals(setOf("req0"), backend.generated.map { it.requestId }.toSet())
    }

    @Test
    fun aRefusalIsFinalOnceTheFirstSendCanNoLongerArrive() = runUnconfined {
        val holder = heldForm()
        now -= ON_ITS_WAY_MILLIS
        repeat(20) { backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST) }
        backend.generateReplies += ServerResult.Err(ServerError.USER_DAILY_LIMIT)
        holder.retryServer()
        assertEquals(RecipeEvent.ServerLimitToday, holder.uiState.value.event)
        assertEquals(2, backend.generated.size, "refused once, not over and over")
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun aHeldRequestThatCantBeAskedAboutHoldsTheNewOneBack() = runUnconfined {
        val holder = heldForm()
        backend.polls = null
        holder.updateConfig { it.copy(servings = 4) }
        holder.retryServer()
        assertEquals(1, backend.generated.size, "neither the old one started nor a new one sent past it")
        assertEquals("req0", paidRepository.get().pendingGeneration?.requestId)
        assertEquals(ServerIssue.OFFLINE, holder.uiState.value.paid.issue)
    }

    @Test
    fun aRecoveryAlreadyWaitingDoesntStartWhatTheFormNoLongerAsksFor() = runUnconfined {
        val holder = heldForm()
        now += 10 * 60_000L
        backend.polls!! += ServerResult.Err(ServerError.OVERLOADED)
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        onWait = { it?.updateConfig { config -> config.copy(servings = 4) } }
        holder.onAppResume()
        assertEquals(1, backend.generated.size)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun aRequestSentAgainCountsFromThenAfterARelaunchToo() = runUnconfined {
        val holder = heldForm()
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.retryServer()
        assertEquals(now, paidRepository.get().pendingSinceMillis)

        // Killed there; the next launch asks for something else at once.
        backend.polls!! += ServerResult.Err(ServerError.OFFLINE)
        val after = holder()
        backend.polls!!.clear()
        after.updateConfig { it.copy(servings = 4) }
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.polls!! += done(4)
        backend.generateReplies += done(3, sampleRecipe.copy(title = "Second"))
        after.generateOnServer()
        assertEquals(1, saved.rows.value.size, "charged, so never lost")
        assertEquals(listOf("req0", "req0"), backend.generated.map { it.requestId }, "and nothing new beside it")
    }

    @Test
    fun unknownIsNeverWaitedOutLongerThanAMinuteWhateverTheClockDid() {
        assertTrue(mayStillArrive(sentAt = 1_000, began = 50_000, now = 60_000))
        assertFalse(mayStillArrive(sentAt = 1_000, began = 50_000, now = 61_000))
        assertFalse(mayStillArrive(sentAt = 9_000_000, began = 1_000, now = 61_000), "the clock set back")
        assertFalse(mayStillArrive(sentAt = null, began = 0, now = 0), "every send answered")
    }

    // --- Import from photos ----------------------------------------------------------------------

    private val importCosts = RecipeCosts(recipeImport = 2)

    private fun withImportServer(balance: Int, takes: Boolean = true) {
        withBalance(balance)
        paidRepository = InMemoryRecipePaidRepository(
            RecipePaidSnapshot(allergenConsent = agreed, balance = balance, costs = importCosts, serverTakesImport = takes)
        )
        backend.balanceCosts = importCosts
        backend.balanceImport = takes
    }

    private fun RecipeStateHolder.withPhotos(count: Int): List<ImportPhoto> {
        val photos = (1..count).map { ImportPhoto("p$it", 100, 100, 3) }
        photos.forEach { importStore.tray[it.id] = byteArrayOf(it.id.last().code.toByte(), 1, 2) }
        addImportPhotos(photos)
        return photos
    }

    private fun importDone(balance: Int, recipe: Recipe = sampleRecipe, unread: List<Int> = emptyList(), from: String? = null, translated: Boolean = false) =
        ServerResult.Ok(
            GenerateReply(
                GenerateStatus.DONE,
                recipe = recipe,
                balance = balance,
                charged = true,
                acceptsRecipeImport = JsonPrimitive(true),
                unreadImages = kotlinx.serialization.json.JsonArray(unread.map { JsonPrimitive(it) }),
                sourceLanguage = from?.let { JsonPrimitive(it) },
                translated = if (translated) JsonPrimitive(true) else null
            )
        )

    @Test
    fun ourServerReadsThePhotosInOrderAndTheRecipeIsSavedAsImported() = runUnconfined {
        withImportServer(5)
        val holder = holder()
        assertEquals(ImportTerms(DEFAULT_MAX_IMPORT_IMAGES, 2), holder.uiState.value.paid.importTerms)
        assertEquals(ImportAction.SERVER, holder.uiState.value.importActions.primary)
        holder.withPhotos(2)
        holder.setImportTranslate(true)
        backend.importReplies += importDone(3, unread = listOf(1), from = "de", translated = true)
        holder.importOnServer()

        val sent = backend.imported.single()
        assertEquals(listOf(importBase64(byteArrayOf('1'.code.toByte(), 1, 2)), importBase64(byteArrayOf('2'.code.toByte(), 1, 2))), sent.images.map { it.data })
        assertTrue(sent.translate)
        assertEquals("image/jpeg", sent.images.first().mimeType)
        val row = saved.rows.value.single()
        val recipe = row.recipe!!
        assertEquals(RecipeSource.IMPORTED, recipe.source)
        assertEquals(sent.requestId, recipe.requestId, "reportable, as any result our server wrote")
        assertEquals(ImportedFrom(photos = 2, sourceLanguage = "de", translated = true, unreadPhotos = listOf(1), thumbnail = RecipePicture(IMPORT_THUMBNAIL_FILE, 256, 256)), recipe.imported)
        assertEquals("de", recipe.imported!!.translatedFrom())
        val event = holder.uiState.value.event
        assertIs<RecipeEvent.Written>(event)
        assertEquals(row.id, event.savedId)
        assertEquals(3, holder.uiState.value.paid.balance)
        assertNull(holder.uiState.value.paid.importing)
        assertTrue(holder.uiState.value.importTray.photos.isEmpty(), "the tray is emptied once the recipe is saved")
        assertTrue(importStore.staged.isEmpty(), "the staged copy goes once it is settled")
        assertNull(paidRepository.get().pendingImport)
    }

    @Test
    fun aReplyWithoutARecipeSaysWhyAndWhatItTook() = runUnconfined {
        withImportServer(5)
        val holder = holder()
        holder.withPhotos(3)
        backend.importReplies += ServerResult.Ok(
            GenerateReply(GenerateStatus.FAILED, balance = 5, charged = false, acceptsRecipeImport = JsonPrimitive(true), reason = "IMPORT_UNREADABLE", unreadImages = kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(1), JsonPrimitive(7))))
        )
        holder.importOnServer()
        val event = holder.uiState.value.event
        assertIs<RecipeEvent.ImportFailed>(event)
        assertEquals(ImportProblem(ImportFailure.UNREADABLE, listOf(1), taken = 0), event.problem)
        assertTrue(saved.rows.value.isEmpty())
        assertEquals(3, holder.uiState.value.importTray.photos.size, "the photos stay, to change and try again")

        backend.importReplies += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 3, charged = true, acceptsRecipeImport = JsonPrimitive(true), reason = "IMPORT_REFUSED"))
        holder.consumeEvent()
        holder.importOnServer()
        assertEquals(ImportProblem(ImportFailure.REFUSED, taken = 2), (holder.uiState.value.event as RecipeEvent.ImportFailed).problem)
    }

    @Test
    fun aLostAnswerIsRecoveredByAskingForItNeverBySendingAgain() = runUnconfined {
        withImportServer(5)
        val holder = holder()
        holder.withPhotos(2)
        backend.importReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.importOnServer()
        val pending = paidRepository.get().pendingImport
        assertEquals(2, pending?.photos, "kept with its id and its photos")
        assertEquals(ServerIssue.OFFLINE, holder.uiState.value.paid.issue)

        backend.polls = ArrayDeque(listOf(importDone(3)))
        holder.retryServer()
        assertEquals(1, backend.imported.size, "asked for, not sent again")
        assertEquals(listOf(pending!!.requestId), backend.polled)
        assertEquals(RecipeSource.IMPORTED, saved.rows.value.single().recipe?.source)
        assertNull(paidRepository.get().pendingImport)
    }

    @Test
    fun aRequestTheServerNeverGotIsSentAgainWithTheSameIdAndPhotos() = runUnconfined {
        withImportServer(5)
        val holder = holder()
        holder.withPhotos(2)
        backend.importReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.importOnServer()
        backend.polls = ArrayDeque(listOf(ServerResult.Err(ServerError.UNKNOWN_REQUEST)))
        backend.importReplies += importDone(3)
        holder.retryServer(ServerAsk.IMPORT)
        assertEquals(2, backend.imported.size)
        assertEquals(backend.imported[0].requestId, backend.imported[1].requestId)
        assertEquals(backend.imported[0].images, backend.imported[1].images, "the very same bytes, from the staged copy")
        assertEquals(1, saved.rows.value.size)
    }

    /** Two photos sent into "No connection", with a server that knows `getGeneration`. */
    private fun TestScope.heldImport(): RecipeStateHolder {
        withImportServer(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        holder.withPhotos(2)
        backend.importReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.importOnServer()
        assertEquals(ServerIssue.OFFLINE, holder.uiState.value.paid.issue)
        now += ON_ITS_WAY_MILLIS
        return holder
    }

    private fun photoData(number: Char) = importBase64(byteArrayOf(number.code.toByte(), 1, 2))

    private fun RecipeStateHolder.addPhoto(number: Char) {
        importStore.tray["p$number"] = byteArrayOf(number.code.toByte(), 1, 2)
        addImportPhotos(listOf(ImportPhoto("p$number", 100, 100, 3)))
    }

    @Test
    fun tryAgainAfterThePhotosChangedSendsThePhotosOnTheScreen() = runUnconfined {
        val holder = heldImport()
        holder.removeImportPhoto(0)
        holder.addPhoto('3')
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.importReplies += importDone(3)
        holder.retryServer(ServerAsk.IMPORT)

        assertEquals(listOf(backend.imported[0].requestId), backend.polled, "asked about first, free")
        assertEquals(2, backend.imported.size, "the old batch is not sent again")
        assertEquals(listOf(photoData('2'), photoData('3')), backend.imported.last().images.map { it.data })
        assertTrue(backend.imported[0].requestId != backend.imported[1].requestId)
        assertEquals(1, saved.rows.value.size)
        assertNull(paidRepository.get().pendingImport)
    }

    @Test
    fun aChangedBatchsHeldImportThatWasReadIsShownAndThePhotosWait() = runUnconfined {
        val holder = heldImport()
        holder.addPhoto('3')
        backend.polls!! += importDone(3)
        backend.importReplies += importDone(1)
        holder.retryServer(ServerAsk.IMPORT)
        assertEquals(1, backend.imported.size, "one tap, one paid import")
        val row = saved.rows.value.single()
        val after = holder.uiState.value
        assertEquals(row.id, assertIs<RecipeEvent.Written>(after.event).savedId)
        assertEquals(setOf(row.id), after.beforeChanges)
        assertEquals(3, after.paid.balance)
        assertNull(after.paid.importing)
        assertEquals(3, after.importTray.photos.size, "kept for another tap")

        holder.consumeEvent()
        holder.importOnServer()
        assertEquals(3, backend.imported.last().images.size)
        assertTrue(backend.imported[0].requestId != backend.imported[1].requestId)
        assertEquals(1, holder.uiState.value.paid.balance)
    }

    @Test
    fun aChangedBatchsHeldImportThatFailedLetsTheNewOneGo() = runUnconfined {
        val holder = heldImport()
        holder.addPhoto('3')
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 5, charged = false, acceptsRecipeImport = JsonPrimitive(true), reason = "IMPORT_UNREADABLE"))
        backend.importReplies += importDone(3)
        holder.retryServer(ServerAsk.IMPORT)
        assertEquals(2, backend.imported.size)
        assertEquals(1, saved.rows.value.size)
        assertTrue(holder.uiState.value.beforeChanges.isEmpty())
    }

    /** A recipe held, then Read tapped and still asking about it when [then] runs. */
    private fun TestScope.readWhileARecipeIsHeld(then: (RecipeStateHolder) -> Unit): RecipeStateHolder {
        withImportServer(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        holder.withPhotos(1)
        backend.polls!! += done(4)
        backend.generateReplies += done(3)
        val gate = CompletableDeferred<Unit>()
        backend.pollGate = gate
        holder.importOnServer()
        then(holder)
        gate.complete(Unit)
        return holder
    }

    @Test
    fun generateBehindAReadThatShowsTheHeldRecipeStopsQuietly() = runUnconfined {
        val holder = readWhileARecipeIsHeld { it.generateOnServer() }
        val after = holder.uiState.value
        assertEquals(1, backend.generated.size)
        assertTrue(backend.imported.isEmpty())
        assertEquals(saved.rows.value.single().id, assertIs<RecipeEvent.Written>(after.event).savedId, "shown, not called a failure")
        assertNull(after.paid.writing)
        assertNull(after.paid.importing)
        assertEquals(4, after.paid.balance)
    }

    @Test
    fun generateForAChangedFormBehindAReadThatShowsTheHeldRecipeSendsNothing() = runUnconfined {
        val holder = readWhileARecipeIsHeld { held ->
            held.updateConfig { it.copy(servings = 4) }
            held.generateOnServer()
        }
        assertEquals(1, backend.generated.size, "one paid recipe, as on iOS")
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
        assertNull(holder.uiState.value.paid.writing)
        assertEquals(4, holder.uiState.value.config.servings)

        backend.pollGate = null
        holder.consumeEvent()
        holder.generateOnServer()
        assertEquals(2, backend.generated.size, "another tap asks for the changes")
    }

    @Test
    fun readTappedWhileARecoveredImportIsStillTidiedUpSaysNoFailure() = runUnconfined {
        val holder = heldImport()
        now += 10 * 60_000L
        backend.polls!! += importDone(3)
        backend.importReplies += importDone(1)
        val gate = CompletableDeferred<Unit>()
        importStore.unstageGate = gate
        holder.onAppResume()
        holder.importOnServer()
        gate.complete(Unit)
        assertEquals(1, backend.imported.size)
        assertEquals(1, saved.rows.value.size)
        assertFalse(holder.uiState.value.event is RecipeEvent.ImportFailed, "it was saved")
        assertNull(holder.uiState.value.paid.importing)
    }

    /** Read tapped, with the tray as [change] leaves it, while a recovery of the held import waits
     *  for [answer]. */
    private fun TestScope.readWhileItsRecoveryEndsIn(answer: ServerResult<GenerateReply>, change: (RecipeStateHolder) -> Unit = {}): RecipeStateHolder {
        val holder = heldImport()
        change(holder)
        now += 10 * 60_000L
        backend.polls!! += answer
        backend.importReplies += importDone(3)
        val gate = CompletableDeferred<Unit>()
        backend.pollGate = gate
        holder.onAppResume()
        holder.importOnServer()
        gate.complete(Unit)
        return holder
    }

    private fun importFailed(charged: Boolean = false) = ServerResult.Ok(
        GenerateReply(GenerateStatus.FAILED, balance = if (charged) 3 else 5, charged = charged, acceptsRecipeImport = JsonPrimitive(true), reason = "IMPORT_UNREADABLE")
    )

    @Test
    fun otherPhotosAreReadOnceARecoveryEndsWithoutARecipe() = runUnconfined {
        val holder = readWhileItsRecoveryEndsIn(importFailed()) { it.addPhoto('3') }
        assertEquals(2, backend.imported.size)
        assertEquals(3, backend.imported.last().images.size)
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
        assertNull(holder.uiState.value.paid.importing)
    }

    @Test
    fun otherPhotosAreReadOnceARecoveryFindsTheServerNeverGotTheFirst() = runUnconfined {
        val holder = readWhileItsRecoveryEndsIn(ServerResult.Err(ServerError.UNKNOWN_REQUEST)) { it.addPhoto('3') }
        assertEquals(2, backend.imported.size)
        assertEquals(3, backend.imported.last().images.size)
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
    }

    @Test
    fun theSamePhotosARecoveryCouldNotReadAreSaidAndNotPaidForAgain() = runUnconfined {
        val holder = readWhileItsRecoveryEndsIn(importFailed())
        assertEquals(1, backend.imported.size)
        assertEquals(ImportFailure.UNREADABLE, assertIs<RecipeEvent.ImportFailed>(holder.uiState.value.event).problem.failure)
        assertNull(holder.uiState.value.paid.importing)
    }

    @Test
    fun theSamePhotosRefusedAndChargedAreSaidOnce() = runUnconfined {
        val holder = readWhileItsRecoveryEndsIn(importFailed(charged = true))
        assertEquals(1, backend.imported.size)
        assertIs<PaidEvent.EarlierRefused>(holder.uiState.value.paid.event)
        assertNull(holder.uiState.value.event)
        assertNull(holder.uiState.value.paid.importing)
    }

    /** The account the tap was made with joined into another one. */
    private fun accountMerged() {
        account.mutableState.value = AccountState(AccountKind.SIGNED_IN, setOf(SignInProvider.GOOGLE), purchaseKey = "key-merged")
    }

    @Test
    fun anAccountMergedWhileTheHeldRequestIsAskedAboutDropsTheNewOne() = runUnconfined {
        val holder = heldForm()
        holder.updateConfig { it.copy(servings = 4) }
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 5, charged = false))
        backend.generateReplies += done(4)
        val gate = CompletableDeferred<Unit>()
        backend.pollGate = gate
        holder.generateOnServer()
        accountMerged()
        gate.complete(Unit)
        assertEquals(1, backend.generated.size)
        assertNull(holder.uiState.value.paid.writing)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun anAccountMergedWhileTheHeldImportIsAskedAboutDropsTheNewOne() = runUnconfined {
        val holder = heldImport()
        holder.addPhoto('3')
        backend.polls!! += importFailed()
        backend.importReplies += importDone(3)
        val gate = CompletableDeferred<Unit>()
        backend.pollGate = gate
        holder.importOnServer()
        accountMerged()
        gate.complete(Unit)
        assertEquals(1, backend.imported.size)
        assertNull(holder.uiState.value.paid.importing)
        assertEquals(3, holder.uiState.value.importTray.photos.size)
    }

    /** Signs in to an account that already exists, joining this install into it. */
    private fun RecipeStateHolder.joinAccount() {
        account.mergeResult = ServerResult.Ok(MergeReply(balance = 9, moved = 4))
        account.signInResults += SignInResult.NeedsMerge(FakeMerge(accountBalance = 5))
        signIn(SignInProvider.GOOGLE)
        if (uiState.value.paid.merge != null) confirmMerge()
        assertEquals(1, account.merged)
        backend.balance = ServerResult.Ok(9)
    }

    /** What the server says to the joined account: it knows none of the old one's requests, and would
     *  write, and charge, whatever it is sent. */
    private fun answersTheJoinedAccount() {
        backend.polls!! += List(3) { ServerResult.Err(ServerError.UNKNOWN_REQUEST) }
        backend.generateReplies += done(8)
        backend.importReplies += importDone(7)
    }

    /** The app opened again later, in a new process with what was stored. */
    private fun TestScope.openedAgain(): RecipeStateHolder {
        now += 10 * 60_000L
        val stored = RecipeJson.encodeToString(RecipePaidSnapshot.serializer(), paidRepository.get())
        paidRepository = InMemoryRecipePaidRepository(RecipeJson.decodeFromString(RecipePaidSnapshot.serializer(), stored))
        return holder().also { it.onAppResume() }
    }

    private fun TestScope.neverSentForTheJoinedAccount(ask: (RecipeStateHolder) -> Unit) {
        withWishServer(20, takes = true, withoutItems = true)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        ask(holder)
        assertEquals(1, backend.generated.size)
        now += ON_ITS_WAY_MILLIS
        holder.joinAccount()
        answersTheJoinedAccount()
        val again = openedAgain()
        assertEquals(1, backend.generated.size, "never charged to the joined account")
        assertNull(paidRepository.get().pendingGeneration)
        assertNull(again.uiState.value.event)
        assertEquals(9, again.uiState.value.paid.balance)
    }

    @Test
    fun aHeldRecipeIsNeverSentAgainForTheJoinedAccount() = runUnconfined { neverSentForTheJoinedAccount { it.generateOnServer() } }

    @Test
    fun aHeldMenuIsNeverSentAgainForTheJoinedAccount() = runUnconfined {
        neverSentForTheJoinedAccount {
            it.setMode(RecipeMode.MENU)
            it.generateOnServer()
        }
    }

    @Test
    fun aHeldWishIsNeverSentAgainForTheJoinedAccount() = runUnconfined {
        neverSentForTheJoinedAccount {
            it.setWish("something warm")
            it.generateOnServer("something warm")
        }
    }

    @Test
    fun aHeldImportIsNeverSentAgainForTheJoinedAccountAndItsPhotosStayInReview() = runUnconfined {
        val holder = heldImport()
        holder.joinAccount()
        answersTheJoinedAccount()
        now += 10 * 60_000L
        holder.onAppResume()
        assertEquals(1, backend.imported.size)
        assertNull(paidRepository.get().pendingImport)
        assertTrue(importStore.staged.isEmpty())
        assertEquals(2, holder.uiState.value.importTray.photos.size)
        holder.importOnServer()
        assertEquals(2, backend.imported.size, "a tap reads them, as a new request")
        assertTrue(backend.imported[0].requestId != backend.imported[1].requestId)
    }

    @Test
    fun tryAgainAfterJoiningSendsOnlyAFreshRequest() = runUnconfined {
        val holder = heldForm()
        holder.joinAccount()
        answersTheJoinedAccount()
        holder.retryServer()
        assertEquals(1, backend.generated.count { it.requestId == "req0" }, "the old one is let go")
        assertNull(paidRepository.get().pendingGeneration)
        assertNull(holder.uiState.value.paid.issue)
        assertNull(holder.uiState.value.paid.writing)
        holder.generateOnServer()
        assertEquals(2, backend.generated.size)
        assertEquals(1, backend.generated.count { it.requestId == "req0" })
        assertEquals(1, saved.rows.value.size)
    }

    @Test
    fun tryAgainOnTheImportAfterJoiningNeverSendsTheOldOne() = runUnconfined {
        val holder = heldImport()
        val old = backend.imported.single().requestId
        holder.joinAccount()
        answersTheJoinedAccount()
        holder.retryServer(ServerAsk.IMPORT)
        holder.importOnServer()
        assertEquals(1, backend.imported.count { it.requestId == old })
        assertEquals(2, backend.imported.size)
        assertNull(paidRepository.get().pendingImport)
    }

    @Test
    fun aRequestStillBeingStartedWhenTheAccountsAreJoinedIsNotStartedForTheJoinedOne() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OVERLOADED)
        backend.generateReplies += done(8)
        onWait = { account.mutableState.value = AccountState(AccountKind.SIGNED_IN, setOf(SignInProvider.GOOGLE), purchaseKey = "key-merged") }
        holder.generateOnServer()
        onWait = {}
        assertEquals(1, backend.generated.size)
        assertNull(holder.uiState.value.paid.writing)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun theAccountGoneWhileARequestIsBeingStartedSaysNothingOfTheConnection() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OVERLOADED)
        backend.generateReplies += done(8)
        onWait = {
            account.mutableState.value = AccountState()
            holder.signOut()
        }
        holder.generateOnServer()
        onWait = {}
        assertEquals(1, backend.generated.size)
        assertNull(holder.uiState.value.paid.writing)
        assertNull(holder.uiState.value.paid.issue)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun aSignInThatLinksKeepsTheHeldRequestAsItWas() = runUnconfined {
        val holder = heldForm()
        val key = account.mutableState.value.purchaseKey
        account.mutableState.value = AccountState(AccountKind.SIGNED_IN, setOf(SignInProvider.GOOGLE), purchaseKey = key)
        assertEquals("req0", paidRepository.get().pendingGeneration?.requestId)
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.generateReplies += done(4)
        holder.retryServer()
        assertEquals(listOf("req0", "req0"), backend.generated.map { it.requestId })
        assertEquals(1, saved.rows.value.size)
    }

    @Test
    fun aRequestHeldByAnOlderVersionGoesOnAsBefore() = runUnconfined {
        withBalance(5)
        paidRepository = InMemoryRecipePaidRepository(
            RecipePaidSnapshot(allergenConsent = agreed, balance = 5, pendingGeneration = heldBread(), pendingSinceMillis = now)
        )
        now += ON_ITS_WAY_MILLIS
        backend.polls = ArrayDeque(listOf(ServerResult.Err(ServerError.UNKNOWN_REQUEST)))
        backend.generateReplies += done(4)
        holder().onAppResume()
        assertEquals(listOf("held"), backend.generated.map { it.requestId })
        assertEquals(1, saved.rows.value.size)
    }

    @Test
    fun aHeldRequestWaitsWhileItIsNotKnownWhoIsSignedIn() = runUnconfined {
        heldForm()
        val before = paidRepository.get()
        val known = account.mutableState.value
        account.mutableState.value = AccountState()
        backend.polls!! += done(4)
        val holder = openedAgain()
        assertTrue(backend.polled.isEmpty(), "nothing asked")
        assertEquals(1, backend.generated.size, "nothing sent")
        assertEquals(before.pendingGeneration, paidRepository.get().pendingGeneration)
        assertEquals(before.pendingSinceMillis, paidRepository.get().pendingSinceMillis)
        account.mutableState.value = known
        now += 10 * 60_000L
        holder.onAppResume()
        assertEquals(1, backend.generated.size)
        assertEquals(1, saved.rows.value.size)
    }

    @Test
    fun aHeldImportWaitsWhileItIsNotKnownWhoIsSignedIn() = runUnconfined {
        heldImport()
        val before = paidRepository.get().pendingImport
        account.mutableState.value = AccountState()
        openedAgain()
        assertTrue(backend.polled.isEmpty(), "nothing asked")
        assertEquals(1, backend.imported.size)
        assertEquals(before, paidRepository.get().pendingImport)
        assertEquals(1, importStore.staged.size)
    }

    @Test
    fun signingOutWhileTheHeldImportIsAskedAboutReadsNoOtherPhotos() = runUnconfined {
        val holder = heldImport()
        holder.addPhoto('3')
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 5, charged = false, acceptsRecipeImport = JsonPrimitive(true)))
        backend.importReplies += importDone(3)
        val gate = CompletableDeferred<Unit>()
        backend.pollGate = gate
        holder.importOnServer()
        holder.signOut()
        gate.complete(Unit)
        assertEquals(1, backend.imported.size)
        assertNull(holder.uiState.value.paid.importing)
        assertNull(holder.uiState.value.paid.sheet)
    }

    @Test
    fun readingPhotosShowsAHeldRecipeThatWasWrittenAndSendsNothing() = runUnconfined {
        withImportServer(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        holder.withPhotos(1)
        backend.polls!! += done(4)
        backend.importReplies += importDone(2)
        holder.importOnServer()
        assertTrue(backend.imported.isEmpty())
        val row = saved.rows.value.single()
        assertEquals(row.id, assertIs<RecipeEvent.Written>(holder.uiState.value.event).savedId)
        assertEquals(setOf(row.id), holder.uiState.value.beforeChanges)
        assertNull(holder.uiState.value.paid.importing)
        assertEquals(1, holder.uiState.value.importTray.photos.size)
    }

    @Test
    fun aHeldImportFetchedFromTheFormLeavesOtherPhotosInReview() = runUnconfined {
        val holder = heldImport()
        holder.addPhoto('3')
        backend.polls!! += importDone(3)
        holder.retryServer()
        assertEquals(1, saved.rows.value.size)
        assertEquals(3, holder.uiState.value.importTray.photos.size)
        assertTrue(holder.uiState.value.beforeChanges.isEmpty(), "the photos aren't what is on screen")
    }

    @Test
    fun aChangedBatchStillOfflineKeepsTheHeldImport() = runUnconfined {
        val holder = heldImport()
        val held = paidRepository.get().pendingImport
        holder.addPhoto('3')
        backend.polls!! += ServerResult.Err(ServerError.OFFLINE)
        holder.retryServer(ServerAsk.IMPORT)
        assertEquals(1, backend.imported.size)
        assertEquals(held, paidRepository.get().pendingImport, "it may have been read: never lost")
        assertEquals(ServerIssue.OFFLINE, holder.uiState.value.paid.issue)
        assertNull(holder.uiState.value.paid.importing)
        assertEquals(3, holder.uiState.value.importTray.photos.size)
    }

    @Test
    fun tryAgainOnTheFormNeverSendsPhotosLeftBehind() = runUnconfined {
        val holder = heldImport()
        holder.addPhoto('3')
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        holder.retryServer()
        assertEquals(1, backend.imported.size)
        assertNull(paidRepository.get().pendingImport)
        assertNull(holder.uiState.value.paid.importing)
        assertEquals(3, holder.uiState.value.importTray.photos.size, "still there, for its own screen")
    }

    @Test
    fun anImportJustSentIsAskedAboutAgainBeforeItIsLetGo() = runUnconfined {
        val holder = heldImport()
        now -= ON_ITS_WAY_MILLIS
        holder.addPhoto('3')
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.polls!! += importDone(3)
        backend.importReplies += importDone(1)
        holder.retryServer(ServerAsk.IMPORT)
        assertEquals(1, saved.rows.value.size, "charged, so never lost")
        assertEquals(1, backend.imported.size, "and not paid for beside a new one")
    }

    @Test
    fun withTooFewSparksTheHeldImportIsAskedAboutBeforeThePacksOpen() = runUnconfined {
        val holder = heldImport()
        holder.balanceNow(0)
        holder.addPhoto('3')
        backend.polls!! += importDone(0)
        holder.retryServer(ServerAsk.IMPORT)
        assertEquals(1, backend.imported.size)
        assertEquals(1, saved.rows.value.size)
        assertNull(holder.uiState.value.paid.sheet, "nothing over the recipe that just arrived")
        assertNull(holder.uiState.value.paid.importing)
        holder.importOnServer()
        assertTrue(holder.uiState.value.paid.sheet != null, "the packs at the next tap")
    }

    @Test
    fun readingPhotosNeverStartsAHeldRecipeEvenAnUnchangedOne() = runUnconfined {
        withImportServer(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        now += ON_ITS_WAY_MILLIS
        holder.withPhotos(1)
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.importReplies += importDone(3)
        holder.importOnServer()
        assertEquals(1, backend.generated.size)
        assertEquals(1, backend.imported.size)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun aRemovedPhotoIsNeverUploadedByALaterLaunchEither() = runUnconfined {
        val holder = heldImport()
        holder.removeImportPhoto(0)
        assertTrue(importStore.staged.isEmpty())
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        holder().onAppResume()
        assertEquals(1, backend.imported.size)
        assertNull(paidRepository.get().pendingImport)
    }

    @Test
    fun aPhotoRemovedAsTheStagedOnesAreReadIsNeverUploaded() = runUnconfined {
        val holder = heldImport()
        // The tray left, so nothing is compared: the only read is the one that sends.
        val before = holder.uiState.value.importTray.photos
        assertEquals(2, before.size)
        now += 10 * 60_000L
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        val gates = List(3) { CompletableDeferred<Unit>() }
        var reads = 0
        importStore.onStaged = { gates.getOrNull(reads++) }
        holder.onAppResume()
        // Let every read but the last before the send pass.
        gates[0].complete(Unit)
        gates[1].complete(Unit)
        assertEquals(3, reads)
        holder.removeImportPhoto(0)
        gates[2].complete(Unit)
        assertEquals(1, backend.imported.size, "read before it was removed, not sent after")
    }

    @Test
    fun aHeldImportThatCantBeAskedAboutHoldsTheNewPhotosBack() = runUnconfined {
        val holder = heldImport()
        backend.polls = null
        holder.addPhoto('3')
        holder.retryServer(ServerAsk.IMPORT)
        assertEquals(1, backend.imported.size)
        assertEquals("req0", paidRepository.get().pendingImport?.requestId)
        assertEquals(ServerIssue.OFFLINE, holder.uiState.value.paid.issue)
    }

    @Test
    fun aTapWhileARecoveryFetchesTheSameRecipeIsNotPaidForTwice() = runUnconfined {
        val holder = heldForm()
        now += 10 * 60_000L
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4))
        backend.polls!! += done(4)
        backend.generateReplies += done(3, sampleRecipe.copy(title = "Second"))
        var tapped = false
        onWait = { if (!tapped) { tapped = true; it?.generateOnServer() } }
        holder.onAppResume()
        assertTrue(tapped)
        assertEquals(1, backend.generated.size, "ids " + backend.generated.map { it.requestId })
        val after = holder.uiState.value
        assertEquals(listOf(sampleRecipe.title), saved.rows.value.map { it.title })
        assertEquals(saved.rows.value.single().id, assertIs<RecipeEvent.Written>(after.event).savedId, "the tap's own result, so shown")
        assertTrue(after.beforeChanges.isEmpty())
        assertNull(after.paid.writing)
    }

    @Test
    fun aTapForAnotherRecipeWhileARecoveryFetchesOneShowsThatOne() = runUnconfined {
        val holder = heldForm()
        now += 10 * 60_000L
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4))
        backend.polls!! += done(4)
        backend.generateReplies += done(3, sampleRecipe.copy(title = "Second"))
        var tapped = false
        onWait = { h ->
            if (!tapped) {
                tapped = true
                h?.updateConfig { it.copy(servings = 4) }
                h?.generateOnServer()
            }
        }
        holder.onAppResume()
        assertEquals(listOf("req0"), backend.polled.distinct())
        assertEquals(1, backend.generated.size)
        val row = saved.rows.value.single()
        val after = holder.uiState.value
        assertEquals(row.id, assertIs<RecipeEvent.Written>(after.event).savedId)
        assertEquals(setOf(row.id), after.beforeChanges)
        assertNull(after.paid.event, "opened, so not said to be on the Recipes tab")
        assertNull(after.paid.writing)
    }

    @Test
    fun aTapForAnotherRecipeWhileARecoveryFindsNothingIsStillSent() = runUnconfined {
        val holder = heldForm()
        now += 10 * 60_000L
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4))
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 5, charged = false))
        backend.generateReplies += done(4)
        var tapped = false
        onWait = { h ->
            if (!tapped) {
                tapped = true
                h?.updateConfig { it.copy(servings = 4) }
                h?.generateOnServer()
            }
        }
        holder.onAppResume()
        assertEquals(2, backend.generated.size)
        assertEquals(4, backend.generated.last().config.servings)
        assertEquals(1, saved.rows.value.size)
    }

    @Test
    fun readingPhotosWhileARecoveryFetchesARecipeShowsThatRecipe() = runUnconfined {
        withImportServer(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        holder.withPhotos(1)
        now += 10 * 60_000L
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4, acceptsRecipeImport = JsonPrimitive(true)))
        backend.polls!! += done(4)
        backend.importReplies += importDone(2)
        var tapped = false
        onWait = { if (!tapped) { tapped = true; it?.importOnServer() } }
        holder.onAppResume()
        assertTrue(backend.imported.isEmpty())
        val row = saved.rows.value.single()
        assertEquals(row.id, assertIs<RecipeEvent.Written>(holder.uiState.value.event).savedId)
        assertEquals(setOf(row.id), holder.uiState.value.beforeChanges)
        assertNull(holder.uiState.value.paid.importing)
        assertEquals(1, holder.uiState.value.importTray.photos.size)
    }

    @Test
    fun aTapWhileARecoveryFetchesTheSamePhotosIsNotPaidForTwice() = runUnconfined {
        val holder = heldImport()
        now += 10 * 60_000L
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 3, acceptsRecipeImport = JsonPrimitive(true)))
        backend.polls!! += importDone(3)
        backend.importReplies += importDone(1)
        var tapped = false
        onWait = { if (!tapped) { tapped = true; it?.importOnServer() } }
        holder.onAppResume()
        assertTrue(tapped)
        assertEquals(1, backend.imported.size)
        val after = holder.uiState.value
        assertEquals(1, saved.rows.value.size)
        assertEquals(saved.rows.value.single().id, assertIs<RecipeEvent.Written>(after.event).savedId, "the tap's own result, so shown")
        assertTrue(after.beforeChanges.isEmpty())
        assertNull(after.paid.importing)
    }

    // --- A held request's allergens ------------------------------------------------------------

    @Test
    fun aHeldRequestIsNotSentOnceItsAllergenIsOffTheListAfterARelaunch() = runUnconfined {
        heldForm()
        pantry.value = pantry.value.copy(settings = AppSettings(allergens = emptySet()))
        now += 10 * 60_000L
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.generateReplies += done(4)
        holder().onAppResume()
        assertEquals(1, backend.generated.size, "sent " + backend.generated.map { it.allergens })
        assertEquals(listOf("req0"), backend.polled)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun aHeldRequestIsNotSentWithoutAnAllergenAddedSinceAfterARelaunch() = runUnconfined {
        heldForm()
        pantry.value = pantry.value.copy(settings = AppSettings(allergens = setOf("peanuts", "milk")))
        // Answered late: the relaunch's own recovery and Try again both find it unknown.
        backend.polls!! += ServerResult.Err(ServerError.OFFLINE)
        backend.generateReplies += done(4)
        val after = holder()
        after.onAppResume()
        backend.polls!!.clear()
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        after.retryServer()
        assertEquals(1, backend.generated.size, "sent " + backend.generated.map { it.allergens })
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun aHeldRequestIsNotSentOnceTheConsentIsWithdrawn() = runUnconfined {
        val holder = heldForm()
        assertEquals(listOf("peanuts"), backend.generated.single().allergens)
        holder.setAllergenConsent(false)
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.generateReplies += done(4)
        holder.retryServer()
        assertEquals(1, backend.generated.size, "sent " + backend.generated.map { it.allergens })
        assertEquals(RecipeEvent.AllergenConsentDeclined, holder.uiState.value.event, "and the person is told why")
        assertNull(holder.uiState.value.paid.writing)
        assertNull(paidRepository.get().pendingGeneration)
    }

    @Test
    fun aHeldRequestTheServerHasIsStillFetchedOnceTheConsentIsWithdrawn() = runUnconfined {
        val holder = heldForm()
        holder.setAllergenConsent(false)
        backend.polls!! += done(4)
        holder.retryServer()
        assertEquals(1, backend.generated.size)
        assertEquals(1, saved.rows.value.size, "charged, so never lost")
    }

    @Test
    fun aRequestWaitingForABusyServerIsNotSentAgainOnceTheConsentIsWithdrawn() = runUnconfined {
        withBalance(5)
        backend.polls = ArrayDeque(listOf(ServerResult.Err(ServerError.UNKNOWN_REQUEST)))
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OVERLOADED)
        backend.generateReplies += done(4)
        onWait = { it?.setAllergenConsent(false) }
        holder.generateOnServer()
        assertEquals(1, backend.generated.size)
        assertNull(holder.uiState.value.paid.writing)
    }

    @Test
    fun aRecoveredImportTakesItsPhotosWithItSoReadCantPayAgain() = runUnconfined {
        val holder = heldImport()
        now += 10 * 60_000L
        backend.polls!! += importDone(3)
        holder.onAppResume()
        assertEquals(1, saved.rows.value.size)
        assertTrue(holder.uiState.value.importTray.photos.isEmpty())
        backend.importReplies += importDone(1)
        holder.importOnServer()
        assertEquals(1, backend.imported.size)
    }

    @Test
    fun aRecoveredImportLeavesOtherPhotosInReview() = runUnconfined {
        val holder = heldImport()
        holder.addPhoto('3')
        now += 10 * 60_000L
        backend.polls!! += importDone(3)
        holder.onAppResume()
        assertEquals(1, saved.rows.value.size)
        assertEquals(3, holder.uiState.value.importTray.photos.size)
    }

    @Test
    fun aTapThatWaitedForARecoveryThatTookNothingIsToldItFailed() = runUnconfined {
        val holder = heldForm()
        now += 10 * 60_000L
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4))
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 5, charged = false))
        var tapped = false
        onWait = { if (!tapped) { tapped = true; it?.generateOnServer() } }
        holder.onAppResume()
        assertEquals(1, backend.generated.size)
        assertEquals(RecipeEvent.ServerFailed, holder.uiState.value.event)
        assertNull(holder.uiState.value.paid.writing)
    }

    @Test
    fun aTapThatWaitedForARecoveryThatTookASparkIsToldOnlyThat() = runUnconfined {
        val holder = heldForm()
        now += 10 * 60_000L
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.IN_PROGRESS, balance = 4))
        backend.polls!! += ServerResult.Ok(GenerateReply(GenerateStatus.FAILED, balance = 4, charged = true))
        var tapped = false
        onWait = { if (!tapped) { tapped = true; it?.generateOnServer() } }
        holder.onAppResume()
        assertEquals(PaidEvent.EarlierRefused(1), holder.uiState.value.paid.event)
        assertNull(holder.uiState.value.event)
    }

    @Test
    fun aHeldImportIsNeverSentForTheNextAccount() = runUnconfined {
        val holder = heldImport()
        holder.signOut()
        assertNull(paidRepository.get().pendingImport)
    }

    @Test
    fun aPhotoAddedAndRemovedAgainLeavesTheHeldImportAsItWas() = runUnconfined {
        val holder = heldImport()
        holder.addPhoto('3')
        holder.removeImportPhoto(2)
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.importReplies += importDone(3)
        holder.retryServer(ServerAsk.IMPORT)
        assertEquals(backend.imported[0], backend.imported[1])
    }

    @Test
    fun readingTheSamePhotosAgainGoesOnWithTheHeldImportAndPaysOnce() = runUnconfined {
        val holder = heldImport()
        backend.polls!! += importDone(3)
        holder.importOnServer()
        assertEquals(1, backend.imported.size)
        assertEquals(1, saved.rows.value.size)
        assertEquals(3, holder.uiState.value.paid.balance)
    }

    @Test
    fun tryAgainOnThePhotosNeverSendsAHeldRecipeInstead() = runUnconfined {
        withImportServer(5)
        backend.polls = ArrayDeque()
        val holder = holder()
        backend.generateReplies += ServerResult.Err(ServerError.OFFLINE)
        holder.generateOnServer()
        holder.updateConfig { it.copy(servings = 4) }
        holder.withPhotos(1)
        now += ON_ITS_WAY_MILLIS
        backend.polls!! += ServerResult.Err(ServerError.UNKNOWN_REQUEST)
        backend.importReplies += importDone(3)
        holder.retryServer(ServerAsk.IMPORT)
        assertEquals(1, backend.generated.size)
        assertEquals(1, backend.imported.size)
    }

    @Test
    fun anImportSwitchedOffHidesOurServersReader() = runUnconfined {
        withImportServer(5)
        val holder = holder()
        holder.withPhotos(1)
        backend.balanceImport = false
        backend.importReplies += ServerResult.Err(ServerError.IMPORT_UNAVAILABLE)
        holder.importOnServer()
        assertEquals(ImportFailure.UNAVAILABLE, (holder.uiState.value.event as RecipeEvent.ImportFailed).problem.failure)
        assertNull(holder.uiState.value.paid.importTerms)
        assertFalse(paidRepository.get().serverTakesImport)
        assertEquals(ImportEntry.HIDDEN, holder.uiState.value.importEntry, "no reader left on a device without its own model")
    }

    @Test
    fun aPackTooSmallOpensThePacksAndSendsNothing() = runUnconfined {
        withImportServer(1)
        val holder = holder()
        holder.withPhotos(2)
        val actions = holder.uiState.value.importActions
        assertEquals(ImportAction.BUY, actions.primary)
        assertTrue(actions.tooFew)
        holder.importOnServer()
        assertTrue(backend.imported.isEmpty())
        assertTrue(holder.uiState.value.paid.sheet != null, "the pack sheet")
    }

    @Test
    fun withoutTheFlagOrThePriceOurServerNeverReads() = runUnconfined {
        withImportServer(5, takes = false)
        val holder = holder()
        holder.withPhotos(1)
        assertNull(holder.uiState.value.paid.importTerms)
        holder.importOnServer()
        assertTrue(backend.imported.isEmpty())
    }

    @Test
    fun anImportFailureIsAProblemForTheRatingPrompt() {
        assertTrue(ImportProblem(ImportFailure.FAILED).canRetry)
        assertFalse(ImportProblem(ImportFailure.FAILED, taken = 2).canRetry, "it took sparks: never asked again by a tap")
    }
}
