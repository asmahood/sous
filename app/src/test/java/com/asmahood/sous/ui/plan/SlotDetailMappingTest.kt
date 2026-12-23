package com.asmahood.sous.ui.plan

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.plan.LeftoverOption
import com.asmahood.sous.engine.grocery.BuyOriginal
import com.asmahood.sous.engine.grocery.SubstituteCover
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SlotPortions
import com.asmahood.sous.engine.model.Substitution
import com.asmahood.sous.engine.model.SubstitutionPart
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.today.ingredient
import com.asmahood.sous.ui.today.recipe
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(SousJUnitRunner::class)
class SlotDetailMappingTest {

    private val plan = PlanFixture()

    private fun detail(ref: com.asmahood.sous.data.plan.SlotRef, kitchen: KitchenState = plan.kitchen()): SlotDetailUi? {
        val weeks = buildPlanDays(WINDOW, plan.entries(), kitchen)
        return buildSlotDetail(ref, weeks, plan.entries(), kitchen)
    }

    @Test
    fun `a planned cook slot has its dishes, portions, leftovers and where it can move`() {
        plan.meal(1, "Chili", "Rice", portions = 6, mainRecipeId = 100, sideRecipeIds = listOf(200))
        plan.cook(1, 0, DINNER)
        plan.leftovers(1, 1, LUNCH)
        plan.skip(2, DINNER)

        val cook = detail(ref(0, DINNER)) as SlotDetailUi.Cook

        assertEquals(1L, cook.mealId)
        assertEquals(
            listOf(DishUi(10, 100, "Chili", DishRole.MAIN), DishUi(11, 200, "Rice", DishRole.SIDE)),
            cook.dishes,
        )
        assertEquals(6, cook.portions)
        assertEquals(listOf(ref(1, LUNCH)), cook.leftoverSlots)
        assertEquals(3, cook.unassigned)
        assertFalse(cook.cooked)
        assertEquals(Bucket.READY, cook.bucket)
        assertTrue(cook.missing.isEmpty())
        assertTrue(cook.canCookNow)
        // Every empty slot of the week: not its own, its leftovers' or the skip.
        assertEquals(28 - 3, cook.moveTargets.size) // this week and next week
        assertFalse(ref(0, DINNER) in cook.moveTargets)
        assertFalse(ref(1, LUNCH) in cook.moveTargets)
        assertFalse(ref(2, DINNER) in cook.moveTargets)
        assertTrue(ref(0, LUNCH) in cook.moveTargets)
    }

    // ---- Portions eaten at a slot (#39 AC1) ----

    @Test
    fun `an empty slot's portions are its override or the default for its meal type`() {
        val kitchen = plan.kitchen(
            slotPortions = listOf(SlotPortions(TODAY.plusDays(1), DINNER, 6), SlotPortions(TODAY.plusDays(3), DINNER, 2)),
        )

        assertEquals(SlotPortionsUi(6, 2, overridden = true), (detail(ref(1, DINNER), kitchen) as SlotDetailUi.Empty).slotPortions)
        assertEquals(SlotPortionsUi(2, 2, overridden = false), (detail(ref(2, DINNER), kitchen) as SlotDetailUi.Empty).slotPortions)
        assertEquals(SlotPortionsUi(1, 1, overridden = false), (detail(ref(2, LUNCH), kitchen) as SlotDetailUi.Empty).slotPortions)
        // Stored at the default: nothing to reset.
        assertEquals(SlotPortionsUi(2, 2, overridden = false), (detail(ref(3, DINNER), kitchen) as SlotDetailUi.Empty).slotPortions)
    }

