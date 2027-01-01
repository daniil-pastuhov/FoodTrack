package com.foodtracker.recipe

import com.foodtracker.model.AppSettings
import com.foodtracker.model.ExpiryStatus
import com.foodtracker.model.PantryItem
import com.foodtracker.viewmodel.PantryRow
import com.foodtracker.viewmodel.PantryUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeConfigRepository(
    var stored: RecipeConfig = RecipeConfig(),
    var storedOptions: RecipeOptions = RecipeOptions()
) : RecipeConfigRepository {
    var saves = 0
    override fun get(): RecipeConfig = stored
    override fun save(config: RecipeConfig) {
        saves++
        stored = config
    }
    override fun getOptions(): RecipeOptions = storedOptions
    override fun saveOptions(options: RecipeOptions) {
        storedOptions = options
    }
    var storedTaste = TasteProfile()
    override fun getTaste(): TasteProfile = storedTaste
    override fun saveTaste(taste: TasteProfile) {
        storedTaste = taste
    }
    val storedQuizzes = mutableMapOf<String, String>()
    override fun getTasteQuiz(language: String): String? = storedQuizzes[language]
    override fun saveTasteQuiz(language: String, json: String) {
        storedQuizzes[language] = json
    }
    var storedSeen: List<String> = emptyList()
    override fun getTasteSeen(): List<String> = storedSeen
    override fun saveTasteSeen(seen: List<String>) {
        storedSeen = seen
    }
}

private class FakeSavedRecipeRepository : SavedRecipeRepository {
    val rows = MutableStateFlow<List<SavedRecipe>>(emptyList())
    override fun getAllFlow(): Flow<List<SavedRecipe>> = rows.map { list -> list.sortedByDescending { it.createdAtEpochMillis } }
    override suspend fun save(recipe: SavedRecipe) {
        rows.value = rows.value.filterNot { it.id == recipe.id } + recipe
    }
    override suspend fun delete(id: String) {
        rows.value = rows.value.filterNot { it.id == id }
    }
    /** Batch deletes and restores, each one call: the list changes once. */
    val batchDeletes = mutableListOf<Set<String>>()
    var batchSaves = 0
    override suspend fun delete(ids: Collection<String>) {
        batchDeletes += ids.toSet()
        rows.value = rows.value.filterNot { it.id in ids }
    }
    override suspend fun saveAll(recipes: List<SavedRecipe>) {
        batchSaves++
        val ids = recipes.map { it.id }.toSet()
        rows.value = rows.value.filterNot { it.id in ids } + recipes
    }
    override suspend fun setFavorite(id: String, favorite: Boolean) {
        rows.value = rows.value.map { if (it.id == id) it.copy(favorite = favorite) else it }
    }
    override suspend fun clearAll() {
        rows.value = emptyList()
    }
}

private class FakeOnDeviceModel(
    var availability: OnDeviceAvailability = OnDeviceAvailability.AVAILABLE,
    var languages: Set<String> = setOf("en")
) : OnDeviceRecipeModel {
    val prompts = mutableListOf<String>()
    val replies = ArrayDeque<() -> String>()
    var gate: CompletableDeferred<Unit>? = null
    /** One gate per call, awaited without cancelling: a model that doesn't stop when asked. */
    val stubbornGates = ArrayDeque<CompletableDeferred<Unit>>()
    var downloads = 0
    var availableAfterDownload = OnDeviceAvailability.AVAILABLE

    override suspend fun availability(): OnDeviceAvailability = availability
    override fun supportsLanguage(languageCode: String): Boolean = languageCode in languages
    override suspend fun download(): Boolean {
        downloads++
        availability = availableAfterDownload
        return availability == OnDeviceAvailability.AVAILABLE
    }
    override suspend fun generate(prompt: String): String {
        prompts += prompt
        gate?.await()
        stubbornGates.removeFirstOrNull()?.let { withContext(NonCancellable) { it.await() } }
        return replies.removeFirst().invoke()
    }
}

private const val GOOD_REPLY =
    """{"title":"Spinach toast","summary":"Quick.","minutes":10,"servings":2,"difficulty":"easy",""" +
        """"ingredients":[{"amount":"2","name":"Bread","fromPantry":true}],"steps":["Toast."]}"""

@OptIn(ExperimentalCoroutinesApi::class)
class RecipeStateHolderTest {

    private val today = LocalDate(2026, 11, 4)

    private fun row(id: String, days: Int): PantryRow {
        val item = PantryItem(
            id = id,
            name = id.replaceFirstChar { it.uppercase() },
            expiryDate = LocalDate.fromEpochDays(today.toEpochDays() + days),
            addedDate = today
        )
        return PantryRow(item, days, ExpiryStatus.compute(days, 3), null, id)
    }

    private val pantryRows = listOf(
        row("salmon", 3), row("bread", -1), row("spinach", 0), row("eggs", 15),
        row("yoghurt", 1), row("milk", 2), row("cheese", 22)
    )

    private val pantry = MutableStateFlow(
        PantryUiState(isLoading = false, allRows = pantryRows, settings = AppSettings(allergens = setOf("peanuts")))
    )
    private val config = FakeConfigRepository()
    private val saved = FakeSavedRecipeRepository()
    private val model = FakeOnDeviceModel()
    private var nextId = 0

    private fun TestScope.holder(
        scope: CoroutineScope = backgroundScope,
        appLanguage: String = "en"
    ) = holderReading(scope) { appLanguage }

    /** A holder whose app language is read anew each time, as the app's can change while it runs. */
    private fun TestScope.holderReading(
        scope: CoroutineScope = backgroundScope,
        appLanguage: () -> String
    ) = RecipeStateHolder(
        pantry = pantry,
        onDeviceModel = model,
        savedRecipeRepository = saved,
        configRepository = config,
        appLanguage = appLanguage,
        coroutineScope = scope,
        nowMillis = { 1_000L + nextId },
        newId = { "r${nextId++}" }
    ).also { it.setOnScreen(true) }

    private fun runUnconfined(block: suspend TestScope.() -> Unit) = runTest(UnconfinedTestDispatcher()) { block() }

