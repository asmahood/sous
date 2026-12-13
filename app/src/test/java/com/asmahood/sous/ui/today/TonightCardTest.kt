package com.asmahood.sous.ui.today

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.toKitchenSettings
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.grocery.BuyOriginal
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.model.Substitution
import com.asmahood.sous.engine.model.SubstitutionPart
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.plan.SessionRef
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** The Tonight card read from the plan and a kitchen run through the real plan simulator. */
@RunWith(SousJUnitRunner::class)
class TonightCardTest {

    private val today = LocalDate.of(2026, 12, 8)
    private val now: Instant = today.atTime(9, 0).toInstant(ZoneOffset.UTC)

    private val chicken = exact(1, "Chicken")
    private val rice = exact(2, "Rice")
    private val lemon = exact(3, "Lemon")
    private val salt = staple(4, "Salt")
    private val oil = staple(5, "Oil")
    private val pepper = exact(6, "Pepper")
    private val parsley = exact(7, "Parsley")
    private val tomatoes = exact(8, "Tomatoes").copy(baseUnit = BaseUnit.EACH, eachUnitName = "can")
    private val ingredients = listOf(chicken, rice, lemon, salt, oil, pepper, parsley, tomatoes)

    private val recipes = mutableListOf<Recipe>()
    private val lines = mutableListOf<RecipeIngredient>()
    private val inventory = mutableListOf<InventoryItem>()
    private val meals = mutableListOf<Meal>()
    private val dishes = mutableListOf<MealDish>()
    private val slots = mutableListOf<PlanSlot>()
    private val substitutions = mutableListOf<Substitution>()
    private val substitutionParts = mutableListOf<SubstitutionPart>()
    private val buyOriginal = mutableSetOf<BuyOriginal>()

    @Test
    fun `a missing ingredient a substitute covers isn't missing, and the card says what's used instead`() {
        // Lemon by parsley, gram for gram; salt by pepper (a staple's line is checked by level).
        recipe(10, "Lemon chicken", 2, line(chicken, 400.0), line(lemon, 20.0), line(salt, null))
        stock(chicken, 500.0)
        stock(parsley, 50.0)
        stock(pepper, 50.0)
        level(salt, Level.OUT)
        substitute(1, lemon, 10.0, parsley to 10.0)
        substitute(2, salt, 1.0, pepper to 1.0)
        cookMeal(1, MealType.DINNER, portions = 2)

        val card = card(beforeDinner = false) as TonightCard.Cook
        assertEquals(emptyList<String>(), card.missing)
        assertEquals(Bucket.READY, card.bucket)
        assertEquals(listOf(CardSubstitute("parsley", "lemon"), CardSubstitute("pepper", "salt")), card.substitutes)
    }

    @Test
    fun `a need the user buys the original for is missing, and its substitute isn't named`() {
        recipe(10, "Lemon chicken", 2, line(chicken, 400.0), line(lemon, 20.0), line(salt, null), line(rice, null))
        stock(chicken, 500.0)
        stock(parsley, 50.0)
        stock(pepper, 50.0)
        level(salt, Level.OUT)
        substitute(1, lemon, 10.0, parsley to 10.0)
        substitute(2, salt, 1.0, pepper to 1.0)
        substitute(3, rice, 1.0, pepper to 1.0)
        cookMeal(1, MealType.DINNER, portions = 2)
        // An exact line, a staple and a "to taste" line.
        buyOriginal += listOf(BuyOriginal(1, lemon.id), BuyOriginal(1, salt.id), BuyOriginal(1, rice.id))

        val card = card(beforeDinner = false) as TonightCard.Cook
        assertEquals(listOf("Lemon", "Salt", "Rice"), card.missing)
        assertEquals(emptyList<CardSubstitute>(), card.substitutes)
    }

