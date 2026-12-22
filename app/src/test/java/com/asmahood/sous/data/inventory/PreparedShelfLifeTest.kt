package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.testing.SousJUnitRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** How long a made-ahead batch keeps where it's moved. */
@RunWith(SousJUnitRunner::class)
class PreparedShelfLifeTest {

    @Test
    fun `a rub keeps in the pantry or fridge, a marinade, glaze or dressing only in the fridge`() {
        assertEquals(RecipeDefaults.RUB_KEEP_DAYS, PreparedShelfLife.days(RecipeType.SPICE_RUB, Location.PANTRY))
        assertEquals(RecipeDefaults.RUB_KEEP_DAYS, PreparedShelfLife.days(RecipeType.SPICE_RUB, Location.FRIDGE))
        assertEquals(RecipeDefaults.MARINADE_KEEP_DAYS, PreparedShelfLife.days(RecipeType.MARINADE, Location.FRIDGE))
        assertEquals(RecipeDefaults.GLAZE_KEEP_DAYS, PreparedShelfLife.days(RecipeType.GLAZE, Location.FRIDGE))
        assertEquals(RecipeDefaults.DRESSING_KEEP_DAYS, PreparedShelfLife.days(RecipeType.DRESSING, Location.FRIDGE))
        for (type in listOf(RecipeType.MARINADE, RecipeType.GLAZE, RecipeType.DRESSING, null)) {
            assertNull(type?.name, PreparedShelfLife.days(type, Location.PANTRY))
        }
    }

    @Test
    fun `a snack or dessert keeps its recipe's days, else its type's, only in the fridge (#368)`() {
        assertEquals(RecipeDefaults.SNACK_KEEP_DAYS, PreparedShelfLife.days(RecipeType.SNACK, Location.FRIDGE))
        assertEquals(RecipeDefaults.DESSERT_KEEP_DAYS, PreparedShelfLife.days(RecipeType.DESSERT, Location.FRIDGE))
        assertEquals(2, PreparedShelfLife.days(RecipeType.SNACK, Location.FRIDGE, keepDays = 2))
        assertEquals(RecipeDefaults.LEFTOVERS_FREEZER_DAYS, PreparedShelfLife.days(RecipeType.DESSERT, Location.FREEZER, keepDays = 2))
        assertNull(PreparedShelfLife.days(RecipeType.SNACK, Location.PANTRY))
        assertNull(PreparedShelfLife.days(RecipeType.DESSERT, Location.PANTRY, keepDays = 2))
    }

    @Test
    fun `anything keeps the freezer's days in the freezer`() {
        for (type in RecipeType.entries + null) {
            assertEquals(RecipeDefaults.LEFTOVERS_FREEZER_DAYS, PreparedShelfLife.days(type, Location.FREEZER))
        }
    }
}
