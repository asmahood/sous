package com.asmahood.sous.data.grocery

import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.entity.GroceryCartEntryEntity
import com.asmahood.sous.data.db.entity.GroceryDismissalEntity
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.engine.grocery.GroceryList
import com.asmahood.sous.engine.grocery.GroceryListItem
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The grocery list over a real database and kitchen state: overlay writes,
 * live updates and stale cleanup. Runs on real dispatchers, so waits are
 * wall-clock with timeouts.
 */
@RunWith(RobolectricTestRunner::class)
class OfflineGroceryRepositoryTest {

    private val f = KitchenFixture()
    private val db = f.db
    private val dao = db.groceryDao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val repository = OfflineGroceryRepository(db, f.clock, f.repository, f.settings, scope, Dispatchers.Default)
    private val i get() = f.inventory
    private val tomorrow get() = f.today.plusDays(1)

    /** The fixture's only category until a test adds more. */
    private var produce = 0L

    @Before
    fun setUp() = runBlocking {
        f.seed()
        // The shared fixture keeps 1 of every exact ingredient stocked; here only planned meals count.
        db.runInTransaction { db.openHelper.writableDatabase.execSQL("UPDATE ingredient SET keep_stocked_min = NULL") }
        produce = db.openHelper.readableDatabase.query("SELECT id FROM category").use { it.moveToFirst(); it.getLong(0) }
    }

    @After
    fun tearDown() {
        scope.cancel()
        f.close()
    }

    private suspend fun awaitList(timeout: Duration = 5.seconds, predicate: (GroceryList) -> Boolean = { true }): GroceryList =
        withTimeout(timeout) { repository.list.filterNotNull().first(predicate) }

    private fun GroceryList.toBuy(): List<GroceryListItem> = groups.flatMap { it.items }

    private fun GroceryList.row(ingredientId: Long): GroceryListItem.IngredientItem? =
        (toBuy() + inCart).filterIsInstance<GroceryListItem.IngredientItem>().firstOrNull { it.ingredient.id == ingredientId }

    private fun GroceryList.toBuyIds(): Set<Long> =
        toBuy().filterIsInstance<GroceryListItem.IngredientItem>().map { it.ingredient.id }.toSet()

    private fun GroceryList.inCartIds(): Set<Long> =
        inCart.filterIsInstance<GroceryListItem.IngredientItem>().map { it.ingredient.id }.toSet()

    private fun GroceryList.texts(): List<GroceryListItem.TextItem> = (toBuy() + inCart).filterIsInstance<GroceryListItem.TextItem>()

    /**
     * Chicken stew tomorrow, at the fixture's 4 portions (twice the recipe): short 4 canned
     * tomatoes and 200 ml salsa; the 600 g of chicken it needs is in stock.
     */
    private fun planStew(): Long = f.meal(f.chickenStew, MealStatus.PLANNED, tomorrow)

    // ---- Live list ----

    @Test
    fun `planning a meal and adding stock update the list without a refresh`() = runBlocking {
        assertTrue(awaitList().toBuy().isEmpty())

        planStew()
        val planned = awaitList { it.toBuyIds() == setOf(i.cannedTomatoes, i.salsa) }
        assertEquals(200.0, planned.row(i.salsa)!!.auto!!.amount!!, 1e-9)
        assertEquals(listOf(tomorrow), planned.row(i.salsa)!!.auto!!.sources.map { it.date })

        f.batch(i.salsa, 500.0, useBy = f.today.plusDays(30))
        awaitList { it.toBuyIds() == setOf(i.cannedTomatoes) }
        Unit
    }

    // ---- Manual items ----

