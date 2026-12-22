package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.LineAmount
import java.time.LocalDate

/**
 * What a draft week costs and saves (#37 AC7): "needs 6 grocery items, uses 4
 * of 5 expiring items you could still use".
 */
data class DraftSummary(
    /** The distinct ingredients the draft needs to buy, by name (case-insensitive), then id. */
    val groceryItems: List<Ingredient>,
    /** The [useSoonStillUsable] batches the draft uses, in the same order. */
    val useSoonUsed: List<InventoryItem>,
    /**
     * The use-soon ingredient batches the draft could still use: use-by within
     * the planned days and not already reserved in full by meals on the plan.
     * By use-by, then id.
     */
    val useSoonStillUsable: List<InventoryItem>,
) {
    val groceryCount: Int get() = groceryItems.size
    val useSoonUsedCount: Int get() = useSoonUsed.size
    val useSoonStillUsableCount: Int get() = useSoonStillUsable.size
}

/**
 * Summarizes a draft week (#37 AC7) against the kitchen without it.
 *
 * The draft's meals are added to the plan ([withProposedMeal]) and simulated
 * with [PlanSimulator]. Only required lines count; optional ones never do.
 *
 * Grocery items: the distinct ingredients a draft meal's required line is
 * short of on its day:
 * - an exact line the simulation can't fully allocate (a [Shortfall]), so
 *   stock an earlier session takes isn't there for a later one;
 * - a level-tracked staple with no level above OUT still good that day;
 * - a "to taste" or unconverted line with no unreserved stock left that day.
 *
 * Plus ingredients a meal already on the plan is short of only because the
 * draft took its stock (the simulator allocates in cooking order). What meals
 * already on the plan were short of before isn't the draft's.
 *
 * Use soon is the Scorer's and Use soon card's: in-stock ingredient batches
 * whose use-by status today is [UseByStatus.USE_SOON]. Of those, the draft
 * could still use the ones with a use-by within the planned days that meals
 * already on the plan don't reserve in full. Leftovers and prepared items are
 * left out: a cook session can't use them. A batch counts as used when a draft
 * meal's simulation reserves some of it, or, for a staple, "to taste" or
 * unconverted line (checked for presence only), when it's still good on the
 * meal's day and has stock no one has reserved.
 *
 * Nothing reads the clock and nothing is random: the same inputs give the same
 * summary.
 */
object DraftSummarizer {

    /** Amounts this small are floating-point dust, as in the plan simulator. */
    private const val EPSILON = 1e-9

    /**
     * The summary of [proposal]'s picks: each PROPOSED or FIXED session's pick
     * cooked for dinner on its date with its leftovers. [kitchen] is the
     * snapshot the proposal was made from; [dates] are the planned days.
     */
    fun summarize(kitchen: KitchenSnapshot, dates: Set<LocalDate>, proposal: WeekProposal): DraftSummary =
        summarize(kitchen, dates, draftMeals(proposal))

