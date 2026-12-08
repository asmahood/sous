package com.asmahood.sous.engine.units

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.units.ConversionResult.Converted
import com.asmahood.sous.engine.units.ConversionResult.NeedsConversion
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test

class UnitConverterTest {

    private fun ingredient(id: Long, baseUnit: BaseUnit, eachUnitName: String? = null) = Ingredient(
        id = id,
        name = "Ingredient $id",
        categoryId = 1,
        trackingMode = TrackingMode.EXACT,
        baseUnit = baseUnit,
        eachUnitName = eachUnitName,
        usualLocation = Location.PANTRY,
        shelfLifeSource = ShelfLifeSource.FOODKEEPER,
    )

    private fun units(ingredient: Ingredient, vararg pairs: Pair<String, Double>) =
        pairs.map { (unit, factor) -> IngredientUnit(ingredientId = ingredient.id, unit = unit, factor = factor) }

    // Shapes taken from the seed catalog (seed/units.csv).
    private val water = ingredient(1, BaseUnit.MILLILITRE)
    private val rice = ingredient(2, BaseUnit.GRAM)
    private val garlic = ingredient(3, BaseUnit.EACH, eachUnitName = "bulb")
    private val garlicUnits = units(garlic, "clove" to 0.1, "g" to 1.0 / 50)
    private val chicken = ingredient(4, BaseUnit.GRAM)
    private val chickenUnits = units(chicken, "breast" to 250.0)
    private val flour = ingredient(5, BaseUnit.GRAM)
    private val flourUnits = units(flour, "ml" to 0.53, "cup" to 125.0)
    private val butter = ingredient(6, BaseUnit.GRAM)
    private val butterUnits = units(butter, "tbsp" to 14.0, "block" to 454.0)
    private val oliveOil = ingredient(7, BaseUnit.MILLILITRE)
    private val oliveOilUnits = units(oliveOil, "g" to 1.09)
    private val egg = ingredient(8, BaseUnit.EACH, eachUnitName = "egg")

    private fun convert(amount: Double, unit: String?, ingredient: Ingredient, units: List<IngredientUnit> = emptyList()) =
        UnitConverter.toBase(amount, unit, ingredient, units)

    private fun ConversionResult.amount(): Double = shouldBeInstanceOf<Converted>().amount

    // Global conversions

    @Test
    fun `a cup is a 250 ml Canadian metric cup`() {
        convert(1.0, "cup", water) shouldBe Converted(250.0, BaseUnit.MILLILITRE)
        convert(2.0, "cups", water).amount() shouldBe 500.0
    }

    @Test
    fun `spoons and litres convert to millilitres`() {
        convert(2.0, "tbsp", water).amount() shouldBe 30.0
        convert(3.0, "tsp", water).amount() shouldBe 15.0
        convert(1.5, "L", water).amount() shouldBe 1500.0
        convert(40.0, "ml", water).amount() shouldBe 40.0
    }

    @Test
    fun `pounds ounces and kilograms convert to grams`() {
        convert(1.0, "lb", rice) shouldBe Converted(453.59237, BaseUnit.GRAM)
        convert(2.0, "lbs", rice).amount() shouldBe (907.18474 plusOrMinus 1e-9)
        convert(4.0, "oz", rice).amount() shouldBe (113.3980925 plusOrMinus 1e-9)
        convert(1.2, "kg", rice).amount() shouldBe (1200.0 plusOrMinus 1e-9)
        convert(500.0, "mg", rice).amount() shouldBe (0.5 plusOrMinus 1e-12)
        convert(250.0, "grams", rice).amount() shouldBe 250.0
    }

    @Test
    fun `global conversions win over an ingredient unit with the same name`() {
        val odd = units(water, "cup" to 240.0)
        convert(1.0, "cup", water, odd).amount() shouldBe 250.0
    }

    // Ingredient units

    @Test
    fun `a clove is a tenth of a garlic bulb`() {
        val cloves = convert(3.0, "cloves", garlic, garlicUnits).shouldBeInstanceOf<Converted>()
        cloves.amount shouldBe (0.3 plusOrMinus 1e-12)
        cloves.baseUnit shouldBe BaseUnit.EACH
        convert(10.0, "Clove", garlic, garlicUnits).amount() shouldBe (1.0 plusOrMinus 1e-12)
    }

    @Test
    fun `a chicken breast is 250 g`() {
        convert(2.0, "breasts", chicken, chickenUnits) shouldBe Converted(500.0, BaseUnit.GRAM)
    }

