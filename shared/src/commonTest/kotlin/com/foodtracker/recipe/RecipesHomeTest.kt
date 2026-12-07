package com.foodtracker.recipe

import com.foodtracker.model.PantryItem
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Recipes screen's own recipes, "Your own" tab, tidy and the wish's prompts (2026-12-05). The
 *  table-driven cases are in RecipesHomeFixtureTest (androidHostTest). */
class RecipesHomeTest {

    private val text = "Leek soup\nIngredients:\n2 leeks\n500 g potatoes\n200 ml cream\nMethod:\n1. Fry the leeks.\n2. Add potatoes and cream, simmer 20 minutes."

    @Test
    fun anOwnRecipeKeepsItsTextAndWhatWasFound() {
        val edits = OwnIngredientEdits().remove("Cream")
        val recipe = ownRecipeOf("  Gran's   soup ", RecipeMealType.DINNER, text, edits)
        assertEquals("Gran's soup", recipe.title)
        assertEquals(RecipeSource.OWN, recipe.source)
        assertEquals(RecipeMealType.DINNER, recipe.meal)
        assertEquals(text, recipe.own!!.text)
        assertEquals(listOf("Leeks", "Potatoes"), recipe.own!!.ingredients)
        assertEquals(listOf("Cream"), recipe.own!!.removed)
        assertFalse(recipe.own!!.tidied)
        assertTrue(recipe.isOwnText)
        assertTrue(recipe.steps.isEmpty())
    }

    @Test
    fun theNameAndTextAreCappedInCodePoints() {
        val recipe = ownRecipeOf("🍲".repeat(100), null, "x".repeat(OWN_RECIPE_TEXT_MAX + 5), OwnIngredientEdits())
        assertEquals(OWN_RECIPE_NAME_MAX, codePointCount(recipe.title))
        assertEquals(OWN_RECIPE_TEXT_MAX, recipe.own!!.text.length)
        assertFalse(canSaveOwnRecipe(" ", "text"))
        assertFalse(canSaveOwnRecipe("Name", "  "))
        assertTrue(canSaveOwnRecipe("Name", "text"))
    }

    @Test
    fun anOwnRecipeSurvivesTheSavedPayloadAndNothingElseCanCarryOne() {
        val saved = SavedRecipe.of("o", ownRecipeOf("Soup", null, text, OwnIngredientEdits()), 1)
        val back = savedRecipeFromPayload("o", SavedRecipeKind.RECIPE, "Soup", 1, RecipeSource.OWN, saved.payloadJson())!!
        assertEquals(saved.recipe, back.recipe)
        // A reply or a model's text can never make a recipe look like the person's own.
        assertNull(back.recipe!!.withoutLocalFields().own)
    }

    @Test
    fun aTidyReplyFaithfulToTheTextIsTaken() {
        val reply = """Here: {"minutes":30,"servings":4,"ingredients":[{"amount":"2","name":"leeks"},{"amount":"500 g","name":"potatoes"},{"amount":"200 ml","name":"cream"}],"steps":["Fry the leeks.","Add potatoes and cream, simmer 20 minutes."],"tip":""}"""
        val tidied = assertNotNull(parseOwnTidyReply(reply, text))
        assertEquals(3, tidied.ingredients.size)
        assertEquals(2, tidied.steps.size)
        assertEquals(4, tidied.servings)
        val recipe = ownRecipeOf("Soup", null, text, OwnIngredientEdits(), tidied)
        assertTrue(recipe.own!!.tidied)
        assertFalse(recipe.isOwnText)
        assertEquals(text, recipe.own!!.text, "the text stays the source of truth")
        assertEquals(listOf("leeks", "potatoes", "cream"), recipeIndexNames(recipe).map { it.name.lowercase() })
    }

    @Test
    fun aTidyReplyThatInventsOrChangesIsRefused() {
        val invented = """{"ingredients":[{"amount":"2","name":"leeks"},{"amount":"1","name":"bacon"}],"steps":["Fry the leeks."]}"""
        assertNull(parseOwnTidyReply(invented, text), "bacon isn't in the text")
        val amount = """{"ingredients":[{"amount":"3","name":"leeks"}],"steps":["Fry the leeks."]}"""
        assertNull(parseOwnTidyReply(amount, text), "3 isn't in the text")
        val translated = """{"ingredients":[{"amount":"2","name":"leeks"}],"steps":["Faites revenir les poireaux doucement."]}"""
        assertNull(parseOwnTidyReply(translated, text), "a step in another language")
        assertNull(parseOwnTidyReply("not json", text))
        assertNull(parseOwnTidyReply("""{"ingredients":[],"steps":["Fry."]}""", text))
    }

