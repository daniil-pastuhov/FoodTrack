package com.foodtracker.android.appfunctions

import android.content.Context
import com.foodtracker.android.notification.NotificationHelper
import com.foodtracker.android.util.storageLocationLabel
import com.foodtracker.assistant.ASSISTANT_NAMES_MAX
import com.foodtracker.assistant.ASSISTANT_NAME_MAX
import com.foodtracker.assistant.AssistantItem
import com.foodtracker.assistant.AssistantNames
import com.foodtracker.assistant.ItemMatch
import com.foodtracker.assistant.NewItemCheck
import com.foodtracker.assistant.StapleMatch
import com.foodtracker.assistant.assistantLocation
import com.foodtracker.assistant.assistantName
import com.foodtracker.assistant.assistantNewItem
import com.foodtracker.assistant.assistantShoppingNames
import com.foodtracker.assistant.findPantryItem
import com.foodtracker.assistant.findStaple
import com.foodtracker.model.MAX_ITEM_QUANTITY
import com.foodtracker.model.PantryItem
import com.foodtracker.recipe.appRecipeLanguage
import com.foodtracker.repository.PantryRepository
import com.foodtracker.repository.ShoppingListRepository
import com.foodtracker.repository.StapleRepository
import com.foodtracker.staples.stapleLanguage
import com.foodtracker.util.DateUtils
import com.foodtracker.viewmodel.PantryStateHolder
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toJavaLocalDate

/** What an assistant action came to: done with its confirmation, or refused with a plain
 *  English reason that names nothing but what the assistant said. */
sealed interface AssistantOutcome<out T> {
    data class Done<T>(val value: T) : AssistantOutcome<T>

    /** The request can't be carried out as given (a bad name, quantity or date, or a name that
     *  matches several things). Nothing was written. */
    data class Invalid(val message: String) : AssistantOutcome<Nothing>

    /** No staple or pantry item answers to the name. Nothing was written. */
    data class NotFound(val message: String) : AssistantOutcome<Nothing>
}

/**
 * The four assistant actions (CLAUDE.md "Assistant actions"), as plain suspend functions with no
 * API 36 type in them, so they run and are tested on any API level; [FoodTrackerAppFunctions] is
 * only the AppFunctions shell around them. Which name is meant and whether a value is acceptable
 * is decided by the shared rule (`com.foodtracker.assistant.AssistantRules`), nothing here.
 *
 * Writes go through [PantryStateHolder]'s suspend cores, the same paths the app's screens use, so
 * the running app, its widgets (`WidgetUpdater` observes the holder) and a later in-app change
 * all see them. Reads come straight from the repositories, so a cold process started only to run
 * an action never waits for the holder's state to load. Reminders are this class's job, as they
 * are the screens': a new item's is scheduled, a used-up item's cancelled.
 *
 * What goes back is a confirmation only: counts, the name acted on, a new item's date and place.
 * Never a list of the pantry or the shopping list, and a refusal of an ambiguous name carries the
 * count, never the names. Nothing here touches the rating prompt.
 */
