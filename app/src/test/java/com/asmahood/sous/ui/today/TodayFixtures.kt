package com.asmahood.sous.ui.today

import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.kitchen.toKitchenSettings
import com.asmahood.sous.data.settings.Settings
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.RecipeMatch
import com.asmahood.sous.engine.match.TonightCaveat
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeSource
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow

/** A [KitchenStateRepository] whose state the test sets. */
class FakeKitchenStateRepository : KitchenStateRepository {
    override val state = MutableStateFlow<KitchenState?>(null)
    override fun observeMatch(recipeId: Long, portions: Int): Flow<RecipeMatch?> = emptyFlow()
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
