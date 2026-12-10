package com.asmahood.sous.ui.cook

import com.asmahood.sous.engine.cook.CookDish
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.scaling.RecipeScaler
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.ui.recipes.SubstituteChoices
import com.asmahood.sous.ui.recipes.toView

/**
 * The substitutes each line of [dishes] can switch between on the cook review (#30 AC3), by recipe
 * line id, worded as the recipe view words them.
 *
 * The dishes are matched as [com.asmahood.sous.engine.cook.CookDeductionPlanner] matches them
 * (for [mealId], with [chosen] overriding the meal's saved choices), so the substitute in use is the
 * one the plan deducts. A line on the original by choice whose ingredient is missing is matched once
 * more with a substitute picked, to tell whether one is in stock to offer back.
 */
internal fun cookSubstitutes(
    snapshot: KitchenSnapshot,
    simulation: PlanSimulation,
    dishes: List<CookDish>,
    mealId: Long?,
    chosen: Map<Long, Long?>,
): Map<Long, SubstituteChoices> {
    val originals = (mealId?.let { snapshot.substitutionsOf(it) }.orEmpty() + chosen).filterValues { it == null }.keys
    val choices = linkedMapOf<Long, SubstituteChoices>()
    for (dish in dishes) {
        val recipe = RecipeScaler.scale(snapshot, dish.recipeId, dish.portions) ?: continue
        val match = Matcher.match(snapshot, simulation, recipe, forMealId = mealId, chosen = chosen)
        val picks = match.lines
            .filter { it.status.countsAsMissing && it.line.source.line.id in originals }
            .mapNotNull { line -> snapshot.substitutesFor(line.ingredient.id).firstOrNull()?.let { line.line.source.line.id to it.substitution.id } }
        val probe = if (picks.isEmpty()) null else Matcher.match(snapshot, simulation, recipe, forMealId = mealId, chosen = chosen + picks)
        match.lines.forEachIndexed { index, line ->
            val id = line.line.source.line.id
            val probeLine = probe?.lines?.getOrNull(index)?.takeIf { id in originals }
            line.toView(recipe.factor, snapshot, probeLine).substitute?.let { choices[id] = it }
        }
    }
    return choices
}
