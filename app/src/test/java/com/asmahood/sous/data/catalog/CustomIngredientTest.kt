package com.asmahood.sous.data.catalog

import androidx.sqlite.db.SupportSQLiteDatabase
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.seed.NoSeed
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.catalog.newIngredient
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import java.time.Clock
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Adding and deleting custom ingredients: category defaults, duplicate check, guarded delete. */
@RunWith(RobolectricTestRunner::class)
class CustomIngredientTest {

    private lateinit var db: SousDatabase
    private lateinit var sql: SupportSQLiteDatabase
    private lateinit var repository: OfflineCatalogRepository
    private lateinit var produce: Category

    @Before
    fun setUp() = runTest {
        db = inMemoryDatabase()
        sql = db.openHelper.writableDatabase
        repository = OfflineCatalogRepository(db, NoSeed, Clock.systemUTC())
        val entity = category("Produce").copy(
            defaultTrackingMode = TrackingMode.EXACT,
            defaultBaseUnit = BaseUnit.EACH,
            defaultLocation = Location.FRIDGE,
            defaultPantryDays = null,
            defaultFridgeDays = 5,
            defaultFreezerDays = 240,
        )
        val id = db.categoryDao().insertAll(listOf(entity)).single()
        produce = entity.copy(id = id).toModel()
    }

    @After
    fun tearDown() = db.close()

    /** A new Produce ingredient; Produce counts each, so one unit is named. */
    private fun newProduce(name: String): Ingredient = produce.newIngredient(name).copy(eachUnitName = "head")

    private suspend fun add(name: String, vararg aliases: String): AddIngredientResult =
        repository.addIngredient(newProduce(name), aliases.toList())

    private suspend fun addOk(name: String, vararg aliases: String): Long = (add(name, *aliases) as AddIngredientResult.Added).id

    private suspend fun stored(id: Long): Ingredient = repository.observeIngredient(id).first()!!.ingredient

    private suspend fun assertThrowsIllegalArgument(block: suspend () -> Unit) {
        try {
            block()
        } catch (expected: IllegalArgumentException) {
            return
        }
        fail("expected IllegalArgumentException")
    }

    private suspend fun search(query: String): List<String> = repository.search(query).first().map { it.name }

    // --- Category defaults ---

    @Test
    fun `a new ingredient is saved with its category's defaults as a custom ingredient`() = runTest {
        val id = addOk("Romanesco")

        val saved = stored(id)
        assertEquals(produce.id, saved.categoryId)
        assertEquals(TrackingMode.EXACT, saved.trackingMode)
        assertEquals(BaseUnit.EACH, saved.baseUnit)
        assertEquals(Location.FRIDGE, saved.usualLocation)
        assertEquals(null, saved.pantryDays)
        assertEquals(5, saved.fridgeDays)
        assertEquals(240, saved.freezerDays)
        assertEquals(ShelfLifeSource.CUSTOM, saved.shelfLifeSource)
        assertFalse(saved.isSeeded)
    }

    @Test
    fun `defaults edited before saving are kept`() = runTest {
        val edited = produce.newIngredient("Romanesco").copy(fridgeDays = 10, freezerDays = null, eachUnitName = "head")

        val id = (repository.addIngredient(edited) as AddIngredientResult.Added).id

        val saved = stored(id)
        assertEquals(10, saved.fridgeDays)
        assertEquals(null, saved.freezerDays)
        assertEquals("head", saved.eachUnitName)
    }

    @Test
    fun `an added ingredient is always custom and its name is trimmed`() = runTest {
        val disguised = newProduce("  Romanesco ").copy(seedKey = "romanesco", userModified = true)

        val id = (repository.addIngredient(disguised) as AddIngredientResult.Added).id

        val saved = stored(id)
        assertEquals("Romanesco", saved.name)
        assertNull(saved.seedKey)
        assertFalse(saved.userModified)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a blank name is rejected`() = runTest {
        add("   ")
    }

    @Test
    fun `an each-unit ingredient without a unit name is rejected and nothing is saved`() = runTest {
        for (unitName in listOf(null, "", "  ")) {
            assertThrowsIllegalArgument {
                repository.addIngredient(produce.newIngredient("Romanesco").copy(eachUnitName = unitName))
            }
        }
        assertTrue(repository.observeCatalog().first().all { it.ingredients.isEmpty() })
    }

    @Test
    fun `a unit name on an ingredient that isn't counted each is rejected`() = runTest {
        assertThrowsIllegalArgument {
            repository.addIngredient(newProduce("Romanesco").copy(baseUnit = BaseUnit.GRAM))
        }
        assertTrue(repository.observeCatalog().first().all { it.ingredients.isEmpty() })
    }

    // --- Duplicates ---

    @Test
    fun `a name matching an existing name ignoring case and plural is a duplicate`() = runTest {
        val tomato = addOk("Tomato")
        val berries = addOk("Mixed berries")

        for (name in listOf("tomato", "TOMATOES", " Tomatoes ")) {
            val result = add(name) as AddIngredientResult.Duplicate
            assertEquals(tomato, result.duplicate.ingredient.id)
            assertEquals(name.trim(), result.duplicate.entered)
            assertNull(result.duplicate.matchedAlias)
        }
        assertEquals(berries, (add("mixed berry") as AddIngredientResult.Duplicate).duplicate.ingredient.id)
        assertEquals(listOf("Mixed berries", "Tomato"), repository.observeCatalog().first().single().ingredients.map { it.name })
    }

