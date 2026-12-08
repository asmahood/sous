package com.asmahood.sous.data.setup

import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.data.tag.insertRecipe
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.ui.kitchen.FakeSettingsRepository
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OfflineSetupRepositoryTest {

    private lateinit var db: SousDatabase
    private val settings = FakeSettingsRepository()
    private lateinit var repository: OfflineSetupRepository

    @Before
    fun setUp() {
        db = inMemoryDatabase()
        repository = OfflineSetupRepository(settings, db.userDataDao())
    }

    @After
    fun tearDown() = db.close()

    private suspend fun seededIngredient(): Long {
        val pantry = db.categoryDao().insertAll(listOf(category("Pantry"))).single()
        return db.ingredientDao().insert(ingredient(pantry, name = "Salt", seedKey = "salt"))
    }

    private suspend fun insertItem(level: Level) {
        db.inventoryItemDao().insert(
            InventoryItemEntity(
                kind = InventoryKind.INGREDIENT,
                ingredientId = seededIngredient(),
                mealId = null,
                recipeId = null,
                name = null,
                location = Location.PANTRY,
                amount = null,
                level = level,
                useBy = null,
                useByUserSet = false,
                addedAt = Instant.EPOCH,
                openedAt = null,
                frozenAt = null,
            ),
        )
    }

    private suspend fun assertSkipsSetup() {
        assertFalse(repository.needsSetup())
        assertTrue("an install with data is marked set up", settings.settings.value.setupCompleted)
    }

    @Test
    fun `a fresh install needs setup`() = runTest {
        assertTrue(repository.needsSetup())
        assertFalse(settings.settings.value.setupCompleted)
    }

    @Test
    fun `the seeded catalog alone isn't user data`() = runTest {
        seededIngredient()

        assertTrue(repository.needsSetup())
    }

    @Test
    fun `completed setup doesn't need setup`() = runTest {
        settings.settings.value = Settings(setupCompleted = true)

        assertFalse(repository.needsSetup())
    }

    @Test
    fun `a kitchen item skips setup`() = runTest {
        insertItem(Level.FULL)

        assertSkipsSetup()
    }

    @Test
    fun `an item at Out skips setup`() = runTest {
        insertItem(Level.OUT)

        assertSkipsSetup()
    }

    @Test
    fun `inventory history skips setup`() = runTest {
        db.inventoryEventDao().insertAll(
            listOf(
                InventoryEventEntity(
                    occurredAt = Instant.EPOCH,
                    type = EventType.ADD,
                    inventoryItemId = null,
                    ingredientId = null,
                    mealId = null,
                    amountDelta = null,
                    levelAfter = null,
                    locationFrom = null,
                    locationTo = null,
                    discardReason = null,
                    wasUseSoon = false,
                    itemSnapshot = null,
                    actionId = "a",
                ),
            ),
        )

        assertSkipsSetup()
    }

    @Test
    fun `a recipe skips setup`() = runTest {
        db.insertRecipe("Dal")

        assertSkipsSetup()
    }

    @Test
    fun `a planned meal skips setup`() = runTest {
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO meal (status, portions, rating_dismissed, created_at) VALUES ('PLANNED', 2, 0, 0)",
        )

        assertSkipsSetup()
    }

    @Test
    fun `a custom ingredient skips setup`() = runTest {
        val pantry = db.categoryDao().insertAll(listOf(category("Pantry"))).single()
        db.ingredientDao().insert(ingredient(pantry, name = "Gochujang", seedKey = null))

        assertSkipsSetup()
    }

    @Test
    fun `completing setup is remembered`() = runTest {
        repository.completeSetup()

        assertTrue(settings.settings.value.setupCompleted)
        assertFalse(repository.needsSetup())
    }
}
