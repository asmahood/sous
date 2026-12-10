package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.grocery.BuyOriginal
import com.asmahood.sous.engine.grocery.SubstituteCover
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.MadeAhead
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.match.StockPool
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.scaling.RecipeScaler
import com.asmahood.sous.engine.scaling.ScaledLine
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.snapshot.PlannedMeal
import com.asmahood.sous.engine.substitution.SubstituteChoice
import com.asmahood.sous.engine.substitution.SubstituteResolver
import java.time.LocalDate

/**
 * Works out what planned meals claim from inventory (#40) and what is left for
 * cooking now (#8 AC3, #29).
 *
 * Planned COOK meals from today on are taken in cooking order. Each meal's
 * dishes are scaled to the meal's portions, and every exact line is allocated
 * from batches of its ingredient still good on the meal's date: unfrozen
 * batches before freezer ones, then earliest use-by, then batch id. What can't
 * be allocated is the meal's shortfall.
 *
 * Then, in line order, an exact line that got less than
 * [Matcher.SLIGHTLY_SHORT_FRACTION] of what it needs (one the matcher counts as
 * missing) is covered by an in-stock substitute if there is one
 * ([SubstituteResolver], #30): the meal's saved choice for the line if it's in
 * stock, else the one with the earliest use-by. As in the matcher, the
 * substitute replaces the whole line: the line gives back what it took of its
 * own ingredient, and each exact part is reserved from its batches still good
 * on the meal's date, in the same order. The line is no longer a shortfall,
 * and the cover is reported in [PlanSimulation.covers]. A need the user chose
 * to buy the original for ([BuyOriginal]) isn't covered and stays a
 * shortfall, but the substitute that would cover it is still reported.
 *
 * Not allocated: "to taste" and unconverted lines, optional lines, and
 * level-tracked staples (checked by level only, never reserved). Leftovers and
 * prepared items are not ingredient stock.
 *
 * A planned rub or marinade (a SEASONING dish) is scaled to the meal's
 * portions like any dish, unless it has a made-ahead batch still good on the
 * meal's date ([MadeAhead], #14 AC6): then the batch stands in for it, and its
 * lines are neither allocated nor short. Prepared items are level-tracked, so
 * the batch itself isn't reserved.
 */
object PlanSimulator {

    /** Amounts this small are floating-point dust, not stock or shortage. */
    private const val EPSILON = 1e-9

    /**
     * Simulates the plan. A meal's need in [buyOriginal] is never covered by a substitute: it
     * stays a shortfall, though the substitute that would cover it is still reported in
     * [PlanSimulation.covers].
     */
    fun simulate(kitchen: KitchenSnapshot, buyOriginal: Set<BuyOriginal> = emptySet()): PlanSimulation {
        val remaining = mutableMapOf<Long, Double>()
        val reservations = mutableListOf<Reservation>()
        val shortfalls = mutableListOf<Shortfall>()
        val frozenDraws = mutableListOf<FrozenDraw>()
        val covers = mutableListOf<SubstituteCover>()

        for (planned in kitchen.plannedCookMeals(from = kitchen.today)) {
            val meal = MealRun(kitchen, planned, remaining)
            val lines = neededLines(kitchen, planned)
            val taken = lines.map { meal.allocate(it.ingredientId, it.amount) }
            val substituted = BooleanArray(lines.size)
            for ((index, line) in lines.withIndex()) {
                val got = taken[index].sumOf { it.second }
                if (got >= line.amount * Matcher.SLIGHTLY_SHORT_FRACTION - EPSILON) continue
                val bought = BuyOriginal(planned.meal.id, line.ingredientId) in buyOriginal
                val substitute = meal.substitute(line, got, bought) ?: continue
                meal.cover(line, substitute, short = line.amount - got)
                if (bought) continue
                meal.release(taken[index])
                meal.reserveParts(substitute)
                substituted[index] = true
            }
            for ((index, line) in lines.withIndex()) {
                if (substituted[index]) continue
                meal.claims.need(line.ingredientId, line.amount, line.amount - taken[index].sumOf { it.second })
            }
            reservations += meal.claims.reservations(planned)
            shortfalls += meal.claims.shortfalls(planned.meal.id)
            frozenDraws += meal.claims.frozenDraws(planned.meal.id)
            covers += meal.covers()
        }

        return PlanSimulation(
            reservations = reservations,
            shortfalls = shortfalls,
            frozenDraws = frozenDraws,
            available = availableOn(kitchen, remaining, kitchen.today),
            covers = covers,
        )
    }

    /**
     * Unreserved stock by ingredient as it will stand on [date]: like
     * [PlanSimulation.available], but only batches still good on [date], so
     * nothing counts after its use-by. [simulation] must come from [kitchen].
     */
    fun availableOn(kitchen: KitchenSnapshot, simulation: PlanSimulation, date: LocalDate): Map<Long, Availability> {
        val reserved = simulation.reservations.groupBy({ it.batchId }, { it.amount }).mapValues { it.value.sum() }
        val remaining = kitchen.inventory
            .filter { it.id in reserved && it.amount != null }
            .associate { it.id to it.amount!! - reserved.getValue(it.id) }
        return availableOn(kitchen, remaining, date)
    }

