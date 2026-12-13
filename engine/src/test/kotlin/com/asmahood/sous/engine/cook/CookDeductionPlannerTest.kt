package com.asmahood.sous.engine.cook

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.shelflife.OpenedEstimate
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.emptyKitchen
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class CookDeductionPlannerTest {

    private val today = FIXTURE_TODAY

    /** (batch id, amount, source) of each allocation, for compact assertions. */
    private fun DeductionLine.draws(): List<Triple<Long, Double, AllocationSource>> =
        allocations.map { Triple(it.batchId, it.amount, it.source) }

    private fun planOf(k: KitchenSnapshot, recipeId: Long = 1, portions: Int = 4, edits: CookEdits = CookEdits.NONE) =
        CookDeductionPlanner.plan(k, listOf(CookDish(recipeId, portions)), edits = edits)

    private val unreserved = AllocationSource.Unreserved

    // ---- Amounts ----

    @Test
    fun `nothing to cook gives an empty plan`() {
        val plan = CookDeductionPlanner.plan(emptyKitchen(), emptyList())
        plan.lines.shouldBeEmpty()
        plan.optionalLines.shouldBeEmpty()
        plan.staples.shouldBeEmpty()
        plan.notDeducted.shouldBeEmpty()
        plan.batches.shouldBeEmpty()
        plan.mealId.shouldBeNull()
        plan.hasShortfall shouldBe false
    }

    @Test
    fun `a line deducts its amount converted to base units`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 1000.0)
            recipe("Chili") { line(beef, 1.0, "lb") }
        }
        val line = planOf(k).lines.single()
        line.baseUnit shouldBe BaseUnit.GRAM
        line.recipeAmount shouldBe (453.592 plusOrMinus 0.001)
        line.needed shouldBe line.recipeAmount
        line.edited shouldBe false
        line.optional shouldBe false
        line.used shouldBe true
        line.allocated shouldBe line.needed
        line.short shouldBe 0.0
        line.recipeLineId shouldBe 1L
        line.ingredient.name shouldBe "Ground beef"
    }

    @Test
    fun `counts deduct the exact scaled amount, not the rounded one shown`() {
        val k = kitchen {
            val egg = ingredient("Egg", baseUnit = BaseUnit.EACH, eachUnitName = "egg")
            stock(egg, 12.0)
            recipe("Frittata", servings = 5) { line(egg, 6.0) }
        }
        val line = planOf(k, portions = 2).lines.single()
        line.scaled.amount shouldBe 2.5 // 2.4 rounded up to a kitchen fraction for display
        line.scaled.approximate shouldBe true
        line.needed shouldBe (2.4 plusOrMinus 1e-9)
        planOf(k, portions = 2).batches.single().amountAfter shouldBe (9.6 plusOrMinus 1e-9)
    }

    // ---- Batch order ----

    @Test
    fun `unreserved stock is drawn unfrozen first, then earliest use-by, no use-by last, then id`() {
        val k = kitchen {
            val rice = ingredient("Rice")
            stock(rice, 100.0, location = Location.FREEZER, useBy = today.plusDays(1)) // 1
            stock(rice, 100.0, useBy = null) // 2
            stock(rice, 100.0, useBy = today.plusDays(5)) // 3
            stock(rice, 100.0, useBy = today.plusDays(2)) // 4
            stock(rice, 100.0, useBy = today.plusDays(2)) // 5
            recipe("Rice bowl") { line(rice, 450.0, "g") }
        }
        val line = planOf(k).lines.single()
        line.draws() shouldContainExactly listOf(
            Triple(4L, 100.0, unreserved),
            Triple(5L, 100.0, unreserved),
            Triple(3L, 100.0, unreserved),
            Triple(2L, 100.0, unreserved),
            Triple(1L, 50.0, unreserved),
        )
        line.allocations.last().frozen shouldBe true
        line.allocations.first().frozen shouldBe false
    }

    @Test
    fun `this meal's reservation is drawn first, even if another batch expires sooner`() {
        lateinit var chiliMeal: Meal
        val k = kitchen {
            val beef = ingredient("Ground beef")
            val chili = recipe("Chili", servings = 2) { line(beef, 300.0, "g") }
            stock(beef, 300.0, useBy = today.plusDays(3)) // 1, reserved for the chili
            chiliMeal = planned(chili, on = today, portions = 2)
            stock(beef, 300.0, useBy = today) // 2, added after: unreserved, sooner use-by
        }
        val sim = PlanSimulator.simulate(k)
        // The simulator reserves by use-by, so it took batch 2; check this test's premise.
        sim.reservationsFor(chiliMeal.id).map { it.batchId } shouldBe listOf(2L)

        // Make the reservation point at the later batch to show it wins over use-by.
        val moved = sim.copy(reservations = sim.reservations.map { it.copy(batchId = 1L) })
        val plan = CookDeductionPlanner.plan(k, listOf(CookDish(1, 2)), mealId = chiliMeal.id, simulation = moved)
        plan.mealId shouldBe chiliMeal.id
        plan.lines.single().draws() shouldContainExactly listOf(Triple(1L, 300.0, AllocationSource.ThisMeal))
    }

    @Test
    fun `beyond this meal's reservation it draws unreserved stock, then the rest of the reserved batch`() {
        lateinit var meal: Meal
        val k = kitchen {
            val beef = ingredient("Ground beef")
            val chili = recipe("Chili", servings = 2) { line(beef, 200.0, "g") }
            stock(beef, 500.0, useBy = today.plusDays(1)) // 1
            stock(beef, 100.0, useBy = today.plusDays(4)) // 2
            meal = planned(chili, on = today, portions = 2)
        }
        // Planned for 2 portions (200 g reserved from batch 1); cooked for 5 (500 g).
        val plan = CookDeductionPlanner.planMeal(k, meal.id, portions = 5)
        plan.dishes shouldBe listOf(CookDish(1, 5))
        plan.lines.single().draws() shouldContainExactly listOf(
            Triple(1L, 200.0, AllocationSource.ThisMeal),
            Triple(1L, 300.0, unreserved),
        )
        plan.batches.single().amountAfter shouldBe 0.0
    }

    @Test
    fun `an unplanned cook doesn't count any reservation as its own`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            val chili = recipe("Chili", servings = 2) { line(beef, 200.0, "g") }
            stock(beef, 200.0)
            planned(chili, on = today.plusDays(1), portions = 2)
        }
        val source = planOf(k, portions = 2).lines.single().allocations.single().source
        source shouldBe AllocationSource.OtherMeal(mealId = 1, date = today.plusDays(1), mealType = MealType.DINNER)
    }

    @Test
    fun `unreserved stock is preferred over stock reserved for other meals`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            val chili = recipe("Chili", servings = 2) { line(beef, 300.0, "g") }
            val tacos = recipe("Tacos", servings = 2) { line(beef, 300.0, "g") }
            stock(beef, 300.0, useBy = today.plusDays(2)) // 1: reserved for the chili
            stock(beef, 300.0, useBy = today.plusDays(6)) // 2: unreserved, later use-by
            planned(chili, on = today.plusDays(1), portions = 2)
            recipe("Burgers", servings = 2) { line(beef, 400.0, "g") }
        }
        // Burgers (recipe 3) cooked now, unplanned.
        val line = planOf(k, recipeId = 3, portions = 2).lines.single()
        line.draws() shouldContainExactly listOf(
            Triple(2L, 300.0, unreserved),
            Triple(1L, 100.0, AllocationSource.OtherMeal(1, today.plusDays(1), MealType.DINNER)),
        )
        line.short shouldBe 0.0
    }

    @Test
    fun `stock reserved for other meals is drawn furthest meal first`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            val chili = recipe("Chili", servings = 1) { line(beef, 100.0, "g") }
            stock(beef, 300.0, useBy = today.plusDays(9)) // 1
            planned(chili, on = today.plusDays(1), mealType = MealType.DINNER, portions = 1) // meal 1
            planned(chili, on = today.plusDays(3), mealType = MealType.LUNCH, portions = 1) // meal 2
            planned(chili, on = today.plusDays(3), mealType = MealType.DINNER, portions = 1) // meal 3
            recipe("Burgers", servings = 1) { line(beef, 250.0, "g") }
        }
        val line = planOf(k, recipeId = 2, portions = 1).lines.single()
        line.allocations.map { (it.source as AllocationSource.OtherMeal).mealId } shouldContainExactly listOf(3L, 2L, 1L)
        line.allocations.map { it.amount } shouldContainExactly listOf(100.0, 100.0, 50.0)
    }

    @Test
    fun `other meals' reservations of the same day are drawn by batch order`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            val chili = recipe("Chili", servings = 1) { line(beef, 300.0, "g") }
            stock(beef, 200.0, useBy = today.plusDays(4)) // 1
            stock(beef, 100.0, useBy = today.plusDays(2)) // 2
            planned(chili, on = today.plusDays(1), portions = 1)
            recipe("Burgers", servings = 1) { line(beef, 300.0, "g") }
        }
        planOf(k, recipeId = 2, portions = 1).lines.single().allocations.map { it.batchId } shouldContainExactly
            listOf(2L, 1L)
    }

    @Test
    fun `expired batches are drawn last and flagged`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 100.0, useBy = today.minusDays(1)) // 1: expired
            stock(beef, 100.0, useBy = today.minusDays(3), location = Location.FREEZER) // 2: expired, frozen
            stock(beef, 100.0, useBy = today.minusDays(2)) // 3: expired
            stock(beef, 100.0, location = Location.FREEZER, useBy = today.plusDays(60)) // 4
            stock(beef, 50.0, useBy = today) // 5: still good today
            recipe("Chili") { line(beef, 500.0, "g") }
        }
        val line = planOf(k).lines.single()
        line.allocations.map { it.batchId } shouldContainExactly listOf(5L, 4L, 3L, 1L, 2L)
        line.allocations.map { it.expired } shouldContainExactly listOf(false, false, true, true, true)
        line.short shouldBe 50.0
    }

    @Test
    fun `expired stock comes after stock reserved for other meals`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            val chili = recipe("Chili", servings = 1) { line(beef, 100.0, "g") }
            stock(beef, 100.0, useBy = today.minusDays(1)) // 1: expired
            stock(beef, 100.0, useBy = today.plusDays(3)) // 2: reserved for the chili
            planned(chili, on = today.plusDays(1), portions = 1)
            recipe("Burgers", servings = 1) { line(beef, 150.0, "g") }
        }
        planOf(k, recipeId = 2, portions = 1).lines.single().draws() shouldContainExactly listOf(
            Triple(2L, 100.0, AllocationSource.OtherMeal(1, today.plusDays(1), MealType.DINNER)),
            Triple(1L, 50.0, AllocationSource.Expired),
        )
    }

    // ---- Shortfall ----

    @Test
    fun `with no stock the whole line is short`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            recipe("Chili") { line(beef, 500.0, "g") }
        }
        val plan = planOf(k)
        plan.lines.single().allocations.shouldBeEmpty()
        plan.lines.single().short shouldBe 500.0
        plan.hasShortfall shouldBe true
        plan.batches.shouldBeEmpty()
    }

    @Test
    fun `a deduction beyond stock takes the batch to zero, never negative`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 300.0)
            recipe("Chili") { line(beef, 500.0, "g") }
        }
        val plan = planOf(k)
        plan.lines.single().short shouldBe 200.0
        val batch = plan.batches.single()
        batch.deducted shouldBe 300.0
        batch.amountAfter shouldBe 0.0
        batch.usedUp shouldBe true
        batch.opened.shouldBeNull()
    }

    @Test
    fun `floating-point dust is neither drawn nor short`() {
        val k = kitchen {
            val milk = ingredient("Milk", baseUnit = BaseUnit.MILLILITRE)
            stock(milk, 0.1 + 0.2)
            stock(milk, 1e-12, useBy = today.plusDays(1))
            recipe("Pancakes") { line(milk, 0.3, "ml") }
        }
        val line = planOf(k).lines.single()
        line.allocations.map { it.batchId } shouldBe listOf(1L)
        line.short shouldBe 0.0
    }

    // ---- One pool per ingredient ----

    @Test
    fun `lines of one ingredient draw from one pool, in line order`() {
        val k = kitchen {
            val butter = ingredient("Butter")
            stock(butter, 150.0, useBy = today.plusDays(1)) // 1
            stock(butter, 100.0, useBy = today.plusDays(2)) // 2
            recipe("Cake") {
                line(butter, 100.0, "g")
                line(butter, 100.0, "g")
                line(butter, 100.0, "g")
            }
        }
        val plan = planOf(k)
        plan.lines.map { it.draws() } shouldContainExactly listOf(
            listOf(Triple(1L, 100.0, unreserved)),
            listOf(Triple(1L, 50.0, unreserved), Triple(2L, 50.0, unreserved)),
            listOf(Triple(2L, 50.0, unreserved)),
        )
        plan.lines.map { it.short } shouldContainExactly listOf(0.0, 0.0, 50.0)
        plan.batches.map { it.batch.id to it.deducted } shouldContainExactly listOf(1L to 150.0, 2L to 100.0)
    }

    @Test
    fun `dishes share the pool, in dish order`() {
        val k = kitchen {
            val garlic = ingredient("Garlic", baseUnit = BaseUnit.EACH, eachUnitName = "clove")
            stock(garlic, 5.0)
            recipe("Chili", servings = 2) { line(garlic, 3.0) }
            recipe("Garlic bread", type = RecipeType.SIDE, servings = 2) { line(garlic, 4.0) }
        }
        val plan = CookDeductionPlanner.plan(k, listOf(CookDish(1, 2), CookDish(2, 2)))
        plan.lines.map { it.dish.recipeId to it.allocated } shouldContainExactly listOf(1L to 3.0, 2L to 2.0)
        plan.lines[1].short shouldBe 2.0
    }

    @Test
    fun `dishes whose recipe is gone are skipped`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 500.0)
            recipe("Chili") { line(beef, 100.0, "g") }
        }
        val plan = CookDeductionPlanner.plan(k, listOf(CookDish(99, 2), CookDish(1, 4)))
        plan.lines.map { it.dish.recipeId } shouldBe listOf(1L)
        plan.dishes shouldBe listOf(CookDish(99, 2), CookDish(1, 4))
    }

    // ---- Opened ----

    @Test
    fun `a partly used batch with an opened shelf life is marked Opened`() {
        val k = kitchen {
            val tomatoes = ingredient(
                "Canned tomatoes",
                usualLocation = Location.PANTRY,
                pantryDays = 700,
                openedDays = 4,
                openedLocation = Location.FRIDGE,
            )
            stock(tomatoes, 800.0, useBy = today.plusDays(300)) // 1: the half can
            stock(tomatoes, 800.0, useBy = today.plusDays(400)) // 2: untouched
            recipe("Pasta") {
                line(tomatoes, 200.0, "g")
                line(tomatoes, 200.0, "g")
            }
        }
        val plan = planOf(k)
        val batch = plan.batches.single()
        batch.amountAfter shouldBe 400.0
        batch.opened shouldBe OpenedEstimate.Opened(useBy = today.plusDays(4), moveTo = Location.FRIDGE)
        plan.lines.flatMap { it.allocations }.map { it.marksOpened } shouldBe listOf(true, true)
    }

    @Test
    fun `opening keeps an earlier use-by`() {
        val k = kitchen {
            val stock = ingredient("Chicken stock", baseUnit = BaseUnit.MILLILITRE, openedDays = 7)
            stock(stock, 1000.0, useBy = today.plusDays(2))
            recipe("Soup") { line(stock, 250.0, "ml") }
        }
        planOf(k).batches.single().opened shouldBe OpenedEstimate.Opened(useBy = today.plusDays(2), moveTo = null)
    }

    @Test
    fun `a batch is not marked Opened when used up, already opened, or opening doesn't matter`() {
        val k = kitchen {
            val tomatoes = ingredient("Canned tomatoes", openedDays = 4)
            stock(tomatoes, 400.0) // 1: used up
            val stock = ingredient("Chicken stock", baseUnit = BaseUnit.MILLILITRE, openedDays = 7)
            stock(stock, 1000.0, openedOn = today.minusDays(1)) // 2: already open
            val carrot = ingredient("Carrot")
            stock(carrot, 500.0) // 3: no opened shelf life
            val sugar = ingredient("Sugar", openedDays = 30, neverExpires = true)
            stock(sugar, 1000.0) // 4: never expires
            recipe("Stew") {
                line(tomatoes, 400.0, "g")
                line(stock, 250.0, "ml")
                line(carrot, 200.0, "g")
                line(sugar, 5.0, "g")
            }
        }
        val plan = planOf(k)
        plan.batches.map { it.batch.id } shouldBe listOf(1L, 2L, 3L, 4L)
        plan.batches.map { it.opened } shouldBe listOf(null, null, null, null)
        plan.lines.flatMap { it.allocations }.none { it.marksOpened } shouldBe true
    }

    // ---- Staples, optional and non-deducting lines ----

    @Test
    fun `staples are listed once with their highest level and never deducted`() {
        val k = kitchen {
            val oil = staple("Olive oil")
            stock(oil, level = Level.LOW) // 1
            stock(oil, level = Level.FULL) // 2
            val salt = staple("Salt")
            val cumin = staple("Cumin")
            stock(cumin, level = Level.OUT) // 3
            recipe("Chili") {
                line(oil, 2.0, "tbsp")
                line(salt)
                line(cumin, 1.0, "tsp", optional = true)
                line(oil, 1.0, "tbsp", optional = true)
            }
        }
        val plan = planOf(k)
        plan.lines.shouldBeEmpty()
        plan.optionalLines.shouldBeEmpty()
        plan.batches.shouldBeEmpty()
        plan.staples.map { it.ingredient.name } shouldContainExactly listOf("Olive oil", "Salt", "Cumin")
        val (oil, salt, cumin) = plan.staples
        oil.recipeLineIds shouldBe listOf(1L, 4L)
        oil.optional shouldBe false
        oil.level shouldBe Level.FULL
        oil.batches.map { it.id } shouldBe listOf(1L, 2L)
        salt.level.shouldBeNull()
        salt.batches.shouldBeEmpty()
        cumin.optional shouldBe true
        cumin.level shouldBe Level.OUT
    }

    @Test
    fun `to-taste and unconverted lines don't deduct`() {
        val k = kitchen {
            val pepper = ingredient("Black pepper")
            val parsley = ingredient("Parsley")
            stock(pepper, 50.0)
            stock(parsley, 30.0)
            recipe("Chili") {
                line(pepper)
                line(parsley, 1.0, "bunch", optional = true)
            }
        }
        val plan = planOf(k)
        plan.lines.shouldBeEmpty()
        plan.batches.shouldBeEmpty()
        plan.notDeducted.map { it.reason } shouldContainExactly listOf(SkipReason.ToTaste, SkipReason.Unconverted("bunch"))
        plan.notDeducted.map { it.optional } shouldContainExactly listOf(false, true)
    }

    @Test
    fun `unused optional lines show would-be deductions without taking stock`() {
        val k = kitchen {
            val cheese = ingredient("Cheddar")
            stock(cheese, 100.0, useBy = today.plusDays(1)) // 1
            stock(cheese, 100.0, useBy = today.plusDays(9)) // 2
            recipe("Chili") {
                line(cheese, 80.0, "g", optional = true) // 1
                line(cheese, 60.0, "g") // 2
                line(cheese, 150.0, "g", optional = true) // 3
            }
        }
        val plan = planOf(k)
        plan.lines.single().draws() shouldBe listOf(Triple(1L, 60.0, unreserved))
        plan.optionalLines.map { it.recipeLineId } shouldBe listOf(1L, 3L)
        plan.optionalLines.all { !it.used && it.optional } shouldBe true
        // Each from what the used lines left (40 + 100), independently of the other.
        plan.optionalLines[0].draws() shouldBe listOf(Triple(1L, 40.0, unreserved), Triple(2L, 40.0, unreserved))
        plan.optionalLines[1].draws() shouldBe listOf(Triple(1L, 40.0, unreserved), Triple(2L, 100.0, unreserved))
        plan.optionalLines[1].short shouldBe 10.0
        plan.batches.map { it.batch.id to it.deducted } shouldBe listOf(1L to 60.0)
    }

    @Test
    fun `used optional lines deduct after the required ones`() {
        val k = kitchen {
            val cheese = ingredient("Cheddar")
            stock(cheese, 100.0)
            recipe("Chili") {
                line(cheese, 80.0, "g", optional = true) // 1
                line(cheese, 60.0, "g") // 2
            }
        }
        val plan = planOf(k, edits = CookEdits(usedOptional = setOf(1L)))
        plan.optionalLines.shouldBeEmpty()
        plan.lines.map { it.recipeLineId } shouldBe listOf(2L, 1L)
        plan.lines.map { it.allocated } shouldBe listOf(60.0, 40.0)
        plan.lines[1].used shouldBe true
        plan.lines[1].short shouldBe 40.0
    }

    @Test
    fun `would-be deductions flag a batch the used lines already open`() {
        val k = kitchen {
            val stock = ingredient("Chicken stock", baseUnit = BaseUnit.MILLILITRE, openedDays = 7)
            stock(stock, 1000.0)
            recipe("Soup") {
                line(stock, 250.0, "ml")
                line(stock, 100.0, "ml", optional = true)
            }
        }
        planOf(k).optionalLines.single().allocations.single().marksOpened shouldBe true
    }

    // ---- Edits ----

    @Test
    fun `edited amounts replace the recipe's`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            val salt = staple("Salt")
            val pepper = ingredient("Black pepper")
            stock(beef, 1000.0)
            stock(pepper, 50.0)
            recipe("Chili") {
                line(beef, 500.0, "g") // 1
                line(beef, 100.0, "g") // 2
                line(salt, 1.0, "tsp") // 3
                line(pepper) // 4
            }
        }
        val more = planOf(k, edits = CookEdits(amounts = mapOf(1L to 700.0, 2L to 0.0, 3L to 5.0, 4L to 2.0)))
        more.lines.map { it.needed } shouldBe listOf(700.0, 0.0)
        more.lines.map { it.recipeAmount } shouldBe listOf(500.0, 100.0)
        more.lines.map { it.edited } shouldBe listOf(true, true)
        more.lines[1].allocations.shouldBeEmpty()
        more.lines[1].short shouldBe 0.0
        more.batches.single().deducted shouldBe 700.0
        more.notDeducted.single().reason shouldBe SkipReason.ToTaste
        more.staples.single().ingredient.name shouldBe "Salt"
    }

    @Test
    fun `edited amounts must not be negative`() {
        shouldThrow<IllegalArgumentException> { CookEdits(amounts = mapOf(1L to -1.0)) }
        shouldThrow<IllegalArgumentException> { CookEdits(amounts = mapOf(1L to Double.NaN)) }
        shouldThrow<IllegalArgumentException> { CookDish(1, 0) }
    }

    // ---- Planned meals ----

    @Test
    fun `a planned meal cooks its main and sides at its portions`() {
        lateinit var meal: Meal
        val k = kitchen {
            val beef = ingredient("Ground beef")
            val bread = ingredient("Bread")
            stock(beef, 1000.0)
            stock(bread, 1000.0)
            val chili = recipe("Chili", servings = 4) { line(beef, 400.0, "g") }
            val side = recipe("Garlic bread", type = RecipeType.SIDE, servings = 2) { line(bread, 100.0, "g") }
            meal = planned(chili, on = today, portions = 2, sides = listOf(side))
        }
        val plan = CookDeductionPlanner.planMeal(k, meal.id)
        plan.mealId shouldBe meal.id
        plan.dishes shouldBe listOf(CookDish(1, 2), CookDish(2, 2))
        plan.lines.map { it.needed } shouldBe listOf(200.0, 100.0)
        plan.lines.flatMap { it.allocations }.map { it.source } shouldBe
            listOf(AllocationSource.ThisMeal, AllocationSource.ThisMeal)
    }

    @Test
    fun `planning an unknown meal fails`() {
        shouldThrow<IllegalArgumentException> { CookDeductionPlanner.planMeal(emptyKitchen(), 7) }
    }

    @Test
    fun `the same input gives the same plan`() {
        fun build() = kitchen {
            val beef = ingredient("Ground beef", openedDays = 2)
            val chili = recipe("Chili", servings = 2) { line(beef, 300.0, "g") }
            stock(beef, 250.0, useBy = today.plusDays(2))
            stock(beef, 250.0, useBy = today.plusDays(2))
            stock(beef, 250.0, useBy = today.minusDays(1))
            planned(chili, on = today.plusDays(2), portions = 2)
            planned(chili, on = today, portions = 2)
        }
        CookDeductionPlanner.planMeal(build(), 2) shouldBe CookDeductionPlanner.planMeal(build(), 2)
    }
}
