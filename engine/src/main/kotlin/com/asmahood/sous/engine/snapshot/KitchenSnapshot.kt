package com.asmahood.sous.engine.snapshot

import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeCuisine
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Everything the engine reads, as one immutable value: the input to plan
 * simulation, matching and scoring. The app builds it from the database,
 * settings and the clock; the engine never reads those itself.
 *
 * The fields are the rows as stored, in the existing domain models. The
 * helpers below join them, built lazily once per snapshot. Ids that point at
 * nothing (a line whose ingredient is missing, a dish whose recipe was deleted)
 * are skipped or give null rather than failing.
 */
data class KitchenSnapshot(
    val now: Instant,
    /** Turns [now] and [Meal.cookedAt] into local dates and times. */
    val zone: ZoneId,
    val settings: KitchenSettings,
    val ingredients: List<Ingredient>,
    val ingredientUnits: List<IngredientUnit>,
    /** Ingredient batches, leftovers and prepared items. */
    val inventory: List<InventoryItem>,
    val recipes: List<Recipe>,
    val recipeIngredients: List<RecipeIngredient>,
    val recipeCuisines: List<RecipeCuisine>,
    /** Planned and cooked meals. */
    val meals: List<Meal>,
    val mealDishes: List<MealDish>,
    val planSlots: List<PlanSlot>,
) {

    // ---- Time ----

    val today: LocalDate by lazy { now.atZone(zone).toLocalDate() }

    /** The local time of day, for "tonight" caveats against [KitchenSettings.dinnerTime]. */
    val currentTime: LocalTime by lazy { now.atZone(zone).toLocalTime() }

    /**
     * Portions for the [mealType] on [date]: the slot's own portions if it sets
     * them, else the default for the meal type.
     */
    fun portionsFor(date: LocalDate, mealType: MealType): Int =
        slotsByDateAndType[date to mealType]?.portions ?: settings.defaultPortions(mealType)

    // ---- Catalog ----

    private val ingredientsById: Map<Long, Ingredient> by lazy { ingredients.associateBy { it.id } }
    private val unitsByIngredient: Map<Long, List<IngredientUnit>> by lazy {
        ingredientUnits.groupBy { it.ingredientId }
    }

    fun ingredient(id: Long): Ingredient? = ingredientsById[id]

    /** The ingredient's own units ("clove", "cup" of flour). */
    fun unitsOf(ingredientId: Long): List<IngredientUnit> = unitsByIngredient[ingredientId].orEmpty()

    // ---- Recipes ----

    private val recipesById: Map<Long, Recipe> by lazy { recipes.associateBy { it.id } }
    private val linesByRecipe: Map<Long, List<RecipeLine>> by lazy {
        recipeIngredients
            .sortedWith(compareBy({ it.position }, { it.id }))
            .mapNotNull { line -> ingredient(line.ingredientId)?.let { RecipeLine(line, it, amountOf(line, it)) } }
            .groupBy { it.line.recipeId }
    }
    private val cuisinesByRecipe: Map<Long, Set<Long>> by lazy {
        recipeCuisines.groupBy({ it.recipeId }, { it.cuisineId }).mapValues { it.value.toSet() }
    }

    fun recipe(id: Long): Recipe? = recipesById[id]

    /** The recipe's lines in order, with amounts in base units. */
    fun linesOf(recipeId: Long): List<RecipeLine> = linesByRecipe[recipeId].orEmpty()

    fun cuisinesOf(recipeId: Long): Set<Long> = cuisinesByRecipe[recipeId].orEmpty()

    private fun amountOf(line: RecipeIngredient, ingredient: Ingredient): LineAmount {
        val amount = line.amount ?: return LineAmount.ToTaste
        return when (val result = UnitConverter.toBase(amount, line.unit, ingredient, unitsOf(ingredient.id))) {
            is ConversionResult.Converted -> LineAmount.Base(result.amount, result.baseUnit)
            is ConversionResult.NeedsConversion -> LineAmount.Unconverted(result.unit)
        }
    }

    // ---- Inventory ----

    private val batchesByIngredient: Map<Long, List<InventoryItem>> by lazy {
        inventory.filter { it.kind == InventoryKind.INGREDIENT }.groupBy { it.ingredientId!! }
    }

    /** Batches of the ingredient, exact or level, in any location. */
    fun batchesOf(ingredientId: Long): List<InventoryItem> = batchesByIngredient[ingredientId].orEmpty()

    val leftovers: List<InventoryItem> by lazy { inventory.filter { it.kind == InventoryKind.LEFTOVER } }

    /** The item's use-by status today, with the user's use-soon window. */
    fun useByStatus(item: InventoryItem): UseByStatus =
        UseByStatus.of(item.useBy, today, settings.useSoonWindowDays)

    // ---- Plan ----

    private val slotsByDateAndType: Map<Pair<LocalDate, MealType>, PlanSlot> by lazy {
        planSlots.associateBy { it.date to it.mealType }
    }
    private val cookSlotsByMeal: Map<Long, PlanSlot> by lazy {
        planSlots.filter { it.kind == SlotKind.COOK && it.mealId != null }.associateBy { it.mealId!! }
    }
    private val dishesByMeal: Map<Long, List<MealDish>> by lazy {
        mealDishes.sortedBy { it.id }.groupBy { it.mealId }
    }

    fun dishesOf(mealId: Long): List<MealDish> = dishesByMeal[mealId].orEmpty()

    /** The slot the meal is cooked in, if it's on the plan. */
    fun cookSlotOf(mealId: Long): PlanSlot? = cookSlotsByMeal[mealId]

    /** The day of the meal: its COOK slot's date, else the local date it was cooked. */
    fun mealDate(meal: Meal): LocalDate? =
        cookSlotOf(meal.id)?.date ?: meal.cookedAt?.atZone(zone)?.toLocalDate()

    /**
     * Planned meals cooked on or after [from], in cooking order: by date, then
     * lunch before dinner.
     */
    fun plannedCookMeals(from: LocalDate = today): List<PlannedMeal> =
        meals.asSequence()
            .filter { it.status == MealStatus.PLANNED }
            .mapNotNull { meal -> cookSlotOf(meal.id)?.let { PlannedMeal(meal, it, dishesOf(meal.id)) } }
            .filter { !it.slot.date.isBefore(from) }
            .sortedWith(compareBy({ it.slot.date }, { it.slot.mealType.ordinal }, { it.meal.id }))
            .toList()

    // ---- History ----

    /** Every dish of every cooked meal, newest first. */
    val cookedDishes: List<CookedDish> by lazy {
        meals.asSequence()
            .filter { it.status == MealStatus.COOKED }
            .mapNotNull { meal -> mealDate(meal)?.let { meal to it } }
            .sortedWith(compareByDescending<Pair<Meal, LocalDate>> { it.second }.thenByDescending { it.first.id })
            .flatMap { (meal, date) -> dishesOf(meal.id).map { cookedDish(it, date) } }
            .toList()
    }

    private val historyByRecipe: Map<Long, RecipeHistory> by lazy {
        cookedDishes.filter { it.recipeId != null }.groupBy { it.recipeId!! }.mapValues { (_, dishes) ->
            RecipeHistory(
                timesCooked = dishes.distinctBy { it.mealId }.size,
                lastCookedOn = dishes.first().date,
                latestRating = dishes.firstNotNullOfOrNull { it.rating },
            )
        }
    }

    /** The recipe's cook history; [RecipeHistory.NEVER_COOKED] if it has none. */
    fun historyOf(recipeId: Long): RecipeHistory = historyByRecipe[recipeId] ?: RecipeHistory.NEVER_COOKED

    private fun cookedDish(dish: MealDish, date: LocalDate): CookedDish {
        val recipe = dish.recipeId?.let { recipe(it) }
        return CookedDish(
            mealId = dish.mealId,
            recipeId = dish.recipeId,
            recipeName = dish.recipeName,
            date = date,
            role = dish.role,
            rating = dish.rating,
            cuisineIds = recipe?.let { cuisinesOf(it.id) }.orEmpty(),
            mainProtein = recipe?.mainProtein,
        )
    }
}
