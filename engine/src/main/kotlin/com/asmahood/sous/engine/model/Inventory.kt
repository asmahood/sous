package com.asmahood.sous.engine.model

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate

/**
 * Something in the pantry, fridge or freezer. One model covers all three
 * [InventoryKind]s; which id may be set depends on [kind]:
 * - [InventoryKind.INGREDIENT]: [ingredientId], a batch of that ingredient. Required.
 * - [InventoryKind.LEFTOVER]: [mealId], the meal that produced it.
 * - [InventoryKind.PREPARED]: [recipeId], the recipe it was made from (1.1).
 *
 * The other ids are always null. A leftover or prepared item outlives its meal
 * or recipe: the id becomes null and [name] keeps its label.
 *
 * Exactly one of [amount] and [level] is set: [amount] for exact-tracked
 * ingredients (in base units), leftovers (in portions, always) and a batch of a
 * snack or dessert (a prepared item in servings, #368); [level] for level-tracked
 * ingredients and made-ahead rubs, marinades, glazes and dressings (prepared items).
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
    /**
     * Label of a leftover or prepared item, copied from the meal's main dish or
     * the recipe when it's created ("Smoky BBQ rub"). Null for ingredient
     * batches, which take their name from the catalog.
     */
    val name: String? = null,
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
        val otherIds = when (kind) {
            InventoryKind.INGREDIENT -> listOfNotNull(mealId, recipeId)
            InventoryKind.LEFTOVER -> listOfNotNull(ingredientId, recipeId)
            InventoryKind.PREPARED -> listOfNotNull(ingredientId, mealId)
        }
        require(otherIds.isEmpty()) {
            "a $kind item has only its own id: ingredientId=$ingredientId, mealId=$mealId, recipeId=$recipeId"
        }
        if (kind == InventoryKind.INGREDIENT) {
            require(ingredientId != null) { "an ingredient batch needs its ingredientId" }
            require(name == null) { "an ingredient batch takes its name from the catalog" }
        } else {
            require(!name.isNullOrBlank()) { "a $kind item needs a name" }
        }
        require((amount == null) != (level == null)) { "exactly one of amount and level must be set" }
        when (kind) {
            InventoryKind.LEFTOVER -> require(amount != null) { "a leftover is counted in portions" }
            InventoryKind.PREPARED, InventoryKind.INGREDIENT -> Unit
        }
        require(amount == null || amount >= 0) { "amount must not be negative, was $amount" }
    }
}

/**
 * A record of one inventory change. Events from one user action share an
 * [actionId], so the action can be undone as a whole; undoing it deletes them.
 */
data class InventoryEvent(
    val id: Long = 0,
    val occurredAt: Instant,
    val type: EventType,
    /**
     * The item the event is about, kept after the item is deleted (ids are never reused). Null only
     * for old events whose item was deleted before events kept the id.
     */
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
    /** The item as it was before the change, for undo; null when the event created the item. */
    val itemSnapshot: InventoryItem? = null,
    val actionId: String,
)
