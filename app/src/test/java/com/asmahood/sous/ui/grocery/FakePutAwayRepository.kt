package com.asmahood.sous.ui.grocery

import com.asmahood.sous.data.grocery.PutAwayDraft
import com.asmahood.sous.data.grocery.PutAwayReceipt
import com.asmahood.sous.data.grocery.PutAwayRepository
import com.asmahood.sous.data.grocery.PutAwayResult
import com.asmahood.sous.engine.grocery.GroceryMealSource
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.data.inventory.UndoResult
import kotlinx.coroutines.CompletableDeferred

/**
 * [PutAwayRepository] for ViewModel tests: [prepare] returns [draft]; [addOffList] adds a real
 * off-list row for an ingredient in [ingredients] (with [meals] for it); [confirm] and [undo] are
 * recorded and answer with [onConfirm] and [onUndo].
 */
class FakePutAwayRepository(var draft: PutAwayDraft) : PutAwayRepository {

    val ingredients = mutableMapOf<Long, Ingredient>()
    val meals = mutableMapOf<Long, List<GroceryMealSource>>()

    val confirmed = mutableListOf<PutAwayDraft>()
    var onConfirm: (PutAwayDraft) -> PutAwayResult = { PutAwayResult.Done(emptyList(), receipt()) }

    val undone = mutableListOf<PutAwayReceipt>()
    var onUndo: (PutAwayReceipt) -> UndoResult = { UndoResult.Undone }

    /** When set, [prepare] waits for it. */
    var prepareGate: CompletableDeferred<Unit>? = null

    override suspend fun prepare(): PutAwayDraft {
        prepareGate?.await()
        return draft
    }

    override suspend fun addOffList(draft: PutAwayDraft, ingredientId: Long, amount: Double?, unit: String?): PutAwayDraft? {
        val ingredient = ingredients[ingredientId] ?: return null
        return draft.withRow { key ->
            PutAwayDraft.ingredientRow(key, ingredient, amount, unit, meals[ingredientId].orEmpty(), offList = true, draft.today)
        }
    }

    override suspend fun confirm(draft: PutAwayDraft): PutAwayResult {
        confirmed += draft
        return onConfirm(draft)
    }

    override suspend fun undo(receipt: PutAwayReceipt): UndoResult {
        undone += receipt
        return onUndo(receipt)
    }

    companion object {
        fun receipt(actionId: String? = "action-1") = PutAwayReceipt(actionId, emptyList(), emptyList())
    }
}
