package com.asmahood.sous.engine.cook

import java.time.Duration
import java.time.Instant

/** A dish of a meal cooked now, as [StartTimes] sees it (#393). */
data class StartTimesDish(
    /** The caller's key for the dish, e.g. its recipe id; distinct within a meal. */
    val id: Long,
    /**
     * How long the dish takes, start to table; null when unknown. Usually [totalMinutes] of the
     * recipe, or minutes the user entered for this meal.
     */
    val minutes: Int?,
    /**
     * Made ahead or a leftover: only reheated, so it counts as [StartTimes.REHEAT_MINUTES] whatever
     * [minutes] says. Pass false with the user's own minutes to plan it from those instead.
     */
    val madeAhead: Boolean = false,
) {
    init {
        require(minutes == null || minutes >= 0) { "minutes must not be negative, was $minutes" }
    }

    companion object {

        /** A recipe's prep plus cook minutes, whichever are set; null when neither is. */
        fun totalMinutes(prepMinutes: Int?, cookMinutes: Int?): Int? =
            if (prepMinutes == null && cookMinutes == null) null else (prepMinutes ?: 0) + (cookMinutes ?: 0)
    }
}

/** When to start dish [dishId]; [minutes] is the total it was planned with, null when unknown. */
data class DishStart(val dishId: Long, val startAt: Instant, val minutes: Int?)

/** The start times of a meal's dishes so they're ready together, from [StartTimes.plan]. */
data class StartTimesPlan(
    /** Every dish, earliest start first; dishes with the same start keep the order given. */
    val starts: List<DishStart>,
    /** When everything is ready: the eat time, or later when [shifted]. */
    val readyAt: Instant,
    /** True when the eat time couldn't be met and the starts moved later: "Ready about [readyAt]". */
    val shifted: Boolean,
    /** The ids of the dishes with no total, in the order given; they start with the earliest dish. */
    val unknown: List<Long>,
) {
    /** The dishes that start together, earliest first: one reminder each. */
    val groups: List<List<DishStart>>
        get() = starts.groupBy { it.startAt }.values.toList()
}

/**
 * Staggered starts for a meal of several dishes (#392 AC2): each dish starts its total minutes
 * before the eat time, so the longest starts first and all finish together.
 *
 * If the earliest start is already past (eating now, or an eat time gone by), every start moves
 * later by the same amount so the earliest is now, and the meal is ready that much later. A dish
 * with no total starts with the earliest dish. Starts within [TOGETHER_MINUTES] of a group's
 * first start join it and take its start; groups don't chain.
 *
 * Minutes count as elapsed time, so a clock change doesn't move a start. A marinade's lead time
 * isn't part of a total: marinating happens before ([com.asmahood.sous.engine.pairing.MarinadeTiming]).
 */
object StartTimes {

    /** What a made-ahead or leftover dish takes: reheating only. */
    const val REHEAT_MINUTES = 10

    /** Starts this close to a group's first start count as starting together. */
    const val TOGETHER_MINUTES = 2

    private val together = Duration.ofMinutes(TOGETHER_MINUTES.toLong())

    /**
     * The start times of [dishes] (not empty, distinct ids) to eat at [eatAt], planned at [now].
     * With no dish's total known, every dish starts at [eatAt] or [now], whichever is later.
     */
    fun plan(dishes: List<StartTimesDish>, eatAt: Instant, now: Instant): StartTimesPlan {
        require(dishes.isNotEmpty()) { "A meal has at least one dish" }
        require(dishes.distinctBy { it.id }.size == dishes.size) { "Dish ids must be distinct: ${dishes.map { it.id }}" }

        val totals = dishes.associate { it.id to totalOf(it) }
        val unshifted = dishes.mapNotNull { dish ->
            totals[dish.id]?.let { total -> dish.id to eatAt.minus(minutes(total)) }
        }.toMap()
        if (unshifted.isEmpty()) {
            val at = maxOf(eatAt, now)
            return StartTimesPlan(
                starts = dishes.map { DishStart(it.id, at, null) },
                readyAt = at,
                shifted = false,
                unknown = dishes.map { it.id },
            )
        }

        val shift = shiftFor(unshifted.values.min(), now)
        val earliest = unshifted.values.min().plus(shift)
        val raw = dishes.map { dish ->
            DishStart(dish.id, unshifted[dish.id]?.plus(shift) ?: earliest, totals[dish.id])
        }
        return StartTimesPlan(
            starts = grouped(raw.sortedBy { it.startAt }),
            readyAt = eatAt.plus(shift),
            shifted = !shift.isZero,
            unknown = dishes.filter { totals[it.id] == null }.map { it.id },
        )
    }

    /**
     * How far to move a schedule whose earliest moment is [earliest] so it starts no earlier than
     * [now]; zero when it isn't past. An AI cooking plan shifts by the same rule.
     */
    fun shiftFor(earliest: Instant, now: Instant): Duration =
        if (earliest.isBefore(now)) Duration.between(earliest, now) else Duration.ZERO

    private fun totalOf(dish: StartTimesDish): Int? = if (dish.madeAhead) REHEAT_MINUTES else dish.minutes

    private fun minutes(n: Int): Duration = Duration.ofMinutes(n.toLong())

    /** [sorted] (earliest first) with each start within [together] of its group's first moved to it. */
    private fun grouped(sorted: List<DishStart>): List<DishStart> {
        var groupStart: Instant? = null
        return sorted.map { start ->
            val first = groupStart
            if (first != null && Duration.between(first, start.startAt) <= together) {
                start.copy(startAt = first)
            } else {
                groupStart = start.startAt
                start
            }
        }
    }
}
