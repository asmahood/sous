package com.asmahood.sous.engine.grocery

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.snapshot.FIXTURE_TODAY
import com.asmahood.sous.engine.snapshot.KitchenBuilder
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.emptyKitchen
import com.asmahood.sous.engine.snapshot.kitchen
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import kotlin.random.Random

class GroceryAutoItemBuilderTest {

    private val today = FIXTURE_TODAY

    private fun build(
        k: KitchenSnapshot,
        covers: List<SubstituteCover> = emptyList(),
        buyOriginal: Set<BuyOriginal> = emptySet(),
    ) = GroceryAutoItemBuilder.build(k, covers = covers, buyOriginal = buyOriginal)

    private fun GroceryAutoItems.item(name: String): GroceryAutoItem? = items.singleOrNull { it.ingredient.name == name }

    // ---- Nothing to buy ----

    @Test
    fun `an empty kitchen needs nothing`() {
        build(emptyKitchen()) shouldBe GroceryAutoItems.EMPTY
    }

    @Test
    fun `a meal with everything in stock adds nothing`() {
        val k = kitchen {
            val beef = ingredient("Ground beef")
            stock(beef, 1000.0)
            planned(recipe("Chili") { line(beef, 500.0, "g") }, on = today.plusDays(1))
        }
        build(k).items.shouldBeEmpty()
    }

    // ---- Shortfalls (AC1, AC2) ----

    @Test
    fun `shortfalls add up across meals, scaled to portions, after stock`() {
        val k = kitchen {
            val chicken = ingredient("Chicken thighs")
            stock(chicken, 200.0)
            // Serves 4, planned for 2: needs 400 g. Then 4 portions of a 4-serving curry: 600 g.
            val trayBake = recipe("Tray bake") { line(chicken, 800.0, "g") }
            val curry = recipe("Curry") { line(chicken, 0.6, "kg") }
            planned(curry, on = today.plusDays(5), portions = 4)
            planned(trayBake, on = today.plusDays(3))
        }
        val item = build(k).item("Chicken thighs").shouldNotBeNull()
        item.amount!! shouldBe (800.0 plusOrMinus 1e-9)
        item.shortfall shouldBe (800.0 plusOrMinus 1e-9)
        item.baseUnit shouldBe BaseUnit.GRAM
        item.displayAmount shouldBe "800 g"
        item.stapleLevel.shouldBeNull()
        item.keepStocked.shouldBeNull()
        item.sources.map { Triple(it.name, it.date, it.amount) } shouldContainExactly listOf(
            Triple("Tray bake", today.plusDays(3), 200.0),
            Triple("Curry", today.plusDays(5), 600.0),
        )
        item.sources.map { it.mealType } shouldBe listOf(MealType.DINNER, MealType.DINNER)
    }

    @Test
    fun `sources carry when their meal was planned`() {
        lateinit var planned: com.asmahood.sous.engine.model.Meal
        val k = kitchen {
            val beef = ingredient("Ground beef")
            planned = planned(recipe("Chili") { line(beef, 500.0, "g") }, on = today.plusDays(1))
        }
        build(k).item("Ground beef").shouldNotBeNull().sources.single().mealCreatedAt shouldBe planned.createdAt
    }

    @Test
    fun `stock reserved for a meal after the window still goes to the earlier meals first`() {
        val k = kitchen {
            val rice = ingredient("Rice", usualLocation = Location.PANTRY)
            stock(rice, 300.0)
            val bowl = recipe("Rice bowl", servings = 2) { line(rice, 300.0, "g") }
            planned(bowl, on = today.plusDays(1))
            planned(bowl, on = today.plusDays(10))
        }
        build(k).item("Rice").shouldBeNull()
    }

    @Test
    fun `only planned cook meals from today through six days ahead count`() {
        val k = kitchen {
            val beef = ingredient("Beef")
            val chili = recipe("Chili", servings = 2) { line(beef, 100.0, "g") }
            planned(chili, on = today.minusDays(1))
            val first = planned(chili, on = today, mealType = MealType.LUNCH, portions = 2)
            planned(chili, on = today.plusDays(6))
            planned(chili, on = today.plusDays(7))
            cooked(chili, on = today.minusDays(2), leftovers = 2)
            leftoversSlot(first, on = today.plusDays(1))
        }
        val item = build(k).item("Beef").shouldNotBeNull()
        item.sources.map { it.date } shouldContainExactly listOf(today, today.plusDays(6))
        item.sources.map { it.mealType } shouldContainExactly listOf(MealType.LUNCH, MealType.DINNER)
        item.amount shouldBe 200.0
    }