    @Test
    fun thePersonsPhotosAreAddedRemovedWithUndoAndKeptWhenTheirOwnRecipeIsEdited() = runUnconfined {
        val photo = { n: Int -> RecipePicture(recipePhotoFileName("abcdef0$n"), 10, 10) }
        saved.rows.value = listOf(
            SavedRecipe.of("own", ownRecipeOf("Soup", null, "Leeks, stock. Simmer.", OwnIngredientEdits()), 5L).copy(favorite = true),
            SavedRecipe.of("m", "Menu", Menu(days = emptyList()), 6L)
        )
        val holder = holder()

        assertEquals(emptyList(), holder.addRecipePhotos("own", listOf(photo(1), photo(2), photo(3))))
        val dropped = holder.addRecipePhotos("own", listOf(photo(4), photo(5)))
        assertEquals(listOf(photo(5)), dropped, "the fifth isn't kept: the app deletes its file")
        assertEquals((1..4).map(photo), saved.rows.value.single { it.id == "own" }.recipe!!.photos)
        assertEquals(listOf(photo(1)), holder.addRecipePhotos("m", listOf(photo(1))), "a menu takes none")
        assertEquals(listOf(photo(1)), holder.addRecipePhotos("gone", listOf(photo(1))))

        val removed = holder.removeRecipePhoto("own", photo(2).file)!!
        assertEquals(listOf(1, 3, 4).map(photo), holder.savedRecipe("own")!!.recipe!!.photos)
        holder.restoreRecipePhoto("own", removed)
        assertEquals((1..4).map(photo), saved.rows.value.single { it.id == "own" }.recipe!!.photos)

        holder.saveOwnRecipe("own", "Leek soup", null, "Leeks, stock. Simmer 20 min.", OwnIngredientEdits(), null)
        val edited = saved.rows.value.single { it.id == "own" }
        assertEquals("Leek soup", edited.title)
        assertEquals((1..4).map(photo), edited.recipe!!.photos, "editing keeps the photos")
        assertTrue(edited.favorite)
    }

    private val notedRecipe = Recipe(
        title = "Pancakes",
        minutes = 20,
        servings = 2,
        ingredients = listOf(
            RecipeIngredient("200 g", "Flour", fromPantry = true, pantryIndex = 0),
            RecipeIngredient("300 ml", "Milk", fromPantry = true, pantryIndex = 1),
            RecipeIngredient("2", "Eggs")
        ),
        steps = listOf("Whisk the flour, milk and eggs.", "Fry thin pancakes."),
        source = RecipeSource.SERVER,
        requestId = "req-1",
        meal = RecipeMealType.BREAKFAST
    )

    private val oatReply =
        """{"servings":2,"minutes":20,"ingredients":[{"amount":"200 g","name":"Flour"},{"amount":"300 ml","name":"Oat milk"},{"amount":"2","name":"Eggs"}],"steps":["Whisk the flour, oat milk and eggs.","Fry thin pancakes."]}"""

    @Test
    fun aNoteIsSetRemovedWithUndoAndNeverOnAMenu() = runUnconfined {
        saved.rows.value = listOf(
            SavedRecipe.of("p", notedRecipe, 5L).copy(favorite = true),
            SavedRecipe.of("m", "Menu", Menu(days = emptyList()), 6L)
        )
        val holder = holder()

        assertNull(holder.setRecipeNote("p", "  Less salt\r\nnext time  "))
        assertEquals("Less salt\nnext time", saved.rows.value.single { it.id == "p" }.recipe!!.note)
        assertTrue(saved.rows.value.single { it.id == "p" }.favorite, "the favourite stays")
        val previous = holder.setRecipeNote("p", null)
        assertEquals("Less salt\nnext time", previous)
        assertNull(saved.rows.value.single { it.id == "p" }.recipe!!.note)
        holder.setRecipeNote("p", previous)
        assertEquals("Less salt\nnext time", holder.savedRecipe("p")!!.recipe!!.note, "Undo brings it back")
        assertNull(holder.setRecipeNote("m", "x"), "a menu takes no note")
        assertNull(saved.rows.value.single { it.id == "m" }.menu!!.requestId)
    }

    @Test
    fun adjustingWithTheNoteProposesAppliesAndUndoes() = runUnconfined {
        saved.rows.value = listOf(SavedRecipe.of("p", notedRecipe.copy(note = "I used oat milk"), 5L).copy(favorite = true))
        val holder = holder()
        assertTrue(holder.uiState.value.noteAdjustAvailable)

        // A refused reply is tried once more; then a proposal to check, nothing changed yet.
        model.replies.addLast { "Sure! Here it is." }
        model.replies.addLast { oatReply }
        holder.adjustWithNote("p")
        val ready = assertIs<NoteAdjust.Ready>(holder.uiState.value.noteAdjust)
        assertEquals(2, model.prompts.size)
        assertTrue(model.prompts.first().contains("I used oat milk"))
        assertEquals("I used oat milk", saved.rows.value.single().recipe!!.note, "nothing changes before Apply")
        assertEquals(3, ready.diff.changeCount)

        val before = holder.applyNoteAdjust()!!
        assertNull(holder.uiState.value.noteAdjust)
        val after = saved.rows.value.single()
        assertNull(after.recipe!!.note, "the note was applied")
        assertTrue(after.recipe!!.adjustedOnDevice)
        assertEquals("Oat milk", after.recipe!!.ingredients[1].name)
        assertNull(after.recipe!!.ingredients[1].pantryIndex, "a renamed ingredient is no longer the pantry item")
        assertEquals(0, after.recipe!!.ingredients[0].pantryIndex)
        assertEquals("req-1", after.recipe!!.requestId)
        assertNull(after.reportableRequestId, "no report of a text our server didn't write")
        assertTrue(after.favorite)
        assertEquals(5L, after.createdAtEpochMillis)

        holder.undoNoteAdjust(before)
        assertEquals(notedRecipe.copy(note = "I used oat milk"), saved.rows.value.single().recipe)
    }

    @Test
    fun adjustingFindsNothingFailsOrIsNotOffered() = runUnconfined {
        saved.rows.value = listOf(SavedRecipe.of("p", notedRecipe.copy(note = "Lovely"), 5L))
        val holder = holder()
        model.replies.addLast { """{"servings":2,"minutes":20,"ingredients":[{"amount":"200 g","name":"Flour"},{"amount":"300 ml","name":"Milk"},{"amount":"2","name":"Eggs"}],"steps":["Whisk the flour, milk and eggs.","Fry thin pancakes."]}""" }
        holder.adjustWithNote("p")
        assertIs<NoteAdjust.NothingToChange>(holder.uiState.value.noteAdjust)
        holder.clearNoteAdjust()

        model.replies.addLast { error("the model failed") }
        model.replies.addLast { "{}" }
        holder.adjustWithNote("p")
        assertIs<NoteAdjust.Failed>(holder.uiState.value.noteAdjust)
        assertNull(holder.applyNoteAdjust(), "nothing to apply")
        assertEquals("Lovely", saved.rows.value.single().recipe!!.note)

        // A changed note makes the proposal stale.
        model.replies.addLast { oatReply }
        holder.adjustWithNote("p")
        assertIs<NoteAdjust.Ready>(holder.uiState.value.noteAdjust)
        holder.setRecipeNote("p", "Something else")
        assertNull(holder.uiState.value.noteAdjust)

        // No model, nothing asked.
        model.availability = OnDeviceAvailability.UNSUPPORTED
        holder.refresh()
        val asked = model.prompts.size
        holder.adjustWithNote("p")
        assertEquals(asked, model.prompts.size)
        assertNull(holder.uiState.value.noteAdjust)
    }

