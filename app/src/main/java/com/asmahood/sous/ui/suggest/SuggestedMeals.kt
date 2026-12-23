package com.asmahood.sous.ui.suggest

import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.grocery.GroceryAdds
import com.asmahood.sous.data.grocery.GroceryNeed
import com.asmahood.sous.data.grocery.GroceryRepository
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.recipe.IngredientLineDraft
import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.recipe.SaveRecipeResult
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SeasoningRules
import com.asmahood.sous.engine.protein.MainProteinSuggestion
import com.asmahood.sous.engine.units.UnitNames
import com.asmahood.sous.ui.recipes.AiDraftLines
import com.asmahood.sous.ui.recipes.GroceryShortfall
import com.asmahood.sous.ui.recipes.RecipeFormViewModel
import com.asmahood.sous.ui.recipes.SeasoningIdea
import com.asmahood.sous.ui.recipes.saveSeasoningTrial
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.first

/**
 * A dish of a meal idea as saved (#399): its [name], the [recipeId] it saved as (null when it
 * couldn't be: none of its lines link to the catalog), whether it's a [trial] seasoning, and the
 * lines [leftOut] because they link to no catalog ingredient.
 */
data class SavedDish(val name: String, val recipeId: Long?, val trial: Boolean = false, val leftOut: List<String> = emptyList())

/**
 * A meal idea saved (#399): its main [mainId] (null when the main couldn't be saved) and sides
 * [sideIds] (the user's and the new ones saved, in order), cooked at [portions], and the new
 * [dishes] saved, a new seasoning before the dish it seasons.
 */
data class SavedMeal(val mainId: Long?, val sideIds: List<Long>, val portions: Int, val dishes: List<SavedDish>)

/**
 * What can be done with a meal idea besides showing it (#399, design section 4):
 *
 * - [save] saves its new dishes directly, without the recipe form: the main and each new side as a
 *   library recipe with source AI, with the lines that link to the catalog (the same confident
 *   linking as the idea's check; the rest are left out and listed, never added to the catalog),
 *   its seasoning style, a marinated main's hours, the main protein the form would suggest, and
 *   AI's cuisine when it's one of the user's, else the one picked. A new seasoning is saved first as
 *   a trial (2.5 rules) and becomes the dish's Comes with, as does a library one, so Compose and Add
 *   meal pre-select it. The user's sides are used by id.
 * - [addMissing] puts what the whole meal is missing on the grocery list, saving nothing: the
 *   user's sides' and library seasonings' shortfall for their recipe, the new dishes' linked
 *   shortfall as ingredient items (one per ingredient across the meal) and their unlinked lines as
 *   text items, each noted with the main's name.
 */
