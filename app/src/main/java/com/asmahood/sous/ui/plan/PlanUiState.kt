package com.asmahood.sous.ui.plan

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.PlanWindow
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.week.SkippedSession
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.pairing.MarinadeTiming
import com.asmahood.sous.engine.plan.LeftoverAllocator
import com.asmahood.sous.ui.recipes.SeasoningPickerView
import java.time.LocalDate

sealed interface PlanUiState {
    data object Loading : PlanUiState

    /**
     * [weeks] are this week from [today] and next week (#372 AC1); [earlier] the days of this week
     * before today, collapsed unless [earlierExpanded] (AC2); [later] the days beyond next week with
     * a meal planned (AC4). [detail] is the tapped slot's sheet, and [picker] the recipe picker open over it for a swap.
     * [seasoningPicker] is the rub or marinade picker open over a planned meal's sheet (#38 AC2),
     * and [tooLate] the warning that the marinade just chosen can't marinate long enough (#15 AC5).
     * [slotPortionsPrompt] follows a change to the open slot's portions (#39 AC2, AC3).
     */
    data class Week(
        val today: LocalDate,
        val weeks: List<WeekUi>,
        val earlier: List<DayUi> = emptyList(),
        val earlierExpanded: Boolean = false,
        val later: List<DayUi> = emptyList(),
        val detail: SlotDetailUi? = null,
        val picker: RecipePickerUi? = null,
        val seasoningPicker: SeasoningPickerView? = null,
        val tooLate: TooLateUi? = null,
        val slotPortionsPrompt: SlotPortionsPrompt? = null,
    ) : PlanUiState
}

/** What a change to the portions eaten at [slot] asks or warns about, over its sheet. */
sealed interface SlotPortionsPrompt {
    val slot: SlotRef

    /**
     * Planned meal [mealId] now cooks [cooks] portions, fewer than the [eaten] at its cook and
     * leftover slots (#39 AC2): cook [eaten] instead? Its leftovers no longer cover [uncovered].
     */
    data class ScaleCook(
        override val slot: SlotRef,
        val mealId: Long,
        val cooks: Int,
        val eaten: Int,
        val uncovered: List<SlotRef>,
    ) : SlotPortionsPrompt

    /** The leftovers of the meal of [dishes] no longer cover [uncovered] (#39 AC3). */
    data class Uncovered(override val slot: SlotRef, val dishes: List<String>, val uncovered: List<SlotRef>) : SlotPortionsPrompt
}

/** What a plan change did, for a snackbar. [cleared] are leftover slots it emptied. */
sealed interface PlanMessage {
    data class Moved(val to: SlotRef, val cleared: List<SlotRef>) : PlanMessage

    data class PortionsChanged(val portions: Int, val cleared: List<SlotRef>) : PlanMessage

    data class Swapped(val recipe: String, val cleared: List<SlotRef>) : PlanMessage

    /** The meal's rub or marinade changed, and its leftovers no longer cover [cleared]. */
    data class SeasoningChanged(val cleared: List<SlotRef>) : PlanMessage

    data class Removed(val cleared: List<SlotRef>) : PlanMessage

    data class MealSkipped(val cleared: List<SlotRef>) : PlanMessage

    data object SlotSkipped : PlanMessage

    data object SkipCleared : PlanMessage

    data object Unassigned : PlanMessage

    /** The meal was cooked or removed meanwhile, so nothing changed. */
    data object MealGone : PlanMessage

    /** The recipe picked for a swap was deleted meanwhile, so nothing changed. */
    data object RecipeGone : PlanMessage

    /** The slot was filled meanwhile, so nothing changed. */
    data object SlotTaken : PlanMessage

    /** The change couldn't be written, so nothing changed. */
    data object SaveFailed : PlanMessage

    /** Leftovers of [name] were planned for [slot]. */
    data class LeftoversAssigned(val name: String, val slot: SlotRef) : PlanMessage

    /** The leftovers picked no longer fill the slot (eaten, gone off, or moved), so nothing changed. */
    data object LeftoversUnavailable : PlanMessage

    /** Add meal planned [dishes] at [slot], with leftovers on [leftoverSlots]. */
    data class MealAdded(val dishes: List<String>, val slot: SlotRef, val leftoverSlots: List<SlotRef>) : PlanMessage

    /** A Plan my week draft was accepted (#37 AC9). */
    data class WeekAccepted(val accepted: com.asmahood.sous.ui.plan.WeekAccepted) : PlanMessage
}

/**
 * What accepting a Plan my week draft did (#37 AC9), handed back to the plan for its snackbar:
 * [sessions] cook sessions written; [skipped] sessions weren't; [keptSlots] leftover slots filled on
 * the plan meanwhile were kept as they are. [tooLate] are the meals planned with a marinade it's
 * already too late to marinate long enough (#15 AC5), each warned about in turn.
 */
