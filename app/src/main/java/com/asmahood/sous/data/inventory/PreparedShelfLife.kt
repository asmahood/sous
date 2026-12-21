package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.RecipeType

/** How long a prepared item (a spice rub, marinade, glaze or dressing made ahead) keeps where it is moved. */
object PreparedShelfLife {

    /**
     * Days a prepared item of recipe [type] keeps at [to]; null when there is no estimate there
     * and the user must enter a use-by. [type] is null once the recipe has been deleted.
     *
     * - Freezer: [RecipeDefaults.LEFTOVERS_FREEZER_DAYS], whatever it is.
     * - A spice rub: [RecipeDefaults.RUB_KEEP_DAYS] in the pantry or fridge.
     * - A marinade: [RecipeDefaults.MARINADE_KEEP_DAYS] in the fridge; no estimate in the pantry.
     * - A glaze or dressing: [RecipeDefaults.GLAZE_KEEP_DAYS] or [RecipeDefaults.DRESSING_KEEP_DAYS]
     *   in the fridge; no estimate in the pantry.
     * - Unknown type: no estimate outside the freezer.
     */
    fun days(type: RecipeType?, to: Location): Int? = when {
        to == Location.FREEZER -> RecipeDefaults.LEFTOVERS_FREEZER_DAYS
        type == RecipeType.SPICE_RUB -> RecipeDefaults.RUB_KEEP_DAYS
        type == RecipeType.MARINADE && to == Location.FRIDGE -> RecipeDefaults.MARINADE_KEEP_DAYS
        type == RecipeType.GLAZE && to == Location.FRIDGE -> RecipeDefaults.GLAZE_KEEP_DAYS
        type == RecipeType.DRESSING && to == Location.FRIDGE -> RecipeDefaults.DRESSING_KEEP_DAYS
        else -> null
    }
}
