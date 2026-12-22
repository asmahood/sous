package com.asmahood.sous.engine.match

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.scaling.ScaledLine
import com.asmahood.sous.engine.scaling.ScaledRecipe
import com.asmahood.sous.engine.snapshot.SubstituteOption
import java.time.LocalDate

/*
 * The result of [Matcher.match]. Amounts are in the ingredient's base unit;
 * the UI formats them.
 */

/** How a recipe stands against what's in stock (#8 AC2, #29). */
enum class Bucket {
    /** Nothing missing. */
    READY,

    /** 1 to [Matcher.ALMOST_MAX_MISSING] ingredients missing. */
    ALMOST,

    /** More than [Matcher.ALMOST_MAX_MISSING] ingredients missing. */
    NEEDS_SHOPPING,
}

/** Why a line is only checked for presence. */
enum class PresenceCheck {
    /** The line has no amount. */
    TO_TASTE,

    /** The line's unit has no known factor to the ingredient's base unit. */
    UNCONVERTED,
}

/** One line's stock status (#8 AC1, #30). */
sealed interface LineStatus {

    /** True if the line makes the recipe miss an ingredient (unless it's optional). */
    val countsAsMissing: Boolean

    /** Enough unreserved stock: [have] covers [needed]. */
    data class InStock(val have: Double, val needed: Double, val baseUnit: BaseUnit) : LineStatus {
        override val countsAsMissing: Boolean get() = false
    }

    /**
     * Not quite enough, but [have] is within [Matcher.SLIGHTLY_SHORT_FRACTION]
     * of [needed]: close enough to cook, so it isn't missing.
     */
    data class SlightlyShort(val have: Double, val needed: Double, val baseUnit: BaseUnit) : LineStatus {
        override val countsAsMissing: Boolean get() = false
    }

    /** Some stock, but well short: "have 300 g of 800 g". Counts as missing. */
    data class Short(val have: Double, val needed: Double, val baseUnit: BaseUnit) : LineStatus {
        override val countsAsMissing: Boolean get() = true
    }

    /** No unreserved stock at all. */
    data object Missing : LineStatus {
        override val countsAsMissing: Boolean get() = true
    }

    /** A level-tracked staple at [level]; present unless [Level.OUT]. */
    data class Staple(val level: Level) : LineStatus {
        override val countsAsMissing: Boolean get() = level == Level.OUT
    }

    /** An [com.asmahood.sous.engine.model.Ingredient.alwaysOnHand] ingredient (water): always available, takes no stock. */
    data object AlwaysOnHand : LineStatus {
        override val countsAsMissing: Boolean get() = false
    }

    /** Some stock of the ingredient; the amount isn't checked ([reason]). */
    data class Present(val reason: PresenceCheck) : LineStatus {
        override val countsAsMissing: Boolean get() = false
    }

    /**
     * A line of the rub or marinade, covered by its made-ahead batch [item] at [level] (#14 AC6):
     * the ingredient itself isn't checked and takes no stock.
     */
    data class MadeAhead(val item: InventoryItem, val level: Level) : LineStatus {
        override val countsAsMissing: Boolean get() = false
    }

    /**
     * The line's ingredient is missing or short, but an in-stock substitute covers the whole line
     * (#30 AC1-AC4): "use onion instead of shallot". [option] is the substitution used, [parts]
     * what it takes at the line's amount, [note] the substitution's note. [alternatives] are the
     * other substitutes in stock, best first, to switch to. [original] is how the line would stand
     * without a substitute: [Missing], [Short] or an OUT [Staple].
     */
    data class Substitute(
        val option: SubstituteOption,
        val parts: List<SubstitutePart>,
        val note: String?,
        val alternatives: List<SubstituteOption>,
        val original: LineStatus,
    ) : LineStatus {
        override val countsAsMissing: Boolean get() = false
    }
}

/**
 * One ingredient of a substitute at a line's amount. For an exact-tracked part, [amount] is in
 * [baseUnit] (null when the line has no amount: then only its presence is checked); a
 * level-tracked part has its [level] instead. [writtenAmount] is the same amount in the
 * substitution's own [unit] ("1 cup"), null when the line has no amount. [needsThaw] when some of
 * it is only in the freezer.
 */
