package com.asmahood.sous.engine.match

import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.plan.Availability
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.scaling.RecipeScaler
import com.asmahood.sous.engine.scaling.ScaledLine
import com.asmahood.sous.engine.scaling.ScaledRecipe
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.LineAmount
import com.asmahood.sous.engine.substitution.SubstituteChoice
import com.asmahood.sous.engine.substitution.SubstituteResolver
import java.time.Duration

/**
 * Matches a recipe at some portions against what's available now (#8 AC1-AC3,
 * #29): a status per line, a bucket, and the caveats for cooking it tonight.
 *
 * Line statuses:
 * - A level-tracked staple shows its best unexpired level (none: OUT),
 *   whatever the line's amount. It counts as missing only when OUT.
 * - A "to taste" or unconverted line is checked for presence only: any
 *   unreserved stock is [LineStatus.Present], none is [LineStatus.Missing].
 * - An exact line compares its scaled amount (rounded counts included) with
 *   the unreserved stock from [PlanSimulation.availableNow]: enough is
 *   [LineStatus.InStock], at least [SLIGHTLY_SHORT_FRACTION] of it is
 *   [LineStatus.SlightlyShort], less is [LineStatus.Short], none is
 *   [LineStatus.Missing].
 *
 * Lines of the same ingredient share its stock, unfrozen first: required lines
 * in recipe order, then optional ones, so an optional line never takes stock a
 * required one (or its substitute) needs. A line that has to draw on frozen
 * stock needs thawing.
 *
 * The bucket counts the distinct ingredients of required lines that are
 * Missing, Short or a staple that's OUT. Slightly short isn't missing.
 *
 * A required or optional line that counts as missing in itself (Missing,
 * Short, a staple that's OUT) can be covered by an in-stock substitute
 * ([SubstituteResolver], #30): it becomes [LineStatus.Substitute] and no
 * longer counts as missing. Required lines are settled first: they all take
 * their own ingredient's stock, then get their substitutes in the same line
 * order, from the same pools; only then do optional lines take stock and get
 * theirs (#255). So a substitute never takes stock a required line uses
 * directly, and a required line's substitute comes before an optional line,
 * as in the plan simulation, which never allocates optional lines: both pick
 * the same substitute. A short line that's substituted gives back the stock of
 * its own ingredient it had taken, before optional lines take theirs. A
 * line uses the substitute chosen for it, else the planned meal's saved
 * choice, else the one with the earliest use-by; choosing null keeps the
 * original. Hidden substitutions are never used.
 *
 * With a rub, marinade, glaze or dressing (#14 AC5, #364), its lines, scaled
 * to the base's portions, are matched with the base's as one recipe: tagged
 * [MatchedDish.SEASONING] with their [LineMatch.seasoningId], listed after the base's, sharing the same pools
 * (required lines of both dishes before optional ones), with substitutes, and
 * counted in the same missing list and bucket. If the seasoning has a
 * made-ahead batch in date today ([MadeAhead], #14 AC6), every line of that
 * seasoning is [LineStatus.MadeAhead] instead: its ingredients aren't checked and take
 * no stock. A paired marinade whose main's minimum marinating time (#387) is
 * longer than what's left until dinner is a [TonightCaveat.MarinadeWontFit].
 *
 * Matched for a planned meal (`forMealId`, the recipe opened from its slot),
 * what that meal has reserved counts as available too, and lines don't list
 * the meal's own reservations (#40 note). That includes the substitute stock
 * the plan simulation reserved to cover its lines, so the meal finds its
 * substitutes again. A meal with nothing reserved (not planned, already
 * cooked, unknown) matches as without it.
 */
object Matcher {

    /** A line with at least this share of what it needs is slightly short, not short. */
    const val SLIGHTLY_SHORT_FRACTION = 0.8

    /** At most this many missing ingredients is [Bucket.ALMOST]. */
    const val ALMOST_MAX_MISSING = 3

    /** Amounts this small are floating-point dust, as in the plan simulator. */
    private const val EPSILON = 1e-9

