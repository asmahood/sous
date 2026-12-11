package com.asmahood.sous.engine.score

import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.nutrition.BadgeKind
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.engine.shelflife.daysBetween
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.LineAmount
import java.time.LocalDate

/**
 * Scores a matched recipe for one slot by rules (#31 AC1-AC8). Every weight is
 * in [ScoringWeights]. Scores are only meaningful within a bucket: [rank]
 * orders by bucket first.
 *
 * The factors, for the slot on `date`:
 * - Use soon: the recipe's lines draw on each ingredient's unreserved,
 *   unexpired stock: unfrozen first, then soonest use-by, then id; required
 *   lines before optional ones. Each use-soon batch drawn on scores
 *   [ScoringWeights.useSoonPerBatch] × the share of its unreserved amount used,
 *   more when due today or tomorrow. Lines whose amount can't be compared
 *   ("to taste", unconverted units, level-tracked staples) credit each of the
 *   ingredient's use-soon batches with [ScoringWeights.unknownShare].
 * - Missing: per distinct missing ingredient (as the bucket counts them).
 *   Slightly short: per required line.
 * - Recency: from the last cook, fading over [ScoringWeights.recentDays];
 *   never cooked and not cooked lately are small boosts.
 * - Variety: other meals sharing a cuisine or the main protein, cooked in the
 *   last few days or planned this week. The slot being scored isn't counted.
 * - Time over the day's limit, batch-friendliness, the latest rating.
 * - Thaw and marinade caveats, for today only.
 * - Nutrition: each of the recipe's own badges (no rub or marinade, so a
 *   card's rank doesn't move with the pick) whose nutrient the user favours
 *   (High in) or goes easy on (caution). Badges come from counted lines
 *   only, so a nutrient that wasn't counted never costs points. With no
 *   preferences nothing applies and the score is as before (#69 AC5, AC6).
 *
 * Nothing is random and nothing reads the clock: the same snapshot gives the
 * same scores.
 */
object Scorer {

    private const val EPSILON = 1e-9

    /** [match], for the [mealType] slot on [date]. */
    fun score(
        match: RecipeMatch,
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation,
        date: LocalDate,
        mealType: MealType,
        weights: ScoringWeights = ScoringWeights.DEFAULT,
    ): Score {
        val recipe = match.recipe.recipe
        val useSoon = useSoon(match, kitchen, simulation, weights)
        val points = linkedMapOf<ScoreFactor, Double>()
        points[ScoreFactor.USE_SOON] = useSoon.sumOf { it.points }
        points[ScoreFactor.MISSING] = match.missingCount * weights.perMissing
        points[ScoreFactor.SLIGHTLY_SHORT] =
            match.lines.count { !it.optional && it.status is LineStatus.SlightlyShort } * weights.perSlightlyShort
        points += history(kitchen, recipe, date, weights)
        points += variety(kitchen, recipe, date, mealType, weights)
        points[ScoreFactor.OVER_TIME] = overTime(kitchen, recipe, date, weights)
        points[ScoreFactor.BATCH_FRIENDLY] = batchFriendly(kitchen, recipe, date, mealType, weights)
        if (date == kitchen.today) {
            points[ScoreFactor.THAW] = if (match.caveats.any { it is TonightCaveat.Thaw }) weights.thaw else 0.0
            points[ScoreFactor.MARINADE] =
                if (match.caveats.any { it is TonightCaveat.MarinadeWontFit }) weights.marinadeWontFit else 0.0
        }
        val nutrition = nutrition(kitchen, recipe, weights)
        points[ScoreFactor.NUTRITION_FAVOUR] = nutrition.filter { it.badge.kind == BadgeKind.HIGH_IN }.sumOf { it.points }
        points[ScoreFactor.NUTRITION_GO_EASY] = nutrition.filter { it.badge.kind == BadgeKind.CAUTION }.sumOf { it.points }
        val breakdown = ScoreFactor.entries.mapNotNull { factor ->
            points[factor]?.takeIf { it != 0.0 }?.let { FactorScore(factor, it) }
        }
        return Score(total = breakdown.sumOf { it.points }, breakdown = breakdown, useSoon = useSoon, nutrition = nutrition)
    }

    /** Each of [matches] scored for the same slot, ranked with [rank]. */
    fun scoreAll(
        matches: List<RecipeMatch>,
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation,
        date: LocalDate,
        mealType: MealType,
        weights: ScoringWeights = ScoringWeights.DEFAULT,
    ): List<ScoredRecipe> =
        rank(matches.map { ScoredRecipe(it, score(it, kitchen, simulation, date, mealType, weights)) })