    @Test
    fun anOwnRecipesEditKeepsItsNote() = runUnconfined {
        saved.rows.value = listOf(SavedRecipe.of("own", ownRecipeOf("Soup", null, "Leeks, stock. Simmer.", OwnIngredientEdits()).copy(note = "More pepper"), 5L))
        val holder = holder()
        holder.saveOwnRecipe("own", "Leek soup", null, "Leeks, stock. Simmer 20 min.", OwnIngredientEdits(), null)
        assertEquals("More pepper", saved.rows.value.single().recipe!!.note)
        assertFalse(saved.rows.value.single().recipe!!.adjustedOnDevice)
    }

    @Test
    fun anEditedImportKeepsWarningAboutAllergens() = runUnconfined {
        val text = "Ingredients\n200 ml milk\n2 eggs\n\nMethod\n1. Whisk."
        val thumbnail = RecipePicture(IMPORT_THUMBNAIL_FILE, 256, 192)
        listOf(thumbnail, null).forEach { picture ->
            val read = Recipe(
                "Pancakes", ingredients = listOf(RecipeIngredient("200 ml", "milk")), steps = listOf("Whisk."),
                source = RecipeSource.IMPORTED, imported = ImportedFrom(photos = 2, sourceLanguage = "de", translated = true, thumbnail = picture)
            )
            saved.rows.value = listOf(SavedRecipe.of("i", read, 5L))
            val holder = holder()
            // Edited twice: still an import's, and no longer said to be read from photos.
            repeat(2) { holder.saveOwnRecipe("i", "Pancakes", null, text, OwnIngredientEdits(), null) }
            val edited = saved.rows.value.single().recipe!!
            assertEquals(RecipeSource.OWN, edited.source)
            assertEquals(ImportedFrom(thumbnail = picture), edited.imported)
            assertEquals(listOf("milk"), importAllergenMatches(edited, listOf("milk", "peanuts")))
            val reread = RecipeJson.decodeFromString(Recipe.serializer(), RecipeJson.encodeToString(Recipe.serializer(), edited))
            assertEquals(edited, reread, "kept in the saved payload")
            holder.saveOwnRecipe("i", "Pancakes", null, "Ingredients\n200 ml water", OwnIngredientEdits(), null)
            assertEquals(emptyList(), importAllergenMatches(saved.rows.value.single().recipe!!, listOf("milk")), "what it says after the edit")
        }
    }

    @Test
    fun onlyAnOwnRecipeFromAnImportIsMarkedAsOne() = runUnconfined {
        val holder = holder()
        val written = holder.saveOwnRecipe(null, "Soup", null, "200 ml milk", OwnIngredientEdits(), null)!!
        assertEquals(null, holder.savedRecipe(written)!!.recipe!!.imported)
        holder.saveOwnRecipe(written, "Soup", null, "300 ml milk", OwnIngredientEdits(), null)
        assertEquals(null, holder.savedRecipe(written)!!.recipe!!.imported)
        val fromRead = holder.saveOwnRecipe(null, "Pie", null, "200 ml milk", OwnIngredientEdits(), null, fromImport = true)!!
        assertEquals(ImportedFrom(), holder.savedRecipe(fromRead)!!.recipe!!.imported)
    }

    @Test
    fun anImportEditedInAnOlderVersionStillReadsAndWarns() {
        val row = """{"title":"Pancakes","servings":0,"source":"own","own":{"text":"Ingredients\n200 ml milk","ingredients":["Milk"]},"imported":{"thumbnail":{"file":"photo.jpg","width":256,"height":192}}}"""
        val recipe = RecipeJson.decodeFromString(Recipe.serializer(), row)
        assertEquals(listOf("milk"), importAllergenMatches(recipe, listOf("milk")))
        assertEquals(null, recipe.withoutLocalFields().imported)
    }

    @Test
    fun ticksTheThreeSoonestAndListsFiveUntilTheSelectionIsChanged() = runUnconfined {
        val state = holder().uiState.value

        assertEquals(listOf("bread", "spinach", "yoghurt", "milk", "salmon", "eggs", "cheese"), state.rows.map { it.id })
        assertEquals(setOf("bread", "spinach", "yoghurt"), state.selectedIds)
        assertEquals(listOf("bread", "spinach", "yoghurt", "milk", "salmon"), state.shownRows.map { it.id })
        assertEquals(2, state.otherCount)
        assertEquals(listOf("peanuts"), state.allergens)
    }

    @Test
    fun theDefaultFollowsThePantryButAChosenSelectionStays() = runUnconfined {
        val holder = holder()
        pantry.value = pantry.value.copy(allRows = pantryRows + row("cream", -3))
        assertEquals(setOf("cream", "bread", "spinach"), holder.uiState.value.selectedIds)

        holder.toggleItem("cheese")
        pantry.value = pantry.value.copy(allRows = pantryRows.filterNot { it.id == "bread" })

        val state = holder.uiState.value
        assertEquals(setOf("spinach", "cheese"), state.selectedIds, "a used-up item drops out, the rest stay")
        assertTrue(state.shownRows.any { it.id == "cheese" }, "a ticked item beyond the first five is listed")
    }

    @Test
    fun selectingItemsFromHomeTicksExactlyThoseEvenBeforeThePantryLoads() = runUnconfined {
        pantry.value = PantryUiState(isLoading = true)
        val holder = holder()
        holder.selectItems(listOf("eggs", "gone"))

        pantry.value = PantryUiState(isLoading = false, allRows = pantryRows)

        assertEquals(setOf("eggs"), holder.uiState.value.selectedIds)
        assertEquals(listOf("eggs"), holder.uiState.value.selectedRows.map { it.id })
    }

    @Test
    fun configChangesAreNormalisedAndKept() = runUnconfined {
        val holder = holder()
        holder.updateConfig { it.copy(servings = 99, mealTypes = setOf(RecipeMealType.DINNER)) }

        assertEquals(12, holder.uiState.value.config.servings)
        assertEquals(RecipeConfig(servings = 12, mealTypes = setOf(RecipeMealType.DINNER)), config.stored)

        holder.updateConfig { it.copy(servings = 12) }
        assertEquals(1, config.saves, "an unchanged config isn't written again")
    }

    @Test
    fun theStoredConfigIsTheFormsStartingPoint() = runUnconfined {
        config.stored = RecipeConfig(difficulty = RecipeDifficulty.MEDIUM, servings = 0)

        assertEquals(RecipeConfig(difficulty = RecipeDifficulty.MEDIUM, servings = 1), holder().uiState.value.config)
    }

    @Test
    fun onDeviceRouteFollowsTheModelAndTheLanguage() = runUnconfined {
        val holder = holder(appLanguage = "ru")
        assertEquals("ru", holder.uiState.value.language)
        assertEquals(OnDeviceRoute.HIDDEN, holder.uiState.value.onDeviceRoute, "the model doesn't know Russian")

        holder.updateConfig { it.copy(language = "en") }
        assertEquals(OnDeviceRoute.READY, holder.uiState.value.onDeviceRoute)

        model.availability = OnDeviceAvailability.UNSUPPORTED
        holder.refresh()
        assertEquals(OnDeviceRoute.HIDDEN, holder.uiState.value.onDeviceRoute)
    }

