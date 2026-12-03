package com.asmahood.sous.data.catalog

import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.seed.NoSeed
import com.asmahood.sous.data.db.assertConstraintViolation
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.inMemoryDatabase
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.model.Ingredient
import java.time.Clock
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
class OfflineCatalogRepositoryTest {

    private lateinit var db: SousDatabase
    private lateinit var repository: OfflineCatalogRepository
    private var produceId = 0L
    private var dairyId = 0L

    @Before
    fun setUp() = runTest {
        db = inMemoryDatabase()
        repository = OfflineCatalogRepository(db, NoSeed, Clock.systemUTC())
        produceId = db.categoryDao().insertAll(listOf(category("Produce", sortOrder = 1))).single()
        dairyId = db.categoryDao().insertAll(listOf(category("Dairy & Eggs", sortOrder = 0))).single()
    }

    @After
    fun tearDown() = db.close()

    private fun newIngredient(name: String, categoryId: Long = produceId): Ingredient =
        ingredient(categoryId, name = name).toModel()

    private suspend fun add(name: String, vararg aliases: String, categoryId: Long = produceId): Long =
        (repository.addIngredient(newIngredient(name, categoryId), aliases.toList()) as AddIngredientResult.Added).id

    private suspend fun search(query: String): List<String> = repository.search(query).first().map { it.name }

    private suspend fun addStandardCatalog() {
        add("Cilantro", "coriander", "chinese parsley")
        add("Green onion", "scallion", "spring onion")
        add("Tomato")
        add("Canned tomatoes", "canned tomato", "tinned tomato")
        add("Mixed berries")
        add("Jalapeño")
        add("Cheddar", categoryId = dairyId)
    }

    // --- Search ---

    @Test
    fun `cor finds Cilantro through its alias coriander`() = runTest {
        addStandardCatalog()

        assertEquals(listOf("Cilantro"), search("cor"))
    }

    @Test
    fun `scallion finds Green onion`() = runTest {
        addStandardCatalog()

        assertEquals(listOf("Green onion"), search("scallion"))
        assertEquals(listOf("Green onion"), search("Scallions"))
        assertEquals(listOf("Green onion"), search("spring on"))
    }

    @Test
    fun `plural forms match singular names and singular forms match plural names`() = runTest {
        addStandardCatalog()

        assertEquals(listOf("Tomato", "Canned tomatoes"), search("tomatoes"))
        assertEquals(listOf("Tomato", "Canned tomatoes"), search("tomato"))
        assertEquals(listOf("Mixed berries"), search("berry"))
        assertEquals(listOf("Mixed berries"), search("berries"))
    }

    @Test
    fun `plurals of -ie and -i singulars match`() = runTest {
        add("Cookie")
        add("Chili")
        add("Kiwi")

        assertEquals(listOf("Cookie"), search("cookies"))
        assertEquals(listOf("Chili"), search("chilies"))
        assertEquals(listOf("Chili"), search("chilis"))
        assertEquals(listOf("Kiwi"), search("kiwis"))
    }

    @Test
    fun `search ignores case and accents`() = runTest {
        addStandardCatalog()

        assertEquals(listOf("Cilantro"), search("CILANTRO"))
        assertEquals(listOf("Jalapeño"), search("jalapeno"))
        assertEquals(listOf("Jalapeño"), search("JALAPEÑO"))
    }

    @Test
    fun `every word must match`() = runTest {
        addStandardCatalog()

        assertEquals(listOf("Canned tomatoes"), search("can tom"))
        assertEquals(emptyList<String>(), search("canned onion"))
    }

    @Test
    fun `name matches come before alias matches`() = runTest {
        add("Parsley")
        add("Cilantro", "chinese parsley")

        assertEquals(listOf("Parsley", "Cilantro"), search("parsley"))
    }

    @Test
    fun `blank queries and FTS syntax find nothing and do not throw`() = runTest {
        addStandardCatalog()

        assertEquals(emptyList<String>(), search(""))
        assertEquals(emptyList<String>(), search("  "))
        assertEquals(emptyList<String>(), search("\"*"))
        assertEquals(listOf("Tomato", "Canned tomatoes"), search("tomato\"*("))
    }

    // --- Index sync ---

    @Test
    fun `search row holds the name and aliases joined with commas`() = runTest {
        val id = add("Cilantro", "coriander", "chinese parsley")

        val row = db.ingredientSearchDao().row(id)!!

        assertEquals("Cilantro", row.name)
        assertEquals(setOf("coriander", "chinese parsley"), row.aliases.split(", ").toSet())
    }

    @Test
    fun `renaming an ingredient updates search`() = runTest {
        val id = add("Spring onion")

        val renamed = repository.observeIngredient(id).first()!!.ingredient.copy(name = "Green onion")
        repository.updateIngredient(renamed)

        assertEquals(listOf("Green onion"), search("green"))
        assertEquals(emptyList<String>(), search("spring"))
    }

