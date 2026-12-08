package com.asmahood.sous.ui.kitchen

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import java.time.LocalDate
import com.asmahood.sous.ui.components.UndoableAction
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class AdjustUndoTest {

    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    private fun message(action: AdjustAction, name: String = "Milk", low: Boolean = false) =
        AdjustDone(action, name, low, "id-1").toUndoable(resources, Locale.ENGLISH)

    @Test
    fun `each change reads as what it did`() {
        assertEquals(UndoableAction("Used 200 g of milk", "id-1"), message(AdjustAction.UsedSome("200 g")))
        assertEquals("Used all milk", message(AdjustAction.UsedAll).message)
        assertEquals("Milk set to 500 g", message(AdjustAction.SetAmount("500 g")).message)
        assertEquals("Flour set to Low", message(AdjustAction.SetLevel(Level.LOW), name = "Flour").message)
    }

    @Test
    fun `an amount counted in the item itself doesn't name it twice`() {
        assertEquals("Used 2 carrot", message(AdjustAction.UsedSome("2 carrot", namesItem = true), name = "Carrot").message)
    }

    @Test
    fun `a throw-out reads as what was thrown out and why`() {
        val chicken = "Chicken"
        assertEquals("Threw out 200 g of chicken (spoiled)", message(AdjustAction.ThrewOut("200 g", DiscardReason.SPOILED), name = chicken).message)
        assertEquals("Threw out all chicken (expired)", message(AdjustAction.ThrewOut(null, DiscardReason.EXPIRED), name = chicken).message)
        assertEquals("Threw out 2 carrot (other)", message(AdjustAction.ThrewOut("2 carrot", DiscardReason.OTHER, namesItem = true), name = "Carrot").message)
        assertEquals("Threw out olive oil (expired)", message(AdjustAction.ThrewOut(null, DiscardReason.EXPIRED, level = true), name = "Olive oil").message)
        assertEquals(
            "Threw out olive oil (spoiled). Olive oil is running low.",
            message(AdjustAction.ThrewOut(null, DiscardReason.SPOILED, level = true), name = "Olive oil", low = true).message,
        )
    }

    @Test
    fun `eating reads as the portions eaten`() {
        fun ate(portions: Double, name: String = "Chili") = ateDone(name, portions, "id-2").toUndoable(resources, Locale.ENGLISH)
        assertEquals(UndoableAction("Ate 1 portion of chili", "id-2"), ate(1.0))
        assertEquals("Ate ½ portion of chili", ate(0.5).message)
        assertEquals("Ate 1½ portions of chili", ate(1.5).message)
        assertEquals("Ate 2 portions of chili", ate(2.0).message)
        assertEquals("Ate 1 portion of BBQ ribs", ate(1.0, name = "BBQ ribs").message)
    }

    @Test
    fun `a leftover's portions are counted`() {
        fun portions(amount: String, value: Double) =
            message(AdjustAction.ThrewOut(amount, DiscardReason.SPOILED, portions = value), name = "Chili").message
        assertEquals("Threw out 1 portion of chili (spoiled)", portions("1", 1.0))
        assertEquals("Threw out 2 portions of chili (spoiled)", portions("2", 2.0))
        assertEquals("Threw out ½ portion of chili (spoiled)", portions("½", 0.5))
        assertEquals("Threw out 1½ portions of chili (spoiled)", portions("1½", 1.5))
        assertEquals("Threw out all chili (other)", message(AdjustAction.ThrewOut(null, DiscardReason.OTHER), name = "Chili").message)
    }

    @Test
    fun `a move reads as what moved where, and its new use-by`() {
        val today = LocalDate.of(2026, 12, 7)
        fun moved(action: AdjustAction.Moved, name: String = "Chicken thighs") =
            AdjustDone(action, name, false, "id-1").toUndoable(resources, Locale.ENGLISH, today).message
        val feb = LocalDate.of(2027, 2, 7)
        val jan = LocalDate.of(2026, 12, 20)
        assertEquals("Moved chicken thighs to the freezer · use by 20 Dec", moved(AdjustAction.Moved(null, Location.FREEZER, jan)))
        assertEquals("Moved chicken thighs to the freezer · use by 7 Feb 2027", moved(AdjustAction.Moved(null, Location.FREEZER, feb)))
        assertEquals("Moved 250 g of chicken thighs to the freezer · use by 20 Dec", moved(AdjustAction.Moved("250 g", Location.FREEZER, jan)))
        assertEquals("Moved 2 can to the fridge · use by 20 Dec", moved(AdjustAction.Moved("2 can", Location.FRIDGE, jan, namesItem = true), name = "Can"))
        assertEquals("Moved 1 portion of chili to the freezer · use by 20 Dec", moved(AdjustAction.Moved("1", Location.FREEZER, jan, portions = 1.0), name = "Chili"))
        assertEquals("Moved vinegar to the pantry", moved(AdjustAction.Moved(null, Location.PANTRY, null), name = "Vinegar"))
    }

    @Test
    fun `running low is said after the change`() {
        assertEquals("Used 200 g of milk. Milk is running low.", message(AdjustAction.UsedSome("200 g"), low = true).message)
    }

    @Test
    fun `a name is lower-cased mid-sentence unless it starts with an acronym`() {
        assertEquals("canned tomatoes", nameInSentence("Canned tomatoes", Locale.ENGLISH))
        assertEquals("BBQ sauce", nameInSentence("BBQ sauce", Locale.ENGLISH))
        assertEquals("X", nameInSentence("X", Locale.ENGLISH))
    }
}
