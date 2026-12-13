@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.foodtracker.android.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.paneTitle
import com.foodtracker.android.ui.design.ScanFab
import com.foodtracker.android.ui.theme.LarderRadius
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.android.ui.theme.larderShadow
import com.foodtracker.android.R
import com.foodtracker.android.ui.design.EmptyState
import com.foodtracker.android.ui.design.LarderButton
import com.foodtracker.android.ui.design.LarderButtonStyle
import com.foodtracker.android.ui.design.LarderCallout
import com.foodtracker.android.ui.design.LarderCalloutKind
import com.foodtracker.android.ui.design.LarderDivider
import com.foodtracker.android.ui.design.LarderGroup
import com.foodtracker.android.ui.design.LarderIcon
import com.foodtracker.android.ui.design.LarderIcons
import com.foodtracker.android.ui.design.LarderListItem
import com.foodtracker.android.ui.design.LarderPreview
import com.foodtracker.android.ui.design.LarderProgressBar
import com.foodtracker.android.ui.design.LarderSegmented
import com.foodtracker.android.ui.design.LarderSheet
import com.foodtracker.android.ui.design.LarderSpinner
import com.foodtracker.android.ui.design.LarderTextField
import com.foodtracker.android.ui.design.LarderTick
import com.foodtracker.android.ui.design.LarderTopBar
import com.foodtracker.android.ui.design.ScreenError
import com.foodtracker.android.ui.design.SectionHeader
import com.foodtracker.android.ui.navigation.LocalLarderSnackbars
import com.foodtracker.android.ui.theme.LarderSpace
import com.foodtracker.grocery.GroceryCallError
import com.foodtracker.grocery.GroceryCard
import com.foodtracker.grocery.GroceryChainPrice
import com.foodtracker.grocery.GroceryChooserState
import com.foodtracker.grocery.GroceryDemo
import com.foodtracker.grocery.GroceryEvent
import com.foodtracker.grocery.GroceryHeadline
import com.foodtracker.grocery.GroceryMatchOutcome
import com.foodtracker.grocery.GroceryOrderLine
import com.foodtracker.grocery.GroceryOrderSession
import com.foodtracker.grocery.GroceryOrderState
import com.foodtracker.grocery.GroceryPlanGroup
import com.foodtracker.grocery.GroceryPricedItem
import com.foodtracker.grocery.GroceryProvider
import com.foodtracker.grocery.GroceryProviderRegistry
import com.foodtracker.grocery.GroceryStateHolder
import com.foodtracker.grocery.GroceryWhereState
import com.foodtracker.grocery.WherePhase
import com.foodtracker.grocery.formatNok
import com.foodtracker.grocery.groceryChainIsDeliveryOnly
import com.foodtracker.grocery.groceryChainName
import com.foodtracker.grocery.groceryOnlineShopOf
import com.foodtracker.grocery.groceryRowPrices
import com.foodtracker.model.ShoppingListEntry

/*
 * Groceries on the shopping list (docs/design/src/pages/grocery.html; owner's decisions 12 Dec
 * 2026): the Shopping card, the pushed Where to buy it screen, a row's prices, "Not this product",
 * the chain list and the order sheet. Money is "13,80 kr" in every language (formatNok).
 */

/** Rows a shop's group shows before "Show all N". */
private const val GROUP_ROWS_SHOWN = 5

private fun ore(amount: Long): String = formatNok(amount / 100.0)

/** "meny.no": a shop's site as people say it. */
internal val GroceryProvider.site: String
    get() = baseUrl.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')

/** Opens [url] in the browser; false when nothing can open it. */
internal fun openInBrowser(context: Context, url: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

/** "Helmelk", "Helmelk and Egg", "Helmelk, Egg and Norvegia", "Helmelk, Egg, Norvegia and 2 more". */
internal fun groceryNames(res: Resources, names: List<String>, more: Int = 0): String {
    if (more > 0) return res.getQuantityString(R.plurals.grocery_plan_more, more, names.joinToString(", "), more)
    return when (names.size) {
        0 -> ""
        1 -> names[0]
        2 -> res.getString(R.string.grocery_names_two, names[0], names[1])
        3 -> res.getString(R.string.grocery_names_three, names[0], names[1], names[2])
        else -> res.getString(R.string.grocery_names_three, names.dropLast(2).joinToString(", "), names[names.size - 2], names.last())
    }
}

private fun groceryNames(res: Resources, headline: GroceryHeadline): String = groceryNames(res, headline.names, headline.moreCount)

/** [format]'s `%n$s` / `%n$d` filled from [args], the ones marked true in the accent colour. */
private fun accentFormat(format: String, args: List<Pair<String, Boolean>>, accent: Color): AnnotatedString = buildAnnotatedString {
    val pattern = Regex("%(\\d+)\\$[sd]")
    var at = 0
    for (match in pattern.findAll(format)) {
        append(format.substring(at, match.range.first))
        val (text, marked) = args.getOrNull(match.groupValues[1].toInt() - 1) ?: ("" to false)
        if (marked) withStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold)) { append(text) } else append(text)
        at = match.range.last + 1
    }
    append(format.substring(at))
}

