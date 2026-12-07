package com.asmahood.sous.ui.kitchen

import com.asmahood.sous.engine.model.Location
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
    ) : ItemDetailUiState
}

/** One inventory item as the item screen shows it. */
data class ItemDetailView(
    val itemId: Long,
    /** The ingredient's name, or the leftover's label. */
    val name: String,
    val isLeftover: Boolean,
    val location: Location,
    /** The amount or level of an ingredient item; null for a leftover. */
    val quantity: Quantity?,
    /** A leftover's portions, formatted like a count ("2", "1½"); null for an ingredient item. */
    val portions: String?,
    val addedOn: LocalDate,
    val openedOn: LocalDate?,
    /** Null when the item never expires and no date has been set. */
    val useBy: LocalDate?,
    /** The use-by's status and relative label; null without a use-by or when the item is Out. */
    val useByDisplay: UseByDisplay?,
    val useByUserSet: Boolean,
    /** How Mark opened opens it; null when opening wouldn't change it. */
    val openAction: OpenAction?,
)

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
}
