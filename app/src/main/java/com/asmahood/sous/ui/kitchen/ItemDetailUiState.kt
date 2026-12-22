package com.asmahood.sous.ui.kitchen

import com.asmahood.sous.data.inventory.Refreeze
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.ui.cook.ReservedUseView
import java.time.LocalDate

/** What the item screen shows. */
sealed interface ItemDetailUiState {
    data object Loading : ItemDetailUiState

    /** The item no longer exists (used up or deleted elsewhere). */
    data object Gone : ItemDetailUiState

    data class Loaded(
        val item: ItemDetailView,
        /** True while a change is being saved, so a second tap can't repeat it. */
        val busy: Boolean = false,
        /** How the item's amount, level or portions can be changed; null when it can't. */
        val adjust: AdjustOptions? = null,
        /** The open Edit amount or Used some dialog, if any. */
        val dialog: AmountDialog? = null,
        /** The open Throw out dialog, if any. */
        val throwOut: ThrowOutDialog? = null,
        /** The open Move dialog, if any. */
        val move: MoveDialog? = null,
        /** The open Eat several dialog, if any (leftovers only). */
        val eat: EatDialog? = null,
        /** The latest saved change, offered for undo until the snackbar goes. */
        val undo: AdjustDone? = null,
        /** What happened to the item, newest first. */
        val history: List<HistoryEntry> = emptyList(),
    ) : ItemDetailUiState
}

/** How an item's stock can be changed on the item screen. */
sealed interface AdjustOptions {

    /**
     * Whether it can be thrown out: anything but a level item that is already Out, unless it's of
     * an always-on-hand ingredient, which throwing out removes.
     */
    val canThrowOut: Boolean get() = this !is AtLevel || level != Level.OUT || alwaysOnHand

    /** Whether it can be moved: the same items as [canThrowOut]. */
    val canMove: Boolean get() = canThrowOut

    /** An exact batch: edit the amount, Used some, Used all. */
    data class Exact(
        /** The batch's amount in base units. */
        val amount: Double,
        /** The units an amount can be entered in, base unit first (null is a plain count). */
        val units: List<String?>,
        /** The ingredient's base unit as the form names it; null for a plain count. */
        val baseUnitName: String?,
    ) : AdjustOptions

    /**
     * A level item: Full, Low or Out in one tap. A [prepared] item (a rub or marinade made ahead),
     * or one of an [alwaysOnHand] ingredient, is used up at Out, so it leaves the kitchen instead of
     * staying listed.
     */
    data class AtLevel(val level: Level, val prepared: Boolean = false, val alwaysOnHand: Boolean = false) : AdjustOptions

    /** A leftover: eaten, thrown out or moved, all or some of its [portions]. */
    data class Leftover(val portions: Double) : AdjustOptions {
        /** Eat several is offered when more than one portion is left; otherwise it would be Eat a portion. */
        val canEatSeveral: Boolean get() = portions > 1.0
    }
}

/**
 * The Eat several dialog: eat [portions] of the [left] there are. The stepper moves by half a
 * portion, from half a portion (or all that's left, when that's less) up to all that's left.
 */
data class EatDialog(val portions: Double, val left: Double) {
    private val least: Double get() = minOf(EAT_STEP, left)

    val canDecrease: Boolean get() = portions > least
    val canIncrease: Boolean get() = portions < left
    val canConfirm: Boolean get() = portions > 0 && portions <= left

    /** Half a portion more, up to all that's left. */
    fun increased(): EatDialog = copy(portions = minOf(left, steps(portions) * EAT_STEP + EAT_STEP))

    /** Half a portion less (to the half below, from an odd remainder), down to [least]. */
    fun decreased(): EatDialog {
        val onStep = steps(portions) * EAT_STEP
        val lower = if (onStep < portions) onStep else onStep - EAT_STEP
        return copy(portions = maxOf(least, lower))
    }

    /** Whole half-portions in [amount], allowing for rounding. */
    private fun steps(amount: Double): Long = Math.floor(amount / EAT_STEP + 1e-9).toLong()

    companion object {
        const val EAT_STEP = 0.5

        /** The dialog as it opens: one portion, or all that's left when that's less. */
        fun opening(left: Double): EatDialog = EatDialog(minOf(1.0, left), left)
    }
}

