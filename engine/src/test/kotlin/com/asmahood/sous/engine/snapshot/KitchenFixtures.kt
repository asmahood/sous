package com.asmahood.sous.engine.snapshot

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.IngredientNutrition
import com.asmahood.sous.engine.model.IngredientUnit
import com.asmahood.sous.engine.model.InventoryItem
import com.asmahood.sous.engine.model.InventoryKind
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Meal
import com.asmahood.sous.engine.model.MealDish
import com.asmahood.sous.engine.model.MealSubstitution
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.PlanSlot
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeCuisine
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeSuits
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.SlotKind
import com.asmahood.sous.engine.model.Substitution
import com.asmahood.sous.engine.model.SubstitutionPart
import com.asmahood.sous.engine.model.SubstitutionSource
import com.asmahood.sous.engine.model.TrackingMode
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/*
 * Test fixtures for engine tests: build a [KitchenSnapshot] with a small DSL.
 *
 *     val k = kitchen {
 *         val beef = ingredient("Ground beef")
 *         stock(beef, 500.0, useBy = today.plusDays(1))
 *         val chili = recipe("Chili", protein = Protein.BEEF) { line(beef, 1.0, "lb") }
 *         cooked(chili, on = today.minusDays(3), rating = Rating.UP, leftovers = 2)
 *         planned(chili, on = today.plusDays(1))
 *     }
 *
 * Ids are assigned from 1 per table, in creation order. Dates are local to
 * [FIXTURE_ZONE] (UTC), so instants and dates line up.
 */

/** A Monday. */
val FIXTURE_TODAY: LocalDate = LocalDate.of(2026, 12, 7)

/** Late afternoon, before the default 18:00 dinner. */
val FIXTURE_TIME: LocalTime = LocalTime.of(16, 0)

val FIXTURE_ZONE: ZoneId = ZoneOffset.UTC

/** The app's default settings. */
val DEFAULT_KITCHEN_SETTINGS = KitchenSettings(
    dinnerPortions = 2,
    lunchPortions = 1,
    dinnerTime = LocalTime.of(18, 0),
    useSoonWindowDays = 2,
    maxLeftoverDays = 2,
    maxCookMinutesWeeknight = 45,
    maxCookMinutesWeekend = null,
    weekendDays = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
    nutrition = NutritionPreferences(favour = emptySet(), goEasy = emptySet(), proteinThresholdGrams = 20),
)

/** Default fridge life of leftovers when a recipe doesn't set its own. */
const val FIXTURE_LEFTOVER_DAYS = 3

/** Builds a [KitchenSnapshot] at [today] [time] in [FIXTURE_ZONE]. */
fun kitchen(
    today: LocalDate = FIXTURE_TODAY,
    time: LocalTime = FIXTURE_TIME,
    block: KitchenBuilder.() -> Unit = {},
): KitchenSnapshot = KitchenBuilder(today, time).apply(block).build()

/** The empty kitchen with [DEFAULT_KITCHEN_SETTINGS]. */
fun emptyKitchen(today: LocalDate = FIXTURE_TODAY): KitchenSnapshot = kitchen(today)

class KitchenBuilder internal constructor(val today: LocalDate, time: LocalTime) {

    val now: Instant = today.atTime(time).atZone(FIXTURE_ZONE).toInstant()

    var settings: KitchenSettings = DEFAULT_KITCHEN_SETTINGS

    private val ingredients = mutableListOf<Ingredient>()
    private val ingredientUnits = mutableListOf<IngredientUnit>()
    private val inventory = mutableListOf<InventoryItem>()
    private val recipes = mutableListOf<Recipe>()
    private val recipeIngredients = mutableListOf<RecipeIngredient>()
    private val recipeCuisines = mutableListOf<RecipeCuisine>()
    private val meals = mutableListOf<Meal>()
    private val mealDishes = mutableListOf<MealDish>()
    private val planSlots = mutableListOf<PlanSlot>()
    private var cuisineCount = 0L
    private val substitutions = mutableListOf<Substitution>()
    private val substitutionParts = mutableListOf<SubstitutionPart>()
    private val mealSubstitutions = mutableListOf<MealSubstitution>()
    private val recipeSuits = mutableListOf<RecipeSuits>()
    private val ingredientNutrition = mutableListOf<IngredientNutrition>()

