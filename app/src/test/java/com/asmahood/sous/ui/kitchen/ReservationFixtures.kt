package com.asmahood.sous.ui.kitchen

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.toKitchenSettings
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.plan.Reservation
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** [amount] of batch [batchId] reserved for meal [mealId] on [date]. */
fun reservation(batchId: Long, mealId: Long, date: LocalDate, amount: Double, ingredientId: Long = 1, mealType: MealType = MealType.DINNER) =
    Reservation(batchId = batchId, ingredientId = ingredientId, mealId = mealId, date = date, mealType = mealType, amount = amount)

/**
 * A kitchen state at [now] (UTC) holding only [reservations]: [ingredients] name their units, and
 * [mealNames] (meal id to dish name) name the meals.
 */
fun reservationState(
    now: Instant,
    reservations: List<Reservation>,
    ingredients: List<Ingredient> = emptyList(),
    mealNames: Map<Long, String> = emptyMap(),
): KitchenState = KitchenState(
    snapshot = KitchenSnapshot(
        now = now,
        zone = ZoneOffset.UTC,
        settings = Settings().toKitchenSettings(),
        ingredients = ingredients,
        ingredientUnits = emptyList(),
        inventory = emptyList(),
        recipes = emptyList(),
        recipeIngredients = emptyList(),
        recipeCuisines = emptyList(),
        meals = emptyList(),
        mealDishes = mealNames.entries.mapIndexed { index, (mealId, name) ->
            MealDish(id = index + 1L, mealId = mealId, recipeId = null, recipeName = name, role = DishRole.MAIN)
        },
        planSlots = emptyList(),
    ),
    simulation = PlanSimulation(reservations, emptyList(), emptyList(), emptyMap()),
    portions = 2,
    suggestions = emptyList(),
    matches = emptyMap(),
)
