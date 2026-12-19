package com.asmahood.sous.engine.stats

import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryKind
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class WasteStatsTest {

    private val zone = ZoneId.of("America/Toronto")

    /** A Wednesday. */
    private val wednesday = LocalDate.of(2026, 12, 16)

    private fun event(
        date: LocalDate,
        type: EventType = EventType.DISCARD,
        kind: InventoryKind = InventoryKind.INGREDIENT,
        time: LocalTime = LocalTime.NOON,
        itemId: Long? = 1,
        ingredientId: Long? = 10,
        name: String = "Milk",
        amountDelta: Double? = -100.0,
        reason: DiscardReason? = if (type == EventType.DISCARD) DiscardReason.EXPIRED else null,
        wasUseSoon: Boolean = false,
    ) = WasteEvent(
        type = type,
        kind = kind,
        occurredAt = date.atTime(time).atZone(zone).toInstant(),
        inventoryItemId = itemId,
        ingredientId = ingredientId,
        name = name,
        amountDelta = amountDelta,
        discardReason = reason,
        wasUseSoon = wasUseSoon,
    )

    private fun summarize(
        events: List<WasteEvent>,
        today: LocalDate = wednesday,
        period: StatsPeriod = StatsPeriod.WEEK,
        weekStart: DayOfWeek = DayOfWeek.MONDAY,
        topCount: Int = WasteStats.DEFAULT_TOP_COUNT,
    ) = WasteStats.summarize(events, today, zone, period, weekStart, topCount)

    // ---- Windows ----

    @Test
    fun `a week runs from the week-start day to today, against the same days last week`() {
        val monday = LocalDate.of(2026, 12, 14)
        WasteStats.currentSpan(wednesday, StatsPeriod.WEEK, DayOfWeek.MONDAY) shouldBe DateSpan(monday, wednesday)
        WasteStats.previousSpan(wednesday, StatsPeriod.WEEK, DayOfWeek.MONDAY) shouldBe
            DateSpan(monday.minusWeeks(1), wednesday.minusWeeks(1))
    }

    @Test
    fun `a Sunday week start moves the window`() {
        val sunday = LocalDate.of(2026, 12, 13)
        WasteStats.currentSpan(wednesday, StatsPeriod.WEEK, DayOfWeek.SUNDAY) shouldBe DateSpan(sunday, wednesday)
        WasteStats.previousSpan(wednesday, StatsPeriod.WEEK, DayOfWeek.SUNDAY) shouldBe
            DateSpan(sunday.minusWeeks(1), wednesday.minusWeeks(1))
    }

    @Test
    fun `on the week-start day each window is one day`() {
        val monday = LocalDate.of(2026, 12, 14)
        WasteStats.currentSpan(monday, StatsPeriod.WEEK, DayOfWeek.MONDAY) shouldBe DateSpan(monday, monday)
        WasteStats.previousSpan(monday, StatsPeriod.WEEK, DayOfWeek.MONDAY) shouldBe
            DateSpan(monday.minusWeeks(1), monday.minusWeeks(1))
    }

    @Test
    fun `on the last day of the week the previous window is the whole previous week`() {
        val sunday = LocalDate.of(2026, 12, 20)
        WasteStats.previousSpan(sunday, StatsPeriod.WEEK, DayOfWeek.MONDAY) shouldBe
            DateSpan(LocalDate.of(2026, 12, 7), LocalDate.of(2026, 12, 13))
    }

    @Test
    fun `a month runs from the 1st, against the same days last month`() {
        val today = LocalDate.of(2026, 3, 10)
        WasteStats.currentSpan(today, StatsPeriod.MONTH, DayOfWeek.MONDAY) shouldBe
            DateSpan(LocalDate.of(2026, 3, 1), today)
        WasteStats.previousSpan(today, StatsPeriod.MONTH, DayOfWeek.MONDAY) shouldBe
            DateSpan(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 10))
    }

    @Test
    fun `on the 1st the month windows are one day`() {
        val first = LocalDate.of(2026, 3, 1)
        WasteStats.currentSpan(first, StatsPeriod.MONTH, DayOfWeek.MONDAY) shouldBe DateSpan(first, first)
        WasteStats.previousSpan(first, StatsPeriod.MONTH, DayOfWeek.MONDAY) shouldBe
            DateSpan(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 1))
    }

    @Test
    fun `a longer month is clipped to the end of the shorter previous month`() {
        WasteStats.previousSpan(LocalDate.of(2026, 3, 31), StatsPeriod.MONTH, DayOfWeek.MONDAY) shouldBe
            DateSpan(LocalDate.of(2026, 2, 1), LocalDate.of(2026, 2, 28))
        WasteStats.previousSpan(LocalDate.of(2028, 3, 30), StatsPeriod.MONTH, DayOfWeek.MONDAY) shouldBe
            DateSpan(LocalDate.of(2028, 2, 1), LocalDate.of(2028, 2, 29))
    }

    @Test
    fun `the month window ignores the week start`() {
        val today = LocalDate.of(2026, 12, 16)
        WasteStats.currentSpan(today, StatsPeriod.MONTH, DayOfWeek.SUNDAY) shouldBe
            WasteStats.currentSpan(today, StatsPeriod.MONTH, DayOfWeek.MONDAY)
    }

    @Test
    fun `events are dated in the kitchen's zone at the window edges`() {
        val monday = LocalDate.of(2026, 12, 14)
        val summary = summarize(
            listOf(
                // 23:59 Sunday in Toronto is Monday in UTC, but belongs to last week.
                event(monday.minusDays(1), time = LocalTime.of(23, 59), itemId = 1),
                event(monday, time = LocalTime.of(0, 1), itemId = 2),
                event(wednesday, time = LocalTime.of(23, 59), itemId = 3),
            ),
        )
        summary.current.items shouldBe 2
        summary.previous.items shouldBe 0
    }

    @Test
    fun `previous-window events past the same span are left out`() {
        val lastWeek = wednesday.minusWeeks(1)
        val summary = summarize(
            listOf(
                event(lastWeek, itemId = 1),
                event(lastWeek.plusDays(1), itemId = 2),
            ),
        )
        summary.previous.items shouldBe 1
        summary.previous.span shouldBe DateSpan(LocalDate.of(2026, 12, 7), lastWeek)
    }

    @Test
    fun `events after today are ignored`() {
        val summary = summarize(listOf(event(wednesday.plusDays(1))))
        summary.current.items shouldBe 0
    }

    @Test
    fun `month boundaries count only that month's events`() {
        val today = LocalDate.of(2026, 3, 31)
        val summary = summarize(
            listOf(
                event(LocalDate.of(2026, 2, 28), time = LocalTime.of(23, 59), itemId = 1),
                event(LocalDate.of(2026, 3, 1), time = LocalTime.of(0, 0), itemId = 2),
                event(LocalDate.of(2026, 3, 31), itemId = 3),
                event(LocalDate.of(2026, 1, 31), itemId = 4),
            ),
            today = today,
            period = StatsPeriod.MONTH,
        )
        summary.period shouldBe StatsPeriod.MONTH
        summary.current.items shouldBe 2
        summary.previous.items shouldBe 1
    }

    // ---- Empty ----

    @Test
    fun `no events gives zeros, the same trend and nothing most wasted`() {
        val summary = summarize(emptyList())
        summary.current.items shouldBe 0
        summary.current.leftoverPortions shouldBe 0.0
        summary.current.saved shouldBe 0
        summary.previous.total shouldBe 0.0
        summary.trend shouldBe WasteTrend(TrendDirection.SAME, 0.0)
        summary.mostWasted.shouldBeEmpty()
    }

    // ---- Items vs leftovers ----

    @Test
    fun `an ingredient or prepared discard is one item whatever the amount`() {
        val summary = summarize(
            listOf(
                event(wednesday, itemId = 1, amountDelta = -500.0),
                event(wednesday, itemId = 2, amountDelta = null),
                event(wednesday, kind = InventoryKind.PREPARED, itemId = 3, ingredientId = null, amountDelta = -2.0),
            ),
        )
        summary.current.items shouldBe 3
        summary.current.leftoverPortions shouldBe 0.0
    }

    @Test
    fun `a leftover discard counts its portions, one when unknown`() {
        val summary = summarize(
            listOf(
                event(wednesday, kind = InventoryKind.LEFTOVER, itemId = 1, ingredientId = null, amountDelta = -2.0),
                event(wednesday, kind = InventoryKind.LEFTOVER, itemId = 2, ingredientId = null, amountDelta = -0.5),
                event(wednesday, kind = InventoryKind.LEFTOVER, itemId = 3, ingredientId = null, amountDelta = null),
                event(wednesday, itemId = 4),
            ),
        )
        summary.current.leftoverPortions shouldBe 3.5
        summary.current.items shouldBe 1
        summary.current.total shouldBe 4.5
    }

    @Test
    fun `events other than discards aren't waste`() {
        val summary = summarize(
            EventType.entries.filter { it != EventType.DISCARD }.map { event(wednesday, type = it) },
        )
        summary.current.total shouldBe 0.0
    }

    // ---- Trend ----

    @Test
    fun `more waste than last time trends up`() {
        val summary = summarize(
            listOf(
                event(wednesday, itemId = 1),
                event(wednesday, kind = InventoryKind.LEFTOVER, itemId = 2, ingredientId = null, amountDelta = -2.0),
                event(wednesday.minusWeeks(1), itemId = 3),
            ),
        )
        summary.trend shouldBe WasteTrend(TrendDirection.UP, 2.0)
    }

    @Test
    fun `less waste than last time trends down`() {
        val summary = summarize(
            listOf(
                event(wednesday.minusWeeks(1), itemId = 1),
                event(wednesday.minusWeeks(1), itemId = 2),
            ),
        )
        summary.trend shouldBe WasteTrend(TrendDirection.DOWN, -2.0)
    }

    @Test
    fun `equal waste trends the same`() {
        val summary = summarize(
            listOf(
                event(wednesday, itemId = 1),
                event(wednesday.minusWeeks(1), itemId = 2),
            ),
        )
        summary.trend shouldBe WasteTrend(TrendDirection.SAME, 0.0)
    }

    @Test
    fun `floating-point dust is the same, not a trend`() {
        val summary = summarize(
            listOf(
                event(wednesday, kind = InventoryKind.LEFTOVER, ingredientId = null, amountDelta = -0.1),
                event(wednesday, kind = InventoryKind.LEFTOVER, ingredientId = null, amountDelta = -0.2),
                event(
                    wednesday.minusWeeks(1),
                    kind = InventoryKind.LEFTOVER,
                    ingredientId = null,
                    amountDelta = -0.3,
                ),
            ),
        )
        summary.trend shouldBe WasteTrend(TrendDirection.SAME, 0.0)
    }

    // ---- Most wasted ----

    @Test
    fun `most wasted groups discards by ingredient with a reason breakdown`() {
        val summary = summarize(
            listOf(
                event(wednesday, itemId = 1, ingredientId = 10, name = "Milk", reason = DiscardReason.EXPIRED),
                event(wednesday, itemId = 2, ingredientId = 10, name = "Milk", reason = DiscardReason.SPOILED),
                event(wednesday, itemId = 3, ingredientId = 10, name = "Milk", reason = null),
                event(wednesday, itemId = 4, ingredientId = 20, name = "Spinach", reason = DiscardReason.SPOILED),
            ),
        )
        summary.mostWasted shouldBe listOf(
            WastedIngredient(
                ingredientId = 10,
                name = "Milk",
                discards = 3,
                reasons = mapOf(DiscardReason.EXPIRED to 1, DiscardReason.SPOILED to 1, DiscardReason.OTHER to 1),
            ),
            WastedIngredient(20, "Spinach", 1, mapOf(DiscardReason.SPOILED to 1)),
        )
    }

    @Test
    fun `most wasted ties go by name, ignoring case, then id`() {
        val summary = summarize(
            listOf(
                event(wednesday, itemId = 1, ingredientId = 30, name = "spinach"),
                event(wednesday, itemId = 2, ingredientId = 20, name = "Basil"),
                event(wednesday, itemId = 3, ingredientId = 12, name = "Milk"),
                event(wednesday, itemId = 4, ingredientId = 11, name = "Milk"),
            ),
        )
        summary.mostWasted.map { it.ingredientId } shouldBe listOf(20L, 11L, 12L, 30L)
    }

    @Test
    fun `most wasted takes the latest name and is capped at the top count`() {
        val summary = summarize(
            listOf(
                event(wednesday, itemId = 1, ingredientId = 10, name = "Milk", time = LocalTime.of(9, 0)),
                event(wednesday, itemId = 2, ingredientId = 10, name = "Whole milk", time = LocalTime.of(10, 0)),
                event(wednesday, itemId = 3, ingredientId = 20, name = "Spinach"),
            ),
            topCount = 1,
        )
        summary.mostWasted.map { it.name } shouldBe listOf("Whole milk")
    }

    @Test
    fun `most wasted leaves out leftovers, prepared items, other events and earlier windows`() {
        val summary = summarize(
            listOf(
                event(wednesday, kind = InventoryKind.LEFTOVER, ingredientId = null),
                event(wednesday, kind = InventoryKind.PREPARED, ingredientId = null),
                event(wednesday, ingredientId = null),
                event(wednesday, type = EventType.USE),
                event(wednesday.minusWeeks(1)),
            ),
        )
        summary.mostWasted.shouldBeEmpty()
    }

    @Test
    fun `a negative top count is rejected`() {
        shouldThrow<IllegalArgumentException> { summarize(emptyList(), topCount = -1) }
    }

    // ---- Saved ----

    @Test
    fun `use, cook and eat of a use-soon item each save`() {
        val summary = summarize(
            listOf(
                event(wednesday, type = EventType.USE, itemId = 1, wasUseSoon = true),
                event(wednesday, type = EventType.COOK, itemId = 2, wasUseSoon = true),
                event(wednesday, type = EventType.EAT, kind = InventoryKind.LEFTOVER, itemId = 3, wasUseSoon = true),
            ),
        )
        summary.current.saved shouldBe 3
    }

    @Test
    fun `several uses of one item on one day are one save`() {
        val summary = summarize(
            listOf(
                event(wednesday, type = EventType.USE, itemId = 1, time = LocalTime.of(9, 0), wasUseSoon = true),
                event(wednesday, type = EventType.USE, itemId = 1, time = LocalTime.of(12, 0), wasUseSoon = true),
                event(wednesday, type = EventType.COOK, itemId = 1, time = LocalTime.of(18, 0), wasUseSoon = true),
            ),
        )
        summary.current.saved shouldBe 1
    }

    @Test
    fun `using one item on two days is two saves`() {
        val summary = summarize(
            listOf(
                event(wednesday.minusDays(1), type = EventType.USE, itemId = 1, wasUseSoon = true),
                event(wednesday, type = EventType.USE, itemId = 1, wasUseSoon = true),
            ),
        )
        summary.current.saved shouldBe 2
    }

    @Test
    fun `an item without an id is told apart by kind, ingredient and name`() {
        val summary = summarize(
            listOf(
                event(wednesday, type = EventType.USE, itemId = null, ingredientId = 10, wasUseSoon = true),
                event(wednesday, type = EventType.USE, itemId = null, ingredientId = 10, wasUseSoon = true),
                event(wednesday, type = EventType.USE, itemId = null, ingredientId = 20, wasUseSoon = true),
                event(
                    wednesday,
                    type = EventType.USE,
                    itemId = null,
                    ingredientId = 10,
                    name = "Oat milk",
                    wasUseSoon = true,
                ),
            ),
        )
        summary.current.saved shouldBe 3
    }

    @Test
    fun `items not flagged use soon, discards and other events aren't saves`() {
        val summary = summarize(
            listOf(
                event(wednesday, type = EventType.USE, itemId = 1, wasUseSoon = false),
                event(wednesday, type = EventType.DISCARD, itemId = 2, wasUseSoon = true),
                event(wednesday, type = EventType.ADJUST, itemId = 3, wasUseSoon = true),
                event(wednesday, type = EventType.MOVE, itemId = 4, wasUseSoon = true),
            ),
        )
        summary.current.saved shouldBe 0
    }

    @Test
    fun `saves are counted per window`() {
        val summary = summarize(
            listOf(
                event(wednesday, type = EventType.USE, itemId = 1, wasUseSoon = true),
                event(wednesday.minusWeeks(1), type = EventType.USE, itemId = 2, wasUseSoon = true),
                event(wednesday.minusWeeks(1), type = EventType.USE, itemId = 3, wasUseSoon = true),
            ),
        )
        summary.current.saved shouldBe 1
        summary.previous.saved shouldBe 2
    }

    // ---- DateSpan ----

    @Test
    fun `a span can't end before it starts`() {
        shouldThrow<IllegalArgumentException> { DateSpan(wednesday, wednesday.minusDays(1)) }
    }
}
