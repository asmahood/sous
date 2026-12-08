package com.asmahood.sous.ui.kitchen

import android.database.sqlite.SQLiteException
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.asmahood.sous.data.inventory.InventoryItemDetail
import com.asmahood.sous.data.inventory.InventoryRepository
import com.asmahood.sous.data.inventory.MarkOpenedResult
import com.asmahood.sous.data.inventory.SetUseByResult
import com.asmahood.sous.data.settings.SettingsRepository
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.shelflife.OpenedEstimate
import com.asmahood.sous.engine.shelflife.ShelfLife
import com.asmahood.sous.engine.units.UnitFormatter
import com.asmahood.sous.ui.navigation.ItemDetail
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * One inventory item (#20): what it is, where, how much, when it was added and opened, and its
 * use-by, which can be edited (AC2) and recalculated by marking it opened (AC4).
 *
 * Opening one of a counted batch splits it, and opening a level item can merge it into the one
 * already where it moves to; either way the screen then follows the opened item.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ItemDetailViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val inventory: InventoryRepository,
    settings: SettingsRepository,
    private val clock: Clock,
) : ViewModel() {

    /** The item shown: the route's, until opening moves the screen to the opened item. */
    private val itemId = savedStateHandle.getStateFlow(KEY_ITEM_ID, savedStateHandle.toRoute<ItemDetail>().itemId)

    private val busy = MutableStateFlow(false)

    private val _messages = Channel<ItemDetailMessage>(Channel.BUFFERED)

    /** One-off messages for a snackbar. */
    val messages: Flow<ItemDetailMessage> = _messages.receiveAsFlow()

    val uiState: StateFlow<ItemDetailUiState> =
        combine(itemId.flatMapLatest { inventory.observeItem(it) }, settings.settings, busy) { detail, s, isBusy ->
            if (detail == null) {
                ItemDetailUiState.Gone
            } else {
                ItemDetailUiState.Loaded(detail.toView(LocalDate.now(clock), s.useSoonWindowDays, clock.zone), busy = isBusy)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ItemDetailUiState.Loading)

    fun today(): LocalDate = LocalDate.now(clock)

    /** Sets the item's use-by to [date], marked as set by the user. */
    fun onSetUseBy(date: LocalDate) = write {
        when (inventory.setUseBy(itemId.value, date)) {
            is SetUseByResult.Updated -> Unit
            SetUseByResult.ItemNotFound -> _messages.send(ItemDetailMessage.ItemGone)
        }
    }

    /** Marks the item opened: one of a counted batch of more than one, otherwise all of it. */
    fun onMarkOpened() {
        val item = (uiState.value as? ItemDetailUiState.Loaded)?.item ?: return
        val action = item.openAction ?: return
        write {
            val amount = if (action == OpenAction.OPEN_ONE) 1.0 else null
            when (val result = inventory.markOpened(item.itemId, amount)) {
                is MarkOpenedResult.Opened -> {
                    savedStateHandle[KEY_ITEM_ID] = result.itemId
                    _messages.send(ItemDetailMessage.Opened(result.useBy, result.movedTo))
                }
                MarkOpenedResult.ItemNotFound -> _messages.send(ItemDetailMessage.ItemGone)
                // Changed elsewhere since the screen showed the button; the item re-emits as it is now.
                MarkOpenedResult.AlreadyOpened, MarkOpenedResult.Unaffected -> Unit
            }
        }
    }

    private fun write(block: suspend () -> Unit) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                block()
            } catch (e: SQLiteException) {
                _messages.send(ItemDetailMessage.SaveFailed)
            } finally {
                busy.value = false
            }
        }
    }

    internal companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val KEY_ITEM_ID = "current_item_id"
    }
}

/** The item as the screen shows it on [today]; its added and opened times are read as dates in [zone]. */
internal fun InventoryItemDetail.toView(today: LocalDate, useSoonWindowDays: Int, zone: ZoneId): ItemDetailView {
    val ingredient = ingredient
    val isLeftover = item.kind == InventoryKind.LEFTOVER
    val level = item.level
    val openAction = when {
        ingredient == null || item.kind != InventoryKind.INGREDIENT || item.openedAt != null -> null
        ShelfLife.onOpen(ingredient, item.location, today, item.useBy) !is OpenedEstimate.Opened -> null
        ingredient.baseUnit == BaseUnit.EACH && (item.amount ?: 0.0) > 1.0 -> OpenAction.OPEN_ONE
        else -> OpenAction.OPEN_WHOLE
    }
    return ItemDetailView(
        itemId = item.id,
        name = ingredient?.name ?: item.name.orEmpty(),
        isLeftover = isLeftover,
        location = item.location,
        quantity = when {
            isLeftover -> null
            level != null -> Quantity.AtLevel(level)
            else -> Quantity.Amount(formatAmount(item.amount ?: 0.0, ingredient?.baseUnit ?: BaseUnit.EACH, ingredient?.eachUnitName))
        },
        portions = if (isLeftover) UnitFormatter.format(item.amount ?: 0.0, null) else null,
        addedOn = item.addedAt.atZone(zone).toLocalDate(),
        openedOn = item.openedAt?.atZone(zone)?.toLocalDate(),
        useBy = item.useBy,
        useByDisplay = if (level == Level.OUT) null else useByDisplay(item.useBy, today, useSoonWindowDays),
        useByUserSet = item.useByUserSet,
        openAction = openAction,
    )
}
