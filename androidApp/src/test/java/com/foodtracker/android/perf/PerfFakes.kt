package com.foodtracker.android.perf

import com.foodtracker.model.AppSettings
import com.foodtracker.model.CachedProduct
import com.foodtracker.model.CategoryPreference
import com.foodtracker.model.PantryItem
import com.foodtracker.model.ProductInfo
import com.foodtracker.model.DEFAULT_SHOPPING_SECTION
import com.foodtracker.model.DEFAULT_SHOPPING_SECTION_ID
import com.foodtracker.model.ShoppingListEntry
import com.foodtracker.model.ShoppingSection
import com.foodtracker.model.UNCATEGORIZED_ORIGIN
import com.foodtracker.repository.CategoryPreferenceRepository
import com.foodtracker.repository.LocalProductRepository
import com.foodtracker.repository.PantryRepository
import com.foodtracker.repository.ProductNameRepository
import com.foodtracker.repository.SettingsRepository
import com.foodtracker.repository.ShoppingListRepository
import com.foodtracker.repository.ShoppingSectionRepository
import com.foodtracker.repository.StapleRepository
import com.foodtracker.model.Staple
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * In-memory repository fakes for the JVM performance tests.
 *
 * These are deliberately free of I/O and of artificial delays: the point of the measurement is
 * the state holder's own filtering/sorting/derivation cost, so anything the fakes contribute
 * would be noise added equally to the "before" and "after" numbers while shrinking the relative
 * difference being measured.
 */
class FakePantryRepository(items: List<PantryItem> = emptyList()) : PantryRepository {
    val itemsFlow = MutableStateFlow(items)
    override fun getItemsFlow(): Flow<List<PantryItem>> = itemsFlow
    override suspend fun getItem(id: String): PantryItem? = itemsFlow.value.find { it.id == id }
    override suspend fun findByBarcode(barcode: String): List<PantryItem> =
        itemsFlow.value.filter { it.barcode == barcode }.sortedBy { it.expiryDate }
    override suspend fun saveItem(item: PantryItem) {
        itemsFlow.value = itemsFlow.value.filterNot { it.id == item.id } + item
    }
    override suspend fun deleteItem(id: String) {
        itemsFlow.value = itemsFlow.value.filterNot { it.id == id }
    }
    override suspend fun clearAll() {
        itemsFlow.value = emptyList()
    }
}

class FakeSettingsRepository(private var settings: AppSettings = AppSettings()) : SettingsRepository {
    var saveCount: Int = 0
        private set
    override fun getSettings(): AppSettings = settings
    override fun saveSettings(settings: AppSettings) {
        saveCount++
        this.settings = settings
    }
}

class FakeShoppingListRepository(entries: List<ShoppingListEntry> = emptyList()) : ShoppingListRepository {
    val entriesFlow = MutableStateFlow(entries)
    override fun getEntriesFlow(): Flow<List<ShoppingListEntry>> = entriesFlow
    override suspend fun findByBarcode(barcode: String): ShoppingListEntry? =
        entriesFlow.value.find { it.barcode == barcode }
    override suspend fun findByName(name: String): ShoppingListEntry? =
        entriesFlow.value.find { it.productName.equals(name, ignoreCase = true) }
    override suspend fun getMaxSortOrder(): Double? = entriesFlow.value.maxOfOrNull { it.sortOrder }
    override suspend fun addEntry(entry: ShoppingListEntry) {
        entriesFlow.value = entriesFlow.value + entry
    }
    override suspend fun updateEntry(entry: ShoppingListEntry) {
        entriesFlow.value = entriesFlow.value.map { if (it.id == entry.id) entry else it }
    }
    override suspend fun deleteEntry(id: String) {
        entriesFlow.value = entriesFlow.value.filterNot { it.id == id }
    }
    override suspend fun clearAll() {
        entriesFlow.value = emptyList()
    }
}

