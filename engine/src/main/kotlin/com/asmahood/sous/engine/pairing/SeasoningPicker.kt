package com.asmahood.sous.engine.pairing

import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SeasoningRules
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.SeasoningUse
import java.time.LocalDate

/** A rub, marinade, glaze, dressing or sauce offered for a base, matched with it. */
data class SeasoningOption(
    /** The rub, marinade, glaze, dressing or sauce. */
    val recipe: Recipe,
    /** The base and this seasoning matched as one ([Matcher.match] with its seasoning). */
    val match: RecipeMatch,
    /** The latest rating of this pairing with the base; null if it was never rated (untried). */
    val pairingRating: Rating?,
)

/**
 * A seasoning used before with a base, for the picker's "Used before" (#387 AC6): [option] matched
 * with the base, last used on [lastUsed] (null if never used: only the base's own, [comesWith]),
 * and whether it is the one the base comes with ([Recipe.defaultSeasoningId]).
 */
data class UsedSeasoningOption(
    val option: SeasoningOption,
    val lastUsed: LocalDate?,
    val comesWith: Boolean,
)

/**
 * A seasoning in the picker's "Try something new > From your library" (#389): [option] matched with
 * the base, and whether it [suits] the base's protein (its Suits include it, or it sets none).
 */
data class LibrarySeasoningOption(
    val option: SeasoningOption,
    val suits: Boolean,
)

/**
 * Offers the rubs, marinades, glazes, dressings or sauces for a base and pre-selects one (#14 AC2,
 * AC4; #38 AC1; #364 AC2, AC3; #387 AC5).
 *
 * Which options ([options], the library):
 * - Recipes in the library ([LibraryStatus.LIBRARY]; never a trial or a discarded one) of the type
 *   the base's seasoning pairs with ([SeasoningRules.pairedType]): a [Seasoning.RUBBED] main or
 *   [Seasoning.SEASONED] side gets [RecipeType.SPICE_RUB] recipes, a [Seasoning.MARINATED] main
 *   [RecipeType.MARINADE] recipes, a [Seasoning.GLAZED] side [RecipeType.GLAZE], a
 *   [Seasoning.DRESSED] side [RecipeType.DRESSING] and a [Seasoning.SAUCED] main or side
 *   [RecipeType.SAUCE] recipes. A base with [Seasoning.NONE] gets none.
 * - With `suitsOnly`, only those whose Suits include the base's main protein, plus those with no
 *   Suits set ("goes with anything"). A side without a main protein (unset or [Protein.NONE]) is
 *   filtered by [Protein.VEGETABLES]; a main without one has nothing to filter by, so all are
 *   offered.
 *
 * How they rank:
 * 1. By the pairing rating with this base ([KitchenSnapshot.pairingsOf], the latest rated cook):
 *    rated up, then untried (never paired, or never rated), then meh; rated down last.
 * 2. By readiness: the bucket of the base and the seasoning matched together, then a seasoning
 *    with a made-ahead batch first.
 * 3. By name, then id.
 *
 * The picker (#389) shows [usedBefore], then the rest of the library ([library]: suiting the
 * protein first, nothing hidden), then None this time.
 *
 * Which is pre-selected ([defaultPick]): the one last used with this base, else the one it comes
 * with, else none. Sous never picks a different one on its own.
 *
 * Each option is matched at the base's portions against [PlanSimulation]; for planned meal
 * `forMealId`, what it has reserved counts as available. Nothing is random.
 */
object SeasoningPicker {

    /**
     * The library options for base [baseId] at [portions], best first; empty for an unknown base
     * or one with [Seasoning.NONE].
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
        val type = SeasoningRules.pairedType(base.seasoning) ?: return emptyList()
        val protein = filterProtein(base)
        val ratings = latestRatings(kitchen, baseId)
        return kitchen.recipes
            .filter { it.type == type && it.id != baseId && it.libraryStatus == LibraryStatus.LIBRARY }
            .filter { !suitsOnly || suits(kitchen, it, protein) }
            .map { option(kitchen, simulation, baseId, portions, forMealId, it, ratings) }
            .sortedWith(ORDER)
    }

    /**
     * The picker's "From your library" for base [baseId] at [portions] (#389, design section 5):
     * every library option ([options] without the Suits filter) not already in [usedBefore], those
     * that suit the base's protein first, the rest after (nothing hidden), each group in [options]'
     * order. A main without a protein has nothing to rank by, so every option counts as suiting.
     */
    fun library(
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation,
        baseId: Long,
        portions: Int,
        forMealId: Long? = null,
    ): List<LibrarySeasoningOption> {
        require(portions > 0) { "portions must be positive, was $portions" }
        val base = kitchen.recipe(baseId) ?: return emptyList()
        val history = history(kitchen, baseId) ?: return emptyList()
        val used = history.uses.map { it.seasoningId }.toSet() + listOfNotNull(history.comesWith)
        val protein = filterProtein(base)
        return options(kitchen, simulation, baseId, portions, suitsOnly = false, forMealId)
            .filter { it.recipe.id !in used }
            .map { LibrarySeasoningOption(it, suits(kitchen, it.recipe, protein)) }
            .sortedBy { !it.suits }
    }

