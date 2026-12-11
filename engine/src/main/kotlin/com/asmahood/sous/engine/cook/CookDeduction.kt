package com.asmahood.sous.engine.cook

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.scaling.ScaledLine
import com.asmahood.sous.engine.shelflife.OpenedEstimate
import com.asmahood.sous.engine.snapshot.SubstituteOption
import java.time.LocalDate

/*
 * The input and result of [CookDeductionPlanner.plan]. Amounts are in the
 * ingredient's base unit. Lists follow dish order, then recipe line order, so
 * the same input always gives the same plan.
 */

/** One dish to cook: a recipe (main, side, rub or marinade) at [portions]. */
data class CookDish(val recipeId: Long, val portions: Int) {
    init {
        require(portions > 0) { "portions must be positive, was $portions" }
    }
}

/**
 * What the user changed on the cook review screen. Keys are recipe line
 * ([com.asmahood.sous.engine.model.RecipeIngredient]) ids.
 */
data class CookEdits(
    /**
     * The amount actually used, in the ingredient's base unit, replacing the
     * recipe's. Only lines with a base amount deduct, so edits on "to taste",
     * unconverted and staple lines are ignored. On a substituted line the
     * amount is its first exact part's, and its other parts scale with it.
     */
    val amounts: Map<Long, Double> = emptyMap(),
    /** Optional lines the user says they used: these deduct. */
    val usedOptional: Set<Long> = emptySet(),
    /**
     * The substitution to use per line, overriding the meal's saved choice:
     * null means the original ingredient. A line not in it uses the meal's
     * choice, else the in-stock substitute with the earliest use-by (#30).
     */
    val substitutions: Map<Long, Long?> = emptyMap(),
) {
    init {
        require(amounts.values.all { it.isFinite() && it >= 0 }) { "edited amounts must not be negative: $amounts" }
    }

    companion object {
        val NONE = CookEdits()
    }
}

/** Where an [Allocation] comes from, in the order stock is drawn. */
sealed interface AllocationSource {

    /** Stock the plan reserved for the meal being cooked. */
    data object ThisMeal : AllocationSource

    /** Stock no planned meal has reserved. */
    data object Unreserved : AllocationSource

    /** Stock reserved for another planned meal [mealId] on [date]: that meal may now come up short. */
    data class OtherMeal(val mealId: Long, val date: LocalDate, val mealType: MealType) : AllocationSource

    /** A batch past its use-by: drawn last, because if it was cooked with it is gone. */
    data object Expired : AllocationSource
}

/** [amount] of batch [batchId] taken for one line. */
data class Allocation(
    val batchId: Long,
    val location: Location,
    val useBy: LocalDate?,
    val amount: Double,
    val source: AllocationSource,
    /** The batch is left partly used and gets marked Opened (see [BatchDeduction.opened]). */
    val marksOpened: Boolean = false,
) {
    /** Taken from the freezer: it has to be thawed first. */
    val frozen: Boolean get() = location == Location.FREEZER

    val expired: Boolean get() = source == AllocationSource.Expired
}

/**
 * One exact-tracked line with a base amount, and the batches it takes from. A
 * line covered by a [substitute] gives one of these per exact part of the
 * substitute, all with the line's [scaled] line: [ingredient], [baseUnit] and
 * the amounts are then the part's.
 */
data class DeductionLine(
    val dish: CookDish,
    /** The line at the dish's portions: its source line, display text and unit. */
    val scaled: ScaledLine,
    val ingredient: Ingredient,
    val baseUnit: BaseUnit,
    /** The recipe's exactly scaled amount, before any count rounding. */
    val recipeAmount: Double,
    /** [recipeAmount], or the user's edit. */
    val needed: Double,
    val edited: Boolean,
    val optional: Boolean,
    /**
     * False only for unused optional lines, whose [allocations] are what they
     * would take if also used, from what the used lines leave.
     */
    val used: Boolean,
    val allocations: List<Allocation>,
    /** What no stock covers: inventory goes to zero, never negative. */
    val short: Double,
    /** The substitute used instead of the line's own ingredient; null for the original. */
    val substitute: SubstituteOption? = null,
) {
    val recipeLineId: Long get() = scaled.source.line.id

    val allocated: Double get() = allocations.sumOf { it.amount }
}