    @Test
    fun theTidyPromptIsExtractionOnlyAndCarriesTheText() {
        val prompt = buildOwnTidyPrompt(text)
        assertTrue("Never add, drop or change" in prompt)
        assertTrue(text in prompt)
    }

    @Test
    fun ownRecipesHaveTheirTabBeforeMenus() {
        val own = SavedRecipe.of("o", ownRecipeOf("Soup", RecipeMealType.DINNER, text, OwnIngredientEdits()), 2)
        val menu = SavedRecipe.of("m", "Menu", Menu(emptyList()), 1)
        val server = SavedRecipe.of("s", Recipe(title = "Pie", meal = RecipeMealType.LUNCH, source = RecipeSource.SERVER), 3)
        val tabs = savedTabs(listOf(own, menu, server))
        assertEquals(listOf(SavedTab.All, SavedTab.Meal(RecipeMealType.LUNCH), SavedTab.Meal(RecipeMealType.DINNER), SavedTab.Own, SavedTab.Menus), tabs)
        assertEquals(listOf("o"), savedRowsFor(listOf(own, menu, server), SavedTab.Own).map { it.id })
        assertEquals(SavedTab.Own, savedTabOf("own"))
        assertEquals(listOf(SavedTab.All, SavedTab.Meal(RecipeMealType.LUNCH)), savedTabs(listOf(server)))
    }

    @Test
    fun theSharedPromptCarriesTheWishAfterTheItems() {
        val today = LocalDate(2026, 12, 5)
        val strings = RecipePromptStrings(
            intro = "INTRO",
            itemFormat = { name, expiry -> "$name ($expiry)" },
            otherItemsIntro = "OTHER",
            otherItemsOmitted = { "" },
            daysRemainingLabel = { "$it d" },
            preferencesIntro = "PREFS",
            difficulty = { "" }, detail = { "" }, servings = { "" }, maxMinutes = { "" }, minMinutes = { "" },
            mealTypes = { "" }, diet = { "" }, allergens = { "" }, language = { "" },
            wish = { "WISH: $it" }
        )
        val items = listOf(PantryItem(id = "1", name = "Leeks", expiryDate = LocalDate(2026, 12, 6), addedDate = today))
        val prompt = buildRecipePrompt(strings, today, items, wish = "  something warm ")
        assertTrue(prompt.indexOf("WISH: something warm") > prompt.indexOf("Leeks"))
        assertFalse("WISH" in buildRecipePrompt(strings, today, items))
        assertFalse("WISH" in buildRecipePrompt(strings, today, items, wish = "   "))
    }

    @Test
    fun thePhonesModelGetsTheWishAsASoftLine() {
        val prompt = buildOnDeviceRecipePrompt(listOf(RecipePromptItem("Leeks", 1)), RecipeConfig(), "en", emptyList(), wish = "no oven")
        assertTrue("a wish, not a rule" in prompt)
        assertTrue("no oven" in prompt)
        assertFalse("a wish" in buildOnDeviceRecipePrompt(listOf(RecipePromptItem("Leeks", 1)), RecipeConfig(), "en", emptyList()))
    }

    private val wishStrings = RecipePromptStrings(
        intro = "INTRO",
        itemFormat = { name, expiry -> "$name ($expiry)" },
        otherItemsIntro = "OTHER",
        otherItemsOmitted = { "" },
        daysRemainingLabel = { "$it d" },
        preferencesIntro = "PREFS",
        difficulty = { "" }, detail = { "" }, servings = { "" }, maxMinutes = { "" }, minMinutes = { "" },
        mealTypes = { "" }, diet = { "" }, allergens = { "" }, language = { "" },
        staplesIntro = "STAPLES",
        wish = { "WISH: $it" },
        wishIntro = "SUGGEST"
    )

