package com.asmahood.sous.engine.stats

import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryKind
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.abs

/** The length of a stats window. */
enum class StatsPeriod {
    /** A week, starting on the kitchen's week-start day. */
    WEEK,

    /** A calendar month. */
    MONTH,
}

/**
 * One inventory event, reduced to what the waste stats need. Mapped from an `inventory_event` row
 * and its item snapshot.
 */
data class WasteEvent(
    /** Only [EventType.DISCARD], [EventType.USE], [EventType.COOK] and [EventType.EAT] count. */
    val type: EventType,
    /** The kind of item the event is about. */
    val kind: InventoryKind,
    val occurredAt: Instant,
    /** The item the event is about; null for old events that didn't keep it. */
    val inventoryItemId: Long?,
    /** The catalog ingredient, for an [InventoryKind.INGREDIENT] item. */
    val ingredientId: Long?,
    /** The item's name when the event happened. */
    val name: String,
    /** Change in amount (base units or portions); negative when used or thrown out. */
    val amountDelta: Double?,
    /** Why a DISCARD happened; null counts as [DiscardReason.OTHER]. */
    val discardReason: DiscardReason?,
    /** True if the item was flagged "use soon" when this happened. */
    val wasUseSoon: Boolean,
)

/** The dates from [start] to [endInclusive], both included. */
data class DateSpan(val start: LocalDate, val endInclusive: LocalDate) {
    init {
        require(!endInclusive.isBefore(start)) { "Span ends ($endInclusive) before it starts ($start)" }
    }

    operator fun contains(date: LocalDate): Boolean = !date.isBefore(start) && !date.isAfter(endInclusive)
}

/**
 * Waste and saves in one window.
 *
 * @property items ingredient and prepared items thrown out, one per discard whatever the amount.
 * @property leftoverPortions leftover portions thrown out.
 * @property saved use-soon items used, cooked or eaten, one per item per day.
 */
data class PeriodWaste(
    val span: DateSpan,
    val items: Int,
    val leftoverPortions: Double,
    val saved: Int,
) {
    /** Items and leftover portions together: the figure the trend compares. */
    val total: Double get() = items + leftoverPortions
}

/** Which way waste moved since the previous window. */
enum class TrendDirection { UP, DOWN, SAME }

/** [difference] is the current total minus the previous one; negative means less waste. */
data class WasteTrend(val direction: TrendDirection, val difference: Double)

/**
 * An ingredient thrown out in the current window: how many times, and why.
 *
 * @property discards the number of discards, not the amount.
 * @property reasons discards per reason; only reasons that occurred.
 */
data class WastedIngredient(
    val ingredientId: Long,
    val name: String,
    val discards: Int,
    val reasons: Map<DiscardReason, Int>,
)

/** Waste for a [period]: this window so far, the same span of the previous one, and what was wasted most. */
data class WasteSummary(
    val period: StatsPeriod,
    val current: PeriodWaste,
    val previous: PeriodWaste,
    val trend: WasteTrend,
    val mostWasted: List<WastedIngredient>,
)

/**
 * Waste and saved stats from inventory events (#48 AC1-AC3).
 *
 * - **Waste** is counted in items and portions, never weight: a discard of an ingredient or
 *   prepared item is one item, whatever the amount; a leftover discard counts its portions
 *   (`abs(amountDelta)`, or 1 when unknown).
 * - **Saved**: use, cook or eat events on an item flagged use soon. Use soon excludes expired
 *   items, so these were used by their use-by. One item counts once per day, so a three-step use
 *   is one save.
 * - **Windows**: the current window runs from the start of the period containing today to today.
 *   The previous window is the same number of days from the start of the previous period, clipped
 *   to that period's end, so a Wednesday compares Mon-Wed with last Mon-Wed and 31 March compares
 *   all of March with all of February.
 * - **Most wasted**: ingredients (not leftovers or prepared items) by number of discards in the
 *   current window, then name, then id.
 *
 * Events are placed on a date in the given zone; events after today are ignored. Deterministic.
 */
object WasteStats {

    /** Differences this small are floating-point dust. */
    private const val EPSILON = 1e-9

    private val SAVING_TYPES = setOf(EventType.USE, EventType.COOK, EventType.EAT)

    /** The default number of [WasteSummary.mostWasted] entries. */
    const val DEFAULT_TOP_COUNT = 5

