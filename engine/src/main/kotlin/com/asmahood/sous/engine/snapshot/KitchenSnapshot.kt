package com.asmahood.sous.engine.snapshot

import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealSubstitution
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeCuisine
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeSuits
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.model.SlotPortions
import com.asmahood.sous.engine.model.Substitution
import com.asmahood.sous.engine.model.SubstitutionPart
import com.asmahood.sous.engine.model.baseOf
import com.asmahood.sous.engine.nutrition.RecipeNutrition
import com.asmahood.sous.engine.nutrition.RecipeNutritionCalculator
import com.asmahood.sous.engine.substitution.SubstituteChoice
import com.asmahood.sous.engine.shelflife.UseByStatus
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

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
    /** Substitutions, hidden ones included (1.1). */
    val substitutions: List<Substitution> = emptyList(),
    val substitutionParts: List<SubstitutionPart> = emptyList(),
    /** The substitution chosen for a recipe line of a planned or cooked meal (1.1). */
    val mealSubstitutions: List<MealSubstitution> = emptyList(),
    /** The proteins each rub or marinade suits (1.1). */
    val recipeSuits: List<RecipeSuits> = emptyList(),
    /** Portions overrides of empty slots (1.1); a filled slot's are on its [PlanSlot]. */
    val slotPortionOverrides: List<SlotPortions> = emptyList(),
    /** Nutrition per 100 g of the ingredients that have it (1.2). */
    val ingredientNutrition: List<IngredientNutrition> = emptyList(),
) {

    // ---- Time ----

    val today: LocalDate by lazy { now.atZone(zone).toLocalDate() }

    /** The local time of day, for "tonight" caveats against [KitchenSettings.dinnerTime]. */
    val currentTime: LocalTime by lazy { now.atZone(zone).toLocalTime() }

    private val overridesByDateAndType: Map<Pair<LocalDate, MealType>, Int> by lazy {
        slotPortionOverrides.associate { (it.date to it.mealType) to it.portions }
    }

    /**
     * Portions for the [mealType] on [date]: a filled slot's own portions if it
     * sets them, else an empty slot's override, else the default for the meal
     * type.
     */
    fun portionsFor(date: LocalDate, mealType: MealType): Int {
        val slot = slotsByDateAndType[date to mealType]
        return slot?.portions
            ?: (if (slot == null) overridesByDateAndType[date to mealType] else null)
            ?: settings.defaultPortions(mealType)
    }

    // ---- Catalog ----

    private val ingredientsById: Map<Long, Ingredient> by lazy { ingredients.associateBy { it.id } }
    private val unitsByIngredient: Map<Long, List<IngredientUnit>> by lazy {
        ingredientUnits.groupBy { it.ingredientId }
    }

    fun ingredient(id: Long): Ingredient? = ingredientsById[id]

    /** The ingredient's own units ("clove", "cup" of flour). */
    fun unitsOf(ingredientId: Long): List<IngredientUnit> = unitsByIngredient[ingredientId].orEmpty()

    // ---- Substitutions ----

    private val partsBySubstitution: Map<Long, List<SubstitutionPart>> by lazy {
        substitutionParts.sortedBy { it.id }.groupBy { it.substitutionId }
    }

    /** Every visible substitution's forward option (one-offs included); see [substitutesFor]. */
    private val forwardOptions: List<SubstituteOption> by lazy {
        val visible = substitutions.filter { !it.hidden && ingredient(it.ingredientId) != null }.sortedBy { it.id }
        visible.mapNotNull { substitution ->
            val parts = partsBySubstitution[substitution.id].orEmpty()
            if (parts.isEmpty() || parts.any { ingredient(it.ingredientId) == null }) return@mapNotNull null
            SubstituteOption(
                substitution = substitution,
                forIngredientId = substitution.ingredientId,
                amount = substitution.originalAmount,
                unit = substitution.originalUnit,
                parts = parts,
                reversed = false,
            )
        }.filter { option -> option.parts.none { it.ingredientId == option.forIngredientId } }
    }

    private val substitutesByIngredient: Map<Long, List<SubstituteOption>> by lazy {
        val forward = forwardOptions.filter { !it.substitution.oneOff }
        val reversed = forward.filter { it.substitution.twoWay && it.parts.size == 1 }.map { option ->
            val part = option.parts.single()
            val substitution = option.substitution
            SubstituteOption(
                substitution = substitution,
                forIngredientId = part.ingredientId,
                amount = part.amount,
                unit = part.unit,
                parts = listOf(
                    SubstitutionPart(
                        id = part.id,
                        substitutionId = substitution.id,
                        ingredientId = substitution.ingredientId,
                        amount = substitution.originalAmount,
                        unit = substitution.originalUnit,
                    ),
                ),
                reversed = true,
            )
        }
        (forward + reversed)
            .filter { option -> option.parts.none { it.ingredientId == option.forIngredientId } }
            .groupBy { it.forIngredientId }
            .mapValues { (_, options) -> options.sortedWith(compareBy({ it.substitution.id }, { it.reversed })) }
    }

    private val oneOffsByIngredient: Map<Long, List<SubstituteOption>> by lazy {
        forwardOptions.filter { it.substitution.oneOff }.groupBy { it.forIngredientId }
    }

    private val substitutionsById: Map<Long, Substitution> by lazy { substitutions.associateBy { it.id } }

    private val substitutionsByMeal: Map<Long, Map<Long, Long?>> by lazy {
        mealSubstitutions
            .filter { row -> row.substitutionId == null || substitutionsById[row.substitutionId]?.hidden == false }
            .groupBy { it.mealId }
            .mapValues { (_, rows) -> rows.associate { it.recipeIngredientId to it.substitutionId } }
    }

    /**
     * The ways to replace the ingredient, by substitution id: its own visible substitutions, and
     * the reverse of every visible two-way, single-part substitution whose part it is. Hidden
     * substitutions, one-offs, ones without parts and ones naming an unknown ingredient are left out.
     */
    fun substitutesFor(ingredientId: Long): List<SubstituteOption> = substitutesByIngredient[ingredientId].orEmpty()

    /**
     * One-off substitution [substitutionId] as a way to replace [ingredientId] (#50 AC3): used only
     * where it was picked. Null if it isn't a visible one-off for that ingredient.
     */
    fun oneOffFor(ingredientId: Long, substitutionId: Long): SubstituteOption? =
        oneOffsByIngredient[ingredientId]?.firstOrNull { it.substitution.id == substitutionId }

    /**
     * The meal's saved substitution choice per recipe line (recipe ingredient id): a substitution
     * id, or null for "use the original". Picks of a hidden or unknown substitution are left out,
     * so those lines fall back to the in-stock default; a cooked meal's are what it used.
     */
    fun substitutionsOf(mealId: Long): Map<Long, Long?> = substitutionsByMeal[mealId].orEmpty()

    /** The meal's saved choice for recipe line [recipeIngredientId], as [substitutionsOf] has it. */
    fun substituteChoiceOf(mealId: Long, recipeIngredientId: Long): SubstituteChoice {
        val choices = substitutionsOf(mealId)
        if (recipeIngredientId !in choices) return SubstituteChoice.Auto
        return choices[recipeIngredientId]?.let { SubstituteChoice.Pick(it) } ?: SubstituteChoice.Original
    }

    // ---- Recipes ----

    private val recipesById: Map<Long, Recipe> by lazy { recipes.associateBy { it.id } }
    private val linesByRecipe: Map<Long, List<RecipeLine>> by lazy {
        recipeIngredients
            .sortedWith(compareBy({ it.position }, { it.id }))
            .mapNotNull { line -> ingredient(line.ingredientId)?.let { RecipeLine.of(line, it, unitsOf(it.id)) } }
            .groupBy { it.line.recipeId }
    }
    private val cuisinesByRecipe: Map<Long, Set<Long>> by lazy {
        recipeCuisines.groupBy({ it.recipeId }, { it.cuisineId }).mapValues { it.value.toSet() }
    }

    fun recipe(id: Long): Recipe? = recipesById[id]

    /** The recipe's lines in order, with amounts in base units. */
    fun linesOf(recipeId: Long): List<RecipeLine> = linesByRecipe[recipeId].orEmpty()

    fun cuisinesOf(recipeId: Long): Set<Long> = cuisinesByRecipe[recipeId].orEmpty()

    private val suitsByRecipe: Map<Long, Set<Protein>> by lazy {
        recipeSuits.groupBy({ it.recipeId }, { it.protein }).mapValues { it.value.toSet() }
    }

    /** The proteins the rub or marinade suits; empty if it sets none. */
    fun suitsOf(recipeId: Long): Set<Protein> = suitsByRecipe[recipeId].orEmpty()

    // ---- Nutrition ----

    private val nutritionByIngredient: Map<Long, IngredientNutrition> by lazy {
        ingredientNutrition.associateBy { it.ingredientId }
    }

    /** Every recipe's own nutrition, worked out once per snapshot on first use. */
    private val nutritionByRecipe: Map<Long, RecipeNutrition> by lazy {
        recipes.associate { recipe ->
            recipe.id to RecipeNutritionCalculator.calculate(
                recipe = recipe,
                lines = linesOf(recipe.id),
                nutritionOf = nutritionByIngredient::get,
                unitsOf = ::unitsOf,
                proteinThresholdGrams = settings.nutrition.proteinThresholdGrams,
            )
        }
    }

    /** Recipe and rub or marinade pairs already combined by [nutritionOf]; safe for concurrent readers. */
    private val pairedNutrition = ConcurrentHashMap<Pair<Long, Long>, RecipeNutrition>()

    /**
     * The recipe's nutrition per serving, with the snapshot's protein threshold, or null if the
     * recipe is unknown. With [seasoningId], the rub or marinade's nutrition is added to it; an
     * unknown seasoning is skipped, giving the recipe's own. Cached per snapshot.
     */
    fun nutritionOf(recipeId: Long, seasoningId: Long? = null): RecipeNutrition? {
        val base = nutritionByRecipe[recipeId] ?: return null
        val seasoning = seasoningId?.let { nutritionByRecipe[it] } ?: return base
        return pairedNutrition.computeIfAbsent(recipeId to seasoningId) { base + seasoning }
    }

    // ---- Inventory ----

    private val batchesByIngredient: Map<Long, List<InventoryItem>> by lazy {
        inventory.filter { it.kind == InventoryKind.INGREDIENT && counts(it) }.groupBy { it.ingredientId!! }
    }

    /**
     * False for a batch of an [Ingredient.alwaysOnHand] ingredient: it's still in the kitchen,
     * but nothing counts it (stock, reservations, use soon, the digest).
     */
    fun counts(item: InventoryItem): Boolean =
        item.kind != InventoryKind.INGREDIENT || ingredient(item.ingredientId!!)?.alwaysOnHand != true

    /** Batches of the ingredient, exact or level, in any location; none for an always-on-hand one. */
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

    private val cooksByRecipe: Map<Long, List<RecipeCook>> by lazy {
        val mealsById = meals.associateBy { it.id }
        cookedDishes.filter { it.recipeId != null }
            .groupBy { it.recipeId!! }
            .mapValues { (_, dishes) ->
                dishes.distinctBy { it.mealId }.map { dish ->
                    val meal = mealsById.getValue(dish.mealId)
                    val others = dishesOf(meal.id)
                    val own = others.first { it.recipeId == dish.recipeId }
                    RecipeCook(
                        mealId = meal.id,
                        date = dish.date,
                        mealType = cookSlotOf(meal.id)?.mealType,
                        portions = meal.portions,
                        rating = own.rating,
                        pairedWith = others.filter { it.recipeId != dish.recipeId }.map { it.recipeName },
                        substitutions = cookSubstitutionsOf(meal.id).filter { it.recipeId == dish.recipeId },
                    )
                }
            }
    }

    /**
     * Each cook of the recipe, newest first (by day, then latest meal first): one per cooked meal,
     * even if the recipe is more than one of its dishes. Empty if it was never cooked.
     */
    fun cooksOf(recipeId: Long): List<RecipeCook> = cooksByRecipe[recipeId].orEmpty()

    /**
     * Every cooked meal with a date, newest first (by day, then latest meal first, as
     * [cookedDishes]), with its dishes: the main, then sides, then seasonings, each in dish order.
     */
    val cookSessions: List<CookSession> by lazy {
        meals.asSequence()
            .filter { it.status == MealStatus.COOKED }
            .mapNotNull { meal -> mealDate(meal)?.let { meal to it } }
            .sortedWith(compareByDescending<Pair<Meal, LocalDate>> { it.second }.thenByDescending { it.first.id })
            .map { (meal, date) ->
                CookSession(
                    mealId = meal.id,
                    date = date,
                    cookedAt = meal.cookedAt,
                    mealType = cookSlotOf(meal.id)?.mealType,
                    portions = meal.portions,
                    dishes = dishesOf(meal.id).sortedBy { it.role.ordinal },
                    substitutions = cookSubstitutionsOf(meal.id),
                )
            }
            .toList()
    }

    private val pairingsByBase: Map<Long, List<BasePairing>> by lazy {
        cookSessions.flatMap { session ->
            val seasonings = session.dishes.filter { it.role == DishRole.SEASONING }
            session.dishes
                .filter { it.role == DishRole.MAIN || it.role == DishRole.SIDE }
                .filter { it.recipeId != null }
                .distinctBy { it.recipeId }
                .map { base ->
                    val seasoning = seasonings.firstOrNull { baseOf(it, session.dishes)?.id == base.id }
                    base.recipeId!! to BasePairing(
                        mealId = session.mealId,
                        date = session.date,
                        seasoningId = seasoning?.recipeId,
                        rating = seasoning?.rating,
                    )
                }
        }.groupBy({ it.first }, { it.second })
    }

    /** The dish of its meal that seasoning dish [dish] goes with ([baseOf]); null if the meal has no main or side. */
    fun baseOf(dish: MealDish): MealDish? = baseOf(dish, dishesOf(dish.mealId))

    /**
     * Each cook of base [baseId] as a meal's main or side, newest first (as [cookSessions]), with
     * the rub, marinade, glaze or dressing it was paired with: the meal's first SEASONING dish, by
     * dish id, that goes with it ([baseOf]). Empty if the base was never cooked.
     */
    fun pairingsOf(baseId: Long): List<BasePairing> = pairingsByBase[baseId].orEmpty()

    private val seasoningUsesByBase: Map<Long, List<SeasoningUse>> by lazy {
        val dated = meals.map { meal -> meal to mealDate(meal) }
            .sortedWith(
                compareBy<Pair<Meal, LocalDate?>> { it.second == null }
                    .thenByDescending { it.second }
                    .thenByDescending { it.first.id },
            )
        dated.flatMap { (meal, date) ->
            val dishes = dishesOf(meal.id)
            dishes.filter { it.role == DishRole.SEASONING && it.recipeId != null }
                .filter { recipe(it.recipeId!!)?.libraryStatus != LibraryStatus.DISCARDED }
                .mapNotNull { dish ->
                    val baseId = baseOf(dish, dishes)?.recipeId ?: return@mapNotNull null
                    baseId to SeasoningUse(dish.recipeId!!, meal.id, date, dish.rating)
                }
        }.groupBy({ it.first }, { it.second })
            .mapValues { (_, uses) -> uses.distinctBy { it.seasoningId } }
    }

    /**
     * Each seasoning used with base [baseId] (#387): one per rub, marinade, glaze, dressing or
     * sauce, at its latest use, newest first. Cooked and planned meals both count; a meal's date
     * is its cook slot's, else the day it was cooked, and meals with neither come last (by meal id,
     * newest first, as are ties). A discarded trial is left out; a seasoning since deleted too.
     */
    fun seasoningsUsedWith(baseId: Long): List<SeasoningUse> = seasoningUsesByBase[baseId].orEmpty()

    /** One cooked meal of a seasoning with its [base] dish, for [pairingsWith]. */
    private data class SeasoningCook(val seasoningId: Long, val base: MealDish, val date: LocalDate, val rating: Rating?)

    private val pairingsBySeasoning: Map<Long, List<SeasoningPairing>> by lazy {
        cookSessions.flatMap { session ->
            session.dishes.filter { it.role == DishRole.SEASONING && it.recipeId != null }
                .mapNotNull { dish -> baseOf(dish, session.dishes)?.let { SeasoningCook(dish.recipeId!!, it, session.date, dish.rating) } }
                .distinctBy { it.seasoningId to it.base.id }
        }.groupBy { it.seasoningId }.mapValues { (_, cooks) ->
            // Newest first, as cookSessions. A deleted base is told apart by the name it was cooked under.
            cooks.groupBy { it.base.recipeId?.toString() ?: "deleted:${it.base.recipeName}" }.values.map { pair ->
                SeasoningPairing(
                    baseId = pair.first().base.recipeId,
                    baseName = pair.first().base.recipeName,
                    timesPaired = pair.distinctBy { it.date to it.base.mealId }.size,
                    lastPairedOn = pair.first().date,
                    latestRating = pair.firstNotNullOfOrNull { it.rating },
                )
            }
        }
    }

    /**
     * The bases rub, marinade, glaze or dressing [seasoningId] was cooked with (#242), most
     * recently paired first: per cooked meal with it as a SEASONING dish, the dish it goes with
     * ([baseOf]). Each base once, with how often, when last and its latest pairing rating. Empty
     * if never cooked.
     */
    fun pairingsWith(seasoningId: Long): List<SeasoningPairing> = pairingsBySeasoning[seasoningId].orEmpty()

    /**
     * Each cooked meal's substitutions, by dish (main, then sides, then seasonings, each in dish
     * order) then line position. Left out: rows of a deleted substitution, of unknown ingredients,
     * or that no longer replace their line's ingredient (the recipe was edited since).
     */
    private val cookSubstitutionsByMeal: Map<Long, List<CookSubstitution>> by lazy {
        mealSubstitutions.filter { it.substitutionId != null }
            .groupBy { it.mealId }
            .mapValues { (mealId, rows) ->
                val used = rows.associate { it.recipeIngredientId to it.substitutionId!! }
                dishesOf(mealId).sortedBy { it.role.ordinal }.mapNotNull { it.recipeId }.distinct()
                    .flatMap { recipeId ->
                        linesOf(recipeId).mapNotNull { line ->
                            used[line.line.id]?.let { cookSubstitution(recipeId, line, it) }
                        }
                    }
            }
    }

    private fun cookSubstitution(recipeId: Long, line: RecipeLine, substitutionId: Long): CookSubstitution? {
        val substitution = substitutionsById[substitutionId] ?: return null
        val parts = partsBySubstitution[substitutionId].orEmpty()
        val replacing = line.ingredient.id
        val substituteIds = when {
            substitution.ingredientId == replacing -> parts.map { it.ingredientId }
            substitution.twoWay && parts.singleOrNull()?.ingredientId == replacing -> listOf(substitution.ingredientId)
            else -> return null
        }
        if (substituteIds.isEmpty()) return null
        val substitutes = substituteIds.map { ingredient(it)?.name ?: return null }
        return CookSubstitution(recipeId, line.line.id, line.ingredient.name, substitutes)
    }

    private fun cookSubstitutionsOf(mealId: Long): List<CookSubstitution> = cookSubstitutionsByMeal[mealId].orEmpty()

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