/** The Throw out dialog as entered. */
data class ThrowOutDialog(
    /** All of it; otherwise [amount] in [unit] (portions for a leftover). Level items are always whole. */
    val whole: Boolean = true,
    val amount: String = "",
    /** Null is a plain count, or portions for a leftover. */
    val unit: String? = null,
    /** Null until one is picked: Expired is preselected for an item past its use-by. */
    val reason: DiscardReason? = null,
    /** The unit couldn't be converted when saving; [unconvertibleUnit] was the one sent. */
    val conversionFailed: Boolean = false,
    val unconvertibleUnit: String? = null,
) {
    /** The amount typed when it is positive, else null. */
    val parsedAmount: Double?
        get() = amount.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }

    val canConfirm: Boolean get() = reason != null && (whole || parsedAmount != null)
}

/** The Move dialog as entered. */
data class MoveDialog(
    /** Null until a location other than the item's is picked. */
    val to: Location? = null,
    /** All of it; otherwise [amount] in [unit] (portions for a leftover). Level items always move whole. */
    val whole: Boolean = true,
    val amount: String = "",
    /** Null is a plain count, or portions for a leftover. */
    val unit: String? = null,
    /** The use-by entered when [needsUseBy]. */
    val useBy: LocalDate? = null,
    /** [to] has no shelf life for the item, so the move needs a use-by (or another location). */
    val needsUseBy: Boolean = false,
    /** The item is past its use-by and going to the freezer: the warning shows instead of the dialog. */
    val freezerWarning: Boolean = false,
    /** The unit couldn't be converted when saving; [unconvertibleUnit] was the one sent. */
    val conversionFailed: Boolean = false,
    val unconvertibleUnit: String? = null,
) {
    /** The amount typed when it is positive, else null. */
    val parsedAmount: Double?
        get() = amount.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }

    val canConfirm: Boolean get() = to != null && (whole || parsedAmount != null) && (!needsUseBy || useBy != null)
}

/** Which amount dialog is open. */
enum class AmountDialogKind {
    /** Sets the batch to the amount entered ("Edit amount"); 0 removes it. */
    EDIT_AMOUNT,

    /** Takes the amount entered off the batch ("Used some"). */
    USE_SOME,
}