    /** Changes the settings: `settings { copy(maxCookMinutesWeeknight = 30) }`. */
    fun settings(change: KitchenSettings.() -> KitchenSettings) {
        settings = settings.change()
    }

    fun ingredient(
        name: String,
        trackingMode: TrackingMode = TrackingMode.EXACT,
        baseUnit: BaseUnit = BaseUnit.GRAM,
        eachUnitName: String? = null,
        usualLocation: Location = Location.FRIDGE,
        pantryDays: Int? = null,
        fridgeDays: Int? = 5,
        freezerDays: Int? = 180,
        openedDays: Int? = null,
        openedLocation: Location? = null,
        neverExpires: Boolean = false,
        protein: Protein? = null,
        keepStockedMin: Double? = null,
    ): Ingredient = Ingredient(
        id = ingredients.size + 1L,
        name = name,
        categoryId = 1,
        trackingMode = trackingMode,
        baseUnit = baseUnit,
        eachUnitName = eachUnitName,
        usualLocation = usualLocation,
        pantryDays = pantryDays,
        fridgeDays = fridgeDays,
        freezerDays = freezerDays,
        openedDays = openedDays,
        openedLocation = openedLocation,
        neverExpires = neverExpires,
        shelfLifeSource = ShelfLifeSource.CUSTOM,
        protein = protein,
        keepStockedMin = keepStockedMin,
    ).also { ingredients += it }

    /** Nutrition per 100 g of [ingredient]; a nutrient left null isn't reported. */
    fun nutrition(
        ingredient: Ingredient,
        proteinG: Double? = null,
        fibreG: Double? = null,
        ironMg: Double? = null,
        calciumMg: Double? = null,
        sodiumMg: Double? = null,
        sugarsG: Double? = null,
        satTransFatG: Double? = null,
    ): IngredientNutrition = IngredientNutrition(
        ingredientId = ingredient.id,
        proteinG = proteinG,
        fibreG = fibreG,
        ironMg = ironMg,
        calciumMg = calciumMg,
        sodiumMg = sodiumMg,
        sugarsG = sugarsG,
        satTransFatG = satTransFatG,
        source = NutritionSource.SEED,
    ).also { ingredientNutrition += it }

    /** A level-tracked pantry staple that never expires (salt, oil, spices). */
    fun staple(name: String): Ingredient = ingredient(
        name,
        trackingMode = TrackingMode.LEVEL,
        usualLocation = Location.PANTRY,
        fridgeDays = null,
        freezerDays = null,
        neverExpires = true,
    )

    /** An always-on-hand pantry ingredient measured in millilitres (water). */
    fun alwaysOnHand(name: String): Ingredient = ingredient(
        name,
        trackingMode = TrackingMode.ALWAYS_ON_HAND,
        baseUnit = BaseUnit.MILLILITRE,
        usualLocation = Location.PANTRY,
        fridgeDays = null,
        freezerDays = null,
        neverExpires = true,
    )

    /** One [unit] of [ingredient] is [factor] of its base unit. */
    fun unit(ingredient: Ingredient, unit: String, factor: Double): IngredientUnit =
        IngredientUnit(id = ingredientUnits.size + 1L, ingredientId = ingredient.id, unit = unit, factor = factor)
            .also { ingredientUnits += it }

