package com.asmahood.sous.ui.navigation

import android.os.Bundle
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.components.UndoableAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** The undoable result handed back to the screen underneath survives the trip through its bundle. */
@RunWith(SousTestRunner::class)
class UndoableResultBundleTest {

    @Test
    fun `an undoable action round-trips through its bundle`() {
        val action = UndoableAction("Used all of Milk", "action-42")

        assertEquals(action, action.toBundle().toUndoableAction())
    }

    @Test
    fun `both values are stored as strings`() {
        val bundle = UndoableAction("Used all of Milk", "action-42").toBundle()

        assertEquals(setOf("message", "action_id"), bundle.keySet())
        assertEquals("Used all of Milk", bundle.getString("message"))
        assertEquals("action-42", bundle.getString("action_id"))
    }

    @Test
    fun `a bundle missing either value gives no action`() {
        assertNull(Bundle().apply { putString("message", "Used all of Milk") }.toUndoableAction())
        assertNull(Bundle().apply { putString("action_id", "action-42") }.toUndoableAction())
    }
}
