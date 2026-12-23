package com.asmahood.sous.data.recipe

import com.asmahood.sous.data.db.SousDatabase
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import javax.inject.Inject

/**
 * Deletes AI trial seasonings with no history to keep (#390, design section 6): saved more than
 * [MAX_AGE] ago, never used by a cooked meal, and not used by a meal that isn't cooked made in that
 * time or planned on a day from [MAX_AGE] ago on. A trial a cooked meal used stays (its meal keeps
 * which seasoning it had); kept and discarded recipes are never touched. Runs once per app start.
 */
class TrialCleanup @Inject constructor(
    private val db: SousDatabase,
    private val recipes: RecipeRepository,
    private val clock: Clock,
) {

    /** Deletes the stale trials; how many went. */
    suspend fun run(): Int {
        val now = clock.instant()
        val ids = db.recipeDao().getStaleTrialIds(cutoff = now - MAX_AGE, cutoffDate = LocalDate.now(clock).minusDays(MAX_AGE.toDays()))
        return ids.count { recipes.deleteRecipe(it) is DeleteRecipeResult.Deleted }
    }

    companion object {
        /** How long an unused trial is kept. */
        val MAX_AGE: Duration = Duration.ofDays(30)
    }
}