class SuggestedMeals @Inject constructor(
    private val kitchen: KitchenStateRepository,
    private val catalog: CatalogRepository,
    private val recipes: RecipeRepository,
    private val tags: TagRepository,
    private val grocery: GroceryRepository,
    private val groceryAdds: GroceryAdds,
) {

    /** Saves [idea], asked for with [ask], as described on the class. */
    suspend fun save(idea: MealIdea, ask: IdeaAsk): SavedMeal {
        val state = kitchen.computeNow()
        val cuisines = tags.observeCuisines().first()
        val saved = mutableListOf<SavedDish>()
        val save = DishSaver(state, ask, cuisines.associate { it.name.lowercase() to it.id }, saved)
        val mainId = save.dish(idea.main, RecipeType.MAIN)
        val sideIds = idea.sides.mapNotNull { side ->
            when (side) {
                is MealSide.Yours -> side.recipeId
                is MealSide.New -> save.dish(side.dish, RecipeType.SIDE)
            }
        }
        return SavedMeal(mainId, sideIds, ask.portions, saved)
    }

    /** Adds what [idea], asked for with [ask], is missing to the grocery list; returns how many items were added. */
    suspend fun addMissing(idea: MealIdea, ask: IdeaAsk): Int {
        val state = kitchen.computeNow()
        val snapshot = state.snapshot
        val checker = AiDraftLines.of(state, catalog)
        val note = idea.main.name
        var added = 0
        val needs = mutableListOf<GroceryNeed>()
        val texts = mutableListOf<String>()

        suspend fun newDish(dish: NewDish) {
            val portions = dish.draft.portions ?: ask.portions
            val type = dish.draft.type ?: RecipeType.MAIN
            checker.shopping(dish.name, type, dish.draft.ingredientLines, portions).let {
                needs += it.needs
                texts += it.unlinked
            }
            val kind = dish.seasoning?.kind ?: return
            when (val seasoning = dish.seasoning.idea) {
                is SeasoningIdea.New -> checker.shopping(seasoning.name, kind.type, seasoning.draft.ingredientLines, portions)
                    .let { needs += it.needs }
                is SeasoningIdea.FromLibrary -> added += forRecipe(state, seasoning.recipeId, portions, note, seasoningId = null)
            }
        }

        newDish(idea.main)
        idea.sides.forEach { side ->
            when (side) {
                is MealSide.New -> newDish(side.dish)
                is MealSide.Yours -> added += forRecipe(state, side.recipeId, ask.portions, note, side.seasoningId)
            }
        }
        combine(needs).forEach { need ->
            snapshot.ingredient(need.ingredientId) ?: return@forEach
            grocery.addIngredientItem(need.ingredientId, need.amount, need.unit, note)
            added++
        }
        texts.distinctBy { it.lowercase() }.forEach { text ->
            grocery.addTextItem(text, note = note)
            added++
        }
        return added
    }

    /** Recipe [recipeId]'s shortfall at [portions] (with [seasoningId]'s), added for it; how many items that changed. */
    private suspend fun forRecipe(state: KitchenState, recipeId: Long, portions: Int, note: String, seasoningId: Long?): Int {
        val match = Matcher.match(state.snapshot, state.simulation, recipeId, portions, seasoningId = seasoningId) ?: return 0
        val needs = GroceryShortfall.of(match)
        if (needs.isEmpty()) return 0
        return groceryAdds.addForRecipe(recipeId, note, needs).count
    }

    /**
     * [needs] with one per ingredient: amounts in the same unit add up; different units, or one
     * without an amount, leave the amount off.
     */
    private fun combine(needs: List<GroceryNeed>): List<GroceryNeed> =
        needs.groupBy { it.ingredientId }.map { (id, group) ->
            if (group.size == 1) return@map group.single()
            val units = group.map { UnitNames.normalise(it.unit) }.distinct()
            if (group.any { it.amount == null } || units.size > 1) {
                GroceryNeed(id, null, null)
            } else {
                GroceryNeed(id, group.sumOf { it.amount!! }, group.first().unit)
            }
        }

    /** Saves the new dishes of one meal into [saved], in [state], for [ask]; [cuisineIds] by lowercase name. */
    private inner class DishSaver(
        private val state: KitchenState,
        private val ask: IdeaAsk,
        private val cuisineIds: Map<String, Long>,
        private val saved: MutableList<SavedDish>,
    ) {
        private val snapshot = state.snapshot

        /** Saves [dish] as a [type]; returns its id, null when it couldn't be saved. */
        suspend fun dish(dish: NewDish, type: RecipeType): Long? {
            val portions = dish.draft.portions?.takeIf { it > 0 } ?: ask.portions
            val links = dish.links.filterNotNull()
            if (links.isEmpty()) {
                saved += SavedDish(dish.name, recipeId = null, leftOut = dish.leftOut)
                return null
            }
            val protein = if (RecipeDefaults.hasMainProtein(type)) {
                MainProteinSuggestion.suggest(
                    links,
                    links.mapNotNull { line -> snapshot.ingredient(line.ingredientId)?.let { line.ingredientId to it } }.toMap(),
                    links.associate { it.ingredientId to snapshot.unitsOf(it.ingredientId) },
                )
            } else {
                null
            }
            val seasoningKind = dish.seasoning?.kind
            val style = seasoningKind?.let { SeasoningRules.seasoningWith(type, it.type) } ?: Seasoning.NONE
            val seasoningId = when (val idea = dish.seasoning?.idea) {
                is SeasoningIdea.FromLibrary -> idea.recipeId
                is SeasoningIdea.New -> saveSeasoningTrial(recipes, tags, idea, seasoningKind!!, portions, protein)
                    ?.also { saved += SavedDish(idea.name, it, trial = true) }
                null -> null
            }?.takeIf { style != Seasoning.NONE }
            val draft = dish.draft
            val prep = draft.prepMinutes?.takeIf { it > 0 }
            val recipe = RecipeDraft(
                name = dish.name,
                type = type,
                servings = portions,
                prepMinutes = prep,
                cookMinutes = RecipeFormViewModel.importedCookMinutes(prep, draft.cookMinutes?.takeIf { it > 0 }, draft.minutes?.takeIf { it > 0 }),
                lines = links.map { line ->
                    IngredientLineDraft(
                        originalText = line.originalText,
                        ingredientId = line.ingredientId,
                        amount = line.amount,
                        unit = line.unit,
                        optional = line.optional,
                    )
                },
                steps = draft.steps.map { it.trim() }.filter { it.isNotEmpty() },
                mainProtein = protein?.takeIf { it != Protein.NONE },
                seasoning = style,
                marinateMinHours = dish.marinateHours?.takeIf { RecipeDefaults.hasMarinateHours(type, style) && it > 0 },
                defaultSeasoningId = seasoningId,
                libraryStatus = LibraryStatus.LIBRARY,
                source = RecipeSource.AI,
            )
            val id = (recipes.createRecipe(recipe) as? SaveRecipeResult.Saved)?.id
            if (id == null) {
                saved += SavedDish(dish.name, recipeId = null, leftOut = dish.leftOut)
                return null
            }
            val cuisineId = draft.cuisine?.trim()?.lowercase()?.let(cuisineIds::get) ?: ask.cuisine?.lowercase()?.let(cuisineIds::get)
            if (cuisineId != null) {
                try {
                    tags.setRecipeCuisines(id, setOf(cuisineId))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The dish is saved; a missing cuisine doesn't stop it.
                }
            }
            saved += SavedDish(dish.name, id, leftOut = dish.leftOut)
            return id
        }
    }
}
