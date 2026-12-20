package com.asmahood.sous.data.settings

import androidx.datastore.core.DataStore
import com.asmahood.sous.ai.CloudAi
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.asmahood.sous.engine.model.Nutrient
import java.io.IOException
import java.time.DayOfWeek
import java.time.LocalTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen

/**
 * [SettingsRepository] backed by DataStore Preferences.
 *
 * Only values the user has set are stored; a missing key reads as its [Settings]
 * default, so defaults can change in later versions. Times are stored as minutes
 * past midnight and enums by constant name. A stored value that can't be decoded
 * falls back to the default rather than failing.
 *
 * A DataStore read [IOException] doesn't end [settings]: the flow reads again
 * after a backoff (see [readRetryDelay]), so long-lived collectors keep getting
 * changes once the store recovers. While the error lasts, collectors keep the
 * last good value, or get the defaults if nothing has been read yet.
 */
@Singleton
class OfflineSettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) : SettingsRepository {

    override val settings: Flow<Settings> = flow {
        // Per collection: whether this collector has had a value yet, and failed
        // reads since the last good one (so each outage starts the backoff afresh).
        var hasValue = false
        var failedReads = 0L
        emitAll(
            dataStore.data
                .onEach {
                    hasValue = true
                    failedReads = 0
                }
                .retryWhen { error, _ ->
                    if (error !is IOException) return@retryWhen false
                    if (!hasValue) {
                        hasValue = true
                        emit(emptyPreferences())
                    }
                    delay(readRetryDelay(failedReads++))
                    true
                },
        )
    }
        .map { it.toSettings() }
        .distinctUntilChanged()

    override suspend fun setDinnerPortions(portions: Int) {
        require(portions >= 1) { "Dinner portions must be at least 1, was $portions" }
        set(Keys.DINNER_PORTIONS, portions)
    }

    override suspend fun setLunchPortions(portions: Int) {
        require(portions >= 1) { "Lunch portions must be at least 1, was $portions" }
        set(Keys.LUNCH_PORTIONS, portions)
    }

    override suspend fun setDinnerTime(time: LocalTime) = set(Keys.DINNER_TIME, time.toMinuteOfDay())

    override suspend fun setDigestEnabled(enabled: Boolean) = set(Keys.DIGEST_ENABLED, enabled)

    override suspend fun setDigestTime(time: LocalTime) = set(Keys.DIGEST_TIME, time.toMinuteOfDay())

    override suspend fun setDigestExactTiming(exact: Boolean) = set(Keys.DIGEST_EXACT_TIMING, exact)

    override suspend fun setWeeklyNudgeEnabled(enabled: Boolean) =
        set(Keys.WEEKLY_NUDGE_ENABLED, enabled)

    override suspend fun setWeeklyNudgeDay(day: DayOfWeek) = set(Keys.WEEKLY_NUDGE_DAY, day.name)

    override suspend fun setWeeklyNudgeTime(time: LocalTime) =
        set(Keys.WEEKLY_NUDGE_TIME, time.toMinuteOfDay())

    override suspend fun setUseSoonWindowDays(days: Int) {
        require(days >= 0) { "Use-soon window can't be negative, was $days" }
        set(Keys.USE_SOON_WINDOW_DAYS, days)
    }

    override suspend fun setMaxLeftoverDays(days: Int) {
        require(days >= 0) { "Max leftover days can't be negative, was $days" }
        set(Keys.MAX_LEFTOVER_DAYS, days)
    }

    override suspend fun setMaxCookMinutesWeeknight(minutes: Int?) =
        set(Keys.MAX_COOK_MINUTES_WEEKNIGHT, encodeCookLimit(minutes))

    override suspend fun setMaxCookMinutesWeekend(minutes: Int?) =
        set(Keys.MAX_COOK_MINUTES_WEEKEND, encodeCookLimit(minutes))

    override suspend fun setWeekendDays(days: Set<DayOfWeek>) = set(Keys.WEEKEND_DAYS, days.names())

    override suspend fun setFavourNutrients(nutrients: Set<Nutrient>) {
        require(Settings.FAVOURABLE_NUTRIENTS.containsAll(nutrients)) {
            "Only ${Settings.FAVOURABLE_NUTRIENTS} can be favoured, was $nutrients"
        }
        set(Keys.FAVOUR_NUTRIENTS, nutrients.names())
    }

    override suspend fun setGoEasyNutrients(nutrients: Set<Nutrient>) {
        require(Settings.GO_EASY_NUTRIENTS.containsAll(nutrients)) {
            "Only ${Settings.GO_EASY_NUTRIENTS} can be gone easy on, was $nutrients"
        }
        set(Keys.GO_EASY_NUTRIENTS, nutrients.names())
    }

    override suspend fun setProteinThresholdGrams(grams: Int) {
        require(grams >= 1) { "Protein threshold must be at least 1 g, was $grams" }
        set(Keys.PROTEIN_THRESHOLD_GRAMS, grams)
    }

