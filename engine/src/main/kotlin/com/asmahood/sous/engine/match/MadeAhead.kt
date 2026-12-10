package com.asmahood.sous.engine.match

import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.LocalDate

/**
 * A made-ahead batch of a rub or marinade (#14 AC6): a PREPARED item made from the recipe, still
 * good on the day and not OUT. It stands in for the recipe's ingredients, so they aren't checked.
 */
object MadeAhead {

    /**
     * The made-ahead batch of recipe [recipeId] to use on [date]; null if there is none. Of
     * several, the one not in the freezer, then at the best level, then with the earliest use-by.
     */
    fun batchFor(kitchen: KitchenSnapshot, recipeId: Long, date: LocalDate): InventoryItem? =
        kitchen.inventory.asSequence()
            .filter { it.kind == InventoryKind.PREPARED && it.recipeId == recipeId }
            .filter { it.level != null && it.level != Level.OUT && it.useBy?.isBefore(date) != true }
            .minWithOrNull(
                compareBy<InventoryItem>(
                    { it.location == Location.FREEZER },
                    { it.level },
                    { it.useBy ?: LocalDate.MAX },
                    { it.id },
                ),
            )
}
