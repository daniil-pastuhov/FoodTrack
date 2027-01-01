package com.foodtracker.android.ui.navigation

import android.os.Bundle
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.staticCompositionLocalOf
import com.foodtracker.android.camera.CameraScanMode
import com.foodtracker.android.ui.design.LarderTab
import com.foodtracker.model.ShelfLifeSource
import com.foodtracker.model.ShelfLifeSuggestion
import com.foodtracker.review.ReviewPrompter
import kotlinx.datetime.LocalDate

/** Everywhere the app can go. The same list as iOS; see docs/design/IMPLEMENTATION.md. */
sealed interface LarderRoute {
    data object Home : LarderRoute
    data object Recipe : LarderRoute
    data object Shopping : LarderRoute
    data object Settings : LarderRoute

    /** Opens over the current screen, so it never becomes the current route itself. */
    data class ProductDetail(val itemId: String) : LarderRoute
    data class AddItem(val mode: AddItemMode = AddItemMode.New) : LarderRoute
    data class Scanner(val mode: CameraScanMode = CameraScanMode.BARCODE) : LarderRoute
    data object Categories : LarderRoute

    /** Settings › Staples, also opened from the Recipe form's staples line. */
    data object Staples : LarderRoute

    /** Settings › How it works: the static help page. */
    data object Help : LarderRoute

    /** The shopping list's "Where to buy it" (Groceries, testers only). */
    data object GroceryWhere : LarderRoute

    /** A saved recipe or menu, by its saved row's id. */
    data class RecipeResult(val savedId: String, val justWritten: Boolean = false) : LarderRoute

    /** One dish of a saved menu: its day and course by position. */
    data class MenuDish(val savedId: String, val day: Int, val course: Int, val justWritten: Boolean = false) : LarderRoute

    /** The Recipe form ("Cook from my pantry"), pushed from the Recipes tab, or from "Describe
     *  what you want"'s Change. */
    data object RecipeForm : LarderRoute

    /** "Describe what you want": a wish and the form's actions. */
    data object RecipeWish : LarderRoute

    /** "Your own recipe": a new one, or [savedId]'s, opened with Edit. [prefill]: the text a read
     *  from photos found ("Write it down from the text found"), for a new one. */
    data class OwnRecipe(val savedId: String? = null, val prefill: String? = null) : LarderRoute

    /** "Import from photos": the camera and its tray. */
    data object RecipeImportCamera : LarderRoute

    /** "Import from photos": the photos, the language and the readers. */
    data object RecipeImport : LarderRoute

    /** "Import from photos": the phone's read, checked before it is saved. */
    data object RecipeImportCheck : LarderRoute
    data object RecipeSettings : LarderRoute

    /** The taste profile quiz, over Recipe settings. */
    data object TasteProfile : LarderRoute
    data object Onboarding : LarderRoute
}

sealed interface AddItemMode {
    data object New : AddItemMode
    data class Prefilled(val prefill: ItemPrefill) : AddItemMode
    data class Edit(val itemId: String) : AddItemMode
}

/** What a scan or a shopping list row already knows about the item being added. */
data class ItemPrefill(
    val barcode: String? = null,
    val name: String? = null,
    val brand: String? = null,
    val imageUrl: String? = null,
    val expiryDate: LocalDate? = null,
    val category: String? = null,
    /** How many to start from: a shopping list entry's quantity, or 1. */
    val quantity: Int = 1,
    /** Expiry to start from when the scan had no date of its own: the shelf life this barcode
     *  was last given, or its category's default. */
    val suggestion: ShelfLifeSuggestion? = null
)

/** The form's route for the activity's saved state, the only one kept there; [addItemRouteOf]
 *  reads it back. */
fun LarderRoute.AddItem.toBundle(): Bundle = Bundle().also { bundle ->
    when (mode) {
        AddItemMode.New -> Unit
        is AddItemMode.Edit -> bundle.putString("itemId", mode.itemId)
        is AddItemMode.Prefilled -> bundle.putBundle("prefill", Bundle().apply {
            putString("barcode", mode.prefill.barcode)
            putString("name", mode.prefill.name)
            putString("brand", mode.prefill.brand)
            putString("imageUrl", mode.prefill.imageUrl)
            putString("expiryDate", mode.prefill.expiryDate?.toString())
            putString("category", mode.prefill.category)
            putInt("quantity", mode.prefill.quantity)
            putString("suggestion", mode.prefill.suggestion?.toSavedText())
        })
    }
}

fun addItemRouteOf(bundle: Bundle): LarderRoute.AddItem {
    bundle.getString("itemId")?.let { return LarderRoute.AddItem(AddItemMode.Edit(it)) }
    val prefill = bundle.getBundle("prefill") ?: return LarderRoute.AddItem()
    return LarderRoute.AddItem(
        AddItemMode.Prefilled(
            ItemPrefill(
                barcode = prefill.getString("barcode"),
                name = prefill.getString("name"),
                brand = prefill.getString("brand"),
                imageUrl = prefill.getString("imageUrl"),
                expiryDate = prefill.getString("expiryDate")?.let(LocalDate::parse),
                category = prefill.getString("category"),
                quantity = prefill.getInt("quantity", 1),
                suggestion = prefill.getString("suggestion")?.let(::savedSuggestionOf)
            )
        )
    )
}

internal fun ShelfLifeSuggestion.toSavedText(): String = "$date $source ${days ?: ""}"

internal fun savedSuggestionOf(text: String): ShelfLifeSuggestion? {
    val (date, source, days) = text.split(" ")
    return ShelfLifeSource.entries.firstOrNull { it.name == source }
        ?.let { ShelfLifeSuggestion(LocalDate.parse(date), it, days.toIntOrNull()) }
}

/** Where the scanner and the form go back to, after the activity is recreated: the tab they were
 *  opened from, or Home for a screen that may not be there any more. */
internal val ReturnScreenSaver = Saver<LarderRoute, String>(
    save = { (it.tab ?: LarderTab.Home).name },
    restore = { saved -> LarderTab.entries.firstOrNull { it.name == saved }?.route }
)

/** The tab this route belongs to, or null for a pushed or modal route. */
val LarderRoute.tab: LarderTab?
    get() = when (this) {
        LarderRoute.Home -> LarderTab.Home
        LarderRoute.Recipe -> LarderTab.Recipe
        LarderRoute.Shopping -> LarderTab.Shopping
        LarderRoute.Settings -> LarderTab.Settings
        else -> null
    }

val LarderTab.route: LarderRoute
    get() = when (this) {
        LarderTab.Home -> LarderRoute.Home
        LarderTab.Recipe -> LarderRoute.Recipe
        LarderTab.Shopping -> LarderRoute.Shopping
        LarderTab.Settings -> LarderRoute.Settings
    }

/** How a screen moves somewhere else without the root having to pass it a callback. */
fun interface LarderNavigator {
    fun navigate(route: LarderRoute)
}

/** Provided by the root around every screen. */
/** Shows a snackbar through the Root's host, so a screen can offer Undo or Try again itself. */
fun interface LarderSnackbars {
    fun show(message: String, actionLabel: String?, onAction: (() -> Unit)?)
}

val LocalLarderSnackbars = staticCompositionLocalOf { LarderSnackbars { _, _, _ -> } }

val LocalLarderNavigator = staticCompositionLocalOf { LarderNavigator { } }

/** The rating prompt's hooks for screens that report a moment or a problem (see
 *  `ReviewPrompter`). Null outside the root, where nothing is reported. */
val LocalReviewPrompter = staticCompositionLocalOf<ReviewPrompter?> { null }
