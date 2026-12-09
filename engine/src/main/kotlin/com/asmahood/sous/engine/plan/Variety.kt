package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.protein.MainProteinSuggestion
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.LocalDate

/** What a session's main repeats from a neighbouring cook day (#37 AC5). */
enum class ClashKind {
    /** It shares a cuisine with the neighbour's main. */
    CUISINE,

    /** It has the same main protein as the neighbour's main. */
    PROTEIN,

    /** It's the same recipe as the neighbour's main. */
    RECIPE,
}

/** The main repeats [kind] of the main cooked on the neighbouring cook day [date]. */
data class VarietyClash(val kind: ClashKind, val date: LocalDate)

/**
 * The variety rule (#37 AC5): a main shouldn't repeat a cuisine, the main
 * protein or the recipe of the mains on its neighbouring cook days.
 *
 * A dinner's neighbours are the nearest day before it and the nearest day after
 * it with a planned cook meal, from today on, however many days away. Every
 * cook meal on that day counts, but only its MAIN dishes: a shared side doesn't
 * make two sessions repeat. A recipe's main protein is the one set on it, else
 * [MainProteinSuggestion]'s; [Protein.NONE] and [Protein.VEGETABLES] never
 * repeat.
 *
 * One instance per plan, made from its [kitchen] (for recipes and their lines,
 * which planning doesn't change): main proteins are cached by recipe id.
 */
internal class Variety(private val kitchen: KitchenSnapshot) {

    private val proteins = HashMap<Long, Protein?>()

    /** The mains on the neighbouring cook days of dinner on [date] on [plan], to check candidates against. */
    fun around(plan: KitchenSnapshot, date: LocalDate): Neighbours {
        val cookDays = plan.plannedCookMeals(plan.today).groupBy { it.slot.date }
        val previous = cookDays.keys.filter { it.isBefore(date) }.maxOrNull()
        val next = cookDays.keys.filter { it.isAfter(date) }.minOrNull()
        val days = listOfNotNull(previous, next).associateWith { day ->
            cookDays.getValue(day)
                .flatMap { it.dishes }
                .filter { it.role == DishRole.MAIN }
                .mapNotNull { it.recipeId }
        }
        return Neighbours(days)
    }

    /** The main recipe ids cooked on each neighbouring cook day, earlier day first. */
    inner class Neighbours internal constructor(private val mainsByDay: Map<LocalDate, List<Long>>) {

        /** How [recipe] repeats the neighbours: by day, then [ClashKind] order. */
        fun clashesOf(recipe: Recipe): List<VarietyClash> {
            val cuisines = kitchen.cuisinesOf(recipe.id)
            val protein = proteinOf(recipe)
            return mainsByDay.flatMap { (day, mains) ->
                buildSet {
                    if (mains.any { (kitchen.cuisinesOf(it) intersect cuisines).isNotEmpty() }) add(ClashKind.CUISINE)
                    if (protein != null && mains.any { id -> kitchen.recipe(id)?.let { proteinOf(it) } == protein }) {
                        add(ClashKind.PROTEIN)
                    }
                    if (recipe.id in mains) add(ClashKind.RECIPE)
                }.sorted().map { VarietyClash(it, day) }
            }
        }
    }

    /** The recipe's main protein for the rule; null if it has none that can repeat. */
    private fun proteinOf(recipe: Recipe): Protein? {
        if (recipe.id in proteins) return proteins[recipe.id]
        val protein = recipe.mainProtein ?: kitchen.linesOf(recipe.id).let { lines ->
            MainProteinSuggestion.suggest(
                lines = lines.map { it.line },
                ingredients = lines.associate { it.ingredient.id to it.ingredient },
                units = lines.associate { it.ingredient.id to kitchen.unitsOf(it.ingredient.id) },
            )
        }
        return protein.takeIf { it !in NO_REPEAT }.also { proteins[recipe.id] = it }
    }

    private companion object {
        val NO_REPEAT = setOf(Protein.NONE, Protein.VEGETABLES)
    }
}
