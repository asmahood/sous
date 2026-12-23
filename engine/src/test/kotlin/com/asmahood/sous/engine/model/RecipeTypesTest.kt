package com.asmahood.sous.engine.model

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** [RecipeTypes]: which types are planned, which season and which are made on their own (#368). */
class RecipeTypesTest {

    @Test
    fun `only mains and sides are plannable`() {
        RecipeTypes.PLANNABLE shouldContainExactlyInAnyOrder listOf(RecipeType.MAIN, RecipeType.SIDE)
        RecipeType.entries.filter(RecipeTypes::isPlannable) shouldContainExactlyInAnyOrder listOf(RecipeType.MAIN, RecipeType.SIDE)
    }

    @Test
    fun `snacks and desserts are made off-plan`() {
        RecipeType.entries.filter(RecipeTypes::isOffPlan) shouldContainExactlyInAnyOrder
            listOf(RecipeType.SNACK, RecipeType.DESSERT)
        RecipeTypes.isPlannable(RecipeType.SNACK).shouldBeFalse()
        RecipeTypes.isOffPlan(RecipeType.MAIN).shouldBeFalse()
    }

    @Test
    fun `every type is exactly one of plannable, seasoning or off-plan`() {
        for (type in RecipeType.entries) {
            listOf(RecipeTypes.isPlannable(type), SeasoningRules.isSeasoningType(type), RecipeTypes.isOffPlan(type))
                .count { it } shouldBe 1
        }
    }

    @Test
    fun `each type's dish role`() {
        RecipeTypes.roleOf(RecipeType.MAIN) shouldBe DishRole.MAIN
        RecipeTypes.roleOf(RecipeType.SIDE) shouldBe DishRole.SIDE
        for (type in SeasoningRules.SEASONING_TYPES) RecipeTypes.roleOf(type) shouldBe DishRole.SEASONING
        RecipeTypes.roleOf(RecipeType.SNACK) shouldBe DishRole.SNACK
        RecipeTypes.roleOf(RecipeType.DESSERT) shouldBe DishRole.DESSERT
        RecipeTypes.roleOf(RecipeType.SAUCE) shouldBe DishRole.SEASONING
    }

    @Test
    fun `snack and dessert dishes are off-plan`() {
        DishRole.entries.filter(RecipeTypes::isOffPlan) shouldContainExactlyInAnyOrder listOf(DishRole.SNACK, DishRole.DESSERT)
        RecipeTypes.isOffPlan(DishRole.SEASONING).shouldBeFalse()
        RecipeTypes.isOffPlan(DishRole.DESSERT).shouldBeTrue()
    }
}