    override suspend fun setSetupCompleted(completed: Boolean) = set(Keys.SETUP_COMPLETED, completed)

    override suspend fun setRememberedCookNights(days: Set<DayOfWeek>) =
        set(Keys.REMEMBERED_COOK_NIGHTS, days.names())

    override suspend fun setAppliedSeedVersion(version: Int) {
        require(version >= 0) { "Seed version can't be negative, was $version" }
        set(Keys.APPLIED_SEED_VERSION, version)
    }

    override suspend fun setGroceryCategoryOrder(categoryIds: List<Long>) {
        val ids = categoryIds.distinct()
        dataStore.edit {
            if (ids.isEmpty()) it.remove(Keys.GROCERY_CATEGORY_ORDER) else it[Keys.GROCERY_CATEGORY_ORDER] = ids.joinToString(",")
        }
    }

    override suspend fun setAiEnabled(enabled: Boolean) = set(Keys.AI_ENABLED, enabled)

    override suspend fun setPreferredCloudAi(cloud: CloudAi) = set(Keys.PREFERRED_CLOUD_AI, cloud.name)

    override suspend fun setChatGptModel(slug: String?) {
        val value = slug?.trim()?.takeIf { it.isNotEmpty() }
        dataStore.edit { if (value == null) it.remove(Keys.CHATGPT_MODEL) else it[Keys.CHATGPT_MODEL] = value }
    }

    private suspend fun <T> set(key: Preferences.Key<T>, value: T) {
        dataStore.edit { it[key] = value }
    }

    private object Keys {
        val DINNER_PORTIONS = intPreferencesKey("dinner_portions")
        val LUNCH_PORTIONS = intPreferencesKey("lunch_portions")
        val DINNER_TIME = intPreferencesKey("dinner_time_minute_of_day")
        val DIGEST_ENABLED = booleanPreferencesKey("digest_enabled")
        val DIGEST_TIME = intPreferencesKey("digest_time_minute_of_day")
        val DIGEST_EXACT_TIMING = booleanPreferencesKey("digest_exact_timing")
        val WEEKLY_NUDGE_ENABLED = booleanPreferencesKey("weekly_nudge_enabled")
        val WEEKLY_NUDGE_DAY = stringPreferencesKey("weekly_nudge_day")
        val WEEKLY_NUDGE_TIME = intPreferencesKey("weekly_nudge_time_minute_of_day")
        val USE_SOON_WINDOW_DAYS = intPreferencesKey("use_soon_window_days")
        val MAX_LEFTOVER_DAYS = intPreferencesKey("max_leftover_days")
        val MAX_COOK_MINUTES_WEEKNIGHT = intPreferencesKey("max_cook_minutes_weeknight")
        val MAX_COOK_MINUTES_WEEKEND = intPreferencesKey("max_cook_minutes_weekend")
        val WEEKEND_DAYS = stringSetPreferencesKey("weekend_days")
        val FAVOUR_NUTRIENTS = stringSetPreferencesKey("favour_nutrients")
        val GO_EASY_NUTRIENTS = stringSetPreferencesKey("go_easy_nutrients")
        val PROTEIN_THRESHOLD_GRAMS = intPreferencesKey("protein_threshold_grams")
        val SETUP_COMPLETED = booleanPreferencesKey("setup_completed")
        val REMEMBERED_COOK_NIGHTS = stringSetPreferencesKey("remembered_cook_nights")
        val APPLIED_SEED_VERSION = intPreferencesKey("applied_seed_version")

        /** Comma-separated category ids: a string set would lose the order. */
        val GROCERY_CATEGORY_ORDER = stringPreferencesKey("grocery_category_order")
        val AI_ENABLED = booleanPreferencesKey("ai_enabled")
        val PREFERRED_CLOUD_AI = stringPreferencesKey("preferred_cloud_ai")
        val CHATGPT_MODEL = stringPreferencesKey("chatgpt_model")
    }

