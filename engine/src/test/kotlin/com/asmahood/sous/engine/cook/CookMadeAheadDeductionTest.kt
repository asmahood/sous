package com.asmahood.sous.engine.cook

import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenBuilder
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** [CookDeductionPlanner] with a made-ahead rub or marinade standing in for a seasoning (#257). */
class CookMadeAheadDeductionTest {

    private val today = FIXTURE_TODAY

    private fun KitchenBuilder.rub(name: String = "Smoky rub", lines: KitchenBuilder.RecipeBuilder.() -> Unit = {}) =
        recipe(name, type = RecipeType.SPICE_RUB, lines = lines)

    private fun plan(k: KitchenSnapshot, vararg recipes: Recipe) =
        CookDeductionPlanner.plan(k, recipes.map { CookDish(it.id, 4) })

    @Test
    fun `a planned meal's made-ahead rub stands in for its spices and keeps its level by default`() {
        lateinit var meal: Meal
        lateinit var jar: InventoryItem
        val k = kitchen {
            val thighs = ingredient("Chicken thighs")
            val paprika = ingredient("Paprika")
            val chili = staple("Chili flakes")
            val salt = ingredient("Salt")
            stock(thighs, 800.0)
            stock(paprika, 50.0)
            stock(chili, level = Level.FULL)
            val chicken = recipe("Roast chicken") { line(thighs, 800.0, "g") }
            val rub = rub {
                line(paprika, 20.0, "g")
                line(chili)
                line(salt)
            }
            jar = prepared(rub, level = Level.LOW)
            meal = planned(chicken, on = today, portions = 4, seasonings = listOf(rub))
        }
        val plan = CookDeductionPlanner.planMeal(k, meal.id)
        plan.lines.map { it.ingredient.name } shouldBe listOf("Chicken thighs")
        plan.batches.map { it.batch.id } shouldBe listOf(plan.lines.single().allocations.single().batchId)
        plan.staples.shouldBeEmpty()
        plan.notDeducted.shouldBeEmpty()
        val use = plan.madeAhead.single()
        use.batch shouldBe jar
        use.recipe.name shouldBe "Smoky rub"
        use.defaultLevel.shouldBeNull()
        plan.dishes.size shouldBe 2
    }

    @Test
    fun `a made-ahead marinade is set Out by default`() {
        lateinit var kebabs: Recipe
        lateinit var marinade: Recipe
        val k = kitchen {
            kebabs = recipe("Kebabs")
            val yogurt = ingredient("Yogurt")
            marinade = recipe("Yogurt marinade", type = RecipeType.MARINADE) { line(yogurt, 200.0, "g") }
            prepared(marinade, location = Location.FRIDGE)
            stock(yogurt, 500.0)
        }
        val plan = plan(k, kebabs, marinade)
        plan.lines.shouldBeEmpty()
        plan.batches.shouldBeEmpty()
        plan.madeAhead.single().defaultLevel shouldBe Level.OUT
    }

    @Test
    fun `an off-plan cook of a main with its rub uses the batch too`() {
        lateinit var chicken: Recipe
        lateinit var rub: Recipe
        val k = kitchen {
            val paprika = ingredient("Paprika")
            stock(paprika, 50.0)
            chicken = recipe("Roast chicken")
            rub = rub { line(paprika, 20.0, "g") }
            prepared(rub)
        }
        val plan = plan(k, chicken, rub)
        plan.mealId.shouldBeNull()
        plan.lines.shouldBeEmpty()
        plan.madeAhead.single().dish shouldBe CookDish(rub.id, 4)
    }

    @Test
    fun `a rub cooked on its own makes a new batch and deducts its spices`() {
        lateinit var rub: Recipe
        val k = kitchen {
            val paprika = ingredient("Paprika")
            stock(paprika, 50.0)
            rub = rub { line(paprika, 20.0, "g") }
            prepared(rub)
        }
        val plan = plan(k, rub)
        plan.lines.single().needed shouldBe 20.0
        plan.madeAhead.shouldBeEmpty()
    }

    @Test
    fun `without a usable batch the spices deduct`() {
        lateinit var chicken: Recipe
        lateinit var rub: Recipe
        val k = kitchen {
            val paprika = ingredient("Paprika")
            stock(paprika, 50.0)
            chicken = recipe("Roast chicken")
            rub = rub { line(paprika, 20.0, "g") }
            val other = rub("Other rub")
            prepared(rub, level = Level.OUT)
            prepared(rub, useBy = today.minusDays(1))
            prepared(other)
        }
        val plan = plan(k, chicken, rub)
        plan.lines.single().needed shouldBe 20.0
        plan.madeAhead.shouldBeEmpty()
    }

    @Test
    fun `a frozen batch still stands in`() {
        lateinit var chicken: Recipe
        lateinit var rub: Recipe
        lateinit var jar: InventoryItem
        val k = kitchen {
            val paprika = ingredient("Paprika")
            stock(paprika, 50.0)
            chicken = recipe("Roast chicken")
            rub = rub { line(paprika, 20.0, "g") }
            jar = prepared(rub, location = Location.FREEZER)
        }
        val plan = plan(k, chicken, rub)
        plan.lines.shouldBeEmpty()
        plan.madeAhead.single().batch shouldBe jar
    }

    @Test
    fun `a side with a rub uses the batch, and the side's own lines still deduct`() {
        lateinit var potatoes: Recipe
        lateinit var rub: Recipe
        val k = kitchen {
            val potato = ingredient("Potato")
            val paprika = ingredient("Paprika")
            stock(potato, 1000.0)
            stock(paprika, 50.0)
            potatoes = recipe("Roast potatoes", type = RecipeType.SIDE) { line(potato, 600.0, "g") }
            rub = rub { line(paprika, 20.0, "g") }
            prepared(rub)
        }
        val plan = plan(k, potatoes, rub)
        plan.lines.map { it.ingredient.name } shouldBe listOf("Potato")
        plan.madeAhead.size shouldBe 1
    }
}