class AssistantActions(
    private val context: Context,
    private val pantry: PantryStateHolder,
    private val pantryRepository: PantryRepository,
    private val shoppingListRepository: ShoppingListRepository,
    private val stapleRepository: StapleRepository,
    private val today: () -> LocalDate = DateUtils::today,
    /** The app's language as a staple language code (what Staples shows names in). */
    private val language: () -> String = {
        stapleLanguage(appRecipeLanguage(context.resources.configuration.locales[0].toLanguageTag()))
    },
    /** A storage location's name as the app shows it. */
    private val locationName: (String) -> String = { storageLocationLabel(context.resources, it) },
    private val nowMillis: () -> Long = System::currentTimeMillis
) {

    /** Puts [names] on the shopping list through its ordinary path (a name already on it is
     *  skipped; each name's remembered section and place come back). */
    suspend fun addToShoppingList(names: List<String>): AssistantOutcome<ShoppingListAddition> =
        when (val check = assistantShoppingNames(names)) {
            AssistantNames.Empty -> AssistantOutcome.Invalid("No item name was given. Nothing was added.")
            is AssistantNames.TooLong -> AssistantOutcome.Invalid(TOO_LONG)
            is AssistantNames.TooMany -> AssistantOutcome.Invalid(
                "${check.count} items were given; at most $ASSISTANT_NAMES_MAX can be added at once. Nothing was added."
            )
            is AssistantNames.Ok -> {
                val added = pantry.addShoppingListEntriesNow(check.names)
                AssistantOutcome.Done(ShoppingListAddition(added = added, alreadyListed = check.names.size - added))
            }
        }

    /** Puts the staple [said] names on the shopping list, as its "Ran out" button does. */
    suspend fun markStapleRanOut(said: String): AssistantOutcome<StapleRanOut> {
        val name = assistantName(said) ?: return AssistantOutcome.Invalid(NO_NAME)
        val shoppingNames = shoppingListRepository.getEntriesFlow().first().map { it.productName }
        return when (val match = findStaple(name, stapleRepository.getAll(), shoppingNames, language())) {
            StapleMatch.None -> AssistantOutcome.NotFound("\"$name\" is not one of the staples. Nothing was changed.")
            is StapleMatch.Several -> AssistantOutcome.Invalid(
                "${match.count} different staples match \"$name\". Nothing was changed."
            )
            is StapleMatch.Found -> {
                if (!match.alreadyOut) pantry.addShoppingListEntriesNow(listOf(match.shownName))
                AssistantOutcome.Done(StapleRanOut(staple = match.shownName, alreadyListed = match.alreadyOut))
            }
        }
    }

    /**
     * Adds a new pantry item as the add form would with these fields: [quantity] 0 is 1, no
     * [expiry] is a week from today, [storageLocation] matched against the person's locations or
     * else where a new item would start; essential and with its reminder on, which is scheduled.
     */
    suspend fun addPantryItem(
        name: String,
        expiry: LocalDate?,
        quantity: Int,
        storageLocation: String?
    ): AssistantOutcome<PantryItemAdded> {
        val cleanName = assistantName(name) ?: return AssistantOutcome.Invalid(NO_NAME)
        val today = today()
        val check = when (val result = assistantNewItem(quantity, expiry, today)) {
            NewItemCheck.QuantityOutOfRange -> return AssistantOutcome.Invalid(
                "The quantity must be from 1 to $MAX_ITEM_QUANTITY. Nothing was added."
            )
            NewItemCheck.DateImplausible -> return AssistantOutcome.Invalid(
                "The expiry date must be within ${DateUtils.MAX_PLAUSIBLE_EXPIRY_YEARS} years of today. Nothing was added."
            )
            is NewItemCheck.Ok -> result
        }
        val settings = pantry.uiState.value.settings
        val locations = settings.storageLocations
        val place = assistantLocation(
            said = storageLocation?.let(::assistantName),
            locations = locations,
            shownNames = locations.associateWith(locationName),
            fallback = settings.storageLocationForNewItem()
        )
        val item = PantryItem(
            id = "item_${nowMillis()}",
            name = cleanName,
            expiryDate = check.expiry,
            addedDate = today,
            storageLocation = place.location,
            quantity = check.quantity,
            essential = true,
            notificationsEnabled = true
        )
        pantry.saveNewItemQuietly(item)
        NotificationHelper.scheduleNotification(context, item)
        return AssistantOutcome.Done(
            PantryItemAdded(
                name = item.name,
                quantity = item.quantity,
                expiryDate = item.expiryDate.toJavaLocalDate(),
                expiryDateAssumed = check.expiryAssumed,
                storageLocation = locationName(item.storageLocation),
                storageLocationRecognised = place.recognised
            )
        )
    }

    /** Uses one unit of the pantry item [said] names, as "Use one" in the app does. */
    suspend fun useOne(said: String): AssistantOutcome<PantryItemUsed> {
        val name = assistantName(said) ?: return AssistantOutcome.Invalid(NO_NAME)
        val items = pantryRepository.getItemsFlow().first()
            .map { AssistantItem(id = it.id, name = it.name, expiry = it.expiryDate, added = it.addedDate) }
        val id = when (val match = findPantryItem(name, items)) {
            ItemMatch.None -> return AssistantOutcome.NotFound(notInPantry(name))
            is ItemMatch.Several -> return AssistantOutcome.Invalid(
                "${match.names} different pantry items match \"$name\". Nothing was changed."
            )
            is ItemMatch.Found -> match.item.id
        }
        val done = pantry.decrementQuantityNow(id) { removed ->
            NotificationHelper.cancelNotification(context, removed.id)
        } ?: return AssistantOutcome.NotFound(notInPantry(name))
        return AssistantOutcome.Done(
            PantryItemUsed(
                name = done.item.name,
                remaining = done.remaining,
                removed = done.removed,
                addedToShoppingList = done.addedToShoppingList
            )
        )
    }

    private fun notInPantry(name: String) = "No pantry item matches \"$name\". Nothing was changed."

    private companion object {
        const val NO_NAME = "The name is empty or longer than $ASSISTANT_NAME_MAX characters. Nothing was changed."
        const val TOO_LONG = "An item name is longer than $ASSISTANT_NAME_MAX characters. Nothing was added."
    }
}
