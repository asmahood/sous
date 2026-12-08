package com.asmahood.sous.engine.cook

import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.plan.Reservation
import com.asmahood.sous.engine.scaling.RecipeScaler
import com.asmahood.sous.engine.scaling.ScaledLine
import com.asmahood.sous.engine.shelflife.OpenedEstimate
import com.asmahood.sous.engine.shelflife.ShelfLife
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.LineAmount
import java.time.LocalDate

/**
 * Works out what cooking a meal takes from inventory (#41): the plan the cook
 * review screen shows and edits, and that marking the meal cooked applies.
 *
 * Every exact line with a base amount deducts its exactly scaled amount (no
 * count rounding). The lines of one ingredient, across all dishes, draw from
 * one pool of its batches in this order:
 * 1. stock the plan reserved for this meal (when a meal id is given);
 * 2. unreserved stock that isn't expired: unfrozen before freezer, like
 *    [PlanSimulator], then earliest use-by (none last), then batch id;
 * 3. unexpired stock reserved for other planned meals, the meal furthest in
 *    the future first, so the next meals keep theirs longest;
 * 4. expired batches, unfrozen first, then earliest use-by: if the user cooked,
 *    the stock was used, and leaving it would be phantom inventory.
 *
 * No batch gives more than it holds: what's left uncovered is the line's
 * shortfall. A batch left partly used whose ingredient has an after-opening
 * shelf life, and that isn't opened yet, is marked Opened.
 *
 * Level-tracked staples are listed with their level, never deducted. Optional
 * lines deduct only when the user says they used them; until then they carry
 * would-be deductions. "To taste" and unconverted lines don't deduct.
 *
 * Stateless: the review screen re-plans with [CookEdits] after every edit.
 */
object CookDeductionPlanner {

    /** Amounts this small are floating-point dust, not stock or shortage (as in [PlanSimulator]). */
    private const val EPSILON = 1e-9

    /**
     * What cooking [dishes] takes. [mealId] is the planned meal being cooked,
     * whose reservations in [simulation] are drawn first; null for an unplanned
     * cook. Dishes whose recipe isn't in the snapshot are skipped.
     */
    fun plan(
        kitchen: KitchenSnapshot,
        dishes: List<CookDish>,
        mealId: Long? = null,
        simulation: PlanSimulation = PlanSimulator.simulate(kitchen),
        edits: CookEdits = CookEdits.NONE,
    ): DeductionPlan {
        val lines = classify(kitchen, dishes, edits)
        val pools = Pools(kitchen, simulation, mealId)
        val used = (lines.required + lines.usedOptional).map { pools.draw(it, commit = true) }
        val wouldBe = lines.unusedOptional.map { pools.draw(it, commit = false) }
        val batches = pools.deductions()
        val opening = batches.filter { it.opened != null }.map { it.batch.id }.toSet()
        fun flagOpened(line: DeductionLine) =
            line.copy(allocations = line.allocations.map { it.copy(marksOpened = it.batchId in opening) })
        return DeductionPlan(
            dishes = dishes,
            mealId = mealId,
            lines = used.map(::flagOpened),
            optionalLines = wouldBe.map(::flagOpened),
            staples = lines.staples,
            notDeducted = lines.skipped,
            batches = batches,
        )
    }

    /**
     * What cooking planned meal [mealId] takes: its dishes at its portions, or
     * at [portions] when the user changed them.
     */
    fun planMeal(
        kitchen: KitchenSnapshot,
        mealId: Long,
        portions: Int? = null,
        simulation: PlanSimulation = PlanSimulator.simulate(kitchen),
        edits: CookEdits = CookEdits.NONE,
    ): DeductionPlan {
        val meal = requireNotNull(kitchen.meals.firstOrNull { it.id == mealId }) { "no meal $mealId" }
        val dishPortions = portions ?: meal.portions
        val dishes = kitchen.dishesOf(mealId).mapNotNull { dish -> dish.recipeId?.let { CookDish(it, dishPortions) } }
        return plan(kitchen, dishes, mealId, simulation, edits)
    }

