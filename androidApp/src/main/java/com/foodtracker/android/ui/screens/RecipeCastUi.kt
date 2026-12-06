package com.foodtracker.android.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.foodtracker.android.R
import com.foodtracker.android.recipe.RecipeCastDemo
import com.foodtracker.android.recipe.RecipeCastPresentation
import com.foodtracker.android.recipe.rememberCastDisplay
import com.foodtracker.android.ui.design.LarderButton
import com.foodtracker.android.ui.design.LarderButtonStyle
import com.foodtracker.android.ui.design.LarderCallout
import com.foodtracker.android.ui.design.LarderCalloutKind
import com.foodtracker.android.ui.design.LarderDivider
import com.foodtracker.android.ui.design.LarderIcon
import com.foodtracker.android.ui.design.LarderIcons
import com.foodtracker.android.ui.theme.LarderRadius
import com.foodtracker.android.ui.theme.LarderSpace
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.android.ui.theme.LocalIsDarkTheme
import com.foodtracker.recipe.CastDeck
import com.foodtracker.recipe.CastIngredient
import com.foodtracker.recipe.CastIngredients
import com.foodtracker.recipe.castNextPage
import com.foodtracker.recipe.castOverviewIngredients
import com.foodtracker.recipe.castPageIn
import com.foodtracker.recipe.castPreviousPage
import com.foodtracker.recipe.castSideIngredients
import kotlin.math.min

/*
 * "Show on the big screen" (2026-12-06, docs/design/src/pages/cast.html): a saved recipe on the
 * screen the phone is already connected or mirroring to, one page at a time, moved from the phone.
 * Rules: shared/.../recipe/RecipeCast.kt; the display: recipe/RecipeCastDisplay.kt. Nothing is
 * sent anywhere: the system draws the window on that screen.
 */

/** The pictures the big screen shows: the dish's (AI, captioned), else an imported recipe's photo,
 *  else the person's first own photo ("Your photos"; both theirs, no caption), and the step pictures by step index (0-based). Files, or painters
 *  in previews. */
internal data class CastPictures(
    val dish: Any? = null,
    val dishMadeByAi: Boolean = true,
    val steps: Map<Int, Any> = emptyMap()
)

/** What the big screen draws now. */
internal data class CastFrame(
    val deck: CastDeck,
    val page: Int,
    val pictures: CastPictures,
    /** "15 min", "2 servings": the overview's facts line. */
    val facts: List<String>,
    val dark: Boolean
)

/** The phone side of showing a recipe: whether a screen is there, the page shown (null while not
 *  showing) and the actions. */
@Stable
internal class RecipeCastController(
    val available: Boolean,
    val page: Int?,
    val lastPage: Int,
    val start: () -> Unit,
    val stop: () -> Unit,
    val next: () -> Unit,
    val previous: () -> Unit
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Shows [deck] on the connected screen while asked to, and ends it cleanly: when the screen goes,
 * the app goes to the background, the recipe changes to one with nothing to show, or this leaves
 * the composition (the recipe left or deleted). Keeps the phone awake while showing.
 */
@Composable
internal fun rememberRecipeCast(deck: CastDeck?, pictures: CastPictures, facts: List<String>): RecipeCastController {
    val display = rememberCastDisplay()
    val activity = LocalContext.current.findActivity() as? ComponentActivity
    var page by remember { mutableStateOf<Int?>(null) }
    val available = display != null && deck != null && activity != null
    LaunchedEffect(available) {
        if (!available) {
            page = null
        } else if (deck != null) {
            RecipeCastDemo.take()?.let { page = castPageIn(it, deck) }
        }
    }
    val shown = if (available && deck != null) page?.let { castPageIn(it, deck) } else null

    // Backgrounded: the big screen would show a recipe nobody is moving through.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) page = null }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val view = LocalView.current
    val showing = shown != null
    DisposableEffect(view, showing) {
        if (showing) view.keepScreenOn = true
        onDispose { if (showing) view.keepScreenOn = false }
    }

    // The frame is snapshot state, so the big screen's own composition follows each change.
    val dark = LocalIsDarkTheme.current
    val frame = remember { mutableStateOf<CastFrame?>(null) }
    SideEffect {
        frame.value = if (shown != null && deck != null) CastFrame(deck, shown, pictures, facts, dark) else null
    }
    DisposableEffect(showing, display?.displayId, activity) {
        if (!showing || display == null || activity == null) return@DisposableEffect onDispose { }
        var closing = false
        val presentation = RecipeCastPresentation(activity, display) {
            frame.value?.let { RecipeCastFrameContent(it) }
        }
        // The system closes it when the display goes; that ends showing.
        presentation.setOnDismissListener { if (!closing) page = null }
        val shownOk = runCatching { presentation.show() }.isSuccess
        if (!shownOk) page = null
        onDispose {
            closing = true
            if (shownOk) runCatching { presentation.dismiss() }
        }
    }

    return RecipeCastController(
        available = available,
        page = shown,
        lastPage = deck?.lastPage ?: 0,
        start = { if (available) page = 0 },
        stop = { page = null },
        next = { deck?.let { d -> page = castNextPage(shown ?: 0, d) } },
        previous = { deck?.let { d -> page = castPreviousPage(shown ?: 0, d) } }
    )
}

@Composable
private fun RecipeCastFrameContent(frame: CastFrame) = LarderTheme(darkTheme = frame.dark) {
    RecipeCastScreen(frame.deck, frame.page, frame.pictures, frame.facts)
}

// --- The phone ---------------------------------------------------------------------------------

/** "Show on the big screen": under a saved recipe's facts, only while a screen is connected. */
@Composable
internal fun CastShowButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    LarderButton(
        text = stringResource(R.string.recipe_cast_show),
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        style = LarderButtonStyle.Outline,
        leadingIcon = LarderIcons.Cast
    )
}

