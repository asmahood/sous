package com.asmahood.sous.ui.importer

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.theme.SousTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The Import from photos sheet's states (#17 AC1, AC5). */
@RunWith(SousTestRunner::class)
class PhotoImportSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun string(id: Int, vararg args: Any) = context.getString(id, *args)

    private val calls = mutableListOf<String>()

    private fun show(sheet: PhotoImportSheet, notice: Boolean = false, canTakePhoto: Boolean = true) {
        composeRule.setContent {
            SousTheme {
                PhotoImportSheetView(
                    sheet,
                    notice,
                    canTakePhoto,
                    PhotoImportActions(
                        onTakePhoto = { calls += "take" },
                        onChoosePhotos = { calls += "choose" },
                        onRemovePage = { calls += "remove($it)" },
                        onRead = { calls += "read" },
                        onCancel = { calls += "cancel" },
                        onEnterManually = { calls += "manual" },
                        onDismiss = { calls += "dismiss" },
                        onNoticeAccept = { calls += "accept" },
                        onNoticeDismiss = { calls += "notNow" },
                    ),
                )
            }
        }
    }

    private val twoPages = PhotoImportSheet.Pages(listOf(byteArrayOf(1), byteArrayOf(2)))

    @Test
    fun `with no pages yet Read recipe waits for one`() {
        show(PhotoImportSheet.Pages(emptyList()))

        composeRule.onNodeWithText(string(R.string.photo_import_read)).assertIsNotEnabled()
        composeRule.onNodeWithText(string(R.string.photo_import_take)).performClick()
        composeRule.onNodeWithText(string(R.string.photo_import_choose)).performClick()

        composeRule.runOnIdle { assertEquals(listOf("take", "choose"), calls) }
    }

    @Test
    fun `pages show in order, each removable, and Read recipe reads them`() {
        show(twoPages)

        composeRule.onAllNodesWithTag(PHOTO_IMPORT_PAGE_TAG).assertCountEquals(2)
        composeRule.onNodeWithContentDescription(string(R.string.photo_import_remove_page, 2)).performClick()
        composeRule.onNodeWithText(string(R.string.photo_import_read)).assertIsEnabled().performClick()

        composeRule.runOnIdle { assertEquals(listOf("remove(1)", "read"), calls) }
    }

    @Test
    fun `at six pages no more can be added`() {
        show(PhotoImportSheet.Pages(List(PhotoImportSheet.MAX_PAGES) { byteArrayOf(it.toByte()) }))

        val full = context.resources.getQuantityString(R.plurals.photo_import_full, PhotoImportSheet.MAX_PAGES, PhotoImportSheet.MAX_PAGES)
        composeRule.onNodeWithText(full).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.photo_import_take)).assertIsNotEnabled()
        composeRule.onNodeWithText(string(R.string.photo_import_choose)).assertIsNotEnabled()
    }

    @Test
    fun `without a camera only Choose photos shows`() {
        show(twoPages, canTakePhoto = false)

        composeRule.onNodeWithText(string(R.string.photo_import_take)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.photo_import_choose)).assertIsDisplayed()
    }

    @Test
    fun `a photo that couldn't be read says so`() {
        show(twoPages.copy(problem = PhotoImportSheet.PageProblem.UNREADABLE))

        composeRule.onNodeWithText(string(R.string.photo_import_unreadable)).assertIsDisplayed()
    }

    @Test
    fun `reading names the model and can be cancelled`() {
        show(PhotoImportSheet.Asking("Gemini"))

        composeRule.onNodeWithText(string(R.string.photo_import_asking, "Gemini")).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.action_cancel)).performClick()

        composeRule.runOnIdle { assertEquals(listOf("cancel"), calls) }
    }

    @Test
    fun `a failed read offers Try again and Enter it myself`() {
        show(PhotoImportSheet.Failed)

        composeRule.onNodeWithText(string(R.string.photo_import_failed)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.recipe_ai_substitute_try_again)).performClick()
        composeRule.onNodeWithText(string(R.string.photo_import_manual)).performClick()

        composeRule.runOnIdle { assertEquals(listOf("read", "manual"), calls) }
    }

    @Test
    fun `AI unavailable says why and still lets the recipe be entered by hand`() {
        show(PhotoImportSheet.Unavailable(R.string.ai_unavailable_offline))

        composeRule.onNodeWithText(string(R.string.ai_unavailable_offline)).assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.photo_import_manual)).performClick()

        composeRule.runOnIdle { assertEquals(listOf("manual"), calls) }
    }

    @Test
    fun `the cloud notice shows over the sheet`() {
        show(twoPages, notice = true)

        composeRule.onNodeWithText(string(R.string.gemini_notice_turn_on)).performClick()

        composeRule.runOnIdle { assertEquals(listOf("accept"), calls) }
    }
}