    /**
     * A batch of [ingredient]: [amount] in base units for exact tracking, or
     * [level] (default [Level.FULL]) for level tracking. An always-on-hand ingredient's batch
     * (kept from before it was) has the [amount] if given, else the level.
     */
    fun stock(
        ingredient: Ingredient,
        amount: Double? = null,
        level: Level? = null,
        useBy: LocalDate? = if (ingredient.neverExpires) null else today.plusDays(7),
        location: Location = ingredient.usualLocation,
        openedOn: LocalDate? = null,
        frozenOn: LocalDate? = null,
    ): InventoryItem {
        val exact = ingredient.trackingMode == TrackingMode.EXACT ||
            (ingredient.trackingMode == TrackingMode.ALWAYS_ON_HAND && amount != null)
        require(!exact || amount != null) { "stock of exact ${ingredient.name} needs an amount" }
        return item(
            kind = InventoryKind.INGREDIENT,
            ingredientId = ingredient.id,
            location = location,
            amount = if (exact) amount else null,
            level = if (exact) null else level ?: Level.FULL,
            useBy = useBy,
            openedOn = openedOn,
            frozenOn = frozenOn,
        )
    }

    /** Leftover [portions] of [name], from [meal] if given. */
    fun leftover(
        name: String,
        portions: Double,
        useBy: LocalDate = today.plusDays(2),
        meal: Meal? = null,
        location: Location = Location.FRIDGE,
        frozenOn: LocalDate? = null,
    ): InventoryItem = item(
        kind = InventoryKind.LEFTOVER,
        mealId = meal?.id,
        name = name,
        location = location,
        amount = portions,
        useBy = useBy,
        frozenOn = frozenOn,
    )

    /** A made-ahead batch of [recipe] (a jar of rub) at [level]. */
    fun prepared(
        recipe: Recipe,
        level: Level = Level.FULL,
        useBy: LocalDate? = today.plusDays(30),
        location: Location = Location.PANTRY,
    ): InventoryItem = item(
        kind = InventoryKind.PREPARED,
        recipeId = recipe.id,
        name = recipe.name,
        location = location,
        level = level,
        useBy = useBy,
    )

    fun cuisine(name: String): Cuisine = Cuisine(id = ++cuisineCount, name = name)

    fun recipe(
        name: String,
        type: RecipeType = RecipeType.MAIN,
        servings: Int = 4,
        prepMinutes: Int? = 10,
        cookMinutes: Int? = 20,
        protein: Protein? = null,
        cuisines: List<Cuisine> = emptyList(),
        leftoversKeepDays: Int? = null,
        freezesWell: Boolean = false,
        seasoning: Seasoning = Seasoning.NONE,
        marinateMinHours: Double? = null,
        marinateMaxHours: Double? = null,
        suits: Set<Protein> = emptySet(),
        defaultSeasoning: Recipe? = null,
        libraryStatus: LibraryStatus = LibraryStatus.LIBRARY,
        lines: RecipeBuilder.() -> Unit = {},
    ): Recipe {
        val recipe = Recipe(
            id = recipes.size + 1L,
            name = name,
            type = type,
            servings = servings,
            prepMinutes = prepMinutes,
            cookMinutes = cookMinutes,
            mainProtein = protein,
            leftoversKeepDays = leftoversKeepDays,
            freezesWell = freezesWell,
            seasoning = seasoning,
            marinateMinHours = marinateMinHours,
            marinateMaxHours = marinateMaxHours,
            defaultSeasoningId = defaultSeasoning?.id,
            libraryStatus = libraryStatus,
            source = RecipeSource.MANUAL,
            createdAt = now,
            updatedAt = now,
        )
        recipes += recipe
        cuisines.forEach { recipeCuisines += RecipeCuisine(recipe.id, it.id) }
        suits.forEach { recipeSuits += RecipeSuits(recipe.id, it) }
        RecipeBuilder(recipe).lines()
        return recipe
    }

    inner class RecipeBuilder internal constructor(private val recipe: Recipe) {
        private var position = 0

        /** A line of [amount] [unit] of [ingredient]; no amount means "to taste". */
        fun line(
            ingredient: Ingredient,
            amount: Double? = null,
            unit: String? = null,
            optional: Boolean = false,
        ): RecipeIngredient = RecipeIngredient(
            id = recipeIngredients.size + 1L,
            recipeId = recipe.id,
            position = position++,
            originalText = listOfNotNull(amount?.toString(), unit, ingredient.name).joinToString(" "),
            ingredientId = ingredient.id,
            amount = amount,
            unit = unit,
            optional = optional,
        ).also { recipeIngredients += it }
    }