    /**
     * The waste summary for the [period] containing [today]. [weekStart] matters only for
     * [StatsPeriod.WEEK]; [topCount] caps [WasteSummary.mostWasted].
     */
    fun summarize(
        events: List<WasteEvent>,
        today: LocalDate,
        zone: ZoneId,
        period: StatsPeriod,
        weekStart: DayOfWeek,
        topCount: Int = DEFAULT_TOP_COUNT,
    ): WasteSummary {
        require(topCount >= 0) { "topCount must not be negative: $topCount" }
        val dated = events.map { it to it.occurredAt.atZone(zone).toLocalDate() }
        val currentSpan = currentSpan(today, period, weekStart)
        val previousSpan = previousSpan(today, period, weekStart)
        val inCurrent = dated.filter { (_, date) -> date in currentSpan }
        val current = periodWaste(currentSpan, inCurrent)
        val previous = periodWaste(previousSpan, dated.filter { (_, date) -> date in previousSpan })
        return WasteSummary(
            period = period,
            current = current,
            previous = previous,
            trend = trend(current, previous),
            mostWasted = mostWasted(inCurrent.map { it.first }, topCount),
        )
    }

    /** From the start of the [period] containing [today] to [today]. */
    fun currentSpan(today: LocalDate, period: StatsPeriod, weekStart: DayOfWeek): DateSpan =
        DateSpan(periodStart(today, period, weekStart), today)

    /**
     * The previous period's first days, as many as the current window has, clipped to the
     * previous period's end.
     */
    fun previousSpan(today: LocalDate, period: StatsPeriod, weekStart: DayOfWeek): DateSpan {
        val start = periodStart(today, period, weekStart)
        val elapsedDays = ChronoUnit.DAYS.between(start, today)
        val previousStart = when (period) {
            StatsPeriod.WEEK -> start.minusWeeks(1)
            StatsPeriod.MONTH -> start.minusMonths(1)
        }
        val previousEnd = minOf(previousStart.plusDays(elapsedDays), start.minusDays(1))
        return DateSpan(previousStart, previousEnd)
    }

    private fun periodStart(today: LocalDate, period: StatsPeriod, weekStart: DayOfWeek): LocalDate =
        when (period) {
            StatsPeriod.WEEK -> today.with(TemporalAdjusters.previousOrSame(weekStart))
            StatsPeriod.MONTH -> today.withDayOfMonth(1)
        }

    private fun periodWaste(span: DateSpan, events: List<Pair<WasteEvent, LocalDate>>): PeriodWaste {
        val discards = events.map { it.first }.filter { it.type == EventType.DISCARD }
        val items = discards.count { it.kind != InventoryKind.LEFTOVER }
        val portions = discards
            .filter { it.kind == InventoryKind.LEFTOVER }
            .sumOf { event -> event.amountDelta?.let { abs(it) } ?: 1.0 }
        val saved = events
            .filter { (event, _) -> event.wasUseSoon && event.type in SAVING_TYPES }
            .map { (event, date) -> itemKey(event) to date }
            .distinct()
            .size
        return PeriodWaste(span = span, items = items, leftoverPortions = portions, saved = saved)
    }

    /** The item's id, or what identifies it when an old event didn't keep the id. */
    private fun itemKey(event: WasteEvent): Any =
        event.inventoryItemId ?: Triple(event.kind, event.ingredientId, event.name)

    private fun trend(current: PeriodWaste, previous: PeriodWaste): WasteTrend {
        val difference = current.total - previous.total
        val direction = when {
            difference > EPSILON -> TrendDirection.UP
            difference < -EPSILON -> TrendDirection.DOWN
            else -> TrendDirection.SAME
        }
        return WasteTrend(direction, if (direction == TrendDirection.SAME) 0.0 else difference)
    }

    private fun mostWasted(events: List<WasteEvent>, topCount: Int): List<WastedIngredient> =
        events
            .filter { it.type == EventType.DISCARD && it.kind == InventoryKind.INGREDIENT && it.ingredientId != null }
            .groupBy { it.ingredientId!! }
            .map { (id, discards) ->
                WastedIngredient(
                    ingredientId = id,
                    name = discards.maxBy { it.occurredAt }.name,
                    discards = discards.size,
                    reasons = discards
                        .groupingBy { it.discardReason ?: DiscardReason.OTHER }
                        .eachCount()
                        .toSortedMap(),
                )
            }
            .sortedWith(
                compareByDescending<WastedIngredient> { it.discards }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                    .thenBy { it.ingredientId },
            )
            .take(topCount)
}
