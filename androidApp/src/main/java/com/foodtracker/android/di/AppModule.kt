package com.foodtracker.android.di

import androidx.room.Room
import androidx.room.withTransaction
import com.foodtracker.android.R
import com.foodtracker.android.data.local.FoodTrackerDatabase
import com.foodtracker.android.data.local.RoomCategoryPreferenceRepository
import com.foodtracker.android.data.local.RoomLocalProductRepository
import com.foodtracker.android.data.local.RoomPantryRepository
import com.foodtracker.android.data.local.RoomProductNameRepository
import com.foodtracker.android.data.local.RoomShoppingListRepository
import com.foodtracker.android.data.local.RoomSavedRecipeRepository
import com.foodtracker.android.data.local.RoomShoppingSectionRepository
import com.foodtracker.android.data.local.RoomStapleRepository
import com.foodtracker.android.recipe.GeminiNanoRecipeModel
import com.foodtracker.android.BuildConfig
import com.foodtracker.android.review.installedAtMillis
import com.foodtracker.android.review.storeReviewRequester
import com.foodtracker.android.settings.AndroidRecipeConfigRepository
import com.foodtracker.android.settings.AndroidReviewPromptStore
import com.foodtracker.android.settings.AndroidSettingsRepository
import com.foodtracker.android.widget.WidgetUpdater
import com.foodtracker.api.OpenFoodFactsApi
import com.foodtracker.api.openFoodFactsUserAgent
import com.foodtracker.android.recipe.paid.FirebaseRecipeAccount
import com.foodtracker.android.recipe.paid.FirebaseRecipeBackend
import com.foodtracker.android.recipe.paid.PlayRecipeStore
import com.foodtracker.android.recipe.paid.RecipeFirebase
import com.foodtracker.android.recipe.paid.emulatorRecipeStore
import com.foodtracker.android.recipe.paid.recipePaidRouteBuildAllowed
import com.foodtracker.android.settings.AndroidRecipePaidRepository
import com.foodtracker.recipe.NoRecipeAccount
import com.foodtracker.recipe.NotAvailableRecipeBackend
import com.foodtracker.recipe.NotAvailableRecipeStore
import com.foodtracker.recipe.OnDeviceRecipeModel
import com.foodtracker.recipe.RecipeAccount
import com.foodtracker.recipe.RecipeBackend
import com.foodtracker.recipe.RecipePaidRepository
import com.foodtracker.recipe.RecipeStore
import com.foodtracker.recipe.RecipeConfigRepository
import com.foodtracker.recipe.RecipeStateHolder
import com.foodtracker.recipe.SavedRecipeRepository
import com.foodtracker.recipe.RecipePictureStore
import com.foodtracker.android.recipe.AndroidRecipePictureStore
import com.foodtracker.repository.CategoryPreferenceRepository
import com.foodtracker.repository.LocalProductRepository
import com.foodtracker.repository.PantryRepository
import com.foodtracker.repository.ProductNameRepository
import com.foodtracker.repository.ShoppingListRepository
import com.foodtracker.repository.ShoppingSectionRepository
import com.foodtracker.repository.SettingsRepository
import com.foodtracker.repository.StapleRepository
import com.foodtracker.review.ReviewPromptStore
import com.foodtracker.review.ReviewPrompter
import com.foodtracker.review.StoreReviewRequester
import com.foodtracker.viewmodel.PantryStateHolder
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module
import java.util.Locale
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

