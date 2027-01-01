package com.foodtracker.android.ui.screens

import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import com.foodtracker.model.ExpiryStatus
import com.foodtracker.model.PantryItem
import com.foodtracker.viewmodel.HomeLede
import com.foodtracker.viewmodel.HomeSection
import com.foodtracker.viewmodel.HomeSectionTitle
import com.foodtracker.viewmodel.PantryRow
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeWordingTest {

    private val resources: Resources
        get() = ApplicationProvider.getApplicationContext<android.content.Context>().resources

    /** A Friday. */
    private val friday = LocalDate(2026, 11, 6)

    @Test
    @Config(sdk = [34], qualifiers = "en")
    fun testEnglishLedeSpellsSmallNumbers() {
        assertEquals("One thing to use by tomorrow", homeLedeText(resources, HomeLede.UseByTomorrow(1)))
        assertEquals("Three things to use by tomorrow", homeLedeText(resources, HomeLede.UseByTomorrow(3)))
        assertEquals("Ten things to use by tomorrow", homeLedeText(resources, HomeLede.UseByTomorrow(10)))
        assertEquals("11 things to use by tomorrow", homeLedeText(resources, HomeLede.UseByTomorrow(11)))
    }

    @Test
    @Config(sdk = [34], qualifiers = "en")
    fun testEnglishPastDateAgreesWithItsCount() {
        assertEquals("One thing is past its date", homeLedeText(resources, HomeLede.PastDate(1)))
        assertEquals("Two things are past their date", homeLedeText(resources, HomeLede.PastDate(2)))
    }

    @Test
    @Config(sdk = [34], qualifiers = "en")
    fun testEnglishCalmSentences() {
        assertEquals(
            "Next up: Semi-skimmed milk on Friday",
            homeLedeText(resources, HomeLede.NextUp("Semi-skimmed milk", friday, 6))
        )
        assertEquals("Nothing needs using this week", homeLedeText(resources, HomeLede.NothingThisWeek))
        assertNull(homeLedeText(resources, HomeLede.None))
    }

    @Test
    @Config(sdk = [34], qualifiers = "ru")
    fun testRussianLedeUsesAllThreePluralForms() {
        assertEquals("Один продукт лучше использовать до завтра", homeLedeText(resources, HomeLede.UseByTomorrow(1)))
        assertEquals("Три продукта лучше использовать до завтра", homeLedeText(resources, HomeLede.UseByTomorrow(3)))
        assertEquals("Пять продуктов лучше использовать до завтра", homeLedeText(resources, HomeLede.UseByTomorrow(5)))
        assertEquals("21 продукт лучше использовать до завтра", homeLedeText(resources, HomeLede.UseByTomorrow(21)))
    }

    @Test
    @Config(sdk = [34], qualifiers = "ru")
    fun testRussianWeekdayTakesItsPreposition() {
        assertEquals("Дальше: Молоко в пятницу", homeLedeText(resources, HomeLede.NextUp("Молоко", friday, 3)))
        assertEquals(
            "Дальше: Молоко во вторник",
            homeLedeText(resources, HomeLede.NextUp("Молоко", LocalDate(2026, 11, 3), 2))
        )
    }

    /** A week ahead has today's weekday, so "on Friday" would read as today. */
    private fun assertAWeekAhead(expected: String) =
        assertEquals(expected, homeLedeText(resources, HomeLede.NextUp("Milk", friday, 7)))

    @Test
    @Config(sdk = [34], qualifiers = "en")
    fun testEnglishAWeekAheadCountsDays() = assertAWeekAhead("Next up: Milk in 7 days")

    @Test
    @Config(sdk = [34], qualifiers = "ru")
    fun testRussianAWeekAheadCountsDays() = assertAWeekAhead("Дальше: Milk через 7 дней")

    @Test
    @Config(sdk = [34], qualifiers = "fr")
    fun testFrenchAWeekAheadCountsDays() = assertAWeekAhead("Ensuite : Milk arrive à sa date dans 7 jours")

    @Test
    @Config(sdk = [34], qualifiers = "de")
    fun testGermanAWeekAheadCountsDays() = assertAWeekAhead("Als Nächstes: Milk in 7 Tagen")

    private fun row(id: String) = PantryRow(
        item = PantryItem(id = id, name = id, expiryDate = friday, addedDate = friday),
        daysRemaining = 1,
        status = ExpiryStatus.EXPIRING_SOON,
        categoryDisplayName = null,
        sortName = id
    )

    private val sections = listOf(
        HomeSection(HomeSectionTitle.UseFirst, listOf(row("a"))),
        HomeSection(HomeSectionTitle.Later, listOf(row("b")))
    )

    @Test
    fun testPaneFallsBackToTheFirstRow() {
        assertEquals("a", homePaneItemId(null, sections, searching = false, selecting = false, pickedGone = false))
        assertEquals("a", homePaneItemId("filteredOut", sections, searching = false, selecting = false, pickedGone = false))
    }

    // Use one or Delete in the pane: the next row must not land under the same finger.
    @Test
    fun testPaneIsBlankOnceThePickedItemHasLeftThePantry() {
        assertNull(homePaneItemId("used", sections, searching = false, selecting = false, pickedGone = true))
        // Undo: back in the pantry, back in the pane.
        assertEquals("a", homePaneItemId("a", sections, searching = false, selecting = false, pickedGone = false))
    }

    @Test
    fun testPaneKeepsThePickedRowWhileItIsListed() {
        assertEquals("b", homePaneItemId("b", sections, searching = false, selecting = false, pickedGone = false))
        assertEquals("b", homePaneItemId("b", sections, searching = true, selecting = false, pickedGone = false))
    }

    @Test
    fun testPaneIsBlankWhileSelectingAndUntilAResultIsPicked() {
        assertNull(homePaneItemId("b", sections, searching = false, selecting = true, pickedGone = false))
        assertNull(homePaneItemId(null, sections, searching = true, selecting = false, pickedGone = false))
        assertNull(homePaneItemId("filteredOut", sections, searching = true, selecting = false, pickedGone = false))
    }
}