    @Test
    fun `manual items are added, edited and removed`() = runBlocking {
        val towels = repository.addTextItem("  Paper towels ", amount = 2.0, unit = "roll", note = "  ")
        val oil = repository.addIngredientItem(i.oil, note = " extra virgin ")

        val added = awaitList { it.texts().isNotEmpty() && it.row(i.oil) != null }
        val text = added.texts().single().manualItem
        assertEquals("Paper towels", text.text)
        assertNull(text.note)
        assertEquals(listOf("2 roll"), added.texts().single().amounts.map { it.display })
        assertEquals("extra virgin", added.row(i.oil)!!.manualItems.single { it.id == oil }.note)

        repository.updateManualItem(towels, amount = 6.0, unit = "roll", note = "big pack", text = "Kitchen roll")
        val edited = awaitList { it.texts().single().manualItem.text == "Kitchen roll" }
        assertEquals(6.0, edited.texts().single().manualItem.amount)
        assertEquals("big pack", edited.texts().single().manualItem.note)

        repository.updateManualItem(oil, amount = 500.0, unit = "ml", note = null)
        awaitList { it.row(i.oil)!!.manualItems.single().amount == 500.0 }

        repository.removeManualItem(towels)
        repository.removeManualItem(oil)
        awaitList { it.texts().isEmpty() && it.row(i.oil) == null }
        Unit
    }