    @Test
    fun settingsSayWhyThePhoneModelIsGoneForTheChosenLanguage() = runUnconfined {
        val holder = holder()
        assertFalse(holder.uiState.value.onDeviceLanguageUnsupported)

        holder.updateConfig { it.copy(language = "pl") }
        assertTrue(holder.uiState.value.onDeviceLanguageUnsupported, "the model is there, but not for Polish")
        assertEquals(RecipeActions(RecipeAction.SHARE, emptyList()), holder.uiState.value.actions, "Generate on this device goes at once")

        holder.updateConfig { it.copy(language = null) }
        assertFalse(holder.uiState.value.onDeviceLanguageUnsupported, "back to the app's English")
        assertEquals(RecipeAction.ON_DEVICE, holder.uiState.value.actions.primary, "and it comes back at once")

        model.availability = OnDeviceAvailability.UNSUPPORTED
        holder.updateConfig { it.copy(language = "pl") }
        holder.refresh()
        assertFalse(holder.uiState.value.onDeviceLanguageUnsupported, "no model at all: nothing to explain")
    }

    @Test
    fun aModelForALanguageItCantWriteIsNotDownloadedUntilOneItCanIsChosen() = runUnconfined {
        model.availability = OnDeviceAvailability.DOWNLOADABLE
        val holder = holder(appLanguage = "ru")

        assertEquals(0, model.downloads, "nothing to fetch for Russian")
        assertEquals(OnDeviceRoute.HIDDEN, holder.uiState.value.onDeviceRoute)
        assertTrue(holder.uiState.value.onDeviceLanguageUnsupported)

        holder.updateConfig { it.copy(servings = 3) }
        assertEquals(0, model.downloads, "another setting changes nothing")

        holder.updateConfig { it.copy(language = "en") }
        assertEquals(1, model.downloads)
        assertEquals(OnDeviceRoute.READY, holder.uiState.value.onDeviceRoute)
    }

    @Test
    fun aDownloadingModelIsNotPromisedForALanguageItCantWrite() = runUnconfined {
        model.availability = OnDeviceAvailability.DOWNLOADING
        model.availableAfterDownload = OnDeviceAvailability.DOWNLOADING
        config.stored = RecipeConfig(language = "uk")

        val state = holder().uiState.value
        assertEquals(OnDeviceRoute.HIDDEN, state.onDeviceRoute, "no \"getting ready\" callout")
        assertTrue(state.onDeviceLanguageUnsupported)
    }

    @Test
    fun aModelThatIsMissingIsDownloadedAndThenReady() = runUnconfined {
        model.availability = OnDeviceAvailability.DOWNLOADABLE
        val holder = holder()

        assertEquals(1, model.downloads)
        assertEquals(OnDeviceRoute.READY, holder.uiState.value.onDeviceRoute)
    }

    @Test
    fun aDownloadStillRunningShowsPreparing() = runUnconfined {
        model.availability = OnDeviceAvailability.DOWNLOADING
        model.availableAfterDownload = OnDeviceAvailability.DOWNLOADING

        assertEquals(OnDeviceRoute.PREPARING, holder().uiState.value.onDeviceRoute)
        assertEquals(1, model.downloads, "a download already running is waited for")
    }

    @Test
    fun aDownloadAlreadyRunningIsWaitedForUntilReady() = runUnconfined {
        model.availability = OnDeviceAvailability.DOWNLOADING

        assertEquals(OnDeviceRoute.READY, holder().uiState.value.onDeviceRoute)
    }

    @Test
    fun aSecondTapWhileWritingStartsNothing() = runUnconfined {
        model.gate = CompletableDeferred()
        model.replies += { GOOD_REPLY }
        val holder = holder()

        holder.generateOnDevice()
        holder.generateOnDevice()

        assertEquals(1, model.prompts.size)
        model.gate?.complete(Unit)
        assertEquals(1, saved.rows.value.size)
    }

    @Test
    fun aStoppedRunThatFinishesAnywayDoesNotSpeakForTheNextOne() = runUnconfined {
        val first = CompletableDeferred<Unit>()
        model.stubbornGates += first
        model.stubbornGates += CompletableDeferred()
        model.replies += { GOOD_REPLY }
        model.replies += { GOOD_REPLY }
        val holder = holder()

        holder.generateOnDevice()
        holder.stopWriting()
        holder.generateOnDevice()
        first.complete(Unit)

        val state = holder.uiState.value
        assertTrue(state.isWriting, "the second run is still writing")
        assertNull(state.event)
    }

    @Test
    fun aPhoneRecipeFinishedAfterThePersonLeftWaitsUnread() = runUnconfined {
        model.gate = CompletableDeferred()
        model.replies += { GOOD_REPLY }
        val holder = holder()
        holder.generateOnDevice()
        holder.setOnScreen(false)
        model.gate?.complete(Unit)

        val state = holder.uiState.value
        assertEquals(RecipeEvent.SavedUnread(menu = false), state.event)
        assertEquals(1, state.unreadCount)
        assertEquals(setOf(state.saved.single().id), config.getOptions().unreadSaved)
        // Two screens on at once (a transition), one goes: still on screen.
        holder.setOnScreen(true)
        holder.setOnScreen(true)
        holder.setOnScreen(false)
        model.replies += { GOOD_REPLY }
        holder.generateOnDevice()
        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
        assertEquals(1, holder.uiState.value.unreadCount)
    }

    @Test
    fun writingOnThePhoneSavesTheRecipeAndOpensIt() = runUnconfined {
        model.replies += { GOOD_REPLY }
        val holder = holder()
        assertTrue(holder.uiState.value.savedLoaded)

        holder.generateOnDevice()

        val state = holder.uiState.value
        assertFalse(state.isWriting)
        val event = assertIs<RecipeEvent.Written>(state.event)
        val recipe = saved.rows.value.single()
        assertEquals(event.savedId, recipe.id)
        assertEquals("Spinach toast", recipe.title)
        assertEquals(RecipeSource.DEVICE, recipe.source)
        assertEquals(recipe, holder.savedRecipe(event.savedId))
        val prompt = model.prompts.single()
        assertTrue(prompt.contains("- Bread") && prompt.contains("- Spinach") && prompt.contains("- Yoghurt"), prompt)
        assertFalse(prompt.contains("- Salmon"), "only ticked items: $prompt")
        assertTrue(prompt.contains("peanuts"), "allergens always apply: $prompt")

        holder.consumeEvent()
        assertNull(holder.uiState.value.event)
    }