    @Test
    fun `with no substitute in stock the card names none`() {
        recipe(10, "Lemon chicken", 2, line(chicken, 400.0), line(lemon, 20.0))
        stock(chicken, 500.0)
        substitute(1, lemon, 10.0, parsley to 10.0)
        cookMeal(1, MealType.DINNER, portions = 2)

        val card = card(beforeDinner = false) as TonightCard.Cook
        assertEquals(listOf("Lemon"), card.missing)
        assertEquals(emptyList<CardSubstitute>(), card.substitutes)
    }

    @Test
    fun `nothing planned today is no card`() {
        cookMeal(1, MealType.DINNER, days = 1)

        assertNull(card(beforeDinner = false))
    }

    @Test
    fun `dinner with everything in stock is ready`() {
        recipe(10, "Garlic chicken", 2, line(chicken, 400.0), line(salt, 1.0))
        stock(chicken, 500.0)
        level(salt, Level.FULL)
        cookMeal(1, MealType.DINNER, main = 10, portions = 2)

        val card = card(beforeDinner = false) as TonightCard.Cook
        assertEquals(SlotRef(today, MealType.DINNER), card.slot)
        assertEquals(listOf("Garlic chicken"), card.dishes)
        assertEquals(10L, card.recipeId)
        assertEquals(2, card.portions)
        assertEquals(Bucket.READY, card.bucket)
        assertEquals(emptyList<String>(), card.missing)
    }

    @Test
    fun `the card names the meal's rub or marinade, and none without one`() {
        recipe(10, "Pork chops", 2)
        recipe(30, "Cajun rub", 2)
        cookMeal(1, MealType.DINNER, main = 10, portions = 2)

        assertNull((card(beforeDinner = false) as TonightCard.Cook).seasoning)

        dishes += MealDish(19, 1, 30, "Cajun rub", DishRole.SEASONING)

        val card = card(beforeDinner = false) as TonightCard.Cook
        assertEquals("Cajun rub", card.seasoning)
        assertEquals(listOf("Pork chops"), card.dishes)
    }

    @Test
    fun `the meal's own reserved stock isn't missing`() {
        // What can I make would see none of this chicken: tonight's dinner reserves it all.
        recipe(10, "Garlic chicken", 2, line(chicken, 400.0))
        stock(chicken, 400.0)
        cookMeal(1, MealType.DINNER, main = 10, portions = 2)

        assertEquals(Bucket.READY, (card(beforeDinner = false) as TonightCard.Cook).bucket)
    }

    @Test
    fun `shortfalls, OUT staples and unstocked to-taste lines are missing, slightly short and optional aren't`() {
        recipe(
            10, "Garlic chicken", 2,
            line(chicken, 400.0), // 350 of 400: slightly short
            line(lemon, 2.0), // none
            line(salt, 1.0), // OUT
            line(oil, 1.0), // LOW: present
            line(pepper, null), // to taste, none
            line(parsley, 10.0, optional = true), // optional, none
        )
        recipe(11, "Rice", 2, line(rice, 200.0)) // 100 of 200: short
        stock(chicken, 350.0)
        stock(rice, 100.0)
        level(salt, Level.OUT)
        level(oil, Level.LOW)
        cookMeal(1, MealType.DINNER, main = 10, sides = listOf(11), portions = 2)

        val card = card(beforeDinner = false) as TonightCard.Cook
        assertEquals(listOf("Lemon", "Salt", "Pepper", "Rice"), card.missing)
        assertEquals(Bucket.NEEDS_SHOPPING, card.bucket)
        assertEquals(listOf("Garlic chicken", "Rice"), card.dishes)
    }