    /**
     * [scored] in order (#31 AC8): by bucket (Ready, Almost, Needs shopping),
     * then higher total first, then recipe name ignoring case, then name, then
     * recipe id. Fully deterministic, whatever the input order.
     */
    fun rank(scored: List<ScoredRecipe>): List<ScoredRecipe> = scored.sortedWith(RANKING)

    private val RANKING: Comparator<ScoredRecipe> =
        compareBy<ScoredRecipe> { it.match.bucket.ordinal }
            .thenByDescending { it.score.total }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.match.recipe.recipe.name }
            .thenBy { it.match.recipe.recipe.name }
            .thenBy { it.match.recipe.recipe.id }

    // ---- Use soon ----

    private fun useSoon(
        match: RecipeMatch,
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation,
        weights: ScoringWeights,
    ): List<UseSoonUse> {
        val shares = mutableMapOf<Long, Double>()
        val pools = mutableMapOf<Long, List<Draw>>()
        for (line in match.lines.sortedBy { it.optional }) {
            val ingredient = line.ingredient
            val amount = line.line.base
            if (ingredient.trackingMode == TrackingMode.LEVEL) {
                kitchen.batchesOf(ingredient.id)
                    .filter { it.level != null && it.level != Level.OUT && !expired(kitchen, it) }
                    .forEach { shares.merge(it.id, weights.unknownShare, ::maxOf) }
                continue
            }
            val pool = pools.getOrPut(ingredient.id) { pool(kitchen, simulation, ingredient.id) }
            when (amount) {
                is LineAmount.Base -> {
                    var needed = amount.amount
                    for (draw in pool) {
                        if (needed <= EPSILON) break
                        val taken = minOf(draw.left, needed)
                        if (taken <= EPSILON) continue
                        draw.left -= taken
                        needed -= taken
                        shares.merge(draw.batch.id, taken / draw.unreserved, Double::plus)
                    }
                }
                LineAmount.ToTaste, is LineAmount.Unconverted ->
                    pool.forEach { shares.merge(it.batch.id, weights.unknownShare, ::maxOf) }
            }
        }
        val batches = kitchen.inventory.filter { it.id in shares }
        return batches
            .filter { kitchen.useByStatus(it) == UseByStatus.USE_SOON }
            .sortedBy { it.id }
            .map { batch ->
                val useBy = batch.useBy!!
                val share = shares.getValue(batch.id).coerceAtMost(1.0)
                val dueSoon = daysBetween(kitchen.today, useBy) <= weights.useSoonDueSoonDays
                val multiplier = if (dueSoon) weights.useSoonDueSoonMultiplier else 1.0
                UseSoonUse(
                    batchId = batch.id,
                    ingredientId = batch.ingredientId!!,
                    useBy = useBy,
                    share = share,
                    dueSoon = dueSoon,
                    points = weights.useSoonPerBatch * share * multiplier,
                )
            }
    }

    /** A batch's unreserved stock, and what's [left] of it for this recipe. */
    private class Draw(val batch: InventoryItem, val unreserved: Double) {
        var left: Double = unreserved
    }

    /** The ingredient's unexpired exact batches with unreserved stock, in drawing order. */
    private fun pool(kitchen: KitchenSnapshot, simulation: PlanSimulation, ingredientId: Long): List<Draw> =
        kitchen.batchesOf(ingredientId)
            .filter { it.amount != null && !expired(kitchen, it) }
            .sortedWith(
                compareBy<InventoryItem> { it.location == Location.FREEZER }
                    .thenBy(nullsLast()) { it.useBy }
                    .thenBy { it.id },
            )
            .map { Draw(it, it.amount!! - simulation.reservationsOf(it.id).sumOf { r -> r.amount }) }
            .filter { it.unreserved > EPSILON }

    private fun expired(kitchen: KitchenSnapshot, batch: InventoryItem): Boolean =
        batch.useBy?.isBefore(kitchen.today) == true

    // ---- History ----

    private fun history(
        kitchen: KitchenSnapshot,
        recipe: Recipe,
        date: LocalDate,
        weights: ScoringWeights,
    ): Map<ScoreFactor, Double> {
        val history = kitchen.historyOf(recipe.id)
        val rating = when (history.latestRating) {
            Rating.UP -> weights.ratingUp
            Rating.MEH -> weights.ratingMeh
            Rating.DOWN -> weights.ratingDown
            null -> 0.0
        }
        val last = history.lastCookedOn
            ?: return mapOf(ScoreFactor.NEVER_COOKED to weights.neverCooked, ScoreFactor.RATING to rating)
        val daysSince = daysBetween(last, date).coerceAtLeast(0)
        val recent = if (daysSince < weights.recentDays) {
            weights.recentlyCooked * (1 - daysSince.toDouble() / weights.recentDays)
        } else {
            0.0
        }
        val lately = if (daysSince >= weights.notCookedLatelyDays) weights.notCookedLately else 0.0
        return mapOf(
            ScoreFactor.RECENTLY_COOKED to recent,
            ScoreFactor.NOT_COOKED_LATELY to lately,
            ScoreFactor.RATING to rating,
        )
    }

    // ---- Variety ----

    private fun variety(
        kitchen: KitchenSnapshot,
        recipe: Recipe,
        date: LocalDate,
        mealType: MealType,
        weights: ScoringWeights,
    ): Map<ScoreFactor, Double> {
        val cuisines = kitchen.cuisinesOf(recipe.id)
        val protein = recipe.mainProtein?.takeIf { it != Protein.NONE }
        if (cuisines.isEmpty() && protein == null) return emptyMap()
        val others = otherMeals(kitchen, date, mealType, weights)
        val cuisineMeals = others.count { dishes -> dishes.any { (kitchen.cuisinesOf(it) intersect cuisines).isNotEmpty() } }
        val proteinMeals = if (protein == null) {
            0
        } else {
            others.count { dishes -> dishes.any { kitchen.recipe(it)?.mainProtein == protein } }
        }
        fun penalty(meals: Int) = (meals * weights.repeatPerMeal).coerceAtLeast(weights.repeatMaxPerKind)
        return mapOf(
            ScoreFactor.CUISINE_REPEAT to penalty(cuisineMeals),
            ScoreFactor.PROTEIN_REPEAT to penalty(proteinMeals),
        )
    }

    /**
     * The recipe ids of each meal to vary from: cooked in the lookback days up
     * to [date], or planned from today through the days ahead. The slot being
     * scored is left out.
     */
    private fun otherMeals(
        kitchen: KitchenSnapshot,
        date: LocalDate,
        mealType: MealType,
        weights: ScoringWeights,
    ): List<List<Long>> {
        fun isScoredSlot(mealId: Long) =
            kitchen.cookSlotOf(mealId)?.let { it.date == date && it.mealType == mealType } == true
        val from = date.minusDays(weights.repeatLookbackDays.toLong())
        val cooked = kitchen.meals
            .filter { it.status == MealStatus.COOKED && !isScoredSlot(it.id) }
            .filter { meal -> kitchen.mealDate(meal)?.let { !it.isBefore(from) && !it.isAfter(date) } == true }
            .map { kitchen.dishesOf(it.id) }
        val until = kitchen.today.plusDays(weights.repeatPlannedAheadDays.toLong())
        val planned = kitchen.plannedCookMeals(kitchen.today)
            .filter { !it.slot.date.isAfter(until) && !isScoredSlot(it.meal.id) }
            .map { it.dishes }
        return (cooked + planned).map { dishes -> dishes.mapNotNull(MealDish::recipeId) }
    }

    // ---- Nutrition ----

    /** The recipe's own badges that match the user's preferences, with their points; zero points are left out. */
    private fun nutrition(kitchen: KitchenSnapshot, recipe: Recipe, weights: ScoringWeights): List<NutritionPoints> {
        val preferences = kitchen.settings.nutrition
        if (preferences.favour.isEmpty() && preferences.goEasy.isEmpty()) return emptyList()
        val badges = kitchen.nutritionOf(recipe.id)?.badges.orEmpty()
        return badges.mapNotNull { badge ->
            val points = when (badge.kind) {
                BadgeKind.HIGH_IN -> if (badge.nutrient in preferences.favour) weights.nutritionFavourPerBadge else 0.0
                BadgeKind.CAUTION -> if (badge.nutrient in preferences.goEasy) weights.nutritionGoEasyPerBadge else 0.0
            }
            points.takeIf { it != 0.0 }?.let { NutritionPoints(badge, it) }
        }
    }

    // ---- Time and batch ----

    private fun overTime(kitchen: KitchenSnapshot, recipe: Recipe, date: LocalDate, weights: ScoringWeights): Double {
        val limit = kitchen.settings.maxCookMinutes(date) ?: return 0.0
        if (recipe.prepMinutes == null && recipe.cookMinutes == null) return 0.0
        val total = (recipe.prepMinutes ?: 0) + (recipe.cookMinutes ?: 0)
        return if (total > limit) weights.overTime else 0.0
    }

    private fun batchFriendly(
        kitchen: KitchenSnapshot,
        recipe: Recipe,
        date: LocalDate,
        mealType: MealType,
        weights: ScoringWeights,
    ): Double {
        val keepDays = recipe.leftoversKeepDays ?: return 0.0
        val enough = recipe.servings >= weights.batchYieldMultiple * kitchen.portionsFor(date, mealType)
        return if (enough && keepDays >= weights.batchMinKeepDays) weights.batchFriendly else 0.0
    }
}
