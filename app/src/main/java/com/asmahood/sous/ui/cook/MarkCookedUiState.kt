package com.asmahood.sous.ui.cook

import com.asmahood.sous.ui.compose.SeasoningUi
import com.asmahood.sous.ui.recipes.SeasoningPickerView
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.ui.recipes.SubstituteChoices
import java.time.LocalDate

sealed interface MarkCookedUiState {

    data object Loading : MarkCookedUiState

    /** The recipe or planned meal is gone (or the meal is already cooked): the screen leaves. */
    data object Gone : MarkCookedUiState

    data class Loaded(
        /** The recipe's name, or the planned meal's dishes ("Chili & Rice"). */
        val title: String,
        /** Today's slot the cook fills; null for a made-ahead rub or marinade, which takes none. */
        val mealType: MealType?,
        /** Cooking a planned meal rather than a recipe off-plan. */
        val planned: Boolean,
        val portions: PortionsView,
        /** Exact lines that deduct (required ones), in dish then line order. */
        val lines: List<DeductLineView>,
        /** Optional lines, used or not, with what they take or would take. */
        val optional: List<OptionalLineView>,
        val staples: List<StapleView>,
        /** Made-ahead rubs and marinades used instead of their ingredients (#257), with the level to set. */
        val madeAhead: List<MadeAheadView> = emptyList(),
        /** "To taste" and unconverted lines of exact ingredients: listed, never deducted. */
        val notDeducted: List<NotDeductedView>,
        /**
         * The substitutes a line can switch between (#30 AC3), by recipe line id: lines a substitute
         * covers, and lines on the original by choice with a substitute in stock.
         */
        val substitutes: Map<Long, SubstituteChoices> = emptyMap(),
        /** The line whose substitute sheet is open. */
        val switching: Long? = null,
        /** The amount being edited, for the edit dialog. */
        val editing: EditAmountView? = null,
        val dialog: CookDialog? = null,
        /** Saving: Confirm is disabled. */
        val saving: Boolean = false,
        /** The recipe the note for next time is saved to (#45 AC1); null when there's none to save to. */
        val noteRecipe: String? = null,
        /**
         * Making a snack or dessert (#368): the days its servings not eaten keep in the fridge. The
         * screen is worded for servings made; null when cooking a meal or making a rub or marinade.
         */
        val madeKeepDays: Int? = null,
        /** Each seasoned dish's rub, marinade, sauce and so on (#389), main first. */
        val seasonings: List<SeasoningUi> = emptyList(),
        /** The seasoning picker for one of them, while it's open. */
        val seasoningPicker: SeasoningPickerView? = null,
    ) : MarkCookedUiState {
        /** A snack or dessert made, not a meal cooked. */
        val made: Boolean get() = madeKeepDays != null

        /**
         * The other planned meals whose reserved stock the used lines take (#40 AC3), in the order
         * first drawn: they come up short once this is cooked.
         */
        val reservedMeals: List<ReservedMealView>
            get() = (lines + optional.filter { it.used }.map { it.line }).flatMap { line -> line.reserved.map { it.meal } }.distinct()

        /** Any deducted line comes up short. */
        val hasShortfall: Boolean get() = lines.any { it.short != null } || optional.any { it.used && it.line.short != null }
    }
}

/**
 * Portions cooked, eaten now and left over (#42 AC1, AC3). [showLeftovers] is false for a rub or
 * marinade on its own, which leaves none.
 */
data class PortionsView(
    val cooked: Int,
    val eaten: Int,
    val leftovers: Int,
    val toFreezer: Int,
    val showLeftovers: Boolean,
) {
    val toFridge: Int get() = leftovers - toFreezer
}

