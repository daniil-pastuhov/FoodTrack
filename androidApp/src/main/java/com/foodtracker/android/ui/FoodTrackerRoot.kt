package com.foodtracker.android.ui

import android.content.Context
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.foundation.layout.ime
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foodtracker.android.R
import com.foodtracker.android.camera.CameraScanMode
import com.foodtracker.android.notification.restoreBackupWithReminders
import com.foodtracker.android.ui.components.ProductDetailActions
import com.foodtracker.android.ui.components.ProductDetailPane
import com.foodtracker.android.ui.components.ProductDetailRoute
import com.foodtracker.android.ui.design.FloatingNav
import com.foodtracker.android.ui.design.LarderSnackbar
import com.foodtracker.android.ui.design.LarderTab
import com.foodtracker.android.ui.design.LocalShellChrome
import com.foodtracker.android.ui.design.ScanFab
import com.foodtracker.android.ui.design.ShellChrome
import com.foodtracker.android.ui.design.isExpanded
import com.foodtracker.android.ui.design.shellClearance
import com.foodtracker.android.ui.navigation.AddItemMode
import com.foodtracker.android.ui.navigation.ForgetLeftScreens
import com.foodtracker.android.ui.navigation.HeldLink
import com.foodtracker.android.ui.navigation.ItemPrefill
import com.foodtracker.android.ui.navigation.KeptScreen
import com.foodtracker.android.ui.navigation.LarderNavigator
import com.foodtracker.android.ui.navigation.LarderRoute
import com.foodtracker.android.ui.navigation.LarderSnackbars
import com.foodtracker.android.ui.navigation.LocalLarderNavigator
import com.foodtracker.android.ui.navigation.LocalLarderSnackbars
import com.foodtracker.android.ui.navigation.LocalReviewPrompter
import com.foodtracker.android.ui.navigation.PredictiveBackContent
import com.foodtracker.android.ui.navigation.ReturnScreenSaver
import com.foodtracker.android.ui.navigation.larderBackTarget
import com.foodtracker.android.ui.navigation.route
import com.foodtracker.android.ui.navigation.tab
import com.foodtracker.android.ui.screens.AddEditItemScreen
import com.foodtracker.android.ui.screens.GroceryFabLayer
import com.foodtracker.android.ui.screens.CategorySettingsScreen
import com.foodtracker.android.ui.screens.RecipeShoppingActions
import com.foodtracker.android.ui.screens.HomeListPaneWidth
import com.foodtracker.android.ui.screens.OnboardingExit
import com.foodtracker.android.ui.screens.OnboardingScreen
import com.foodtracker.android.ui.screens.holdsFirstScreen
import com.foodtracker.android.ui.screens.PantryDashboardScreen
import com.foodtracker.android.ui.screens.MenuDishScreen
import com.foodtracker.android.ui.screens.RecipeResultScreen
import com.foodtracker.android.ui.screens.RecipeScreen
import com.foodtracker.android.ui.screens.RecipeSettingsScreen
import com.foodtracker.android.ui.screens.TasteProfileScreen
import com.foodtracker.android.ui.screens.RecipesScreen
import com.foodtracker.android.ui.screens.RecipeWishScreen
import com.foodtracker.android.ui.screens.OwnRecipeScreen
import com.foodtracker.android.ui.screens.RecipeImportCameraScreen
import com.foodtracker.android.ui.screens.RecipeImportCheckScreen
import com.foodtracker.android.ui.screens.RecipeImportScreen
import com.foodtracker.android.ui.screens.HelpScreen
import com.foodtracker.android.ui.screens.StaplesScreen
import com.foodtracker.staples.currentStapleKeys
import com.foodtracker.staples.StaplePresets
import com.foodtracker.staples.stapleRows
import com.foodtracker.android.ui.screens.ScannerScreen
import com.foodtracker.android.ui.screens.SettingsScreen
import com.foodtracker.android.ui.screens.ShoppingListMatchDialog
import com.foodtracker.android.ui.screens.ShoppingListScreen
import com.foodtracker.android.ui.theme.LarderSpace
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.android.util.storageLocationLabel
import com.foodtracker.backup.BackupReadResult
import com.foodtracker.backup.BackupSerializer
import com.foodtracker.backup.RestoreMode
import com.foodtracker.backup.RestoreSummary
import com.foodtracker.match.ShoppingListMatchResult
import com.foodtracker.match.ShoppingListMatcher
import com.foodtracker.model.AppTheme
import com.foodtracker.model.PantryItem
import com.foodtracker.model.ShelfLifeSuggestion
import com.foodtracker.model.ShoppingListEntry
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.review.ReviewPrompter
import com.foodtracker.util.DateUtils
import com.foodtracker.viewmodel.HomeConfirmation
import com.foodtracker.viewmodel.PantryStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/** Sends a fresh install to [LarderRoute.Onboarding]. The same switch as iOS's
 *  `showOnboardingOnFirstRun`. */
private const val SHOW_ONBOARDING_ON_FIRST_RUN = true

/** Holds a generic shopping-list scan's resolved result plus its ranked candidate entries
 *  while the "Did you mean?" dialog is up, so a tapped suggestion (or "None of these") can
 *  proceed to Add/Edit with the same data the scanner already resolved. */
private data class PendingShoppingListMatch(
    val barcode: String?,
    val name: String?,
    val brand: String?,
    val imageUrl: String?,
    val expiryDate: LocalDate?,
    val category: String?,
    val suggestedExpiry: ShelfLifeSuggestion?,
    val candidates: List<ShoppingListEntry>
)

private fun confirmationMessage(context: Context, confirmation: HomeConfirmation): String =
    when (confirmation) {
        is HomeConfirmation.Saved -> context.getString(
            R.string.item_saved_snackbar,
            confirmation.name,
            storageLocationLabel(context.resources, confirmation.location)
        )
        is HomeConfirmation.BatchAdded -> context.resources.getQuantityString(
            R.plurals.batch_added_snackbar,
            confirmation.count,
            confirmation.count
        )
        is HomeConfirmation.OneMoreAdded -> context.getString(
            R.string.duplicate_added_snackbar,
            confirmation.name,
            confirmation.quantity
        )
    }

/**
 * The app's whole Compose UI: theme, screen switching, predictive back, the shared bottom-nav
 * chrome, and the snackbar host every screen reports through.
 *
 * [currentScreenState] is owned by MainActivity rather than `remember`ed here so an incoming
 * intent (widget tap, launcher shortcut) can navigate even while the activity is running.
 */