    @Test
    fun theSharedPromptForAWishWithNothingTickedOpensWithItsOwnIntro() {
        val today = LocalDate(2026, 12, 5)
        assertEquals("SUGGEST\n\nWISH: something warm", buildRecipePrompt(wishStrings, today, emptyList(), wish = " something warm "))
        // "Send all products" on: the pantry follows as other items, then the staples.
        val leeks = PantryItem(id = "1", name = "Leeks", expiryDate = LocalDate(2026, 12, 6), addedDate = today)
        val prompt = buildRecipePrompt(wishStrings, today, emptyList(), otherItems = listOf(leeks), staples = listOf("Salt"), wish = "warm")
        assertEquals("SUGGEST\n\nWISH: warm\n\nOTHER\n- Leeks (1 d)\n\nSTAPLES\n- Salt", prompt)
        assertFalse("INTRO" in prompt, "no groceries intro over an empty list")
    }

    @Test
    fun theSharedPromptWithTickedItemsIsUnchangedByTheWishIntro() {
        val today = LocalDate(2026, 12, 5)
        val leeks = listOf(PantryItem(id = "1", name = "Leeks", expiryDate = LocalDate(2026, 12, 6), addedDate = today))
        assertEquals(
            buildRecipePrompt(wishStrings.copy(wishIntro = null), today, leeks, staples = listOf("Salt"), wish = "warm"),
            buildRecipePrompt(wishStrings, today, leeks, staples = listOf("Salt"), wish = "warm")
        )
        // And no wish, no items: the form's prompt as ever.
        assertTrue(buildRecipePrompt(wishStrings, today, emptyList()).startsWith("INTRO"))
    }

    @Test
    fun thePhonesModelWritesFromTheWishWhenNothingIsTicked() {
        val alone = buildOnDeviceRecipePrompt(emptyList(), RecipeConfig(), "en", emptyList(), wish = " no oven ")
        assertTrue(alone.startsWith("Write one home-cooking recipe for this wish: no oven"))
        assertFalse("uses these items from my kitchen" in alone)
        assertFalse("I also have these at home" in alone)
        assertTrue("Set fromPantry to false for every ingredient." in alone)

        val withOthers = buildOnDeviceRecipePrompt(emptyList(), RecipeConfig(), "en", emptyList(), optional = listOf(RecipePromptItem("Leeks", 1)), staples = listOf("Salt"), wish = "no oven")
        assertTrue("I also have these at home. Use any of them only where it helps the dish; none is needed:\n- Leeks (its date is tomorrow)" in withOthers)
        assertTrue("I always have these basics too." in withOthers)
        assertTrue("Set fromPantry to true only for items from the first list above." in withOthers)
    }

    @Test
    fun aWishWithNoPantryNamesMarksNothingFromThePantry() {
        val reply = """{"title":"Soup","summary":"Warm.","minutes":20,"servings":2,"difficulty":"easy","ingredients":[{"amount":"1","name":"Onion","fromPantry":true}],"steps":["Cook."]}"""
        val recipe = parseRecipeReply(reply, RecipeSource.DEVICE, RecipeConfig(), emptyList())
        assertFalse(recipe!!.ingredients.single().fromPantry)
    }

    @Test
    fun theWishIdeaIsPickedWithinTheList() {
        assertEquals(3, wishIdeaIndex(13, 10))
        assertEquals(9, wishIdeaIndex(-1, 10))
        assertEquals(0, wishIdeaIndex(4, 0))
    }

    @Test
    fun aRequestWithoutAWishHasNoWishKey() {
        val request = GenerateRequest("r", WireKind.RECIPE, config = WireConfig(language = "en"), ingredients = emptyList(), allergens = emptyList(), today = "2026-12-05")
        assertFalse("wish" in RecipeJson.encodeToString(GenerateRequest.serializer(), request))
        assertTrue("\"wish\":\"warm\"" in RecipeJson.encodeToString(GenerateRequest.serializer(), request.copy(wish = "warm")))
        assertFalse(request.sameAskAs(request.copy(requestId = "x", wish = "warm")), "the id is bound to the wish")
    }

    @Test
    fun theWishFieldKeepsAtMost300CodePoints() {
        assertEquals(MAX_WISH_LENGTH, codePointCount(wishInput("🍲".repeat(400))))
        assertEquals("warm ", wishInput("   warm "))
        assertNull(wishCounter("warm"))
    }
}
