package com.foodtracker.android.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.foodtracker.android.R
import com.foodtracker.android.ui.design.LarderButton
import com.foodtracker.android.ui.design.LarderButtonStyle
import com.foodtracker.android.ui.design.LarderCallout
import com.foodtracker.android.ui.design.LarderCalloutKind
import com.foodtracker.android.ui.design.LarderDivider
import com.foodtracker.android.ui.design.LarderGroup
import com.foodtracker.android.ui.design.LarderIcon
import com.foodtracker.android.ui.design.LarderIcons
import com.foodtracker.android.ui.design.LarderListItem
import com.foodtracker.android.ui.design.LarderSheet
import com.foodtracker.android.ui.design.LarderSpinner
import com.foodtracker.android.ui.design.LarderTextField
import com.foodtracker.android.ui.design.SectionHeader
import com.foodtracker.android.ui.navigation.LocalLarderSnackbars
import com.foodtracker.android.ui.theme.LarderRadius
import com.foodtracker.android.ui.theme.LarderSpace
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.recipe.NoteAdjust
import com.foodtracker.recipe.NoteAdjustDiff
import com.foodtracker.recipe.NoteAdjustReply
import com.foodtracker.recipe.NoteDiffKind
import com.foodtracker.recipe.Recipe
import com.foodtracker.recipe.RecipeIngredient
import com.foodtracker.recipe.RecipeSource
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.recipe.RecipeUiState
import com.foodtracker.recipe.checkNoteAdjustReply
import com.foodtracker.recipe.cleanRecipeNote
import com.foodtracker.recipe.noteAdjustDiff
import com.foodtracker.recipe.noteAdjustOffered
import com.foodtracker.recipe.recipeNoteCounter
import com.foodtracker.recipe.recipeNoteInput

/*
 * Recipe notes (owner, 2026-12-09; rules in shared RecipeNotes.kt): "Your note" at the end of a
 * saved single recipe (add, edit, remove with Undo), and, where the phone's own model is ready,
 * "Adjust the recipe with this note": the model proposes the recipe changed as the note says,
 * "Check the result" shows every change, and only Apply changes the recipe (the note goes, Undo
 * brings both back); "Keep as a note" leaves everything as it was. Nothing leaves the device.
 */

/** Debug demo launches only (MainActivity, `demoNoteState editing`): the section opens editing, taken once. */
internal object RecipeNotesDemo {
    @Volatile var editing: Boolean = false
}

/**
 * The note section of saved recipe [savedId] ([recipe] as stored), with what it opens: the editor,
 * Remove with Undo, the adjustment while it is written, its failure lines and "Check the result".
 * [onUnsavedChange] hears whether the open editor holds a note other than the saved one, so that
 * leaving the page can ask first.
 */
@Composable
internal fun ColumnScope.RecipeNoteHost(
    stateHolder: RecipeStateHolder,
    state: RecipeUiState,
    savedId: String,
    recipe: Recipe,
    onUnsavedChange: (Boolean) -> Unit
) {
    val resources = LocalContext.current.resources
    val snackbars = LocalLarderSnackbars.current
    val note = recipe.note
    var editing by rememberSaveable(savedId) { mutableStateOf(RecipeNotesDemo.editing.also { RecipeNotesDemo.editing = false }) }
    var draft by rememberSaveable(savedId) { mutableStateOf(note.orEmpty()) }
    // Opened by a tap: the field takes the focus (not again after a rotation).
    var focusEditor by remember { mutableStateOf(false) }
    val unsaved = editing && cleanRecipeNote(draft) != note
    LaunchedEffect(unsaved) { onUnsavedChange(unsaved) }
    // A proposal stands only for the note it was asked with; the page left, it goes.
    val adjust = state.noteAdjust?.takeIf { it.savedId == savedId && it.note == note }
    DisposableEffect(savedId) {
        onDispose {
            stateHolder.clearNoteAdjust()
            onUnsavedChange(false)
        }
    }

    RecipeNoteSection(
        note = note,
        editing = editing,
        draft = draft,
        onDraftChange = { draft = recipeNoteInput(it) },
        onStartEditing = {
            draft = note.orEmpty()
            focusEditor = true
            editing = true
        },
        onSave = {
            stateHolder.setRecipeNote(savedId, draft)
            editing = false
        },
        onCancel = { editing = false },
        onRemove = {
            val previous = stateHolder.setRecipeNote(savedId, null)
            snackbars.show(resources.getString(R.string.recipe_note_removed), resources.getString(R.string.undo_action)) {
                stateHolder.setRecipeNote(savedId, previous)
            }
        },
        adjustOffered = noteAdjustOffered(recipe, state.noteAdjustAvailable),
        adjust = adjust,
        onAdjust = { stateHolder.adjustWithNote(savedId) },
        onDismissAdjust = stateHolder::clearNoteAdjust,
        focusEditor = focusEditor
    )

    (adjust as? NoteAdjust.Ready)?.let { ready ->
        NoteAdjustSheet(
            diff = ready.diff,
            onApply = {
                val previous = stateHolder.applyNoteAdjust()
                if (previous != null) {
                    snackbars.show(resources.getString(R.string.recipe_note_applied), resources.getString(R.string.undo_action)) {
                        stateHolder.undoNoteAdjust(previous)
                    }
                }
            },
            onKeep = stateHolder::clearNoteAdjust
        )
    }
}

