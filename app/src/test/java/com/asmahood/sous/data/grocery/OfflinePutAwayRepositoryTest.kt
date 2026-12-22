package com.asmahood.sous.data.grocery

import com.asmahood.sous.data.catalog.assertThrowsIllegalArgument
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.engine.grocery.GroceryList
import com.asmahood.sous.engine.grocery.GroceryListItem
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.shelflife.UseByEstimate
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.testing.SousTestRunner
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Put away over a real database, grocery list and inventory repository. Runs on the test
 * dispatcher, so list waits are virtual time.
 */
@RunWith(SousTestRunner::class)
class OfflinePutAwayRepositoryTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(testDispatcher = dispatcher)
    private val db = f.db
    private val dao = db.groceryDao()
    private val grocery = OfflineGroceryRepository(db, f.clock, f.repository, f.settings, f.scope, f.dispatcher)
    private val repository = OfflinePutAwayRepository(db, f.clock, grocery, f.inventory.repository)
    private val i get() = f.inventory
    private val today get() = f.today
    private val tomorrow get() = f.today.plusDays(1)

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        // The shared fixture keeps 1 of every exact ingredient stocked; here only planned meals count.
        db.runInTransaction { db.openHelper.writableDatabase.execSQL("UPDATE ingredient SET keep_stocked_min = NULL") }
    }

    @After
    fun tearDown() = f.close()

    private suspend fun awaitList(predicate: (GroceryList) -> Boolean = { true }): GroceryList =
        grocery.list.filterNotNull().first(predicate)

    private fun GroceryList.toBuyIds(): Set<Long> =
        groups.flatMap { it.items }.filterIsInstance<GroceryListItem.IngredientItem>().map { it.ingredient.id }.toSet()

    private fun GroceryList.inCartIds(): Set<Long> =
        inCart.filterIsInstance<GroceryListItem.IngredientItem>().map { it.ingredient.id }.toSet()

    private fun PutAwayDraft.row(ingredientId: Long): PutAwayRow.IngredientRow =
        ingredientRows.single { it.ingredient.id == ingredientId }

    /** Chicken stew tomorrow at 4 portions: short 4 canned tomatoes and 200 ml salsa. */
    private fun planStew(): Long = f.meal(f.chickenStew, MealStatus.PLANNED, tomorrow)

    /** Garlic chicken in [days] at 4 portions: short 400 g of chicken (600 g in stock, 1000 g needed). */
    private fun planGarlicChicken(days: Long): Long = f.meal(f.garlicChicken, MealStatus.PLANNED, today.plusDays(days))

    /**
     * The stew's tomatoes ticked with 3 cans bought, its salsa ticked with nothing entered, olive
     * oil (level) and paper towels ticked, and foil left unticked. Returns the foil's id.
     */
    private suspend fun fillCart(): Long {
        planStew()
        awaitList { it.toBuyIds().containsAll(setOf(i.cannedTomatoes, i.salsa)) }
        grocery.tickIngredient(i.cannedTomatoes, amountBought = 3.0, unit = "can")
        grocery.tickIngredient(i.salsa)
        grocery.tickManualItem(grocery.addIngredientItem(i.oil, note = "extra virgin"))
        grocery.tickManualItem(grocery.addTextItem("Paper towels"), amountBought = 2.0, unit = "roll")
        val foil = grocery.addTextItem("Foil")
        awaitList { it.inCart.size == 4 }
        return foil
    }

    // ---- Defaults (AC2, AC4) ----

    @Test
    fun `rows default to the amount bought, else the amount needed, at the usual location`() = runTest(dispatcher) {
        fillCart()
        val draft = repository.prepare()

        assertEquals(today, draft.today)
        val tomatoes = draft.row(i.cannedTomatoes)
        // Bought in cans, its each unit: read as a plain count.
        assertEquals(PutAwayQuantity.Amount(3.0, UnitConverter.PLAIN_COUNT_UNIT), tomatoes.quantity)
        assertEquals(Location.PANTRY, tomatoes.location)
        assertEquals(today.plusDays(730), tomatoes.useBy)
        assertFalse(tomatoes.offList)

        val salsa = draft.row(i.salsa)
        assertEquals(PutAwayQuantity.Amount(200.0, "ml"), salsa.quantity)
        assertEquals(today.plusDays(365), salsa.useBy)

        val oil = draft.row(i.oil)
        assertEquals(PutAwayQuantity.Full, oil.quantity)
        assertFalse(oil.needsAmount)

        val towels = draft.rows.filterIsInstance<PutAwayRow.TextRow>().single()
        assertEquals("Paper towels", towels.text)
        assertEquals(2.0, towels.amount)
        assertEquals("roll", towels.unit)

        // The unticked foil isn't put away.
        assertEquals(4, draft.rows.size)
        assertEquals(draft.rows.size, draft.rows.map { it.key }.toSet().size)
    }

    @Test
    fun `amounts that don't combine are a row each, and a row with no amount needs one`() = runTest(dispatcher) {
        planGarlicChicken(days = 1)
        grocery.addIngredientItem(i.chicken, amount = 1.0, unit = "tray")
        grocery.tickIngredient(i.chicken)
        grocery.tickManualItem(grocery.addIngredientItem(i.garlic))
        awaitList { it.inCartIds() == setOf(i.chicken, i.garlic) }

        val draft = repository.prepare()
        val chicken = draft.ingredientRows.filter { it.ingredient.id == i.chicken }.map { it.quantity }
        assertEquals(listOf(PutAwayQuantity.Amount(400.0, "g"), PutAwayQuantity.Amount(1.0, "tray")), chicken)
        assertTrue(draft.row(i.garlic).needsAmount)
    }

    // ---- Freezer suggestion and thaw flag (AC3) ----

    @Test
    fun `a meal after the fridge use-by suggests the freezer, and freezing flags a thaw the day before`() = runTest(dispatcher) {
        val meal = planGarlicChicken(days = 6)
        grocery.tickIngredient(i.chicken, amountBought = 500.0, unit = "g")
        awaitList { i.chicken in it.inCartIds() }

        val draft = repository.prepare()
        val fridge = draft.row(i.chicken)
        assertEquals(Location.FRIDGE, fridge.location)
        assertEquals(today.plusDays(2), fridge.useBy)
        val suggestion = fridge.freezerSuggestion!!
        assertEquals(today.plusDays(2), suggestion.fridgeUseBy)
        assertEquals(meal, suggestion.meal.mealId)
        assertEquals(today.plusDays(6), suggestion.meal.date)
        assertNull(fridge.thawOn)

        val frozen = draft.setLocation(fridge.key, Location.FREEZER).row(i.chicken)
        assertEquals(today.plusDays(270), frozen.useBy)
        assertNull(frozen.freezerSuggestion)
        assertEquals(today.plusDays(5), frozen.thawOn)

        // A later fridge use-by set by the user covers the meal.
        assertNull(draft.setUseBy(fridge.key, today.plusDays(6)).row(i.chicken).freezerSuggestion)

        // Confirm returns the flag with the saved batch.
        val done = repository.confirm(draft.setLocation(fridge.key, Location.FREEZER)) as PutAwayResult.Done
        val reminder = done.thawReminders.single()
        assertEquals(i.chicken, reminder.ingredientId)
        assertEquals(today.plusDays(5), reminder.thawOn)
        assertEquals(Location.FREEZER, i.item(reminder.itemId)!!.location)
    }

    @Test
    fun `no freezer suggestion when the meal is within the fridge use-by`() = runTest(dispatcher) {
        planGarlicChicken(days = 2)
        grocery.tickIngredient(i.chicken)
        awaitList { i.chicken in it.inCartIds() }

        val row = repository.prepare().row(i.chicken)
        assertNull(row.freezerSuggestion)
        assertEquals(today.plusDays(1), repository.prepare().setLocation(row.key, Location.FREEZER).row(i.chicken).thawOn)
    }

    // ---- Edits ----

    @Test
    fun `edits change the amount, location and use-by`() = runTest(dispatcher) {
        fillCart()
        val draft = repository.prepare()
        val key = draft.row(i.cannedTomatoes).key

        val amount = draft.setAmount(key, 6.0, " can ").row(i.cannedTomatoes)
        assertEquals(PutAwayQuantity.Amount(6.0, "can"), amount.quantity)

        val override = today.plusDays(10)
        val set = draft.setUseBy(key, override)
        assertEquals(override, set.row(i.cannedTomatoes).useBy)
        assertEquals(today.plusDays(730), set.setUseBy(key, null).row(i.cannedTomatoes).useBy)

        // Not a fridge item: no estimate there, so it needs a use-by; moving drops the user's date.
        val fridge = set.setLocation(key, Location.FRIDGE).row(i.cannedTomatoes)
        assertNull(fridge.useByOverride)
        assertNull(fridge.useBy)
        assertTrue(fridge.needsUseBy)
        assertEquals(UseByEstimate.NotUsuallyStoredHere(Location.FRIDGE), fridge.estimate)
        assertFalse(set.setLocation(key, Location.FRIDGE).setUseBy(key, override).row(i.cannedTomatoes).needsUseBy)

        // Setting the same location keeps the user's date.
        assertEquals(override, set.setLocation(key, Location.PANTRY).row(i.cannedTomatoes).useBy)

        // Edits never touch other rows.
        assertEquals(draft.row(i.salsa), set.setLocation(key, Location.FRIDGE).row(i.salsa))
    }

    @Test
    fun `invalid edits are rejected`() = runTest(dispatcher) {
        fillCart()
        val draft = repository.prepare()
        val tomatoes = draft.row(i.cannedTomatoes).key
        val oil = draft.row(i.oil).key
        val towels = draft.rows.filterIsInstance<PutAwayRow.TextRow>().single().key
        val rejected: List<() -> Unit> = listOf(
            { draft.setAmount(tomatoes, 0.0, null) },
            { draft.setAmount(tomatoes, Double.NaN, null) },
            { draft.setAmount(oil, 1.0, null) },
            { draft.setAmount(towels, 1.0, null) },
            { draft.setLocation(towels, Location.FRIDGE) },
            { draft.setUseBy(99, today) },
            { draft.remove(tomatoes) },
            { draft.remove(towels) },
        )
        for (call in rejected) assertThrows(IllegalArgumentException::class.java) { call() }
    }

    // ---- Off-list items (AC5) ----

    @Test
    fun `an item bought off the list is added as a row, can be removed, and is put away`() = runTest(dispatcher) {
        planGarlicChicken(days = 6)
        awaitList { i.chicken in it.toBuyIds() }
        val draft = repository.prepare()
        assertTrue(draft.rows.isEmpty())

        val withChicken = repository.addOffList(draft, i.chicken, amount = 800.0, unit = "g")!!
        val chicken = withChicken.row(i.chicken)
        assertTrue(chicken.offList)
        assertEquals(PutAwayQuantity.Amount(800.0, "g"), chicken.quantity)
        assertEquals(Location.FRIDGE, chicken.location)
        // Its planned meal still drives the suggestion.
        assertEquals(today.plusDays(6), chicken.freezerSuggestion!!.meal.date)

        val withOil = repository.addOffList(withChicken, i.oil)!!
        assertEquals(PutAwayQuantity.Full, withOil.row(i.oil).quantity)
        assertEquals(2, withOil.rows.map { it.key }.toSet().size)
        assertEquals(withChicken, withOil.remove(withOil.row(i.oil).key))

        assertNull(repository.addOffList(draft, 9_999))
        assertThrowsIllegalArgument { repository.addOffList(draft, i.chicken, amount = -1.0) }

        // Frozen, it keeps until the meal, so the list's chicken is covered.
        val done = repository.confirm(withChicken.setLocation(chicken.key, Location.FREEZER)) as PutAwayResult.Done
        assertTrue(i.items(i.chicken).any { it.amount == 800.0 && it.location == Location.FREEZER })
        assertEquals(today.plusDays(5), done.thawReminders.single().thawOn)
        awaitList { i.chicken !in it.toBuyIds() }
    }

    @Test
    fun `an always-on-hand item is cleared from the list but never put in the kitchen`() = runTest(dispatcher) {
        db.runInTransaction {
            db.openHelper.writableDatabase.execSQL("UPDATE ingredient SET tracking_mode = 'ALWAYS_ON_HAND' WHERE id = ${i.salsa}")
        }
        val salsaBatches = i.items(i.salsa).size
        grocery.tickManualItem(grocery.addIngredientItem(i.salsa))
        awaitList { i.salsa in it.inCartIds() }

        val draft = repository.prepare()
        assertTrue(draft.rows.isEmpty())
        assertEquals(draft, repository.addOffList(draft, i.salsa, amount = 500.0, unit = "ml"))

        repository.confirm(draft)
        assertEquals(salsaBatches, i.items(i.salsa).size)
        awaitList { it.inCart.isEmpty() && i.salsa !in it.toBuyIds() }
    }

    // ---- Confirm (AC6, AC7) ----

    @Test
    fun `confirm adds every row as one action, clears what was bought, and leaves the rest`() = runTest(dispatcher) {
        val foil = fillCart()
        val oilBefore = f.level(i.oil, Level.LOW)
        val tomatoBatches = i.items(i.cannedTomatoes).size

        val done = repository.confirm(repository.prepare()) as PutAwayResult.Done
        val actionId = done.receipt.actionId!!

        val events = i.actionEvents(actionId)
        assertEquals(3, events.size)
        assertTrue(events.all { it.type == EventType.ADD })

        val tomatoes = i.items(i.cannedTomatoes)
        assertEquals(tomatoBatches + 1, tomatoes.size)
        assertTrue(tomatoes.any { it.amount == 3.0 && it.location == Location.PANTRY && it.useBy == today.plusDays(730) })
        assertTrue(i.items(i.salsa).any { it.amount == 200.0 })
        // A level item at that location is updated to Full, not doubled.
        assertEquals(Level.FULL, i.item(oilBefore)!!.level)
        assertEquals(1, i.items(i.oil).size)

        val overlays = dao.loadOverlays()
        assertTrue(overlays.cartEntries.isEmpty())
        assertEquals(listOf(foil), overlays.manualItems.map { it.id })

        // 4 cans needed and 3 bought: the tomatoes stay on the list; the salsa is covered.
        awaitList { it.inCart.isEmpty() && it.toBuyIds() == setOf(i.cannedTomatoes) }
    }

    @Test
    fun `items ticked after the draft was made stay in the cart`() = runTest(dispatcher) {
        val foil = fillCart()
        val draft = repository.prepare()
        grocery.tickManualItem(foil)

        repository.confirm(draft) as PutAwayResult.Done
        val overlays = dao.loadOverlays()
        assertEquals(listOf(foil), overlays.manualItems.map { it.id })
        assertEquals(listOf(foil), overlays.cartEntries.map { it.manualItemId })
    }

    @Test
    fun `a row with a problem saves nothing`() = runTest(dispatcher) {
        fillCart()
        val draft = repository.prepare()
        val salsa = draft.row(i.salsa).key
        val tomatoes = draft.row(i.cannedTomatoes).key
        val before = dao.loadOverlays()
        val itemsBefore = listOf(i.cannedTomatoes, i.salsa, i.oil).flatMap { id -> i.items(id) }

        val conversion = repository.confirm(draft.setAmount(salsa, 1.0, "jar")) as PutAwayResult.Invalid
        assertEquals(mapOf(salsa to PutAwayProblem.NeedsConversion("jar", BaseUnit.MILLILITRE)), conversion.problems)

        val useBy = repository.confirm(draft.setLocation(tomatoes, Location.FRIDGE)) as PutAwayResult.Invalid
        assertEquals(mapOf(tomatoes to PutAwayProblem.NeedsUseBy(Location.FRIDGE)), useBy.problems)

        val withGarlic = repository.addOffList(draft.setLocation(tomatoes, Location.FRIDGE), i.garlic)!!
        val noAmount = repository.confirm(withGarlic) as PutAwayResult.Invalid
        assertEquals(
            mapOf(withGarlic.row(i.garlic).key to PutAwayProblem.NeedsAmount, tomatoes to PutAwayProblem.NeedsUseBy(Location.FRIDGE)),
            noAmount.problems,
        )

        assertEquals(before, dao.loadOverlays())
        assertEquals(itemsBefore, listOf(i.cannedTomatoes, i.salsa, i.oil).flatMap { id -> i.items(id) })
    }

    @Test
    fun `text items alone are cleared without an inventory action`() = runTest(dispatcher) {
        grocery.tickManualItem(grocery.addTextItem("Paper towels"))
        awaitList { it.inCart.size == 1 }

        val done = repository.confirm(repository.prepare()) as PutAwayResult.Done
        assertNull(done.receipt.actionId)
        assertTrue(done.thawReminders.isEmpty())
        assertTrue(dao.loadOverlays().manualItems.isEmpty())

        assertEquals(UndoResult.Undone, repository.undo(done.receipt))
        val restored = dao.loadOverlays()
        assertEquals(listOf("Paper towels"), restored.manualItems.map { it.text })
        assertEquals(1, restored.cartEntries.size)
        assertEquals(UndoResult.NotFound, repository.undo(done.receipt))
        assertEquals(1, dao.loadOverlays().manualItems.size)
    }

    // ---- Undo ----

    @Test
    fun `undo takes the batches back out and puts the cart back`() = runTest(dispatcher) {
        fillCart()
        val oil = f.level(i.oil, Level.LOW)
        val before = dao.loadOverlays()
        val tomatoesBefore = i.items(i.cannedTomatoes)

        val done = repository.confirm(repository.prepare()) as PutAwayResult.Done
        assertEquals(UndoResult.Undone, repository.undo(done.receipt))

        assertEquals(before, dao.loadOverlays())
        assertEquals(tomatoesBefore, i.items(i.cannedTomatoes))
        assertEquals(Level.LOW, i.item(oil)!!.level)
        assertTrue(i.actionEvents(done.receipt.actionId!!).isEmpty())
        awaitList { it.inCart.size == 4 }

        assertEquals(UndoResult.NotFound, repository.undo(done.receipt))
        assertEquals(before, dao.loadOverlays())
    }

    @Test
    fun `undo after a later change to a put-away batch changes nothing`() = runTest(dispatcher) {
        fillCart()
        val done = repository.confirm(repository.prepare()) as PutAwayResult.Done
        val salsa = i.items(i.salsa).single { it.amount == 200.0 }
        f.inventory.repository.useSome(salsa.id, 50.0, "ml")

        assertEquals(UndoResult.Superseded, repository.undo(done.receipt))
        assertTrue(dao.loadOverlays().cartEntries.isEmpty())
        assertEquals(150.0, i.item(salsa.id)!!.amount)
    }
}
