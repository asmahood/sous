package com.asmahood.sous.ui.ingredient

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.ui.catalog.SourceBadge

/** What the ingredient detail screen shows. */
sealed interface IngredientDetailUiState {
    data object Loading : IngredientDetailUiState

    /** There is no ingredient with the route's id. */
    data object NotFound : IngredientDetailUiState

    data class Loaded(
        val name: String,
        /** A seeded ingredient the user has edited (as saved): shows the "Edited by you" badge. */
        val isEdited: Boolean,
        val baseUnit: BaseUnit,
        /** Name of one [BaseUnit.EACH] unit ("egg"); null for other base units. */
        val eachUnitName: String?,
        /** Salt, sugar and the like: no shelf life to show. */
        val neverExpires: Boolean,
        /** Every category in store order, for the category picker. */
        val categories: List<CategoryOption>,
        val form: IngredientForm,
        /** Where the shelf-life values come from, as they'll be saved: Custom once one is edited. */
        val shelfLifeBadge: SourceBadge,
        /** True when the form would save something different from what's stored. */
        val isDirty: Boolean,
        /** True when Save is enabled: there are changes, they're valid and no save is running. */
        val canSave: Boolean,
        /** True for a seeded ingredient the user has edited (as saved). */
        val canReset: Boolean,
        /** True while a save or reset runs. */
        val isBusy: Boolean = false,
        val dialog: DetailDialog? = null,
    ) : IngredientDetailUiState
}

data class CategoryOption(val id: Long, val name: String)

/** A dialog the ViewModel opens; pickers and simple inputs are kept by the screen. */
sealed interface DetailDialog {
    /**
     * Asks for the new amount or level of each in-stock batch, because the tracking mode is
     * changing to [target] while the ingredient is in stock.
     *
     * @property forReset true when a reset needs the counts, false for a tracking switch in the form
     */
    data class StockPrompt(
        val target: TrackingMode,
        /** The unit new amounts are in. */
        val baseUnit: BaseUnit,
        val eachUnitName: String?,
        /** The unit the batches' current amounts are in. */
        val currentBaseUnit: BaseUnit,
        val currentEachUnitName: String?,
        val batches: List<StockBatch>,
        val forReset: Boolean = false,
    ) : DetailDialog

    /**
     * Adding an alias.
     *
     * @property takenBy the ingredient that already has the last alias tried, or null
     */
    data class AddAlias(val takenBy: String? = null) : DetailDialog

    /** Confirms "Reset to default"; [discardsEdits] when the form has unsaved changes. */
    data class ConfirmReset(val discardsEdits: Boolean) : DetailDialog
}

/** One in-stock batch as the stock prompt lists it: where it is and what it holds now. */
data class StockBatch(
    val id: Long,
    val location: Location,
    /** Current amount in the saved base unit, for exact-tracked batches. */
    val amount: Double?,
    /** Current level, for level-tracked batches. */
    val level: Level?,
)

/** One-off things the screen reacts to. */
sealed interface DetailEvent {
    /** The edit was saved: leave the screen. */
    data object Saved : DetailEvent

    data class Message(val message: DetailMessage) : DetailEvent
}

sealed interface DetailMessage {
    /** The save failed because a new alias was taken meanwhile. */
    data object AliasTaken : DetailMessage

    /** A save or reset failed; nothing was changed. */
    data object SaveFailed : DetailMessage

    /** The ingredient now has its seeded values. */
    data object ResetDone : DetailMessage

    /** Another ingredient now holds the seed's name or one of its aliases ([names]). */
    data class ResetConflict(val names: List<String>) : DetailMessage

    /** The bundled seed no longer has this ingredient. */
    data object ResetNotInSeed : DetailMessage

    /** There's nothing to reset (or the ingredient is gone). */
    data object ResetNotPossible : DetailMessage
}
