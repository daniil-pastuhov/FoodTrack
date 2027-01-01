package com.foodtracker.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import com.foodtracker.android.ui.FoodTrackerRoot
import com.foodtracker.android.ui.navigation.AddItemMode
import com.foodtracker.android.ui.navigation.HeldLink
import com.foodtracker.android.ui.navigation.LarderRoute
import com.foodtracker.android.ui.navigation.addItemRouteOf
import com.foodtracker.android.ui.navigation.toBundle
import com.foodtracker.backup.RestoreMode
import com.foodtracker.android.notification.NotificationHelper
import com.foodtracker.repository.PantryRepository
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import androidx.lifecycle.lifecycleScope
import com.foodtracker.android.ui.screens.ScanDemo
import com.foodtracker.android.ui.screens.ScanDemoFeed
import com.foodtracker.android.ui.screens.TasteDemo
import com.foodtracker.recipe.menuSavedTitle
import com.foodtracker.recipe.withPhotosAdded
import com.foodtracker.recipe.AccountKind
import com.foodtracker.recipe.AccountState
import com.foodtracker.recipe.DEFAULT_MENU_COURSES
import com.foodtracker.recipe.DEFAULT_MENU_DAYS
import com.foodtracker.recipe.PaidUiState
import com.foodtracker.recipe.RecipeCosts
import com.foodtracker.recipe.RecipeDemo
import com.foodtracker.recipe.RecipeMode
import com.foodtracker.recipe.ServerIssue
import com.foodtracker.recipe.PaidEvent
import com.foodtracker.recipe.SignInProvider
import com.foodtracker.recipe.WelcomeOutcome
import com.foodtracker.recipe.WelcomeSheet
import com.foodtracker.recipe.BuySheet
import com.foodtracker.recipe.StorePack
import com.foodtracker.recipe.Menu
import com.foodtracker.recipe.Recipe
import com.foodtracker.recipe.RecipeJson
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.recipe.SavedRecipe
import com.foodtracker.recipe.TasteProfile
import com.foodtracker.recipe.TasteQuizScreen
import com.foodtracker.recipe.appRecipeLanguage
import com.foodtracker.recipe.tasteQuizOf
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import com.foodtracker.api.ProductLookupResult
import com.foodtracker.review.ReviewPrompter
import com.foodtracker.viewmodel.PantryStateHolder
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity() {

    private val stateHolder: PantryStateHolder by inject()
    private val recipeStateHolder: RecipeStateHolder by inject()
    private val groceryStateHolder: com.foodtracker.grocery.GroceryStateHolder by inject()
    private val pantryRepository: PantryRepository by inject()
    private val reviewPrompter: ReviewPrompter by inject()
    private val recipePictureStore: com.foodtracker.recipe.RecipePictureStore by inject()

    // Hoisted out of the composable (rather than `remember`ed) so the Shopping List widget's
    // tap intent can navigate there via onNewIntent even when MainActivity is already running,
    // not just on a cold start.
    private val currentScreenState = mutableStateOf<LarderRoute>(LarderRoute.Home)

    /** Where an intent waits while a form asks about its unsaved changes. */
    private val heldLink = HeldLink()

    /** Debug demo launches only: the own-recipe editor's draft (`demoRoute ownRecipe`). */
    private val ownRecipeDemoState = mutableStateOf<com.foodtracker.android.ui.screens.OwnRecipeDemo?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Only on a genuine first launch. When the system recreates the activity (rotation, a
        // reclaimed background activity), `intent` is still the one that first launched it, so
        // re-applying it would jump back to a long-gone shortcut's screen — e.g. reopening the
        // app from the launcher landing on Add Item. A newer intent that caused the recreation
        // arrives separately through onNewIntent.
        if (savedInstanceState == null) {
            if (isDebuggable()) loadDemoFromIntent(intent)
            applyScreenFromIntent(intent)
        } else {
            // Only the add/edit form comes back: it can hold a lot of typing, and can always be shown
            // again. Everything else starts from Home.
            savedInstanceState.getBundle(STATE_ADD_ITEM)?.let {
                currentScreenState.value = addItemRouteOf(it)
                // A tap that brought the app back arrives before the form is on screen again.
                heldLink.formRestored(HeldLink.Form.Item)
            }
            savedInstanceState.getString(STATE_SHOPPING_ENTRY)?.let(stateHolder::beginScanForShoppingListEntry)
        }
        // Set again on every first launch: a force-stop clears the reminder alarms as well as a
        // reboot.
        if (savedInstanceState == null) {
            lifecycleScope.launch(Dispatchers.IO) {
                NotificationHelper.restoreReminders(applicationContext, pantryRepository)
            }
        }

        observeForReviewPrompt()

        setContent {
            FoodTrackerRoot(
                stateHolder = stateHolder,
                recipeStateHolder = recipeStateHolder,
                reviewPrompter = reviewPrompter,
                currentScreenState = currentScreenState,
                ownRecipeDemo = ownRecipeDemoState.value,
                groceryStateHolder = groceryStateHolder,
                heldLink = heldLink
            )
        }
    }

    /**
     * Debug builds only, for scripts/android_screenshots.sh: `--es demoBackup <path>` replaces
     * everything with that backup file, as Settings' Replace restore does, and `--es demoTab
     * <home|recipe|shopping|settings>` opens that tab, or `edit:<item id>` that item's Edit
     * screen. The counterpart of iOS's `-demoBackup` and `-demoTab` launch arguments. A restore
     * also marks onboarding done, so onboarding is skipped from the next launch on. A demo launch
     * never opens the Recipe tab's introduction by itself; `--ez demoRecipeIntro true` opens it on
     * purpose (iOS `-demoRecipeIntro`), to look at it.
     *
     * `--es demoRoute recipeResult|recipeMenu --es demoRecipe <file>` saves the recipe or menu in
     * that file (scripts/demo_recipes.py) and opens it, and `--es demoRoute scan` with
     * `demoScanImage <png>`, `demoScanBarcode <code>` and `demoScanDate <yyyy-mm-dd>` opens the
     * scanner on that picture instead of the camera (see [ScanDemo]), like iOS's `-demoRoute`.
     *
     * Taste profile (with `--ei demoRecipeCredits <n>`, which turns on the paid route): `--es
     * demoRoute recipeSettings` opens Recipe settings; `tastePromo` opens it with the promo sheet;
     * `tasteQuiz` opens the quiz on the bundled sample definition (debug assets
     * `taste_quiz_<language>.json`, in the app's language) at `--ei demoTasteStep <1..n>`, or its
     * `--es demoTasteState loading|failed`. `--es demoTasteAnswers sample` fills the sample answers:
     * unsaved in the quiz, or saved with `--ez demoTasteSaved true` (then the row shows the summary
     * and the quiz opens as editing). With it, `--ez demoTasteNew true` makes the last step one added
     * since (the row's "· 1 new question", the quiz's "New question" tag), and `--ez demoTasteNoCache
     * true` leaves no definition in the app's language (the row reads "N answers"), and `--ez
     * demoTasteUnseen true` the quiz never opened (the dots). `--es demoRoute tasteRecipe` opens the
     * Recipe tab with the same setup (the header's dot). Nothing is asked of the server.
     *
     * `--es demoRoute staples` opens Settings › Staples (with `demoBackup` for its staples).
     *
     * The Recipes tab (2026-12-05): `--es demoRoute recipes` (or its old name `savedRecipes`),
     * `recipesEmpty` (nothing saved: the choices inline), `recipeNew` (the "New recipe" sheet),
     * `ownRecipe` / `ownRecipeReview` (the editor with a sample, or "Check the result"), and
     * `recipeWish` with `--es demoWish <text>` and `--ei demoWishIdea <n>` ("Describe what you want",
     * the hint's example idea fixed). `--es demoTab recipe`
     * opens the Recipes tab, or the Recipe form over it when the form's demo extras are given.
     *
     * Recipe on a big screen: `--ei demoCastStep <n>` (with `demoRoute recipeResult`) starts
     * showing the recipe at page n (0 the overview) once a screen is connected, as if Show on the
     * big screen and Next had been tapped; `adb shell settings put global overlay_display_devices
     * 1920x1080/320` gives the emulator one (iOS `-demoCastStep`). Google Cast without a device:
     * `--es demoCast chooser|searching|none|connecting|failed|showing|refused` (with `demoRoute
     * recipeResult`; `showing` takes `demoCastStep` for its page; `refused` is the chooser after
     * Nearby devices was refused on Android 17+): recipe/cast/DemoGoogleCast.kt. Nothing is
     * discovered, asked or sent, whatever the app id and the Android version.
     * Other measures: `--es demoRoute recipeResult --es demoUnits <name>` opens the sheet of the
     * first ingredient whose name contains it (the `demoRecipe` file, or a sample, UnitsDemo).
     */
    private fun loadDemoFromIntent(intent: Intent) {
        if (intent.hasExtra(EXTRA_DEMO_CAST_STEP)) {
            com.foodtracker.android.recipe.RecipeCastDemo.startPage = intent.getIntExtra(EXTRA_DEMO_CAST_STEP, 0)
        }
        intent.getStringExtra(EXTRA_DEMO_CAST)?.let { com.foodtracker.android.recipe.RecipeCastDemo.google = it }
        // A rating prompt, or the Recipe introduction, must never appear in a store screenshot.
        if (intent.hasExtra(EXTRA_DEMO_BACKUP) || intent.hasExtra(EXTRA_DEMO_TAB) || intent.hasExtra(EXTRA_DEMO_ROUTE) ||
            intent.hasExtra(EXTRA_DEMO_RECIPE_INTRO)
        ) {
            reviewPrompter.suppressForSession()
            recipeStateHolder.suppressIntroForSession()
        }
        if (intent.getBooleanExtra(EXTRA_DEMO_RECIPE_INTRO, false)) recipeStateHolder.showIntroForDemo()
        recipeDemoOf(intent)?.let { demo ->
            reviewPrompter.suppressForSession()
            recipeStateHolder.suppressIntroForSession()
            // `demoWelcomeDelay`: the offer arrives that long after launch, to see the hint's motion.
            val delayMillis = intent.getIntExtra(EXTRA_DEMO_WELCOME_DELAY, 0).toLong()
            if (delayMillis > 0 && (demo.paid.welcomeOffer > 0 || demo.paid.welcomeAccount != null)) {
                recipeStateHolder.showDemo(demo.copy(paid = demo.paid.copy(welcomeOffer = 0, welcomeAccount = null)))
                lifecycleScope.launch {
                    kotlinx.coroutines.delay(delayMillis)
                    recipeStateHolder.showDemo(demo)
                }
            } else {
                recipeStateHolder.showDemo(demo)
            }
        }
        intent.getStringExtra(EXTRA_DEMO_BACKUP)?.let { path ->
            val raw = runCatching { java.io.File(path).readText() }.getOrNull()
            if (raw == null) {
                android.util.Log.w("DemoBackup", "Can't read $path")
            } else {
                stateHolder.restoreBackup(raw, RestoreMode.REPLACE) { result, summary ->
                    android.util.Log.i("DemoBackup", "$result, $summary")
                }
            }
        }
        com.foodtracker.android.ui.screens.UnitsDemo.openFor = intent.getStringExtra(EXTRA_DEMO_UNITS)
        val tab = intent.getStringExtra(EXTRA_DEMO_TAB)
        when {
            tab == null -> Unit
            tab.startsWith("edit:") ->
                currentScreenState.value = LarderRoute.AddItem(AddItemMode.Edit(tab.removePrefix("edit:")))
            tab == "home" -> currentScreenState.value = LarderRoute.Home
            // The Recipes tab; with the form's own demo extras (credits, mode, state...), the
            // Recipe form over it, as the store screenshots have it.
            tab == "recipe" -> currentScreenState.value = if (recipeDemoOf(intent) != null) LarderRoute.RecipeForm else LarderRoute.Recipe
            tab == "shopping" -> currentScreenState.value = LarderRoute.Shopping
            tab == "settings" -> currentScreenState.value = LarderRoute.Settings
        }
        when (val route = intent.getStringExtra(EXTRA_DEMO_ROUTE)) {
            "recipeResult", "recipeMenu" -> {
                // Pictures and reports (`demoRecipePictures`, `demoReport`) bring their own sample
                // recipe when no file is given.
                val pictures = intent.getStringExtra(EXTRA_DEMO_RECIPE_PICTURES)
                val report = intent.getStringExtra(EXTRA_DEMO_REPORT)
                // The person's own photos (`demoRecipePhotos`, with `demoPhotoViewer` / `demoPhotoSheet` / `demoPhotoAdding`).
                val ownPhotos = intent.getIntExtra(EXTRA_DEMO_RECIPE_PHOTOS, -1)
                if (route == "recipeResult" && ownPhotos >= 0) {
                    com.foodtracker.android.ui.screens.RecipePhotosDemo.viewerAt = intent.getIntExtra(EXTRA_DEMO_PHOTO_VIEWER, -1).takeIf { it >= 0 }
                    com.foodtracker.android.ui.screens.RecipePhotosDemo.sheet = intent.getBooleanExtra(EXTRA_DEMO_PHOTO_SHEET, false)
                    com.foodtracker.android.ui.screens.RecipePhotosDemo.adding = intent.getBooleanExtra(EXTRA_DEMO_PHOTO_ADDING, false)
                }
                val raw = intent.getStringExtra(EXTRA_DEMO_RECIPE)?.let { runCatching { java.io.File(it).readText() }.getOrNull() }
                    ?: if (route == "recipeResult" && (pictures != null || report != null || ownPhotos >= 0)) {
                        RecipeJson.encodeToString(Recipe.serializer(), com.foodtracker.android.recipe.RecipePictureDemo.sampleRecipe)
                    } else if (route == "recipeResult" && intent.hasExtra(EXTRA_DEMO_NOTE)) {
                        RecipeJson.encodeToString(Recipe.serializer(), com.foodtracker.android.ui.screens.previewNoteRecipe)
                    } else if (route == "recipeResult" && intent.hasExtra(EXTRA_DEMO_UNITS)) {
                        RecipeJson.encodeToString(Recipe.serializer(), com.foodtracker.android.ui.screens.UnitsDemo.sampleRecipe)
                    } else {
                        return
                    }
                val id = "demo-$route"
                val now = System.currentTimeMillis()
                // A request id only when the report is to be seen: the store screenshots stay as they were.
                val requestId = if (report != null) demoRequestId(route) else null
                val saved = if (route == "recipeMenu") {
                    val menu = RecipeJson.decodeFromString(Menu.serializer(), raw).copy(requestId = requestId)
                    SavedRecipe.of(id, menuSavedTitle(menu.days.size), menu, now)
                } else {
                    RecipeJson.decodeFromString(Recipe.serializer(), raw).let { recipe ->
                        // Pictures and reports are only ever on a recipe our server wrote.
                        val server = pictures != null || report != null
                        SavedRecipe.of(id, if (server) recipe.copy(source = com.foodtracker.recipe.RecipeSource.SERVER, requestId = requestId) else recipe, now)
                    }
                }
                if (pictures != null && saved.recipe != null) {
                    showPictureDemo(saved, pictures, report, ownPhotos)
                    return
                }
                val demoNote = intent.getStringExtra(EXTRA_DEMO_NOTE)
                if (route == "recipeResult" && demoNote != null && saved.recipe != null) {
                    showNoteDemo(saved, demoNote, intent.getStringExtra(EXTRA_DEMO_NOTE_STATE))
                    return
                }
                if (ownPhotos > 0 && saved.recipe != null) {
                    lifecycleScope.launch {
                        recipeStateHolder.restoreSaved(withDemoPhotos(saved, ownPhotos))
                        recipeStateHolder.uiState.first { state -> state.saved.any { it.id == id } }
                        currentScreenState.value = LarderRoute.RecipeResult(id)
                    }
                    return
                }
                recipeStateHolder.restoreSaved(saved)
                if (report != null) showReportDemo(saved, report)
                // `--ez demoUnread true`: left unread in Saved recipes (the header's count), not opened.
                if (intent.getBooleanExtra(EXTRA_DEMO_UNREAD, false)) {
                    recipeStateHolder.markSavedUnreadForDemo(id)
                    return
                }
                // Opened once it is in the saved list the result screen reads.
                lifecycleScope.launch {
                    recipeStateHolder.uiState.first { state -> state.saved.any { it.id == id } }
                    // As if just written: the warning it carries (a saved one opened later works it out live).
                    currentScreenState.value = LarderRoute.RecipeResult(id, justWritten = true)
                }
            }
            "recipeSettings", "tastePromo", "tasteQuiz" -> openTasteDemo(intent, route)
            "tasteRecipe" -> openTasteDemo(intent, "recipe")
            // The Recipes tab: what earlier demo launches saved. `savedRecipes` (iOS `-demoRoute
            // savedRecipes`) is kept as its old name.
            "recipes", "savedRecipes" -> currentScreenState.value = LarderRoute.Recipe
            // The Recipes tab with nothing saved: the "New recipe" choices inline. Shown only; the
            // saved rows stay in the database.
            "recipesEmpty" -> lifecycleScope.launch {
                recipeStateHolder.uiState.first { it.savedLoaded }
                recipeStateHolder.showSavedDemo(emptyList())
                currentScreenState.value = LarderRoute.Recipe
            }
            // The Recipes tab with its "New recipe" sheet open.
            "recipeNew" -> {
                currentScreenState.value = LarderRoute.Recipe
                recipeStateHolder.openNewRecipe()
            }
            // "Your own recipe" with a sample draft; `ownRecipeReview` with "Check the result" open
            // over a sample tidied recipe (no model asked).
            "ownRecipe", "ownRecipeReview" -> {
                val draft = com.foodtracker.android.ui.screens.previewOwnDraft
                val review = route == "ownRecipeReview"
                if (review) recipeStateHolder.showOwnTidyDemo(draft.text, com.foodtracker.android.ui.screens.previewOwnTidied)
                ownRecipeDemoState.value = com.foodtracker.android.ui.screens.OwnRecipeDemo(draft, review)
                currentScreenState.value = LarderRoute.OwnRecipe()
            }
            // "Describe what you want", with `--es demoWish <text>` typed in and `--ei demoWishIdea <n>`
            // the example idea its hint shows (random otherwise).
            "recipeWish" -> {
                intent.getStringExtra(EXTRA_DEMO_WISH)?.let(recipeStateHolder::setWish)
                if (intent.hasExtra(EXTRA_DEMO_WISH_IDEA)) {
                    com.foodtracker.android.ui.screens.WishDemo.idea = intent.getIntExtra(EXTRA_DEMO_WISH_IDEA, 0)
                }
                currentScreenState.value = LarderRoute.RecipeWish
            }
            // "Import from photos" (pages drawn in code as the tray's photos, nothing sent):
            // `recipeImport` the review, with `--ei demoImportPhotos <n>` (3) and
            // `--es demoImportState unreadable|refused|noRecipe|reading|translate`;
            // `recipeImportCheck` the phone's read to check, `--es demoImportState failed|language|reading`;
            // `recipeImportCamera` the camera with the tray.
            "recipeImport", "recipeImportCheck", "recipeImportCamera" -> lifecycleScope.launch {
                val store = org.koin.java.KoinJavaComponent.get<com.foodtracker.android.recipe.AndroidImportPhotoStore>(
                    com.foodtracker.android.recipe.AndroidImportPhotoStore::class.java
                )
                val photos = com.foodtracker.android.recipe.ImportDemo.photos(store, intent.getIntExtra(EXTRA_DEMO_IMPORT_PHOTOS, 3))
                val demo = intent.getStringExtra(EXTRA_DEMO_IMPORT_STATE)
                val problem = when (demo) {
                    "unreadable" -> com.foodtracker.recipe.ImportProblem(com.foodtracker.recipe.ImportFailure.UNREADABLE, listOf(1))
                    "refused" -> com.foodtracker.recipe.ImportProblem(com.foodtracker.recipe.ImportFailure.REFUSED, taken = 2)
                    "noRecipe" -> com.foodtracker.recipe.ImportProblem(com.foodtracker.recipe.ImportFailure.NO_RECIPE)
                    else -> null
                }
                val read = if (route != "recipeImportCheck") null else when (demo) {
                    "failed" -> com.foodtracker.recipe.ImportDeviceRead.Failed("Gran's leek pie\n250 g flour\n3 leeks")
                    "language" -> com.foodtracker.recipe.ImportDeviceRead.Language("de", "Lauchkuchen")
                    "reading" -> com.foodtracker.recipe.ImportDeviceRead.Reading
                    else -> com.foodtracker.recipe.ImportDeviceRead.Ready(com.foodtracker.android.ui.screens.previewImportRead, "Gran's leek pie")
                }
                recipeStateHolder.showImportDemo(
                    com.foodtracker.recipe.ImportTray(photos = photos, translate = demo == "translate", device = read, problem = problem)
                )
                currentScreenState.value = when (route) {
                    "recipeImportCheck" -> LarderRoute.RecipeImportCheck
                    "recipeImportCamera" -> LarderRoute.RecipeImportCamera
                    else -> LarderRoute.RecipeImport
                }
            }
            // Where to buy it on the design's sample list (GroceryDemo), nothing sent: `--es
            // demoGrocery pricing|busy|one|choose|offline|failed|chooser|order|orderList|search`.
            "groceries" -> {
                val demo = intent.getStringExtra(EXTRA_DEMO_GROCERY)
                showGroceryDemo(demo)
                currentScreenState.value = if (demo == "orderList" || demo == "search") LarderRoute.Shopping else LarderRoute.GroceryWhere
            }
            // Settings › Staples, going back to Settings (iOS `-demoRoute staples`).
            "staples" -> currentScreenState.value = LarderRoute.Staples
            "scan" -> {
                val picture = intent.getStringExtra(EXTRA_DEMO_SCAN_IMAGE) ?: return
                val barcode = intent.getStringExtra(EXTRA_DEMO_SCAN_BARCODE) ?: return
                val date = intent.getStringExtra(EXTRA_DEMO_SCAN_DATE)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    ?: return
                ScanDemo.feed = ScanDemoFeed(picture, barcode, date)
                currentScreenState.value = LarderRoute.Scanner()
            }
        }
    }

    /**
     * Recipe pictures (debug builds only, nothing sent; with `--es demoRoute recipeResult`):
     * `--es demoRecipePictures dish|steps|dishFailed|stepsFailed|none` saves the recipe (the
     * `demoRecipe` file, or a sample) with pictures drawn in code (RecipePictureDemo) in their real
     * folder, and opens it; the failed ones show the quiet lines of a result that just arrived.
     * `--es demoReport foot|open|reason|missing|sending|failed|limit|sent` (with `demoRecipeCredits`,
     * or 12 recipes when not given) shows the report foot, or the report sheet in that state, or
     * "You've reported this" with the snackbar; `recipeMenu` takes it too.
     */
    private fun showPictureDemo(saved: SavedRecipe, pictures: String, report: String?, ownPhotos: Int = 0) {
        val recipe = saved.recipe ?: return
        lifecycleScope.launch {
            val reply = when (pictures) {
                "dish", "stepsFailed" -> com.foodtracker.android.recipe.RecipePictureDemo.pictures(steps = pictures == "stepsFailed")
                "steps" -> com.foodtracker.android.recipe.RecipePictureDemo.pictures(steps = true)
                else -> null
            }
            val kept = reply?.let { recipePictureStore.save(saved.id, it, recipe.steps.size) }
            val stepsShown = if (pictures == "stepsFailed") kept?.steps?.take(1).orEmpty() else kept?.steps.orEmpty()
            val withPictures = withDemoPhotos(saved.copy(recipe = recipe.copy(picture = kept?.dish, stepPictures = stepsShown)), ownPhotos)
            recipeStateHolder.restoreSaved(withPictures)
            when (pictures) {
                "dishFailed" -> recipeStateHolder.showPictureNoticeDemo(saved.id, com.foodtracker.recipe.PictureNotice(dishFailed = true, stepsFailed = false))
                "stepsFailed" -> recipeStateHolder.showPictureNoticeDemo(saved.id, com.foodtracker.recipe.PictureNotice(dishFailed = false, stepsFailed = true))
            }
            recipeStateHolder.uiState.first { state -> state.saved.any { it.id == saved.id } }
            currentScreenState.value = LarderRoute.RecipeResult(saved.id, justWritten = true)
            if (report != null) showReportDemo(withPictures, report)
        }
    }

    /**
     * The person's own photos (debug builds only, nothing sent; with `--es demoRoute recipeResult`):
     * `--ei demoRecipePhotos <0-4>` keeps that many photos drawn in code (RecipePictureDemo) in the
     * shown recipe's folder, as the camera or the picker would; `--ei demoPhotoViewer <index>` opens
     * the full-size view, `--ez demoPhotoSheet true` the Add sheet, `--ez demoPhotoAdding true` the
     * busy Add tile. Combines with `demoRecipePictures`.
     */
    private suspend fun withDemoPhotos(saved: SavedRecipe, count: Int): SavedRecipe {
        val recipe = saved.recipe ?: return saved
        if (count <= 0) return saved
        val root = com.foodtracker.android.recipe.RecipePictureFiles.root(this)
        val kept = com.foodtracker.android.recipe.RecipePictureDemo.ownPhotos(count).mapNotNull {
            com.foodtracker.android.recipe.RecipePictureFiles.keepPhoto(root, saved.id, it.bytes, it.width, it.height)
        }
        // A repeated launch replaces the photos of the last one.
        return saved.copy(recipe = recipe.copy(photos = emptyList()).withPhotosAdded(kept))
    }

    /**
     * Recipe notes (debug builds only, nothing asked of the model): `--es demoRoute recipeResult
     * --es demoNote <text>` opens a recipe (the `demoRecipe` file, or the pancakes sample) with that
     * note ("" for none), the phone's model shown as ready; `--es demoNoteState` `editing` (the
     * editor open), `adjusting`, `check` ("Check the result", the sample's proposal), `failed`,
     * `nothing` (nothing to change), `adjusted` (the sample applied: no note, "Adjusted on this
     * device") or `noModel` (no Adjust). iOS: `-demoNote`, `-demoNoteState`.
     */
    private fun showNoteDemo(saved: SavedRecipe, note: String, state: String?) {
        val recipe = requireNotNull(saved.recipe).copy(note = note.trim().takeIf { it.isNotEmpty() })
        val shown = if (state == "adjusted") {
            com.foodtracker.android.ui.screens.previewNoteAdjust(saved.id, recipe)?.proposal?.let { com.foodtracker.recipe.noteAdjustApplied(it) } ?: recipe
        } else {
            recipe
        }
        recipeStateHolder.showOnDeviceDemo(ready = state != "noModel")
        com.foodtracker.android.ui.screens.RecipeNotesDemo.editing = state == "editing"
        lifecycleScope.launch {
            recipeStateHolder.restoreSaved(saved.copy(recipe = shown))
            recipeStateHolder.uiState.first { s -> s.saved.any { it.id == saved.id && it.recipe == shown } }
            currentScreenState.value = LarderRoute.RecipeResult(saved.id)
            val kept = shown.note ?: return@launch
            // After the page is on screen, so its own clean-up on leaving the last one doesn't clear it.
            kotlinx.coroutines.delay(300)
            recipeStateHolder.showNoteAdjustDemo(
                when (state) {
                    "adjusting" -> com.foodtracker.recipe.NoteAdjust.Writing(saved.id, kept)
                    "check" -> com.foodtracker.android.ui.screens.previewNoteAdjust(saved.id, shown)
                    "failed" -> com.foodtracker.recipe.NoteAdjust.Failed(saved.id, kept)
                    "nothing" -> com.foodtracker.recipe.NoteAdjust.NothingToChange(saved.id, kept)
                    else -> null
                }
            )
        }
    }

    /** The report foot or sheet in [state] on [saved] (see [showPictureDemo]). */
    private fun showReportDemo(saved: SavedRecipe, state: String) {
        val sheet = com.foodtracker.recipe.ReportSheet(
            savedId = saved.id,
            requestId = saved.requestId ?: DEMO_REQUEST_ID,
            menu = saved.kind == com.foodtracker.recipe.SavedRecipeKind.MENU,
            hasPictures = saved.recipe?.hasPictures == true,
            reportId = "demo-report"
        )
        val note = "It says to leave the cooked rice out overnight."
        val reason = com.foodtracker.recipe.ReportReason.UNSAFE
        when (state) {
            "open" -> recipeStateHolder.showReportDemo(sheet)
            "missing" -> recipeStateHolder.showReportDemo(sheet.copy(reasonMissing = true))
            "reason" -> recipeStateHolder.showReportDemo(sheet.copy(reason = reason, note = note))
            "sending" -> recipeStateHolder.showReportDemo(sheet.copy(reason = reason, note = note, status = com.foodtracker.recipe.ReportStatus.SENDING))
            "failed" -> recipeStateHolder.showReportDemo(sheet.copy(reason = reason, note = note, status = com.foodtracker.recipe.ReportStatus.FAILED))
            "limit" -> recipeStateHolder.showReportDemo(sheet.copy(reason = reason, status = com.foodtracker.recipe.ReportStatus.LIMIT))
            "sent" -> recipeStateHolder.showReportDemo(null, reported = saved.requestId ?: DEMO_REQUEST_ID)
        }
    }

    /**
     * The Recipe form's actions in any combination, for screenshots (debug builds only; nothing is
     * sent): `--ei demoRecipeCredits <n>` shows the paid route with that many recipes,
     * `--es demoRecipeState offline|paused`, `--ez demoRecipePacks true` (the store sells packs, so
     * Buy shows), `--ez demoRecipeMenuSets true` (a server that writes menu sets, with the
     * server's default table), `--ez demoRecipeOnDevice true` (the phone's model is ready),
     * `--ez demoRecipeCopy true` (a share sheet without Copy, as below Android 10),
     * `--es demoRecipeMode menu` with `--ei demoRecipeDays <1-4>` and `--ei demoRecipeCourses <1-3>`.
     * The counterpart of iOS's `-demoRecipeCredits` and its companions.
     *
     * Free recipes for signing in (WelcomeRecipes.kt): `--ei demoWelcome <n>` is the server's offer
     * (0: none; it turns the paid route on with packs offered, 0 recipes unless demoRecipeCredits
     * says otherwise); `--es demoWelcomeAccount signedIn|onPhone` signs in (n then comes beside the
     * balance) or keeps recipes on this device; `--ez demoWelcomeClaimed true` marks this account's
     * claim as settled (no hint; Delete account's added sentence); `--ei demoWelcomeDelay <ms>` lets
     * the offer arrive that long after launch (the hint's motion); `--es demoWelcomeState` shows
     * one moment: `claiming` (the one-tap spinner), `buy` (the pack sheet with its offer), `sheet` / `adding` / `failed` (the sign-in sheet,
     * adding, or with the sign-in failed snackbar), `granted`, `already`, `off`, `offNow`,
     * `notReached` (the outcomes).
     */
    private fun recipeDemoOf(intent: Intent): RecipeDemo? {
        val keys = listOf(
            EXTRA_DEMO_RECIPE_CREDITS, EXTRA_DEMO_RECIPE_STATE, EXTRA_DEMO_RECIPE_PACKS, EXTRA_DEMO_RECIPE_MENU_SETS,
            EXTRA_DEMO_RECIPE_ON_DEVICE, EXTRA_DEMO_RECIPE_COPY, EXTRA_DEMO_RECIPE_MODE, EXTRA_DEMO_WELCOME,
            EXTRA_DEMO_RECIPE_PICTURE_LEVEL, EXTRA_DEMO_REPORT
        )
        if (!isDebuggable() || keys.none(intent::hasExtra)) return null
        val welcome = if (intent.hasExtra(EXTRA_DEMO_WELCOME)) intent.getIntExtra(EXTRA_DEMO_WELCOME, 0) else null
        // Pictures and reports need the paid route: 12 recipes unless said otherwise.
        val picturesOrReport = intent.hasExtra(EXTRA_DEMO_RECIPE_PICTURE_LEVEL) || intent.hasExtra(EXTRA_DEMO_REPORT)
        val credits = if (intent.hasExtra(EXTRA_DEMO_RECIPE_CREDITS)) {
            intent.getIntExtra(EXTRA_DEMO_RECIPE_CREDITS, 0)
        } else {
            welcome?.let { 0 } ?: if (picturesOrReport) 12 else null
        }
        // `demoRecipePictureLevel none|dish|steps`: a server that prices both levels (the default
        // table, 2 and 3), with that choice remembered; `demoRecipePictureSheet` opens its sheet.
        val pictureLevel = intent.getStringExtra(EXTRA_DEMO_RECIPE_PICTURE_LEVEL)?.let { value ->
            com.foodtracker.recipe.PictureLevel.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
        }
        val writing = intent.getStringExtra(EXTRA_DEMO_RECIPE_STATE)
        val menuSets = intent.getBooleanExtra(EXTRA_DEMO_RECIPE_MENU_SETS, true)
        // The server's default table (functions/CONTRACT.md "Costs"), for the demo only: the app
        // itself never prices a menu set on its own.
        val table = (1..4).associateWith { days -> (1..3).associateWith { courses -> days + courses - 1 } }
        val paid = PaidUiState(
            available = credits != null,
            balance = credits,
            account = AccountState(if (credits == null) AccountKind.NONE else AccountKind.ANONYMOUS),
            issue = when (intent.getStringExtra(EXTRA_DEMO_RECIPE_STATE)) {
                "offline" -> ServerIssue.OFFLINE
                "paused" -> ServerIssue.PAUSED
                else -> null
            },
            packsOffered = intent.getBooleanExtra(EXTRA_DEMO_RECIPE_PACKS, false),
            costs = (if (menuSets) RecipeCosts(menuSets = table) else RecipeCosts())
                .let { if (pictureLevel != null || writing?.startsWith("writing") == true) it.copy(recipeImage = 2, recipeImageSteps = 3) else it },
            menuSets = menuSets,
            // A server that has the taste quiz, so its row shows.
            takesTaste = credits != null,
            takesRecipeImage = pictureLevel != null,
            takesReports = intent.hasExtra(EXTRA_DEMO_REPORT),
            // `demoRecipeState writingDish|writingSteps`: the writing screen of a recipe with pictures.
            writing = if (writing == "writingDish" || writing == "writingSteps") RecipeMode.RECIPE else null,
            writingPictures = when (writing) {
                "writingDish" -> com.foodtracker.recipe.PictureLevel.DISH
                "writingSteps" -> com.foodtracker.recipe.PictureLevel.STEPS
                else -> com.foodtracker.recipe.PictureLevel.NONE
            }
        ).let { base -> if (welcome == null) base else welcomeDemoOf(intent, base, welcome) }
        if (pictureLevel != null) {
            recipeStateHolder.showPicturesDemo(pictureLevel, sheet = intent.getBooleanExtra(EXTRA_DEMO_RECIPE_PICTURE_SHEET, false))
        }
        return RecipeDemo(
            paid = paid,
            onDevice = intent.getBooleanExtra(EXTRA_DEMO_RECIPE_ON_DEVICE, false),
            shareSheetCopies = !intent.getBooleanExtra(EXTRA_DEMO_RECIPE_COPY, false),
            mode = if (intent.getStringExtra(EXTRA_DEMO_RECIPE_MODE) == "menu") RecipeMode.MENU else RecipeMode.RECIPE,
            days = intent.getIntExtra(EXTRA_DEMO_RECIPE_DAYS, DEFAULT_MENU_DAYS),
            courses = intent.getIntExtra(EXTRA_DEMO_RECIPE_COURSES, DEFAULT_MENU_COURSES)
        )
    }

    /** [base] with the free recipes' demo state; see [recipeDemoOf]. */
    private fun welcomeDemoOf(intent: Intent, base: PaidUiState, recipes: Int): PaidUiState {
        val accountKind = when (intent.getStringExtra(EXTRA_DEMO_WELCOME_ACCOUNT)) {
            "signedIn" -> AccountKind.SIGNED_IN
            "onPhone" -> AccountKind.ANONYMOUS
            else -> AccountKind.NONE
        }
        val signedIn = accountKind == AccountKind.SIGNED_IN
        var paid = base.copy(
            packsOffered = if (intent.hasExtra(EXTRA_DEMO_RECIPE_PACKS)) base.packsOffered else true,
            account = AccountState(accountKind, if (signedIn) setOf(SignInProvider.GOOGLE) else emptySet(), if (signedIn) "someone@example.com" else null),
            balance = if (accountKind == AccountKind.NONE) null else base.balance,
            providers = setOf(SignInProvider.GOOGLE),
            welcomeOffer = if (signedIn) 0 else recipes,
            welcomeAccount = if (signedIn) recipes else null,
            welcomeClaimed = intent.getBooleanExtra(EXTRA_DEMO_WELCOME_CLAIMED, false)
        )
        paid = when (intent.getStringExtra(EXTRA_DEMO_WELCOME_STATE)) {
            "claiming" -> paid.copy(welcomeClaiming = true)
            // The pack sheet with its quiet alternative under the packs (sample store prices).
            "buy" -> paid.copy(
                sheet = BuySheet.Packs(
                    listOf(
                        StorePack("recipes_10", 10, "£2.99", 2_990_000, "GBP"),
                        StorePack("recipes_50", 50, "£10.99", 10_990_000, "GBP"),
                        StorePack("recipes_100", 100, "£18.99", 18_990_000, "GBP")
                    ),
                    "recipes_50"
                )
            )
            "sheet" -> paid.copy(welcomeSheet = WelcomeSheet(recipes))
            "adding" -> paid.copy(welcomeSheet = WelcomeSheet(recipes, adding = true))
            "failed" -> paid.copy(welcomeSheet = WelcomeSheet(recipes, signInFailed = true), event = PaidEvent.SignInFailed)
            // After a grant: signed in, the recipes in the count, the hint gone.
            "granted" -> paid.copy(
                account = AccountState(AccountKind.SIGNED_IN, setOf(SignInProvider.GOOGLE), "someone@example.com"),
                balance = (base.balance ?: 0) + recipes,
                welcomeClaimed = true,
                event = PaidEvent.Welcome(WelcomeOutcome.Granted(recipes))
            )
            "already" -> paid.copy(
                account = AccountState(AccountKind.SIGNED_IN, setOf(SignInProvider.GOOGLE), "someone@example.com"),
                balance = base.balance ?: 0,
                welcomeClaimed = true,
                welcomeAlready = true
            )
            "off", "offNow" -> paid.copy(
                account = AccountState(AccountKind.SIGNED_IN, setOf(SignInProvider.GOOGLE), "someone@example.com"),
                balance = base.balance ?: 0,
                welcomeOffer = 0,
                welcomeAccount = 0,
                event = PaidEvent.Welcome(WelcomeOutcome.Off(signedInNow = intent.getStringExtra(EXTRA_DEMO_WELCOME_STATE) == "offNow"))
            )
            // Signed in, the claim not reached: the offer reads "Get n" and Try again claims.
            "notReached" -> paid.copy(
                account = AccountState(AccountKind.SIGNED_IN, setOf(SignInProvider.GOOGLE), "someone@example.com"),
                balance = base.balance ?: 0,
                welcomeOffer = recipes,
                welcomeAccount = null,
                event = PaidEvent.Welcome(WelcomeOutcome.NotReached)
            )
            else -> paid
        }
        return paid
    }

    /** See [loadDemoFromIntent]. Debug builds only: the sample definitions are debug assets. */
    private fun openTasteDemo(intent: Intent, route: String) {
        if (!isDebuggable()) return
        val language = appRecipeLanguage(java.util.Locale.getDefault().toLanguageTag())
        val json = runCatching { assets.open("taste_quiz_$language.json").bufferedReader().use { it.readText() } }.getOrNull() ?: return
        val quiz = tasteQuizOf(RecipeJson.parseToJsonElement(json)) ?: return
        val answers = if (intent.getStringExtra(EXTRA_DEMO_TASTE_ANSWERS) == "sample") TASTE_DEMO_ANSWERS else TasteProfile()
        val saved = intent.getBooleanExtra(EXTRA_DEMO_TASTE_SAVED, false) && !answers.isEmpty
        // Every step seen; `demoTasteNew`: the last one added since; `demoTasteUnseen`: the quiz
        // never opened (every step new: the header's dot, and the row's without a profile).
        val seen = when {
            intent.getBooleanExtra(EXTRA_DEMO_TASTE_UNSEEN, false) -> emptyList()
            intent.getBooleanExtra(EXTRA_DEMO_TASTE_NEW, false) -> quiz.steps.map { it.id }.dropLast(1)
            else -> quiz.steps.map { it.id }
        }
        recipeStateHolder.showTasteSeenDemo(seen)
        recipeStateHolder.saveTaste(if (saved) answers.copy(version = quiz.version) else TasteProfile())
        // `demoTasteNoCache`: no definition in this language yet, so the row reads "N answers".
        if (!intent.getBooleanExtra(EXTRA_DEMO_TASTE_NO_CACHE, false)) recipeStateHolder.showTasteDefinitionDemo(json)
        when (route) {
            "recipeSettings" -> currentScreenState.value = LarderRoute.RecipeSettings
            "recipe" -> currentScreenState.value = LarderRoute.Recipe
            "tastePromo" -> {
                TasteDemo.promo = true
                currentScreenState.value = LarderRoute.RecipeSettings
            }
            "tasteQuiz" -> {
                when (intent.getStringExtra(EXTRA_DEMO_TASTE_STATE)) {
                    "loading" -> recipeStateHolder.showTasteQuizStateDemo(TasteQuizScreen.Loading)
                    "failed" -> recipeStateHolder.showTasteQuizStateDemo(TasteQuizScreen.Failed)
                    else -> recipeStateHolder.showTasteQuizDemo(json, intent.getIntExtra(EXTRA_DEMO_TASTE_STEP, 1) - 1, answers.takeUnless { saved })
                }
                currentScreenState.value = LarderRoute.TasteProfile
            }
        }
    }

    private fun isDebuggable(): Boolean =
        (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /**
     * Feeds the rating prompt the lasting states it goes by: the pantry's size, a lookup that
     * couldn't be made, and the paid route's problems (a dropped purchase, the server offline,
     * busy or paused). On the main thread, where ReviewPrompter is used. One-off events are
     * reported where they are shown (RecipeScreen, RecipePaidOverlays).
     */
    private fun observeForReviewPrompt() {
        lifecycleScope.launch {
            stateHolder.uiState
                .map { state -> if (state.isLoading) null else state.items.size }
                .distinctUntilChanged()
                .collect { size -> if (size != null) reviewPrompter.onPantrySize(size) }
        }
        lifecycleScope.launch {
            stateHolder.uiState
                .map { it.lookupResult == ProductLookupResult.Offline || it.lookupResult == ProductLookupResult.Busy }
                .distinctUntilChanged()
                .collect { offline -> if (offline) reviewPrompter.onProblemShown() }
        }
        lifecycleScope.launch {
            recipeStateHolder.uiState
                .map { it.paid }
                .distinctUntilChanged()
                .collect(reviewPrompter::onPaidState)
        }
    }

    /** Re-derives the pantry when the date may have moved under it. See
     *  [PantryStateHolder.refreshToday] for why its own midnight timer isn't enough. */
    private val dateChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = stateHolder.refreshToday()
    }

    override fun onStart() {
        super.onStart()
        // The app may have sat in the background (or the device asleep) across midnight.
        stateHolder.refreshToday()
        // Only while visible: in the background nothing shows the labels, and onStart catches up.
        // NOT_EXPORTED still receives these, since they are sent by the system.
        ContextCompat.registerReceiver(
            this,
            dateChangeReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_DATE_CHANGED)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onResume() {
        super.onResume()
        // Purchases paid while the app was away (a pending payment that cleared, a server that
        // was unreachable) are sent again here. Nothing happens for someone who never bought.
        recipeStateHolder.onAppResume()
    }

    override fun onStop() {
        unregisterReceiver(dateChangeReceiver)
        super.onStop()
    }

    /** The form's fields save themselves (AddEditItemScreen); this keeps the form itself open, and
     *  the shopping list entry it is filling in. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val form = currentScreenState.value as? LarderRoute.AddItem ?: return
        outState.putBundle(STATE_ADD_ITEM, form.toBundle())
        outState.putString(STATE_SHOPPING_ENTRY, stateHolder.uiState.value.scanningShoppingListEntryId)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Any other intent only brings the app forward, and has nothing to ask about.
        if (SCREEN_EXTRAS.any(intent::hasExtra)) heldLink.open { applyScreenFromIntent(intent) }
    }

    /**
     * Routes an incoming intent to the screen it asks for: the widgets' tap targets, and the
     * launcher shortcuts declared in `res/xml/shortcuts.xml`.
     *
     * Shortcuts arrive as an extra rather than a URI scheme because nothing outside the app
     * needs to link here - a scheme would mean an exported, externally-addressable entry point
     * for no benefit.
     */
    private fun applyScreenFromIntent(intent: Intent) {
        // First run finishes before anything else opens.
        if (currentScreenState.value == LarderRoute.Onboarding) return
        if (openRecipeFromIntent(intent)) return
        if (intent.getBooleanExtra(EXTRA_OPEN_SHOPPING_LIST, false)) {
            currentScreenState.value = LarderRoute.Shopping
            return
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_DASHBOARD, false)) {
            currentScreenState.value = LarderRoute.Home
            return
        }
        val shortcut = intent.getStringExtra(EXTRA_SHORTCUT)
        // A new scan or form takes the place of the one open, and must not inherit the shopping list
        // entry that one was filling in. FoodTrackerRoot does the same when the form just goes.
        if (shortcut == SHORTCUT_SCAN || shortcut == SHORTCUT_ADD_ITEM) stateHolder.clearScanState()
        when (shortcut) {
            SHORTCUT_SCAN -> currentScreenState.value = LarderRoute.Scanner()
            SHORTCUT_ADD_ITEM -> currentScreenState.value = LarderRoute.AddItem()
            SHORTCUT_SHOPPING_LIST -> currentScreenState.value = LarderRoute.Shopping
        }
    }

    /**
     * Handles the digest notification's "Recipe ideas" action, which carries the ids of the
     * items it reported: opens the Recipe tab with those ticked. Nothing is written or shared by
     * itself; the person still chooses a route.
     *
     * The ids are resolved against the live pantry by the Recipe tab, so anything eaten between
     * the notification firing and the tap simply drops out (and ids work before the pantry has
     * loaded, on a cold start).
     *
     * The extra is cleared afterwards because [setIntent] makes this intent the activity's
     * current one: without that, a later configuration change re-runs [applyScreenFromIntent]
     * and resets the person's ticks.
     */
    private fun openRecipeFromIntent(intent: Intent): Boolean {
        val ids = intent.getStringArrayListExtra(EXTRA_RECIPE_FOR_IDS) ?: return false
        intent.removeExtra(EXTRA_RECIPE_FOR_IDS)
        recipeStateHolder.selectItems(ids)
        currentScreenState.value = LarderRoute.RecipeForm
        return true
    }

    /** Debug demo launches only: Where to buy it, the order sheet or the chooser on [GroceryDemo]'s
     *  sample list; the holder then calls nothing. */
    private fun showGroceryDemo(demo: String?) {
        val five = setOf("helmelk", "egg", "norvegia", "yoghurt", "kaffe")
        val sample = com.foodtracker.grocery.GroceryDemo
        val where = when (demo) {
            "pricing" -> sample.where(phase = com.foodtracker.grocery.WherePhase.PRICING, priced = sample.priced.filterKeys { it in five })
            "busy" -> sample.where(busy = true, priced = sample.priced.filterKeys { it in five })
            "one" -> sample.where(maxShops = 1)
            "choose" -> sample.where(phase = com.foodtracker.grocery.WherePhase.CHOOSE_CHAINS, mine = emptyList())
            "offline" -> sample.where(phase = com.foodtracker.grocery.WherePhase.OFFLINE, priced = emptyMap())
            "failed" -> sample.where(phase = com.foodtracker.grocery.WherePhase.FAILED, priced = emptyMap())
            else -> sample.where()
        }
        val chooser = if (demo == "chooser") {
            com.foodtracker.grocery.GroceryChooserState(
                entry = sample.entries[3],
                target = com.foodtracker.grocery.GroceryChooserFor.WHERE,
                chainCode = "MENY_NO",
                query = sample.entries[3].productName,
                loading = false,
                candidates = sample.candidates,
                selected = 0
            )
        } else null
        val order = when (demo) {
            "order" -> com.foodtracker.android.ui.screens.groceryDemoOrder()
            "orderList" -> com.foodtracker.android.ui.screens.groceryDemoOrder(opened = 0, fromPlan = false)
            "search" -> com.foodtracker.android.ui.screens.groceryDemoOrder(opened = 0, fromPlan = false, catalog = false)
            else -> null
        }
        groceryStateHolder.showDemo(
            com.foodtracker.grocery.GroceryUiState(
                access = com.foodtracker.grocery.GroceryAccess(catalog = demo != "search", chains = sample.chains),
                where = where,
                order = order,
                chooser = chooser
            )
        )
    }

    companion object {
        private const val EXTRA_DEMO_BACKUP = "demoBackup"
        private const val EXTRA_DEMO_TAB = "demoTab"
        private const val EXTRA_DEMO_RECIPE_INTRO = "demoRecipeIntro"
        private const val EXTRA_DEMO_ROUTE = "demoRoute"
        private const val EXTRA_DEMO_GROCERY = "demoGrocery"
        private const val EXTRA_DEMO_CAST_STEP = "demoCastStep"
        private const val EXTRA_DEMO_CAST = "demoCast"
        private const val EXTRA_DEMO_UNREAD = "demoUnread"
        private const val EXTRA_DEMO_RECIPE_CREDITS = "demoRecipeCredits"
        private const val EXTRA_DEMO_WELCOME = "demoWelcome"
        private const val EXTRA_DEMO_WELCOME_ACCOUNT = "demoWelcomeAccount"
        private const val EXTRA_DEMO_WELCOME_CLAIMED = "demoWelcomeClaimed"
        private const val EXTRA_DEMO_WELCOME_DELAY = "demoWelcomeDelay"
        private const val EXTRA_DEMO_WELCOME_STATE = "demoWelcomeState"
        private const val EXTRA_DEMO_RECIPE_STATE = "demoRecipeState"
        private const val EXTRA_DEMO_RECIPE_PACKS = "demoRecipePacks"
        private const val EXTRA_DEMO_RECIPE_MENU_SETS = "demoRecipeMenuSets"
        private const val EXTRA_DEMO_RECIPE_ON_DEVICE = "demoRecipeOnDevice"
        private const val EXTRA_DEMO_RECIPE_COPY = "demoRecipeCopy"
        private const val EXTRA_DEMO_RECIPE_MODE = "demoRecipeMode"
        private const val EXTRA_DEMO_RECIPE_DAYS = "demoRecipeDays"
        private const val EXTRA_DEMO_RECIPE_COURSES = "demoRecipeCourses"
        private const val EXTRA_DEMO_RECIPE = "demoRecipe"
        private const val EXTRA_DEMO_RECIPE_PICTURES = "demoRecipePictures"
        private const val EXTRA_DEMO_RECIPE_PHOTOS = "demoRecipePhotos"
        private const val EXTRA_DEMO_PHOTO_VIEWER = "demoPhotoViewer"
        private const val EXTRA_DEMO_PHOTO_SHEET = "demoPhotoSheet"
        private const val EXTRA_DEMO_PHOTO_ADDING = "demoPhotoAdding"
        private const val EXTRA_DEMO_RECIPE_PICTURE_LEVEL = "demoRecipePictureLevel"
        private const val EXTRA_DEMO_RECIPE_PICTURE_SHEET = "demoRecipePictureSheet"
        private const val EXTRA_DEMO_REPORT = "demoReport"
        private const val EXTRA_DEMO_UNITS = "demoUnits"
        private const val EXTRA_DEMO_NOTE = "demoNote"
        private const val EXTRA_DEMO_NOTE_STATE = "demoNoteState"
        private const val EXTRA_DEMO_WISH = "demoWish"
        private const val EXTRA_DEMO_WISH_IDEA = "demoWishIdea"
        private const val EXTRA_DEMO_IMPORT_PHOTOS = "demoImportPhotos"
        private const val EXTRA_DEMO_IMPORT_STATE = "demoImportState"
        private const val DEMO_REQUEST_ID = "demo-request"

        /** The recipe's and the menu's own demo request ids, so reporting one doesn't mark the other. */
        private fun demoRequestId(route: String) = if (route == "recipeMenu") "$DEMO_REQUEST_ID-menu" else DEMO_REQUEST_ID
        private const val EXTRA_DEMO_SCAN_IMAGE = "demoScanImage"
        private const val EXTRA_DEMO_SCAN_BARCODE = "demoScanBarcode"
        private const val EXTRA_DEMO_SCAN_DATE = "demoScanDate"
        private const val EXTRA_DEMO_TASTE_STEP = "demoTasteStep"
        private const val EXTRA_DEMO_TASTE_STATE = "demoTasteState"
        private const val EXTRA_DEMO_TASTE_ANSWERS = "demoTasteAnswers"
        private const val EXTRA_DEMO_TASTE_SAVED = "demoTasteSaved"
        private const val EXTRA_DEMO_TASTE_NEW = "demoTasteNew"
        private const val EXTRA_DEMO_TASTE_NO_CACHE = "demoTasteNoCache"
        private const val EXTRA_DEMO_TASTE_UNSEEN = "demoTasteUnseen"

        /** The design's sample answers: "Italian, Nordic · Medium · 7 more", Mushrooms on the
         *  skip list (so it is marked on the love step). */
        private val TASTE_DEMO_ANSWERS = TasteProfile(
            mapOf(
                "cuisines" to listOf("italian", "nordic", "japanese"),
                "heat" to listOf("medium"),
                "flavours" to listOf("garlic", "citrus"),
                "favourites" to listOf("tomatoes", "eggs", "berries"),
                "avoid" to listOf("mushrooms", "olives", "offal")
            )
        )

        const val EXTRA_OPEN_SHOPPING_LIST = "com.foodtracker.android.EXTRA_OPEN_SHOPPING_LIST"

        /** Sent by the expiry widgets' title taps and the expiry/digest notification taps.
         *  Needed now that the activity is singleTop:
         *  a plain intent would reach the running instance via onNewIntent and leave it on
         *  whatever screen it was showing, rather than on the dashboard the tap implies. */
        const val EXTRA_OPEN_DASHBOARD = "com.foodtracker.android.EXTRA_OPEN_DASHBOARD"
        private const val STATE_ADD_ITEM = "add_item_route"
        private const val STATE_SHOPPING_ENTRY = "add_item_shopping_entry"
        const val EXTRA_SHORTCUT = "com.foodtracker.android.EXTRA_SHORTCUT"

        /** Pantry item ids the digest notification's "Recipe ideas" action opens the Recipe tab
         *  with. See [openRecipeFromIntent]. */
        const val EXTRA_RECIPE_FOR_IDS = "com.foodtracker.android.EXTRA_RECIPE_FOR_IDS"

        /** Every extra [applyScreenFromIntent] goes by. */
        private val SCREEN_EXTRAS =
            listOf(EXTRA_OPEN_SHOPPING_LIST, EXTRA_OPEN_DASHBOARD, EXTRA_SHORTCUT, EXTRA_RECIPE_FOR_IDS)

        const val SHORTCUT_SCAN = "scan"
        const val SHORTCUT_ADD_ITEM = "add_item"
        const val SHORTCUT_SHOPPING_LIST = "shopping_list"
    }
}
