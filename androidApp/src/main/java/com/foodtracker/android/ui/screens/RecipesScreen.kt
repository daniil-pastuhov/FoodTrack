package com.foodtracker.android.ui.screens

import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.painter.Painter
import android.net.Uri
import com.foodtracker.android.recipe.RecipePictureFiles
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foodtracker.android.R
import com.foodtracker.android.ui.design.EmptyState
import com.foodtracker.android.ui.design.LarderButton
import com.foodtracker.android.ui.design.LarderButtonStyle
import com.foodtracker.android.ui.design.LarderChip
import com.foodtracker.android.ui.design.LarderFavouriteButton
import com.foodtracker.android.ui.design.LarderDivider
import com.foodtracker.android.ui.design.LarderArt
import com.foodtracker.android.ui.design.LarderGroupPosition
import com.foodtracker.android.ui.design.LarderIcon
import com.foodtracker.android.ui.design.LarderIcons
import com.foodtracker.android.ui.design.LarderListItem
import com.foodtracker.android.ui.design.LarderSwipeAction
import com.foodtracker.android.ui.design.LarderSwipeRow
import com.foodtracker.android.ui.design.LarderSwipeStyle
import com.foodtracker.android.ui.design.LarderThumb
import com.foodtracker.android.ui.design.LarderTick
import com.foodtracker.android.ui.design.LarderTopBar
import com.foodtracker.android.ui.design.larderGroupItem
import com.foodtracker.android.ui.navigation.LarderRoute
import com.foodtracker.android.ui.navigation.LocalLarderNavigator
import com.foodtracker.android.ui.theme.LarderSize
import com.foodtracker.android.ui.theme.LarderSpace
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.android.util.formatDayMonth
import com.foodtracker.android.util.recipeMealLabel
import com.foodtracker.recipe.DEFAULT_MENU_DAYS
import com.foodtracker.recipe.savedThumbnailOf
import com.foodtracker.recipe.Menu
import com.foodtracker.recipe.MenuCourse
import com.foodtracker.recipe.MenuCourseKind
import com.foodtracker.recipe.MenuDay
import com.foodtracker.recipe.Recipe
import com.foodtracker.recipe.ImportEntry
import com.foodtracker.recipe.RecipeSource
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.recipe.SavedRecipe
import com.foodtracker.recipe.SavedRecipeKind
import com.foodtracker.recipe.RecipeMealType
import com.foodtracker.recipe.SavedSelection
import com.foodtracker.recipe.SavedTab
import com.foodtracker.recipe.savedOrder
import com.foodtracker.recipe.savedRowsFor
import com.foodtracker.recipe.savedTabOf
import com.foodtracker.recipe.savedTabOrAll
import com.foodtracker.recipe.savedTabs
import com.foodtracker.recipe.showsSavedTabs
import com.foodtracker.util.DateUtils
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.foodtracker.android.ui.design.LarderCard
import com.foodtracker.android.ui.design.LarderPrimaryAction
import com.foodtracker.android.ui.design.LarderSheet
import com.foodtracker.android.ui.design.LarderTextField
import com.foodtracker.android.ui.design.LarderIconButton
import com.foodtracker.android.ui.design.LedeHeader
import com.foodtracker.android.ui.design.SectionHeader
import com.foodtracker.android.ui.design.ShellChromeEffect
import com.foodtracker.android.ui.design.StatusChip
import com.foodtracker.android.ui.design.expiryStatusLabel
import com.foodtracker.android.ui.navigation.LocalReviewPrompter
import com.foodtracker.android.ui.theme.LarderRadius
import com.foodtracker.recipe.RecipeIntro
import com.foodtracker.recipe.RecipeSuggestion
import com.foodtracker.recipe.RecipeAtHome
import com.foodtracker.recipe.HomeItem
import com.foodtracker.recipe.RecipeUiState
import com.foodtracker.recipe.searchSaved
import com.foodtracker.recipe.recipeSuggestions
import com.foodtracker.recipe.ownRecipeOf
import com.foodtracker.recipe.OwnIngredientEdits
import com.foodtracker.recipe.RecipeIngredient
import com.foodtracker.model.ExpiryStatus
import com.foodtracker.viewmodel.PantryRow

/** The day a recipe was saved, in the phone's time zone. */
internal fun savedRecipeDate(saved: SavedRecipe, zone: TimeZone = TimeZone.currentSystemDefault()): LocalDate =
    Instant.fromEpochMilliseconds(saved.createdAtEpochMillis).toLocalDateTime(zone).date

/** A recipe's own title; a menu in the app's words, whatever language it was saved under. */
internal fun savedRecipeTitle(resources: Resources, saved: SavedRecipe): String =
    if (saved.kind == SavedRecipeKind.MENU) saved.menu?.let { menuTitle(resources, it) } ?: menuTitle(resources, DEFAULT_MENU_DAYS) else saved.title

