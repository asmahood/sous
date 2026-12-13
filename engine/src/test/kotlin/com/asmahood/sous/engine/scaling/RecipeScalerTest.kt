package com.asmahood.sous.engine.scaling

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.snapshot.KitchenBuilder
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.snapshot.RecipeLine
import com.asmahood.sous.engine.snapshot.kitchen
import com.asmahood.sous.engine.units.Plurals
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test

class RecipeScalerTest {

    /** A kitchen holding one recipe of [servings] built by [lines], scaled to [portions]. */
    private fun scaled(
        servings: Int,
        portions: Int,
        lines: KitchenBuilder.RecipeBuilder.(KitchenBuilder) -> Unit,
    ): ScaledRecipe {
        lateinit var recipe: Recipe
        val k = kitchen { recipe = recipe("Dish", servings = servings) { lines(this@kitchen) } }
        return RecipeScaler.scale(k, recipe.id, portions).shouldNotBeNull()
    }

    /** The only line of a one-line recipe. */
    private fun scaledLine(
        servings: Int,
        portions: Int,
        line: KitchenBuilder.RecipeBuilder.(KitchenBuilder) -> Unit,
    ): ScaledLine = scaled(servings, portions, line).lines.single()

    private fun KitchenBuilder.egg(): Ingredient = ingredient("Egg", baseUnit = BaseUnit.EACH, eachUnitName = "egg")

    private fun LineAmount.baseAmount(): Double = shouldBeInstanceOf<LineAmount.Base>().amount

    // ---- Factor ----

    @Test
    fun `the factor is portions over servings`() {
        RecipeScaler.factor(servings = 4, portions = 6) shouldBe 1.5
        RecipeScaler.factor(servings = 3, portions = 3) shouldBe 1.0
    }

    @Test
    fun `servings and portions must be positive`() {
        shouldThrow<IllegalArgumentException> { RecipeScaler.factor(servings = 0, portions = 2) }
        shouldThrow<IllegalArgumentException> { RecipeScaler.factor(servings = 4, portions = 0) }
        shouldThrow<IllegalArgumentException> { scaled(4, -1) { line(it.ingredient("Rice"), 100.0, "g") } }
    }

    // ---- Proportional amounts ----

    @Test
    fun `metric amounts scale and read in a larger unit`() {
        val beef = scaledLine(servings = 2, portions = 4) { line(it.ingredient("Beef"), 750.0, "g") }
        beef.amount shouldBe 1500.0
        beef.unit shouldBe "g"
        beef.display shouldBe "1.5 kg"
        beef.approximate shouldBe false
        beef.base shouldBe LineAmount.Base(1500.0, BaseUnit.GRAM)
        beef.exactBase shouldBe beef.base

        val stock = scaledLine(servings = 2, portions = 6) {
            line(it.ingredient("Stock", baseUnit = BaseUnit.MILLILITRE), 500.0, "ml")
        }
        stock.display shouldBe "1.5 L"
        stock.base shouldBe LineAmount.Base(1500.0, BaseUnit.MILLILITRE)
    }

    @Test
    fun `spoons and cups read as kitchen fractions`() {
        val milk = { amount: Double, unit: String, servings: Int, portions: Int ->
            scaledLine(servings, portions) { line(it.ingredient("Milk", baseUnit = BaseUnit.MILLILITRE), amount, unit) }
        }
        milk(1.0, "cup", 4, 1).display shouldBe "¼ cup"
        milk(0.33, "cup", 1, 1).display shouldBe "⅓ cup"
        milk(1.0, "tbsp", 2, 1).display shouldBe "1½ tsp"
        milk(1.0, "cup", 2, 1).base.baseAmount() shouldBe 125.0
        milk(1.0, "cup", 2, 3).approximate shouldBe false
    }

    @Test
    fun `scaling down shrinks every amount`() {
        val rice = scaledLine(servings = 4, portions = 1) { line(it.ingredient("Rice"), 300.0, "g") }
        rice.display shouldBe "75 g"
        rice.base.baseAmount() shouldBe 75.0
    }

    // ---- Count-style lines ----

    @Test
    fun `a count that scales to a kitchen fraction reads as it, not rounded up`() {
        val eggs = scaledLine(servings = 4, portions = 5) { line(it.egg(), 2.0) }
        eggs.amount shouldBe 2.5
        eggs.unit.shouldBeNull()
        eggs.display shouldBe "2½"
        eggs.approximate shouldBe false
        eggs.base shouldBe LineAmount.Base(2.5, BaseUnit.EACH)
        eggs.exactBase shouldBe LineAmount.Base(2.5, BaseUnit.EACH)
    }

    @Test
    fun `half a can reads as half a can`() {
        val tomatoes = scaledLine(servings = 4, portions = 2) { line(it.ingredient("Crushed tomatoes"), 1.0, "can") }
        tomatoes.amount shouldBe 0.5
        tomatoes.display shouldBe "½ can"
        tomatoes.approximate shouldBe false
    }