/** The result's headline: where to buy what, then what wasn't found and what isn't priced yet. */
private fun headlineOf(res: Resources, where: GroceryWhereState, accent: Color): AnnotatedString {
    val result = where.result ?: return AnnotatedString("")
    val plan = result.plan
    val groups = plan.groups
    val main: AnnotatedString? = when (groups.size) {
        0 -> null
        1 -> accentFormat(
            res.getString(R.string.grocery_plan_one_shop),
            listOf(groceryChainName(groups[0].chain) to true, ore(groups[0].totalOre) to false),
            accent
        )
        2 -> accentFormat(
            res.getString(R.string.grocery_plan_two),
            groups.flatMap { listOf(groceryNames(res, it.headline) to false, groceryChainName(it.chain) to true) },
            accent
        )
        else -> accentFormat(
            res.getString(R.string.grocery_plan_three),
            groups.take(3).flatMap { listOf(groceryNames(res, it.headline) to false, groceryChainName(it.chain) to true) },
            accent
        )
    }
    val pending = where.pending.filter { it.id !in where.leftOut }.mapTo(HashSet()) { it.id }
    val notFound = plan.notPriced.filter { it.key !in pending }.map { it.name }
    val waiting = plan.notPriced.filter { it.key in pending }.map { it.name }
    fun clause(names: List<String>, plural: Int): String {
        val shown = names.take(3)
        val text = groceryNames(res, shown, names.size - shown.size)
        return res.getQuantityString(plural, names.size, text)
    }
    return buildAnnotatedString {
        main?.let { append(it) }
        if (notFound.isNotEmpty()) {
            if (length > 0) append(' ')
            append(clause(notFound, R.plurals.grocery_plan_not_found))
        }
        if (waiting.isNotEmpty()) {
            if (length > 0) append(' ')
            append(clause(waiting, R.plurals.grocery_plan_not_priced_yet))
        }
    }
}

/** A chain's stand-in mark: its first letter on a disc (no logos). */
@Composable
private fun ChainMark(chain: String, dimmed: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(32.dp)
            .background(if (dimmed) scheme.surfaceContainer else scheme.secondaryContainer, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = groceryChainName(chain).take(1).uppercase(),
            style = MaterialTheme.typography.labelLarge,
            color = if (dimmed) scheme.onSurfaceVariant else scheme.onSecondaryContainer
        )
    }
}

