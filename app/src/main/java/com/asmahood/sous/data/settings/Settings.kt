package com.asmahood.sous.data.settings

import com.asmahood.sous.ai.CloudAi
import com.asmahood.sous.engine.model.Nutrient
import java.time.DayOfWeek
import java.time.LocalTime

/**
 * Every user setting, with its default. Defaults apply until the user changes a
 * value, so features can read settings before the Settings screen exists.
 */
data class Settings(
    /** Default portions for dinners and suggestions. Set during first-run setup. */
    val dinnerPortions: Int = DEFAULT_DINNER_PORTIONS,
    val lunchPortions: Int = 1,
    /** Used for marinade timing and "tonight". */
    val dinnerTime: LocalTime = LocalTime.of(18, 0),
    val digestEnabled: Boolean = true,
    val digestTime: LocalTime = LocalTime.of(17, 0),
    /** On: an exact alarm (needs the Alarms & reminders permission). Off: an inexact alarm, up to ~15 min late. */
    val digestExactTiming: Boolean = false,
    val weeklyNudgeEnabled: Boolean = false,
    val weeklyNudgeDay: DayOfWeek = DayOfWeek.SUNDAY,
    val weeklyNudgeTime: LocalTime = LocalTime.of(10, 0),
    /** Items due within this many days appear in the use-soon list. */
    val useSoonWindowDays: Int = 2,
    /** Leftovers can be assigned at most this many days after cooking. */
    val maxLeftoverDays: Int = 2,
    /** Weeknight cook-time limit in minutes; `null` means no limit. */
    val maxCookMinutesWeeknight: Int? = 45,
    /** Weekend cook-time limit in minutes; `null` means no limit. */
    val maxCookMinutesWeekend: Int? = null,
    val weekendDays: Set<DayOfWeek> = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
    /** Nutrients to favour in suggestion ranking; a subset of [FAVOURABLE_NUTRIENTS]. */
    val favourNutrients: Set<Nutrient> = emptySet(),
    /** Nutrients to go easy on in suggestion ranking; a subset of [GO_EASY_NUTRIENTS]. */
    val goEasyNutrients: Set<Nutrient> = emptySet(),
    /** A recipe at or above this much protein per serving is "High in protein". */
    val proteinThresholdGrams: Int = 20,
    val setupCompleted: Boolean = false,
    /** The cook nights Plan my week last used, offered again next time. */
    val rememberedCookNights: Set<DayOfWeek> = emptySet(),
    /** Version of the bundled seed last merged into the database; 0 before the first merge. */
    val appliedSeedVersion: Int = 0,
    /**
     * Category ids in the user's store order for the grocery list (#27 AC2); empty means the
     * catalog's order. Categories it doesn't name follow in catalog order.
     */
    val groceryCategoryOrder: List<Long> = emptyList(),
    /** AI drafts (substitutes, rubs, recipe ideas, photo import) are offered; off hides them. */
    val aiEnabled: Boolean = true,
    /** The cloud AI tried first after the on-device model; Gemini unless the user chose ChatGPT. */
    val preferredCloudAi: CloudAi = CloudAi.GEMINI,
    /** The ChatGPT model the user chose, by slug; `null` is Automatic. Nothing about the account is kept with it. */
    val chatGptModel: String? = null,
) {
    companion object {
        /** Fallback until first-run setup asks for the household size. */
        const val DEFAULT_DINNER_PORTIONS = 2

        /** Nutrients with a "High in" badge, so they can be favoured. */
        val FAVOURABLE_NUTRIENTS: Set<Nutrient> =
            setOf(Nutrient.FIBRE, Nutrient.IRON, Nutrient.CALCIUM, Nutrient.PROTEIN)

        /** Nutrients with a caution badge, so they can be gone easy on. */
        val GO_EASY_NUTRIENTS: Set<Nutrient> =
            setOf(Nutrient.SODIUM, Nutrient.SUGARS, Nutrient.SAT_TRANS_FAT)
    }
}