    @Test
    fun `rubs, marinades and sides count, and the meal is named after its main`() {
        val k = kitchen {
            val pork = ingredient("Pork chops")
            val paprika = ingredient("Smoked paprika", usualLocation = Location.PANTRY)
            val potato = ingredient("Potatoes", usualLocation = Location.PANTRY)
            val chops = recipe("Pork chops", servings = 2) { line(pork, 400.0, "g") }
            val mash = recipe("Mash", type = RecipeType.SIDE, servings = 2) { line(potato, 500.0, "g") }
            val rub = recipe("BBQ rub", type = RecipeType.SPICE_RUB, servings = 2) { line(paprika, 10.0, "g") }
            stock(pork, 400.0)
            planned(chops, on = today.plusDays(2), sides = listOf(mash), seasonings = listOf(rub))
        }
        val result = build(k)
        result.items.map { it.ingredient.name } shouldContainExactly listOf("Potatoes", "Smoked paprika")
        result.item("Smoked paprika")!!.sources.single().name shouldBe "Pork chops"
        result.item("Smoked paprika")!!.amount shouldBe 10.0
    }

    @Test
    fun `expired stock does not cover a meal`() {
        val k = kitchen {
            val milk = ingredient("Milk", baseUnit = BaseUnit.MILLILITRE)
            stock(milk, 1000.0, useBy = today.plusDays(1))
            planned(recipe("Pancakes", servings = 2) { line(milk, 1.5, "L") }, on = today.plusDays(2))
        }
        val item = build(k).item("Milk").shouldNotBeNull()
        item.amount shouldBe 1500.0
        item.displayAmount shouldBe "1.5 L"
    }

    @Test
    fun `optional lines are never added`() {
        val k = kitchen {
            val cilantro = ingredient("Cilantro")
            val salt = staple("Salt")
            planned(
                recipe("Tacos") {
                    line(cilantro, 20.0, "g", optional = true)
                    line(cilantro, optional = true)
                    line(salt, optional = true)
                },
                on = today.plusDays(1),
            )
        }
        build(k).items.shouldBeEmpty()
    }

    // ---- Lines without a known amount ----

    @Test
    fun `a to taste line with no stock is added without an amount`() {
        val k = kitchen {
            val parsley = ingredient("Parsley")
            val garlic = ingredient("Garlic", baseUnit = BaseUnit.EACH, eachUnitName = "bulb")
            planned(
                recipe("Pasta") {
                    line(parsley)
                    line(garlic, 3.0, "clove")
                },
                on = today.plusDays(1),
            )
        }
        val result = build(k)
        result.items.map { it.ingredient.name } shouldContainExactly listOf("Garlic", "Parsley")
        result.items.forEach { item ->
            item.amount.shouldBeNull()
            item.displayAmount.shouldBeNull()
            item.shortfall shouldBe 0.0
            item.sources.single().amount.shouldBeNull()
        }
    }

    @Test
    fun `a to taste line with stock, or stock its meal reserved, is not added`() {
        val k = kitchen {
            val parsley = ingredient("Parsley")
            stock(parsley, 30.0)
            val cheese = ingredient("Parmesan")
            stock(cheese, 50.0)
            planned(
                recipe("Pasta", servings = 2) {
                    line(parsley)
                    line(cheese, 50.0, "g")
                    line(cheese)
                },
                on = today.plusDays(1),
            )
        }
        build(k).items.shouldBeEmpty()
    }

    @Test
    fun `a measured shortfall gives the amount when the same ingredient also has a to taste line`() {
        val k = kitchen {
            val butter = ingredient("Butter")
            planned(
                recipe("Toast", servings = 2) {
                    line(butter)
                    line(butter, 30.0, "g")
                },
                on = today.plusDays(1),
            )
        }
        build(k).item("Butter")!!.sources.single().amount shouldBe 30.0
    }

    // ---- Staples (AC3) ----

    @Test
    fun `low and out staples with stock rows are listed with their level`() {
        val k = kitchen {
            stock(staple("Paprika"), level = Level.LOW)
            stock(staple("Cumin"), level = Level.OUT)
            stock(staple("Oregano"), level = Level.FULL)
            stock(staple("Thyme"), level = Level.FULL, useBy = today.minusDays(1))
            staple("Saffron")
        }
        val result = build(k)
        result.items.map { it.ingredient.name to it.stapleLevel } shouldContainExactly listOf(
            "Cumin" to Level.OUT,
            "Paprika" to Level.LOW,
            "Thyme" to Level.OUT,
        )
        result.items.forEach {
            it.amount.shouldBeNull()
            it.sources.shouldBeEmpty()
        }
    }

