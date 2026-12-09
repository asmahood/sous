package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.emptyKitchen
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import kotlin.random.Random

class PlanSimulatorTest {

    private val today = FIXTURE_TODAY

    // ---- No plan ----

    @Test
    fun `an empty kitchen reserves nothing and has nothing available`() {
        val sim = PlanSimulator.simulate(emptyKitchen())
        sim.reservations.shouldBeEmpty()
        sim.shortfalls.shouldBeEmpty()
        sim.frozenDraws.shouldBeEmpty()
        sim.available.shouldBeEmpty()
        sim.availableNow(42) shouldBe Availability.NONE
    }

    @Test
    fun `with nothing planned, availability is the unexpired exact stock`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 500.0, useBy = today)
            stock(beef, 250.0, useBy = today.minusDays(1))
            stock(beef, 1000.0, location = Location.FREEZER, useBy = today.plusDays(90))
            val salt = ingredient("Salt", neverExpires = true, usualLocation = Location.PANTRY)
            stock(salt, 750.0)
            staple("Olive oil").also { stock(it) }
            ingredient("Gone").also { stock(it, 100.0, useBy = today.minusDays(3)) }
            leftover("Chili", 3.0)
        }
        val sim = PlanSimulator.simulate(k)
        sim.reservations.shouldBeEmpty()
        sim.available shouldBe mapOf(
            1L to Availability(amount = 1500.0, frozenAmount = 1000.0),
            2L to Availability(amount = 750.0, frozenAmount = 0.0),
        )
        sim.availableNow(1).unfrozenAmount shouldBe 500.0
    }

    // ---- Scaling ----

    @Test
    fun `scaled amount is proportional to portions over servings`() {
        PlanSimulator.scaledAmount(800.0, servings = 4, portions = 2) shouldBe 400.0
        PlanSimulator.scaledAmount(300.0, servings = 2, portions = 3) shouldBe 450.0
    }

    @Test
    fun `a meal reserves its recipe scaled to the meal's portions`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 1000.0)
            val chili = recipe("Chili", servings = 4) { line(beef, 800.0, "g") }
            planned(chili, on = today.plusDays(1)) // dinner default: 2 portions
            planned(chili, on = today.plusDays(2), portions = 1)
        }
        val sim = PlanSimulator.simulate(k)
        sim.reservations.map { it.amount } shouldBe listOf(400.0, 200.0)
        sim.availableNow(1).amount shouldBe 400.0
    }

    @Test
    fun `lines in other units are converted to base before scaling`() {
        val k = kitchen {
            val garlic = ingredient("Garlic")
            unit(garlic, "clove", 5.0)
            stock(garlic, 50.0)
            val pasta = recipe("Pasta", servings = 2) { line(garlic, 4.0, "clove") }
            planned(pasta, on = today)
        }
        PlanSimulator.simulate(k).reservations.single().amount shouldBe 20.0
    }

    // ---- Allocation order ----

    @Test
    fun `the earliest use-by is used first, ties by batch id`() {
        val k = kitchen {
            val chicken = ingredient("Chicken")
            stock(chicken, 300.0, useBy = today.plusDays(5)) // 1
            stock(chicken, 200.0, useBy = today.plusDays(2)) // 2
            stock(chicken, 100.0, useBy = today.plusDays(2)) // 3
            stock(chicken, 100.0, useBy = null) // 4
            val bake = recipe("Tray bake", servings = 2) { line(chicken, 650.0, "g") }
            planned(bake, on = today)
        }
        val sim = PlanSimulator.simulate(k)
        sim.reservations.map { it.batchId to it.amount } shouldBe listOf(2L to 200.0, 3L to 100.0, 1L to 300.0, 4L to 50.0)
        sim.shortfalls.shouldBeEmpty()
        sim.availableNow(1).amount shouldBe 50.0
    }

    @Test
    fun `a batch that expires before the meal is not used for it but is available now`() {
        val k = kitchen {
            val chicken = ingredient("Chicken")
            stock(chicken, 500.0, useBy = today.plusDays(1))
            val bake = recipe("Tray bake", servings = 2) { line(chicken, 400.0, "g") }
            planned(bake, on = today.plusDays(3))
        }
        val sim = PlanSimulator.simulate(k)
        sim.reservations.shouldBeEmpty()
        sim.shortfalls shouldBe listOf(Shortfall(mealId = 1, ingredientId = 1, needed = 400.0, missing = 400.0))
        sim.availableNow(1).amount shouldBe 500.0
    }

    @Test
    fun `a batch whose use-by is the meal's day is still good for it`() {
        val k = kitchen {
            val chicken = ingredient("Chicken")
            stock(chicken, 500.0, useBy = today.plusDays(3))
            val bake = recipe("Tray bake", servings = 2) { line(chicken, 400.0, "g") }
            planned(bake, on = today.plusDays(3))
        }
        PlanSimulator.simulate(k).reservations.single().amount shouldBe 400.0
    }

    @Test
    fun `earlier meals claim scarce stock first, lunch before dinner`() {
        val k = kitchen {
            val chicken = ingredient("Chicken")
            stock(chicken, 500.0)
            val bake = recipe("Tray bake", servings = 1) { line(chicken, 200.0, "g") }
            planned(bake, on = today.plusDays(1), MealType.DINNER, portions = 2) // meal 1
            planned(bake, on = today.plusDays(1), MealType.LUNCH, portions = 1) // meal 2
            planned(bake, on = today, MealType.DINNER, portions = 1) // meal 3
            planned(bake, on = today.minusDays(1), MealType.DINNER, portions = 5) // meal 4: in the past
        }
        val sim = PlanSimulator.simulate(k)
        sim.reservations.map { it.mealId to it.amount } shouldBe listOf(3L to 200.0, 2L to 200.0, 1L to 100.0)
        sim.reservations.map { it.date to it.mealType } shouldBe listOf(
            today to MealType.DINNER,
            today.plusDays(1) to MealType.LUNCH,
            today.plusDays(1) to MealType.DINNER,
        )
        sim.shortfallsOf(1) shouldBe listOf(Shortfall(mealId = 1, ingredientId = 1, needed = 400.0, missing = 300.0))
        sim.shortfallsOf(4).shouldBeEmpty()
        sim.availableNow(1).amount shouldBe 0.0
    }

    // ---- Shortfalls ----

    @Test
    fun `short and missing ingredients are the meal's shortfalls`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            val beans = ingredient("Kidney beans")
            stock(beef, 300.0)
            val chili = recipe("Chili", servings = 2) {
                line(beef, 800.0, "g")
                line(beans, 400.0, "g")
            }
            planned(chili, on = today)
        }
        val sim = PlanSimulator.simulate(k)
        sim.reservations.single().amount shouldBe 300.0
        sim.shortfalls shouldBe listOf(
            Shortfall(mealId = 1, ingredientId = 1, needed = 800.0, missing = 500.0),
            Shortfall(mealId = 1, ingredientId = 2, needed = 400.0, missing = 400.0),
        )
        sim.availableNow(1).amount shouldBe 0.0
        sim.availableNow(2) shouldBe Availability.NONE
    }

    @Test
    fun `the same ingredient on several lines and dishes is merged per batch and per meal`() {
        val k = kitchen {
            val butter = ingredient("Butter")
            stock(butter, 100.0)
            stock(butter, 50.0, useBy = today.plusDays(30))
            val steak = recipe("Steak", servings = 2) {
                line(butter, 30.0, "g")
                line(butter, 40.0, "g")
            }
            val mash = recipe("Mash", type = RecipeType.SIDE, servings = 2) { line(butter, 60.0, "g") }
            planned(steak, on = today, sides = listOf(mash))
        }
        val sim = PlanSimulator.simulate(k)
        sim.reservations.map { it.batchId to it.amount } shouldBe listOf(1L to 100.0, 2L to 30.0)
        sim.shortfalls.shouldBeEmpty()

        val short = PlanSimulator.simulate(
            k.copy(inventory = k.inventory.take(1)),
        )
        short.shortfallsOf(1) shouldBe listOf(Shortfall(mealId = 1, ingredientId = 1, needed = 130.0, missing = 30.0))
    }

    @Test
    fun `floating point dust is neither a shortfall nor a reservation`() {
        val k = kitchen {
            val stock = ingredient("Stock", baseUnit = BaseUnit.MILLILITRE)
            stock(stock, 0.3)
            val soup = recipe("Soup", servings = 3) {
                line(stock, 0.1, "ml")
                line(stock, 0.2, "ml")
            }
            planned(soup, on = today, portions = 3)
            planned(soup, on = today.plusDays(1), portions = 3)
        }
        val sim = PlanSimulator.simulate(k)
        sim.shortfallsOf(1).shouldBeEmpty()
        sim.reservationsFor(1).single().amount shouldBe (0.3 plusOrMinus 1e-12)
        sim.reservationsFor(2).shouldBeEmpty()
        sim.shortfallsOf(2).single().missing shouldBe (0.3 plusOrMinus 1e-12)
    }

    // ---- What doesn't allocate ----

    @Test
    fun `staples, to-taste, unconverted and optional lines are never reserved`() {
        val k = kitchen {
            val oil = staple("Olive oil")
            stock(oil)
            val salt = ingredient("Salt", neverExpires = true)
            stock(salt, 500.0)
            val parsley = ingredient("Parsley")
            stock(parsley, 30.0)
            val onion = ingredient("Onion")
            stock(onion, 400.0)
            val dish = recipe("Stew", servings = 2) {
                line(oil, 30.0, "g")
                line(salt)
                line(onion, 2.0, "bag")
                line(parsley, 10.0, "g", optional = true)
            }
            planned(dish, on = today)
        }
        val sim = PlanSimulator.simulate(k)
        sim.reservations.shouldBeEmpty()
        sim.shortfalls.shouldBeEmpty()
        sim.availableNow(1) shouldBe Availability.NONE
        sim.availableNow(3).amount shouldBe 30.0
    }

    @Test
    fun `leftovers are not ingredient stock`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            leftover("Ground beef", portions = 500.0)
            val chili = recipe("Chili", servings = 2) { line(beef, 200.0, "g") }
            planned(chili, on = today)
        }
        val sim = PlanSimulator.simulate(k)
        sim.reservations.shouldBeEmpty()
        sim.shortfalls.single().missing shouldBe 200.0
        sim.available.shouldBeEmpty()
    }

    @Test
    fun `cooked meals, deleted recipes and leftover slots reserve nothing`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 500.0)
            val chili = recipe("Chili", servings = 2) { line(beef, 200.0, "g") }
            val cooked = cooked(chili, on = today.minusDays(1))
            cooked(chili, on = today)
            leftoversSlot(cooked, on = today)
        }
        val planned = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 500.0)
            val chili = recipe("Chili", servings = 2) { line(beef, 200.0, "g") }
            planned(chili, on = today)
        }
        PlanSimulator.simulate(k).reservations.shouldBeEmpty()

        val deleted = planned.copy(
            mealDishes = planned.mealDishes.map { it.copy(recipeId = null) } +
                MealDish(id = 9, mealId = 1, recipeId = 99, recipeName = "Missing", role = DishRole.SIDE),
        )
        val sim = PlanSimulator.simulate(deleted)
        sim.reservations.shouldBeEmpty()
        sim.shortfalls.shouldBeEmpty()
    }

    // ---- Freezer ----

    @Test
    fun `unfrozen stock is used before the freezer, which is recorded as a frozen draw`() {
        val k = kitchen {
            val chicken = ingredient("Chicken")
            stock(chicken, 200.0, location = Location.FREEZER, useBy = today.plusDays(1)) // 1
            stock(chicken, 300.0, useBy = today.plusDays(4)) // 2
            stock(chicken, 500.0, location = Location.FREEZER, useBy = today.plusDays(60)) // 3
            val bake = recipe("Tray bake", servings = 2) { line(chicken, 600.0, "g") }
            planned(bake, on = today)
            planned(bake, on = today.plusDays(1), portions = 1)
        }
        val sim = PlanSimulator.simulate(k)
        sim.reservationsFor(1).map { it.batchId to it.amount } shouldBe listOf(2L to 300.0, 1L to 200.0, 3L to 100.0)
        sim.frozenDrawsOf(1) shouldBe listOf(FrozenDraw(mealId = 1, ingredientId = 1, amount = 300.0))
        sim.reservationsFor(2).map { it.batchId to it.amount } shouldBe listOf(3L to 300.0)
        sim.frozenDrawsOf(2) shouldBe listOf(FrozenDraw(mealId = 2, ingredientId = 1, amount = 300.0))
        sim.reservationsOf(3).map { it.mealId } shouldBe listOf(1L, 2L)
        sim.availableNow(1) shouldBe Availability(amount = 100.0, frozenAmount = 100.0)
        sim.availableNow(1).unfrozenAmount shouldBe 0.0
    }

    @Test
    fun `a meal covered by unfrozen stock has no frozen draw`() {
        val k = kitchen {
            val chicken = ingredient("Chicken")
            stock(chicken, 500.0, location = Location.FREEZER)
            stock(chicken, 500.0)
            val bake = recipe("Tray bake", servings = 2) { line(chicken, 400.0, "g") }
            planned(bake, on = today)
        }
        val sim = PlanSimulator.simulate(k)
        sim.frozenDraws.shouldBeEmpty()
        sim.availableNow(1) shouldBe Availability(amount = 600.0, frozenAmount = 500.0)
    }

    // ---- Determinism ----

    @Test
    fun `the result doesn't depend on the order of the snapshot's rows`() {
        val k = kitchen {
            val chicken = ingredient("Chicken")
            val rice = ingredient("Rice", usualLocation = Location.PANTRY)
            stock(chicken, 300.0, useBy = today.plusDays(2))
            stock(chicken, 300.0, useBy = today.plusDays(2))
            stock(chicken, 400.0, location = Location.FREEZER)
            stock(rice, 250.0)
            val bake = recipe("Tray bake", servings = 2) { line(chicken, 500.0, "g") }
            val pilaf = recipe("Pilaf", type = RecipeType.SIDE, servings = 4) { line(rice, 300.0, "g") }
            planned(bake, on = today.plusDays(1), sides = listOf(pilaf))
            planned(bake, on = today.plusDays(1), MealType.LUNCH, portions = 1)
            planned(bake, on = today, sides = listOf(pilaf))
        }
        val expected = PlanSimulator.simulate(k)
        repeat(5) { seed ->
            val random = Random(seed)
            val shuffled = k.copy(
                ingredients = k.ingredients.shuffled(random),
                inventory = k.inventory.shuffled(random),
                recipes = k.recipes.shuffled(random),
                recipeIngredients = k.recipeIngredients.shuffled(random),
                meals = k.meals.shuffled(random),
                mealDishes = k.mealDishes.shuffled(random),
                planSlots = k.planSlots.shuffled(random),
            )
            PlanSimulator.simulate(shuffled) shouldBe expected
        }
        expected.reservations.map { it.mealId } shouldBe listOf(3L, 3L, 3L, 2L, 2L, 1L, 1L)
    }

    // ---- Availability on a later day ----

    @Test
    fun `availability on a day leaves out reserved stock and batches past their use-by then`() {
        val k = kitchen {
            val beef = ingredient("Beef")
            stock(beef, 300.0, useBy = today.plusDays(1))
            stock(beef, 500.0, useBy = today.plusDays(5))
            stock(beef, 200.0, location = Location.FREEZER, useBy = null)
            val chili = recipe("Chili", servings = 2) { line(beef, 400.0, "g") }
            planned(chili, on = today)
        }
        val sim = PlanSimulator.simulate(k)

        PlanSimulator.availableOn(k, sim, today) shouldBe sim.available
        // Today's chili takes the 300 g batch and 100 g of the 500 g one; by day 2 nothing else has expired.
        PlanSimulator.availableOn(k, sim, today.plusDays(2)) shouldBe mapOf(1L to Availability(600.0, 200.0))
        PlanSimulator.availableOn(k, sim, today.plusDays(6)) shouldBe mapOf(1L to Availability(200.0, 200.0))
    }
}
