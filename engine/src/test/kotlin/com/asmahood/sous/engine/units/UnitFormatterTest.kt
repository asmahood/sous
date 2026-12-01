package com.asmahood.sous.engine.units

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class UnitFormatterTest {

    @ParameterizedTest(name = "{0} {1} -> {2}")
    @CsvSource(
        "1500, g, 1.5 kg",
        "1000, grams, 1 kg",
        "1234.5, g, 1.23 kg",
        "0.75, kg, 750 g",
        "250, g, 250 g",
        "12.5, g, 12.5 g",
        "2.345, g, 2.35 g",
        "500, mg, 0.5 g",
        "1250, ml, 1.25 L",
        "0.5, l, 500 ml",
        "33.333, ml, 33.3 ml",
        "24, oz, 1.5 lb",
        "0.25, lb, 4 oz",
        "8, ounces, 8 oz",
        "999.7, g, 1 kg",
        "999.4, ml, 999 ml",
        "15.99, oz, 1 lb",
        "4, mg, 0.004 g",
        "0.123, g, 0.12 g",
    )
    fun `metric and weight units promote and demote`(amount: Double, unit: String, expected: String) {
        UnitFormatter.format(amount, unit) shouldBe expected
    }

    @ParameterizedTest(name = "{0} {1} -> {2}")
    @CsvSource(
        "0.33, cup, ⅓ cup",
        "0.66, cups, ⅔ cup",
        "0.25, cup, ¼ cup",
        "1, cup, 1 cup",
        "1.5, cup, 1½ cups",
        "2.75, cups, 2¾ cups",
        "3, cups, 3 cups",
        "0.5, tbsp, 1½ tsp",
        "2, tbsp, 2 tbsp",
        "4, tbsp, ¼ cup",
        "8, tbsp, ½ cup",
        "3.4, tbsp, 3½ tbsp",
        "0.125, tsp, ⅛ tsp",
        "0.3, tsp, ¼ tsp",
        "0.01, tsp, ⅛ tsp",
        "2.9, tsp, 3 tsp",
        "1.97, cup, 2 cups",
        "1.03, cup, 1 cup",
    )
    fun `kitchen measures use fractions and the most readable spoon or cup`(amount: Double, unit: String, expected: String) {
        UnitFormatter.format(amount, unit) shouldBe expected
    }

    @Test
    fun `zero stays zero`() {
        UnitFormatter.format(0.0, "cup") shouldBe "0 tsp"
        UnitFormatter.format(0.0, "g") shouldBe "0 g"
    }

    @Test
    fun `named units keep their written unit and use a fraction when one is close`() {
        UnitFormatter.format(1.5, "cloves") shouldBe "1½ cloves"
        UnitFormatter.format(0.5, "egg") shouldBe "½ egg"
        UnitFormatter.format(0.334, "bulb") shouldBe "⅓ bulb"
        UnitFormatter.format(0.1, "bulb") shouldBe "0.1 bulb"
        UnitFormatter.format(0.01, "bulb") shouldBe "0.01 bulb"
        UnitFormatter.format(0.0, "bulb") shouldBe "0 bulb"
        UnitFormatter.format(2.0, " Breasts ") shouldBe "2 Breasts"
    }

    @Test
    fun `a plain count has no unit`() {
        UnitFormatter.format(3.0, null) shouldBe "3"
        UnitFormatter.format(2.5, "") shouldBe "2½"
        UnitFormatter.format(1.37, null) shouldBe "1.37"
    }

    @Test
    fun `negative or non finite amounts are rejected`() {
        shouldThrow<IllegalArgumentException> { UnitFormatter.format(-1.0, "g") }
        shouldThrow<IllegalArgumentException> { UnitFormatter.format(Double.NaN, "g") }
    }
}
