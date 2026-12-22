package com.asmahood.sous.data.kitchen

import com.asmahood.sous.data.db.dao.KitchenRows
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.grocery.BuyOriginal
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.RecipeTypes
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.pairing.SeasoningPicker
import com.asmahood.sous.engine.plan.PlanSimulator
import com.asmahood.sous.engine.scaling.RecipeScaler
import com.asmahood.sous.engine.score.Scorer
import com.asmahood.sous.engine.snapshot.KitchenSettings
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import com.asmahood.sous.engine.snapshot.NutritionPreferences
import java.time.Instant
import java.time.ZoneId

/** Builds the snapshot from database rows and runs the engine over it. Pure: no I/O, no clock. */
internal object KitchenEngine {

    /** Recipe types suggested for a meal; rubs and marinades are only matched. */
    val SUGGESTED_TYPES = RecipeTypes.PLANNABLE

    fun snapshot(rows: KitchenRows, settings: Settings, now: Instant, zone: ZoneId) = KitchenSnapshot(
        now = now,
        zone = zone,
        settings = settings.toKitchenSettings(),
        ingredients = rows.ingredients.map { it.toModel() },
        ingredientUnits = rows.ingredientUnits.map { it.toModel() },
        inventory = rows.inventory.map { it.toModel() },
        recipes = rows.recipes.map { it.toModel() },
        recipeIngredients = rows.recipeIngredients.map { it.toModel() },
        recipeCuisines = rows.recipeCuisines.map { it.toModel() },
        recipeSuits = rows.recipeSuits.map { it.toModel() },
        meals = rows.meals.map { it.toModel() },
        mealDishes = rows.mealDishes.map { it.toModel() },
        planSlots = rows.planSlots.map { it.toModel() },
        substitutions = rows.substitutions.map { it.toModel() },
        substitutionParts = rows.substitutionParts.map { it.toModel() },
        mealSubstitutions = rows.mealSubstitutions.map { it.toModel() },
        slotPortionOverrides = rows.slotPortions.map { it.toModel() },
        ingredientNutrition = rows.ingredientNutrition.map { it.toModel() },
    )

    /** The "buy the original instead" choices in [rows], for [run]. */
    fun buyOriginal(rows: KitchenRows): Set<BuyOriginal> = rows.buyOriginal.map { it.toModel() }.toSet()

    /**
     * Simulates the plan, matches every recipe at today's dinner portions (a snack or dessert at its
     * own servings, one batch, as it is made: #368) and
     * scores the mains and sides for today's dinner. A rubbed or marinated recipe is matched with
     * the rub or marinade [SeasoningPicker.defaultPick] pre-selects (#29 AC6, #38 AC1), or alone
     * when none is offered. A planned meal's need in [buyOriginal] is never covered by a substitute.
     */
    fun run(snapshot: KitchenSnapshot, buyOriginal: Set<BuyOriginal> = emptySet()): KitchenState {
        val simulation = PlanSimulator.simulate(snapshot, buyOriginal)
        val mealType = KitchenState.SUGGESTION_MEAL_TYPE
        val portions = snapshot.portionsFor(snapshot.today, mealType)
        val matches = snapshot.recipes.associate { recipe ->
            if (RecipeTypes.isOffPlan(recipe.type)) {
                return@associate recipe.id to Matcher.match(
                    snapshot,
                    simulation,
                    RecipeScaler.scale(recipe, snapshot.linesOf(recipe.id), recipe.servings),
                )
            }
            val paired = if (recipe.seasoning == Seasoning.NONE) {
                null
            } else {
                SeasoningPicker.defaultPick(snapshot, simulation, recipe.id, portions)?.match
            }
            recipe.id to (
                paired ?: Matcher.match(snapshot, simulation, RecipeScaler.scale(recipe, snapshot.linesOf(recipe.id), portions))
                )
        }
        val suggested = snapshot.recipes.filter { it.type in SUGGESTED_TYPES }.map { matches.getValue(it.id) }
        return KitchenState(
            snapshot = snapshot,
            simulation = simulation,
            portions = portions,
            suggestions = Scorer.scoreAll(suggested, snapshot, simulation, snapshot.today, mealType),
            matches = matches,
            buyOriginal = buyOriginal,
        )
    }
}

/** The settings the engine reads. */
internal fun Settings.toKitchenSettings() = KitchenSettings(
    dinnerPortions = dinnerPortions,
    lunchPortions = lunchPortions,
    dinnerTime = dinnerTime,
    useSoonWindowDays = useSoonWindowDays,
    maxLeftoverDays = maxLeftoverDays,
    maxCookMinutesWeeknight = maxCookMinutesWeeknight,
    maxCookMinutesWeekend = maxCookMinutesWeekend,
    weekendDays = weekendDays,
    nutrition = NutritionPreferences(
        favour = favourNutrients,
        goEasy = goEasyNutrients,
        // Clamped so a bad stored or imported value can't make the kitchen state throw.
        proteinThresholdGrams = proteinThresholdGrams.coerceAtLeast(1),
    ),
)
