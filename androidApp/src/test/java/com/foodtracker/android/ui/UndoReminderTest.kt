package com.foodtracker.android.ui

import android.app.AlarmManager
import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.foodtracker.android.notification.ExpiryNotificationReceiver
import com.foodtracker.android.notification.NotificationHelper
import com.foodtracker.android.perf.FakeCategoryPreferenceRepository
import com.foodtracker.android.perf.FakeLocalProductRepository
import com.foodtracker.android.perf.FakePantryRepository
import com.foodtracker.android.perf.FakeProductNameRepository
import com.foodtracker.android.perf.FakeSettingsRepository
import com.foodtracker.android.perf.FakeShoppingListRepository
import com.foodtracker.android.perf.FakeShoppingSectionRepository
import com.foodtracker.android.perf.FakeStapleRepository
import com.foodtracker.android.settings.AndroidRecipeConfigRepository
import com.foodtracker.android.settings.AndroidSettingsRepository
import com.foodtracker.android.ui.navigation.LarderRoute
import com.foodtracker.model.AppSettings
import com.foodtracker.model.NotificationSettings
import com.foodtracker.model.PantryItem
import com.foodtracker.recipe.OnDeviceAvailability
import com.foodtracker.recipe.OnDeviceRecipeModel
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.recipe.SavedRecipe
import com.foodtracker.recipe.SavedRecipeRepository
import com.foodtracker.util.DateUtils
import com.foodtracker.viewmodel.PantryStateHolder
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziActivity
import com.github.takahirom.roborazzi.registerRoborazziActivityToRobolectricIfNeeded
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.coroutines.EmptyCoroutineContext

/** Using up an item and taking it back, through the real root: Undo sets the reminder still to
 *  come, and never sends again one whose time has gone. */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "en-rGB-w393dp-h851dp-normal-long-notround-any-440dpi-keyshidden-nonav")
class UndoReminderTest {

    private val compose = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain
        .outerRule(object : TestWatcher() {
            override fun starting(description: Description) = registerRoborazziActivityToRobolectricIfNeeded()
        })
        .around(compose)

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val stored = FakePantryRepository()

    // Reminders at 00:00 the day before, so today's time has always gone by.
    private val settings = AppSettings(
        onboardingCompleted = true,
        notifications = NotificationSettings(leadDays = 1, hour = 0, minute = 0)
    )

    @Before
    fun setUp() = AndroidSettingsRepository(context).saveSettings(settings)

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun undoDoesNotSendAgainAReminderWhoseTimeHasGone() {
        useUpAndUndo(milk(daysOut = 1))
        assertEquals(0, reminders().size)
    }

    @Test
    fun undoSetsAReminderStillToCome() {
        useUpAndUndo(milk(daysOut = 10))
        assertEquals(1, reminders().size)
    }

    @Test
    fun anItemAddedAfterItsReminderTimeStillGetsOneAtOnce() {
        NotificationHelper.scheduleNotification(context, milk(daysOut = 1))
        assertEquals(1, reminders().size)
    }

    private fun useUpAndUndo(item: PantryItem) {
        stored.itemsFlow.value = listOf(item)
        showRoot()
        compose.onNodeWithContentDescription("Use one: Milk").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(emptyList<PantryItem>(), stored.itemsFlow.value)
        compose.onNodeWithText("Undo").performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(listOf(item), stored.itemsFlow.value)
    }

    private fun milk(daysOut: Int): PantryItem {
        val today = DateUtils.today()
        return PantryItem(
            id = "m",
            name = "Milk",
            expiryDate = LocalDate.fromEpochDays(today.toEpochDays() + daysOut),
            addedDate = today
        )
    }

    /** The per-item alarms, without the summary's. */
    private fun reminders() = shadowOf(alarmManager).scheduledAlarms.filter {
        shadowOf(it.operation).savedIntent.component?.className == ExpiryNotificationReceiver::class.java.name
    }

    private fun showRoot() {
        val shopping = FakeShoppingListRepository()
        val pantry = PantryStateHolder(
            repository = stored,
            settingsRepository = FakeSettingsRepository(settings),
            shoppingListRepository = shopping,
            productNameRepository = FakeProductNameRepository(),
            localProductRepository = FakeLocalProductRepository(),
            categoryPreferenceRepository = FakeCategoryPreferenceRepository(),
            shoppingSectionRepository = FakeShoppingSectionRepository(entries = shopping),
            stapleRepository = FakeStapleRepository(),
            uncategorizedLabel = "Other",
            coroutineScope = scope,
            computationContext = EmptyCoroutineContext
        )
        val recipes = RecipeStateHolder(
            pantry = pantry.uiState,
            onDeviceModel = NoModel,
            savedRecipeRepository = NothingSaved,
            configRepository = AndroidRecipeConfigRepository(ApplicationProvider.getApplicationContext()),
            coroutineScope = scope
        )
        compose.setContent { FoodTrackerRoot(pantry, recipes, currentScreenState = mutableStateOf(LarderRoute.Home)) }
        compose.waitForIdle()
    }

    private object NoModel : OnDeviceRecipeModel {
        override suspend fun availability() = OnDeviceAvailability.UNSUPPORTED
        override fun supportsLanguage(languageCode: String) = false
        override suspend fun download() = false
        override suspend fun generate(prompt: String): String = error("no model")
    }

    private object NothingSaved : SavedRecipeRepository {
        override fun getAllFlow(): Flow<List<SavedRecipe>> = flowOf(emptyList())
        override suspend fun save(recipe: SavedRecipe) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun setFavorite(id: String, favorite: Boolean) = Unit
        override suspend fun clearAll() = Unit
    }
}
