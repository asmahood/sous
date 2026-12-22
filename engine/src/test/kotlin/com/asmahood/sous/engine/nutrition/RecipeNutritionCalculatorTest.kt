package com.asmahood.sous.engine.nutrition

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.snapshot.RecipeLine
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant

class RecipeNutritionCalculatorTest {

    private val ingredients = mutableListOf<Ingredient>()
    private val units = mutableListOf<IngredientUnit>()
    private val nutrition = mutableMapOf<Long, IngredientNutrition>()
    private var lineCount = 0L

    private fun ingredient(
        name: String,
        baseUnit: BaseUnit = BaseUnit.GRAM,
        seedKey: String? = null,
        per100g: IngredientNutrition? = null,
    ): Ingredient = Ingredient(
        id = ingredients.size + 1L,
        name = name,
        categoryId = 1,
        trackingMode = TrackingMode.EXACT,
        baseUnit = baseUnit,
        eachUnitName = if (baseUnit == BaseUnit.EACH) name.lowercase() else null,
        usualLocation = Location.PANTRY,
        shelfLifeSource = ShelfLifeSource.CUSTOM,
        seedKey = seedKey,
    ).also { ingredient ->
        ingredients += ingredient
        per100g?.let { nutrition[ingredient.id] = it.copy(ingredientId = ingredient.id) }
    }

    private fun unit(ingredient: Ingredient, unit: String, factor: Double) {
        units += IngredientUnit(id = units.size + 1L, ingredientId = ingredient.id, unit = unit, factor = factor)
    }

    private fun facts(
        calories: Double? = null,
        fibre: Double? = null,
        protein: Double? = null,
        sodium: Double? = null,
        iron: Double? = null,
    ) = IngredientNutrition(
        ingredientId = 0,
        caloriesKcal = calories,
        fatG = 0.0,
        satTransFatG = 0.0,
        cholesterolMg = 0.0,
        sodiumMg = sodium ?: 0.0,
        carbohydrateG = 0.0,
        fibreG = fibre ?: 0.0,
        sugarsG = 0.0,
        proteinG = protein ?: 0.0,
        potassiumMg = 0.0,
        calciumMg = 0.0,
        ironMg = iron ?: 0.0,
        source = NutritionSource.SEED,
    )

    private fun recipe(servings: Int = 2, type: RecipeType = RecipeType.SIDE, id: Long = 1) = Recipe(
        id = id,
        name = "Recipe $id",
        type = type,
        servings = servings,
        source = RecipeSource.MANUAL,
        createdAt = Instant.EPOCH,
        updatedAt = Instant.EPOCH,
    )

    private fun line(
        ingredient: Ingredient,
        amount: Double? = null,
        unit: String? = null,
        optional: Boolean = false,
        recipeId: Long = 1,
    ): RecipeLine = RecipeLine.of(
        RecipeIngredient(
            id = ++lineCount,
            recipeId = recipeId,
            position = lineCount.toInt(),
            originalText = ingredient.name,
            ingredientId = ingredient.id,
            amount = amount,
            unit = unit,
            optional = optional,
        ),
        ingredient,
        units.filter { it.ingredientId == ingredient.id },
    )

    private fun calculate(
        recipe: Recipe,
        vararg lines: RecipeLine,
        proteinThresholdGrams: Int = 20,
    ): RecipeNutrition = RecipeNutritionCalculator.calculate(
        recipe = recipe,
        lines = lines.toList(),
        nutritionOf = nutrition::get,
        unitsOf = { id -> units.filter { it.ingredientId == id } },
        proteinThresholdGrams = proteinThresholdGrams,
    )

    private fun RecipeNutrition.amount(nutrient: Nutrient): Double = perServing.amount(nutrient)!!

