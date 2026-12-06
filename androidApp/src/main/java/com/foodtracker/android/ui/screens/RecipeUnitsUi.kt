package com.foodtracker.android.ui.screens

import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.foodtracker.android.R
import com.foodtracker.android.ui.design.LarderDivider
import com.foodtracker.android.ui.design.LarderGroup
import com.foodtracker.android.ui.design.LarderIcon
import com.foodtracker.android.ui.design.LarderIcons
import com.foodtracker.android.ui.design.LarderSheet
import com.foodtracker.android.ui.theme.LarderSpace
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.recipe.KitchenConversion
import com.foodtracker.recipe.KitchenUnitContext
import com.foodtracker.recipe.KitchenUnitVariant
import com.foodtracker.recipe.OnlineUnitTarget
import com.foodtracker.recipe.Recipe
import com.foodtracker.recipe.RecipeIngredient
import com.foodtracker.recipe.RecipeSource
import com.foodtracker.recipe.convertKitchenAmount

/*
 * "Other measures" on a recipe's page (design docs/design/src/pages/units.html; rule
 * shared/.../recipe/KitchenUnits.kt): an amount the rule can read is drawn as a link, and a tap on
 * its ingredient row opens a sheet with the same amount in other units, and "Convert to <unit>
 * online" where the table has no value for this food. Nothing is stored and nothing reaches our
 * server; the online search leaves the phone only on that tap, to the person's own search app.
 */

/** Overrides the reader's region and language (previews, screenshots); null: the device's. */
internal val LocalKitchenUnitContext = compositionLocalOf<KitchenUnitContext?> { null }

/** Debug demo (MainActivity's demoUnits extra): the first ingredient whose name contains this
 *  opens its sheet once, for the store and design screenshots. */
internal object UnitsDemo {
    @Volatile var openFor: String? = null

    /** A recipe whose amounts show every kind of row: by weight, within volume, online. */
    val sampleRecipe = Recipe(
        title = "Soda bread with leek soup",
        summary = "A quick loaf and a pot of soup from what is in the cupboard.",
        minutes = 50,
        servings = 4,
        ingredients = listOf(
            RecipeIngredient("2 cups", "plain flour"),
            RecipeIngredient("1 tsp", "bicarbonate of soda"),
            RecipeIngredient("1 tsp", "salt"),
            RecipeIngredient("300 ml", "buttermilk"),
            RecipeIngredient("2 tbsp", "butter"),
            RecipeIngredient("3", "leeks", fromPantry = true),
            RecipeIngredient("1 l", "vegetable stock"),
            RecipeIngredient("100 ml", "cream", fromPantry = true),
            RecipeIngredient("", "pepper")
        ),
        steps = listOf("Mix the flour, soda and salt, stir in the buttermilk and bake for 30 minutes.", "Soften the leeks in the butter, add the stock and simmer, then stir in the cream."),
        source = RecipeSource.DEVICE
    )
}

/** The reader as the device says: the system region (never the app's language) decides cups and
 *  spoons; the app's language how they are written. */
@Composable
internal fun rememberKitchenUnitContext(): KitchenUnitContext {
    LocalKitchenUnitContext.current?.let { return it }
    val language = LocalConfiguration.current.locales[0].language
    return remember(language) { KitchenUnitContext(Resources.getSystem().configuration.locales[0].country, language) }
}

/** An ingredient's other measures, or null when its amount isn't read (then nothing is tappable). */
internal class AmountUnits(val ingredient: RecipeIngredient, val conversion: KitchenConversion, val context: KitchenUnitContext) {
    var open by mutableStateOf(false)
}

@Composable
internal fun rememberAmountUnits(ingredient: RecipeIngredient): AmountUnits? {
    val context = rememberKitchenUnitContext()
    return remember(ingredient.amount, ingredient.name, context.region, context.language) {
        convertKitchenAmount(ingredient.amount, ingredient.name, context)
            ?.takeIf { it.rows.isNotEmpty() || it.online != null }
            ?.let { conversion -> AmountUnits(ingredient, conversion, context) }
    }.also { units ->
        // After the row is really on screen: a composition thrown away would lose the demo.
        if (units != null) LaunchedEffect(units) {
            val demo = UnitsDemo.openFor
            if (demo != null && ingredient.name.contains(demo, ignoreCase = true)) {
                UnitsDemo.openFor = null
                units.open = true
            }
        }
    }
}