    @Test
    fun `invalid manual items are rejected`() = runBlocking {
        val oil = repository.addIngredientItem(i.oil)
        val rejected: List<suspend () -> Unit> = listOf(
            { repository.addTextItem("   ") },
            { repository.addTextItem("Foil", amount = 0.0) },
            { repository.addIngredientItem(i.oil, amount = -1.0) },
            { repository.addIngredientItem(i.oil, amount = Double.NaN) },
            { repository.updateManualItem(oil, amount = null, unit = null, note = null, text = "Olive oil") },
            { repository.tickIngredient(i.oil, amountBought = Double.POSITIVE_INFINITY) },
        )
        for (call in rejected) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { call() } }
        }
        // Updating an item that's gone does nothing.
        repository.updateManualItem(9_999, amount = 1.0, unit = null, note = null)
        assertEquals(1, dao.loadOverlays().manualItems.size)
    }

    // ---- Cart ----

    @Test
    fun `ticking moves a row to the cart, ticking again updates the amount, unticking brings it back`() = runBlocking {
        planStew()
        awaitList { i.cannedTomatoes in it.toBuyIds() }

        val entry = repository.tickIngredient(i.cannedTomatoes, amountBought = 2.0, unit = "can")
        val ticked = awaitList { i.cannedTomatoes in it.inCartIds() }
        assertEquals(setOf(i.salsa), ticked.toBuyIds())
        val tickedAt = dao.loadOverlays().cartEntries.single().tickedAt

        f.clock.now = f.clock.now.plusSeconds(60)
        assertEquals(entry, repository.tickIngredient(i.cannedTomatoes, amountBought = 3.0, unit = "can"))
        val retick = awaitList { it.row(i.cannedTomatoes)!!.cartEntries.single().amountBought == 3.0 }
        assertEquals(tickedAt, retick.row(i.cannedTomatoes)!!.cartEntries.single().tickedAt)
        assertEquals(1, dao.loadOverlays().cartEntries.size)

        repository.untickIngredient(i.cannedTomatoes)
        awaitList { it.inCart.isEmpty() && i.cannedTomatoes in it.toBuyIds() }
        Unit
    }

    @Test
    fun `an ingredient's row ticked through its manual item is unticked as a whole`() = runBlocking {
        val oil = repository.addIngredientItem(i.oil, amount = 1.0, unit = "bottle")
        repository.tickManualItem(oil)
        repository.tickIngredient(i.oil)
        awaitList { i.oil in it.inCartIds() }

        repository.untickIngredient(i.oil)
        awaitList { i.oil in it.toBuyIds() && it.inCart.isEmpty() }
        assertTrue(dao.loadOverlays().cartEntries.isEmpty())
    }

    @Test
    fun `a text item is ticked and unticked, and removing it removes its tick`() = runBlocking {
        val towels = repository.addTextItem("Paper towels")
        repository.tickManualItem(towels, amountBought = 4.0)
        val ticked = awaitList { it.inCart.isNotEmpty() }
        assertEquals(listOf("4"), ticked.inCart.single().bought.map { it.display })

        repository.untickManualItem(towels)
        awaitList { it.inCart.isEmpty() && it.texts().isNotEmpty() }

        repository.tickManualItem(towels)
        awaitList { it.inCart.isNotEmpty() }
        repository.removeManualItem(towels)
        awaitList { it.inCart.isEmpty() && it.texts().isEmpty() }
        assertTrue(dao.loadOverlays().cartEntries.isEmpty())
    }

    // ---- Dismissals ----

    @Test
    fun `a dismissed item stays hidden while its need shrinks and returns, cleared, when it grows`() = runBlocking {
        planStew()
        val salsa = awaitList { i.salsa in it.toBuyIds() }.row(i.salsa)!!.auto!!

        repository.dismiss(salsa)
        awaitList { i.salsa !in it.toBuyIds() }
        assertEquals(200.0, dao.loadOverlays().dismissals.single().dismissedShortfall!!, 1e-9)

        // 40 ml in stock: 160 ml short, less than dismissed.
        f.batch(i.salsa, 40.0, useBy = f.today.plusDays(30))
        f.awaitState { it.snapshot.batchesOf(i.salsa).isNotEmpty() }
        delay(500)
        assertTrue(i.salsa !in repository.list.value!!.toBuyIds())
        assertEquals(1, dao.loadOverlays().dismissals.size)

        // Big feast needs 100 ml more: 260 ml short, more than dismissed.
        f.meal(f.bigFeast, MealStatus.PLANNED, tomorrow.plusDays(1))
        val back = awaitList { i.salsa in it.toBuyIds() }
        assertEquals(260.0, back.row(i.salsa)!!.auto!!.amount!!, 1e-9)
        withTimeout(5.seconds) { while (dao.loadOverlays().dismissals.isNotEmpty()) delay(20) }
        delay(500)
        assertTrue(dao.loadOverlays().dismissals.isEmpty())
        assertTrue(i.salsa in repository.list.value!!.toBuyIds())
    }

    @Test
    fun `undo shows a dismissed item again`() = runBlocking {
        planStew()
        val tomatoes = awaitList { i.cannedTomatoes in it.toBuyIds() }.row(i.cannedTomatoes)!!.auto!!

        repository.dismiss(tomatoes)
        awaitList { i.cannedTomatoes !in it.toBuyIds() }
        repository.undoDismiss(i.cannedTomatoes)
        awaitList { i.cannedTomatoes in it.toBuyIds() }
        Unit
    }

    @Test
    fun `a staple dismissed at Low comes back when it runs Out`() = runBlocking {
        val oilItem = f.level(i.oil, Level.LOW)
        val oil = awaitList { i.oil in it.toBuyIds() }.row(i.oil)!!.auto!!
        assertEquals(Level.LOW, oil.stapleLevel)

        repository.dismiss(oil)
        awaitList { i.oil !in it.toBuyIds() }
        val dismissal = dao.loadOverlays().dismissals.single()
        assertEquals(Level.LOW, dismissal.dismissedLevel)
        assertNull(dismissal.dismissedShortfall)

        val item = db.inventoryItemDao().getById(oilItem)!!
        db.inventoryItemDao().update(item.copy(level = Level.OUT))
        awaitList { i.oil in it.toBuyIds() }
        withTimeout(5.seconds) { while (dao.loadOverlays().dismissals.isNotEmpty()) delay(20) }
    }

    @Test
    fun `a dismissal whose item is gone is cleared`() = runBlocking {
        planStew()
        val tomatoes = awaitList { i.cannedTomatoes in it.toBuyIds() }.row(i.cannedTomatoes)!!.auto!!
        repository.dismiss(tomatoes)
        awaitList { i.cannedTomatoes !in it.toBuyIds() }

        f.batch(i.cannedTomatoes, 5.0, useBy = f.today.plusDays(300), location = Location.PANTRY)
        withTimeout(5.seconds) { while (dao.loadOverlays().dismissals.isNotEmpty()) delay(20) }
    }

    @Test
    fun `a stale check never removes a newer dismissal`() = runBlocking {
        val first = f.clock.now
        dao.upsertDismissal(GroceryDismissalEntity(i.salsa, dismissedShortfall = 10.0, dismissedLevel = null, dismissedAt = first))
        dao.upsertDismissal(
            GroceryDismissalEntity(i.salsa, dismissedShortfall = 20.0, dismissedLevel = null, dismissedAt = first.plusSeconds(5)),
        )

        dao.deleteDismissalIfUnchanged(i.salsa, first)

        assertEquals(20.0, dao.loadOverlays().dismissals.single().dismissedShortfall)
    }

    // ---- Stale cart entries ----

    @Test
    fun `a cart entry for an ingredient that no longer exists is cleared, and the list settles`() = runBlocking {
        val sql = db.openHelper.writableDatabase
        sql.execSQL("PRAGMA foreign_keys = OFF")
        db.runInTransaction {
            sql.execSQL("INSERT INTO grocery_cart_entry (ingredient_id, ticked_at) VALUES (9999, 0)")
        }
        sql.execSQL("PRAGMA foreign_keys = ON")
        val valid = repository.tickIngredient(i.oil)

        val seen = mutableListOf<GroceryList>()
        val collector = launch(Dispatchers.Default) { repository.list.filterNotNull().collect { synchronized(seen) { seen += it } } }
        withTimeout(5.seconds) { while (dao.loadOverlays().cartEntries.size != 1) delay(20) }
        assertEquals(valid, dao.loadOverlays().cartEntries.single().id)
        awaitList { it.staleCartEntryIds.isEmpty() }
        delay(500)
        val settled = synchronized(seen) { seen.size }
        delay(500)
        assertEquals(settled, synchronized(seen) { seen.size })
        collector.cancel()
    }

    @Test
    fun `orphan cleanup keeps entries whose ingredient or text item exists`() = runBlocking {
        val towels = repository.addTextItem("Paper towels")
        val oil = repository.addIngredientItem(i.oil)
        val ids = listOf(
            dao.insertCartEntry(GroceryCartEntryEntity(ingredientId = i.salsa, manualItemId = null, amountBought = null, unit = null, tickedAt = f.clock.now)),
            dao.insertCartEntry(GroceryCartEntryEntity(ingredientId = null, manualItemId = towels, amountBought = null, unit = null, tickedAt = f.clock.now)),
            dao.insertCartEntry(GroceryCartEntryEntity(ingredientId = null, manualItemId = oil, amountBought = null, unit = null, tickedAt = f.clock.now)),
        )

        dao.deleteOrphanedCartEntries(ids)

        assertEquals(ids, dao.loadOverlays().cartEntries.map { it.id })
    }

    // ---- Category order ----

    @Test
    fun `groups follow the saved category order, new categories go last, and reset restores the catalog order`() = runBlocking {
        val pantry = db.categoryDao().insertAll(listOf(category("Pantry", sortOrder = 2))).single()
        db.openHelper.writableDatabase.let { sql ->
            db.runInTransaction { sql.execSQL("UPDATE ingredient SET category_id = $pantry WHERE id = ${i.cannedTomatoes}") }
        }
        planStew()
        awaitList { list -> list.groups.map { it.category?.id } == listOf(produce, pantry) }

        repository.setCategoryOrder(listOf(pantry, produce))
        awaitList { list -> list.groups.map { it.category?.id } == listOf(pantry, produce) }
        assertEquals(listOf(pantry, produce), repository.observeCategoryOrder().first().map { it.id })

        val frozen = db.categoryDao().insertAll(listOf(category("Frozen", sortOrder = 0))).single()
        withTimeout(5.seconds) {
            repository.observeCategoryOrder().first { order -> order.map { it.id } == listOf(pantry, produce, frozen) }
        }

        repository.resetCategoryOrder()
        withTimeout(5.seconds) {
            repository.observeCategoryOrder().first { order -> order.map { it.id } == listOf(frozen, produce, pantry) }
        }
        awaitList { list -> list.groups.map { it.category?.id } == listOf(produce, pantry) }
        Unit
    }

    // ---- Buy the original instead ----

    @Test
    fun `buy-original choices are stored, removed, and go with their meal`() = runBlocking {
        val meal = planStew()

        repository.setBuyOriginal(meal, i.salsa, buyOriginal = true)
        repository.setBuyOriginal(meal, i.salsa, buyOriginal = true)
        assertEquals(listOf(meal to i.salsa), dao.loadOverlays().buyOriginal.map { it.mealId to it.ingredientId })
        // With no substitute covering salsa it changes nothing on the list.
        assertEquals(setOf(i.cannedTomatoes, i.salsa), awaitList { it.toBuy().isNotEmpty() }.toBuyIds())

        repository.setBuyOriginal(meal, i.salsa, buyOriginal = false)
        assertTrue(dao.loadOverlays().buyOriginal.isEmpty())

        repository.setBuyOriginal(meal, i.cannedTomatoes, buyOriginal = true)
        db.runInTransaction { db.openHelper.writableDatabase.execSQL("DELETE FROM meal WHERE id = $meal") }
        assertTrue(dao.loadOverlays().buyOriginal.isEmpty())
    }

    // ---- Substitute covers ----

    /** Salsa can be swapped 1:1 for soy sauce, which is stocked (a level above Out). */
    private suspend fun stockSoySauceForSalsa(hidden: Boolean = false): Long {
        f.level(i.soySauce, Level.FULL)
        return f.substitution(i.salsa, 1.0, "ml", KitchenFixture.Line(i.soySauce, 1.0, "ml"), hidden = hidden)
    }

    @Test
    fun `adding a substitute in stock drops the covered need off the list without a refresh`() = runBlocking {
        f.level(i.soySauce, Level.FULL)
        val meal = planStew()
        awaitList { it.toBuyIds() == setOf(i.cannedTomatoes, i.salsa) }

        f.substitution(i.salsa, 1.0, "ml", KitchenFixture.Line(i.soySauce, 1.0, "ml"))
        val covered = awaitList { it.toBuyIds() == setOf(i.cannedTomatoes) }
        val substitution = covered.substitutions.single()
        assertEquals(meal, substitution.mealId)
        assertEquals(i.salsa, substitution.ingredient.id)
        assertEquals(listOf(i.soySauce), substitution.substitutes.map { it.id })
    }

    @Test
    fun `a hidden substitution covers nothing`() = runBlocking {
        stockSoySauceForSalsa(hidden = true)
        planStew()

        val list = awaitList { it.toBuy().isNotEmpty() }
        assertEquals(setOf(i.cannedTomatoes, i.salsa), list.toBuyIds())
        assertTrue(list.substitutions.isEmpty())
    }

    @Test
    fun `buying the original puts a covered need back on the list, and undoing it covers it again`() = runBlocking {
        stockSoySauceForSalsa()
        val meal = planStew()
        awaitList { it.toBuyIds() == setOf(i.cannedTomatoes) }

        repository.setBuyOriginal(meal, i.salsa, buyOriginal = true)
        val bought = awaitList { it.toBuyIds() == setOf(i.cannedTomatoes, i.salsa) }
        assertEquals(200.0, bought.row(i.salsa)!!.auto!!.amount!!, 1e-9)

        repository.setBuyOriginal(meal, i.salsa, buyOriginal = false)
        awaitList { it.toBuyIds() == setOf(i.cannedTomatoes) }
        Unit
    }
}
