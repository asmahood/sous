package com.asmahood.sous.ui.plan

import com.asmahood.sous.data.kitchen.KitchenState

/**
 * What planned meal [mealId] has to thaw first, by name: the ingredients the plan draws from the
 * freezer, then the made-ahead rubs and marinades it uses from there (#253).
 */
internal fun KitchenState.thawNamesOf(mealId: Long): List<String> {
    val ingredients = simulation.frozenDrawsOf(mealId).mapNotNull { snapshot.ingredient(it.ingredientId)?.name }
    val itemsById = snapshot.inventory.associateBy { it.id }
    val madeAhead = simulation.frozenMadeAheadOf(mealId).mapNotNull { itemsById[it.batchId]?.name }
    return (ingredients + madeAhead).distinct()
}
