package com.asmahood.sous.data.settings

import com.asmahood.sous.ai.CloudAi
import com.asmahood.sous.engine.model.Nutrient
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.flow.Flow

/** Reads and writes the user's [Settings]. */
interface SettingsRepository {

    /** The current settings; emits again whenever a setting changes. */
    val settings: Flow<Settings>

    /** @throws IllegalArgumentException if [portions] is less than 1. */
    suspend fun setDinnerPortions(portions: Int)

    /** @throws IllegalArgumentException if [portions] is less than 1. */
    suspend fun setLunchPortions(portions: Int)

    suspend fun setDinnerTime(time: LocalTime)

    suspend fun setDigestEnabled(enabled: Boolean)

    suspend fun setDigestTime(time: LocalTime)

    suspend fun setDigestExactTiming(exact: Boolean)

    suspend fun setWeeklyNudgeEnabled(enabled: Boolean)

    suspend fun setWeeklyNudgeDay(day: DayOfWeek)

    suspend fun setWeeklyNudgeTime(time: LocalTime)

    /** @throws IllegalArgumentException if [days] is negative. */
    suspend fun setUseSoonWindowDays(days: Int)

    /** @throws IllegalArgumentException if [days] is negative. */
    suspend fun setMaxLeftoverDays(days: Int)

    /**
     * Sets the weeknight cook-time limit; `null` removes the limit.
     * @throws IllegalArgumentException if [minutes] is less than 1.
     */
    suspend fun setMaxCookMinutesWeeknight(minutes: Int?)

    /**
     * Sets the weekend cook-time limit; `null` removes the limit.
     * @throws IllegalArgumentException if [minutes] is less than 1.
     */
    suspend fun setMaxCookMinutesWeekend(minutes: Int?)

    suspend fun setWeekendDays(days: Set<DayOfWeek>)

    /** @throws IllegalArgumentException if any nutrient isn't in [Settings.FAVOURABLE_NUTRIENTS]. */
    suspend fun setFavourNutrients(nutrients: Set<Nutrient>)

    /** @throws IllegalArgumentException if any nutrient isn't in [Settings.GO_EASY_NUTRIENTS]. */
    suspend fun setGoEasyNutrients(nutrients: Set<Nutrient>)

    /** @throws IllegalArgumentException if [grams] is less than 1. */
    suspend fun setProteinThresholdGrams(grams: Int)

    suspend fun setSetupCompleted(completed: Boolean)

    suspend fun setRememberedCookNights(days: Set<DayOfWeek>)

    /** @throws IllegalArgumentException if [version] is negative. */
    suspend fun setAppliedSeedVersion(version: Int)

    /** Saves the grocery category order; an empty list goes back to the catalog's order. */
    suspend fun setGroceryCategoryOrder(categoryIds: List<Long>)

    suspend fun setAiEnabled(enabled: Boolean)

    suspend fun setPreferredCloudAi(cloud: CloudAi)

    /** Saves the chosen ChatGPT model's slug; `null` goes back to Automatic. */
    suspend fun setChatGptModel(slug: String?)
}