    @Test
    fun `a third of an onion reads as a third`() {
        val onion = scaledLine(servings = 3, portions = 1) { line(it.ingredient("Onion"), 1.0) }
        onion.display shouldBe "⅓"
        onion.approximate shouldBe false
    }

    @Test
    fun `a count between kitchen fractions rounds up to the next one and is approximate`() {
        // 6 × 2 / 5 = 2.4: up to 2½, never down to 2⅓.
        val eggs = scaledLine(servings = 5, portions = 2) { line(it.egg(), 6.0) }
        eggs.amount shouldBe 2.5
        eggs.display shouldBe "2½"
        eggs.approximate shouldBe true
        eggs.base shouldBe LineAmount.Base(2.5, BaseUnit.EACH)
        eggs.exactBase.baseAmount() shouldBe (2.4 plusOrMinus 1e-9)
    }

    @Test
    fun `a count below a quarter rounds up to a quarter`() {
        val eggs = scaledLine(servings = 5, portions = 1) { line(it.egg(), 1.0, "egg") }
        eggs.display shouldBe "¼ egg"
        eggs.approximate shouldBe true
    }

    @Test
    fun `a count that scales to a whole number is exact`() {
        val eggs = scaledLine(servings = 4, portions = 3) { line(it.egg(), 4.0, "egg") }
        eggs.display shouldBe "3 eggs"
        eggs.approximate shouldBe false
        eggs.base shouldBe LineAmount.Base(3.0, BaseUnit.EACH)
    }

    @Test
    fun `float noise does not round a whole count up`() {
        // 3 × (2 / 3) is 2.0000000000000004 in floating point.
        val eggs = scaledLine(servings = 3, portions = 2) { line(it.egg(), 3.0) }
        eggs.amount shouldBe 2.0
        eggs.approximate shouldBe false
        eggs.base.baseAmount() shouldBe 2.0
    }

    @Test
    fun `a named unit is a count and its base amount follows the rounding`() {
        // 3 × 4 / 5 = 2.4 cloves, shown as 2½.
        val garlic = scaledLine(servings = 5, portions = 4) {
            val g = it.ingredient("Garlic")
            it.unit(g, "clove", 5.0)
            line(g, 3.0, "clove")
        }
        garlic.amount shouldBe 2.5
        garlic.display shouldBe "2½ cloves"
        garlic.approximate shouldBe true
        garlic.base.baseAmount() shouldBe (12.5 plusOrMinus 1e-9)
        garlic.exactBase.baseAmount() shouldBe (12.0 plusOrMinus 1e-9)
    }

    @Test
    fun `a plain count of a gram ingredient is a count`() {
        val onion = scaledLine(servings = 2, portions = 3) {
            val o = it.ingredient("Onion")
            it.unit(o, "each", 150.0)
            line(o, 1.0)
        }
        onion.display shouldBe "1½"
        onion.approximate shouldBe false
        onion.base shouldBe LineAmount.Base(225.0, BaseUnit.GRAM)
        onion.exactBase shouldBe LineAmount.Base(225.0, BaseUnit.GRAM)
    }

    @Test
    fun `the each unit reads as a plain number`() {
        scaledLine(servings = 1, portions = 2) { line(it.egg(), 2.0, "each") }.display shouldBe "4"
    }

    @Test
    fun `at the recipe's own servings a line stays as written`() {
        val onion = scaledLine(servings = 4, portions = 4) { line(it.ingredient("Onion"), 0.5) }
        onion.amount shouldBe 0.5
        onion.display shouldBe "½"
        onion.approximate shouldBe false

        val garlic = scaledLine(servings = 2, portions = 2) { line(it.ingredient("Garlic"), 1.5, "clove") }
        garlic.display shouldBe "1½ cloves"
    }

    @Test
    fun `count units read singular up to one and plural above`() {
        Plurals.forCount("clove", 1.0) shouldBe "clove"
        Plurals.forCount("clove", 0.5) shouldBe "clove"
        Plurals.forCount("clove", 2.0) shouldBe "cloves"
        Plurals.forCount("berry", 2.0) shouldBe "berries"
        Plurals.forCount("tray", 2.0) shouldBe "trays"
        Plurals.forCount("bunch", 2.0) shouldBe "bunches"
        Plurals.forCount("box", 2.0) shouldBe "boxes"
        Plurals.forCount("leaf", 2.0) shouldBe "leaves"
        Plurals.forCount("small can", 3.0) shouldBe "small cans"
        Plurals.forCount("potato", 2.0) shouldBe "potatoes"
    }

    @Test
    fun `a count unit as written reads normalised`() {
        val garlic = scaledLine(servings = 1, portions = 1) { line(it.ingredient("Garlic"), 1.0, "Cloves") }
        garlic.display shouldBe "1 clove"
        garlic.unit shouldBe "Cloves"
    }

    // ---- Not scaled ----