    @Test
    fun aReplyThatIsNotARecipeIsTriedOnceMore() = runUnconfined {
        model.replies += { "Sure! Here's an idea." }
        model.replies += { GOOD_REPLY }
        val holder = holder()

        holder.generateOnDevice()

        assertIs<RecipeEvent.Written>(holder.uiState.value.event)
        assertEquals(2, model.prompts.size)
    }

    @Test
    fun twoBadRepliesOrAnErrorFailWithoutSaving() = runUnconfined {
        model.replies += { "nope" }
        model.replies += { "still nope" }
        model.replies += { error("AICore busy") }
        val holder = holder()

        holder.generateOnDevice()
        assertEquals(RecipeEvent.Failed, holder.uiState.value.event)
        holder.consumeEvent()
        holder.generateOnDevice()
        assertEquals(RecipeEvent.Failed, holder.uiState.value.event)

        assertTrue(saved.rows.value.isEmpty())
        assertFalse(holder.uiState.value.isWriting)
    }

    @Test
    fun stoppingLeavesNothingBehind() = runUnconfined {
        model.gate = CompletableDeferred()
        model.replies += { GOOD_REPLY }
        val holder = holder()

        holder.generateOnDevice()
        assertTrue(holder.uiState.value.isWriting)
        holder.stopWriting()
        model.gate?.complete(Unit)

        assertFalse(holder.uiState.value.isWriting)
        assertNull(holder.uiState.value.event)
        assertTrue(saved.rows.value.isEmpty())
    }

    @Test
    fun nothingIsWrittenWithNothingTickedOrNoModel() = runUnconfined {
        val holder = holder()
        holder.selectItems(emptyList())
        holder.generateOnDevice()

        holder.selectItems(listOf("milk"))
        model.availability = OnDeviceAvailability.UNSUPPORTED
        holder.refresh()
        holder.generateOnDevice()

        assertTrue(model.prompts.isEmpty())
        assertFalse(holder.uiState.value.isWriting)
    }

    @Test
    fun deletingASavedRecipeCanBeUndone() = runUnconfined {
        val recipe = SavedRecipe.of("a", Recipe(title = "A", steps = listOf("s")), 1L)
        saved.save(recipe)
        saved.save(SavedRecipe.of("b", Recipe(title = "B", steps = listOf("s")), 2L))
        val holder = holder()
        assertEquals(listOf("b", "a"), holder.uiState.value.saved.map { it.id }, "newest first")

        var removed: SavedRecipe? = null
        holder.deleteSaved("a") { removed = it }
        assertEquals(listOf("b"), holder.uiState.value.saved.map { it.id })
        assertEquals(recipe, removed)

        holder.restoreSaved(removed!!)
        assertEquals(listOf("b", "a"), holder.uiState.value.saved.map { it.id })

        holder.clearAll()
        assertTrue(holder.uiState.value.saved.isEmpty())
    }

    @Test
    fun deletingSeveralSavedRecipesIsOneCallWithOneUndo() = runUnconfined {
        saved.save(SavedRecipe.of("a", Recipe(title = "A", steps = listOf("s")), 1L))
        saved.save(SavedRecipe.of("b", Recipe(title = "B", steps = listOf("s")), 2L))
        saved.save(SavedRecipe.of("c", Recipe(title = "C", steps = listOf("s")), 3L))
        val holder = holder()
        holder.markSavedUnreadForDemo("a")
        holder.markSavedUnreadForDemo("c")
        assertEquals(2, holder.uiState.value.unreadCount)

        var removed: List<SavedRecipe>? = null
        holder.deleteSaved(setOf("a", "c", "gone")) { removed = it }

        assertEquals(listOf(setOf("a", "c")), saved.batchDeletes, "one repository call, only ids still saved")
        assertEquals(listOf("b"), holder.uiState.value.saved.map { it.id })
        assertEquals(listOf("c", "a"), removed!!.map { it.id }, "what was removed, in list order")
        assertEquals(emptySet(), config.getOptions().unreadSaved, "deleted ids leave the unread ones")
        assertEquals(0, holder.uiState.value.unreadCount)

        holder.restoreSaved(removed!!)
        assertEquals(1, saved.batchSaves, "one Undo puts all of them back at once")
        assertEquals(listOf("c", "b", "a"), holder.uiState.value.saved.map { it.id })
        assertFalse(holder.uiState.value.isUnread("a"), "as with one row, Undo doesn't bring the dot back")
    }

    @Test
    fun aFavouriteIsShownAtOnceStoredAndKeptThroughUndo() = runUnconfined {
        saved.save(SavedRecipe.of("a", Recipe(title = "A", steps = listOf("s")), 1L))
        saved.save(SavedRecipe.of("b", Recipe(title = "B", steps = listOf("s")), 2L))
        val holder = holder()

        holder.setSavedFavorite("a", true)
        holder.setSavedFavorite("gone", true)
        assertTrue(holder.savedRecipe("a")!!.favorite)
        assertTrue(saved.rows.value.single { it.id == "a" }.favorite, "stored with the row")
        assertFalse(holder.savedRecipe("b")!!.favorite)

        var removed: SavedRecipe? = null
        holder.deleteSaved("a") { removed = it }
        holder.restoreSaved(removed!!)
        assertTrue(holder.savedRecipe("a")!!.favorite, "Undo brings it back a favourite")

        holder.setSavedFavorite("a", false)
        assertFalse(saved.rows.value.single { it.id == "a" }.favorite)
    }

    @Test
    fun deletingTheLastSavedRecipesEmptiesTheListAndNothingSelectedDoesNothing() = runUnconfined {
        saved.save(SavedRecipe.of("a", Recipe(title = "A", steps = listOf("s")), 1L))
        saved.save(SavedRecipe.of("b", Recipe(title = "B", steps = listOf("s")), 2L))
        val holder = holder()

        var called = false
        holder.deleteSaved(emptySet()) { called = true }
        holder.deleteSaved(setOf("nothing")) { called = true }
        assertFalse(called)
        assertTrue(saved.batchDeletes.isEmpty())

        holder.deleteSaved(setOf("a", "b"))
        assertFalse(holder.uiState.value.hasSaved, "the header's Saved button goes with the last one")
    }

    @Test
    fun thePaidRouteIsNotOfferedWhileItIsNotThere() = runUnconfined {
        assertFalse(holder().uiState.value.paidRouteAvailable)
    }

    // --- The form's actions ----------------------------------------------------------------

    private fun formState(balance: Int?, onDevice: Boolean, paidAvailable: Boolean = true, issue: ServerIssue? = null, mode: RecipeMode = RecipeMode.RECIPE, shareSheetCopies: Boolean = true) =
        RecipeUiState(
            shareSheetCopies = shareSheetCopies,
            isLoading = false,
            rows = pantryRows,
            onDeviceAvailability = if (onDevice) OnDeviceAvailability.AVAILABLE else OnDeviceAvailability.UNSUPPORTED,
            onDeviceSupportsLanguage = true,
            mode = mode,
            paid = PaidUiState(available = paidAvailable, balance = balance, packsOffered = paidAvailable, issue = issue)
        )

