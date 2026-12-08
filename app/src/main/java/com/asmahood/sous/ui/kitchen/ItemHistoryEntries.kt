package com.asmahood.sous.ui.kitchen

import android.content.res.Resources
import com.asmahood.sous.R
import com.asmahood.sous.data.inventory.ItemHistoryEvent
import com.asmahood.sous.engine.model.EventType
import com.asmahood.sous.engine.model.InventoryEvent
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.DiscardReason
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.units.UnitFormatter
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** One line of an item's history: [kind] happened on [date]; [inherited] when it happened to the batch it was split off. */
data class HistoryEntry(val date: LocalDate, val kind: HistoryKind, val inherited: Boolean = false)

/** An amount in a history line: [text] in the ingredient's unit ("200 g"), or a leftover's portions ("1½") when [portions]. */
data class HistoryAmount(val text: String, val portions: Double? = null)

/** What happened, as a history line says it. */
sealed interface HistoryKind {
    /** Added [amount] or at [level] to [location]. */
    data class Added(val amount: HistoryAmount?, val level: Level?, val location: Location?) : HistoryKind

    /** Added to a level item already there, now at [level]. */
    data class Restocked(val level: Level?) : HistoryKind

    /** Opened, moved to [movedTo] unless null. */
    data class Opened(val movedTo: Location?) : HistoryKind

    /** Opened as [amount] split off the batch, moved to [movedTo] unless null. */
    data class OpenedPart(val amount: HistoryAmount, val movedTo: Location?) : HistoryKind

    data class UsedSome(val amount: HistoryAmount) : HistoryKind

    data object UsedAll : HistoryKind

    /** The amount was edited to [amount]. */
    data class AmountSet(val amount: HistoryAmount) : HistoryKind

    data class LevelSet(val level: Level) : HistoryKind

    /** The use-by was set to [date]; null when the new date isn't known. */
    data class UseBySet(val date: LocalDate?) : HistoryKind

    /** [amount] of this batch was split off: opened ([opened]) and/or moved to [movedTo]. */
    data class SplitOff(val amount: HistoryAmount, val opened: Boolean, val movedTo: Location?) : HistoryKind

    /** Another level item was moved (and [opened]) here from [from] and merged into this one. */
    data class MergedIn(val from: Location?, val opened: Boolean) : HistoryKind

    /** Moved from [from] to [to]; [amount] when it was part of another batch. */
    data class Moved(val from: Location?, val to: Location?, val amount: HistoryAmount?) : HistoryKind

    /** Thrown out for [reason]: [amount], or all of it when null. */
    data class ThrewOut(val amount: HistoryAmount?, val reason: DiscardReason?) : HistoryKind

    /** Used in a cooked meal: [amount], or a level item. */
    data class Cooked(val amount: HistoryAmount?) : HistoryKind

    /** Eaten as a leftover: [amount], or all of it. */
    data class Eaten(val amount: HistoryAmount?) : HistoryKind
}

/**
 * [history] (oldest first) as the item screen lists it: newest first, one line per event about the
 * item, amounts in [ingredient]'s unit (portions without one). [current] is the item as it is now,
 * for the date an edited use-by was set to; event times are read as dates in [zone].
 */
internal fun historyEntries(
    history: List<ItemHistoryEvent>,
    ingredient: Ingredient?,
    current: InventoryItem?,
    zone: ZoneId,
): List<HistoryEntry> {
    val amount = { value: Double ->
        if (ingredient == null) {
            HistoryAmount(UnitFormatter.format(value, null), portions = value)
        } else {
            HistoryAmount(formatAmount(value, ingredient.baseUnit, ingredient.eachUnitName))
        }
    }
    // Every event known, to find how an item was after an event: the next event's snapshot of it.
    val all = history.flatMap { listOf(it.event) + it.related }.distinctBy { it.id }.sortedBy { it.id }
    fun after(event: InventoryEvent): InventoryItem? =
        all.firstOrNull { it.id > event.id && it.inventoryItemId == event.inventoryItemId && it.itemSnapshot != null }?.itemSnapshot
            ?: current?.takeIf { it.id == event.inventoryItemId }

    return history
        .map { HistoryEntry(it.event.occurredAt.atZone(zone).toLocalDate(), it.kind(amount, ::after), it.inherited) to it.event }
        .sortedWith(compareByDescending<Pair<HistoryEntry, InventoryEvent>> { it.second.occurredAt }.thenByDescending { it.second.id })
        .map { it.first }
}