    @Test
    fun `sums grams times value per 100 g and divides by servings`() {
        val rice = ingredient("Rice", per100g = facts(calories = 360.0, protein = 7.0))
        val peas = ingredient("Peas", per100g = facts(calories = 80.0, protein = 5.0))

        val result = calculate(recipe(servings = 2), line(rice, 200.0, "g"), line(peas, 100.0, "g"))

        result.amount(Nutrient.CALORIES) shouldBe (400.0 plusOrMinus 1e-9) // (720 + 80) / 2
        result.amount(Nutrient.PROTEIN) shouldBe (9.5 plusOrMinus 1e-9) // (14 + 5) / 2
        result.perServing.values.keys.toList() shouldContainExactly Nutrient.entries
        Nutrient.entries.forEach { result.perServing.isComplete(it).shouldBeTrue() }
        result.isIncomplete.shouldBeFalse()
        result.uncounted.shouldBeEmpty()
    }

    @Test
    fun `per serving doesn't depend on batch size`() {
        val rice = ingredient("Rice", per100g = facts(calories = 360.0))

        val small = calculate(recipe(servings = 2), line(rice, 200.0, "g"))
        val doubled = calculate(recipe(servings = 4), line(rice, 400.0, "g"))

        doubled.perServing shouldBe small.perServing
    }

    @Test
    fun `a snack or dessert gets per-serving nutrition and a High in protein badge (#368)`() {
        val whey = ingredient("Whey protein", per100g = facts(calories = 400.0, protein = 80.0))
        for (type in listOf(RecipeType.SNACK, RecipeType.DESSERT)) {
            val result = calculate(recipe(servings = 2, type = type), line(whey, 60.0, "g"))
            result.amount(Nutrient.PROTEIN) shouldBe (24.0 plusOrMinus 1e-9)
            result.badges shouldContain NutritionBadge.HIGH_PROTEIN
        }
    }

    @Test
    fun `a written mass unit converts to grams`() {
        val flour = ingredient("Flour", per100g = facts(calories = 360.0))

        calculate(recipe(servings = 1), line(flour, 0.5, "kg")).amount(Nutrient.CALORIES) shouldBe
            (1800.0 plusOrMinus 1e-9)
    }

    @Test
    fun `a millilitre ingredient converts with its gram unit`() {
        val milk = ingredient("Milk", baseUnit = BaseUnit.MILLILITRE, per100g = facts(calories = 50.0))
        unit(milk, "g", 0.97) // 1 g is 0.97 ml

        calculate(recipe(servings = 1), line(milk, 194.0, "ml")).amount(Nutrient.CALORIES) shouldBe
            (100.0 plusOrMinus 1e-9)
    }

    @Test
    fun `an each ingredient converts with its gram unit`() {
        val egg = ingredient("Egg", baseUnit = BaseUnit.EACH, per100g = facts(protein = 12.0))
        unit(egg, "g", 0.02) // 1 egg is 50 g

        calculate(recipe(servings = 1), line(egg, 2.0)).amount(Nutrient.PROTEIN) shouldBe (12.0 plusOrMinus 1e-9)
    }

    @Test
    fun `an each ingredient converts with an oz, lb or kg unit`() {
        val breast = ingredient("Chicken breast", baseUnit = BaseUnit.EACH, per100g = facts(calories = 100.0))
        unit(breast, "oz", 0.125) // 8 oz each
        val steak = ingredient("Steak", baseUnit = BaseUnit.EACH, per100g = facts(calories = 100.0))
        unit(steak, "lb", 2.0) // half a pound each
        val squash = ingredient("Squash", baseUnit = BaseUnit.EACH, per100g = facts(calories = 100.0))
        unit(squash, "kg", 1.0) // 1 kg each

        calculate(recipe(servings = 1), line(breast, 1.0)).amount(Nutrient.CALORIES) shouldBe
            (226.796185 plusOrMinus 1e-6)
        calculate(recipe(servings = 1), line(steak, 1.0)).amount(Nutrient.CALORIES) shouldBe
            (226.796185 plusOrMinus 1e-6)
        calculate(recipe(servings = 1), line(squash, 1.0)).amount(Nutrient.CALORIES) shouldBe
            (1000.0 plusOrMinus 1e-6)
    }

