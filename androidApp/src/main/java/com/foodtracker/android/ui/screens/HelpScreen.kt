package com.foodtracker.android.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.foodtracker.android.R
import com.foodtracker.android.ui.design.LarderDivider
import com.foodtracker.android.ui.design.LarderGroup
import com.foodtracker.android.ui.design.LarderTopBar
import com.foodtracker.android.ui.design.SectionHeader
import com.foodtracker.android.ui.theme.LarderSpace
import com.foodtracker.android.ui.theme.LarderTheme

/** Keeps the column readable on a tablet, as Settings does. */
private val HelpMaxWidth = 640.dp

/** One topic: an optional title (a scanner mode's own name where there is one) and its text. */
private data class HelpTopic(@StringRes val title: Int?, @StringRes val body: Int)

private data class HelpSection(
    @StringRes val header: Int,
    val topics: List<HelpTopic>,
    @StringRes val intro: Int? = null,
    @StringRes val footer: Int? = null
)

/** The page's whole content, fixed: nothing here depends on state, the device or the server.
 *  iOS: `HelpView`, the same sections in the same order. */
private val HelpSections = listOf(
    HelpSection(
        header = R.string.help_adding_header,
        intro = R.string.help_adding_intro,
        topics = listOf(
            HelpTopic(R.string.scan_mode_barcode, R.string.help_barcode_body),
            HelpTopic(R.string.scan_mode_date_ocr, R.string.help_date_body),
            HelpTopic(R.string.scan_mode_photo, R.string.help_photo_body),
            HelpTopic(R.string.scan_mode_batch, R.string.help_batch_body),
            HelpTopic(R.string.scan_mode_receipt, R.string.help_receipt_body),
            HelpTopic(R.string.help_by_hand_title, R.string.help_by_hand_body)
        )
    ),
    HelpSection(
        header = R.string.help_dates_header,
        topics = listOf(
            HelpTopic(R.string.help_reminders_title, R.string.help_reminders_body),
            HelpTopic(R.string.help_soon_title, R.string.help_soon_body),
            HelpTopic(R.string.help_use_one_title, R.string.help_use_one_body)
        )
    ),
    HelpSection(
        header = R.string.help_shopping_header,
        topics = listOf(
            HelpTopic(R.string.help_shopping_title, R.string.help_shopping_body),
            HelpTopic(R.string.staples_title, R.string.help_staples_body)
        )
    ),
    HelpSection(
        header = R.string.help_recipes_header,
        intro = R.string.help_recipes_intro,
        topics = listOf(
            HelpTopic(R.string.recipe_share_prompt, R.string.help_recipe_prompt_body),
            HelpTopic(R.string.help_recipe_device_title, R.string.help_recipe_device_body),
            HelpTopic(R.string.help_recipe_packs_title, R.string.help_recipe_packs_body),
            HelpTopic(R.string.help_recipe_import_title, R.string.help_recipe_import_body),
            HelpTopic(R.string.help_recipe_cast_title, R.string.help_recipe_cast_body)
        ),
        footer = R.string.help_recipes_more
    ),
    HelpSection(
        header = R.string.help_data_header,
        topics = listOf(
            HelpTopic(null, R.string.settings_backup_desc),
            HelpTopic(null, R.string.help_data_sent)
        )
    )
)

/**
 * Settings › How it works: a short, static page on the scanner's modes, reminders, the shopping
 * list and staples, the ways to get a recipe and where the data is. It stores nothing and calls
 * nothing; the recipe part only points to "How recipes work" in Recipe settings, which knows what
 * this device and build offer.
 */
@Composable
fun HelpScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    HelpPage(HelpSections, onBack, modifier)
}

/** The page with [sections] of it: all of them on screen, a part in each preview. */
@Composable
private fun HelpPage(sections: List<HelpSection>, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Scaffold(
        topBar = { LarderTopBar(title = stringResource(R.string.help_title), onBack = onBack) },
        modifier = modifier.fillMaxSize()
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = LarderSpace.s4),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = HelpMaxWidth)
                    .fillMaxWidth()
                    .padding(bottom = LarderSpace.s8)
            ) {
                sections.forEach { section -> HelpSectionView(section, first = section == HelpSections.first()) }
            }
        }
    }
}

@Composable
private fun HelpSectionView(section: HelpSection, first: Boolean) {
    val scheme = MaterialTheme.colorScheme
    SectionHeader(stringResource(section.header), first = first)
    section.intro?.let {
        Text(
            text = stringResource(it),
            modifier = Modifier.padding(bottom = LarderSpace.s3),
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant
        )
    }
    LarderGroup {
        section.topics.forEachIndexed { index, topic ->
            if (index > 0) LarderDivider()
            Column(
                modifier = Modifier.fillMaxWidth().padding(LarderSpace.s4),
                verticalArrangement = Arrangement.spacedBy(LarderSpace.s1)
            ) {
                topic.title?.let {
                    Text(stringResource(it), style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                }
                Text(
                    stringResource(topic.body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (topic.title == null) scheme.onSurface else scheme.onSurfaceVariant
                )
            }
        }
    }
    section.footer?.let {
        Text(
            text = stringResource(it),
            modifier = Modifier.padding(start = LarderSpace.s2, top = LarderSpace.s2, end = LarderSpace.s2),
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant
        )
    }
}

/*
 * The page in two previews of normal height, which together show every section: one at 2400dp
 * ran out of memory in CI's screenshot job. Split by HelpSections' order: adding food and dates,
 * then the rest.
 */
@Preview(heightDp = 1200)
@Composable
internal fun HelpScreenAddingPreview() = HelpPagePreview(HelpSections.take(2))

@Preview(heightDp = 1000)
@Composable
internal fun HelpScreenRestPreview() = HelpPagePreview(HelpSections.drop(2))

@Composable
private fun HelpPagePreview(sections: List<HelpSection>) = LarderTheme(darkTheme = isSystemInDarkTheme()) {
    Surface(color = MaterialTheme.colorScheme.background) {
        HelpPage(sections, onBack = {})
    }
}
