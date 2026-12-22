package com.asmahood.sous.ai

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import kotlin.math.round

/** What's in the kitchen, as the AI requests send it: names and amounts only. */
object KitchenInventory {

    /** The most kitchen lines sent. */
    const val MAX_LINES = 120

    /**
     * The catalog ingredients in stock, by name: an unexpired batch with some left, a
     * level-tracked staple above out, or an always-on-hand ingredient (water), which always is.
     */
    fun inStock(snapshot: KitchenSnapshot): List<Ingredient> =
        snapshot.ingredients.filter { ingredient ->
            ingredient.alwaysOnHand || snapshot.batchesOf(ingredient.id).any { batch ->
                val fresh = batch.useBy?.isBefore(snapshot.today) != true
                fresh && when (ingredient.trackingMode) {
                    TrackingMode.LEVEL -> batch.level != null && batch.level != Level.OUT
                    else -> (batch.amount ?: 0.0) > 0.0
                }
            }
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    /**
     * The in-stock catalog ingredients with their unreserved amount now, in the base unit; a
     * level-tracked staple or an always-on-hand ingredient has no amount, and an ingredient the
     * plan has wholly reserved is left out. One with a batch to use soon is flagged. Use-soon
     * first, then the rest, each by name, at most [MAX_LINES].
     */
    fun lines(state: KitchenState): List<InventoryLine> {
        val snapshot = state.snapshot
        return inStock(snapshot).mapNotNull { ingredient ->
            val useSoon = snapshot.batchesOf(ingredient.id).any { snapshot.useByStatus(it) == UseByStatus.USE_SOON }
            if (ingredient.trackingMode != TrackingMode.EXACT) {
                InventoryLine(ingredient.name, useSoon = useSoon)
            } else {
                val amount = state.simulation.availableNow(ingredient.id).amount
                if (amount <= 0.0) return@mapNotNull null
                val (value, unit) = when (ingredient.baseUnit) {
                    BaseUnit.GRAM -> roundAmount(amount) to "g"
                    BaseUnit.MILLILITRE -> roundAmount(amount) to "ml"
                    BaseUnit.EACH -> roundAmount(amount) to ingredient.eachUnitName
                }
                InventoryLine(ingredient.name, value, unit, useSoon)
            }
        }
            .sortedWith(compareBy<InventoryLine> { if (it.useSoon) 0 else 1 }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            .take(MAX_LINES)
    }

    /** Whole numbers from 10 up, one decimal below. */
    private fun roundAmount(amount: Double): Double =
        if (amount >= 10) round(amount) else round(amount * 10) / 10
}
