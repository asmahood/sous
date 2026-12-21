package com.asmahood.sous.data.cook

import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.data.kitchen.KitchenEngine
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.engine.cook.CookDeductionPlanner
import com.asmahood.sous.engine.cook.CookDish
import com.asmahood.sous.engine.cook.CookEdits
import com.asmahood.sous.engine.cook.DeductionPlan
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.testing.SousTestRunner
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Marking a meal cooked over a real database, from plans the real deduction planner makes. */
@RunWith(SousTestRunner::class)
class MarkCookedTest {

    /** 12:00 UTC: before the default lunch/dinner cut-off (dinner 18:00 minus 3 h). */
    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(Instant.parse("2026-12-02T12:00:00Z"), dispatcher)
    private val repository by lazy { OfflineCookRepository(f.db, f.clock, f.settings, f.inventory.repository) }
    private val inv get() = f.inventory
    private val cookDao get() = f.db.cookDao()

    /** Seeded: chicken 600 g (fridge, +10 d), garlic 1 bulb (pantry, +30 d), salt Full. */
    private var chickenBatch = 0L
    private var garlicBatch = 0L
    private var saltItem = 0L

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        val items = f.db.inventoryItemDao()
        chickenBatch = items.getForIngredient(inv.chicken).single().id
        garlicBatch = items.getForIngredient(inv.garlic).single().id
        saltItem = items.getForIngredient(inv.salt).single().id
    }

    @After
    fun tearDown() = f.close()

    private suspend fun plan(vararg dishes: CookDish, mealId: Long? = null, edits: CookEdits = CookEdits.NONE): DeductionPlan {
        val snapshot = KitchenEngine.snapshot(f.db.kitchenStateDao().load(f.today), f.settings.settings.value, f.clock.now, ZoneOffset.UTC)
        return CookDeductionPlanner.plan(snapshot, dishes.toList(), mealId, edits = edits)
    }

    private suspend fun cook(request: MarkCooked): MarkCookedResult.Cooked = repository.markCooked(request) as MarkCookedResult.Cooked

    private suspend fun item(id: Long): InventoryItemEntity? = inv.item(id)

    private fun rowCount(table: String) = inv.count(table)

    // ---- Meal, dishes and slot ----

    @Test
    fun `an unplanned cook saves a cooked meal with its dishes and today's slot`() = runTest(dispatcher) {
        val plan = plan(CookDish(f.garlicChicken, 2), CookDish(f.garlicBread, 2))

        val result = cook(MarkCooked(plan, portions = 2, leftovers = Leftovers(portions = 1)))

        val meal = checkNotNull(cookDao.getMeal(result.mealId))
        assertEquals(MealStatus.COOKED, meal.status)
        assertEquals(2, meal.portions)
        assertEquals(1, meal.leftoverPortions)
        assertEquals(f.clock.now, meal.cookedAt)
        val dishes = cookDao.getDishes(result.mealId)
        assertEquals(listOf(f.garlicChicken, f.garlicBread), dishes.map { it.recipeId })
        assertEquals(listOf("Garlic chicken", "Garlic bread"), dishes.map { it.recipeName })
        assertEquals(listOf(DishRole.MAIN, DishRole.SIDE), dishes.map { it.role })
        // 12:00 is before 15:00 (dinner 18:00 minus 3 h): lunch.
        val slot = checkNotNull(cookDao.getSlot(f.today, MealType.LUNCH))
        assertEquals(SlotKind.COOK, slot.kind)
        assertEquals(result.mealId, slot.mealId)
        assertEquals(2, slot.portions)
    }

    /** A glaze of 50 g chicken (a stand-in ingredient with exact stock) per 2 servings. */
    private suspend fun glaze(): Long {
        val id = f.recipe("Honey butter glaze", RecipeType.GLAZE)
        f.lines(id, KitchenFixture.Line(inv.chicken, 50.0, "g"))
        return id
    }

    @Test
    fun `an unplanned cook saves a side's glaze for the side, deducts it and pairs it with the side`() = runTest(dispatcher) {
        val glaze = glaze()
        val plan = plan(CookDish(f.garlicChicken, 2), CookDish(f.garlicBread, 2), CookDish(glaze, 2))

        val result = cook(MarkCooked(plan, portions = 2, sideSeasonings = listOf(f.garlicBread to glaze)))

        val dishes = cookDao.getDishes(result.mealId).sortedBy { it.id }
        assertEquals(listOf(f.garlicChicken, f.garlicBread, glaze), dishes.map { it.recipeId })
        assertEquals(listOf(DishRole.MAIN, DishRole.SIDE, DishRole.SEASONING), dishes.map { it.role })
        assertEquals(listOf(null, null, dishes[1].id), dishes.map { it.forDishId })
        // 500 g for the chicken and 50 g for the glaze.
        assertEquals(50.0, item(chickenBatch)?.amount)
        val snapshot = f.awaitState { state -> state.snapshot.meals.any { it.id == result.mealId } }.snapshot
        assertEquals(glaze, snapshot.pairingsOf(f.garlicBread).single().seasoningId)
        assertNull(snapshot.pairingsOf(f.garlicChicken).single().seasoningId)
        assertEquals(listOf(f.garlicBread), snapshot.pairingsWith(glaze).map { it.baseId })
    }

    @Test
    fun `the same rub on an unplanned cook's main and side is saved once for each`() = runTest(dispatcher) {
        val plan = plan(CookDish(f.garlicChicken, 2), CookDish(f.garlicBread, 2), CookDish(f.cajunRub, 2), CookDish(f.cajunRub, 2))

        val result = cook(MarkCooked(plan, portions = 2, sideSeasonings = listOf(f.garlicBread to f.cajunRub)))

        val dishes = cookDao.getDishes(result.mealId).sortedBy { it.id }
        val bread = dishes.single { it.role == DishRole.SIDE }
        assertEquals(listOf(null, bread.id), dishes.filter { it.role == DishRole.SEASONING }.map { it.forDishId })
        val snapshot = f.awaitState { state -> state.snapshot.meals.any { it.id == result.mealId } }.snapshot
        assertEquals(f.cajunRub, snapshot.pairingsOf(f.garlicChicken).single().seasoningId)
        assertEquals(f.cajunRub, snapshot.pairingsOf(f.garlicBread).single().seasoningId)
        assertEquals(setOf(f.garlicChicken, f.garlicBread), snapshot.pairingsWith(f.cajunRub).map { it.baseId }.toSet())
    }

    @Test
    fun `an unplanned cook's seasoning paired with no side cooked goes with the main`() = runTest(dispatcher) {
        val glaze = glaze()
        val plan = plan(CookDish(f.garlicChicken, 2), CookDish(glaze, 2))

        val result = cook(MarkCooked(plan, portions = 2, sideSeasonings = listOf(f.garlicBread to glaze)))

        assertEquals(listOf(null, null), cookDao.getDishes(result.mealId).map { it.forDishId })
    }

    @Test
    fun `an unplanned cook from 3 hours before dinner time fills dinner, and a given meal type wins`() = runTest(dispatcher) {
        f.clock.now = Instant.parse("2026-12-02T15:00:00Z")
        val dinner = cook(MarkCooked(plan(CookDish(f.garlicBread, 2)), portions = 2))
        assertEquals(dinner.mealId, cookDao.getSlot(f.today, MealType.DINNER)?.mealId)

        f.clock.now = Instant.parse("2026-12-02T19:00:00Z")
        val lunch = cook(MarkCooked(plan(CookDish(f.garlicBread, 2)), portions = 2, mealType = MealType.LUNCH))
        assertEquals(lunch.mealId, cookDao.getSlot(f.today, MealType.LUNCH)?.mealId)
    }

    @Test
    fun `a taken slot saves nothing`() = runTest(dispatcher) {
        val planned = f.meals.plannedMeal(f.chickenStew, "Chicken stew", f.today)
        val plan = plan(CookDish(f.garlicChicken, 2))
        val meals = rowCount("meal")

        val result = repository.markCooked(MarkCooked(plan, portions = 2, mealType = MealType.DINNER, leftovers = Leftovers(1)))

        assertEquals(MarkCookedResult.SlotTaken(f.today, MealType.DINNER, SlotKind.COOK, planned), result)
        assertEquals(meals, rowCount("meal"))
        assertEquals(0, rowCount("inventory_event"))
        assertEquals(600.0, item(chickenBatch)?.amount)
        assertEquals(0, rowCount("inventory_item WHERE kind = 'LEFTOVER'"))
    }

    @Test
    fun `a planned meal becomes cooked and keeps its dishes and slot`() = runTest(dispatcher) {
        val mealId = f.meals.plannedMeal(f.garlicChicken, "Garlic chicken", f.today.plusDays(1))
        val plan = plan(CookDish(f.garlicChicken, 3), mealId = mealId)

        val result = cook(MarkCooked(plan, portions = 3, leftovers = Leftovers(portions = 1)))

        assertEquals(mealId, result.mealId)
        val meal = checkNotNull(cookDao.getMeal(mealId))
        assertEquals(MealStatus.COOKED, meal.status)
        assertEquals(3, meal.portions)
        assertEquals(1, meal.leftoverPortions)
        assertEquals(f.clock.now, meal.cookedAt)
        assertEquals(1, cookDao.getDishes(mealId).size)
        assertEquals(mealId, cookDao.getSlot(f.today.plusDays(1), MealType.DINNER)?.mealId)
        assertNull(cookDao.getSlot(f.today, MealType.LUNCH))
        assertEquals(1, rowCount("meal"))
    }

    @Test
    fun `a missed planned meal, its day passed, is planned from the snapshot and cooked late in its slot`() = runTest(dispatcher) {
        val mealId = f.meals.plannedMeal(f.garlicChicken, "Garlic chicken", f.today.minusDays(1))
        val snapshot = KitchenEngine.snapshot(f.db.kitchenStateDao().load(f.today), f.settings.settings.value, f.clock.now, ZoneOffset.UTC)
        val plan = CookDeductionPlanner.planMeal(snapshot, mealId)

        val result = cook(MarkCooked(plan, portions = 2))

        assertEquals(mealId, result.mealId)
        assertEquals(MealStatus.COOKED, checkNotNull(cookDao.getMeal(mealId)).status)
        assertEquals(mealId, cookDao.getSlot(f.today.minusDays(1), MealType.DINNER)?.mealId)
        assertEquals(1, rowCount("meal"))
    }

    @Test
    fun `a missing or already cooked planned meal saves nothing`() = runTest(dispatcher) {
        val mealId = f.meals.plannedMeal(f.garlicChicken, "Garlic chicken", f.today)
        val plan = plan(CookDish(f.garlicChicken, 2), mealId = mealId)
        cook(MarkCooked(plan, portions = 2))

        assertEquals(MarkCookedResult.AlreadyCooked, repository.markCooked(MarkCooked(plan, portions = 2)))
        assertEquals(MarkCookedResult.MealNotFound, repository.markCooked(MarkCooked(plan.copy(mealId = 9_999), portions = 2)))
    }

    // ---- Deductions ----

    @Test
    fun `deductions leave batches at their amount after with COOK events`() = runTest(dispatcher) {
        // Garlic chicken: chicken 500 of 600 g; garlic 2 cloves = 0.2 of 1 bulb.
        val plan = plan(CookDish(f.garlicChicken, 2))

        val result = cook(MarkCooked(plan, portions = 2))

        assertEquals(100.0, item(chickenBatch)!!.amount!!, 1e-9)
        assertEquals(0.8, item(garlicBatch)!!.amount!!, 1e-9)
        val events = inv.actionEvents(result.actionId)
        assertEquals(listOf(EventType.COOK, EventType.COOK), events.map { it.type })
        val chicken = events.first { it.inventoryItemId == chickenBatch }
        assertEquals(-500.0, chicken.amountDelta!!, 1e-9)
        assertEquals(600.0, chicken.itemSnapshot?.amount)
        assertEquals(result.mealId, chicken.mealId)
        assertFalse(chicken.wasUseSoon)
    }

    @Test
    fun `a used-up batch is removed, a shortfall never goes negative, and use-soon is recorded`() = runTest(dispatcher) {
        // Chicken 300 g due tomorrow (in the 2-day use-soon window); the recipe wants 500 g.
        f.db.inventoryItemDao().update(item(chickenBatch)!!.copy(amount = 300.0, useBy = f.today.plusDays(1)))
        val plan = plan(CookDish(f.garlicChicken, 2))

        val result = cook(MarkCooked(plan, portions = 2))

        assertNull(item(chickenBatch))
        val event = inv.actionEvents(result.actionId).first { it.inventoryItemId == chickenBatch }
        assertEquals(-300.0, event.amountDelta!!, 1e-9)
        assertTrue(event.wasUseSoon)
    }

    @Test
    fun `a partly used after-opening batch is marked opened and moved, with an OPEN event`() = runTest(dispatcher) {
        // Chicken stew: chicken 300 g, 2 canned tomatoes, salsa 100 ml.
        val tomatoes = f.batch(inv.cannedTomatoes, 3.0, useBy = f.today.plusDays(700), location = Location.PANTRY)
        val salsa = f.batch(inv.salsa, 500.0, useBy = f.today.plusDays(300), location = Location.PANTRY)
        val plan = plan(CookDish(f.chickenStew, 2))

        val result = cook(MarkCooked(plan, portions = 2))

        val openedTomatoes = item(tomatoes)!!
        assertEquals(1.0, openedTomatoes.amount!!, 1e-9)
        assertEquals(f.clock.now, openedTomatoes.openedAt)
        assertEquals(f.today.plusDays(5), openedTomatoes.useBy)
        assertEquals(Location.FRIDGE, openedTomatoes.location)
        assertEquals(f.today.plusDays(14), item(salsa)!!.useBy)
        val tomatoEvents = inv.actionEvents(result.actionId).filter { it.inventoryItemId == tomatoes }
        assertEquals(listOf(EventType.COOK, EventType.OPEN), tomatoEvents.map { it.type })
        assertEquals(3.0, tomatoEvents[0].itemSnapshot?.amount)
        assertEquals(1.0, tomatoEvents[1].itemSnapshot?.amount)
        assertEquals(Location.PANTRY, tomatoEvents[1].locationFrom)
        assertEquals(Location.FRIDGE, tomatoEvents[1].locationTo)
        // Chicken isn't an after-opening ingredient: no OPEN event.
        assertEquals(1, inv.actionEvents(result.actionId).count { it.inventoryItemId == chickenBatch })
    }

    @Test
    fun `edited amounts and unused optional lines are honoured`() = runTest(dispatcher) {
        f.db.openHelper.writableDatabase.execSQL(
            "UPDATE recipe_ingredient SET optional = 1 WHERE recipe_id = ? AND ingredient_id = ?",
            arrayOf<Any>(f.garlicChicken, inv.garlic),
        )
        val plan = plan(CookDish(f.garlicChicken, 2), edits = CookEdits(amounts = mapOf(f.garlicChickenChickenLine to 450.0)))

        cook(MarkCooked(plan, portions = 2))

        assertEquals(150.0, item(chickenBatch)!!.amount!!, 1e-9)
        assertEquals(1.0, item(garlicBatch)!!.amount!!, 1e-9)
    }

    @Test
    fun `a changed staple level is saved with a COOK event, an unchanged one writes nothing`() = runTest(dispatcher) {
        val plan = plan(CookDish(f.garlicChicken, 2))
        assertEquals(listOf(saltItem), plan.staples.flatMap { s -> s.batches.map { it.id } })

        val unchanged = cook(MarkCooked(plan, portions = 2, stapleLevels = mapOf(saltItem to Level.FULL)))
        assertTrue(inv.actionEvents(unchanged.actionId).none { it.inventoryItemId == saltItem })

        val result = cook(MarkCooked(plan(CookDish(f.garlicBread, 2)), portions = 2, mealType = MealType.DINNER, stapleLevels = mapOf(saltItem to Level.LOW)))
        assertEquals(Level.LOW, item(saltItem)?.level)
        val event = inv.actionEvents(result.actionId).single { it.inventoryItemId == saltItem }
        assertEquals(EventType.COOK, event.type)
        assertEquals(Level.LOW, event.levelAfter)
        assertEquals(Level.FULL, event.itemSnapshot?.level)
        assertNull(event.amountDelta)
    }

    @Test
    fun `a batch changed or removed since planning makes the plan stale and saves nothing`() = runTest(dispatcher) {
        val plan = plan(CookDish(f.garlicChicken, 2))
        inv.repository.useSome(chickenBatch, 50.0, "g")
        val events = rowCount("inventory_event")

        assertEquals(MarkCookedResult.Stale, repository.markCooked(MarkCooked(plan, portions = 2)))
        assertEquals(0, rowCount("meal"))
        assertEquals(events, rowCount("inventory_event"))
        assertEquals(550.0, item(chickenBatch)?.amount)

        val fresh = plan(CookDish(f.garlicChicken, 2))
        inv.repository.setLevel(saltItem, Level.LOW)
        assertEquals(MarkCookedResult.Stale, repository.markCooked(MarkCooked(fresh, portions = 2, stapleLevels = mapOf(saltItem to Level.OUT))))
    }

    // ---- Leftovers and made-ahead ----

    @Test
    fun `leftovers go to the fridge for the lowest keep days, and part to the freezer`() = runTest(dispatcher) {
        val sql = f.db.openHelper.writableDatabase
        sql.execSQL("UPDATE recipe SET leftovers_keep_days = 4 WHERE id = ?", arrayOf<Any>(f.garlicChicken))
        sql.execSQL("UPDATE recipe SET leftovers_keep_days = 2 WHERE id = ?", arrayOf<Any>(f.garlicBread))
        val plan = plan(CookDish(f.garlicBread, 4), CookDish(f.garlicChicken, 4))

        val result = cook(MarkCooked(plan, portions = 4, leftovers = Leftovers(portions = 3, toFreezer = 1)))

        val (fridge, freezer) = result.leftoverItemIds.map { checkNotNull(item(it)) }
        assertEquals(InventoryKind.LEFTOVER, fridge.kind)
        assertEquals("Garlic chicken & Garlic bread", fridge.name)
        assertEquals(result.mealId, fridge.mealId)
        assertEquals(Location.FRIDGE, fridge.location)
        assertEquals(2.0, fridge.amount)
        assertEquals(f.today.plusDays(2), fridge.useBy)
        assertNull(fridge.frozenAt)
        assertEquals(Location.FREEZER, freezer.location)
        assertEquals(1.0, freezer.amount)
        assertEquals(f.today.plusDays(RecipeDefaults.LEFTOVERS_FREEZER_DAYS.toLong()), freezer.useBy)
        assertEquals(f.clock.now, freezer.frozenAt)
        val adds = inv.actionEvents(result.actionId).filter { it.type == EventType.ADD }
        assertEquals(result.leftoverItemIds, adds.map { it.inventoryItemId })
        assertEquals(listOf(2.0, 1.0), adds.map { it.amountDelta })
        assertTrue(adds.all { it.itemSnapshot == null && it.mealId == result.mealId })
    }

    @Test
    fun `leftovers keep the default days when no recipe sets them, and all can go to the freezer`() = runTest(dispatcher) {
        val fridgeOnly = cook(MarkCooked(plan(CookDish(f.garlicBread, 2)), portions = 2, leftovers = Leftovers(1)))
        assertEquals(
            f.today.plusDays(RecipeDefaults.LEFTOVERS_KEEP_DAYS.toLong()),
            item(fridgeOnly.leftoverItemIds.single())?.useBy,
        )

        val frozen = cook(
            MarkCooked(plan(CookDish(f.garlicBread, 2)), portions = 2, mealType = MealType.DINNER, leftovers = Leftovers(2, toFreezer = 2)),
        )
        assertEquals(Location.FREEZER, item(frozen.leftoverItemIds.single())?.location)
    }

    @Test
    fun `a rub cooked on its own is a full prepared item in the pantry with no slot`() = runTest(dispatcher) {
        val result = cook(MarkCooked(plan(CookDish(f.cajunRub, 2)), portions = 2))

        val rub = checkNotNull(item(result.preparedItemIds.single()))
        assertEquals(InventoryKind.PREPARED, rub.kind)
        assertEquals(f.cajunRub, rub.recipeId)
        assertEquals("Cajun rub", rub.name)
        assertEquals(Level.FULL, rub.level)
        assertEquals(Location.PANTRY, rub.location)
        assertEquals(f.today.plusDays(RecipeDefaults.RUB_KEEP_DAYS.toLong()), rub.useBy)
        assertEquals(0, rowCount("plan_slot"))
        assertEquals(MealStatus.COOKED, cookDao.getMeal(result.mealId)?.status)
        assertEquals(listOf(DishRole.SEASONING), cookDao.getDishes(result.mealId).map { it.role })
        val add = inv.actionEvents(result.actionId).single { it.inventoryItemId == rub.id }
        assertEquals(EventType.ADD, add.type)
        assertEquals(Level.FULL, add.levelAfter)
    }

    @Test
    fun `a marinade cooked on its own goes in the fridge, and a rub with a main adds nothing`() = runTest(dispatcher) {
        val marinade = f.recipe("Lemon marinade", RecipeType.MARINADE)
        val made = cook(MarkCooked(plan(CookDish(marinade, 2)), portions = 2))
        val item = checkNotNull(item(made.preparedItemIds.single()))
        assertEquals(Location.FRIDGE, item.location)
        assertEquals(f.today.plusDays(RecipeDefaults.MARINADE_KEEP_DAYS.toLong()), item.useBy)

        val withMain = cook(MarkCooked(plan(CookDish(f.garlicChicken, 2), CookDish(f.cajunRub, 2)), portions = 2))
        assertTrue(withMain.preparedItemIds.isEmpty())
        assertNotNull(cookDao.getSlot(f.today, MealType.LUNCH))
    }

    @Test
    fun `a glaze or dressing cooked on its own is a seasoning dish and a batch in the fridge (#364)`() = runTest(dispatcher) {
        for ((type, days) in listOf(RecipeType.GLAZE to RecipeDefaults.GLAZE_KEEP_DAYS, RecipeType.DRESSING to RecipeDefaults.DRESSING_KEEP_DAYS)) {
            val recipe = f.recipe("A ${type.name.lowercase()}", type)
            val made = cook(MarkCooked(plan(CookDish(recipe, 2)), portions = 2))
            val item = checkNotNull(item(made.preparedItemIds.single()))
            assertEquals(type.name, Location.FRIDGE, item.location)
            assertEquals(type.name, f.today.plusDays(days.toLong()), item.useBy)
            assertEquals(listOf(DishRole.SEASONING), cookDao.getDishes(made.mealId).map { it.role })
        }
    }

    @Test
    fun `a made-ahead batch standing in for the rub takes its level, and undo puts it back`() = runTest(dispatcher) {
        val jar = cook(MarkCooked(plan(CookDish(f.cajunRub, 2)), portions = 2)).preparedItemIds.single()
        val plan = plan(CookDish(f.garlicChicken, 2), CookDish(f.cajunRub, 2))
        assertEquals(listOf(jar), plan.madeAhead.map { it.batch.id })
        assertNull(plan.madeAhead.single().defaultLevel)

        val result = cook(MarkCooked(plan, portions = 2, stapleLevels = mapOf(jar to Level.OUT)))
        assertEquals(Level.OUT, item(jar)?.level)
        val event = inv.actionEvents(result.actionId).single { it.inventoryItemId == jar }
        assertEquals(EventType.COOK, event.type)
        assertEquals(Level.OUT, event.levelAfter)
        assertEquals(Level.FULL, event.itemSnapshot?.level)

        assertEquals(UndoResult.Undone, repository.undoCook(result))
        assertEquals(Level.FULL, item(jar)?.level)
    }

    @Test
    fun `a made-ahead batch changed since planning makes the plan stale`() = runTest(dispatcher) {
        val jar = cook(MarkCooked(plan(CookDish(f.cajunRub, 2)), portions = 2)).preparedItemIds.single()
        val plan = plan(CookDish(f.garlicChicken, 2), CookDish(f.cajunRub, 2))
        inv.repository.setLevel(jar, Level.LOW)

        assertEquals(MarkCookedResult.Stale, repository.markCooked(MarkCooked(plan, portions = 2, stapleLevels = mapOf(jar to Level.OUT))))
        assertEquals(Level.LOW, item(jar)?.level)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a level for an item that is neither a staple nor a made-ahead batch is refused`(): Unit = runTest(dispatcher) {
        repository.markCooked(MarkCooked(plan(CookDish(f.garlicChicken, 2)), portions = 2, stapleLevels = mapOf(chickenBatch to Level.OUT)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `leftovers from a rub alone are refused`(): Unit = runTest(dispatcher) {
        repository.markCooked(MarkCooked(plan(CookDish(f.cajunRub, 2)), portions = 2, leftovers = Leftovers(1)))
    }

    // ---- Undo ----

    @Test
    fun `every inventory change shares one action id that undo reverts exactly`() = runTest(dispatcher) {
        val tomatoes = f.batch(inv.cannedTomatoes, 3.0, useBy = f.today.plusDays(700), location = Location.PANTRY)
        f.batch(inv.salsa, 100.0, useBy = f.today.plusDays(300), location = Location.PANTRY)
        val before = f.db.kitchenStateDao().load(f.today).inventory
        val plan = plan(CookDish(f.chickenStew, 2), CookDish(f.garlicBread, 2))

        val result = cook(
            MarkCooked(plan, portions = 2, stapleLevels = mapOf(saltItem to Level.OUT), leftovers = Leftovers(2, toFreezer = 1)),
        )

        assertEquals(1.0, item(tomatoes)?.amount)
        val actions = f.db.openHelper.readableDatabase.query("SELECT DISTINCT action_id FROM inventory_event").use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }
        assertEquals(listOf(result.actionId), actions)
        assertEquals(UndoResult.Undone, inv.repository.undo(result.actionId))
        assertEquals(before, f.db.kitchenStateDao().load(f.today).inventory)
    }
}
