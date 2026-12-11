package com.asmahood.sous.engine.score

/**
 * Every weight and threshold the [Scorer] uses, in one place so they can be
 * tuned together. Points are added to a recipe's score: positive weights lift
 * it, negative ones lower it. The defaults are the starting values from #31.
 */
data class ScoringWeights(
    /** Per use-soon batch the recipe draws on, times the share of the batch it uses. */
    val useSoonPerBatch: Double = 30.0,
    /** Multiplies [useSoonPerBatch] when the batch's use-by is within [useSoonDueSoonDays]. */
    val useSoonDueSoonMultiplier: Double = 1.5,
    /** "Due soon" days: 1 covers a use-by of today or tomorrow. */
    val useSoonDueSoonDays: Int = 1,
    /**
     * The share credited for a use-soon batch when the line's amount can't be
     * compared with it: "to taste", an unconverted unit, or a level-tracked staple.
     */
    val unknownShare: Double = 0.5,
    /** Per missing ingredient. */
    val perMissing: Double = -15.0,
    /** Per required line that's slightly short. */
    val perSlightlyShort: Double = -3.0,
    /** For a recipe cooked on the day scored, fading to 0 over [recentDays]. */
    val recentlyCooked: Double = -40.0,
    val recentDays: Int = 14,
    /** Per other meal sharing a cuisine, and per other meal sharing the main protein. */
    val repeatPerMeal: Double = -10.0,
    /** The most a cuisine repeat, or a protein repeat, can take off. */
    val repeatMaxPerKind: Double = -20.0,
    /** Cooked meals this many days before the day scored count as recent for variety. */
    val repeatLookbackDays: Int = 3,
    /** Planned meals from today through this many days later count as "this week". */
    val repeatPlannedAheadDays: Int = 6,
    val neverCooked: Double = 8.0,
    /** For a recipe last cooked at least [notCookedLatelyDays] before the day scored. */
    val notCookedLately: Double = 5.0,
    val notCookedLatelyDays: Int = 30,
    /** When prep plus cook time is over the day's cook-time limit. */
    val overTime: Double = -25.0,
    /** When the recipe yields [batchYieldMultiple] times the slot's portions and its leftovers keep [batchMinKeepDays]. */
    val batchFriendly: Double = 10.0,
    val batchYieldMultiple: Int = 2,
    val batchMinKeepDays: Int = 2,
    val ratingUp: Double = 15.0,
    val ratingMeh: Double = 0.0,
    val ratingDown: Double = -50.0,
    /** Tonight only: something has to be thawed first. */
    val thaw: Double = -20.0,
    /** Tonight only: the marinade needs more time than is left before dinner. */
    val marinadeWontFit: Double = -30.0,
    /** Per "High in" badge for a nutrient the user favours. */
    val nutritionFavourPerBadge: Double = 10.0,
    /** Per caution badge for a nutrient the user goes easy on. */
    val nutritionGoEasyPerBadge: Double = -10.0,
) {
    init {
        require(useSoonDueSoonDays >= 0) { "useSoonDueSoonDays must be >= 0, was $useSoonDueSoonDays" }
        require(unknownShare in 0.0..1.0) { "unknownShare must be between 0 and 1, was $unknownShare" }
        require(recentDays > 0) { "recentDays must be positive, was $recentDays" }
        require(repeatLookbackDays >= 0) { "repeatLookbackDays must be >= 0, was $repeatLookbackDays" }
        require(repeatPlannedAheadDays >= 0) { "repeatPlannedAheadDays must be >= 0, was $repeatPlannedAheadDays" }
        require(notCookedLatelyDays > 0) { "notCookedLatelyDays must be positive, was $notCookedLatelyDays" }
        require(batchYieldMultiple > 0) { "batchYieldMultiple must be positive, was $batchYieldMultiple" }
        require(batchMinKeepDays >= 0) { "batchMinKeepDays must be >= 0, was $batchMinKeepDays" }
    }

    companion object {
        val DEFAULT = ScoringWeights()

        /** The week planner's weights (#37 AC2): batch-friendliness counts for more. */
        val PLANNER = ScoringWeights(batchFriendly = 25.0)
    }
}
