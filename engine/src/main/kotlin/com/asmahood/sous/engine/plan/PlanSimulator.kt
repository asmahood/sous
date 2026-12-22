package com.asmahood.sous.engine.plan

import com.asmahood.sous.engine.grocery.BuyOriginal
import com.asmahood.sous.engine.grocery.SubstituteCover
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.MadeAhead
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.match.StockPool
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.scaling.RecipeScaler
import com.asmahood.sous.engine.scaling.ScaledLine
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.snapshot.PlannedMeal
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
 * prepared items are not ingredient stock. A required "to taste" or
 * unconverted line with no stock in reach (none left still good on the meal's
 * date, nor taken by the meal's later lines, as the matcher takes stock in line
 * order), or a required staple that's OUT, counts as missing as in the matcher
 * (#251) and is covered by a substitute in the same pass, in line order: its
 * exact parts only need to be present, and only an exact part with an amount
 * (a staple line's, scaled) is reserved. Its cover has no shortfall of its
 * own. Since a presence-only part isn't reserved, the cover is dropped if the
 * whole plan leaves none of it (unreserved today or reserved by the meal).
 *
 * A planned rub or marinade (a SEASONING dish) is scaled to the meal's
 * portions like any dish, unless it has a made-ahead batch still good on the
 * meal's date ([MadeAhead], #14 AC6): then the batch stands in for it, and its
 * lines are neither allocated nor short. Prepared items are level-tracked, so
 * the batch itself isn't reserved; a batch in the freezer is reported in
 * [PlanSimulation.frozenMadeAhead], to thaw first (#253).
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
        val covers = mutableListOf<MealCover>()
        val frozenMadeAhead = mutableListOf<FrozenMadeAhead>()

        for (planned in kitchen.plannedCookMeals(from = kitchen.today)) {
            frozenMadeAhead += frozenMadeAheadOf(kitchen, planned)
            val meal = MealRun(kitchen, planned, remaining)
            val lines = neededLines(kitchen, planned)
            val taken = lines.map { line -> line.amount?.let { meal.allocate(line.ingredientId, it) }.orEmpty() }
            // As in the matcher, every required line takes its stock before any substitute is found.
            val got = taken.map { list -> list.sumOf { it.second } }
            val missing = lines.mapIndexed { index, line ->
                // In the matcher, the meal's later lines haven't taken their stock yet.
                val later = (index + 1 until lines.size).filter { lines[it].ingredientId == line.ingredientId }.sumOf { got[it] }
                meal.isMissing(line, got[index], later)
            }
            val substituted = BooleanArray(lines.size)
            for ((index, line) in lines.withIndex()) {
                if (!missing[index]) continue
                val bought = BuyOriginal(planned.meal.id, line.ingredientId) in buyOriginal
                val substitute = meal.substitute(line, got[index], bought) ?: continue
                meal.cover(line, substitute, short = line.amount?.let { it - got[index] })
                if (bought) continue
                meal.release(taken[index])
                meal.reserveParts(substitute)
                substituted[index] = true
            }
            for ((index, line) in lines.withIndex()) {
                val amount = line.amount ?: continue
                if (substituted[index]) continue
                meal.claims.need(line.ingredientId, amount, amount - taken[index].sumOf { it.second })
            }
            reservations += meal.claims.reservations(planned)
            shortfalls += meal.claims.shortfalls(planned.meal.id)
            frozenDraws += meal.claims.frozenDraws(planned.meal.id)
            covers += meal.covers()
        }

        val available = availableOn(kitchen, remaining, kitchen.today)
        return PlanSimulation(
            reservations = reservations,
            shortfalls = shortfalls,
            frozenDraws = frozenDraws,
            available = available,
            covers = stillPresent(covers, reservations, available),
            frozenMadeAhead = frozenMadeAhead,
        )
    }

    /** The made-ahead batches standing in for the meal's seasonings that are in the freezer. */
    private fun frozenMadeAheadOf(kitchen: KitchenSnapshot, planned: PlannedMeal): List<FrozenMadeAhead> =
        planned.dishes.mapNotNull { dish ->
            val recipeId = dish.recipeId?.takeIf { dish.role == DishRole.SEASONING } ?: return@mapNotNull null
            val batch = MadeAhead.batchFor(kitchen, recipeId, planned.slot.date) ?: return@mapNotNull null
            if (batch.location != Location.FREEZER) return@mapNotNull null
            FrozenMadeAhead(mealId = planned.meal.id, batchId = batch.id, recipeId = recipeId)
        }

    /**
     * The covers whose presence-only parts (exact parts of a line without an amount, which
     * reserve nothing) still have stock once the whole plan has taken its share: unreserved
     * stock today, or what the meal itself reserved. A later meal can take all of such a part;
     * then, as in the matcher, it no longer stands in.
     */
    private fun stillPresent(
        covers: List<MealCover>,
        reservations: List<Reservation>,
        available: Map<Long, Availability>,
    ): List<SubstituteCover> {
        val own = reservations.groupBy({ it.mealId to it.ingredientId }, { it.amount }).mapValues { it.value.sum() }
        return covers.filter { (cover, presenceOnly) ->
            presenceOnly.all { id ->
                (available[id]?.amount ?: 0.0) + (own[cover.mealId to id] ?: 0.0) > EPSILON
            }
        }.map { it.cover }
    }

    /** A meal's [cover], and the substitute parts it only checked for presence. */
    private data class MealCover(val cover: SubstituteCover, val presenceOnly: Set<Long>)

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

    /**
     * A required line of a planned meal. An exact line has its [amount] (base unit) for the meal's
     * portions and is allocated; a "to taste" or unconverted line ([LineKind.PRESENCE]) or a
     * level-tracked staple ([LineKind.STAPLE]) has none and is only checked.
     */
    private class NeededLine(val scaled: ScaledLine, val kind: LineKind, val amount: Double?) {
        val ingredientId: Long get() = scaled.source.ingredient.id
    }

    private enum class LineKind { EXACT, PRESENCE, STAPLE }

    /** The meal's required lines in order. */
    private fun neededLines(kitchen: KitchenSnapshot, planned: PlannedMeal): List<NeededLine> =
        planned.dishes.flatMap { dish ->
            val recipe = dish.recipeId?.let { kitchen.recipe(it) } ?: return@flatMap emptyList()
            if (dish.role == DishRole.SEASONING && MadeAhead.batchFor(kitchen, recipe.id, planned.slot.date) != null) {
                return@flatMap emptyList()
            }
            val factor = planned.meal.portions.toDouble() / recipe.servings
            kitchen.linesOf(recipe.id).mapNotNull { line ->
                if (line.optional || line.ingredient.alwaysOnHand) return@mapNotNull null
                val amount = line.amount as? LineAmount.Base
                when {
                    amount == null -> {
                        val kind = if (line.ingredient.trackingMode == TrackingMode.LEVEL) LineKind.STAPLE else LineKind.PRESENCE
                        NeededLine(RecipeScaler.scaleLine(line, factor), kind, amount = null)
                    }
                    else -> {
                        val scaled = scaledAmount(amount.amount, recipe.servings, planned.meal.portions)
                        // The resolver's ratio is taken on the amount the simulator allocates (unrounded).
                        val base = RecipeScaler.scaleLine(line, factor).copy(base = amount.copy(amount = scaled))
                        if (line.ingredient.trackingMode == TrackingMode.LEVEL) {
                            NeededLine(base, LineKind.STAPLE, amount = null)
                        } else {
                            NeededLine(base, LineKind.EXACT, scaled)
                        }
                    }
                }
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
        private val presenceParts = mutableMapOf<Long, MutableSet<Long>>()
        private val reservedParts = mutableMapOf<Long, MutableSet<Long>>()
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
         * Whether [line], which got [got] of its own ingredient, counts as missing as in the
         * matcher: an exact line that got less than [Matcher.SLIGHTLY_SHORT_FRACTION] of its
         * amount, a "to taste" or unconverted line with no stock in reach (none left still good on
         * the meal's date, nor [later] the meal's later lines of its ingredient took), a staple
         * that's OUT.
         */
        fun isMissing(line: NeededLine, got: Double, later: Double): Boolean = when (line.kind) {
            LineKind.EXACT -> got < line.amount!! * Matcher.SLIGHTLY_SHORT_FRACTION - EPSILON
            LineKind.PRESENCE -> pool(line.ingredientId).total + later <= EPSILON
            LineKind.STAPLE -> Matcher.stapleLevel(kitchen, line.scaled.source.ingredient) == Level.OUT
        }

        /**
         * The substitute for [line], which got [got] of its own ingredient: the meal's saved
         * choice if it's in stock, else the earliest use-by; none if the meal saved "use the
         * original". With [scratch], nothing is taken.
         */
        fun substitute(line: NeededLine, got: Double, scratch: Boolean): LineStatus.Substitute? {
            val ingredient = line.scaled.source.ingredient
            val original = when {
                line.kind == LineKind.STAPLE -> LineStatus.Staple(Level.OUT)
                got > EPSILON -> LineStatus.Short(have = got, needed = line.amount!!, baseUnit = ingredient.baseUnit)
                else -> LineStatus.Missing
            }
            val choice = kitchen.substituteChoiceOf(planned.meal.id, line.scaled.source.line.id)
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
                if (!part.tracked || part.amount == null) continue
                allocate(part.ingredient.id, part.amount)
            }
        }

        /** Notes that [substitute] covers [line], which was [short] (null: a line without an amount). */
        fun cover(line: NeededLine, substitute: LineStatus.Substitute, short: Double?) {
            val ids = substitute.parts.map { it.ingredient.id }
            val exact = substitute.parts.filter { it.tracked }
            val (checked, reserved) = exact.partition { it.amount == null }
            presenceParts.getOrPut(line.ingredientId) { mutableSetOf() } += checked.map { it.ingredient.id }
            reservedParts.getOrPut(line.ingredientId) { mutableSetOf() } += reserved.map { it.ingredient.id }
            val before = covers[line.ingredientId]
            covers[line.ingredientId] = before?.copy(
                substituteIds = (before.substituteIds + ids).distinct(),
                shortfall = if (short == null) before.shortfall else (before.shortfall ?: 0.0) + short,
            ) ?: SubstituteCover(
                mealId = planned.meal.id,
                ingredientId = line.ingredientId,
                substituteIds = ids.distinct(),
                substitutionId = substitute.option.substitution.id,
                shortfall = short,
            )
        }

        fun covers(): List<MealCover> = covers.map { (ingredientId, cover) ->
            MealCover(cover, presenceParts.getValue(ingredientId) - reservedParts.getValue(ingredientId))
        }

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
