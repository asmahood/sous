package com.asmahood.sous.engine.score

import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.nutrition.BadgeKind
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.engine.shelflife.daysBetween
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.LocalDate

/**
 * Why a recipe is suggested, or what counts against it (#32): structured, not
 * worded, so the app formats each kind into a chip. [points] is the score the
 * reason stands for: positive for [Positive], negative for [Drawback], 0 for
 * [Positive.Quick], which the scorer doesn't weigh.
 */
sealed interface Reason {
    val points: Double

    /** A reason the recipe is a good pick. */
    sealed interface Positive : Reason {

        /** Uses [ingredient], due by [useBy] ("Uses chicken · expires tomorrow"). */
        data class UsesSoon(val ingredient: Ingredient, val useBy: LocalDate, override val points: Double) : Positive

        /** Not made in [weeks] weeks. */
        data class NotMadeIn(val weeks: Int, override val points: Double) : Positive

        /** Ready in [minutes] (prep plus cook), at most [Reasons.QUICK_MINUTES]. */
        data class Quick(val minutes: Int, override val points: Double = 0.0) : Positive

        /** Makes [portions], covering [days] meals of the slot's portions ("Makes 6 · covers 3 days"). */
        data class CoversDays(val portions: Int, val days: Int, override val points: Double) : Positive

        /** Rated up last time. */
        data class RatedUp(override val points: Double) : Positive

        /** Never cooked: worth a try. */
        data class NeverTried(override val points: Double) : Positive

        /** Earns the "High in" badge for [nutrient], which the user favours ("High in fibre", #69 AC2). */
        data class HighIn(val nutrient: Nutrient, override val points: Double) : Positive
    }

    /** Something that counts against the recipe. */
    sealed interface Drawback : Reason {

        /** Made [days] days before the day suggested ("Made 4 days ago"). */
        data class MadeRecently(val days: Int, override val points: Double) : Drawback

        /** Takes [minutes], over the day's cook-time limit ("90 min on a weeknight"). */
        data class OverTime(val minutes: Int, override val points: Double) : Drawback

        /** Tonight: something has to be thawed first. */
        data class ThawNeeded(override val points: Double) : Drawback

        /** Tonight: not enough time left to marinate. */
        data class MarinadeWontFit(override val points: Double) : Drawback

        /** Earns the caution badge for [nutrient], which the user goes easy on ("High in sodium", #69 AC3). */
        data class HighInCaution(val nutrient: Nutrient, override val points: Double) : Drawback
    }
}

/**
 * The reasons behind a [ScoredRecipe] (#32 AC1-AC3). [all] lists positives by
 * points, highest first, then drawbacks, worst first; ties keep the order the
 * kinds are declared in, then [NutritionBadge] order, then ingredient name and id.
 */
data class Reasons(val all: List<Reason>) {

    val positives: List<Reason.Positive> get() = all.filterIsInstance<Reason.Positive>()

    val drawbacks: List<Reason.Drawback> get() = all.filterIsInstance<Reason.Drawback>()

    /**
     * For a suggestion card: the [TOP_POSITIVES] strongest positives, then
     * every drawback costing at least [SIGNIFICANT_DRAWBACK] points.
     */
    fun top(): List<Reason> =
        positives.take(TOP_POSITIVES) + drawbacks.filter { it.points <= -SIGNIFICANT_DRAWBACK }