    @Test
    fun `to taste lines are not scaled`() {
        val salt = scaledLine(servings = 2, portions = 6) { line(it.staple("Salt")) }
        salt.amount.shouldBeNull()
        salt.unit.shouldBeNull()
        salt.display.shouldBeNull()
        salt.approximate shouldBe false
        salt.base shouldBe LineAmount.ToTaste
        salt.exactBase shouldBe LineAmount.ToTaste
    }

    @Test
    fun `a line without a conversion still scales its display`() {
        val flour = scaledLine(servings = 2, portions = 4) { line(it.ingredient("Flour"), 1.0, "cup") }
        flour.display shouldBe "2 cups"
        flour.base shouldBe LineAmount.Unconverted("cup")
        flour.exactBase shouldBe LineAmount.Unconverted("cup")
    }

    @Test
    fun `the saved recipe, its times and its lines are unchanged`() {
        lateinit var recipe: Recipe
        val k = kitchen {
            val beef = ingredient("Beef")
            val egg = egg()
            recipe = recipe("Dish", servings = 4, prepMinutes = 15, cookMinutes = 40) {
                line(beef, 500.0, "g")
                line(egg, 1.0, optional = true)
                line(staple("Salt"))
            }
        }
        val before = k.linesOf(recipe.id)
        val result = RecipeScaler.scale(k, recipe.id, 10).shouldNotBeNull()

        result.recipe shouldBe recipe
        result.recipe.prepMinutes shouldBe 15
        result.recipe.cookMinutes shouldBe 40
        result.portions shouldBe 10
        result.factor shouldBe 2.5
        result.lines.map { it.source } shouldBe before
        k.linesOf(recipe.id) shouldBe before
        result.lines.map { it.display } shouldBe listOf("1.25 kg", "2½", null)
        result.lines[1].source.optional shouldBe true
    }

    @Test
    fun `scaling a missing recipe gives null`() {
        RecipeScaler.scale(kitchen(), recipeId = 99, portions = 2).shouldBeNull()
    }

    @Test
    fun `lines must belong to the recipe`() {
        lateinit var a: Recipe
        lateinit var b: Recipe
        lateinit var k: KitchenSnapshot
        k = kitchen {
            val rice = ingredient("Rice")
            a = recipe("A") { line(rice, 100.0, "g") }
            b = recipe("B")
        }
        shouldThrow<IllegalArgumentException> { RecipeScaler.scale(b, k.linesOf(a.id), 2) }
    }

    @Test
    fun `a line factor must be positive and finite`() {
        lateinit var line: RecipeLine
        kitchen { recipe("A") { line(ingredient("Rice"), 100.0, "g") } }.also { line = it.linesOf(1).single() }
        shouldThrow<IllegalArgumentException> { RecipeScaler.scaleLine(line, 0.0) }
        shouldThrow<IllegalArgumentException> { RecipeScaler.scaleLine(line, Double.POSITIVE_INFINITY) }
    }

    @Test
    fun `a zero amount scales to zero`() {
        val rice = scaledLine(servings = 1, portions = 2) { line(it.egg(), 0.0) }
        rice.display shouldBe "0"
        rice.base.baseAmount() shouldBe 0.0
    }

    @Test
    fun `a recipe line can be built without a snapshot`() {
        lateinit var k: KitchenSnapshot
        k = kitchen {
            val garlic = ingredient("Garlic")
            unit(garlic, "clove", 5.0)
            recipe("A", servings = 2) { line(garlic, 2.0, "clove") }
        }
        val saved = k.linesOf(1).single()
        RecipeLine.of(saved.line, saved.ingredient, k.unitsOf(saved.ingredient.id)) shouldBe saved
        RecipeScaler.scale(k.recipe(1)!!, listOf(saved), 4).lines.single().base.baseAmount() shouldBe 20.0
        shouldThrow<IllegalArgumentException> {
            RecipeLine.of(saved.line, saved.ingredient.copy(id = 9), emptyList())
        }
    }

    // ---- Seasoning (#14 AC5) ----

    @Test
    fun `a seasoning scales to the base's portions`() {
        lateinit var main: Recipe
        lateinit var rub: Recipe
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            val paprika = ingredient("Paprika")
            main = recipe("Roast chicken", servings = 4) { line(chicken, 800.0, "g") }
            rub = recipe("Smoky rub", type = RecipeType.SPICE_RUB, servings = 4) { line(paprika, 20.0, "g") }
        }
        val base = RecipeScaler.scale(k, main.id, 2).shouldNotBeNull()
        val seasoning = RecipeScaler.scaleSeasoning(k, rub.id, base).shouldNotBeNull()
        seasoning.recipe shouldBe rub
        seasoning.portions shouldBe 2
        seasoning.factor shouldBe 0.5
        seasoning.lines.single().base.baseAmount() shouldBe (10.0 plusOrMinus 1e-9)
        RecipeScaler.scaleSeasoning(k, 99, base).shouldBeNull()
    }
}
