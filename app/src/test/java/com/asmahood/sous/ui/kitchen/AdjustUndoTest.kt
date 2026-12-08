package com.asmahood.sous.ui.kitchen

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.engine.model.Level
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