    @Test
    fun `a planned cook slot's portions are those eaten there, which a cooked one can't change`() {
        plan.meal(1, "Chili", portions = 6)
        plan.cook(1, 0, DINNER, portions = 3)
        plan.meal(2, "Soup", portions = 4)
        plan.cook(2, 1, DINNER)
        plan.meal(3, "Stew", portions = 4, status = MealStatus.COOKED, leftoverPortions = 2)
        plan.cook(3, 0, LUNCH)

        assertEquals(SlotPortionsUi(3, 2, overridden = true), (detail(ref(0, DINNER)) as SlotDetailUi.Cook).slotPortions)
        assertEquals(SlotPortionsUi(2, 2, overridden = false), (detail(ref(1, DINNER)) as SlotDetailUi.Cook).slotPortions)
        assertNull((detail(ref(0, LUNCH)) as SlotDetailUi.Cook).slotPortions)
    }

    @Test
    fun `a leftovers slot has its portions and the meal's unassigned ones, which an eaten one can't change`() {
        plan.meal(1, "Chili", portions = 6)
        plan.cook(1, 0, DINNER)
        plan.leftovers(1, 1, LUNCH, portions = 2)
        plan.leftovers(1, 2, LUNCH, portions = 1)
        plan.slots += plan.slots.last().copy(date = TODAY, mealType = LUNCH, consumedAt = TODAY.atStartOfDay().toInstant(ZoneOffset.UTC))

        val leftovers = detail(ref(1, LUNCH)) as SlotDetailUi.Leftovers
        assertEquals(SlotPortionsUi(2, 1, overridden = true), leftovers.slotPortions)
        // 6 cooked, 2 eaten at dinner, 2 + 1 + 1 on its leftover slots.
        assertEquals(0, leftovers.unassigned)
        assertEquals(SlotPortionsUi(1, 1, overridden = false), (detail(ref(2, LUNCH)) as SlotDetailUi.Leftovers).slotPortions)
        assertNull((detail(ref(0, LUNCH)) as SlotDetailUi.Leftovers).slotPortions)
    }

    @Test
    fun `only today's slot can be cooked now`() {
        plan.meal(1, "Chili")
        plan.cook(1, 1, DINNER)

        assertFalse((detail(ref(1, DINNER)) as SlotDetailUi.Cook).canCookNow)
    }

    // ---- Missing, as the recipe counts it (#323) ----

    private fun line(id: Long, ingredientId: Long, amount: Double? = null, unit: String? = null, optional: Boolean = false, recipeId: Long = 100) =
        RecipeIngredient(
            id = id, recipeId = recipeId, position = id.toInt(), originalText = "x", ingredientId = ingredientId,
            amount = amount, unit = unit, optional = optional,
        )

    private fun stock(id: Long, ingredientId: Long, amount: Double) = InventoryItem(
        id = id,
        kind = InventoryKind.INGREDIENT,
        ingredientId = ingredientId,
        location = Location.FRIDGE,
        amount = amount,
        useBy = TODAY.plusDays(5),
        addedAt = TODAY.atStartOfDay().toInstant(ZoneOffset.UTC),
    )

    private fun level(id: Long, ingredientId: Long, level: Level) = InventoryItem(
        id = id,
        kind = InventoryKind.INGREDIENT,
        ingredientId = ingredientId,
        location = Location.PANTRY,
        level = level,
        useBy = null,
        addedAt = TODAY.atStartOfDay().toInstant(ZoneOffset.UTC),
    )

    @Test
    fun `missing ingredients are short or unstocked lines and required staples that are out`() {
        val chicken = ingredient(1, "Chicken")
        val oil = ingredient(2, "Olive oil").copy(trackingMode = TrackingMode.LEVEL)
        val salt = ingredient(3, "Salt").copy(trackingMode = TrackingMode.LEVEL)
        val pepper = ingredient(4, "Pepper").copy(trackingMode = TrackingMode.LEVEL)
        plan.meal(1, "Roast chicken", portions = 2, mainRecipeId = 100)
        plan.cook(1, 1, DINNER)
        val kitchen = plan.kitchen(
            recipes = listOf(recipe(100, "Roast chicken")),
            ingredients = listOf(chicken, oil, salt, pepper),
            inventory = listOf(stock(1, 1, 200.0), level(2, 2, Level.OUT), level(3, 3, Level.LOW)),
            recipeIngredients = listOf(line(1, 1, 500.0, "g"), line(2, 2), line(3, 3), line(4, 4, optional = true)),
            simulate = true,
        )

        val cook = detail(ref(1, DINNER), kitchen) as SlotDetailUi.Cook

        assertEquals(listOf(MissingUi.Short("Chicken", "300 g"), MissingUi.Out("Olive oil")), cook.missing)
        assertEquals(Bucket.ALMOST, cook.bucket)
    }

