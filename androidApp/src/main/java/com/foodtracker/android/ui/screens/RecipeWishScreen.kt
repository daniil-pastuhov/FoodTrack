package com.foodtracker.android.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foodtracker.android.R
import com.foodtracker.android.ui.design.LarderButton
import com.foodtracker.android.ui.design.LarderButtonStyle
import com.foodtracker.android.ui.design.LarderGroup
import com.foodtracker.android.ui.design.LarderTextField
import com.foodtracker.android.ui.design.LarderTopBar
import com.foodtracker.android.ui.navigation.LarderRoute
import com.foodtracker.android.ui.navigation.LocalLarderNavigator
import com.foodtracker.android.ui.navigation.LocalLarderSnackbars
import com.foodtracker.android.ui.theme.LarderSpace
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.android.util.buildRecipePrompt
import com.foodtracker.android.util.copyRecipePrompt
import com.foodtracker.android.util.shareRecipePrompt
import com.foodtracker.model.ExpiryStatus
import com.foodtracker.model.PantryItem
import com.foodtracker.recipe.AccountKind
import com.foodtracker.recipe.AccountState
import com.foodtracker.recipe.OnDeviceAvailability
import com.foodtracker.recipe.PaidUiState
import com.foodtracker.recipe.RecipeMode
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.recipe.RecipeUiState
import com.foodtracker.recipe.wireWish
import com.foodtracker.recipe.wishCounter
import com.foodtracker.viewmodel.PantryRow
import kotlinx.datetime.LocalDate

/** The tab's state as "Describe what you want" offers it: one recipe, never a menu, the server
 *  only when it reads a wish ([RecipeUiState.forWish]). */
internal fun wishState(state: RecipeUiState): RecipeUiState = state.copy(mode = RecipeMode.RECIPE, forWish = true)

/**
 * "Describe what you want" (owner's decisions 2026-12-05): the person's wish in their own words,
 * what it cooks with (the form's ticked items, Change opens the form), and the form's own action
 * group for one recipe ([RouteActions]), every route carrying the wish. The primary stays off,
 * under "Say what you'd like first.", while the wish is empty. The wish is a draft of this screen
 * only ([RecipeUiState.wish]): never stored.
 */
@Composable
fun RecipeWishScreen(
    stateHolder: RecipeStateHolder,
    bottomClearance: Dp,
    onBack: () -> Unit
) {
    val tab by stateHolder.uiState.collectAsStateWithLifecycle()
    val state = wishState(tab)
    val context = LocalContext.current
    val snackbars = LocalLarderSnackbars.current
    val navigator = LocalLarderNavigator.current
    val copiedMessage = stringResource(R.string.recipe_prompt_copied)
    LifecycleResumeEffect(stateHolder) {
        stateHolder.refresh()
        stateHolder.onRecipeTabShown()
        stateHolder.setOnScreen(true)
        onPauseOrDispose { stateHolder.setOnScreen(false) }
    }
    RecipeEventEffect(
        state = state,
        stateHolder = stateHolder,
        onRetryDevice = stateHolder::generateAgainOnDevice,
        onRetryServer = stateHolder::generateAgainOnServer
    )

    fun prompt(): String = buildRecipePrompt(
        context,
        state.selectedRows.map { it.item },
        state.config,
        state.allergens,
        otherItems = if (state.options.sendAllItems) state.otherRows.map { it.item } else emptyList(),
        staples = state.stapleNames,
        wish = state.wish
    )

    RecipeWishContent(
        state = state,
        bottom = bottomClearance,
        onBack = onBack,
        onWish = stateHolder::setWish,
        onChange = { navigator.navigate(LarderRoute.RecipeForm) },
        actions = RecipeTabActions(
            onGenerateServer = { stateHolder.generateOnServer(tab.wish) },
            onRetryServer = stateHolder::retryServer,
            onRetryPurchases = stateHolder::retryPurchases,
            onBuy = stateHolder::openPacks,
            onGenerateOnDevice = { stateHolder.generateOnDevice(tab.wish) },
            onStop = stateHolder::stopWriting,
            onShare = { shareRecipePrompt(context, prompt()) },
            onCopy = {
                copyRecipePrompt(context, prompt())
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) snackbars.show(copiedMessage, null, null)
            },
            onOpenSettings = { navigator.navigate(LarderRoute.RecipeSettings) },
            onWelcome = stateHolder::openWelcome,
            onOpenPictures = stateHolder::openPictures,
            onPictureLevel = stateHolder::setPictureLevel,
            onDismissPictures = stateHolder::dismissPictures
        )
    )

    RecipePaidOverlays(state, stateHolder)
}