    @Test
    fun `stored ingredient units are normalised before matching`() {
        val messy = units(chicken, "Breasts" to 250.0)
        convert(1.0, "breast", chicken, messy).amount() shouldBe 250.0
    }

    @Test
    fun `a named volume unit beats the density`() {
        convert(2.0, "cups", flour, flourUnits).amount() shouldBe 250.0
        convert(1.0, "Tbsp", butter, butterUnits).amount() shouldBe 14.0
    }

    // Each units

    @Test
    fun `the ingredient's own each unit and a plain count are the base`() {
        convert(2.0, "bulbs", garlic, garlicUnits) shouldBe Converted(2.0, BaseUnit.EACH)
        convert(2.0, null, garlic, garlicUnits).amount() shouldBe 2.0
        convert(6.0, "eggs", egg).amount() shouldBe 6.0
        convert(6.0, " ", egg).amount() shouldBe 6.0
    }

    @Test
    fun `a plain count of a gram ingredient needs a conversion`() {
        convert(2.0, null, chicken, chickenUnits) shouldBe NeedsConversion(null, BaseUnit.GRAM)
        convert(1.0, " ", rice) shouldBe NeedsConversion(null, BaseUnit.GRAM)
    }

    // Plain counts of gram and millilitre ingredients

    private val broccoli = ingredient(9, BaseUnit.GRAM).copy(name = "Broccoli")
    private val broccoliUnits = units(broccoli, "head" to 300.0)
    private val chickenBreast = ingredient(10, BaseUnit.GRAM).copy(name = "Chicken breast")
    private val lemonJuice = ingredient(11, BaseUnit.MILLILITRE).copy(name = "Lemon juice")

    @Test
    fun `a plain count uses the ingredient's each unit`() {
        val learned = broccoliUnits + units(broccoli, "each" to 350.0)
        convert(2.0, null, broccoli, learned) shouldBe Converted(700.0, BaseUnit.GRAM)
        convert(1.0, "", broccoli, learned).amount() shouldBe 350.0
        convert(2.0, null, lemonJuice, units(lemonJuice, "Each" to 45.0)) shouldBe Converted(90.0, BaseUnit.MILLILITRE)
    }

    @Test
    fun `the each unit is the name a plain count's answer is saved under`() {
        UnitConverter.PLAIN_COUNT_UNIT shouldBe UnitNames.normalise(UnitConverter.PLAIN_COUNT_UNIT)
        convert(1.0, null, broccoli, broccoliUnits) shouldBe NeedsConversion(null, BaseUnit.GRAM)
        val saved = IngredientUnit(ingredientId = broccoli.id, unit = UnitConverter.PLAIN_COUNT_UNIT, factor = 300.0)
        convert(3.0, null, broccoli, listOf(saved)).amount() shouldBe 900.0
    }

    @Test
    fun `a plain count uses a unit named after the ingredient's last word`() {
        val units = units(chickenBreast, "Breasts" to 250.0)
        convert(2.0, null, chickenBreast, units) shouldBe Converted(500.0, BaseUnit.GRAM)
    }

    @Test
    fun `a plain count prefers the each unit to the last word's unit`() {
        val units = units(chickenBreast, "breast" to 250.0, "each" to 200.0)
        convert(2.0, null, chickenBreast, units).amount() shouldBe 400.0
    }

    @Test
    fun `a plain count needs a conversion when neither unit is known`() {
        convert(1.0, null, broccoli, broccoliUnits) shouldBe NeedsConversion(null, BaseUnit.GRAM)
        convert(1.0, null, chickenBreast, units(chickenBreast, "chicken" to 1500.0)) shouldBe
            NeedsConversion(null, BaseUnit.GRAM)
    }

    @Test
    fun `each written as a unit converts with the each unit`() {
        val learned = units(broccoli, "each" to 300.0)
        convert(2.0, "each", broccoli, learned).amount() shouldBe 600.0
        convert(2.0, "Each", broccoli, learned).amount() shouldBe 600.0
        convert(2.0, "each", broccoli, broccoliUnits) shouldBe NeedsConversion("each", BaseUnit.GRAM)
    }

    @Test
    fun `each is the base of a counted ingredient`() {
        convert(3.0, "each", egg) shouldBe Converted(3.0, BaseUnit.EACH)
        convert(2.0, "each", garlic, garlicUnits).amount() shouldBe 2.0
    }

