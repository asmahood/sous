package com.asmahood.sous.engine.nutrition

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.snapshot.RecipeLine
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class RecipeNutritionTest {

    private fun line(id: Long): RecipeLine {
        val ingredient = Ingredient(
            id = id,
            name = "Ingredient $id",
            categoryId = 1,
            trackingMode = TrackingMode.LEVEL,
            baseUnit = BaseUnit.GRAM,
            usualLocation = Location.PANTRY,
            shelfLifeSource = ShelfLifeSource.CUSTOM,
        )
        val line = RecipeIngredient(id = id, recipeId = id, position = 0, originalText = "", ingredientId = id)
        return RecipeLine.of(line, ingredient, emptyList())
    }

    private fun nutrition(
        values: Map<Nutrient, NutrientValue>,
        uncounted: List<UncountedLine> = emptyList(),
        optional: List<RecipeLine> = emptyList(),
        saltToTaste: Boolean = false,
        isMain: Boolean = false,
    ) = RecipeNutrition(
        perServing = NutritionFacts(values),
        uncounted = uncounted,
        optional = optional,
        saltToTaste = saltToTaste,
        isMain = isMain,
        proteinThresholdGrams = 20,
    )

    @Test
    fun `adding a seasoning sums values and ANDs completeness`() {
        val base = nutrition(
            mapOf(
                Nutrient.SODIUM to NutrientValue(300.0),
                Nutrient.IRON to NutrientValue(1.0, complete = false),
            ),
            isMain = true,
        )
        val rub = nutrition(
            mapOf(
                Nutrient.SODIUM to NutrientValue(400.0, complete = false),
                Nutrient.IRON to NutrientValue(0.5),
                Nutrient.FIBRE to NutrientValue(1.0),
            ),
        )

        val paired = base + rub

        paired.perServing.amount(Nutrient.SODIUM) shouldBe 700.0
        paired.perServing.isComplete(Nutrient.SODIUM).shouldBeFalse()
        paired.perServing.amount(Nutrient.IRON) shouldBe 1.5
        paired.perServing.isComplete(Nutrient.IRON).shouldBeFalse()
        paired.isMain.shouldBeTrue()
        // 700 mg sodium is 30.4% DV: a caution even on a Main, which neither part earns alone.
        base.badges.contains(NutritionBadge.CAUTION_SODIUM).shouldBeFalse()
        paired.badges shouldContainExactly listOf(NutritionBadge.CAUTION_SODIUM)
    }

    @Test
    fun `a nutrient one side lacks is present but incomplete, and absent on both stays absent`() {
        val base = nutrition(mapOf(Nutrient.SODIUM to NutrientValue(300.0)))
        val rub = nutrition(mapOf(Nutrient.SODIUM to NutrientValue(100.0), Nutrient.FIBRE to NutrientValue(1.0)))

        val paired = base + rub

        paired.perServing.amount(Nutrient.SODIUM) shouldBe 400.0
        paired.perServing.isComplete(Nutrient.SODIUM).shouldBeTrue()
        paired.perServing.amount(Nutrient.FIBRE) shouldBe 1.0
        paired.perServing.isComplete(Nutrient.FIBRE).shouldBeFalse()
        (rub + base).perServing.isComplete(Nutrient.FIBRE).shouldBeFalse()
        paired.perServing.values.keys.toList() shouldContainExactly listOf(Nutrient.SODIUM, Nutrient.FIBRE)
    }

    @Test
    fun `uncounted lines on either side make every added nutrient incomplete`() {
        val values = mapOf(Nutrient.CHOLESTEROL to NutrientValue(0.0))
        val complete = nutrition(values)
        val incomplete = nutrition(values, uncounted = listOf(UncountedLine(line(1), UncountedReason.TO_TASTE)))

        (complete + complete).perServing.isComplete(Nutrient.CHOLESTEROL).shouldBeTrue()
        (complete + incomplete).perServing.isComplete(Nutrient.CHOLESTEROL).shouldBeFalse()
        (incomplete + complete).perServing.isComplete(Nutrient.CHOLESTEROL).shouldBeFalse()
        (complete + incomplete).perServing.amount(Nutrient.CHOLESTEROL) shouldBe 0.0
    }

    @Test
    fun `adding a seasoning appends its uncounted and optional lines and its salt`() {
        val baseUncounted = UncountedLine(line(1), UncountedReason.NO_NUTRITION)
        val rubUncounted = UncountedLine(line(2), UncountedReason.TO_TASTE)
        val base = nutrition(emptyMap(), uncounted = listOf(baseUncounted), optional = listOf(line(3)))
        val rub = nutrition(emptyMap(), uncounted = listOf(rubUncounted), optional = listOf(line(4)), saltToTaste = true)

        val paired = base + rub

        paired.uncounted shouldContainExactly listOf(baseUncounted, rubUncounted)
        paired.optional shouldContainExactly listOf(line(3), line(4))
        paired.saltToTaste.shouldBeTrue()
        paired.isIncomplete.shouldBeTrue()
        nutrition(emptyMap()).plus(nutrition(emptyMap())).isIncomplete.shouldBeFalse()
    }
}
