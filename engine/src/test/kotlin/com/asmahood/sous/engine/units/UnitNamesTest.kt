package com.asmahood.sous.engine.units

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class UnitNamesTest {

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(
        "g, g", "G, g", "gram, g", "grams, g", "Grammes, g", "gr, g", "gs, g",
        "kg, kg", "KG, kg", "kgs, kg", "kilo, kg", "kilograms, kg",
        "mg, mg", "milligrams, mg",
        "oz, oz", "oz., oz", "ounces, oz",
        "lb, lb", "lbs, lb", "LBS., lb", "pound, lb", "pounds, lb",
        "ml, ml", "mL, ml", "millilitres, ml", "milliliter, ml", "cc, ml",
        "l, l", "L, l", "litre, l", "liters, l",
        "tsp, tsp", "tsps, tsp", "teaspoon, tsp", "Teaspoons, tsp", "t, tsp", "ts, tsp",
        "tbsp, tbsp", "Tbsp, tbsp", "tbsps, tbsp", "tbs, tbsp", "tbl, tbsp", "tablespoons, tbsp",
        "T, tbsp", "T., tbsp", "Tb, tbsp", "Tbs, tbsp",
        "cup, cup", "cups, cup", "Cups, cup", "c, cup", "C, cup",
    )
    fun `global units normalise to their symbol`(written: String, expected: String) {
        UnitNames.normalise(written) shouldBe expected
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(
        "clove, clove", "cloves, clove", "Cloves, clove", "breasts, breast",
        "bunches, bunch", "dashes, dash", "boxes, box", "glasses, glass",
        "berries, berry", "leaves, leaf", "loaves, loaf", "halves, half",
        "slices, slice", "packages, package", "glass, glass", "bulb, bulb",
        "sizes, size", "size, size", "cookies, cookie", "cookie, cookie",
        "brownies, brownie", "smoothies, smoothie", "pies, pie",
        "potatoes, potato", "tomatoes, tomato", "chilies, chili", "dozen, dozen",
    )
    fun `named units normalise to a lowercase singular`(written: String, expected: String) {
        UnitNames.normalise(written) shouldBe expected
    }

    @Test
    fun `whitespace is trimmed and collapsed and the last word is singularised`() {
        UnitNames.normalise("  large   Cloves ") shouldBe "large clove"
    }

    @Test
    fun `blank or missing units normalise to null`() {
        UnitNames.normalise(null) shouldBe null
        UnitNames.normalise("") shouldBe null
        UnitNames.normalise("   ") shouldBe null
        UnitNames.normalise(".") shouldBe null
    }

    @Test
    fun `single letters other than t and c are left alone`() {
        UnitNames.normalise("s") shouldBe "s"
    }

    @Test
    fun `global units are looked up by normalised symbol`() {
        GlobalUnit.of("cup") shouldBe GlobalUnit.CUP
        GlobalUnit.of("clove") shouldBe null
        GlobalUnit.of(null) shouldBe null
    }
}
