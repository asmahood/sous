package com.asmahood.sous.ui.usesoon

import com.asmahood.sous.data.inventory.Refreeze
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.ui.kitchen.AdjustDone
import com.asmahood.sous.ui.kitchen.Quantity
import com.asmahood.sous.ui.kitchen.UndoProblem
import com.asmahood.sous.ui.kitchen.UseByDisplay
import java.time.LocalDate

/** What the Use soon screen shows. */
sealed interface UseSoonUiState {

    data object Loading : UseSoonUiState

    data class Loaded(
        /** Due today through the use-soon window, earliest first, leftovers and prepared items included. */
        val nextFewDays: List<UseSoonRow>,
        /** Already past the use-by, most overdue first; each needs a decision. */
        val pastUseBy: List<UseSoonRow>,
        val today: LocalDate,
        /** A change is being saved; the actions wait. */
        val busy: Boolean = false,
        /** The open Throw out dialog. */
        val throwOut: ThrowOutRequest? = null,
        /** The item past its use-by about to go into the freezer, warned first. */
        val freezerWarning: UseSoonRow? = null,
        /** The open use-by date picker. */
        val useByPicker: UseByRequest? = null,
    ) : UseSoonUiState {
        val isEmpty: Boolean get() = nextFewDays.isEmpty() && pastUseBy.isEmpty()
    }
}

/** One item in the list. */
data class UseSoonRow(
    val itemId: Long,
    val name: String,
    val isLeftover: Boolean,
    /** A level-tracked ingredient item: used or thrown out, it is set to Out rather than removed. */
    val isLevel: Boolean,
    /** A spice rub or marinade made ahead: level-tracked, but used or thrown out it is removed. */
    val isPrepared: Boolean = false,
    val location: Location,
    /** The batch's amount or level; null for leftovers, which have [portions]. */
    val quantity: Quantity?,
    /** A leftover's portions, formatted like a count ("2", "1½"). */
    val portions: String?,
    val useByDate: LocalDate,
    val useBy: UseByDisplay,
    /** The catalog ingredient, for its Recipes action; null for leftovers, which have none. */
    val ingredientId: Long? = null,
    /** A leftover's portions left, for Eat 1; null for ingredient items. */
    val portionsLeft: Double? = null,
    /** Whether it came out of the freezer, and may go back in (#216). */
    val refreeze: Refreeze = Refreeze.OK,
) {
    /** Move to freezer is offered unless it is already there, or is thawed raw meat, poultry or seafood. */
    val canFreeze: Boolean get() = location != Location.FREEZER && refreeze != Refreeze.NOT_ADVISED

    /** Whether [portions] reads as one portion. */
    val singlePortion: Boolean get() = portions == "1"
}

/** Throw out all of [row], for [reason] once picked. */
data class ThrowOutRequest(val row: UseSoonRow, val reason: DiscardReason?)

/** A use-by to pick for [row]: where the freezer has no shelf life for it, or how long it is still good. */
data class UseByRequest(val row: UseSoonRow, val purpose: UseByPurpose, val initial: LocalDate)

enum class UseByPurpose {
    /** Moving it to the freezer, which has no shelf life for it. */
    FREEZE,

    /** It is still good: push its use-by out. */
    STILL_GOOD,
}

/** A saved change, offered for undo once the screen has worded it. */
sealed interface UseSoonDone {
    val actionId: String

    /** Used, thrown out or moved, worded like the item screen's changes. */
    data class Adjusted(val done: AdjustDone) : UseSoonDone {
        override val actionId: String get() = done.actionId
    }

    /** [name] is still good: its use-by is now [useBy]. */
    data class StillGood(val name: String, val useBy: LocalDate, override val actionId: String) : UseSoonDone
}

/** One-off messages for the snackbar. */
sealed interface UseSoonMessage {
    data class Done(val done: UseSoonDone) : UseSoonMessage

    /** The item was deleted before the change could be saved. */
    data object ItemGone : UseSoonMessage

    /** The change couldn't be saved. */
    data object SaveFailed : UseSoonMessage

    data class UndoFailed(val problem: UndoProblem) : UseSoonMessage
}
