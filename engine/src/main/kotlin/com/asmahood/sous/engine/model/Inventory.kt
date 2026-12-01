package com.asmahood.sous.engine.model

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate

/**
 * Something in the pantry, fridge or freezer. One model covers all three
 * [InventoryKind]s; which id is set depends on [kind]:
 * - [InventoryKind.INGREDIENT]: [ingredientId], a batch of that ingredient.
 * - [InventoryKind.LEFTOVER]: [mealId], the meal that produced it.
 * - [InventoryKind.PREPARED]: [recipeId], the recipe it was made from (1.1).
 *
 * Only the kind's own id is set.
 *
 * Exactly one of [amount] and [level] is set: [amount] for exact-tracked
 * ingredients (in base units) and leftovers (in portions, always), [level] for
 * level-tracked ingredients and prepared items (always).
 *
 * Serializable so an [InventoryEvent] can keep a JSON snapshot of the item for undo.
 */
@Serializable
data class InventoryItem(
    val id: Long = 0,
    val kind: InventoryKind,
    val ingredientId: Long? = null,
    val mealId: Long? = null,
    val recipeId: Long? = null,
    val location: Location,
    val amount: Double? = null,
    val level: Level? = null,
    /** Null only when the item never expires. */
    @Serializable(with = LocalDateSerializer::class)
    val useBy: LocalDate?,
    /** True if the user set [useBy] rather than it being estimated. */
    val useByUserSet: Boolean = false,
    @Serializable(with = InstantSerializer::class)
    val addedAt: Instant,
    @Serializable(with = InstantSerializer::class)
    val openedAt: Instant? = null,
    @Serializable(with = InstantSerializer::class)
    val frozenAt: Instant? = null,
) {
    init {
        val ownId = when (kind) {
            InventoryKind.INGREDIENT -> ingredientId
            InventoryKind.LEFTOVER -> mealId
            InventoryKind.PREPARED -> recipeId
        }
        require(ownId != null && listOfNotNull(ingredientId, mealId, recipeId).size == 1) {
            "a $kind item needs only its own id: ingredientId=$ingredientId, mealId=$mealId, recipeId=$recipeId"
        }
        require((amount == null) != (level == null)) { "exactly one of amount and level must be set" }
        when (kind) {
            InventoryKind.LEFTOVER -> require(amount != null) { "a leftover is counted in portions" }
            InventoryKind.PREPARED -> require(level != null) { "a prepared item is level-tracked" }
            InventoryKind.INGREDIENT -> Unit
        }
        require(amount == null || amount >= 0) { "amount must not be negative, was $amount" }
    }
}

/**
 * An append-only record of one inventory change. Events from one user action
 * share an [actionId], so the action can be undone as a whole.
 */
data class InventoryEvent(
    val id: Long = 0,
    val occurredAt: Instant,
    val type: EventType,
    /** Null once the item has been deleted; the event is kept. */
    val inventoryItemId: Long?,
    val ingredientId: Long? = null,
    val mealId: Long? = null,
    /** Change in amount (base units or portions); negative when used. */
    val amountDelta: Double? = null,
    val levelAfter: Level? = null,
    val locationFrom: Location? = null,
    val locationTo: Location? = null,
    val discardReason: DiscardReason? = null,
    /** True if the item was flagged "use soon" when this happened. */
    val wasUseSoon: Boolean = false,
    /** The item as it was before the change, for undo; null for [EventType.ADD]. */
    val itemSnapshot: InventoryItem? = null,
    val actionId: String,
)
