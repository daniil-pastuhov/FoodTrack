package com.foodtracker.android.ui.screens

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.foodtracker.android.BuildConfig
import com.foodtracker.android.R
import com.foodtracker.android.ui.design.GoogleSignInButton
import com.foodtracker.android.ui.design.LarderButton
import com.foodtracker.android.ui.design.LarderButtonStyle
import com.foodtracker.android.ui.design.LarderCallout
import com.foodtracker.android.ui.design.LarderCalloutKind
import com.foodtracker.android.ui.design.LarderDialog
import com.foodtracker.android.ui.design.LarderIcon
import com.foodtracker.android.ui.design.LarderIcons
import com.foodtracker.android.ui.design.LarderSheet
import com.foodtracker.android.ui.design.LarderTabularNumbers
import com.foodtracker.android.ui.navigation.LocalLarderSnackbars
import com.foodtracker.android.ui.navigation.LocalReviewPrompter
import com.foodtracker.android.ui.theme.LarderRadius
import com.foodtracker.android.ui.theme.LarderSize
import com.foodtracker.android.ui.theme.LarderSpace
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.recipe.BuySheet
import com.foodtracker.recipe.ConsentPrompt
import com.foodtracker.recipe.MergePrompt
import com.foodtracker.recipe.PaidEvent
import com.foodtracker.recipe.PurchaseRejection
import com.foodtracker.recipe.RecipeCosts
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.recipe.RecipeUiState
import com.foodtracker.recipe.SignInProvider
import com.foodtracker.recipe.StorePack
import com.foodtracker.recipe.WelcomeHint
import com.foodtracker.recipe.WelcomeKind
import com.foodtracker.recipe.WelcomeOutcome
import com.foodtracker.recipe.recipePackSavingBadge
import com.foodtracker.recipe.recipePackSavingPercents
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Currency

/** The provider's own name, the same in every language. */
internal fun signInProviderName(provider: SignInProvider): String = when (provider) {
    SignInProvider.GOOGLE -> "Google"
    SignInProvider.APPLE -> "Apple"
}

/** "N sparks", with the language's plural. */
internal fun recipeCount(resources: Resources, count: Int): String =
    resources.getQuantityString(R.plurals.recipe_cost_recipes, count, count)

/** What a pack is and what a menu takes from it, with the server's costs: a menu set's range
 *  when the server writes them, else what a 3-day menu takes. */
internal fun recipePacksBody(resources: Resources, costs: RecipeCosts, importCost: Int? = null): String =
    (
        costs.menuSetRange?.let { range ->
            resources.getQuantityString(R.plurals.recipe_packs_body_sets, range.last, range.first, range.last)
        } ?: resources.getString(R.string.recipe_packs_body, recipeCount(resources, costs.menu2), recipeCount(resources, costs.menu3))
    ) + recipePictureCostLines(resources, costs) +
        // A recipe read from photos, where the server reads them.
        (importCost?.let { " " + resources.getString(R.string.recipe_buy_import, recipeCount(resources, it)) } ?: "")

/** " A recipe with a picture of the dish, made by AI, takes 2 sparks. With pictures of tricky
 *  steps too, it takes 3 recipes.": one sentence per level the server prices, nothing without a
 *  price (How recipes work and the Buy sheet). Starts with a space when not empty. */
internal fun recipePictureCostLines(resources: Resources, costs: RecipeCosts): String = buildString {
    costs.recipeImage?.let { append(' ').append(resources.getString(R.string.recipe_image_cost_line, recipeCount(resources, it))) }
    costs.recipeImageSteps?.let { append(' ').append(resources.getString(R.string.recipe_image_steps_cost_line, recipeCount(resources, it))) }
}

/** The store price of one recipe in a pack, worked out from the pack's store price and never
 *  hard-coded: "£0.16 each". */
internal fun recipePackEachPrice(resources: Resources, pack: StorePack): String? {
    if (pack.recipes <= 0 || pack.priceMicros <= 0) return null
    val currency = runCatching { Currency.getInstance(pack.currencyCode) }.getOrNull() ?: return null
    val each = BigDecimal.valueOf(pack.priceMicros)
        .divide(BigDecimal.valueOf(1_000_000L * pack.recipes), currency.defaultFractionDigits.coerceAtLeast(0), RoundingMode.HALF_UP)
    val locale = resources.configuration.locales[0]
    val format = NumberFormat.getCurrencyInstance(locale).apply { this.currency = currency }
    return resources.getString(R.string.recipe_pack_each, format.format(each))
}

