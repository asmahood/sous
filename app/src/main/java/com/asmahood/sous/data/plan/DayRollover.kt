package com.asmahood.sous.data.plan

import android.util.Log
import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.data.kitchen.DayTicker
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.di.ApplicationScope
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.SlotKind
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** A LEFTOVERS slot the rollover marked eaten. */
data class RolledSlot(
    /** The slot, now consumed. */
    val slot: PlanSlot,
    /** Portions already eaten by hand on the slot's day that counted toward it. */
    val eatenByHand: Double,
    /** Portions the rollover deducted from the meal's leftovers: what the slot still needed, or what was left. */
    val deducted: Double,
    /** The action of its eat events, which [InventoryRepository.undo] takes; null when nothing was deducted. */
    val actionId: String?,
)

/** The outcome of [DayRollover.correctNotEaten]. */
sealed interface NotEatenResult {
    /** The slot's eats are undone, its portions back in stock unassigned, and the slot is empty. */
    data object Corrected : NotEatenResult

    /**
     * A later change touched leftovers the slot ate (another slot of the meal rolled over from the
     * same item, or a hand eat). Nothing changed; correcting the later change first lets this one go.
     */
    data object Superseded : NotEatenResult

    /** The slot isn't a LEFTOVERS slot the rollover ate (already corrected, or never rolled). Nothing changed. */
    data object NotRolled : NotEatenResult
}

/**
 * Keeps the plan in step with time (#43 AC1, #40 AC4): what happens to the plan once a day has
 * ended. A day has ended when it is before today, by the clock's zone.
 */
interface DayRollover {

    /**
     * Eats the uneaten LEFTOVERS slots of days that have ended whose meal is cooked, in slot order
     * (all of them, however many days were missed), in one transaction, and returns them.
     *
     * Each slot eats its portions (the slot's default portions when it has none). Leftovers of the
     * meal eaten by hand on the slot's day count first: they go to that day's slots in slot order,
     * and the rollover deducts only what each slot still needs. Extra hand eats stay extras.
     * The rest is eaten from the meal's leftover items like [InventoryRepository.eatPortions] (EAT
     * events, undoable) under [actionId]: first items still good on the slot's date, soonest last
     * date first, then any others (unfrozen first, soonest use-by first). When the items are gone
     * or short, it eats what there is. Either way the slot is marked consumed, so running again
     * changes nothing.
     *
     * COOK and SKIP slots aren't touched, nor LEFTOVERS slots whose meal is still planned: its cook
     * was missed ([observeMissedMeals]), and they roll over once it is marked cooked.
     */
    suspend fun rollOver(): List<RolledSlot>

    /**
     * COOK slots of days that have ended whose meal is still planned, with their meals and dishes,
     * by date then lunch before dinner: meals the user hasn't said they cooked. Read only; emits
     * again on every plan change and when the day changes.
     */
    fun observeMissedMeals(): Flow<List<PlanEntry>>

    /**
     * Corrects rolled-over LEFTOVERS [slot] to "didn't eat" (#43 AC4), in one transaction: undoes
     * its eats ([actionId]) so the portions return to stock, then empties the slot so they are
     * unassigned and the slot doesn't roll over again. A slot that ate nothing (hand eats covered it,
     * or its leftovers were gone) is just emptied.
     */
    suspend fun correctNotEaten(slot: SlotRef): NotEatenResult

    companion object {
        /** Every rollover action id starts with this. */
        internal const val ACTION_ID_PREFIX = "day-rollover:"

        /**
         * The action id of the eats the rollover made for LEFTOVERS [slot], to undo them (a "didn't
         * eat" correction). Only the latest change to an item can be undone: if a later slot of the
         * same meal was eaten from the same item, the undo is
         * [com.asmahood.sous.data.inventory.UndoResult.Superseded].
         */
        fun actionId(slot: PlanSlot): String = "$ACTION_ID_PREFIX${slot.mealId}:${slot.date}:${slot.mealType}"
    }
}

