package com.asmahood.sous.data.kitchen

import android.util.Log
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.dao.KitchenStateDao
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.di.ApplicationScope
import com.asmahood.sous.di.DefaultDispatcher
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.pairing.SeasoningOption
import com.asmahood.sous.engine.pairing.SeasoningPicker
import com.asmahood.sous.engine.pairing.UsedSeasoningOption
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withContext

/**
 * [KitchenStateRepository] over Room. A write to any table the snapshot reads
 * ([KitchenStateDao.TABLES]), a change to a setting the engine reads or a new local day triggers a
 * recompute; bursts within [DEBOUNCE] become one, but the first trigger of a
 * collection computes at once so a cold start doesn't wait. Each recompute reads every
 * table in one transaction and runs the engine on [dispatcher]; a newer
 * trigger cancels a recompute still running.
 *
 * The state is shared on the app scope while anything collects it, and for
 * [STOP_TIMEOUT] after the last collector leaves. Restarting recomputes with a
 * fresh "now"; until that lands, a new collector sees the last value. The app
 * starts the first computation at process start (`SousApplication`), so it is
 * usually ready before Today subscribes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class OfflineKitchenStateRepository @Inject constructor(
    private val db: SousDatabase,
    private val clock: Clock,
    private val settingsRepository: SettingsRepository,
    ticker: DayTicker,
    @ApplicationScope scope: CoroutineScope,
    @DefaultDispatcher private val dispatcher: CoroutineDispatcher,
) : KitchenStateRepository {

    private val dao = db.kitchenStateDao()

    override val state: StateFlow<KitchenState?> =
        combine(
            db.invalidationTracker.createFlow(*KitchenStateDao.TABLES),
            // Only settings the engine reads: a grocery category reorder, say, mustn't recompute.
            settingsRepository.settings.distinctUntilChanged { old, new -> old.toKitchenSettings() == new.toKitchenSettings() },
            ticker.days(),
        ) { _, settings, _ -> settings }
            .debounceAfterFirst(DEBOUNCE)
            .transformLatest { settings ->
                try {
                    emit(compute(settings))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Keep the last good state; the next change tries again.
                    Log.e(TAG, "Kitchen state computation failed", e)
                }
            }
            .stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT.inWholeMilliseconds), null)

    override fun observeMatch(
        recipeId: Long,
        portions: Int,
        forMealId: Long?,
        chosen: Map<Long, Long?>,
        seasoningId: Long?,
    ): Flow<RecipeMatch?> {
        require(portions >= 1) { "portions must be at least 1, was $portions" }
        return state.filterNotNull()
            .map { Matcher.match(it.snapshot, it.simulation, recipeId, portions, forMealId, chosen, seasoningId) }
            .distinctUntilChanged()
            .flowOn(dispatcher)
    }

    override fun observeSeasoningOptions(baseId: Long, portions: Int, suitsOnly: Boolean, forMealId: Long?): Flow<List<SeasoningOption>> {
        require(portions >= 1) { "portions must be at least 1, was $portions" }
        return state.filterNotNull()
            .map { SeasoningPicker.options(it.snapshot, it.simulation, baseId, portions, suitsOnly, forMealId) }
            .distinctUntilChanged()
            .flowOn(dispatcher)
    }

    override fun observeUsedSeasonings(baseId: Long, portions: Int, forMealId: Long?): Flow<List<UsedSeasoningOption>> {
        require(portions >= 1) { "portions must be at least 1, was $portions" }
        return state.filterNotNull()
            .map { SeasoningPicker.usedBefore(it.snapshot, it.simulation, baseId, portions, forMealId) }
            .distinctUntilChanged()
            .flowOn(dispatcher)
    }

    override fun observeDefaultSeasoning(baseId: Long, portions: Int, forMealId: Long?): Flow<Long?> {
        require(portions >= 1) { "portions must be at least 1, was $portions" }
        return state.filterNotNull()
            .map { SeasoningPicker.defaultPick(it.snapshot, it.simulation, baseId, portions, forMealId = forMealId)?.recipe?.id }
            .distinctUntilChanged()
            .flowOn(dispatcher)
    }

    override suspend fun computeNow(): KitchenState = compute(settingsRepository.settings.first())

    private suspend fun compute(settings: Settings): KitchenState {
        val now = clock.instant()
        val zone = clock.zone
        val rows = dao.load(LocalDate.ofInstant(now, zone))
        return withContext(dispatcher) {
            KitchenEngine.run(KitchenEngine.snapshot(rows, settings, now, zone), KitchenEngine.buyOriginal(rows))
        }
    }

    companion object {
        val DEBOUNCE = 150.milliseconds
        val STOP_TIMEOUT = 5.seconds
        private const val TAG = "KitchenState"
    }
}
