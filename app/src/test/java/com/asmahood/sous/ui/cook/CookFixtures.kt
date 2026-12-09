package com.asmahood.sous.ui.cook

import com.asmahood.sous.data.cook.CookRepository
import com.asmahood.sous.data.cook.CookUndo
import com.asmahood.sous.data.cook.DeleteCookResult
import com.asmahood.sous.data.cook.MarkCooked
import com.asmahood.sous.data.cook.MarkCookedResult
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.toKitchenSettings
import com.asmahood.sous.data.settings.Settings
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
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * A small kitchen for the review screen: a stew (chicken 400 g, 2 tomatoes, sour cream 50 ml
 * optional, salt, pepper to taste) for 2, and a rub (salt) on its own.
 *
 * Stock: chicken 600 g in the fridge (use by in 3 days) and 300 g expired, 1 tomato, sour cream
 * 100 ml, salt at Full in two batches.
 */
object CookFixtures {
    /** 19:00 UTC: after the default dinner time minus 3 hours, so an unplanned cook is dinner. */
    val EVENING: Instant = Instant.parse("2026-12-08T19:00:00Z")

    /** 12:00 UTC: an unplanned cook is lunch. */
    val NOON: Instant = Instant.parse("2026-12-08T12:00:00Z")

    val TODAY: LocalDate = LocalDate.parse("2026-12-08")

    const val STEW = 1L
    const val RUB = 2L

    const val CHICKEN = 10L
    const val TOMATO = 11L
    const val SOUR_CREAM = 12L
    const val SALT = 13L
    const val PEPPER = 14L

    const val CHICKEN_LINE = 100L
    const val TOMATO_LINE = 101L
    const val SOUR_CREAM_LINE = 102L
    const val SALT_LINE = 103L
    const val PEPPER_LINE = 104L

    const val SALT_BATCH_A = 203L
    const val SALT_BATCH_B = 204L

    private fun ingredient(id: Long, name: String, unit: BaseUnit = BaseUnit.GRAM, mode: TrackingMode = TrackingMode.EXACT, each: String? = null) =
        Ingredient(
            id = id,
            name = name,
            categoryId = 1,
            trackingMode = mode,
            baseUnit = unit,
            eachUnitName = each,
            usualLocation = Location.FRIDGE,
            shelfLifeSource = ShelfLifeSource.SOUS_ESTIMATE,
        )

    private fun recipe(id: Long, name: String, type: RecipeType, servings: Int) = Recipe(
        id = id,
        name = name,
        type = type,
        servings = servings,
        source = RecipeSource.MANUAL,
        createdAt = EVENING,
        updatedAt = EVENING,
    )

    private fun line(id: Long, recipeId: Long, position: Int, ingredientId: Long, text: String, amount: Double?, unit: String?, optional: Boolean = false) =
        RecipeIngredient(
            id = id,
            recipeId = recipeId,
            position = position,
            originalText = text,
            ingredientId = ingredientId,
            amount = amount,
            unit = unit,
            optional = optional,
        )

    private fun batch(id: Long, ingredientId: Long, amount: Double? = null, level: Level? = null, useBy: LocalDate? = null, location: Location = Location.FRIDGE) =
        InventoryItem(
            id = id,
            kind = InventoryKind.INGREDIENT,
            ingredientId = ingredientId,
            location = location,
            amount = amount,
            level = level,
            useBy = useBy,
            addedAt = EVENING,
        )