    @Test
    fun `a slightly short line isn't missing, as in the meal's recipe`() {
        plan.meal(1, "Roast chicken", portions = 2, mainRecipeId = 100)
        plan.cook(1, 1, DINNER)
        val kitchen = plan.kitchen(
            recipes = listOf(recipe(100, "Roast chicken")),
            ingredients = listOf(ingredient(1, "Chicken")),
            // 450 of 500 g: 90%, though the plan is 50 g short.
            inventory = listOf(stock(1, 1, 450.0)),
            recipeIngredients = listOf(line(1, 1, 500.0, "g")),
            simulate = true,
        )

        val cook = detail(ref(1, DINNER), kitchen) as SlotDetailUi.Cook

        assertTrue(cook.missing.isEmpty())
        assertEquals(Bucket.READY, cook.bucket)
        val recipe = Matcher.match(kitchen.snapshot, kitchen.simulation, 100, 2, forMealId = 1)!!
        assertEquals(recipe.bucket, cook.bucket)
    }

    @Test
    fun `a required to-taste line with nothing in stock is out, an optional one isn't missing`() {
        plan.meal(1, "Pasta", portions = 2, mainRecipeId = 100)
        plan.cook(1, 1, DINNER)
        val kitchen = plan.kitchen(
            recipes = listOf(recipe(100, "Pasta")),
            ingredients = listOf(ingredient(1, "Parmesan"), ingredient(2, "Basil")),
            recipeIngredients = listOf(line(1, 1), line(2, 2, optional = true)),
            simulate = true,
        )

        val cook = detail(ref(1, DINNER), kitchen) as SlotDetailUi.Cook

        assertEquals(listOf(MissingUi.Out("Parmesan")), cook.missing)
        assertEquals(Bucket.ALMOST, cook.bucket)
    }

    @Test
    fun `a counted shortfall reads as whole cartons from one and a fraction below`() {
        val broth = ingredient(1, "Vegetable broth").copy(baseUnit = BaseUnit.EACH, eachUnitName = "carton")
        val tomatoes = ingredient(2, "Tomatoes").copy(baseUnit = BaseUnit.EACH, eachUnitName = "can")
        plan.meal(1, "Soup", portions = 2, mainRecipeId = 100)
        plan.cook(1, 1, DINNER)
        val kitchen = plan.kitchen(
            recipes = listOf(recipe(100, "Soup")),
            ingredients = listOf(broth, tomatoes),
            inventory = listOf(stock(1, 1, 0.89), stock(2, 2, 0.7)),
            recipeIngredients = listOf(line(1, 1, 2.0, "carton"), line(2, 2, 1.0, "can")),
            simulate = true,
        )

        val cook = detail(ref(1, DINNER), kitchen) as SlotDetailUi.Cook

        assertEquals(
            listOf(MissingUi.Short("Vegetable broth", "2 cartons"), MissingUi.Short("Tomatoes", "⅓ can")),
            cook.missing,
        )
    }