    @Test
    fun `lines that can't be counted are listed with their reason and make it incomplete`() {
        val rice = ingredient("Rice", per100g = facts(calories = 360.0))
        val pepper = ingredient("Black pepper", per100g = facts(calories = 250.0))
        val mystery = ingredient("Mystery spice")
        val stock = ingredient("Stock", baseUnit = BaseUnit.MILLILITRE, per100g = facts(calories = 10.0))
        val cabbage = ingredient("Cabbage", per100g = facts(calories = 25.0))
        val counted = line(rice, 100.0, "g")
        val toTaste = line(pepper)
        val noNutrition = line(mystery, 1.0, "tsp")
        val noGrams = line(stock, 250.0, "ml") // no mass unit for stock
        val unconverted = line(cabbage, 1.0, "head")

        val result = calculate(recipe(servings = 1), counted, toTaste, noNutrition, noGrams, unconverted)

        result.uncounted shouldContainExactly listOf(
            UncountedLine(toTaste, UncountedReason.TO_TASTE),
            UncountedLine(noNutrition, UncountedReason.NO_NUTRITION),
            UncountedLine(noGrams, UncountedReason.NO_GRAM_CONVERSION),
            UncountedLine(unconverted, UncountedReason.NO_GRAM_CONVERSION),
        )
        result.isIncomplete.shouldBeTrue()
        result.amount(Nutrient.CALORIES) shouldBe (360.0 plusOrMinus 1e-9)
        Nutrient.entries.forEach { result.perServing.isComplete(it).shouldBeFalse() }
    }

    @Test
    fun `to taste wins over no nutrition, which wins over no gram conversion`() {
        val mystery = ingredient("Mystery spice")
        val leek = ingredient("Leek", baseUnit = BaseUnit.EACH)

        val result = calculate(recipe(), line(mystery), line(leek, 1.0))

        result.uncounted.map { it.reason } shouldContainExactly
            listOf(UncountedReason.TO_TASTE, UncountedReason.NO_NUTRITION)
    }

    @Test
    fun `optional lines are listed apart, not counted and don't make it incomplete`() {
        val rice = ingredient("Rice", per100g = facts(calories = 360.0))
        val cheese = ingredient("Cheese", per100g = facts(calories = 400.0))
        val mystery = ingredient("Mystery spice")
        val cheeseLine = line(cheese, 50.0, "g", optional = true)
        val mysteryLine = line(mystery, optional = true)

        val result = calculate(recipe(servings = 1), line(rice, 100.0, "g"), cheeseLine, mysteryLine)

        result.optional shouldContainExactly listOf(cheeseLine, mysteryLine)
        result.uncounted.shouldBeEmpty()
        result.isIncomplete.shouldBeFalse()
        result.amount(Nutrient.CALORIES) shouldBe (360.0 plusOrMinus 1e-9)
        result.perServing.isComplete(Nutrient.CALORIES).shouldBeTrue()
    }

    @Test
    fun `salt to taste is flagged by seed key or a name ending in salt`() {
        listOf("salt", "kosher-salt", "sea-salt").forEach { key ->
            val salt = ingredient("Something", seedKey = key)
            calculate(recipe(), line(salt)).saltToTaste.shouldBeTrue()
        }
        listOf("Flaky Sea Salt ", "Garlic salt").forEach { name ->
            calculate(recipe(), line(ingredient(name))).saltToTaste.shouldBeTrue()
        }
        val optionalSalt = ingredient("Salt", seedKey = "salt")
        calculate(recipe(), line(optionalSalt, optional = true)).saltToTaste.shouldBeTrue()
    }

    @Test
    fun `no salt flag for other to taste lines or measured salt`() {
        val pepper = ingredient("Black pepper", seedKey = "black-pepper")
        val butter = ingredient("Salted butter")
        val salt = ingredient("Salt", seedKey = "salt", per100g = facts(sodium = 38_000.0))

        calculate(recipe(), line(pepper), line(butter)).saltToTaste.shouldBeFalse()
        val measured = calculate(recipe(servings = 1), line(salt, 1.0, "g"))
        measured.saltToTaste.shouldBeFalse()
        measured.amount(Nutrient.SODIUM) shouldBe (380.0 plusOrMinus 1e-9)
    }