/** "Menu for 2 days": the day count read from the menu itself, so one saved before menu sets
 *  existed says three. */
internal fun menuTitle(resources: Resources, menu: Menu): String = menuTitle(resources, menu.days.size.coerceAtLeast(1))

internal fun menuTitle(resources: Resources, days: Int): String = resources.getQuantityString(R.plurals.recipe_menu_title, days, days)

/** "15 min · Written on this device", or "9 dishes" for a menu, after the day; only the phone's
 *  model's recipes say where they were written, and the person's own say "Your own". The day
 *  itself is formatted by the caller. */
internal fun savedRecipeDetails(resources: Resources, saved: SavedRecipe): List<String> = listOfNotNull(
    if (saved.kind == SavedRecipeKind.MENU) {
        resources.getQuantityString(R.plurals.recipe_saved_dishes, saved.dishCount, saved.dishCount)
    } else {
        saved.recipe?.minutes?.takeIf { it > 0 }?.let { recipeDurationLabel(resources, it) }
    },
    resources.getString(R.string.recipe_saved_from_phone).takeIf { saved.source == RecipeSource.DEVICE },
    resources.getString(R.string.recipe_own_fact).takeIf { saved.source == RecipeSource.OWN },
    resources.getString(R.string.recipe_saved_imported).takeIf { saved.source == RecipeSource.IMPORTED }
)


/**
 * The Recipes tab (owner's decisions 2026-12-05): "Create a new recipe" first, then "Cook with what
 * you have" (saved recipes that use food in the pantry, [RecipeUiState.suggestions]), then "All
 * recipes": everything written in the app or written down by the person, on this phone only, with
 * search ([searchSaved]) and tabs for All, each meal saved, Your own and Menus ([savedTabs]); new
 * ones first, then favourites, then the rest, each newest first ([savedOrder]). Swipe a row left
 * to delete it, with Undo; several go at once through selection (a long press, or Select), then
 * Delete with one Undo ([onDeleteSelected]); it acts on the tab's rows. With nothing saved, the
 * "New recipe" choices are the screen. [bottomOverlayClearance] keeps the last row clear of the pill.
 */