    @Test
    fun `a counted line is checked against its need rounded up to a kitchen fraction`() {
        val tomatoes = ingredient(1, "Tomatoes").copy(baseUnit = BaseUnit.EACH, eachUnitName = "can")
        // 0.6 can for 2 servings at 1 portion: 0.3 can, which reads (and is checked) as ⅓ can.
        plan.meal(1, "Soup", portions = 1, mainRecipeId = 100)
        plan.cook(1, 1, DINNER)
        fun kitchen(have: Double) = plan.kitchen(
            recipes = listOf(recipe(100, "Soup")),
            ingredients = listOf(tomatoes),
            inventory = listOf(stock(1, 1, have)),
            recipeIngredients = listOf(line(1, 1, 0.6, "can")),
            simulate = true,
        )

        // 0.26 of ⅓: 78%, short (though 87% of the unrounded 0.3).
        assertEquals(listOf("Tomatoes"), (detail(ref(1, DINNER), kitchen(0.26)) as SlotDetailUi.Cook).missing.map { it.name })
        // 0.3 of ⅓: 90%, slightly short.
        assertTrue((detail(ref(1, DINNER), kitchen(0.3)) as SlotDetailUi.Cook).missing.isEmpty())
    }

    @Test
    fun `a rub's lines count, unless a made-ahead batch stands in for them`() {
        val salt = ingredient(1, "Salt").copy(trackingMode = TrackingMode.LEVEL)
        plan.meal(1, "Cajun chicken", portions = 2, mainRecipeId = 100)
        plan.seasoning(1, 200, "Cajun rub")
        plan.cook(1, 1, DINNER)
        val rub = recipe(200, "Cajun rub", type = RecipeType.SPICE_RUB)
        val batch = InventoryItem(
            id = 9, kind = InventoryKind.PREPARED, recipeId = 200, name = "Cajun rub", location = Location.PANTRY,
            level = Level.FULL, useBy = TODAY.plusDays(60), addedAt = TODAY.atStartOfDay().toInstant(ZoneOffset.UTC),
        )
        fun kitchen(madeAhead: Boolean) = plan.kitchen(
            recipes = listOf(recipe(100, "Cajun chicken"), rub),
            ingredients = listOf(salt),
            inventory = listOfNotNull(level(1, 1, Level.OUT), batch.takeIf { madeAhead }),
            recipeIngredients = listOf(line(1, 1, recipeId = 200)),
            simulate = true,
        )

        assertEquals(listOf(MissingUi.Out("Salt")), (detail(ref(1, DINNER), kitchen(madeAhead = false)) as SlotDetailUi.Cook).missing)
        assertTrue((detail(ref(1, DINNER), kitchen(madeAhead = true)) as SlotDetailUi.Cook).missing.isEmpty())
    }

    @Test
    fun `a planned meal lists its substitutes, and a covered staple is only missing when the original is bought`() {
        val shallot = ingredient(1, "Shallot")
        val onion = ingredient(2, "Onion")
        val salt = ingredient(3, "Salt").copy(trackingMode = TrackingMode.LEVEL)
        val pepper = ingredient(4, "Pepper")
        val oil = ingredient(5, "Olive oil").copy(trackingMode = TrackingMode.LEVEL)
        val soy = ingredient(6, "Soy sauce")
        val honey = ingredient(7, "Honey")
        plan.meal(1, "Stew", portions = 2, mainRecipeId = 100)
        plan.cook(1, 1, DINNER)
        fun sub(id: Long, of: Long, vararg parts: Long) = Substitution(
            id = id, ingredientId = of, originalAmount = 10.0, originalUnit = "g", source = SubstitutionSource.USER,
        ) to parts.mapIndexed { i, part -> SubstitutionPart(id * 10 + i, id, part, 10.0, "g") }
        val subs = listOf(sub(1, 1, 2), sub(2, 3, 4), sub(3, 5, 6, 7))
        fun kitchen(buyOriginal: Set<BuyOriginal>) = plan.kitchen(
            recipes = listOf(recipe(100, "Stew")),
            ingredients = listOf(shallot, onion, salt, pepper, oil, soy, honey),
            // No shallot; salt and olive oil are out.
            inventory = listOf(stock(1, 2, 100.0), stock(2, 4, 100.0), stock(3, 6, 100.0), stock(4, 7, 100.0)),
            recipeIngredients = listOf(line(1, 1, 20.0, "g"), line(2, 3), line(3, 5)),
            substitutions = subs.map { it.first },
            substitutionParts = subs.flatMap { it.second },
            buyOriginal = buyOriginal,
            simulate = true,
        )

        val covered = detail(ref(1, DINNER), kitchen(emptySet())) as SlotDetailUi.Cook
        assertEquals(
            listOf(
                SubstituteUi(1, "shallot", "onion", boughtOriginal = false),
                SubstituteUi(3, "salt", "pepper", boughtOriginal = false),
                SubstituteUi(5, "olive oil", "soy sauce + honey", boughtOriginal = false),
            ),
            covered.substitutes,
        )
        // Shallot, salt and olive oil have none, but substitutes stand in for them.
        assertTrue(covered.missing.isEmpty())
        assertEquals(Bucket.READY, covered.bucket)

        val bought = detail(ref(1, DINNER), kitchen(setOf(BuyOriginal(1, 3)))) as SlotDetailUi.Cook
        assertEquals(listOf(false, true, false), bought.substitutes.map { it.boughtOriginal })
        assertEquals(listOf(MissingUi.Out("Salt")), bought.missing)
    }

