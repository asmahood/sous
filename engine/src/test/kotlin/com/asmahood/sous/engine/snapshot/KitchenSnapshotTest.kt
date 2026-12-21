package com.asmahood.sous.engine.snapshot

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SlotPortions
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.engine.nutrition.UncountedReason
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.engine.substitution.SubstituteChoice
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class KitchenSnapshotTest {

    private val today = FIXTURE_TODAY

    // ---- Time and settings ----

    @Test
    fun `today and the time of day are local to the zone`() {
        val k = emptyKitchen().copy(now = Instant.parse("2026-12-08T03:30:00Z"))
        k.today shouldBe LocalDate.of(2026, 12, 8)
        k.currentTime shouldBe LocalTime.of(3, 30)

        val toronto = k.copy(zone = ZoneId.of("America/Toronto"))
        toronto.today shouldBe LocalDate.of(2026, 12, 7)
        toronto.currentTime shouldBe LocalTime.of(22, 30)
    }

    @Test
    fun `portions come from the slot when it sets them, else the meal type default`() {
        lateinit var dish: Recipe
        val k = kitchen {
            settings { copy(dinnerPortions = 4, lunchPortions = 1) }
            dish = recipe("Soup")
            planned(dish, on = today, MealType.DINNER, portions = 6)
            planned(dish, on = today.plusDays(1), MealType.DINNER)
            skip(today.plusDays(2), MealType.LUNCH)
        }
        k.portionsFor(today, MealType.DINNER) shouldBe 6
        k.portionsFor(today.plusDays(1), MealType.DINNER) shouldBe 4
        k.portionsFor(today.plusDays(2), MealType.LUNCH) shouldBe 1
        k.portionsFor(today.plusDays(9), MealType.LUNCH) shouldBe 1
    }

    @Test
    fun `an empty slot's override sets its portions, a filled slot's own portions win`() {
        lateinit var dish: Recipe
        val base = kitchen {
            settings { copy(dinnerPortions = 4, lunchPortions = 1) }
            dish = recipe("Soup")
            planned(dish, on = today, MealType.DINNER, portions = 6)
            planned(dish, on = today.plusDays(1), MealType.DINNER)
        }
        val k = base.copy(
            slotPortionOverrides = listOf(
                SlotPortions(base.today, MealType.DINNER, 3),
                SlotPortions(base.today.plusDays(1), MealType.DINNER, 5),
                SlotPortions(base.today.plusDays(2), MealType.LUNCH, 2),
            ),
        )
        k.portionsFor(k.today, MealType.DINNER) shouldBe 6
        // A filled slot without portions eats the default, not a stray override.
        k.portionsFor(k.today.plusDays(1), MealType.DINNER) shouldBe 4
        k.portionsFor(k.today.plusDays(2), MealType.LUNCH) shouldBe 2
        k.portionsFor(k.today.plusDays(2), MealType.DINNER) shouldBe 4
    }

    // ---- Catalog and recipe lines ----

    @Test
    fun `catalog lookups`() {
        var garlicId = 0L
        val k = kitchen {
            val garlic = ingredient("Garlic")
            garlicId = garlic.id
            unit(garlic, "clove", 5.0)
            ingredient("Onion")
        }
        k.ingredient(1)?.name shouldBe "Garlic"
        k.ingredient(99) shouldBe null
        k.unitsOf(garlicId).map { it.unit } shouldBe listOf("clove")
        k.unitsOf(2).shouldBeEmpty()
    }

    @Test
    fun `lines are in order with amounts in base units`() {
        lateinit var stew: Recipe
        val k = kitchen {
            val beef = ingredient("Beef")
            val garlic = ingredient("Garlic")
            unit(garlic, "clove", 5.0)
            val egg = ingredient("Egg", baseUnit = BaseUnit.EACH, eachUnitName = "egg")
            val salt = staple("Salt")
            stew = recipe("Stew") {
                line(beef, 1.5, "kg")
                line(garlic, 3.0, "clove")
                line(egg, 2.0)
                line(salt)
                line(garlic, 1.0, "cup", optional = true)
            }
        }

        val lines = k.linesOf(stew.id)
        lines.map { it.ingredient.name } shouldBe listOf("Beef", "Garlic", "Egg", "Salt", "Garlic")
        (lines[0].amount as LineAmount.Base).amount shouldBe (1500.0 plusOrMinus 1e-9)
        lines[0].amount.shouldBeInstanceOf<LineAmount.Base>().baseUnit shouldBe BaseUnit.GRAM
        lines[1].amount shouldBe LineAmount.Base(15.0, BaseUnit.GRAM)
        lines[2].amount shouldBe LineAmount.Base(2.0, BaseUnit.EACH)
        lines[3].amount shouldBe LineAmount.ToTaste
        lines[4].amount shouldBe LineAmount.Unconverted("cup")
        lines.map { it.optional } shouldBe listOf(false, false, false, false, true)
        k.linesOf(99).shouldBeEmpty()
    }

    @Test
    fun `lines sort by position and skip a missing ingredient`() {
        lateinit var dish: Recipe
        val base = kitchen {
            val a = ingredient("A")
            val b = ingredient("B")
            dish = recipe("Dish") {
                line(a, 1.0)
                line(b, 2.0)
            }
        }
        val reordered = base.copy(
            recipeIngredients = base.recipeIngredients.reversed().mapIndexed { i, line -> line.copy(position = i) },
        )
        reordered.linesOf(dish.id).map { it.ingredient.name } shouldBe listOf("B", "A")

        val dangling = base.copy(ingredients = base.ingredients.filter { it.name != "A" })
        dangling.linesOf(dish.id).map { it.ingredient.name } shouldBe listOf("B")
    }

    @Test
    fun `recipe and cuisine lookups`() {
        lateinit var tacos: Recipe
        var mexicanId = 0L
        val k = kitchen {
            val mexican = cuisine("Mexican")
            mexicanId = mexican.id
            tacos = recipe("Tacos", cuisines = listOf(mexican, cuisine("Tex-Mex")))
        }
        k.recipe(tacos.id)?.name shouldBe "Tacos"
        k.recipe(99) shouldBe null
        k.cuisinesOf(tacos.id) shouldBe setOf(mexicanId, 2L)
        k.cuisinesOf(99) shouldBe emptySet()
    }

    // ---- Inventory ----

    @Test
    fun `batches, leftovers and use-by status`() {
        var milkId = 0L
        val k = kitchen {
            val milk = ingredient("Milk", baseUnit = BaseUnit.MILLILITRE)
            milkId = milk.id
            stock(milk, 1000.0, useBy = today.plusDays(1))
            stock(milk, 500.0, useBy = today.minusDays(1))
            stock(staple("Salt"), level = Level.LOW)
            leftover("Chili", 3.0, useBy = today.plusDays(5))
        }

        val milk = k.batchesOf(milkId)
        milk.map { it.amount } shouldBe listOf(1000.0, 500.0)
        k.batchesOf(2).single().level shouldBe Level.LOW
        k.batchesOf(99).shouldBeEmpty()
        k.leftovers.map { it.name } shouldBe listOf("Chili")

        k.useByStatus(milk[0]) shouldBe UseByStatus.USE_SOON
        k.useByStatus(milk[1]) shouldBe UseByStatus.EXPIRED
        k.useByStatus(k.leftovers.single()) shouldBe UseByStatus.FINE
        k.useByStatus(k.batchesOf(2).single()) shouldBe UseByStatus.FINE
        k.copy(settings = k.settings.copy(useSoonWindowDays = 5)).useByStatus(k.leftovers.single()) shouldBe
            UseByStatus.USE_SOON
    }

    // ---- Plan ----

    @Test
    fun `planned cook meals from today in cooking order`() {
        val k = kitchen {
            val soup = recipe("Soup")
            val salad = recipe("Salad", type = RecipeType.SIDE)
            planned(soup, on = today.plusDays(1), MealType.DINNER, sides = listOf(salad))
            planned(soup, on = today.plusDays(1), MealType.LUNCH)
            planned(soup, on = today, MealType.DINNER)
            planned(soup, on = today.minusDays(1), MealType.DINNER)
            cooked(soup, on = today.plusDays(2))
        }

        val planned = k.plannedCookMeals()
        planned.map { it.slot.date to it.slot.mealType } shouldBe listOf(
            today to MealType.DINNER,
            today.plusDays(1) to MealType.LUNCH,
            today.plusDays(1) to MealType.DINNER,
        )
        planned.last().dishes.map { it.role } shouldBe listOf(DishRole.MAIN, DishRole.SIDE)
        k.plannedCookMeals(from = today.minusDays(1)).size shouldBe 4
        k.plannedCookMeals(from = today.plusDays(2)).shouldBeEmpty()
    }

    @Test
    fun `a planned meal without a cook slot is not on the plan`() {
        val k = kitchen { planned(recipe("Soup"), on = today) }
        val unslotted = k.copy(planSlots = emptyList())
        unslotted.plannedCookMeals().shouldBeEmpty()
        unslotted.cookSlotOf(1) shouldBe null
        k.cookSlotOf(1)?.date shouldBe today
    }

    @Test
    fun `meal date is the cook slot's date, else the local cooked date`() {
        val k = kitchen {
            val soup = recipe("Soup")
            val meal = cooked(soup, on = today.minusDays(2))
            leftoversSlot(meal, on = today.minusDays(1))
        }
        val meal = k.meals.single()
        k.mealDate(meal) shouldBe today.minusDays(2)

        // No slot: cooked 2026-12-05T18:00Z is still the 5th in UTC, the 6th in Tokyo.
        val unslotted = k.copy(planSlots = emptyList())
        unslotted.mealDate(meal) shouldBe today.minusDays(2)
        unslotted.copy(zone = ZoneId.of("Asia/Tokyo")).mealDate(meal) shouldBe today.minusDays(1)

        unslotted.mealDate(meal.copy(cookedAt = null)) shouldBe null
    }

    @Test
    fun `dishes of a meal`() {
        val k = kitchen {
            planned(recipe("Soup"), on = today, sides = listOf(recipe("Bread")))
        }
        k.dishesOf(1).map { it.recipeName } shouldBe listOf("Soup", "Bread")
        k.dishesOf(99).shouldBeEmpty()
    }

    // ---- History ----

    @Test
    fun `cooked dishes are newest first with the recipe's cuisine and protein`() {
        var chiliId = 0L
        val k = kitchen {
            val mexican = cuisine("Mexican")
            val chili = recipe("Chili", protein = Protein.BEEF, cuisines = listOf(mexican))
            chiliId = chili.id
            val rice = recipe("Rice", type = RecipeType.SIDE)
            cooked(chili, on = today.minusDays(10), rating = Rating.MEH)
            cooked(chili, on = today.minusDays(2), rating = Rating.UP, sides = listOf(rice))
            planned(chili, on = today.plusDays(1))
        }

        k.cookedDishes.map { it.date to it.recipeName } shouldBe listOf(
            today.minusDays(2) to "Chili",
            today.minusDays(2) to "Rice",
            today.minusDays(10) to "Chili",
        )
        val latest = k.cookedDishes.first()
        latest.role shouldBe DishRole.MAIN
        latest.rating shouldBe Rating.UP
        latest.mainProtein shouldBe Protein.BEEF
        latest.cuisineIds shouldBe setOf(1L)
        latest.recipeId shouldBe chiliId
        k.cookedDishes[1].mainProtein shouldBe null
    }

    @Test
    fun `history counts cooks and keeps the latest rating given`() {
        var chiliId = 0L
        var newId = 0L
        val k = kitchen {
            val chili = recipe("Chili")
            chiliId = chili.id
            newId = recipe("New").id
            cooked(chili, on = today.minusDays(20), rating = Rating.DOWN)
            cooked(chili, on = today.minusDays(9), rating = Rating.UP)
            cooked(chili, on = today.minusDays(1))
        }

        k.historyOf(chiliId) shouldBe RecipeHistory(
            timesCooked = 3,
            lastCookedOn = today.minusDays(1),
            latestRating = Rating.UP,
        )
        k.historyOf(chiliId).neverCooked shouldBe false
        k.historyOf(newId) shouldBe RecipeHistory.NEVER_COOKED
        k.historyOf(newId).neverCooked shouldBe true
    }

    @Test
    fun `cooks of a recipe are newest first, one per cooked meal, with slot, portions, rating and pairing`() {
        var chiliId = 0L
        var riceId = 0L
        var newId = 0L
        val k = kitchen {
            val chili = recipe("Chili")
            chiliId = chili.id
            val rice = recipe("Rice", type = RecipeType.SIDE)
            riceId = rice.id
            newId = recipe("New").id
            cooked(chili, on = today.minusDays(10), mealType = MealType.LUNCH, portions = 2, rating = Rating.MEH)
            cooked(chili, on = today.minusDays(2), portions = 6, rating = Rating.UP, sides = listOf(rice))
            cooked(rice, on = today.minusDays(5))
            planned(chili, on = today.plusDays(1))
        }

        k.cooksOf(chiliId) shouldBe listOf(
            RecipeCook(mealId = 2, date = today.minusDays(2), mealType = MealType.DINNER, portions = 6, rating = Rating.UP, pairedWith = listOf("Rice")),
            RecipeCook(mealId = 1, date = today.minusDays(10), mealType = MealType.LUNCH, portions = 2, rating = Rating.MEH, pairedWith = emptyList()),
        )
        k.cooksOf(riceId).map { it.mealId to it.pairedWith } shouldBe listOf(2L to listOf("Chili"), 3L to emptyList())
        k.cooksOf(riceId).first().rating shouldBe null
        k.cooksOf(newId).shouldBeEmpty()
    }

    @Test
    fun `a cook with no slot has no meal type, and a recipe twice in one meal is one cook`() {
        var soupId = 0L
        val k = kitchen {
            val soup = recipe("Soup")
            soupId = soup.id
            cooked(soup, on = today.minusDays(1), rating = Rating.DOWN, sides = listOf(soup))
        }
        k.cooksOf(soupId).single().pairedWith shouldBe emptyList()
        k.cooksOf(soupId).single().rating shouldBe Rating.DOWN
        k.copy(planSlots = emptyList()).cooksOf(soupId).single().mealType shouldBe null
    }

    @Test
    fun `cook sessions are every cooked meal newest first, main then sides then seasonings`() {
        val k = kitchen {
            val chili = recipe("Chili")
            val rice = recipe("Rice", type = RecipeType.SIDE)
            val slaw = recipe("Slaw", type = RecipeType.SIDE)
            cooked(chili, on = today.minusDays(10), mealType = MealType.LUNCH, portions = 2, rating = Rating.MEH)
            cooked(chili, on = today.minusDays(2), portions = 6, rating = Rating.UP, sides = listOf(rice, slaw))
            cooked(rice, on = today.minusDays(2))
            planned(chili, on = today.plusDays(1))
        }
        // A rub added to the second meal before its sides were: still listed last.
        val withRub = k.copy(
            mealDishes = listOf(MealDish(id = 0, mealId = 2, recipeId = null, recipeName = "Cajun rub", role = DishRole.SEASONING)) + k.mealDishes,
        )

        val sessions = withRub.cookSessions
        sessions.map { it.mealId } shouldBe listOf(3L, 2L, 1L)
        sessions[1].date shouldBe today.minusDays(2)
        sessions[1].mealType shouldBe MealType.DINNER
        sessions[1].portions shouldBe 6
        sessions[1].dishes.map { it.recipeName to it.role } shouldBe listOf(
            "Chili" to DishRole.MAIN,
            "Rice" to DishRole.SIDE,
            "Slaw" to DishRole.SIDE,
            "Cajun rub" to DishRole.SEASONING,
        )
        sessions[1].dishes.first().rating shouldBe Rating.UP
        sessions[2].mealType shouldBe MealType.LUNCH
        sessions.forEach { session -> session.cookedAt shouldBe withRub.meals.single { it.id == session.mealId }.cookedAt }
        withRub.copy(planSlots = emptyList()).cookSessions.first().mealType shouldBe null
        emptyKitchen().cookSessions.shouldBeEmpty()
    }

    @Test
    fun `suits of a rub or marinade`() {
        val k = kitchen {
            recipe("Cajun rub", type = RecipeType.SPICE_RUB, suits = setOf(Protein.CHICKEN, Protein.PORK))
            recipe("House rub", type = RecipeType.SPICE_RUB)
        }
        k.suitsOf(1) shouldBe setOf(Protein.CHICKEN, Protein.PORK)
        k.suitsOf(2) shouldBe emptySet()
        k.suitsOf(99) shouldBe emptySet()
    }

    @Test
    fun `pairings of a base are its cooks as a main or side, newest first, with its own seasoning and rating`() {
        lateinit var chicken: Recipe
        lateinit var cajun: Recipe
        lateinit var jerk: Recipe
        val k = kitchen {
            chicken = recipe("Roast chicken")
            val rice = recipe("Rice", type = RecipeType.SIDE)
            cajun = recipe("Cajun rub", type = RecipeType.SPICE_RUB)
            jerk = recipe("Jerk rub", type = RecipeType.SPICE_RUB)
            cooked(chicken, on = today.minusDays(9), seasonings = listOf(cajun), seasoningRating = Rating.UP)
            cooked(chicken, on = today.minusDays(5))
            cooked(chicken, on = today.minusDays(2), seasonings = listOf(jerk, cajun), seasoningRating = Rating.DOWN)
            cooked(recipe("Steak"), on = today.minusDays(1), sides = listOf(chicken), seasonings = listOf(cajun))
            planned(chicken, on = today.plusDays(1), seasonings = listOf(cajun))
        }
        k.pairingsOf(chicken.id) shouldBe listOf(
            // As a side of the steak: the steak's rub isn't the chicken's.
            BasePairing(mealId = 4, date = today.minusDays(1), seasoningId = null, rating = null),
            BasePairing(mealId = 3, date = today.minusDays(2), seasoningId = jerk.id, rating = Rating.DOWN),
            BasePairing(mealId = 2, date = today.minusDays(5), seasoningId = null, rating = null),
            BasePairing(mealId = 1, date = today.minusDays(9), seasoningId = cajun.id, rating = Rating.UP),
        )
        k.pairingsOf(cajun.id).shouldBeEmpty()

        val deleted = k.copy(
            mealDishes = k.mealDishes.map { if (it.recipeId == jerk.id) it.copy(recipeId = null) else it },
        )
        deleted.pairingsOf(chicken.id).first().seasoningId shouldBe null
        // A meal whose main was deleted pairs with nothing.
        val noMain = k.copy(mealDishes = k.mealDishes.map { if (it.recipeId == chicken.id) it.copy(recipeId = null) else it })
        noMain.pairingsOf(chicken.id).shouldBeEmpty()
    }

    @Test
    fun `pairings with a seasoning are its bases, most recently paired first, with the latest rated pairing`() {
        lateinit var chicken: Recipe
        lateinit var pork: Recipe
        lateinit var rice: Recipe
        lateinit var cajun: Recipe
        val k = kitchen {
            chicken = recipe("Roast chicken")
            pork = recipe("Pork chops")
            rice = recipe("Rice", type = RecipeType.SIDE)
            cajun = recipe("Cajun rub", type = RecipeType.SPICE_RUB)
            val jerk = recipe("Jerk rub", type = RecipeType.SPICE_RUB)
            cooked(chicken, on = today.minusDays(9), seasonings = listOf(cajun), seasoningRating = Rating.UP)
            cooked(chicken, on = today.minusDays(6), sides = listOf(rice), seasonings = listOf(cajun))
            cooked(pork, on = today.minusDays(3), seasonings = listOf(jerk, cajun), seasoningRating = Rating.DOWN)
            cooked(chicken, on = today.minusDays(1))
            planned(pork, on = today.plusDays(1), seasonings = listOf(cajun))
        }
        k.pairingsWith(cajun.id) shouldBe listOf(
            SeasoningPairing(pork.id, "Pork chops", timesPaired = 1, lastPairedOn = today.minusDays(3), latestRating = Rating.DOWN),
            SeasoningPairing(chicken.id, "Roast chicken", timesPaired = 2, lastPairedOn = today.minusDays(6), latestRating = Rating.UP),
        )
        k.pairingsWith(chicken.id).shouldBeEmpty()

        // A deleted base keeps its name; a meal of sides only pairs with its first side.
        val changed = k.copy(
            mealDishes = k.mealDishes.map {
                when (it.recipeId) {
                    chicken.id -> it.copy(recipeId = null)
                    pork.id -> it.copy(role = DishRole.SIDE)
                    else -> it
                }
            },
        )
        changed.pairingsWith(cajun.id) shouldBe listOf(
            SeasoningPairing(pork.id, "Pork chops", timesPaired = 1, lastPairedOn = today.minusDays(3), latestRating = Rating.DOWN),
            SeasoningPairing(null, "Roast chicken", timesPaired = 2, lastPairedOn = today.minusDays(6), latestRating = Rating.UP),
        )
        // A deleted rub has no history to show.
        k.copy(mealDishes = k.mealDishes.map { if (it.recipeId == cajun.id) it.copy(recipeId = null) else it })
            .pairingsWith(cajun.id).shouldBeEmpty()
    }

    @Test
    fun `a side's own seasoning pairs with that side, and the main's with the main (#364)`() {
        lateinit var steak: Recipe
        lateinit var carrots: Recipe
        lateinit var herb: Recipe
        lateinit var honey: Recipe
        val k = kitchen {
            steak = recipe("Steak")
            carrots = recipe("Roast carrots", type = RecipeType.SIDE, seasoning = Seasoning.GLAZED)
            herb = recipe("Herb rub", type = RecipeType.SPICE_RUB)
            honey = recipe("Honey glaze", type = RecipeType.GLAZE)
            cooked(
                steak,
                on = today.minusDays(3),
                sides = listOf(carrots),
                seasonings = listOf(herb),
                sideSeasonings = mapOf(carrots to honey),
                seasoningRating = Rating.UP,
            )
            // One rub on both the steak and (as a seasoning) the carrots.
            cooked(steak, on = today.minusDays(1), sides = listOf(carrots), seasonings = listOf(herb), sideSeasonings = mapOf(carrots to herb))
        }
        k.pairingsOf(steak.id) shouldBe listOf(
            BasePairing(mealId = 2, date = today.minusDays(1), seasoningId = herb.id, rating = null),
            BasePairing(mealId = 1, date = today.minusDays(3), seasoningId = herb.id, rating = Rating.UP),
        )
        k.pairingsOf(carrots.id) shouldBe listOf(
            BasePairing(mealId = 2, date = today.minusDays(1), seasoningId = herb.id, rating = null),
            BasePairing(mealId = 1, date = today.minusDays(3), seasoningId = honey.id, rating = Rating.UP),
        )
        k.pairingsWith(honey.id) shouldBe listOf(
            SeasoningPairing(carrots.id, "Roast carrots", timesPaired = 1, lastPairedOn = today.minusDays(3), latestRating = Rating.UP),
        )
        k.pairingsWith(herb.id).map { it.baseName to it.timesPaired } shouldBe listOf("Steak" to 2, "Roast carrots" to 1)
        val glaze = k.dishesOf(1).single { it.recipeId == honey.id }
        k.baseOf(glaze)?.recipeId shouldBe carrots.id
    }

    @Test
    fun `a deleted recipe keeps its history by name only`() {
        val k = kitchen {
            cooked(recipe("Chili", protein = Protein.BEEF, cuisines = listOf(cuisine("Mexican"))), on = today.minusDays(1))
        }
        val deleted = k.copy(
            recipes = emptyList(),
            recipeCuisines = emptyList(),
            mealDishes = k.mealDishes.map { it.copy(recipeId = null) },
        )
        val dish = deleted.cookedDishes.single()
        dish.recipeName shouldBe "Chili"
        dish.recipeId shouldBe null
        dish.mainProtein shouldBe null
        dish.cuisineIds shouldBe emptySet()
        deleted.historyOf(1) shouldBe RecipeHistory.NEVER_COOKED
    }

    @Test
    fun `a cooked meal with no date is left out of history`() {
        val k = kitchen { cooked(recipe("Chili"), on = today.minusDays(1)) }
        val undated = k.copy(planSlots = emptyList(), meals = k.meals.map { it.copy(cookedAt = null) })
        undated.cookedDishes.shouldBeEmpty()
        undated.meals.single().status shouldBe MealStatus.COOKED
    }

    // ---- Substitutions ----

    @Test
    fun `substitutes for an ingredient are its own, and two-way single-part ones in reverse`() {
        val k = kitchen {
            val shallot = ingredient("Shallot")
            val onion = ingredient("Onion")
            val buttermilk = ingredient("Buttermilk", baseUnit = BaseUnit.MILLILITRE)
            val milk = ingredient("Milk", baseUnit = BaseUnit.MILLILITRE)
            val lemon = ingredient("Lemon juice", baseUnit = BaseUnit.MILLILITRE)
            substitution(shallot, 30.0, "g", KitchenBuilder.Part(onion, 40.0, "g"), twoWay = true, note = "Milder")
            substitution(
                buttermilk,
                1.0,
                "cup",
                KitchenBuilder.Part(milk, 1.0, "cup"),
                KitchenBuilder.Part(lemon, 1.0, "tbsp"),
                twoWay = true,
            )
            substitution(onion, 1.0, "g", KitchenBuilder.Part(shallot, 1.0, "g"), hidden = true)
            substitution(onion, 1.0, "g") // no parts
            substitution(onion, 1.0, "g", KitchenBuilder.Part(onion, 1.0, "g")) // itself
        }
        val forShallot = k.substitutesFor(1).single()
        forShallot.substitution.note shouldBe "Milder"
        forShallot.reversed shouldBe false
        forShallot.amount shouldBe 30.0
        forShallot.unit shouldBe "g"
        forShallot.parts.map { it.ingredientId to it.amount } shouldBe listOf(2L to 40.0)

        val forOnion = k.substitutesFor(2).single()
        forOnion.reversed shouldBe true
        forOnion.forIngredientId shouldBe 2
        forOnion.amount shouldBe 40.0
        forOnion.unit shouldBe "g"
        forOnion.parts.single().let { (it.ingredientId to it.amount) shouldBe (1L to 30.0) }

        k.substitutesFor(3).single().parts.map { it.ingredientId } shouldBe listOf(4L, 5L)
        k.substitutesFor(4).shouldBeEmpty() // multi-part: not reversed
        k.substitutesFor(5).shouldBeEmpty()
        k.substitutesFor(99).shouldBeEmpty()
    }

    @Test
    fun `a substitution naming an unknown ingredient is left out`() {
        val k = kitchen {
            val shallot = ingredient("Shallot")
            val onion = ingredient("Onion")
            substitution(shallot, 1.0, "g", KitchenBuilder.Part(onion, 1.0, "g"))
        }
        k.copy(ingredients = k.ingredients.take(1)).substitutesFor(1).shouldBeEmpty()
        k.copy(ingredients = k.ingredients.drop(1)).substitutesFor(1).shouldBeEmpty()
    }

    @Test
    fun `a meal's substitution choices by recipe line, with original kept and hidden or deleted picks left out`() {
        val k = kitchen {
            val shallot = ingredient("Shallot")
            val onion = ingredient("Onion")
            val leek = ingredient("Leek")
            val sub = substitution(shallot, 1.0, "g", KitchenBuilder.Part(onion, 1.0, "g"))
            val hidden = substitution(onion, 1.0, "g", KitchenBuilder.Part(leek, 1.0, "g"), hidden = true)
            lateinit var first: RecipeIngredient
            lateinit var second: RecipeIngredient
            lateinit var third: RecipeIngredient
            lateinit var fourth: RecipeIngredient
            val recipe = recipe("Salad") {
                first = line(shallot, 30.0, "g")
                second = line(onion, 30.0, "g")
                third = line(onion, 10.0, "g")
                fourth = line(shallot, 10.0, "g")
            }
            val meal = planned(recipe, on = today.plusDays(1))
            mealSubstitution(meal, first, sub)
            mealSubstitution(meal, second, null)
            mealSubstitution(meal, third, hidden)
            mealSubstitutionId(meal, fourth, 99)
        }
        k.substitutionsOf(1) shouldBe mapOf(1L to 1L, 2L to null)
        k.substitutionsOf(2) shouldBe emptyMap()
        k.substituteChoiceOf(1, 1) shouldBe SubstituteChoice.Pick(1)
        k.substituteChoiceOf(1, 2) shouldBe SubstituteChoice.Original
        k.substituteChoiceOf(1, 3) shouldBe SubstituteChoice.Auto
        k.substituteChoiceOf(1, 4) shouldBe SubstituteChoice.Auto
    }

    @Test
    fun `a cook's substitutions name the original and its substitutes, by dish then line`() {
        var chiliId = 0L
        var riceId = 0L
        val k = kitchen {
            val shallot = ingredient("Shallot")
            val onion = ingredient("Onion")
            val buttermilk = ingredient("Buttermilk")
            val milk = ingredient("Milk")
            val lemon = ingredient("Lemon juice")
            val butter = ingredient("Butter")
            val oil = ingredient("Oil")
            val byOnion = substitution(shallot, 1.0, "g", KitchenBuilder.Part(onion, 1.0, "g"))
            val byMilk = substitution(
                buttermilk,
                1.0,
                "cup",
                KitchenBuilder.Part(milk, 1.0, "cup"),
                KitchenBuilder.Part(lemon, 1.0, "tbsp"),
            )
            // Two-way: oil for butter, used here the other way round.
            val butterOil = substitution(butter, 1.0, "g", KitchenBuilder.Part(oil, 1.0, "g"), twoWay = true, hidden = true)
            lateinit var shallotLine: RecipeIngredient
            lateinit var buttermilkLine: RecipeIngredient
            lateinit var oilLine: RecipeIngredient
            val chili = recipe("Chili") {
                buttermilkLine = line(buttermilk, 1.0, "cup")
                shallotLine = line(shallot, 30.0, "g")
            }
            chiliId = chili.id
            val rice = recipe("Rice", type = RecipeType.SIDE) { oilLine = line(oil, 10.0, "g") }
            riceId = rice.id
            val meal = cooked(chili, on = today.minusDays(1), sides = listOf(rice))
            // Rows in another order than dish and line order.
            mealSubstitution(meal, oilLine, butterOil)
            mealSubstitution(meal, shallotLine, byOnion)
            mealSubstitution(meal, buttermilkLine, byMilk)
        }

        val chili = listOf(
            CookSubstitution(chiliId, 1, "Buttermilk", listOf("Milk", "Lemon juice")),
            CookSubstitution(chiliId, 2, "Shallot", listOf("Onion")),
        )
        val rice = CookSubstitution(riceId, 3, "Oil", listOf("Butter"))
        k.cookSessions.single().substitutions shouldBe chili + rice
        k.cooksOf(chiliId).single().substitutions shouldBe chili
        k.cooksOf(riceId).single().substitutions shouldBe listOf(rice)
    }

    @Test
    fun `a cook's substitutions leave out deleted ones and ones that no longer replace their line`() {
        val k = kitchen {
            val shallot = ingredient("Shallot")
            val onion = ingredient("Onion")
            val leek = ingredient("Leek")
            val byOnion = substitution(shallot, 1.0, "g", KitchenBuilder.Part(onion, 1.0, "g"))
            lateinit var deletedLine: RecipeIngredient
            lateinit var editedLine: RecipeIngredient
            val soup = recipe("Soup") {
                deletedLine = line(shallot, 30.0, "g")
                // Was a shallot line when cooked; the recipe now says leek.
                editedLine = line(leek, 30.0, "g")
            }
            val meal = cooked(soup, on = today.minusDays(1))
            mealSubstitution(meal, deletedLine, substitution = null)
            mealSubstitution(meal, editedLine, byOnion)
        }
        k.cookSessions.single().substitutions.shouldBeEmpty()
        k.cooksOf(1).single().substitutions.shouldBeEmpty()
    }

    @Test
    fun `equal snapshots are equal`() {
        val build = {
            kitchen {
                val beef = ingredient("Beef", trackingMode = TrackingMode.EXACT)
                stock(beef, 500.0)
                cooked(recipe("Chili") { line(beef, 500.0, "g") }, on = today.minusDays(1), leftovers = 2)
            }
        }
        val a = build()
        a.cookedDishes // force a lazy value: it must not affect equality
        a shouldBe build()
    }

    // ---- Nutrition ----

    private class NutritionKitchen(val snapshot: KitchenSnapshot, val stew: Recipe, val rub: Recipe, val bare: Recipe)

    /**
     * A stew of 400 g chicken (25 g protein per 100 g) and 2 g pepper with no nutrition, a rub of
     * 4 g salt (38 758 mg sodium per 100 g), and a recipe of pepper alone; each serves 4.
     */
    private fun nutritionKitchen(proteinThresholdGrams: Int = 20): NutritionKitchen {
        lateinit var stew: Recipe
        lateinit var rub: Recipe
        lateinit var bare: Recipe
        var chickenId = 0L
        var saltId = 0L
        val snapshot = kitchen {
            settings { copy(nutrition = nutrition.copy(proteinThresholdGrams = proteinThresholdGrams)) }
            val chicken = ingredient("chicken").also { chickenId = it.id }
            val pepper = ingredient("pepper")
            val salt = ingredient("salt").also { saltId = it.id }
            stew = recipe("Stew", servings = 4) {
                line(chicken, 400.0, "g")
                line(pepper, 2.0, "g")
            }
            rub = recipe("Salt rub", type = RecipeType.SPICE_RUB, servings = 4) { line(salt, 4.0, "g") }
            bare = recipe("Pepper", servings = 4) { line(pepper, 2.0, "g") }
        }
        return NutritionKitchen(
            snapshot.copy(
                ingredientNutrition = listOf(
                    IngredientNutrition(ingredientId = chickenId, proteinG = 25.0, sodiumMg = 70.0, source = NutritionSource.SEED),
                    IngredientNutrition(ingredientId = saltId, sodiumMg = 38_758.0, source = NutritionSource.SEED),
                ),
            ),
            stew,
            rub,
            bare,
        )
    }

    @Test
    fun `nutritionOf sums the linked lines per serving and lists the rest as uncounted`() {
        val k = nutritionKitchen()

        val stew = k.snapshot.nutritionOf(k.stew.id)!!

        stew.perServing.amount(Nutrient.PROTEIN)!! shouldBe (25.0 plusOrMinus 1e-9)
        stew.perServing.amount(Nutrient.SODIUM)!! shouldBe (70.0 plusOrMinus 1e-9)
        stew.perServing.amount(Nutrient.FIBRE).shouldBeNull()
        stew.uncounted.map { it.line.ingredient.name to it.reason } shouldBe
            listOf("pepper" to UncountedReason.NO_NUTRITION)
    }

    @Test
    fun `nutritionOf is null for an unknown recipe, and a recipe with no linked lines counts nothing`() {
        val k = nutritionKitchen()

        k.snapshot.nutritionOf(999).shouldBeNull()
        val bare = k.snapshot.nutritionOf(k.bare.id)!!
        bare.perServing.values.keys.shouldBeEmpty()
        bare.isIncomplete shouldBe true
        bare.badges.shouldBeEmpty()
    }

    @Test
    fun `the snapshot's protein threshold decides High in protein`() {
        nutritionKitchen(proteinThresholdGrams = 20).let { it.snapshot.nutritionOf(it.stew.id)!! }.badges shouldBe
            listOf(NutritionBadge.HIGH_PROTEIN)
        nutritionKitchen(proteinThresholdGrams = 30).let { it.snapshot.nutritionOf(it.stew.id)!! }.run {
            proteinThresholdGrams shouldBe 30
            badges.shouldBeEmpty()
        }
    }

    @Test
    fun `a seasoning adds its per-serving values, and an unknown one is skipped`() {
        val k = nutritionKitchen()
        val stew = k.snapshot.nutritionOf(k.stew.id)!!

        val rubbed = k.snapshot.nutritionOf(k.stew.id, k.rub.id)!!

        rubbed.perServing.amount(Nutrient.SODIUM)!! shouldBe (70.0 + 4 * 38_758.0 / 100 / 4 plusOrMinus 1e-9)
        rubbed.perServing.amount(Nutrient.PROTEIN)!! shouldBe (25.0 plusOrMinus 1e-9)
        rubbed.isMain shouldBe true
        k.snapshot.nutritionOf(k.stew.id, seasoningId = 999) shouldBeSameInstanceAs stew
    }

    @Test
    fun `nutrition is worked out once per snapshot`() {
        val k = nutritionKitchen()

        k.snapshot.nutritionOf(k.stew.id) shouldBeSameInstanceAs k.snapshot.nutritionOf(k.stew.id)
        k.snapshot.nutritionOf(k.stew.id, k.rub.id) shouldBeSameInstanceAs k.snapshot.nutritionOf(k.stew.id, k.rub.id)
    }
}
