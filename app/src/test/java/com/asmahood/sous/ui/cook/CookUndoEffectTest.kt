package com.asmahood.sous.ui.cook

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.data.cook.CookUndoStore
import com.asmahood.sous.data.cook.PendingCookUndo
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The shell's cook Undo snackbar, which also says when the cook's note couldn't be saved (#45). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rGB")
class CookUndoEffectTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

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
}