@Composable
fun RecipesScreen(
    stateHolder: RecipeStateHolder,
    bottomOverlayClearance: Dp,
    onDelete: (String) -> Unit,
    onDeleteSelected: (Set<String>) -> Unit
) {
    val state by stateHolder.uiState.collectAsStateWithLifecycle()
    val navigator = LocalLarderNavigator.current
    val reviewPrompter = LocalReviewPrompter.current
    LifecycleResumeEffect(stateHolder) {
        stateHolder.refresh()
        // Only where the tab itself shows: the free recipes' offer is never asked at launch.
        stateHolder.onRecipeTabShown()
        onPauseOrDispose { }
    }
    // The first visit ever opens the introduction; like onboarding, it rules the rating prompt
    // out for the session.
    LaunchedEffect(stateHolder) {
        if (stateHolder.onTabShown()) reviewPrompter?.onOnboardingShown()
    }
    // A result that arrives here, after the form was left, is kept unread in the list below.
    RecipeEventEffect(
        state = state,
        stateHolder = stateHolder,
        onRetryDevice = stateHolder::generateAgainOnDevice,
        onRetryServer = stateHolder::generateAgainOnServer
    )

    val tabs = remember(state.saved) { savedTabs(state.saved) }
    var tabKey by rememberSaveable { mutableStateOf(SavedTab.All.key) }
    // A tab whose last row went is gone, and so is its selection (Undo doesn't bring it back).
    val tab = if (state.savedLoaded) savedTabOrAll(savedTabOf(tabKey), tabs) else savedTabOf(tabKey)
    LaunchedEffect(tab.key) { tabKey = tab.key }
    var query by rememberSaveable { mutableStateOf("") }
    val resources = LocalContext.current.resources
    // The tab's rows: new first, then favourites, then the rest; then what the search finds.
    val tabRows = remember(state.saved, tab, state.options.unreadSaved) {
        savedOrder(savedRowsFor(state.saved, tab), state.options.unreadSaved)
    }
    val saved = remember(tabRows, query, resources) { searchSaved(tabRows, query) { savedRecipeTitle(resources, it) } }
    val savedIds = remember(saved) { saved.map { it.id } }
    var selecting by rememberSaveable { mutableStateOf(false) }
    var picked by rememberSaveable(stateSaver = SelectionSaver) { mutableStateOf(emptySet()) }
    // Only ids still listed: one deleted elsewhere (its own page, an Undo elsewhere) drops out.
    val selected = if (state.savedLoaded) SavedSelection.pruned(picked, savedIds) else picked
    LaunchedEffect(savedIds, state.savedLoaded) {
        if (!state.savedLoaded) return@LaunchedEffect
        picked = SavedSelection.pruned(picked, savedIds)
        if (state.saved.isEmpty()) selecting = false
    }
    val exitSelection = {
        selecting = false
        picked = emptySet()
    }
    BackHandler(enabled = selecting, onBack = exitSelection)
    // Selection has its own bar at the foot, where the pill would be.
    ShellChromeEffect(hideNav = selecting)

    RecipesContent(
        state = state,
        rows = saved,
        totalCount = state.saved.size,
        tabs = tabs,
        selectedTab = tab,
        query = query,
        today = DateUtils.today(),
        bottom = bottomOverlayClearance,
        selection = if (selecting) selected else null,
        actions = RecipesActions(
            onSelectTab = { tabKey = it.key },
            onQuery = { query = it },
            onFavourite = stateHolder::setSavedFavorite,
            onDelete = onDelete,
            onStartSelection = { id ->
                selecting = true
                picked = setOfNotNull(id)
            },
            onToggle = { picked = SavedSelection.toggled(selected, it) },
            onToggleAll = { picked = SavedSelection.toggledAll(selected, savedIds) },
            onExitSelection = exitSelection,
            onDeleteSelected = {
                onDeleteSelected(selected)
                exitSelection()
            },
            onCreate = stateHolder::openNewRecipe,
            onBuy = stateHolder::openPacks,
            onOpenSettings = { navigator.navigate(LarderRoute.RecipeSettings) },
            onChoice = { choice ->
                stateHolder.dismissNewRecipe()
                // A new import starts from an empty tray (one being read on our server goes on).
                if (choice == NewRecipeChoice.Import && !stateHolder.uiState.value.isImporting) stateHolder.clearImport()
                // A new wish starts empty, with nothing ticked.
                if (choice == NewRecipeChoice.Wish) stateHolder.startWish()
                navigator.navigate(choice.route)
            }
        )
    )

    if (state.newRecipeSheet) {
        NewRecipeSheet(
            onDismiss = stateHolder::dismissNewRecipe,
            importEntry = state.importEntry,
            onChoice = { choice ->
                stateHolder.dismissNewRecipe()
                // A new import starts from an empty tray (one being read on our server goes on).
                if (choice == NewRecipeChoice.Import && !stateHolder.uiState.value.isImporting) stateHolder.clearImport()
                // A new wish starts empty, with nothing ticked.
                if (choice == NewRecipeChoice.Wish) stateHolder.startWish()
                navigator.navigate(choice.route)
            }
        )
    }

    RecipePaidOverlays(state, stateHolder)

    if (state.intro == RecipeIntro.FIRST_OPEN) {
        RecipeIntroSheet(state, onDismiss = stateHolder::dismissIntro, onPacks = stateHolder::introToPacks, onWelcome = stateHolder::introToWelcome)
    }
}

/** The ways to a new recipe, in the "New recipe" sheet and on the empty Recipes screen. */
internal enum class NewRecipeChoice(val route: LarderRoute) {
    Pantry(LarderRoute.RecipeForm),
    Wish(LarderRoute.RecipeWish),
    Own(LarderRoute.OwnRecipe()),

    /** "Import from photos": only where a reader is ([ImportEntry]). */
    Import(LarderRoute.RecipeImportCamera)
}

internal class RecipesActions(
    val onSelectTab: (SavedTab) -> Unit = {},
    val onQuery: (String) -> Unit = {},
    val onFavourite: (String, Boolean) -> Unit = { _, _ -> },
    val onDelete: (String) -> Unit = {},
    val onStartSelection: (String?) -> Unit = {},
    val onToggle: (String) -> Unit = {},
    val onToggleAll: () -> Unit = {},
    val onExitSelection: () -> Unit = {},
    val onDeleteSelected: () -> Unit = {},
    val onCreate: () -> Unit = {},
    val onBuy: () -> Unit = {},
    val onOpenSettings: () -> Unit = {},
    val onChoice: (NewRecipeChoice) -> Unit = {}
)