    /**
     * A meal of [main] (and [sides], and [seasonings] rated [seasoningRating], and each side's
     * seasoning in [sideSeasonings] rated the same, going with that side) cooked [on] a day
     * in a COOK slot. With
     * [leftovers], also the leftover item, kept for the recipe's
     * leftover days (else [FIXTURE_LEFTOVER_DAYS]).
     */
    fun cooked(
        main: Recipe,
        on: LocalDate,
        mealType: MealType = MealType.DINNER,
        portions: Int = settings.defaultPortions(mealType),
        rating: Rating? = null,
        sides: List<Recipe> = emptyList(),
        leftovers: Int? = null,
        seasonings: List<Recipe> = emptyList(),
        seasoningRating: Rating? = null,
        sideSeasonings: Map<Recipe, Recipe> = emptyMap(),
    ): Meal {
        val meal = Meal(
            id = meals.size + 1L,
            status = MealStatus.COOKED,
            portions = portions,
            leftoverPortions = leftovers,
            cookedAt = on.atTime(settings.dinnerTime).atZone(FIXTURE_ZONE).toInstant(),
            createdAt = now,
        )
        val dishes = addMeal(meal, main, sides, rating, on, mealType, portions = null)
        seasonings.forEach { dish(meal, it, DishRole.SEASONING, seasoningRating) }
        sideSeasonings.forEach { (side, seasoning) -> dish(meal, seasoning, DishRole.SEASONING, seasoningRating, dishes.getValue(side.id).id) }
        if (leftovers != null && leftovers > 0) {
            leftover(
                main.name,
                leftovers.toDouble(),
                useBy = on.plusDays((main.leftoversKeepDays ?: FIXTURE_LEFTOVER_DAYS).toLong()),
                meal = meal,
            )
        }
        return meal
    }

    /**
     * A meal of [main] (and [sides], and [seasonings]: rubs or marinades, and each side's
     * seasoning in [sideSeasonings], going with that side) planned [on] a day. [portions] overrides the slot's default; without it the meal
     * takes the default for [mealType].
     */
    fun planned(
        main: Recipe,
        on: LocalDate,
        mealType: MealType = MealType.DINNER,
        portions: Int? = null,
        sides: List<Recipe> = emptyList(),
        seasonings: List<Recipe> = emptyList(),
        sideSeasonings: Map<Recipe, Recipe> = emptyMap(),
    ): Meal {
        val meal = Meal(
            id = meals.size + 1L,
            status = MealStatus.PLANNED,
            portions = portions ?: settings.defaultPortions(mealType),
            createdAt = now,
        )
        val dishes = addMeal(meal, main, sides, rating = null, on, mealType, portions)
        seasonings.forEach { dish(meal, it, DishRole.SEASONING, rating = null) }
        sideSeasonings.forEach { (side, seasoning) -> dish(meal, seasoning, DishRole.SEASONING, rating = null, dishes.getValue(side.id).id) }
        return meal
    }

    /** One part of a substitution: [amount] [unit] of [ingredient]. */
    data class Part(val ingredient: Ingredient, val amount: Double, val unit: String)

    /** [amount] [unit] of [original] can be replaced by [parts]. */
    fun substitution(
        original: Ingredient,
        amount: Double,
        unit: String,
        vararg parts: Part,
        twoWay: Boolean = false,
        note: String? = null,
        hidden: Boolean = false,
        oneOff: Boolean = false,
    ): Substitution {
        val substitution = Substitution(
            id = substitutions.size + 1L,
            ingredientId = original.id,
            originalAmount = amount,
            originalUnit = unit,
            twoWay = twoWay,
            note = note,
            source = if (oneOff) SubstitutionSource.AI else SubstitutionSource.USER,
            hidden = hidden,
            oneOff = oneOff,
        )
        substitutions += substitution
        parts.forEach {
            substitutionParts += SubstitutionPart(
                id = substitutionParts.size + 1L,
                substitutionId = substitution.id,
                ingredientId = it.ingredient.id,
                amount = it.amount,
                unit = it.unit,
            )
        }
        return substitution
    }

