package com.asmahood.sous.data.week

import com.asmahood.sous.data.kitchen.KitchenFixture
import com.asmahood.sous.data.plan.LeftoverAssignment
import com.asmahood.sous.data.plan.OfflinePlanRepository
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType.DINNER
import com.asmahood.sous.engine.model.MealType.LUNCH
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.plan.ClashKind
import com.asmahood.sous.engine.plan.LeftoverSlot
import com.asmahood.sous.engine.plan.VarietyClash
import com.asmahood.sous.testing.SousTestRunner
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Plan my week over a real database and the shared kitchen state (#37 AC1, AC6, AC8, AC9).
 *
 * The fixture's mains: Garlic chicken (Ready), Chicken stew (Almost) and Big feast (Needs
 * shopping); one side, Garlic bread. Today is Wednesday; dinners eat 2 portions, lunches 1, and
 * leftovers keep up to 2 days.
 */
@RunWith(SousTestRunner::class)
class PlanMyWeekRepositoryTest {

    private val dispatcher = StandardTestDispatcher()
    private val f = KitchenFixture(Instant.parse("2026-12-02T12:00:00Z"), dispatcher)
    private val repository by lazy {
        OfflinePlanMyWeekRepository(f.db, f.clock, f.settings, f.repository, f.dispatcher)
    }
    private val plan by lazy { OfflinePlanRepository(f.db, f.clock, f.settings, f.repository) }

    private val wed get() = f.today
    private val thu get() = wed.plusDays(1)
    private val fri get() = wed.plusDays(2)
    private val sat get() = wed.plusDays(3)
    private val sun get() = wed.plusDays(4)
    private val mon get() = wed.plusDays(5)
    private val tue get() = wed.plusDays(6)
    private val week get() = (0L until 7).map { wed.plusDays(it) }.toSet()

    @Before
    fun setUp() = runTest(dispatcher) {
        f.seed()
        f.setSettings { it.copy(dinnerPortions = 2, lunchPortions = 1, maxLeftoverDays = 2) }
    }

    @After
    fun tearDown() = f.close()

    private suspend fun buildWedFri(): WeekDraft = repository.build(WeekSetup(week, setOf(wed, fri)))

    private fun WeekDraft.on(date: LocalDate) = session(date)!!

    private fun WeekDraft.mainOn(date: LocalDate) = on(date).main.recipe.name

    private fun DraftEditResult.draft() = (this as DraftEditResult.Updated).draft

    private fun lo(date: LocalDate, type: com.asmahood.sous.engine.model.MealType, portions: Int) =
        LeftoverSlot(date, type, portions)

    // ---- Preferences ----

    @Test
    fun `the default setup is the next 7 days, cooking every day when never set`() = runTest(dispatcher) {
        val setup = repository.defaultSetup()

        assertEquals(week, setup.dates)
        assertEquals(week, setup.cookDinners)
    }

    @Test
    fun `the default setup cooks on the weekdays remembered`() = runTest(dispatcher) {
        f.setSettings { it.copy(rememberedCookNights = setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY)) }

