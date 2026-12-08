package com.asmahood.sous.ui.kitchen

import android.content.res.Resources
import android.database.sqlite.SQLiteException
import androidx.annotation.StringRes
import com.asmahood.sous.R
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.inventory.UndoResult
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.ui.components.UndoableAction
import java.time.LocalDate
import java.util.Locale

// Undo for item changes, shared by the item screen and the Kitchen tab it returns to.

/** Why an Undo didn't change anything. */
enum class UndoProblem(@StringRes val message: Int) {
    /** The action is unknown or was already undone. */
    ALREADY_UNDONE(R.string.undo_msg_already_undone),

    /** A later change touched the item. */
    SUPERSEDED(R.string.undo_msg_superseded),

    /** The undo couldn't be saved. */
    SAVE_FAILED(R.string.undo_msg_failed),
}

/** Undoes [actionId]: null when it was undone, otherwise why not. */
internal suspend fun InventoryRepository.undoOrProblem(actionId: String): UndoProblem? = try {
    when (undo(actionId)) {
        UndoResult.Undone -> null
        UndoResult.NotFound -> UndoProblem.ALREADY_UNDONE
        UndoResult.Superseded -> UndoProblem.SUPERSEDED
    }
} catch (e: SQLiteException) {
    UndoProblem.SAVE_FAILED
}

/**
 * The change as its Undo snackbar offers it: "Used 200 g of milk", "Ate 1 portion of chili", "Flour set to Low", "Moved chicken
 * to the freezer · use by 7 Feb" (with the year when it isn't [today]'s).
 */
internal fun AdjustDone.toUndoable(resources: Resources, locale: Locale, today: LocalDate = LocalDate.now()): UndoableAction {
    val inSentence = nameInSentence(name, locale)
    val text = when (val a = action) {
        is AdjustAction.UsedSome -> if (a.namesItem) {
            resources.getString(R.string.item_detail_msg_used_count, a.amount)
        } else {
            resources.getString(R.string.item_detail_msg_used_some, a.amount, inSentence)
        }
        AdjustAction.UsedAll -> resources.getString(R.string.item_detail_msg_used_all, inSentence)
        is AdjustAction.Ate -> resources.getString(
            R.string.item_detail_msg_ate,
            resources.getQuantityString(R.plurals.item_detail_portions_amount, if (a.portions <= 1.0) 1 else 2, a.amount),
            inSentence,
        )
        is AdjustAction.SetAmount -> resources.getString(R.string.item_detail_msg_set_amount, name, a.amount)
        is AdjustAction.SetLevel -> resources.getString(R.string.item_detail_msg_set_level, name, resources.getString(a.level.label))
        is AdjustAction.ThrewOut -> {
            val reason = resources.getString(a.reason.messageLabel)
            when {
                a.level -> resources.getString(R.string.item_detail_msg_threw_out_level, inSentence, reason)
                a.amount == null -> resources.getString(R.string.item_detail_msg_threw_out_all, inSentence, reason)
                a.portions != null -> resources.getString(
                    R.string.item_detail_msg_threw_out_some,
                    resources.getQuantityString(R.plurals.item_detail_portions_amount, if (a.portions <= 1.0) 1 else 2, a.amount),
                    inSentence,
                    reason,
                )
                a.namesItem -> resources.getString(R.string.item_detail_msg_threw_out_count, a.amount, reason)
                else -> resources.getString(R.string.item_detail_msg_threw_out_some, a.amount, inSentence, reason)
            }
        }
        is AdjustAction.Moved -> {
            val to = resources.getString(a.to.labelRes).lowercase(locale)
            val moved = when {
                a.amount == null -> resources.getString(R.string.item_detail_msg_moved, inSentence, to)
                a.portions != null -> resources.getString(
                    R.string.item_detail_msg_moved_some,
                    resources.getQuantityString(R.plurals.item_detail_portions_amount, if (a.portions <= 1.0) 1 else 2, a.amount),
                    inSentence,
                    to,
                )
                a.namesItem -> resources.getString(R.string.item_detail_msg_moved, a.amount, to)
                else -> resources.getString(R.string.item_detail_msg_moved_some, a.amount, inSentence, to)
            }
            a.useBy?.let {
                val date = useByDateText(it, withYear = it.year != today.year, locale = locale)
                resources.getString(R.string.item_detail_msg_moved_use_by, moved, date)
            } ?: moved
        }
    }
    val message = if (lowOnStock) resources.getString(R.string.item_detail_msg_running_low, text, name) else text
    return UndoableAction(message, actionId)
}

/** What one tap of Eat a portion eats from a leftover with [left] portions: one, or all that's left when less. */
internal fun onePortion(left: Double): Double = minOf(1.0, left)

/** Eating [portions] of a leftover, with the portions as they read ("1½"). */
internal fun ateAction(portions: Double): AdjustAction.Ate = AdjustAction.Ate(UnitFormatter.format(portions, null), portions)

/** Eating [portions] of leftover [name], saved as [actionId], as its Undo offers it. */
internal fun ateDone(name: String, portions: Double, actionId: String): AdjustDone =
    AdjustDone(ateAction(portions), name, lowOnStock = false, actionId)

/**
 * [name] as it reads mid-sentence ("of milk"): its first letter lower-cased, unless the name starts
 * with an acronym ("BBQ sauce") or a single capital letter word.
 */
internal fun nameInSentence(name: String, locale: Locale): String {
    if (name.length < 2 || !name[0].isUpperCase() || !name[1].isLowerCase()) return name
    return name.substring(0, 1).lowercase(locale) + name.substring(1)
}

/** A throw-out reason as the Throw out dialog offers it. */
internal val DiscardReason.label: Int
    @StringRes get() = when (this) {
        DiscardReason.EXPIRED -> R.string.item_detail_reason_expired
        DiscardReason.SPOILED -> R.string.item_detail_reason_spoiled
        DiscardReason.OTHER -> R.string.item_detail_reason_other
    }

/** A throw-out reason as its Undo message ends: "expired". */
private val DiscardReason.messageLabel: Int
    @StringRes get() = when (this) {
        DiscardReason.EXPIRED -> R.string.item_detail_msg_reason_expired
        DiscardReason.SPOILED -> R.string.item_detail_msg_reason_spoiled
        DiscardReason.OTHER -> R.string.item_detail_msg_reason_other
    }

/** A location's name as the app shows it: "Freezer". */
internal val Location.labelRes: Int
    @StringRes get() = when (this) {
        Location.PANTRY -> R.string.location_pantry
        Location.FRIDGE -> R.string.location_fridge
        Location.FREEZER -> R.string.location_freezer
    }