    @Test
    fun `deleting an ingredient removes it from search`() = runTest {
        val id = add("Cilantro", "coriander")

        repository.deleteIngredient(id)

        assertEquals(emptyList<String>(), search("cilantro"))
        assertEquals(emptyList<String>(), search("coriander"))
        assertNull(db.ingredientSearchDao().row(id))
    }

    @Test
    fun `learned aliases are searchable and removing them stops matching`() = runTest {
        val id = add("Green onion")

        val aliasId = repository.addAlias(id, "  Green   Shallot ")

        assertEquals(listOf("green shallot"), repository.observeIngredient(id).first()!!.aliases.map { it.alias })
        assertEquals(listOf("Green onion"), search("shallot"))

        repository.removeAlias(aliasId)

        assertEquals(emptyList<String>(), search("shallot"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `blank alias is rejected`() = runTest {
        repository.addAlias(add("Green onion"), "   ")
    }

    @Test
    fun `a taken alias fails and leaves search unchanged`() = runTest {
        add("Green onion", "scallion")
        val cilantro = add("Cilantro")

        assertConstraintViolation { repository.addAlias(cilantro, "Scallion") }

        assertEquals(listOf("Green onion"), search("scallion"))
    }

    @Test
    fun `search re-emits when the catalog changes`() = runTest {
        val results = repository.search("cil")
        assertEquals(emptyList<String>(), results.first().map { it.name })

        add("Cilantro")

        assertEquals(listOf("Cilantro"), results.first().map { it.name })
    }

    @Test
    fun `rebuild indexes rows written straight through the DAOs`() = runTest {
        // How the seed merger writes: DAO inserts, then one rebuild for the ids.
        val id = db.ingredientDao().insert(ingredient(produceId, name = "Green onion", seedKey = "green-onion"))
        db.ingredientAliasDao().insert(IngredientAliasEntity(ingredientId = id, alias = "scallion", isSeeded = true))
        assertEquals(emptyList<String>(), search("scallion"))

        db.ingredientSearchDao().rebuild(listOf(id))

        assertEquals(listOf("Green onion"), search("scallion"))
    }

    @Test
    fun `rebuildAll restores a cleared or stale index`() = runTest {
        addStandardCatalog()
        val id = db.ingredientDao().insert(ingredient(produceId, name = "Basil"))

        db.ingredientSearchDao().rebuildAll()

        assertEquals(listOf("Basil"), search("basil"))
        assertEquals(listOf("Cilantro"), search("cor"))
        assertEquals("Basil", db.ingredientSearchDao().row(id)!!.name)
    }

    // --- Reads ---

    @Test
    fun `catalog groups ingredients by category in store order, names sorted`() = runTest {
        add("tomato")
        add("Basil")
        add("Cheddar", categoryId = dairyId)

        val catalog = repository.observeCatalog().first()

        assertEquals(listOf("Dairy & Eggs", "Produce"), catalog.map { it.category.name })
        assertEquals(listOf("Cheddar"), catalog[0].ingredients.map { it.name })
        assertEquals(listOf("Basil", "tomato"), catalog[1].ingredients.map { it.name })
    }

    @Test
    fun `ingredient detail has category, sorted aliases and units`() = runTest {
        val id = add("Garlic", "garlic bulb", "allium")
        db.ingredientUnitDao().insertAll(
            listOf(
                IngredientUnitEntity(ingredientId = id, unit = "head", factor = 1.0, isSeeded = true),
                IngredientUnitEntity(ingredientId = id, unit = "clove", factor = 0.1, isSeeded = true),
            ),
        )

        val detail = repository.observeIngredient(id).first()!!

        assertEquals("Garlic", detail.ingredient.name)
        assertEquals("Produce", detail.category.name)
        assertEquals(listOf("allium", "garlic bulb"), detail.aliases.map { it.alias })
        assertEquals(listOf("clove", "head"), detail.units.map { it.unit })
    }

    @Test
    fun `aliases are grouped by ingredient and sorted, leaving out ingredients without any`() = runTest {
        val garlic = add("Garlic", "garlic bulb", "allium")
        val cilantro = add("Cilantro", "coriander")
        add("Tomato")

        val aliases = repository.observeAliases().first()

        assertEquals(mapOf(garlic to listOf("allium", "garlic bulb"), cilantro to listOf("coriander")), aliases)
    }

    @Test
    fun `missing ingredient detail is null`() = runTest {
        assertNull(repository.observeIngredient(42).first())
    }

    @Test
    fun `adding an ingredient ignores its id and skips blank aliases`() = runTest {
        val result = repository.addIngredient(newIngredient("Basil").copy(id = 99), listOf(" ", "Sweet Basil", "sweet basil"))
        val id = (result as AddIngredientResult.Added).id

        val detail = repository.observeIngredient(id).first()!!

        assertEquals(listOf("sweet basil"), detail.aliases.map { it.alias })
    }
}
