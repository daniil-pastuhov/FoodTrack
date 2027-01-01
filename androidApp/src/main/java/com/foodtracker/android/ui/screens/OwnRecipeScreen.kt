package com.foodtracker.android.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.foodtracker.android.R
import com.foodtracker.android.ui.design.LarderButton
import com.foodtracker.android.ui.design.LarderButtonStyle
import com.foodtracker.android.ui.design.LarderCallout
import com.foodtracker.android.ui.design.LarderCalloutKind
import com.foodtracker.android.ui.design.LarderChip
import com.foodtracker.android.ui.design.LarderDialog
import com.foodtracker.android.ui.design.LarderGroup
import com.foodtracker.android.ui.design.LarderIcon
import com.foodtracker.android.ui.design.LarderIcons
import com.foodtracker.android.ui.design.LarderListItem
import com.foodtracker.android.ui.design.LarderSpinner
import com.foodtracker.android.ui.design.LarderTextField
import com.foodtracker.android.ui.design.LarderTopBar
import com.foodtracker.android.ui.design.SectionHeader
import com.foodtracker.android.ui.navigation.HeldLink
import com.foodtracker.android.ui.theme.LarderSpace
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.android.util.recipeMealLabel
import com.foodtracker.recipe.HomeItem
import com.foodtracker.recipe.OWN_RECIPE_NAME_MAX
import com.foodtracker.recipe.OWN_RECIPE_TEXT_MAX
import com.foodtracker.recipe.OwnIngredientEdits
import com.foodtracker.recipe.OwnTidy
import com.foodtracker.recipe.RECIPE_MEAL_CHOICES
import com.foodtracker.recipe.Recipe
import com.foodtracker.recipe.RecipeIngredient
import com.foodtracker.recipe.RecipeMealType
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.recipe.canSaveOwnRecipe
import com.foodtracker.recipe.codePointCount
import com.foodtracker.recipe.cutCodePoints
import com.foodtracker.recipe.findOwnIngredients
import com.foodtracker.recipe.ownIngredientAtHome
import com.foodtracker.recipe.withOwnPantryMarks
import com.foodtracker.recipe.ownRecipeOf
import com.foodtracker.recipe.recipeAtHome

/** The editor's draft: what the person typed and chose, kept across rotation. */
data class OwnDraft(
    val name: String = "",
    val meal: RecipeMealType? = null,
    val text: String = "",
    val edits: OwnIngredientEdits = OwnIngredientEdits()
)

/** Debug demo launches only: the editor's draft, and whether "Check the result" is open. */
data class OwnRecipeDemo(val draft: OwnDraft, val review: Boolean = false)

/** The counter under the text shows from this many code points on. */
private const val OWN_TEXT_COUNTER_FROM = 9_000

/**
 * "Your own recipe" (owner's decisions 2026-12-05): a name, an optional meal, the recipe in the
 * person's own words, and "Ingredients found" ([findOwnIngredients], with the person's removals and
 * additions kept while the text changes), which is how the recipe is later suggested. Save keeps
 * it on this device as a saved row ([RecipeStateHolder.saveOwnRecipe]); nothing is sent anywhere.
 * Where the phone's own model is ready, "Tidy into ingredients and steps" restructures the text on
 * the device, and "Check the result" shows it before anything is saved. [savedId] edits that row.
 */
