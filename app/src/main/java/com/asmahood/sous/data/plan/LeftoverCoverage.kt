package com.asmahood.sous.data.plan

import java.time.LocalDate

/**
 * Portions of a meal's leftovers that are good through [lastDate] (null: no date limit), [frozen]
 * if they are in the freezer.
 */
internal data class LeftoverSource(val portions: Double, val lastDate: LocalDate?, val frozen: Boolean = false)

/** A LEFTOVERS slot eating [portions] of a meal's leftovers. */
internal data class LeftoverClaim(val slot: SlotRef, val portions: Int)

/** Slot order: by date, then lunch before dinner. */
internal val SLOT_REF_ORDER: Comparator<SlotRef> = compareBy({ it.date }, { it.mealType.ordinal })

/**
 * Whether a meal's leftover slots can all be eaten from its leftovers: pure, over [LeftoverSource]s
 * and [LeftoverClaim]s.
 *
 * Claims are taken in slot order; each takes its portions from the sources still good on its date,
 * the one with the earliest last date first. That covers every claim whenever any assignment of
 * portions to claims can, since every source is available from now until its last date.
 */
internal object LeftoverCoverage {

    /** Portions this small are floating-point dust. */
    private const val EPSILON = 1e-9

    /** The outcome of covering claims: the claims left [uncovered] and what is [remaining] of each source. */
    data class Allocation(val uncovered: List<LeftoverClaim>, val remaining: List<Double>)

    /**
     * Covers [claims] in slot order. A claim that can't be covered in full takes nothing and is
     * [Allocation.uncovered]; later claims are still covered from what is left.
     */
    fun allocate(sources: List<LeftoverSource>, claims: List<LeftoverClaim>): Allocation {
        val remaining = sources.mapTo(ArrayList()) { it.portions.coerceAtLeast(0.0) }
        val byLastDate = sources.indices.sortedWith(compareBy(nullsLast()) { sources[it].lastDate })
        val uncovered = mutableListOf<LeftoverClaim>()
        for (claim in claims.sortedWith(compareBy(SLOT_REF_ORDER) { it.slot })) {
            val eligible = byLastDate.filter { goodOn(sources[it], claim.slot.date) }
            if (eligible.sumOf { remaining[it] } + EPSILON < claim.portions) {
                uncovered += claim
                continue
            }
            var need = claim.portions.toDouble()
            for (index in eligible) {
                if (need <= EPSILON) break
                val take = minOf(need, remaining[index])
                remaining[index] -= take
                need -= take
            }
        }
        return Allocation(uncovered, remaining)
    }

    /** The claims of [claims] that can't be covered, in slot order. */
    fun uncovered(sources: List<LeftoverSource>, claims: List<LeftoverClaim>): List<LeftoverClaim> =
        allocate(sources, claims).uncovered

    /** The claims of [claims] that can be covered (those [uncovered] leaves), in their order. */
    fun covered(sources: List<LeftoverSource>, claims: List<LeftoverClaim>): List<LeftoverClaim> {
        val uncovered = uncovered(sources, claims).toSet()
        return claims.filter { it !in uncovered }
    }

    /**
     * The most whole portions a new claim at [slot] can take with every claim of [claims] still
     * covered; 0 if none. [claims] must all be coverable (see [covered]).
     */
    fun available(sources: List<LeftoverSource>, claims: List<LeftoverClaim>, slot: SlotRef): Int {
        val good = sources.filter { goodOn(it, slot.date) }.sumOf { it.portions.coerceAtLeast(0.0) }
        var portions = (good + EPSILON).toInt()
        while (portions > 0 && uncovered(sources, claims + LeftoverClaim(slot, portions)).isNotEmpty()) portions--
        return portions
    }

    fun goodOn(source: LeftoverSource, date: LocalDate): Boolean =
        source.portions > EPSILON && (source.lastDate == null || !source.lastDate.isBefore(date))
}