/** The count in the bar: what is left of the packs, and the way to buy more. */
@Composable
internal fun RecipeBalanceChip(balance: Int, onClick: (() -> Unit)?) {
    // "Buy more" only where the chip buys: not while buying is off (blocked, paused, waiting).
    val description = stringResource(if (onClick != null) R.string.recipe_balance_description else R.string.recipe_balance_only_description, balance)
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .padding(end = LarderSpace.s1)
            .heightIn(min = LarderSize.touch)
            .clip(RoundedCornerShape(percent = 50))
            .background(scheme.primaryContainer)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(horizontal = LarderSpace.s3),
        horizontalArrangement = Arrangement.spacedBy(LarderSpace.s1),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LarderIcon(LarderIcons.Ticket, contentDescription = null, size = 18.dp, tint = scheme.onPrimaryContainer)
        Text(text = balance.toString(), style = MaterialTheme.typography.labelLarge, color = scheme.onPrimaryContainer)
    }
}

/**
 * Everything about packs and the account that floats over a screen: the pack sheet, the
 * rejected-purchase dialog, the "join these recipes" question, and the snackbars for what the
 * purchase and the account just did. Shown by the Recipe tab and Recipe settings, the two places
 * a purchase or a sign-in starts.
 */
@Composable
internal fun RecipePaidOverlays(state: RecipeUiState, stateHolder: RecipeStateHolder) {
    val paid = state.paid
    val snackbars = LocalLarderSnackbars.current
    val resources = LocalContext.current.resources
    val event = paid.event
    val reviewPrompter = LocalReviewPrompter.current
    LaunchedEffect(event) {
        reviewPrompter?.onPaidEvent(event)
        val message = when (event) {
            is PaidEvent.RecipesAdded -> resources.getQuantityString(R.plurals.recipe_added, event.count, event.count)
            PaidEvent.SignInFailed -> resources.getString(R.string.recipe_sign_in_failed)
            PaidEvent.SignInInUse -> resources.getString(R.string.recipe_sign_in_in_use)
            PaidEvent.AccountDeleted -> resources.getString(R.string.recipe_account_deleted)
            PaidEvent.DeviceDataDeleted -> resources.getString(R.string.recipe_device_data_deleted)
            PaidEvent.DeletionWaitsForPurchase -> resources.getString(R.string.recipe_delete_waits_for_purchase)
            PaidEvent.AccountActionFailed -> resources.getString(R.string.recipe_account_action_failed)
            PaidEvent.AccountBusy -> resources.getString(R.string.recipe_account_busy)
            is PaidEvent.Merged -> recipeMergedMessage(resources, event.moved)
            is PaidEvent.EarlierSaved ->
                resources.getString(if (event.menu) R.string.recipe_earlier_menu_saved else R.string.recipe_earlier_recipe_saved)
            is PaidEvent.EarlierRefused -> resources.getQuantityString(R.plurals.recipe_earlier_refused, event.taken, event.taken)
            is PaidEvent.Welcome -> welcomeOutcomeMessage(resources, event.outcome)
            null -> null
        }
        if (message != null && event == PaidEvent.SignInFailed && paid.welcomeSheet?.signInFailed == true) {
            // Said inside the free recipes' sign-in sheet, which stays open (WelcomeSignInBody).
            stateHolder.consumePaidEvent()
        } else if (message != null) {
            stateHolder.consumePaidEvent()
            // A claim that didn't reach our server can be asked again: it never grants twice.
            if (event is PaidEvent.Welcome && event.outcome == WelcomeOutcome.NotReached) {
                snackbars.show(message, resources.getString(R.string.recipe_try_again)) { stateHolder.claimWelcome() }
            } else {
                snackbars.show(message, null, null)
            }
        }
    }

    paid.sheet?.let { sheet ->
        // As it was when the sheet opened: an open sheet never changes under the person.
        val welcome = remember { paid.welcome }
        BuyRecipesSheet(
            sheet = sheet,
            providers = paid.providers,
            costs = paid.costs,
            welcome = welcome,
            importCost = paid.importTerms?.cost,
            actions = BuySheetActions(
                onSelect = stateHolder::selectPack,
                onContinue = stateHolder::continuePurchase,
                onWithoutAccount = stateHolder::buyWithoutAccount,
                onWithAccount = stateHolder::buyWithAccount,
                onBack = stateHolder::backToPacks,
                onRetry = stateHolder::openPacks,
                onDismiss = stateHolder::dismissPacks,
                onWelcome = stateHolder::openWelcome
            )
        )
    }

    paid.welcomeSheet?.let { sheet ->
        WelcomeSignInSheet(sheet, paid.providers, onSignIn = stateHolder::welcomeSignIn, onDismiss = stateHolder::dismissWelcomeSheet)
    }

    if (paid.welcomeAlready) {
        WelcomeAlreadyDialog(
            onClose = stateHolder::dismissWelcomeAlready,
            onPacks = if (paid.canBuy) {
                {
                    stateHolder.dismissWelcomeAlready()
                    stateHolder.openPacks()
                }
            } else {
                null
            }
        )
    }

    paid.rejection?.let { rejection ->
        LarderDialog(
            title = stringResource(R.string.recipe_rejected_title),
            text = stringResource(
                when (rejection) {
                    PurchaseRejection.REFUSED -> R.string.recipe_rejected_body
                    PurchaseRejection.WRONG_BUILD -> R.string.recipe_rejected_build_body
                }
            ),
            confirmLabel = stringResource(R.string.recipe_ok),
            onConfirm = stateHolder::dismissRejectedPurchase,
            onDismissRequest = stateHolder::dismissRejectedPurchase
        )
    }

    // Allergens are health data: what is sent, why, to whom, and that it isn't kept, before the
    // first server request that carries them (AllergenConsent.kt). Dismissing is not agreeing.
    paid.consentPrompt?.let { prompt ->
        LarderDialog(
            title = stringResource(R.string.recipe_allergen_consent_title),
            text = stringResource(R.string.recipe_allergen_consent_body, isolatedList(state.allergens.filter { it.isNotBlank() })),
            confirmLabel = stringResource(
                if (prompt == ConsentPrompt.BEFORE_WRITING) R.string.recipe_allergen_consent_agree else R.string.recipe_allergen_consent_agree_only
            ),
            onConfirm = stateHolder::agreeToAllergenConsent,
            onDismissRequest = stateHolder::declineAllergenConsent,
            dismissLabel = stringResource(R.string.recipe_cancel)
        )
    }

    // Only when the server answered `appleLinkRemoved: false`: the one way left is Apple's own.
    if (paid.appleLinkLeft) {
        LarderDialog(
            title = stringResource(R.string.recipe_apple_link_left_title),
            text = stringResource(R.string.recipe_apple_link_left_body),
            confirmLabel = stringResource(R.string.recipe_ok),
            onConfirm = stateHolder::dismissAppleLinkNotice,
            onDismissRequest = stateHolder::dismissAppleLinkNotice
        )
    }

    paid.merge?.let { prompt ->
        MergeDialog(prompt, onConfirm = stateHolder::confirmMerge, onCancel = stateHolder::cancelMerge)
    }
}

