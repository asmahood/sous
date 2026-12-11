package com.asmahood.sous.engine.nutrition

import com.asmahood.sous.engine.model.Nutrient
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class NutritionBadgesTest {

    private fun facts(vararg values: Pair<Nutrient, Double>) =
        NutritionFacts(values.associate { (n, a) -> n to NutrientValue(a) })

    private fun badges(vararg values: Pair<Nutrient, Double>, isMain: Boolean = false, threshold: Int = 20) =
        NutritionBadges.of(facts(*values), isMain, threshold)

    /** Each %-DV badge with the amount that is exactly 15% and 30% of its Daily Value. */
    private val percentBadges = listOf(
        Triple(NutritionBadge.HIGH_FIBRE, 4.2, 8.4),
        Triple(NutritionBadge.HIGH_IRON, 2.7, 5.4),
        Triple(NutritionBadge.HIGH_CALCIUM, 195.0, 390.0),
        Triple(NutritionBadge.CAUTION_SODIUM, 345.0, 690.0),
        Triple(NutritionBadge.CAUTION_SUGARS, 15.0, 30.0),
        Triple(NutritionBadge.CAUTION_SAT_FAT, 3.0, 6.0),
    )

    @Test
    fun `each percent-DV badge shows at exactly 15 percent but not just under`() {
        percentBadges.forEach { (badge, at15, _) ->
            badges(badge.nutrient to at15) shouldContainExactly listOf(badge)
            badges(badge.nutrient to at15 * 0.999).shouldBeEmpty()
        }
    }

    @Test
    fun `High in uses 15 percent for a Main too`() {
        percentBadges.filter { it.first.kind == BadgeKind.HIGH_IN }.forEach { (badge, at15, _) ->
            badges(badge.nutrient to at15, isMain = true) shouldContainExactly listOf(badge)
        }
    }

    @Test
    fun `cautions on a Main show at exactly 30 percent but not just under`() {
        percentBadges.filter { it.first.kind == BadgeKind.CAUTION }.forEach { (badge, at15, at30) ->
            badges(badge.nutrient to at30, isMain = true) shouldContainExactly listOf(badge)
            badges(badge.nutrient to at30 * 0.999, isMain = true).shouldBeEmpty()
            badges(badge.nutrient to at15, isMain = true).shouldBeEmpty()
        }
    }

    @Test
    fun `an amount summed to exactly 15 percent meets the threshold despite rounding error`() {
        val fibre = 0.1 + 0.2 + 3.9 // 4.2 with floating-point error
        badges(Nutrient.FIBRE to fibre) shouldContainExactly listOf(NutritionBadge.HIGH_FIBRE)
    }

    @Test
    fun `protein shows at exactly the threshold but not just under`() {
        badges(Nutrient.PROTEIN to 20.0) shouldContainExactly listOf(NutritionBadge.HIGH_PROTEIN)
        badges(Nutrient.PROTEIN to 19.99).shouldBeEmpty()
        badges(Nutrient.PROTEIN to 20.0, isMain = true) shouldContainExactly listOf(NutritionBadge.HIGH_PROTEIN)
    }

    @Test
    fun `protein follows a custom threshold`() {
        badges(Nutrient.PROTEIN to 20.0, threshold = 25).shouldBeEmpty()
        badges(Nutrient.PROTEIN to 25.0, threshold = 25) shouldContainExactly listOf(NutritionBadge.HIGH_PROTEIN)
        badges(Nutrient.PROTEIN to 12.0, threshold = 10) shouldContainExactly listOf(NutritionBadge.HIGH_PROTEIN)
    }

    @Test
    fun `badges come in declaration order, High in first`() {
        badges(
            Nutrient.SAT_TRANS_FAT to 10.0,
            Nutrient.SODIUM to 1_000.0,
            Nutrient.PROTEIN to 30.0,
            Nutrient.SUGARS to 40.0,
            Nutrient.CALCIUM to 500.0,
            Nutrient.IRON to 5.0,
            Nutrient.FIBRE to 10.0,
        ) shouldContainExactly NutritionBadge.entries
    }

    @Test
    fun `High in badges are declared before cautions`() {
        NutritionBadge.entries.map { it.kind } shouldBe
            List(4) { BadgeKind.HIGH_IN } + List(3) { BadgeKind.CAUTION }
    }

    @Test
    fun `an unreported nutrient earns no badge`() {
        NutritionBadges.of(NutritionFacts(emptyMap()), isMain = false, proteinThresholdGrams = 20).shouldBeEmpty()
    }

    @Test
    fun `nutrients without a badge rule earn none however high`() {
        badges(
            Nutrient.CALORIES to 2_000.0,
            Nutrient.FAT to 75.0,
            Nutrient.CHOLESTEROL to 500.0,
            Nutrient.CARBOHYDRATE to 300.0,
            Nutrient.POTASSIUM to 3_400.0,
        ).shouldBeEmpty()
    }

    @Test
    fun `an incomplete amount still earns a badge from the counted part`() {
        val facts = NutritionFacts(
            mapOf(
                Nutrient.FIBRE to NutrientValue(5.0, complete = false),
                Nutrient.SODIUM to NutrientValue(400.0, complete = false),
            ),
        )
        NutritionBadges.of(facts, isMain = false, proteinThresholdGrams = 20) shouldContainExactly
            listOf(NutritionBadge.HIGH_FIBRE, NutritionBadge.CAUTION_SODIUM)
    }

    @Test
    fun `facts report amount, completeness and percent DV`() {
        val facts = NutritionFacts(
            mapOf(
                Nutrient.SODIUM to NutrientValue(1_150.0, complete = false),
                Nutrient.PROTEIN to NutrientValue(12.0),
            ),
        )
        facts.amount(Nutrient.SODIUM) shouldBe 1_150.0
        facts.isComplete(Nutrient.SODIUM) shouldBe false
        facts.percentDv(Nutrient.SODIUM) shouldBe 50.0
        facts.isComplete(Nutrient.PROTEIN) shouldBe true
        facts.percentDv(Nutrient.PROTEIN).shouldBeNull()
        facts.amount(Nutrient.IRON).shouldBeNull()
        facts.isComplete(Nutrient.IRON) shouldBe false
        facts.percentDv(Nutrient.IRON).shouldBeNull()
    }

    @Test
    fun `a protein threshold below 1 g is rejected`() {
        shouldThrow<IllegalArgumentException> { badges(Nutrient.PROTEIN to 0.0, threshold = 0) }
    }
}
