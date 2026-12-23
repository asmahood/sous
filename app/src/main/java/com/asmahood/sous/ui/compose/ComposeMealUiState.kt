package com.asmahood.sous.ui.compose

import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.compose.ComposedMeal
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.ui.recipes.SeasoningPickerView
import com.asmahood.sous.ui.suggest.ReasonUi
import java.time.LocalDate
import java.time.LocalTime

/** Compose a meal (#34): loading, then the meal as composed so far. */
sealed interface ComposeMealUiState {

    /** Until the kitchen state is first computed. */
    data object Loading : ComposeMealUiState

    /**
     * The meal being composed for [slot] ([today] to word it from).
     *
     * Before a main is picked ([main] null) the screen offers [cuisines] and the ranked [mains];
     * after, the meal: [main], [chosenSides], [suggestedSides], the rub or marinade ([seasoning]),
     * the [portions] every dish is scaled to, and the [combined] bucket (AC5).
     */
    data class Ready(
        val slot: SlotRef,
        val today: LocalDate,
        /** Every cuisine, by name, the chosen one marked. */
        val cuisines: List<CuisineUi>,
        /** The chosen cuisine ("Italian night"); null when composing from a main or any cuisine. */
        val cuisineId: Long?,
        /** The search over [mains], as typed. */
        val mainQuery: String,
        /**
         * The mains to start from, best first (AC2): of the chosen cuisine, or every main without
         * one; only those whose name contains [mainQuery]. Empty once a main is picked.
         */
        val mains: List<MainOptionUi>,
        /** The picked main; null until one is picked. */
        val main: ComposedDishUi?,
        /**
         * True when a cuisine is chosen and the picked [main] isn't tagged with it (the cuisine was
         * changed after picking it): the main stays, and the screen can say it's not that cuisine.
         */
        val mainOffCuisine: Boolean,
        /** The sides picked, in the order they were picked. */
        val chosenSides: List<SideOptionUi>,
        /** The other sides suggested for the main (AC2, AC3), best first. */
        val suggestedSides: List<SideOptionUi>,
        /** The main's rub or marinade (AC4); null when the main is neither rubbed nor marinated. */
        val seasoning: SeasoningUi?,
        /** The seasoning picker while it's open, for the main or a side. */
        val seasoningPicker: SeasoningPickerView?,
        /** The portions every dish is scaled to. */
        val portions: Int,
        /** The meal's combined bucket and what it's missing; null until a main is picked. */
        val combined: CombinedBucketUi?,
        /** The meal to cook or plan; null until a main is picked. */
        val composed: ComposedMeal?,
        /** Each picked side's seasoning, glaze or dressing (#364), by side id; sides that have none are left out. */
        val sideSeasonings: Map<Long, SeasoningUi> = emptyMap(),
        /** Opened to cook the meal now (#394, Today's Cook a meal): Start cooking leads, with [eatAt] in the meal. */
        val cookNow: Boolean = false,
        /** When to eat the meal cooked now (#394); used for this cook only. */
        val eatAt: EatAt = EatAt.Now,
        /**
         * True when there's an eat time to choose: a main and at least one side. A main on its own
         * cooks as before, with none.
         */
        val eatAtShown: Boolean = false,
        /** The usual Compose's Cook now sheet, asking when to eat, is open (#394). */
        val eatAtSheetOpen: Boolean = false,
    ) : ComposeMealUiState
}

/** When to eat a meal cooked now (#394): now, in an hour, or at a time later today. */
sealed interface EatAt {
    data object Now : EatAt

    data object InAnHour : EatAt

    data class At(val time: LocalTime) : EatAt
}

/** A cuisine to start from. */
data class CuisineUi(val id: Long, val name: String, val selected: Boolean)

/** A main to start from, with its [bucket] at the meal's portions and the [reasons] it ranks where it does. */
data class MainOptionUi(val id: Long, val name: String, val bucket: Bucket, val reasons: List<ReasonUi>)

/** A dish of the meal with its own [bucket] at the meal's portions; null until it's matched. */
data class ComposedDishUi(val id: Long, val name: String, val bucket: Bucket?)

/**
 * A side for the main with its [bucket] at the meal's portions. [sharesCuisine] is false for an
 * untagged side that goes with anything.
 */
data class SideOptionUi(val id: Long, val name: String, val bucket: Bucket?, val sharesCuisine: Boolean)

/**
 * The rub or marinade of the main, or the seasoning, glaze or dressing of a side, recipe [baseId]:
 * [kind] says which, [selectedId] and [selectedName] the one chosen; null for "None this time" (or
 * when there's none to pick).
 */
data class SeasoningUi(
    val kind: Seasoning,
    val selectedId: Long?,
    val selectedName: String?,
    val baseId: Long = 0,
    /** With none selected: None this time was picked on purpose, rather than nothing to start with (#389). */
    val noneChosen: Boolean = false,
)

/** The meal's combined [bucket] and the names of the ingredients it's [missing], by name. */
data class CombinedBucketUi(val bucket: Bucket, val missing: List<String>)
