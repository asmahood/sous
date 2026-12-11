package com.asmahood.sous.engine.nutrition

import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.model.NutritionSource
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class IngredientFactsTest {

    /** Roughly raw broccoli. */
    private val broccoli = IngredientNutrition(
        ingredientId = 1,
        servingGrams = 50.0,
        caloriesKcal = 34.0,
        fibreG = 2.6,
        proteinG = 2.8,
        calciumMg = 47.0,
        sodiumMg = 33.0,
        source = NutritionSource.SEED,
    )

    @Test
    fun `per 100 g facts hold the reported nutrients, complete`() {
        IngredientFacts.per100g(broccoli).values shouldContainExactly mapOf(
            Nutrient.CALORIES to NutrientValue(34.0),
            Nutrient.SODIUM to NutrientValue(33.0),
            Nutrient.FIBRE to NutrientValue(2.6),
            Nutrient.PROTEIN to NutrientValue(2.8),
            Nutrient.CALCIUM to NutrientValue(47.0),
        )
    }

    @Test
    fun `per serving facts scale by the typical serving`() {
        val facts = IngredientFacts.perServing(broccoli).shouldNotBeNull()
        facts.amount(Nutrient.CALORIES) shouldBe 17.0
        facts.amount(Nutrient.FIBRE)!! shouldBe (1.3 plusOrMinus 1e-9)
        facts.isComplete(Nutrient.FIBRE) shouldBe true
        facts.amount(Nutrient.IRON).shouldBeNull()
    }

    @Test
    fun `without a typical serving there are per 100 g facts only and no badges`() {
        val noServing = broccoli.copy(servingGrams = null, fibreG = 20.0)
        IngredientFacts.perServing(noServing).shouldBeNull()
        IngredientFacts.badges(noServing, proteinThresholdGrams = 20).shouldBeEmpty()
        IngredientFacts.per100g(noServing).amount(Nutrient.FIBRE) shouldBe 20.0
    }

    @Test
    fun `a serving of 0 g or less counts as no serving`() {
        listOf(0.0, -50.0).forEach { grams ->
            val bad = broccoli.copy(servingGrams = grams, fibreG = 20.0)
            IngredientFacts.perServing(bad).shouldBeNull()
            IngredientFacts.badges(bad, proteinThresholdGrams = 20).shouldBeEmpty()
        }
    }

    @Test
    fun `badges use the per serving amounts`() {
        // 8.4 g fibre per 100 g is 4.2 g (exactly 15% DV) per 50 g serving.
        val fibreAt15 = broccoli.copy(fibreG = 8.4)
        IngredientFacts.badges(fibreAt15, proteinThresholdGrams = 20) shouldContainExactly
            listOf(NutritionBadge.HIGH_FIBRE)
        IngredientFacts.badges(broccoli, proteinThresholdGrams = 20).shouldBeEmpty()
    }

    @Test
    fun `ingredient cautions use the 15 percent rule`() {
        // 690 mg sodium per 100 g is 345 mg (exactly 15% DV) per 50 g serving.
        val salty = broccoli.copy(sodiumMg = 690.0)
        IngredientFacts.badges(salty, proteinThresholdGrams = 20) shouldContainExactly
            listOf(NutritionBadge.CAUTION_SODIUM)
    }

    @Test
    fun `ingredient protein badge follows the threshold per serving`() {
        val chicken = IngredientNutrition(
            ingredientId = 2,
            servingGrams = 100.0,
            proteinG = 21.0,
            source = NutritionSource.SEED,
        )
        IngredientFacts.badges(chicken, proteinThresholdGrams = 20) shouldContainExactly
            listOf(NutritionBadge.HIGH_PROTEIN)
        IngredientFacts.badges(chicken, proteinThresholdGrams = 25).shouldBeEmpty()
    }
}