    @Test
    fun `a counted line is checked against its need rounded up to a kitchen fraction, as in its recipe`() {
        // 0.6 can for 2 servings at 1 portion: 0.3 can, which reads (and is checked) as ⅓ can.
        recipe(10, "Tomato soup", 2)
        lines += RecipeIngredient(id = 1000, recipeId = 10, position = 0, originalText = "Tomatoes", ingredientId = tomatoes.id, amount = 0.6, unit = "can")
        // 0.26 of ⅓: 78%, short (though 87% of the unrounded 0.3).
        stock(tomatoes, 0.26)
        cookMeal(1, MealType.DINNER, main = 10, portions = 1)

        val card = card(beforeDinner = false) as TonightCard.Cook
        assertEquals(listOf("Tomatoes"), card.missing)
        assertEquals(Bucket.ALMOST, card.bucket)
    }

    @Test
    fun `an expired staple is OUT`() {
        recipe(10, "Garlic chicken", 2, line(salt, 1.0))
        level(salt, Level.FULL, useBy = today.minusDays(1))
        cookMeal(1, MealType.DINNER, main = 10, portions = 2)

        val card = card(beforeDinner = false) as TonightCard.Cook
        assertEquals(listOf("Salt"), card.missing)
        assertEquals(Bucket.ALMOST, card.bucket)
    }

    @Test
    fun `an earlier meal's reservation leaves tonight short`() {
        recipe(10, "Garlic chicken", 2, line(chicken, 400.0))
        stock(chicken, 400.0)
        cookMeal(1, MealType.LUNCH, main = 10, portions = 2)
        cookMeal(2, MealType.DINNER, main = 10, portions = 2)

        assertEquals(listOf("Chicken"), (card(beforeDinner = false) as TonightCard.Cook).missing)
    }

    @Test
    fun `frozen stock it draws on is to thaw`() {
        recipe(10, "Garlic chicken", 2, line(chicken, 400.0))
        stock(chicken, 400.0, Location.FREEZER)
        cookMeal(1, MealType.DINNER, main = 10, portions = 2)

        assertEquals(listOf("Chicken"), (card(beforeDinner = false) as TonightCard.Cook).thaw)
    }

    @Test
    fun `a frozen made-ahead rub it uses is to thaw, after its ingredients`() {
        recipe(10, "Cajun chicken", 2, line(chicken, 400.0))
        recipes += Recipe(
            id = 20, name = "Cajun rub", type = RecipeType.SPICE_RUB, servings = 2,
            source = RecipeSource.MANUAL, createdAt = now, updatedAt = now,
        )
        stock(chicken, 400.0, Location.FREEZER)
        inventory += InventoryItem(
            id = 9, kind = InventoryKind.PREPARED, recipeId = 20, name = "Cajun rub",
            location = Location.FREEZER, level = Level.FULL, useBy = today.plusDays(60), addedAt = now,
        )
        cookMeal(1, MealType.DINNER, main = 10, portions = 2)
        dishes += MealDish(19, 1, 20, "Cajun rub", DishRole.SEASONING)

        val card = card(beforeDinner = false) as TonightCard.Cook
        assertEquals(listOf("Chicken", "Cajun rub"), card.thaw)
        assertEquals(listOf("Cajun chicken"), card.dishes)
    }

    @Test
    fun `a rub with a made-ahead batch misses none of its spices, one without does`() {
        recipe(10, "Cajun chicken", 2)
        recipes += Recipe(
            id = 20, name = "Cajun rub", type = RecipeType.SPICE_RUB, servings = 2,
            source = RecipeSource.MANUAL, createdAt = now, updatedAt = now,
        )
        lines += RecipeIngredient(id = 2000, recipeId = 20, position = 0, originalText = "Salt", ingredientId = salt.id, amount = 1.0, unit = "g")
        level(salt, Level.OUT)
        cookMeal(1, MealType.DINNER, main = 10, portions = 2)
        dishes += MealDish(19, 1, 20, "Cajun rub", DishRole.SEASONING)
        assertEquals(listOf("Salt"), (card(beforeDinner = false) as TonightCard.Cook).missing)

        inventory += InventoryItem(
            id = 9, kind = InventoryKind.PREPARED, recipeId = 20, name = "Cajun rub",
            location = Location.PANTRY, level = Level.FULL, useBy = today.plusDays(60), addedAt = now,
        )
        val card = card(beforeDinner = false) as TonightCard.Cook
        assertEquals(emptyList<String>(), card.missing)
        assertEquals(Bucket.READY, card.bucket)
    }

