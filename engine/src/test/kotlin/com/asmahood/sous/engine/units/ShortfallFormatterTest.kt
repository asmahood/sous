package com.asmahood.sous.engine.units

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.units.ShortfallFormatter.Rounding
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class ShortfallFormatterTest {

    private fun counted(amount: Double, unit: String? = "carton", rounding: Rounding = Rounding.SHORTFALL) =
        ShortfallFormatter.format(amount, BaseUnit.EACH, unit, rounding)

    @ParameterizedTest(name = "{0} {1} short -> {2}")
    @CsvSource(
        "1.11, carton, 2 cartons",
        "0.3, can, ⅓ can",
        "0.26, can, ¼ can",
        "0.28, can, ⅓ can",
        "0.7, can, ¾ can",
        "0.9, carton, 1 carton",
        "0.1, carton, ¼ carton",
        "1, carton, 1 carton",
        "1.01, carton, 1 carton",
        "2.01, egg, 2 eggs",
        "2.4, bunch, 3 bunches",
        "3, potato, 3 potatoes",
    )
    fun `a shortfall reads as a fraction below 1 and a whole count from 1`(amount: Double, unit: String, expected: String) {
        counted(amount, unit) shouldBe expected
    }

    @ParameterizedTest(name = "{0} needed -> {1}")
    @CsvSource(
        "1.11, 1¼ cartons",
        "2.4, 2½ cartons",
        "0.6, ⅔ carton",
        "1.8, 2 cartons",
        "3, 3 cartons",
    )
    fun `a needed amount rounds up to the next whole or fraction`(amount: Double, expected: String) {
        counted(amount, rounding = Rounding.UP) shouldBe expected
    }

    @ParameterizedTest(name = "{0} had -> {1}")
    @CsvSource(
        "0.9, ¾ carton",
        "1, 1 carton",
        "1.11, 1 carton",
        "0.99, 1 carton",
        "2.6, 2½ cartons",
    )
    fun `an amount on hand rounds down to a whole or fraction`(amount: Double, expected: String) {
        counted(amount, rounding = Rounding.DOWN) shouldBe expected
    }

    @Test
    fun `an amount on hand under a quarter reads as it is`() {
        counted(0.1, rounding = Rounding.DOWN) shouldBe "0.1 carton"
    }

    @ParameterizedTest(name = "{0} to buy -> {1}")
    @CsvSource(
        "0.3, 1 carton",
        "1.11, 2 cartons",
        "2, 2 cartons",
        "2.01, 2 cartons",
    )
    fun `an amount to buy rounds up to a whole count`(amount: Double, expected: String) {
        counted(amount, rounding = Rounding.WHOLE) shouldBe expected
    }

    @Test
    fun `a count without a unit name is a bare number`() {
        counted(1.11, unit = null) shouldBe "2"
        counted(0.3, unit = " ") shouldBe "⅓"
    }

    @Test
    fun `grams and millilitres keep their formatting`() {
        ShortfallFormatter.format(1234.5, BaseUnit.GRAM, null) shouldBe "1.23 kg"
        ShortfallFormatter.format(33.333, BaseUnit.MILLILITRE, "carton") shouldBe "33.3 ml"
    }
}
