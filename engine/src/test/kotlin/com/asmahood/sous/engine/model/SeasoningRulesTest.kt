package com.asmahood.sous.engine.model

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** [SeasoningRules] and the meal-dish helpers [baseOf], [seasoningFor] and [mainSeasoningOf] (#364). */
class SeasoningRulesTest {

    @Test
    fun `a main is None, Rubbed, Marinated or Sauced and a side None, Seasoned, Glazed, Dressed or Sauced`() {
        SeasoningRules.choicesFor(RecipeType.MAIN) shouldContainExactly
            listOf(Seasoning.NONE, Seasoning.RUBBED, Seasoning.MARINATED, Seasoning.SAUCED)
        SeasoningRules.choicesFor(RecipeType.SIDE) shouldContainExactly
            listOf(Seasoning.NONE, Seasoning.SEASONED, Seasoning.GLAZED, Seasoning.DRESSED, Seasoning.SAUCED)
    }

    @Test
    fun `rubs, marinades, glazes, dressings and sauces are only None`() {
        for (type in listOf(RecipeType.SPICE_RUB, RecipeType.MARINADE, RecipeType.GLAZE, RecipeType.DRESSING, RecipeType.SAUCE)) {
            SeasoningRules.choicesFor(type) shouldContainExactly listOf(Seasoning.NONE)
            SeasoningRules.isSeasoningType(type).shouldBeTrue()
        }
        SeasoningRules.isSeasoningType(RecipeType.MAIN).shouldBeFalse()
        SeasoningRules.isSeasoningType(RecipeType.SIDE).shouldBeFalse()
    }

    @Test
    fun `snacks and desserts have no seasoning and season nothing`() {
        for (type in listOf(RecipeType.SNACK, RecipeType.DESSERT)) {
            SeasoningRules.choicesFor(type) shouldContainExactly listOf(Seasoning.NONE)
            SeasoningRules.isSeasoningType(type).shouldBeFalse()
            for (seasoning in Seasoning.entries) SeasoningRules.normalise(type, seasoning) shouldBe Seasoning.NONE
        }
    }

    @Test
    fun `allows every type and seasoning pair as choicesFor says`() {
        for (type in RecipeType.entries) {
            for (seasoning in Seasoning.entries) {
                SeasoningRules.allows(type, seasoning) shouldBe (seasoning in SeasoningRules.choicesFor(type))
            }
        }
    }

    @Test
    fun `each seasoning pairs with its recipe type, rubbed and seasoned both with rubs`() {
        SeasoningRules.pairedType(Seasoning.NONE).shouldBeNull()
        SeasoningRules.pairedType(Seasoning.RUBBED) shouldBe RecipeType.SPICE_RUB
        SeasoningRules.pairedType(Seasoning.SEASONED) shouldBe RecipeType.SPICE_RUB
        SeasoningRules.pairedType(Seasoning.MARINATED) shouldBe RecipeType.MARINADE
        SeasoningRules.pairedType(Seasoning.GLAZED) shouldBe RecipeType.GLAZE
        SeasoningRules.pairedType(Seasoning.DRESSED) shouldBe RecipeType.DRESSING
        SeasoningRules.pairedType(Seasoning.SAUCED) shouldBe RecipeType.SAUCE
    }

    @Test
    fun `normalise keeps a valid choice, carries a rub over and drops the rest to None`() {
        SeasoningRules.normalise(RecipeType.MAIN, Seasoning.MARINATED) shouldBe Seasoning.MARINATED
        SeasoningRules.normalise(RecipeType.SIDE, Seasoning.GLAZED) shouldBe Seasoning.GLAZED
        SeasoningRules.normalise(RecipeType.SIDE, Seasoning.MARINATED) shouldBe Seasoning.NONE
        SeasoningRules.normalise(RecipeType.SIDE, Seasoning.RUBBED) shouldBe Seasoning.SEASONED
        SeasoningRules.normalise(RecipeType.MAIN, Seasoning.SEASONED) shouldBe Seasoning.RUBBED
        SeasoningRules.normalise(RecipeType.MAIN, Seasoning.DRESSED) shouldBe Seasoning.NONE
        SeasoningRules.normalise(RecipeType.GLAZE, Seasoning.RUBBED) shouldBe Seasoning.NONE
        SeasoningRules.normalise(RecipeType.MAIN, Seasoning.SAUCED) shouldBe Seasoning.SAUCED
        SeasoningRules.normalise(RecipeType.SIDE, Seasoning.SAUCED) shouldBe Seasoning.SAUCED
        SeasoningRules.normalise(RecipeType.SAUCE, Seasoning.SAUCED) shouldBe Seasoning.NONE
    }

    // ---- Which dish a seasoning goes with ----

    private fun dish(id: Long, role: DishRole, forDishId: Long? = null) =
        MealDish(id = id, mealId = 1, recipeId = id * 10, recipeName = "Dish $id", role = role, forDishId = forDishId)

    @Test
    fun `a seasoning goes with the dish it names, else the main, else the first side`() {
        val main = dish(1, DishRole.MAIN)
        val carrots = dish(2, DishRole.SIDE)
        val salad = dish(3, DishRole.SIDE)
        val rub = dish(4, DishRole.SEASONING)
        val glaze = dish(5, DishRole.SEASONING, forDishId = 2)
        val dressing = dish(6, DishRole.SEASONING, forDishId = 3)
        val dishes = listOf(main, carrots, salad, rub, glaze, dressing)

        baseOf(rub, dishes) shouldBe main
        baseOf(glaze, dishes) shouldBe carrots
        baseOf(dressing, dishes) shouldBe salad
        seasoningFor(carrots, dishes) shouldBe glaze
        seasoningFor(salad, dishes) shouldBe dressing
        mainSeasoningOf(dishes) shouldBe rub

        // Without a main, a seasoning that names no dish goes with the first side.
        val sidesOnly = listOf(salad, carrots, dish(7, DishRole.SEASONING))
        baseOf(sidesOnly.last(), sidesOnly) shouldBe carrots
        mainSeasoningOf(sidesOnly).shouldBeNull()
    }

    @Test
    fun `a seasoning naming a dish that's gone or isn't a main or side falls back to the main`() {
        val main = dish(1, DishRole.MAIN)
        val gone = dish(2, DishRole.SEASONING, forDishId = 99)
        val onSeasoning = dish(3, DishRole.SEASONING, forDishId = 2)
        val dishes = listOf(main, gone, onSeasoning)
        baseOf(gone, dishes) shouldBe main
        baseOf(onSeasoning, dishes) shouldBe main
        baseOf(dish(4, DishRole.SEASONING), listOf(dish(4, DishRole.SEASONING))).shouldBeNull()
    }

    @Test
    fun `the main has no seasoning when only its sides do`() {
        val dishes = listOf(dish(1, DishRole.MAIN), dish(2, DishRole.SIDE), dish(3, DishRole.SEASONING, forDishId = 2))
        mainSeasoningOf(dishes).shouldBeNull()
        mainSeasoningOf(emptyList()).shouldBeNull()
    }

    @Test
    fun `the seasoning a dish has with a seasoning type follows its choices`() {
        SeasoningRules.seasoningWith(RecipeType.MAIN, RecipeType.SPICE_RUB) shouldBe Seasoning.RUBBED
        SeasoningRules.seasoningWith(RecipeType.SIDE, RecipeType.SPICE_RUB) shouldBe Seasoning.SEASONED
        SeasoningRules.seasoningWith(RecipeType.MAIN, RecipeType.MARINADE) shouldBe Seasoning.MARINATED
        SeasoningRules.seasoningWith(RecipeType.SIDE, RecipeType.SAUCE) shouldBe Seasoning.SAUCED
        SeasoningRules.seasoningWith(RecipeType.MAIN, RecipeType.GLAZE).shouldBeNull()
        SeasoningRules.seasoningWith(RecipeType.SIDE, RecipeType.MARINADE).shouldBeNull()
        SeasoningRules.seasoningWith(RecipeType.SAUCE, RecipeType.SAUCE).shouldBeNull()
    }
}