    /** The kitchen at [now], with [settings], [meals] (and their dishes and slots) added. */
    fun state(
        now: Instant = EVENING,
        settings: Settings = Settings(),
        stock: List<InventoryItem>? = null,
        meals: List<Meal> = emptyList(),
        mealDishes: List<MealDish> = emptyList(),
        planSlots: List<PlanSlot> = emptyList(),
        recipes: List<Recipe> = listOf(recipe(STEW, "Stew", RecipeType.MAIN, 2), recipe(RUB, "Cajun rub", RecipeType.SPICE_RUB, 1)),
    ): KitchenState {
        val snapshot = KitchenSnapshot(
            now = now,
            zone = ZoneOffset.UTC,
            settings = settings.toKitchenSettings(),
            ingredients = listOf(
                ingredient(CHICKEN, "Chicken"),
                ingredient(TOMATO, "Tomato", BaseUnit.EACH),
                ingredient(SOUR_CREAM, "Sour cream", BaseUnit.MILLILITRE),
                ingredient(SALT, "Salt", mode = TrackingMode.LEVEL),
                ingredient(PEPPER, "Pepper"),
            ),
            ingredientUnits = emptyList(),
            inventory = stock ?: defaultStock(),
            recipes = recipes,
            recipeIngredients = listOf(
                line(CHICKEN_LINE, STEW, 0, CHICKEN, "400 g chicken", 400.0, "g"),
                line(TOMATO_LINE, STEW, 1, TOMATO, "2 tomatoes", 2.0, null),
                line(SOUR_CREAM_LINE, STEW, 2, SOUR_CREAM, "50 ml sour cream (optional)", 50.0, "ml", optional = true),
                line(SALT_LINE, STEW, 3, SALT, "salt", null, null),
                line(PEPPER_LINE, STEW, 4, PEPPER, "pepper, to taste", null, null),
                line(105L, RUB, 0, SALT, "2 tbsp salt", 2.0, "tbsp"),
            ),
            recipeCuisines = emptyList(),
            meals = meals,
            mealDishes = mealDishes,
            planSlots = planSlots,
        )
        return KitchenState(
            snapshot = snapshot,
            simulation = PlanSimulator.simulate(snapshot),
            portions = 4,
            suggestions = emptyList(),
            matches = emptyMap(),
        )
    }

    fun defaultStock() = listOf(
        batch(200, CHICKEN, amount = 600.0, useBy = TODAY.plusDays(3)),
        batch(201, CHICKEN, amount = 300.0, useBy = TODAY.minusDays(1)),
        batch(202, TOMATO, amount = 1.0, location = Location.PANTRY),
        batch(SALT_BATCH_A, SALT, level = Level.FULL, location = Location.PANTRY),
        batch(SALT_BATCH_B, SALT, level = Level.LOW, location = Location.PANTRY),
        batch(205, SOUR_CREAM, amount = 100.0, useBy = TODAY.plusDays(5)),
    )

    /** A planned dinner of the stew on [date] (today by default) for [portions], as meal [id]. */
    fun plannedStew(id: Long, portions: Int, status: MealStatus = MealStatus.PLANNED, date: LocalDate = TODAY) = Triple(
        Meal(id = id, status = status, portions = portions, createdAt = EVENING),
        MealDish(id = id, mealId = id, recipeId = STEW, recipeName = "Stew", role = DishRole.MAIN),
        PlanSlot(date = date, mealType = MealType.DINNER, kind = SlotKind.COOK, mealId = id, portions = portions),
    )

    fun cooked(actionId: String = "action-1", mealId: Long = 50) = MarkCookedResult.Cooked(
        mealId = mealId,
        actionId = actionId,
        leftoverItemIds = emptyList(),
        preparedItemIds = emptyList(),
        undo = CookUndo(
            cookedMeal = MealEntity(
                id = mealId,
                status = MealStatus.COOKED,
                portions = 4,
                leftoverPortions = 0,
                cookedAt = EVENING,
                ratingDismissed = false,
                createdAt = EVENING,
            ),
            plannedBefore = null,
            hasEvents = true,
        ),
    )
}

/**
 * A [CookRepository] that records requests and answers with [results], in turn (then Cooked), and
 * deletes with [deleteResults] (then Deleted).
 */
class FakeCookRepository : CookRepository {
    val requests = mutableListOf<MarkCooked>()
    val results = ArrayDeque<MarkCookedResult>()
    val undone = mutableListOf<MarkCookedResult.Cooked>()
    var undoResult: UndoResult = UndoResult.Undone

    override suspend fun markCooked(request: MarkCooked): MarkCookedResult {
        requests += request
        return results.removeFirstOrNull() ?: CookFixtures.cooked()
    }

    override suspend fun undoCook(cooked: MarkCookedResult.Cooked): UndoResult {
        undone += cooked
        return undoResult
    }

    /** Each delete asked for: the meal id and whether to restore. */
    val deletes = mutableListOf<Pair<Long, Boolean>>()
    val deleteResults = ArrayDeque<DeleteCookResult>()

    override suspend fun deleteCook(mealId: Long, restoreInventory: Boolean): DeleteCookResult {
        deletes += mealId to restoreInventory
        return deleteResults.removeFirstOrNull() ?: DeleteCookResult.Deleted()
    }
}
