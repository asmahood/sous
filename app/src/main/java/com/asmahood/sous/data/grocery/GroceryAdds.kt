package com.asmahood.sous.data.grocery

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.GroceryManualItemEntity
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/** [amount] [unit] of catalog ingredient [ingredientId] to buy; no amount when [amount] is null. */
data class GroceryNeed(val ingredientId: Long, val amount: Double?, val unit: String?) {
    init {
        require(amount == null || (amount.isFinite() && amount > 0)) { "amount must be above zero, was $amount" }
    }
}

/**
 * What one add did, for its snackbar and Undo: the manual items it [inserted], the ones it
 * [replaced] as they were before, and the needs it skipped because they were [alreadyOnList].
 */
data class GroceryAdd(
    val inserted: List<Long>,
    val replaced: List<GroceryManualItemEntity>,
    val alreadyOnList: Int = 0,
) {
    /** How many list items it added or changed. */
    val count: Int get() = inserted.size + replaced.size

    val changedAnything: Boolean get() = count > 0
}

/**
 * Puts things on the grocery list from elsewhere in the app (#33 AC2-AC3, #26 AC4), as manual
 * items, without making duplicates:
 *
 * - For a recipe ([addForRecipe]) each ingredient has at most one manual item per recipe. Adding
 *   again replaces that item's amount and unit (its note stays), so re-adding the same shortfall
 *   never doubles it. Rows for the same ingredient from the plan or other recipes still combine
 *   into one list row in [com.asmahood.sous.engine.grocery.GroceryListAssembler].
 * - A plain ingredient ([addIngredient]) is added unless it already has a manual item of its own
 *   (no recipe).
 *
 * Each call is one transaction, and [undo] takes it back.
 */
interface GroceryAdds {

    /** Adds or replaces each of [needs] as a manual item for recipe [recipeId], noted [note] when new. */
    suspend fun addForRecipe(recipeId: Long, note: String, needs: List<GroceryNeed>): GroceryAdd

    /** Adds catalog ingredient [ingredientId] with no amount, unless it has a manual item of its own already. */
    suspend fun addIngredient(ingredientId: Long): GroceryAdd

    /**
     * Takes [add] back: removes what it inserted and puts back the amount, unit and note of what it
     * replaced. Items removed since stay removed.
     */
    suspend fun undo(add: GroceryAdd)
}

/** [GroceryAdds] over Room, next to [OfflineGroceryRepository]'s tables. */
@Singleton
class OfflineGroceryAdds @Inject constructor(
    private val db: SousDatabase,
    private val clock: Clock,
) : GroceryAdds {
    private val dao = db.groceryDao()

    override suspend fun addForRecipe(recipeId: Long, note: String, needs: List<GroceryNeed>): GroceryAdd {
        if (needs.isEmpty()) return GroceryAdd(emptyList(), emptyList())
        val cleanNote = note.trim().takeIf { it.isNotEmpty() }
        return db.withTransaction {
            val existing = dao.loadOverlays().manualItems
                .filter { it.recipeId == recipeId && it.ingredientId != null }
                .sortedWith(compareBy({ it.createdAt }, { it.id }))
                .groupBy { it.ingredientId!! }
            val inserted = mutableListOf<Long>()
            val replaced = mutableListOf<GroceryManualItemEntity>()
            val now = clock.instant()
            for (need in merge(needs)) {
                val current = existing[need.ingredientId]?.firstOrNull()
                if (current == null) {
                    inserted += dao.insertManualItem(
                        GroceryManualItemEntity(
                            ingredientId = need.ingredientId,
                            text = null,
                            amount = need.amount,
                            unit = need.unit,
                            note = cleanNote,
                            recipeId = recipeId,
                            createdAt = now,
                        ),
                    )
                } else {
                    replaced += current
                    dao.updateManualItem(current.copy(amount = need.amount, unit = need.unit))
                }
            }
            GroceryAdd(inserted, replaced)
        }
    }

    override suspend fun addIngredient(ingredientId: Long): GroceryAdd = db.withTransaction {
        val onList = dao.loadOverlays().manualItems.any { it.ingredientId == ingredientId && it.recipeId == null }
        if (onList) {
            GroceryAdd(emptyList(), emptyList(), alreadyOnList = 1)
        } else {
            val id = dao.insertManualItem(
                GroceryManualItemEntity(
                    ingredientId = ingredientId,
                    text = null,
                    amount = null,
                    unit = null,
                    note = null,
                    recipeId = null,
                    createdAt = clock.instant(),
                ),
            )
            GroceryAdd(listOf(id), emptyList())
        }
    }

    override suspend fun undo(add: GroceryAdd) {
        if (!add.changedAnything) return
        db.withTransaction {
            add.inserted.forEach { dao.deleteManualItem(it) }
            for (before in add.replaced) {
                val now = dao.getManualItem(before.id) ?: continue
                dao.updateManualItem(now.copy(amount = before.amount, unit = before.unit, note = before.note))
            }
        }
    }

    /** One need per ingredient: the last given wins. */
    private fun merge(needs: List<GroceryNeed>): List<GroceryNeed> =
        needs.associateBy { it.ingredientId }.values.toList()
}