    @Test
    fun `a cooked meal has no substitutes`() {
        plan.meal(1, "Chili", portions = 4, status = MealStatus.COOKED, cookedAt = TODAY.atTime(12, 0).toInstant(ZoneOffset.UTC))
        plan.cook(1, 0, LUNCH)
        val kitchen = plan.kitchen(
            ingredients = listOf(ingredient(1, "Shallot"), ingredient(2, "Onion")),
            covers = listOf(SubstituteCover(mealId = 1, ingredientId = 1, substituteIds = listOf(2))),
        )

        assertTrue((detail(ref(0, LUNCH), kitchen) as SlotDetailUi.Cook).substitutes.isEmpty())
    }

    @Test
    fun `a marinated meal only moves to slots with time to marinate`() {
        plan.meal(1, "Bulgogi", mainRecipeId = 100)
        plan.seasoning(1, 300, "Soy-pear marinade")
        plan.cook(1, 3, DINNER)
        val kitchen = plan.kitchen(
            recipes = listOf(
                recipe(100, "Bulgogi").copy(seasoning = Seasoning.MARINATED, marinateMinHours = 30.0),
                recipe(300, "Soy-pear marinade", RecipeType.MARINADE),
            ),
        )

        val cook = detail(ref(3, DINNER), kitchen) as SlotDetailUi.Cook

        // 09:00 today: 30 h before today's meals and tomorrow's lunch has passed; tomorrow's dinner starts at 12:00.
        assertFalse(ref(0, LUNCH) in cook.moveTargets)
        assertFalse(ref(0, DINNER) in cook.moveTargets)
        assertFalse(ref(1, LUNCH) in cook.moveTargets)
        assertTrue(ref(1, DINNER) in cook.moveTargets)
        assertTrue(ref(6, LUNCH) in cook.moveTargets)
    }

    @Test
    fun `a meal whose marinade is already too late has nowhere to move when no slot has time`() {
        plan.meal(1, "Bulgogi", mainRecipeId = 100)
        plan.seasoning(1, 300, "Soy-pear marinade")
        plan.cook(1, 0, DINNER)
        val kitchen = plan.kitchen(
            recipes = listOf(
                // Longer than the two weeks.
                recipe(100, "Bulgogi").copy(seasoning = Seasoning.MARINATED, marinateMinHours = 24.0 * 15),
                recipe(300, "Soy-pear marinade", RecipeType.MARINADE),
            ),
        )

        assertTrue((detail(ref(0, DINNER), kitchen) as SlotDetailUi.Cook).moveTargets.isEmpty())
    }

