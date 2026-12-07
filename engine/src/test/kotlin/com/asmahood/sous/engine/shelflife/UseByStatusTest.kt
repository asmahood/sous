package com.asmahood.sous.engine.shelflife

import com.asmahood.sous.engine.shelflife.UseByStatus.EXPIRED
import com.asmahood.sous.engine.shelflife.UseByStatus.FINE
import com.asmahood.sous.engine.shelflife.UseByStatus.USE_SOON
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.localDate
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.LocalDate

class UseByStatusTest {

    private val today = LocalDate.of(2026, 12, 7)

    private fun status(daysLeft: Long, window: Int = 2) =
        UseByStatus.of(today.plusDays(daysLeft), today, window)

    @Test
    fun `no use-by is fine and never use soon, whatever the window`() {
        UseByStatus.of(null, today, 0) shouldBe FINE
        UseByStatus.of(null, today, 2) shouldBe FINE
        UseByStatus.of(null, today, 365) shouldBe FINE
    }

    @Test
    fun `use-by today is use soon, not expired`() {
        status(0) shouldBe USE_SOON
    }

    @Test
    fun `use soon runs to the window edge and is fine the day after`() {
        status(1) shouldBe USE_SOON
        status(2) shouldBe USE_SOON
        status(3) shouldBe FINE
        status(30) shouldBe FINE
    }

    @Test
    fun `a wider window moves the edge`() {
        status(5, window = 5) shouldBe USE_SOON
        status(6, window = 5) shouldBe FINE
    }

    @Test
    fun `past use-by is expired`() {
        status(-1) shouldBe EXPIRED
        status(-400) shouldBe EXPIRED
    }

    @Test
    fun `window 0 makes only today use soon`() {
        status(0, window = 0) shouldBe USE_SOON
        status(1, window = 0) shouldBe FINE
        status(-1, window = 0) shouldBe EXPIRED
    }

    @Test
    fun `negative window is refused`() {
        shouldThrow<IllegalArgumentException> { UseByStatus.of(today, today, -1) }
        shouldThrow<IllegalArgumentException> { UseByStatus.of(null, today, -1) }
    }

    @Test
    fun `counts calendar days across a year boundary`() {
        val newYearsEve = LocalDate.of(2026, 12, 31)
        UseByStatus.of(LocalDate.of(2027, 1, 2), newYearsEve, 2) shouldBe USE_SOON
        UseByStatus.of(LocalDate.of(2027, 1, 3), newYearsEve, 2) shouldBe FINE
        UseByStatus.of(LocalDate.of(2026, 12, 30), LocalDate.of(2027, 1, 1), 2) shouldBe EXPIRED
    }

    @Test
    fun `counts calendar days across a clock change`() {
        // Clocks change on 29 March 2026 in the UK and 8 March 2026 in the US.
        UseByStatus.of(LocalDate.of(2026, 3, 30), LocalDate.of(2026, 3, 28), 2) shouldBe USE_SOON
        UseByStatus.of(LocalDate.of(2026, 3, 10), LocalDate.of(2026, 3, 7), 2) shouldBe FINE
    }

    @Test
    fun `matches the rules for any date and window`() = runTest {
        checkAll(Arb.localDate(), Arb.int(-1000..1000), Arb.int(0..60)) { day, offset, window ->
            val expected = when {
                offset < 0 -> EXPIRED
                offset <= window -> USE_SOON
                else -> FINE
            }
            UseByStatus.of(day.plusDays(offset.toLong()), day, window) shouldBe expected
        }
    }
}