    /** The summary of [draft], meals not on [kitchen]'s plan yet, over the planned [dates]. */
    fun summarize(kitchen: KitchenSnapshot, dates: Set<LocalDate>, draft: List<ProposedMeal>): DraftSummary {
        val baseline = PlanSimulator.simulate(kitchen)
        var withDraft = kitchen
        val draftMeals = mutableListOf<Pair<Long, ProposedMeal>>()
        for (meal in draft.sortedWith(compareBy({ it.date }, { it.mealType.ordinal }))) {
            val added = withDraft.withProposedMeal(meal)
            withDraft = added.kitchen
            draftMeals += added.mealId to meal
        }
        val simulation = PlanSimulator.simulate(withDraft)
        val draftIds = draftMeals.mapTo(HashSet()) { it.first }

        val usable = stillUsable(kitchen, baseline, dates)
        val usableIds = usable.mapTo(HashSet()) { it.id }
        val reserved = simulation.reservations.groupBy({ it.batchId }, { it.amount }).mapValues { it.value.sum() }

        val grocery = mutableSetOf<Long>()
        val used = mutableSetOf<Long>()
        for ((mealId, meal) in draftMeals) {
            simulation.shortfallsOf(mealId).mapTo(grocery) { it.ingredientId }
            simulation.reservationsFor(mealId).filter { it.batchId in usableIds }.mapTo(used) { it.batchId }
            val available by lazy { PlanSimulator.availableOn(withDraft, simulation, meal.date) }
            for (line in requiredLines(withDraft, meal)) {
                val ingredient = line.ingredient
                if (ingredient.alwaysOnHand) continue
                val isStaple = ingredient.trackingMode == TrackingMode.LEVEL
                if (!isStaple && line.amount is LineAmount.Base) continue
                val short = if (isStaple) {
                    stapleOut(withDraft, ingredient.id, meal.date)
                } else {
                    (available[ingredient.id]?.amount ?: 0.0) <= EPSILON
                }
                if (short) grocery += ingredient.id
                kitchen.batchesOf(ingredient.id)
                    .filter { it.id in usableIds && goodOn(it, meal.date) }
                    .filter { it.amount == null || it.amount - (reserved[it.id] ?: 0.0) > EPSILON }
                    .mapTo(used) { it.id }
            }
        }
        val shortBefore = baseline.shortfalls.mapTo(HashSet()) { it.mealId to it.ingredientId }
        simulation.shortfalls
            .filter { it.mealId !in draftIds && (it.mealId to it.ingredientId) !in shortBefore }
            .mapTo(grocery) { it.ingredientId }

        return DraftSummary(
            groceryItems = grocery.map { kitchen.ingredient(it)!! }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it: Ingredient -> it.name }.thenBy { it.id }),
            useSoonUsed = usable.filter { it.id in used },
            useSoonStillUsable = usable,
        )
    }

    /** Each PROPOSED or FIXED session's pick as a dinner on its date. */
    private fun draftMeals(proposal: WeekProposal): List<ProposedMeal> =
        proposal.sessions
            .filter { it.status == SessionStatus.PROPOSED || it.status == SessionStatus.FIXED }
            .mapNotNull { session ->
                session.pick?.let { pick ->
                    ProposedMeal(
                        date = session.date,
                        mealType = MealType.DINNER,
                        portions = pick.portions,
                        dishes = listOf(ProposedDish(pick.recipe.id, DishRole.MAIN)),
                        leftovers = pick.leftovers.slots,
                    )
                }
            }

    /**
     * In-stock use-soon ingredient batches with a use-by within [dates] that
     * meals on the plan don't reserve in full ([baseline]), by use-by then id.
     */
    private fun stillUsable(kitchen: KitchenSnapshot, baseline: PlanSimulation, dates: Set<LocalDate>): List<InventoryItem> {
        val first = dates.minOrNull() ?: return emptyList()
        val last = dates.max()
        return kitchen.inventory
            .filter { it.kind == InventoryKind.INGREDIENT && kitchen.counts(it) && kitchen.useByStatus(it) == UseByStatus.USE_SOON }
            .filter { !it.useBy!!.isBefore(first) && !it.useBy.isAfter(last) }
            .filter { item ->
                when (val amount = item.amount) {
                    null -> item.level != Level.OUT
                    else -> amount - baseline.reservationsOf(item.id).sumOf { it.amount } > EPSILON
                }
            }
            .sortedWith(compareBy({ it.useBy }, { it.id }))
    }

    /** The meal's required lines, every dish's. */
    private fun requiredLines(kitchen: KitchenSnapshot, meal: ProposedMeal) =
        meal.dishes.flatMap { kitchen.linesOf(it.recipeId) }.filter { !it.optional }

    /** True when the staple has no level batch above OUT still good on [date]. */
    private fun stapleOut(kitchen: KitchenSnapshot, ingredientId: Long, date: LocalDate): Boolean =
        kitchen.batchesOf(ingredientId).none { it.level != null && it.level != Level.OUT && goodOn(it, date) }

    private fun goodOn(item: InventoryItem, date: LocalDate): Boolean = item.useBy?.isBefore(date) != true
}
