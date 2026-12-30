package com.foodtracker.android.ui.design

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.foodtracker.android.R
import com.foodtracker.android.ui.theme.LarderSize
import com.foodtracker.android.ui.theme.LarderSpace
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.model.MAX_ITEM_QUANTITY
import kotlin.math.ceil

/** Lines digits up, for counts and quantities. Merge into a text style. */
internal val LarderTabularNumbers = TextStyle(fontFeatureSettings = "tnum")

/**
 * A filter or single-choice chip: 32dp to look at, 48dp to tap, which is why it takes 48dp of
 * layout height. In a wrapped row, no extra row spacing is needed. [count] is the number after
 * the label, as on Home's status chips.
 */
@Composable
fun LarderChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: LarderIcons? = null,
    count: String? = null,
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource? = null
) {
    LarderChipImpl(label, selected, onClick, modifier, leadingIcon, count, enabled, interactionSource, false)
}

@Composable
private fun LarderChipImpl(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    leadingIcon: LarderIcons?,
    count: String?,
    enabled: Boolean,
    interactionSource: MutableInteractionSource?,
    forceFocus: Boolean
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val scheme = MaterialTheme.colorScheme
    val content = when {
        !enabled -> scheme.onSurface.copy(alpha = 0.38f)
        selected -> scheme.onPrimaryContainer
        else -> scheme.onSurface
    }
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .toggleable(
                value = selected,
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = { onClick() }
            ),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .focusRing(focused || forceFocus, LarderTheme.colors.focusRing, CircleShape)
                .clip(CircleShape)
                .indication(source, ripple())
                .then(
                    if (selected) {
                        Modifier.background(scheme.primaryContainer)
                    } else {
                        Modifier.border(1.dp, scheme.outlineVariant, CircleShape)
                    }
                )
                .heightIn(min = 32.dp)
                .padding(horizontal = LarderSpace.s3),
            horizontalArrangement = Arrangement.spacedBy(LarderSpace.s1),
            verticalAlignment = Alignment.CenterVertically
        ) {
            leadingIcon?.let { LarderIcon(it, null, size = 16.dp, tint = content) }
            Text(text = label, style = MaterialTheme.typography.labelLarge, color = content, maxLines = 1)
            count?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelLarge.merge(LarderTabularNumbers),
                    color = content,
                    maxLines = 1
                )
            }
        }
    }
}

/** The round tick that marks something done: a 24dp ring on a 48dp target. Off is an empty ring.
 *  [contentDescription] is the thing being ticked, such as the product's name. */
@Composable
fun LarderTick(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val scheme = MaterialTheme.colorScheme
    val ring = scheme.outline
    val fill = scheme.primary
    val mark = scheme.onPrimary
    Box(
        modifier = modifier
            .size(LarderSize.touch)
            .toggleable(
                value = checked,
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = false, radius = 24.dp),
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = onCheckedChange
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(24.dp)) {
            if (checked) {
                drawCircle(fill)
                // Lucide's check at the design's 16dp and stroke of 3, centred in the ring.
                val unit = 16.dp.toPx() / 24f
                val inset = (size.width - 16.dp.toPx()) / 2f
                val path = Path().apply {
                    moveTo(inset + 20 * unit, inset + 6 * unit)
                    lineTo(inset + 9 * unit, inset + 17 * unit)
                    lineTo(inset + 4 * unit, inset + 12 * unit)
                }
                drawPath(
                    path,
                    mark,
                    style = Stroke(3 * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            } else {
                val stroke = 2.dp.toPx()
                drawCircle(ring, radius = (size.minDimension - stroke) / 2f, style = Stroke(stroke))
            }
        }
    }
}

/** Material's switch in Larder colours. It changes a setting straight away. Give it a
 *  [contentDescription] unless it sits in a row whose text labels it. */
@Composable
fun LarderSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String? = null
) {
    val scheme = MaterialTheme.colorScheme
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier.semantics { contentDescription?.let { this.contentDescription = it } },
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = scheme.onPrimary,
            checkedTrackColor = scheme.primary,
            checkedBorderColor = scheme.primary,
            uncheckedThumbColor = scheme.outline,
            uncheckedTrackColor = scheme.surfaceContainerHigh,
            uncheckedBorderColor = scheme.outline
        )
    )
}