    /** An exact line with a base amount, waiting to draw. */
    private class Pending(
        val dish: CookDish,
        val scaled: ScaledLine,
        val recipeAmount: Double,
        val needed: Double,
        val edited: Boolean,
        val used: Boolean,
    )

    private class ClassifiedLines(
        val required: List<Pending>,
        val usedOptional: List<Pending>,
        val unusedOptional: List<Pending>,
        val staples: List<StapleLine>,
        val skipped: List<SkippedLine>,
    )

    private fun classify(kitchen: KitchenSnapshot, dishes: List<CookDish>, edits: CookEdits): ClassifiedLines {
        val required = mutableListOf<Pending>()
        val usedOptional = mutableListOf<Pending>()
        val unusedOptional = mutableListOf<Pending>()
        val staples = linkedMapOf<Long, MutableList<ScaledLine>>()
        val skipped = mutableListOf<SkippedLine>()
        for (dish in dishes) {
            val recipe = RecipeScaler.scale(kitchen, dish.recipeId, dish.portions) ?: continue
            for (scaled in recipe.lines) {
                val source = scaled.source
                if (source.ingredient.trackingMode == TrackingMode.LEVEL) {
                    staples.getOrPut(source.ingredient.id) { mutableListOf() } += scaled
                    continue
                }
                when (val amount = scaled.exactBase) {
                    LineAmount.ToTaste -> skipped += SkippedLine(dish, scaled, SkipReason.ToTaste)
                    is LineAmount.Unconverted -> skipped += SkippedLine(dish, scaled, SkipReason.Unconverted(amount.unit))
                    is LineAmount.Base -> {
                        val id = source.line.id
                        val used = !source.optional || id in edits.usedOptional
                        val pending = Pending(
                            dish = dish,
                            scaled = scaled,
                            recipeAmount = amount.amount,
                            needed = edits.amounts[id] ?: amount.amount,
                            edited = id in edits.amounts,
                            used = used,
                        )
                        when {
                            !source.optional -> required += pending
                            used -> usedOptional += pending
                            else -> unusedOptional += pending
                        }
                    }
                }
            }
        }
        return ClassifiedLines(
            required = required,
            usedOptional = usedOptional,
            unusedOptional = unusedOptional,
            staples = staples.values.map { stapleLine(kitchen, it) },
            skipped = skipped,
        )
    }

    private fun stapleLine(kitchen: KitchenSnapshot, lines: List<ScaledLine>): StapleLine {
        val ingredient = lines.first().source.ingredient
        val batches = kitchen.batchesOf(ingredient.id).filter { it.level != null }.sortedBy { it.id }
        return StapleLine(
            ingredient = ingredient,
            recipeLineIds = lines.map { it.source.line.id },
            optional = lines.all { it.source.optional },
            level = batches.mapNotNull { it.level }.minByOrNull { it.ordinal },
            batches = batches,
        )
    }

    /** Part of a batch's stock, from one [source]; [left] is what's still undrawn. */
    private class Slice(val batch: InventoryItem, val source: AllocationSource, var left: Double)

