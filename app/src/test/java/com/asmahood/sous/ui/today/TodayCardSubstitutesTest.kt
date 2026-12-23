package com.asmahood.sous.ui.today

import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.LineMatch
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.SubstitutePart
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Substitution
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.engine.scaling.RecipeScaler
import com.asmahood.sous.engine.scaling.ScaledLine
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.snapshot.RecipeLine
import com.asmahood.sous.engine.snapshot.SubstituteOption
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** A suggestion card's "Use onion instead of shallot" lines (#30 AC2). */
@RunWith(SousJUnitRunner::class)
class TodayCardSubstitutesTest {

    private val shallot = ingredient(1, "Shallot")
    private val onion = ingredient(2, "Onion")
    private val buttermilk = ingredient(3, "Buttermilk")
    private val milk = ingredient(4, "Milk")
    private val lemon = ingredient(5, "Lemon juice")
    private val chicken = ingredient(6, "Chicken")

    @Test
    fun `each substituted line reads as what's used instead of what, in recipe order`() {
        val recipe = recipe(10, "Fried chicken", RecipeType.MAIN)
        val lines = listOf(
            line(recipe.id, 0, chicken, LineStatus.InStock(500.0, 400.0, BaseUnit.GRAM)),
            line(recipe.id, 1, shallot, substitute(shallot, onion)),
            line(recipe.id, 2, buttermilk, substitute(buttermilk, milk, lemon)),
            // A second line of shallot reads once.
            line(recipe.id, 3, shallot, substitute(shallot, onion)),
        )
        val scored = suggestion(recipe).let { it.copy(match = it.match.copy(lines = lines)) }

        val card = (kitchenState(listOf(scored)).toTodayUiState(RecipeTypeFilter.ALL, emptySet()) as TodayUiState.Loaded)
            .sections.first { it.bucket == Bucket.READY }.cards.single()

        assertEquals(
            listOf(CardSubstitute("onion", "shallot"), CardSubstitute("milk + lemon juice", "buttermilk")),
            card.substitutes,
        )
    }

    @Test
    fun `a card with no substitutes has none`() {
        val card = (kitchenState(listOf(suggestion(recipe(10, "Plain", RecipeType.MAIN)))).toTodayUiState(RecipeTypeFilter.ALL, emptySet()) as TodayUiState.Loaded)
            .sections.first { it.bucket == Bucket.READY }.cards.single()

        assertEquals(emptyList<CardSubstitute>(), card.substitutes)
    }

    @Test
    fun `a card names the rub it was matched with (#29 AC6)`() {
        val rub = recipe(20, "Cajun rub", RecipeType.SPICE_RUB)
        val scored = suggestion(recipe(10, "Pork chops", RecipeType.MAIN)).let {
            it.copy(match = it.match.copy(seasoning = RecipeScaler.scale(rub, emptyList(), 2)))
        }

        val card = (kitchenState(listOf(scored)).toTodayUiState(RecipeTypeFilter.ALL, emptySet()) as TodayUiState.Loaded)
            .sections.first { it.bucket == Bucket.READY }.cards.single()

        assertEquals("Cajun rub", card.seasoning)
        // Cooked it cooks it with that rub (#389).
        assertEquals(20L, card.seasoningId)
    }

    @Test
    fun `a card matched alone names no seasoning`() {
        val card = (kitchenState(listOf(suggestion(recipe(10, "Plain", RecipeType.MAIN)))).toTodayUiState(RecipeTypeFilter.ALL, emptySet()) as TodayUiState.Loaded)
            .sections.first { it.bucket == Bucket.READY }.cards.single()

        assertEquals(null, card.seasoning)
        assertEquals(null, card.seasoningId)
    }

    @Test
    fun `an Almost card can ask about its first missing line, any other card about none (#50 AC1)`() {
        val recipe = recipe(10, "Fried chicken", RecipeType.MAIN)
        val lines = listOf(
            line(recipe.id, 0, chicken, LineStatus.InStock(500.0, 400.0, BaseUnit.GRAM)),
            line(recipe.id, 1, shallot, substitute(shallot, onion)),
            line(recipe.id, 2, buttermilk, LineStatus.Missing),
            line(recipe.id, 3, lemon, LineStatus.Missing),
        )
        fun card(bucket: Bucket): RecipeCard {
            val scored = suggestion(recipe).let { it.copy(match = it.match.copy(lines = lines, bucket = bucket, missing = listOf(buttermilk, lemon))) }
            return (kitchenState(listOf(scored)).toTodayUiState(RecipeTypeFilter.ALL, emptySet()) as TodayUiState.Loaded)
                .sections.first { it.bucket == bucket }.cards.single()
        }

        assertEquals(1002L, card(Bucket.ALMOST).askLineId)
        assertEquals(null, card(Bucket.NEEDS_SHOPPING).askLineId)
    }

    private fun substitute(of: Ingredient, vararg parts: Ingredient) = LineStatus.Substitute(
        option = SubstituteOption(
            substitution = Substitution(id = of.id, ingredientId = of.id, originalAmount = 1.0, originalUnit = "each", source = SubstitutionSource.USER),
            forIngredientId = of.id,
            amount = 1.0,
            unit = "each",
            parts = emptyList(),
            reversed = false,
        ),
        parts = parts.map { SubstitutePart(it, 1.0, it.baseUnit, 1.0, "each", null, needsThaw = false) },
        note = null,
        alternatives = emptyList(),
        original = LineStatus.Missing,
    )

    private fun line(recipeId: Long, position: Int, ingredient: Ingredient, status: LineStatus): LineMatch {
        val amount = LineAmount.Base(1.0, ingredient.baseUnit)
        val source = RecipeLine(
            RecipeIngredient(id = recipeId * 100 + position, recipeId = recipeId, position = position, originalText = ingredient.name, ingredientId = ingredient.id, amount = 1.0),
            ingredient,
            amount,
        )
        return LineMatch(ScaledLine(source, 1.0, null, "1", false, amount, amount), status, optional = false, needsThaw = false, reserved = emptyList())
    }
}