@Composable
internal fun RecipeWishContent(
    state: RecipeUiState,
    bottom: Dp,
    onBack: () -> Unit,
    onWish: (String) -> Unit,
    onChange: () -> Unit,
    actions: RecipeTabActions
) {
    Scaffold(
        topBar = { LarderTopBar(title = stringResource(R.string.recipe_new_wish_title), onBack = onBack) },
        containerColor = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()), contentAlignment = Alignment.TopCenter) {
            if (RecipeWritingState(state, bottom, actions.onStop)) return@Box
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = LarderSpace.s4, end = LarderSpace.s4, top = LarderSpace.s2, bottom = bottom),
                verticalArrangement = Arrangement.spacedBy(LarderSpace.s3)
            ) {
                RecipeCallouts(state, actions)
                LarderTextField(
                    value = state.wish,
                    onValueChange = onWish,
                    label = stringResource(R.string.recipe_wish_label),
                    placeholder = stringResource(R.string.recipe_wish_placeholder),
                    singleLine = false,
                    minLines = 3,
                    counter = wishCounter(state.wish),
                    modifier = Modifier.fillMaxWidth()
                )
                CookingWith(state, onChange)
                // Pictures as remembered, drawn as on the form; only while the server writes this.
                val pictures = state.pictures
                if (pictures.shown) {
                    LarderGroup { PicturesRow(pictures, state.paid.costs, state.paid.balance ?: 0, actions.onOpenPictures) }
                }
                RouteActions(
                    state = state,
                    actions = actions,
                    blockedHint = if (wireWish(state.wish) == null) stringResource(R.string.recipe_wish_needed) else null,
                    serverCaption = stringResource(R.string.recipe_wish_server_note)
                )
            }
        }
    }
    if (state.picturesSheet && state.pictures.shown) {
        PicturesSheet(state.pictures, state.paid.costs, state.paid.balance ?: 0, onSelect = actions.onPictureLevel, onDismiss = actions.onDismissPictures)
    }
}

/** "Cooking with: Leeks, Mushrooms, Cream": the form's ticked items, with Change to the form. */
@Composable
private fun CookingWith(state: RecipeUiState, onChange: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2)) {
        val names = state.selectedRows.joinToString(", ") { it.item.name }
        Text(
            text = stringResource(R.string.recipe_wish_cooking_with, if (names.isEmpty()) "—" else isolated(names)),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LarderButton(
            text = stringResource(R.string.recipe_wish_change),
            onClick = onChange,
            style = LarderButtonStyle.Text,
            maxLines = 1
        )
    }
}

// --- Previews ---------------------------------------------------------------------------------

private val wishToday = LocalDate(2026, 11, 4)

private fun wishRow(id: String, name: String, days: Int) = PantryRow(
    item = PantryItem(id = id, name = name, expiryDate = LocalDate.fromEpochDays(wishToday.toEpochDays() + days), addedDate = wishToday),
    daysRemaining = days,
    status = ExpiryStatus.compute(days, 3),
    categoryDisplayName = null,
    sortName = name.lowercase()
)

private fun wishPreviewState(wish: String, balance: Int? = null, takesWish: Boolean = true, device: Boolean = false) = wishState(
    RecipeUiState(
        isLoading = false,
        rows = listOf(wishRow("1", "Leeks", 1), wishRow("2", "Mushrooms", 2), wishRow("3", "Double cream", 3), wishRow("4", "Eggs", 9)),
        onDeviceAvailability = if (device) OnDeviceAvailability.AVAILABLE else OnDeviceAvailability.UNSUPPORTED,
        onDeviceSupportsLanguage = true,
        wish = wish,
        paid = if (balance == null) {
            PaidUiState()
        } else {
            PaidUiState(available = true, balance = balance, account = AccountState(AccountKind.ANONYMOUS), takesWish = takesWish)
        }
    )
)

@Composable
private fun WishPreview(state: RecipeUiState) = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) {
        RecipeWishContent(state, 24.dp, {}, {}, {}, RecipeTabActions())
    }
}

/** A server that reads wishes, with sparks: the server leads, with the privacy line under it. */
@PreviewLightDark
@Composable
internal fun RecipeWishServerPreview() = WishPreview(wishPreviewState("Something warm, no oven, a bit spicy", balance = 12, device = true))

@Preview(widthDp = 820, heightDp = 1180)
@Composable
internal fun RecipeWishTabletPreview() = WishPreview(wishPreviewState("Something warm, no oven, a bit spicy", balance = 12, device = true))

/** Nothing said yet: the primary is off, under "Say what you'd like first." */
@PreviewLightDark
@Composable
internal fun RecipeWishEmptyPreview() = WishPreview(wishPreviewState("", balance = 12))

/** A server from before wishes: no server route here, the free ways carry the wish. */
@Preview
@Composable
internal fun RecipeWishOldServerPreview() = WishPreview(wishPreviewState("Something warm, no oven", balance = 12, takesWish = false, device = true))

@Preview
@Composable
internal fun RecipeWishSharePreview() = WishPreview(wishPreviewState("Something warm, no oven"))

/** Near the cap: the counter shows. */
@Preview(fontScale = 2f, widthDp = 320, heightDp = 1400)
@Composable
internal fun RecipeWishLargeTextPreview() = WishPreview(wishPreviewState("Something warm and filling. ".repeat(10).trim(), balance = 12))