    @Test
    fun `a never stocked staple is listed when a planned meal needs it`() {
        val k = kitchen {
            val saffron = staple("Saffron")
            val paprika = staple("Paprika")
            stock(paprika, level = Level.LOW)
            val oil = staple("Olive oil")
            stock(oil, level = Level.FULL)
            planned(
                recipe("Paella") {
                    line(saffron, 1.0, "pinch")
                    line(paprika, 1.0, "tsp")
                    line(oil, 2.0, "tbsp")
                },
                on = today.plusDays(4),
            )
        }
        val result = build(k)
        result.items.map { it.ingredient.name to it.stapleLevel } shouldContainExactly listOf(
            "Paprika" to Level.LOW,
            "Saffron" to Level.OUT,
        )
        result.items.forEach { it.sources.single().name shouldBe "Paella" }
    }

    // ---- Keep stocked (AC3) ----

    @Test
    fun `a keep stocked ingredient below its minimum tops up to it`() {
        val k = kitchen {
            val eggs = ingredient("Eggs", baseUnit = BaseUnit.EACH, eachUnitName = "egg", keepStockedMin = 6.0)
            stock(eggs, 2.0)
            val milk = ingredient("Milk", baseUnit = BaseUnit.MILLILITRE, keepStockedMin = 1000.0)
            stock(milk, 1000.0)
        }
        val result = build(k)
        val eggs = result.items.single()
        eggs.ingredient.name shouldBe "Eggs"
        eggs.keepStocked shouldBe KeepStockedShortfall(have = 2.0, min = 6.0)
        eggs.amount shouldBe 4.0
        eggs.shortfall shouldBe 0.0
        eggs.displayAmount shouldBe "4 eggs"
    }

    @Test
    fun `the keep stocked top up adds to a planned shortfall`() {
        val k = kitchen {
            val eggs = ingredient("Eggs", baseUnit = BaseUnit.EACH, eachUnitName = "egg", keepStockedMin = 6.0)
            stock(eggs, 2.0)
            planned(recipe("Frittata", servings = 2) { line(eggs, 3.0) }, on = today.plusDays(1))
        }
        val item = build(k).item("Eggs").shouldNotBeNull()
        item.shortfall shouldBe 1.0
        item.keepStocked shouldBe KeepStockedShortfall(have = 0.0, min = 6.0)
        item.amount shouldBe 7.0
    }

    @Test
    fun `keep stocked counts only unreserved stock, and only for exact tracking`() {
        val k = kitchen {
            val eggs = ingredient("Eggs", baseUnit = BaseUnit.EACH, keepStockedMin = 6.0)
            stock(eggs, 8.0, useBy = today.plusDays(30))
            planned(recipe("Frittata", servings = 2) { line(eggs, 4.0) }, on = today.plusDays(10))
            val oddStaple = ingredient("Flour", trackingMode = TrackingMode.LEVEL, keepStockedMin = 1.0)
            stock(oddStaple, level = Level.FULL)
        }
        val item = build(k).items.single()
        item.keepStocked shouldBe KeepStockedShortfall(have = 4.0, min = 6.0)
        item.displayAmount shouldBe "2"
        item.sources.shouldBeEmpty()
    }

    // ---- Substitutes (AC4) ----