@Composable
fun OwnRecipeScreen(
    stateHolder: RecipeStateHolder,
    savedId: String?,
    bottomClearance: Dp,
    onBack: () -> Unit,
    onSaved: (String) -> Unit,
    /** Debug demo launches only: the draft to start from, and the review open. */
    demoDraft: OwnDraft? = null,
    demoReview: Boolean = false,
    /** A new recipe from the text a read from photos found. */
    prefill: String? = null,
    /** Where a link from outside waits while this recipe has changes, for the question below. */
    heldLink: HeldLink = remember { HeldLink() }
) {
    val resources = androidx.compose.ui.platform.LocalContext.current.resources
    val state by stateHolder.uiState.collectAsStateWithLifecycle()
    val existing = remember(savedId) { savedId?.let(stateHolder::savedRecipe) }
    val initial = remember(savedId) {
        demoDraft ?: prefill?.let(::ownDraftFromImport) ?: existing?.recipe?.let { recipe ->
            val own = recipe.own
            // A recipe read from photos has no text of its own: it is edited as its recipe, written out.
            val text = own?.text ?: if (recipe.source == com.foodtracker.recipe.RecipeSource.IMPORTED) importReadAsText(resources, recipe).removePrefix(recipe.title).trim() else ""
            OwnDraft(recipe.title, recipe.meal, text, OwnIngredientEdits(own?.removed.orEmpty(), own?.added.orEmpty()))
        } ?: OwnDraft()
    }
    var name by rememberSaveable(savedId) { mutableStateOf(initial.name) }
    var meal by rememberSaveable(savedId) { mutableStateOf(initial.meal) }
    var text by rememberSaveable(savedId) { mutableStateOf(initial.text) }
    var removed by rememberSaveable(savedId) { mutableStateOf(initial.edits.removed) }
    var added by rememberSaveable(savedId) { mutableStateOf(initial.edits.added) }
    var reviewing by rememberSaveable(savedId) { mutableStateOf(demoReview) }
    var tidyAsked by rememberSaveable(savedId) { mutableStateOf(demoReview) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val draft = OwnDraft(name, meal, text, OwnIngredientEdits(removed, added))
    val dirty = draft != initial
    SideEffect { heldLink.formShown(HeldLink.Form.OwnRecipe, dirty) }
    DisposableEffect(heldLink) { onDispose { heldLink.formClosed(HeldLink.Form.OwnRecipe) } }
    // The tidied structure stays with the editor only; leaving it drops it.
    DisposableEffect(stateHolder) { onDispose { stateHolder.clearOwnTidy() } }
    val tidy = state.ownTidy?.takeIf { it.text == text.trim() }
    LaunchedEffect(tidy, tidyAsked) {
        if (tidyAsked && tidy is OwnTidy.Ready) reviewing = true
        if (tidy is OwnTidy.Failed) tidyAsked = false
    }
    val leave = {
        if (reviewing) {
            reviewing = false
            tidyAsked = false
        } else if (dirty) {
            confirmDiscard = true
        } else {
            onBack()
        }
    }
    BackHandler(enabled = reviewing || dirty, onBack = leave)

    fun save(tidied: Recipe?) {
        stateHolder.saveOwnRecipe(savedId, name, meal, text, draft.edits, tidied, fromImport = prefill != null)?.let(onSaved)
    }

    val ready = tidy as? OwnTidy.Ready
    if (reviewing && ready != null) {
        OwnRecipeReview(
            draft = draft,
            tidied = ready.recipe,
            homeItems = state.homeItems,
            stapleNames = state.stapleMatchNames,
            onEdit = leave,
            onSave = { save(ready.recipe) },
            onKeepText = {
                stateHolder.clearOwnTidy()
                save(null)
            }
        )
    } else {
        OwnRecipeEditor(
            draft = draft,
            homeItems = state.homeItems,
            stapleNames = state.stapleMatchNames,
            canTidy = state.ownTidyAvailable,
            tidy = tidy,
            bottom = bottomClearance,
            onBack = leave,
            onName = { name = cutCodePoints(it, OWN_RECIPE_NAME_MAX) },
            onMeal = { meal = it },
            onText = { text = cutCodePoints(it, OWN_RECIPE_TEXT_MAX) },
            onEdits = {
                removed = it.removed
                added = it.added
            },
            onTidy = {
                tidyAsked = true
                if (tidy is OwnTidy.Ready) reviewing = true else stateHolder.tidyOwnRecipe(text)
            },
            onSave = {
                // A tidied recipe keeps its structure while its text is the same; else the text alone.
                val kept = existing?.recipe?.takeIf { it.own?.tidied == true && it.own?.text == text.trim() }
                save(kept)
            }
        )
    }

    if (confirmDiscard || (heldLink.isWaiting && dirty)) {
        LarderDialog(
            title = stringResource(R.string.discard_changes_title),
            confirmLabel = stringResource(R.string.discard_changes_confirm),
            onConfirm = {
                confirmDiscard = false
                onBack()
            },
            onDismissRequest = {
                confirmDiscard = false
                heldLink.keepEditing()
            },
            dismissLabel = stringResource(R.string.discard_changes_keep),
            destructive = true
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OwnRecipeEditor(
    draft: OwnDraft,
    homeItems: List<HomeItem>,
    canTidy: Boolean,
    tidy: OwnTidy?,
    bottom: Dp,
    onBack: () -> Unit,
    onName: (String) -> Unit,
    onMeal: (RecipeMealType?) -> Unit,
    onText: (String) -> Unit,
    onEdits: (OwnIngredientEdits) -> Unit,
    onTidy: () -> Unit,
    onSave: () -> Unit,
    /** Every name the person's staples answer to: never marked "at home". */
    stapleNames: List<String> = emptyList()
) {
    val resources = LocalContext.current.resources
    val found = remember(draft.text) { findOwnIngredients(draft.text) }
    val ingredients = remember(found, draft.edits) { draft.edits.ingredients(found) }
    Scaffold(
        topBar = {
            LarderTopBar(title = stringResource(R.string.own_recipe_title), onBack = onBack) {
                LarderButton(
                    text = stringResource(R.string.own_recipe_save),
                    onClick = onSave,
                    style = LarderButtonStyle.Text,
                    enabled = canSaveOwnRecipe(draft.name, draft.text),
                    maxLines = 1
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) { padding ->
        // Ends at the keyboard, so the page scrolls with the caret.
        Box(modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(start = LarderSpace.s4, end = LarderSpace.s4, top = LarderSpace.s2, bottom = bottom),
                verticalArrangement = Arrangement.spacedBy(LarderSpace.s3)
            ) {
                LarderTextField(
                    value = draft.name,
                    onValueChange = onName,
                    label = stringResource(R.string.own_recipe_name),
                    modifier = Modifier.fillMaxWidth()
                )
                RecipeControlLabel(stringResource(R.string.own_recipe_meal))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2), verticalArrangement = Arrangement.spacedBy(LarderSpace.s2)) {
                    RECIPE_MEAL_CHOICES.forEach { choice ->
                        LarderChip(
                            label = recipeMealLabel(resources, choice),
                            selected = draft.meal == choice,
                            onClick = { onMeal(if (draft.meal == choice) null else choice) }
                        )
                    }
                }
                val count = codePointCount(draft.text)
                LarderTextField(
                    value = draft.text,
                    onValueChange = onText,
                    label = stringResource(R.string.own_recipe_text),
                    placeholder = stringResource(R.string.own_recipe_text_hint),
                    singleLine = false,
                    minLines = 8,
                    counter = if (count >= OWN_TEXT_COUNTER_FROM) "$count / $OWN_RECIPE_TEXT_MAX" else null,
                    modifier = Modifier.fillMaxWidth()
                )
                if (canTidy) TidyRow(tidy, enabled = draft.text.isNotBlank(), onTidy = onTidy)
                FoundIngredients(ingredients, found, draft.edits, homeItems, stapleNames, onEdits)
                Text(
                    text = freeLine(stringResource(R.string.recipe_cost_free), stringResource(R.string.own_recipe_free)),
                    modifier = Modifier.padding(top = LarderSpace.s2),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** "Tidy into ingredients and steps", only where the phone's own model is ready: the row, then
 *  while it works a spinner, and a quiet line if it couldn't. */
@Composable
private fun TidyRow(tidy: OwnTidy?, enabled: Boolean, onTidy: () -> Unit) {
    LarderGroup {
        when (tidy) {
            is OwnTidy.Writing -> LarderListItem(
                title = stringResource(R.string.own_recipe_tidy_writing),
                leading = { LarderSpinner() }
            )
            else -> LarderListItem(
                title = stringResource(R.string.own_recipe_tidy_title),
                supporting = null,
                leading = { LarderIcon(LarderIcons.Sparkles, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                trailing = { LarderIcon(LarderIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                onClick = if (enabled) onTidy else null
            )
        }
        if (tidy !is OwnTidy.Writing) {
            Text(
                text = freeLine(stringResource(R.string.recipe_cost_free), stringResource(R.string.own_recipe_tidy_body)),
                modifier = Modifier.padding(start = LarderSpace.s4, end = LarderSpace.s4, bottom = LarderSpace.s3),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    if (tidy is OwnTidy.Failed) {
        LarderCallout(kind = LarderCalloutKind.Info, message = stringResource(R.string.own_recipe_tidy_failed))
    }
}

/** "Ingredients found": a chip per name, ticked and filled when the pantry has it; a tap removes
 *  it, Add puts one in. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FoundIngredients(
    ingredients: List<String>,
    found: List<String>,
    edits: OwnIngredientEdits,
    homeItems: List<HomeItem>,
    stapleNames: List<String>,
    onEdits: (OwnIngredientEdits) -> Unit
) {
    SectionHeader(stringResource(R.string.own_recipe_found_title))
    Text(
        text = stringResource(if (ingredients.isEmpty()) R.string.own_recipe_found_none else R.string.own_recipe_found_body),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    var adding by rememberSaveable { mutableStateOf(false) }
    var newName by rememberSaveable { mutableStateOf("") }
    val atHomeLabel = stringResource(R.string.own_recipe_at_home)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2), verticalArrangement = Arrangement.spacedBy(LarderSpace.s2)) {
        ingredients.forEach { name ->
            val atHome = ownIngredientAtHome(name, homeItems, stapleNames)
            val remove = stringResource(R.string.own_recipe_remove, name)
            LarderChip(
                label = name,
                selected = atHome,
                onClick = { onEdits(edits.remove(name)) },
                leadingIcon = if (atHome) LarderIcons.Check else null,
                modifier = Modifier.clearAndSetSemantics {
                    contentDescription = if (atHome) "$name, $atHomeLabel" else name
                    role = Role.Button
                    onClick(label = remove) {
                        onEdits(edits.remove(name))
                        true
                    }
                }
            )
        }
        if (!adding) {
            LarderChip(
                label = stringResource(R.string.own_recipe_add),
                selected = false,
                onClick = { adding = true },
                leadingIcon = LarderIcons.Plus
            )
        }
    }
    if (adding) {
        val add = {
            onEdits(edits.add(newName, found))
            newName = ""
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2)) {
            LarderTextField(
                value = newName,
                onValueChange = { newName = it },
                label = null,
                placeholder = stringResource(R.string.own_recipe_add_hint),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { add() }),
                modifier = Modifier.weight(1f)
            )
            LarderButton(
                text = stringResource(R.string.own_recipe_add),
                onClick = add,
                style = LarderButtonStyle.Secondary,
                enabled = newName.isNotBlank(),
                maxLines = 1
            )
        }
    }
}

/** "Check the result": the tidied recipe in the result's own layout, under the note that it was
 *  tidied on this device; Save recipe, Edit (back to the text), or keep the text as written. */
@Composable
internal fun OwnRecipeReview(
    draft: OwnDraft,
    tidied: Recipe,
    homeItems: List<HomeItem>,
    stapleNames: List<String>,
    onEdit: () -> Unit,
    onSave: () -> Unit,
    onKeepText: () -> Unit
) {
    val recipe = remember(draft, tidied, homeItems, stapleNames) {
        ownRecipeOf(draft.name, draft.meal, draft.text, draft.edits, tidied).withOwnPantryMarks(homeItems, stapleNames)
    }
    val atHome = remember(recipe, homeItems, stapleNames) { recipeAtHome(recipe, homeItems, stapleNames) }
    Scaffold(
        topBar = { LarderTopBar(title = stringResource(R.string.own_recipe_review_title), onBack = onEdit) },
        containerColor = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) { padding ->
        Box(modifier = Modifier.padding(top = padding.calculateTopPadding())) {
            RecipeDocument(
                recipe,
                atHome = atHome,
                topContent = {
                    LarderCallout(
                        kind = LarderCalloutKind.Info,
                        icon = LarderIcons.Smartphone,
                        message = stringResource(R.string.own_recipe_review_note),
                        modifier = Modifier.padding(bottom = LarderSpace.s4)
                    )
                },
                endContent = {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(top = LarderSpace.s6),
                        verticalArrangement = Arrangement.spacedBy(LarderSpace.s2)
                    ) {
                        LarderButton(
                            text = stringResource(R.string.own_recipe_save_recipe),
                            onClick = onSave,
                            modifier = Modifier.fillMaxWidth(),
                            enabled = canSaveOwnRecipe(draft.name, draft.text)
                        )
                        LarderButton(
                            text = stringResource(R.string.own_recipe_edit),
                            onClick = onEdit,
                            modifier = Modifier.fillMaxWidth(),
                            style = LarderButtonStyle.Outline
                        )
                        LarderButton(
                            text = stringResource(R.string.own_recipe_keep_text),
                            onClick = onKeepText,
                            modifier = Modifier.fillMaxWidth(),
                            style = LarderButtonStyle.Text,
                            enabled = canSaveOwnRecipe(draft.name, draft.text)
                        )
                    }
                }
            )
        }
    }
}

// --- Previews ---------------------------------------------------------------------------------

internal val previewOwnDraft = OwnDraft(
    name = "Gran's leek pie",
    meal = RecipeMealType.DINNER,
    text = "Ingredients:\n3 leeks, sliced\n250 g flour\n125 g cold butter\n2 eggs\n200 ml cream\n\n" +
        "Method:\n1. Rub the butter into the flour, add a splash of water, chill.\n" +
        "2. Soften the leeks in a knob of butter.\n3. Roll out, fill with leeks, eggs and cream, bake 35 min at 190 °C.",
    edits = OwnIngredientEdits(added = listOf("Thyme"))
)

internal val previewOwnTidied = Recipe(
    title = "",
    servings = 4,
    ingredients = listOf(
        RecipeIngredient("3", "leeks, sliced"),
        RecipeIngredient("250 g", "flour"),
        RecipeIngredient("125 g", "cold butter"),
        RecipeIngredient("2", "eggs"),
        RecipeIngredient("200 ml", "cream")
    ),
    steps = listOf(
        "Rub the butter into the flour, add a splash of water, chill.",
        "Soften the leeks in a knob of butter.",
        "Roll out, fill with leeks, eggs and cream, bake 35 min at 190 °C."
    )
)

private val previewHome = listOf(HomeItem("1", "Leeks", 1), HomeItem("2", "Butter", 20))

@Composable
private fun EditorPreview(draft: OwnDraft, canTidy: Boolean = true, tidy: OwnTidy? = null) = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) {
        OwnRecipeEditor(draft, previewHome, canTidy, tidy, 24.dp, {}, {}, {}, {}, {}, {}, {})
    }
}

@PreviewLightDark
@Composable
internal fun OwnRecipeEditorPreview() = EditorPreview(previewOwnDraft)

@Preview(widthDp = 820, heightDp = 1180)
@Composable
internal fun OwnRecipeEditorTabletPreview() = EditorPreview(previewOwnDraft)

@Preview
@Composable
internal fun OwnRecipeEditorEmptyPreview() = EditorPreview(OwnDraft(), canTidy = false)

@Preview
@Composable
internal fun OwnRecipeEditorTidyingPreview() = EditorPreview(previewOwnDraft, tidy = OwnTidy.Writing(previewOwnDraft.text))

@Preview
@Composable
internal fun OwnRecipeEditorTidyFailedPreview() = EditorPreview(previewOwnDraft, tidy = OwnTidy.Failed(previewOwnDraft.text))

@Preview(fontScale = 2f, widthDp = 320, heightDp = 2200)
@Composable
internal fun OwnRecipeEditorLargeTextPreview() = EditorPreview(previewOwnDraft)

@PreviewLightDark
@Composable
internal fun OwnRecipeReviewPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) {
        OwnRecipeReview(previewOwnDraft, previewOwnTidied, previewHome, emptyList(), {}, {}, {})
    }
}

@Preview(heightDp = 1600)
@Composable
internal fun OwnRecipeReviewFullPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) {
        OwnRecipeReview(previewOwnDraft, previewOwnTidied, previewHome, emptyList(), {}, {}, {})
    }
}