data class WeekAccepted(
    val sessions: Int,
    val skipped: List<SkippedSession>,
    val keptSlots: List<SlotRef>,
    val tooLate: List<TooLateUi> = emptyList(),
)

/** A week's days from [start]: [index] 0 is this week (from today on), 1 next week. */
data class WeekUi(val index: Int, val start: LocalDate, val days: List<DayUi>)

/**
 * The Plan tab's days (#372): [earlier] this week's days before today, [weeks] this week from today
 * and next week, and [later] the days beyond next week that have a meal planned (the Plan tab
 * lists only their meals, not their skips or empty slots).
 */
data class PlanDays(val earlier: List<DayUi>, val weeks: List<WeekUi>, val later: List<DayUi>) {
    /** The days a slot sheet can open on: this week from today, next week and later. */
    val openable: List<DayUi> get() = weeks.flatMap { it.days } + later
}

/** A day: its prep for later meals (#35 AC4), then its lunch and dinner. */
data class DayUi(val date: LocalDate, val prep: List<PrepUi>, val lunch: SlotUi, val dinner: SlotUi)

/** Prep a later meal needs today: thawing or starting a marinade. */
sealed interface PrepUi {
    /** The meal at [slot] draws [ingredients] from the freezer: ingredients and made-ahead batches. */
    data class Thaw(val ingredients: List<String>, val slot: SlotRef) : PrepUi

    /**
     * [recipe], cooked at [slot], must start marinating in [marinade] today; [tooLate] when it's
     * already past the time to start it for its minimum time (#15 AC5).
     */
    data class Marinate(val recipe: String, val marinade: String, val slot: SlotRef, val tooLate: Boolean = false) : PrepUi
}

/** Where a leftovers slot's meal was cooked. */
sealed interface SessionRef {
    /** At its cook slot on the plan. */
    data class Slot(val slot: SlotRef) : SessionRef

    /** Off the plan, on [date]. */
    data class CookedOn(val date: LocalDate) : SessionRef

    data object Unknown : SessionRef
}

/** One lunch or dinner (#35 AC2); [ref] is what a tap opens. */
sealed interface SlotUi {
    val ref: SlotRef

    /**
     * Meal [mealId] ([dishes], main first) cooks [portions] here, or cooked them if [cooked];
     * [eatsHere] is the slot's own portions when overridden (AC5), or for a cooked meal the
     * portions not kept as leftovers. [leftoverSlots] eat its leftovers and [unassigned] portions have no slot
     * (AC3). [accent] links it to its leftover slots: null when it has neither.
     */
    data class Cook(
        override val ref: SlotRef,
        val mealId: Long,
        val dishes: List<String>,
        val portions: Int,
        val eatsHere: Int?,
        val cooked: Boolean,
        val leftoverSlots: List<SlotRef>,
        val unassigned: Int,
        val accent: Int?,
    ) : SlotUi

    /** Leftovers of meal [mealId] ([dishes]), cooked at [from]; [portions] when overridden (AC5). */
    data class Leftovers(
        override val ref: SlotRef,
        val mealId: Long,
        val dishes: List<String>,
        val from: SessionRef,
        val portions: Int?,
        val accent: Int?,
    ) : SlotUi

    data class Skip(override val ref: SlotRef) : SlotUi

    data class Empty(override val ref: SlotRef) : SlotUi
}

/**
 * The days of [window] with the plan's [entries] in them: this week's past days, this week from
 * today, next week, then the later days with a meal. [kitchen] links each session to its
 * leftovers, counts unassigned portions and finds the prep; past days have no prep.
 */
