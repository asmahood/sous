package com.asmahood.sous.ui.recipes

import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import kotlinx.coroutines.CompletableDeferred
import com.asmahood.sous.engine.match.LineStatus
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.data.substitution.SubstitutionDraft
import com.asmahood.sous.data.substitution.SubstitutionAmount
import com.asmahood.sous.ai.SubstituteRequest
import com.asmahood.sous.ai.FakeAiProvider
import com.asmahood.sous.ai.AiSubstitutePart
import com.asmahood.sous.ai.AiSubstituteDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.data.substitution.OfflineSubstitutionRepository
import com.asmahood.sous.data.substitution.SubstitutionRepository
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import com.asmahood.sous.data.db.entity.RecipeStepEntity
import com.asmahood.sous.data.db.entity.RecipeSuitsEntity
import com.asmahood.sous.data.grocery.FakeGroceryAdds
import com.asmahood.sous.data.grocery.GroceryAdds
import com.asmahood.sous.data.grocery.OfflineGroceryAdds
import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.kitchen.KitchenFixture.Line
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.note.CookNoteRepository
import com.asmahood.sous.data.note.NoteResult
import com.asmahood.sous.data.note.OfflineCookNoteRepository
import com.asmahood.sous.data.plan.OfflinePlanRepository
import com.asmahood.sous.data.plan.PlanRepository
import com.asmahood.sous.data.plan.SetSubstitutionResult
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.substitution.SubstituteChoice
import com.asmahood.sous.data.recipe.DeleteRecipeResult
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.recipe.recipeRepository
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.testing.SousTestRunner
import com.asmahood.sous.ui.plan.MealAdded
import com.asmahood.sous.data.tag.OfflineTagRepository
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.testing.MainDispatcherRule
import com.asmahood.sous.data.db.entity.MealSubstitutionEntity
import com.asmahood.sous.ui.history.UsedSubstituteView
import com.asmahood.sous.ui.suggest.ReasonUi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The detail screen's state over a real database and the real kitchen state, so statuses come
 * from the engine. The view model, Room and the kitchen repository share one test scheduler, so
 * waits suspend on virtual time (docs/TESTING.md rule 5); runTest's timeout is the backstop.
 */
