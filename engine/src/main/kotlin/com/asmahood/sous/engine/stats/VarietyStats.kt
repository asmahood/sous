package com.asmahood.sous.engine.stats

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Protein
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * One cooked dish, reduced to what the variety stats need. Mapped from a `meal_dish` row, its
 * meal's `cooked_at`, and the recipe's cuisines and main protein.
 */
data class CookedDish(
    val cookedAt: Instant,
    /** The recipe cooked; null once the recipe is deleted. */
    val recipeId: Long?,
    /** The recipe's name when it was cooked. */
    val recipeName: String,
    /** Only [DishRole.MAIN] and [DishRole.SIDE] count. */
    val role: DishRole,
    /** The recipe's cuisines; ignored when [recipeId] is null. */
    val cuisines: Set<String>,
    /** The recipe's main protein, if set; ignored when [recipeId] is null. */
    val mainProtein: Protein?,
)

/**
 * The distinct things cooked in one window. Names are sorted case-insensitively; proteins in
 * [Protein] order.
 */
data class PeriodVariety(
    val span: DateSpan,
    val recipes: List<String>,
    val cuisines: List<String>,
    val proteins: List<Protein>,
) {
    val recipeCount: Int get() = recipes.size
    val cuisineCount: Int get() = cuisines.size
    val proteinCount: Int get() = proteins.size
}

/** Variety this month so far against the same days of last month. */
data class VarietySummary(
    val current: PeriodVariety,
    val previous: PeriodVariety,
)

/**
 * Cooking variety from cook history (#48 AC4): distinct recipes, cuisines and main proteins
 * cooked this month versus last.
 *
 * - **Windows**: the same as [WasteStats] for [StatsPeriod.MONTH]: the 1st of the month to today,
 *   against the same days of the previous month clipped to its end.
 * - **Dishes**: mains and sides count; a rub or marinade ([DishRole.SEASONING]), snack or dessert
 *   adds nothing.
 * - **Recipes**: distinct by recipe id. A deleted recipe (null id) is distinct by its name
 *   snapshot, ignoring case and surrounding spaces, and adds no cuisine or protein. A recipe
 *   is shown under the name it was last cooked with.
 * - **Cuisines**: distinct ignoring case.
 * - **Proteins**: distinct main proteins; none set and [Protein.NONE] don't count.
 *
 * Dishes are placed on a date in the given zone; dishes after today are ignored. Deterministic.
 */
object VarietyStats {

    /** The variety summary for the month containing [today]. */
    fun summarize(dishes: List<CookedDish>, today: LocalDate, zone: ZoneId): VarietySummary {
        val counted = dishes
            .filter { it.role == DishRole.MAIN || it.role == DishRole.SIDE }
            .map { it to it.cookedAt.atZone(zone).toLocalDate() }
        // The week start doesn't matter for a month.
        val currentSpan = WasteStats.currentSpan(today, StatsPeriod.MONTH, DayOfWeek.MONDAY)
        val previousSpan = WasteStats.previousSpan(today, StatsPeriod.MONTH, DayOfWeek.MONDAY)
        return VarietySummary(
            current = periodVariety(currentSpan, counted),
            previous = periodVariety(previousSpan, counted),
        )
    }

    private fun periodVariety(span: DateSpan, dated: List<Pair<CookedDish, LocalDate>>): PeriodVariety {
        val dishes = dated.filter { (_, date) -> date in span }.map { it.first }
        val known = dishes.filter { it.recipeId != null }
        val recipes = dishes
            .groupBy { it.recipeId ?: normalized(it.recipeName) }
            .values
            .map { group -> group.maxBy { it.cookedAt }.recipeName.trim() }
        val cuisines = known
            .flatMap { it.cuisines }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .groupBy { normalized(it) }
            .values
            .map { it.first() }
        val proteins = known
            .mapNotNull { it.mainProtein }
            .filter { it != Protein.NONE }
            .distinct()
            .sorted()
        return PeriodVariety(
            span = span,
            recipes = recipes.sortedWith(String.CASE_INSENSITIVE_ORDER),
            cuisines = cuisines.sortedWith(String.CASE_INSENSITIVE_ORDER),
            proteins = proteins,
        )
    }

    private fun normalized(name: String): String = name.trim().lowercase(Locale.ROOT)
}
