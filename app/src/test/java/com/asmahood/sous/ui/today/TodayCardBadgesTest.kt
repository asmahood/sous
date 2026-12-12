package com.asmahood.sous.ui.today

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.engine.scaling.ScaledRecipe
import com.asmahood.sous.engine.score.FactorScore
import com.asmahood.sous.engine.score.NutritionPoints
import com.asmahood.sous.engine.score.Score
import com.asmahood.sous.engine.score.ScoreFactor
import com.asmahood.sous.engine.score.ScoredRecipe
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.suggest.ReasonUi
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** A suggestion card's nutrition badges (#66 AC6). */
@RunWith(SousJUnitRunner::class)
class TodayCardBadgesTest {

    // Each serves 2.
    private val chicken = recipe(1, "Garlic chicken")
    private val beans = recipe(2, "Broccoli and beans", RecipeType.SIDE)
    private val omelette = recipe(3, "Omelette")
    private val rub = recipe(4, "Cheesy rub", RecipeType.SPICE_RUB)

    private val chickenThigh = ingredient(50, "Chicken thigh")
    private val broccoli = ingredient(51, "Broccoli")
    private val parmesan = ingredient(52, "Parmesan")

    private fun line(id: Long, recipe: Recipe, ingredientId: Long, grams: Double) =
        RecipeIngredient(id, recipe.id, id.toInt(), "line $id", ingredientId, amount = grams, unit = "g")

    /**
     * Chicken (a Main): 250 g chicken thigh a serving, so 62.5 g protein, 3 mg iron (17% DV) and
     * 750 mg sodium (33% DV, over a Main's 30%): High in iron and protein, ⚠ sodium.
     * Beans (a Side): 100 g broccoli a serving, so 5 g fibre (18% DV) and 400 mg sodium (17% DV):
     * High in fibre, ⚠ sodium. The omelette has no lines. The rub's parmesan is High in calcium.
     */
    private fun loaded(vararg suggestions: ScoredRecipe): TodayUiState.Loaded {
        val base = kitchenState(suggestions.toList(), others = listOf(rub))
        val kitchen: KitchenState = base.copy(
            snapshot = base.snapshot.copy(
                ingredients = listOf(chickenThigh, broccoli, parmesan),
                recipeIngredients = listOf(
                    line(1, chicken, chickenThigh.id, 500.0),
                    line(2, beans, broccoli.id, 200.0),
                    line(3, rub, parmesan.id, 100.0),
                ),
                ingredientNutrition = listOf(
                    IngredientNutrition(chickenThigh.id, proteinG = 25.0, ironMg = 1.2, sodiumMg = 300.0, source = NutritionSource.SEED),
                    IngredientNutrition(broccoli.id, fibreG = 5.0, sodiumMg = 400.0, source = NutritionSource.SEED),
                    IngredientNutrition(parmesan.id, calciumMg = 1200.0, source = NutritionSource.SEED),
                ),
            ),
        )
        return kitchen.toTodayUiState(RecipeTypeFilter.ALL, emptySet()) as TodayUiState.Loaded
    }

    /** [recipe] suggested with one nutrition [points] of [factor], as the scorer gives them. */
    private fun scored(recipe: Recipe, factor: ScoreFactor, points: NutritionPoints): ScoredRecipe =
        suggestion(recipe).copy(score = Score(points.points, listOf(FactorScore(factor, points.points)), emptyList(), nutrition = listOf(points)))

    private fun TodayUiState.Loaded.card(id: Long) = sections.flatMap { it.cards }.single { it.recipeId == id }

    @Test
    fun `a card shows at most two badges, High in first`() {
        val state = loaded(suggestion(chicken), suggestion(beans, Bucket.ALMOST))

        // Chicken has three; the caution is the one left off.
        assertEquals(listOf(NutritionBadge.HIGH_IRON, NutritionBadge.HIGH_PROTEIN), state.card(chicken.id).badges)
        assertEquals(listOf(NutritionBadge.HIGH_FIBRE, NutritionBadge.CAUTION_SODIUM), state.card(beans.id).badges)
    }

    @Test
    fun `no badges without nutrition data`() {
        assertEquals(emptyList<NutritionBadge>(), loaded(suggestion(omelette)).card(omelette.id).badges)
    }

    @Test
    fun `a badge a reason chip already shows is left off, and the next takes its place`() {
        val favoured = scored(chicken, ScoreFactor.NUTRITION_FAVOUR, NutritionPoints(NutritionBadge.HIGH_IRON, 10.0))
        val card = loaded(favoured).card(chicken.id)

        assertEquals(ReasonUi.HighIn(NutritionBadge.HIGH_IRON), card.reasons.first())
        assertEquals(listOf(NutritionBadge.HIGH_PROTEIN, NutritionBadge.CAUTION_SODIUM), card.badges)
    }

    @Test
    fun `a go-easy caution chip leaves off the caution badge`() {
        val goEasy = scored(beans, ScoreFactor.NUTRITION_GO_EASY, NutritionPoints(NutritionBadge.CAUTION_SODIUM, -10.0))
        val card = loaded(goEasy).card(beans.id)

        assertEquals(ReasonUi.HighInCaution(NutritionBadge.CAUTION_SODIUM), card.reasons.last())
        assertEquals(listOf(NutritionBadge.HIGH_FIBRE), card.badges)
    }

    @Test
    fun `badges are the recipe's own, without the rub it was matched with`() {
        val rubbed = suggestion(chicken).let {
            it.copy(match = it.match.copy(seasoning = ScaledRecipe(rub, 4, 2.0, emptyList())))
        }
        val card = loaded(rubbed).card(chicken.id)

        // With the rub it would be High in calcium too.
        assertEquals(listOf(NutritionBadge.HIGH_IRON, NutritionBadge.HIGH_PROTEIN), card.badges)
    }
}