    // Densities and other cross-dimension bridges

    @Test
    fun `flour density converts millilitres to grams`() {
        convert(100.0, "ml", flour, flourUnits).amount() shouldBe (53.0 plusOrMinus 1e-9)
    }

    @Test
    fun `other volume units reach grams through the density`() {
        convert(1.0, "tbsp", flour, flourUnits).amount() shouldBe (7.95 plusOrMinus 1e-9)
        convert(1.0, "l", flour, flourUnits).amount() shouldBe (530.0 plusOrMinus 1e-9)
    }

    @Test
    fun `a named spoon unit bridges the rest of its dimension`() {
        convert(3.0, "tsp", butter, butterUnits).amount() shouldBe (14.0 plusOrMinus 1e-9)
        convert(1.0, "cup", butter, butterUnits).amount() shouldBe (233.3333333 plusOrMinus 1e-6)
    }

    @Test
    fun `mass reaches millilitres through a grams unit`() {
        convert(100.0, "g", oliveOil, oliveOilUnits).amount() shouldBe (109.0 plusOrMinus 1e-9)
        convert(1.0, "kg", oliveOil, oliveOilUnits).amount() shouldBe (1090.0 plusOrMinus 1e-9)
    }

    @Test
    fun `mass reaches an each base through a grams unit`() {
        convert(100.0, "g", garlic, garlicUnits).amount() shouldBe (2.0 plusOrMinus 1e-12)
        convert(1.0, "lb", garlic, garlicUnits).amount() shouldBe (9.0718474 plusOrMinus 1e-9)
    }

    @Test
    fun `a per-each answer saved as a fraction converts recipe amounts to items`() {
        // "1 can ≈ 400 g" is saved as g worth 1/400 can; "1 can ≈ 1.75 cup" as cup worth 1/1.75 can.
        val beans = ingredient(9, BaseUnit.EACH, eachUnitName = "can")
        val byWeight = units(beans, "g" to 1.0 / 400)
        convert(800.0, "g", beans, byWeight).amount() shouldBe (2.0 plusOrMinus 1e-12)
        convert(1.0, "kg", beans, byWeight).amount() shouldBe (2.5 plusOrMinus 1e-12)
        convert(14.0, "oz", beans, byWeight).amount() shouldBe (0.99223331 plusOrMinus 1e-8)
        val byVolume = units(beans, "cup" to 1.0 / 1.75)
        convert(3.5, "cups", beans, byVolume).amount() shouldBe (2.0 plusOrMinus 1e-12)
        convert(875.0, "ml", beans, byVolume).amount() shouldBe (2.0 plusOrMinus 1e-12)
    }

    // NeedsConversion

    @Test
    fun `an unknown unit needs a conversion`() {
        convert(1.0, "pinches", rice) shouldBe NeedsConversion("pinch", BaseUnit.GRAM)
        convert(1.0, "head", garlic, garlicUnits) shouldBe NeedsConversion("head", BaseUnit.EACH)
    }

    @Test
    fun `cross dimension without a factor needs a conversion`() {
        convert(1.0, "Cups", rice) shouldBe NeedsConversion("cup", BaseUnit.GRAM)
        convert(1.0, "kg", water) shouldBe NeedsConversion("kg", BaseUnit.MILLILITRE)
        convert(1.0, "cup", garlic, garlicUnits) shouldBe NeedsConversion("cup", BaseUnit.EACH)
        convert(1.0, "g", egg) shouldBe NeedsConversion("g", BaseUnit.EACH)
    }

    @Test
    fun `a saved answer to the prompt resolves the next conversion`() {
        val needed = convert(1.0, "cups", rice).shouldBeInstanceOf<NeedsConversion>()
        val saved = IngredientUnit(ingredientId = rice.id, unit = needed.unit!!, factor = 185.0)
        convert(2.0, "cups", rice, listOf(saved)).amount() shouldBe 370.0
    }

    // Arguments

    @Test
    fun `units of another ingredient are rejected`() {
        shouldThrow<IllegalArgumentException> { convert(1.0, "clove", chicken, garlicUnits) }
    }

    @Test
    fun `non finite amounts are rejected`() {
        shouldThrow<IllegalArgumentException> { convert(Double.NaN, "g", rice) }
        shouldThrow<IllegalArgumentException> { convert(Double.POSITIVE_INFINITY, "g", rice) }
    }
}