/** What a join of this install into an account moved: recipes, or a debt after a store refund. */
internal fun recipeMergedMessage(resources: Resources, moved: Int): String =
    if (moved >= 0) {
        resources.getQuantityString(R.plurals.recipe_merged_moved, moved, moved)
    } else {
        resources.getQuantityString(R.plurals.recipe_merged_debt, -moved, -moved)
    }

@Composable
private fun MergeDialog(prompt: MergePrompt, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val text = prompt.accountBalance?.let { account ->
        stringResource(R.string.recipe_merge_body, account, prompt.phoneBalance, account + prompt.phoneBalance)
    } ?: stringResource(R.string.recipe_merge_body_unknown, prompt.phoneBalance)
    LarderDialog(
        title = stringResource(R.string.recipe_merge_title),
        text = text,
        confirmLabel = stringResource(R.string.recipe_merge_confirm),
        onConfirm = onConfirm,
        onDismissRequest = onCancel,
        dismissLabel = stringResource(R.string.recipe_cancel),
        dismissOnClickOutside = false
    )
}

internal class BuySheetActions(
    val onSelect: (String) -> Unit = {},
    val onContinue: () -> Unit = {},
    val onWithoutAccount: () -> Unit = {},
    val onWithAccount: (SignInProvider) -> Unit = {},
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onDismiss: () -> Unit = {},
    /** The quiet "Or sign in and get 3 free recipes" under the packs. */
    val onWelcome: () -> Unit = {}
)