class FakeProductNameRepository : ProductNameRepository {
    val namesFlow = MutableStateFlow<List<String>>(emptyList())
    private val sortOrders = mutableMapOf<String, Double>()
    override fun getKnownNamesFlow(): Flow<List<String>> = namesFlow
    override suspend fun recordName(name: String) {
        if (name !in namesFlow.value) namesFlow.value = namesFlow.value + name
    }
    override suspend fun getSortOrder(name: String): Double? = sortOrders[name]
    override suspend fun recordSortOrder(name: String, sortOrder: Double) {
        sortOrders[name] = sortOrder
    }
    val sectionIds = mutableMapOf<String, String?>()
    override suspend fun getSectionId(name: String): String? = sectionIds[name.trim().lowercase()]
    override suspend fun recordSectionId(name: String, sectionId: String?) {
        sectionIds[name.trim().lowercase()] = sectionId
    }

    val lastAmounts = mutableMapOf<String, String>()
    override suspend fun getLastAmount(name: String): String? = lastAmounts[name.trim().lowercase()]
    override suspend fun recordLastAmount(name: String, amount: String) {
        if (name.isNotBlank()) lastAmounts[name.trim().lowercase()] = amount
    }

    override suspend fun clearAll() {
        namesFlow.value = emptyList()
        sortOrders.clear()
        sectionIds.clear()
        lastAmounts.clear()
    }
}

class FakeShoppingSectionRepository(
    sections: List<ShoppingSection> = emptyList(),
    /** Entries to re-home on [delete], mirroring the Room DAO's transaction. */
    private val entries: FakeShoppingListRepository? = null
) : ShoppingSectionRepository {
    val sectionsFlow = MutableStateFlow(sections)
    private fun withDefault(list: List<ShoppingSection>) =
        if (list.any { it.isDefault }) list else listOf(DEFAULT_SHOPPING_SECTION) + list
    override fun getSectionsFlow(): Flow<List<ShoppingSection>> = sectionsFlow.map(::withDefault)
    override suspend fun getAll(): List<ShoppingSection> = withDefault(sectionsFlow.value)
    override suspend fun getMaxSortOrder(): Double? =
        sectionsFlow.value.filterNot { it.isDefault }.maxOfOrNull { it.sortOrder }
    override suspend fun upsert(section: ShoppingSection) = upsertAll(listOf(section))
    override suspend fun upsertAll(sections: List<ShoppingSection>) {
        val byId = sections.associateBy { it.id }
        sectionsFlow.value = sectionsFlow.value.map { byId[it.id] ?: it } +
            sections.filter { s -> sectionsFlow.value.none { it.id == s.id } }
    }
    override suspend fun setCollapsed(id: String, collapsed: Boolean) {
        val current = withDefault(sectionsFlow.value)
        sectionsFlow.value = current.map { if (it.id == id) it.copy(collapsed = collapsed) else it }
    }
    override suspend fun delete(id: String) {
        if (id == DEFAULT_SHOPPING_SECTION_ID) return
        entries?.let { repo ->
            repo.entriesFlow.value = repo.entriesFlow.value.map {
                if (it.sectionId == id) it.copy(sectionId = null) else it
            }
        }
        sectionsFlow.value = sectionsFlow.value.filterNot { it.id == id }
    }
    override suspend fun clearAll() {
        sectionsFlow.value = sectionsFlow.value.filter { it.isDefault }
    }
}

class FakeLocalProductRepository : LocalProductRepository {
    private val products = mutableMapOf<String, ProductInfo>()
    val shelfLives = mutableMapOf<String, Int>()
    val storageLocations = mutableMapOf<String, String>()

    /** Non-suspending seeding, so a test can arrange a cached product without a coroutine. */
    fun seed(product: ProductInfo) {
        products[product.barcode] = product
    }

    /** Non-suspending seeding of a learned shelf life, for the same reason as [seed]. */
    fun recordShelfLife(barcode: String, days: Int) {
        shelfLives[barcode] = days
    }

    override suspend fun getByBarcode(barcode: String): ProductInfo? = products[barcode]
    override suspend fun saveProduct(product: ProductInfo) {
        products[product.barcode] = product
    }

    override suspend fun getShelfLifeDays(barcode: String): Int? = shelfLives[barcode]

    /** Mirrors the Room implementation's contract: only an already-cached barcode records a
     *  shelf life, so a test that skips saveProduct sees the same no-op the real DAO's
     *  targeted UPDATE performs. */
    override suspend fun recordShelfLifeDays(barcode: String, days: Int) {
        if (products.containsKey(barcode)) shelfLives[barcode] = days
    }