    @Test
    fun `before dinner time, a planned lunch comes first`() {
        recipe(10, "Garlic chicken", 2)
        recipe(11, "Soup", 2)
        cookMeal(1, MealType.LUNCH, main = 11)
        cookMeal(2, MealType.DINNER, main = 10)

        assertEquals(SlotRef(today, MealType.LUNCH), card(beforeDinner = true)?.slot)
        assertEquals(SlotRef(today, MealType.DINNER), card(beforeDinner = false)?.slot)
    }

    @Test
    fun `a skipped, cooked or eaten lunch falls through to dinner`() {
        recipe(10, "Garlic chicken", 2)
        cookMeal(2, MealType.DINNER, main = 10)

        slots += PlanSlot(today, MealType.LUNCH, SlotKind.SKIP)
        assertEquals(MealType.DINNER, card(beforeDinner = true)?.slot?.mealType)

        slots.removeAll { it.mealType == MealType.LUNCH }
        cookMeal(1, MealType.LUNCH, main = 10, status = MealStatus.COOKED)
        assertEquals(MealType.DINNER, card(beforeDinner = true)?.slot?.mealType)

        slots.removeAll { it.mealType == MealType.LUNCH }
        slots += PlanSlot(today, MealType.LUNCH, SlotKind.LEFTOVERS, mealId = 2, consumedAt = now)
        assertEquals(MealType.DINNER, card(beforeDinner = true)?.slot?.mealType)
    }

    @Test
    fun `a cooked dinner is no card`() {
        recipe(10, "Garlic chicken", 2)
        cookMeal(1, MealType.DINNER, main = 10, status = MealStatus.COOKED)

        assertNull(card(beforeDinner = false))
    }

    @Test
    fun `leftovers tonight name their meal and where it was cooked`() {
        recipe(10, "Chili", 4)
        cookMeal(1, MealType.DINNER, main = 10, days = -1)
        slots += PlanSlot(today, MealType.DINNER, SlotKind.LEFTOVERS, mealId = 1)

        val card = card(beforeDinner = false) as TonightCard.Leftovers
        assertEquals(listOf("Chili"), card.dishes)
        assertEquals(SessionRef.Slot(SlotRef(today.minusDays(1), MealType.DINNER)), card.from)
        assertEquals(2, card.portions) // the dinner default
        assertEquals(10L, card.recipeId)
    }

    @Test
    fun `the slot's own portions are shown`() {
        recipe(10, "Garlic chicken", 2)
        cookMeal(1, MealType.DINNER, main = 10, portions = 4, slotPortions = 3)

        val card = card(beforeDinner = false) as TonightCard.Cook
        assertEquals(4, card.portions)
        assertEquals(3, card.eatsHere)
    }

    @Test
    fun `a meal whose recipes are gone has no recipe to open`() {
        cookMeal(1, MealType.DINNER, main = null)

        assertNull(card(beforeDinner = false)?.recipeId)
    }

    // ---- Fixture ----

    private fun card(beforeDinner: Boolean): TonightCard? {
        val snapshot = KitchenSnapshot(
            now = now,
            zone = ZoneOffset.UTC,
            settings = Settings(dinnerPortions = 2, lunchPortions = 1).toKitchenSettings(),
            ingredients = ingredients,
            ingredientUnits = emptyList(),
            inventory = inventory.toList(),
            recipes = recipes.toList(),
            recipeIngredients = lines.toList(),
            recipeCuisines = emptyList(),
            meals = meals.toList(),
            mealDishes = dishes.toList(),
            planSlots = slots.toList(),
            substitutions = substitutions.toList(),
            substitutionParts = substitutionParts.toList(),
        )
        val kitchen = KitchenState(snapshot, PlanSimulator.simulate(snapshot, buyOriginal), 2, emptyList(), emptyMap(), buyOriginal.toSet())
        val entries = slots.sortedWith(compareBy({ it.date }, { it.mealType.ordinal })).map { slot ->
            PlanEntry(slot, meals.firstOrNull { it.id == slot.mealId }, dishes.filter { it.mealId == slot.mealId })
        }
        return tonightCard(today, beforeDinner, entries, kitchen)
    }

