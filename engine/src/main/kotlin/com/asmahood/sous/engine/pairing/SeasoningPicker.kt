package com.asmahood.sous.engine.pairing

import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.snapshot.KitchenSnapshot

/** A rub or marinade offered for a base, matched with it. */
data class SeasoningOption(
    /** The rub or marinade. */
    val recipe: Recipe,
    /** The base and this seasoning matched as one ([Matcher.match] with its seasoning). */
    val match: RecipeMatch,
    /** The latest rating of this pairing with the base; null if it was never rated (untried). */
    val pairingRating: Rating?,
)

/**
 * Offers the rubs or marinades for a base and pre-selects one (#14 AC2, AC4; #38 AC1).
 *
 * Which options:
 * - A [Seasoning.RUBBED] base gets [RecipeType.SPICE_RUB] recipes, a [Seasoning.MARINATED] one
 *   [RecipeType.MARINADE] recipes. A base with [Seasoning.NONE] gets none.
 * - With `suitsOnly`, only those whose Suits include the base's main protein, plus those with no
 *   Suits set ("goes with anything"). A base without a main protein (unset or [Protein.NONE]) has
 *   nothing to filter by, so all are offered.
 *
 * How they rank:
 * 1. By the pairing rating with this base ([KitchenSnapshot.pairingsOf], the latest rated cook):
 *    rated up, then untried (never paired, or never rated), then meh; rated down last.
 * 2. By readiness: the bucket of the base and the seasoning matched together, then a seasoning
 *    with a made-ahead batch first.
 * 3. By name, then id.
 *
 * Each option is matched at the base's portions against [PlanSimulation]; for planned meal
 * `forMealId`, what it has reserved counts as available. Nothing is random.
 */
object SeasoningPicker {

    /**
     * The rubs or marinades for base [baseId] at [portions], best first; empty for an unknown base
     * or one that isn't rubbed or marinated.
     */
    fun options(
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation,
        baseId: Long,
        portions: Int,
        suitsOnly: Boolean = true,
        forMealId: Long? = null,
    ): List<SeasoningOption> {
        require(portions > 0) { "portions must be positive, was $portions" }
        val base = kitchen.recipe(baseId) ?: return emptyList()
        val type = when (base.seasoning) {
            Seasoning.RUBBED -> RecipeType.SPICE_RUB
            Seasoning.MARINATED -> RecipeType.MARINADE
            Seasoning.NONE -> return emptyList()
        }
        val protein = base.mainProtein?.takeIf { it != Protein.NONE }
        val ratings = latestRatings(kitchen, baseId)
        return kitchen.recipes
            .filter { it.type == type && it.id != baseId }
            .filter { seasoning ->
                val suits = kitchen.suitsOf(seasoning.id)
                !suitsOnly || protein == null || suits.isEmpty() || protein in suits
            }
            .map { seasoning ->
                SeasoningOption(
                    recipe = seasoning,
                    match = Matcher.match(kitchen, simulation, baseId, portions, forMealId, seasoningId = seasoning.id)!!,
                    pairingRating = ratings[seasoning.id],
                )
            }
            .sortedWith(ORDER)
    }

    /**
     * The option to pre-select for base [baseId]: the first of [options], skipping the rub or
     * marinade used the last time the base was cooked when another is offered; null if there are
     * no options.
     */
    fun defaultPick(
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation,
        baseId: Long,
        portions: Int,
        suitsOnly: Boolean = true,
        forMealId: Long? = null,
    ): SeasoningOption? {
        val options = options(kitchen, simulation, baseId, portions, suitsOnly, forMealId)
        val lastUsed = kitchen.pairingsOf(baseId).firstOrNull()?.seasoningId
        return options.firstOrNull { it.recipe.id != lastUsed } ?: options.firstOrNull()
    }

    /** Each seasoning's latest pairing rating with the base. */
    private fun latestRatings(kitchen: KitchenSnapshot, baseId: Long): Map<Long, Rating> {
        val ratings = mutableMapOf<Long, Rating>()
        for (pairing in kitchen.pairingsOf(baseId)) {
            val id = pairing.seasoningId ?: continue
            val rating = pairing.rating ?: continue
            ratings.putIfAbsent(id, rating)
        }
        return ratings
    }

    /** Rated up, untried, meh, rated down. */
    private fun tier(rating: Rating?): Int = when (rating) {
        Rating.UP -> 0
        null -> 1
        Rating.MEH -> 2
        Rating.DOWN -> 3
    }

    private val ORDER: Comparator<SeasoningOption> = compareBy<SeasoningOption>(
        { tier(it.pairingRating) },
        { it.match.bucket },
        { it.match.madeAhead == null },
        { it.recipe.name.lowercase() },
        { it.recipe.id },
    )
}