    @Test
    fun `a nutrient a counted line doesn't report is incomplete, the rest stay complete`() {
        val rice = ingredient("Rice", per100g = facts(calories = 360.0, iron = 1.0))
        val sauce = ingredient("Sauce", per100g = facts(calories = 100.0).copy(ironMg = null))

        val result = calculate(recipe(servings = 1), line(rice, 100.0, "g"), line(sauce, 100.0, "g"))

        result.amount(Nutrient.IRON) shouldBe (1.0 plusOrMinus 1e-9)
        result.perServing.isComplete(Nutrient.IRON).shouldBeFalse()
        result.perServing.isComplete(Nutrient.CALORIES).shouldBeTrue()
    }

    @Test
    fun `a nutrient no counted line reports is absent`() {
        val sauce = ingredient("Sauce", per100g = facts(calories = 100.0).copy(ironMg = null))

        val result = calculate(recipe(servings = 1), line(sauce, 100.0, "g"))

        (Nutrient.IRON in result.perServing.values).shouldBeFalse()
        result.perServing.amount(Nutrient.IRON) shouldBe null
        result.amount(Nutrient.FIBRE) shouldBe 0.0
        result.perServing.isComplete(Nutrient.FIBRE).shouldBeTrue()
    }

    @Test
    fun `a reported 0 stays a real 0 when lines aren't counted`() {
        val lentils = ingredient("Lentils", per100g = facts(calories = 350.0)) // 0 mg cholesterol
        val salt = ingredient("Salt", seedKey = "salt")

        val result = calculate(recipe(servings = 1), line(lentils, 100.0, "g"), line(salt))

        result.isIncomplete.shouldBeTrue()
        result.amount(Nutrient.CHOLESTEROL) shouldBe 0.0
        result.perServing.isComplete(Nutrient.CHOLESTEROL).shouldBeFalse()
    }

    @Test
    fun `nothing counted reports nothing`() {
        calculate(recipe()).perServing.values.keys.shouldBeEmpty()
        calculate(recipe()).badges.shouldBeEmpty()
        val mystery = ingredient("Mystery spice")
        calculate(recipe(), line(mystery, 1.0, "g")).perServing.values.keys.shouldBeEmpty()
    }

    @Test
    fun `badges come from the counted part only`() {
        val bran = ingredient("Bran", per100g = facts(fibre = 40.0))
        val beans = ingredient("Beans", baseUnit = BaseUnit.EACH, per100g = facts(fibre = 40.0))

        // 20 g bran is 8 g fibre, 29% DV: counted, so it earns the badge.
        calculate(recipe(servings = 1), line(bran, 20.0, "g")).badges shouldContain NutritionBadge.HIGH_FIBRE
        // The same fibre in a line that can't be counted earns nothing.
        val uncounted = calculate(recipe(servings = 1), line(bran, 1.0, "g"), line(beans, 1.0))
        uncounted.isIncomplete.shouldBeTrue()
        uncounted.badges shouldNotContain NutritionBadge.HIGH_FIBRE
    }

    @Test
    fun `a Main uses the 30 percent caution rule and the protein threshold applies`() {
        val salt = ingredient("Salt", per100g = facts(sodium = 38_000.0, protein = 0.0))
        val chicken = ingredient("Chicken", per100g = facts(protein = 25.0))
        // 1 g salt is 380 mg sodium: 16.5% DV, a caution on a side but not on a Main.
        val lines = arrayOf(line(salt, 1.0, "g"), line(chicken, 100.0, "g"))

        calculate(recipe(servings = 1, type = RecipeType.SIDE), *lines).badges shouldContainExactly
            listOf(NutritionBadge.HIGH_PROTEIN, NutritionBadge.CAUTION_SODIUM)
        val main = calculate(recipe(servings = 1, type = RecipeType.MAIN), *lines)
        main.isMain.shouldBeTrue()
        main.badges shouldContainExactly listOf(NutritionBadge.HIGH_PROTEIN)
        calculate(recipe(servings = 1), *lines, proteinThresholdGrams = 30).badges shouldNotContain
            NutritionBadge.HIGH_PROTEIN
    }

    @Test
    fun `rejects lines from another recipe and a protein threshold under 1`() {
        val rice = ingredient("Rice", per100g = facts())

        shouldThrow<IllegalArgumentException> { calculate(recipe(id = 1), line(rice, 1.0, "g", recipeId = 2)) }
        shouldThrow<IllegalArgumentException> { calculate(recipe(), proteinThresholdGrams = 0) }
    }
}
