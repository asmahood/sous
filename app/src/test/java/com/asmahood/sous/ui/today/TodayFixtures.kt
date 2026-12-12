package com.asmahood.sous.ui.today

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.kitchen.toKitchenSettings
import com.asmahood.sous.data.plan.DayRollover
import com.asmahood.sous.data.plan.NotEatenResult
import com.asmahood.sous.data.plan.PlanEntry
import com.asmahood.sous.data.plan.RolledSlot
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.data.rating.RateResult
import com.asmahood.sous.data.rating.RateableDish
import com.asmahood.sous.data.rating.RatingRepository
import com.asmahood.sous.data.rating.UnratedMeal
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.plan.PlanSimulation
import com.asmahood.sous.engine.scaling.ScaledRecipe
import com.asmahood.sous.engine.score.Score
import com.asmahood.sous.engine.score.ScoredRecipe
import com.asmahood.sous.engine.snapshot.KitchenSnapshot
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map

/** A [DayRollover] whose missed meals the test sets; it records rollovers and corrections. */
class FakeDayRollover : DayRollover {
    val missed = MutableStateFlow<List<PlanEntry>>(emptyList())
    var rollOvers = 0
    val corrections = mutableListOf<SlotRef>()
    var notEatenResult: NotEatenResult = NotEatenResult.Corrected

    override suspend fun rollOver(): List<RolledSlot> {
        rollOvers++
        return emptyList()
    }

    override fun observeMissedMeals(): Flow<List<PlanEntry>> = missed

    override suspend fun correctNotEaten(slot: SlotRef): NotEatenResult {
        corrections += slot
        return notEatenResult
    }
}

/** A [KitchenStateRepository] whose state the test sets. */
/**
 * A kitchen whose [state] the test sets. [observeMatch] emits nothing, unless [matchFromState],
 * when it matches against [state] as the real repository does.
 */
class FakeKitchenStateRepository(private val matchFromState: Boolean = false) : KitchenStateRepository {
    override val state = MutableStateFlow<KitchenState?>(null)
    override fun observeMatch(recipeId: Long, portions: Int, forMealId: Long?, chosen: Map<Long, Long?>, seasoningId: Long?): Flow<RecipeMatch?> =
        if (matchFromState) {
            state.filterNotNull()
                .map { Matcher.match(it.snapshot, it.simulation, recipeId, portions, forMealId, chosen, seasoningId) }
                .distinctUntilChanged()
        } else {
            emptyFlow()
        }
}

private val NOW: Instant = Instant.parse("2026-12-02T12:00:00Z")

fun ingredient(id: Long, name: String) = Ingredient(
    id = id,
    name = name,
    categoryId = 1,
    trackingMode = TrackingMode.EXACT,
    baseUnit = BaseUnit.GRAM,
    usualLocation = Location.FRIDGE,
    shelfLifeSource = ShelfLifeSource.SOUS_ESTIMATE,
)

fun recipe(
    id: Long,
    name: String,
    type: RecipeType = RecipeType.MAIN,
    prepMinutes: Int? = null,
    cookMinutes: Int? = null,
    photoPath: String? = null,
) = Recipe(
    id = id,
    name = name,
    type = type,
    servings = 2,
    prepMinutes = prepMinutes,
    cookMinutes = cookMinutes,
    photoPath = photoPath,
    source = RecipeSource.MANUAL,
    createdAt = NOW,
    updatedAt = NOW,
)

/** [recipe] suggested in [bucket], missing [missing], with [caveats]. Lines aren't needed by Today. */
fun suggestion(
    recipe: Recipe,
    bucket: Bucket = Bucket.READY,
    missing: List<Ingredient> = emptyList(),
    caveats: List<TonightCaveat> = emptyList(),
    portions: Int = 4,
) = ScoredRecipe(
    match = RecipeMatch(
        recipe = ScaledRecipe(recipe, portions, portions / recipe.servings.toDouble(), emptyList()),
        lines = emptyList(),
        missing = missing,
        bucket = bucket,
        caveats = caveats,
    ),
    score = Score(0.0, emptyList(), emptyList()),
)

/**
 * A kitchen state whose recipes are [suggestions]' recipes plus [others] (rubs, marinades), with
 * [suggestions] as the ranked list, in the order given.
 */
fun kitchenState(
    suggestions: List<ScoredRecipe>,
    others: List<Recipe> = emptyList(),
    portions: Int = 4,
): KitchenState {
    val recipes = suggestions.map { it.match.recipe.recipe } + others
    return KitchenState(
        snapshot = KitchenSnapshot(
            now = NOW,
            zone = ZoneOffset.UTC,
            settings = Settings().toKitchenSettings(),
            ingredients = emptyList(),
            ingredientUnits = emptyList(),
            inventory = emptyList(),
            recipes = recipes,
            recipeIngredients = emptyList(),
            recipeCuisines = emptyList(),
            meals = emptyList(),
            mealDishes = emptyList(),
            planSlots = emptyList(),
        ),
        simulation = PlanSimulation(emptyList(), emptyList(), emptyList(), emptyMap()),
        portions = portions,
        suggestions = suggestions,
        matches = suggestions.associate { it.match.recipe.recipe.id to it.match },
    )
}

/** A [RatingRepository] whose unrated meals the test emits, recording what it's asked to save. */
class FakeRatingRepository : RatingRepository {
    override val unratedMeals = MutableSharedFlow<List<UnratedMeal>>(replay = 1)

    val rated = mutableListOf<Pair<Long, Map<Long, Rating?>>>()
    val dismissed = mutableListOf<Long>()

    /** What the next save returns, or throws. */
    var onSave: suspend () -> RateResult = { RateResult.Saved }

    override suspend fun rate(mealId: Long, ratings: Map<Long, Rating?>): RateResult {
        rated += mealId to ratings
        return onSave()
    }

    override suspend fun dismiss(mealId: Long): RateResult {
        dismissed += mealId
        return onSave()
    }
}

fun rateableDish(id: Long, name: String, role: DishRole = DishRole.MAIN) = RateableDish(id, recipeId = id, recipeName = name, role = role)

fun unratedMeal(id: Long, vararg dishes: RateableDish) = UnratedMeal(id, cookedAt = NOW, dishes = dishes.toList())
