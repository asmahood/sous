package com.asmahood.sous.engine.pairing

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.baseOf

/**
 * Moves marinate times from marinades onto the dishes that use them (#387 AC3), for the database
 * migration to version 7 and for importing an export made before it.
 *
 * Before 2.5 the hours were on the marinade; now they belong to the marinated main. Each
 * [Seasoning.MARINATED] main with no minimum time of its own gets, min and max together:
 * 1. the hours of the marinade on its latest SEASONING dish (highest dish id) that goes with it
 *    ([baseOf]) and whose marinade has a minimum time; else
 * 2. the hours of the only marinade that suits its protein (its Suits include the main's protein,
 *    or it sets none), if exactly one does and it has a minimum time; else
 * 3. nothing: the dish shows "Marinate time not set". Sous never guesses.
 *
 * Nothing is overwritten: a dish with its own minimum time keeps it, and marinades keep theirs.
 */
object MarinateHoursBackfill {

    /** The fields of a recipe the backfill reads. */
    data class RecipeHours(
        val id: Long,
        val type: RecipeType,
        val seasoning: Seasoning,
        val mainProtein: Protein?,
        val minHours: Double?,
        val maxHours: Double?,
    )

    /** A marinating window to copy onto a dish. */
    data class Hours(val min: Double, val max: Double?)

    /**
     * The hours to set, by dish recipe id, for [recipes]; [dishes] are every meal's dishes and
     * [suits] each marinade's Suits (missing means none set).
     */
    fun compute(
        recipes: List<RecipeHours>,
        dishes: List<MealDish>,
        suits: Map<Long, Set<Protein>>,
    ): Map<Long, Hours> {
        val byId = recipes.associateBy { it.id }
        val marinades = recipes.filter { it.type == RecipeType.MARINADE }
        val hoursOf = { marinade: RecipeHours -> marinade.minHours?.let { Hours(it, marinade.maxHours) } }
        val latestByBase = latestMarinadeByBase(dishes, byId)
        return recipes.asSequence()
            .filter { it.type == RecipeType.MAIN && it.seasoning == Seasoning.MARINATED && it.minHours == null }
            .mapNotNull { dish ->
                val hours = latestByBase[dish.id]?.let(hoursOf) ?: onlySuiting(dish, marinades, suits)?.let(hoursOf)
                hours?.let { dish.id to it }
            }
            .toMap()
    }

    /** For each base recipe, the marinade with a minimum time on its latest SEASONING dish. */
    private fun latestMarinadeByBase(dishes: List<MealDish>, byId: Map<Long, RecipeHours>): Map<Long, RecipeHours> {
        val latest = mutableMapOf<Long, Pair<Long, RecipeHours>>()
        for ((_, meal) in dishes.groupBy { it.mealId }) {
            for (dish in meal.filter { it.role == DishRole.SEASONING }) {
                val marinade = dish.recipeId?.let { byId[it] }
                    ?.takeIf { it.type == RecipeType.MARINADE && it.minHours != null } ?: continue
                val baseId = baseOf(dish, meal)?.recipeId ?: continue
                val current = latest[baseId]
                if (current == null || dish.id > current.first) latest[baseId] = dish.id to marinade
            }
        }
        return latest.mapValues { it.value.second }
    }

    /** The only marinade suiting [dish]'s protein, or null when none or several do. */
    private fun onlySuiting(dish: RecipeHours, marinades: List<RecipeHours>, suits: Map<Long, Set<Protein>>): RecipeHours? {
        val protein = dish.mainProtein?.takeIf { it != Protein.NONE }
        val suiting = marinades.filter { marinade ->
            val set = suits[marinade.id].orEmpty()
            set.isEmpty() || (protein != null && protein in set)
        }
        return suiting.singleOrNull()
    }
}
