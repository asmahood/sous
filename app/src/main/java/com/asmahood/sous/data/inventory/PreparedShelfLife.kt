package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.RecipeType

/**
 * How long a prepared item (a spice rub, marinade, glaze or dressing made ahead, or a batch of a
 * snack or dessert) keeps where it is moved.
 */
object PreparedShelfLife {

    /**
     * Days a prepared item of recipe [type] keeps at [to]; null when there is no estimate there
     * and the user must enter a use-by. [type] is null once the recipe has been deleted.
     * [keepDays] is the recipe's "leftovers keep" days, if it sets them.
     *
     * - Freezer: [RecipeDefaults.LEFTOVERS_FREEZER_DAYS], whatever it is.
     * - A spice rub: [RecipeDefaults.RUB_KEEP_DAYS] in the pantry or fridge.
     * - A marinade: [RecipeDefaults.MARINADE_KEEP_DAYS] in the fridge; no estimate in the pantry.
     * - A glaze, dressing or sauce: [RecipeDefaults.GLAZE_KEEP_DAYS], [RecipeDefaults.DRESSING_KEEP_DAYS]
     *   or [RecipeDefaults.SAUCE_KEEP_DAYS] in the fridge; no estimate in the pantry.
     * - A snack or dessert (#368): [keepDays], else [RecipeDefaults.SNACK_KEEP_DAYS] or
     *   [RecipeDefaults.DESSERT_KEEP_DAYS], in the fridge; no estimate in the pantry.
     * - Unknown type: no estimate outside the freezer.
     */
    fun days(type: RecipeType?, to: Location, keepDays: Int? = null): Int? = when {
        to == Location.FREEZER -> RecipeDefaults.LEFTOVERS_FREEZER_DAYS
        type == RecipeType.SPICE_RUB -> RecipeDefaults.RUB_KEEP_DAYS
        to != Location.FRIDGE -> null
        type == RecipeType.MARINADE -> RecipeDefaults.MARINADE_KEEP_DAYS
        type == RecipeType.GLAZE -> RecipeDefaults.GLAZE_KEEP_DAYS
        type == RecipeType.DRESSING -> RecipeDefaults.DRESSING_KEEP_DAYS
        type == RecipeType.SAUCE -> RecipeDefaults.SAUCE_KEEP_DAYS
        type == RecipeType.SNACK -> keepDays ?: RecipeDefaults.SNACK_KEEP_DAYS
        type == RecipeType.DESSERT -> keepDays ?: RecipeDefaults.DESSERT_KEEP_DAYS
        else -> null
    }
}
