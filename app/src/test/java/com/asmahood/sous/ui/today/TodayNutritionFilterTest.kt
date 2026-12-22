package com.asmahood.sous.ui.today

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.engine.score.ScoredRecipe
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.recipes.NutritionFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What can I make's Nutrition filter (#68 AC3). */
@RunWith(SousJUnitRunner::class)
class TodayNutritionFilterTest {

    // Each serves 2.
    private val chicken = recipe(1, "Garlic chicken")
    private val beans = recipe(2, "Broccoli and beans", RecipeType.SIDE)
    private val omelette = recipe(3, "Omelette")
    private val tofu = recipe(4, "Tofu bowl")
    private val cheesyChicken = recipe(5, "Cheesy chicken")
    private val rub = recipe(6, "Cheesy rub", RecipeType.SPICE_RUB)

    private val chickenThigh = ingredient(50, "Chicken thigh")
    private val broccoli = ingredient(51, "Broccoli")
    private val parmesan = ingredient(52, "Parmesan")

    private fun line(id: Long, recipe: Recipe, ingredientId: Long, grams: Double) =
        RecipeIngredient(id, recipe.id, id.toInt(), "line $id", ingredientId, amount = grams, unit = "g")

    /**
     * Chicken and cheesy chicken (Mains): High in iron and protein, ⚠ sodium. Tofu (a Main): 100 g
     * broccoli a serving, High in fibre with ⚠ sodium (17% DV is under a Main's 30%), so just High
     * in fibre. Beans (a Side): High in fibre, ⚠ sodium. The omelette has no nutrition data. The rub
     * is High in calcium, which no suggestion's own badges include.
     */
    private fun kitchen(vararg suggestions: ScoredRecipe): KitchenState {
        val base = kitchenState(suggestions.toList(), others = listOf(rub))
        return base.copy(
            snapshot = base.snapshot.copy(
                ingredients = listOf(chickenThigh, broccoli, parmesan),
                recipeIngredients = listOf(
                    line(1, chicken, chickenThigh.id, 500.0),
                    line(2, beans, broccoli.id, 200.0),
                    line(3, tofu, broccoli.id, 200.0),
                    line(4, cheesyChicken, chickenThigh.id, 500.0),
                    line(5, rub, parmesan.id, 100.0),
                ),
                ingredientNutrition = listOf(
                    IngredientNutrition(chickenThigh.id, proteinG = 25.0, ironMg = 1.2, sodiumMg = 300.0, source = NutritionSource.SEED),
                    IngredientNutrition(broccoli.id, fibreG = 5.0, sodiumMg = 400.0, source = NutritionSource.SEED),
                    IngredientNutrition(parmesan.id, calciumMg = 1200.0, source = NutritionSource.SEED),
                ),
            ),
        )
    }

    private fun KitchenState.loaded(
        nutrition: NutritionFilter,
        filter: RecipeTypeFilter = RecipeTypeFilter.ALL,
        expanded: Set<Bucket> = emptySet(),
    ) = toTodayUiState(filter, expanded, nutrition) as TodayUiState.Loaded

    private fun TodayUiState.Loaded.names() = sections.flatMap { s -> s.cards.map { it.name } }

    private fun TodayUiState.Loaded.section(bucket: Bucket) = sections.single { it.bucket == bucket }

    private val all = arrayOf(
        suggestion(chicken),
        suggestion(beans),
        suggestion(omelette, Bucket.ALMOST),
        suggestion(tofu, Bucket.ALMOST),
        suggestion(cheesyChicken, Bucket.NEEDS_SHOPPING),
    )

    @Test
    fun `no filter shows every suggestion`() {
        val state = kitchen(*all).loaded(NutritionFilter())

        assertEquals(listOf("Garlic chicken", "Broccoli and beans", "Omelette", "Tofu bowl", "Cheesy chicken"), state.names())
        assertEquals(NutritionFilter(), state.nutrition)
        assertFalse(state.hiddenByNutrition)
    }