    @Test
    fun `a name matching an existing alias is a duplicate of that alias's ingredient`() = runTest {
        val greenOnion = addOk("Green onion", "scallion", "spring onion")

        val result = add("Spring Onions") as AddIngredientResult.Duplicate

        assertEquals(greenOnion, result.duplicate.ingredient.id)
        assertEquals("Green onion", result.duplicate.ingredient.name)
        assertEquals("spring onion", result.duplicate.matchedAlias)
    }

    @Test
    fun `a new alias matching an existing name or alias is a duplicate and nothing is saved`() = runTest {
        val greenOnion = addOk("Green onion", "scallion")
        val cilantro = addOk("Cilantro")

        val viaAlias = add("Shallot", "long onion", "Scallions") as AddIngredientResult.Duplicate
        assertEquals(greenOnion, viaAlias.duplicate.ingredient.id)
        assertEquals("scallions", viaAlias.duplicate.entered)

        val viaName = add("Coriander leaf", "cilantro") as AddIngredientResult.Duplicate
        assertEquals(cilantro, viaName.duplicate.ingredient.id)

        assertEquals(emptyList<String>(), search("shallot"))
        assertEquals(emptyList<String>(), search("long onion"))
    }

    @Test
    fun `accents and spacing don't hide a duplicate, but other words do`() = runTest {
        addOk("Jalapeño")
        addOk("Tomato")

        assertTrue(add("jalapenos") is AddIngredientResult.Duplicate)
        assertTrue(add("Cherry tomato") is AddIngredientResult.Added)
        assertTrue(add("Tomatillo") is AddIngredientResult.Added)
    }

    @Test
    fun `findDuplicate checks without saving`() = runTest {
        val cookie = addOk("Cookie", "biscuit")

        assertEquals(cookie, repository.findDuplicate("cookies")?.ingredient?.id)
        assertEquals("biscuit", repository.findDuplicate("Biscuits")?.matchedAlias)
        assertNull(repository.findDuplicate("Cracker"))
        assertNull(repository.findDuplicate("  "))
    }

    @Test
    fun `seeded ingredients count as duplicates too`() = runTest {
        val seeded = db.ingredientDao().insert(ingredient(produce.id, name = "Garlic", seedKey = "garlic"))
        db.ingredientSearchDao().rebuild(listOf(seeded))

        assertEquals(seeded, repository.findDuplicate("garlics")?.ingredient?.id)
    }

    // --- Index sync ---

    @Test
    fun `a new ingredient and its aliases are searchable`() = runTest {
        val id = addOk("Romanesco", "roman cauliflower")

        assertEquals(listOf("Romanesco"), search("romanesco"))
        assertEquals(listOf("Romanesco"), search("cauliflower"))
        assertNotNull(db.ingredientSearchDao().row(id))
    }

    // --- Guarded delete ---

    @Test
    fun `an unused custom ingredient is deleted and leaves search`() = runTest {
        val id = addOk("Romanesco", "roman cauliflower")
        assertTrue(repository.getUsage(id).isUnused)

        assertEquals(DeleteIngredientResult.Deleted, repository.deleteIngredient(id))

        assertNull(repository.observeIngredient(id).first())
        assertNull(db.ingredientSearchDao().row(id))
        assertEquals(emptyList<String>(), search("cauliflower"))
    }

    @Test
    fun `a seeded ingredient can't be deleted`() = runTest {
        val id = db.ingredientDao().insert(ingredient(produce.id, name = "Garlic", seedKey = "garlic"))
        db.ingredientSearchDao().rebuild(listOf(id))

        assertEquals(DeleteIngredientResult.Seeded, repository.deleteIngredient(id))

        assertNotNull(repository.observeIngredient(id).first())
        assertEquals(listOf("Garlic"), search("garlic"))
    }

    @Test
    fun `deleting a missing ingredient reports it`() = runTest {
        assertEquals(DeleteIngredientResult.NotFound, repository.deleteIngredient(42))
    }

    @Test
    fun `an ingredient used by recipes is kept and the recipes are reported by name`() = runTest {
        val id = addOk("Romanesco")
        insertRecipe(1, "Roasted veg")
        insertRecipe(2, "Antipasto")
        insertRecipeLine(recipeId = 1, ingredientId = id)
        insertRecipeLine(recipeId = 1, ingredientId = id)
        insertRecipeLine(recipeId = 2, ingredientId = id)

        val result = repository.deleteIngredient(id) as DeleteIngredientResult.InUse

        assertEquals(listOf(RecipeRef(2, "Antipasto"), RecipeRef(1, "Roasted veg")), result.usage.recipes)
        assertKept(id)
    }