/** The pack sheet: prices from the store, then the first purchase's choice, then the store's own
 *  payment sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BuyRecipesSheet(sheet: BuySheet, providers: Set<SignInProvider>, costs: RecipeCosts, actions: BuySheetActions, welcome: WelcomeHint? = null, importCost: Int? = null) {
    val title = if (sheet is BuySheet.Choice) stringResource(R.string.recipe_choice_title) else stringResource(R.string.recipe_buy)
    LarderSheet(onDismissRequest = actions.onDismiss, title = title) {
        BuySheetBody(sheet, providers, actions, costs, welcome, importCost)
    }
}

@Composable
internal fun BuySheetBody(sheet: BuySheet, providers: Set<SignInProvider>, actions: BuySheetActions, costs: RecipeCosts = RecipeCosts(), welcome: WelcomeHint? = null, importCost: Int? = null) {
    when (sheet) {
        BuySheet.Loading -> PacksList(packs = null, selected = null, purchasing = false, costs = costs, actions = actions, importCost = importCost)
        is BuySheet.Packs -> PacksList(sheet.packs, sheet.selected, sheet.purchasing, costs, actions, welcome, importCost)
        is BuySheet.Choice -> StorageChoice(sheet, providers, actions)
        BuySheet.StoreUnavailable -> {
            LarderCallout(
                kind = LarderCalloutKind.Warning,
                icon = LarderIcons.WifiOff,
                title = stringResource(R.string.recipe_store_error_title),
                message = stringResource(R.string.recipe_store_error_body),
                actionLabel = stringResource(R.string.recipe_try_again),
                onAction = actions.onRetry
            )
            SheetActions {
                LarderButton(text = stringResource(R.string.recipe_close), onClick = actions.onDismiss, style = LarderButtonStyle.Text)
            }
        }
        // App Check refused this install before any money moved: said as it is, with no Try
        // again, since asking again won't change it. Debug builds also name the cause.
        BuySheet.NotAvailableHere -> {
            val body = stringResource(R.string.recipe_not_available_body)
            LarderCallout(
                kind = LarderCalloutKind.Info,
                icon = LarderIcons.CircleAlert,
                title = stringResource(R.string.recipe_not_available_title),
                message = if (BuildConfig.DEBUG) body + "\n\n" + stringResource(R.string.recipe_not_available_debug) else body
            )
            SheetActions {
                LarderButton(text = stringResource(R.string.recipe_close), onClick = actions.onDismiss, style = LarderButtonStyle.Text)
            }
        }
    }
}

@Composable
private fun PacksList(packs: List<StorePack>?, selected: String?, purchasing: Boolean, costs: RecipeCosts, actions: BuySheetActions, welcome: WelcomeHint? = null, importCost: Int? = null) {
    val resources = LocalContext.current.resources
    Text(
        text = recipePacksBody(resources, costs, importCost),
        modifier = Modifier.padding(bottom = LarderSpace.s4),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Column(
        modifier = Modifier.selectableGroup(),
        verticalArrangement = Arrangement.spacedBy(LarderSpace.s2)
    ) {
        val savings = remember(packs) { packs?.let(::recipePackSavingPercents).orEmpty() }
        packs?.forEach { pack ->
            PackRow(
                name = pluralStringResource(R.plurals.recipe_pack_name, pack.recipes, pack.recipes),
                each = recipePackEachPrice(resources, pack),
                price = pack.price,
                saving = savings[pack.productId],
                selected = pack.productId == selected,
                enabled = !purchasing,
                onClick = { actions.onSelect(pack.productId) }
            )
        }
    }
    // A quieter way than paying: under the packs, never above them and never filled.
    if (welcome != null && packs != null && !purchasing) {
        LarderButton(
            text = welcomeBuyLabel(resources, welcome),
            onClick = actions.onWelcome,
            modifier = Modifier.fillMaxWidth().padding(top = LarderSpace.s3),
            style = LarderButtonStyle.Text,
            leadingIcon = LarderIcons.Gift
        )
    }
    SheetActions {
        LarderButton(text = stringResource(R.string.recipe_cancel), onClick = actions.onDismiss, style = LarderButtonStyle.Text)
        LarderButton(
            text = stringResource(R.string.continue_button),
            onClick = actions.onContinue,
            enabled = packs != null,
            loading = packs == null || purchasing
        )
    }
}

@Composable
private fun PackRow(name: String, each: String?, price: String, saving: Int?, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(LarderRadius.md)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(shape)
            .background(if (selected) scheme.primaryContainer else scheme.surface, shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) scheme.primary else scheme.outlineVariant, shape)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s3),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = name, style = MaterialTheme.typography.titleMedium, color = if (selected) scheme.onPrimaryContainer else scheme.onSurface)
            each?.let {
                Text(text = it, style = MaterialTheme.typography.bodySmall, color = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant)
            }
        }
        // The saving sits under the price, so a long pack name keeps the row's width.
        Column(modifier = Modifier.padding(start = LarderSpace.s3), horizontalAlignment = Alignment.End) {
            Text(text = price, style = MaterialTheme.typography.titleMedium, color = if (selected) scheme.onPrimaryContainer else scheme.onSurface)
            saving?.let { PackSavingBadge(it, selected) }
        }
    }
}

/** "−26%": a small outlined pill, quiet beside the price; read aloud as "26% less per spark". */
@Composable
private fun PackSavingBadge(percent: Int, selected: Boolean) {
    val color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary
    val description = stringResource(R.string.recipe_pack_saving_a11y, percent)
    Text(
        text = recipePackSavingBadge(percent),
        modifier = Modifier
            .padding(top = 2.dp)
            .border(1.dp, color, RoundedCornerShape(LarderRadius.xl))
            .padding(horizontal = LarderSpace.s2, vertical = 1.dp)
            .clearAndSetSemantics { contentDescription = description },
        style = MaterialTheme.typography.labelSmall.merge(LarderTabularNumbers),
        color = color,
        maxLines = 1,
        softWrap = false
    )
}