        assertEquals(setOf(fri, mon), repository.defaultSetup().cookDinners)
    }

    @Test
    fun `building remembers the cook weekdays of the planned days and keeps the others`() = runTest(dispatcher) {
        f.setSettings { it.copy(rememberedCookNights = setOf(DayOfWeek.THURSDAY, DayOfWeek.SATURDAY)) }

        repository.build(WeekSetup(setOf(wed, thu, fri), setOf(wed)))

        assertEquals(setOf(DayOfWeek.WEDNESDAY, DayOfWeek.SATURDAY), f.settings.settings.value.rememberedCookNights)
    }

    // ---- Build ----

    @Test
    fun `a draft proposes a session per cook dinner with its leftovers, gaps and summary`() = runTest(dispatcher) {
        val draft = buildWedFri()

        assertSame(draft, repository.draft.value)
        assertEquals(listOf(wed, fri), draft.sessions.map { it.date })
        assertEquals("Garlic chicken", draft.mainOn(wed))
        assertEquals(6, draft.on(wed).portions)
        assertEquals(listOf(lo(thu, LUNCH, 1), lo(thu, DINNER, 2), lo(fri, LUNCH, 1)), draft.on(wed).leftovers)
        assertEquals(0, draft.on(wed).unassignedPortions)
        assertEquals(listOf("Big feast"), draft.on(wed).alternatives.map { it.recipe.name })
        assertEquals("Chicken stew", draft.mainOn(fri))
        assertEquals(
            listOf(SlotRef(wed, LUNCH), SlotRef(mon, LUNCH), SlotRef(mon, DINNER), SlotRef(tue, LUNCH), SlotRef(tue, DINNER)),
            draft.gaps,
        )
        assertEquals(listOf("Canned tomatoes", "Chicken thigh", "Salsa"), draft.summary.groceryItems.map { it.name })
        assertTrue(draft.kept.isEmpty())
        assertTrue(draft.avoid.isEmpty())
    }

    @Test
    fun `dinners already on the plan are kept and past cook dinners left out`() = runTest(dispatcher) {
        f.meal(f.bigFeast, MealStatus.PLANNED, fri)
        f.awaitState { state -> state.snapshot.planSlots.isNotEmpty() }
        val yesterday = wed.minusDays(1)

        val draft = repository.build(WeekSetup(week + yesterday, setOf(yesterday, wed, fri)))

        assertEquals(listOf(fri), draft.kept)
        assertEquals(setOf(wed, fri), draft.cookDinners)
        assertEquals(listOf(wed), draft.sessions.map { it.date })
        assertFalse(SlotRef(fri, DINNER) in draft.gaps)
    }

    // ---- Swap ----

    @Test
    fun `swapping takes an alternative's portions and leftovers`() = runTest(dispatcher) {
        val before = buildWedFri()
        val option = before.on(wed).alternatives.single()

        val draft = repository.swap(wed, f.bigFeast).draft()

        assertEquals("Big feast", draft.mainOn(wed))
        assertEquals(option.portions, draft.on(wed).portions)
        assertEquals(option.leftovers.slots, draft.on(wed).leftovers)
        assertEquals(listOf("Garlic chicken"), draft.on(wed).alternatives.map { it.recipe.name })
        assertEquals("Chicken stew", draft.mainOn(fri))
        assertNotEquals(before.summary, draft.summary)
        assertSame(draft, repository.draft.value)
    }

    @Test
    fun `only a session's options can be swapped in`() = runTest(dispatcher) {
        buildWedFri()

        assertEquals(DraftEditResult.NotAnOption(f.chickenStew), repository.swap(wed, f.chickenStew))
        assertEquals(DraftEditResult.NoSession(thu), repository.swap(thu, f.bigFeast))
    }

    @Test
    fun `a swapped-in option leaves out slots another session has taken since`() = runTest(dispatcher) {
        f.setSettings { it.copy(maxLeftoverDays = 4) }
        buildWedFri()
        repository.unassignLeftovers(SlotRef(thu, LUNCH))
        repository.unassignLeftovers(SlotRef(sat, LUNCH))
        repository.assignLeftovers(wed, listOf(LeftoverAssignment(SlotRef(sat, LUNCH))))
        val option = repository.draft.value!!.on(fri).alternatives.single()
        assertTrue(lo(sat, LUNCH, 1) in option.leftovers.slots)

        val draft = repository.swap(fri, option.recipe.id).draft()

        assertEquals(option.leftovers.slots - lo(sat, LUNCH, 1), draft.on(fri).leftovers)
        assertEquals(option.leftovers.unassigned + 1, draft.on(fri).unassignedPortions)
    }

    @Test
    fun `variety clashes are checked again after a swap`() = runTest(dispatcher) {
        buildWedFri()
        repository.swap(wed, f.bigFeast)

        val draft = repository.swap(fri, f.bigFeast).draft()

        assertEquals(listOf(VarietyClash(ClashKind.RECIPE, fri)), draft.on(wed).main.clashes)
        assertEquals(listOf(VarietyClash(ClashKind.RECIPE, wed)), draft.on(fri).main.clashes)
        assertEquals(
            listOf(VarietyClash(ClashKind.RECIPE, wed)),
            draft.on(fri).options.single { it.recipe.id == f.bigFeast }.clashes,
        )
    }

    // ---- Lock, remove, regenerate ----

    @Test
    fun `regenerate keeps locked sessions with their sides and re-plans the others away from their mains`() = runTest(dispatcher) {
        val first = buildWedFri()
        repository.setLocked(wed, true)
        repository.addSide(wed, f.garlicBread)

        val second = repository.regenerate().draft()

        assertTrue(second.on(wed).locked)
        assertEquals("Garlic chicken", second.mainOn(wed))
        assertEquals(listOf("Garlic bread"), second.on(wed).sides.map { it.name })
        assertEquals(first.on(wed).leftovers, second.on(wed).leftovers)
        assertEquals("Big feast", second.mainOn(fri))
        assertEquals(setOf(f.chickenStew), second.avoid)

        val third = repository.regenerate().draft()

        assertEquals(setOf(f.chickenStew, f.bigFeast), third.avoid)
        assertEquals("Garlic chicken", third.mainOn(wed))
    }

    @Test
    fun `unlocking lets regenerate re-plan the session`() = runTest(dispatcher) {
        buildWedFri()
        repository.setLocked(wed, true)
        repository.setLocked(wed, false)

        val draft = repository.regenerate().draft()

        assertFalse(draft.on(wed).locked)
        assertTrue(f.garlicChicken in draft.avoid)
    }

    @Test
    fun `removing a session frees its dinner and leftovers and regenerate doesn't bring it back`() = runTest(dispatcher) {
        buildWedFri()

        val draft = repository.remove(fri).draft()

        assertEquals(listOf(wed), draft.sessions.map { it.date })
        assertEquals(setOf(wed), draft.cookDinners)
        assertTrue(SlotRef(fri, DINNER) in draft.gaps)
        assertTrue(SlotRef(sat, LUNCH) in draft.gaps)
        assertEquals(DraftEditResult.NoSession(fri), repository.remove(fri))
        assertEquals(listOf(wed), repository.regenerate().draft().sessions.map { it.date })
    }

    // ---- Sides ----

    @Test
    fun `sides are suggested, added and taken off`() = runTest(dispatcher) {
        buildWedFri()
        assertEquals(listOf("Garlic bread"), repository.sideSuggestions(wed).map { it.recipe.name })

        val added = repository.addSide(wed, f.garlicBread).draft()

        assertEquals(listOf("Garlic bread"), added.on(wed).sides.map { it.name })
        assertTrue(repository.sideSuggestions(wed).isEmpty())
        assertSame(added, repository.addSide(wed, f.garlicBread).draft())
        assertEquals(DraftEditResult.NotASide(f.bigFeast), repository.addSide(wed, f.bigFeast))
        assertTrue(repository.sideSuggestions(thu).isEmpty())

        val removed = repository.removeSide(wed, f.garlicBread).draft()

        assertTrue(removed.on(wed).sides.isEmpty())
    }

    // ---- Leftovers ----

    @Test
    fun `leftovers are moved like on the plan, all or nothing`() = runTest(dispatcher) {
        buildWedFri()

        val unassigned = repository.unassignLeftovers(SlotRef(thu, DINNER)).draft()
        assertEquals(listOf(lo(thu, LUNCH, 1), lo(fri, LUNCH, 1)), unassigned.on(wed).leftovers)
        assertEquals(2, unassigned.on(wed).unassignedPortions)
        assertTrue(SlotRef(thu, DINNER) in unassigned.gaps)

        val assigned = repository.assignLeftovers(wed, listOf(LeftoverAssignment(SlotRef(thu, DINNER))))
        val draft = (assigned as DraftLeftoversResult.Assigned).draft
        assertEquals(listOf(lo(thu, LUNCH, 1), lo(thu, DINNER, 2), lo(fri, LUNCH, 1)), draft.on(wed).leftovers)
        assertEquals(0, draft.on(wed).unassignedPortions)
    }

    @Test
    fun `leftover slots are refused like on the plan`() = runTest(dispatcher) {
        buildWedFri()
        repository.unassignLeftovers(SlotRef(thu, DINNER))
        suspend fun assign(slot: SlotRef, portions: Int? = null) =
            repository.assignLeftovers(wed, listOf(LeftoverAssignment(slot, portions)))

        assertEquals(DraftLeftoversResult.SlotTaken(SlotRef(thu, LUNCH)), assign(SlotRef(thu, LUNCH)))
        assertEquals(DraftLeftoversResult.SlotTaken(SlotRef(fri, DINNER)), assign(SlotRef(fri, DINNER)))
        assertEquals(DraftLeftoversResult.SlotTaken(SlotRef(sat, LUNCH)), assign(SlotRef(sat, LUNCH)))
        assertEquals(DraftLeftoversResult.NotAfterCook(SlotRef(wed, LUNCH)), assign(SlotRef(wed, LUNCH)))
        assertEquals(DraftLeftoversResult.PastUseBy(SlotRef(mon, LUNCH), fri), assign(SlotRef(mon, LUNCH)))
        assertEquals(DraftLeftoversResult.NotEnoughPortions(SlotRef(thu, DINNER), 2), assign(SlotRef(thu, DINNER), 3))
        assertEquals(DraftLeftoversResult.NoSession(thu), repository.assignLeftovers(thu, listOf(LeftoverAssignment(SlotRef(fri, LUNCH)))))
        assertEquals(DraftEditResult.NoLeftovers(SlotRef(mon, LUNCH)), repository.unassignLeftovers(SlotRef(mon, LUNCH)))
        assertEquals(2, repository.draft.value!!.on(wed).leftovers.size)
    }

    @Test
    fun `a slot on the plan can't take leftovers`() = runTest(dispatcher) {
        f.portionsOverride(mon, 1, LUNCH)
        f.awaitState { state -> state.snapshot.planSlots.isNotEmpty() }
        f.setSettings { it.copy(maxLeftoverDays = 6) }
        f.awaitState { state -> state.snapshot.settings.maxLeftoverDays == 6 }
        repository.build(WeekSetup(week, setOf(wed)))

        assertEquals(
            DraftLeftoversResult.SlotTaken(SlotRef(mon, LUNCH)),
            repository.assignLeftovers(wed, listOf(LeftoverAssignment(SlotRef(mon, LUNCH)))),
        )
    }

    // ---- Accept ----

    @Test
    fun `accepting writes every session with its dishes and leftovers in the plan`() = runTest(dispatcher) {
        buildWedFri()
        repository.addSide(wed, f.garlicBread)

        val result = repository.accept() as AcceptResult.Accepted

        assertEquals(setOf(wed, fri), result.mealIds.keys)
        assertTrue(result.skippedSessions.isEmpty())
        assertTrue(result.keptSlots.isEmpty())
        assertNull(repository.draft.value)
        val entries = plan.observeSlots(wed, tue).first()
        val wedMeal = result.mealIds.getValue(wed)
        val wedSlots = entries.filter { it.meal?.id == wedMeal }
        assertEquals(
            listOf(
                Triple(SlotRef(wed, DINNER), SlotKind.COOK, null),
                Triple(SlotRef(thu, LUNCH), SlotKind.LEFTOVERS, 1),
                Triple(SlotRef(thu, DINNER), SlotKind.LEFTOVERS, 2),
                Triple(SlotRef(fri, LUNCH), SlotKind.LEFTOVERS, 1),
            ),
            wedSlots.map { Triple(SlotRef(it.slot.date, it.slot.mealType), it.slot.kind, it.slot.portions) },
        )
        val meal = wedSlots.first()
        assertEquals(MealStatus.PLANNED, meal.meal!!.status)
        assertEquals(6, meal.meal.portions)
        assertEquals(
            listOf(DishRole.MAIN to "Garlic chicken", DishRole.SIDE to "Garlic bread"),
            meal.dishes.map { it.role to it.recipeName },
        )
        assertEquals(5, entries.count { it.meal?.id == result.mealIds.getValue(fri) })
        assertEquals(AcceptResult.NoDraft, repository.accept())
    }

    @Test
    fun `accepting pre-selects the rub each rubbed main comes with`() = runTest(dispatcher) {
        val chicken = f.db.planDao().getRecipes(listOf(f.garlicChicken)).single()
        f.db.recipeDao().update(chicken.copy(seasoning = Seasoning.RUBBED, defaultSeasoningId = f.cajunRub))
        f.awaitState { it.snapshot.recipe(f.garlicChicken)?.defaultSeasoningId == f.cajunRub }
        val draft = buildWedFri()
        if (draft.on(wed).main.recipe.id != f.garlicChicken) repository.swap(wed, f.garlicChicken)

        val result = repository.accept() as AcceptResult.Accepted

        val dishes = f.db.planDao().getDishes(result.mealIds.getValue(wed)).sortedBy { it.id }
        assertEquals(
            listOf(DishRole.MAIN to "Garlic chicken", DishRole.SEASONING to "Cajun rub"),
            dishes.map { it.role to it.recipeName },
        )
        assertTrue(f.db.planDao().getDishes(result.mealIds.getValue(fri)).none { it.role == DishRole.SEASONING })
        assertEquals(emptyList<TooLateMeal>(), result.tooLate)
    }

    @Test
    fun `a rub chosen in the draft is accepted in place of the default, and None this time writes none (#389)`() = runTest(dispatcher) {
        val chicken = f.db.planDao().getRecipes(listOf(f.garlicChicken)).single()
        f.db.recipeDao().update(chicken.copy(seasoning = Seasoning.RUBBED, defaultSeasoningId = f.cajunRub))
        val jerk = f.recipe("Jerk rub", RecipeType.SPICE_RUB)
        f.awaitState { it.snapshot.recipe(f.garlicChicken)?.defaultSeasoningId == f.cajunRub && it.snapshot.recipe(jerk) != null }
        val draft = buildWedFri()
        if (draft.on(wed).main.recipe.id != f.garlicChicken) repository.swap(wed, f.garlicChicken)
        val kitchen = f.awaitState { true }
        // Until chosen, the draft shows the default: the rub it comes with.
        assertEquals(mapOf(f.garlicChicken to f.cajunRub), repository.draft.value!!.on(wed).seasoningsIn(kitchen))

        val chosen = repository.setSeasoning(wed, f.garlicChicken, jerk) as DraftEditResult.Updated
        assertEquals(mapOf(f.garlicChicken to jerk), chosen.draft.on(wed).seasoningsIn(kitchen))
        assertEquals(DraftEditResult.NotAnOption(f.cajunRub), repository.setSeasoning(wed, f.cajunRub, jerk))
        assertEquals(DraftEditResult.NoSession(thu), repository.setSeasoning(thu, f.garlicChicken, jerk))

        val result = repository.accept() as AcceptResult.Accepted

        assertEquals(jerk, f.db.planDao().getDishes(result.mealIds.getValue(wed)).single { it.role == DishRole.SEASONING }.recipeId)
    }

    @Test
    fun `None this time chosen in the draft writes no seasoning (#389)`() = runTest(dispatcher) {
        val chicken = f.db.planDao().getRecipes(listOf(f.garlicChicken)).single()
        f.db.recipeDao().update(chicken.copy(seasoning = Seasoning.RUBBED, defaultSeasoningId = f.cajunRub))
        f.awaitState { it.snapshot.recipe(f.garlicChicken)?.defaultSeasoningId == f.cajunRub }
        val draft = buildWedFri()
        if (draft.on(wed).main.recipe.id != f.garlicChicken) repository.swap(wed, f.garlicChicken)

        repository.setSeasoning(wed, f.garlicChicken, null)
        val result = repository.accept() as AcceptResult.Accepted

        assertTrue(f.db.planDao().getDishes(result.mealIds.getValue(wed)).none { it.role == DishRole.SEASONING })
    }

    @Test
    fun `accepting reports the marinades already too late to marinate long enough`() = runTest(dispatcher) {
        // Each main comes with the marinade and sits in it 8 hours: the time is the dish's (#387).
        val marinade = f.recipe("Overnight marinade", RecipeType.MARINADE)
        f.lines(marinade, KitchenFixture.Line(f.inventory.salt, null))
        for (main in listOf(f.garlicChicken, f.chickenStew)) {
            val recipe = f.db.planDao().getRecipes(listOf(main)).single()
            f.db.recipeDao().update(recipe.copy(seasoning = Seasoning.MARINATED, marinateMinHours = 8.0, defaultSeasoningId = marinade))
        }
        f.awaitState { kitchen ->
            listOf(f.garlicChicken, f.chickenStew).all { kitchen.snapshot.recipe(it)?.defaultSeasoningId == marinade }
        }
        val draft = buildWedFri()
        if (draft.on(wed).main.recipe.id != f.garlicChicken) repository.swap(wed, f.garlicChicken)

        val result = repository.accept() as AcceptResult.Accepted

        // Wednesday's dinner at 18:00 needed it started by 10:00, and it's noon; Friday's has time.
        assertEquals(marinade, f.db.planDao().getDishes(result.mealIds.getValue(wed)).single { it.role == DishRole.SEASONING }.recipeId)
        assertEquals(listOf(TooLateMeal(SlotRef(wed, DINNER), "Overnight marinade", 8.0)), result.tooLate)
    }

    @Test
    fun `accepting keeps slots filled since and reports them`() = runTest(dispatcher) {
        buildWedFri()
        f.meal(f.bigFeast, MealStatus.PLANNED, fri)
        plan.skip(SlotRef(thu, LUNCH))

        val result = repository.accept() as AcceptResult.Accepted

        assertEquals(setOf(wed), result.mealIds.keys)
        assertEquals(listOf(SkippedSession(fri, SkipReason.DINNER_TAKEN)), result.skippedSessions)
        assertEquals(listOf(SlotRef(thu, LUNCH)), result.keptSlots)
        val entries = plan.observeSlots(wed, tue).first().associateBy { SlotRef(it.slot.date, it.slot.mealType) }
        assertEquals(SlotKind.SKIP, entries.getValue(SlotRef(thu, LUNCH)).slot.kind)
        assertEquals("dish", entries.getValue(SlotRef(fri, DINNER)).dishes.single().recipeName)
        assertEquals(result.mealIds.getValue(wed), entries.getValue(SlotRef(thu, DINNER)).meal!!.id)
        assertFalse(SlotRef(sat, LUNCH) in entries)
    }

    @Test
    fun `accepting skips sessions now in the past or whose main was deleted`() = runTest(dispatcher) {
        buildWedFri()
        f.db.openHelper.writableDatabase.execSQL("DELETE FROM recipe WHERE id = ${f.chickenStew}")
        f.clock.now = f.clock.now.plusSeconds(24 * 60 * 60)

        val result = repository.accept() as AcceptResult.Accepted

        assertEquals(
            listOf(SkippedSession(wed, SkipReason.PAST), SkippedSession(fri, SkipReason.RECIPE_GONE)),
            result.skippedSessions,
        )
        assertTrue(result.mealIds.isEmpty())
        assertTrue(plan.observeSlots(wed, tue).first().isEmpty())
    }

    @Test
    fun `there is nothing to edit or accept without a draft`() = runTest(dispatcher) {
        assertEquals(DraftEditResult.NoDraft, repository.swap(wed, f.bigFeast))
        assertEquals(DraftLeftoversResult.NoDraft, repository.assignLeftovers(wed, listOf(LeftoverAssignment(SlotRef(thu, LUNCH)))))
        assertEquals(DraftEditResult.NoDraft, repository.regenerate())
        assertTrue(repository.sideSuggestions(wed).isEmpty())
        assertEquals(AcceptResult.NoDraft, repository.accept())

        buildWedFri()
        repository.discard()

        assertNull(repository.draft.value)
    }
}