/** Where the big screen is: "Ingredients" on the overview, else "Step 2 of 5". */
@Composable
internal fun castPositionLabel(page: Int, lastPage: Int): String =
    if (page == 0) stringResource(R.string.recipe_ingredients) else stringResource(R.string.recipe_cast_step, page, lastPage)

/** The bar at the foot of the page while showing: where it is, Stop, and Previous / Next. */
@Composable
internal fun CastControlBar(
    page: Int,
    lastPage: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val title = stringResource(R.string.recipe_cast_showing)
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.fillMaxWidth().semantics { paneTitle = title }) {
        Column {
            LarderDivider()
            Column(
                modifier = Modifier.navigationBarsPadding().padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s3),
                verticalArrangement = Arrangement.spacedBy(LarderSpace.s3)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3)) {
                    LarderIcon(LarderIcons.Cast, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = castPositionLabel(page, lastPage),
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    LarderButton(stringResource(R.string.recipe_cast_stop), onStop, style = LarderButtonStyle.Text)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3)) {
                    LarderButton(
                        text = stringResource(R.string.recipe_cast_previous),
                        onClick = onPrevious,
                        modifier = Modifier.weight(1f),
                        style = LarderButtonStyle.Outline,
                        enabled = page > 0,
                        leadingIcon = LarderIcons.ChevronLeft
                    )
                    LarderButton(
                        text = stringResource(R.string.recipe_cast_next),
                        onClick = onNext,
                        modifier = Modifier.weight(1f),
                        enabled = page < lastPage,
                        leadingIcon = LarderIcons.ChevronRight
                    )
                }
            }
        }
    }
}

/** The button for [cast], while a screen is there and nothing is shown yet. */
internal fun castActionOf(cast: RecipeCastController): (@Composable () -> Unit)? =
    if (cast.available && cast.page == null) ({ CastShowButton(cast.start) }) else null

/** The overview's facts: time and servings where the recipe gives them. */
internal fun castFacts(resources: android.content.res.Resources, recipe: com.foodtracker.recipe.Recipe): List<String> = listOfNotNull(
    recipe.minutes.takeIf { it > 0 }?.let { recipeDurationLabel(resources, it) },
    recipe.servings.takeIf { it > 0 }?.let { resources.getQuantityString(R.plurals.recipe_servings_count, it, it) }
)

/** A step's frame while it is the one on the big screen ([fill] and a 2dp [outline]), drawn
 *  around it (8dp out) so the page doesn't move. */
