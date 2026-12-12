package com.asmahood.sous.ui.catalog

import com.asmahood.sous.data.catalog.CategoryWithIngredients
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class CatalogViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val repository = FakeCatalogRepository()
    private val nutritionRepository = FakeNutritionRepository()
    private lateinit var viewModel: CatalogViewModel

    private val produce = category(1, "Produce", sortOrder = 0)
    private val meat = category(2, "Meat & Poultry", sortOrder = 1)
    private val oils = category(7, "Oils & Condiments", sortOrder = 6)

    private val cilantro = ingredient(10, "Cilantro", produce, seedKey = "cilantro", source = ShelfLifeSource.FOODKEEPER)
    private val greenOnion = ingredient(11, "Green onion", produce, seedKey = "green-onion", source = ShelfLifeSource.HEALTH_CANADA)
    private val corn = ingredient(12, "Corn", produce, seedKey = "corn", source = ShelfLifeSource.SOUS_ESTIMATE)
    private val chicken = ingredient(20, "Chicken breast", meat, seedKey = "chicken-breast", source = ShelfLifeSource.HEALTH_CANADA)
    private val chiliCrisp = ingredient(
        70, "Chili crisp", oils, seedKey = null, source = ShelfLifeSource.CUSTOM,
        trackingMode = TrackingMode.LEVEL, baseUnit = BaseUnit.MILLILITRE,
    )

    @Before
    fun setUp() {
        repository.catalog.value = listOf(
            CategoryWithIngredients(produce, listOf(cilantro, corn, greenOnion)),
            CategoryWithIngredients(meat, listOf(chicken)),
            CategoryWithIngredients(category(3, "Seafood", sortOrder = 2), emptyList()),
            CategoryWithIngredients(oils, listOf(chiliCrisp)),
        )
        repository.aliases.value = mapOf(
            cilantro.id to listOf("chinese parsley", "coriander"),
            greenOnion.id to listOf("scallion", "spring onion"),
        )
        // Corn and Chili crisp have no nutrition.
        nutritionRepository.idsWithNutrition.value = setOf(cilantro.id, greenOnion.id, chicken.id)
        viewModel = CatalogViewModel(repository, nutritionRepository)
    }

    /** The current state, with the state flow subscribed for the duration of [block]. */
    private fun runWithState(block: suspend TestScope.() -> Unit) = runTest(mainDispatcherRule.dispatcher) {
        val collector = launch { viewModel.uiState.collect {} }
        testScheduler.runCurrent()
        try {
            block()
        } finally {
            collector.cancel()
        }
    }

    /** The state once the work queued so far has run. */
    private val state get() = mainDispatcherRule.dispatcher.scheduler.runCurrent().let { viewModel.uiState.value }

    private fun browseSections() = (state.content as CatalogContent.Browse).sections

    private fun results() = state.content as CatalogContent.Results

    @Test
    fun `starts unloaded until the catalog arrives`() {
        assertFalse(viewModel.uiState.value.isLoaded)
    }

    @Test
    fun `browse groups ingredients by category in store order and leaves out empty categories`() = runWithState {
        assertTrue(state.isLoaded)
        assertEquals(listOf("Produce", "Meat & Poultry", "Oils & Condiments"), browseSections().map { it.categoryName })
        assertEquals(listOf("Cilantro", "Corn", "Green onion"), browseSections()[0].rows.map { it.name })
    }

    @Test
    fun `filter chips list every category in store order`() = runWithState {
        assertEquals(
            listOf("Produce", "Meat & Poultry", "Seafood", "Oils & Condiments"),
            state.categories.map { it.name },
        )
    }

    @Test
    fun `rows carry aliases, tracking mode and unit`() = runWithState {
        val rows = browseSections().flatMap { it.rows }.associateBy { it.name }

        assertEquals(listOf("chinese parsley", "coriander"), rows.getValue("Cilantro").aliases)
        assertEquals(emptyList<String>(), rows.getValue("Corn").aliases)
        assertEquals(TrackingMode.LEVEL, rows.getValue("Chili crisp").trackingMode)
        assertEquals(BaseUnit.MILLILITRE, rows.getValue("Chili crisp").baseUnit)
        assertEquals("bulb", rows.getValue("Cilantro").eachUnitName)
    }

    @Test
    fun `badges show the shelf-life source, Estimate for sous estimates, and Added by you for custom ingredients`() =
        runWithState {
            val badges = browseSections().flatMap { it.rows }.associate { it.name to it.badge }

            assertEquals(SourceBadge.FOODKEEPER, badges["Cilantro"])
            assertEquals(SourceBadge.HEALTH_CANADA, badges["Green onion"])
            assertEquals(SourceBadge.ESTIMATE, badges["Corn"])
            assertEquals(SourceBadge.ADDED_BY_YOU, badges["Chili crisp"])
        }

    @Test
    fun `a seeded ingredient with a custom shelf life gets the Custom badge`() {
        assertEquals(SourceBadge.CUSTOM, cilantro.copy(shelfLifeSource = ShelfLifeSource.CUSTOM).sourceBadge())
    }

    @Test
    fun `selecting a category shows only that category`() = runWithState {
        viewModel.onCategorySelected(meat.id)

        assertEquals(meat.id, state.selectedCategoryId)
        assertEquals(listOf("Meat & Poultry"), browseSections().map { it.categoryName })
    }

    @Test
    fun `selecting the selected category again, or All, clears the filter`() = runWithState {
        viewModel.onCategorySelected(meat.id)
        viewModel.onCategorySelected(meat.id)
        assertNull(state.selectedCategoryId)

        viewModel.onCategorySelected(meat.id)
        viewModel.onCategorySelected(null)
        assertNull(state.selectedCategoryId)
        assertEquals(3, browseSections().size)
    }

    @Test
    fun `selecting an empty category shows no sections`() = runWithState {
        viewModel.onCategorySelected(3)

        assertEquals(emptyList<CatalogSection>(), browseSections())
    }

    @Test
    fun `searching matches aliases, so cor finds Cilantro via coriander`() = runWithState {
        viewModel.onQueryChange("cor")

        assertEquals("cor", viewModel.query)
        assertEquals("cor", results().query)
        // Corn by name first, then Cilantro through its alias, as the repository ranks them.
        assertEquals(listOf("Corn", "Cilantro"), results().rows.map { it.name })
        assertEquals(listOf("chinese parsley", "coriander"), results().rows[1].aliases)
    }

    @Test
    fun `search results respect the category filter`() = runWithState {
        viewModel.onCategorySelected(meat.id)
        viewModel.onQueryChange("c")

        assertEquals(listOf("Chicken breast"), results().rows.map { it.name })
    }

    @Test
    fun `a search with no matches reports the query with no rows`() = runWithState {
        viewModel.onQueryChange("xyz")

        assertEquals(CatalogContent.Results("xyz", emptyList()), state.content)
    }

    @Test
    fun `search uses the trimmed query and skips repeats that differ only in spaces`() = runWithState {
        viewModel.onQueryChange("scal")
        testScheduler.runCurrent()
        viewModel.onQueryChange("scal ")
        testScheduler.runCurrent()

        assertEquals("scal ", viewModel.query)
        assertEquals(listOf("scal"), repository.searches)
        assertEquals(listOf("Green onion"), results().rows.map { it.name })
    }

    @Test
    fun `clearing or blanking the query returns to browsing`() = runWithState {
        viewModel.onQueryChange("cor")
        viewModel.onQueryChange("   ")

        assertTrue(state.content is CatalogContent.Browse)

        viewModel.onQueryChange("")
        assertTrue(state.content is CatalogContent.Browse)
    }

    @Test
    fun `catalog changes show up live`() = runWithState {
        val basil = ingredient(13, "Basil", produce, seedKey = null, source = ShelfLifeSource.CUSTOM)
        repository.catalog.value = listOf(CategoryWithIngredients(produce, listOf(basil, cilantro)))
        repository.aliases.value = mapOf(basil.id to listOf("sweet basil"))

        val rows = browseSections().single().rows
        assertEquals(listOf("Basil", "Cilantro"), rows.map { it.name })
        assertEquals(listOf("sweet basil"), rows[0].aliases)
        assertEquals(emptyList<String>(), rows[1].aliases)
    }

    @Test
    fun `search offers adding the text as a new ingredient when nothing has that name`() = runWithState {
        viewModel.onQueryChange("dragon fruit")
        assertTrue(results().offerNewIngredient)

        // Partial matches only: Green onion matches "onion" but isn't called that.
        viewModel.onQueryChange("onion")
        assertEquals(listOf("Green onion"), results().rows.map { it.name })
        assertTrue(results().offerNewIngredient)
    }

    @Test
    fun `search doesn't offer a new ingredient for an existing name or alias`() = runWithState {
        viewModel.onQueryChange("CORN")
        assertFalse(results().offerNewIngredient)

        viewModel.onQueryChange("scallion")
        assertFalse(results().offerNewIngredient)
    }

    @Test
    fun `a name in another category than the filter's isn't offered as new`() = runWithState {
        viewModel.onCategorySelected(meat.id)
        viewModel.onQueryChange("corn")

        assertTrue(results().rows.isEmpty())
        assertFalse(results().offerNewIngredient)
    }

    @Test
    fun `the No nutrition data filter shows only ingredients without nutrition and leaves out emptied sections`() =
        runWithState {
            viewModel.onNoNutritionFilterToggled()

            assertTrue(state.noNutritionOnly)
            assertEquals(listOf("Produce", "Oils & Condiments"), browseSections().map { it.categoryName })
            assertEquals(listOf(listOf("Corn"), listOf("Chili crisp")), browseSections().map { s -> s.rows.map { it.name } })
        }

    @Test
    fun `toggling the No nutrition data filter again shows everything`() = runWithState {
        viewModel.onNoNutritionFilterToggled()
        viewModel.onNoNutritionFilterToggled()

        assertFalse(state.noNutritionOnly)
        assertEquals(5, browseSections().sumOf { it.rows.size })
    }

    @Test
    fun `the No nutrition data filter combines with a category`() = runWithState {
        viewModel.onNoNutritionFilterToggled()
        viewModel.onCategorySelected(produce.id)

        assertEquals(listOf("Corn"), browseSections().single().rows.map { it.name })

        // Every meat ingredient has nutrition.
        viewModel.onCategorySelected(meat.id)
        assertEquals(emptyList<CatalogSection>(), browseSections())
    }

    @Test
    fun `the No nutrition data filter narrows search results but new names are judged against every match`() =
        runWithState {
            viewModel.onNoNutritionFilterToggled()
            viewModel.onQueryChange("cor")

            assertEquals(listOf("Corn"), results().rows.map { it.name })

            // Cilantro has nutrition, so it's hidden, but its alias still isn't offered as new.
            viewModel.onQueryChange("coriander")
            assertTrue(results().rows.isEmpty())
            assertFalse(results().offerNewIngredient)
        }

    @Test
    fun `search, category and the No nutrition data filter all apply together`() = runWithState {
        viewModel.onNoNutritionFilterToggled()
        viewModel.onCategorySelected(produce.id)
        viewModel.onQueryChange("c")

        // Chili crisp matches and lacks nutrition but isn't in Produce; Cilantro has nutrition.
        assertEquals(listOf("Corn"), results().rows.map { it.name })
    }

    @Test
    fun `linking an ingredient drops it from the No nutrition data filter live`() = runWithState {
        viewModel.onNoNutritionFilterToggled()

        nutritionRepository.idsWithNutrition.value += corn.id

        assertEquals(listOf("Chili crisp"), browseSections().single().rows.map { it.name })
    }

    private companion object {
        fun category(id: Long, name: String, sortOrder: Int) = Category(
            id = id,
            name = name,
            sortOrder = sortOrder,
            defaultTrackingMode = TrackingMode.EXACT,
            defaultBaseUnit = BaseUnit.GRAM,
            defaultLocation = Location.FRIDGE,
        )

        fun ingredient(
            id: Long,
            name: String,
            category: Category,
            seedKey: String?,
            source: ShelfLifeSource,
            trackingMode: TrackingMode = TrackingMode.EXACT,
            baseUnit: BaseUnit = BaseUnit.EACH,
        ) = Ingredient(
            id = id,
            name = name,
            categoryId = category.id,
            trackingMode = trackingMode,
            baseUnit = baseUnit,
            eachUnitName = if (baseUnit == BaseUnit.EACH) "bulb" else null,
            usualLocation = Location.FRIDGE,
            shelfLifeSource = source,
            seedKey = seedKey,
        )
    }
}
