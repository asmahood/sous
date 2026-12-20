package com.asmahood.sous.ui.kitchen

import com.asmahood.sous.ai.CloudAi
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.model.Nutrient
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/**
 * Settings held in memory; only what the Kitchen tab, first-launch setup, Plan my week, the grocery
 * list and the Settings screen use can be changed.
 */
class FakeSettingsRepository(initial: Settings = Settings()) : SettingsRepository {

    override val settings = MutableStateFlow(initial)

    /** While false, Settings-screen saves wait before writing, as a slow store would. */
    val writesOpen = MutableStateFlow(true)

    private suspend fun write(change: (Settings) -> Settings) {
        writesOpen.first { it }
        settings.update(change)
    }

    override suspend fun setUseSoonWindowDays(days: Int) = write { it.copy(useSoonWindowDays = days) }

    override suspend fun setDinnerPortions(portions: Int) = write { it.copy(dinnerPortions = portions) }
    override suspend fun setLunchPortions(portions: Int) = write { it.copy(lunchPortions = portions) }
    override suspend fun setDinnerTime(time: LocalTime) = write { it.copy(dinnerTime = time) }
    override suspend fun setDigestEnabled(enabled: Boolean) = write { it.copy(digestEnabled = enabled) }
    override suspend fun setDigestTime(time: LocalTime) = write { it.copy(digestTime = time) }
    override suspend fun setDigestExactTiming(exact: Boolean) = write { it.copy(digestExactTiming = exact) }
    override suspend fun setWeeklyNudgeEnabled(enabled: Boolean) = write { it.copy(weeklyNudgeEnabled = enabled) }
    override suspend fun setWeeklyNudgeDay(day: DayOfWeek) = write { it.copy(weeklyNudgeDay = day) }
    override suspend fun setWeeklyNudgeTime(time: LocalTime) = write { it.copy(weeklyNudgeTime = time) }
    override suspend fun setMaxLeftoverDays(days: Int) = write { it.copy(maxLeftoverDays = days) }
    override suspend fun setMaxCookMinutesWeeknight(minutes: Int?) = write { it.copy(maxCookMinutesWeeknight = minutes) }
    override suspend fun setMaxCookMinutesWeekend(minutes: Int?) = write { it.copy(maxCookMinutesWeekend = minutes) }
    override suspend fun setWeekendDays(days: Set<DayOfWeek>) = write { it.copy(weekendDays = days) }
    override suspend fun setFavourNutrients(nutrients: Set<Nutrient>) {
        require(nutrients.all { it in Settings.FAVOURABLE_NUTRIENTS }) { "Not favourable: $nutrients" }
        settings.update { it.copy(favourNutrients = nutrients) }
    }
    override suspend fun setGoEasyNutrients(nutrients: Set<Nutrient>) {
        require(nutrients.all { it in Settings.GO_EASY_NUTRIENTS }) { "Not go-easy: $nutrients" }
        settings.update { it.copy(goEasyNutrients = nutrients) }
    }
    override suspend fun setProteinThresholdGrams(grams: Int) {
        require(grams >= 1) { "Protein threshold must be at least 1 g, was $grams" }
        settings.update { it.copy(proteinThresholdGrams = grams) }
    }
    override suspend fun setSetupCompleted(completed: Boolean) = settings.update { it.copy(setupCompleted = completed) }
    override suspend fun setRememberedCookNights(days: Set<DayOfWeek>) = settings.update { it.copy(rememberedCookNights = days) }
    override suspend fun setAppliedSeedVersion(version: Int) = unused()
    override suspend fun setGroceryCategoryOrder(categoryIds: List<Long>) =
        settings.update { it.copy(groceryCategoryOrder = categoryIds.distinct()) }
    override suspend fun setAiEnabled(enabled: Boolean) = write { it.copy(aiEnabled = enabled) }

    override suspend fun setPreferredCloudAi(cloud: CloudAi) = write { it.copy(preferredCloudAi = cloud) }
    override suspend fun setChatGptModel(slug: String?) = write { it.copy(chatGptModel = slug) }

    private fun unused(): Nothing = throw NotImplementedError("Not used by the Kitchen tab, setup, Plan my week, the grocery list or Settings")
}