/** A quantity stepper. The buttons turn off at [min] and [max]. */
@Composable
fun LarderStepper(
    value: Int,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    min: Int = 1,
    max: Int = MAX_ITEM_QUANTITY,
    decreaseDescription: String = stringResource(R.string.quantity_decrease_content_description),
    increaseDescription: String = stringResource(R.string.quantity_increase_content_description),
    /** False is the compact form for dense rows: no border, a narrower count in label type. */
    outlined: Boolean = true
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = if (outlined) modifier.border(1.dp, scheme.outline, CircleShape) else modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        LarderIconButton(
            icon = LarderIcons.Minus,
            contentDescription = decreaseDescription,
            onClick = { onValueChange((value - 1).coerceAtLeast(min)) },
            enabled = value > min,
            tint = scheme.primary
        )
        Text(
            text = value.toString(),
            modifier = Modifier.widthIn(min = if (outlined) LarderSpace.s8 else LarderSpace.s6),
            style = (if (outlined) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge)
                .merge(LarderTabularNumbers),
            color = scheme.onSurface,
            textAlign = TextAlign.Center
        )
        LarderIconButton(
            icon = LarderIcons.Plus,
            contentDescription = increaseDescription,
            onClick = { onValueChange((value + 1).coerceAtMost(max)) },
            enabled = value < max,
            tint = scheme.primary
        )
    }
}

/** One choice out of a few. 40dp to look at and 48dp to tap, so it takes 48dp of height. The
 *  options go under each other when side by side a label would break inside a word. */
@Composable
fun <T> LarderSegmented(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: @Composable (T) -> String,
    modifier: Modifier = Modifier,
    /** Spreads the segments over the full width: each gets its label's width plus an equal share
     *  of what's left, so a long label such as "По продуктам" stays on one line. */
    fill: Boolean = false
) {
    val labels = options.map { label(it) }
    val style = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier = modifier, propagateMinConstraints = true) {
        val stacked = constraints.hasBoundedWidth && with(density) {
            val padding = LarderSpace.s4.roundToPx() * 2
            val texts = labels.map { measurer.measure(it, style).multiParagraph }
            segmentsBreakWords(
                ideal = texts.map { ceil(it.maxIntrinsicWidth).toInt() + padding },
                words = texts.map { ceil(it.minIntrinsicWidth).toInt() + padding },
                available = constraints.maxWidth
            )
        }
        if (stacked) {
            StackedSegments(options, labels, selected, onSelect)
        } else {
            SegmentRow(options, labels, selected, onSelect, fill)
        }
    }
}

@Composable
private fun <T> SegmentRow(
    options: List<T>,
    labels: List<String>,
    selected: T,
    onSelect: (T) -> Unit,
    fill: Boolean
) {
    val outline = MaterialTheme.colorScheme.outline
    Layout(
        modifier = Modifier
            .then(if (fill) Modifier.fillMaxWidth() else Modifier)
            .drawBehind {
                val inset = LarderSpace.s1.toPx()
                val height = size.height - inset * 2
                drawRoundRect(
                    color = outline,
                    topLeft = Offset(0f, inset),
                    size = Size(size.width, height),
                    cornerRadius = CornerRadius(height / 2f),
                    style = Stroke(1.dp.toPx())
                )
            }
            .selectableGroup(),
        content = {
            options.forEachIndexed { index, option ->
                val startPercent = if (index == 0) 50 else 0
                val endPercent = if (index == options.lastIndex) 50 else 0
                Segment(
                    label = labels[index],
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    shape = RoundedCornerShape(startPercent, endPercent, endPercent, startPercent),
                    modifier = Modifier.fillMaxHeight(),
                    inset = LarderSpace.s1
                )
            }
        }
    ) { measurables, constraints ->
        val ideal = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val widths = segmentWidths(ideal, if (constraints.hasBoundedWidth) constraints.maxWidth else null, fill)
        // One height for all, so the selected fill and the outline line up.
        val height = measurables.zip(widths) { m, w -> m.minIntrinsicHeight(w) }
            .maxOrNull()
            ?.coerceIn(constraints.minHeight, constraints.maxHeight) ?: constraints.minHeight
        val placeables = measurables.zip(widths) { m, w -> m.measure(Constraints.fixed(w, height)) }
        layout(widths.sum().coerceIn(constraints.minWidth, constraints.maxWidth), height) {
            var x = 0
            placeables.forEach { it.placeRelative(x, 0); x += it.width }
        }
    }
}

/** The segments under each other in one outline, for a large font on a narrow screen. */
@Composable
private fun <T> StackedSegments(options: List<T>, labels: List<String>, selected: T, onSelect: (T) -> Unit) {
    val radius = LarderSize.touch / 2
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(radius))
            .selectableGroup()
    ) {
        options.forEachIndexed { index, option ->
            val top = if (index == 0) radius else 0.dp
            val bottom = if (index == options.lastIndex) radius else 0.dp
            Segment(
                label = labels[index],
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = RoundedCornerShape(top, top, bottom, bottom),
                modifier = Modifier.fillMaxWidth(),
                inset = 0.dp
            )
        }
    }
}