    @Test
    fun withRecipesInThePackTheServerIsPinnedAndBothFreeWaysStayOffered() {
        assertEquals(
            RecipeActions(RecipeAction.SERVER, listOf(RecipeAction.ON_DEVICE, RecipeAction.SHARE)),
            formState(balance = 5, onDevice = true).actions
        )
        assertEquals(
            RecipeActions(RecipeAction.SERVER, listOf(RecipeAction.SHARE)),
            formState(balance = 5, onDevice = false).actions
        )
    }

    @Test
    fun withoutRecipesTheFreeWaysLeadAndBuyingFollows() {
        assertEquals(
            RecipeActions(RecipeAction.ON_DEVICE, listOf(RecipeAction.SHARE, RecipeAction.BUY)),
            formState(balance = 0, onDevice = true).actions
        )
        assertEquals(
            RecipeActions(RecipeAction.SHARE, listOf(RecipeAction.BUY)),
            formState(balance = null, onDevice = false).actions
        )
    }

    @Test
    fun withoutThePaidRouteOnlyTheFreeWaysShow() {
        assertEquals(
            RecipeActions(RecipeAction.ON_DEVICE, listOf(RecipeAction.SHARE)),
            formState(balance = null, onDevice = true, paidAvailable = false).actions
        )
        assertEquals(
            RecipeActions(RecipeAction.SHARE, emptyList()),
            formState(balance = null, onDevice = false, paidAvailable = false).actions
        )
    }

    @Test
    fun offlineWithRecipesTheFreeWaysMoveUp() {
        assertEquals(
            RecipeActions(RecipeAction.ON_DEVICE, listOf(RecipeAction.SHARE, RecipeAction.BUY)),
            formState(balance = 5, onDevice = true, issue = ServerIssue.OFFLINE).actions
        )
    }

    @Test
    fun copyIsOfferedOnlyWhereTheShareSheetCannotCopy() {
        // Android below 10: the share sheet has no Copy, so the form keeps its own, after Share.
        assertEquals(
            RecipeActions(RecipeAction.SERVER, listOf(RecipeAction.ON_DEVICE, RecipeAction.SHARE, RecipeAction.COPY)),
            formState(balance = 5, onDevice = true, shareSheetCopies = false).actions
        )
        assertEquals(
            RecipeActions(RecipeAction.SHARE, listOf(RecipeAction.COPY, RecipeAction.BUY)),
            formState(balance = null, onDevice = false, shareSheetCopies = false).actions
        )
        assertEquals(
            RecipeActions(RecipeAction.SHARE, listOf(RecipeAction.BUY)),
            formState(balance = null, onDevice = false).actions,
            "Android 10 and up, as iOS: no Copy button"
        )
        assertEquals(RecipeActions(null, emptyList()), formState(balance = 2, onDevice = true, mode = RecipeMode.MENU, shareSheetCopies = false).actions, "never on a menu")
    }

    @Test
    fun aMenuHasOnlyTheServer() {
        assertEquals(RecipeActions(RecipeAction.SERVER, emptyList()), formState(balance = 5, onDevice = true, mode = RecipeMode.MENU).actions)
        assertEquals(RecipeActions(null, emptyList()), formState(balance = 2, onDevice = true, mode = RecipeMode.MENU).actions)
    }

    // --- Past their date -------------------------------------------------------------------

    @Test
    fun theFormsPastDateWarningFollowsTheTicks() = runUnconfined {
        val holder = holder()
        // Bread (1 day over) is among the three soonest, ticked by default.
        assertEquals(listOf(PastDateItem("Bread", 1)), holder.uiState.value.pastDateTicked)
        holder.toggleItem("bread")
        assertTrue(holder.uiState.value.pastDateTicked.isEmpty(), "gone once no ticked item is past its date")
        holder.toggleItem("bread")
        assertEquals(1, holder.uiState.value.pastDateTicked.size)
    }

    @Test
    fun aRecipeWrittenOnThePhoneKeepsItsPastDateItems() = runUnconfined {
        model.replies += { GOOD_REPLY }
        val holder = holder()
        holder.generateOnDevice()
        assertEquals(listOf(PastDateItem("Bread", 1)), saved.rows.value.single().recipe?.pastDate)
        assertTrue(model.prompts.single().contains("Items past their date are ones I have checked and chosen to use"))
    }

    // --- Send all products -----------------------------------------------------------------

    @Test
    fun sendAllProductsIsOffUntilTurnedOnAndIsKept() = runUnconfined {
        val holder = holder()
        assertFalse(holder.uiState.value.options.sendAllItems)
        assertEquals(0, holder.uiState.value.optionalCount)

        holder.setSendAllItems(true)
        assertTrue(config.storedOptions.sendAllItems, "saved with the recipe settings")
        // Everything but the three ticked: milk, salmon, eggs, cheese, soonest first.
        assertEquals(listOf("milk", "salmon", "eggs", "cheese"), holder.uiState.value.otherRows.map { it.id })
        assertEquals(4, holder.uiState.value.optionalCount)

        holder.toggleItem("milk")
        assertEquals(3, holder.uiState.value.optionalCount, "a newly ticked item is no longer optional")

        assertTrue(holder().uiState.value.options.sendAllItems, "read back on the next start")
    }

    @Test
    fun withSendAllProductsThePhonesModelIsOfferedTheRestAsOptional() = runUnconfined {
        model.replies += { GOOD_REPLY }
        model.replies += { GOOD_REPLY }
        val holder = holder()

        holder.generateOnDevice()
        assertFalse(model.prompts.last().contains("I also have these at home"), "off: only the ticked items")

        holder.setSendAllItems(true)
        holder.generateOnDevice()
        val prompt = model.prompts.last()
        val extra = prompt.substringAfter("I also have these at home").substringBefore("Keep to this")
        assertEquals(listOf("Milk", "Salmon", "Eggs", "Cheese"), extra.lines().filter { it.startsWith("- ") }.map { it.removePrefix("- ").substringBefore(" (") })
        assertTrue(prompt.substringBefore("I also have these at home").contains("- Bread"), "the ticked ones stay the main list")
    }

    @Test
    fun aWishWithNothingTickedWritesOnThePhoneFromTheWishAlone() = runUnconfined {
        model.replies += { GOOD_REPLY }
        val holder = holder()
        holder.generateOnDevice("no oven")
        val prompt = model.prompts.single()
        assertTrue(prompt.startsWith("Write one home-cooking recipe for this wish: no oven"))
        assertFalse(prompt.contains("- Bread"), "the form's pre-ticks never apply to a wish")
        assertFalse(prompt.contains("I also have these at home"), "Send all products is off: nothing from the pantry")
    }

