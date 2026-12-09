package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ProposedMealTest {

    private val today = FIXTURE_TODAY
    private val tomorrow = today.plusDays(1)

    @Test
    fun `adds the meal, its dishes and its slots with ids below the stored ones`() {
        val k = kitchen {
            val stew = recipe("Stew")
            planned(stew, on = today)
            recipe("Rice")
        }
        val proposed = ProposedMeal(
            date = tomorrow,
            mealType = DINNER,
            portions = 4,
            dishes = listOf(ProposedDish(1, DishRole.MAIN), ProposedDish(2, DishRole.SIDE)),
            leftovers = listOf(LeftoverSlot(tomorrow.plusDays(1), LUNCH, 1)),
        )
        val (result, mealId) = k.withProposedMeal(proposed)

        mealId shouldBe -1L
        val meal = result.meals.single { it.id == mealId }
        meal.status shouldBe MealStatus.PLANNED
        meal.portions shouldBe 4
        result.dishesOf(mealId).map { it.id to it.recipeName } shouldContainExactly listOf(-2L to "Stew", -1L to "Rice")
        result.planSlots.filter { it.mealId == mealId } shouldContainExactly listOf(
            PlanSlot(tomorrow, DINNER, SlotKind.COOK, mealId),
            PlanSlot(tomorrow.plusDays(1), LUNCH, SlotKind.LEFTOVERS, mealId, portions = 1),
        )

        val (again, secondId) = result.withProposedMeal(proposed.copy(date = today, mealType = LUNCH, leftovers = emptyList()))
        secondId shouldBe -2L
        again.dishesOf(secondId).map { it.id } shouldContainExactly listOf(-4L, -3L)
    }

    @Test
    fun `the meal reserves stock in the plan simulation`() {
        val k = kitchen {
            val beef = ingredient("Beef")
            stock(beef, 500.0)
            recipe("Chili", servings = 2) { line(beef, 400.0, "g") }
        }
        val (result, mealId) = k.withProposedMeal(ProposedMeal(tomorrow, DINNER, 2, listOf(ProposedDish(1, DishRole.MAIN))))

        val simulation = PlanSimulator.simulate(result)
        simulation.reservationsFor(mealId).sumOf { it.amount } shouldBe 400.0
        simulation.availableNow(1).amount shouldBe 100.0
    }

    @Test
    fun `its slots must be empty and distinct, and its recipes known`() {
        val k = kitchen {
            val stew = recipe("Stew")
            planned(stew, on = today)
        }
        val main = listOf(ProposedDish(1, DishRole.MAIN))
        shouldThrow<IllegalArgumentException> { k.withProposedMeal(ProposedMeal(today, DINNER, 2, main)) }
        shouldThrow<IllegalArgumentException> {
            k.withProposedMeal(ProposedMeal(tomorrow, DINNER, 2, main, listOf(LeftoverSlot(tomorrow, DINNER, 2))))
        }
        shouldThrow<IllegalArgumentException> {
            k.withProposedMeal(ProposedMeal(tomorrow, DINNER, 2, listOf(ProposedDish(99, DishRole.MAIN))))
        }
        shouldThrow<IllegalArgumentException> { ProposedMeal(tomorrow, DINNER, 0, main) }
    }
}
