package com.foodtracker.android.ui.navigation

import com.foodtracker.android.camera.CameraScanMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LarderBackTargetTest {
    private fun target(
        route: LarderRoute,
        scanReturn: LarderRoute = LarderRoute.Home,
        recipeReturn: LarderRoute = LarderRoute.Recipe,
        staplesReturn: LarderRoute = LarderRoute.Settings,
        formReturn: LarderRoute = LarderRoute.Recipe,
        settingsReturn: LarderRoute = LarderRoute.Recipe,
        ownReturn: LarderRoute = LarderRoute.Recipe,
        importHasPhotos: Boolean = false
    ) = larderBackTarget(route, scanReturn, recipeReturn, staplesReturn, formReturn, settingsReturn, ownReturn, importHasPhotos)

    @Test
    fun rootsLeaveBackToTheSystem() {
        // No root callback here, so the system's back-to-home animation plays.
        assertNull(target(LarderRoute.Home))
        assertNull(target(LarderRoute.Onboarding))
        assertNull(target(LarderRoute.ProductDetail("milk")))
    }

    @Test
    fun otherTabsGoHome() {
        listOf(LarderRoute.Recipe, LarderRoute.Shopping, LarderRoute.Settings).forEach {
            assertEquals(LarderRoute.Home, target(it))
        }
    }

    @Test
    fun scannerAndAddItemGoWhereTheyCameFrom() {
        assertEquals(LarderRoute.Shopping, target(LarderRoute.Scanner(CameraScanMode.BARCODE), scanReturn = LarderRoute.Shopping))
        assertEquals(LarderRoute.Home, target(LarderRoute.AddItem()))
        assertEquals(LarderRoute.Shopping, target(LarderRoute.AddItem(AddItemMode.New), scanReturn = LarderRoute.Shopping))
    }

    @Test
    fun pushedScreensGoToTheirParent() {
        assertEquals(LarderRoute.Settings, target(LarderRoute.Categories))
        assertEquals(LarderRoute.Settings, target(LarderRoute.Help))
        assertEquals(LarderRoute.Settings, target(LarderRoute.Staples))
        assertEquals(LarderRoute.RecipeForm, target(LarderRoute.Staples, staplesReturn = LarderRoute.RecipeForm))
        assertEquals(LarderRoute.Recipe, target(LarderRoute.RecipeSettings))
        assertEquals(LarderRoute.RecipeForm, target(LarderRoute.RecipeSettings, settingsReturn = LarderRoute.RecipeForm))
        assertEquals(LarderRoute.RecipeSettings, target(LarderRoute.TasteProfile))
        assertEquals(LarderRoute.RecipeForm, target(LarderRoute.RecipeResult("r1"), recipeReturn = LarderRoute.RecipeForm))
        assertEquals(LarderRoute.Recipe, target(LarderRoute.RecipeResult("r1")))
        assertEquals(LarderRoute.RecipeResult("m1"), target(LarderRoute.MenuDish("m1", day = 1, course = 0)))
    }

    @Test
    fun theRecipesTabsPushedScreensGoBackWhereTheyCameFrom() {
        // The form: the Recipes tab, or "Describe what you want" when its Change opened it.
        assertEquals(LarderRoute.Recipe, target(LarderRoute.RecipeForm))
        assertEquals(LarderRoute.RecipeWish, target(LarderRoute.RecipeForm, formReturn = LarderRoute.RecipeWish))
        assertEquals(LarderRoute.Recipe, target(LarderRoute.RecipeWish))
        // The editor: the Recipes tab for a new one, the recipe's page for Edit.
        assertEquals(LarderRoute.Recipe, target(LarderRoute.OwnRecipe()))
        assertEquals(LarderRoute.RecipeResult("o1"), target(LarderRoute.OwnRecipe("o1"), ownReturn = LarderRoute.RecipeResult("o1")))
    }

    @Test
    fun importFromPhotosStepsBack() {
        assertEquals(LarderRoute.Recipe, target(LarderRoute.RecipeImportCamera))
        // With photos in the tray, the camera goes back to them.
        assertEquals(LarderRoute.RecipeImport, target(LarderRoute.RecipeImportCamera, importHasPhotos = true))
        assertEquals(LarderRoute.Recipe, target(LarderRoute.RecipeImport, importHasPhotos = true))
        assertEquals(LarderRoute.RecipeImport, target(LarderRoute.RecipeImportCheck))
        // "Write it down from the text found": back to the photos.
        assertEquals(LarderRoute.RecipeImport, target(LarderRoute.OwnRecipe(prefill = "Leek pie"), ownReturn = LarderRoute.RecipeImport))
    }

    @Test
    fun theScreensUnderOneAreTheWayBackFromIt() {
        assertEquals(
            setOf(LarderRoute.TasteProfile, LarderRoute.RecipeSettings, LarderRoute.RecipeForm, LarderRoute.Recipe, LarderRoute.Home),
            screensUnder(LarderRoute.TasteProfile) { target(it, settingsReturn = LarderRoute.RecipeForm) }
        )
        // Two screens that go back to each other end it rather than looping.
        assertEquals(
            setOf(LarderRoute.RecipeForm, LarderRoute.RecipeSettings),
            screensUnder(LarderRoute.RecipeForm) { target(it, formReturn = LarderRoute.RecipeSettings, settingsReturn = LarderRoute.RecipeForm) }
        )
    }
}