/** Where recipes should live, asked once, before any money moves: both outcomes spelled out. */
@Composable
private fun StorageChoice(sheet: BuySheet.Choice, providers: Set<SignInProvider>, actions: BuySheetActions) {
    val busy = sheet.signingIn != null
    Text(
        text = stringResource(R.string.recipe_choice_body),
        modifier = Modifier.padding(bottom = LarderSpace.s4),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Column(verticalArrangement = Arrangement.spacedBy(LarderSpace.s3)) {
        ChoiceCard(
            icon = LarderIcons.Smartphone,
            title = stringResource(R.string.recipe_choice_phone_title),
            body = stringResource(R.string.recipe_choice_phone_body),
            onClick = if (busy) null else actions.onWithoutAccount
        )
        // Without Google configured (a build from a google-services.json without its web
        // client) there is no sign-in to offer, so no account option either.
        if (SignInProvider.GOOGLE in providers) {
            ChoiceCard(
                icon = LarderIcons.UserRound,
                title = stringResource(R.string.recipe_choice_account_title),
                body = stringResource(R.string.recipe_choice_account_body),
                onClick = null
            ) {
                SignInButtons(providers, signingIn = sheet.signingIn, enabled = !busy, onSignIn = actions.onWithAccount)
                AppleOnIphoneHint()
            }
        }
    }
    SheetActions {
        LarderButton(text = stringResource(R.string.recipe_back), onClick = actions.onBack, style = LarderButtonStyle.Text, enabled = !busy)
    }
}

/**
 * The sign-in Android offers: Google's branded [GoogleSignInButton], full width, alone. There is no
 * Sign in with Apple on Android: Apple's guidelines allow a custom button only with Apple's logo
 * artwork, which can't be redistributed in this public repository, and no button without it. An
 * account with Apple attached on an iPhone signs in here with its Google sign-in.
 */
@Composable
internal fun SignInButtons(
    providers: Set<SignInProvider>,
    signingIn: SignInProvider?,
    enabled: Boolean,
    onSignIn: (SignInProvider) -> Unit,
    accessibilityLabel: String? = null
) {
    if (SignInProvider.GOOGLE !in providers) return
    GoogleSignInButton(
        onClick = { onSignIn(SignInProvider.GOOGLE) },
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        loading = signingIn == SignInProvider.GOOGLE,
        accessibilityLabel = accessibilityLabel
    )
}

/** For someone whose recipes are in an account they made with Apple on an iPhone: that sign-in
 *  doesn't work here until Google is added to the account there. */
@Composable
internal fun AppleOnIphoneHint() {
    Text(
        text = stringResource(R.string.recipe_apple_on_iphone_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun ChoiceCard(
    icon: LarderIcons,
    title: String,
    body: String,
    onClick: (() -> Unit)?,
    extra: (@Composable () -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(LarderRadius.md)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(scheme.surface, shape)
            .border(1.dp, scheme.outlineVariant, shape)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(LarderSpace.s4),
        verticalArrangement = Arrangement.spacedBy(LarderSpace.s2)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2), verticalAlignment = Alignment.CenterVertically) {
            LarderIcon(icon, contentDescription = null, tint = scheme.primary)
            Text(text = title, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
        }
        Text(text = body, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        extra?.invoke()
    }
}

@Composable
private fun SheetActions(content: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = LarderSpace.s4),
        horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2, Alignment.End),
        verticalAlignment = Alignment.CenterVertically
    ) { content() }
}

// --- Previews ---------------------------------------------------------------------------------

private val previewPacks = listOf(
    StorePack("recipes_10", 10, "$2.99", 2_990_000, "USD"),
    StorePack("recipes_50", 50, "$10.99", 10_990_000, "USD"),
    StorePack("recipes_100", 100, "$18.99", 18_990_000, "USD")
)

@Composable
private fun SheetPreview(sheet: BuySheet) = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(modifier = Modifier.padding(LarderSpace.s4)) {
            BuySheetBody(sheet, setOf(SignInProvider.GOOGLE), BuySheetActions())
        }
    }
}