/** [inset] is the part of the tap target above and below what's drawn. */
@Composable
private fun Segment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    shape: Shape,
    inset: Dp,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .heightIn(min = LarderSize.touch)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = inset)
            .clip(shape)
            .background(if (selected) scheme.primaryContainer else Color.Transparent)
            .padding(horizontal = LarderSpace.s4),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
            textAlign = TextAlign.Center
        )
    }
}

/** Whether side by side in [available] some segment would be narrower than its longest word:
 *  [ideal] are the segments' widths on one line, [words] with only the longest word. */
internal fun segmentsBreakWords(ideal: List<Int>, words: List<Int>, available: Int): Boolean =
    ideal.sum() > available &&
        segmentWidths(ideal, available, fill = false).zip(words).any { (width, word) -> width < word }

/** Segment widths from their labels' [ideal] widths. With [fill], the spare width up to
 *  [available] is shared equally; when there isn't enough, each shrinks in proportion. */
internal fun segmentWidths(ideal: List<Int>, available: Int?, fill: Boolean): List<Int> {
    val total = ideal.sum()
    if (available == null || total <= 0 || ideal.isEmpty()) return ideal
    if (total > available) {
        val scaled = ideal.map { it * available / total }
        // Rounding leftovers go to the first segment, so the row fills exactly.
        return scaled.mapIndexed { i, w -> if (i == 0) w + available - scaled.sum() else w }
    }
    if (!fill) return ideal
    val extra = available - total
    val share = extra / ideal.size
    return ideal.mapIndexed { i, w -> w + share + if (i == 0) extra - share * ideal.size else 0 }
}

/** A small count, such as the shopping list's on the nav. Shows 99+ above 99. Callers put the
 *  real number in the surrounding content description. */
@Composable
fun LarderBadge(count: Int, modifier: Modifier = Modifier, compact: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    val height = if (compact) 16.dp else 20.dp
    val style = MaterialTheme.typography.labelMedium.merge(LarderTabularNumbers)
    Box(
        modifier = modifier
            .heightIn(min = height)
            .widthIn(min = height)
            .background(scheme.primary, CircleShape)
            .padding(horizontal = if (compact) LarderSpace.s1 else 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            style = if (compact) style.copy(fontSize = 10.sp, lineHeight = 14.sp) else style,
            color = scheme.onPrimary,
            maxLines = 1
        )
    }
}

@PreviewLightDark
@Composable
internal fun LarderChipPreview() = LarderPreview {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2)) {
        LarderChip("Fridge", selected = true, onClick = {})
        LarderChip("Freezer", selected = false, onClick = {})
        LarderChip("Soon", selected = false, onClick = {}, count = "4")
        LarderChip("Pantry", selected = false, onClick = {}, enabled = false)
        LarderChipImpl("Cellar", false, {}, Modifier, null, null, true, null, forceFocus = true)
    }
}

@PreviewLightDark
@Composable
internal fun LarderTickAndSwitchPreview() = LarderPreview {
    Row(
        horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LarderTick(false, {}, "Oat milk")
        LarderTick(true, {}, "Eggs")
        LarderSwitch(true, {}, contentDescription = "Remind me")
        LarderSwitch(false, {}, contentDescription = "Essential")
        LarderSwitch(true, {}, enabled = false)
    }
}

@PreviewLightDark
@Composable
internal fun LarderStepperPreview() = LarderPreview {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3),
        verticalArrangement = Arrangement.spacedBy(LarderSpace.s3)
    ) {
        LarderStepper(2, {})
        LarderStepper(1, {})
        LarderStepper(99, {})
    }
}

@PreviewLightDark
@Composable
internal fun LarderSegmentedPreview() = LarderPreview {
    Column(verticalArrangement = Arrangement.spacedBy(LarderSpace.s2)) {
        LarderSegmented(listOf("Each item", "Summary", "Both"), "Each item", {}, { it })
        LarderSegmented(listOf("Light", "Dark"), "Dark", {}, { it })
    }
}

@PreviewLightDark
@Composable
internal fun LarderBadgePreview() = LarderPreview {
    Row(horizontalArrangement = Arrangement.spacedBy(LarderSpace.s2)) {
        LarderBadge(5)
        LarderBadge(120)
        LarderBadge(5, compact = true)
    }
}
