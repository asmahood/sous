package com.asmahood.sous.engine.nutrition

import com.asmahood.sous.engine.model.Nutrient
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class DailyValuesTest {

    @Test
    fun `Daily Values match Health Canada's table`() {
        DailyValues.of(Nutrient.FAT) shouldBe 75.0
        DailyValues.of(Nutrient.SAT_TRANS_FAT) shouldBe 20.0
        DailyValues.of(Nutrient.SODIUM) shouldBe 2_300.0
        DailyValues.of(Nutrient.FIBRE) shouldBe 28.0
        DailyValues.of(Nutrient.SUGARS) shouldBe 100.0
        DailyValues.of(Nutrient.POTASSIUM) shouldBe 3_400.0
        DailyValues.of(Nutrient.CALCIUM) shouldBe 1_300.0
        DailyValues.of(Nutrient.IRON) shouldBe 18.0
    }

    @Test
    fun `calories, cholesterol, carbohydrate and protein have no Daily Value`() {
        listOf(Nutrient.CALORIES, Nutrient.CHOLESTEROL, Nutrient.CARBOHYDRATE, Nutrient.PROTEIN).forEach {
            DailyValues.of(it).shouldBeNull()
            DailyValues.percentDv(it, 50.0).shouldBeNull()
        }
    }

    @Test
    fun `percentDv is the amount over the Daily Value, unrounded`() {
        DailyValues.percentDv(Nutrient.SODIUM, 1_150.0) shouldBe 50.0
        DailyValues.percentDv(Nutrient.FAT, 10.0)!! shouldBe (13.333 plusOrMinus 0.001)
        DailyValues.percentDv(Nutrient.IRON, 0.0) shouldBe 0.0
        DailyValues.percentDv(Nutrient.CALCIUM, 2_600.0) shouldBe 200.0
    }
}