/** The screen without its state holder. [rows] are the current tab's, searched; [selection] is
 *  null outside selection, else the selected ids (possibly none). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RecipesContent(
    state: RecipeUiState,
    rows: List<SavedRecipe>,
    totalCount: Int,
    tabs: List<SavedTab>,
    selectedTab: SavedTab,
    query: String,
    today: LocalDate,
    bottom: Dp,
    selection: Set<String>?,
    actions: RecipesActions,
    /** Previews only: drawn thumbnails by saved id, since they load no files. */
    previewThumbnails: Map<String, Painter> = emptyMap()
) {
    val paid = state.paid
    Scaffold(
        topBar = {
            if (selection != null) {
                val all = SavedSelection.allSelected(selection, rows.map { it.id })
                LarderTopBar(
                    title = stringResource(R.string.selection_count_format, selection.size),
                    onBack = actions.onExitSelection,
                    backDescription = stringResource(R.string.exit_selection_content_description),
                    navigationIcon = LarderIcons.X
                ) {
                    LarderButton(
                        text = stringResource(if (all) R.string.deselect_all_button else R.string.select_all_button),
                        onClick = actions.onToggleAll,
                        style = LarderButtonStyle.Text,
                        maxLines = 1
                    )
                }
            } else {
                LedeHeader(
                    lede = stringResource(R.string.recipes_title),
                    actions = {
                        if (paid.available) {
                            RecipeBalanceChip(paid.balance ?: 0, onClick = if (paid.canBuy) actions.onBuy else null)
                        }
                        SettingsButton(state.tasteBadge, actions.onOpenSettings)
                    }
                )
            }
        },
        bottomBar = {
            if (selection != null) SelectionDeleteBar(enabled = selection.isNotEmpty(), onDelete = actions.onDeleteSelected)
        },
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        modifier = Modifier.fillMaxSize()
    ) { padding ->
        val listBottom = if (selection != null) padding.calculateBottomPadding() else bottom
        Box(modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()), contentAlignment = Alignment.TopCenter) {
            when {
                !state.savedLoaded -> Unit
                // Nothing saved yet: the ways to a first recipe are the screen.
                totalCount == 0 -> Column(
                    modifier = Modifier
                        .widthIn(max = 640.dp)
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = LarderSpace.s4, end = LarderSpace.s4, top = LarderSpace.s2, bottom = listBottom + LarderSpace.s6)
                ) {
                    Text(
                        text = stringResource(R.string.recipe_new_title),
                        modifier = Modifier.padding(bottom = LarderSpace.s3).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    NewRecipeChoices(state.importEntry, actions.onChoice)
                }
                else -> LazyColumn(
                    modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
                    contentPadding = PaddingValues(top = LarderSpace.s2, bottom = listBottom + LarderSpace.s6)
                ) {
                    if (selection == null) {
                        item(key = "create") {
                            LarderPrimaryAction(
                                text = stringResource(R.string.recipes_create),
                                icon = LarderIcons.Plus,
                                onClick = actions.onCreate,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = LarderSpace.s4)
                            )
                        }
                        if (state.suggestions.isNotEmpty()) {
                            item(key = "suggest") { Suggestions(state, today) }
                        }
                    }
                    item(key = "all") {
                        Column(Modifier.padding(horizontal = LarderSpace.s4)) {
                            SectionHeader(
                                text = stringResource(R.string.recipes_all_title),
                                modifier = Modifier.padding(top = LarderSpace.s2),
                                trailing = {
                                    Text(
                                        text = pluralStringResource(R.plurals.recipes_saved_count, totalCount, totalCount),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (selection == null) {
                                        LarderButton(
                                            text = stringResource(R.string.select_items_button),
                                            onClick = { actions.onStartSelection(null) },
                                            style = LarderButtonStyle.Text,
                                            maxLines = 1
                                        )
                                    }
                                }
                            )
                            if (selection == null) {
                                LarderTextField(
                                    value = query,
                                    onValueChange = actions.onQuery,
                                    label = null,
                                    placeholder = stringResource(R.string.recipes_search_hint),
                                    leadingIcon = LarderIcons.Search,
                                    trailing = if (query.isNotEmpty()) {
                                        { LarderIconButton(LarderIcons.X, stringResource(R.string.recipes_search_clear), { actions.onQuery("") }) }
                                    } else {
                                        null
                                    },
                                    modifier = Modifier.fillMaxWidth().padding(bottom = LarderSpace.s3)
                                )
                            }
                        }
                    }
                    if (showsSavedTabs(tabs)) {
                        item(key = "tabs") {
                            Box(Modifier.padding(bottom = LarderSpace.s3)) { SavedTabRow(tabs, selectedTab, actions.onSelectTab) }
                        }
                    }
                    if (rows.isEmpty()) {
                        item(key = "none") {
                            Text(
                                text = stringResource(R.string.recipes_search_none),
                                modifier = Modifier.fillMaxWidth().padding(LarderSpace.s6),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                    savedRecipeRows(
                        saved = rows,
                        today = today,
                        onDelete = actions.onDelete,
                        isUnread = state::isUnread,
                        selection = selection,
                        onToggle = actions.onToggle,
                        onStartSelection = { actions.onStartSelection(it) },
                        onFavourite = actions.onFavourite,
                        previewThumbnails = previewThumbnails
                    )
                }
            }
        }
    }
}

/** "Cook with what you have": a sideways row of cards, one per suggestion ([RecipeUiState.suggestions]). */
@Composable
private fun Suggestions(state: RecipeUiState, today: LocalDate) {
    Column(modifier = Modifier.padding(top = LarderSpace.s4)) {
        Column(Modifier.padding(horizontal = LarderSpace.s4)) {
            Text(
                text = stringResource(R.string.recipes_suggest_title),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = stringResource(R.string.recipes_suggest_body),
                modifier = Modifier.padding(top = LarderSpace.s1, bottom = LarderSpace.s3),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3),
            contentPadding = PaddingValues(horizontal = LarderSpace.s4)
        ) {
            items(state.suggestions, key = { it.saved.id }) { suggestion ->
                val row = suggestion.atHome.soonest?.let { soonest -> state.rows.firstOrNull { it.id == soonest.id } }
                SuggestionCard(suggestion, row, today)
            }
        }
    }
}

/** One suggestion: the recipe's title, "2 of 4 ingredients at home", and its item nearest its date
 *  in the status chip's own wording ("Leeks: Tomorrow"), red once past it. Opens the recipe. */
@Composable
private fun SuggestionCard(suggestion: RecipeSuggestion, row: PantryRow?, today: LocalDate) {
    val resources = LocalContext.current.resources
    val locale = LocalConfiguration.current.locales[0]
    val navigator = LocalLarderNavigator.current
    val atHome = suggestion.atHome
    LarderCard(
        modifier = Modifier.width(240.dp),
        elevated = true,
        onClick = { navigator.navigate(LarderRoute.RecipeResult(suggestion.saved.id)) }
    ) {
        Text(
            text = savedRecipeTitle(resources, suggestion.saved),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = pluralStringResource(R.plurals.recipes_at_home, atHome.total, atHome.matched, atHome.total),
            modifier = Modifier.padding(top = LarderSpace.s1),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (row != null) {
            val status = expiryStatusLabel(resources, locale, row.status, row.daysRemaining, row.item.expiryDate, today)
            StatusChip(
                status = row.status,
                text = stringResource(R.string.recipes_item_status, row.item.name, status),
                modifier = Modifier.padding(top = LarderSpace.s2)
            )
        }
    }
}

/** The "New recipe" sheet behind "Create a new recipe". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NewRecipeSheet(onDismiss: () -> Unit, importEntry: ImportEntry = ImportEntry.HIDDEN, onChoice: (NewRecipeChoice) -> Unit) {
    LarderSheet(onDismissRequest = onDismiss, title = stringResource(R.string.recipe_new_title)) {
        NewRecipeChoices(importEntry, onChoice)
    }
}

/** The ways to a new recipe, as cards: an icon tile, the title, one line, a chevron. */
@Composable
internal fun NewRecipeChoices(importEntry: ImportEntry = ImportEntry.HIDDEN, onChoice: (NewRecipeChoice) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(LarderSpace.s3)) {
        NewRecipeChoice.entries.filter { it != NewRecipeChoice.Import || importEntry != ImportEntry.HIDDEN }.forEach { choice ->
            // Read on the phone only, with no spark packs here: offered as free.
            val deviceImport = choice == NewRecipeChoice.Import && importEntry == ImportEntry.DEVICE_ONLY
            val (icon, title, line) = when (choice) {
                NewRecipeChoice.Pantry -> Triple(LarderIcons.CookingPot, R.string.recipe_new_pantry_title, R.string.recipe_new_pantry_body)
                NewRecipeChoice.Wish -> Triple(LarderIcons.Lightbulb, R.string.recipe_new_wish_title, R.string.recipe_new_wish_body)
                NewRecipeChoice.Own -> Triple(LarderIcons.Pencil, R.string.recipe_new_own_title, R.string.recipe_new_own_body)
                NewRecipeChoice.Import -> Triple(
                    LarderIcons.Camera,
                    R.string.recipe_new_import_title,
                    if (deviceImport) R.string.recipe_new_import_body_device else R.string.recipe_new_import_body
                )
            }
            ChoiceCard(
                icon = icon,
                title = stringResource(title),
                line = if (choice == NewRecipeChoice.Own || deviceImport) {
                    freeLine(stringResource(R.string.recipe_cost_free), stringResource(line))
                } else {
                    androidx.compose.ui.text.AnnotatedString(stringResource(line))
                },
                onClick = { onChoice(choice) }
            )
        }
    }
}

@Composable
private fun ChoiceCard(icon: LarderIcons, title: String, line: androidx.compose.ui.text.AnnotatedString, onClick: () -> Unit) {
    val shape = RoundedCornerShape(LarderRadius.lg)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(LarderSpace.s4),
        horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(LarderRadius.md)),
            contentAlignment = Alignment.Center
        ) {
            LarderIcon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(
                text = line,
                modifier = Modifier.padding(top = 2.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        LarderIcon(LarderIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The selected ids, kept across rotation and process death as a plain list. */
private val SelectionSaver = listSaver<Set<String>, String>(save = { it.toList() }, restore = { it.toSet() })

/** The saved recipes' tabs, one chip each, scrolling sideways when they don't fit: All, the meals
 *  saved, Your own, Menus. Shown only while there is more than All ([showsSavedTabs]). */
@Composable
private fun SavedTabRow(tabs: List<SavedTab>, selected: SavedTab, onSelect: (SavedTab) -> Unit) {
    val resources = LocalContext.current.resources
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2),
            contentPadding = PaddingValues(horizontal = LarderSpace.s4),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(tabs, key = { it.key }) { tab ->
                LarderChip(
                    label = savedTabLabel(resources, tab),
                    selected = tab == selected,
                    onClick = { onSelect(tab) },
                    modifier = Modifier.animateItem()
                )
            }
        }
    }
}

/** "All", a meal's own name ("Breakfast"), "Your own", "Menus". */
internal fun savedTabLabel(resources: Resources, tab: SavedTab): String = when (tab) {
    SavedTab.All -> resources.getString(R.string.recipe_saved_tab_all)
    is SavedTab.Meal -> recipeMealLabel(resources, tab.meal)
    SavedTab.Own -> resources.getString(R.string.recipe_saved_tab_own)
    SavedTab.Menus -> resources.getString(R.string.recipe_saved_tab_menus)
}

/** Delete for what is selected, at the bottom in thumb reach as on Home; off with nothing selected. */
@Composable
private fun SelectionDeleteBar(enabled: Boolean, onDelete: () -> Unit) {
    Column(modifier = Modifier.background(MaterialTheme.colorScheme.surface)) {
        LarderDivider()
        Box(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s3)
        ) {
            LarderButton(
                text = stringResource(R.string.delete),
                onClick = onDelete,
                modifier = Modifier.fillMaxWidth(),
                style = LarderButtonStyle.DangerText,
                enabled = enabled,
                leadingIcon = LarderIcons.Trash2
            )
        }
    }
}

/** The saved rows, one group: swipe to delete, long press to select, the star, the dish's
 *  picture or an icon, an unread dot. */
@OptIn(ExperimentalFoundationApi::class)
private fun LazyListScope.savedRecipeRows(
    saved: List<SavedRecipe>,
    today: LocalDate,
    onDelete: (String) -> Unit,
    isUnread: (String) -> Boolean = { false },
    selection: Set<String>? = null,
    onToggle: (String) -> Unit = {},
    onStartSelection: (String) -> Unit = {},
    onFavourite: (String, Boolean) -> Unit = { _, _ -> },
    previewThumbnails: Map<String, Painter> = emptyMap()
) {
    itemsIndexed(saved, key = { _, item -> item.id }) { index, item ->
        val context = LocalContext.current
        val resources = context.resources
        val navigator = LocalLarderNavigator.current
        val deleteLabel = stringResource(R.string.delete)
        val selectLabel = stringResource(R.string.select_items_button)
        val selecting = selection != null
        val date = savedRecipeDate(item)
        val day = when (date.toEpochDays() - today.toEpochDays()) {
            0L -> stringResource(R.string.recipe_saved_today)
            -1L -> stringResource(R.string.recipe_saved_yesterday)
            else -> formatDayMonth(date)
        }
        val selected = selection?.contains(item.id) == true
        val title = savedRecipeTitle(resources, item)
        // Large text: the icon-only tile and the chevron go, as the Recipe form's tiles do, so a
        // title wraps between words; a dish's picture stays.
        val tiles = otherWayTiles()
        // The dish's picture, kept with the saved recipe, when it has one.
        // Or, for a recipe read from photos, its first photo (kept beside the row, never backed up).
        // The person's own first photo comes first (savedThumbnailOf, RecipePhotos.kt).
        val picture = savedThumbnailOf(item.recipe)
        val thumbnail = remember(item.id, picture) {
            picture?.let { RecipePictureFiles.file(context, item.id, it) }?.let { Uri.fromFile(it).toString() }
        }
        val showsThumb = tiles || thumbnail != null || previewThumbnails[item.id] != null
        // Swipe is off while selecting, as on Home.
        LarderSwipeRow(
            startAction = null,
            endAction = LarderSwipeAction(LarderIcons.Trash2, deleteLabel, LarderSwipeStyle.Danger) {
                onDelete(item.id)
            },
            enabled = !selecting,
            modifier = Modifier
                .animateItem()
                .padding(horizontal = LarderSpace.s4)
                .larderGroupItem(LarderGroupPosition.of(index, saved.size))
        ) {
            LarderListItem(
                title = title,
                supporting = (listOf(day) + savedRecipeDetails(resources, item)).joinToString(" · "),
                // The swipe slides this over its reveal, so it can't be see-through.
                modifier = Modifier
                    .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
                    .then(
                        if (selecting) {
                            // One checkbox per row for TalkBack: "selected" / "not selected".
                            Modifier.toggleable(value = selected, role = Role.Checkbox) { onToggle(item.id) }
                        } else {
                            Modifier.combinedClickable(
                                onClick = { navigator.navigate(LarderRoute.RecipeResult(item.id)) },
                                onLongClick = { onStartSelection(item.id) },
                                onLongClickLabel = selectLabel
                            )
                        }
                    ),
                leading = if (!selecting && !showsThumb) null else ({
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (selecting) {
                            // The row is the checkbox; the tick only shows it. Its 48dp
                            // target overhangs 32dp of layout, as on Home.
                            Box(modifier = Modifier.width(LarderSpace.s8), contentAlignment = Alignment.Center) {
                                LarderTick(
                                    checked = selected,
                                    onCheckedChange = { onToggle(item.id) },
                                    contentDescription = title,
                                    modifier = Modifier.requiredSize(LarderSize.touch).clearAndSetSemantics {}
                                )
                            }
                        }
                        if (showsThumb) LarderThumb(
                            imageUrl = thumbnail,
                            painter = previewThumbnails[item.id],
                            fallbackIcon = when {
                                item.kind == SavedRecipeKind.MENU -> LarderIcons.CalendarRange
                                // The person's own: a pencil, until it has a picture.
                                item.source == RecipeSource.OWN -> LarderIcons.Pencil
                                item.source == RecipeSource.IMPORTED -> LarderIcons.Camera
                                else -> LarderIcons.Utensils
                            },
                            background = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainer
                        )
                    }
                }),
                trailing = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Written while the person was elsewhere and not opened yet.
                        if (isUnread(item.id)) UnreadDot()
                        if (!selecting) {
                            LarderFavouriteButton(
                                favourite = item.favorite,
                                onToggle = { onFavourite(item.id, it) }
                            )
                            if (tiles) LarderIcon(
                                LarderIcons.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            )
        }
    }
}

/** A small dot for a saved recipe not opened yet, said as "New". */
@Composable
private fun UnreadDot() {
    val description = stringResource(R.string.recipe_saved_unread)
    Box(
        modifier = Modifier
            .size(8.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape)
            .semantics { contentDescription = description }
    )
}

// --- Previews ---------------------------------------------------------------------------------

private val previewDay = LocalDate(2026, 11, 4)

private fun previewPantryRow(id: String, name: String, days: Int) = PantryRow(
    item = com.foodtracker.model.PantryItem(
        id = id,
        name = name,
        expiryDate = LocalDate.fromEpochDays(previewDay.toEpochDays() + days),
        addedDate = previewDay
    ),
    daysRemaining = days,
    status = ExpiryStatus.compute(days, 3),
    categoryDisplayName = null,
    sortName = name.lowercase()
)

private val previewPantry = listOf(
    previewPantryRow("p1", "Leeks", 1),
    previewPantryRow("p2", "Double cream", -2),
    previewPantryRow("p3", "Baby potatoes", 4),
    previewPantryRow("p4", "Free-range eggs", 12)
)

private fun previewRecipe(title: String, minutes: Int, vararg ingredients: String, meal: RecipeMealType? = null) = Recipe(
    title = title,
    minutes = minutes,
    steps = listOf("a"),
    ingredients = ingredients.map { RecipeIngredient("", it) },
    source = RecipeSource.SERVER,
    meal = meal
)

/** A shelf of saved recipes: two use food in the pantry, one is the person's own, one a menu. */
private fun previewHomeSaved(): List<SavedRecipe> {
    val day = 86_400_000L
    val noon = previewDay.toEpochDays() * day + day / 2
    val dish = previewRecipe("Lentil stew", 40, "Lentils")
    return listOf(
        SavedRecipe.of("1", previewRecipe("Leek and potato soup", 35, "Leeks", "Potatoes", "Vegetable stock", meal = RecipeMealType.DINNER), noon),
        SavedRecipe.of("2", previewRecipe("Creamy mushroom pasta", 25, "Double cream", "Mushrooms", "Pasta", meal = RecipeMealType.DINNER), noon - day).copy(favorite = true),
        SavedRecipe.of("3", ownRecipeOf("Gran's leek pie", null, "- 3 leeks\n- 250 g flour\n- 125 g butter", OwnIngredientEdits()), noon - 2 * day),
        SavedRecipe.of("4", "Menu", Menu(listOf(MenuDay(previewDay, courses = listOf(MenuCourse(MenuCourseKind.MAIN, dish))))), noon - 3 * day),
        SavedRecipe.of("5", previewRecipe("Yoghurt pancakes with blueberries", 25, "Yoghurt", "Blueberries", meal = RecipeMealType.BREAKFAST), noon - 7 * day)
    )
}

private fun previewHomeState(saved: List<SavedRecipe>, unread: Set<String> = emptySet()): RecipeUiState = RecipeUiState(
    isLoading = false,
    rows = previewPantry,
    saved = saved,
    savedLoaded = true
).let { it.copy(options = it.options.copy(unreadSaved = unread)) }

@Composable
private fun RecipesPreview(
    state: RecipeUiState,
    tab: SavedTab = SavedTab.All,
    query: String = "",
    selection: Set<String>? = null
) = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) {
        val resources = LocalContext.current.resources
        val rows = searchSaved(savedOrder(savedRowsFor(state.saved, tab), state.options.unreadSaved), query) { savedRecipeTitle(resources, it) }
        RecipesContent(
            state = state,
            rows = rows,
            totalCount = state.saved.size,
            tabs = savedTabs(state.saved),
            selectedTab = tab,
            query = query,
            today = previewDay,
            bottom = 120.dp,
            selection = selection,
            actions = RecipesActions()
        )
    }
}