internal fun buildPlanDays(window: PlanWindow, entries: List<PlanEntry>, kitchen: KitchenState): PlanDays {
    val today = window.today
    val snapshot = kitchen.snapshot
    val byRef = entries.associateBy { SlotRef(it.slot.date, it.slot.mealType) }
    val leftoverSlotsByMeal = snapshot.planSlots
        .filter { it.kind == SlotKind.LEFTOVERS && it.mealId != null }
        .sortedWith(compareBy({ it.date }, { it.mealType.ordinal }))
        .groupBy({ it.mealId!! }, { SlotRef(it.date, it.mealType) })
    val unassigned = HashMap<Long, Int>()
    fun unassignedOf(mealId: Long) = unassigned.getOrPut(mealId) { LeftoverAllocator.unassignedPortions(snapshot, mealId) }

    // Accents in order of first appearance, for sessions linked to leftovers.
    val accents = LinkedHashMap<Long, Int>()
    entries.sortedWith(compareBy({ it.slot.date }, { it.slot.mealType.ordinal })).forEach { entry ->
        val mealId = entry.slot.mealId ?: return@forEach
        val linked = when (entry.slot.kind) {
            SlotKind.COOK -> leftoverSlotsByMeal[mealId].orEmpty().isNotEmpty() || unassignedOf(mealId) > 0
            SlotKind.LEFTOVERS -> true
            SlotKind.SKIP -> false
        }
        if (linked && mealId !in accents) accents[mealId] = accents.size
    }

    val prep = prepByDay(today, kitchen)

    fun slot(date: LocalDate, mealType: MealType): SlotUi {
        val ref = SlotRef(date, mealType)
        val entry = byRef[ref] ?: return SlotUi.Empty(ref)
        val mealId = entry.slot.mealId
        val meal = entry.meal
        return when (entry.slot.kind) {
            SlotKind.SKIP -> SlotUi.Skip(ref)
            SlotKind.COOK -> if (mealId == null || meal == null) SlotUi.Empty(ref) else SlotUi.Cook(
                ref = ref,
                mealId = mealId,
                dishes = mealName(entry.dishes),
                portions = meal.portions,
                eatsHere = if (meal.status == MealStatus.COOKED) {
                    // Mark as cooked records the portions kept, and gives an unplanned cook's slot
                    // the portions cooked, so what was eaten is the difference.
                    meal.leftoverPortions?.let { meal.portions - it }
                } else {
                    entry.slot.portions
                },
                cooked = meal.status == MealStatus.COOKED,
                leftoverSlots = leftoverSlotsByMeal[mealId].orEmpty(),
                unassigned = unassignedOf(mealId),
                accent = accents[mealId],
            )
            SlotKind.LEFTOVERS -> if (mealId == null || meal == null) SlotUi.Empty(ref) else SlotUi.Leftovers(
                ref = ref,
                mealId = mealId,
                dishes = mealName(entry.dishes),
                from = snapshot.cookSlotOf(mealId)?.let { SessionRef.Slot(SlotRef(it.date, it.mealType)) }
                    ?: snapshot.mealDate(meal)?.let { SessionRef.CookedOn(it) }
                    ?: SessionRef.Unknown,
                portions = entry.slot.portions,
                accent = accents[mealId],
            )
        }
    }

    fun day(date: LocalDate) = DayUi(date, prep[date].orEmpty(), slot(date, MealType.LUNCH), slot(date, MealType.DINNER))
    fun days(from: LocalDate, until: LocalDate) =
        generateSequence(from) { it.plusDays(1) }.takeWhile { it.isBefore(until) }.map(::day).toList()

    val later = entries.filter { it.slot.date.isAfter(window.end) && it.slot.kind != SlotKind.SKIP }
        .map { it.slot.date }.distinct().sorted()
        .map(::day)
    return PlanDays(
        earlier = days(window.thisWeek, today),
        weeks = listOf(
            WeekUi(0, window.thisWeek, days(today, window.nextWeek)),
            WeekUi(1, window.nextWeek, days(window.nextWeek, window.end.plusDays(1))),
        ),
        later = later,
    )
}

/** The dishes' names, main first; seasonings aren't named. */
internal fun mealName(dishes: List<MealDish>): List<String> =
    dishes.filter { it.role != DishRole.SEASONING }.map { it.recipeName }

/**
 * Prep for the planned meals cooked from [today] on, by the day it's due: thawing the day before
 * (#35 AC4), and the meal's marinade on the day it must start ([MarinadeTiming.forMeal], #15 AC3)
 * when that's before the cook day, flagged when it's already too late. Prep due before today is due today.
 */
private fun prepByDay(today: LocalDate, kitchen: KitchenState): Map<LocalDate, List<PrepUi>> {
    val snapshot = kitchen.snapshot
    val result = LinkedHashMap<LocalDate, MutableList<PrepUi>>()
    fun add(day: LocalDate, prep: PrepUi) {
        result.getOrPut(maxOf(day, today)) { mutableListOf() } += prep
    }
    snapshot.plannedCookMeals(today).forEach { planned ->
        val slot = SlotRef(planned.slot.date, planned.slot.mealType)
        val thaw = kitchen.thawNamesOf(planned.meal.id)
        if (thaw.isNotEmpty()) add(slot.date.minusDays(1), PrepUi.Thaw(thaw, slot))

        val main = planned.dishes.firstOrNull { it.role == DishRole.MAIN }
        val timing = MarinadeTiming.forMeal(snapshot, planned.meal.id)
        val start = timing?.startAt?.toLocalDate()
        val marinade = timing?.let { t -> planned.dishes.firstOrNull { it.recipeId == t.marinadeId }?.recipeName }
        if (main != null && start != null && marinade != null && start.isBefore(slot.date)) {
            add(start, PrepUi.Marinate(main.recipeName, marinade, slot, tooLate = timing.tooLate(snapshot.now)))
        }
    }
    return result
}
