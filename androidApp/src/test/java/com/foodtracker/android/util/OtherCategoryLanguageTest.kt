package com.foodtracker.android.util

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import com.foodtracker.android.R
import com.foodtracker.android.perf.FakeCategoryPreferenceRepository
import com.foodtracker.android.perf.FakeLocalProductRepository
import com.foodtracker.android.perf.FakePantryRepository
import com.foodtracker.android.perf.FakeProductNameRepository
import com.foodtracker.android.perf.FakeSettingsRepository
import com.foodtracker.android.perf.FakeShoppingListRepository
import com.foodtracker.android.perf.FakeShoppingSectionRepository
import com.foodtracker.model.AppSettings
import com.foodtracker.model.CategoryPreference
import com.foodtracker.model.UNCATEGORIZED_DEFAULT_NAMES
import com.foodtracker.model.UNCATEGORIZED_ORIGIN
import com.foodtracker.viewmodel.PantryStateHolder
import java.util.Locale
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The "Other" category follows the app's language, whichever one was on when it was stored. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OtherCategoryLanguageTest {

    private val languages = listOf("en", "ru", "nb", "es", "de", "fr", "sv", "da")

    private fun resources(language: String): Resources {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val configuration = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        return context.createConfigurationContext(configuration).resources
    }

    private fun other(language: String) = resources(language).getString(R.string.shopping_list_uncategorized)

    /** The "Other" bucket's display name once the holder has started over [stored], on an
     *  install first opened in [firstLanguage]. */
    private fun displayName(firstLanguage: String, stored: List<CategoryPreference> = emptyList()): String {
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
        try {
            val stateHolder = PantryStateHolder(
                repository = FakePantryRepository(emptyList()),
                settingsRepository = FakeSettingsRepository(AppSettings()),
                shoppingListRepository = FakeShoppingListRepository(),
                productNameRepository = FakeProductNameRepository(),
                localProductRepository = FakeLocalProductRepository(),
                categoryPreferenceRepository = FakeCategoryPreferenceRepository(stored),
                shoppingSectionRepository = FakeShoppingSectionRepository(),
                uncategorizedLabel = other(firstLanguage),
                coroutineScope = scope,
                computationContext = EmptyCoroutineContext
            )
            return stateHolder.uiState.value.categoryPreferences.single { it.originName == UNCATEGORIZED_ORIGIN }.displayName
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun otherIsShownInTheCurrentLanguageWhicheverItWasStoredIn() {
        for (first in languages) for (now in languages) {
            assertEquals("$first to $now", other(now), categoryLabel(resources(now), displayName(first)))
        }
    }

    @Test
    fun aNameThePersonGaveItStays() {
        val renamed = listOf(CategoryPreference(UNCATEGORIZED_ORIGIN, "Rest"))
        for (now in languages) assertEquals("Rest", categoryLabel(resources(now), displayName("en", renamed)))
    }

    @Test
    fun everyLanguagesNameIsKnown() {
        assertEquals(languages.map(::other).toSet(), UNCATEGORIZED_DEFAULT_NAMES)
    }

    @Test
    fun typingItsNameInTheFormMeansNoCategory() {
        val german = resources("de")
        val prefs = listOf(CategoryPreference(UNCATEGORIZED_ORIGIN, displayName("en")))
        assertEquals("", categoryForFieldText("Sonstiges", null, prefs) { categoryLabel(german, it) })
    }
}
