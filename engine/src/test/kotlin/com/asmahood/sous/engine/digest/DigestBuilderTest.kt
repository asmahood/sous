package com.asmahood.sous.engine.digest

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenBuilder
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.emptyKitchen
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test

class DigestBuilderTest {

    private val today = FIXTURE_TODAY
    private val tomorrow = today.plusDays(1)

    private fun digest(k: KitchenSnapshot): Digest = DigestBuilder.build(k).shouldNotBeNull()

    /** [k] with every leftovers slot marked eaten. */
    private fun leftoversEaten(k: KitchenSnapshot): KitchenSnapshot =
        k.copy(planSlots = k.planSlots.map { if (it.kind == SlotKind.LEFTOVERS) it.copy(consumedAt = k.now) else it })

    private fun KitchenSnapshot.with(item: InventoryItem): KitchenSnapshot = copy(inventory = inventory + item)

    // ---- Nothing to report ----

    @Test
    fun `an empty kitchen has no digest`() {
        DigestBuilder.build(emptyKitchen()).shouldBeNull()
    }

    @Test
    fun `fine, expired and never-expiring items with no plan give no digest`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 500.0, useBy = today.plusDays(3))
            stock(chicken, 200.0, useBy = today.minusDays(1))
            stock(ingredient("Salt", neverExpires = true), 750.0)
            planned(recipe("Chili"), on = today.plusDays(2))
        }
        DigestBuilder.build(k).shouldBeNull()
    }

    // ---- Tonight ----

    @Test
    fun `tonight is today's planned dinner with its dishes`() {
        val k = kitchen {
            val rice = recipe("Rice", type = RecipeType.SIDE)
            planned(recipe("Tray bake chicken"), on = today, sides = listOf(rice))
        }
        val d = digest(k)
        d.date shouldBe today
        val tonight = d.tonight.shouldNotBeNull()
        tonight.date shouldBe today
        tonight.mealType shouldBe MealType.DINNER
        tonight.kind shouldBe SlotKind.COOK
        tonight.mealId shouldBe 1L
        tonight.dishes.map { it.recipeName to it.role } shouldBe
            listOf("Tray bake chicken" to DishRole.MAIN, "Rice" to DishRole.SIDE)
        d.useSoon.shouldBeEmpty()
        d.thaw.shouldBeEmpty()
    }

    @Test
    fun `a dinner already cooked is not tonight`() {
        val k = kitchen { cooked(recipe("Chili"), on = today) }
        DigestBuilder.build(k).shouldBeNull()
    }

    @Test
    fun `a skipped dinner, a lunch or tomorrow's dinner is not tonight`() {
        val k = kitchen {
            skip(today)
            planned(recipe("Soup"), on = today, mealType = MealType.LUNCH)
            planned(recipe("Chili"), on = tomorrow)
        }
        DigestBuilder.build(k).shouldBeNull()
    }

    @Test
    fun `a dinner slot whose meal is missing is not tonight`() {
        val k = kitchen { planned(recipe("Chili"), on = today) }
        DigestBuilder.build(k.copy(meals = emptyList())).shouldBeNull()
    }

    @Test
    fun `leftovers for dinner are tonight until they're eaten`() {
        val k = kitchen {
            val chili = cooked(recipe("Chili"), on = today.minusDays(1))
            leftoversSlot(chili, on = today, mealType = MealType.DINNER)
        }
        val tonight = digest(k).tonight.shouldNotBeNull()
        tonight.kind shouldBe SlotKind.LEFTOVERS
        tonight.mealId shouldBe 1L
        tonight.dishes.map { it.recipeName } shouldBe listOf("Chili")

        DigestBuilder.build(leftoversEaten(k)).shouldBeNull()
    }

    // ---- Use soon ----

    @Test
    fun `use soon covers today through the window, not past use-by or beyond`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 500.0, useBy = today) // 1
            stock(chicken, 300.0, useBy = today.plusDays(2)) // 2: window edge
            stock(chicken, 200.0, useBy = today.plusDays(3)) // 3: beyond
            stock(chicken, 100.0, useBy = today.minusDays(1)) // 4: past use-by
        }
        val d = digest(k)
        d.useSoon.map { it.itemId } shouldBe listOf(1L, 2L)
        d.useSoonCount shouldBe 2
        d.tonight.shouldBeNull()
        d.thaw.shouldBeEmpty()
    }

    @Test
    fun `use soon follows the use-soon window setting`() {
        val k = kitchen {
            settings { copy(useSoonWindowDays = 0) }
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 500.0, useBy = today)
            stock(chicken, 300.0, useBy = tomorrow)
        }
        digest(k).useSoon.map { it.itemId } shouldBe listOf(1L)
    }

    @Test
    fun `use soon lists batches, leftovers and prepared items with their details`() {
        val base = kitchen {
            val spinach = ingredient("Spinach")
            stock(spinach, 150.0, useBy = tomorrow, location = Location.FRIDGE)
            val chili = cooked(recipe("Chili"), on = today.minusDays(2))
            leftover("Chili", 2.0, useBy = today, meal = chili)
        }
        val pesto = InventoryItem(
            id = 3,
            kind = InventoryKind.PREPARED,
            name = "Pesto",
            location = Location.FRIDGE,
            level = Level.LOW,
            useBy = today.plusDays(2),
            addedAt = base.now,
        )
        digest(base.with(pesto)).useSoon shouldBe listOf(
            DigestUseSoonItem(2, InventoryKind.LEFTOVER, null, 1, "Chili", Location.FRIDGE, today),
            DigestUseSoonItem(1, InventoryKind.INGREDIENT, 1, null, "Spinach", Location.FRIDGE, tomorrow),
            DigestUseSoonItem(3, InventoryKind.PREPARED, null, null, "Pesto", Location.FRIDGE, today.plusDays(2)),
        )
    }

    @Test
    fun `use soon leaves out what is used up or out`() {
        val k = kitchen {
            stock(ingredient("Spinach"), 0.0, useBy = today)
            stock(ingredient("Milk", trackingMode = TrackingMode.LEVEL), level = Level.OUT, useBy = today)
            leftover("Chili", 0.0, useBy = today)
            stock(ingredient("Cream", trackingMode = TrackingMode.LEVEL), level = Level.LOW, useBy = today)
        }
        digest(k).useSoon.map { it.name } shouldBe listOf("Cream")
    }

    @Test
    fun `use soon includes freezer items and orders ties by name, location, then id`() {
        val k = kitchen {
            val peas = ingredient("peas")
            val beef = ingredient("Beef")
            stock(peas, 100.0, useBy = today, location = Location.FREEZER) // 1
            stock(peas, 100.0, useBy = today, location = Location.FRIDGE) // 2
            stock(beef, 100.0, useBy = today, location = Location.FRIDGE) // 3
            stock(peas, 100.0, useBy = today, location = Location.FRIDGE) // 4
            stock(beef, 100.0, useBy = tomorrow, location = Location.PANTRY) // 5
        }
        digest(k).useSoon.map { it.itemId } shouldBe listOf(3L, 2L, 4L, 1L, 5L)
    }

    @Test
    fun `a batch whose ingredient is missing is left out of use soon`() {
        val k = kitchen {
            stock(ingredient("Spinach"), 100.0, useBy = today)
            stock(ingredient("Kale"), 100.0, useBy = today)
        }
        val d = digest(k.copy(ingredients = k.ingredients.filter { it.name == "Kale" }))
        d.useSoon.map { it.name } shouldBe listOf("Kale")
    }

    // ---- Thaw: ingredients ----

    @Test
    fun `tomorrow's meal needing frozen-only stock thaws each freezer batch`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 300.0, location = Location.FREEZER, useBy = today.plusDays(60)) // 1
            stock(chicken, 300.0, location = Location.FREEZER, useBy = today.plusDays(90)) // 2
            planned(recipe("Tray bake chicken", servings = 2) { line(chicken, 500.0, "g") }, on = tomorrow)
        }
        val d = digest(k)
        d.tonight.shouldBeNull()
        d.thaw.map { it.itemId } shouldBe listOf(1L, 2L)
        val first = d.thaw.first().shouldBeInstanceOf<DigestThaw.Ingredient>()
        first.name shouldBe "Chicken thighs"
        first.ingredientId shouldBe 1L
        first.amount shouldBe 300.0
        first.baseUnit shouldBe BaseUnit.GRAM
        first.forMeal.date shouldBe tomorrow
        first.forMeal.mealType shouldBe MealType.DINNER
        first.forMeal.kind shouldBe SlotKind.COOK
        first.forMeal.mealId shouldBe 1L
        first.forMeal.dishes.map { it.recipeName } shouldBe listOf("Tray bake chicken")
        (d.thaw[1] as DigestThaw.Ingredient).amount shouldBe 200.0
    }

    @Test
    fun `only the part the fridge can't cover is thawed`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 300.0, location = Location.FREEZER, useBy = today.plusDays(60)) // 1
            stock(chicken, 200.0, location = Location.FRIDGE, useBy = today.plusDays(4)) // 2
            planned(recipe("Tray bake chicken", servings = 2) { line(chicken, 500.0, "g") }, on = tomorrow)
        }
        val thaw = digest(k).thaw.single().shouldBeInstanceOf<DigestThaw.Ingredient>()
        thaw.itemId shouldBe 1L
        thaw.amount shouldBe 300.0
    }

    @Test
    fun `nothing is thawed when the fridge covers tomorrow's meal`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 300.0, location = Location.FREEZER, useBy = today.plusDays(60))
            stock(chicken, 500.0, location = Location.FRIDGE, useBy = today.plusDays(4))
            planned(recipe("Tray bake chicken", servings = 2) { line(chicken, 500.0, "g") }, on = tomorrow)
        }
        DigestBuilder.build(k).shouldBeNull()
    }

    @Test
    fun `frozen stock for today's or later meals is not tomorrow's thaw`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 1000.0, location = Location.FREEZER, useBy = today.plusDays(60))
            val bake = recipe("Tray bake chicken", servings = 2) { line(chicken, 200.0, "g") }
            planned(bake, on = today)
            planned(bake, on = today.plusDays(2))
        }
        val d = digest(k)
        d.tonight.shouldNotBeNull()
        d.thaw.shouldBeEmpty()
    }

    @Test
    fun `tomorrow's lunch comes before its dinner`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            val beef = ingredient("Beef")
            stock(chicken, 300.0, location = Location.FREEZER, useBy = today.plusDays(60)) // 1
            stock(beef, 300.0, location = Location.FREEZER, useBy = today.plusDays(60)) // 2
            planned(recipe("Tray bake chicken") { line(chicken, 100.0, "g") }, on = tomorrow)
            planned(recipe("Beef salad") { line(beef, 100.0, "g") }, on = tomorrow, mealType = MealType.LUNCH)
        }
        digest(k).thaw.map { it.itemId to it.forMeal.mealType } shouldBe
            listOf(2L to MealType.LUNCH, 1L to MealType.DINNER)
    }

    @Test
    fun `a simulation passed in is used as given`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 300.0, location = Location.FREEZER, useBy = today.plusDays(60))
            planned(recipe("Tray bake chicken") { line(chicken, 100.0, "g") }, on = tomorrow)
        }
        val sim = PlanSimulator.simulate(k)
        DigestBuilder.build(k, sim) shouldBe DigestBuilder.build(k)
        DigestBuilder.build(k, sim.copy(reservations = emptyList())).shouldBeNull()
        // A reservation on a batch the snapshot doesn't have is skipped.
        DigestBuilder.build(k.copy(inventory = emptyList()), sim).shouldBeNull()
    }

    @Test
    fun `a reservation whose ingredient is missing is skipped`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 300.0, location = Location.FREEZER, useBy = today.plusDays(60))
            planned(recipe("Tray bake chicken") { line(chicken, 100.0, "g") }, on = tomorrow)
        }
        val sim = PlanSimulator.simulate(k)
        DigestBuilder.build(k.copy(ingredients = emptyList()), sim).shouldBeNull()
    }

    // ---- Thaw: leftovers ----

    @Test
    fun `tomorrow's leftovers slot with only frozen leftovers thaws them`() {
        val k = kitchen {
            val chili = cooked(recipe("Chili"), on = today.minusDays(10))
            leftover("Chili", 3.0, meal = chili, location = Location.FREEZER, useBy = today.plusDays(60)) // 1
            leftoversSlot(chili, on = tomorrow, mealType = MealType.LUNCH)
        }
        val thaw = digest(k).thaw.single().shouldBeInstanceOf<DigestThaw.Leftover>()
        thaw.itemId shouldBe 1L
        thaw.name shouldBe "Chili"
        thaw.sourceMealId shouldBe 1L
        thaw.portions shouldBe 1.0 // lunch default
        thaw.forMeal shouldBe DigestMeal(tomorrow, MealType.LUNCH, SlotKind.LEFTOVERS, 1L, k.dishesOf(1L))
    }

    @Test
    fun `the slot's own portions set how much is thawed`() {
        val k = kitchen {
            val chili = cooked(recipe("Chili"), on = today.minusDays(10))
            leftover("Chili", 1.0, meal = chili, location = Location.FREEZER, useBy = today.plusDays(30)) // 1
            leftover("Chili", 5.0, meal = chili, location = Location.FREEZER, useBy = today.plusDays(60)) // 2
            leftoversSlot(chili, on = tomorrow, mealType = MealType.DINNER, portions = 3)
        }
        digest(k).thaw.map { it.itemId to (it as DigestThaw.Leftover).portions } shouldBe
            listOf(1L to 1.0, 2L to 2.0)
    }

    @Test
    fun `fridge leftovers are eaten before frozen ones`() {
        val k = kitchen {
            val chili = cooked(recipe("Chili"), on = today.minusDays(1))
            leftover("Chili", 1.0, meal = chili, location = Location.FRIDGE, useBy = today.plusDays(2)) // 1
            leftover("Chili", 4.0, meal = chili, location = Location.FREEZER, useBy = today.plusDays(60)) // 2
            leftoversSlot(chili, on = tomorrow, mealType = MealType.DINNER) // 2 portions
        }
        val thaw = digest(k).thaw.single() as DigestThaw.Leftover
        thaw.itemId shouldBe 2L
        thaw.portions shouldBe 1.0
    }

    @Test
    fun `no thaw when the fridge leftovers cover tomorrow`() {
        val k = kitchen {
            val chili = cooked(recipe("Chili"), on = today.minusDays(1))
            leftover("Chili", 2.0, meal = chili, location = Location.FRIDGE, useBy = today.plusDays(2))
            leftover("Chili", 4.0, meal = chili, location = Location.FREEZER, useBy = today.plusDays(60))
            leftoversSlot(chili, on = tomorrow, mealType = MealType.LUNCH)
        }
        digest(k).thaw.shouldBeEmpty() // the digest is for the use-soon fridge leftover
    }

    @Test
    fun `today's leftovers slots take the fridge portions first`() {
        val k = kitchen {
            val chili = cooked(recipe("Chili"), on = today.minusDays(1))
            leftover("Chili", 2.0, meal = chili, location = Location.FRIDGE, useBy = today.plusDays(2)) // 1
            leftover("Chili", 4.0, meal = chili, location = Location.FREEZER, useBy = today.plusDays(60)) // 2
            leftoversSlot(chili, on = today, mealType = MealType.DINNER) // 2 portions, tonight
            leftoversSlot(chili, on = tomorrow, mealType = MealType.LUNCH) // 1 portion
        }
        val d = digest(k)
        d.tonight.shouldNotBeNull().kind shouldBe SlotKind.LEFTOVERS
        val thaw = d.thaw.single() as DigestThaw.Leftover
        thaw.itemId shouldBe 2L
        thaw.portions shouldBe 1.0
    }

    @Test
    fun `an eaten slot doesn't take portions`() {
        val k = kitchen {
            val chili = cooked(recipe("Chili"), on = today.minusDays(1))
            leftover("Chili", 1.0, meal = chili, location = Location.FRIDGE, useBy = today.plusDays(5)) // 1
            leftover("Chili", 4.0, meal = chili, location = Location.FREEZER, useBy = today.plusDays(60)) // 2
            leftoversSlot(chili, on = today, mealType = MealType.LUNCH)
        }
        val tomorrowLunch = PlanSlot(tomorrow, MealType.LUNCH, SlotKind.LEFTOVERS, mealId = 1L)
        // Uneaten, today's lunch takes the fridge portion and tomorrow's needs the freezer.
        digest(k.copy(planSlots = k.planSlots + tomorrowLunch)).thaw.map { it.itemId } shouldBe listOf(2L)
        // Eaten, it leaves the fridge portion for tomorrow.
        DigestBuilder.build(leftoversEaten(k).let { it.copy(planSlots = it.planSlots + tomorrowLunch) }).shouldBeNull()
    }

    @Test
    fun `leftovers past use-by tomorrow and other meals' leftovers are not drawn`() {
        val k = kitchen {
            val chili = cooked(recipe("Chili"), on = today.minusDays(1))
            val soup = cooked(recipe("Soup"), on = today.minusDays(1))
            leftover("Chili", 3.0, meal = chili, location = Location.FREEZER, useBy = today) // 1: gone tomorrow
            leftover("Soup", 3.0, meal = soup, location = Location.FREEZER, useBy = today.plusDays(60)) // 2
            leftover("Chili", 3.0, meal = chili, location = Location.FREEZER, useBy = today.plusDays(60)) // 3
            leftoversSlot(chili, on = tomorrow, mealType = MealType.LUNCH)
        }
        digest(k).thaw.map { it.itemId } shouldBe listOf(3L)
    }

    @Test
    fun `slots before today or after tomorrow are ignored`() {
        val k = kitchen {
            val chili = cooked(recipe("Chili"), on = today.minusDays(3))
            leftover("Chili", 3.0, meal = chili, location = Location.FREEZER, useBy = today.plusDays(60))
            leftoversSlot(chili, on = today.minusDays(1), mealType = MealType.LUNCH)
            leftoversSlot(chili, on = today.plusDays(2), mealType = MealType.LUNCH)
        }
        DigestBuilder.build(k).shouldBeNull()
    }

    @Test
    fun `ingredients and leftovers thaw together, by tomorrow's slot`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 300.0, location = Location.FREEZER, useBy = today.plusDays(60)) // 1
            val chili = cooked(recipe("Chili"), on = today.minusDays(10)) // meal 1
            leftover("Chili", 3.0, meal = chili, location = Location.FREEZER, useBy = today.plusDays(60)) // 2
            planned(recipe("Tray bake chicken") { line(chicken, 100.0, "g") }, on = tomorrow) // meal 2, dinner
            leftoversSlot(chili, on = tomorrow, mealType = MealType.LUNCH)
        }
        val thaw = digest(k).thaw
        thaw.map { it::class to it.itemId } shouldBe listOf(DigestThaw.Leftover::class to 2L, DigestThaw.Ingredient::class to 1L)
    }

    // ---- Thaw: made-ahead rubs and marinades (#253) ----

    @Test
    fun `tomorrow's meal using a frozen made-ahead rub thaws it after its ingredients`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 300.0, location = Location.FREEZER, useBy = today.plusDays(60)) // 1
            val rub = recipe("Cajun rub", type = RecipeType.SPICE_RUB)
            prepared(rub, location = Location.FREEZER) // 2
            planned(recipe("Cajun chicken") { line(chicken, 300.0, "g") }, on = tomorrow, seasonings = listOf(rub))
        }
        val thaw = digest(k).thaw
        thaw.map { it::class to it.itemId } shouldBe listOf(DigestThaw.Ingredient::class to 1L, DigestThaw.Prepared::class to 2L)
        val prepared = thaw[1] as DigestThaw.Prepared
        prepared.name shouldBe "Cajun rub"
        prepared.recipeId shouldBe 1L
        prepared.forMeal.dishes.map { it.recipeName } shouldBe listOf("Cajun chicken", "Cajun rub")
    }

    @Test
    fun `a frozen made-ahead rub for a later meal, or with one out of the freezer, isn't thawed`() {
        val later = kitchen {
            val rub = recipe("Cajun rub", type = RecipeType.SPICE_RUB)
            prepared(rub, location = Location.FREEZER)
            planned(recipe("Cajun chicken"), on = today.plusDays(2), seasonings = listOf(rub))
        }
        DigestBuilder.build(later).shouldBeNull()
        val unfrozen = kitchen {
            val rub = recipe("Cajun rub", type = RecipeType.SPICE_RUB)
            prepared(rub, location = Location.FREEZER)
            prepared(rub, location = Location.FRIDGE)
            planned(recipe("Cajun chicken"), on = tomorrow, seasonings = listOf(rub))
        }
        DigestBuilder.build(unfrozen).shouldBeNull()
    }

    // ---- Whole digest ----

    @Test
    fun `the same snapshot always gives the same digest`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 300.0, location = Location.FREEZER, useBy = today.plusDays(60))
            stock(ingredient("Spinach"), 100.0, useBy = today)
            planned(recipe("Soup"), on = today)
            planned(recipe("Tray bake chicken") { line(chicken, 100.0, "g") }, on = tomorrow)
        }
        val d = digest(k)
        d.tonight.shouldNotBeNull()
        d.useSoonCount shouldBe 1
        d.thaw.size shouldBe 1
        DigestBuilder.build(k) shouldBe d
    }

    // ---- Marinades (#15 AC4) ----

    // Now is Monday 16:00, dinner at 18:00: the next digest is Tuesday 16:00.

    private fun KitchenBuilder.marinade(name: String = "Yogurt marinade") = recipe(name, type = RecipeType.MARINADE)

    /** A marinated main that sits in its marinade [minHours] (#387: the time is the dish's). */
    private fun KitchenBuilder.marinated(name: String = "Kebabs", minHours: Double? = 4.0, maxHours: Double? = null) =
        recipe(name, seasoning = Seasoning.MARINATED, marinateMinHours = minHours, marinateMaxHours = maxHours)

    @Test
    fun `a marinade for tomorrow's dinner that starts before the next digest is listed`() {
        val k = kitchen {
            planned(marinated(minHours = 4.0, maxHours = 24.0), on = tomorrow, seasonings = listOf(marinade()))
        }
        val d = digest(k)
        d.tonight.shouldBeNull()
        val m = d.marinades.single()
        m.forMeal.date shouldBe tomorrow
        m.forMeal.mealType shouldBe MealType.DINNER
        m.forMeal.mealId shouldBe 1L
        m.forMeal.dishes.map { it.recipeName to it.role } shouldBe
            listOf("Kebabs" to DishRole.MAIN, "Yogurt marinade" to DishRole.SEASONING)
        m.recipeId shouldBe 2L
        m.name shouldBe "Yogurt marinade"
        m.startAt shouldBe tomorrow.atTime(14, 0)
        m.marinateMinHours shouldBe 4.0
        m.marinateMaxHours shouldBe 24.0
        m.late shouldBe false
    }

    @Test
    fun `a lunch marinade counts back from noon`() {
        val k = kitchen {
            planned(marinated(minHours = 8.0), on = tomorrow, mealType = MealType.LUNCH, seasonings = listOf(marinade()))
        }
        digest(k).marinades.single().startAt shouldBe tomorrow.atTime(4, 0)
    }

    @Test
    fun `a marinade that can start after the next digest waits for it`() {
        val k = kitchen {
            planned(marinated(minHours = 1.0), on = tomorrow, seasonings = listOf(marinade()))
            planned(marinated("Jerk chicken", minHours = 24.0), on = tomorrow.plusDays(1), seasonings = listOf(marinade("Jerk")))
        }
        DigestBuilder.build(k).shouldBeNull()
    }

    @Test
    fun `a start right at the next digest waits for it`() {
        val k = kitchen { planned(marinated(minHours = 2.0), on = tomorrow, seasonings = listOf(marinade())) }
        DigestBuilder.build(k).shouldBeNull()
        val earlier = kitchen { planned(marinated(minHours = 2.05), on = tomorrow, seasonings = listOf(marinade())) }
        digest(earlier).marinades.single().startAt shouldBe tomorrow.atTime(15, 57)
    }

    @Test
    fun `tonight's marinade is listed with tonight's dinner, late once its start has passed`() {
        val k = kitchen {
            planned(marinated(minHours = 1.0), on = today, seasonings = listOf(marinade()))
        }
        val d = digest(k)
        d.tonight.shouldNotBeNull().mealId shouldBe 1L
        d.marinades.single().run {
            startAt shouldBe today.atTime(17, 0)
            late shouldBe false
        }
        val tooLate = kitchen {
            planned(marinated(minHours = 4.0), on = today, seasonings = listOf(marinade()))
        }
        digest(tooLate).marinades.single().run {
            startAt shouldBe today.atTime(14, 0)
            late shouldBe true
        }
    }

    @Test
    fun `a meal already past, cooked or without a marinade has no reminder`() {
        val k = kitchen {
            val yogurt = marinade()
            val kebabs = marinated()
            planned(kebabs, on = today, mealType = MealType.LUNCH, seasonings = listOf(yogurt))
            planned(kebabs, on = tomorrow, seasonings = listOf(recipe("Smoky rub", type = RecipeType.SPICE_RUB, marinateMinHours = 4.0)))
            planned(marinated("Quick", minHours = null), on = tomorrow, mealType = MealType.LUNCH, seasonings = listOf(yogurt))
        }
        DigestBuilder.build(k).shouldBeNull()
    }

    @Test
    fun `a marinade since deleted has no reminder`() {
        val k = kitchen { planned(marinated(), on = tomorrow, seasonings = listOf(marinade())) }
        DigestBuilder.build(k.copy(recipes = k.recipes.filter { it.id != 2L })).shouldBeNull()
    }

    @Test
    fun `marinades are ordered by start, then meal`() {
        val k = kitchen {
            planned(marinated("Lamb", minHours = 20.0), on = tomorrow, seasonings = listOf(marinade("Long")))
            planned(marinated("Chicken", minHours = 6.0), on = tomorrow, mealType = MealType.LUNCH, seasonings = listOf(marinade("Lunch")))
            planned(marinated("Fish", minHours = 1.0), on = today, seasonings = listOf(marinade("Tonight")))
        }
        digest(k).marinades.map { it.name to it.startAt } shouldBe listOf(
            "Tonight" to today.atTime(17, 0),
            "Long" to today.atTime(22, 0),
            "Lunch" to tomorrow.atTime(6, 0),
        )
    }
}