    private const val MINUTES_PER_HOUR = 60.0

    /**
     * The snapshot's recipe [recipeId] at [portions], for planned meal [forMealId] if set, with the
     * substitutes [chosen] per recipe line id, and with rub or marinade [seasoningId] scaled to the
     * same portions if set; null if there is no such recipe. An unknown [seasoningId] matches the
     * recipe alone.
     */
    fun match(
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation,
        recipeId: Long,
        portions: Int,
        forMealId: Long? = null,
        chosen: Map<Long, Long?> = emptyMap(),
        seasoningId: Long? = null,
    ): RecipeMatch? =
        RecipeScaler.scale(kitchen, recipeId, portions)?.let { base ->
            val seasoning = seasoningId?.let { RecipeScaler.scaleSeasoning(kitchen, it, base) }
            match(kitchen, simulation, base, forMealId, chosen, seasoning)
        }

    /**
     * [recipe], already scaled, against the unreserved stock in [simulation], plus what planned
     * meal [forMealId] has reserved if set. [chosen] maps a recipe line's id
     * ([com.asmahood.sous.engine.model.RecipeIngredient.id], not its ingredient's id) to the
     * substitution to use for that line, or to null to use the original; a line not in it uses
     * [forMealId]'s saved choice, else the best substitute in stock. [seasoning], the base's rub,
     * marinade, glaze or dressing already scaled to the recipe's portions, is matched with it, and
     * so is each of [sideSeasonings] (a whole meal's sides', #364), after it.
     */
    fun match(
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation,
        recipe: ScaledRecipe,
        forMealId: Long? = null,
        chosen: Map<Long, Long?> = emptyMap(),
        seasoning: ScaledRecipe? = null,
        sideSeasonings: List<ScaledRecipe> = emptyList(),
    ): RecipeMatch {
        val pools = mutableMapOf<Long, StockPool>()
        val reservations = reservationsByIngredient(simulation, exceptMealId = forMealId)
        val own = forMealId?.let { ownReservations(kitchen, simulation, it) }.orEmpty()
        val pool = { ingredientId: Long ->
            pools.getOrPut(ingredientId) { StockPool.of(simulation, ingredientId, own[ingredientId]) }
        }
        val seasonings = listOfNotNull(seasoning) + sideSeasonings
        val entries = recipe.lines.map { Entry(it, MatchedDish.BASE, null) } +
            seasonings.flatMap { s -> s.lines.map { Entry(it, MatchedDish.SEASONING, s.recipe.id) } }
        val madeAheads = seasonings.map { it.recipe.id }.distinct()
            .mapNotNull { id -> MadeAhead.batchFor(kitchen, id, kitchen.today)?.let { id to it } }
            .toMap()
        val matched = arrayOfNulls<LineMatch>(entries.size)
        val taken = arrayOfNulls<StockPool.Taken>(entries.size)
        val choices = forMealId?.let { kitchen.substitutionsOf(it) }.orEmpty() + chosen
        // Required lines take their stock and get their substitutes before optional lines take any,
        // as in the plan simulation, which never allocates optional lines.
        val (optional, required) = entries.indices.partition { entries[it].line.source.optional }
        for (group in listOf(required, optional)) {
            for (index in group) {
                val (line, dish, seasoningId) = entries[index]
                val madeAhead = seasoningId?.let { madeAheads[it] }
                if (madeAhead != null) {
                    matched[index] = madeAheadLine(line, madeAhead, seasoningId)
                    taken[index] = StockPool.Taken.NOTHING
                    continue
                }
                val ingredient = line.source.ingredient
                val (match, took) = matchLine(kitchen, line, pool(ingredient.id), reservations[ingredient.id].orEmpty())
                matched[index] = match.copy(dish = dish, seasoningId = seasoningId)
                taken[index] = took
            }
            for (index in group) {
                val match = matched[index]!!
                if (!match.status.countsAsMissing) continue
                val lineId = match.line.source.line.id
                val choice = if (lineId !in choices) {
                    SubstituteChoice.Auto
                } else {
                    choices[lineId]?.let { SubstituteChoice.Pick(it) } ?: SubstituteChoice.Original
                }
                val substitute = SubstituteResolver.resolve(kitchen, match.line, match.status, pool, choice) ?: continue
                pool(match.ingredient.id).release(taken[index]!!)
                matched[index] = match.copy(status = substitute, needsThaw = substitute.parts.any { it.needsThaw })
            }
        }
        val lines = matched.map { it!! }
        val missing = lines.filter { it.countsAsMissing }.map { it.ingredient }.distinctBy { it.id }
        return RecipeMatch(
            recipe = recipe,
            lines = lines,
            missing = missing,
            bucket = bucketOf(missing.size),
            caveats = caveats(kitchen, lines, recipe.recipe, seasoning, seasonings, madeAheads),
            seasoning = seasoning,
            madeAhead = seasoning?.let { madeAheads[it.recipe.id] },
            seasonings = seasonings,
            madeAheads = madeAheads,
        )
    }