    /** Each ingredient's batches as ordered slices, and what has been drawn from each batch. */
    private class Pools(
        private val kitchen: KitchenSnapshot,
        private val simulation: PlanSimulation,
        private val mealId: Long?,
    ) {
        private val slicesByIngredient = mutableMapOf<Long, List<Slice>>()

        /** Drawn per batch, in the order first drawn. */
        private val drawn = linkedMapOf<Long, Pair<InventoryItem, Double>>()

        /**
         * [pending]'s allocations. With [commit] the draws are kept; without,
         * they are what the line would take, and the pool is left unchanged.
         */
        fun draw(pending: Pending, commit: Boolean): DeductionLine {
            val ingredient = pending.scaled.source.ingredient
            val pool = slicesOf(ingredient.id)
            val slices = if (commit) pool else pool.map { Slice(it.batch, it.source, it.left) }
            val drawnNow = if (commit) drawn else LinkedHashMap(drawn)
            val allocations = mutableListOf<Allocation>()
            var left = pending.needed
            for (slice in slices) {
                if (left <= EPSILON) break
                val batchLeft = slice.batch.amount!! - (drawnNow[slice.batch.id]?.second ?: 0.0)
                val take = minOf(left, slice.left, batchLeft)
                if (take <= EPSILON) continue
                slice.left -= take
                left -= take
                drawnNow[slice.batch.id] = slice.batch to (drawnNow[slice.batch.id]?.second ?: 0.0) + take
                allocations += Allocation(
                    batchId = slice.batch.id,
                    location = slice.batch.location,
                    useBy = slice.batch.useBy,
                    amount = take,
                    source = slice.source,
                )
            }
            return DeductionLine(
                dish = pending.dish,
                scaled = pending.scaled,
                ingredient = ingredient,
                baseUnit = (pending.scaled.exactBase as LineAmount.Base).baseUnit,
                recipeAmount = pending.recipeAmount,
                needed = pending.needed,
                edited = pending.edited,
                optional = pending.scaled.source.optional,
                used = pending.used,
                allocations = allocations,
                short = if (left > EPSILON) left else 0.0,
            )
        }

        fun deductions(): List<BatchDeduction> = drawn.values.map { (batch, deducted) ->
            val after = batch.amount!! - deducted
            val partlyUsed = after > EPSILON
            BatchDeduction(
                batch = batch,
                deducted = deducted,
                amountAfter = if (partlyUsed) after else 0.0,
                opened = if (partlyUsed && batch.openedAt == null) openedEstimate(batch) else null,
            )
        }

        private fun openedEstimate(batch: InventoryItem): OpenedEstimate.Opened? {
            val ingredient = kitchen.ingredient(batch.ingredientId!!) ?: return null
            return ShelfLife.onOpen(ingredient, batch.location, kitchen.today, batch.useBy) as? OpenedEstimate.Opened
        }

        private fun slicesOf(ingredientId: Long): List<Slice> = slicesByIngredient.getOrPut(ingredientId) {
            val batches = kitchen.batchesOf(ingredientId).filter { it.amount != null }
            val (good, expired) = batches.partition { goodToday(it) }
            val goodById = good.associateBy { it.id }
            val reservations = good.flatMap { simulation.reservationsOf(it.id) }
            val forOthers = reservations.filter { it.mealId != mealId }
            val reservedPerBatch = reservations.groupBy { it.batchId }.mapValues { (_, rs) -> rs.sumOf { it.amount } }

            val thisMeal = mealId?.let { simulation.reservationsFor(it) }.orEmpty()
                .filter { it.ingredientId == ingredientId && it.batchId in goodById }
                .map { Slice(goodById.getValue(it.batchId), AllocationSource.ThisMeal, it.amount) }
            val unreserved = good.sortedWith(BATCH_ORDER).map { batch ->
                val free = batch.amount!! - (reservedPerBatch[batch.id] ?: 0.0)
                Slice(batch, AllocationSource.Unreserved, free.coerceAtLeast(0.0))
            }
            val otherMeals = forOthers
                .sortedWith(furthestMealFirst(goodById))
                .map { Slice(goodById.getValue(it.batchId), AllocationSource.OtherMeal(it.mealId, it.date, it.mealType), it.amount) }
            val expiredSlices = expired.sortedWith(BATCH_ORDER).map { Slice(it, AllocationSource.Expired, it.amount!!) }
            thisMeal + unreserved + otherMeals + expiredSlices
        }

        private fun goodToday(batch: InventoryItem): Boolean = batch.useBy?.let { !it.isBefore(kitchen.today) } ?: true

        private fun furthestMealFirst(batches: Map<Long, InventoryItem>): Comparator<Reservation> =
            compareByDescending<Reservation> { it.date }
                .thenByDescending { it.mealType.ordinal }
                .thenByDescending { it.mealId }
                .thenComparator { a, b -> BATCH_ORDER.compare(batches.getValue(a.batchId), batches.getValue(b.batchId)) }
    }

    /** Unfrozen before freezer, then earliest use-by (none last), then id: the simulator's order. */
    private val BATCH_ORDER: Comparator<InventoryItem> =
        compareBy({ it.location == Location.FREEZER }, { it.useBy ?: LocalDate.MAX }, { it.id })
}