    @Test
    fun `a need covered by a substitute is not added but is reported for its meal`() {
        val k = kitchen {
            val shallot = ingredient("Shallot")
            val onion = ingredient("Onion")
            val parsley = ingredient("Parsley")
            stock(onion, 500.0)
            val stew = recipe("Stew", servings = 2) {
                line(shallot, 100.0, "g")
                line(parsley)
            }
            planned(stew, on = today.plusDays(1))
            planned(stew, on = today.plusDays(2))
        }
        val covers = listOf(
            SubstituteCover(mealId = 1, ingredientId = 1, substituteIds = listOf(2)),
            SubstituteCover(mealId = 2, ingredientId = 3, substituteIds = listOf(2, 99)),
            SubstituteCover(mealId = 7, ingredientId = 1, substituteIds = listOf(2)),
        )
        val result = build(k, covers)
        val shallot = result.item("Shallot").shouldNotBeNull()
        shallot.sources.map { it.mealId } shouldContainExactly listOf(2L)
        shallot.amount shouldBe 100.0
        result.item("Parsley")!!.sources.map { it.mealId } shouldContainExactly listOf(1L)
        result.substitutions.map { Triple(it.mealId, it.ingredient.name, it.shortfall) } shouldContainExactly listOf(
            Triple(1L, "Shallot", 100.0),
            Triple(2L, "Parsley", null),
        )
        result.substitutions.forEach {
            it.substitutes.map { s -> s.name } shouldBe listOf("Onion")
            it.boughtOriginal shouldBe false
            it.name shouldBe "Stew"
        }
        result.substitutions.first().date shouldBe today.plusDays(1)
        result.substitutions.first().mealType shouldBe MealType.DINNER
    }

    @Test
    fun `buy the original puts the need back on the list`() {
        val k = kitchen {
            val shallot = ingredient("Shallot")
            ingredient("Onion").also { stock(it, 500.0) }
            planned(recipe("Stew", servings = 2) { line(shallot, 100.0, "g") }, on = today.plusDays(1))
        }
        val result = build(
            k,
            covers = listOf(SubstituteCover(1, 1, listOf(2))),
            buyOriginal = setOf(BuyOriginal(mealId = 1, ingredientId = 1)),
        )
        result.item("Shallot")!!.amount shouldBe 100.0
        result.substitutions.single().boughtOriginal shouldBe true
    }

    @Test
    fun `a covered keep stocked ingredient stays for its top up`() {
        val k = kitchen {
            val eggs = ingredient("Eggs", baseUnit = BaseUnit.EACH, keepStockedMin = 2.0)
            ingredient("Flax").also { stock(it, 100.0) }
            planned(recipe("Muffins", servings = 2) { line(eggs, 2.0) }, on = today.plusDays(1))
        }
        val item = build(k, covers = listOf(SubstituteCover(1, 1, listOf(2)))).item("Eggs").shouldNotBeNull()
        item.sources.shouldBeEmpty()
        item.shortfall shouldBe 0.0
        item.amount shouldBe 2.0
    }

    @Test
    fun `covers default to the simulation's, with the shortfall they cover`() {
        val k = kitchen {
            val shallot = ingredient("Shallot")
            val onion = ingredient("Onion")
            stock(onion, 150.0)
            substitution(shallot, 30.0, "g", KitchenBuilder.Part(onion, 75.0, "g"))
            val vinaigrette = recipe("Vinaigrette", servings = 2) { line(shallot, 60.0, "g") }
            planned(vinaigrette, on = today.plusDays(1)) // covered: takes all the onion
            planned(vinaigrette, on = today.plusDays(2)) // not covered
        }
        val result = GroceryAutoItemBuilder.build(k)
        val shallot = result.item("Shallot").shouldNotBeNull()
        shallot.sources.map { it.mealId } shouldContainExactly listOf(2L)
        shallot.amount shouldBe 60.0
        result.item("Onion").shouldBeNull()
        val substitution = result.substitutions.single()
        substitution.mealId shouldBe 1
        substitution.shortfall shouldBe 60.0
        substitution.substitutes.map { it.name } shouldBe listOf("Onion")
        substitution.boughtOriginal shouldBe false
    }

    @Test
    fun `buy the original with the simulation's covers lists the original whether or not the simulation knew`() {
        val k = kitchen {
            val shallot = ingredient("Shallot")
            val onion = ingredient("Onion")
            stock(onion, 500.0)
            substitution(shallot, 30.0, "g", KitchenBuilder.Part(onion, 75.0, "g"))
            planned(recipe("Vinaigrette", servings = 2) { line(shallot, 60.0, "g") }, on = today.plusDays(1))
        }
        val buy = setOf(BuyOriginal(mealId = 1, ingredientId = 1))
        val informed = GroceryAutoItemBuilder.build(k, PlanSimulator.simulate(k, buyOriginal = buy), buyOriginal = buy)
        val uninformed = GroceryAutoItemBuilder.build(k, buyOriginal = buy)
        for (result in listOf(informed, uninformed)) {
            result.item("Shallot")!!.amount shouldBe 60.0
            result.substitutions.single().boughtOriginal shouldBe true
            result.substitutions.single().shortfall shouldBe 60.0
        }
    }