    @Test
    fun withSendAllOnAWishWithNothingTickedOffersThePhoneThePantry() = runUnconfined {
        model.replies += { GOOD_REPLY }
        val holder = holder()
        holder.setSendAllItems(true)
        holder.generateOnDevice("no oven")
        val prompt = model.prompts.single()
        val extra = prompt.substringAfter("I also have these at home").substringBefore("Keep to this")
        assertEquals(7, extra.lines().count { it.startsWith("- ") })
    }

    @Test
    fun theWishsOwnTicksGoToThePhoneAndATryAgainKeepsThem() = runUnconfined {
        model.replies += { "not json" }
        model.replies += { "not json" }
        model.replies += { GOOD_REPLY }
        val holder = holder()
        holder.toggleWishItem("milk")
        holder.generateOnDevice("no oven")
        assertTrue(model.prompts.last().contains("- Milk"))
        assertFalse(model.prompts.last().contains("- Bread"))
        holder.consumeEvent()
        holder.startWish()
        holder.generateAgainOnDevice()
        assertTrue(model.prompts.last().contains("- Milk"), "the same ask again")
        assertTrue(model.prompts.last().contains("no oven"))
    }

    @Test
    fun clearAllTurnsSendAllProductsOffAgain() = runUnconfined {
        val holder = holder()
        holder.setSendAllItems(true)
        holder.clearAll()
        assertEquals(RecipeOptions(), config.storedOptions)
        assertFalse(holder.uiState.value.options.sendAllItems)
    }

    // --- Introduction ----------------------------------------------------------------------

    @Test
    fun theIntroductionOpensOnTheFirstVisitOnlyAndClosingItIsKept() = runUnconfined {
        val holder = holder()
        assertNull(holder.uiState.value.intro)

        assertTrue(holder.onTabShown())
        assertEquals(RecipeIntro.FIRST_OPEN, holder.uiState.value.intro)
        assertFalse(holder.onTabShown(), "already open: not opened twice")

        holder.dismissIntro()
        assertNull(holder.uiState.value.intro)
        assertTrue(config.storedOptions.introSeen)
        assertFalse(holder.onTabShown())
        assertFalse(holder().onTabShown(), "not after a restart either")
    }

    @Test
    fun aDemoLaunchNeverOpensTheIntroductionByItself() = runUnconfined {
        val holder = holder()
        holder.suppressIntroForSession()
        assertFalse(holder.onTabShown())
        assertNull(holder.uiState.value.intro)
        assertFalse(config.storedOptions.introSeen, "nothing recorded: the next real launch still shows it")
    }

    @Test
    fun recipeSettingsOpensTheIntroductionAgain() = runUnconfined {
        config.storedOptions = RecipeOptions(introSeen = true)
        val holder = holder()
        holder.showIntro()
        assertEquals(RecipeIntro.FROM_SETTINGS, holder.uiState.value.intro)
        holder.dismissIntro()
        assertNull(holder.uiState.value.intro)
    }

    // --- Saved recipes in the header -------------------------------------------------------

    @Test
    fun theSavedListIsOfferedOnlyWhileSomethingIsSaved() = runUnconfined {
        val holder = holder()
        assertFalse(holder.uiState.value.hasSaved)

        model.replies += { GOOD_REPLY }
        holder.generateOnDevice()
        assertTrue(holder.uiState.value.hasSaved, "the first written recipe shows it at once")

        val id = holder.uiState.value.saved.single().id
        holder.deleteSaved(id)
        assertFalse(holder.uiState.value.hasSaved, "deleting the last one hides it")

        saved.save(SavedRecipe.of("elsewhere", Recipe(title = "Saved elsewhere", steps = listOf("s")), 5L))
        assertTrue(holder.uiState.value.hasSaved, "follows the store, whoever saved it")
    }

    @Test
    fun nothingIsSaidAboutTheLanguageWhileThePhoneHasNotAnswered() {
        val unknown = RecipeUiState(onDeviceAvailability = null, onDeviceSupportsLanguage = false)
        assertFalse(unknown.onDeviceLanguageUnsupported, "availability unknown: no note yet")
        assertEquals(OnDeviceRoute.CHECKING, unknown.onDeviceRoute)
        assertTrue(unknown.copy(onDeviceAvailability = OnDeviceAvailability.AVAILABLE).onDeviceLanguageUnsupported)
        assertTrue(unknown.copy(onDeviceAvailability = OnDeviceAvailability.DOWNLOADABLE).onDeviceLanguageUnsupported)
        assertFalse(unknown.copy(onDeviceAvailability = OnDeviceAvailability.UNSUPPORTED).onDeviceLanguageUnsupported)
    }

    @Test
    fun thePhonesModelIsAskedInTheChosenLanguageNotTheAppsOne() = runUnconfined {
        model.languages = setOf("en", "ru", "sv")
        model.replies += { GOOD_REPLY }
        val holder = holder(appLanguage = "ru")
        holder.updateConfig { it.copy(language = "sv") }
        assertEquals(OnDeviceRoute.READY, holder.uiState.value.onDeviceRoute)

        holder.generateOnDevice()

        val prompt = model.prompts.single()
        assertTrue(prompt.contains("Write every text value in Swedish."), prompt)
        assertFalse(prompt.contains("Russian"), prompt)
    }

    @Test
    fun aChangeOfAppLanguageIsPickedUpOnRefreshWithSameAsTheApp() = runUnconfined {
        var appLanguage = "en"
        val holder = holderReading { appLanguage }
        assertNull(holder.uiState.value.config.language, "Same as the app")
        assertEquals(OnDeviceRoute.READY, holder.uiState.value.onDeviceRoute)

        appLanguage = "pl"
        holder.refresh()
        assertEquals("pl", holder.uiState.value.language)
        assertEquals(OnDeviceRoute.HIDDEN, holder.uiState.value.onDeviceRoute, "the model doesn't write Polish")
        assertTrue(holder.uiState.value.onDeviceLanguageUnsupported)
        assertEquals(RecipeAction.SHARE, holder.uiState.value.actions.primary)

        appLanguage = "en-GB"
        holder.refresh()
        assertEquals(OnDeviceRoute.READY, holder.uiState.value.onDeviceRoute, "and back")
        assertFalse(holder.uiState.value.onDeviceLanguageUnsupported)
        assertEquals(RecipeAction.ON_DEVICE, holder.uiState.value.actions.primary)
    }

    // --- The taste profile never reaches the free routes ------------------------------------

    private val everyTaste = TasteQuizFixture.quiz().let { quiz -> TasteProfile(quiz.steps.associate { step -> step.id to step.options.map { it.id } }) }

