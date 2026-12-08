package com.foodtracker.android.appfunctions

import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionDeclaration
import androidx.appfunctions.AppFunctionElementNotFoundException
import androidx.appfunctions.AppFunctionInvalidArgumentException
import androidx.appfunctions.AppFunctionSerializable
import androidx.appfunctions.AppFunctionService
import androidx.appfunctions.AppFunctionServiceEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.toKotlinLocalDate
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.time.LocalDate

/*
 * The assistant actions as AppFunctions (androidx.appfunctions 1.0.0, Android 16 / API 36 and up;
 * CLAUDE.md "Assistant actions"). KSP generates the service FoodTrackerAppFunctionService from this
 * class and assets/foodtracker_app_functions.xml from the KDoc below, which is what an agent reads:
 * each function and parameter gets one plain, neutral sentence about what it does, never an
 * instruction to the agent. The service is declared in AndroidManifest.xml and only enabled from
 * API 36 (@bool/app_functions_enabled).
 *
 * This shell does no work of its own: AssistantActions does it, and this only moves it off the
 * main thread (where calls arrive) and turns a refusal into the AppFunctionException the agent
 * understands. Function ids are "com.foodtracker.android.appfunctions.FoodTrackerAppFunctions#<name>".
 */

/** How the shopping list changed. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class ShoppingListAddition(
    /** How many items were put on the shopping list. */
    val added: Int,
    /** How many of the given items were on the shopping list already and were skipped. */
    val alreadyListed: Int
)

/** The staple that was marked as run out. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class StapleRanOut(
    /** The staple's name as the app shows it. */
    val staple: String,
    /** True when the staple was already on the shopping list, so nothing changed. */
    val alreadyListed: Boolean
)

/** The item that was added to the pantry. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class PantryItemAdded(
    /** The item's name as saved. */
    val name: String,
    /** How many units were added. */
    val quantity: Int,
    /** The item's expiry date. */
    val expiryDate: LocalDate,
    /** True when no expiry date was given and the date is 7 days from today. */
    val expiryDateAssumed: Boolean,
    /** Where the item is stored, as the app shows it. */
    val storageLocation: String,
    /** False when no storage place was given or it matched none of the user's places, so the app's default place was used. */
    val storageLocationRecognised: Boolean
)

/** The pantry item one unit was used from. */
@AppFunctionSerializable(isDescribedByKDoc = true)
data class PantryItemUsed(
    /** The item's name as stored in the pantry. */
    val name: String,
    /** How many units are left; 0 when the item was used up. */
    val remaining: Int,
    /** True when that was the last unit and the item was removed from the pantry. */
    val removed: Boolean,
    /** True when the removed item was put on the shopping list. */
    val addedToShoppingList: Boolean
)

@RequiresApi(36)
@AppFunctionServiceEntryPoint(
    serviceName = "FoodTrackerAppFunctionService",
    appFunctionXmlFileName = "foodtracker_app_functions"
)
abstract class FoodTrackerAppFunctions : AppFunctionService(), KoinComponent {

    private val actions: AssistantActions by inject()

    /**
     * Adds items to the shopping list, skipping any that are already on it.
     *
     * @param names The names of the items to add, such as "milk"; one name may also list several items separated by commas. At most 30 items.
     * @return How many items were added and how many were already on the list.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun addToShoppingList(names: List<String>): ShoppingListAddition =
        perform { addToShoppingList(names) }

    /**
     * Marks one of the user's staples, the basics they always keep at home such as salt or oil, as run out, which puts it on the shopping list.
     *
     * @param stapleName The name of the staple that ran out, such as "olive oil".
     * @return The staple's name and whether it was already on the shopping list.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun markStapleRanOut(stapleName: String): StapleRanOut =
        perform { markStapleRanOut(stapleName) }

    /**
     * Adds a food item to the pantry with its expiry date, quantity and storage place, and sets its expiry reminder.
     *
     * @param name The name of the food, such as "Greek yogurt".
     * @param expiryDate The expiry date printed on the pack; when omitted, the item expires 7 days from today.
     * @param quantity How many units, from 1 to 99; when omitted, 1.
     * @param storageLocation Where the item is kept, such as "Fridge", "Freezer" or "Pantry"; when omitted or not one of the user's places, the app's default place is used.
     * @return The added item's name, quantity, expiry date and storage place, and whether the date and place were assumed.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun addPantryItem(
        name: String,
        expiryDate: LocalDate? = null,
        quantity: Int = 0,
        storageLocation: String? = null
    ): PantryItemAdded =
        perform { addPantryItem(name, expiryDate?.toKotlinLocalDate(), quantity, storageLocation) }

    /**
     * Uses up one unit of a pantry item; using the last unit removes the item, and an item marked essential then goes on the shopping list.
     *
     * @param itemName The name of the pantry item, such as "milk"; when several items have that name, the one that expires first is used.
     * @return The item's name, how many units are left, and whether it was removed and put on the shopping list.
     */
    @AppFunctionDeclaration(isDescribedByKDoc = true)
    suspend fun useOnePantryItem(itemName: String): PantryItemUsed =
        perform { useOne(itemName) }

    private suspend fun <T> perform(action: suspend AssistantActions.() -> AssistantOutcome<T>): T =
        withContext(Dispatchers.Default) {
            when (val outcome = actions.action()) {
                is AssistantOutcome.Done -> outcome.value
                is AssistantOutcome.Invalid -> throw AppFunctionInvalidArgumentException(outcome.message)
                is AssistantOutcome.NotFound -> throw AppFunctionElementNotFoundException(outcome.message)
            }
        }
}
