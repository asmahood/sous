package com.asmahood.sous.ui.plan

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.plan.LeftoverOption
import com.asmahood.sous.engine.grocery.BuyOriginal
import com.asmahood.sous.engine.grocery.SubstituteCover
import com.asmahood.sous.engine.match.Bucket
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
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.plan.Shortfall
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
        val weeks = buildWeeks(TODAY, 1, plan.entries(), kitchen)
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
        assertEquals(14 - 3, cook.moveTargets.size)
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

    @Test
    fun `missing ingredients are the plan's shortfalls and required staples that are out`() {
        val chicken = ingredient(1, "Chicken")
        val oil = ingredient(2, "Olive oil").copy(trackingMode = TrackingMode.LEVEL)
        val salt = ingredient(3, "Salt").copy(trackingMode = TrackingMode.LEVEL)
        val pepper = ingredient(4, "Pepper").copy(trackingMode = TrackingMode.LEVEL)
        plan.meal(1, "Roast chicken", mainRecipeId = 100)
        plan.cook(1, 1, DINNER)
        fun line(id: Long, ingredientId: Long, optional: Boolean = false) =
            RecipeIngredient(id = id, recipeId = 100, position = id.toInt(), originalText = "x", ingredientId = ingredientId, optional = optional)
        fun level(id: Long, ingredientId: Long, level: Level) = InventoryItem(
            id = id,
            kind = InventoryKind.INGREDIENT,
            ingredientId = ingredientId,
            location = Location.PANTRY,
            level = level,
            useBy = null,
            addedAt = TODAY.atStartOfDay().toInstant(ZoneOffset.UTC),
        )
        val kitchen = plan.kitchen(
            recipes = listOf(recipe(100, "Roast chicken")),
            ingredients = listOf(chicken, oil, salt, pepper),
            shortfalls = listOf(Shortfall(mealId = 1, ingredientId = 1, needed = 500.0, missing = 300.0)),
            inventory = listOf(level(1, 2, Level.OUT), level(2, 3, Level.LOW)),
            recipeIngredients = listOf(line(1, 1), line(2, 2), line(3, 3), line(4, 4, optional = true)),
        )

        val cook = detail(ref(1, DINNER), kitchen) as SlotDetailUi.Cook

        assertEquals(listOf(MissingUi.Short("Chicken", "300 g"), MissingUi.Out("Olive oil")), cook.missing)
        assertEquals(Bucket.ALMOST, cook.bucket)
    }

    @Test
    fun `a counted shortfall reads as whole cartons from one and a fraction below`() {
        val broth = ingredient(1, "Vegetable broth").copy(baseUnit = BaseUnit.EACH, eachUnitName = "carton")
        val tomatoes = ingredient(2, "Tomatoes").copy(baseUnit = BaseUnit.EACH, eachUnitName = "can")
        plan.meal(1, "Soup", mainRecipeId = 100)
        plan.cook(1, 1, DINNER)
        val kitchen = plan.kitchen(
            recipes = listOf(recipe(100, "Soup")),
            ingredients = listOf(broth, tomatoes),
            shortfalls = listOf(
                Shortfall(mealId = 1, ingredientId = 1, needed = 2.0, missing = 1.11),
                Shortfall(mealId = 1, ingredientId = 2, needed = 1.0, missing = 0.3),
            ),
        )

        val cook = detail(ref(1, DINNER), kitchen) as SlotDetailUi.Cook

        assertEquals(
            listOf(MissingUi.Short("Vegetable broth", "2 cartons"), MissingUi.Short("Tomatoes", "⅓ can")),
            cook.missing,
        )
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
        plan.meal(1, "Stew", mainRecipeId = 100)
        plan.cook(1, 1, DINNER)
        fun line(id: Long, ingredientId: Long) =
            RecipeIngredient(id = id, recipeId = 100, position = id.toInt(), originalText = "x", ingredientId = ingredientId)
        fun kitchen(buyOriginal: Set<BuyOriginal>) = plan.kitchen(
            recipes = listOf(recipe(100, "Stew")),
            ingredients = listOf(shallot, onion, salt, pepper, oil, soy, honey),
            recipeIngredients = listOf(line(1, 1), line(2, 3), line(3, 5)),
            covers = listOf(
                SubstituteCover(mealId = 1, ingredientId = 1, substituteIds = listOf(2)),
                SubstituteCover(mealId = 1, ingredientId = 3, substituteIds = listOf(4)),
                SubstituteCover(mealId = 1, ingredientId = 5, substituteIds = listOf(6, 7)),
            ),
            buyOriginal = buyOriginal,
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
        // Salt and olive oil are out (no stock), but substitutes stand in for them.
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
                recipe(100, "Bulgogi").copy(seasoning = Seasoning.MARINATED),
                recipe(300, "Soy-pear marinade", RecipeType.MARINADE).copy(marinateMinHours = 30.0),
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
                recipe(100, "Bulgogi").copy(seasoning = Seasoning.MARINATED),
                recipe(300, "Soy-pear marinade", RecipeType.MARINADE).copy(marinateMinHours = 24.0 * 8),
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
        assertNull(detail(ref(9, LUNCH)))
    }

    @Test
    fun `an empty slot lists the leftover options it was given`() {
        val kitchen = plan.kitchen()
        val weeks = buildWeeks(TODAY, 1, plan.entries(), kitchen)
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
            (detail(ref(0, DINNER), kitchen) as SlotDetailUi.Cook).pairing,
        )
        assertEquals(
            PairingUi(Seasoning.MARINATED, 101, null, null, null),
            (detail(ref(1, DINNER), kitchen) as SlotDetailUi.Cook).pairing,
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

        assertNull((detail(ref(0, DINNER), kitchen) as SlotDetailUi.Cook).pairing)
        assertNull((detail(ref(1, DINNER), kitchen) as SlotDetailUi.Cook).pairing)
        assertEquals("Cajun rub", (detail(ref(0, LUNCH), kitchen) as SlotDetailUi.Cook).pairing?.name)
    }
}

