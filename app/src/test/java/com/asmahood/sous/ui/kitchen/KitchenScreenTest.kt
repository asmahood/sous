package com.asmahood.sous.ui.kitchen

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.asmahood.sous.R
import com.asmahood.sous.data.inventory.UseSoonCount
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en")
class KitchenScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    // A Monday.
    private val today = LocalDate.of(2026, 12, 7)

    private val selectedTabs = mutableListOf<KitchenTab>()
    private val toggled = mutableListOf<String>()
    private var addTaps = 0
    private val opened = mutableListOf<Long>()
    private val sorts = mutableListOf<KitchenSort>()
    private val queries = mutableListOf<String>()
    private var searchOpens = 0
    private var searchCloses = 0
    private var bulkAddTaps = 0
    private var useSoonTaps = 0

    private fun show(
        state: KitchenUiState,
        addItem: Boolean = false,
        query: String = state.query,
        bulkAdd: Boolean = false,
        useSoon: Boolean = false,
    ) {
        composeRule.setContent {
            SousTheme {
                KitchenScreen(
                    state = state,
                    onSelectTab = { selectedTabs += it },
                    onToggleExpanded = { toggled += it },
                    onAddItem = if (addItem) ({ addTaps++ }) else null,
                    onOpenItem = { opened += it },
                    query = query,
                    onQueryChange = { queries += it },
                    onOpenSearch = { searchOpens++ },
                    onCloseSearch = { searchCloses++ },
                    onSortChange = { sorts += it },
                    onBulkAdd = if (bulkAdd) ({ bulkAddTaps++ }) else null,
                    onOpenUseSoon = if (useSoon) ({ useSoonTaps++ }) else null,
                )
            }
        }
    }

    private fun useBy(daysLeft: Long): UseByDisplay {
        val date = today.plusDays(daysLeft)
        return UseByDisplay(UseByStatus.of(date, today, 2), UseByLabel.of(date, today)!!)
    }

    private fun ingredient(
        name: String,
        quantity: Quantity = Quantity.Amount("500 g"),
        useBy: UseByDisplay? = null,
        location: Location? = null,
        batches: List<BatchRow> = emptyList(),
        expanded: Boolean = false,
        itemId: Long? = if (batches.size > 1) null else 1,
        opened: Boolean = false,
        lowOnStock: Boolean = false,
    ) = KitchenRow.Ingredient("ingredient-$name", name, location, quantity, useBy, batches, expanded, itemId, opened, lowOnStock)

    private fun loaded(vararg rows: KitchenRow, tab: KitchenTab = KitchenTab.ALL) = KitchenUiState(
        isLoaded = true,
        selected = tab,
        sections = if (rows.isEmpty()) emptyList() else listOf(KitchenSection("section-all", null, rows.toList())),
    )

    @Test
    fun `a keep-stocked ingredient below its minimum shows a Low pill after its amount`() {
        show(loaded(ingredient("Milk", quantity = Quantity.Amount("500 ml"), location = Location.FRIDGE, lowOnStock = true)))

        composeRule.onNodeWithText("500 ml").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.kitchen_low_on_stock_description)).assertIsDisplayed()
        composeRule.onNodeWithText("· Fridge").assertIsDisplayed()
    }

    @Test
    fun `a reserved row says how much is held and for when, its batches too`() {
        val batches = listOf(
            BatchRow(10, Quantity.Amount("300 g"), null, opened = false, reserved = ReservedSummary.OneMeal("300 g", today.plusDays(3), today)),
            BatchRow(11, Quantity.Amount("500 g"), null, opened = false),
        )
        show(
            loaded(
                ingredient("Chicken", quantity = Quantity.Amount("800 g"), batches = batches, expanded = true)
                    .copy(reserved = ReservedSummary.SeveralMeals("450 g", 2)),
                ingredient("Beef").copy(reserved = ReservedSummary.OneMeal("200 g", today.plusDays(1), today)),
            ),
        )

        composeRule.onNodeWithText("450 g reserved for 2 meals").assertIsDisplayed()
        composeRule.onNodeWithText("300 g reserved for Thu").assertIsDisplayed()
        composeRule.onNodeWithText("200 g reserved for tomorrow").assertIsDisplayed()
    }

    @Test
    fun `a level item at Low reads Low as its amount, with no pill`() {
        show(loaded(ingredient("Olive oil", quantity = Quantity.AtLevel(Level.LOW), location = Location.PANTRY)))

        composeRule.onNodeWithText("Low · Pantry").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.kitchen_low_on_stock_description)).assertDoesNotExist()
    }

    @Test
    fun `an expanded low ingredient shows the pill once, not on its batches`() {
        val batches = listOf(
            BatchRow(10, Quantity.Amount("100 g"), null, opened = false),
            BatchRow(11, Quantity.Amount("150 g"), null, opened = false),
        )
        show(loaded(ingredient("Chicken", quantity = Quantity.Amount("250 g"), batches = batches, expanded = true, lowOnStock = true)))

        composeRule.onAllNodesWithContentDescription(context.getString(R.string.kitchen_low_on_stock_description)).assertCountEquals(1)
        composeRule.onNodeWithText("100 g").assertIsDisplayed()
    }

    @Test
    fun `tabs switch location`() {
        show(loaded(tab = KitchenTab.FRIDGE))

        composeRule.onNode(hasText(context.getString(R.string.location_fridge)) and hasClickAction()).assertIsSelected()
        composeRule.onNodeWithText(context.getString(R.string.location_pantry)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.kitchen_tab_all)).performClick()

        assertEquals(listOf(KitchenTab.PANTRY, KitchenTab.ALL), selectedTabs)
    }

    @Test
    fun `each tab has its own empty state`() {
        assertEquals(KitchenTab.entries.size, KitchenTab.entries.map { it.emptyTitle }.toSet().size)
        show(loaded(tab = KitchenTab.FREEZER))

        composeRule.onNodeWithText(context.getString(R.string.kitchen_empty_freezer_title)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.kitchen_empty_body)).assertIsDisplayed()
    }

    @Test
    fun `use-by labels are worded relative to today`() {
        val wording = mutableListOf<String>()
        composeRule.setContent {
            listOf(0L, 1, 3, 9, -1, -3).forEach { wording += useByText(useBy(it).label) }
        }
        composeRule.waitForIdle()

        assertEquals(
            listOf(
                "Use by today",
                "Use by tomorrow",
                "Use by Thu · 3 days",
                "Use by 16 Dec · 9 days",
                "Expired yesterday",
                "Expired 3 days ago",
            ),
            wording,
        )
    }

    @Test
    fun `a use-by in another year shows the year, one later this year doesn't`() {
        val wording = mutableListOf<String>()
        composeRule.setContent {
            wording += useByText(useBy(360).label)
            wording += useByText(useBy(24).label)
            val newYear = LocalDate.of(2027, 1, 1)
            wording += useByText(UseByLabel.of(newYear, LocalDate.of(2026, 12, 25))!!)
        }
        composeRule.waitForIdle()

        assertEquals(
            listOf("Use by 2 Dec 2027 · 360 days", "Use by 31 Dec · 24 days", "Use by 1 Jan 2027 · 7 days"),
            wording,
        )
    }

    @Test
    fun `use-by dates read as day and month, with the weekday or year when asked`() {
        val date = LocalDate.of(2027, 1, 6)
        assertEquals("6 Jan", useByDateText(date, withYear = false, locale = Locale.ENGLISH))
        assertEquals("6 Jan 2027", useByDateText(date, withYear = true, locale = Locale.ENGLISH))
        assertEquals("Wed 6 Jan", useByDateText(date, withYear = false, locale = Locale.ENGLISH, withWeekday = true))
        assertEquals("Wed 6 Jan 2027", useByDateText(date, withYear = true, locale = Locale.ENGLISH, withWeekday = true))
    }

    @Test
    fun `use soon and expired have a status icon`() {
        show(loaded(ingredient("A", useBy = useBy(1)), ingredient("B", useBy = useBy(-1))))

        composeRule.onNodeWithContentDescription(context.getString(R.string.kitchen_use_soon)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.kitchen_expired)).assertIsDisplayed()
    }

    @Test
    fun `rows show the amount or level, and the location on All`() {
        show(
            loaded(
                ingredient("Flour", Quantity.Amount("1.5 kg"), location = Location.PANTRY),
                ingredient("Salt", Quantity.AtLevel(Level.OUT), location = Location.PANTRY),
            ),
        )

        composeRule.onNodeWithText("1.5 kg · Pantry").assertIsDisplayed()
        composeRule.onNodeWithText("Out · Pantry").assertIsDisplayed()
    }

    @Test
    fun `leftovers show a badge and their portions`() {
        show(
            loaded(
                KitchenRow.Leftover("leftover-1", "Chili", null, "2", useBy(2), itemId = 1),
                KitchenRow.Leftover("leftover-2", "Soup", null, "1", null, itemId = 2),
            ),
        )

        composeRule.onNodeWithText("Chili").assertIsDisplayed()
        composeRule.onNodeWithText("2 portions").assertIsDisplayed()
        composeRule.onNodeWithText("1 portion").assertIsDisplayed()
        composeRule.onAllNodesWithText(context.getString(R.string.kitchen_leftovers_badge)).assertCountEquals(2)
    }

    @Test
    fun `prepared items show a Made ahead badge, their level and location, and open on tap`() {
        show(
            KitchenUiState(
                isLoaded = true,
                sections = listOf(
                    KitchenSection(
                        "section-made-ahead",
                        SectionHeader.MadeAhead,
                        listOf(KitchenRow.Prepared("prepared-7", "Smoky BBQ rub", Location.PANTRY, Level.FULL, useBy(170), itemId = 7)),
                    ),
                ),
            ),
        )

        composeRule.onAllNodesWithText(context.getString(R.string.kitchen_made_ahead_badge)).assertCountEquals(2)
        composeRule.onNodeWithText("Full · Pantry").assertIsDisplayed()
        composeRule.onNodeWithText("Smoky BBQ rub").performClick()

        assertEquals(listOf(7L), opened)
    }

    @Test
    fun `several batches show their count and expand on tap`() {
        val batches = listOf(
            BatchRow(1, Quantity.Amount("400 g"), useBy(-1), opened = true),
            BatchRow(2, Quantity.Amount("800 g"), useBy(3), opened = false),
        )
        show(loaded(ingredient("Chicken", Quantity.Amount("1.2 kg"), useBy(-1), batches = batches)))

        composeRule.onNodeWithText("1.2 kg · 2 batches").assertIsDisplayed()
        composeRule.onNodeWithText("400 g · Opened").assertDoesNotExist()
        composeRule.onNodeWithText("Chicken").performClick()

        assertEquals(listOf("ingredient-Chicken"), toggled)
    }

    @Test
    fun `an expanded row lists each batch`() {
        val batches = listOf(
            BatchRow(1, Quantity.Amount("400 g"), useBy(-1), opened = true),
            BatchRow(2, Quantity.Amount("800 g"), useBy(3), opened = false),
        )
        show(loaded(ingredient("Chicken", Quantity.Amount("1.2 kg"), useBy(-1), batches = batches, expanded = true)))

        composeRule.onNodeWithText("400 g · Opened").assertIsDisplayed()
        composeRule.onNodeWithText("800 g").assertIsDisplayed()
        composeRule.onNodeWithText("Use by Thu · 3 days").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.kitchen_hide_batches)).assertIsDisplayed()
    }

    @Test
    fun `a single-item row opens its item and a grouped row expands instead`() {
        val batches = listOf(
            BatchRow(21, Quantity.Amount("400 g"), useBy(-1), opened = true),
            BatchRow(22, Quantity.Amount("800 g"), useBy(3), opened = false),
        )
        show(
            loaded(
                ingredient("Flour", itemId = 11),
                ingredient("Chicken", Quantity.Amount("1.2 kg"), batches = batches),
                KitchenRow.Leftover("leftover-12", "Chili", null, "2", null, itemId = 12),
            ),
        )

        composeRule.onNodeWithText("Flour").performClick()
        composeRule.onNodeWithText("Chili").performClick()
        composeRule.onNodeWithText("Chicken").performClick()

        assertEquals(listOf(11L, 12L), opened)
        assertEquals(listOf("ingredient-Chicken"), toggled)
    }

    @Test
    fun `a batch of an expanded row opens that batch`() {
        val batches = listOf(
            BatchRow(21, Quantity.Amount("400 g"), useBy(-1), opened = true),
            BatchRow(22, Quantity.Amount("800 g"), useBy(3), opened = false),
        )
        show(loaded(ingredient("Chicken", Quantity.Amount("1.2 kg"), batches = batches, expanded = true)))

        composeRule.onNodeWithText("800 g").performClick()

        assertEquals(listOf(22L), opened)
    }

    @Test
    fun `an opened single item says so`() {
        show(
            loaded(
                ingredient("Ketchup", Quantity.AtLevel(Level.LOW), location = Location.FRIDGE, opened = true),
                ingredient("Salsa", Quantity.Amount("400 ml"), opened = false),
            ),
        )

        composeRule.onNodeWithText("Low · Opened · Fridge").assertIsDisplayed()
        composeRule.onNodeWithText("400 ml").assertIsDisplayed()
    }

    @Test
    fun `add item is hidden without a destination`() {
        show(loaded())

        composeRule.onNodeWithText(context.getString(R.string.kitchen_action_add_item), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `add item shows when wired`() {
        show(loaded(), addItem = true)

        // The extended FAB keeps its label out of the merged tree, so click the label itself.
        composeRule.onNodeWithText(context.getString(R.string.kitchen_action_add_item), useUnmergedTree = true).performClick()
        assertEquals(1, addTaps)
    }
    @Test
    @Config(qualifiers = "+w411dp-h891dp")
    fun `category sort shows section headers in order`() {
        show(
            KitchenUiState(
                isLoaded = true,
                sections = listOf(
                    KitchenSection("section-leftovers", SectionHeader.Leftovers, listOf(KitchenRow.Leftover("leftover-1", "Chili", null, "2", null, 1))),
                    KitchenSection("section-category-2", SectionHeader.Category("Produce"), listOf(ingredient("Apples"))),
                    KitchenSection("section-category-1", SectionHeader.Category("Meat"), listOf(ingredient("Chicken"))),
                ),
            ),
        )

        fun header(text: String) = hasText(text) and isHeading()
        val nodes = listOf(
            header(context.getString(R.string.kitchen_section_leftovers)),
            hasText("Chili") and hasClickAction(),
            header("Produce"),
            hasText("Apples"),
            header("Meat"),
            hasText("Chicken"),
        )
        val tops = nodes.map { composeRule.onNode(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top }
        assertEquals(tops.sorted(), tops)
    }

    @Test
    fun `the sort menu marks the current order and picks another`() {
        show(loaded(ingredient("Apples")).copy(sort = KitchenSort.CATEGORY))

        composeRule.onNodeWithContentDescription(context.getString(R.string.kitchen_action_sort)).performClick()
        composeRule.onNodeWithText(context.getString(R.string.kitchen_sort_category)).assertIsSelected()
        composeRule.onNodeWithText(context.getString(R.string.kitchen_sort_use_by)).assertIsNotSelected().performClick()

        assertEquals(listOf(KitchenSort.USE_BY), sorts)
        composeRule.onNodeWithText(context.getString(R.string.kitchen_sort_use_by)).assertDoesNotExist()
    }

    @Test
    fun `the search action opens search`() {
        show(loaded(ingredient("Apples")))

        composeRule.onNodeWithContentDescription(context.getString(R.string.kitchen_action_search)).performClick()

        assertEquals(1, searchOpens)
    }

    @Test
    fun `while searching, typing, clearing and back reach the view model`() {
        show(loaded(ingredient("Chicken")).copy(searching = true, query = "chi"), query = "chi")

        composeRule.onNodeWithText(context.getString(R.string.tab_kitchen)).assertDoesNotExist()
        composeRule.onNode(hasSetTextAction()).performTextReplacement("chick")
        composeRule.onNodeWithContentDescription(context.getString(R.string.action_clear_search)).performClick()
        composeRule.onNodeWithContentDescription(context.getString(R.string.kitchen_action_close_search)).performClick()

        assertEquals(listOf("chick", ""), queries)
        assertEquals(1, searchCloses)
    }

    @Test
    fun `search results still open items and keep add item`() {
        show(loaded(ingredient("Chicken", itemId = 7)).copy(searching = true, query = "chi"), addItem = true, query = "chi")

        composeRule.onNodeWithText("Chicken").performClick()

        assertEquals(listOf(7L), opened)
        composeRule.onNodeWithText(context.getString(R.string.kitchen_action_add_item), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `no matches names the search instead of the empty kitchen`() {
        show(loaded(tab = KitchenTab.FRIDGE).copy(searching = true, query = "saffron"), query = "saffron")

        composeRule.onNodeWithText(context.getString(R.string.kitchen_no_matches_title, "saffron")).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.kitchen_no_matches_body)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.kitchen_empty_fridge_title)).assertDoesNotExist()
    }
    @Test
    fun `a new search starts the list at the top`() {
        val rows = (1..30).map { ingredient("Item $it", itemId = it.toLong()) }
        var state by mutableStateOf(loaded(*rows.toTypedArray()).copy(searching = true, query = "item"))
        composeRule.setContent {
            SousTheme {
                KitchenScreen(state = state, onSelectTab = {}, onToggleExpanded = {}, onAddItem = null, onOpenItem = {})
            }
        }
        composeRule.onNode(hasScrollToIndexAction()).performScrollToIndex(25)
        composeRule.onNodeWithText("Item 1").assertDoesNotExist()

        state = state.copy(query = "")

        composeRule.onNodeWithText("Item 1").assertIsDisplayed()
    }

    @Test
    fun `bulk add is in the top bar and on an empty kitchen`() {
        show(loaded(), bulkAdd = true)

        composeRule.onNodeWithContentDescription(context.getString(R.string.kitchen_action_bulk_add)).performClick()
        composeRule.onNode(hasText(context.getString(R.string.kitchen_action_bulk_add)) and hasClickAction()).performClick()

        assertEquals(2, bulkAddTaps)
    }

    @Test
    fun `bulk add is hidden without a callback`() {
        show(loaded())

        composeRule.onNodeWithContentDescription(context.getString(R.string.kitchen_action_bulk_add)).assertDoesNotExist()
        composeRule.onNodeWithText(context.getString(R.string.kitchen_action_bulk_add)).assertDoesNotExist()
    }

    @Test
    fun `the empty state has no bulk add button once the kitchen has items`() {
        show(loaded(ingredient("Rice")), bulkAdd = true)

        composeRule.onNodeWithText(context.getString(R.string.kitchen_action_bulk_add)).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(context.getString(R.string.kitchen_action_bulk_add)).assertIsDisplayed()
    }

    private val count = UseSoonCount(useSoon = 3, pastUseBy = 1)
    private val countText get() = "3 to use soon · 1 past its use-by"

    @Test
    fun `the banner shows the use-soon count and opens use soon`() {
        show(loaded(ingredient("Rice")).copy(useSoon = count), useSoon = true)

        composeRule.onNodeWithText(countText).assertIsDisplayed().performClick()

        assertEquals(1, useSoonTaps)
    }

    @Test
    fun `the banner says only the part that isn't zero`() {
        show(loaded(ingredient("Rice")).copy(useSoon = UseSoonCount(useSoon = 0, pastUseBy = 2)), useSoon = true)

        composeRule.onNodeWithText("2 past their use-by").assertIsDisplayed()
    }

    @Test
    fun `the banner shows over an empty location`() {
        show(loaded(tab = KitchenTab.FREEZER).copy(useSoon = count), useSoon = true)

        composeRule.onNodeWithText(countText).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.kitchen_empty_freezer_title)).assertIsDisplayed()
    }

    @Test
    fun `no banner when nothing needs using soon`() {
        show(loaded(ingredient("Rice")), useSoon = true)

        composeRule.onNodeWithText("to use soon", substring = true).assertDoesNotExist()
    }

    @Test
    fun `no banner while searching`() {
        show(loaded(ingredient("Rice")).copy(useSoon = count, searching = true), useSoon = true)

        composeRule.onNodeWithText(countText).assertDoesNotExist()
    }

    @Test
    fun `no banner without a callback`() {
        show(loaded(ingredient("Rice")).copy(useSoon = count))

        composeRule.onNodeWithText(countText).assertDoesNotExist()
    }
}