    @Test
    fun `a cooked meal has no bucket, no cook now and nowhere to move`() {
        plan.meal(1, "Chili", portions = 4, status = MealStatus.COOKED, cookedAt = TODAY.atTime(12, 0).toInstant(ZoneOffset.UTC), leftoverPortions = 2)
        plan.cook(1, 0, LUNCH)

        val cook = detail(ref(0, LUNCH)) as SlotDetailUi.Cook

        assertTrue(cook.cooked)
        assertNull(cook.bucket)
        assertFalse(cook.canCookNow)
        assertTrue(cook.moveTargets.isEmpty())
        assertEquals(2, cook.eatsHere)
    }

    @Test
    fun `a leftovers slot names its session and its portions, default or overridden`() {
        plan.meal(1, "Chili", "Rice", portions = 6)
        plan.cook(1, 0, DINNER)
        plan.leftovers(1, 1, LUNCH)
        plan.leftovers(1, 1, DINNER, portions = 3)

        assertEquals(
            SlotDetailUi.Leftovers(
                ref(1, LUNCH), 1, listOf("Chili", "Rice"), SessionRef.Slot(ref(0, DINNER)), portions = 1,
                slotPortions = SlotPortionsUi(1, 1, overridden = false),
            ),
            detail(ref(1, LUNCH)),
        )
        assertEquals(3, (detail(ref(1, DINNER)) as SlotDetailUi.Leftovers).portions)
    }

    @Test
    fun `skip and empty slots have their own small details, and a slot outside the weeks has none`() {
        plan.skip(2, DINNER)

        assertEquals(SlotDetailUi.Skip(ref(2, DINNER)), detail(ref(2, DINNER)))
        assertEquals(SlotDetailUi.Empty(ref(2, LUNCH), portions = 1), detail(ref(2, LUNCH)))
        assertEquals(2, (detail(ref(3, DINNER)) as SlotDetailUi.Empty).portions)
        assertNull(detail(ref(20, LUNCH))) // beyond next week, nothing planned
    }

    @Test
    fun `an empty slot lists the leftover options it was given`() {
        val kitchen = plan.kitchen()
        val weeks = buildPlanDays(WINDOW, plan.entries(), kitchen)
        val options = listOf(
            LeftoverOption(1, "Chili & Rice", MealStatus.COOKED, portions = 2, lastDate = TODAY.plusDays(3), frozen = true),
            LeftoverOption(2, "Lasagne", MealStatus.PLANNED, portions = 1, lastDate = null, frozen = false),
        )

        val empty = buildSlotDetail(ref(2, LUNCH), weeks, plan.entries(), kitchen, options) as SlotDetailUi.Empty

        assertEquals(
            listOf(
                LeftoverOptionUi(1, "Chili & Rice", 2, TODAY.plusDays(3), frozen = true, toCook = false),
                LeftoverOptionUi(2, "Lasagne", 1, null, frozen = false, toCook = true),
            ),
            empty.leftovers,
        )
    }

    @Test
    fun `the picker offers recipes of the dish's type not already in the meal, ready first, matching the query`() {
        val kitchen = plan.kitchen(
            recipes = listOf(
                recipe(100, "Chili"),
                recipe(101, "Beef stew"),
                recipe(102, "Bean chili"),
                recipe(200, "Rice", RecipeType.SIDE),
                recipe(201, "Cornbread", RecipeType.SIDE),
                recipe(300, "Cajun rub", RecipeType.SPICE_RUB),
            ),
        )
        val main = DishUi(10, 100, "Chili", DishRole.MAIN)
        val side = DishUi(11, 200, "Rice", DishRole.SIDE)

        val mains = buildRecipePicker(main, listOf(main, side), "", kitchen)
        assertEquals(listOf(102L, 101L), mains.candidates.map { it.id })
        assertEquals(Bucket.READY, mains.candidates.first().bucket)
        assertEquals(listOf(201L), buildRecipePicker(side, listOf(main, side), "", kitchen).candidates.map { it.id })
        assertEquals(listOf(101L), buildRecipePicker(main, listOf(main, side), " STEW", kitchen).candidates.map { it.id })
    }