internal fun Modifier.markedStep(fill: androidx.compose.ui.graphics.Color, outline: androidx.compose.ui.graphics.Color): Modifier = drawBehind {
    val out = 8.dp.toPx()
    val topLeft = androidx.compose.ui.geometry.Offset(-out, -out)
    val box = androidx.compose.ui.geometry.Size(size.width + out * 2, size.height + out * 2)
    val corner = androidx.compose.ui.geometry.CornerRadius(LarderRadius.md.toPx())
    drawRoundRect(color = fill, topLeft = topLeft, size = box, cornerRadius = corner)
    drawRoundRect(color = outline, topLeft = topLeft, size = box, cornerRadius = corner, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
}

// --- The big screen ----------------------------------------------------------------------------

/** The size the big screen is drawn at, then scaled to the screen whatever its size or density. */
private const val CAST_WIDTH = 960f
private const val CAST_HEIGHT = 540f

/**
 * The recipe on the big screen, for reading across a kitchen: page 0 the overview, page n step n
 * with the ingredients beside it. Drawn at 960 × 540 and scaled to fit (letterboxed on the
 * background), the phone's text size left out: the distance does that work. Not interactive.
 */
@Composable
internal fun RecipeCastScreen(deck: CastDeck, page: Int, pictures: CastPictures, facts: List<String>, modifier: Modifier = Modifier) {
    BoxWithConstraints(
        modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).clearAndSetSemantics { },
        contentAlignment = Alignment.Center
    ) {
        val scale = min(maxWidth.value / CAST_WIDTH, maxHeight.value / CAST_HEIGHT)
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density * scale, fontScale = 1f)) {
            Box(modifier = Modifier.requiredSize(CAST_WIDTH.dp, CAST_HEIGHT.dp).padding(horizontal = 40.dp, vertical = 28.dp)) {
                if (page <= 0 || deck.steps.isEmpty()) CastOverview(deck, pictures, facts) else CastStep(deck, castPageIn(page, deck), pictures)
            }
        }
    }
}

@Composable
private fun CastOverview(deck: CastDeck, pictures: CastPictures, facts: List<String>) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxSize()) {
        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
            pictures.dish?.let { dish ->
                Column(modifier = Modifier.width(340.dp)) {
                    RecipePictureImage(dish, stringResource(R.string.recipe_image_desc, deck.title))
                    if (pictures.dishMadeByAi) {
                        Text(
                            text = stringResource(R.string.recipe_image_caption),
                            modifier = Modifier.padding(top = 8.dp),
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 16.sp, lineHeight = 21.sp),
                            color = colors.onSurfaceVariant
                        )
                    }
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = deck.title,
                    style = MaterialTheme.typography.headlineSmall.copy(fontSize = 40.sp, lineHeight = 46.sp),
                    color = colors.onBackground,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                if (facts.isNotEmpty()) {
                    Text(
                        text = facts.joinToString(" · "),
                        modifier = Modifier.padding(top = 8.dp),
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 22.sp, lineHeight = 28.sp),
                        color = colors.onSurfaceVariant
                    )
                }
                if (deck.ingredients.isNotEmpty()) {
                    CastSectionLabel(stringResource(R.string.recipe_ingredients), Modifier.padding(top = 20.dp, bottom = 8.dp))
                    CastIngredientColumns(castOverviewIngredients(deck), columns = if (pictures.dish != null) 1 else 2)
                }
            }
        }
        if (deck.steps.isNotEmpty()) {
            Row(modifier = Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LarderIcon(LarderIcons.Smartphone, contentDescription = null, size = 22.dp, tint = colors.onSurfaceVariant)
                Text(
                    text = stringResource(R.string.recipe_cast_hint),
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 24.sp),
                    color = colors.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CastStep(deck: CastDeck, page: Int, pictures: CastPictures) {
    val colors = MaterialTheme.colorScheme
    val stepIndex = page - 1
    val stepPicture = if (deck.numbered) pictures.steps[stepIndex] else null
    val tip = deck.tip?.takeIf { page == deck.lastPage }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Text(
                text = deck.title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp),
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.recipe_cast_step, page, deck.lastPage),
                // The body face: the title face's old-style figures read "1" as "I" from across a room.
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
                color = colors.primary
            )
        }
        Row(modifier = Modifier.weight(1f).padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
            if (deck.ingredients.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .width(290.dp)
                        .fillMaxHeight()
                        .background(colors.surfaceContainer, RoundedCornerShape(LarderRadius.lg))
                        .padding(20.dp)
                ) {
                    CastSectionLabel(stringResource(R.string.recipe_ingredients), Modifier.padding(bottom = 10.dp))
                    CastIngredientColumns(castSideIngredients(deck), columns = 1, small = true)
                }
            }
            Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (deck.numbered) {
                    Box(
                        modifier = Modifier.size(56.dp).background(colors.primaryContainer, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = page.toString(),
                            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
                            color = colors.onPrimaryContainer
                        )
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    BasicText(
                        text = deck.steps[stepIndex],
                        style = MaterialTheme.typography.bodyLarge.copy(color = colors.onBackground, lineHeight = 1.3.em()),
                        autoSize = TextAutoSize.StepBased(minFontSize = 22.sp, maxFontSize = if (deck.numbered) 44.sp else 34.sp, stepSize = 1.sp)
                    )
                }
                stepPicture?.let { picture ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
                        RecipePictureImage(picture, stringResource(R.string.recipe_image_step_desc, page), Modifier.width(200.dp))
                        Text(
                            text = stringResource(R.string.recipe_image_steps_caption),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 16.sp, lineHeight = 21.sp),
                            color = colors.onSurfaceVariant
                        )
                    }
                }
                tip?.let {
                    LarderCallout(
                        kind = LarderCalloutKind.Info,
                        icon = LarderIcons.Lightbulb,
                        title = stringResource(R.string.recipe_tip),
                        message = it
                    )
                }
            }
        }
    }
}