@Composable
fun FoodTrackerRoot(
    stateHolder: PantryStateHolder,
    recipeStateHolder: RecipeStateHolder,
    /** The rating prompt's hooks; null in previews and tests, where nothing is reported. */
    reviewPrompter: ReviewPrompter? = null,
    currentScreenState: MutableState<LarderRoute>,
    /** Debug demo launches only: the own-recipe editor's starting draft. */
    ownRecipeDemo: com.foodtracker.android.ui.screens.OwnRecipeDemo? = null,
    /** Where to buy it and ordering online; null in previews and tests (no Shopping card). */
    groceryStateHolder: com.foodtracker.grocery.GroceryStateHolder? = null,
    /** Where a link from outside waits for a form with unsaved changes; see [HeldLink]. */
    heldLink: HeldLink = remember { HeldLink() }
) {
    val context = LocalContext.current
    // Collect only the slices this root scope actually reads, rather than the whole
    // PantryUiState. Reading the whole object here meant any change to any field —
    // a scan message, isLookingUpBarcode, the item list — invalidated the entire
    // content tree, including every screen below. Each screen already collects the
    // state it needs for itself.
    val settings by remember(stateHolder) {
        stateHolder.uiState.map { it.settings }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(stateHolder.uiState.value.settings)

    // The shopping list's names, for a recipe's "Add to shopping list" (already on the list or not).
    val shoppingListNames by remember(stateHolder) {
        stateHolder.uiState.map { state -> state.shoppingList.map { it.productName } }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(stateHolder.uiState.value.shoppingList.map { it.productName })

    // The staples not out, every name they answer to: left out of a recipe's "Add to shopping list".
    val stapleKeys by remember(stateHolder) {
        stateHolder.uiState.map { state ->
            currentStapleKeys(stapleRows(state.staples, state.shoppingList.map { it.productName }, "en"))
        }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(emptySet())

    val staples by remember(stateHolder) {
        stateHolder.uiState.map { it.staples }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(stateHolder.uiState.value.staples)

    val stapleCount by remember(stateHolder) {
        stateHolder.uiState.map { it.staples.size }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(stateHolder.uiState.value.staples.size)

    val shoppingListCount by remember(stateHolder) {
        stateHolder.uiState.map { it.shoppingList.size }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(stateHolder.uiState.value.shoppingList.size)

    // The Shopping card: what the paid route last heard about the catalog, and the phone's region.
    val groceryAccess by remember(groceryStateHolder) {
        groceryStateHolder?.uiState?.map { it.access }?.distinctUntilChanged()
            ?: kotlinx.coroutines.flow.flowOf(com.foodtracker.grocery.GroceryAccess())
    }.collectAsStateWithLifecycle(com.foodtracker.grocery.GroceryAccess())
    val deviceRegion = remember { java.util.Locale.getDefault().country }
    val groceryCard = groceryStateHolder?.let {
        com.foodtracker.grocery.groceryCardOf(settings, deviceRegion, groceryAccess, listIsEmpty = shoppingListCount == 0)
    }

    // The Recipe tab's badge: the same count as the Saved recipes button's in the Recipe header.
    val newRecipes by remember(recipeStateHolder) {
        recipeStateHolder.uiState.map { it.unreadCount }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(recipeStateHolder.uiState.value.unreadCount)
    val importHasPhotos by remember(recipeStateHolder) {
        recipeStateHolder.uiState.map { it.importTray.photos.isNotEmpty() }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(recipeStateHolder.uiState.value.importTray.photos.isNotEmpty())

    val homeConfirmation by remember(stateHolder) {
        stateHolder.uiState.map { it.homeConfirmation }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(stateHolder.uiState.value.homeConfirmation)

    val needsOnboarding by remember(stateHolder) {
        stateHolder.uiState.map { it.needsOnboarding }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(stateHolder.uiState.value.needsOnboarding)

    // Settled once the pantry has loaded, since items in it mean onboarding is skipped.
    val onboardingUndecided by remember(stateHolder) {
        stateHolder.uiState.map { it.isLoading && !it.settings.onboardingCompleted }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(stateHolder.uiState.value.run { isLoading && !settings.onboardingCompleted })

    val darkTheme = when (settings.theme) {
        AppTheme.SYSTEM -> isSystemInDarkTheme()
        AppTheme.LIGHT -> false
        AppTheme.DARK -> true
    }

    LarderTheme(darkTheme = darkTheme) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            var currentScreen by currentScreenState
            val currentTab = currentScreen.tab
            val shellChrome = remember { ShellChrome() }
            // Hoisted above the Dashboard so it survives navigating away to Add/Edit
            // and back — the Dashboard composable itself is torn down and rebuilt by
            // the `when` below, which would otherwise reset scroll position on return.
            val dashboardListState = rememberLazyListState()
            // Keeps a screen where it was (its scroll, a search, the section open when expanded) while
            // one opened from it is showing; see KeptScreens.kt.
            val screenStates = rememberSaveableStateHolder()
            // Set when the scanner was launched from a specific shopping list row,
            // so a product-not-found result can still prefill the name/category the
            // user already typed there, instead of leaving Add/Edit blank.
            var scanningShoppingListEntry by remember { mutableStateOf<ShoppingListEntry?>(null) }
            // Set when the scanner was launched from the shopping list's own "scan to
            // add" action (rather than an existing row, or the dashboard's scan button):
            // a successful lookup is added straight to the shopping list instead of
            // proceeding to Add/Edit, since there's no pantry item to fill in yet.
            var isScanningForNewShoppingListEntry by remember { mutableStateOf(false) }
            // Screen to return to when the scanner/Add-Edit flow is backed out of or
            // completed — SCANNER and ADD_EDIT are reachable from both the Dashboard
            // and the Shopping List screen, so a hardcoded Dashboard destination would
            // strand a shopping-list-originated scan on the wrong screen.
            var scanReturnScreen by rememberSaveable(stateSaver = ReturnScreenSaver) { mutableStateOf<LarderRoute>(LarderRoute.Home) }
            // Which opening of the add/edit form this is. Its saved fields are kept under this
            // number, so a form restored with the activity finds its own, and fields saved for a
            // form that didn't come back never turn up in the next one opened.
            var formOpening by rememberSaveable { mutableIntStateOf(0) }
            LaunchedEffect(currentScreen is LarderRoute.AddItem) {
                if (currentScreen !is LarderRoute.AddItem) formOpening++
            }
            // Holds a generic shopping-list scan's ranked candidates while the "Did you
            // mean?" dialog is up; non-null triggers that dialog as an overlay.
            var pendingShoppingListMatch by remember { mutableStateOf<PendingShoppingListMatch?>(null) }
            // The item whose product detail is showing, over whatever screen is underneath.
            var detailItemId by remember { mutableStateOf<String?>(null) }
            // The row picked for the right-hand pane on expanded Home. Separate from the sheet's
            // item, so leaving Home with a pane open doesn't pop a sheet up on the next tab.
            var homePaneItemId by remember { mutableStateOf<String?>(null) }
            var remindersCalloutDismissed by rememberSaveable { mutableStateOf(false) }
            // Where a recipe's page goes back to: the Recipes tab, the form or the wish screen.
            var recipeResultReturn by remember { mutableStateOf<LarderRoute>(LarderRoute.Recipe) }
            // Where Staples goes back to: Settings, or the Recipe form's (or wish screen's) staples line.
            var staplesReturn by remember { mutableStateOf<LarderRoute>(LarderRoute.Settings) }
            // Where the Recipe form goes back to: the Recipes tab, or "Describe what you want".
            var formReturn by remember { mutableStateOf<LarderRoute>(LarderRoute.Recipe) }
            // Where Recipe settings goes back to: whichever recipe screen opened it.
            var recipeSettingsReturn by remember { mutableStateOf<LarderRoute>(LarderRoute.Recipe) }
            // Where the own-recipe editor goes back to: the Recipes tab, or the page Edit was on.
            var ownRecipeReturn by remember { mutableStateOf<LarderRoute>(LarderRoute.Recipe) }
            val expanded = isExpanded()
            val openPrefilledItem: (ItemPrefill) -> Unit = { prefill ->
                currentScreen = LarderRoute.AddItem(AddItemMode.Prefilled(prefill))
            }

            // The rating prompt: onboarding blocks it for the session, and leaving a recipe that
            // was just written (for anything but its own dishes) is one of its moments.
            LaunchedEffect(currentScreen) {
                when (currentScreen) {
                    LarderRoute.Onboarding -> reviewPrompter?.onOnboardingShown()
                    is LarderRoute.RecipeResult, is LarderRoute.MenuDish -> Unit
                    else -> reviewPrompter?.onRecipeLeft()
                }
            }

            // The shopping list entry being filled in belongs to the scanner and form it was opened
            // for: whichever way those go (a widget or shortcut included), it goes with them, or the
            // next unrelated new item would take it off the list. The "Did you mean?" dialog still
            // needs the scan's result for the form it opens.
            LaunchedEffect(currentScreen) {
                val screen = currentScreen
                if (screen !is LarderRoute.Scanner && screen !is LarderRoute.AddItem && pendingShoppingListMatch == null) {
                    stateHolder.clearScanState()
                    scanningShoppingListEntry = null
                }
                // Only the entry's own form is opened with it: on the scanner it is left over from
                // a form that a shortcut has replaced.
                if (screen is LarderRoute.Scanner) scanningShoppingListEntry = null
            }

            LaunchedEffect(Unit) {
                com.foodtracker.android.notification.NotificationHelper.scheduleDigest(
                    context,
                    settings.notifications
                )
            }

            val navigateToDashboard: () -> Unit = {
                currentScreen = LarderRoute.Home
            }
            val navigateBackFromScanner: () -> Unit = {
                stateHolder.clearScanState()
                scanningShoppingListEntry = null
                isScanningForNewShoppingListEntry = false
                currentScreen = scanReturnScreen
            }

            val onNavigateToScanner: (CameraScanMode) -> Unit = { mode ->
                currentScreen = LarderRoute.Scanner(mode)
            }
            // Invoked from the global floating "scan" button, reachable from any of the
            // four bottom-nav tabs, so it returns to whichever tab it was opened from
            // rather than always landing back on the Dashboard.
            val onNavigateToScannerGlobal: (CameraScanMode) -> Unit = { mode ->
                scanReturnScreen = currentScreen
                scanningShoppingListEntry = null
                isScanningForNewShoppingListEntry = false
                onNavigateToScanner(mode)
            }
            val onScanNewShoppingListEntry: () -> Unit = {
                scanReturnScreen = LarderRoute.Shopping
                scanningShoppingListEntry = null
                isScanningForNewShoppingListEntry = true
                onNavigateToScanner(CameraScanMode.BARCODE)
            }
            // Tapping a shopping list row (rather than its scan icon) skips the camera
            // entirely and goes straight to Add/Edit prefilled from the entry, for items
            // bought without a barcode to scan (produce, bakery, etc). Marking the entry
            // via beginScanForShoppingListEntry means saveItem still removes it from the
            // shopping list, same as the scan-to-complete path does.
            val onAddShoppingListEntryManually: (ShoppingListEntry) -> Unit = { entry ->
                scanReturnScreen = LarderRoute.Shopping
                scanningShoppingListEntry = entry
                isScanningForNewShoppingListEntry = false
                stateHolder.beginScanForShoppingListEntry(entry.id)
                openPrefilledItem(
                    ItemPrefill(
                        barcode = entry.barcode,
                        name = entry.productName,
                        brand = null,
                        imageUrl = null,
                        expiryDate = null,
                        category = entry.category,
                        quantity = entry.quantity,
                        suggestion = null
                    )
                )
            }
            val onNavigateToAddEdit: (PantryItem?) -> Unit = { item ->
                scanReturnScreen = currentScreen
                currentScreen = LarderRoute.AddItem(
                    if (item == null) AddItemMode.New else AddItemMode.Edit(item.id)
                )
            }
            val navigate by rememberUpdatedState<(LarderRoute) -> Unit> { route ->
                when (route) {
                    is LarderRoute.ProductDetail -> {
                        if (expanded && currentScreen == LarderRoute.Home) {
                            homePaneItemId = route.itemId
                        } else {
                            detailItemId = route.itemId
                        }
                    }
                    is LarderRoute.Scanner -> onNavigateToScannerGlobal(route.mode)
                    is LarderRoute.AddItem -> {
                        scanReturnScreen = currentScreen
                        currentScreen = route
                    }
                    is LarderRoute.RecipeResult -> {
                        if (currentScreen !is LarderRoute.RecipeResult && currentScreen !is LarderRoute.MenuDish && currentScreen !is LarderRoute.OwnRecipe) {
                            // A recipe just read from photos goes back to the tab, not to the photos;
                            // to photos still there (not the ones it was read from), which another
                            // tap sends.
                            recipeResultReturn = when (currentScreen) {
                                LarderRoute.RecipeImportCamera, LarderRoute.RecipeImport, LarderRoute.RecipeImportCheck ->
                                    if (recipeStateHolder.uiState.value.importTray.photos.isNotEmpty()) LarderRoute.RecipeImport else LarderRoute.Recipe
                                else -> currentScreen
                            }
                        }
                        currentScreen = route
                    }
                    LarderRoute.Staples -> {
                        staplesReturn = if (currentScreen == LarderRoute.RecipeForm || currentScreen == LarderRoute.RecipeWish) currentScreen else LarderRoute.Settings
                        currentScreen = route
                    }
                    LarderRoute.RecipeForm -> {
                        formReturn = if (currentScreen == LarderRoute.RecipeWish) LarderRoute.RecipeWish else LarderRoute.Recipe
                        currentScreen = route
                    }
                    LarderRoute.RecipeSettings -> {
                        if (currentScreen != LarderRoute.TasteProfile) {
                            recipeSettingsReturn = when (currentScreen) {
                                LarderRoute.RecipeForm, LarderRoute.RecipeWish -> currentScreen
                                else -> LarderRoute.Recipe
                            }
                        }
                        currentScreen = route
                    }
                    is LarderRoute.OwnRecipe -> {
                        ownRecipeReturn = when (currentScreen) {
                            is LarderRoute.RecipeResult -> currentScreen
                            // From an import's "Write it down": back to its photos.
                            LarderRoute.RecipeImport, LarderRoute.RecipeImportCheck -> LarderRoute.RecipeImport
                            else -> LarderRoute.Recipe
                        }
                        currentScreen = route
                    }
                    LarderRoute.Recipe -> {
                        // Asked for by name (the snackbar for a recipe that is ready), not Back:
                        // from its top, where the new recipe is.
                        if (currentScreen != route) screenStates.removeState(route.toString())
                        currentScreen = route
                    }
                    else -> currentScreen = route
                }
            }
            val navigator = remember { LarderNavigator { navigate(it) } }
            // Snackbar offering to reverse a removal — a full delete, a "-" tap that
            // used up the last unit, or checking a shopping list entry off — since all
            // of these are otherwise a single tap that's easy to trigger by mistake.
            // Takes the removed thing's display name plus an undo action rather than
            // the item itself, so it works for both pantry items and shopping list
            // entries.
            val snackbarHostState = remember { SnackbarHostState() }
            val snackbarScope = rememberCoroutineScope()
            val larderSnackbars = remember(snackbarHostState, snackbarScope) {
                LarderSnackbars { message, actionLabel, onAction ->
                    snackbarScope.launch {
                        // A second removal shouldn't queue behind the first one's long Undo.
                        snackbarHostState.currentSnackbarData?.dismiss()
                        val result = snackbarHostState.showSnackbar(
                            message = message,
                            actionLabel = actionLabel,
                            duration = if (actionLabel != null) SnackbarDuration.Long else SnackbarDuration.Short
                        )
                        if (result == SnackbarResult.ActionPerformed) onAction?.invoke()
                    }
                }
            }
            // Shown wherever the person lands, once they're back on a tab. Launched on the
            // snackbar scope because consuming it ends this effect.
            LaunchedEffect(homeConfirmation, currentTab != null) {
                val confirmation = homeConfirmation
                if (confirmation != null && currentTab != null) {
                    stateHolder.consumeHomeConfirmation()
                    snackbarScope.launch {
                        snackbarHostState.showSnackbar(confirmationMessage(context, confirmation))
                    }
                }
            }
            var routedToOnboarding by remember { mutableStateOf(false) }
            LaunchedEffect(needsOnboarding) {
                if (SHOW_ONBOARDING_ON_FIRST_RUN && needsOnboarding) {
                    currentScreen = LarderRoute.Onboarding
                    routedToOnboarding = true
                }
            }
            val holdFirstScreen = SHOW_ONBOARDING_ON_FIRST_RUN &&
                holdsFirstScreen(onboardingUndecided, needsOnboarding, routedToOnboarding)
            // [addedToShoppingList] swaps the message to "added to shopping list" rather
            // than "removed" — the item still left the pantry, but calling that a
            // "removal" reads as if it just vanished, when it's actually sitting on the
            // shopping list now.
            val showUndoRemovalSnackbar: (String, Boolean, () -> Unit) -> Unit = { removedName, addedToShoppingList, onUndo ->
                // A second removal replaces the first message rather than queueing behind it
                // for ten seconds. The first one's Undo is lost, as on Home.
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarScope.launch {
                    val messageRes = if (addedToShoppingList) {
                        R.string.item_added_to_shopping_list_snackbar
                    } else {
                        R.string.item_removed_snackbar
                    }
                    val result = snackbarHostState.showSnackbar(
                        message = context.getString(messageRes, removedName),
                        actionLabel = context.getString(R.string.undo_action),
                        duration = SnackbarDuration.Long
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        onUndo()
                    }
                }
            }
            // An import has three distinct outcomes worth telling apart: some entries
            // were added, the list was understood but everything on it was already
            // here, or nothing parseable was found at all. Collapsing the last two into
            // one message would leave the user unsure whether the import even worked.
            val showImportResultSnackbar: (Int, Int) -> Unit = { added, found ->
                snackbarScope.launch {
                    val message = when {
                        added > 0 -> context.resources.getQuantityString(
                            R.plurals.shopping_list_import_added, added, added
                        )
                        found > 0 -> context.getString(R.string.shopping_list_import_all_present)
                        else -> context.getString(R.string.shopping_list_import_nothing)
                    }
                    snackbarHostState.showSnackbar(message = message, duration = SnackbarDuration.Short)
                }
            }
            // Backup file I/O. Kept here rather than in SettingsScreen because it needs a
            // ContentResolver and a coroutine scope, and because the result has to reach
            // the same snackbar host everything else reports through.
            val onExportBackup: (android.net.Uri, (Boolean) -> Unit) -> Unit = { uri, onResult ->
                stateHolder.exportBackup { json, _ ->
                    snackbarScope.launch(Dispatchers.IO) {
                        val ok = try {
                            context.contentResolver.openOutputStream(uri)?.use { stream ->
                                stream.write(json.toByteArray())
                            } != null
                        } catch (_: Exception) {
                            false
                        }
                        withContext(Dispatchers.Main) { onResult(ok) }
                    }
                }
            }
            val onImportBackup: (android.net.Uri, RestoreMode) -> Unit = { uri, mode ->
                snackbarScope.launch {
                    val raw = withContext(Dispatchers.IO) {
                        try {
                            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        } catch (_: Exception) {
                            null
                        }
                    }
                    if (raw == null) {
                        snackbarHostState.showSnackbar(context.getString(R.string.backup_import_malformed))
                        return@launch
                    }
                    val (result, summary) = restoreBackupWithReminders(
                        context.applicationContext,
                        stateHolder,
                        org.koin.java.KoinJavaComponent.get(com.foodtracker.repository.PantryRepository::class.java),
                        raw,
                        mode
                    )
                    if (result is BackupReadResult.NotRestored) {
                        android.util.Log.w("Backup", "Restore failed", result.cause)
                    }
                    snackbarHostState.showSnackbar(backupImportMessage(context, result, summary))
                }
            }

            // A recipe's "Add to shopping list": the ordinary add path, then how many, with the way to the list.
            val recipeShopping = RecipeShoppingActions(shoppingListNames, stapleKeys) { names ->
                stateHolder.addShoppingListEntries(names) { added ->
                    snackbarScope.launch {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        val message = if (added > 0) {
                            context.resources.getQuantityString(R.plurals.recipe_shopping_added, added, added)
                        } else {
                            context.getString(R.string.recipe_shopping_nothing_added)
                        }
                        val result = snackbarHostState.showSnackbar(
                            message = message,
                            actionLabel = context.getString(R.string.nav_label_shopping_list),
                            duration = SnackbarDuration.Short
                        )
                        if (result == SnackbarResult.ActionPerformed) currentScreen = LarderRoute.Shopping
                    }
                }
            }

            val onBatchCommitted: (Int) -> Unit = { currentScreen = scanReturnScreen }
            val onDuplicateMerged: (PantryItem) -> Unit = { updated ->
                // The item's date hasn't changed, but its reminder was scheduled from a
                // state that no longer exists; rescheduling keeps it consistent with
                // every other write path.
                com.foodtracker.android.notification.NotificationHelper.scheduleNotification(context, updated)
                scanningShoppingListEntry = null
                currentScreen = scanReturnScreen
            }

            val onShoppingListPayloadScanned: (String) -> Unit = { payload ->
                stateHolder.importShoppingList(payload, showImportResultSnackbar)
                currentScreen = scanReturnScreen
            }

            // Every Undo below that puts an item back sets only the reminder still to come: one whose
            // time has gone was shown before the item was removed.
            val onDeleteItemHandler: (String) -> Unit = { id ->
                stateHolder.deleteItem(id) { removedItem ->
                    com.foodtracker.android.notification.NotificationHelper.cancelNotification(context, removedItem.id)
                    showUndoRemovalSnackbar(removedItem.name, false) {
                        stateHolder.restoreItem(removedItem)
                        com.foodtracker.android.notification.NotificationHelper.scheduleNotification(context, removedItem, fireIfPast = false)
                    }
                }
            }
            // Several items go with one Undo, however many were selected.
            val onDeleteItemsHandler: (Set<String>) -> Unit = { ids ->
                stateHolder.deleteItems(ids) { removed ->
                    removed.forEach {
                        com.foodtracker.android.notification.NotificationHelper.cancelNotification(context, it.id)
                    }
                    snackbarScope.launch {
                        val result = snackbarHostState.showSnackbar(
                            message = context.resources.getQuantityString(
                                R.plurals.items_deleted_snackbar, removed.size, removed.size
                            ),
                            actionLabel = context.getString(R.string.undo_action),
                            duration = SnackbarDuration.Long
                        )
                        if (result == SnackbarResult.ActionPerformed) {
                            stateHolder.restoreItems(removed)
                            removed.forEach {
                                com.foodtracker.android.notification.NotificationHelper.scheduleNotification(context, it, fireIfPast = false)
                            }
                        }
                    }
                }
            }
            val onDecrementQuantityHandler: (String) -> Unit = { id ->
                stateHolder.decrementQuantity(id) { removedItem, addedToShoppingList ->
                    com.foodtracker.android.notification.NotificationHelper.cancelNotification(context, removedItem.id)
                    showUndoRemovalSnackbar(removedItem.name, addedToShoppingList) {
                        stateHolder.restoreItem(removedItem, removedFromShoppingList = addedToShoppingList)
                        com.foodtracker.android.notification.NotificationHelper.scheduleNotification(context, removedItem, fireIfPast = false)
                    }
                }
            }
            // "Use one", from a row, the product detail or the scanner: the last unit goes through
            // the same removal (essential items land on the shopping list, with an undo), and any
            // other unit gets its own undo, since a count changing is easy to miss.
            val onUseOneHandler: (PantryItem) -> Unit = { item ->
                // Used before its date: one of the rating prompt's moments, from the third on.
                reviewPrompter?.onUsedOne(item.daysRemaining(stateHolder.uiState.value.today))
                if (item.quantity <= 1) {
                    // Same removal as the stepper's minus, but this was a use, so it says "used".
                    stateHolder.decrementQuantity(item.id) { removedItem, addedToShoppingList ->
                        com.foodtracker.android.notification.NotificationHelper.cancelNotification(context, removedItem.id)
                        val messageRes = if (addedToShoppingList) {
                            R.string.item_added_to_shopping_list_snackbar
                        } else {
                            R.string.item_used_snackbar
                        }
                        larderSnackbars.show(
                            context.getString(messageRes, removedItem.name),
                            context.getString(R.string.undo_action)
                        ) {
                            stateHolder.restoreItem(removedItem, removedFromShoppingList = addedToShoppingList)
                            com.foodtracker.android.notification.NotificationHelper.scheduleNotification(context, removedItem, fireIfPast = false)
                        }
                    }
                } else {
                    stateHolder.decrementQuantity(item.id)
                    larderSnackbars.show(
                        context.getString(R.string.home_used_one_snackbar, item.name, item.quantity - 1),
                        context.getString(R.string.undo_action)
                    ) { stateHolder.incrementQuantity(item.id) }
                }
            }
            val onMoveToShoppingListHandler: (String) -> Unit = { id ->
                stateHolder.moveToShoppingList(id) { removedItem, addedToShoppingList ->
                    com.foodtracker.android.notification.NotificationHelper.cancelNotification(context, removedItem.id)
                    showUndoRemovalSnackbar(removedItem.name, addedToShoppingList) {
                        stateHolder.restoreItem(removedItem, removedFromShoppingList = addedToShoppingList)
                        com.foodtracker.android.notification.NotificationHelper.scheduleNotification(context, removedItem, fireIfPast = false)
                    }
                }
            }
            // Home's multi-select and the digest's Recipe ideas: the Recipe form with those ticked,
            // over the Recipes tab.
            val openRecipeWith: (Set<String>) -> Unit = { ids ->
                recipeStateHolder.selectItems(ids)
                formReturn = LarderRoute.Recipe
                currentScreen = LarderRoute.RecipeForm
            }
            val onDeleteSavedRecipe: (String) -> Unit = { id ->
                recipeStateHolder.deleteSaved(id) { removed ->
                    larderSnackbars.show(
                        context.getString(R.string.recipe_deleted),
                        context.getString(R.string.undo_action)
                    ) { recipeStateHolder.restoreSaved(removed) }
                }
            }
            // Saved recipes' multi-select: one Undo for all of them, as single delete has one.
            val onDeleteSavedRecipes: (Set<String>) -> Unit = { ids ->
                recipeStateHolder.deleteSaved(ids) { removed ->
                    larderSnackbars.show(
                        context.resources.getQuantityString(R.plurals.recipe_saved_deleted_count, removed.size, removed.size),
                        context.getString(R.string.undo_action)
                    ) { recipeStateHolder.restoreSaved(removed) }
                }
            }
            val productDetailActions = ProductDetailActions(
                onUseOne = onUseOneHandler,
                onEdit = { onNavigateToAddEdit(it) },
                onMoveToShoppingList = onMoveToShoppingListHandler,
                onDelete = onDeleteItemHandler
            )
            // In Home's pane, acting on the product shown picks it, so when the action removes it
            // the pane goes blank even if it was only there as the first row.
            val paneActions = ProductDetailActions(
                onUseOne = { homePaneItemId = it.id; productDetailActions.onUseOne(it) },
                onEdit = { homePaneItemId = it.id; productDetailActions.onEdit(it) },
                onMoveToShoppingList = { homePaneItemId = it; productDetailActions.onMoveToShoppingList(it) },
                onDelete = { homePaneItemId = it; productDetailActions.onDelete(it) }
            )
            val onCheckOffShoppingListEntryHandler: (String) -> Unit = { id ->
                stateHolder.deleteShoppingListEntry(id) { removedEntry ->
                    showUndoRemovalSnackbar(removedEntry.productName, false) {
                        stateHolder.restoreShoppingListEntry(removedEntry)
                    }
                }
            }
            val onDecrementShoppingListQuantityHandler: (String) -> Unit = { id ->
                stateHolder.decrementShoppingListQuantity(id) { removedEntry ->
                    showUndoRemovalSnackbar(removedEntry.productName, false) {
                        stateHolder.restoreShoppingListEntry(removedEntry)
                    }
                }
            }

            // System Back from the current screen when no screen handles it itself; see
            // PredictiveBackContent, which previews larderBackTarget's screen during the swipe.
            val backFrom: (LarderRoute) -> LarderRoute? = {
                larderBackTarget(it, scanReturnScreen, recipeResultReturn, staplesReturn, formReturn, recipeSettingsReturn, ownRecipeReturn, importHasPhotos)
            }
            val backTarget = backFrom(currentScreen)
            screenStates.ForgetLeftScreens(currentScreen, backFrom)
            // A half-written note lasts as long as its recipe's page, also under the recipe's editor.
            val closeLeftNote = {
                val kept = currentScreen is LarderRoute.RecipeResult ||
                    (currentScreen is LarderRoute.OwnRecipe && ownRecipeReturn is LarderRoute.RecipeResult)
                if (!kept) heldLink.formClosed(HeldLink.Form.RecipeNote)
            }
            LaunchedEffect(currentScreen) { closeLeftNote() }
            val onSystemBack: () -> Unit = {
                when (val screen = currentScreen) {
                    is LarderRoute.Scanner -> navigateBackFromScanner()
                    is LarderRoute.AddItem -> {
                        stateHolder.clearScanState()
                        scanningShoppingListEntry = null
                        currentScreen = scanReturnScreen
                    }
                    // The quiz handles Back itself once its steps are up; before that it closes.
                    LarderRoute.TasteProfile -> {
                        recipeStateHolder.closeTasteQuiz()
                        currentScreen = LarderRoute.RecipeSettings
                    }
                    else -> backFrom(screen)?.let { currentScreen = it }
                }
            }

            // Measured rather than assumed, because both grow with font scale. Read from the
            // composables themselves, so no surrounding padding is folded into the numbers.
            val density = LocalDensity.current
            var pillHeightPx by remember { mutableIntStateOf(0) }
            var scanHeightPx by remember { mutableIntStateOf(0) }
            val scanVisible = currentTab == LarderTab.Home && !shellChrome.scanHidden
            // The shopping list's grocery button (Where to buy it, Order online) sits where Scan does,
            // only while there is a Shopping card's worth of options; otherwise no button at all.
            val groceryFabVisible = currentTab == LarderTab.Shopping && groceryCard != null && !shellChrome.scanHidden
            val navBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val clearance = shellClearance(
                bottomInset = navBarInset,
                pillHeight = if (shellChrome.navHidden) 0.dp else with(density) { pillHeightPx.toDp() },
                scanHeight = if (scanVisible || groceryFabVisible) with(density) { scanHeightPx.toDp() } else 0.dp,
                expanded = expanded
            )

            CompositionLocalProvider(
                LocalLarderNavigator provides navigator,
                LocalLarderSnackbars provides larderSnackbars,
                LocalReviewPrompter provides reviewPrompter
            ) {
            Box(modifier = Modifier.fillMaxSize()) {
                    if (holdFirstScreen) {
                        // Blank; see holdsFirstScreen.
                    } else {
                        // Every screen, tab or pushed, in one place, so a back swipe can show the
                        // real screen it goes to underneath the one being swiped away.
                        PredictiveBackContent(
                            current = currentScreen,
                            backTarget = backTarget,
                            onBack = onSystemBack,
                            modifier = Modifier.fillMaxSize(),
                            // A screen's saved state is found again by this key, also in a new
                            // process, where a route's hash can differ but its text doesn't.
                            contentKey = { it.toString() },
                            transitionSpec = {
                                // A short cross-fade between tabs; to or from a pushed screen, a cut.
                                if (initialState.tab != null && targetState.tab != null) {
                                    fadeIn(tween(220)) togetherWith fadeOut(tween(150))
                                } else {
                                    EnterTransition.None togetherWith ExitTransition.None
                                }
                            }
                        ) { screen ->
                            // The floating pill and Scan overlay full-size, edge-to-edge tab content
                            // rather than reserving layout space like a Scaffold's bars, so lists
                            // scroll underneath them. Each tab keeps its last row reachable with the
                            // bottom padding it gets from shellClearance.
                            val chrome = if (screen.tab != null) shellChrome else LocalShellChrome.current
                            CompositionLocalProvider(LocalShellChrome provides chrome) {
                            screenStates.KeptScreen(screen) {
                            when (val route = screen) {
                                LarderRoute.Home -> {
                                    PantryDashboardScreen(
                                        stateHolder = stateHolder,
                                        onUseOne = onUseOneHandler,
                                        onDeleteItem = onDeleteItemHandler,
                                        onDeleteItems = onDeleteItemsHandler,
                                        onMoveToShoppingList = onMoveToShoppingListHandler,
                                        listState = dashboardListState,
                                        bottomOverlayClearance = clearance.content,
                                        pickedItemId = homePaneItemId,
                                        remindersCalloutDismissed = remindersCalloutDismissed,
                                        onDismissRemindersCallout = { remindersCalloutDismissed = true },
                                        detailPane = { itemId ->
                                            ProductDetailPane(
                                                stateHolder = stateHolder,
                                                itemId = itemId,
                                                actions = paneActions,
                                                bottomClearance = clearance.content
                                            )
                                        },
                                        onRecipeIdeas = openRecipeWith
                                    )
                                }
                                LarderRoute.Recipe -> {
                                    RecipesScreen(
                                        stateHolder = recipeStateHolder,
                                        bottomOverlayClearance = clearance.content,
                                        onDelete = onDeleteSavedRecipe,
                                        onDeleteSelected = onDeleteSavedRecipes
                                    )
                                }
                                // Pushed from the Recipes tab: no pill, so only the system bar to clear.
                                LarderRoute.RecipeForm -> {
                                    RecipeScreen(
                                        stateHolder = recipeStateHolder,
                                        bottomOverlayClearance = navBarInset + LarderSpace.s4,
                                        onBack = { currentScreen = formReturn }
                                    )
                                }
                                LarderRoute.RecipeWish -> {
                                    RecipeWishScreen(
                                        stateHolder = recipeStateHolder,
                                        bottomClearance = navBarInset + LarderSpace.s4,
                                        onBack = { currentScreen = LarderRoute.Recipe }
                                    )
                                }
                                LarderRoute.RecipeImportCamera -> {
                                    RecipeImportCameraScreen(
                                        stateHolder = recipeStateHolder,
                                        onClose = onSystemBack,
                                        onNext = { currentScreen = LarderRoute.RecipeImport }
                                    )
                                }
                                LarderRoute.RecipeImport -> {
                                    RecipeImportScreen(
                                        stateHolder = recipeStateHolder,
                                        bottomClearance = navBarInset + LarderSpace.s4,
                                        onBack = onSystemBack,
                                        onAddPhotos = { currentScreen = LarderRoute.RecipeImportCamera },
                                        onDeviceRead = { currentScreen = LarderRoute.RecipeImportCheck },
                                        onWriteOwn = { navigate(LarderRoute.OwnRecipe(prefill = recipeStateHolder.importTextForOwnRecipe().ifEmpty { null })) }
                                    )
                                }
                                LarderRoute.RecipeImportCheck -> {
                                    RecipeImportCheckScreen(
                                        stateHolder = recipeStateHolder,
                                        bottomClearance = navBarInset + LarderSpace.s4,
                                        onBack = { currentScreen = LarderRoute.RecipeImport },
                                        onSaved = { id ->
                                            recipeResultReturn = LarderRoute.Recipe
                                            currentScreen = LarderRoute.RecipeResult(id, justWritten = true)
                                        },
                                        onServerRead = { currentScreen = LarderRoute.RecipeImport },
                                        onWriteOwn = { text -> navigate(LarderRoute.OwnRecipe(prefill = text.ifEmpty { null })) },
                                        onEdit = { text -> navigate(LarderRoute.OwnRecipe(prefill = text)) }
                                    )
                                }
                                is LarderRoute.OwnRecipe -> {
                                    // A link waits for the note on the page underneath, not for this
                                    // editor: back to that page, which asks.
                                    LaunchedEffect(heldLink.isWaiting) {
                                        if (heldLink.isWaiting && !heldLink.hasChanges(HeldLink.Form.OwnRecipe)) currentScreen = ownRecipeReturn
                                    }
                                    OwnRecipeScreen(
                                        stateHolder = recipeStateHolder,
                                        savedId = route.savedId,
                                        prefill = route.prefill,
                                        bottomClearance = navBarInset + LarderSpace.s4,
                                        onBack = { currentScreen = ownRecipeReturn },
                                        onSaved = { id ->
                                            // A new one opens on its own page, over the Recipes tab;
                                            // an edited one goes back to its page as it was.
                                            if (route.savedId == null) recipeResultReturn = LarderRoute.Recipe
                                            // Written down from an import's photos: they are done with.
                                            if (ownRecipeReturn == LarderRoute.RecipeImport) recipeStateHolder.clearImport()
                                            currentScreen = LarderRoute.RecipeResult(id)
                                        },
                                        demoDraft = ownRecipeDemo?.draft,
                                        demoReview = ownRecipeDemo?.review == true,
                                        heldLink = heldLink
                                    )
                                }
                                LarderRoute.Shopping -> {
                                    ShoppingListScreen(
                                        stateHolder = stateHolder,
                                        onScanNewEntry = onScanNewShoppingListEntry,
                                        onAddEntryManually = onAddShoppingListEntryManually,
                                        onCheckOffEntry = onCheckOffShoppingListEntryHandler,
                                        onDecrementEntry = onDecrementShoppingListQuantityHandler,
                                        onImportComplete = showImportResultSnackbar,
                                        bottomOverlayClearance = clearance.content
                                    )
                                }
                                LarderRoute.GroceryWhere -> {
                                    if (groceryStateHolder != null) {
                                        com.foodtracker.android.ui.screens.GroceryWhereScreen(
                                            holder = groceryStateHolder,
                                            onBack = { currentScreen = LarderRoute.Shopping }
                                        )
                                    }
                                }
                                LarderRoute.Settings -> {
                                    SettingsScreen(
                                        settings = settings,
                                        onSave = { newSettings ->
                                            val notificationsChanged = newSettings.notifications != settings.notifications
                                            stateHolder.updateSettings(newSettings)
                                            if (notificationsChanged) {
                                                com.foodtracker.android.notification.NotificationHelper.rescheduleAll(
                                                    context,
                                                    stateHolder.uiState.value.items
                                                )
                                                com.foodtracker.android.notification.NotificationHelper.scheduleDigest(
                                                    context,
                                                    newSettings.notifications
                                                )
                                            }
                                        },
                                        onClearAllData = {
                                            stateHolder.uiState.value.items.forEach { item ->
                                                com.foodtracker.android.notification.NotificationHelper.cancelNotification(context, item.id)
                                            }
                                            stateHolder.clearAllData()
                                            recipeStateHolder.clearAll()
                                            currentScreen = LarderRoute.Home
                                        },
                                        onManageCategories = { currentScreen = LarderRoute.Categories },
                                        onManageStaples = {
                                            staplesReturn = LarderRoute.Settings
                                            currentScreen = LarderRoute.Staples
                                        },
                                        stapleCount = stapleCount,
                                        onOpenHelp = { currentScreen = LarderRoute.Help },
                                        groceryAccess = groceryAccess,
                                        deviceRegion = deviceRegion,
                                        onExportBackup = onExportBackup,
                                        pantryItemCount = { stateHolder.uiState.value.items.size },
                                        onImportBackup = onImportBackup,
                                        backupFileName = BackupSerializer.suggestedFileName(
                                            DateUtils.today().toString()
                                        ),
                                        bottomOverlayClearance = clearance.content
                                    )
                                }
                                is LarderRoute.Scanner -> {
                                    ScannerScreen(
                                        stateHolder = stateHolder,
                                        initialMode = route.mode,
                                        onNavigateBack = navigateBackFromScanner,
                                        onShoppingListScanned = onShoppingListPayloadScanned,
                                        onBatchCommitted = onBatchCommitted,
                                        // Not while the scan is filling in a shopping list entry:
                                        // that scan is about buying the product, not using it.
                                        onUseOne = if (isScanningForNewShoppingListEntry || scanningShoppingListEntry != null) {
                                            null
                                        } else {
                                            { item ->
                                                onUseOneHandler(item)
                                                navigateBackFromScanner()
                                            }
                                        },
                                        onProceedToAddItem = { barcode, name, brand, imageUrl, expiryDate, category, suggestedExpiry ->
                                            if (isScanningForNewShoppingListEntry) {
                                                isScanningForNewShoppingListEntry = false
                                                // Read from the flow rather than composition state: this runs
                                                // in a callback, so there is no reason to make the root scope
                                                // a reader of the whole shopping list.
                                                when (val result = ShoppingListMatcher.match(name, barcode, stateHolder.uiState.value.shoppingList)) {
                                                    is ShoppingListMatchResult.ExactBarcodeMatch -> {
                                                        stateHolder.beginScanForShoppingListEntry(result.entry.id)
                                                        openPrefilledItem(
                                                            ItemPrefill(
                                                                barcode = barcode,
                                                                name = name ?: result.entry.productName,
                                                                brand = brand,
                                                                imageUrl = imageUrl,
                                                                expiryDate = expiryDate,
                                                                category = category ?: result.entry.category,
                                                                quantity = result.entry.quantity,
                                                                suggestion = suggestedExpiry
                                                            )
                                                        )
                                                    }
                                                    is ShoppingListMatchResult.Suggestions -> {
                                                        pendingShoppingListMatch = PendingShoppingListMatch(
                                                            barcode = barcode,
                                                            name = name,
                                                            brand = brand,
                                                            imageUrl = imageUrl,
                                                            expiryDate = expiryDate,
                                                            category = category,
                                                            suggestedExpiry = suggestedExpiry,
                                                            candidates = result.candidates
                                                        )
                                                        currentScreen = scanReturnScreen
                                                    }
                                                    ShoppingListMatchResult.NoMatch -> {
                                                        openPrefilledItem(
                                                            ItemPrefill(
                                                                barcode = barcode,
                                                                name = name,
                                                                brand = brand,
                                                                imageUrl = imageUrl,
                                                                expiryDate = expiryDate,
                                                                category = category,
                                                                suggestion = suggestedExpiry
                                                            )
                                                        )
                                                    }
                                                }
                                            } else {
                                                val fallbackEntry = scanningShoppingListEntry
                                                openPrefilledItem(
                                                    ItemPrefill(
                                                        barcode = barcode,
                                                        name = name ?: fallbackEntry?.productName,
                                                        brand = brand,
                                                        imageUrl = imageUrl,
                                                        expiryDate = expiryDate,
                                                        category = category ?: fallbackEntry?.category,
                                                        quantity = fallbackEntry?.quantity ?: 1,
                                                        suggestion = suggestedExpiry
                                                    )
                                                )
                                            }
                                        }
                                    )
                                }

                                is LarderRoute.AddItem -> {
                                    val prefill = (route.mode as? AddItemMode.Prefilled)?.prefill
                                    val editingId = (route.mode as? AddItemMode.Edit)?.itemId
                                    // Restored in a new process, the form is there before the pantry is.
                                    val pantryLoading by remember(stateHolder) {
                                        stateHolder.uiState.map { it.isLoading }.distinctUntilChanged()
                                    }.collectAsStateWithLifecycle(stateHolder.uiState.value.isLoading)
                                    val editingItem = remember(editingId, pantryLoading) {
                                        stateHolder.uiState.value.items.find { it.id == editingId }
                                    }
                                    val opening = remember { formOpening }
                                    if (pantryLoading) {
                                        // Blank for a moment, like the first screen.
                                    } else if (editingId != null && editingItem == null) {
                                        // Gone from the pantry since: nothing to edit.
                                        LaunchedEffect(Unit) {
                                            currentScreen = LarderRoute.Home
                                            heldLink.formClosed(HeldLink.Form.Item)
                                        }
                                    } else {
                                        key(opening) {
                                            AddEditItemScreen(
                                                stateHolder = stateHolder,
                                                initialItem = editingItem,
                                                prefillBarcode = prefill?.barcode,
                                                prefillName = prefill?.name,
                                                prefillBrand = prefill?.brand,
                                                prefillImageUrl = prefill?.imageUrl,
                                                prefillExpiryDate = prefill?.expiryDate,
                                                prefillCategory = prefill?.category,
                                                prefillQuantity = prefill?.quantity ?: 1,
                                                prefillSuggestion = prefill?.suggestion,
                                                settings = settings,
                                                onNavigateBack = {
                                                    // Cancelling out of Add/Edit must clear any pending
                                                    // shopping-list-entry match (set by beginScanForShoppingListEntry
                                                    // when this screen was reached directly from a shopping
                                                    // list row, or via the scanner completing one) — otherwise
                                                    // it lingers and the next unrelated saveItem call deletes
                                                    // that entry as a side effect.
                                                    stateHolder.clearScanState()
                                                    scanningShoppingListEntry = null
                                                    currentScreen = scanReturnScreen
                                                },
                                                onSaveItem = { item ->
                                                    com.foodtracker.android.notification.NotificationHelper.scheduleNotification(context, item)
                                                    // The form shows the amount field: what it held is remembered.
                                                    stateHolder.saveItem(item, amountChosen = true)
                                                    scanningShoppingListEntry = null
                                                    currentScreen = scanReturnScreen
                                                },
                                                onDuplicateMerged = onDuplicateMerged,
                                                heldLink = heldLink
                                            )
                                        }
                                    }
                                }

                                LarderRoute.Categories -> {
                                    CategorySettingsScreen(
                                        stateHolder = stateHolder,
                                        onNavigateBack = { currentScreen = LarderRoute.Settings }
                                    )
                                }

                                LarderRoute.Help -> {
                                    HelpScreen(onBack = { currentScreen = LarderRoute.Settings })
                                }

                                LarderRoute.Staples -> {
                                    StaplesScreen(
                                        pantry = stateHolder,
                                        onBack = { currentScreen = staplesReturn }
                                    )
                                }

                                is LarderRoute.RecipeResult -> {
                                    // On its way out the page can still report its note once more.
                                    DisposableEffect(Unit) { onDispose { closeLeftNote() } }
                                    RecipeResultScreen(
                                        stateHolder = recipeStateHolder,
                                        savedId = route.savedId,
                                        onBack = { currentScreen = recipeResultReturn },
                                        onDelete = { id ->
                                            currentScreen = recipeResultReturn
                                            onDeleteSavedRecipe(id)
                                        },
                                        onOpenDish = { day, course -> currentScreen = LarderRoute.MenuDish(route.savedId, day, course, route.justWritten) },
                                        shopping = recipeShopping,
                                        onEditOwn = { id -> navigate(LarderRoute.OwnRecipe(id)) },
                                        justWritten = route.justWritten,
                                        heldLink = heldLink
                                    )
                                }

                                is LarderRoute.MenuDish -> {
                                    MenuDishScreen(
                                        stateHolder = recipeStateHolder,
                                        savedId = route.savedId,
                                        day = route.day,
                                        course = route.course,
                                        onBack = { currentScreen = LarderRoute.RecipeResult(route.savedId, route.justWritten) },
                                        shopping = recipeShopping,
                                        justWritten = route.justWritten
                                    )
                                }

                                LarderRoute.RecipeSettings -> {
                                    RecipeSettingsScreen(
                                        stateHolder = recipeStateHolder,
                                        onBack = { currentScreen = recipeSettingsReturn },
                                        onOpenTaste = { currentScreen = LarderRoute.TasteProfile }
                                    )
                                }

                                LarderRoute.TasteProfile -> {
                                    TasteProfileScreen(
                                        stateHolder = recipeStateHolder,
                                        onClose = { currentScreen = LarderRoute.RecipeSettings }
                                    )
                                }

                                LarderRoute.Onboarding -> {
                                    OnboardingScreen(
                                        onFinished = { exit ->
                                            stateHolder.completeOnboarding()
                                            scanReturnScreen = LarderRoute.Home
                                            currentScreen = when (exit) {
                                                OnboardingExit.Scanner -> LarderRoute.Scanner()
                                                OnboardingExit.AddByHand -> LarderRoute.AddItem()
                                                OnboardingExit.Home -> LarderRoute.Home
                                            }
                                        },
                                        staples = staples,
                                        // The ordinary staple calls: removals first, then additions, each in table order.
                                        onApplyStaples = { changes, language ->
                                            changes.remove.forEach { stateHolder.removeStaple(it) }
                                            changes.add.forEach { id ->
                                                StaplePresets.byId(id)?.let { stateHolder.addStaple(it.name(language), it.id) }
                                            }
                                        }
                                    )
                                }

                                else -> Unit
                            }
                            }
                            }
                        }

                        if (currentTab != null) {
                            AnimatedVisibility(
                                visible = !shellChrome.navHidden,
                                enter = fadeIn() + slideInVertically { it / 2 },
                                exit = fadeOut() + slideOutVertically { it / 2 },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                                    .padding(start = LarderSpace.s3, end = LarderSpace.s3, bottom = LarderSpace.s3)
                            ) {
                                FloatingNav(
                                    selectedTab = currentTab,
                                    onTabSelected = { currentScreen = it.route },
                                    shoppingCount = shoppingListCount,
                                    newRecipes = newRecipes,
                                    modifier = Modifier.onGloballyPositioned {
                                        pillHeightPx = it.size.height
                                    }
                                )
                            }
                            AnimatedVisibility(
                                visible = scanVisible,
                                enter = fadeIn() + slideInVertically { it / 2 },
                                exit = fadeOut() + slideOutVertically { it / 2 },
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(
                                        end = if (expanded) LarderSpace.s5 else LarderSpace.s4,
                                        bottom = clearance.scan
                                    )
                            ) {
                                ScanFab(
                                    onClick = { onNavigateToScannerGlobal(CameraScanMode.BARCODE) },
                                    modifier = Modifier.onGloballyPositioned { scanHeightPx = it.size.height }
                                )
                            }
                            if (groceryStateHolder != null) {
                                GroceryFabLayer(
                                    card = groceryCard,
                                    visible = groceryFabVisible,
                                    padding = PaddingValues(
                                        start = LarderSpace.s4,
                                        end = if (expanded) LarderSpace.s5 else LarderSpace.s4,
                                        bottom = clearance.scan
                                    ),
                                    onWhere = {
                                        groceryStateHolder.openWhere()
                                        currentScreen = LarderRoute.GroceryWhere
                                    },
                                    onOrder = groceryStateHolder::openOrderForList,
                                    onFabHeight = { scanHeightPx = it }
                                )
                            }
                        }
                    }

                pendingShoppingListMatch?.let { pending ->
                    ShoppingListMatchDialog(
                        candidates = pending.candidates,
                        onCandidateSelected = { chosen ->
                            stateHolder.beginScanForShoppingListEntry(chosen.id)
                            pendingShoppingListMatch = null
                            openPrefilledItem(
                                ItemPrefill(
                                    barcode = pending.barcode,
                                    name = pending.name ?: chosen.productName,
                                    brand = pending.brand,
                                    imageUrl = pending.imageUrl,
                                    expiryDate = pending.expiryDate,
                                    category = pending.category ?: chosen.category,
                                    quantity = chosen.quantity,
                                    suggestion = pending.suggestedExpiry
                                )
                            )
                        },
                        onNoneOfThese = {
                            pendingShoppingListMatch = null
                            openPrefilledItem(
                                ItemPrefill(
                                    barcode = pending.barcode,
                                    name = pending.name,
                                    brand = pending.brand,
                                    imageUrl = pending.imageUrl,
                                    expiryDate = pending.expiryDate,
                                    category = pending.category,
                                    suggestion = pending.suggestedExpiry
                                )
                            )
                        },
                        onDismiss = { pendingShoppingListMatch = null }
                    )
                }

                detailItemId?.let { itemId ->
                    ProductDetailRoute(
                        stateHolder = stateHolder,
                        itemId = itemId,
                        actions = productDetailActions,
                        onDismiss = { detailItemId = null }
                    )
                }

                groceryStateHolder?.let { holder ->
                    com.foodtracker.android.ui.screens.GroceryOverlays(
                        holder = holder,
                        onRemovedFromPlan = { if (currentScreen == LarderRoute.GroceryWhere) currentScreen = LarderRoute.Shopping }
                    )
                }

                // Over the list on expanded Home, so it never covers the product pane's buttons.
                val snackbarOverList = expanded && currentScreen == LarderRoute.Home
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(if (snackbarOverList) Alignment.BottomStart else Alignment.BottomCenter)
                        .then(if (snackbarOverList) Modifier.width(HomeListPaneWidth) else Modifier)
                        .padding(
                            start = LarderSpace.s4,
                            end = LarderSpace.s4,
                            // Above the keyboard when it's up, so Undo stays reachable.
                            bottom = maxOf(
                                if (currentTab != null) clearance.snackbar else navBarInset + 88.dp,
                                with(LocalDensity.current) { WindowInsets.ime.getBottom(this).toDp() } + LarderSpace.s2
                            )
                        )
                ) { data ->
                    LarderSnackbar(data)
                }
            }
            }
        }
    }
}

/** What an import says once it is over. iOS: `BackupRestore.message`. */
internal fun backupImportMessage(context: Context, result: BackupReadResult, summary: RestoreSummary): String =
    when (result) {
        is BackupReadResult.Malformed -> context.getString(R.string.backup_import_malformed)
        is BackupReadResult.UnsupportedVersion -> context.getString(R.string.backup_import_unsupported)
        is BackupReadResult.NotRestored -> context.getString(R.string.backup_import_failed)
        is BackupReadResult.Success ->
            if (summary.isEmpty) {
                context.getString(R.string.backup_import_empty)
            } else {
                context.resources.getQuantityString(
                    R.plurals.backup_import_success,
                    summary.itemsRestored,
                    summary.itemsRestored
                )
            }
    }
