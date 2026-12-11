package com.asmahood.sous.engine.score

import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.nutrition.NutritionBadge
import java.time.LocalDate

/*
 * The result of [Scorer.score]: a total and where it came from, for tests now
 * and reason chips later.
 */

/** One reason a recipe's score went up or down. */
enum class ScoreFactor {
    /** Uses food that's due soon (#31 AC1). */
    USE_SOON,

    /** Ingredients to buy. */
    MISSING,

    /** Lines a little short of what they need. */
    SLIGHTLY_SHORT,

    /** Cooked in the last couple of weeks (#31 AC2). */
    RECENTLY_COOKED,

    /** Shares a cuisine with a recent or planned meal (#31 AC3). */
    CUISINE_REPEAT,

    /** Shares the main protein with a recent or planned meal (#31 AC3). */
    PROTEIN_REPEAT,

    /** Never cooked: worth a try (#31 AC7). */
    NEVER_COOKED,

    /** Not cooked in a long while. */
    NOT_COOKED_LATELY,

    /** Takes longer than the day's cook-time limit (#31 AC4). */
    OVER_TIME,

    /** Makes leftovers that keep (#31 AC5). */
    BATCH_FRIENDLY,

    /** The latest rating (#31 AC6). */
    RATING,

    /** Tonight: something has to be thawed first. */
    THAW,

    /** Tonight: not enough time left to marinate. */
    MARINADE,

    /** "High in" badges for nutrients the user favours (#69 AC2). */
    NUTRITION_FAVOUR,

    /** Caution badges for nutrients the user goes easy on (#69 AC3). */
    NUTRITION_GO_EASY,
}

/** [points] a [factor] adds to the score; negative when it lowers it. */
data class FactorScore(val factor: ScoreFactor, val points: Double)

/**
 * A use-soon batch the recipe draws on: [share] of its unreserved stock, worth
 * [points]. [dueSoon] when the use-by is today or tomorrow.
 */
data class UseSoonUse(
    val batchId: Long,
    val ingredientId: Long,
    val useBy: LocalDate,
    val share: Double,
    val dueSoon: Boolean,
    val points: Double,
)

/**
 * A nutrition badge the recipe earns that matches the user's preferences,
 * worth [points]: positive for a favoured "High in", negative for a go-easy
 * caution.
 */
data class NutritionPoints(val badge: NutritionBadge, val points: Double)

/** A recipe's score: [total] is the sum of [breakdown]. */
data class Score(
    val total: Double,
    /** The factors that applied (points not zero), in [ScoreFactor] order. */
    val breakdown: List<FactorScore>,
    /** The use-soon batches behind [ScoreFactor.USE_SOON], by batch id. */
    val useSoon: List<UseSoonUse>,
    /**
     * The badges behind [ScoreFactor.NUTRITION_FAVOUR] and
     * [ScoreFactor.NUTRITION_GO_EASY], in [NutritionBadge] order.
     */
    val nutrition: List<NutritionPoints> = emptyList(),
) {
    /** The points from [factor]; 0 when it didn't apply. */
    fun pointsFor(factor: ScoreFactor): Double = breakdown.firstOrNull { it.factor == factor }?.points ?: 0.0
}

/** A matched recipe and its score. */
data class ScoredRecipe(val match: RecipeMatch, val score: Score)