@Composable
private fun Caption(text: String, modifier: Modifier = Modifier, icon: LarderIcons? = null) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2),
        verticalAlignment = Alignment.Top
    ) {
        icon?.let { LarderIcon(it, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// --- The shopping list's FAB menu (owner's decision 2026-12-13) --------------------------------

/**
 * The shopping list's floating button, where Home has Scan: "Go shopping", and "Close" with an X
 * while its menu is open. Shown only while there is a [GroceryCard] (the list has entries and a
 * country is set); otherwise the shopping list has no floating button at all.
 */
@Composable
internal fun GroceryFab(open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    ScanFab(
        onClick = onToggle,
        modifier = modifier,
        label = stringResource(if (open) R.string.shopping_list_close else R.string.grocery_fab),
        icon = if (open) LarderIcons.X else LarderIcons.ShoppingCart
    )
}

/** The FAB's menu: Where to buy it (testers) and Order online at the shop in Settings. Each row is a whole button, at least 56dp. */
@Composable
internal fun GroceryFabMenu(card: GroceryCard, onWhere: () -> Unit, onOrder: () -> Unit, modifier: Modifier = Modifier) {
    val res = LocalContext.current.resources
    val title = stringResource(R.string.grocery_card_title)
    LarderGroup(
        modifier = modifier
            .widthIn(max = 360.dp)
            .larderShadow(LarderTheme.shadows.level3, RoundedCornerShape(LarderRadius.lg))
            .semantics { paneTitle = title }
    ) {
        if (card.compares) {
            LarderListItem(
                title = stringResource(R.string.grocery_where_title),
                supporting = if (card.chains.isEmpty()) {
                    stringResource(R.string.grocery_where_entry_choose)
                } else {
                    stringResource(R.string.grocery_where_entry_sub, groceryNames(res, card.chains.map(::groceryChainName)))
                },
                leading = { LarderIcon(LarderIcons.PiggyBank, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                trailing = { LarderIcon(LarderIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                onClick = onWhere
            )
            LarderDivider()
        }
        LarderListItem(
            title = stringResource(R.string.grocery_order_entry, card.shop.displayName),
            supporting = if (card.compares) {
                stringResource(R.string.grocery_order_entry_sub, card.shop.site)
            } else {
                stringResource(R.string.grocery_search_entry_sub, card.shop.site)
            },
            leading = { LarderIcon(LarderIcons.ShoppingCart, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
            trailing = { LarderIcon(LarderIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            onClick = onOrder
        )
    }
}

/**
 * The FAB and its menu over the shopping list, placed by the root where Home's Scan goes
 * ([padding]: the same end and bottom). Tapping the FAB opens the menu above it over a scrim;
 * the scrim, Back, the FAB ("Close") or choosing a row closes it. With reduced motion everything
 * only fades. [card] null (empty list, no country) or [visible] false: nothing at all.
 */
@Composable
internal fun BoxScope.GroceryFabLayer(
    card: GroceryCard?,
    visible: Boolean,
    padding: PaddingValues,
    onWhere: () -> Unit,
    onOrder: () -> Unit,
    onFabHeight: (Int) -> Unit
) {
    val shown = visible && card != null
    var open by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(shown) { if (!shown) open = false }
    // Kept while the menu leaves, so its rows don't vanish before it has faded.
    var lastCard by remember { mutableStateOf(card) }
    if (card != null) lastCard = card
    val reduced = rememberReducedMotion()
    BackHandler(enabled = open && shown) { open = false }

    AnimatedVisibility(visible = open && shown, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.matchParentSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                .pointerInput(Unit) { detectTapGestures { open = false } }
                // Not a stop for TalkBack: the FAB ("Close") and Back close the menu.
                .clearAndSetSemantics { }
        )
    }
    AnimatedVisibility(
        visible = shown,
        enter = if (reduced) fadeIn() else fadeIn() + slideInVertically { it / 2 },
        exit = if (reduced) fadeOut() else fadeOut() + slideOutVertically { it / 2 },
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(padding)
    ) {
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(LarderSpace.s3)) {
            AnimatedVisibility(
                visible = open,
                enter = if (reduced) fadeIn() else fadeIn() + scaleIn(initialScale = 0.9f, transformOrigin = TransformOrigin(1f, 1f)),
                exit = if (reduced) fadeOut() else fadeOut() + scaleOut(targetScale = 0.9f, transformOrigin = TransformOrigin(1f, 1f))
            ) {
                lastCard?.let {
                    GroceryFabMenu(
                        card = it,
                        onWhere = { open = false; onWhere() },
                        onOrder = { open = false; onOrder() }
                    )
                }
            }
            GroceryFab(open = open, onToggle = { open = !open }, modifier = Modifier.onGloballyPositioned { onFabHeight(it.size.height) })
        }
    }
}

// --- Where to buy it ----------------------------------------------------------------------------

/** The pushed Where to buy it screen. Leaving it ends the visit: nothing priced is kept. */
@Composable
internal fun GroceryWhereScreen(holder: GroceryStateHolder, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val state by holder.uiState.collectAsStateWithLifecycle()
    val where = state.where
    DisposableEffect(holder) { onDispose { holder.closeWhere() } }
    val snackbars = LocalLarderSnackbars.current
    val context = LocalContext.current
    LaunchedEffect(state.event) {
        val event = state.event as? GroceryEvent.RepriceFailed ?: return@LaunchedEffect
        holder.consumeEvent()
        snackbars.show(
            context.getString(if (event.error == GroceryCallError.OFFLINE) R.string.grocery_reprice_offline else R.string.grocery_reprice_failed),
            null,
            null
        )
    }
    var pricesFor by remember { mutableStateOf<Pair<String, String?>?>(null) }
    var choosingChains by remember { mutableStateOf(false) }

    Scaffold(
        topBar = { LarderTopBar(title = stringResource(R.string.grocery_where_title), onBack = onBack) },
        modifier = modifier.fillMaxSize()
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (where == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LarderSpinner() }
            } else {
                GroceryWhereContent(
                    where = where,
                    onSaveChains = holder::saveChains,
                    onMaxShops = holder::setMaxShops,
                    onChangeChains = { choosingChains = true },
                    onRetry = holder::retryWhere,
                    onRow = { id, chain -> pricesFor = id to chain },
                    onOrderChain = holder::openOrderForChain
                )
            }
        }
    }

    val shownPrices = pricesFor?.let { (id, chain) -> where?.priced?.get(id)?.let { Triple(id, chain, it) } }
    if (where != null && shownPrices != null) {
        val (id, chain, item) = shownPrices
        val entry = where.entries.firstOrNull { it.id == id }
        if (entry != null) {
            LarderSheet(onDismissRequest = { pricesFor = null }, title = entry.productName) {
                GroceryPricesBody(
                    item = item,
                    mine = where.chains,
                    onNotThis = {
                        pricesFor = null
                        holder.openChooserForRow(id, chain)
                    },
                    onLeaveOut = {
                        pricesFor = null
                        holder.leaveOut(id)
                    }
                )
            }
        }
    }
    if (where != null && choosingChains) {
        LarderSheet(onDismissRequest = { choosingChains = false }, title = stringResource(R.string.grocery_your_shops)) {
            GroceryChainsBody(
                offered = where.offered,
                initial = where.chains.toSet(),
                lead = stringResource(R.string.grocery_chains_lead),
                onDone = { ticked ->
                    choosingChains = false
                    holder.saveChains(ticked)
                }
            )
        }
    }
}

@Composable
internal fun GroceryWhereContent(
    where: GroceryWhereState,
    onSaveChains: (Set<String>) -> Unit,
    onMaxShops: (Int) -> Unit,
    onChangeChains: () -> Unit,
    onRetry: () -> Unit,
    onRow: (String, String?) -> Unit,
    onOrderChain: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    when (where.phase) {
        WherePhase.OFFLINE -> ScreenError(
            icon = LarderIcons.CloudOff,
            title = stringResource(R.string.grocery_offline_title),
            message = stringResource(R.string.grocery_offline_message),
            modifier = modifier
        ) { LarderButton(stringResource(R.string.grocery_try_again), onRetry) }
        WherePhase.FAILED -> ScreenError(
            icon = LarderIcons.CircleAlert,
            title = stringResource(R.string.grocery_failed_title),
            message = stringResource(R.string.grocery_failed_message),
            modifier = modifier
        ) { LarderButton(stringResource(R.string.grocery_try_again), onRetry) }
        WherePhase.CHOOSE_CHAINS -> Column(
            modifier = modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = LarderSpace.s4)
                .padding(bottom = LarderSpace.s8),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(Modifier.widthIn(max = 640.dp).fillMaxWidth()) {
                Text(
                    stringResource(R.string.grocery_chains_question),
                    modifier = Modifier.padding(top = LarderSpace.s2, bottom = LarderSpace.s2).semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall
                )
                GroceryChainsBody(
                    offered = where.offered,
                    initial = emptySet(),
                    lead = stringResource(R.string.grocery_chains_lead),
                    onDone = onSaveChains
                )
            }
        }
        WherePhase.PRICING, WherePhase.READY -> WhereList(where, onMaxShops, onChangeChains, onRetry, onRow, onOrderChain, onSaveChains, modifier)
    }
}

@Composable
private fun WhereList(
    where: GroceryWhereState,
    onMaxShops: (Int) -> Unit,
    onChangeChains: () -> Unit,
    onRetry: () -> Unit,
    onRow: (String, String?) -> Unit,
    onOrderChain: (String) -> Unit,
    onSaveChains: (Set<String>) -> Unit,
    modifier: Modifier
) {
    val res = LocalContext.current.resources
    val accent = MaterialTheme.colorScheme.primary
    val result = where.result
    val nothingPriced = where.phase == WherePhase.READY && !where.busy && result != null && result.plan.groups.isEmpty()
    if (nothingPriced) {
        EmptyState(
            title = stringResource(R.string.grocery_none_title),
            message = stringResource(R.string.grocery_none_message),
            art = null,
            modifier = modifier
        ) {
            LarderButton(stringResource(R.string.grocery_change_shops), onChangeChains, style = LarderButtonStyle.Secondary)
        }
        return
    }
    val expanded = remember { mutableStateOf(setOf<String>()) }
    LazyColumn(modifier = modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        val column = Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = LarderSpace.s4)
        if (where.phase == WherePhase.PRICING) {
            item(key = "progress") {
                Column(column.padding(top = LarderSpace.s2), verticalArrangement = Arrangement.spacedBy(LarderSpace.s2)) {
                    Text(
                        stringResource(R.string.grocery_finding),
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Caption(
                        pluralStringResource(
                            R.plurals.grocery_finding_progress,
                            where.entries.size,
                            where.done,
                            where.entries.size,
                            groceryNames(res, where.chains.map(::groceryChainName))
                        )
                    )
                    LarderProgressBar()
                }
            }
        } else if (result != null) {
            if (where.busy) {
                item(key = "busy") {
                    LarderCallout(
                        kind = LarderCalloutKind.Warning,
                        icon = LarderIcons.Hourglass,
                        message = pluralStringResource(R.plurals.grocery_busy, where.entries.size, where.done, where.entries.size),
                        actionLabel = stringResource(R.string.grocery_try_again),
                        onAction = onRetry,
                        modifier = column.padding(top = LarderSpace.s2)
                    )
                }
            }
            item(key = "headline") {
                Column(column.padding(top = LarderSpace.s2), verticalArrangement = Arrangement.spacedBy(LarderSpace.s2)) {
                    Text(
                        text = headlineOf(res, where, accent),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    result.plan.saved?.let { saved ->
                        Caption(
                            stringResource(R.string.grocery_saved, ore(saved.ore), groceryChainName(saved.comparedWith)),
                            icon = LarderIcons.PiggyBank
                        )
                    }
                    result.secondShopWouldSaveOre?.let { Caption(stringResource(R.string.grocery_second_shop_small, ore(it))) }
                }
            }
        }
        item(key = "controls") {
            Column(column.padding(top = LarderSpace.s4), verticalArrangement = Arrangement.spacedBy(LarderSpace.s2)) {
                Text(
                    pluralStringResource(R.plurals.grocery_max_shops, where.maxShops, where.maxShops),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LarderSegmented(listOf(1, 2, 3), where.maxShops, onMaxShops, { it.toString() })
                LarderGroup {
                    LarderListItem(
                        title = stringResource(R.string.grocery_your_shops),
                        supporting = where.chains.joinToString(", ", transform = ::groceryChainName),
                        leading = { LarderIcon(LarderIcons.Store, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailing = {
                            Text(
                                stringResource(R.string.grocery_change),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        },
                        onClick = onChangeChains
                    )
                }
            }
        }
        if (where.phase == WherePhase.PRICING) {
            item(key = "pending") {
                LarderGroup(column.padding(top = LarderSpace.s4)) {
                    where.entries.forEachIndexed { index, entry ->
                        if (index > 0) LarderDivider()
                        LarderListItem(
                            title = entry.productName,
                            trailing = {
                                if (entry.id in where.priced) {
                                    LarderIcon(LarderIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                } else {
                                    LarderSpinner(Modifier.size(20.dp))
                                }
                            }
                        )
                    }
                }
            }
        } else if (result != null) {
            result.plan.groups.forEach { group ->
                item(key = "group-${group.chain}") {
                    PlanGroupCard(
                        group = group,
                        where = where,
                        showAll = group.chain in expanded.value,
                        onShowAll = { expanded.value = expanded.value + group.chain },
                        onRow = onRow,
                        onOrder = { onOrderChain(group.chain) },
                        modifier = column.padding(top = LarderSpace.s4)
                    )
                }
            }
            if (result.plan.notPriced.isNotEmpty()) {
                item(key = "notPriced") {
                    Column(column) {
                        SectionHeader(
                            stringResource(R.string.grocery_not_priced),
                            trailing = {
                                Text(
                                    result.plan.notPriced.size.toString(),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        )
                        LarderGroup {
                            result.plan.notPriced.forEachIndexed { index, line ->
                                if (index > 0) LarderDivider()
                                LarderListItem(title = line.name)
                            }
                        }
                    }
                }
            }
            item(key = "notes") {
                Column(column.padding(top = LarderSpace.s4, bottom = LarderSpace.s8), verticalArrangement = Arrangement.spacedBy(LarderSpace.s2)) {
                    Caption(stringResource(R.string.grocery_shelf_note), icon = LarderIcons.Info)
                    result.plan.groups.filter { groceryChainIsDeliveryOnly(it.chain) }.forEach {
                        Caption(stringResource(R.string.grocery_delivery_fee_note, groceryChainName(it.chain)), icon = LarderIcons.Truck)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanGroupCard(
    group: GroceryPlanGroup,
    where: GroceryWhereState,
    showAll: Boolean,
    onShowAll: () -> Unit,
    onRow: (String, String?) -> Unit,
    onOrder: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val name = groceryChainName(group.chain)
    LarderGroup(modifier) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s3),
            horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ChainMark(group.chain)
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                    if (groceryChainIsDeliveryOnly(group.chain)) {
                        Text(stringResource(R.string.grocery_delivery_only), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                    }
                }
                Text(
                    pluralStringResource(R.plurals.grocery_group_count, group.items.size, group.items.size) + " · " + ore(group.totalOre),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant
                )
            }
        }
        val rows = if (showAll || group.items.size <= GROUP_ROWS_SHOWN + 1) group.items else group.items.take(GROUP_ROWS_SHOWN)
        rows.forEach { line ->
            LarderDivider()
            val entry = where.entries.firstOrNull { it.id == line.key }
            val item = where.priced[line.key]
            val unit = item?.prices?.firstOrNull { it.chain == group.chain }?.priceNok
            val quantity = entry?.quantity?.coerceAtLeast(1) ?: 1
            PlanRow(
                name = line.name,
                product = item?.product?.let { p -> listOfNotNull(p.name, p.brand).joinToString(" · ") },
                price = ore(line.priceOre),
                each = if (quantity > 1 && unit != null) "$quantity × ${formatNok(unit)}" else null,
                repricing = line.key in where.repricing,
                onClick = { onRow(line.key, group.chain) }
            )
        }
        if (rows.size < group.items.size) {
            LarderDivider()
            LarderButton(
                stringResource(R.string.grocery_show_all, group.items.size),
                onShowAll,
                style = LarderButtonStyle.Text,
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (groceryOnlineShopOf(group.chain) != null) {
            LarderDivider()
            LarderListItem(
                title = stringResource(R.string.grocery_order_part, name),
                leading = { LarderIcon(LarderIcons.ShoppingCart, contentDescription = null, tint = scheme.primary) },
                trailing = { LarderIcon(LarderIcons.ChevronRight, contentDescription = null, tint = scheme.onSurfaceVariant) },
                onClick = onOrder
            )
        }
    }
}

@Composable
private fun PlanRow(name: String, product: String?, price: String, each: String?, repricing: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick, enabled = !repricing)
            .heightIn(min = 56.dp)
            .padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s2),
        horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
            product?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        if (repricing) {
            LarderSpinner(Modifier.size(20.dp))
        } else {
            Column(horizontalAlignment = Alignment.End) {
                Text(price, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                each?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant) }
            }
        }
    }
}

// --- A row's prices -------------------------------------------------------------------------------

@Composable
internal fun ColumnScope.GroceryPricesBody(item: GroceryPricedItem, mine: List<String>, onNotThis: () -> Unit, onLeaveOut: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    item.product?.let { product ->
        Text(product.name, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
        val details = listOfNotNull(product.brand, product.ean?.let { stringResource(R.string.grocery_barcode, it) }).joinToString(" · ")
        if (details.isNotEmpty()) Text(details, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
    }
    SectionHeader(stringResource(R.string.grocery_prices_heading))
    val (yours, others) = groceryRowPrices(item, mine)
    LarderGroup {
        (yours + others).forEachIndexed { index, price ->
            if (index > 0) LarderDivider()
            PriceRow(price, mine = price.chain in mine)
        }
    }
    Caption(stringResource(R.string.grocery_prices_note), modifier = Modifier.padding(top = LarderSpace.s2))
    Column(Modifier.fillMaxWidth().padding(top = LarderSpace.s4), verticalArrangement = Arrangement.spacedBy(LarderSpace.s1)) {
        LarderButton(stringResource(R.string.grocery_not_this_product), onNotThis, style = LarderButtonStyle.Secondary, modifier = Modifier.fillMaxWidth())
        LarderButton(stringResource(R.string.grocery_leave_out), onLeaveOut, style = LarderButtonStyle.Text, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun PriceRow(price: GroceryChainPrice, mine: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s2),
        horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ChainMark(price.chain, dimmed = !mine)
        Column(Modifier.weight(1f)) {
            Text(groceryChainName(price.chain), style = MaterialTheme.typography.bodyLarge, color = if (mine) scheme.onSurface else scheme.onSurfaceVariant)
            val notes = listOfNotNull(
                price.unitPriceLabel,
                if (mine) null else stringResource(R.string.grocery_not_your_shop)
            ).joinToString(" · ")
            if (notes.isNotEmpty()) Text(notes, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        Text(formatNok(price.priceNok), style = MaterialTheme.typography.titleMedium, color = if (mine) scheme.onSurface else scheme.onSurfaceVariant)
    }
}

// --- Your shops -----------------------------------------------------------------------------------

/** The chain list: every chain the server lists now, ticked ones first as stored. Done saves at once;
 *  with none ticked it says so and saves nothing. */
@Composable
internal fun ColumnScope.GroceryChainsBody(offered: List<String>, initial: Set<String>, lead: String, onDone: (Set<String>) -> Unit) {
    var ticked by rememberSaveable(offered, initial) { mutableStateOf(initial.toList()) }
    var tried by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    Text(lead, modifier = Modifier.padding(bottom = LarderSpace.s3), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
    LarderGroup {
        offered.forEachIndexed { index, chain ->
            if (index > 0) LarderDivider()
            val on = chain in ticked
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(value = on, role = Role.Checkbox) { ticked = if (it) ticked + chain else ticked - chain }
                    .heightIn(min = 56.dp)
                    .padding(start = LarderSpace.s4, end = LarderSpace.s1),
                horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ChainMark(chain)
                Column(Modifier.weight(1f)) {
                    Text(groceryChainName(chain), style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
                    if (groceryChainIsDeliveryOnly(chain)) {
                        Text(stringResource(R.string.grocery_delivery_only), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                }
                LarderTick(
                    checked = on,
                    onCheckedChange = { ticked = if (it) ticked + chain else ticked - chain },
                    contentDescription = groceryChainName(chain),
                    modifier = Modifier.clearAndSetSemantics { }
                )
            }
        }
    }
    if (tried && ticked.isEmpty()) {
        Text(
            stringResource(R.string.grocery_chains_none),
            modifier = Modifier.padding(top = LarderSpace.s2).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.error
        )
    }
    LarderButton(
        stringResource(R.string.grocery_done),
        onClick = {
            tried = true
            if (ticked.isNotEmpty()) onDone(ticked.toSet())
        },
        modifier = Modifier.fillMaxWidth().padding(top = LarderSpace.s4)
    )
}

// --- Not this product -----------------------------------------------------------------------------

@Composable
internal fun ColumnScope.GroceryChooserBody(
    chooser: GroceryChooserState,
    onSearch: (String) -> Unit,
    onSelect: (Int) -> Unit,
    onUse: () -> Unit,
    onCancel: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var query by rememberSaveable(chooser.entry.id) { mutableStateOf(chooser.query) }
    val chainName = groceryChainName(chooser.chainCode)
    LarderTextField(
        value = query,
        onValueChange = { query = it },
        label = null,
        placeholder = stringResource(R.string.grocery_search),
        leadingIcon = LarderIcons.Search,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch(query) })
    )
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = LarderSpace.s3)) {
        when {
            chooser.loading -> Box(Modifier.fillMaxWidth().padding(LarderSpace.s6), contentAlignment = Alignment.Center) { LarderSpinner() }
            chooser.error != null -> Caption(
                stringResource(if (chooser.error == GroceryCallError.OFFLINE) R.string.grocery_search_offline else R.string.grocery_search_failed, chainName),
                icon = LarderIcons.CloudOff
            )
            chooser.candidates.isEmpty() -> Caption(stringResource(R.string.grocery_search_none, chainName), icon = LarderIcons.SearchX)
            else -> LarderGroup(Modifier.selectableGroup()) {
                chooser.candidates.forEachIndexed { index, candidate ->
                    if (index > 0) LarderDivider()
                    val selected = chooser.selected == index
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = selected, role = Role.RadioButton) { onSelect(index) }
                            .heightIn(min = 56.dp)
                            .padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s2),
                        horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioMark(selected)
                        Column(Modifier.weight(1f)) {
                            Text(
                                listOfNotNull(candidate.name, candidate.brand).joinToString(" · "),
                                style = MaterialTheme.typography.bodyLarge,
                                color = scheme.onSurface
                            )
                            Text(
                                candidate.priceNok?.let { stringResource(R.string.grocery_candidate_price, formatNok(it), chainName) }
                                    ?: stringResource(R.string.grocery_candidate_at, chainName),
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
    Caption(
        stringResource(R.string.grocery_choice_remembered, chooser.entry.productName),
        modifier = Modifier.padding(top = LarderSpace.s3)
    )
    Column(Modifier.fillMaxWidth().padding(top = LarderSpace.s3), verticalArrangement = Arrangement.spacedBy(LarderSpace.s1)) {
        LarderButton(stringResource(R.string.grocery_use_product), onUse, enabled = chooser.selected != null, modifier = Modifier.fillMaxWidth())
        LarderButton(stringResource(R.string.grocery_cancel), onCancel, style = LarderButtonStyle.Text, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun RadioMark(selected: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier.size(20.dp).border(2.dp, if (selected) scheme.primary else scheme.outline, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (selected) Box(Modifier.size(10.dp).background(scheme.primary, CircleShape))
    }
}

// --- Ordering online ------------------------------------------------------------------------------

@Composable
internal fun ColumnScope.GroceryOrderBody(
    order: GroceryOrderState,
    onToggle: (String) -> Unit,
    onOpen: (String) -> Unit,
    onProduct: (String) -> Unit,
    onRemove: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val session = order.session
    val shop = session.provider
    val searching = !session.catalogEnabled
    Text(
        pluralStringResource(
            if (order.fromPlan) R.plurals.grocery_order_from_plan else R.plurals.grocery_order_from_list,
            session.lines.size,
            session.lines.size
        ),
        modifier = Modifier.padding(bottom = LarderSpace.s3),
        style = MaterialTheme.typography.bodyMedium,
        color = scheme.onSurfaceVariant
    )
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        LarderGroup {
            session.lines.forEachIndexed { index, line ->
                if (index > 0) LarderDivider()
                OrderRow(line, shop, onToggle = { onToggle(line.entry.id) }, onOpen = { onOpen(line.entry.id) }, onProduct = { onProduct(line.entry.id) }, canChoose = session.catalogEnabled && !order.fromPlan)
            }
        }
        session.estimatedTotalNok()?.let { total ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s3),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.grocery_estimated_total), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Text(formatNok(total), style = MaterialTheme.typography.titleMedium)
            }
        }
        val notFound = session.lines.filter { !it.isLoading && it.outcome is GroceryMatchOutcome.SearchFallback }.map { it.entry.productName }
        if (!searching && notFound.isNotEmpty()) {
            val res = LocalContext.current.resources
            Caption(
                pluralStringResource(R.plurals.grocery_order_not_found, notFound.size, groceryNames(res, notFound.take(3), notFound.size - minOf(3, notFound.size)), shop.displayName, shop.site),
                modifier = Modifier.padding(top = LarderSpace.s2)
            )
        }
        if (order.offline || session.lines.any { it.outcome is GroceryMatchOutcome.RateLimited }) {
            Caption(stringResource(R.string.grocery_order_offline, shop.site), icon = LarderIcons.CloudOff, modifier = Modifier.padding(top = LarderSpace.s2))
        }
        Caption(
            stringResource(if (searching) R.string.grocery_search_note else R.string.grocery_order_note, shop.site),
            icon = LarderIcons.Info,
            modifier = Modifier.padding(top = LarderSpace.s2)
        )
    }
    Column(Modifier.fillMaxWidth().padding(top = LarderSpace.s3), verticalArrangement = Arrangement.spacedBy(LarderSpace.s1)) {
        val next = session.nextUnopenedLine()
        if (next != null) {
            val first = session.openedCount == 0
            LarderButton(
                stringResource(
                    when {
                        searching && first -> R.string.grocery_search_first
                        searching -> R.string.grocery_search_next
                        first -> R.string.grocery_open_first
                        else -> R.string.grocery_open_next
                    },
                    next.entry.productName
                ),
                onClick = { onOpen(next.entry.id) },
                leadingIcon = LarderIcons.ExternalLink,
                modifier = Modifier.fillMaxWidth(),
                maxLines = 1
            )
        }
        val removable = session.removableEntryIds().size
        if (removable > 0) {
            LarderButton(
                pluralStringResource(R.plurals.grocery_order_remove, removable, removable),
                onRemove,
                style = if (next == null) LarderButtonStyle.Primary else LarderButtonStyle.Secondary,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun OrderRow(line: GroceryOrderLine, shop: GroceryProvider, onToggle: () -> Unit, onOpen: () -> Unit, onProduct: () -> Unit, canChoose: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val dim = !line.included
    val candidate = line.selectedCandidate
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(end = LarderSpace.s3, top = LarderSpace.s1, bottom = LarderSpace.s1),
        horizontalArrangement = Arrangement.spacedBy(LarderSpace.s1),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LarderTick(checked = line.included, onCheckedChange = { onToggle() }, contentDescription = stringResource(R.string.grocery_order_include, line.entry.productName))
        Column(
            Modifier
                .weight(1f)
                .then(if (canChoose && candidate != null) Modifier.clickable(onClick = onProduct) else Modifier)
                .padding(vertical = LarderSpace.s1)
        ) {
            Text(line.entry.productName, style = MaterialTheme.typography.bodyLarge, color = if (dim) scheme.onSurfaceVariant else scheme.onSurface)
            val supporting = when {
                line.isLoading -> stringResource(R.string.grocery_order_finding, shop.displayName)
                candidate != null -> listOfNotNull(candidate.name, candidate.brand).joinToString(" · ")
                else -> stringResource(R.string.grocery_search_site, shop.site)
            }
            Text(supporting, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (line.openedInStore) {
                Row(horizontalArrangement = Arrangement.spacedBy(LarderSpace.s1), verticalAlignment = Alignment.CenterVertically) {
                    LarderIcon(LarderIcons.Check, contentDescription = null, tint = scheme.primary, size = 16.dp)
                    Text(stringResource(R.string.grocery_opened), style = MaterialTheme.typography.labelMedium, color = scheme.primary)
                }
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(LarderSpace.s1)) {
            line.lineEstimatedNok?.let { total ->
                Text(formatNok(total), style = MaterialTheme.typography.titleMedium, color = if (dim) scheme.onSurfaceVariant else scheme.onSurface)
                val quantity = line.entry.quantity.coerceAtLeast(1)
                if (quantity > 1) candidate?.priceNok?.let { Text("($quantity × ${formatNok(it)})", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant) }
            }
            if (line.isLoading) {
                LarderSpinner(Modifier.size(20.dp))
            } else {
                val matched = candidate != null
                LarderButton(
                    stringResource(
                        when {
                            !matched -> R.string.grocery_search_button
                            line.openedInStore -> R.string.grocery_open_again
                            else -> R.string.grocery_open
                        }
                    ),
                    onOpen,
                    style = if (line.openedInStore) LarderButtonStyle.Text else LarderButtonStyle.Outline,
                    enabled = line.included
                )
            }
        }
    }
}

// --- The sheets over every screen -----------------------------------------------------------------

/** The order sheet and the product chooser, wherever they were opened. [onRemovedFromPlan] after
 *  "Remove N ordered items" from Where to buy it (the list is shown again). */
@Composable
internal fun GroceryOverlays(holder: GroceryStateHolder, onRemovedFromPlan: () -> Unit) {
    val state by holder.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbars = LocalLarderSnackbars.current
    val order = state.order
    if (order != null) {
        val title = stringResource(
            if (order.session.catalogEnabled) R.string.grocery_order_title else R.string.grocery_search_title,
            order.session.provider.displayName
        )
        LarderSheet(onDismissRequest = holder::closeOrder, title = title, scrollable = false) {
            GroceryOrderBody(
                order = order,
                onToggle = holder::toggleOrderLine,
                onOpen = { id ->
                    holder.openOrderLine(id)?.let { url ->
                        if (!openInBrowser(context, url)) snackbars.show(context.getString(R.string.grocery_no_browser), null, null)
                    }
                },
                onProduct = holder::openChooserForOrderLine,
                onRemove = {
                    val fromPlan = order.fromPlan
                    val removed = holder.removeOrdered()
                    if (removed.isNotEmpty()) {
                        snackbars.show(
                            context.resources.getQuantityString(R.plurals.grocery_order_removed, removed.size, removed.size),
                            context.getString(R.string.undo_action)
                        ) { holder.restoreRemoved(removed) }
                    }
                    if (fromPlan) onRemovedFromPlan()
                }
            )
        }
    }
    val chooser = state.chooser
    if (chooser != null) {
        LarderSheet(
            onDismissRequest = holder::closeChooser,
            title = stringResource(R.string.grocery_chooser_title, chooser.entry.productName),
            scrollable = false
        ) {
            GroceryChooserBody(chooser, holder::searchChooser, holder::selectCandidate, holder::useChosen, holder::closeChooser)
        }
    }
}

// --- Previews (fixed sample data: GroceryDemo, 12 Dec 2026) ----------------------------------------

@Composable
private fun WherePreview(where: GroceryWhereState) = LarderPreview {
    Box(Modifier.heightIn(max = 1400.dp)) {
        GroceryWhereContent(where, {}, {}, {}, {}, { _, _ -> }, {})
    }
}

/** The shopping list's FAB: open for a tester (Where to buy it and Order online), open for everyone
 *  else (the order row alone, worded as a search), and closed. */
@PreviewLightDark
@Composable
internal fun GroceryFabMenuPreview() = LarderPreview {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(LarderSpace.s3)) {
        GroceryFabMenu(GroceryCard(GroceryProviderRegistry.MENY_NO, compares = true, chains = GroceryDemo.myChains), {}, {})
        GroceryFab(open = true, onToggle = {})
        GroceryFabMenu(GroceryCard(GroceryProviderRegistry.MENY_NO, compares = false, chains = emptyList()), {}, {})
        GroceryFab(open = true, onToggle = {})
        GroceryFab(open = false, onToggle = {})
    }
}

@PreviewLightDark
@Composable
internal fun GroceryWhereTwoShopsPreview() = WherePreview(GroceryDemo.where())

@PreviewLightDark
@Composable
internal fun GroceryWhereOneShopPreview() = WherePreview(GroceryDemo.where(maxShops = 1))

@PreviewLightDark
@Composable
internal fun GroceryWherePricingPreview() = WherePreview(
    GroceryDemo.where(phase = WherePhase.PRICING, priced = GroceryDemo.priced.filterKeys { it in setOf("helmelk", "egg", "norvegia", "yoghurt", "kaffe") })
)

@PreviewLightDark
@Composable
internal fun GroceryWhereBusyPreview() = WherePreview(
    GroceryDemo.where(busy = true, priced = GroceryDemo.priced.filterKeys { it in setOf("helmelk", "egg", "norvegia", "yoghurt", "kaffe") })
)

@PreviewLightDark
@Composable
internal fun GroceryWhereChooseChainsPreview() = WherePreview(GroceryDemo.where(phase = WherePhase.CHOOSE_CHAINS, mine = emptyList()))

@PreviewLightDark
@Composable
internal fun GroceryWhereOfflinePreview() = WherePreview(GroceryDemo.where(phase = WherePhase.OFFLINE, priced = emptyMap()))

@PreviewLightDark
@Composable
internal fun GroceryPricesPreview() = LarderPreview {
    Column { GroceryPricesBody(GroceryDemo.priced.getValue("yoghurt"), GroceryDemo.myChains, {}, {}) }
}

@PreviewLightDark
@Composable
internal fun GroceryChooserPreview() = LarderPreview {
    Column {
        GroceryChooserBody(
            GroceryChooserState(
                entry = GroceryDemo.entries[3],
                target = com.foodtracker.grocery.GroceryChooserFor.WHERE,
                chainCode = "MENY_NO",
                query = "Yoghurt skogsbær",
                loading = false,
                candidates = GroceryDemo.candidates,
                selected = 0
            ),
            {}, {}, {}, {}
        )
    }
}

@PreviewLightDark
@Composable
internal fun GroceryChainsPreview() = LarderPreview {
    Column { GroceryChainsBody(GroceryDemo.chains, GroceryDemo.myChains.toSet(), "Where to buy it compares only these.", {}) }
}

/** The design's order sheet: Meny's part of the plan, three rows opened. */
internal fun groceryDemoOrder(opened: Int = 3, fromPlan: Boolean = true, catalog: Boolean = true): GroceryOrderState {
    val shop = GroceryProviderRegistry.MENY_NO
    val entries = if (fromPlan) GroceryDemo.entries.filter { it.id !in setOf("yoghurt", "oppvask") } else GroceryDemo.entries
    val lines = entries.mapIndexed { index, entry: ShoppingListEntry ->
        val item = GroceryDemo.priced[entry.id]
        val product = item?.product
        val price = item?.prices?.firstOrNull { it.chain == "MENY_NO" }
        GroceryOrderLine(
            entry = entry,
            outcome = when {
                !catalog || product == null -> GroceryMatchOutcome.SearchFallback(shop.searchUrl(entry.productName))
                else -> GroceryMatchOutcome.Matched(
                    listOf(
                        com.foodtracker.grocery.GroceryProductCandidate(
                            id = product.ean ?: product.name,
                            name = product.name,
                            brand = product.brand,
                            ean = product.ean,
                            priceNok = price?.priceNok,
                            url = price?.url ?: shop.searchUrl(product.name)
                        )
                    )
                )
            },
            openedInStore = index < opened
        )
    }
    return GroceryOrderState(GroceryOrderSession(shop, lines, catalogEnabled = catalog), fromPlan = fromPlan)
}

@PreviewLightDark
@Composable
internal fun GroceryOrderPreview() = LarderPreview {
    Column { GroceryOrderBody(groceryDemoOrder(), {}, {}, {}, {}) }
}

@PreviewLightDark
@Composable
internal fun GroceryOrderListPreview() = LarderPreview {
    Column { GroceryOrderBody(groceryDemoOrder(opened = 0, fromPlan = false), {}, {}, {}, {}) }
}

@PreviewLightDark
@Composable
internal fun GrocerySearchListPreview() = LarderPreview {
    Column { GroceryOrderBody(groceryDemoOrder(opened = 0, fromPlan = false, catalog = false), {}, {}, {}, {}) }
}
