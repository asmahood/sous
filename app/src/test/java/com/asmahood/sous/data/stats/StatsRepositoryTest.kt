package com.asmahood.sous.data.stats

import app.cash.turbine.test
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.RecipeCuisineEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.inventory.AddQuantity
import com.asmahood.sous.data.inventory.AdjustResult
import com.asmahood.sous.data.inventory.InventoryAdd
import com.asmahood.sous.data.inventory.InventoryFixture
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.data.inventory.outcome
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.stats.StatsPeriod
import com.asmahood.sous.engine.stats.WastedIngredient
import com.asmahood.sous.testing.SousTestRunner
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Waste and variety stats read from a real database. Today is Wednesday 2 December 2026, in UTC. */
@RunWith(SousTestRunner::class)
class StatsRepositoryTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = InventoryFixture(testDispatcher = dispatcher)
    private val repository = OfflineStatsRepository(f.db, Clock.fixed(f.now, ZoneOffset.UTC), DayTicker { flowOf(f.today) })
    private val inventory get() = f.repository
    private val defaultLocale = Locale.getDefault()

    @Before
    fun setUp() = runTest(dispatcher) { f.seed() }

    @After
    fun tearDown() {
        Locale.setDefault(defaultLocale)
        f.db.close()
    }

    private fun AdjustResult.action() = checkNotNull((this as AdjustResult.Updated).actionId)

    private suspend fun add(ingredientId: Long, location: Location, amount: Double, unit: String = "g") =
        inventory.addItem(InventoryAdd(ingredientId, location, AddQuantity.Exact(amount, unit))).outcome().itemId

    /** Writes a DISCARD of an ingredient batch at noon on [date], with or without its snapshot. */
    private suspend fun discardOn(date: LocalDate, ingredientId: Long = f.garlic, itemId: Long = 900, snapshot: Boolean = true) {
        val item = InventoryItem(
            id = itemId,
            kind = InventoryKind.INGREDIENT,
            ingredientId = ingredientId,
            location = Location.PANTRY,
            amount = 1.0,
            useBy = null,
            addedAt = f.now,
        )
        f.db.inventoryEventDao().insertAll(
            listOf(
                InventoryEventEntity(
                    occurredAt = date.atTime(12, 0).toInstant(ZoneOffset.UTC),
                    type = EventType.DISCARD,
                    inventoryItemId = itemId,
                    ingredientId = ingredientId,
                    mealId = null,
                    amountDelta = -1.0,
                    levelAfter = null,
                    locationFrom = null,
                    locationTo = null,
                    discardReason = DiscardReason.EXPIRED,
                    wasUseSoon = false,
                    itemSnapshot = if (snapshot) item else null,
                    actionId = "action-$itemId-$date",
                ),
            ),
        )
    }

    @Test
    fun `throw-outs and uses become waste and saved counts`() = runTest(dispatcher) {
        val garlic = add(f.garlic, Location.PANTRY, 1.0, "bulb")
        inventory.throwOut(garlic, DiscardReason.SPOILED)
        val chili = f.leftover("Chili", portions = 2.0)
        inventory.throwOut(chili, DiscardReason.OTHER)
        // Fridge chicken keeps 2 days, so it's use soon; two uses on one day are one save.
        val chicken = add(f.chicken, Location.FRIDGE, 500.0)
        inventory.useSome(chicken, 100.0, "g")
        inventory.useSome(chicken, 100.0, "g")

        val summary = repository.wasteStats(StatsPeriod.MONTH).first()

        assertEquals(1, summary.current.items)
        assertEquals(2.0, summary.current.leftoverPortions, 0.0)
        assertEquals(1, summary.current.saved)
        assertEquals(
            listOf(WastedIngredient(f.garlic, "Garlic", discards = 1, reasons = mapOf(DiscardReason.SPOILED to 1))),
            summary.mostWasted,
        )
    }

    @Test
    fun `the previous month's same days are compared and older events are not read`() = runTest(dispatcher) {
        discardOn(LocalDate.of(2026, 11, 2), itemId = 1)
        discardOn(LocalDate.of(2026, 10, 31), itemId = 2)

        val summary = repository.wasteStats(StatsPeriod.MONTH).first()

        assertEquals(0, summary.current.items)
        assertEquals(1, summary.previous.items)
        val read = f.db.statsDao()
            .observeWasteEvents(Instant.parse("2026-11-01T00:00:00Z"), listOf(EventType.DISCARD))
            .first()
        assertEquals(listOf(1L), read.map { it.inventoryItemId })
    }

    @Test
    fun `an event without an item snapshot is left out`() = runTest(dispatcher) {
        discardOn(f.today, itemId = 1, snapshot = false)
        discardOn(f.today, itemId = 2)

        assertEquals(1, repository.wasteStats(StatsPeriod.MONTH).first().current.items)
    }

    @Test
    fun `an undone throw-out drops out of the stats`() = runTest(dispatcher) {
        val garlic = add(f.garlic, Location.PANTRY, 1.0, "bulb")

        repository.wasteStats(StatsPeriod.WEEK).test {
            assertEquals(0, awaitItem().current.items)
            val action = inventory.throwOut(garlic, DiscardReason.EXPIRED).action()
            assertEquals(1, awaitItem().current.items)

            assertEquals(UndoResult.Undone, inventory.undo(action))

            assertEquals(0, awaitItem().current.items)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a Sunday-first locale starts the week on Sunday`() = runTest(dispatcher) {
        Locale.setDefault(Locale.CANADA)
        discardOn(LocalDate.of(2026, 11, 29), itemId = 1) // Sunday
        discardOn(LocalDate.of(2026, 11, 22), itemId = 2) // the Sunday before

        val summary = repository.wasteStats(StatsPeriod.WEEK).first()

        assertEquals(LocalDate.of(2026, 11, 29), summary.current.span.start)
        assertEquals(1, summary.current.items)
        assertEquals(LocalDate.of(2026, 11, 22), summary.previous.span.start)
        assertEquals(1, summary.previous.items)
    }

    @Test
    fun `a Monday-first locale starts the week on Monday`() = runTest(dispatcher) {
        Locale.setDefault(Locale.UK)
        discardOn(LocalDate.of(2026, 11, 29), itemId = 1) // Sunday
        discardOn(LocalDate.of(2026, 11, 22), itemId = 2) // the Sunday before

        val summary = repository.wasteStats(StatsPeriod.WEEK).first()

        assertEquals(LocalDate.of(2026, 11, 30), summary.current.span.start)
        assertEquals(0, summary.current.items)
        assertEquals(LocalDate.of(2026, 11, 23), summary.previous.span.start)
        assertEquals(0, summary.previous.items)
    }

    private suspend fun recipe(name: String, protein: Protein?, vararg cuisines: String): Long {
        val id = f.db.recipeDao().insert(
            RecipeEntity(
                name = name,
                type = RecipeType.MAIN,
                servings = 2,
                prepMinutes = null,
                cookMinutes = null,
                photoPath = null,
                mainProtein = protein,
                leftoversKeepDays = null,
                freezesWell = false,
                seasoning = Seasoning.NONE,
                marinateMinHours = null,
                marinateMaxHours = null,
                source = RecipeSource.MANUAL,
                sourceUrl = null,
                createdAt = f.now,
                updatedAt = f.now,
            ),
        )
        val cuisineDao = f.db.cuisineDao()
        val cuisineIds = cuisines.map { cuisineDao.insert(CuisineEntity(name = it, isSeeded = false)) }
        cuisineDao.insertRecipeLinks(cuisineIds.map { RecipeCuisineEntity(recipeId = id, cuisineId = it) })
        return id
    }

    /** A meal with one dish per (recipe id, name, role); cooked now unless [cooked] is false. */
    private suspend fun meal(cooked: Boolean, vararg dishes: Triple<Long, String, DishRole>): MealEntity {
        val cookDao = f.db.cookDao()
        val meal = MealEntity(
            status = if (cooked) MealStatus.COOKED else MealStatus.PLANNED,
            portions = 2,
            leftoverPortions = null,
            cookedAt = if (cooked) f.now else null,
            ratingDismissed = false,
            createdAt = f.now,
        )
        val id = cookDao.insertMeal(meal)
        cookDao.insertDishes(
            dishes.map { (recipeId, name, role) ->
                MealDishEntity(mealId = id, recipeId = recipeId, recipeName = name, role = role, rating = null, ratedAt = null)
            },
        )
        return meal.copy(id = id)
    }

    @Test
    fun `a cooked meal's recipes, cuisines and protein appear until the cook is undone`() = runTest(dispatcher) {
        val curry = recipe("Chicken curry", Protein.CHICKEN, "Indian", "Thai")
        val rice = recipe("Rice", null)
        val rub = recipe("BBQ rub", null, "American")
        val stew = recipe("Beef stew", Protein.BEEF, "French")
        val cooked = meal(
            cooked = true,
            Triple(curry, "Chicken curry", DishRole.MAIN),
            Triple(rice, "Rice", DishRole.SIDE),
            Triple(rub, "BBQ rub", DishRole.SEASONING),
        )
        meal(cooked = false, Triple(stew, "Beef stew", DishRole.MAIN))

        repository.varietyStats().test {
            val current = awaitItem().current
            assertEquals(listOf("Chicken curry", "Rice"), current.recipes)
            assertEquals(listOf("Indian", "Thai"), current.cuisines)
            assertEquals(listOf(Protein.CHICKEN), current.proteins)

            // Undoing a cook puts the meal back to planned.
            f.db.cookDao().updateMeal(cooked.copy(status = MealStatus.PLANNED, cookedAt = null))

            val undone = awaitItem().current
            assertTrue(undone.recipes.isEmpty())
            assertTrue(undone.cuisines.isEmpty())
            assertTrue(undone.proteins.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }
}