    // ---- The pairing row (#38 AC2) ----

    private val pairingRecipes = listOf(
        recipe(100, "Pork chops").copy(seasoning = Seasoning.RUBBED, mainProtein = Protein.PORK),
        recipe(101, "Chicken").copy(seasoning = Seasoning.MARINATED),
        recipe(102, "Chili"),
        recipe(310, "Cajun rub", RecipeType.SPICE_RUB),
    )

    @Test
    fun `a rubbed main's meal has its rub, a marinated one without a marinade has none this time`() {
        plan.meal(1, "Pork chops", mainRecipeId = 100)
        plan.seasoning(1, 310, "Cajun rub")
        plan.cook(1, 0, DINNER)
        plan.meal(2, "Chicken", mainRecipeId = 101)
        plan.cook(2, 1, DINNER)
        val kitchen = plan.kitchen(recipes = pairingRecipes)

        assertEquals(
            PairingUi(Seasoning.RUBBED, 100, 310, "Cajun rub", Protein.PORK),
            (detail(ref(0, DINNER), kitchen) as SlotDetailUi.Cook).pairings.single().copy(dishId = 0),
        )
        assertEquals(
            PairingUi(Seasoning.MARINATED, 101, null, null, null),
            (detail(ref(1, DINNER), kitchen) as SlotDetailUi.Cook).pairings.single().copy(dishId = 0),
        )
    }

    @Test
    fun `a main that isn't seasoned, or is gone, has no pairing row, and a cooked one keeps it`() {
        plan.meal(1, "Chili", mainRecipeId = 102)
        plan.cook(1, 0, DINNER)
        plan.meal(2, "Old roast", mainRecipeId = 999)
        plan.cook(2, 1, DINNER)
        plan.meal(3, "Pork chops", status = MealStatus.COOKED, mainRecipeId = 100)
        plan.seasoning(3, 310, "Cajun rub")
        plan.cook(3, 0, LUNCH)
        val kitchen = plan.kitchen(recipes = pairingRecipes)

        assertTrue((detail(ref(0, DINNER), kitchen) as SlotDetailUi.Cook).pairings.isEmpty())
        assertTrue((detail(ref(1, DINNER), kitchen) as SlotDetailUi.Cook).pairings.isEmpty())
        assertEquals("Cajun rub", (detail(ref(0, LUNCH), kitchen) as SlotDetailUi.Cook).pairings.single().name)
    }

    @Test
    fun `a glazed side and a seasoned one get their own pairing rows after the main's, by dish`() {
        val recipes = pairingRecipes + listOf(
            recipe(200, "Carrots", RecipeType.SIDE).copy(seasoning = Seasoning.GLAZED),
            recipe(201, "Potatoes", RecipeType.SIDE).copy(seasoning = Seasoning.SEASONED, mainProtein = Protein.NONE),
            recipe(202, "Rice", RecipeType.SIDE),
            recipe(330, "Honey glaze", RecipeType.GLAZE),
        )
        plan.meal(1, "Pork chops", "Carrots", "Potatoes", "Rice", mainRecipeId = 100, sideRecipeIds = listOf(200, 201, 202))
        plan.seasoning(1, 310, "Cajun rub")
        plan.seasoning(1, 330, "Honey glaze", forDishId = 11, id = 18)
        plan.cook(1, 0, DINNER)
        val kitchen = plan.kitchen(recipes = recipes)

        assertEquals(
            listOf(
                PairingUi(Seasoning.RUBBED, 100, 310, "Cajun rub", Protein.PORK, dishId = 10),
                PairingUi(Seasoning.GLAZED, 200, 330, "Honey glaze", Protein.VEGETABLES, dishId = 11, forDishId = 11),
                PairingUi(Seasoning.SEASONED, 201, null, null, Protein.VEGETABLES, dishId = 12, forDishId = 12),
            ),
            (detail(ref(0, DINNER), kitchen) as SlotDetailUi.Cook).pairings,
        )
    }
}
