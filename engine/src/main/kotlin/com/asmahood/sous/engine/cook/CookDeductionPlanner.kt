package com.asmahood.sous.engine.cook

import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.MadeAhead
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.RecipeTypes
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
import com.asmahood.sous.engine.snapshot.SubstituteOption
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
 * A line the [Matcher] covers with a substitute ([LineStatus.Substitute], #30)
 * deducts the substitute instead of its own ingredient: each exact part at its
 * converted amount, rescaled to the line's exact amount like any line, from its
 * own ingredient's pool. Substitute parts draw after the recipes' own lines, as
 * in matching. The Matcher picks the substitute as the recipe view shows it:
 * [CookEdits.substitutions], else the meal's saved choice, else the in-stock
 * one with the earliest use-by.
 *
 * A rub, marinade, glaze or dressing cooked with a main or side, whose made-ahead batch is in
 * date today ([MadeAhead], #14 AC6), doesn't deduct its lines: the batch stands
 * in for them, as on the recipe view, and is listed in [DeductionPlan.madeAhead]
 * with the level to set it to by default (Out for a marinade, glaze or
 * dressing, which are used up; unchanged for a rub). A seasoning cooked on its
 * own is a new batch: its lines deduct.
 *
 * Level-tracked staples (and substitute parts) are listed with their level, never deducted. Optional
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
        val madeAhead = madeAheadUses(kitchen, dishes)
        val covered = madeAhead.map { it.dish }.toSet()
        val lines = classify(kitchen, simulation, dishes.filter { it !in covered }, mealId, edits)
        val pools = Pools(kitchen, simulation, mealId)
        val drawn = HashMap<Pending, DeductionLine>()
        lines.pending.sortedBy { it.drawRank }.forEach { drawn[it] = pools.draw(it, commit = it.used) }
        val used = lines.pending.filter { it.used && !it.optional } + lines.pending.filter { it.used && it.optional }
        val wouldBe = lines.pending.filter { !it.used }
        val batches = pools.deductions()
        val opening = batches.filter { it.opened != null }.map { it.batch.id }.toSet()
        fun flagOpened(line: DeductionLine) =
            line.copy(allocations = line.allocations.map { it.copy(marksOpened = it.batchId in opening) })
        return DeductionPlan(
            dishes = dishes,
            mealId = mealId,
            lines = used.map { flagOpened(drawn.getValue(it)) },
            optionalLines = wouldBe.map { flagOpened(drawn.getValue(it)) },
            staples = lines.staples,
            notDeducted = lines.skipped,
            batches = batches,
            substitutions = lines.substitutions,
            madeAhead = madeAhead,
        )
    }

    /** The seasoning dishes of [dishes] a made-ahead batch covers: only with a main or side cooked too. */
    private fun madeAheadUses(kitchen: KitchenSnapshot, dishes: List<CookDish>): List<MadeAheadUse> {
        val recipes = dishes.mapNotNull { dish -> kitchen.recipe(dish.recipeId)?.let { dish to it } }
        if (recipes.none { (_, recipe) -> recipe.type in BASE_TYPES }) return emptyList()
        return recipes.mapNotNull { (dish, recipe) ->
            val defaultLevel = when (recipe.type) {
                RecipeType.MARINADE, RecipeType.GLAZE, RecipeType.DRESSING, RecipeType.SAUCE -> Level.OUT
                RecipeType.SPICE_RUB -> null
                RecipeType.MAIN, RecipeType.SIDE, RecipeType.SNACK, RecipeType.DESSERT -> return@mapNotNull null
            }
            val batch = MadeAhead.batchFor(kitchen, recipe.id, kitchen.today) ?: return@mapNotNull null
            MadeAheadUse(dish = dish, recipe = recipe, batch = batch, defaultLevel = defaultLevel)
        }.distinctBy { it.dish }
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

    /**
     * An exact line with a base amount, or one exact part of its [substitute],
     * waiting to draw. Compared by identity.
     */
    private class Pending(
        val dish: CookDish,
        val scaled: ScaledLine,
        val ingredient: Ingredient,
        val baseUnit: BaseUnit,
        val recipeAmount: Double,
        val needed: Double,
        val edited: Boolean,
        val used: Boolean,
        val substitute: SubstituteOption? = null,
    ) {
        val optional: Boolean get() = scaled.source.optional

        /**
         * Drawing order: required lines, then used optional ones, then the
         * substitute parts of each; unused optional lines last.
         */
        val drawRank: Int get() = when {
            !used -> if (substitute == null) 4 else 5
            substitute == null -> if (optional) 1 else 0
            else -> if (optional) 3 else 2
        }
    }

    /** A staple used by recipe lines, gathered across dishes. */
    private class StapleUse(val ingredient: Ingredient) {
        val lineIds = mutableListOf<Long>()
        var optional = true
    }

    private class ClassifiedLines(
        /** In dish then recipe line order. */
        val pending: List<Pending>,
        val staples: List<StapleLine>,
        val skipped: List<SkippedLine>,
        val substitutions: Map<Long, Long>,
    )

    private fun classify(
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation,
        dishes: List<CookDish>,
        mealId: Long?,
        edits: CookEdits,
    ): ClassifiedLines {
        val pending = mutableListOf<Pending>()
        val staples = linkedMapOf<Long, StapleUse>()
        val skipped = mutableListOf<SkippedLine>()
        val substitutions = linkedMapOf<Long, Long>()
        fun staple(ingredient: Ingredient, line: ScaledLine) {
            val use = staples.getOrPut(ingredient.id) { StapleUse(ingredient) }
            use.lineIds += line.source.line.id
            use.optional = use.optional && line.source.optional
        }
        for (dish in dishes) {
            val recipe = RecipeScaler.scale(kitchen, dish.recipeId, dish.portions) ?: continue
            val match = Matcher.match(kitchen, simulation, recipe, forMealId = mealId, chosen = edits.substitutions)
            for ((index, scaled) in recipe.lines.withIndex()) {
                val source = scaled.source
                val id = source.line.id
                val used = !source.optional || id in edits.usedOptional
                val substitute = match.lines[index].status as? LineStatus.Substitute
                if (substitute != null) {
                    val parts = substitutePending(dish, scaled, substitute, used, edits)
                    pending += parts
                    substitute.parts.filter { it.level != null }.forEach { staple(it.ingredient, scaled) }
                    val exactWithoutAmount = substitute.parts.any { it.tracked && it.amount == null }
                    if (exactWithoutAmount) {
                        val reason = (scaled.exactBase as? LineAmount.Unconverted)
                            ?.let { SkipReason.Unconverted(it.unit) } ?: SkipReason.ToTaste
                        skipped += SkippedLine(dish, scaled, reason, substitute.option)
                    }
                    if (used || parts.isEmpty()) substitutions[id] = substitute.option.substitution.id
                    continue
                }
                if (source.ingredient.alwaysOnHand) continue
                if (source.ingredient.trackingMode == TrackingMode.LEVEL) {
                    staple(source.ingredient, scaled)
                    continue
                }
                when (val amount = scaled.exactBase) {
                    LineAmount.ToTaste -> skipped += SkippedLine(dish, scaled, SkipReason.ToTaste)
                    is LineAmount.Unconverted -> skipped += SkippedLine(dish, scaled, SkipReason.Unconverted(amount.unit))
                    is LineAmount.Base -> pending += Pending(
                        dish = dish,
                        scaled = scaled,
                        ingredient = source.ingredient,
                        baseUnit = amount.baseUnit,
                        recipeAmount = amount.amount,
                        needed = edits.amounts[id] ?: amount.amount,
                        edited = id in edits.amounts,
                        used = used,
                    )
                }
            }
        }
        return ClassifiedLines(
            pending = pending,
            staples = staples.values.map { stapleLine(kitchen, it) },
            skipped = skipped,
            substitutions = substitutions,
        )
    }

    /**
     * The exact parts with an amount of [substitute], which covers [scaled]. The
     * Matcher scales parts to the line's shown amount; they deduct at its exact
     * amount. An amount edit is the first part's; the others keep their ratio.
     */
    private fun substitutePending(
        dish: CookDish,
        scaled: ScaledLine,
        substitute: LineStatus.Substitute,
        used: Boolean,
        edits: CookEdits,
    ): List<Pending> {
        val parts = substitute.parts.filter { it.tracked && it.amount != null }
        if (parts.isEmpty()) return emptyList()
        val shown = (scaled.base as? LineAmount.Base)?.amount
        val exact = (scaled.exactBase as? LineAmount.Base)?.amount
        val exactFactor = if (shown != null && exact != null && shown > EPSILON) exact / shown else 1.0
        val id = scaled.source.line.id
        val first = parts.first().amount!! * exactFactor
        val edit = edits.amounts[id]
        return parts.mapIndexed { index, part ->
            val recipeAmount = part.amount!! * exactFactor
            val needed = when {
                edit == null -> recipeAmount
                first > EPSILON -> recipeAmount * edit / first
                // A first part of nothing has no ratio to scale by: the edit is its amount alone.
                index == 0 -> edit
                else -> recipeAmount
            }
            Pending(
                dish = dish,
                scaled = scaled,
                ingredient = part.ingredient,
                baseUnit = part.baseUnit!!,
                recipeAmount = recipeAmount,
                needed = needed,
                edited = edit != null,
                used = used,
                substitute = substitute.option,
            )
        }
    }

    private fun stapleLine(kitchen: KitchenSnapshot, use: StapleUse): StapleLine {
        val ingredient = use.ingredient
        val batches = kitchen.batchesOf(ingredient.id).filter { it.level != null }.sortedBy { it.id }
        return StapleLine(
            ingredient = ingredient,
            recipeLineIds = use.lineIds,
            optional = use.optional,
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
            val ingredient = pending.ingredient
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
                baseUnit = pending.baseUnit,
                recipeAmount = pending.recipeAmount,
                needed = pending.needed,
                edited = pending.edited,
                optional = pending.optional,
                used = pending.used,
                allocations = allocations,
                short = if (left > EPSILON) left else 0.0,
                substitute = pending.substitute,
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

    /** The dishes a rub or marinade is cooked with: only then does a made-ahead batch stand in. */
    private val BASE_TYPES = RecipeTypes.PLANNABLE

    /** Unfrozen before freezer, then earliest use-by (none last), then id: the simulator's order. */
    private val BATCH_ORDER: Comparator<InventoryItem> =
        compareBy({ it.location == Location.FREEZER }, { it.useBy ?: LocalDate.MAX }, { it.id })
}