/** [DayRollover] backed by the Room database. */
@Singleton
class OfflineDayRollover @Inject constructor(
    private val db: SousDatabase,
    private val clock: Clock,
    private val settingsRepository: SettingsRepository,
    private val inventoryRepository: InventoryRepository,
    private val ticker: DayTicker,
) : DayRollover {

    private val planDao = db.planDao()
    private val eventDao = db.inventoryEventDao()

    override suspend fun rollOver(): List<RolledSlot> {
        val settings = settingsRepository.settings.first()
        return db.withTransaction {
            val today = LocalDate.ofInstant(clock.instant(), clock.zone)
            val now = clock.instant().truncatedTo(ChronoUnit.MILLIS)
            val slots = planDao.getLeftoverSlotsToRollOver(today)
                .sortedWith(compareBy({ it.date }, { it.mealType.ordinal }))
            // Hand eats count toward one meal's slots on one day, in slot order.
            val handEaten = mutableMapOf<Pair<Long, LocalDate>, Double>()
            slots.map { slot ->
                val mealId = checkNotNull(slot.mealId)
                val portions = (slot.portions ?: settings.portionsFor(slot.mealType)).toDouble()
                val day = mealId to slot.date
                val credit = handEaten.getOrPut(day) {
                    eventDao.portionsEaten(
                        mealId,
                        from = slot.date.atStartOfDay(clock.zone).toInstant(),
                        until = slot.date.plusDays(1).atStartOfDay(clock.zone).toInstant(),
                        excludedActionPrefix = DayRollover.ACTION_ID_PREFIX,
                    )
                }
                val counted = minOf(credit, portions).coerceAtLeast(0.0)
                handEaten[day] = credit - counted
                val consumed = slot.copy(consumedAt = now)
                val actionId = DayRollover.actionId(consumed.toModel())
                val deducted = eat(slot, portions - counted, settings.maxLeftoverDays, actionId)
                planDao.markConsumed(slot.date, slot.mealType, now)
                RolledSlot(consumed.toModel(), counted, deducted, actionId.takeIf { deducted > 0 })
            }
        }
    }

    /** Eats up to [portions] of [slot]'s meal's leftover items under [actionId]; returns the portions eaten. */
    private suspend fun eat(slot: PlanSlotEntity, portions: Double, maxLeftoverDays: Int, actionId: String): Double {
        if (portions <= EPSILON) return 0.0
        val mealId = checkNotNull(slot.mealId)
        val items = planDao.getLeftoverItems(mealId)
        if (items.isEmpty()) return 0.0
        val cookDate = planDao.getCookSlot(mealId)?.date
            ?: planDao.getMeal(mealId)?.cookedAt?.let { LocalDate.ofInstant(it, clock.zone) }
        val limit = cookDate?.plusDays(maxLeftoverDays.toLong())
        var need = portions
        for (item in eatOrder(items, slot.date, limit)) {
            if (need <= EPSILON) break
            val take = minOf(need, item.amount ?: 0.0)
            if (take <= EPSILON) continue
            inventoryRepository.eatPortions(item.id, take, actionId)
            need -= take
        }
        return portions - need.coerceAtLeast(0.0)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeMissedMeals(): Flow<List<PlanEntry>> =
        ticker.days().flatMapLatest { today ->
            planDao.observeMissedCookSlots(today).map { rows ->
                rows.map { it.toEntry() }.sortedWith(compareBy({ it.slot.date }, { it.slot.mealType.ordinal }))
            }
        }

    override suspend fun correctNotEaten(slot: SlotRef): NotEatenResult = db.withTransaction {
        val entity = planDao.getSlot(slot.date, slot.mealType)
        if (entity == null || entity.kind != SlotKind.LEFTOVERS || entity.consumedAt == null) {
            return@withTransaction NotEatenResult.NotRolled
        }
        when (inventoryRepository.undo(DayRollover.actionId(entity.toModel()))) {
            UndoResult.Superseded -> NotEatenResult.Superseded
            // NotFound: the rollover ate nothing for this slot.
            UndoResult.Undone, UndoResult.NotFound -> {
                planDao.deleteSlot(slot.date, slot.mealType)
                NotEatenResult.Corrected
            }
        }
    }

    private companion object {
        const val EPSILON = 1e-9

        /**
         * [items] in the order a slot on [date] eats them: those still good on [date] first, then
         * the rest, unfrozen before frozen; each soonest last date first, then by id.
         */
        fun eatOrder(items: List<InventoryItemEntity>, date: LocalDate, limit: LocalDate?): List<InventoryItemEntity> =
            items.map { it to it.toSource(limit) }
                .sortedWith(
                    compareBy<Pair<InventoryItemEntity, LeftoverSource>> { (_, source) -> !LeftoverCoverage.goodOn(source, date) }
                        .thenBy { (_, source) -> !LeftoverCoverage.goodOn(source, date) && source.frozen }
                        .thenBy(nullsLast()) { (_, source) -> source.lastDate }
                        .thenBy { (item, _) -> item.id },
                )
                .map { it.first }
    }
}

/**
 * Runs the [DayRollover] for the app: when it starts (so on app open after the process was gone)
 * and again just after each local midnight while it runs, as [DayTicker] reports the date.
 */
@Singleton
class DayRolloverRunner @Inject constructor(
    private val rollover: DayRollover,
    private val ticker: DayTicker,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private var job: Job? = null

    /** Starts rolling over; calling it again does nothing. */
    @Synchronized
    fun start() {
        if (job != null) return
        job = scope.launch {
            ticker.days().collect {
                try {
                    rollover.rollOver()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Retried on the next day or app start: nothing is marked until it commits.
                    Log.e(TAG, "Day rollover failed", e)
                }
            }
        }
    }

    private companion object {
        const val TAG = "DayRollover"
    }
}