    private companion object {
        /** Stored cook-time limit meaning "no limit", so it differs from "never set". */
        const val NO_COOK_LIMIT = 0

        val DEFAULTS = Settings()

        fun Preferences.toSettings() = Settings(
            dinnerPortions = this[Keys.DINNER_PORTIONS] ?: DEFAULTS.dinnerPortions,
            lunchPortions = this[Keys.LUNCH_PORTIONS] ?: DEFAULTS.lunchPortions,
            dinnerTime = this[Keys.DINNER_TIME].toLocalTime() ?: DEFAULTS.dinnerTime,
            digestEnabled = this[Keys.DIGEST_ENABLED] ?: DEFAULTS.digestEnabled,
            digestTime = this[Keys.DIGEST_TIME].toLocalTime() ?: DEFAULTS.digestTime,
            digestExactTiming = this[Keys.DIGEST_EXACT_TIMING] ?: DEFAULTS.digestExactTiming,
            weeklyNudgeEnabled = this[Keys.WEEKLY_NUDGE_ENABLED] ?: DEFAULTS.weeklyNudgeEnabled,
            weeklyNudgeDay = this[Keys.WEEKLY_NUDGE_DAY]?.let { enumOrNull<DayOfWeek>(it) }
                ?: DEFAULTS.weeklyNudgeDay,
            weeklyNudgeTime = this[Keys.WEEKLY_NUDGE_TIME].toLocalTime() ?: DEFAULTS.weeklyNudgeTime,
            useSoonWindowDays = this[Keys.USE_SOON_WINDOW_DAYS] ?: DEFAULTS.useSoonWindowDays,
            maxLeftoverDays = this[Keys.MAX_LEFTOVER_DAYS] ?: DEFAULTS.maxLeftoverDays,
            maxCookMinutesWeeknight = decodeCookLimit(
                this[Keys.MAX_COOK_MINUTES_WEEKNIGHT],
                DEFAULTS.maxCookMinutesWeeknight,
            ),
            maxCookMinutesWeekend = decodeCookLimit(
                this[Keys.MAX_COOK_MINUTES_WEEKEND],
                DEFAULTS.maxCookMinutesWeekend,
            ),
            weekendDays = this[Keys.WEEKEND_DAYS]?.toEnumSet() ?: DEFAULTS.weekendDays,
            favourNutrients = this[Keys.FAVOUR_NUTRIENTS]
                ?.toEnumSet<Nutrient>()?.intersect(Settings.FAVOURABLE_NUTRIENTS)
                ?: DEFAULTS.favourNutrients,
            goEasyNutrients = this[Keys.GO_EASY_NUTRIENTS]
                ?.toEnumSet<Nutrient>()?.intersect(Settings.GO_EASY_NUTRIENTS)
                ?: DEFAULTS.goEasyNutrients,
            proteinThresholdGrams =
                this[Keys.PROTEIN_THRESHOLD_GRAMS] ?: DEFAULTS.proteinThresholdGrams,
            setupCompleted = this[Keys.SETUP_COMPLETED] ?: DEFAULTS.setupCompleted,
            rememberedCookNights =
                this[Keys.REMEMBERED_COOK_NIGHTS]?.toEnumSet() ?: DEFAULTS.rememberedCookNights,
            appliedSeedVersion = this[Keys.APPLIED_SEED_VERSION] ?: DEFAULTS.appliedSeedVersion,
            groceryCategoryOrder = this[Keys.GROCERY_CATEGORY_ORDER]?.toIdList() ?: DEFAULTS.groceryCategoryOrder,
            aiEnabled = this[Keys.AI_ENABLED] ?: DEFAULTS.aiEnabled,
            preferredCloudAi = this[Keys.PREFERRED_CLOUD_AI]?.let { enumOrNull<CloudAi>(it) } ?: DEFAULTS.preferredCloudAi,
            chatGptModel = this[Keys.CHATGPT_MODEL]?.takeIf { it.isNotBlank() } ?: DEFAULTS.chatGptModel,
        )

        /** Ids in order; parts that aren't ids are dropped, and repeats after the first. */
        fun String.toIdList(): List<Long> = split(',').mapNotNull { it.trim().toLongOrNull() }.distinct()

        fun encodeCookLimit(minutes: Int?): Int {
            require(minutes == null || minutes >= 1) {
                "Max cook time must be at least 1 minute, was $minutes"
            }
            return minutes ?: NO_COOK_LIMIT
        }

        /** A missing key reads as [default]; [NO_COOK_LIMIT] reads as `null` (no limit). */
        fun decodeCookLimit(stored: Int?, default: Int?): Int? = when (stored) {
            null -> default
            NO_COOK_LIMIT -> null
            else -> stored
        }

        fun LocalTime.toMinuteOfDay(): Int = hour * 60 + minute

        fun Int?.toLocalTime(): LocalTime? =
            this?.takeIf { it in 0 until 24 * 60 }?.let { LocalTime.of(it / 60, it % 60) }

        fun Set<Enum<*>>.names(): Set<String> = mapTo(mutableSetOf()) { it.name }

        inline fun <reified E : Enum<E>> enumOrNull(name: String): E? =
            enumValues<E>().firstOrNull { it.name == name }

        inline fun <reified E : Enum<E>> Set<String>.toEnumSet(): Set<E> =
            mapNotNullTo(mutableSetOf()) { enumOrNull<E>(it) }
    }
}

private val FIRST_READ_RETRY_DELAY = 1.seconds
private val MAX_READ_RETRY_DELAY = 60.seconds

/** Doubling stops here (2^6 s > the cap), so large attempt counts can't overflow. */
private const val MAX_READ_RETRY_DOUBLINGS = 6

/**
 * Wait before settings read retry number [attempt] (0-based): 1 s, doubling each
 * time, capped at 60 s.
 */
internal fun readRetryDelay(attempt: Long): Duration {
    val doublings = attempt.coerceIn(0, MAX_READ_RETRY_DOUBLINGS.toLong()).toInt()
    return (FIRST_READ_RETRY_DELAY * (1 shl doublings)).coerceAtMost(MAX_READ_RETRY_DELAY)
}
