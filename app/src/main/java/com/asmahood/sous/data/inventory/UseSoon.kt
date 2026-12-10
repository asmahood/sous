package com.asmahood.sous.data.inventory

import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.shelflife.UseByStatus
import java.time.Instant
import java.time.LocalDate

/** The use-soon list on one day: what to use soon and what is already past its use-by. */
data class UseSoonList(
    /**
     * Items whose use-by is today through today plus [Settings.useSoonWindowDays]
     * ([UseByStatus.USE_SOON]), earliest first.
     */
    val useSoon: List<UseSoonItem>,
    /** Items whose use-by is before today ([UseByStatus.EXPIRED]), earliest (most overdue) first. */
    val pastUseBy: List<UseSoonItem>,
)

/** How many items the use-soon list holds; the home screen shows [total]. */
data class UseSoonCount(val useSoon: Int, val pastUseBy: Int) {
    /** Both sections: past use-by items still need a decision, so they count too. */
    val total: Int get() = useSoon + pastUseBy
}

/**
 * One inventory item in the use-soon list: an ingredient batch, a level item, a leftover or a
 * prepared item. Items
 * are not grouped per ingredient, so each row has its own use-by and the screen's actions take
 * its [itemId].
 */
data class UseSoonItem(
    val itemId: Long,
    /** [InventoryKind.INGREDIENT], [InventoryKind.LEFTOVER] or [InventoryKind.PREPARED]. */
    val kind: InventoryKind,
    /** The catalog ingredient; null for leftovers and prepared items. */
    val ingredientId: Long?,
    /** The meal a leftover came from; null for ingredients and once the meal has been deleted. */
    val mealId: Long?,
    /** The ingredient's name, or the leftover's or prepared item's label. */
    val name: String,
    val location: Location,
    val quantity: UseSoonQuantity,
    val useBy: LocalDate,
    val useByUserSet: Boolean,
    /** When it was opened; null while unopened. */
    val openedAt: Instant?,
    /** Whether it came out of the freezer, and may go back in. */
    val refreeze: Refreeze = Refreeze.OK,
)

/** How much of a [UseSoonItem] there is. */
sealed interface UseSoonQuantity {

    /** An exact ingredient batch: [amount] in [baseUnit]; [eachUnitName] names one [BaseUnit.EACH] ("egg"). */
    data class Amount(val amount: Double, val baseUnit: BaseUnit, val eachUnitName: String?) : UseSoonQuantity

    /** A level-tracked ingredient item or a prepared item; never [Level.OUT], which isn't listed. */
    data class AtLevel(val level: Level) : UseSoonQuantity

    /** A leftover's portions. */
    data class Portions(val portions: Double) : UseSoonQuantity
}