@PreviewLightDark
@Composable
internal fun RecipesHomePreview() = RecipesPreview(previewHomeState(previewHomeSaved(), unread = setOf("1")))

/** Tablet: one centred column (640dp), as Saved recipes was. */
@Preview(widthDp = 820, heightDp = 1180)
@Composable
internal fun RecipesTabletPreview() = RecipesPreview(previewHomeState(previewHomeSaved(), unread = setOf("1")))

/** The person's own recipes have their tab, between the meals and Menus. */
@Preview
@Composable
internal fun RecipesOwnTabPreview() = RecipesPreview(previewHomeState(previewHomeSaved()), tab = SavedTab.Own)

@Preview
@Composable
internal fun RecipesSearchPreview() = RecipesPreview(previewHomeState(previewHomeSaved()), query = "leek")

@Preview
@Composable
internal fun RecipesSearchNonePreview() = RecipesPreview(previewHomeState(previewHomeSaved()), query = "lasagne")

@PreviewLightDark
@Composable
internal fun RecipesSelectingPreview() = RecipesPreview(previewHomeState(previewHomeSaved()), selection = setOf("1", "3"))

/** Nothing saved yet: the ways to a first recipe are the screen. */
@PreviewLightDark
@Composable
internal fun RecipesEmptyPreview() = RecipesPreview(previewHomeState(emptyList()))