    /** One line to match: from the base, or from seasoning [seasoningId]. */
    private data class Entry(val line: ScaledLine, val dish: MatchedDish, val seasoningId: Long?)

    /** The bucket for [missingCount] missing ingredients. */
    fun bucketOf(missingCount: Int): Bucket {
        require(missingCount >= 0) { "missingCount must not be negative, was $missingCount" }
        return when {
            missingCount == 0 -> Bucket.READY
            missingCount <= ALMOST_MAX_MISSING -> Bucket.ALMOST
            else -> Bucket.NEEDS_SHOPPING
        }
    }

    private fun matchLine(
        kitchen: KitchenSnapshot,
        line: ScaledLine,
        pool: StockPool,
        reserved: List<LineReservation>,
    ): Pair<LineMatch, StockPool.Taken> {
        val ingredient = line.source.ingredient
        var needsThaw = false
        var taken = StockPool.Taken.NOTHING
        val status = when {
            ingredient.alwaysOnHand -> LineStatus.AlwaysOnHand
            ingredient.trackingMode == TrackingMode.LEVEL -> LineStatus.Staple(stapleLevel(kitchen, ingredient))
            else -> when (val amount = line.base) {
                is LineAmount.Base -> {
                    val have = pool.total
                    taken = pool.take(amount.amount)
                    needsThaw = taken.frozen > EPSILON
                    exactStatus(have, amount)
                }
                LineAmount.ToTaste, is LineAmount.Unconverted -> presence(pool, amount).also {
                    needsThaw = it is LineStatus.Present && pool.unfrozen <= EPSILON
                }
            }
        }
        val match = LineMatch(
            line = line,
            status = status,
            optional = line.source.optional,
            needsThaw = needsThaw,
            reserved = if (ingredient.trackingMode == TrackingMode.EXACT) reserved else emptyList(),
        )
        return match to taken
    }

    private fun madeAheadLine(line: ScaledLine, batch: InventoryItem, seasoningId: Long): LineMatch = LineMatch(
        line = line,
        status = LineStatus.MadeAhead(batch, batch.level!!),
        optional = line.source.optional,
        needsThaw = false,
        reserved = emptyList(),
        dish = MatchedDish.SEASONING,
        seasoningId = seasoningId,
    )

    private fun exactStatus(have: Double, amount: LineAmount.Base): LineStatus {
        val needed = amount.amount
        return when {
            have >= needed - EPSILON -> LineStatus.InStock(have, needed, amount.baseUnit)
            have >= needed * SLIGHTLY_SHORT_FRACTION - EPSILON -> LineStatus.SlightlyShort(have, needed, amount.baseUnit)
            have > EPSILON -> LineStatus.Short(have, needed, amount.baseUnit)
            else -> LineStatus.Missing
        }
    }

    private fun presence(pool: StockPool, amount: LineAmount): LineStatus {
        if (pool.total <= EPSILON) return LineStatus.Missing
        val reason = if (amount is LineAmount.ToTaste) PresenceCheck.TO_TASTE else PresenceCheck.UNCONVERTED
        return LineStatus.Present(reason)
    }

