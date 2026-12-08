package com.asmahood.sous.engine.shelflife

import com.asmahood.sous.engine.shelflife.UseByLabel.Kind
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.localDate
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.LocalDate

class UseByLabelTest {

    /** A Monday. */
    private val today = LocalDate.of(2026, 12, 7)

    private fun label(daysLeft: Long) = UseByLabel.of(today.plusDays(daysLeft), today)

    @Test
    fun `no use-by has no label`() {
        UseByLabel.of(null, today).shouldBeNull()
    }

    @Test
    fun `today and tomorrow`() {
        label(0) shouldBe UseByLabel(Kind.TODAY, 0, today)
        label(1) shouldBe UseByLabel(Kind.TOMORROW, 1, today.plusDays(1))
    }

    @Test
    fun `2 to 6 days show the weekday`() {
        val thu = label(3)
        thu shouldBe UseByLabel(Kind.WEEKDAY, 3, LocalDate.of(2026, 12, 10))
        thu!!.date.dayOfWeek shouldBe DayOfWeek.THURSDAY
        label(2)!!.kind shouldBe Kind.WEEKDAY
        label(6) shouldBe UseByLabel(Kind.WEEKDAY, 6, today.plusDays(6))
    }

    @Test
    fun `7 days and more show the date, since the weekday would repeat today's`() {
        label(7) shouldBe UseByLabel(Kind.DATE, 7, LocalDate.of(2026, 12, 14))
        label(7)!!.date.dayOfWeek shouldBe today.dayOfWeek
        label(30) shouldBe UseByLabel(Kind.DATE, 30, LocalDate.of(2027, 1, 6), showYear = true)
    }

    @Test
    fun `expired yesterday`() {
        label(-1) shouldBe UseByLabel(Kind.EXPIRED_YESTERDAY, 1, today.minusDays(1))
    }

    @Test
    fun `expired days ago counts up with a positive day count`() {
        label(-2) shouldBe UseByLabel(Kind.EXPIRED_DAYS_AGO, 2, today.minusDays(2))
        label(-3) shouldBe UseByLabel(Kind.EXPIRED_DAYS_AGO, 3, today.minusDays(3))
        label(-30) shouldBe UseByLabel(Kind.EXPIRED_DAYS_AGO, 30, today.minusDays(30))
    }

    @Test
    fun `counts calendar days across a year boundary`() {
        val newYearsEve = LocalDate.of(2026, 12, 31)
        UseByLabel.of(LocalDate.of(2027, 1, 1), newYearsEve)!!.kind shouldBe Kind.TOMORROW
        UseByLabel.of(LocalDate.of(2027, 1, 6), newYearsEve) shouldBe
            UseByLabel(Kind.WEEKDAY, 6, LocalDate.of(2027, 1, 6))
        UseByLabel.of(newYearsEve, LocalDate.of(2027, 1, 1))!!.kind shouldBe Kind.EXPIRED_YESTERDAY
    }

    @Test
    fun `a date in the next year shows the year`() {
        UseByLabel.of(LocalDate.of(2027, 1, 1), LocalDate.of(2026, 12, 25)) shouldBe
            UseByLabel(Kind.DATE, 7, LocalDate.of(2027, 1, 1), showYear = true)
        label(360) shouldBe UseByLabel(Kind.DATE, 360, LocalDate.of(2027, 12, 2), showYear = true)
    }

    @Test
    fun `a date later this year keeps the short form`() {
        label(24) shouldBe UseByLabel(Kind.DATE, 24, LocalDate.of(2026, 12, 31), showYear = false)
        UseByLabel.of(LocalDate.of(2027, 12, 31), LocalDate.of(2027, 1, 1))!!.showYear shouldBe false
    }

    @Test
    fun `only date labels show the year`() {
        UseByLabel.of(LocalDate.of(2027, 1, 1), LocalDate.of(2026, 12, 29))!!.let {
            it.kind shouldBe Kind.WEEKDAY
            it.showYear shouldBe false
        }
        UseByLabel.of(LocalDate.of(2026, 12, 20), LocalDate.of(2027, 1, 5))!!.let {
            it.kind shouldBe Kind.EXPIRED_DAYS_AGO
            it.showYear shouldBe false
        }
    }

    @Test
    fun `days and date are consistent for any date`() = runTest {
        checkAll(Arb.localDate(), Arb.int(-1000..1000)) { day, offset ->
            val useBy = day.plusDays(offset.toLong())
            val label = UseByLabel.of(useBy, day)!!
            label.date shouldBe useBy
            label.days shouldBe Math.abs(offset)
            label.showYear shouldBe (label.kind == Kind.DATE && useBy.year != day.year)
        }
    }
}
