package com.asmahood.sous.ui.today

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.asmahood.sous.notifications.digest.DigestLine
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The digest prompt and fallback card at the top of Today (#52 AC7). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h2000dp")
class TodayDigestCardTest {

    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun show(digest: TodayDigest) {
        compose.setContent {
            SousTheme {
                TodayScreen(
                    state = TodayUiState.NoRecipes,
                    useSoon = null,
                    onOpenUseSoon = {},
                    onFilter = {},
                    onToggleExpanded = {},
                    onOpenRecipe = {},
                    onNewRecipe = {},
                    digest = TodayDigestUi(
                        digest = digest,
                        onAllow = { calls += "allow" },
                        onNotNow = { calls += "not now" },
                        onOpen = { calls += "open" },
                        onDismiss = { calls += "dismiss" },
                    ),
                )
            }
        }
    }

    @Test
    fun `the prompt explains the digest before asking`() {
        show(TodayDigest.Prompt(LocalTime.of(17, 0)))

        compose.onNodeWithText("Each day at 5:00", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Allow notifications").performClick()
        compose.onNodeWithText("Not now").performClick()

        assertEquals(listOf("allow", "not now"), calls)
    }

    @Test
    fun `the card shows the digest's lines and opens the digest screen`() {
        show(
            TodayDigest.Card(
                listOf(
                    DigestLine.Tonight(listOf("Tray bake chicken"), leftovers = false),
                    DigestLine.Thaw(listOf("Salmon")),
                ),
            ),
        )

        compose.onNodeWithText("Daily digest").assertIsDisplayed()
        compose.onNodeWithText("Thaw for tomorrow: Salmon").assertIsDisplayed()
        compose.onNodeWithText("Tonight: Tray bake chicken").performClick()
        compose.onNodeWithContentDescription("Dismiss").performClick()

        assertEquals(listOf("open", "dismiss"), calls)
    }

    @Test
    fun `hidden shows neither`() {
        show(TodayDigest.Hidden)

        compose.onNodeWithText("Daily digest").assertDoesNotExist()
    }
}