/** One exact line: the recipe text, the amount to deduct and where it comes from. */
data class DeductLineView(
    /** The recipe line id: the key for edits. */
    val lineId: Long,
    val name: String,
    /** The line as the recipe reads at these portions ("400 g chicken thighs"). */
    val text: String,
    /** The amount to deduct, readable ("400 g"). */
    val amount: String,
    /** The user changed the amount from the recipe's. */
    val edited: Boolean,
    val allocations: List<AllocationView>,
    /** What no stock covers ("200 g"); null when covered. */
    val short: String?,
    /** What the line takes from other planned meals' reservations, one entry per meal in the order drawn. */
    val reserved: List<ReservedUseView> = emptyList(),
    /** The ingredient deducted: the line's own, or one part of its substitute. */
    val ingredientId: Long = 0,
    /**
     * Set when this row deducts a part of a substitute: the original ingredient it stands in for,
     * mid-sentence ("shallot"), so the row reads "Onion for shallot · 150 g".
     */
    val substituteFor: String? = null,
    /** The substitute's note, on its first part's row. */
    val substituteNote: String? = null,
    /** The line's first row: a substitute of several parts has one row per part. */
    val firstOfLine: Boolean = true,
) {
    /** Unique per row: a line covered by a substitute of several parts has one row per part. */
    val key: String get() = "$lineId-$ingredientId"
}

/**
 * Another planned meal, cooked on [date] ([daysAway] days from the kitchen's today) at [mealType];
 * [name] is its dishes ("Chili & Rice"), null when it has none.
 */
data class ReservedMealView(val mealId: Long, val date: LocalDate, val daysAway: Long, val mealType: MealType, val name: String?)

/** [amount] ("200 g") of a line taken from [meal]'s reserved stock. */
data class ReservedUseView(val meal: ReservedMealView, val amount: String)

/** [amount] from one batch. */
data class AllocationView(
    val amount: String,
    val location: Location,
    val useBy: UseByLabel?,
    val source: AllocationSourceView,
    /** The batch is left partly used and gets marked Opened. */
    val opens: Boolean,
)

sealed interface AllocationSourceView {
    /** Reserved for this meal, or no one's. */
    data object Free : AllocationSourceView

    /** Reserved for another planned meal, which may now come up short. */
    data class OtherMeal(val meal: ReservedMealView) : AllocationSourceView

    /** Past its use-by. */
    data object Expired : AllocationSourceView
}

data class OptionalLineView(val line: DeductLineView, val used: Boolean)

/** A staple the meal uses, at [current] (null: none in stock), and the level the user set, if any. */
data class StapleView(
    val ingredientId: Long,
    val name: String,
    val current: Level?,
    /** [Level.LOW] or [Level.OUT] once tapped; null leaves it unchanged. */
    val chosen: Level?,
)

/**
 * A made-ahead rub or marinade batch standing in for its recipe's ingredients (#257): [name] at
 * [current], and the level it will be set to ([Level.LOW] or [Level.OUT]; null leaves it as it
 * is). A marinade starts at Out, a rub unchanged; the chips change it as on a [StapleView].
 */
data class MadeAheadView(
    val batchId: Long,
    val name: String,
    val current: Level,
    val chosen: Level?,
)

/**
 * A line listed but not deducted. When a substitute covers it, [substitute] names its parts
 * ("Milk + lemon juice") and [substituteFor] the original, mid-sentence ("buttermilk").
 */
data class NotDeductedView(
    val text: String,
    val toTaste: Boolean,
    val lineId: Long = 0,
    val substitute: String? = null,
    val substituteFor: String? = null,
)

/** The edit dialog's line: amounts in the ingredient's base unit ([unit], "g", "ml", "eggs" or ""). */
data class EditAmountView(
    val lineId: Long,
    val name: String,
    val text: String,
    val unit: String,
    val amount: Double,
    val recipeAmount: Double,
    val recipeAmountText: String,
)

sealed interface CookDialog {
    /** Today's [taken] slot already holds something: offer [other] instead. */
    data class SlotTaken(val taken: MealType, val other: MealType) : CookDialog

    /** Both of today's slots are taken: nothing can be saved off-plan. */
    data object NoFreeSlot : CookDialog

    /** The planned meal was marked cooked elsewhere. OK closes the screen. */
    data object AlreadyCooked : CookDialog

    /** The planned meal is gone. OK closes the screen. */
    data object MealNotFound : CookDialog
}

sealed interface MarkCookedEvent {
    /** Saved: close; the shell offers the undo. */
    data object Done : MarkCookedEvent

    /** The kitchen changed since the plan was made: it's been planned again; check and confirm. */
    data object Replanned : MarkCookedEvent

    /** Saving failed. */
    data object SaveFailed : MarkCookedEvent
}