/**
 * A level-tracked staple the dishes use, listed once with its current level:
 * an ingredient of a line, or a part of a line's substitute.
 */
data class StapleLine(
    val ingredient: Ingredient,
    /** The recipe lines that use it. */
    val recipeLineIds: List<Long>,
    /** True when every line using it is optional. */
    val optional: Boolean,
    /** The highest level across its [batches]; null when none is in stock. */
    val level: Level?,
    /** Its level-tracked batches, to set Low or Out. */
    val batches: List<InventoryItem>,
)

/** Why a line of an exact-tracked ingredient doesn't deduct. */
sealed interface SkipReason {
    data object ToTaste : SkipReason

    /** Written in [unit] (null for a plain count), which has no factor to the base unit. */
    data class Unconverted(val unit: String?) : SkipReason
}

/** A line of an exact-tracked ingredient that doesn't deduct. */
data class SkippedLine(
    val dish: CookDish,
    val scaled: ScaledLine,
    val reason: SkipReason,
    /** The substitute used instead of the line's own ingredient: its exact parts aren't deducted either. */
    val substitute: SubstituteOption? = null,
) {
    val optional: Boolean get() = scaled.source.optional
}

/**
 * A rub or marinade [dish] cooked with a main or side whose made-ahead [batch] stands in for it
 * (#14 AC6): its lines don't deduct, and the batch's level can be set instead. [defaultLevel] is
 * the level the batch is set to unless the user changes it: [Level.OUT] for a marinade, which
 * goes on one meal; null for a rub, a jar that lasts several cooks, which stays as it is.
 */
data class MadeAheadUse(
    val dish: CookDish,
    val recipe: Recipe,
    /** The PREPARED item, as it is now. */
    val batch: InventoryItem,
    val defaultLevel: Level?,
)

/** What the used lines take from one batch: what applying the plan changes. */
data class BatchDeduction(
    /** The batch as it is now. */
    val batch: InventoryItem,
    val deducted: Double,
    /** What's left: never negative, and 0 once used up. */
    val amountAfter: Double,
    /** Set when the rest should be marked Opened: its new use-by and where to keep it. */
    val opened: OpenedEstimate.Opened?,
) {
    val usedUp: Boolean get() = amountAfter == 0.0
}

/** What cooking [dishes] takes from inventory. */
data class DeductionPlan(
    val dishes: List<CookDish>,
    /** The planned meal being cooked, whose reservations are drawn first; null for an unplanned cook. */
    val mealId: Long?,
    /** Lines that deduct: required ones, then optional ones the user used. */
    val lines: List<DeductionLine>,
    /** Optional lines not (yet) used, with their would-be deductions. */
    val optionalLines: List<DeductionLine>,
    /** Staples used, unchanged by default. */
    val staples: List<StapleLine>,
    /** "To taste" and unconverted lines of exact-tracked ingredients. */
    val notDeducted: List<SkippedLine>,
    /** Per batch, in the order first drawn. */
    val batches: List<BatchDeduction>,
    /**
     * The substitution used per recipe line id, for every substituted line the
     * cook uses: all but unused optional lines that have parts to deduct
     * (those are in [optionalLines]).
     */
    val substitutions: Map<Long, Long> = emptyMap(),
    /** The seasoning dishes a made-ahead batch covers, in dish order: their lines are in no other list. */
    val madeAhead: List<MadeAheadUse> = emptyList(),
) {
    /** Any line comes up short. */
    val hasShortfall: Boolean get() = lines.any { it.short > 0 }
}
