package com.foodtracker.android.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.foodtracker.android.ui.theme.LarderRadius
import com.foodtracker.android.ui.theme.LarderSize
import com.foodtracker.android.ui.theme.LarderSpace
import kotlinx.coroutines.flow.collectLatest

/**
 * A text field with its label above it, always visible. Pass [label] as null only where the
 * screen's context labels it, such as search in a header; [placeholder] then names it for screen
 * readers.
 *
 * [error] is the T1 message: it replaces [helper] and turns the outline red. Set it when the
 * field loses focus, not on each keystroke. [counter] sits at the end of the message line.
 * [trailing] is for a clear button or similar, usually a [LarderIconButton].
 *
 * Several lines: the caret is brought into view again once the keyboard is up, with [belowInView]
 * under the field (buttons that belong to it) where there is room for both. The page itself must
 * end at the keyboard (`imePadding`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LarderTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String?,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    leadingIcon: LarderIcons? = null,
    trailing: (@Composable () -> Unit)? = null,
    helper: String? = null,
    error: String? = null,
    counter: String? = null,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    interactionSource: MutableInteractionSource? = null,
    belowInView: Dp = 0.dp
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val scheme = MaterialTheme.colorScheme
    val muted = scheme.onSurface.copy(alpha = 0.38f)
    val shape = RoundedCornerShape(LarderRadius.md)
    val borderWidth = if ((focused || error != null) && enabled) 2.dp else 1.dp
    val borderColor = when {
        !enabled -> scheme.onSurface.copy(alpha = 0.12f)
        error != null -> scheme.error
        focused -> scheme.primary
        else -> scheme.outline
    }
    val textColor = if (enabled) scheme.onSurface else muted
    val spokenName = label ?: placeholder

    val inView = remember { FieldInView() }
    Column(
        modifier = modifier.bringIntoViewRequester(inView.requester).onGloballyPositioned { inView.field = it },
        verticalArrangement = Arrangement.spacedBy(LarderSpace.s1)
    ) {
        label?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelLarge,
                color = if (enabled) scheme.onSurface else muted
            )
        }
        // Holds the selection itself, so a prefilled field opens with the cursor at the end, where
        // backspace works, instead of before the first letter.
        var fieldValue by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
        val shownValue = if (fieldValue.text == value) {
            fieldValue
        } else {
            fieldValue.copy(text = value, selection = TextRange(value.length))
        }
        if (focused && !singleLine) {
            val density = LocalDensity.current
            val keyboard = WindowInsets.ime
            val keyboardTarget = WindowInsets.imeAnimationTarget
            val caret by rememberUpdatedState(shownValue.selection.end)
            val below by rememberUpdatedState(with(density) { belowInView.toPx() })
            LaunchedEffect(Unit) {
                // The height it settles at; it can change again, as its toolbar comes or goes.
                snapshotFlow { keyboard.getBottom(density).takeIf { it == keyboardTarget.getBottom(density) } ?: 0 }
                    .collectLatest { height ->
                        if (height == 0) return@collectLatest
                        withFrameNanos {} // The page is laid out over the keyboard first.
                        inView.bring(caret, below)
                    }
            }
        }
        BasicTextField(
            value = shownValue,
            onValueChange = { next ->
                fieldValue = next
                if (next.text != value) onValueChange(next.text)
            },
            modifier = Modifier
                .fillMaxWidth()
                .semantics {
                    spokenName?.let { contentDescription = it }
                    error?.let { error(it) }
                },
            enabled = enabled,
            readOnly = readOnly,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = textColor),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            onTextLayout = { inView.layout = it },
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            visualTransformation = visualTransformation,
            interactionSource = source,
            cursorBrush = SolidColor(scheme.primary),
            decorationBox = { innerTextField ->
                Row(
                    modifier = Modifier
                        .heightIn(min = LarderSize.control)
                        .background(scheme.surface, shape)
                        .border(borderWidth, borderColor, shape)
                        .padding(start = LarderSpace.s3, end = if (trailing != null) 0.dp else LarderSpace.s3),
                    horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    leadingIcon?.let {
                        LarderIcon(it, contentDescription = null, tint = scheme.onSurfaceVariant)
                    }
                    Box(modifier = Modifier.weight(1f).padding(vertical = LarderSpace.s3)) {
                        if (value.isEmpty() && placeholder != null) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyLarge,
                                color = scheme.onSurfaceVariant,
                                maxLines = maxLines
                            )
                        }
                        Box(Modifier.onGloballyPositioned { inView.text = it }) { innerTextField() }
                    }
                    trailing?.invoke()
                }
            }
        )
        val message = error ?: helper
        if (message != null || counter != null) {
            val messageColor = if (error != null) scheme.error else scheme.onSurfaceVariant
            Row(horizontalArrangement = Arrangement.spacedBy(LarderSpace.s1)) {
                if (error != null) {
                    LarderIcon(
                        LarderIcons.CircleAlert,
                        contentDescription = null,
                        size = LarderIconSize.Small,
                        tint = messageColor,
                        modifier = Modifier.padding(top = 1.dp)
                    )
                }
                Text(
                    text = message.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = messageColor,
                    modifier = Modifier.weight(1f)
                )
                counter?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.labelMedium.merge(LarderTabularNumbers),
                        color = scheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** Where a field and its text are, for bringing the caret's line into view. */
private class FieldInView {
    val requester = BringIntoViewRequester()
    var field: LayoutCoordinates? = null
    var text: LayoutCoordinates? = null
    var layout: TextLayoutResult? = null

    /** Shows the line of [caret] and, where asked, everything from it to [below] under the field.
     *  Where that is more than there is room for, the caret's line is what stays in view. */
    suspend fun bring(caret: Int, below: Float) {
        val field = field?.takeIf { it.isAttached } ?: return
        val text = text?.takeIf { it.isAttached } ?: return
        val layout = layout ?: return
        val line = layout.getCursorRect(caret.coerceIn(0, layout.layoutInput.text.length))
        val top = field.localPositionOf(text, line.topLeft).y
        val bottom = if (below > 0f) field.size.height + below else top + line.height
        requester.bringIntoView(Rect(0f, top, field.size.width.toFloat(), bottom))
    }
}

@PreviewLightDark
@Composable
internal fun LarderTextFieldPreview() = LarderPreview {
    Column(verticalArrangement = Arrangement.spacedBy(LarderSpace.s4)) {
        var name by remember { mutableStateOf("") }
        LarderTextField(name, { name = it }, "Product name", placeholder = "e.g. Greek yoghurt")
        LarderTextField("Fage", {}, "Brand", helper = "As printed on the pack")
        LarderTextField("", {}, "Product name", error = "Add a name so you can find this later")
        LarderTextField("24.11.2062", {}, "Best before", error = "This date is over 10 years away. Check the year.")
        LarderTextField("5012345678900", {}, "Barcode", enabled = false)
        LarderTextField(
            value = "yogh",
            onValueChange = {},
            label = "Search",
            leadingIcon = LarderIcons.Search,
            trailing = { LarderIconButton(LarderIcons.X, "Clear", {}) }
        )
        LarderTextField(
            value = "",
            onValueChange = {},
            label = "Items",
            placeholder = "Milk\nBread (2)",
            singleLine = false,
            minLines = 4
        )
        LarderTextField(
            value = "Keep the lid on",
            onValueChange = {},
            label = "Notes",
            singleLine = false,
            minLines = 3,
            counter = "15/200"
        )
    }
}