data class SubstitutePart(
    val ingredient: Ingredient,
    val amount: Double?,
    val baseUnit: BaseUnit?,
    val writtenAmount: Double?,
    val unit: String,
    val level: Level?,
    val needsThaw: Boolean,
) {
    /** True for a part that takes exact stock: not a staple, nor an always-on-hand ingredient. */
    val tracked: Boolean get() = level == null && !ingredient.alwaysOnHand
}

/** [amount] of the line's ingredient is set aside for planned meal [mealId] on [date] ("300 g reserved for Thu"). */
data class LineReservation(
    val mealId: Long,
    val date: LocalDate,
    val mealType: MealType,
    val amount: Double,
)

/** Which dish of a [RecipeMatch] a line belongs to. */
enum class MatchedDish {
    /** The main or side matched. */
    BASE,

    /** A rub, marinade, glaze or dressing chosen for a dish (#14 AC5, #364); see [LineMatch.seasoningId]. */
    SEASONING,
}

/** One scaled recipe line and how it stands. */
data class LineMatch(
    val line: ScaledLine,
    val status: LineStatus,
    /** Optional lines get a status but never count as missing. */
    val optional: Boolean,
    /** True when some of what the line uses (its substitute's parts, if substituted) is only in the freezer. */
    val needsThaw: Boolean,
    /** The ingredient's reservations for planned meals, in cooking order. */
    val reserved: List<LineReservation>,
    /** The dish the line comes from. */
    val dish: MatchedDish = MatchedDish.BASE,
    /** For a [MatchedDish.SEASONING] line, the recipe id of the seasoning it comes from; else null. */
    val seasoningId: Long? = null,
) {
    val ingredient: Ingredient get() = line.source.ingredient

    val countsAsMissing: Boolean get() = !optional && status.countsAsMissing
}

/** Something that stands in the way of cooking the recipe tonight (#29 AC5). */
sealed interface TonightCaveat {

    /**
     * [ingredients] are needed from the freezer and have to be thawed first, and so does
     * [madeAhead], the rub or marinade's made-ahead batch, when the only one is frozen (#253).
     * [madeAheads] is every such frozen batch when the meal has more than one seasoning (#364),
     * [madeAhead] first.
     */
    data class Thaw(
        val ingredients: List<Ingredient>,
        val madeAhead: InventoryItem? = null,
        val madeAheads: List<InventoryItem> = listOfNotNull(madeAhead),
    ) : TonightCaveat

    /** The marinade needs [marinateMinHours], but only [hoursUntilDinner] are left. */
    data class MarinadeWontFit(val marinateMinHours: Double, val hoursUntilDinner: Double) : TonightCaveat
}

/**
 * A recipe at some portions, with the rub, marinade, glaze or dressing chosen for it if any (and,
 * for a whole meal, each side's), matched against what's available now.
 */
data class RecipeMatch(
    /** The base: the main or side matched. */
    val recipe: ScaledRecipe,
    /** The base's lines in recipe order, then each of [seasonings]' in order. */
    val lines: List<LineMatch>,
    /** The distinct ingredients that count as missing, in line order. */
    val missing: List<Ingredient>,
    val bucket: Bucket,
    val caveats: List<TonightCaveat>,
    /** The base's rub, marinade, glaze or dressing at the base's portions; null without one. */
    val seasoning: ScaledRecipe? = null,
    /** The [seasoning]'s made-ahead batch standing in for its lines ([LineStatus.MadeAhead]); null if none. */
    val madeAhead: InventoryItem? = null,
    /**
     * Every seasoning matched, [seasoning] first, then those of a meal's sides (#364), each at the
     * base's portions.
     */
    val seasonings: List<ScaledRecipe> = listOfNotNull(seasoning),
    /** The made-ahead batch standing in for each of [seasonings] that has one, by seasoning recipe id. */
    val madeAheads: Map<Long, InventoryItem> =
        if (seasoning != null && madeAhead != null) mapOf(seasoning.recipe.id to madeAhead) else emptyMap(),
) {
    val missingCount: Int get() = missing.size
}
