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
import com.asmahood.sous.engine.snapshot.SubstituteOption
import com.asmahood.sous.engine.units.ShortfallFormatter
import com.asmahood.sous.ui.kitchen.formatAmount
import com.asmahood.sous.ui.recipes.detailLineText

/** [plan] as the review screen shows it. */
internal class CookPlanViews(private val snapshot: KitchenSnapshot, private val plan: DeductionPlan) {

    /** The first row of each recipe line: its substitute's first part, or the line itself. */
    private val firstRows: Set<DeductionLine> =
        (plan.lines + plan.optionalLines).groupBy { it.recipeLineId to it.dish }.values.mapTo(HashSet()) { it.first() }

    /** Required exact lines, in plan order. */
    val required: List<DeductLineView> = plan.lines.filterNot { it.optional }.map { it.toView() }

    /** Optional lines, used or not, in recipe order. */
    val optional: List<OptionalLineView> = (plan.lines.filter { it.optional } + plan.optionalLines)
        .sortedWith(compareBy({ plan.dishes.indexOf(it.dish) }, { it.scaled.source.line.position }))
        .map { OptionalLineView(it.toView(), it.used) }

    val notDeducted: List<NotDeductedView> = plan.notDeducted.map { skipped ->
        NotDeductedView(
            text = text(skipped.dish, skipped.scaled),
            toTaste = skipped.reason == SkipReason.ToTaste,
            lineId = skipped.scaled.source.line.id,
            substitute = skipped.substitute?.let { substituteNames(it) },
            substituteFor = skipped.substitute?.let { sentenceName(skipped.scaled.source.ingredient.name) },
        )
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

    /**
     * The made-ahead batches used, each at the level chosen for it by batch id in [chosen] (null:
     * unchanged), else its default.
     */
    fun madeAhead(chosen: Map<Long, Level?>): List<MadeAheadView> = madeAheadViews(plan, chosen)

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
        ingredientId = ingredient.id,
        substituteFor = substitute?.let { sentenceName(scaled.source.ingredient.name) },
        substituteNote = substitute?.substitution?.note?.takeIf { this in firstRows },
        firstOfLine = this in firstRows,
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
        short = short.takeIf { it > SHORT_EPSILON }?.let { ShortfallFormatter.format(it, ingredient.baseUnit, ingredient.eachUnitName) },
        reserved = allocations
            .mapNotNull { allocation -> (allocation.source as? AllocationSource.OtherMeal)?.let { it to allocation.amount } }
            .groupBy({ it.first }, { it.second })
            .map { (source, amounts) -> ReservedUseView(reservedMeal(source), ingredient.amount(amounts.sum())) },
    )

    /** "Milk + lemon juice": the substitute's parts as the row names them, the first capitalised. */
    private fun substituteNames(option: SubstituteOption): String =
        option.parts.mapNotNull { snapshot.ingredient(it.ingredientId)?.name }
            .mapIndexed { index, name -> if (index == 0) name else sentenceName(name) }
            .joinToString(" + ")

    private fun reservedMeal(source: AllocationSource.OtherMeal) =
        reservedMealView(snapshot, source.mealId, source.date, source.mealType)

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

/**
 * [plan]'s made-ahead batches, each at the level chosen for it by batch id in [chosen] (null:
 * unchanged), else its default.
 */
internal fun madeAheadViews(plan: DeductionPlan, chosen: Map<Long, Level?>): List<MadeAheadView> = plan.madeAhead.map { use ->
    val id = use.batch.id
    MadeAheadView(
        batchId = id,
        name = use.batch.name ?: use.recipe.name,
        current = checkNotNull(use.batch.level) { "made-ahead batch $id has no level" },
        chosen = if (id in chosen) chosen[id] else use.defaultLevel,
    )
}