/**
 * "Your note": the header, then the editor; or the empty line and Add a note; or the note on a quiet
 * card with Edit and Remove and, where [adjustOffered], "Adjust the recipe with this note" (a spinner
 * while it is written, a quiet line when it failed or found nothing to change). The line on where it
 * is kept, always.
 */
@Composable
internal fun ColumnScope.RecipeNoteSection(
    note: String?,
    editing: Boolean,
    draft: String,
    onDraftChange: (String) -> Unit,
    onStartEditing: () -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    adjustOffered: Boolean,
    adjust: NoteAdjust?,
    onAdjust: () -> Unit,
    onDismissAdjust: () -> Unit,
    /** The editor's field takes the focus as it opens. */
    focusEditor: Boolean = false
) {
    SectionHeader(stringResource(R.string.recipe_note_header))
    when {
        editing -> {
            val focusRequester = remember { FocusRequester() }
            // Save and Cancel, so that the keyboard doesn't open over them.
            val density = LocalDensity.current
            var buttonsHeight by remember { mutableStateOf(0.dp) }
            LaunchedEffect(Unit) { if (focusEditor) focusRequester.requestFocus() }
            LarderTextField(
                value = draft,
                onValueChange = onDraftChange,
                label = null,
                modifier = Modifier.focusRequester(focusRequester),
                placeholder = stringResource(R.string.recipe_note_hint),
                singleLine = false,
                minLines = 3,
                counter = recipeNoteCounter(draft),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                belowInView = LarderSpace.s3 + buttonsHeight + LarderSpace.s2
            )
            Row(
                Modifier.padding(top = LarderSpace.s3).onSizeChanged { buttonsHeight = with(density) { it.height.toDp() } },
                horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2)
            ) {
                LarderButton(stringResource(R.string.recipe_note_save), onSave, Modifier.weight(1f))
                LarderButton(stringResource(R.string.recipe_cancel), onCancel, Modifier.weight(1f), style = LarderButtonStyle.Outline)
            }
        }
        note == null -> {
            Text(
                stringResource(R.string.recipe_note_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            LarderButton(
                text = stringResource(R.string.recipe_note_add),
                onClick = onStartEditing,
                style = LarderButtonStyle.Outline,
                leadingIcon = LarderIcons.NotebookPen,
                modifier = Modifier.padding(top = LarderSpace.s3).fillMaxWidth()
            )
        }
        else -> {
            SelectionContainer {
                Text(
                    text = note,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(LarderRadius.md))
                        .padding(LarderSpace.s4),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2)) {
                LarderButton(stringResource(R.string.recipe_note_edit), onStartEditing, style = LarderButtonStyle.Text, leadingIcon = LarderIcons.Pencil)
                LarderButton(stringResource(R.string.recipe_note_remove), onRemove, style = LarderButtonStyle.Text, leadingIcon = LarderIcons.Trash2)
            }
            if (adjustOffered) AdjustRow(adjust, onAdjust)
            when (adjust) {
                is NoteAdjust.Failed -> LarderCallout(
                    kind = LarderCalloutKind.Info,
                    message = stringResource(R.string.recipe_note_failed),
                    onDismiss = onDismissAdjust,
                    modifier = Modifier.padding(top = LarderSpace.s3)
                )
                is NoteAdjust.NothingToChange -> LarderCallout(
                    kind = LarderCalloutKind.Info,
                    message = stringResource(R.string.recipe_note_nothing),
                    onDismiss = onDismissAdjust,
                    modifier = Modifier.padding(top = LarderSpace.s3)
                )
                else -> Unit
            }
        }
    }
    Row(
        Modifier.padding(top = LarderSpace.s3),
        horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2)
    ) {
        LarderIcon(LarderIcons.Smartphone, contentDescription = null, size = 16.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
        Text(
            stringResource(R.string.recipe_note_kept),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** "Adjust the recipe with this note", as "Tidy into ingredients and steps" is: a row, "Free" and
 *  what happens under it; a spinner while the phone's model works. */
@Composable
private fun AdjustRow(adjust: NoteAdjust?, onAdjust: () -> Unit) {
    LarderGroup(Modifier.padding(top = LarderSpace.s2)) {
        if (adjust is NoteAdjust.Writing) {
            LarderListItem(
                title = stringResource(R.string.recipe_note_adjusting),
                leading = { LarderSpinner() }
            )
        } else {
            LarderListItem(
                title = stringResource(R.string.recipe_note_adjust),
                leading = { LarderIcon(LarderIcons.Sparkles, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                trailing = { LarderIcon(LarderIcons.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                onClick = onAdjust
            )
            Text(
                text = freeLine(stringResource(R.string.recipe_cost_free), stringResource(R.string.recipe_note_adjust_body)),
                modifier = Modifier.padding(start = LarderSpace.s4, end = LarderSpace.s4, bottom = LarderSpace.s3),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** "Check the result" for an adjustment: a sheet; closing it keeps the note and changes nothing. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun NoteAdjustSheet(diff: NoteAdjustDiff, onApply: () -> Unit, onKeep: () -> Unit) {
    LarderSheet(onDismissRequest = onKeep, title = stringResource(R.string.own_recipe_review_title)) {
        NoteAdjustCheckBody(diff, onApply, onKeep)
    }
}

/**
 * What the phone's model would change: the note that it was done on this device and that the model
 * is weak, how many changes, servings and time when they changed, then every ingredient and step,
 * each changed, added or removed one marked (a removed one struck through, a changed one with what
 * it was), the tip when it changed; Apply changes, Keep as a note.
 */
@Composable
internal fun ColumnScope.NoteAdjustCheckBody(diff: NoteAdjustDiff, onApply: () -> Unit, onKeep: () -> Unit) {
    val resources = LocalContext.current.resources
    LarderCallout(
        kind = LarderCalloutKind.Info,
        icon = LarderIcons.Smartphone,
        message = stringResource(R.string.recipe_note_check_note) + " " + stringResource(R.string.recipe_on_device_caption)
    )
    Text(
        pluralStringResource(R.plurals.recipe_note_changes, diff.changeCount, diff.changeCount),
        modifier = Modifier.padding(top = LarderSpace.s4),
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface
    )
    diff.servings?.let { (before, after) ->
        FactChange(stringResource(R.string.recipe_note_servings, before, after))
    }
    diff.minutes?.let { (before, after) ->
        FactChange(stringResource(R.string.recipe_note_time, recipeDurationLabel(resources, before), recipeDurationLabel(resources, after)))
    }

    SectionHeader(stringResource(R.string.recipe_ingredients))
    LarderGroup {
        diff.ingredients.forEachIndexed { index, line ->
            if (index > 0) LarderDivider()
            ChangeRow(line.kind, ingredientText(line.after ?: line.before), ingredientText(line.before).takeIf { line.kind == NoteDiffKind.CHANGED })
        }
    }
    SectionHeader(stringResource(R.string.recipe_method))
    LarderGroup {
        diff.steps.forEachIndexed { index, line ->
            if (index > 0) LarderDivider()
            ChangeRow(line.kind, line.after ?: line.before.orEmpty(), line.before.takeIf { line.kind == NoteDiffKind.CHANGED })
        }
    }
    diff.tip?.let { (before, after) ->
        SectionHeader(stringResource(R.string.recipe_tip))
        LarderGroup {
            val kind = when {
                before == null -> NoteDiffKind.ADDED
                after == null -> NoteDiffKind.REMOVED
                else -> NoteDiffKind.CHANGED
            }
            ChangeRow(kind, after ?: before.orEmpty(), before.takeIf { kind == NoteDiffKind.CHANGED })
        }
    }
    LarderButton(
        text = stringResource(R.string.recipe_note_apply),
        onClick = onApply,
        modifier = Modifier.padding(top = LarderSpace.s6).fillMaxWidth()
    )
    LarderButton(
        text = stringResource(R.string.recipe_note_keep),
        onClick = onKeep,
        style = LarderButtonStyle.Outline,
        modifier = Modifier.padding(top = LarderSpace.s2).fillMaxWidth()
    )
}

private fun ingredientText(ingredient: RecipeIngredient?): String =
    listOf(ingredient?.amount?.trim().orEmpty(), ingredient?.name?.trim().orEmpty()).filter { it.isNotEmpty() }.joinToString(" ")

@Composable
private fun FactChange(text: String) {
    Row(
        Modifier.padding(top = LarderSpace.s2),
        horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ChangeTag(NoteDiffKind.CHANGED)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** One line of the recipe: its text (struck through when removed), what it was when changed, and a
 *  tag unless unchanged; read as one. */
@Composable
private fun ChangeRow(kind: NoteDiffKind, text: String, was: String?) {
    val same = kind == NoteDiffKind.SAME
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s3)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3),
        verticalAlignment = Alignment.Top
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                color = if (same || kind == NoteDiffKind.REMOVED) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                textDecoration = if (kind == NoteDiffKind.REMOVED) TextDecoration.LineThrough else null
            )
            was?.let {
                Text(
                    text = stringResource(R.string.recipe_note_was, it),
                    modifier = Modifier.padding(top = LarderSpace.s1),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (!same) ChangeTag(kind)
    }
}

@Composable
private fun ChangeTag(kind: NoteDiffKind) {
    val colors = LarderTheme.colors
    val (container, content, label) = when (kind) {
        NoteDiffKind.ADDED -> Triple(colors.successContainer, colors.onSuccessContainer, R.string.recipe_note_line_added)
        NoteDiffKind.REMOVED -> Triple(colors.errorContainer, colors.onErrorContainer, R.string.recipe_note_line_removed)
        else -> Triple(colors.infoContainer, colors.onInfoContainer, R.string.recipe_note_line_changed)
    }
    Box(
        Modifier
            .background(container, RoundedCornerShape(LarderRadius.sm))
            .padding(horizontal = LarderSpace.s2, vertical = 2.dp)
    ) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = content)
    }
}

// --- Previews (fixed sample data) -------------------------------------------------------------

/** A saved recipe with a note, for the previews and the debug demo (`demoNote`). */
internal val previewNoteRecipe = Recipe(
    title = "Pancakes",
    minutes = 20,
    servings = 2,
    ingredients = listOf(
        RecipeIngredient("200 g", "Flour", fromPantry = true),
        RecipeIngredient("300 ml", "Milk", fromPantry = true),
        RecipeIngredient("2", "Eggs", fromPantry = true),
        RecipeIngredient("1 pinch", "Salt")
    ),
    steps = listOf(
        "Whisk the flour, milk and eggs.",
        "Rest the batter for 10 minutes.",
        "Fry thin pancakes in butter."
    ),
    tip = "Serve with lemon.",
    source = RecipeSource.SERVER,
    note = "Less salt, and I used oat milk"
)

/** The model's reply the previews and the demo check, as a phone's model might write it. */
internal const val PREVIEW_NOTE_REPLY =
    """{"servings":2,"minutes":20,"ingredients":[{"amount":"200 g","name":"Flour"},{"amount":"300 ml","name":"Oat milk"},{"amount":"2","name":"Eggs"},{"amount":"1 small pinch","name":"Salt"}],"steps":["Whisk the flour, oat milk and eggs.","Rest the batter for 10 minutes.","Fry thin pancakes in butter."],"tip":"Serve with lemon."}"""

/** "Check the result" for [previewNoteRecipe] and [PREVIEW_NOTE_REPLY]. */
internal fun previewNoteAdjust(savedId: String, recipe: Recipe = previewNoteRecipe): NoteAdjust.Ready? {
    val proposal = (checkNoteAdjustReply(PREVIEW_NOTE_REPLY, recipe, recipe.note.orEmpty()) as? NoteAdjustReply.Changed)?.recipe ?: return null
    return NoteAdjust.Ready(savedId, recipe.note.orEmpty(), recipe, proposal, noteAdjustDiff(recipe, proposal))
}

@Composable
private fun NotePreview(
    note: String?,
    editing: Boolean = false,
    draft: String = "",
    adjustOffered: Boolean = true,
    adjust: NoteAdjust? = null
) = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(Modifier.widthIn(max = 640.dp).padding(LarderSpace.s4)) {
            RecipeNoteSection(note, editing, draft, {}, {}, {}, {}, {}, adjustOffered, adjust, {}, {})
        }
    }
}

@PreviewLightDark
@Composable
internal fun RecipeNoteEmptyPreview() = NotePreview(null)

@PreviewLightDark
@Composable
internal fun RecipeNoteShownPreview() = NotePreview(previewNoteRecipe.note)

@Preview
@Composable
internal fun RecipeNoteNoModelPreview() = NotePreview(previewNoteRecipe.note, adjustOffered = false)

@Preview
@Composable
internal fun RecipeNoteEditingPreview() = NotePreview(previewNoteRecipe.note, editing = true, draft = previewNoteRecipe.note.orEmpty())

@Preview
@Composable
internal fun RecipeNoteAdjustingPreview() = NotePreview(previewNoteRecipe.note, adjust = NoteAdjust.Writing("p", previewNoteRecipe.note.orEmpty()))

@Preview
@Composable
internal fun RecipeNoteFailedPreview() = NotePreview(previewNoteRecipe.note, adjust = NoteAdjust.Failed("p", previewNoteRecipe.note.orEmpty()))

@Preview
@Composable
internal fun RecipeNoteNothingPreview() = NotePreview("Lovely with blueberries", adjust = NoteAdjust.NothingToChange("p", "Lovely with blueberries"))

@Preview(fontScale = 1.5f)
@Composable
internal fun RecipeNoteLargeTextPreview() = NotePreview(previewNoteRecipe.note)

@Preview(locale = "ru")
@Composable
internal fun RecipeNoteRussianPreview() = NotePreview("Меньше соли, молоко — овсяное")

@Composable
private fun CheckPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(LarderSpace.s4)) {
            Text(stringResource(R.string.own_recipe_review_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(bottom = LarderSpace.s3))
            previewNoteAdjust("p")?.let { NoteAdjustCheckBody(it.diff, {}, {}) }
        }
    }
}

@PreviewLightDark
@Composable
internal fun NoteAdjustCheckPreview() = CheckPreview()

@Preview(heightDp = 1400)
@Composable
internal fun NoteAdjustCheckDoubledPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(LarderSpace.s4)) {
            val recipe = previewNoteRecipe.copy(note = "Double it")
            val reply = """{"servings":4,"minutes":25,"ingredients":[{"amount":"400 g","name":"Flour"},{"amount":"600 ml","name":"Milk"},{"amount":"4","name":"Eggs"},{"amount":"1 pinch","name":"Salt"}],"steps":["Whisk the flour, milk and eggs.","Rest the batter for 10 minutes.","Fry thin pancakes in butter."]}"""
            (checkNoteAdjustReply(reply, recipe, recipe.note.orEmpty()) as? NoteAdjustReply.Changed)?.recipe?.let {
                NoteAdjustCheckBody(noteAdjustDiff(recipe, it), {}, {})
            }
        }
    }
}

@Preview(locale = "de")
@Composable
internal fun NoteAdjustCheckGermanPreview() = CheckPreview()