    @Test
    fun `a to taste need the simulation covers is not added but is reported without an amount`() {
        val k = kitchen {
            val lemon = ingredient("Lemon")
            val lime = ingredient("Lime")
            stock(lime, 20.0)
            substitution(lemon, 1.0, "g", KitchenBuilder.Part(lime, 1.0, "g"))
            planned(recipe("Fish") { line(lemon) }, on = today.plusDays(1))
        }
        val result = GroceryAutoItemBuilder.build(k)
        result.items.shouldBeEmpty()
        val substitution = result.substitutions.single()
        substitution.ingredient.name shouldBe "Lemon"
        substitution.shortfall.shouldBeNull()
        substitution.substitutes.map { it.name } shouldBe listOf("Lime")

        val buy = setOf(BuyOriginal(mealId = 1, ingredientId = 1))
        val bought = GroceryAutoItemBuilder.build(k, PlanSimulator.simulate(k, buyOriginal = buy), buyOriginal = buy)
        bought.item("Lemon")!!.sources.single().amount.shouldBeNull()
        bought.substitutions.single().boughtOriginal shouldBe true
    }

    @Test
    fun `an out staple the simulation covers loses its meal, but a stocked one stays as a restock`() {
        fun withPaprika(stocked: Boolean) = kitchen {
            val paprika = staple("Paprika")
            val chili = ingredient("Chili powder")
            if (stocked) stock(paprika, level = Level.OUT)
            stock(chili, 50.0)
            substitution(paprika, 1.0, "g", KitchenBuilder.Part(chili, 1.0, "g"))
            planned(recipe("Rub") { line(paprika, 1.0, "g") }, on = today.plusDays(1))
        }
        val neverStocked = GroceryAutoItemBuilder.build(withPaprika(stocked = false))
        neverStocked.items.shouldBeEmpty()
        neverStocked.substitutions.single().ingredient.name shouldBe "Paprika"

        val stocked = GroceryAutoItemBuilder.build(withPaprika(stocked = true))
        val item = stocked.item("Paprika").shouldNotBeNull()
        item.stapleLevel shouldBe Level.OUT
        item.sources.shouldBeEmpty()
        stocked.substitutions.single().mealId shouldBe 1
    }

    // ---- Made-ahead seasonings and the meal's date ----

    /** Pork chops with a BBQ rub of flaky salt (to taste), smoked paprika and OUT pepper; [batch] may make the rub ahead. */
    private fun rubbedChops(asMain: Boolean = false, batch: KitchenBuilder.(Recipe) -> Unit = {}) = kitchen {
        val pork = ingredient("Pork chops")
        val salt = ingredient("Flaky salt")
        val paprika = ingredient("Smoked paprika")
        val pepper = staple("Pepper")
        stock(pork, 400.0)
        stock(pepper, level = Level.OUT)
        val chops = recipe("Pork chops", servings = 2) { line(pork, 400.0, "g") }
        val rub = recipe("BBQ rub", type = RecipeType.SPICE_RUB, servings = 2) {
            line(salt)
            line(paprika, 10.0, "g")
            line(pepper, 1.0, "g")
        }
        batch(rub)
        if (asMain) {
            planned(rub, on = today.plusDays(2))
        } else {
            planned(chops, on = today.plusDays(2), seasonings = listOf(rub))
        }
    }

    private fun GroceryAutoItems.rubNeeds() {
        items.map { it.ingredient.name } shouldContainExactly listOf("Flaky salt", "Pepper", "Smoked paprika")
        items.forEach { it.sources.map { source -> source.mealId } shouldBe listOf(1L) }
        item("Flaky salt")!!.amount.shouldBeNull()
        item("Smoked paprika")!!.amount shouldBe 10.0
        item("Pepper")!!.stapleLevel shouldBe Level.OUT
    }

    @Test
    fun `a rub with a made ahead batch good on the meal's day needs nothing for the meal`() {
        rubbedChops().let(::build).rubNeeds()

        val result = build(rubbedChops { prepared(it, useBy = today.plusDays(2)) })
        val pepper = result.items.single()
        pepper.ingredient.name shouldBe "Pepper"
        pepper.stapleLevel shouldBe Level.OUT
        pepper.sources.shouldBeEmpty()
    }

    @Test
    fun `a made ahead batch past its use by or out, or a rub planned as a main, still needs the rub's lines`() {
        build(rubbedChops { prepared(it, useBy = today.plusDays(1)) }).rubNeeds()
        build(rubbedChops { prepared(it, level = Level.OUT) }).rubNeeds()
        build(rubbedChops(asMain = true) { prepared(it) }).rubNeeds()
    }