private fun ItemHistoryEvent.kind(amount: (Double) -> HistoryAmount, after: (InventoryEvent) -> InventoryItem?): HistoryKind {
    val e = event
    val before = e.itemSnapshot
    val amountAfter = before?.amount?.let { b -> e.amountDelta?.let { (b + it).coerceAtLeast(0.0) } }
    val emptied = amountAfter != null && amountAfter < EMPTY
    val levelAfter = e.levelAfter
    val removed = e.amountDelta?.let { -it }?.takeIf { it > 0 }
    // The part split off in the same action, and a level item merged into this one.
    val part = related.firstOrNull { it.itemSnapshot == null && it.type in SPLIT_TYPES }
    val merged = related.firstOrNull { it.itemSnapshot != null && it.type in SPLIT_TYPES }
    return when (e.type) {
        EventType.ADD -> if (before == null) {
            HistoryKind.Added(e.amountDelta?.let(amount), e.levelAfter, e.locationTo)
        } else {
            HistoryKind.Restocked(e.levelAfter)
        }
        EventType.OPEN -> if (before == null) {
            HistoryKind.OpenedPart(amount(e.amountDelta ?: 0.0), e.locationTo)
        } else {
            HistoryKind.Opened(e.locationTo)
        }
        EventType.MOVE -> HistoryKind.Moved(e.locationFrom, e.locationTo, if (before == null) e.amountDelta?.let(amount) else null)
        EventType.USE -> when {
            emptied || removed == null -> HistoryKind.UsedAll
            else -> HistoryKind.UsedSome(amount(removed))
        }
        EventType.DISCARD -> HistoryKind.ThrewOut(if (emptied) null else removed?.let(amount), e.discardReason)
        EventType.COOK -> HistoryKind.Cooked(removed?.let(amount))
        EventType.EAT -> HistoryKind.Eaten(if (emptied) null else removed?.let(amount))
        EventType.ADJUST -> when {
            part != null -> HistoryKind.SplitOff(amount(part.amountDelta ?: removed ?: 0.0), part.type == EventType.OPEN, part.locationTo)
            merged != null -> HistoryKind.MergedIn(merged.locationFrom, merged.type == EventType.OPEN)
            amountAfter != null && e.amountDelta != 0.0 -> HistoryKind.AmountSet(amount(amountAfter))
            before != null && levelAfter != null && levelAfter != before.level -> HistoryKind.LevelSet(levelAfter)
            else -> HistoryKind.UseBySet(after(e)?.useBy)
        }
    }
}

/** The history line as it reads: "Used 200 g", "Moved from the pantry to the fridge". */
internal fun HistoryKind.text(resources: Resources, locale: Locale): String {
    fun loc(location: Location?) = location?.let { resources.getString(it.labelRes).lowercase(locale) }
    fun amt(a: HistoryAmount) = a.portions?.let {
        resources.getQuantityString(R.plurals.item_detail_portions_amount, if (it <= 1.0) 1 else 2, a.text)
    } ?: a.text
    fun level(l: Level) = resources.getString(l.label)
    fun reason(r: DiscardReason?) = r?.let { resources.getString(it.label) }
    return when (this) {
        is HistoryKind.Added -> {
            val what = amount?.let(::amt) ?: level?.let { resources.getString(R.string.item_history_at_level, level(it)) }
            val to = loc(location)
            when {
                what != null && to != null -> resources.getString(R.string.item_history_added_to, what, to)
                what != null -> resources.getString(R.string.item_history_added, what)
                else -> resources.getString(R.string.item_history_added_plain)
            }
        }
        is HistoryKind.Restocked -> level?.let { resources.getString(R.string.item_history_restocked, level(it)) }
            ?: resources.getString(R.string.item_history_restocked_plain)
        is HistoryKind.Opened -> movedTo?.let { resources.getString(R.string.item_history_opened_moved, loc(it)) }
            ?: resources.getString(R.string.item_history_opened)
        is HistoryKind.OpenedPart -> movedTo?.let { resources.getString(R.string.item_history_opened_part_moved, amt(amount), loc(it)) }
            ?: resources.getString(R.string.item_history_opened_part, amt(amount))
        is HistoryKind.UsedSome -> resources.getString(R.string.item_history_used_some, amt(amount))
        HistoryKind.UsedAll -> resources.getString(R.string.item_history_used_all)
        is HistoryKind.AmountSet -> resources.getString(R.string.item_history_amount_set, amt(amount))
        is HistoryKind.LevelSet -> resources.getString(R.string.item_history_level_set, level(level))
        is HistoryKind.UseBySet -> date?.let {
            resources.getString(R.string.item_history_use_by_set, useByDateText(it, withYear = false, locale = locale))
        } ?: resources.getString(R.string.item_history_use_by_changed)
        is HistoryKind.SplitOff -> when {
            opened && movedTo != null -> resources.getString(R.string.item_history_split_opened_moved, amt(amount), loc(movedTo))
            opened -> resources.getString(R.string.item_history_split_opened, amt(amount))
            else -> resources.getString(R.string.item_history_split_moved, amt(amount), loc(movedTo))
        }
        is HistoryKind.MergedIn -> resources.getString(
            if (opened) R.string.item_history_merged_opened else R.string.item_history_merged,
            loc(from) ?: "",
        )
        is HistoryKind.Moved -> when {
            amount != null -> resources.getString(R.string.item_history_moved_part, amt(amount), loc(from), loc(to))
            else -> resources.getString(R.string.item_history_moved, loc(from), loc(to))
        }
        is HistoryKind.ThrewOut -> {
            val line = amount?.let { resources.getString(R.string.item_history_threw_out_some, amt(it)) }
                ?: resources.getString(R.string.item_history_threw_out)
            reason(reason)?.let { resources.getString(R.string.item_history_with_reason, line, it) } ?: line
        }
        is HistoryKind.Cooked -> amount?.let { resources.getString(R.string.item_history_cooked_some, amt(it)) }
            ?: resources.getString(R.string.item_history_cooked)
        is HistoryKind.Eaten -> amount?.let { resources.getString(R.string.item_history_eaten_some, amt(it)) }
            ?: resources.getString(R.string.item_history_eaten)
    }
}

/** An exact batch below this many base units is empty, as the repository rounds it. */
private const val EMPTY = 1e-6

private val SPLIT_TYPES = setOf(EventType.OPEN, EventType.MOVE)