/** The ingredient row as a button when its amount can be shown otherwise: the whole row is the
 *  touch target (every row is at least 48dp tall), so the narrow amount column needn't be. */
@Composable
internal fun Modifier.amountUnitsClickable(units: AmountUnits?): Modifier {
    if (units == null) return this
    val label = stringResource(R.string.recipe_units_action)
    return this
        .clickable(onClickLabel = label, role = Role.Button) { units.open = true }
}

/** The amount in its column: a link (accent, underlined) when it can be shown in other units. */
@Composable
internal fun IngredientAmountText(ingredient: RecipeIngredient, units: AmountUnits?, modifier: Modifier = Modifier) {
    Text(
        text = ingredient.amount,
        modifier = modifier,
        style = MaterialTheme.typography.labelLarge,
        color = if (units != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        textDecoration = if (units != null) TextDecoration.Underline else null
    )
    if (units != null && units.open) {
        AmountUnitsSheet(units, onDismiss = { units.open = false })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AmountUnitsSheet(units: AmountUnits, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    LarderSheet(onDismissRequest = onDismiss, title = stringResource(R.string.recipe_units_title)) {
        AmountUnitsSheetBody(units.ingredient, units.conversion, searchFailed = failed, onSearch = { target ->
            val query = unitsSearchQuery(context.resources, target, units.ingredient)
            if (openWebSearch(context, query)) onDismiss() else failed = true
        })
    }
}

/** The sheet's body: the amount and food, how a regional unit was read, the other measures (each
 *  "about" when approximate), "Convert to … online" when the other dimension has no value, and
 *  the notes that apply. */
@Composable
internal fun AmountUnitsSheetBody(ingredient: RecipeIngredient, conversion: KitchenConversion, searchFailed: Boolean = false, onSearch: (OnlineUnitTarget) -> Unit) {
    val resources = LocalContext.current.resources
    Column(verticalArrangement = Arrangement.spacedBy(LarderSpace.s3)) {
        Column {
            Text(
                text = isolatedUnits(ingredient.amount) + " " + isolatedUnits(ingredient.name),
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            conversion.readAs?.let {
                Text(stringResource(R.string.recipe_units_read_as, variantLabel(resources, it)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        LarderGroup {
            conversion.rows.forEachIndexed { index, row ->
                if (index > 0) LarderDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .semantics(mergeDescendants = true) {}
                        .padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s3),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = if (row.approximate) stringResource(R.string.recipe_units_about, row.text) else row.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    row.variant?.let {
                        Text(variantLabel(resources, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            conversion.online?.let { target ->
                if (conversion.rows.isNotEmpty()) LarderDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { onSearch(target) }
                        .heightIn(min = 52.dp)
                        .padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s3),
                    horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LarderIcon(LarderIcons.Search, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(onlineLabel(resources, target), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                    LarderIcon(LarderIcons.Globe, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        val notes = buildList {
            if (conversion.rows.any { it.byWeight }) add(stringResource(R.string.recipe_units_weight_note, ingredient.name.trim()))
            if (conversion.rows.isNotEmpty()) add(stringResource(R.string.recipe_units_rounded_note))
            if (conversion.online != null) add(stringResource(R.string.recipe_units_online_note))
        }
        notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (searchFailed) {
            Text(stringResource(R.string.recipe_units_no_browser), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

/** Text from the recipe set among ours, isolated so a right-to-left name keeps its direction. */
private fun isolatedUnits(text: String): String = "⁨" + text.trim() + "⁩"

internal fun variantLabel(resources: Resources, variant: KitchenUnitVariant): String = resources.getString(
    when (variant) {
        KitchenUnitVariant.US_CUP -> R.string.recipe_units_us_cup
        KitchenUnitVariant.METRIC_CUP -> R.string.recipe_units_metric_cup
        KitchenUnitVariant.AU_TBSP -> R.string.recipe_units_au_tbsp
        KitchenUnitVariant.US_FL_OZ -> R.string.recipe_units_us_fl_oz
        KitchenUnitVariant.UK_FL_OZ -> R.string.recipe_units_uk_fl_oz
    }
)

internal fun onlineLabel(resources: Resources, target: OnlineUnitTarget): String = resources.getString(
    when (target) {
        OnlineUnitTarget.GRAMS -> R.string.recipe_units_online_grams
        OnlineUnitTarget.OUNCES -> R.string.recipe_units_online_ounces
        OnlineUnitTarget.MILLILITRES -> R.string.recipe_units_online_millilitres
        OnlineUnitTarget.DECILITRES -> R.string.recipe_units_online_decilitres
        OnlineUnitTarget.CUPS -> R.string.recipe_units_online_cups
    }
)

/** What is searched: the amount and the name as the recipe has them, and the unit wanted, in the
 *  app's language ("1 l vegetable stock in grams"). Nothing else. */
internal fun unitsSearchQuery(resources: Resources, target: OnlineUnitTarget, ingredient: RecipeIngredient): String = resources.getString(
    when (target) {
        OnlineUnitTarget.GRAMS -> R.string.recipe_units_query_grams
        OnlineUnitTarget.OUNCES -> R.string.recipe_units_query_ounces
        OnlineUnitTarget.MILLILITRES -> R.string.recipe_units_query_millilitres
        OnlineUnitTarget.DECILITRES -> R.string.recipe_units_query_decilitres
        OnlineUnitTarget.CUPS -> R.string.recipe_units_query_cups
    },
    ingredient.amount.trim(),
    ingredient.name.trim()
)

/**
 * Searches the web for [query] with the device's own search: Intent.ACTION_WEB_SEARCH with
 * SearchManager.QUERY, which the default search app or browser handles with its default engine.
 * startActivity needs no <queries> entry (package visibility only limits looking apps up); with no
 * handler it throws, and then a browser opens the search page; false when nothing can.
 */
internal fun openWebSearch(context: Context, query: String): Boolean {
    val search = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, query)
    if (start(context, search)) return true
    val page = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(query)))
    return start(context, page)
}

private fun start(context: Context, intent: Intent): Boolean = try {
    context.startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

// ---------------------------------------------------------------------------------------------
// Previews: a fixed region and language, never the machine's.

@Composable
private fun UnitsPreviewSheet(amount: String, name: String, region: String, language: String, searchFailed: Boolean = false) = LarderTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(modifier = Modifier.padding(LarderSpace.s4)) {
            val ingredient = RecipeIngredient(amount, name)
            val conversion = convertKitchenAmount(amount, name, KitchenUnitContext(region, language)) ?: return@Column
            AmountUnitsSheetBody(ingredient, conversion, searchFailed = searchFailed, onSearch = {})
        }
    }
}

/** A cup of flour in the UK: the cup read as a US cup, millilitres, and weights by the table. */
@PreviewLightDark
@Composable
internal fun AmountUnitsFlourPreview() = UnitsPreviewSheet("1 cup", "plain flour", "GB", "en")

/** Stock has no value in the table: the volumes, then "Convert to grams online". */
@Preview
@Composable
internal fun AmountUnitsOnlinePreview() = UnitsPreviewSheet("1 l", "vegetable stock", "GB", "en")

/** Swedish: decilitres first, Swedish spoons, decimal commas. */
@Preview(locale = "sv")
@Composable
internal fun AmountUnitsSwedishPreview() = UnitsPreviewSheet("3 dl", "vetemjöl", "SE", "sv")

/** Russian, which runs long, at large text, with the search having failed. */
@Preview(locale = "ru", fontScale = 1.5f)
@Composable
internal fun AmountUnitsRussianPreview() = UnitsPreviewSheet("200 г", "нут", "RU", "ru", searchFailed = true)

/** The rows on the page: read amounts are links, the rest stay plain. */
@PreviewLightDark
@Composable
internal fun IngredientAmountLinksPreview() = LarderTheme {
    androidx.compose.runtime.CompositionLocalProvider(LocalKitchenUnitContext provides KitchenUnitContext("GB", "en")) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.padding(LarderSpace.s4)) {
                LarderGroup {
                    listOf(
                        RecipeIngredient("2 cups", "plain flour"),
                        RecipeIngredient("300 ml", "buttermilk"),
                        RecipeIngredient("3", "leeks", fromPantry = true),
                        RecipeIngredient("a pinch", "salt")
                    ).forEachIndexed { index, ingredient ->
                        if (index > 0) LarderDivider()
                        val units = rememberAmountUnits(ingredient)
                        Row(
                            modifier = Modifier.fillMaxWidth().amountUnitsClickable(units).heightIn(min = 48.dp).padding(horizontal = LarderSpace.s4, vertical = LarderSpace.s3),
                            horizontalArrangement = Arrangement.spacedBy(LarderSpace.s3),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IngredientAmountText(ingredient, units, Modifier.width(72.dp))
                            Text(ingredient.name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}
