package com.asmahood.sous.ui.kitchen

import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.model.Nutrient
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Settings held in memory; only what the Kitchen tab, first-launch setup, Plan my week and the grocery list use can be changed. */
class FakeSettingsRepository(initial: Settings = Settings()) : SettingsRepository {

    override val settings = MutableStateFlow(initial)

    override suspend fun setUseSoonWindowDays(days: Int) = settings.update { it.copy(useSoonWindowDays = days) }

    override suspend fun setDinnerPortions(portions: Int) = unused()
    override suspend fun setLunchPortions(portions: Int) = unused()
    override suspend fun setDinnerTime(time: LocalTime) = unused()
    override suspend fun setDigestEnabled(enabled: Boolean) = unused()
    override suspend fun setDigestTime(time: LocalTime) = unused()
    override suspend fun setDigestExactTiming(exact: Boolean) = unused()
    override suspend fun setWeeklyNudgeEnabled(enabled: Boolean) = unused()
    override suspend fun setWeeklyNudgeDay(day: DayOfWeek) = unused()
    override suspend fun setWeeklyNudgeTime(time: LocalTime) = unused()
    override suspend fun setMaxLeftoverDays(days: Int) = unused()
    override suspend fun setMaxCookMinutesWeeknight(minutes: Int?) = unused()
    override suspend fun setMaxCookMinutesWeekend(minutes: Int?) = unused()
    override suspend fun setWeekendDays(days: Set<DayOfWeek>) = unused()
    override suspend fun setFavourNutrients(nutrients: Set<Nutrient>) = unused()
    override suspend fun setGoEasyNutrients(nutrients: Set<Nutrient>) = unused()
    override suspend fun setProteinThresholdGrams(grams: Int) = unused()
    override suspend fun setSetupCompleted(completed: Boolean) = settings.update { it.copy(setupCompleted = completed) }
    override suspend fun setRememberedCookNights(days: Set<DayOfWeek>) = settings.update { it.copy(rememberedCookNights = days) }
    override suspend fun setAppliedSeedVersion(version: Int) = unused()
    override suspend fun setGroceryCategoryOrder(categoryIds: List<Long>) =
        settings.update { it.copy(groceryCategoryOrder = categoryIds.distinct()) }

    private fun unused(): Nothing = throw NotImplementedError("Not used by the Kitchen tab, setup, Plan my week or the grocery list")
}
