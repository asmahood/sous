package com.asmahood.sous.ui.components

import android.content.Context
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UndoSnackbarTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val undo get() = context.getString(R.string.action_undo)

    private var action by mutableStateOf<UndoableAction?>(null)
    private val undone = mutableListOf<String>()
    private var dismissals = 0

    @Before
    fun setUp() {
        composeRule.setContent {
            SousTheme {
                val hostState = remember { SnackbarHostState() }
                SnackbarHost(hostState)
                UndoSnackbarEffect(
                    action = action,
                    snackbarHostState = hostState,
                    onUndo = { undone += it },
                    onDismissed = {
                        dismissals++
                        action = null
                    },
                )
            }
        }
    }

    @Test
    fun `shows what the action did with an Undo button`() {
        action = UndoableAction("Used all milk", "a1")

        composeRule.onNodeWithText("Used all milk").assertIsDisplayed()
        composeRule.onNodeWithText(undo).assertIsDisplayed()
        assertEquals(emptyList<String>(), undone)
        assertEquals(0, dismissals)
    }

    @Test
    fun `tapping Undo undoes that action once and dismisses the snackbar`() {
        action = UndoableAction("Used all milk", "a1")

        composeRule.onNodeWithText(undo).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("a1"), undone)
        assertEquals(1, dismissals)
        composeRule.onNodeWithText("Used all milk").assertDoesNotExist()
    }

    @Test
    fun `timing out dismisses it without undoing`() {
        action = UndoableAction("Used all milk", "a1")
        composeRule.onNodeWithText("Used all milk").assertIsDisplayed()

        composeRule.mainClock.advanceTimeBy(11_000)
        composeRule.waitForIdle()

        assertEquals(emptyList<String>(), undone)
        assertEquals(1, dismissals)
        composeRule.onNodeWithText("Used all milk").assertDoesNotExist()
    }

    @Test
    fun `a newer action replaces the old one and only the newer one is undone`() {
        action = UndoableAction("Used all milk", "a1")
        composeRule.onNodeWithText("Used all milk").assertIsDisplayed()

        action = UndoableAction("Threw out spinach", "a2")
        composeRule.onNodeWithText("Threw out spinach").assertIsDisplayed()
        composeRule.onNodeWithText("Used all milk").assertDoesNotExist()
        assertEquals(0, dismissals)

        composeRule.onNodeWithText(undo).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("a2"), undone)
        assertEquals(1, dismissals)
    }

    @Test
    fun `clearing the action removes the snackbar`() {
        action = UndoableAction("Used all milk", "a1")
        composeRule.onNodeWithText("Used all milk").assertIsDisplayed()

        action = null
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Used all milk").assertDoesNotExist()
        assertEquals(emptyList<String>(), undone)
    }
}
