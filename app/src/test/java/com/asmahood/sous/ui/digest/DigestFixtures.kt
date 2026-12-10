package com.asmahood.sous.ui.digest

import com.asmahood.sous.data.kitchen.KitchenState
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
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.notifications.digest.DIGEST_TODAY
import com.asmahood.sous.ui.today.ingredient as catalogIngredient
import com.asmahood.sous.ui.today.kitchenState
import com.asmahood.sous.ui.today.recipe
import java.time.Instant

/**
 * A kitchen for the digest screen, built up item by item, with its plan simulated as the app does.
 * Today is [DIGEST_TODAY].
 */
internal class DigestKitchen {
    private val base = kitchenState(emptyList())
    val now: Instant = base.snapshot.now
    val today = DIGEST_TODAY
    val tomorrow = DIGEST_TODAY.plusDays(1)

    var snapshot: KitchenSnapshot = base.snapshot

    fun ingredient(id: Long, name: String, baseUnit: BaseUnit = BaseUnit.GRAM, eachUnitName: String? = null, level: Boolean = false): Ingredient =
        catalogIngredient(id, name).copy(
            baseUnit = baseUnit,
            eachUnitName = eachUnitName,
            trackingMode = if (level) TrackingMode.LEVEL else TrackingMode.EXACT,
        ).also { snapshot = snapshot.copy(ingredients = snapshot.ingredients + it) }

    fun stock(id: Long, ingredient: Ingredient, amount: Double?, location: Location, useBy: java.time.LocalDate? = today.plusDays(5)): InventoryItem =
        InventoryItem(
            id = id,
            kind = InventoryKind.INGREDIENT,
            ingredientId = ingredient.id,
            location = location,
            amount = amount,
            level = if (amount == null) Level.FULL else null,
            useBy = useBy,
            addedAt = now,
        ).also { snapshot = snapshot.copy(inventory = snapshot.inventory + it) }

    fun item(item: InventoryItem): InventoryItem = item.also { snapshot = snapshot.copy(inventory = snapshot.inventory + it) }

    /**
     * Meal [mealId] of recipe [recipeId] ("[name]", serves 2) planned for 2 on [date] at [mealType],
     * needing [lines] (ingredient to grams); with [cooked], cooked yesterday instead and not in a slot.
     */
    fun meal(
        mealId: Long,
        recipeId: Long?,
        name: String,
        date: java.time.LocalDate? = null,
        mealType: MealType = MealType.DINNER,
        kind: SlotKind = SlotKind.COOK,
        lines: Map<Ingredient, Double> = emptyMap(),
        cooked: Boolean = false,
        sides: List<String> = emptyList(),
        seasonings: List<String> = emptyList(),
    ) {
        if (recipeId != null && snapshot.recipes.none { it.id == recipeId }) {
            val ingredientLines = lines.entries.mapIndexed { i, (ingredient, grams) ->
                RecipeIngredient(
                    id = recipeId * 100 + i,
                    recipeId = recipeId,
                    position = i,
                    originalText = ingredient.name,
                    ingredientId = ingredient.id,
                    amount = grams,
                    unit = if (ingredient.baseUnit == BaseUnit.GRAM) "g" else null,
                )
            }
            snapshot = snapshot.copy(recipes = snapshot.recipes + recipe(recipeId, name), recipeIngredients = snapshot.recipeIngredients + ingredientLines)
        }
        if (snapshot.meals.none { it.id == mealId }) {
            val meal = Meal(
                id = mealId,
                status = if (cooked) MealStatus.COOKED else MealStatus.PLANNED,
                portions = 2,
                cookedAt = if (cooked) now.minusSeconds(86_400) else null,
                createdAt = now,
            )
            val dishes = listOf(MealDish(id = mealId * 10, mealId = mealId, recipeId = recipeId, recipeName = name, role = DishRole.MAIN)) +
                sides.mapIndexed { i, side -> MealDish(id = mealId * 10 + 1 + i, mealId = mealId, recipeId = null, recipeName = side, role = DishRole.SIDE) } +
                seasonings.mapIndexed { i, s -> MealDish(id = mealId * 10 + 5 + i, mealId = mealId, recipeId = null, recipeName = s, role = DishRole.SEASONING) }
            snapshot = snapshot.copy(meals = snapshot.meals + meal, mealDishes = snapshot.mealDishes + dishes)
        }
        if (date != null) {
            snapshot = snapshot.copy(planSlots = snapshot.planSlots + PlanSlot(date, mealType, kind, mealId = mealId, portions = 2))
        }
    }

    fun state(): KitchenState = base.copy(snapshot = snapshot, simulation = PlanSimulator.simulate(snapshot))
}