    /** [meal] uses [substitution] for recipe [line]; null: the original. */
    fun mealSubstitution(meal: Meal, line: RecipeIngredient, substitution: Substitution?): MealSubstitution =
        mealSubstitutionId(meal, line, substitution?.id)

    /** [meal] uses substitution [substitutionId] (which may not exist) for recipe [line]; null: the original. */
    fun mealSubstitutionId(meal: Meal, line: RecipeIngredient, substitutionId: Long?): MealSubstitution =
        MealSubstitution(meal.id, line.id, substitutionId).also { mealSubstitutions += it }

    /** A slot eating leftovers of [meal]. */
    fun leftoversSlot(meal: Meal, on: LocalDate, mealType: MealType = MealType.LUNCH, portions: Int? = null): PlanSlot =
        PlanSlot(date = on, mealType = mealType, kind = SlotKind.LEFTOVERS, mealId = meal.id, portions = portions)
            .also { planSlots += it }

    /** A slot deliberately left empty. */
    fun skip(on: LocalDate, mealType: MealType = MealType.DINNER): PlanSlot =
        PlanSlot(date = on, mealType = mealType, kind = SlotKind.SKIP).also { planSlots += it }

    private fun addMeal(
        meal: Meal,
        main: Recipe,
        sides: List<Recipe>,
        rating: Rating?,
        on: LocalDate,
        mealType: MealType,
        portions: Int?,
    ): Map<Long, MealDish> {
        meals += meal
        val dishes = listOf(dish(meal, main, DishRole.MAIN, rating)) + sides.map { dish(meal, it, DishRole.SIDE, rating = null) }
        planSlots += PlanSlot(date = on, mealType = mealType, kind = SlotKind.COOK, mealId = meal.id, portions = portions)
        return dishes.associateBy { it.recipeId!! }
    }

    private fun dish(meal: Meal, recipe: Recipe, role: DishRole, rating: Rating?, forDishId: Long? = null): MealDish =
        MealDish(
            id = mealDishes.size + 1L,
            mealId = meal.id,
            recipeId = recipe.id,
            recipeName = recipe.name,
            role = role,
            rating = rating,
            ratedAt = rating?.let { meal.cookedAt },
            forDishId = forDishId,
        ).also { mealDishes += it }

    private fun item(
        kind: InventoryKind,
        location: Location,
        useBy: LocalDate?,
        ingredientId: Long? = null,
        mealId: Long? = null,
        recipeId: Long? = null,
        name: String? = null,
        amount: Double? = null,
        level: Level? = null,
        openedOn: LocalDate? = null,
        frozenOn: LocalDate? = null,
    ): InventoryItem = InventoryItem(
        id = inventory.size + 1L,
        kind = kind,
        ingredientId = ingredientId,
        mealId = mealId,
        recipeId = recipeId,
        name = name,
        location = location,
        amount = amount,
        level = level,
        useBy = useBy,
        addedAt = now,
        openedAt = openedOn?.atStartOfDay(FIXTURE_ZONE)?.toInstant(),
        frozenAt = frozenOn?.atStartOfDay(FIXTURE_ZONE)?.toInstant(),
    ).also { inventory += it }

    internal fun build(): KitchenSnapshot = KitchenSnapshot(
        now = now,
        zone = FIXTURE_ZONE,
        settings = settings,
        ingredients = ingredients.toList(),
        ingredientUnits = ingredientUnits.toList(),
        inventory = inventory.toList(),
        recipes = recipes.toList(),
        recipeIngredients = recipeIngredients.toList(),
        recipeCuisines = recipeCuisines.toList(),
        meals = meals.toList(),
        mealDishes = mealDishes.toList(),
        planSlots = planSlots.toList(),
        substitutions = substitutions.toList(),
        substitutionParts = substitutionParts.toList(),
        mealSubstitutions = mealSubstitutions.toList(),
        recipeSuits = recipeSuits.toList(),
        ingredientNutrition = ingredientNutrition.toList(),
    )
}