    private fun exact(id: Long, name: String) = Ingredient(
        id = id, name = name, categoryId = 1, trackingMode = TrackingMode.EXACT, baseUnit = BaseUnit.GRAM,
        usualLocation = Location.FRIDGE, shelfLifeSource = ShelfLifeSource.SOUS_ESTIMATE,
    )

    private fun staple(id: Long, name: String) = exact(id, name).copy(trackingMode = TrackingMode.LEVEL)

    private class Line(val ingredient: Ingredient, val amount: Double?, val optional: Boolean)

    private fun line(ingredient: Ingredient, amount: Double?, optional: Boolean = false) = Line(ingredient, amount, optional)

    private fun recipe(id: Long, name: String, servings: Int, vararg recipeLines: Line) {
        recipes += Recipe(
            id = id, name = name, type = RecipeType.MAIN, servings = servings,
            source = RecipeSource.MANUAL, createdAt = now, updatedAt = now,
        )
        recipeLines.forEachIndexed { i, l ->
            lines += RecipeIngredient(
                id = id * 100 + i, recipeId = id, position = i, originalText = l.ingredient.name,
                ingredientId = l.ingredient.id, amount = l.amount, unit = l.amount?.let { "g" }, optional = l.optional,
            )
        }
    }

    private fun substitute(id: Long, of: Ingredient, grams: Double, vararg parts: Pair<Ingredient, Double>) {
        substitutions += Substitution(id = id, ingredientId = of.id, originalAmount = grams, originalUnit = "g", source = SubstitutionSource.USER)
        parts.forEach { (ingredient, amount) ->
            substitutionParts += SubstitutionPart(substitutionParts.size + 1L, id, ingredient.id, amount, "g")
        }
    }

    private fun stock(ingredient: Ingredient, grams: Double, location: Location = Location.FRIDGE) {
        inventory += InventoryItem(
            id = inventory.size + 1L, kind = InventoryKind.INGREDIENT, ingredientId = ingredient.id,
            location = location, amount = grams, useBy = today.plusDays(5), addedAt = now,
        )
    }

    private fun level(ingredient: Ingredient, level: Level, useBy: LocalDate? = null) {
        inventory += InventoryItem(
            id = inventory.size + 1L, kind = InventoryKind.INGREDIENT, ingredientId = ingredient.id,
            location = Location.PANTRY, level = level, useBy = useBy, addedAt = now,
        )
    }

    private fun cookMeal(
        id: Long,
        mealType: MealType,
        main: Long? = 10,
        sides: List<Long> = emptyList(),
        portions: Int = 2,
        days: Long = 0,
        status: MealStatus = MealStatus.PLANNED,
        slotPortions: Int? = null,
    ) {
        meals += Meal(id = id, status = status, portions = portions, cookedAt = if (status == MealStatus.COOKED) now else null, createdAt = now)
        dishes += MealDish(id * 10, id, main, recipes.firstOrNull { it.id == main }?.name ?: "Gone", DishRole.MAIN)
        sides.forEachIndexed { i, side ->
            dishes += MealDish(id * 10 + 1 + i, id, side, recipes.first { it.id == side }.name, DishRole.SIDE)
        }
        slots += PlanSlot(today.plusDays(days), mealType, SlotKind.COOK, id, slotPortions)
    }
}