    @Test
    fun `an ingredient in stock is kept and the stock is reported per location`() = runTest {
        val id = addOk("Romanesco")
        insertInventoryItem(id, "FRIDGE")
        insertInventoryItem(id, "FREEZER")
        insertInventoryItem(id, "FREEZER")

        val result = repository.deleteIngredient(id) as DeleteIngredientResult.InUse

        assertEquals(mapOf(Location.FRIDGE to 1, Location.FREEZER to 2), result.usage.inventoryItems)
        assertEquals(emptyList<RecipeRef>(), result.usage.recipes)
        assertKept(id)
    }

    @Test
    fun `an ingredient on the grocery list is kept and the grocery items are counted`() = runTest {
        val id = addOk("Romanesco")
        sql.execSQL("INSERT INTO grocery_manual_item (ingredient_id, created_at) VALUES ($id, 0)")
        sql.execSQL("INSERT INTO grocery_cart_entry (ingredient_id, ticked_at) VALUES ($id, 0)")

        val result = repository.deleteIngredient(id) as DeleteIngredientResult.InUse

        assertEquals(IngredientUsage(groceryItems = 2), result.usage)
        assertKept(id)
    }

    @Test
    fun `an ingredient used in a substitution is kept`() = runTest {
        val id = addOk("Romanesco")
        val other = addOk("Broccoli")
        sql.execSQL(
            "INSERT INTO substitution (id, ingredient_id, original_amount, original_unit, two_way, source, hidden) " +
                "VALUES (1, $other, 1, 'cup', 0, 'USER', 0)",
        )
        sql.execSQL("INSERT INTO substitution_part (substitution_id, ingredient_id, amount, unit) VALUES (1, $id, 1, 'cup')")
        sql.execSQL("INSERT INTO substitution_part (substitution_id, ingredient_id, amount, unit) VALUES (1, $id, 1, 'tbsp')")

        val result = repository.deleteIngredient(id) as DeleteIngredientResult.InUse

        assertEquals(IngredientUsage(substitutions = 1), result.usage)
        assertKept(id)
    }

    @Test
    fun `substitutions for the ingredient don't block the delete and go with it`() = runTest {
        val id = addOk("Romanesco")
        val other = addOk("Broccoli")
        sql.execSQL(
            "INSERT INTO substitution (id, ingredient_id, original_amount, original_unit, two_way, source, hidden) " +
                "VALUES (1, $id, 1, 'cup', 0, 'USER', 0)",
        )
        sql.execSQL("INSERT INTO substitution_part (substitution_id, ingredient_id, amount, unit) VALUES (1, $other, 1, 'cup')")

        assertEquals(DeleteIngredientResult.Deleted, repository.deleteIngredient(id))

        assertEquals(0L, sql.query("SELECT COUNT(*) FROM substitution").use { it.moveToFirst(); it.getLong(0) })
    }

    @Test
    fun `getUsage reports every kind of use together`() = runTest {
        val id = addOk("Romanesco")
        insertRecipe(1, "Roasted veg")
        insertRecipeLine(recipeId = 1, ingredientId = id)
        insertInventoryItem(id, "PANTRY")
        sql.execSQL("INSERT INTO grocery_manual_item (ingredient_id, created_at) VALUES ($id, 0)")

        val usage = repository.getUsage(id)

        assertEquals(
            IngredientUsage(
                recipes = listOf(RecipeRef(1, "Roasted veg")),
                inventoryItems = mapOf(Location.PANTRY to 1),
                groceryItems = 1,
            ),
            usage,
        )
        assertFalse(usage.isUnused)
    }

    @Test
    fun `once nothing uses it any more the ingredient can be deleted`() = runTest {
        val id = addOk("Romanesco")
        insertInventoryItem(id, "FRIDGE")
        assertTrue(repository.deleteIngredient(id) is DeleteIngredientResult.InUse)

        sql.execSQL("DELETE FROM inventory_item")

        assertEquals(DeleteIngredientResult.Deleted, repository.deleteIngredient(id))
    }

    private suspend fun assertKept(id: Long) {
        assertNotNull(repository.observeIngredient(id).first())
        assertEquals(listOf("Romanesco"), search("romanesco"))
    }

    private fun insertRecipe(id: Long, name: String) = sql.execSQL(
        "INSERT INTO recipe (id, name, type, servings, freezes_well, seasoning, source, created_at, updated_at) " +
            "VALUES (?, ?, 'MAIN', 4, 0, 'NONE', 'MANUAL', 0, 0)",
        arrayOf<Any?>(id, name),
    )

    private fun insertRecipeLine(recipeId: Long, ingredientId: Long) = sql.execSQL(
        "INSERT INTO recipe_ingredient (recipe_id, position, original_text, ingredient_id, optional) " +
            "VALUES ($recipeId, 0, 'romanesco', $ingredientId, 0)",
    )

    private fun insertInventoryItem(ingredientId: Long, location: String) = sql.execSQL(
        "INSERT INTO inventory_item (kind, ingredient_id, location, amount, use_by_user_set, added_at) " +
            "VALUES ('INGREDIENT', $ingredientId, ?, 1, 0, 0)",
        arrayOf<Any?>(location),
    )
}
