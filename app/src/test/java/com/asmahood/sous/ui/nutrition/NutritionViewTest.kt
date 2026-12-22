package com.asmahood.sous.ui.nutrition

import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.nutrition.NutrientValue
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.engine.nutrition.NutritionFacts
import com.asmahood.sous.engine.nutrition.RecipeNutrition
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class NutritionViewTest {

    private fun nutrition(values: Map<Nutrient, NutrientValue>) = RecipeNutrition(
        perServing = NutritionFacts(values),
        uncounted = emptyList(),
        optional = emptyList(),
        saltToTaste = false,
        isMain = false,
        proteinThresholdGrams = 20,
    )

    @Test
    fun `cards show up to two badges, High in first`() {
        assertEquals(
            listOf(NutritionBadge.HIGH_FIBRE, NutritionBadge.HIGH_PROTEIN),
            cardBadges(listOf(NutritionBadge.CAUTION_SODIUM, NutritionBadge.HIGH_FIBRE, NutritionBadge.HIGH_PROTEIN)),
        )
        assertEquals(
            listOf(NutritionBadge.HIGH_IRON, NutritionBadge.CAUTION_SODIUM),
            cardBadges(listOf(NutritionBadge.CAUTION_SODIUM, NutritionBadge.CAUTION_SUGARS, NutritionBadge.HIGH_IRON)),
        )
        assertEquals(emptyList<NutritionBadge>(), cardBadges(emptyList()))
    }

    @Test
    fun `a preferred badge shows first, ahead of other High in badges (#368)`() {
        val smoothie = listOf(NutritionBadge.HIGH_FIBRE, NutritionBadge.HIGH_CALCIUM, NutritionBadge.HIGH_PROTEIN, NutritionBadge.CAUTION_SUGARS)
        assertEquals(listOf(NutritionBadge.HIGH_FIBRE, NutritionBadge.HIGH_CALCIUM), cardBadges(smoothie))
        assertEquals(
            listOf(NutritionBadge.HIGH_PROTEIN, NutritionBadge.HIGH_FIBRE),
            cardBadges(smoothie, prefer = setOf(NutritionBadge.HIGH_PROTEIN)),
        )
        assertEquals(listOf(NutritionBadge.HIGH_FIBRE), cardBadges(listOf(NutritionBadge.HIGH_FIBRE), prefer = setOf(NutritionBadge.HIGH_PROTEIN)))
    }

    @Test
    fun `amounts are whole for kcal and mg, one decimal under 10 g`() {
        assertEquals("452", formatNutrientAmount(Nutrient.CALORIES, 451.6))
        assertEquals("750", formatNutrientAmount(Nutrient.SODIUM, 749.5))
        assertEquals("2.5", formatNutrientAmount(Nutrient.FIBRE, 2.46))
        assertEquals("3", formatNutrientAmount(Nutrient.SUGARS, 3.0))
        assertEquals("0", formatNutrientAmount(Nutrient.FAT, 0.0))
        assertEquals("63", formatNutrientAmount(Nutrient.PROTEIN, 62.5))
    }

    @Test
    fun `rows in Nutrition Facts order with percent DV, absent as not reported, incomplete amounts kept`() {
        val view = nutrition(
            mapOf(
                Nutrient.FIBRE to NutrientValue(7.0, complete = false),
                Nutrient.PROTEIN to NutrientValue(25.0),
            ),
        ).toView("Cajun rub")
        assertTrue(view.hasData)
        assertEquals(Nutrient.CALORIES, view.rows.first().nutrient)
        assertEquals(12, view.rows.size)
        assertEquals(NutrientRow(Nutrient.FIBRE, 7.0, 25), view.rows.single { it.nutrient == Nutrient.FIBRE })
        assertEquals(NutrientRow(Nutrient.PROTEIN, 25.0, null), view.rows.single { it.nutrient == Nutrient.PROTEIN })
        assertEquals(NutrientRow(Nutrient.SODIUM, null, null), view.rows.single { it.nutrient == Nutrient.SODIUM })
        assertEquals(listOf(NutritionBadge.HIGH_FIBRE, NutritionBadge.HIGH_PROTEIN), view.badges)
        assertEquals("Cajun rub", view.seasoningName)
    }

    @Test
    fun `nothing reported means no rows and no badges`() {
        val view = nutrition(emptyMap()).toView()
        assertFalse(view.hasData)
        assertTrue(view.rows.isEmpty())
        assertTrue(view.badges.isEmpty())
    }
}