    /** [amount] for the recipe's [servings], scaled to [portions]. */
    internal fun scaledAmount(amount: Double, servings: Int, portions: Int): Double =
        amount * portions / servings

    /** An allocatable line of a planned meal, at [amount] (base unit) for the meal's portions. */
    private class NeededLine(val scaled: ScaledLine, val amount: Double) {
        val ingredientId: Long get() = scaled.source.ingredient.id
    }

    /** The meal's allocatable lines in order. */
    private fun neededLines(kitchen: KitchenSnapshot, planned: PlannedMeal): List<NeededLine> =
        planned.dishes.flatMap { dish ->
            val recipe = dish.recipeId?.let { kitchen.recipe(it) } ?: return@flatMap emptyList()
            if (dish.role == DishRole.SEASONING && MadeAhead.batchFor(kitchen, recipe.id, planned.slot.date) != null) {
                return@flatMap emptyList()
            }
            val factor = planned.meal.portions.toDouble() / recipe.servings
            kitchen.linesOf(recipe.id).mapNotNull { line ->
                val amount = line.amount as? LineAmount.Base ?: return@mapNotNull null
                if (line.optional || line.ingredient.trackingMode == TrackingMode.LEVEL) return@mapNotNull null
                val scaled = scaledAmount(amount.amount, recipe.servings, planned.meal.portions)
                // The resolver's ratio is taken on the amount the simulator allocates.
                NeededLine(RecipeScaler.scaleLine(line, factor).copy(base = amount.copy(amount = scaled)), scaled)
            }
        }

    /** Exact batches of the ingredient still good on [date], in allocation order. */
    private fun eligibleBatches(kitchen: KitchenSnapshot, ingredientId: Long, date: LocalDate): List<InventoryItem> =
        kitchen.batchesOf(ingredientId)
            .filter { it.amount != null && goodOn(it, date) }
            .sortedWith(
                compareBy<InventoryItem>({ it.location == Location.FREEZER }, { it.useBy ?: LocalDate.MAX }, { it.id }),
            )

    private fun goodOn(batch: InventoryItem, date: LocalDate): Boolean = batch.useBy?.let { !it.isBefore(date) } ?: true

    private fun availableOn(kitchen: KitchenSnapshot, remaining: Map<Long, Double>, date: LocalDate): Map<Long, Availability> =
        kitchen.ingredients.sortedBy { it.id }.mapNotNull { ingredient ->
            val batches = kitchen.batchesOf(ingredient.id).filter { it.amount != null && goodOn(it, date) }
            if (batches.isEmpty()) return@mapNotNull null
            fun left(batch: InventoryItem) = (remaining[batch.id] ?: batch.amount!!).coerceAtLeast(0.0)
            ingredient.id to Availability(
                amount = batches.sumOf(::left),
                frozenAmount = batches.filter { it.location == Location.FREEZER }.sumOf(::left),
            )
        }.toMap()

