package com.asmahood.sous.engine.cook

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class StartTimesTest {

    private val five = Instant.parse("2026-12-22T17:00:00Z")

    /** [hhmm] on the same day as [five], e.g. "18:15". */
    private fun at(hhmm: String): Instant = Instant.parse("2026-12-22T$hhmm:00Z")

    private fun dish(id: Long, minutes: Int?, madeAhead: Boolean = false) = StartTimesDish(id, minutes, madeAhead)

    private fun StartTimesPlan.startOf(id: Long): Instant = starts.single { it.dishId == id }.startAt

    private val main = 1L
    private val rice = 2L
    private val carrots = 3L

    private val meal = listOf(dish(main, 45), dish(rice, 20), dish(carrots, 10))

    @Test
    fun `each dish starts its minutes before the eat time, longest first`() {
        val plan = StartTimes.plan(meal, eatAt = at("19:00"), now = five)

        plan.starts.map { it.dishId } shouldContainExactly listOf(main, rice, carrots)
        plan.starts.map { it.startAt } shouldContainExactly listOf(at("18:15"), at("18:40"), at("18:50"))
        plan.starts.map { it.minutes } shouldContainExactly listOf(45, 20, 10)
        plan.readyAt shouldBe at("19:00")
        plan.shifted shouldBe false
        plan.unknown.shouldBeEmpty()
    }

    @Test
    fun `starts are ordered by time, not the order given`() {
        val plan = StartTimes.plan(listOf(dish(carrots, 10), dish(main, 45), dish(rice, 20)), at("19:00"), five)

        plan.starts.map { it.dishId } shouldContainExactly listOf(main, rice, carrots)
    }

    @Test
    fun `eating now starts the longest now and is ready about its minutes later`() {
        val plan = StartTimes.plan(meal, eatAt = five, now = five)

        plan.starts.map { it.startAt } shouldContainExactly listOf(five, at("17:25"), at("17:35"))
        plan.readyAt shouldBe at("17:45")
        plan.shifted shouldBe true
    }

    @Test
    fun `an eat time already past shifts every start so the earliest is now`() {
        val plan = StartTimes.plan(meal, eatAt = at("16:30"), now = five)

        plan.starts.map { it.startAt } shouldContainExactly listOf(five, at("17:25"), at("17:35"))
        plan.readyAt shouldBe at("17:45")
        plan.shifted shouldBe true
    }

    @Test
    fun `an eat time too soon for the longest dish shifts every start`() {
        val plan = StartTimes.plan(meal, eatAt = at("17:30"), now = five)

        plan.startOf(main) shouldBe five
        plan.startOf(rice) shouldBe at("17:25")
        plan.readyAt shouldBe at("17:45")
        plan.shifted shouldBe true
    }

    @Test
    fun `an earliest start of exactly now is not shifted`() {
        val plan = StartTimes.plan(meal, eatAt = at("17:45"), now = five)

        plan.startOf(main) shouldBe five
        plan.readyAt shouldBe at("17:45")
        plan.shifted shouldBe false
    }

    @Test
    fun `a single dish starts its minutes before the eat time`() {
        val plan = StartTimes.plan(listOf(dish(main, 30)), at("19:00"), five)

        plan.starts shouldContainExactly listOf(DishStart(main, at("18:30"), 30))
        plan.readyAt shouldBe at("19:00")
        plan.groups shouldContainExactly listOf(plan.starts)
    }

    @Test
    fun `a single dish eaten now starts now`() {
        val plan = StartTimes.plan(listOf(dish(main, 30)), five, five)

        plan.startOf(main) shouldBe five
        plan.readyAt shouldBe at("17:30")
        plan.shifted shouldBe true
    }

    @Test
    fun `dishes of zero minutes all start at the eat time together`() {
        val plan = StartTimes.plan(listOf(dish(main, 0), dish(rice, 0)), at("19:00"), five)

        plan.starts.map { it.startAt } shouldContainExactly listOf(at("19:00"), at("19:00"))
        plan.groups.map { group -> group.map { it.dishId } } shouldContainExactly listOf(listOf(main, rice))
        plan.readyAt shouldBe at("19:00")
        plan.shifted shouldBe false
    }

    @Test
    fun `dishes of zero minutes eaten now start now`() {
        val plan = StartTimes.plan(listOf(dish(main, 0), dish(rice, 0)), five, five)

        plan.starts.map { it.startAt } shouldContainExactly listOf(five, five)
        plan.readyAt shouldBe five
        plan.shifted shouldBe false
    }

    @Test
    fun `with no times at all every dish starts at the eat time and is unknown`() {
        val plan = StartTimes.plan(listOf(dish(main, null), dish(rice, null)), at("19:00"), five)

        plan.starts shouldContainExactly listOf(DishStart(main, at("19:00"), null), DishStart(rice, at("19:00"), null))
        plan.unknown shouldContainExactly listOf(main, rice)
        plan.readyAt shouldBe at("19:00")
        plan.shifted shouldBe false
    }

    @Test
    fun `with no times at all and the eat time past every dish starts now`() {
        val plan = StartTimes.plan(listOf(dish(main, null)), at("16:00"), five)

        plan.startOf(main) shouldBe five
        plan.readyAt shouldBe five
        plan.shifted shouldBe false
    }

    @Test
    fun `a dish with no times starts with the earliest dish`() {
        val plan = StartTimes.plan(listOf(dish(main, 45), dish(rice, null), dish(carrots, 10)), at("19:00"), five)

        plan.starts.map { it.dishId } shouldContainExactly listOf(main, rice, carrots)
        plan.startOf(rice) shouldBe at("18:15")
        plan.starts.single { it.dishId == rice }.minutes shouldBe null
        plan.unknown shouldContainExactly listOf(rice)
        plan.readyAt shouldBe at("19:00")
    }

    @Test
    fun `a dish with no times starts with the earliest dish after a shift`() {
        val plan = StartTimes.plan(listOf(dish(main, 45), dish(rice, null)), five, five)

        plan.startOf(rice) shouldBe five
        plan.readyAt shouldBe at("17:45")
    }

    @Test
    fun `dishes of equal minutes share a start in the order given`() {
        val plan = StartTimes.plan(listOf(dish(rice, 20), dish(main, 20), dish(carrots, 45)), at("19:00"), five)

        plan.starts.map { it.dishId } shouldContainExactly listOf(carrots, rice, main)
        plan.groups.map { group -> group.map { it.dishId } } shouldContainExactly
            listOf(listOf(carrots), listOf(rice, main))
    }

    @Test
    fun `starts within two minutes start together at the earlier one`() {
        val plan = StartTimes.plan(listOf(dish(main, 30), dish(rice, 29), dish(carrots, 28)), at("19:00"), five)

        plan.starts.map { it.startAt } shouldContainExactly listOf(at("18:30"), at("18:30"), at("18:30"))
        plan.groups.size shouldBe 1
    }

    @Test
    fun `starts three minutes apart are not together`() {
        val plan = StartTimes.plan(listOf(dish(main, 30), dish(rice, 27)), at("19:00"), five)

        plan.startOf(rice) shouldBe at("18:33")
        plan.groups.size shouldBe 2
    }

    @Test
    fun `starting together doesn't chain past two minutes from the group's first`() {
        val plan = StartTimes.plan(
            listOf(dish(main, 30), dish(rice, 29), dish(carrots, 28), dish(4, 27)),
            at("19:00"),
            five,
        )

        plan.starts.map { it.startAt } shouldContainExactly listOf(at("18:30"), at("18:30"), at("18:30"), at("18:33"))
        plan.groups.map { group -> group.map { it.dishId } } shouldContainExactly
            listOf(listOf(main, rice, carrots), listOf(4L))
    }

    @Test
    fun `a made-ahead or leftover dish counts as reheating only, whatever its minutes`() {
        val plan = StartTimes.plan(listOf(dish(main, 45), dish(rice, 60, madeAhead = true)), at("19:00"), five)

        plan.starts.map { it.dishId } shouldContainExactly listOf(main, rice)
        plan.startOf(rice) shouldBe at("18:50")
        plan.starts.single { it.dishId == rice }.minutes shouldBe StartTimes.REHEAT_MINUTES
        plan.unknown.shouldBeEmpty()
    }

    @Test
    fun `a made-ahead dish with no minutes still counts as reheating`() {
        val plan = StartTimes.plan(listOf(dish(main, null, madeAhead = true)), at("19:00"), five)

        plan.startOf(main) shouldBe at("18:50")
        plan.unknown.shouldBeEmpty()
    }

    @Test
    fun `total minutes are prep plus cook, whichever are set`() {
        StartTimesDish.totalMinutes(prepMinutes = 15, cookMinutes = 30) shouldBe 45
        StartTimesDish.totalMinutes(prepMinutes = 15, cookMinutes = null) shouldBe 15
        StartTimesDish.totalMinutes(prepMinutes = null, cookMinutes = 30) shouldBe 30
        StartTimesDish.totalMinutes(prepMinutes = null, cookMinutes = null) shouldBe null
    }

    @Test
    fun `the shift is how far past the earliest moment is`() {
        StartTimes.shiftFor(earliest = at("16:40"), now = five) shouldBe Duration.ofMinutes(20)
        StartTimes.shiftFor(earliest = five, now = five) shouldBe Duration.ZERO
        StartTimes.shiftFor(earliest = at("18:00"), now = five) shouldBe Duration.ZERO
    }

    @Test
    fun `a meal needs dishes with distinct ids and minutes not negative`() {
        shouldThrow<IllegalArgumentException> { StartTimes.plan(emptyList(), at("19:00"), five) }
        shouldThrow<IllegalArgumentException> { StartTimes.plan(listOf(dish(main, 10), dish(main, 20)), at("19:00"), five) }
        shouldThrow<IllegalArgumentException> { dish(main, -1) }
    }
}