@PreviewLightDark
@Composable
internal fun BuyPacksPreview() = SheetPreview(BuySheet.Packs(previewPacks, "recipes_50"))

@PreviewLightDark
@Composable
internal fun BuyPacksWithOfferPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(modifier = Modifier.padding(LarderSpace.s4)) {
            BuySheetBody(BuySheet.Packs(previewPacks, "recipes_50"), setOf(SignInProvider.GOOGLE), BuySheetActions(), welcome = WelcomeHint(3, WelcomeKind.SIGN_IN))
        }
    }
}

/** A server that prices both picture levels: their sentences under what a menu takes. */
@Preview
@Composable
internal fun BuyPacksPicturesPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(modifier = Modifier.padding(LarderSpace.s4)) {
            BuySheetBody(BuySheet.Packs(previewPacks, "recipes_50"), setOf(SignInProvider.GOOGLE), BuySheetActions(), costs = RecipeCosts(recipeImage = 2, recipeImageSteps = 3))
        }
    }
}

@PreviewLightDark
@Composable
internal fun BuyChoicePreview() = SheetPreview(BuySheet.Choice(previewPacks, "recipes_50"))

@PreviewLightDark
@Composable
internal fun BuyChoiceSigningInPreview() = SheetPreview(BuySheet.Choice(previewPacks, "recipes_50", signingIn = SignInProvider.GOOGLE))

@PreviewLightDark
@Composable
internal fun BuyVerifyingPreview() = SheetPreview(BuySheet.Packs(previewPacks, "recipes_50", purchasing = true))

@PreviewLightDark
@Composable
internal fun BuyStoreErrorPreview() = SheetPreview(BuySheet.StoreUnavailable)

@PreviewLightDark
@Composable
internal fun BuyNotAvailableHerePreview() = SheetPreview(BuySheet.NotAvailableHere)

@PreviewLightDark
@Composable
internal fun RecipeBalanceChipPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) { RecipeBalanceChip(12) {} }
}