val appModule = module {
    single {
        Room.databaseBuilder(androidContext(), FoodTrackerDatabase::class.java, FoodTrackerDatabase.DB_NAME)
            // Adds the essential column + shopping list table in place — a real Migration,
            // not a destructive fallback, so existing users don't lose their pantry data.
            .addMigrations(
                FoodTrackerDatabase.MIGRATION_1_2,
                FoodTrackerDatabase.MIGRATION_2_3,
                FoodTrackerDatabase.MIGRATION_3_4,
                FoodTrackerDatabase.MIGRATION_4_5,
                FoodTrackerDatabase.MIGRATION_5_6,
                FoodTrackerDatabase.MIGRATION_6_7,
                FoodTrackerDatabase.MIGRATION_7_8,
                FoodTrackerDatabase.MIGRATION_8_9,
                FoodTrackerDatabase.MIGRATION_9_10,
                FoodTrackerDatabase.MIGRATION_10_11,
                FoodTrackerDatabase.MIGRATION_11_12,
                FoodTrackerDatabase.MIGRATION_12_13,
                FoodTrackerDatabase.MIGRATION_13_14,
                FoodTrackerDatabase.MIGRATION_14_15,
                FoodTrackerDatabase.MIGRATION_15_16,
                FoodTrackerDatabase.MIGRATION_16_17
            )
            .build()
    }
    single { get<FoodTrackerDatabase>().pantryDao() }
    single { get<FoodTrackerDatabase>().shoppingListDao() }
    single { get<FoodTrackerDatabase>().productNameDao() }
    single { get<FoodTrackerDatabase>().localProductDao() }
    single { get<FoodTrackerDatabase>().categoryPreferenceDao() }
    single { get<FoodTrackerDatabase>().shoppingSectionDao() }
    single { get<FoodTrackerDatabase>().savedRecipeDao() }
    single { get<FoodTrackerDatabase>().stapleDao() }
    single<PantryRepository> { RoomPantryRepository(get()) }
    single<ShoppingListRepository> { RoomShoppingListRepository(get()) }
    single<ProductNameRepository> { RoomProductNameRepository(get()) }
    single<LocalProductRepository> { RoomLocalProductRepository(get()) }
    single<CategoryPreferenceRepository> { RoomCategoryPreferenceRepository(get()) }
    single<ShoppingSectionRepository> { RoomShoppingSectionRepository(get()) }
    single<StapleRepository> { RoomStapleRepository(get()) }
    single<SettingsRepository> { AndroidSettingsRepository(androidContext()) }
    single<SavedRecipeRepository> { RoomSavedRecipeRepository(get()) }
    // Server recipes' pictures, as files beside their saved rows (out of every backup).
    single<RecipePictureStore> { AndroidRecipePictureStore(androidContext()) }
    single { com.foodtracker.android.recipe.AndroidImportPhotoStore(androidContext()) }
    single<RecipeConfigRepository> { AndroidRecipeConfigRepository(androidContext()) }
    single<OnDeviceRecipeModel> { GeminiNanoRecipeModel() }
    single { OpenFoodFactsApi(userAgent = OFF_USER_AGENT) }
    // Depends on PantryStateHolder rather than the repositories: see WidgetUpdater for why.
    single { WidgetUpdater(androidContext(), get()) }
    single {
        val database = get<FoodTrackerDatabase>()
        PantryStateHolder(
            repository = get(),
            settingsRepository = get(),
            shoppingListRepository = get(),
            productNameRepository = get(),
            localProductRepository = get(),
            categoryPreferenceRepository = get(),
            shoppingSectionRepository = get(),
            stapleRepository = get(),
            uncategorizedLabel = androidContext().getString(R.string.shopping_list_uncategorized),
            openFoodFactsApi = get(),
            databaseTransaction = { block -> database.withTransaction { block() } }
        )
    }
    // The assistant actions (appfunctions/FoodTrackerAppFunctions.kt, API 36+).
    single {
        com.foodtracker.android.appfunctions.AssistantActions(
            context = androidContext(),
            pantry = get(),
            pantryRepository = get(),
            shoppingListRepository = get(),
            stapleRepository = get()
        )
    }
    // The paid route. Release builds that can't pass App Check (forks, sideloads) get the
    // stand-ins, so the tab shows only the free routes and nothing here is ever created. Where
    // it is allowed, the one call before a purchase or a sign-in is getWelcomeOffer (how many free
    // recipes a sign-in gets), when the Recipe tab is shown: App Check only, no account, nothing
    // about the person.
    single { RecipeFirebase(androidContext()) }
    single<RecipePaidRepository> { AndroidRecipePaidRepository(androidContext()) }
    single<RecipeBackend> {
        if (recipePaidRouteBuildAllowed(androidContext())) FirebaseRecipeBackend(get(), isAvailable = true) else NotAvailableRecipeBackend
    }
    single<RecipeStore> {
        if (recipePaidRouteBuildAllowed(androidContext())) {
            emulatorRecipeStore(androidContext()) ?: PlayRecipeStore(androidContext(), get())
        } else {
            NotAvailableRecipeStore
        }
    }
    single<RecipeAccount> {
        if (recipePaidRouteBuildAllowed(androidContext())) FirebaseRecipeAccount(androidContext(), get()) else NoRecipeAccount
    }
    // The OS rating prompt (ReviewPromptRule). Play's flow only in release builds installed from
    // Play; debug builds log instead, other builds never ask.
    single<ReviewPromptStore> { AndroidReviewPromptStore(androidContext()) }
    single<StoreReviewRequester> { storeReviewRequester(androidContext()) }
    single {
        ReviewPrompter(
            store = get(),
            requester = get(),
            appVersion = BuildConfig.VERSION_NAME,
            installedAtMillis = installedAtMillis(androidContext())
        )
    }
    single {
        RecipeStateHolder(
            pantry = get<PantryStateHolder>().uiState,
            onDeviceModel = get(),
            savedRecipeRepository = get(),
            configRepository = get(),
            backend = get(),
            store = get(),
            account = get(),
            paidRepository = get(),
            appLanguage = { Locale.getDefault().toLanguageTag() },
            // Android 10's share sheet added its own Copy; below it the form keeps a Copy button.
            shareSheetCopies = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q,
            pictureStore = get(),
            importPhotos = get<com.foodtracker.android.recipe.AndroidImportPhotoStore>(),
            importTextReader = com.foodtracker.android.recipe.MlKitImportTextReader(androidContext())
        )
    }
    // Groceries (docs/design/src/pages/grocery.html). The server's catalog only where the paid
    // route is allowed, and only for a tester's existing account (the access comes from the last
    // getBalance, through the paid route); everyone else orders through store search links made on
    // the phone, with nothing called.
    single<com.foodtracker.grocery.GroceryServer> {
        if (recipePaidRouteBuildAllowed(androidContext())) com.foodtracker.android.recipe.paid.FirebaseGroceryServer(get())
        else com.foodtracker.grocery.NoGroceryServer
    }
    single<com.foodtracker.grocery.GroceryPrefs> { com.foodtracker.android.settings.AndroidGroceryPrefs(androidContext()) }
    single {
        com.foodtracker.grocery.GroceryStateHolder(
            list = com.foodtracker.grocery.PantryGroceryList(get()) { Locale.getDefault().country },
            server = get(),
            access = get<RecipeStateHolder>().uiState.map { it.paid.grocery }.distinctUntilChanged(),
            prefs = get()
        )
    }
}

/** How the app introduces itself to Open Food Facts (the lookups, and Coil's picture requests to
 *  its hosts: FoodTrackerApp.newImageLoader). */
val OFF_USER_AGENT: String = openFoodFactsUserAgent("Android", com.foodtracker.android.BuildConfig.VERSION_NAME)