    @Test
    fun `a to taste line whose stock is past its use by on the meal's day is added`() {
        fun parsley(useBy: Int) = kitchen {
            val parsley = ingredient("Parsley")
            stock(parsley, 30.0, useBy = today.plusDays(useBy.toLong()))
            planned(recipe("Pasta") { line(parsley) }, on = today.plusDays(3))
        }
        val item = build(parsley(useBy = 2)).item("Parsley").shouldNotBeNull()
        item.amount.shouldBeNull()
        item.sources.single().date shouldBe today.plusDays(3)

        build(parsley(useBy = 3)).items.shouldBeEmpty()
    }

    @Test
    fun `a to taste line whose stock is past its use by is reported covered by an in stock substitute`() {
        val k = kitchen {
            val lemon = ingredient("Lemon")
            val lime = ingredient("Lime")
            stock(lemon, 20.0, useBy = today.plusDays(1))
            stock(lime, 20.0)
            substitution(lemon, 1.0, "g", KitchenBuilder.Part(lime, 1.0, "g"))
            planned(recipe("Fish") { line(lemon) }, on = today.plusDays(3))
        }
        val result = GroceryAutoItemBuilder.build(k)
        result.items.shouldBeEmpty()
        val substitution = result.substitutions.single()
        substitution.ingredient.name shouldBe "Lemon"
        substitution.mealId shouldBe 1
        substitution.shortfall.shouldBeNull()
        substitution.substitutes.map { it.name } shouldBe listOf("Lime")
    }

    // ---- Display ----

    @Test
    fun `display amounts read naturally`() {
        val k = kitchen {
            ingredient("Beef")
            ingredient("Stock", baseUnit = BaseUnit.MILLILITRE)
            ingredient("Lemons", baseUnit = BaseUnit.EACH, eachUnitName = "lemon")
            ingredient("Limes", baseUnit = BaseUnit.EACH)
            ingredient("Potatoes", baseUnit = BaseUnit.EACH, eachUnitName = "potato")
        }
        fun show(index: Int, amount: Double) = GroceryAutoItemBuilder.displayAmount(amount, k.ingredients[index])
        show(0, 1500.0) shouldBe "1.5 kg"
        show(0, 250.0) shouldBe "250 g"
        show(1, 750.0) shouldBe "750 ml"
        show(2, 1.5) shouldBe "2 lemons"
        show(2, 1.0) shouldBe "1 lemon"
        show(2, 1.0 + 1e-12) shouldBe "1 lemon"
        show(3, 2.2) shouldBe "3"
        show(4, 2.0) shouldBe "2 potatoes"
        show(4, 1.0) shouldBe "1 potato"
    }

    // ---- Determinism ----

    @Test
    fun `the result does not depend on the order of the snapshot's rows`() {
        val k = kitchen {
            val chicken = ingredient("Chicken")
            val eggs = ingredient("Eggs", baseUnit = BaseUnit.EACH, keepStockedMin = 6.0)
            val paprika = staple("Paprika")
            stock(paprika, level = Level.LOW)
            stock(chicken, 100.0)
            stock(chicken, 150.0, useBy = today.plusDays(2))
            stock(eggs, 1.0)
            val a = recipe("A", servings = 2) {
                line(chicken, 300.0, "g")
                line(eggs, 2.0)
                line(paprika)
            }
            val b = recipe("B", servings = 2) { line(chicken, 200.0, "g") }
            planned(a, on = today.plusDays(1))
            planned(b, on = today.plusDays(1), mealType = MealType.LUNCH)
            planned(a, on = today.plusDays(3))
        }
        val expected = build(k)
        expected.items.map { it.ingredient.name } shouldContainExactly listOf("Chicken", "Eggs", "Paprika")
        val random = Random(199)
        repeat(5) {
            val shuffled = k.copy(
                ingredients = k.ingredients.shuffled(random),
                inventory = k.inventory.shuffled(random),
                recipeIngredients = k.recipeIngredients.shuffled(random),
                meals = k.meals.shuffled(random),
                mealDishes = k.mealDishes.shuffled(random),
                planSlots = k.planSlots.shuffled(random),
            )
            GroceryAutoItemBuilder.build(shuffled, PlanSimulator.simulate(shuffled)) shouldBe expected
        }
    }
}