@Preview(fontScale = 2f, widthDp = 320, heightDp = 1200)
@Composable
internal fun RecipesLargeTextPreview() = RecipesPreview(previewHomeState(previewHomeSaved()))

@Preview(fontScale = 2f, widthDp = 320, heightDp = 1000)
@Composable
internal fun RecipesEmptyLargeTextPreview() = RecipesPreview(previewHomeState(emptyList()))

@Preview(locale = "ru")
@Composable
internal fun RecipesRussianPreview() = RecipesPreview(previewHomeState(previewHomeSaved()))

/** A recipe with pictures has its dish as the row's thumbnail; the others keep their icons. */
@PreviewLightDark
@Composable
internal fun SavedRecipesPicturesPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) {
        val state = previewHomeState(previewHomeSaved().drop(2))
        RecipesContent(
            state = state,
            rows = state.saved,
            totalCount = state.saved.size,
            tabs = savedTabs(state.saved),
            selectedTab = SavedTab.All,
            query = "",
            today = previewDay,
            bottom = 120.dp,
            selection = null,
            actions = RecipesActions(),
            previewThumbnails = mapOf("5" to SampleDishPainter())
        )
    }
}

@PreviewLightDark
@Composable
internal fun NewRecipeChoicesPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(LarderSpace.s4)) { NewRecipeChoices(ImportEntry.SERVER) {} }
    }
}

/** A device that reads photos itself and sells no packs: the import row, free. */
@Preview
@Composable
internal fun NewRecipeChoicesDeviceImportPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(LarderSpace.s4)) { NewRecipeChoices(ImportEntry.DEVICE_ONLY) {} }
    }
}

@Preview(locale = "de", fontScale = 1.5f, widthDp = 320)
@Composable
internal fun NewRecipeChoicesGermanPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(LarderSpace.s4)) { NewRecipeChoices {} }
    }
}
