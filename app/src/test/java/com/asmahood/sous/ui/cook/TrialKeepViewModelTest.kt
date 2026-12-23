package com.asmahood.sous.ui.cook

import com.asmahood.sous.data.cook.TrialSeasoning
import com.asmahood.sous.data.cook.TrialSeasoningStore
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.testing.SousJUnitRunner
import com.asmahood.sous.ui.recipes.FakeRecipeRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** "Keep it in your library?" after cooking with a trial seasoning (#389). */
@RunWith(SousJUnitRunner::class)
class TrialKeepViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val store = TrialSeasoningStore()
    private val recipes = FakeRecipeRepository()
    private val viewModel by lazy { TrialKeepViewModel(store, recipes) }

    private val tandoori = TrialSeasoning(1, "AI tandoori", "Roast chicken")
    private val glaze = TrialSeasoning(2, "AI maple glaze", "Carrots")

    private fun settle() = mainDispatcherRule.dispatcher.scheduler.runCurrent()

    @Test
    fun `asks about each trial cooked, one at a time, and Keep puts it in the library`() {
        store.offer(listOf(tandoori, glaze))
        settle()
        assertEquals(tandoori, viewModel.asking.value)

        viewModel.onKeep(tandoori)
        settle()

        assertEquals(listOf(1L to LibraryStatus.LIBRARY), recipes.libraryStatusChanges)
        assertEquals(glaze, viewModel.asking.value)
    }

    @Test
    fun `Discard hides it but keeps it`() {
        store.offer(listOf(tandoori))
        settle()

        viewModel.onDiscard(tandoori)
        settle()

        assertEquals(listOf(1L to LibraryStatus.DISCARDED), recipes.libraryStatusChanges)
        assertNull(viewModel.asking.value)
    }

    @Test
    fun `dismissing leaves it a trial and doesn't ask again`() {
        store.offer(listOf(tandoori))
        settle()

        viewModel.onDismiss(tandoori)
        store.offer(emptyList())
        settle()

        assertEquals(emptyList<Pair<Long, LibraryStatus>>(), recipes.libraryStatusChanges)
        assertNull(viewModel.asking.value)
    }

    @Test
    fun `a trial already waiting isn't asked about twice`() {
        store.offer(listOf(tandoori))
        store.offer(listOf(tandoori, glaze))
        assertEquals(listOf(tandoori, glaze), store.pending.value)
    }
}
