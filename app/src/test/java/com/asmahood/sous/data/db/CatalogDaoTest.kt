package com.asmahood.sous.data.db

import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientNutritionEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.NutritionSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CatalogDaoTest {

    private lateinit var db: SousDatabase
    private var categoryId = 0L

    @Before
    fun setUp() = runTest {
        db = inMemoryDatabase()
        categoryId = db.categoryDao().insertAll(listOf(category())).single()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `categories read back in sort order`() = runTest {
        db.categoryDao().insertAll(listOf(category("Dairy & Eggs", sortOrder = 0)))

        val names = db.categoryDao().observeAll().first().map { it.name }

        assertEquals(listOf("Dairy & Eggs", "Produce"), names)
    }

    @Test
    fun `ingredient round-trips to the domain model`() = runTest {
        val id = db.ingredientDao().insert(ingredient(categoryId, seedKey = "garlic"))

        val garlic = db.ingredientDao().observeBySeedKey("garlic").first()!!.toModel()

        assertEquals(id, garlic.id)
        assertEquals(BaseUnit.EACH, garlic.baseUnit)
        assertEquals(90, garlic.shelfLifeDays(Location.PANTRY))
        assertNull(garlic.shelfLifeDays(Location.FRIDGE))
        assertEquals(true, garlic.isSeeded)
    }

    @Test
    fun `ingredient children read back for their ingredient`() = runTest {
        val id = db.ingredientDao().insert(ingredient(categoryId))
        db.ingredientAliasDao().insert(IngredientAliasEntity(ingredientId = id, alias = "garlic bulb", isSeeded = true))
        db.ingredientUnitDao().insert(IngredientUnitEntity(ingredientId = id, unit = "clove", factor = 0.1, isSeeded = true))
        db.ingredientNutritionDao().upsert(nutrition(id))

        assertEquals(listOf("garlic bulb"), db.ingredientAliasDao().observeForIngredient(id).first().map { it.alias })
        assertEquals(0.1, db.ingredientUnitDao().observeForIngredient(id).first().single().toModel().factor, 0.0)
        assertEquals(149.0, db.ingredientNutritionDao().observeForIngredient(id).first()!!.caloriesKcal!!, 0.0)
    }

    @Test
    fun `ingredient name is unique`() = runTest {
        db.ingredientDao().insert(ingredient(categoryId, name = "Garlic"))

        assertConstraintViolation { db.ingredientDao().insert(ingredient(categoryId, name = "Garlic")) }
    }

    @Test
    fun `seed key is unique but custom ingredients may all omit it`() = runTest {
        db.ingredientDao().insert(ingredient(categoryId, name = "A", seedKey = "a"))
        db.ingredientDao().insert(ingredient(categoryId, name = "Custom 1"))
        db.ingredientDao().insert(ingredient(categoryId, name = "Custom 2"))

        assertConstraintViolation { db.ingredientDao().insert(ingredient(categoryId, name = "B", seedKey = "a")) }
    }

    @Test
    fun `alias is unique across ingredients`() = runTest {
        val garlic = db.ingredientDao().insert(ingredient(categoryId, name = "Garlic"))
        val onion = db.ingredientDao().insert(ingredient(categoryId, name = "Green onion"))
        db.ingredientAliasDao().insert(IngredientAliasEntity(ingredientId = garlic, alias = "scallion", isSeeded = false))

        val duplicate = IngredientAliasEntity(ingredientId = onion, alias = "scallion", isSeeded = false)
        assertConstraintViolation { db.ingredientAliasDao().insert(duplicate) }
    }

    @Test
    fun `unit is unique per ingredient`() = runTest {
        val garlic = db.ingredientDao().insert(ingredient(categoryId, name = "Garlic"))
        val shallot = db.ingredientDao().insert(ingredient(categoryId, name = "Shallot"))
        db.ingredientUnitDao().insert(IngredientUnitEntity(ingredientId = garlic, unit = "clove", factor = 0.1, isSeeded = true))
        db.ingredientUnitDao().insert(IngredientUnitEntity(ingredientId = shallot, unit = "clove", factor = 0.5, isSeeded = true))

        val duplicate = IngredientUnitEntity(ingredientId = garlic, unit = "clove", factor = 0.2, isSeeded = false)
        assertConstraintViolation { db.ingredientUnitDao().insert(duplicate) }
    }

    @Test
    fun `deleting an ingredient deletes its aliases, units and nutrition`() = runTest {
        val id = db.ingredientDao().insert(ingredient(categoryId))
        db.ingredientAliasDao().insert(IngredientAliasEntity(ingredientId = id, alias = "ajo", isSeeded = false))
        db.ingredientUnitDao().insert(IngredientUnitEntity(ingredientId = id, unit = "clove", factor = 0.1, isSeeded = true))
        db.ingredientNutritionDao().upsert(nutrition(id))

        db.ingredientDao().delete(db.ingredientDao().observeById(id).first()!!)

        assertEquals(0, db.ingredientAliasDao().observeForIngredient(id).first().size)
        assertEquals(0, db.ingredientUnitDao().observeForIngredient(id).first().size)
        assertNull(db.ingredientNutritionDao().observeForIngredient(id).first())
    }

    @Test
    fun `cuisine name is unique`() = runTest {
        db.cuisineDao().insert(CuisineEntity(name = "Thai", isSeeded = true))

        assertConstraintViolation { db.cuisineDao().insert(CuisineEntity(name = "Thai", isSeeded = false)) }
    }

    @Test
    fun `enums are stored by constant name`() = runTest {
        db.ingredientDao().insert(ingredient(categoryId))

        db.query("SELECT base_unit, usual_location, tracking_mode FROM ingredient", null).use { cursor ->
            cursor.moveToFirst()
            assertEquals(listOf("EACH", "PANTRY", "EXACT"), (0..2).map(cursor::getString))
        }
    }

    private fun nutrition(ingredientId: Long) = IngredientNutritionEntity(
        ingredientId = ingredientId,
        cnfFoodCode = 1234,
        cnfFoodName = "Garlic, raw",
        servingGrams = 3.0,
        caloriesKcal = 149.0,
        fatG = 0.5,
        satTransFatG = 0.1,
        cholesterolMg = 0.0,
        sodiumMg = 17.0,
        carbohydrateG = 33.1,
        fibreG = 2.1,
        sugarsG = 1.0,
        proteinG = 6.4,
        potassiumMg = 401.0,
        calciumMg = 181.0,
        ironMg = 1.7,
        source = NutritionSource.SEED,
    )
}
