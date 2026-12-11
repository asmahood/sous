package com.asmahood.sous.ui.today

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.ui.components.NOTE_FIELD_TAG
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The rating card's Add a note (#45 AC1). On its own rather than in TodayScreenTest, whose
 * 2000dp-tall window keeps a dialog's text field from ever idling under Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-rGB")
class RatingCardNoteTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun text(id: Int, vararg args: Any) = composeRule.onNodeWithText(context.getString(id, *args))

    @Test
    fun `Add a note gives the note to the card, which stays for its rating`() {
        val notes = mutableListOf<String>()
        val rated = mutableListOf<Map<Long, Rating>>()
        composeRule.setContent {
            SousTheme {
                RatingCard(
                    RatingCard(7, "Chili", RatingDish(70, "Chili"), emptyList(), noteRecipeId = 70),
                    onRate = { rated += it },
                    onDismiss = {},
                    busy = false,
                    onAddNote = { notes += it },
                )
            }
        }

        text(R.string.today_rating_add_note).performClick()
        text(R.string.note_add_to_title, "Chili").assertIsDisplayed()
        composeRule.onNodeWithTag(NOTE_FIELD_TAG).performTextInput("Less cumin ")
        text(R.string.action_save).performClick()

        assertEquals(listOf("Less cumin"), notes)
        assertTrue(rated.isEmpty())
        text(R.string.note_add_to_title, "Chili").assertDoesNotExist()
        text(R.string.today_rating_title, "Chili").assertIsDisplayed()
    }
}
