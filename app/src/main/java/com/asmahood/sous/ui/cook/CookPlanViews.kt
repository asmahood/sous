package com.asmahood.sous.ui.cook

import com.asmahood.sous.engine.cook.AllocationSource
import com.asmahood.sous.engine.cook.CookDish
import com.asmahood.sous.engine.cook.DeductionLine
import com.asmahood.sous.engine.cook.DeductionPlan
import com.asmahood.sous.engine.cook.SkipReason
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.scaling.ScaledLine
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.ui.kitchen.formatAmount
import com.asmahood.sous.ui.recipes.detailLineText
import java.time.temporal.ChronoUnit

/** [plan] as the review screen shows it. */
internal class CookPlanViews(private val snapshot: KitchenSnapshot, private val plan: DeductionPlan) {

    /** Required exact lines, in plan order. */
    val required: List<DeductLineView> = plan.lines.filterNot { it.optional }.map { it.toView() }

    /** Optional lines, used or not, in recipe order. */
    val optional: List<OptionalLineView> = (plan.lines.filter { it.optional } + plan.optionalLines)
        .sortedWith(compareBy({ plan.dishes.indexOf(it.dish) }, { it.scaled.source.line.position }))
        .map { OptionalLineView(it.toView(), it.used) }

    val notDeducted: List<NotDeductedView> = plan.notDeducted.map {
        NotDeductedView(text(it.dish, it.scaled), toTaste = it.reason == SkipReason.ToTaste)
    }

    /** Staples with the level set for each, by ingredient id, in [chosen]. */
    fun staples(chosen: Map<Long, Level>): List<StapleView> = plan.staples.map { staple ->
        StapleView(
            ingredientId = staple.ingredient.id,
            name = staple.ingredient.name,
            current = staple.level,
            chosen = chosen[staple.ingredient.id]?.takeIf { staple.level != null },
        )
    }

    /** The edit dialog for line [lineId]; null when the plan no longer has it. */
    fun editing(lineId: Long): EditAmountView? {
        val line = (plan.lines + plan.optionalLines).firstOrNull { it.recipeLineId == lineId } ?: return null
        return EditAmountView(
            lineId = lineId,
            name = line.ingredient.name,
            text = text(line.dish, line.scaled),
            unit = baseUnitLabel(line.ingredient),
            amount = line.needed,
            recipeAmount = line.recipeAmount,
            recipeAmountText = line.ingredient.amount(line.recipeAmount),
        )
    }

    private fun DeductionLine.toView() = DeductLineView(
        lineId = recipeLineId,
        name = ingredient.name,
        text = text(dish, scaled),
        amount = ingredient.amount(needed),
        edited = edited,
        allocations = allocations.map { allocation ->
            AllocationView(
                amount = ingredient.amount(allocation.amount),
                location = allocation.location,
                useBy = UseByLabel.of(allocation.useBy, snapshot.today),
                source = when (val source = allocation.source) {
                    AllocationSource.ThisMeal, AllocationSource.Unreserved -> AllocationSourceView.Free
                    is AllocationSource.OtherMeal -> AllocationSourceView.OtherMeal(reservedMeal(source))
                    AllocationSource.Expired -> AllocationSourceView.Expired
                },
                opens = allocation.marksOpened,
            )
        },
        short = short.takeIf { it > SHORT_EPSILON }?.let { ingredient.amount(it) },
        reserved = allocations
            .mapNotNull { allocation -> (allocation.source as? AllocationSource.OtherMeal)?.let { it to allocation.amount } }
            .groupBy({ it.first }, { it.second })
            .map { (source, amounts) -> ReservedUseView(reservedMeal(source), ingredient.amount(amounts.sum())) },
    )

    private fun reservedMeal(source: AllocationSource.OtherMeal) = ReservedMealView(
        mealId = source.mealId,
        date = source.date,
        daysAway = ChronoUnit.DAYS.between(snapshot.today, source.date),
        mealType = source.mealType,
        name = snapshot.dishesOf(source.mealId).takeIf { it.isNotEmpty() }?.joinToString(" & ") { it.recipeName },
    )

    private fun text(dish: CookDish, scaled: ScaledLine): String {
        val servings = snapshot.recipe(dish.recipeId)?.servings ?: dish.portions
        return detailLineText(scaled, dish.portions / servings.toDouble())
    }

    private fun Ingredient.amount(base: Double): String = formatAmount(base, baseUnit, eachUnitName)

    private companion object {
        /** Shortfalls below this are rounding dust, as in the planner. */
        const val SHORT_EPSILON = 1e-9
    }
}

/** The unit an ingredient's exact amounts are edited in: "g", "ml", its count name ("eggs"), or "" for a plain count. */
internal fun baseUnitLabel(ingredient: Ingredient): String = when (ingredient.baseUnit) {
    BaseUnit.GRAM -> "g"
    BaseUnit.MILLILITRE -> "ml"
    BaseUnit.EACH -> ingredient.eachUnitName.orEmpty()
}
