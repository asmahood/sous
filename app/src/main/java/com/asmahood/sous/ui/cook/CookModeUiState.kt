package com.asmahood.sous.ui.cook

import com.asmahood.sous.ui.compose.SeasoningUi
import com.asmahood.sous.ui.recipes.SeasoningPickerView
import com.asmahood.sous.engine.cook.CookStep
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.ui.recipes.DetailLine
import com.asmahood.sous.ui.recipes.NoteView
import java.time.Instant

/** What cook mode shows (#47). */
sealed interface CookModeUiState {

    data object Loading : CookModeUiState

    /** The recipe or meal is gone, or the meal is already cooked: the screen closes. */
    data object Gone : CookModeUiState

    data class Loaded(
        /** The dishes cooked, joined with " & ", as the Mark cooked review titles them. */
        val title: String,
        /** The portions every dish is scaled to. */
        val portions: Int,
        /** One per dish, the main's first ([com.asmahood.sous.engine.cook.CookSessionPlanner]); never empty. */
        val tabs: List<CookModeTab>,
        /** The tab in view, an index into [tabs]. */
        val tab: Int,
        /** The recipe line ids ticked off on the checklists. */
        val ticked: Set<Long>,
        /** The seasoning picker for a tab's dish (#389), while it's open. */
        val seasoningPicker: SeasoningPickerView? = null,
    ) : CookModeUiState
}

/** One dish's tab: its ingredient checklist, then its steps one page each. */
data class CookModeTab(
    val recipeId: Long,
    val name: String,
    val role: DishRole,
    /**
     * The checklist: the dish's lines scaled to the portions, with any substitute in use, then its
     * rub or marinade's (on the main's tab, [DetailLine.dish] SEASONING).
     */
    val lines: List<DetailLine>,
    /** The steps in order, the rub or marinade's first; never empty. */
    val steps: List<CookStep>,
    /** The rub or marinade whose steps come first on this tab, by recipe id. */
    val seasonings: Map<Long, CookSeasoning>,
    /** The dish's newest cook note (#47 AC6); null without one. */
    val latestNote: NoteView?,
    /** The page in view: 0 is the checklist, n is step n. */
    val page: Int,
    /** A seasoned main's or side's rub, marinade, sauce and so on, to change before starting (#389); null otherwise. */
    val seasoning: SeasoningUi? = null,
) {
    /** The checklist and every step. */
    val pageCount: Int get() = steps.size + 1
}

/**
 * A rub, marinade, seasoning, glaze or dressing whose steps come first on a tab, labelled by how it
 * seasons the tab's dish ([kind]): "Rub: [name]", "Seasoning: [name]", "Glaze: [name]" (#364 AC4).
 */
data class CookSeasoning(val name: String, val kind: Seasoning)

/** A running cook timer (#47 AC4): [label] ("Rice · 20 minutes") ends at [endsAt]. */
data class CookTimerView(val id: Int, val label: String, val endsAt: Instant)