    /** The protein a base's seasonings are filtered by: its main protein, else Vegetables for a side; null for none. */
    private fun filterProtein(base: Recipe): Protein? =
        base.mainProtein?.takeIf { it != Protein.NONE } ?: Protein.VEGETABLES.takeIf { base.type == RecipeType.SIDE }

    /** Whether [seasoning] suits [protein]: its Suits include it or are empty; always for no protein. */
    private fun suits(kitchen: KitchenSnapshot, seasoning: Recipe, protein: Protein?): Boolean {
        val suits = kitchen.suitsOf(seasoning.id)
        return protein == null || suits.isEmpty() || protein in suits
    }

    /**
     * The seasonings used before with base [baseId] at [portions] (#387 AC6): the one it comes with
     * first (used or not), then the others it was cooked or planned with, newest first
     * ([KitchenSnapshot.seasoningsUsedWith]). Only those of the type its seasoning pairs with now,
     * and never a discarded trial. Empty for an unknown base or one with [Seasoning.NONE].
     */
    fun usedBefore(
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation,
        baseId: Long,
        portions: Int,
        forMealId: Long? = null,
    ): List<UsedSeasoningOption> {
        require(portions > 0) { "portions must be positive, was $portions" }
        val history = history(kitchen, baseId) ?: return emptyList()
        val ratings = latestRatings(kitchen, baseId)
        val ids = listOfNotNull(history.comesWith) + history.uses.map { it.seasoningId }.filter { it != history.comesWith }
        val lastUsed = history.uses.associate { it.seasoningId to it.date }
        return ids.map { id ->
            UsedSeasoningOption(
                option = option(kitchen, simulation, baseId, portions, forMealId, kitchen.recipe(id)!!, ratings),
                lastUsed = lastUsed[id],
                comesWith = id == history.comesWith,
            )
        }
    }

    /**
     * The option to pre-select for base [baseId] (#387 AC5): the seasoning last used with it
     * (cooked or planned, of the type its seasoning pairs with now), else the one it comes with,
     * else null ("Choose a rub"). It never rotates to a different one.
     */
    fun defaultPick(
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation,
        baseId: Long,
        portions: Int,
        forMealId: Long? = null,
    ): SeasoningOption? {
        require(portions > 0) { "portions must be positive, was $portions" }
        val history = history(kitchen, baseId) ?: return null
        val id = history.uses.firstOrNull()?.seasoningId ?: history.comesWith ?: return null
        return option(kitchen, simulation, baseId, portions, forMealId, kitchen.recipe(id)!!, latestRatings(kitchen, baseId))
    }

    /** Base [baseId]'s usable seasoning uses, newest first, and the one it comes with. */
    private class History(val uses: List<SeasoningUse>, val comesWith: Long?)

    /**
     * [History] of base [baseId], keeping only recipes of the type its seasoning pairs with now
     * that aren't discarded; null for an unknown base or one with [Seasoning.NONE].
     */
    private fun history(kitchen: KitchenSnapshot, baseId: Long): History? {
        val base = kitchen.recipe(baseId) ?: return null
        val type = SeasoningRules.pairedType(base.seasoning) ?: return null
        val usable = { id: Long ->
            kitchen.recipe(id)?.let { it.type == type && it.id != baseId && it.libraryStatus != LibraryStatus.DISCARDED } == true
        }
        return History(
            uses = kitchen.seasoningsUsedWith(baseId).filter { usable(it.seasoningId) },
            comesWith = base.defaultSeasoningId?.takeIf(usable),
        )
    }

    private fun option(
        kitchen: KitchenSnapshot,
        simulation: PlanSimulation,
        baseId: Long,
        portions: Int,
        forMealId: Long?,
        seasoning: Recipe,
        ratings: Map<Long, Rating>,
    ) = SeasoningOption(
        recipe = seasoning,
        match = Matcher.match(kitchen, simulation, baseId, portions, forMealId, seasoningId = seasoning.id)!!,
        pairingRating = ratings[seasoning.id],
    )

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