    @Test
    fun `High in keeps recipes high in any pick`() {
        val state = kitchen(*all).loaded(NutritionFilter(highIn = setOf(NutritionBadge.HIGH_FIBRE, NutritionBadge.HIGH_IRON)))

        assertEquals(listOf("Garlic chicken", "Broccoli and beans", "Tofu bowl", "Cheesy chicken"), state.names())
    }

    @Test
    fun `a High in pick shows first on the cards (#368)`() {
        val chickenCard = { state: TodayUiState.Loaded -> state.sections.flatMap { it.cards }.single { it.name == "Garlic chicken" } }

        assertEquals(NutritionBadge.HIGH_IRON, chickenCard(kitchen(*all).loaded(NutritionFilter())).badges.first())
        val filtered = kitchen(*all).loaded(NutritionFilter(highIn = setOf(NutritionBadge.HIGH_PROTEIN)))
        assertEquals(NutritionBadge.HIGH_PROTEIN, chickenCard(filtered).badges.first())
    }

    @Test
    fun `High in uses the recipe's own badges, not its rub's`() {
        val state = kitchen(*all).loaded(NutritionFilter(highIn = setOf(NutritionBadge.HIGH_CALCIUM)))

        assertEquals(emptyList<String>(), state.names())
        assertTrue(state.hiddenByNutrition)
    }

    @Test
    fun `an exclude leaves out cautioned recipes but keeps ones without data`() {
        val state = kitchen(*all).loaded(NutritionFilter(exclude = setOf(NutritionBadge.CAUTION_SODIUM)))

        assertEquals(listOf("Omelette", "Tofu bowl"), state.names())
    }

    @Test
    fun `a recipe without nutrition data never matches High in`() {
        val state = kitchen(suggestion(omelette)).loaded(NutritionFilter(highIn = setOf(NutritionBadge.HIGH_PROTEIN)))

        assertEquals(emptyList<String>(), state.names())
    }

    @Test
    fun `the filter ANDs with the type switch`() {
        val state = kitchen(*all).loaded(NutritionFilter(highIn = setOf(NutritionBadge.HIGH_FIBRE)), RecipeTypeFilter.MAINS)

        assertEquals(listOf("Tofu bowl"), state.names())
    }

    @Test
    fun `totals and the top few come after filtering`() {
        val many = (10L..15L).map { recipe(it, "Main $it") }
        val fibre = (20L..21L).map { recipe(it, "Fibre $it") }
        val base = kitchen(*(many + fibre).map { suggestion(it) }.toTypedArray())
        val kitchen = base.copy(
            snapshot = base.snapshot.copy(
                recipeIngredients = base.snapshot.recipeIngredients +
                    fibre.mapIndexed { i, r -> line(100L + i, r, broccoli.id, 200.0) },
            ),
        )

        val state = kitchen.loaded(NutritionFilter(highIn = setOf(NutritionBadge.HIGH_FIBRE)))

        val ready = state.section(Bucket.READY)
        assertEquals(2, ready.total)
        assertEquals(listOf("Fibre 20", "Fibre 21"), ready.cards.map { it.name })
        assertFalse(ready.canExpand)
        assertEquals(2, state.shownCount)
    }

    @Test
    fun `hidden by nutrition only when the type switch left some`() {
        val fibreOnly = NutritionFilter(highIn = setOf(NutritionBadge.HIGH_FIBRE))

        // Only mains, none high in fibre: the nutrition filter hid them.
        assertTrue(kitchen(suggestion(chicken), suggestion(omelette)).loaded(fibreOnly, RecipeTypeFilter.MAINS).hiddenByNutrition)
        // Sides with no sides at all: the switch, not nutrition, left nothing.
        assertFalse(kitchen(suggestion(chicken)).loaded(fibreOnly, RecipeTypeFilter.SIDES).hiddenByNutrition)
        // Some left.
        assertFalse(kitchen(suggestion(tofu)).loaded(fibreOnly, RecipeTypeFilter.MAINS).hiddenByNutrition)
        // Unset.
        assertFalse(kitchen(suggestion(chicken)).loaded(NutritionFilter(), RecipeTypeFilter.SIDES).hiddenByNutrition)
    }
}
