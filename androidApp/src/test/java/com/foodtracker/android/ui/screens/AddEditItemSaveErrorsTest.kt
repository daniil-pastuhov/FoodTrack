package com.foodtracker.android.ui.screens

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.foodtracker.android.perf.FakeCategoryPreferenceRepository
import com.foodtracker.android.perf.FakeLocalProductRepository
import com.foodtracker.android.perf.FakePantryRepository
import com.foodtracker.android.perf.FakeProductNameRepository
import com.foodtracker.android.perf.FakeSettingsRepository
import com.foodtracker.android.perf.FakeShoppingListRepository
import com.foodtracker.android.perf.FakeShoppingSectionRepository
import com.foodtracker.android.perf.FakeStapleRepository
import com.foodtracker.android.screenshots.PIXEL_5_EN_GB
import com.foodtracker.android.ui.theme.LarderTheme
import com.foodtracker.model.AppSettings
import com.foodtracker.model.PantryItem
import com.foodtracker.viewmodel.PantryStateHolder
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziActivity
import com.github.takahirom.roborazzi.registerRoborazziActivityToRobolectricIfNeeded
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.coroutines.EmptyCoroutineContext

/** What a refused Save shows on the add form: every field at fault marked, the first in view. */
@OptIn(ExperimentalRoborazziApi::class, ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = PIXEL_5_EN_GB)
class AddEditItemSaveErrorsTest {

    private val compose = createAndroidComposeRule<RoborazziActivity>()

    @get:Rule
    val rules: TestRule = RuleChain
        .outerRule(object : TestWatcher() {
            override fun starting(description: Description) = registerRoborazziActivityToRobolectricIfNeeded()
        })
        .around(compose)

    private val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
    private val saved = mutableListOf<PantryItem>()

    @After
    fun tearDown() = scope.cancel()

    // About the height the keyboard leaves.
    @Test
    @Config(qualifiers = "+h500dp")
    fun aMissingUnitIsBroughtIntoViewWithItsUnits() {
        show()
        amount().performScrollTo().performTextInput("400")
        name().performScrollTo().performTextInput("Milk")
        amount().assertIsNotDisplayed()

        save()

        assertWholeInView(compose.onNodeWithText(UNIT_NEEDED))
        assertWholeInView(compose.onNodeWithText("kg"))
        assertTrue(saved.isEmpty())

        compose.onNodeWithText("ml").performClick()
        compose.onAllNodesWithText(UNIT_NEEDED).assertCountEquals(0)
        save()
        assertEquals(listOf("400 ml"), saved.map { it.amount })
    }

    @Test
    @Config(qualifiers = "+h500dp")
    fun aMissingNameAndUnitAreMarkedAtOnceAndTheNameComesFirst() {
        show()
        amount().performScrollTo().performTextInput("400")

        save()

        name().assertIsFocused()
        assertWholeInView(compose.onNodeWithText("Product name *"))
        assertWholeInView(compose.onNodeWithText("Add a name so you can find this later"))
        compose.onAllNodesWithText(UNIT_NEEDED).assertCountEquals(1)
        assertTrue(saved.isEmpty())
    }

    private fun name() = compose.onNode(hasSetTextAction() and hasContentDescription("Product name *"))

    private fun amount() = compose.onNode(hasSetTextAction() and hasContentDescription("Weight or volume (optional)"))

    private fun save() {
        compose.onNodeWithText("Save to", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    /** Displayed, and not cut by the edge of the scrolling form. */
    private fun assertWholeInView(node: SemanticsNodeInteraction) {
        node.assertIsDisplayed()
        val shown = node.fetchSemanticsNode()
        assertEquals(shown.size.height.toFloat(), shown.boundsInRoot.height, 1f)
    }

    private fun show() {
        val shopping = FakeShoppingListRepository(emptyList())
        val holder = PantryStateHolder(
            repository = FakePantryRepository(emptyList()),
            settingsRepository = FakeSettingsRepository(AppSettings(onboardingCompleted = true)),
            shoppingListRepository = shopping,
            productNameRepository = FakeProductNameRepository(),
            localProductRepository = FakeLocalProductRepository(),
            categoryPreferenceRepository = FakeCategoryPreferenceRepository(),
            shoppingSectionRepository = FakeShoppingSectionRepository(entries = shopping),
            stapleRepository = FakeStapleRepository(),
            uncategorizedLabel = "Other",
            coroutineScope = scope,
            computationContext = EmptyCoroutineContext,
            todayProvider = { TODAY },
        )
        compose.setContent {
            LarderTheme {
                AddEditItemScreen(
                    stateHolder = holder,
                    initialItem = null,
                    prefillBarcode = null,
                    prefillName = null,
                    prefillBrand = null,
                    prefillImageUrl = null,
                    prefillExpiryDate = null,
                    prefillCategory = null,
                    prefillSuggestion = null,
                    settings = AppSettings(onboardingCompleted = true),
                    onNavigateBack = {},
                    onSaveItem = { saved += it },
                    today = TODAY,
                )
            }
        }
        compose.waitForIdle()
    }

    private companion object {
        const val UNIT_NEEDED = "Choose a unit"
        val TODAY = LocalDate(2026, 11, 4)
    }
}