    companion object {
        /** A recipe this quick or quicker (prep plus cook, in minutes) gets [Reason.Positive.Quick]. */
        const val QUICK_MINUTES = 30

        /** The most positives [top] shows. */
        const val TOP_POSITIVES = 3

        /** A drawback costing at least this many points shows in [top]. */
        const val SIGNIFICANT_DRAWBACK = 10.0

        private const val DAYS_PER_WEEK = 7

        /**
         * The reasons for [scored], suggested on [date]: built from its score's
         * breakdown and use-soon batches, its match and the recipe's history.
         */
        fun of(scored: ScoredRecipe, kitchen: KitchenSnapshot, date: LocalDate): Reasons {
            val score = scored.score
            val recipe = scored.match.recipe.recipe
            val totalMinutes = if (recipe.prepMinutes == null && recipe.cookMinutes == null) {
                null
            } else {
                (recipe.prepMinutes ?: 0) + (recipe.cookMinutes ?: 0)
            }
            val daysSinceCooked = kitchen.historyOf(recipe.id).lastCookedOn
                ?.let { daysBetween(it, date).coerceAtLeast(0).toInt() }
            val reasons = mutableListOf<Reason>()
            reasons += usesSoon(scored, kitchen)
            for ((factor, points) in score.breakdown) {
                when (factor) {
                    ScoreFactor.NOT_COOKED_LATELY -> daysSinceCooked?.let {
                        reasons += Reason.Positive.NotMadeIn(it / DAYS_PER_WEEK, points)
                    }
                    ScoreFactor.BATCH_FRIENDLY -> {
                        val days = (recipe.servings / scored.match.recipe.portions).coerceAtLeast(1)
                        reasons += Reason.Positive.CoversDays(recipe.servings, days, points)
                    }
                    ScoreFactor.RATING -> if (points > 0) reasons += Reason.Positive.RatedUp(points)
                    ScoreFactor.NEVER_COOKED -> reasons += Reason.Positive.NeverTried(points)
                    ScoreFactor.RECENTLY_COOKED -> daysSinceCooked?.let {
                        reasons += Reason.Drawback.MadeRecently(it, points)
                    }
                    ScoreFactor.OVER_TIME -> totalMinutes?.let { reasons += Reason.Drawback.OverTime(it, points) }
                    ScoreFactor.THAW -> reasons += Reason.Drawback.ThawNeeded(points)
                    ScoreFactor.MARINADE -> reasons += Reason.Drawback.MarinadeWontFit(points)
                    ScoreFactor.NUTRITION_FAVOUR -> score.nutrition.filter { it.badge.kind == BadgeKind.HIGH_IN }
                        .forEach { reasons += Reason.Positive.HighIn(it.badge.nutrient, it.points) }
                    ScoreFactor.NUTRITION_GO_EASY -> score.nutrition.filter { it.badge.kind == BadgeKind.CAUTION }
                        .forEach { reasons += Reason.Drawback.HighInCaution(it.badge.nutrient, it.points) }
                    ScoreFactor.USE_SOON,
                    ScoreFactor.MISSING,
                    ScoreFactor.SLIGHTLY_SHORT,
                    ScoreFactor.CUISINE_REPEAT,
                    ScoreFactor.PROTEIN_REPEAT,
                    -> Unit
                }
            }
            if (totalMinutes != null && totalMinutes <= QUICK_MINUTES) reasons += Reason.Positive.Quick(totalMinutes)
            return Reasons(reasons.sortedWith(ORDER))
        }

        /** One reason per ingredient: its soonest use-by and the points of all its batches. */
        private fun usesSoon(scored: ScoredRecipe, kitchen: KitchenSnapshot): List<Reason.Positive.UsesSoon> {
            val lineIngredients = scored.match.lines.associate { it.ingredient.id to it.ingredient }
            return scored.score.useSoon
                .groupBy { it.ingredientId }
                .mapNotNull { (ingredientId, uses) ->
                    val ingredient = kitchen.ingredient(ingredientId) ?: lineIngredients[ingredientId]
                    ingredient?.let {
                        Reason.Positive.UsesSoon(it, uses.minOf { use -> use.useBy }, uses.sumOf { use -> use.points })
                    }
                }
        }

        private val KIND_ORDER = listOf(
            Reason.Positive.UsesSoon::class,
            Reason.Positive.NotMadeIn::class,
            Reason.Positive.Quick::class,
            Reason.Positive.CoversDays::class,
            Reason.Positive.RatedUp::class,
            Reason.Positive.NeverTried::class,
            Reason.Positive.HighIn::class,
            Reason.Drawback.MadeRecently::class,
            Reason.Drawback.OverTime::class,
            Reason.Drawback.ThawNeeded::class,
            Reason.Drawback.MarinadeWontFit::class,
            Reason.Drawback.HighInCaution::class,
        )

        /** A nutrition reason's place in [NutritionBadge] order; null for any other reason. */
        private fun badgeIndex(reason: Reason): Int? = when (reason) {
            is Reason.Positive.HighIn -> badgeIndex(reason.nutrient, BadgeKind.HIGH_IN)
            is Reason.Drawback.HighInCaution -> badgeIndex(reason.nutrient, BadgeKind.CAUTION)
            else -> null
        }

        private fun badgeIndex(nutrient: Nutrient, kind: BadgeKind): Int =
            NutritionBadge.entries.indexOfFirst { it.nutrient == nutrient && it.kind == kind }

        private val ORDER: Comparator<Reason> =
            compareBy<Reason> { it is Reason.Drawback }
                .thenByDescending { if (it is Reason.Drawback) -it.points else it.points }
                .thenBy { KIND_ORDER.indexOf(it::class) }
                .thenBy(nullsLast()) { badgeIndex(it) }
                .thenBy(nullsLast()) { (it as? Reason.Positive.UsesSoon)?.ingredient?.name }
                .thenBy(nullsLast()) { (it as? Reason.Positive.UsesSoon)?.ingredient?.id }
    }
}
