package com.asmahood.sous.ui.tags

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CuisinesAndTagsScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val events = mutableListOf<String>()

    private val filipino = NameRow(20, "Filipino")
    private val weeknight = NameRow(1, "weeknight")
    private val loaded = CuisinesAndTagsUiState(isLoaded = true, cuisines = listOf(filipino), tags = listOf(weeknight))

    private fun show(state: CuisinesAndTagsUiState) {
        composeRule.setContent {
            SousTheme {
                CuisinesAndTagsScreen(
                    state = state,
                    onBack = { events += "back" },
                    onRename = { kind, row -> events += "rename $kind ${row.id}" },
                    onDelete = { kind, row -> events += "delete $kind ${row.id}" },
                    onRenameTextChange = { events += "text $it" },
                    onSaveRename = { events += "save" },
                    onConfirmMerge = { events += "merge" },
                    onCancelMerge = { events += "cancel merge" },
                    onConfirmDelete = { events += "confirm delete" },
                    onDismissDialog = { events += "dismiss" },
                )
            }
        }
    }

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    @Test
    fun `shows both sections with their rows and the seeded note`() {
        show(loaded)

        composeRule.onNode(hasText(string(R.string.title_cuisines_and_tags)) and isHeading()).assertIsDisplayed()
        composeRule.onNode(hasText(string(R.string.tags_section_cuisines)) and isHeading()).assertIsDisplayed()
        composeRule.onNode(hasText(string(R.string.tags_section_tags)) and isHeading()).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.tags_cuisines_seeded_note)).assertIsDisplayed()
        composeRule.onNodeWithText("Filipino").assertIsDisplayed()
        composeRule.onNodeWithText("weeknight").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.tags_cuisines_empty)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.tags_tags_empty)).assertDoesNotExist()
    }

    @Test
    fun `empty lists show their empty text`() {
        show(CuisinesAndTagsUiState(isLoaded = true))

        composeRule.onNodeWithText(string(R.string.tags_cuisines_empty)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.tags_tags_empty)).assertIsDisplayed()
    }

    @Test
    fun `nothing is listed until loaded`() {
        show(CuisinesAndTagsUiState(isLoaded = false))

        composeRule.onNodeWithText(string(R.string.tags_cuisines_empty)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.tags_section_tags)).assertDoesNotExist()
    }

    @Test
    fun `row buttons call back with the row and its kind`() {
        show(loaded)

        composeRule.onNodeWithContentDescription(string(R.string.tags_action_rename, "Filipino")).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.tags_action_delete, "Filipino")).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.tags_action_rename, "weeknight")).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.tags_action_delete, "weeknight")).performClick()
        composeRule.onNodeWithContentDescription(string(R.string.action_back)).performClick()

        assertEquals(
            listOf("rename CUISINE 20", "delete CUISINE 20", "rename TAG 1", "delete TAG 1", "back"),
            events,
        )
    }

    @Test
    fun `rename dialog can't save the unchanged name`() {
        show(loaded.copy(dialog = TagDialog.Rename(TagKind.TAG, weeknight, "weeknight")))

        composeRule.onNodeWithText(string(R.string.tags_rename_tag_title)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_save)).assertIsNotEnabled()
    }

    @Test
    fun `rename dialog passes typing on and saves a new name`() {
        show(loaded.copy(dialog = TagDialog.Rename(TagKind.CUISINE, filipino, "Pinoy")))

        composeRule.onNodeWithText(string(R.string.tags_rename_cuisine_title)).assertIsDisplayed()
        composeRule.onNode(hasSetTextAction()).performTextReplacement("Pinoy food")
        composeRule.onNodeWithText(string(R.string.action_save)).assertIsEnabled().performClick()

        assertEquals(listOf("text Pinoy food", "save"), events)
    }

    @Test
    fun `rename field keeps what's typed before the state catches up`() {
        // The state still holds the old text, as it does for a moment after each keystroke.
        show(loaded.copy(dialog = TagDialog.Rename(TagKind.TAG, weeknight, "weeknight")))

        composeRule.onNode(hasSetTextAction()).performTextReplacement("Batch cook")

        composeRule.onNode(hasSetTextAction()).assertTextEquals("Name", "Batch cook")
    }

    @Test
    fun `rename dialog can't save a blank name`() {
        show(loaded.copy(dialog = TagDialog.Rename(TagKind.TAG, weeknight, "  ")))

        composeRule.onNodeWithText(string(R.string.action_save)).assertIsNotEnabled()
    }

    @Test
    fun `merge dialog names both and merges or cancels`() {
        show(loaded.copy(dialog = TagDialog.ConfirmMerge(TagKind.TAG, weeknight, NameRow(2, "batch cook"), "Batch cook")))

        composeRule.onNodeWithText(string(R.string.tags_merge_title, "weeknight", "batch cook")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.tags_merge_body, "weeknight", "batch cook")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_merge)).performClick()
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()

        assertEquals(listOf("merge", "cancel merge"), events)
    }

    private fun deleteBody(kind: TagKind, count: Int): String {
        show(loaded.copy(dialog = TagDialog.Delete(kind, weeknight, count)))
        return when (count) {
            0 -> string(R.string.tags_delete_body_none)
            else -> context.resources.getQuantityString(
                if (kind == TagKind.TAG) R.plurals.tags_delete_tag_body else R.plurals.tags_delete_cuisine_body,
                count,
                count,
            )
        }
    }

    @Test
    fun `delete dialog says no recipes use it`() {
        composeRule.onNodeWithText(deleteBody(TagKind.TAG, 0)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.tags_delete_title, "weeknight")).assertIsDisplayed()
    }

    @Test
    fun `delete dialog says one recipe uses it`() {
        val body = deleteBody(TagKind.TAG, 1)
        assertEquals("1 recipe uses it. The recipe stays; only the tag is removed from it.", body)
        composeRule.onNodeWithText(body).assertIsDisplayed()
    }

    @Test
    fun `delete dialog counts several recipes, naming cuisines for a cuisine`() {
        val body = deleteBody(TagKind.CUISINE, 3)
        assertEquals("3 recipes use it. The recipes stay; only the cuisine is removed from them.", body)
        composeRule.onNodeWithText(body).assertIsDisplayed()
    }

    @Test
    fun `delete dialog deletes or cancels`() {
        show(loaded.copy(dialog = TagDialog.Delete(TagKind.TAG, weeknight, 2)))

        composeRule.onNodeWithText(string(R.string.action_delete)).performClick()
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()

        assertEquals(listOf("confirm delete", "dismiss"), events)
    }

    @Test
    fun `delete waits for the count`() {
        show(loaded.copy(dialog = TagDialog.Delete(TagKind.TAG, weeknight, recipeCount = null)))

        composeRule.onNodeWithText(string(R.string.action_delete)).assertIsNotEnabled()
    }
}
