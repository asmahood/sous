package com.asmahood.sous.ui.cook

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.data.cook.CookUndoStore
import com.asmahood.sous.data.cook.PendingCookUndo
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.theme.SousTheme
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The shell's cook Undo snackbar, which also says when the cook's note couldn't be saved (#45). */
@RunWith(SousTestRunner::class)
@Config(qualifiers = "en-rGB")
class CookUndoEffectTest {

    @get:Rule(order = 0)
    val main = MainDispatcherRule(StandardTestDispatcher())

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<ComponentActivity>(effectContext = main.dispatcher)

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val store = CookUndoStore()
    private val viewModel = CookUndoViewModel(store, FakeCookRepository())

    private fun show() = composeRule.setContent {
        SousTheme {
            val host = remember { SnackbarHostState() }
            CookUndoEffect(host, viewModel)
            SnackbarHost(host)
        }
    }

    @Test
    fun `a cook offers its undo`() {
        show()
        store.offer(PendingCookUndo("Stew", CookFixtures.cooked()))

        composeRule.onNodeWithText(context.getString(R.string.cook_undo_msg, "Stew")).assertIsDisplayed()
    }

    @Test
    fun `a cook whose note couldn't be saved says so with its undo`() {
        show()
        store.offer(PendingCookUndo("Stew", CookFixtures.cooked(), noteFailed = true))

        composeRule.onNodeWithText(context.getString(R.string.cook_undo_msg_note_failed, "Stew")).assertIsDisplayed()
    }

    @Test
    fun `a snack made offers its undo worded as made (#368)`() {
        show()
        store.offer(PendingCookUndo("Protein balls", CookFixtures.cooked(), made = true))

        composeRule.onNodeWithText(context.getString(R.string.cook_undo_msg_made, "Protein balls")).assertIsDisplayed()
    }

    @Test
    fun `a snack made whose note couldn't be saved says so`() {
        show()
        store.offer(PendingCookUndo("Protein balls", CookFixtures.cooked(), noteFailed = true, made = true))

        composeRule.onNodeWithText(context.getString(R.string.cook_undo_msg_made_note_failed, "Protein balls")).assertIsDisplayed()
    }
}
