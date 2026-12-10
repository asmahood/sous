package com.asmahood.sous.ui.ingredient

import com.asmahood.sous.data.catalog.IngredientUsage
import com.asmahood.sous.data.substitution.NamedAmount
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
        /** True for a custom ingredient: only those can be deleted. */
        val canDelete: Boolean = false,
        /** True while a save, reset or delete runs. */
        val isBusy: Boolean = false,
        val dialog: DetailDialog? = null,
        /**
         * The saved base unit when the form changes it and the saved units were dropped for it
         * (their factors were in the saved unit); null otherwise.
         */
        val unitsClearedFrom: SavedUnit? = null,
        /** The ingredient's substitutions; null until they've loaded. Changes to them save at once. */
        val substitutions: SubstitutionsSection? = null,
    ) : IngredientDetailUiState {
        /** The base unit as the form has it. */
        val baseUnit: BaseUnit get() = form.baseUnit

        /** Name of one [BaseUnit.EACH] unit as the form has it ("egg"); null for other base units or none yet. */
        val eachUnitName: String? get() = form.eachUnitNameToSave
    }
}

/** The substitutions section: what replaces this ingredient (and two-way ones it can replace). */
data class SubstitutionsSection(
    val rows: List<SubstitutionRow>,
    /** Seeded substitutions the user deleted that would show here: offers "Restore N hidden". */
    val hiddenSeeded: Int,
    /** True while a delete, undo or restore runs. */
    val isBusy: Boolean = false,
    /** The latest delete, offered for undo until the snackbar goes. */
    val pendingUndo: PendingUndo? = null,
)

/**
 * One substitution as a row: [original] (this ingredient, for a two-way one shown from its part's
 * side) can be replaced by all of [parts].
 *
 * @property id the stored substitution's id, for edit and delete
 */
data class SubstitutionRow(
    val id: Long,
    val original: NamedAmount,
    val parts: List<NamedAmount>,
    val note: String?,
    val twoWay: Boolean,
    val badge: SubstitutionBadge,
)

enum class SubstitutionBadge {
    /** Came with the app, unchanged. */
    BUILT_IN,

    /** Came with the app; the user has edited it. */
    EDITED,

    /** The user added it. */
    MINE,
}

/**
 * A delete the user can undo. [token] tells deletes apart; [hidden] is true when a seeded
 * substitution was hidden rather than deleted.
 */
data class PendingUndo(val token: Long, val hidden: Boolean)

/** A base unit as saved, with its unit name for [BaseUnit.EACH]. */
data class SavedUnit(val baseUnit: BaseUnit, val eachUnitName: String?)

data class CategoryOption(val id: Long, val name: String)

/** A dialog the ViewModel opens; pickers and simple inputs are kept by the screen. */
sealed interface DetailDialog {
    /**
     * Asks for the new amount or level of each in-stock batch, because the tracking mode is
     * changing to [target], or an exact-tracked ingredient's base unit to [baseUnit], while the
     * ingredient is in stock.
     *
     * @property forReset true when a reset needs the counts, false for a tracking switch in the form
     */
    data class StockPrompt(
        val target: TrackingMode,
        /** The unit new amounts are in; a change from the form's unit is applied once confirmed. */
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

    /** Confirms deleting an unused custom ingredient; [discardsEdits] when the form has unsaved changes. */
    data class ConfirmDelete(val discardsEdits: Boolean) : DetailDialog

    /** The ingredient can't be deleted: [usage] says where it's still used. */
    data class DeleteBlocked(val usage: IngredientUsage) : DetailDialog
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

    /** The ingredient was deleted: leave the screen. */
    data object Deleted : DetailEvent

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

    /** The delete failed; nothing was deleted. */
    data object DeleteFailed : DetailMessage

    /** [count] hidden seeded substitutions were brought back. */
    data class SubstitutionsRestored(val count: Int) : DetailMessage

    /** A deleted substitution couldn't be put back, e.g. an ingredient it uses is gone. */
    data object SubstitutionUndoFailed : DetailMessage

    /** Deleting or restoring substitutions failed; nothing changed. */
    data object SubstitutionChangeFailed : DetailMessage
}