@RunWith(SousTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class RecipeDetailViewModelTest {

    @get:Rule
    val main = MainDispatcherRule(StandardTestDispatcher())

    private val f = KitchenFixture(testDispatcher = main.dispatcher)
    private val tags = OfflineTagRepository(f.db)
    private val groceryAdds = OfflineGroceryAdds(f.db, f.clock)
    private val recipes: RecipeRepository = recipeRepository(f.db, f.clock)
    private val plans: PlanRepository by lazy { OfflinePlanRepository(f.db, f.clock, f.settings, f.repository) }

    /** "Chicken dinner", serves 2: chicken 800 g (600 g in stock), 2 cloves garlic, salt to taste, salsa 100 ml, a can of tomatoes (optional). */
    private var recipeId = 0L

    @Before
    fun setUp() = runTest(main.dispatcher) {
        f.seed()
        val i = f.inventory
        recipeId = f.recipe("Chicken dinner", RecipeType.MAIN)
        f.db.recipeDao().insertIngredients(
            listOf(
                line(0, "800 g chicken thighs, skin on", i.chicken, 800.0, "g", prepNote = "skin on"),
                line(1, "2 cloves garlic, minced", i.garlic, 2.0, "clove", prepNote = "minced"),
                line(2, "salt to taste", i.salt, null, null),
                line(3, "100 ml salsa verde", i.salsa, 100.0, "ml"),
                line(4, "1 can tomatoes (optional)", i.cannedTomatoes, 1.0, null, optional = true),
            ),
        )
    }

    @After
    fun tearDown() = f.close()

    private fun line(position: Int, text: String, ingredientId: Long, amount: Double?, unit: String?, prepNote: String? = null, optional: Boolean = false) =
        RecipeIngredientEntity(
            recipeId = recipeId,
            position = position,
            originalText = text,
            ingredientId = ingredientId,
            amount = amount,
            unit = unit,
            prepNote = prepNote,
            optional = optional,
        )

    private fun viewModel(
        id: Long = recipeId,
        repository: RecipeRepository = recipes,
        saved: Map<String, Any?> = emptyMap(),
        adds: GroceryAdds = groceryAdds,
        planRepository: PlanRepository = plans,
        handle: SavedStateHandle = SavedStateHandle(mapOf("recipeId" to id) + saved),
        notes: CookNoteRepository = OfflineCookNoteRepository(f.db, f.clock),
        substitutions: SubstitutionRepository = OfflineSubstitutionRepository(f.db),
        ai: AiSubstitutes = aiSubstitutes(),
    ) = RecipeDetailViewModel(handle, repository, f.repository, tags, adds, planRepository, notes, substitutions, ai)

    /**
     * Runs [block] while the state is collected, as the screen would. The collector lives in
     * [TestScope.backgroundScope], so wait by suspending (`awaitLoaded`, `awaitEvent`), not with
     * `advanceUntilIdle()`.
     */
    private suspend fun TestScope.withState(vm: RecipeDetailViewModel, block: suspend () -> Unit) {
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        block()
    }

    private suspend fun RecipeDetailViewModel.await(predicate: (RecipeDetailUiState) -> Boolean): RecipeDetailUiState =
        uiState.first(predicate)

    private suspend fun RecipeDetailViewModel.awaitEvent(): RecipeDetailEvent = events.first()

    private suspend fun RecipeDetailViewModel.awaitLoaded(predicate: (RecipeDetailView) -> Boolean = { true }): RecipeDetailUiState.Loaded =
        await { it is RecipeDetailUiState.Loaded && predicate(it.recipe) } as RecipeDetailUiState.Loaded

    // ---- What it shows ---------------------------------------------------------------------------

    @Test
    fun `each line shows its status at the recipe's own servings, and the banner counts what's missing`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            val recipe = vm.awaitLoaded().recipe

            assertEquals("Chicken dinner", recipe.name)
            assertEquals(2, recipe.servings)
            assertEquals(2, recipe.portions)
            assertEquals(
                listOf(
                    LineStatusView.Short("600 g", "800 g"),
                    LineStatusView.InStock,
                    LineStatusView.Staple(Level.FULL),
                    LineStatusView.Missing,
                    LineStatusView.Missing,
                ),
                recipe.lines.map { it.status },
            )
            // The user's own wording at the recipe's own servings (#6 AC6); the catalog link stays behind the scenes.
            assertEquals(
                listOf("800 g chicken thighs, skin on", "2 cloves garlic, minced", "salt to taste", "100 ml salsa verde", "1 can tomatoes (optional)"),
                recipe.lines.map { it.text },
            )
            assertEquals(listOf("Chicken thigh", "Garlic", "Salt", "Salsa", "Canned tomatoes"), recipe.lines.map { it.ingredientName })
            assertEquals(listOf(false, false, false, false, true), recipe.lines.map { it.optional })
            // Short chicken and missing salsa; the optional tomatoes don't count.
            assertEquals(Bucket.ALMOST, recipe.bucket)
            assertEquals(2, recipe.missingCount)
            assertEquals(f.today, recipe.today)
        }
    }

    @Test
    fun `statuses update live as the kitchen changes`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded()

            f.batch(f.inventory.salsa, 500.0, useBy = f.today.plusDays(30))
            val slightly = vm.awaitLoaded { it.lines[3].status == LineStatusView.InStock }.recipe
            assertEquals(1, slightly.missingCount)

            // 700 g of 800 g is close enough to cook.
            f.batch(f.inventory.chicken, 100.0, useBy = f.today.plusDays(5))
            val ready = vm.awaitLoaded { it.lines[0].status is LineStatusView.SlightlyShort }.recipe
            assertEquals(LineStatusView.SlightlyShort("700 g", "800 g"), ready.lines[0].status)
            assertEquals(Bucket.READY, ready.bucket)
            assertEquals(0, ready.missingCount)
        }
    }

    @Test
    fun `a line used by a planned meal says what's reserved and for when`() = runTest(main.dispatcher) {
        val tomorrow = f.today.plusDays(1)
        f.meal(f.garlicChicken, MealStatus.PLANNED, tomorrow)
        val vm = viewModel()
        withState(vm) {
            val chicken = vm.awaitLoaded { it.lines[0].reserved.isNotEmpty() }.recipe.lines[0]

            val reserved = chicken.reserved.single()
            assertEquals(tomorrow, reserved.date)
            assertEquals(MealType.DINNER, reserved.mealType)
            assertTrue(reserved.amount.endsWith(" g"))
        }
    }

    @Test
    fun `opened from its planned meal, the meal's own reservations count and its portions are the default`() = runTest(main.dispatcher) {
        // One portion of Chicken dinner tomorrow reserves 400 g of the 600 g of chicken.
        val mealId = f.meal(recipeId, MealStatus.PLANNED, f.today.plusDays(1))
        f.db.openHelper.writableDatabase.execSQL("UPDATE meal SET portions = 1 WHERE id = ?", arrayOf<Any>(mealId))

        val plain = viewModel()
        withState(plain) {
            val chicken = plain.awaitLoaded { it.lines[0].reserved.isNotEmpty() }.recipe.lines[0]
            assertTrue(chicken.status is LineStatusView.Short)
        }

        val fromSlot = viewModel(saved = mapOf("mealId" to mealId))
        withState(fromSlot) {
            val recipe = fromSlot.awaitLoaded { it.portions == 1 }.recipe
            assertEquals(LineStatusView.InStock, recipe.lines[0].status)
            assertTrue(recipe.lines[0].reserved.isEmpty())

            fromSlot.onPortionsChange(2)
            val atTwo = fromSlot.awaitLoaded { it.portions == 2 }.recipe
            // 800 g needed, 600 g there counting its own 400 g.
            assertTrue(atTwo.lines[0].status is LineStatusView.Short)
            assertTrue(atTwo.lines[0].reserved.isEmpty())
        }
    }

    @Test
    fun `opened from a meal that isn't planned, it starts at the recipe's servings`() = runTest(main.dispatcher) {
        val vm = viewModel(saved = mapOf("mealId" to 999L))
        withState(vm) {
            assertEquals(2, vm.awaitLoaded().recipe.portions)
        }
    }

    // ---- Why this (#32 AC3) ---------------------------------------------------------------------

    private fun suggestedFor(date: java.time.LocalDate) =
        mapOf("suggestedDate" to date.toString(), "suggestedMealType" to MealType.DINNER.name)

    @Test
    fun `opened from a suggestion, it lists every reason for that slot, drawbacks too`() = runTest(main.dispatcher) {
        f.meal(recipeId, MealStatus.COOKED, f.today.minusDays(2), Rating.UP)
        val vm = viewModel(saved = suggestedFor(f.today))
        withState(vm) {
            val why = (vm.await { it is RecipeDetailUiState.Loaded && it.whyThis != null } as RecipeDetailUiState.Loaded).whyThis!!

            assertTrue(ReasonUi.RatedUp in why)
            assertTrue(ReasonUi.MadeRecently(2) in why)
            // Positives first, then drawbacks.
            assertEquals(why.sortedBy { it.drawback }, why)
        }
    }

    @Test
    fun `suggested for a later day, it's scored for that day`() = runTest(main.dispatcher) {
        f.meal(recipeId, MealStatus.COOKED, f.today.minusDays(2), Rating.UP)
        val vm = viewModel(saved = suggestedFor(f.today.plusDays(33)))
        withState(vm) {
            val why = (vm.await { it is RecipeDetailUiState.Loaded && it.whyThis != null } as RecipeDetailUiState.Loaded).whyThis!!

            assertTrue(why.none { it is ReasonUi.MadeRecently })
            assertTrue(ReasonUi.NotMadeIn(5) in why)
        }
    }

    @Test
    fun `opened any other way, there's no Why this`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            assertEquals(null, (vm.await { it is RecipeDetailUiState.Loaded } as RecipeDetailUiState.Loaded).whyThis)
        }
    }

    @Test
    fun `cook history, notes, steps, suits, cuisines and tags show when there are any`() = runTest(main.dispatcher) {
        f.meal(recipeId, MealStatus.COOKED, f.today.minusDays(3), Rating.UP)
        f.meals.note(recipeId, "Older note", createdAt = f.clock.now.minusSeconds(86_400 * 5).toEpochMilli())
        f.meals.note(recipeId, "Less salt", createdAt = f.clock.now.minusSeconds(86_400).toEpochMilli())
        f.db.recipeDao().insertSteps(
            listOf(RecipeStepEntity(recipeId = recipeId, position = 1, text = "Serve."), RecipeStepEntity(recipeId = recipeId, position = 0, text = "Brown the chicken.")),
        )
        f.db.recipeDao().insertSuits(listOf(RecipeSuitsEntity(recipeId, Protein.PORK), RecipeSuitsEntity(recipeId, Protein.CHICKEN)))
        tags.setRecipeCuisines(recipeId, setOf(tags.addCuisine("Thai"), tags.addCuisine("Italian")))
        tags.setRecipeTags(recipeId, listOf("weeknight", "Spicy"))
        val vm = viewModel()
        withState(vm) {
            val recipe = vm.awaitLoaded { it.lastCooked != null && it.tags.size == 2 && it.cuisines.size == 2 }.recipe

            assertEquals(LastCooked(f.today.minusDays(3), Rating.UP), recipe.lastCooked)
            assertEquals(listOf("Less salt", "Older note"), recipe.notes.map { it.text })
            assertEquals(f.today.minusDays(1), recipe.notes.first().addedOn)
            assertNull(recipe.notes.first().cookedOn)
            assertEquals(listOf("Brown the chicken.", "Serve."), recipe.steps)
            assertEquals(listOf(Protein.CHICKEN, Protein.PORK), recipe.suits)
            assertEquals(listOf("Italian", "Thai"), recipe.cuisines)
            assertEquals(listOf("Spicy", "weeknight"), recipe.tags)
        }
    }

    @Test
    fun `the cook history lists each cooked meal newest first with its slot, portions, rating and pairing`() = runTest(main.dispatcher) {
        val older = f.meal(recipeId, MealStatus.COOKED, f.today.minusDays(20), Rating.MEH)
        val paired = f.db.runInTransaction<Long> {
            val mealId = f.meals.meal(MealStatus.COOKED)
            f.meals.dish(mealId, recipeId, "Chicken dinner", DishRole.MAIN)
            f.meals.dish(mealId, null, "Rice", DishRole.SIDE)
            f.meals.slot(mealId, f.today.minusDays(2), type = MealType.LUNCH)
            f.db.openHelper.writableDatabase.execSQL("UPDATE meal SET portions = 2 WHERE id = ?", arrayOf<Any>(mealId))
            mealId
        }
        f.meal(recipeId, MealStatus.PLANNED, f.today.plusDays(1))
        val vm = viewModel()
        withState(vm) {
            val history = vm.awaitLoaded { it.cookHistory.timesCooked == 2 }.recipe.cookHistory

            assertEquals(
                listOf(
                    CookEntryView(paired, f.today.minusDays(2), MealType.LUNCH, 2, null, listOf("Rice")),
                    CookEntryView(older, f.today.minusDays(20), MealType.DINNER, 4, Rating.MEH, emptyList()),
                ),
                history.entries,
            )
        }
    }

    @Test
    fun `a note linked to a cook carries the cook's date and shows under that cook`() = runTest(main.dispatcher) {
        val cooked = f.meal(recipeId, MealStatus.COOKED, f.today.minusDays(4), Rating.UP)
        val now = f.clock.now.toEpochMilli()
        f.meals.note(recipeId, "Unlinked", createdAt = now - 86_400_000L * 6)
        f.meals.note(recipeId, "From that cook", createdAt = now - 86_400_000L * 2, mealId = cooked)
        f.db.openHelper.writableDatabase.execSQL("UPDATE cook_note SET updated_at = ? WHERE text = 'Unlinked'", arrayOf<Any>(now))
        val vm = viewModel()
        withState(vm) {
            val recipe = vm.awaitLoaded { it.notes.size == 2 && it.cookHistory.timesCooked == 1 }.recipe

            val (linked, unlinked) = recipe.notes
            assertEquals("From that cook", linked.text)
            assertEquals(f.today.minusDays(4), linked.cookedOn)
            assertEquals(f.today.minusDays(2), linked.addedOn)
            assertFalse(linked.edited)
            assertNull(unlinked.cookedOn)
            assertTrue(unlinked.edited)
            assertEquals(listOf(linked), recipe.cookHistory.entries.single().notes)
        }
    }

    @Test
    fun `notes are added, linked to a cook, edited and deleted from the recipe view`() = runTest(main.dispatcher) {
        val cooked = f.meal(recipeId, MealStatus.COOKED, f.today.minusDays(4))
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded()

            vm.onAddNote("  Less salt  ")
            val added = vm.awaitLoaded { it.notes.size == 1 }.recipe.notes.single()
            assertEquals("Less salt", added.text)
            assertNull(added.cookedOn)

            f.clock.now = f.clock.now.plusSeconds(60)
            vm.onAddNote("Rest it longer", mealId = cooked)
            val recipe = vm.awaitLoaded { it.notes.size == 2 }.recipe
            assertEquals("Rest it longer", recipe.notes.first().text)
            assertEquals(f.today.minusDays(4), recipe.notes.first().cookedOn)
            assertEquals(listOf("Rest it longer"), recipe.cookHistory.entries.single().notes.map { it.text })

            f.clock.now = f.clock.now.plusSeconds(60)
            vm.onEditNote(added.id, "Half the salt")
            val edited = vm.awaitLoaded { r -> r.notes.any { it.text == "Half the salt" } }.recipe.notes.first { it.id == added.id }
            assertTrue(edited.edited)

            vm.onDeleteNote(added.id)
            assertEquals(listOf("Rest it longer"), vm.awaitLoaded { it.notes.size == 1 }.recipe.notes.map { it.text })
        }
    }

    @Test
    fun `a note that can't be saved says so`() = runTest(main.dispatcher) {
        val failing = object : CookNoteRepository {
            override suspend fun add(recipeId: Long, text: String, mealId: Long?): NoteResult = throw SQLiteException("disk I/O error")
            override suspend fun update(id: Long, text: String): NoteResult = throw SQLiteException("disk I/O error")
            override suspend fun delete(id: Long) = throw SQLiteException("disk I/O error")
        }
        val vm = viewModel(notes = failing)
        withState(vm) {
            vm.awaitLoaded()

            vm.onAddNote("Less salt")
            assertEquals(RecipeDetailEvent.Failed(RecipeMenuAction.NOTE), vm.awaitEvent())
            vm.onEditNote(1, "More salt")
            assertEquals(RecipeDetailEvent.Failed(RecipeMenuAction.NOTE), vm.awaitEvent())
            vm.onDeleteNote(1)
            assertEquals(RecipeDetailEvent.Failed(RecipeMenuAction.NOTE), vm.awaitEvent())
        }
    }

    @Test
    fun `a new cook joins the history without leaving`() = runTest(main.dispatcher) {
        f.meal(recipeId, MealStatus.COOKED, f.today.minusDays(5))
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded { it.cookHistory.timesCooked == 1 }
            val latest = f.meal(recipeId, MealStatus.COOKED, f.today, Rating.UP)

            val history = vm.awaitLoaded { it.cookHistory.timesCooked == 2 }.recipe.cookHistory
            assertEquals(listOf(latest), history.entries.take(1).map { it.mealId })
            assertEquals(Rating.UP, history.entries.first().rating)
        }
    }

    @Test
    fun `a recipe never cooked has no history or notes`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            val recipe = vm.awaitLoaded().recipe

            assertNull(recipe.lastCooked)
            assertEquals(CookHistoryView.NONE, recipe.cookHistory)
            assertTrue(recipe.notes.isEmpty())
            assertTrue(recipe.steps.isEmpty())
            assertNull(recipe.mainProtein)
        }
    }

    @Test
    fun `an imported recipe carries the page it came from, a typed one none`() = runTest(main.dispatcher) {
        val imported = f.recipe("Dal", RecipeType.MAIN)
        val entity = f.db.recipeDao().getById(imported)!!
        f.db.recipeDao().update(entity.copy(source = RecipeSource.URL, sourceUrl = "https://www.example.com/dal"))
        val typed = viewModel()
        val fromPage = viewModel(id = imported)
        withState(typed) {
            assertNull(typed.awaitLoaded().recipe.sourceUrl)
        }
        withState(fromPage) {
            assertEquals("https://www.example.com/dal", fromPage.awaitLoaded().recipe.sourceUrl)
        }
    }

    @Test
    fun `a source that isn't a web page isn't offered`() = runTest(main.dispatcher) {
        val entity = f.db.recipeDao().getById(recipeId)!!
        f.db.recipeDao().update(entity.copy(source = RecipeSource.URL, sourceUrl = "javascript:alert(1)"))
        val vm = viewModel()
        withState(vm) {
            assertNull(vm.awaitLoaded().recipe.sourceUrl)
        }
        assertTrue(isWebPage("HTTP://example.com/a"))
        assertFalse(isWebPage("ftp://example.com/a"))
        assertFalse(isWebPage("content://com.example/recipe"))
        assertFalse(isWebPage("https://"))
        assertFalse(isWebPage("not a url"))
    }

    @Test
    fun `a recipe that doesn't exist is Gone`() = runTest(main.dispatcher) {
        val vm = viewModel(id = 9_999)
        withState(vm) {
            vm.await { it == RecipeDetailUiState.Gone }
        }
    }

    // ---- Portions (#153) -------------------------------------------------------------------------

    @Test
    fun `portions start at the recipe's servings and offer the household default`() = runTest(main.dispatcher) {
        f.setSettings { it.copy(dinnerPortions = 3) }
        val vm = viewModel()
        withState(vm) {
            val recipe = vm.awaitLoaded { it.householdPortions == 3 }.recipe

            assertEquals(2, recipe.portions)
            assertEquals(3, recipe.householdPortions)
        }
    }

    @Test
    fun `changing portions scales the amounts, counts to kitchen fractions, and leaves to taste alone`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded()

            vm.onPortionsChange(5)
            // The tomatoes line is a plain count (no unit saved), so 2.5 reads as "2½", not rounded up.
            val recipe = vm.awaitLoaded { it.portions == 5 }.recipe

            assertEquals(
                listOf("2 kg chicken thighs, skin on", "5 cloves garlic, minced", "salt to taste", "250 ml salsa verde", "2½ tomatoes (optional)"),
                recipe.lines.map { it.text },
            )
            assertEquals(2, recipe.servings)
        }
    }

    @Test
    fun `a counted line short of stock says what's there in cans`() = runTest(main.dispatcher) {
        // Three quarters of a can, not "0.75 can"; the line needs 1.
        f.batch(f.inventory.cannedTomatoes, 0.75, useBy = f.today.plusDays(300))
        val vm = viewModel()
        withState(vm) {
            val recipe = vm.awaitLoaded { it.lines[4].status is LineStatusView.Short }.recipe
            assertEquals(LineStatusView.Short("¾ can", "1 can"), recipe.lines[4].status)
        }
    }

    @Test
    fun `changing portions recalculates the statuses and the banner`() = runTest(main.dispatcher) {
        f.batch(f.inventory.salsa, 500.0, useBy = f.today.plusDays(30))
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded { it.lines[3].status == LineStatusView.InStock }

            // One portion needs 400 g of chicken: the 600 g in stock covers it.
            vm.onPortionsChange(1)
            val one = vm.awaitLoaded { it.portions == 1 }.recipe
            assertEquals(LineStatusView.InStock, one.lines[0].status)
            assertEquals(Bucket.READY, one.bucket)
            assertEquals(0, one.missingCount)

            // Six portions need 2.4 kg.
            vm.onPortionsChange(6)
            val six = vm.awaitLoaded { it.portions == 6 }.recipe
            assertEquals(LineStatusView.Short("600 g", "2.4 kg"), six.lines[0].status)
            assertTrue(six.missingCount >= 1)
            assertNotEquals(Bucket.READY, six.bucket)
        }
    }

    @Test
    fun `the chosen portions follow each tap without waiting for the lines to be matched at them`() = runTest(main.dispatcher) {
        // The match only ever answers at the recipe's own 2 servings, as if it never caught up.
        val stalled = object : KitchenStateRepository by f.repository {
            override fun observeMatch(recipeId: Long, portions: Int, forMealId: Long?, chosen: Map<Long, Long?>, seasoningId: Long?): Flow<RecipeMatch?> =
                if (portions == 2) f.repository.observeMatch(recipeId, portions, forMealId, chosen, seasoningId) else emptyFlow()
        }
        val vm = RecipeDetailViewModel(SavedStateHandle(mapOf("recipeId" to recipeId)), recipes, stalled, tags, groceryAdds, plans, OfflineCookNoteRepository(f.db, f.clock),
            OfflineSubstitutionRepository(f.db), aiSubstitutes())
        withState(vm) {
            vm.awaitLoaded()

            // Two taps on +, each from the portions the last one left, as the screen sends them.
            vm.onPortionsChange(vm.awaitChosen(2) + 1)
            vm.onPortionsChange(vm.awaitChosen(3) + 1)
            val loaded = vm.await { it is RecipeDetailUiState.Loaded && it.portions == 4 } as RecipeDetailUiState.Loaded

            // The lines are still at 2: the chosen portions didn't wait for them.
            assertEquals(2, loaded.recipe.portions)
        }
    }

    /** The chosen portions once they're [expected]; fails after the timeout otherwise. */
    private suspend fun RecipeDetailViewModel.awaitChosen(expected: Int): Int =
        (await { it is RecipeDetailUiState.Loaded && it.portions == expected } as RecipeDetailUiState.Loaded).portions

    @Test
    fun `opened from its planned meal, the chosen portions start at the meal's`() = runTest(main.dispatcher) {
        val mealId = f.meal(recipeId, MealStatus.PLANNED, f.today.plusDays(1))
        f.db.openHelper.writableDatabase.execSQL("UPDATE meal SET portions = 3 WHERE id = ?", arrayOf<Any>(mealId))
        val vm = viewModel(saved = mapOf("mealId" to mealId))
        withState(vm) {
            assertEquals(3, vm.awaitLoaded { it.portions == 3 }.portions)
        }
    }

    @Test
    fun `scaling never changes the saved recipe`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded()
            val before = recipes.getRecipeDraft(recipeId)

            vm.onPortionsChange(8)
            vm.awaitLoaded { it.portions == 8 }

            assertEquals(before, recipes.getRecipeDraft(recipeId))
        }
    }

    @Test
    fun `portions stay within 1 to 99`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded()

            vm.onPortionsChange(0)
            assertEquals(1, vm.awaitLoaded { it.portions == 1 }.recipe.portions)
            vm.onPortionsChange(500)
            assertEquals(RecipeDetailViewModel.MAX_PORTIONS, vm.awaitLoaded { it.portions == RecipeDetailViewModel.MAX_PORTIONS }.recipe.portions)
        }
    }

    @Test
    fun `chosen portions come back after process death, and a fresh screen starts at the recipe's servings`() = runTest(main.dispatcher) {
        val restored = viewModel(saved = mapOf(RecipeDetailViewModel.PORTIONS_KEY to 6))
        withState(restored) {
            assertEquals(6, restored.awaitLoaded().recipe.portions)
        }
        val fresh = viewModel()
        withState(fresh) {
            assertEquals(2, fresh.awaitLoaded().recipe.portions)
        }
    }

    @Test
    fun `a meal planned with Add to plan is reported to the screen`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded()
            val added = MealAdded(listOf("Chicken dinner"), SlotRef(LocalDate.of(2026, 12, 9), MealType.DINNER), emptyList())

            vm.onMealAdded(added)

            assertEquals(RecipeDetailEvent.Planned(added), vm.awaitEvent())
        }
    }

    // ---- Duplicate and Delete --------------------------------------------------------------------

    @Test
    fun `Duplicate copies the recipe and says which copy to open`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded()

            vm.onDuplicate()
            val event = vm.awaitEvent() as RecipeDetailEvent.Duplicated

            assertNotEquals(recipeId, event.copyId)
            assertEquals("Chicken dinner (copy)", recipes.getRecipeDraft(event.copyId)?.name)
        }
    }

    @Test
    fun `Delete asks to confirm with the planned days, then deletes and the state turns Gone`() = runTest(main.dispatcher) {
        val day = f.today.plusDays(2)
        f.meal(recipeId, MealStatus.PLANNED, day)
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded()

            vm.onDelete()
            val loaded = vm.await { (it as? RecipeDetailUiState.Loaded)?.confirmDelete != null } as RecipeDetailUiState.Loaded
            assertEquals(ConfirmDelete("Chicken dinner", listOf(day)), loaded.confirmDelete)

            vm.onConfirmDelete()
            vm.await { it == RecipeDetailUiState.Gone }
            assertNull(recipes.getRecipeDraft(recipeId))
        }
    }

    @Test
    fun `cancelling Delete deletes nothing`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded()

            vm.onDelete()
            vm.await { (it as? RecipeDetailUiState.Loaded)?.confirmDelete != null }
            vm.onDismissDialog()
            vm.onConfirmDelete()

            val loaded = vm.await { it is RecipeDetailUiState.Loaded && it.confirmDelete == null && !it.busy } as RecipeDetailUiState.Loaded
            assertEquals("Chicken dinner", loaded.recipe.name)
            assertEquals("Chicken dinner", recipes.getRecipeDraft(recipeId)?.name)
        }
    }

    @Test
    fun `a failed Duplicate or Delete says so and stays`() = runTest(main.dispatcher) {
        val failing = object : RecipeRepository by recipes {
            override suspend fun duplicateRecipe(id: Long): Long? = throw SQLiteException("disk I/O error")

            override suspend fun deleteRecipe(id: Long): DeleteRecipeResult = throw SQLiteException("disk I/O error")
        }
        val vm = viewModel(repository = failing)
        withState(vm) {
            vm.awaitLoaded()

            vm.onDuplicate()
            assertEquals(RecipeDetailEvent.Failed(RecipeMenuAction.DUPLICATE), vm.awaitEvent())

            vm.onDelete()
            vm.await { (it as? RecipeDetailUiState.Loaded)?.confirmDelete != null }
            vm.onConfirmDelete()
            assertEquals(RecipeDetailEvent.Failed(RecipeMenuAction.DELETE), vm.awaitEvent())

            val loaded = vm.await { it is RecipeDetailUiState.Loaded && !it.busy } as RecipeDetailUiState.Loaded
            assertFalse(loaded.busy)
            assertEquals("Chicken dinner", loaded.recipe.name)
        }
    }

    // ---- Adding to the grocery list (#33, #26 AC4) -------------------------------------------------

    private suspend fun groceryRows() = f.db.groceryDao().loadOverlays().manualItems

    /**
     * Runs the add the view model launched and returns the offer it made, a new one if [after] is
     * given. The add runs in viewModelScope, not backgroundScope, so `advanceUntilIdle()` drives it.
     */
    private fun TestScope.awaitOffer(vm: RecipeDetailViewModel, after: GroceryAddOffer? = null): GroceryAddOffer {
        advanceUntilIdle()
        val offer = checkNotNull(vm.groceryAdd.offer) { "no offer" }
        assertNotEquals(after, offer)
        return offer
    }

    @Test
    fun `Add missing to list puts what each missing or short line still needs on the list for the recipe`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded()

            vm.onAddMissingToList()

            val offer = awaitOffer(vm)
            assertEquals(GroceryAddMessage.Missing("Chicken dinner", 2), offer.message)
            val rows = groceryRows()
            // 600 g of the 800 g of chicken is there; no salsa at all. The optional tomatoes don't count.
            assertEquals(listOf(f.inventory.chicken, f.inventory.salsa), rows.map { it.ingredientId })
            assertEquals(listOf(200.0, 100.0), rows.map { it.amount })
            assertEquals(listOf("g", "ml"), rows.map { it.unit })
            assertTrue(rows.all { it.recipeId == recipeId && it.note == "Chicken dinner" })
        }
    }

    @Test
    fun `Add missing to list again, at other portions, updates the recipe's items instead of adding more`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded()
            vm.onAddMissingToList()
            val first = awaitOffer(vm)

            vm.onPortionsChange(4)
            vm.awaitLoaded { it.portions == 4 }
            vm.onAddMissingToList()
            awaitOffer(vm, after = first)

            val rows = groceryRows()
            assertEquals(2, rows.size)
            // 1.6 kg of chicken needed with 600 g there; 200 ml of salsa.
            assertEquals(listOf(1000.0, 200.0), rows.map { it.amount })
        }
    }

    @Test
    fun `Undo takes Add missing to list back`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded()
            vm.onAddMissingToList()
            val first = awaitOffer(vm)
            val before = groceryRows()
            vm.groceryAdd.onDismissed()

            vm.onPortionsChange(4)
            vm.awaitLoaded { it.portions == 4 }
            vm.onAddMissingToList()
            val second = awaitOffer(vm, after = first)
            vm.groceryAdd.onUndo(second.id)

            assertNull(vm.groceryAdd.offer)
            advanceUntilIdle()
            assertEquals(before, groceryRows())

            // An offer that's gone can't be undone.
            vm.groceryAdd.onUndo(first.id)
            assertEquals(before, groceryRows())
        }
    }

    @Test
    fun `a line's add to list puts all of that line on the list, replacing the recipe's item for it`() = runTest(main.dispatcher) {
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded()
            vm.onAddMissingToList()
            val missing = awaitOffer(vm)

            vm.onAddLineToList(0)

            assertEquals(GroceryAddMessage.Added("Chicken thigh"), awaitOffer(vm, after = missing).message)
            val rows = groceryRows()
            assertEquals(2, rows.size)
            assertEquals(800.0, rows.single { it.ingredientId == f.inventory.chicken }.amount)

            // A line in stock goes on the list too; "to taste" goes on with no amount.
            vm.onAddLineToList(2)
            advanceUntilIdle()
            val salt = groceryRows().single { it.ingredientId == f.inventory.salt }
            assertNull(salt.amount)
            assertEquals(recipeId, salt.recipeId)
        }
    }

    @Test
    fun `a failed add to list says so`() = runTest(main.dispatcher) {
        val failing = FakeGroceryAdds().apply { this.failing = true }
        val vm = viewModel(adds = failing)
        withState(vm) {
            vm.awaitLoaded()

            vm.onAddMissingToList()

            assertEquals(RecipeDetailEvent.Failed(RecipeMenuAction.ADD_TO_LIST), vm.awaitEvent())
            assertNull(vm.groceryAdd.offer)
            assertFalse(vm.groceryAdd.busy)
        }
    }

    // ---- Substitutes (#30 AC2, AC3) ----------------------------------------------------------------

    /**
     * Salsa by a can of tomatoes, with a note. 5 cans in stock, use by in 5 days: enough for the
     * optional tomatoes line too, which takes its stock before substitutes are found.
     */
    private var byTomatoes = 0L

    /** Salsa by soy sauce, 1 tbsp per 50 ml (a staple, FULL): no use-by, so it comes second. */
    private var bySoy = 0L

    /** The salsa line's id (100 ml, none in stock). */
    private var salsaLine = 0L

    private suspend fun substitutes() {
        val i = f.inventory
        byTomatoes = f.substitution(i.salsa, 100.0, "ml", Line(i.cannedTomatoes, 1.0, "each"), note = "Blend them first")
        bySoy = f.substitution(i.salsa, 50.0, "ml", Line(i.soySauce, 1.0, "tbsp"))
        f.batch(i.cannedTomatoes, 5.0, useBy = f.today.plusDays(5), location = Location.PANTRY)
        f.level(i.soySauce, Level.FULL)
        salsaLine = f.db.recipeDao().getIngredients(recipeId)[3].id
    }

    private val tomatoes = SubstituteOptionView(0, "canned tomatoes", "1 can canned tomatoes", "Blend them first")

    private fun RecipeDetailView.salsa() = lines[3]

    @Test
    fun `a missing line covered by a substitute says which, with its amount and note, and stops counting as missing`() = runTest(main.dispatcher) {
        substitutes()
        val vm = viewModel()
        withState(vm) {
            val recipe = vm.awaitLoaded { it.salsa().status is LineStatusView.Substitute }.recipe
            val salsa = recipe.salsa()

            assertEquals(LineStatusView.Substitute(tomatoes.copy(substitutionId = byTomatoes)), salsa.status)
            assertEquals(salsaLine, salsa.lineId)
            // Only the short chicken is missing now.
            assertEquals(1, recipe.missingCount)
            val choices = salsa.substitute!!
            assertFalse(choices.originalChosen)
            assertEquals("salsa", choices.original)
            assertEquals(LineStatusView.Missing, choices.originalStatus)
            assertEquals(listOf(byTomatoes, bySoy), choices.options.map { it.substitutionId })
            assertEquals(byTomatoes, choices.selected)
            // The other one scaled to the line's 100 ml.
            assertEquals(SubstituteOptionView(bySoy, "soy sauce", "2 tbsp soy sauce", null), choices.options[1])
        }
    }

    @Test
    fun `off the plan, switching keeps the choice here, the original is offered back, and it survives a restore`() = runTest(main.dispatcher) {
        substitutes()
        val handle = SavedStateHandle(mapOf("recipeId" to recipeId))
        val vm = viewModel(handle = handle)
        withState(vm) {
            vm.awaitLoaded { it.salsa().status is LineStatusView.Substitute }

            vm.onSwitchSubstitute(salsaLine, bySoy)
            val soy = vm.awaitLoaded { (it.salsa().status as? LineStatusView.Substitute)?.option?.substitutionId == bySoy }.recipe
            assertEquals(listOf(bySoy, byTomatoes), soy.salsa().substitute!!.options.map { it.substitutionId })
            assertEquals(1, soy.missingCount)

            vm.onSwitchSubstitute(salsaLine, null)
            val original = vm.awaitLoaded { it.salsa().status == LineStatusView.Missing && it.salsa().substitute != null }.recipe
            assertEquals(2, original.missingCount)
            assertNotEquals(Bucket.READY, original.bucket)
            val offered = original.salsa().substitute!!
            assertTrue(offered.originalChosen)
            assertNull(offered.selected)
            assertEquals(byTomatoes, offered.options.first().substitutionId)

            vm.onUseSubstitute(salsaLine)
            vm.awaitLoaded { (it.salsa().status as? LineStatusView.Substitute)?.option?.substitutionId == byTomatoes }
            vm.onSwitchSubstitute(salsaLine, bySoy)
            vm.awaitLoaded { (it.salsa().status as? LineStatusView.Substitute)?.option?.substitutionId == bySoy }
        }
        // Nothing is saved to a meal.
        assertTrue(f.db.mealSubstitutionDao().getForMeal(1L).isEmpty())

        // Restored from the saved state (rotation, process death), the choice is still there.
        val restored = viewModel(handle = SavedStateHandle(mapOf("recipeId" to recipeId, RecipeDetailViewModel.CHOSEN_KEY to handle.get<LongArray>(RecipeDetailViewModel.CHOSEN_KEY))))
        withState(restored) {
            restored.awaitLoaded { (it.salsa().status as? LineStatusView.Substitute)?.option?.substitutionId == bySoy }
        }
    }

    private suspend fun RecipeDetailViewModel.awaitSubstitutes(expected: Map<Long, Long?>) =
        uiState.first { (it as? RecipeDetailUiState.Loaded)?.substitutes == expected }

    @Test
    fun `Cooked it starts the review with the substitutes chosen here off the plan`() = runTest(main.dispatcher) {
        substitutes()
        val vm = viewModel()
        withState(vm) {
            vm.awaitLoaded { it.salsa().status is LineStatusView.Substitute }
            vm.awaitSubstitutes(emptyMap())
            vm.onSwitchSubstitute(salsaLine, bySoy)
            vm.awaitSubstitutes(mapOf(salsaLine to bySoy))
            vm.onSwitchSubstitute(salsaLine, null)
            vm.awaitSubstitutes(mapOf(salsaLine to null))
        }
    }

    @Test
    fun `a cook in the history names the substitutes it used`() = runTest(main.dispatcher) {
        substitutes()
        val cooked = f.meal(recipeId, MealStatus.COOKED, f.today.minusDays(1))
        f.db.mealSubstitutionDao().insertAll(listOf(MealSubstitutionEntity(cooked, salsaLine, bySoy)))
        val vm = viewModel()
        withState(vm) {
            val entry = vm.awaitLoaded { it.cookHistory.timesCooked == 1 }.recipe.cookHistory.entries.single()
            assertEquals(listOf(UsedSubstituteView("soy sauce", "salsa")), entry.substitutions)
        }
    }

    @Test
    fun `opened from a planned meal, switching is saved to the meal and the view follows it`() = runTest(main.dispatcher) {
        substitutes()
        val mealId = f.meal(recipeId, MealStatus.PLANNED, f.today.plusDays(1))
        val vm = viewModel(saved = mapOf("mealId" to mealId))
        withState(vm) {
            vm.awaitLoaded { (it.salsa().status as? LineStatusView.Substitute)?.option?.substitutionId == byTomatoes }

            vm.onSwitchSubstitute(salsaLine, bySoy)
            vm.awaitLoaded { (it.salsa().status as? LineStatusView.Substitute)?.option?.substitutionId == bySoy }
            f.awaitState { it.snapshot.substituteChoiceOf(mealId, salsaLine) == SubstituteChoice.Pick(bySoy) }

            vm.onSwitchSubstitute(salsaLine, null)
            val original = vm.awaitLoaded { it.salsa().status == LineStatusView.Missing && it.salsa().substitute?.originalChosen == true }
            assertEquals(2, original.recipe.missingCount)
            assertEquals(SubstituteChoice.Original, f.awaitState().snapshot.substituteChoiceOf(mealId, salsaLine))

            vm.onUseSubstitute(salsaLine)
            vm.awaitLoaded { (it.salsa().status as? LineStatusView.Substitute)?.option?.substitutionId == byTomatoes }
            f.awaitState { it.snapshot.substituteChoiceOf(mealId, salsaLine) == SubstituteChoice.Auto }
        }
    }

    @Test
    fun `a switch the plan refuses says so`() = runTest(main.dispatcher) {
        substitutes()
        val mealId = f.meal(recipeId, MealStatus.PLANNED, f.today.plusDays(1))
        val refusing = object : PlanRepository by plans {
            override suspend fun setSubstitution(mealId: Long, recipeIngredientId: Long, choice: SubstituteChoice) =
                SetSubstitutionResult.NotApplicable
        }
        val vm = viewModel(saved = mapOf("mealId" to mealId), planRepository = refusing)
        withState(vm) {
            vm.awaitLoaded { it.salsa().status is LineStatusView.Substitute }
            vm.onSwitchSubstitute(salsaLine, bySoy)
            assertEquals(RecipeDetailEvent.Failed(RecipeMenuAction.SUBSTITUTE), vm.awaitEvent())
        }
    }

    @Test
    fun `a substitute counts only when every part is in stock`() = runTest(main.dispatcher) {
        substitutes()
        val i = f.inventory
        // Garlic for salsa needs 1 clove and 50 g chicken per 100 ml; the chicken all goes to the chicken line.
        val both = f.substitution(i.salsa, 100.0, "ml", Line(i.garlic, 1.0, "clove"), Line(i.chicken, 50.0, "g"))
        val vm = viewModel()
        withState(vm) {
            val salsa = vm.awaitLoaded { it.salsa().status is LineStatusView.Substitute }.recipe.salsa()
            assertFalse(both in salsa.substitute!!.options.map { it.substitutionId })
        }
    }

    // ---- Ask for a substitute (#50) ----------------------------------------------------------------

    private val nano = FakeAiProvider(name = "Gemini Nano")

    /** For 100 ml of salsa, a clove of garlic: in stock, so it covers the salsa line. */
    private val garlicForSalsa = AiSubstituteDraft(listOf(AiSubstitutePart("Garlic", 1.0, "clove")), 100.0, "ml", "punchier")

    private fun aiViewModel(saved: Map<String, Any?> = emptyMap()) = viewModel(saved = saved, ai = aiSubstitutes(nano))

    private suspend fun RecipeDetailViewModel.awaitSheet(predicate: (AiSubstituteSheet?) -> Boolean): AiSubstituteSheet? =
        aiSheet.first(predicate)

    /** The salsa line's id, once loaded. */
    private suspend fun RecipeDetailViewModel.salsaLine(): Long = awaitLoaded().recipe.lines[3].lineId

    @Test
    fun `a missing line with no substitute in stock offers Ask for a substitute while AI can suggest`() = runTest(main.dispatcher) {
        val withAi = aiViewModel()
        withState(withAi) {
            val loaded = withAi.await { it is RecipeDetailUiState.Loaded && it.aiSubstitutes } as RecipeDetailUiState.Loaded
            // The short chicken and the missing salsa; not what's in stock, nor the optional tomatoes.
            assertEquals(listOf(true, false, false, true, false), loaded.recipe.lines.map { it.canAskForSubstitute })
        }
        val noAi = viewModel()
        withState(noAi) {
            assertFalse(noAi.awaitLoaded().aiSubstitutes)
        }
    }

    @Test
    fun `a line a table substitute covers doesn't offer it`() = runTest(main.dispatcher) {
        f.substitution(f.inventory.salsa, 100.0, "ml", KitchenFixture.Line(f.inventory.garlic, 1.0, "clove"))
        val vm = aiViewModel()
        withState(vm) {
            val line = vm.awaitLoaded { it.lines[3].status is LineStatusView.Substitute }.recipe.lines[3]
            assertFalse(line.canAskForSubstitute)
        }
    }

    @Test
    fun `asking shows the request running, then the suggestions in stock`() = runTest(main.dispatcher) {
        nano.gate = CompletableDeferred()
        nano.substitutes = AiResult.Success(listOf(garlicForSalsa, AiSubstituteDraft("Sour cream", 1.0)))
        val vm = aiViewModel()
        withState(vm) {
            val line = vm.salsaLine()

            vm.onAskSubstitute(line)
            assertEquals(AiSubstituteSheet.Asking(line, "salsa", "Gemini Nano"), vm.awaitSheet { it is AiSubstituteSheet.Asking && it.model != null })
            nano.gate!!.complete(Unit)

            val sheet = vm.awaitSheet { it is AiSubstituteSheet.Suggestions } as AiSubstituteSheet.Suggestions
            assertEquals(listOf(AiSuggestionView("1 clove garlic", "100 ml salsa", "punchier")), sheet.suggestions)
            val request = nano.requests.single() as SubstituteRequest
            assertEquals("Salsa", request.missing.name)
            assertEquals("Chicken dinner", request.recipeName)
            assertFalse("Salsa" in request.inStock)
            assertTrue("Garlic" in request.inStock)
        }
    }

    @Test
    fun `cancel stops the request and closes the sheet`() = runTest(main.dispatcher) {
        nano.gate = CompletableDeferred()
        nano.substitutes = AiResult.Success(listOf(garlicForSalsa))
        val vm = aiViewModel()
        withState(vm) {
            vm.onAskSubstitute(vm.salsaLine())
            vm.awaitSheet { it is AiSubstituteSheet.Asking && it.model != null }
            advanceUntilIdle()
            assertEquals(1, nano.requests.size)

            vm.onDismissAiSheet()
            advanceUntilIdle()
            nano.gate!!.complete(Unit)
            advanceUntilIdle()

            assertEquals(1, nano.cancelled)
            assertNull(vm.aiSheet.value)
        }
    }

    @Test
    fun `nothing usable in stock says so, and output that can't be read offers Try again`() = runTest(main.dispatcher) {
        nano.substitutes = AiResult.Success(listOf(AiSubstituteDraft("Sour cream", 1.0)))
        val vm = aiViewModel()
        withState(vm) {
            val line = vm.salsaLine()
            vm.onAskSubstitute(line)
            assertEquals(AiSubstituteSheet.NoneInStock(line, "salsa"), vm.awaitSheet { it is AiSubstituteSheet.NoneInStock })

            nano.substitutes = AiResult.Failed(AiFailure.BadOutput)
            vm.onRetryAsk()
            assertEquals(AiSubstituteSheet.Failed(line, "salsa"), vm.awaitSheet { it is AiSubstituteSheet.Failed })

            nano.substitutes = AiResult.Success(listOf(garlicForSalsa))
            vm.onRetryAsk()
            vm.awaitSheet { it is AiSubstituteSheet.Suggestions }
            assertEquals(3, nano.requests.size)
        }
    }

    @Test
    fun `use it this time picks a one-off for the line here, which never shows on the ingredient`() = runTest(main.dispatcher) {
        nano.substitutes = AiResult.Success(listOf(garlicForSalsa))
        val vm = aiViewModel()
        withState(vm) {
            vm.onAskSubstitute(vm.salsaLine())
            vm.awaitSheet { it is AiSubstituteSheet.Suggestions }

            vm.onUseSuggestion(0)

            val loaded = vm.awaitLoaded { it.lines[3].status is LineStatusView.Substitute }
            assertNull(vm.aiSheet.value)
            val oneOff = loaded.substitutes.getValue(loaded.recipe.lines[3].lineId)!!
            val row = f.db.substitutionDao().get(oneOff)!!
            assertTrue(row.oneOff)
            assertEquals(SubstitutionSource.AI, row.source)
            assertEquals("punchier", row.note)
            assertTrue(OfflineSubstitutionRepository(f.db).observeFor(f.inventory.salsa).first().substitutions.isEmpty())
        }
        // Another recipe missing salsa isn't covered by it.
        val stew = f.awaitState { it.snapshot.recipe(f.chickenStew) != null }.matches.getValue(f.chickenStew)
        assertTrue(stew.lines.none { it.status is LineStatus.Substitute })
    }

    @Test
    fun `use it this time on a planned meal saves the pick to the meal`() = runTest(main.dispatcher) {
        nano.substitutes = AiResult.Success(listOf(garlicForSalsa))
        val mealId = f.meal(recipeId, MealStatus.PLANNED, f.today.plusDays(1))
        val vm = aiViewModel(saved = mapOf("mealId" to mealId))
        withState(vm) {
            val line = vm.salsaLine()
            vm.onAskSubstitute(line)
            vm.awaitSheet { it is AiSubstituteSheet.Suggestions }

            vm.onUseSuggestion(0)

            vm.awaitLoaded { it.lines[3].status is LineStatusView.Substitute }
            val pick = f.db.mealSubstitutionDao().getForMeal(mealId).single()
            assertEquals(line, pick.recipeIngredientId)
            assertTrue(f.db.substitutionDao().get(pick.substitutionId!!)!!.oneOff)

            // A later one-off elsewhere keeps the one the meal uses.
            OfflineSubstitutionRepository(f.db).createFromAi(
                SubstitutionDraft(SubstitutionAmount(f.inventory.salsa, 1.0, "ml"), listOf(SubstitutionAmount(f.inventory.garlic, 1.0, "clove"))),
                oneOff = true,
            )
            assertTrue(f.db.substitutionDao().get(pick.substitutionId)!!.oneOff)
        }
    }

    @Test
    fun `save adds an AI substitution that matching uses from now on`() = runTest(main.dispatcher) {
        nano.substitutes = AiResult.Success(listOf(garlicForSalsa))
        val vm = aiViewModel()
        withState(vm) {
            vm.onAskSubstitute(vm.salsaLine())
            vm.awaitSheet { it is AiSubstituteSheet.Suggestions }

            vm.events.test {
                vm.onSaveSuggestion(0)
                assertEquals(RecipeDetailEvent.SubstituteSaved("salsa"), awaitItem())
            }

            vm.awaitLoaded { it.lines[3].status is LineStatusView.Substitute }
            val saved = OfflineSubstitutionRepository(f.db).observeFor(f.inventory.salsa).first().substitutions.single()
            assertEquals(SubstitutionSource.AI, saved.source)
            assertEquals(listOf("Garlic"), saved.parts.map { it.name })
        }
        val stew = f.awaitState { state -> state.matches[f.chickenStew]?.lines?.any { it.status is LineStatus.Substitute } == true }
        assertTrue(stew.matches.getValue(f.chickenStew).lines.any { it.status is LineStatus.Substitute })
    }

    @Test
    fun `opened from an Almost card, the line's sheet opens once`() = runTest(main.dispatcher) {
        nano.substitutes = AiResult.Success(listOf(garlicForSalsa))
        val probe = viewModel()
        val line = withStateResult(probe) { probe.salsaLine() }
        val handle = SavedStateHandle(mapOf("recipeId" to recipeId, "askLineId" to line))
        val vm = viewModel(handle = handle, ai = aiSubstitutes(nano))
        withState(vm) {
            assertEquals(line, vm.awaitSheet { it is AiSubstituteSheet.Suggestions }!!.lineId)
            assertEquals(true, handle.get<Boolean>(RecipeDetailViewModel.ASKED_KEY))
        }
    }

    private suspend fun <T> TestScope.withStateResult(vm: RecipeDetailViewModel, block: suspend () -> T): T {
        var result: T? = null
        withState(vm) { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }
}