    /**
     * One planned meal's turn: its draws on [remaining] (shared with every meal), the substitutes
     * covering its lines, and the per-ingredient pools those substitutes are found in.
     */
    private class MealRun(
        private val kitchen: KitchenSnapshot,
        private val planned: PlannedMeal,
        private val remaining: MutableMap<Long, Double>,
    ) {
        val claims = MealClaims()
        private val pools = mutableMapOf<Long, StockPool>()
        private val covers = linkedMapOf<Long, SubstituteCover>()
        private val date: LocalDate get() = planned.slot.date

        /** Takes up to [amount] of the ingredient from its batches in order; what each batch gave. */
        fun allocate(ingredientId: Long, amount: Double): List<Pair<InventoryItem, Double>> {
            val taken = mutableListOf<Pair<InventoryItem, Double>>()
            var left = amount
            for (batch in eligibleBatches(kitchen, ingredientId, date)) {
                if (left <= EPSILON) break
                val have = left(batch)
                if (have <= EPSILON) continue
                val take = minOf(have, left)
                remaining[batch.id] = have - take
                left -= take
                claims.reserve(batch, take)
                taken += batch to take
            }
            return taken
        }

        /** Gives back what [allocate] took. */
        fun release(taken: List<Pair<InventoryItem, Double>>) {
            for ((batch, amount) in taken) {
                remaining[batch.id] = left(batch) + amount
                claims.unreserve(batch, amount)
                pools[batch.ingredientId!!]?.release(split(batch, amount))
            }
        }

        /**
         * The substitute for [line], which got [got] of its own ingredient: the meal's saved
         * choice if it's in stock, else the earliest use-by. With [scratch], nothing is taken.
         */
        fun substitute(line: NeededLine, got: Double, scratch: Boolean): LineStatus.Substitute? {
            val original = if (got > EPSILON) {
                LineStatus.Short(have = got, needed = line.amount, baseUnit = line.scaled.source.ingredient.baseUnit)
            } else {
                LineStatus.Missing
            }
            val choice = kitchen.substitutionsOf(planned.meal.id)[line.scaled.source.line.id]
                ?.let { SubstituteChoice.Pick(it) } ?: SubstituteChoice.Auto
            val stock = if (scratch) {
                val copies = mutableMapOf<Long, StockPool>()
                ({ id: Long -> copies.getOrPut(id) { pool(id).let { StockPool(it.unfrozen, it.frozen) } } })
            } else {
                ::pool
            }
            return SubstituteResolver.resolve(kitchen, line.scaled, original, stock, choice)
        }

        /** Reserves the substitute's exact parts from their batches; its pools have already given them. */
        fun reserveParts(substitute: LineStatus.Substitute) {
            for (part in substitute.parts) {
                if (part.level != null || part.amount == null) continue
                allocate(part.ingredient.id, part.amount)
            }
        }

        /** Notes that [substitute] covers [line], which was [short]. */
        fun cover(line: NeededLine, substitute: LineStatus.Substitute, short: Double) {
            val ids = substitute.parts.map { it.ingredient.id }
            val before = covers[line.ingredientId]
            covers[line.ingredientId] = before?.copy(
                substituteIds = (before.substituteIds + ids).distinct(),
                shortfall = (before.shortfall ?: 0.0) + short,
            ) ?: SubstituteCover(
                mealId = planned.meal.id,
                ingredientId = line.ingredientId,
                substituteIds = ids.distinct(),
                substitutionId = substitute.option.substitution.id,
                shortfall = short,
            )
        }

        fun covers(): List<SubstituteCover> = covers.values.toList()

        /** The ingredient's stock left for this meal, split by whether it's frozen. */
        private fun pool(ingredientId: Long): StockPool = pools.getOrPut(ingredientId) {
            val batches = eligibleBatches(kitchen, ingredientId, date)
            StockPool(
                unfrozen = batches.filter { it.location != Location.FREEZER }.sumOf { left(it) },
                frozen = batches.filter { it.location == Location.FREEZER }.sumOf { left(it) },
            )
        }

        private fun left(batch: InventoryItem): Double = remaining.getOrPut(batch.id) { batch.amount!! }

        private fun split(batch: InventoryItem, amount: Double): StockPool.Taken =
            if (batch.location == Location.FREEZER) StockPool.Taken(0.0, amount) else StockPool.Taken(amount, 0.0)
    }

    /** One meal's draws and needs, merged per batch and per ingredient in first-seen order. */
    private class MealClaims {
        private val byBatch = linkedMapOf<Long, Pair<InventoryItem, Double>>()
        private val needed = linkedMapOf<Long, Double>()
        private val missing = linkedMapOf<Long, Double>()
        private val frozen = linkedMapOf<Long, Double>()

        fun reserve(batch: InventoryItem, amount: Double) {
            byBatch[batch.id] = batch to (byBatch[batch.id]?.second ?: 0.0) + amount
            if (batch.location == Location.FREEZER) {
                frozen.merge(batch.ingredientId!!, amount, Double::plus)
            }
        }

        fun unreserve(batch: InventoryItem, amount: Double) {
            val (_, had) = byBatch.getValue(batch.id)
            if (had - amount <= EPSILON) byBatch.remove(batch.id) else byBatch[batch.id] = batch to had - amount
            if (batch.location == Location.FREEZER) {
                val ingredientId = batch.ingredientId!!
                val drawn = frozen.getValue(ingredientId) - amount
                if (drawn <= EPSILON) frozen.remove(ingredientId) else frozen[ingredientId] = drawn
            }
        }

        fun need(ingredientId: Long, amount: Double, short: Double) {
            needed.merge(ingredientId, amount, Double::plus)
            missing.merge(ingredientId, short.coerceAtLeast(0.0), Double::plus)
        }

        fun reservations(planned: PlannedMeal): List<Reservation> = byBatch.values.map { (batch, amount) ->
            Reservation(
                batchId = batch.id,
                ingredientId = batch.ingredientId!!,
                mealId = planned.meal.id,
                date = planned.slot.date,
                mealType = planned.slot.mealType,
                amount = amount,
            )
        }

        fun shortfalls(mealId: Long): List<Shortfall> = missing.filterValues { it > EPSILON }.map { (id, short) ->
            Shortfall(mealId = mealId, ingredientId = id, needed = needed.getValue(id), missing = short)
        }

        fun frozenDraws(mealId: Long): List<FrozenDraw> =
            frozen.map { (id, amount) -> FrozenDraw(mealId = mealId, ingredientId = id, amount = amount) }
    }
}