private fun Double.em() = androidx.compose.ui.unit.TextUnit(this.toFloat(), androidx.compose.ui.unit.TextUnitType.Em)

@Composable
private fun CastSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        modifier = modifier,
        style = MaterialTheme.typography.labelLarge.copy(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun CastIngredientColumns(list: CastIngredients, columns: Int, small: Boolean = false) {
    val rows = if (columns <= 1) list.shown.map { listOf(it) } else list.shown.chunked(columns)
    val amounts = list.shown.any { it.amount.isNotEmpty() }
    Column(verticalArrangement = Arrangement.spacedBy(if (small) 6.dp else 8.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                row.forEach { CastIngredientRow(it, small, amounts, Modifier.weight(1f)) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (list.more > 0) {
            Text(
                text = pluralStringResource(R.plurals.recipe_cast_more, list.more, list.more),
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = if (small) 18.sp else 20.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun CastIngredientRow(ingredient: CastIngredient, small: Boolean, amounts: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val size = if (small) 18.sp else 22.sp
    val line = if (small) 23.sp else 28.sp
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (ingredient.amount.isNotEmpty()) {
            Text(
                text = ingredient.amount,
                modifier = Modifier.width(if (small) 72.dp else 92.dp),
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = size, lineHeight = line, fontWeight = FontWeight.Bold),
                color = colors.onBackground,
                maxLines = 2
            )
        } else if (amounts) {
            Spacer(Modifier.width(if (small) 72.dp else 92.dp))
        }
        Text(
            text = ingredient.name,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = size, lineHeight = line),
            color = colors.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (ingredient.atHome) {
            Box(
                modifier = Modifier.padding(top = 3.dp).size(if (small) 20.dp else 24.dp)
                    .background(LarderTheme.colors.successContainer, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                LarderIcon(LarderIcons.Check, contentDescription = null, size = if (small) 14.dp else 16.dp, tint = LarderTheme.colors.onSuccessContainer)
            }
        }
    }
}

// --- Previews (fixed sample data; a drawn stand-in, never a real picture) ------------------------

private val previewDeck = CastDeck(
    title = "Spinach and yoghurt eggs on sourdough toast",
    ingredients = listOf(
        CastIngredient("4 slices", "Sourdough bread", true),
        CastIngredient("100 g", "Baby spinach", true),
        CastIngredient("150 g", "Greek yoghurt", true),
        CastIngredient("4", "Free-range eggs", true),
        CastIngredient("1 clove", "Garlic", false),
        CastIngredient("1 tbsp", "Olive oil", false),
        CastIngredient("1 pinch", "Chilli flakes", false),
        CastIngredient("", "Salt and pepper", false)
    ),
    steps = listOf(
        "Stir the grated garlic and a pinch of salt into the yoghurt and leave it at room temperature.",
        "Toast the bread. Day-old sourdough toasts better than fresh.",
        "Warm the oil in a pan, add the spinach and turn it for a minute until it wilts. Season.",
        "Fry or poach the eggs to your liking.",
        "Spread the yoghurt on the toast, pile on the spinach, top with the eggs and finish with chilli flakes."
    ),
    tip = "Check the bread before using it: one day past a best-before date is usually fine, but not if there is any mould."
)

private val previewFacts = listOf("15 min", "2 servings")

@Preview(widthDp = 960, heightDp = 540)
@Composable
internal fun RecipeCastOverviewPreview() = LarderTheme {
    RecipeCastScreen(previewDeck, 0, CastPictures(dish = SampleDishPainter()), previewFacts)
}

@Preview(widthDp = 960, heightDp = 540)
@Composable
internal fun RecipeCastOverviewNoPicturePreview() = LarderTheme {
    RecipeCastScreen(previewDeck, 0, CastPictures(), previewFacts)
}

@Preview(widthDp = 960, heightDp = 540)
@Composable
internal fun RecipeCastStepPreview() = LarderTheme {
    RecipeCastScreen(previewDeck, 2, CastPictures(), previewFacts)
}

@Preview(widthDp = 960, heightDp = 540)
@Composable
internal fun RecipeCastLastStepPicturePreview() = LarderTheme {
    RecipeCastScreen(previewDeck, 5, CastPictures(dish = SampleDishPainter(), steps = mapOf(4 to SampleDishPainter(step = 4))), previewFacts)
}

/** A 4K TV at a low density, or a small monitor: the same layout scaled, letterboxed when not 16:9. */
@Preview(widthDp = 640, heightDp = 480)
@Composable
internal fun RecipeCastFourByThreePreview() = LarderTheme {
    RecipeCastScreen(
        previewDeck.copy(ingredients = previewDeck.ingredients + List(6) { CastIngredient("", "Extra ${it + 1}", false) }),
        1,
        CastPictures(),
        previewFacts
    )
}

@Preview(widthDp = 960, heightDp = 540)
@Composable
internal fun RecipeCastOwnTextPreview() = LarderTheme {
    RecipeCastScreen(
        CastDeck(
            title = "Gran's scones",
            ingredients = listOf(CastIngredient("", "Self-raising flour", false), CastIngredient("", "Butter", true), CastIngredient("", "Milk", true)),
            steps = listOf(
                "Rub 100 g cold butter into 250 g self-raising flour until it looks like breadcrumbs.\nStir in 2 tbsp sugar and a pinch of salt.",
                "Make a well, pour in 150 ml milk and bring it together with a knife. Don't knead."
            ),
            tip = null,
            numbered = false
        ),
        1,
        CastPictures(),
        emptyList()
    )
}

@Preview(widthDp = 960, heightDp = 540, locale = "ru")
@Composable
internal fun RecipeCastRussianPreview() = LarderTheme {
    RecipeCastScreen(
        CastDeck(
            title = "Яйца со шпинатом и йогуртом на тосте из хлеба на закваске",
            ingredients = listOf(
                CastIngredient("4 ломтика", "Хлеб на закваске", true),
                CastIngredient("100 г", "Молодой шпинат", true),
                CastIngredient("150 г", "Греческий йогурт", true),
                CastIngredient("1 зубчик", "Чеснок", false)
            ),
            steps = listOf(
                "Смешайте тёртый чеснок и щепотку соли с йогуртом.",
                "Разогрейте масло на сковороде, добавьте шпинат и помешивайте минуту, пока он не опадёт. Посолите."
            ),
            tip = null
        ),
        2,
        CastPictures(),
        listOf("15 мин", "2 порции")
    )
}

@PreviewLightDark
@Composable
internal fun CastControlBarPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(verticalArrangement = Arrangement.spacedBy(LarderSpace.s4)) {
            CastShowButton(onClick = {}, modifier = Modifier.padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s2))
            CastControlBar(page = 0, lastPage = 5, onPrevious = {}, onNext = {}, onStop = {})
            CastControlBar(page = 2, lastPage = 5, onPrevious = {}, onNext = {}, onStop = {})
            CastControlBar(page = 5, lastPage = 5, onPrevious = {}, onNext = {}, onStop = {})
        }
    }
}

@Preview(locale = "ru", fontScale = 1.5f, widthDp = 360)
@Composable
internal fun CastControlBarLargeRussianPreview() = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.background) {
        Column(verticalArrangement = Arrangement.spacedBy(LarderSpace.s4)) {
            CastShowButton(onClick = {}, modifier = Modifier.padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s2))
            CastControlBar(page = 2, lastPage = 5, onPrevious = {}, onNext = {}, onStop = {})
        }
    }
}