/** The amount dialog as entered. */
data class AmountDialog(
    val kind: AmountDialogKind,
    val amount: String,
    /** Null is a plain count. */
    val unit: String?,
    /** The unit couldn't be converted when saving; [unconvertibleUnit] was the one sent. */
    val conversionFailed: Boolean = false,
    val unconvertibleUnit: String? = null,
) {
    /** The amount typed, or null unless it is valid for [kind]: Edit amount takes 0, Used some doesn't. */
    val parsedAmount: Double?
        get() = text(amount)?.takeIf { if (kind == AmountDialogKind.EDIT_AMOUNT) it >= 0 else it > 0 }

    val canConfirm: Boolean get() = parsedAmount != null

    private fun text(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
}

/** A saved change to an item, for its Undo snackbar: [action] on [name], saved as [actionId]. */
data class AdjustDone(
    val action: AdjustAction,
    val name: String,
    /** The ingredient's total is now under its keep-stocked minimum. */
    val lowOnStock: Boolean,
    val actionId: String,
    /** The item the screen goes back to once the change is undone, when the change moved it to another. */
    val restoreItemId: Long? = null,
)

/** What a saved change did, for its message. */
sealed interface AdjustAction {
    /**
     * Took [amount] off ("200 g"). [namesItem] when its unit is the item itself ("2 carrot" of
     * Carrot), so the message doesn't name it twice.
     */
    data class UsedSome(val amount: String, val namesItem: Boolean = false) : AdjustAction

    data object UsedAll : AdjustAction

    /** Ate [portions] of a leftover; [amount] is them as they read ("1½"). */
    data class Ate(val amount: String, val portions: Double) : AdjustAction

    /** Set the amount to [amount] ("500 g", as entered). */
    data class SetAmount(val amount: String) : AdjustAction

    data class SetLevel(val level: Level) : AdjustAction

    /**
     * Threw out [amount] ("200 g") for [reason]; all of it when [amount] is null, or a level item
     * (set to Out) when [level]. [namesItem] as for [UsedSome]; [portions] is set for part of a
     * leftover, whose [amount] is the portions ("1½").
     */
    data class ThrewOut(
        val amount: String?,
        val reason: DiscardReason,
        val namesItem: Boolean = false,
        val portions: Double? = null,
        val level: Boolean = false,
    ) : AdjustAction

    /**
     * Moved [amount] ("200 g") to [to], all of it when [amount] is null; the moved stock is now used
     * by [useBy] (null: it never expires). [namesItem] as for [UsedSome]; [portions] is set for part
     * of a leftover, whose [amount] is the portions.
     */
    data class Moved(
        val amount: String?,
        val to: Location,
        val useBy: LocalDate?,
        val namesItem: Boolean = false,
        val portions: Double? = null,
    ) : AdjustAction
}

/** One inventory item as the item screen shows it. */
data class ItemDetailView(
    val itemId: Long,
    /** The ingredient's name, or the leftover's or prepared item's label. */
    val name: String,
    val isLeftover: Boolean,
    /** A spice rub or marinade made ahead. */
    val isPrepared: Boolean = false,
    val location: Location,
    /** The amount or level of an ingredient item; null for a leftover. */
    val quantity: Quantity?,
    /** A leftover's portions, formatted like a count ("2", "1½"); null for an ingredient item. */
    val portions: String?,
    val addedOn: LocalDate,
    val openedOn: LocalDate?,
    /** When it went into the freezer; null unless it is frozen. */
    val frozenOn: LocalDate? = null,
    /** When it last came out of the freezer; null unless it is thawed (#216). */
    val thawedOn: LocalDate? = null,
    /** Whether it may go back into the freezer: thawed raw meat, poultry or seafood can't be moved there. */
    val refreeze: Refreeze = Refreeze.OK,
    /** Null when the item never expires and no date has been set. */
    val useBy: LocalDate?,
    /** The use-by's status and relative label; null without a use-by or when the item is Out. */
    val useByDisplay: UseByDisplay?,
    val useByUserSet: Boolean,
    /** How Mark opened opens it; null when opening wouldn't change it. */
    val openAction: OpenAction?,
    /** The catalog ingredient, for Recipes using this; null for a leftover. */
    val ingredientId: Long? = null,
    /**
     * The keep-stocked minimum as it reads ("500 g") when the ingredient is below it; null when it
     * isn't low (or isn't kept stocked).
     */
    val lowOnStockMin: String? = null,
    /** What planned meals hold of this item, per meal in cooking order (#40); empty when none do. */
    val reserved: List<ReservedUseView> = emptyList(),
) {
    /** Where Move can take it. */
    val moveTargets: List<Location> get() = moveTargets(location, refreeze)
}

/** Every place but [location], and not the freezer when [refreeze] advises against it (#216). */
internal fun moveTargets(location: Location, refreeze: Refreeze): List<Location> =
    Location.entries.filter { it != location && !(it == Location.FREEZER && refreeze == Refreeze.NOT_ADVISED) }

/** What opening an item does. */
enum class OpenAction {
    /** Opens one of a counted batch of more than one ("Open one"): it splits off as an opened batch. */
    OPEN_ONE,

    /** Opens the whole item ("Mark opened"). */
    OPEN_WHOLE,
}

/** One-off messages for the item screen's snackbar. */
sealed interface ItemDetailMessage {
    /** The item was opened: use by [useBy], and moved to [movedTo] unless it is null. */
    data class Opened(val useBy: LocalDate, val movedTo: Location?) : ItemDetailMessage

    /** The item was deleted before the change could be saved. */
    data object ItemGone : ItemDetailMessage

    /** The change couldn't be saved. */
    data object SaveFailed : ItemDetailMessage

    /** [done] removed the item: the screen closes and the Kitchen tab offers its undo. */
    data class Removed(val done: AdjustDone) : ItemDetailMessage

    /** Undo didn't change anything, for [problem]. */
    data class UndoFailed(val problem: UndoProblem) : ItemDetailMessage
}