    /** The best level among the staple's unexpired level batches; OUT if there are none. */
    internal fun stapleLevel(kitchen: KitchenSnapshot, ingredient: Ingredient): Level =
        kitchen.batchesOf(ingredient.id)
            .filter { batch -> batch.level != null && batch.useBy?.isBefore(kitchen.today) != true }
            .minOfOrNull { it.level!! } ?: Level.OUT

    /** Each ingredient's reservations but [exceptMealId]'s, merged per planned meal, in cooking order. */
    private fun reservationsByIngredient(simulation: PlanSimulation, exceptMealId: Long?): Map<Long, List<LineReservation>> =
        simulation.reservations.filter { it.mealId != exceptMealId }.groupBy { it.ingredientId }.mapValues { (_, list) ->
            list.groupBy { it.mealId }.map { (mealId, perMeal) ->
                val first = perMeal.first()
                LineReservation(mealId, first.date, first.mealType, perMeal.sumOf { it.amount })
            }
        }

    /** What planned meal [mealId] has reserved, by ingredient, split by whether the batch is frozen. */
    private fun ownReservations(kitchen: KitchenSnapshot, simulation: PlanSimulation, mealId: Long): Map<Long, Availability> =
        simulation.reservationsFor(mealId).groupBy { it.ingredientId }.mapValues { (ingredientId, list) ->
            val frozenBatches = kitchen.batchesOf(ingredientId).filter { it.location == Location.FREEZER }.map { it.id }.toSet()
            Availability(
                amount = list.sumOf { it.amount },
                frozenAmount = list.filter { it.batchId in frozenBatches }.sumOf { it.amount },
            )
        }

    private fun caveats(
        kitchen: KitchenSnapshot,
        lines: List<LineMatch>,
        base: Recipe,
        seasoning: ScaledRecipe?,
        seasonings: List<ScaledRecipe>,
        madeAheads: Map<Long, InventoryItem>,
    ): List<TonightCaveat> {
        val caveats = mutableListOf<TonightCaveat>()
        val thaw = lines.filter { it.needsThaw }
            .flatMap { line ->
                when (val status = line.status) {
                    is LineStatus.Substitute -> status.parts.filter { it.needsThaw }.map { it.ingredient }
                    else -> listOf(line.ingredient)
                }
            }
            .distinctBy { it.id }
        val frozenBatches = seasonings.mapNotNull { madeAheads[it.recipe.id] }.distinctBy { it.id }
            .filter { it.location == Location.FREEZER }
        if (thaw.isNotEmpty() || frozenBatches.isNotEmpty()) {
            caveats += TonightCaveat.Thaw(thaw, frozenBatches.firstOrNull(), frozenBatches)
        }
        seasoning?.let { marinadeCaveat(kitchen, base, it) }?.let { caveats += it }
        return caveats
    }

    /**
     * The minimum marinating time of [base], the main sitting in its paired marinade (#387), against
     * the time left to dinner. A made-ahead batch doesn't help: the main still has to sit in it. A
     * main with no time set has no caveat.
     */
    private fun marinadeCaveat(kitchen: KitchenSnapshot, base: Recipe, seasoning: ScaledRecipe): TonightCaveat? {
        val minHours = base.marinateMinHours?.takeIf { it.isFinite() && it >= 0 }
        if (seasoning.recipe.type != RecipeType.MARINADE || minHours == null) return null
        val hoursLeft = hoursUntilDinner(kitchen)
        return if (minHours > hoursLeft + EPSILON) TonightCaveat.MarinadeWontFit(minHours, hoursLeft) else null
    }

    /** Hours from now to today's dinner time; 0 once it has passed. */
    internal fun hoursUntilDinner(kitchen: KitchenSnapshot): Double =
        (Duration.between(kitchen.currentTime, kitchen.settings.dinnerTime).toMinutes() / MINUTES_PER_HOUR)
            .coerceAtLeast(0.0)
}