    private val promptStrings = RecipePromptStrings(
        intro = "INTRO",
        itemFormat = { name, expiry -> "$name ($expiry)" },
        otherItemsIntro = "ALSO:",
        otherItemsOmitted = { count -> "(+$count more)" },
        daysRemainingLabel = { days -> "${days}d" },
        preferencesIntro = "KEEP:",
        difficulty = { "difficulty=${it.name}" },
        detail = { "detail=${it.name}" },
        servings = { "servings=$it" },
        maxMinutes = { "minutes=$it" },
        minMinutes = { "atLeast=$it" },
        mealTypes = { meals -> "meal=" + meals.joinToString("|") { it.name } },
        diet = { "diet=${it.name}" },
        allergens = { "allergens=$it" },
        language = { "language=$it" }
    )

    /** The shared prompt as the Recipe tab builds it from the state (RecipeScreen's prompt()). */
    private fun RecipeUiState.sharedPrompt(): String = buildRecipePrompt(
        strings = promptStrings,
        today = today,
        items = selectedRows.map { it.item },
        otherItems = if (options.sendAllItems) otherRows.map { it.item } else emptyList(),
        config = config,
        allergens = allergens
    )

    @Test
    fun theProfileIsNeverInThePhonesModelsPromptOrTheSharedPrompt() = runUnconfined {
        model.replies += { GOOD_REPLY }
        model.replies += { GOOD_REPLY }
        val holder = holder()
        holder.setSendAllItems(true)
        val sharedBefore = holder.uiState.value.sharedPrompt()
        holder.generateOnDevice()
        holder.consumeEvent()

        holder.saveTaste(everyTaste)
        assertFalse(holder.uiState.value.taste.isEmpty)
        assertEquals(sharedBefore, holder.uiState.value.sharedPrompt(), "the shared prompt is the same with a profile")
        holder.generateOnDevice()
        assertEquals(2, model.prompts.size)
        assertEquals(model.prompts[0], model.prompts[1], "the phone's model is asked exactly the same")
        for (id in listOf("nordic", "Nordic", "olives", "Olives", "berries", "smoky")) {
            assertFalse(model.prompts[1].contains(id), id)
            assertFalse(sharedBefore.contains(id), id)
        }
    }

    @Test
    fun theProfileIsKeptBesideTheConfigNeverInIt() = runUnconfined {
        val holder = holder()
        val config = holder.uiState.value.config
        holder.saveTaste(TasteProfile(mapOf("cuisines" to listOf("thai", "korean"))))
        assertEquals(TasteProfile(mapOf("cuisines" to listOf("thai", "korean"))), this@RecipeStateHolderTest.config.storedTaste, "kept as given")
        assertEquals(config, holder.uiState.value.config)
        assertFalse(RecipeJson.encodeToString(RecipeConfig.serializer(), holder.uiState.value.config).contains("korean"))
        assertEquals(TasteProfile(mapOf("cuisines" to listOf("thai", "korean"))), holder().uiState.value.taste, "read back on the next start")
        holder.clearTaste()
        assertTrue(this@RecipeStateHolderTest.config.storedTaste.isEmpty)
        assertTrue(holder.uiState.value.taste.isEmpty)
    }

    // --- Staples ---------------------------------------------------------------------------

    private fun staple(id: String, name: String, presetId: String? = null, at: Long = 0) = com.foodtracker.model.Staple(id, name, presetId, at)

    private fun withStaples(vararg staples: com.foodtracker.model.Staple, shopping: List<String> = emptyList()) {
        pantry.value = pantry.value.copy(
            staples = com.foodtracker.staples.ordered(staples.toList()),
            shoppingList = shopping.mapIndexed { i, name -> com.foodtracker.model.ShoppingListEntry("s$i", name, addedDate = today) }
        )
    }

    @Test
    fun theStaplesAtHomeGoNamedInTheAppsLanguageWithoutOnesTheRouteListsAlready() = runUnconfined {
        withStaples(
            staple("own", "Smoked paprika", at = 1),
            staple("eggs", "Eggs", "eggs"),
            staple("salt", "Соль", "salt"),
            staple("bread", "bread ", at = 2),
            staple("oil", "Olive oil", "olive_oil"),
            shopping = listOf("Olivenöl")
        )
        val holder = holder()
        val state = holder.uiState.value
        // Olive oil is out (on the list in German); Bread is ticked; Eggs is in the pantry but not
        // ticked, and "Send all products" is off, so it still goes as a staple.
        assertEquals(listOf("Salt", "Eggs", "Smoked paprika"), state.stapleNames)
        assertEquals(3, state.stapleCount)

        holder.setSendAllItems(true)
        assertEquals(listOf("Salt", "Smoked paprika"), holder.uiState.value.stapleNames, "the other items are listed already")
    }

    @Test
    fun aPresetGoesInTheAppsLanguageWhateverItWasTickedIn() = runUnconfined {
        withStaples(staple("salt", "Соль", "salt"), staple("own", "Smoked paprika", at = 1))
        assertEquals(listOf("Salz", "Smoked paprika"), holder(appLanguage = "de-DE").uiState.value.stapleNames)
    }

    @Test
    fun aStapleIsNotSentBesideAnItemOfTheSameThingInAnotherLanguage() = runUnconfined {
        withStaples(staple("eggs", "Eggs", "eggs"), staple("salt", "Salt", "salt"))
        val holder = holder(appLanguage = "de-DE")
        assertEquals(listOf("Salz", "Eier"), holder.uiState.value.stapleNames, "Eggs isn't ticked")
        holder.setSendAllItems(true)
        assertEquals(listOf("Salz"), holder.uiState.value.stapleNames, "the pantry's Eggs goes as an other item: no Eier beside it")
    }

    @Test
    fun theStapleLineFollowsTheShoppingList() = runUnconfined {
        withStaples(staple("salt", "Salt", "salt"))
        val holder = holder()
        assertEquals(1, holder.uiState.value.stapleCount)
        pantry.value = pantry.value.copy(shoppingList = listOf(com.foodtracker.model.ShoppingListEntry("s", "salt", addedDate = today)))
        assertEquals(0, holder.uiState.value.stapleCount, "ran out: on the list, so not sent")
        pantry.value = pantry.value.copy(shoppingList = emptyList())
        assertEquals(listOf("Salt"), holder.uiState.value.stapleNames, "bought: back by itself")
    }

    @Test
    fun thePhonesModelGetsTheStaplesAndMarksTheOnesItUsed() = runUnconfined {
        withStaples(staple("salt", "Salt", "salt"))
        model.replies += {
            """{"title":"Toast","ingredients":[{"amount":"2","name":"Bread","fromPantry":true},{"amount":"","name":"Salt","fromPantry":false}],"steps":["Toast."]}"""
        }
        val holder = holder()
        holder.generateOnDevice()

        assertTrue(model.prompts.single().contains("I always have these basics too.") && model.prompts.single().contains("\n- Salt"), model.prompts.single())
        val recipe = saved.rows.value.single().recipe!!
        assertEquals(listOf(null, "Salt"), recipe.ingredients.map { it.stapleName })
        assertTrue(recipe.pastDate.none { it.name == "Salt" }, "a staple is never past its date")
    }
}
