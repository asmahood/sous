package com.asmahood.sous.data.week

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.kitchen.toKitchenSettings
import com.asmahood.sous.data.plan.LeftoverAssignment
import com.asmahood.sous.data.plan.SLOT_REF_ORDER
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.di.DefaultDispatcher
import com.asmahood.sous.engine.compose.SideSuggestion
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.pairing.MarinadeTiming
import com.asmahood.sous.engine.pairing.SeasoningPicker
import com.asmahood.sous.engine.snapshot.KitchenSettings
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * [PlanMyWeekRepository] over the shared kitchen state and the Room database. A singleton, so
 * the setup and draft screens share one draft; the draft lives in memory only.
 */
@Singleton
class OfflinePlanMyWeekRepository @Inject constructor(
    private val db: SousDatabase,
    private val clock: Clock,
    private val settingsRepository: SettingsRepository,
    private val kitchenStateRepository: KitchenStateRepository,
    @DefaultDispatcher private val dispatcher: CoroutineDispatcher,
) : PlanMyWeekRepository {

    private val planDao = db.planDao()
    private val mutex = Mutex()
    private val current = MutableStateFlow<WeekDraft?>(null)

    override val draft: StateFlow<WeekDraft?> = current.asStateFlow()

    override suspend fun defaultSetup(): WeekSetup {
        val today = LocalDate.now(clock)
        val dates = (0L until WEEK_DAYS).map { today.plusDays(it) }.toSet()
        val remembered = settingsRepository.settings.first().rememberedCookNights.ifEmpty { DayOfWeek.entries.toSet() }
        return WeekSetup(dates, dates.filterTo(HashSet()) { it.dayOfWeek in remembered })
    }

    override suspend fun build(setup: WeekSetup): WeekDraft = mutex.withLock {
        val remembered = settingsRepository.settings.first().rememberedCookNights
        val planned = setup.dates.mapTo(HashSet()) { it.dayOfWeek }
        settingsRepository.setRememberedCookNights(
            remembered - planned + setup.cookDinners.mapTo(HashSet()) { it.dayOfWeek },
        )
        val kitchen = kitchenStateRepository.state.filterNotNull().first().snapshot
        withContext(dispatcher) { WeekDrafts.build(kitchen, setup) }.also { current.value = it }
    }

    override suspend fun swap(date: LocalDate, recipeId: Long) = edit { WeekDrafts.swap(it, date, recipeId) }

    override suspend fun setLocked(date: LocalDate, locked: Boolean) = edit { WeekDrafts.setLocked(it, date, locked) }

    override suspend fun remove(date: LocalDate) = edit { WeekDrafts.remove(it, date) }

    override suspend fun sideSuggestions(date: LocalDate): List<SideSuggestion> {
        val draft = current.value ?: return emptyList()
        return withContext(dispatcher) { WeekDrafts.sideSuggestions(draft, date) }
    }

    override suspend fun addSide(date: LocalDate, recipeId: Long) = edit { WeekDrafts.addSide(it, date, recipeId) }

    override suspend fun removeSide(date: LocalDate, recipeId: Long) = edit { WeekDrafts.removeSide(it, date, recipeId) }

    override suspend fun assignLeftovers(date: LocalDate, slots: List<LeftoverAssignment>): DraftLeftoversResult =
        mutex.withLock {
            val draft = current.value ?: return@withLock DraftLeftoversResult.NoDraft
            withContext(dispatcher) { WeekDrafts.assignLeftovers(draft, date, slots) }
                .also { if (it is DraftLeftoversResult.Assigned) current.value = it.draft }
        }

    override suspend fun unassignLeftovers(slot: SlotRef) = edit { WeekDrafts.unassignLeftovers(it, slot) }

    override suspend fun regenerate() = edit { DraftEditResult.Updated(WeekDrafts.regenerate(it)) }

    override suspend fun accept(): AcceptResult = mutex.withLock {
        val draft = current.value ?: return@withLock AcceptResult.NoDraft
        val picks = seasoningPicks(draft)
        val settings = if (picks.isEmpty()) null else settingsRepository.settings.first().toKitchenSettings()
        val result = db.withTransaction { write(draft, picks, settings) }
        current.value = null
        result
    }

    override fun discard() {
        current.value = null
    }

    /** Runs [change] on the current draft off the main thread and keeps the result if it changed it. */
    private suspend fun edit(change: (WeekDraft) -> DraftEditResult): DraftEditResult = mutex.withLock {
        val draft = current.value ?: return@withLock DraftEditResult.NoDraft
        withContext(dispatcher) { change(draft) }
            .also { if (it is DraftEditResult.Updated) current.value = it.draft }
    }

    /**
     * The rub or marinade to pre-select for each session with a rubbed or marinated main, by date
     * (#38 AC1): [SeasoningPicker.defaultPick] at the session's portions against the current
     * kitchen state, which is only read when some session needs one.
     */
    private suspend fun seasoningPicks(draft: WeekDraft): Map<LocalDate, Long> {
        val seasoned = draft.sessions.filter { it.main.recipe.seasoning != Seasoning.NONE }
        if (seasoned.isEmpty()) return emptyMap()
        val kitchen = kitchenStateRepository.state.filterNotNull().first()
        return withContext(dispatcher) {
            seasoned.mapNotNull { session ->
                SeasoningPicker.defaultPick(kitchen.snapshot, kitchen.simulation, session.main.recipe.id, session.portions)
                    ?.let { session.date to it.recipe.id }
            }.toMap()
        }
    }

    /**
     * Writes [draft]'s sessions into the plan, keeping what is there, each with its rub or
     * marinade in [picks] (one deleted since is left out), noting each marinade it's already too
     * late to marinate long enough by [settings]' dinner time (#15 AC5). Call in a transaction.
     */
    private suspend fun write(draft: WeekDraft, picks: Map<LocalDate, Long>, settings: KitchenSettings?): AcceptResult.Accepted {
        val today = LocalDate.now(clock)
        val createdAt = clock.instant().truncatedTo(ChronoUnit.MILLIS)
        val mealIds = linkedMapOf<LocalDate, Long>()
        val skipped = mutableListOf<SkippedSession>()
        val kept = mutableListOf<SlotRef>()
        val tooLate = mutableListOf<TooLateMeal>()
        for (session in draft.sessions.sortedBy { it.date }) {
            val reason = when {
                session.date.isBefore(today) -> SkipReason.PAST
                planDao.getSlot(session.date, MealType.DINNER) != null -> SkipReason.DINNER_TAKEN
                else -> null
            }
            if (reason != null) {
                skipped += SkippedSession(session.date, reason)
                continue
            }
            val pick = picks[session.date]
            val recipes = planDao.getRecipes(listOf(session.main.recipe.id) + session.sides.map { it.id } + listOfNotNull(pick))
                .associateBy { it.id }
            val main = recipes[session.main.recipe.id]
            if (main == null) {
                skipped += SkippedSession(session.date, SkipReason.RECIPE_GONE)
                continue
            }
            val mealId = planDao.insertMeal(
                MealEntity(
                    status = MealStatus.PLANNED,
                    portions = session.portions,
                    leftoverPortions = null,
                    cookedAt = null,
                    ratingDismissed = false,
                    createdAt = createdAt,
                ),
            )
            planDao.insertDishes(
                listOf(dish(mealId, main, DishRole.MAIN)) +
                    session.sides.mapNotNull { recipes[it.id] }.map { dish(mealId, it, DishRole.SIDE) } +
                    listOfNotNull(pick?.let { recipes[it] }?.let { dish(mealId, it, DishRole.SEASONING) }),
            )
            planDao.insertSlot(slot(session.date, MealType.DINNER, SlotKind.COOK, mealId, portions = null))
            for (leftover in session.leftovers) {
                if (planDao.getSlot(leftover.date, leftover.mealType) != null) {
                    kept += SlotRef(leftover.date, leftover.mealType)
                    continue
                }
                planDao.insertSlot(slot(leftover.date, leftover.mealType, SlotKind.LEFTOVERS, mealId, leftover.portions))
            }
            pick?.let { recipes[it] }?.let { seasoning -> tooLate(seasoning, session.date, settings) }?.let { tooLate += it }
            mealIds[session.date] = mealId
        }
        return AcceptResult.Accepted(mealIds, skipped, kept.sortedWith(SLOT_REF_ORDER), tooLate)
    }

    /** [seasoning] for the dinner on [date] when it's a marinade already too late to start; else null. */
    private fun tooLate(seasoning: RecipeEntity, date: LocalDate, settings: KitchenSettings?): TooLateMeal? {
        val timing = MarinadeTiming.of(settings ?: return null, clock.zone, date, MealType.DINNER, seasoning.toModel())
            ?.takeIf { it.tooLate(clock.instant()) } ?: return null
        return TooLateMeal(SlotRef(date, MealType.DINNER), seasoning.name, timing.marinateMinHours)
    }

    private fun slot(date: LocalDate, mealType: MealType, kind: SlotKind, mealId: Long, portions: Int?) =
        PlanSlotEntity(date = date, mealType = mealType, kind = kind, mealId = mealId, portions = portions, consumedAt = null)

    private fun dish(mealId: Long, recipe: RecipeEntity, role: DishRole) = MealDishEntity(
        mealId = mealId,
        recipeId = recipe.id,
        recipeName = recipe.name,
        role = role,
        rating = null,
        ratedAt = null,
    )

    private companion object {
        const val WEEK_DAYS = 7L
    }
}