    override suspend fun getStorageLocation(barcode: String): String? = storageLocations[barcode]

    /** Same cached-row-only contract as [recordShelfLifeDays]. */
    override suspend fun recordStorageLocation(barcode: String, location: String) {
        if (products.containsKey(barcode)) storageLocations[barcode] = location
    }

    val lastAmounts = mutableMapOf<String, String>()
    override suspend fun getLastAmount(barcode: String): String? = lastAmounts[barcode]

    /** Same cached-row-only contract as [recordShelfLifeDays]. */
    override suspend fun recordLastAmount(barcode: String, amount: String) {
        if (products.containsKey(barcode)) lastAmounts[barcode] = amount
    }

    override suspend fun getAll(): List<CachedProduct> = products.values.map {
        CachedProduct(
            barcode = it.barcode,
            name = it.name,
            brand = it.brand,
            imageUrl = it.imageUrl,
            category = it.category,
            shelfLifeDays = shelfLives[it.barcode],
            storageLocation = storageLocations[it.barcode],
            lastAmount = lastAmounts[it.barcode]
        )
    }

    override suspend fun saveAll(products: List<CachedProduct>) {
        products.forEach { product ->
            this.products[product.barcode] = product.toProductInfo()
            product.shelfLifeDays?.let { shelfLives[product.barcode] = it }
            product.storageLocation?.let { storageLocations[product.barcode] = it }
            product.lastAmount?.let { lastAmounts[product.barcode] = it }
        }
    }

    override suspend fun clearAll() {
        products.clear()
        shelfLives.clear()
        storageLocations.clear()
        lastAmounts.clear()
    }
}

class FakeCategoryPreferenceRepository(
    preferences: List<CategoryPreference> = emptyList()
) : CategoryPreferenceRepository {
    val preferencesFlow = MutableStateFlow(preferences)
    override fun getPreferencesFlow(): Flow<List<CategoryPreference>> = preferencesFlow
    // Excludes the uncategorized sentinel, like the Room implementation does — see
    // CategoryPreferenceRepository.getMaxSortOrder.
    override suspend fun getMaxSortOrder(): Double? =
        preferencesFlow.value.filterNot { it.originName == UNCATEGORIZED_ORIGIN }
            .maxOfOrNull { it.sortOrder }
    override suspend fun registerIfAbsent(originName: String, sortOrder: Double, displayName: String) {
        if (preferencesFlow.value.none { it.originName == originName }) {
            preferencesFlow.value = preferencesFlow.value +
                CategoryPreference(originName, displayName, sortOrder)
        }
    }
    override suspend fun updateEntry(preference: CategoryPreference) = updateEntries(listOf(preference))

    override suspend fun updateEntries(preferences: List<CategoryPreference>) {
        if (preferences.isEmpty()) return
        val updates = preferences.associateBy { it.originName }
        preferencesFlow.value = preferencesFlow.value.map { updates[it.originName] ?: it }
    }

    override suspend fun upsertAll(preferences: List<CategoryPreference>) {
        if (preferences.isEmpty()) return
        val updates = preferences.associateBy { it.originName }
        val existing = preferencesFlow.value.map { updates[it.originName] ?: it }
        val existingOrigins = preferencesFlow.value.mapTo(HashSet()) { it.originName }
        preferencesFlow.value = existing + preferences.filterNot { it.originName in existingOrigins }
    }

    override suspend fun clearAll() {
        preferencesFlow.value = emptyList()
    }
}

/** The staples' table in memory. */
class FakeStapleRepository(staples: List<Staple> = emptyList()) : StapleRepository {
    val staplesFlow = MutableStateFlow(staples)
    override fun getStaplesFlow(): Flow<List<Staple>> = staplesFlow
    override suspend fun getAll(): List<Staple> = staplesFlow.value
    override suspend fun upsert(staple: Staple) = upsertAll(listOf(staple))
    override suspend fun upsertAll(staples: List<Staple>) {
        val ids = staples.mapTo(HashSet()) { it.id }
        staplesFlow.value = staplesFlow.value.filterNot { it.id in ids } + staples
    }
    override suspend fun delete(id: String) {
        staplesFlow.value = staplesFlow.value.filterNot { it.id == id }
    }
    override suspend fun clearAll() {
        staplesFlow.value = emptyList()
    }
}
