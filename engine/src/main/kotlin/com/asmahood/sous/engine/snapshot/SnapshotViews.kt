package com.asmahood.sous.engine.snapshot

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.Substitution
import com.asmahood.sous.engine.model.SubstitutionPart
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter
import java.time.Instant
import java.time.LocalDate

/*
 * Read-only views a [KitchenSnapshot] derives from its raw rows, so the
 * simulator, matcher and scorer don't each re-join them.
 */

/** How much of its ingredient a recipe line needs, at the recipe's own servings. */
sealed interface LineAmount {

    /** No amount: "to taste". Never short: only checked for presence. */
    data object ToTaste : LineAmount

    /** [amount] in the ingredient's [baseUnit]. */
    data class Base(val amount: Double, val baseUnit: BaseUnit) : LineAmount

    /**
     * The amount is written in [unit] (normalised; null for a plain count),
     * which has no known factor to the ingredient's base unit.
     */
    data class Unconverted(val unit: String?) : LineAmount
}

/** A recipe line joined with its catalog ingredient and its amount in base units. */
data class RecipeLine(
    val line: RecipeIngredient,
    val ingredient: Ingredient,
    val amount: LineAmount,
) {
    val optional: Boolean get() = line.optional

    companion object {
        /**
         * Joins [line] with its [ingredient], converting its amount with the
         * ingredient's own [units].
         */
        fun of(line: RecipeIngredient, ingredient: Ingredient, units: List<IngredientUnit>): RecipeLine {
            require(line.ingredientId == ingredient.id) { "line ${line.id} is not for ingredient ${ingredient.id}" }
            return RecipeLine(line, ingredient, amountOf(line, ingredient, units))
        }

        private fun amountOf(line: RecipeIngredient, ingredient: Ingredient, units: List<IngredientUnit>): LineAmount {
            val amount = line.amount ?: return LineAmount.ToTaste
            return when (val result = UnitConverter.toBase(amount, line.unit, ingredient, units)) {
                is ConversionResult.Converted -> LineAmount.Base(result.amount, result.baseUnit)
                is ConversionResult.NeedsConversion -> LineAmount.Unconverted(result.unit)
            }
        }
    }
}

/**
 * One way to replace ingredient [forIngredientId]: [amount] [unit] of it can be replaced by
 * [parts]. For a two-way [substitution] used in reverse ([reversed]), [forIngredientId] is the
 * substitution's one part and the one part is the substitution's own ingredient.
 */
data class SubstituteOption(
    val substitution: Substitution,
    val forIngredientId: Long,
    val amount: Double,
    val unit: String,
    val parts: List<SubstitutionPart>,
    val reversed: Boolean,
)

/** A planned meal with its COOK slot and its dishes. */
data class PlannedMeal(
    val meal: Meal,
    val slot: PlanSlot,
    val dishes: List<MealDish>,
)

/**
 * One dish of a cooked meal, for history. [cuisineIds] and [mainProtein] come
 * from the recipe while it still exists; they are empty and null once it's deleted.
 */
data class CookedDish(
    val mealId: Long,
    val recipeId: Long?,
    val recipeName: String,
    val date: LocalDate,
    val role: DishRole,
    val rating: Rating?,
    val cuisineIds: Set<Long>,
    val mainProtein: Protein?,
)

/**
 * One cook of a recipe: the cooked meal [mealId] on [date], in its [mealType] slot (null when the
 * meal has no cook slot), for [portions], with the recipe's [rating] and the names of the meal's
 * other dishes it was [pairedWith], in dish order, and the [substitutions] its lines used, in line order.
 */
data class RecipeCook(
    val mealId: Long,
    val date: LocalDate,
    val mealType: MealType?,
    val portions: Int,
    val rating: Rating?,
    val pairedWith: List<String>,
    val substitutions: List<CookSubstitution> = emptyList(),
)

/**
 * One cooked meal, for the History screen: [mealId] cooked on [date] in its [mealType] slot (null
 * when it has no cook slot) for [portions], with its [dishes], main first, then sides, then
 * seasonings, each in dish order. Dishes keep the name they were cooked under. [cookedAt] is when
 * it was marked cooked (null only for a meal that never recorded it). [substitutions] are those its
 * dishes used, in the order of [dishes], then line order.
 */
data class CookSession(
    val mealId: Long,
    val date: LocalDate,
    val cookedAt: Instant?,
    val mealType: MealType?,
    val portions: Int,
    val dishes: List<MealDish>,
    val substitutions: List<CookSubstitution> = emptyList(),
)

/**
 * A substitution a cook used (#46 AC1): recipe [recipeId]'s line [recipeIngredientId], whose
 * ingredient [original] was replaced by [substitutes] ("Used onion for shallot", "Used milk + lemon
 * juice for buttermilk"). Names are the ingredients' current names.
 */
data class CookSubstitution(
    val recipeId: Long,
    val recipeIngredientId: Long,
    val original: String,
    val substitutes: List<String>,
)

/**
 * One cook of a base as a meal's main or side: meal [mealId] on [date], paired with rub, marinade,
 * glaze or dressing [seasoningId] (null when it had none, or that recipe was since deleted), whose
 * SEASONING dish was rated [rating] (the pairing rating; null if not rated).
 */
data class BasePairing(
    val mealId: Long,
    val date: LocalDate,
    val seasoningId: Long?,
    val rating: Rating?,
)

/**
 * The latest use of seasoning [seasoningId] with a base (#387): its SEASONING dish in meal
 * [mealId], cooked or planned, on [date] (null for a planned meal with no cook slot), rated
 * [rating] (the pairing rating; null if not rated).
 */
data class SeasoningUse(
    val seasoningId: Long,
    val mealId: Long,
    val date: LocalDate?,
    val rating: Rating?,
)

/**
 * The base a rub, marinade, glaze or dressing was paired with, for its history (#242): [baseName]
 * (the dish it went with, by the name it was last cooked under), recipe [baseId] (null once deleted),
 * [timesPaired] cooked meals together, the last on [lastPairedOn], and the pairing rating of the
 * newest rated one, [latestRating] (null if never rated).
 */
data class SeasoningPairing(
    val baseId: Long?,
    val baseName: String,
    val timesPaired: Int,
    val lastPairedOn: LocalDate,
    val latestRating: Rating?,
)

/** A recipe's cook history. */
data class RecipeHistory(
    val timesCooked: Int,
    val lastCookedOn: LocalDate?,
    /** Rating of the most recent rated cook; null if never rated. */
    val latestRating: Rating?,
) {
    val neverCooked: Boolean get() = timesCooked == 0

    companion object {
        val NEVER_COOKED = RecipeHistory(timesCooked = 0, lastCookedOn = null, latestRating = null)
    }
}
