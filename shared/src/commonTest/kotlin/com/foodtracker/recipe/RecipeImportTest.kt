package com.foodtracker.recipe

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Import from photos": the rules the fixture table (recipe_import.json) doesn't cover. */
class RecipeImportTest {

    private val pie = Recipe(
        title = "Leek pie",
        ingredients = listOf(RecipeIngredient("3", "leeks"), RecipeIngredient("", "cold butter"), RecipeIngredient("2", "eggs")),
        steps = listOf("Soften the leeks.", "Bake."),
        source = RecipeSource.IMPORTED,
        imported = ImportedFrom(photos = 2, thumbnail = RecipePicture(IMPORT_THUMBNAIL_FILE, 256, 256))
    )

    @Test
    fun termsNeedTheFlagAndThePrice() {
        assertNull(importTermsOf(accepts = true, maxImages = 4, cost = null), "never a price made up on the phone")
        assertNull(importTermsOf(accepts = false, maxImages = 4, cost = 2))
        assertEquals(ImportTerms(DEFAULT_MAX_IMPORT_IMAGES, 2), importTermsOf(accepts = true, maxImages = null, cost = 2))
        assertEquals(ImportTerms(4, 2), importTermsOf(accepts = true, maxImages = 4, cost = 2))
    }

    @Test
    fun theWelcomeOffersTermsLastADay() {
        val answer = ImportOfferAnswer(accepts = true, maxImages = 5, cost = 2, atMillis = 1_000)
        assertEquals(ImportTerms(5, 2), answer.terms(1_000 + IMPORT_OFFER_FRESH_MILLIS - 1))
        assertNull(answer.terms(1_000 + IMPORT_OFFER_FRESH_MILLIS + 1), "an answer older than a day counts as none")
        assertNull(answer.copy(cost = null).terms(1_000))
    }

    @Test
    fun theImportFieldsNeverArriveFromAReply() {
        assertNull(pie.withoutLocalFields().imported)
        val read = RecipeJson.decodeFromString(Recipe.serializer(), RecipeJson.encodeToString(Recipe.serializer(), pie))
        assertEquals(pie, read, "kept in the saved payload")
        assertEquals(RecipeSource.IMPORTED, RecipeJson.decodeFromString(Recipe.serializer(), """{"title":"x","source":"imported"}""").source)
    }

    @Test
    fun blankAmountsAreSaidOnlyForAnImportedRecipe() {
        assertTrue(importHasBlankAmounts(pie))
        assertFalse(importHasBlankAmounts(pie.copy(imported = null)))
        assertFalse(importHasBlankAmounts(pie.copy(ingredients = pie.ingredients.filter { it.amount.isNotBlank() })))
    }

    @Test
    fun allergensAreMatchedAgainstTheIngredients() {
        assertEquals(listOf("Eggs"), importAllergenMatches(pie, listOf("Eggs", "peanuts", " ")))
        assertEquals(listOf("butter"), importAllergenMatches(pie, listOf("butter", "Butter")), "each allergen once")
    }

    @Test
    fun theRecipeAsTextKeepsEveryLine() {
        assertEquals(
            "Ingredients\n3 leeks\ncold butter\n2 eggs\n\nMethod\n1. Soften the leeks.\n2. Bake.",
            importRecipeAsText(pie, "Ingredients", "Method")
        )
    }

    @Test
    fun failuresAboutThePhotosStayAboveThem() {
        listOf(ImportFailure.NO_RECIPE, ImportFailure.UNREADABLE, ImportFailure.SEVERAL, ImportFailure.REFUSED, ImportFailure.TOO_LARGE, ImportFailure.UNAVAILABLE)
            .forEach { assertTrue(ImportProblem(it).isCallout, "$it") }
        listOf(ImportFailure.UPLOAD_FAILED, ImportFailure.FAILED, ImportFailure.LIMIT_TODAY, ImportFailure.BUSY)
            .forEach { assertFalse(ImportProblem(it).isCallout, "$it") }
        assertTrue(ImportProblem(ImportFailure.UPLOAD_FAILED).canRetry)
        assertFalse(ImportProblem(ImportFailure.REFUSED).canRetry)
    }

    @Test
    fun errorsRefusedBeforeAnythingIsReserved() {
        assertEquals(ImportFailure.TOO_LARGE, importProblemOfError(ServerError.IMPORT_TOO_LARGE)?.failure)
        assertEquals(ImportFailure.UNAVAILABLE, importProblemOfError(ServerError.IMPORT_UNAVAILABLE)?.failure)
        assertEquals(ImportFailure.LIMIT_TODAY, importProblemOfError(ServerError.DAILY_CAP)?.failure)
        assertEquals(ImportFailure.UPLOAD_FAILED, importProblemOfError(ServerError.UNKNOWN_REQUEST)?.failure)
        assertNull(importProblemOfError(ServerError.OFFLINE), "the paid route deals with it")
        assertEquals(0, importProblemOfError(ServerError.IMPORT_TOO_LARGE)?.taken)
    }

    @Test
    fun thePhonesPromptCarriesTheTextCut() {
        val prompt = buildImportReadPrompt("x".repeat(IMPORT_DEVICE_TEXT_MAX + 50))
        assertTrue(prompt.contains("x".repeat(IMPORT_DEVICE_TEXT_MAX)))
        assertFalse(prompt.contains("x".repeat(IMPORT_DEVICE_TEXT_MAX + 1)))
        assertEquals("Gran's pie", importFallbackTitle("\n  123\n Gran's pie \n3 leeks"))
    }

    @Test
    fun photosMustFitTheServersLimits() {
        assertTrue(importFitsLimits(listOf(IMPORT_MAX_PHOTO_BYTES, 1)))
        assertFalse(importFitsLimits(listOf(IMPORT_MAX_PHOTO_BYTES + 1)))
        assertFalse(importFitsLimits(List(4) { IMPORT_MAX_PHOTO_BYTES }))
        assertFalse(importFitsLimits(listOf(0)))
        assertEquals(listOf(85, 75, 65, 55), IMPORT_JPEG_QUALITIES)
        assertTrue(ImportBatch.canRead(1, 6))
        assertFalse(ImportBatch.canRead(0, 6))
        assertFalse(ImportBatch.canRead(7, 6))
    }
}
