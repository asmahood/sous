package com.asmahood.sous.ui.kitchen

import com.asmahood.sous.engine.model.Level
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which items the item screen offers Throw out and Move for. */
class AdjustOptionsTest {

    @Test
    fun `a level item at Out can't be thrown out or moved, unless it's of an always-on-hand ingredient`() {
        assertFalse(AdjustOptions.AtLevel(Level.OUT).canThrowOut)
        assertFalse(AdjustOptions.AtLevel(Level.OUT).canMove)
        assertTrue(AdjustOptions.AtLevel(Level.OUT, alwaysOnHand = true).canThrowOut)
        assertTrue(AdjustOptions.AtLevel(Level.LOW).canThrowOut)
    }
}
