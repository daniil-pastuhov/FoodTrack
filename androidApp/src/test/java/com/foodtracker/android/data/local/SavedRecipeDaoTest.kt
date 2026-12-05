package com.foodtracker.android.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.foodtracker.recipe.Menu
import com.foodtracker.recipe.MenuCourse
import com.foodtracker.recipe.MenuCourseKind
import com.foodtracker.recipe.MenuDay
import com.foodtracker.recipe.Recipe
import com.foodtracker.recipe.RecipeDifficulty
import com.foodtracker.recipe.RecipeIngredient
import com.foodtracker.recipe.RecipeMealType
import com.foodtracker.recipe.RecipeSource
import com.foodtracker.recipe.SavedRecipe
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SavedRecipeDaoTest {

    private lateinit var db: FoodTrackerDatabase
    private lateinit var repo: RoomSavedRecipeRepository

    private val recipe = Recipe(
        title = "Spinach toast",
        summary = "Quick.",
        minutes = 10,
        servings = 2,
        difficulty = RecipeDifficulty.MEDIUM,
        ingredients = listOf(RecipeIngredient("4 slices", "Bread", fromPantry = true), RecipeIngredient("", "Salt")),
        steps = listOf("Toast.", "Top."),
        tip = "Day-old bread toasts better.",
        source = RecipeSource.DEVICE
    )

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            FoodTrackerDatabase::class.java
        ).allowMainThreadQueries().build()
        repo = RoomSavedRecipeRepository(db.savedRecipeDao())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun aRecipeRoundTripsWithEveryField() = runTest {
        val saved = SavedRecipe.of("r1", recipe, 1_000L)
        repo.save(saved)

        assertEquals(listOf(saved), repo.getAllFlow().first())
        val row = db.savedRecipeDao().getById("r1")!!
        assertEquals("recipe", row.kind)
        assertEquals("device", row.source)
        assertEquals("Spinach toast", row.title)
    }

    /** The person's own recipe (2026-12-05): a row like any other, its text in the payload, no
     *  schema change. */
    @Test
    fun anOwnRecipeRoundTripsWithItsText() = runTest {
        val own = com.foodtracker.recipe.ownRecipeOf(
            "Gran's leek pie",
            null,
            "- 3 leeks\n- 250 g flour",
            com.foodtracker.recipe.OwnIngredientEdits(added = listOf("Thyme"))
        )
        val saved = SavedRecipe.of("o1", own, 2_000L)
        repo.save(saved)

        assertEquals(listOf(saved), repo.getAllFlow().first())
        assertEquals("own", db.savedRecipeDao().getById("o1")!!.source)
        assertEquals(listOf("Leeks", "Flour", "Thyme"), repo.getAllFlow().first().single().recipe!!.own!!.ingredients)
    }

    @Test
    fun aMenuIsOneRow() = runTest {
        val menu = Menu(
            listOf(
                MenuDay(
                    date = LocalDate(2026, 11, 4),
                    uses = listOf("Bread"),
                    courses = listOf(
                        MenuCourse(MenuCourseKind.MAIN, recipe.copy(source = RecipeSource.SERVER)),
                        MenuCourse(MenuCourseKind.DESSERT, recipe.copy(title = "Yoghurt pot", source = RecipeSource.SERVER))
                    )
                )
            )
        )
        val saved = SavedRecipe.of("m1", "Menu for three days", menu, 2_000L)
        repo.save(saved)

        val back = repo.getAllFlow().first().single()
        assertEquals(saved, back)
        assertEquals(2, back.dishCount)
        assertEquals("menu", db.savedRecipeDao().getById("m1")!!.kind)
    }

    @Test
    fun newestFirstAndDeleteAndClear() = runTest {
        repo.save(SavedRecipe.of("old", recipe.copy(title = "Old"), 1L))
        repo.save(SavedRecipe.of("new", recipe.copy(title = "New"), 2L))
        assertEquals(listOf("new", "old"), repo.getAllFlow().first().map { it.id })

        repo.delete("new")
        assertEquals(listOf("old"), repo.getAllFlow().first().map { it.id })

        repo.clearAll()
        assertTrue(repo.getAllFlow().first().isEmpty())
    }

    @Test
    fun severalAreDeletedAndRestoredInOneGo() = runTest {
        (1..3).forEach { repo.save(SavedRecipe.of("r$it", recipe.copy(title = "R$it"), it.toLong())) }
        val before = repo.getAllFlow().first()

        repo.delete(listOf("r1", "r3", "missing"))
        assertEquals(listOf("r2"), repo.getAllFlow().first().map { it.id })

        repo.saveAll(before.filter { it.id != "r2" })
        assertEquals(before, repo.getAllFlow().first())
    }

    @Test
    fun aBatchLargerThanOneStatementIsDeletedWhole() = runTest {
        val ids = (1..1_200).map { "r$it" }
        ids.forEachIndexed { i, id -> db.savedRecipeDao().upsert(SavedRecipe.of(id, recipe, i.toLong()).toEntity()) }
        db.savedRecipeDao().upsert(SavedRecipe.of("kept", recipe, 5_000L).toEntity())

        repo.delete(ids)
        assertEquals(listOf("kept"), repo.getAllFlow().first().map { it.id })
    }

    @Test
    fun aRowThatCantBeReadIsSkippedNotFatal() = runTest {
        repo.save(SavedRecipe.of("good", recipe, 1L))
        db.savedRecipeDao().upsert(
            SavedRecipeEntity(id = "bad", kind = "recipe", title = "?", payload = "{broken", createdAtEpochMillis = 2L, source = "device")
        )
        db.savedRecipeDao().upsert(
            SavedRecipeEntity(id = "future", kind = "shoppingPlan", title = "?", payload = "{}", createdAtEpochMillis = 3L, source = "server")
        )

        assertEquals(listOf("good"), repo.getAllFlow().first().map { it.id })
    }

    @Test
    fun anUnknownSourceReadsAsWrittenOnThePhone() = runTest {
        db.savedRecipeDao().upsert(SavedRecipe.of("r", recipe, 1L).toEntity().copy(source = "elsewhere"))

        assertEquals(RecipeSource.DEVICE, repo.getAllFlow().first().single().source)
    }

    @Test
    fun aFavouriteAndAMealAreKeptAndSurviveDeleteAndUndo() = runTest {
        repo.save(SavedRecipe.of("r1", recipe.copy(meal = RecipeMealType.BREAKFAST), 1L))
        repo.save(SavedRecipe.of("r2", recipe.copy(title = "Other"), 2L))

        repo.setFavorite("r1", true)
        repo.setFavorite("missing", true)
        val favourite = repo.getAllFlow().first().single { it.id == "r1" }
        assertTrue(favourite.favorite)
        assertEquals(RecipeMealType.BREAKFAST, favourite.meal)
        assertEquals(false, repo.getAllFlow().first().single { it.id == "r2" }.favorite)

        // Undo of a delete puts back the row it was handed, favourite and all.
        repo.delete("r1")
        repo.save(favourite)
        assertEquals(favourite, repo.getAllFlow().first().single { it.id == "r1" })
        repo.delete(listOf("r1"))
        repo.saveAll(listOf(favourite))
        assertEquals(favourite, repo.getAllFlow().first().single { it.id == "r1" })

        repo.setFavorite("r1", false)
        assertEquals(false, repo.getAllFlow().first().single { it.id == "r1" }.favorite)
    }
}
