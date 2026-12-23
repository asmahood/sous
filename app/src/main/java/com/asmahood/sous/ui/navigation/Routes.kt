package com.asmahood.sous.ui.navigation

import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import java.time.LocalDate
import kotlinx.serialization.Serializable

// Type-safe routes for Navigation Compose. Every destination is a @Serializable object or
// class; arguments are constructor properties, so there are no string routes anywhere.

// ---- Tab graphs ----------------------------------------------------------------------
// Each bottom-nav tab is a nested graph with its own back stack. The graph object is what the
// bottom bar navigates to; the home object is the graph's start destination.

@Serializable data object TodayGraph

@Serializable data object PlanGraph

@Serializable data object RecipesGraph

@Serializable data object KitchenGraph

@Serializable data object GroceryGraph

@Serializable data object TodayHome

@Serializable data object PlanHome

@Serializable data object RecipesHome

@Serializable data object KitchenHome

@Serializable data object GroceryHome

// ---- Full-screen routes --------------------------------------------------------------
// Shown without the bottom bar, with close/back in the top bar. Declared up front; each is
// wired into SousNavHost by the task that builds its screen.

/**
 * A recipe; opened from planned meal [mealId]'s slot, it is matched in that meal's context (#40).
 * Opened from a suggestion for the [suggestedMealType] slot on [suggestedDate], it says why it's
 * suggested there (#32 AC3). Build that with [RecipeDetail.Companion.invoke]; read it back with
 * [suggestedSlot].
 *
 * @param suggestedDate ISO-8601 local date (`2026-11-30`), set with [suggestedMealType].
 * @param suggestedMealType a [MealType] name.
 * @param askLineId a missing recipe line whose Ask for a substitute sheet opens at once, as from an
 *   Almost card (#50 AC1); ignored when the line no longer qualifies or AI isn't available.
 */
@Serializable
data class RecipeDetail(
    val recipeId: Long,
    val mealId: Long? = null,
    val suggestedDate: String? = null,
    val suggestedMealType: String? = null,
    val askLineId: Long? = null,
) {
    val suggestedSlot: SlotRef?
        get() = if (suggestedDate != null && suggestedMealType != null) {
            SlotRef(LocalDate.parse(suggestedDate), MealType.valueOf(suggestedMealType))
        } else {
            null
        }

    companion object {
        operator fun invoke(recipeId: Long, suggestedFor: SlotRef, askLineId: Long? = null) =
            RecipeDetail(
                recipeId,
                suggestedDate = suggestedFor.date.toString(),
                suggestedMealType = suggestedFor.mealType.name,
                askLineId = askLineId,
            )
    }
}

/**
 * The recipe library searched by ingredient [ingredientId] (#12 AC5): the Recipes tab's screen,
 * pushed with a back arrow and pre-filled with that ingredient. Open it with
 * [openRecipesUsing].
 */
@Serializable data class RecipesUsing(val ingredientId: Long)

/**
 * Edits [recipeId], or creates a new recipe when it is null: pre-filled from an import when
 * [importToken] names one in [com.asmahood.sous.data.importer.ImportedRecipeStore].
 *
 * A dish form's Comes with › New (#388) opens a new recipe of type [newType] (a [RecipeType] name)
 * suiting [suits] (a [Protein] name), and saving it returns its id to that form (see
 * `ui/navigation/NewSeasoningNavigation.kt`) instead of only closing.
 */
@Serializable data class RecipeForm(
    val recipeId: Long? = null,
    val importToken: String? = null,
    val newType: String? = null,
    val suits: String? = null,
) {
    /** The type a Comes with › New form starts as; null for any other form. */
    val newRecipeType: RecipeType? get() = newType?.let { name -> RecipeType.entries.firstOrNull { it.name == name } }

    /** The protein a Comes with › New form suits to start with; null for none. */
    val suitsProtein: Protein? get() = suits?.let { name -> Protein.entries.firstOrNull { it.name == name } }

    companion object {
        /** A new [type] recipe for a dish's Comes with, suiting the dish's [protein] if it has one. */
        fun newSeasoning(type: RecipeType, protein: Protein?): RecipeForm = RecipeForm(newType = type.name, suits = protein?.name)
    }
}

/**
 * Imports a recipe from [sharedText], the text another app shared to Sous (#16): usually a page's
 * title and link.
 */
@Serializable data class ImportRecipe(val sharedText: String)

/**
 * The Mark as cooked review (#41): a cook of recipe [recipeId] off-plan, or of planned meal
 * [mealId] (its dishes; [recipeId] is then ignored). [portions] are the portions cooked: the
 * recipe's servings, or the meal's portions, when null. One of [recipeId] and [mealId] is set.
 * [substitutes] are the substitutes chosen on an off-plan recipe's view, to start the review with,
 * as [com.asmahood.sous.ui.recipes.RecipeDetailViewModel.encodeChosen] pairs them.
 * [seasoningId] is the rub or marinade chosen on the recipe's view, cooked with it (#14).
 * [sideRecipeIds] are sides cooked with an off-plan [recipeId] (#47 AC7): only mains and sides
 * count, and any gone are dropped. [sideSeasoningIds] are each side's seasoning, glaze or
 * dressing (#364), in the order of [sideRecipeIds], 0 for none; read only when it has one per side.
 * All three are ignored for a planned meal.
 */
@Serializable data class MarkCooked(
    val recipeId: Long? = null,
    val portions: Int? = null,
    val mealId: Long? = null,
    val substitutes: LongArray? = null,
    val seasoningId: Long? = null,
    val sideRecipeIds: List<Long> = emptyList(),
    val sideSeasoningIds: List<Long> = emptyList(),
)

/**
 * Cook mode (#47): the ingredient checklist and the steps of recipe [recipeId] off-plan, or of
 * planned meal [mealId] (its dishes at its portions; every other argument is then ignored), one
 * tab per dish. Finishing opens [MarkCooked] with the same arguments. [portions] are the
 * portions cooked off-plan: the recipe's servings when null. [substitutes] are the substitutes
 * chosen on the recipe's view, as [com.asmahood.sous.ui.recipes.RecipeDetailViewModel.encodeChosen]
 * pairs them. [seasoningId] is the rub or marinade cooked with it, [sideRecipeIds] the sides
 * cooked with it and [sideSeasoningIds] theirs, read as [MarkCooked] reads them.
 *
 * [eatAt] is when a meal cooked now is to be eaten (#394), as epoch milliseconds: chosen in
 * Compose's Eat at for this cook only, never saved on a slot; null when none was chosen.
 */
@Serializable data class CookMode(
    val recipeId: Long? = null,
    val mealId: Long? = null,
    val portions: Int? = null,
    val substitutes: LongArray? = null,
    val seasoningId: Long? = null,
    val sideRecipeIds: List<Long> = emptyList(),
    val sideSeasoningIds: List<Long> = emptyList(),
    val eatAt: Long? = null,
)

@Serializable data object AddItem

/**
 * Bulk add's navigation graph: browse, then review. Its screens share one view model.
 *
 * @param firstLaunch opened from the first-launch welcome: the starter staples start ticked, and
 *   saving completes setup and lands on the Kitchen tab.
 */
@Serializable data class BulkAdd(val firstLaunch: Boolean = false)

@Serializable data object BulkAddBrowse

@Serializable data object BulkAddReview

@Serializable data object UseSoon

@Serializable data object PutAway

/** The grocery list's Add item: search the catalog or add a plain text item (#26 AC1-AC2). */
@Serializable data object GroceryAddItem

/** Reorder the grocery categories into store order (#27 AC2). */
@Serializable data object GroceryCategoryOrder

@Serializable data class ItemDetail(val itemId: Long)

/** The ingredient catalog. */
@Serializable data object Catalog

@Serializable data class IngredientDetail(val ingredientId: Long)

/**
 * Adds a substitution for [ingredientId] (the ingredient replaced), or with [substitutionId] edits
 * that one as listed on [ingredientId]'s screen.
 */
@Serializable data class SubstitutionForm(val ingredientId: Long, val substitutionId: Long? = null)

/**
 * Adds a custom ingredient, with [name] pre-filled (the text a picker searched for). Saving returns
 * the new ingredient's id to the calling screen; see `ui/navigation/NewIngredientNavigation.kt`.
 */
@Serializable data class NewIngredient(val name: String = "")

/** Every cook session (#173); with [recipeId], filtered to that recipe to start with. */
@Serializable data class History(val recipeId: Long? = null)

@Serializable data object Settings

/** Waste and cooking variety over time (#48); reached from Today's top bar. */
@Serializable data object Stats

/** Ask Sous (#353): a short cooking chat, kept in memory only; reached from Today's Ask Sous button. */
@Serializable data object AskSous

/** Renames and deletes custom cuisines and free-form tags; reached from Settings. */
@Serializable data object CuisinesAndTags

@Serializable data object Digest

/** Plan my week's setup (#37 AC1): the days and cook dinners to plan; Plan opens [PlanMyWeekDraft]. */
@Serializable data object PlanMyWeek

/** The Plan my week draft (#37) built by [PlanMyWeek]'s Plan, opened over the setup. */
@Serializable data object PlanMyWeekDraft

/**
 * Adds a meal to the empty slot [mealType] on [date] (#36 AC1-AC3), pre-filled with main
 * [recipeId], sides [sideRecipeIds] and [portions] when they are set (Add to plan from a recipe, a
 * suggestion or a composed meal). Build it from a slot with [AddMeal.Companion.invoke]; read it
 * back with [slot].
 *
 * @param date ISO-8601 local date (`2026-11-30`).
 * @param mealType a [MealType] name.
 * @param portions portions to cook; the default (the main's yield, or the slot's portions if
 *   larger) when null.
 * @param seasoningId the rub or marinade chosen for the main (a composed meal's, #34); null for
 *   "None this time". Only read when [seasoningChosen].
 * @param seasoningChosen true when the meal gets [seasoningId] in place of the one Add meal
 *   pre-selects, and each side the one in [sideSeasoningIds]; false keeps the pre-selected ones.
 * @param sideSeasoningIds each side's seasoning, glaze or dressing (#364), in the order of
 *   [sideRecipeIds]; 0 for "None this time" (or a side that has none). Only read when
 *   [seasoningChosen] and it has one per side.
 */
@Serializable
data class AddMeal(
    val date: String,
    val mealType: String,
    val recipeId: Long? = null,
    val sideRecipeIds: List<Long> = emptyList(),
    val portions: Int? = null,
    val seasoningId: Long? = null,
    val seasoningChosen: Boolean = false,
    val sideSeasoningIds: List<Long> = emptyList(),
) {
    val slot: SlotRef get() = SlotRef(LocalDate.parse(date), MealType.valueOf(mealType))

    companion object {
        operator fun invoke(
            slot: SlotRef,
            recipeId: Long? = null,
            sideRecipeIds: List<Long> = emptyList(),
            portions: Int? = null,
            seasoningId: Long? = null,
            seasoningChosen: Boolean = false,
            sideSeasoningIds: List<Long> = emptyList(),
        ) = AddMeal(slot.date.toString(), slot.mealType.name, recipeId, sideRecipeIds, portions, seasoningId, seasoningChosen, sideSeasoningIds)
    }
}

/**
 * Compose a meal (#34): a main, its sides and its rub or marinade, at one portion count, with the
 * combined bucket. Starts from cuisine [cuisineId] ("Italian night"), from main [mainId], or from
 * neither. For the [mealType] slot on [date] when opened from a slot; read it back with [slot].
 * Build it from a slot with [ComposeMeal.Companion.invoke].
 *
 * [cookNow] opens it to cook the meal now (Today's Cook a meal, #394): Start cooking leads, with
 * an Eat at choice.
 *
 * @param date ISO-8601 local date (`2026-11-30`), set with [mealType].
 * @param mealType a [MealType] name.
 * @param sideIds the sides to start with, with [mainId] (a suggested meal, #399).
 * @param portions the portions to start at, with [mainId]; null for the main's default.
 */
@Serializable
data class ComposeMeal(
    val cuisineId: Long? = null,
    val mainId: Long? = null,
    val date: String? = null,
    val mealType: String? = null,
    val cookNow: Boolean = false,
    val sideIds: List<Long> = emptyList(),
    val portions: Int? = null,
) {
    /** The slot it was opened from; null unless both [date] and [mealType] are set. */
    val slot: SlotRef?
        get() {
            val date = date ?: return null
            val mealType = mealType ?: return null
            return SlotRef(LocalDate.parse(date), MealType.valueOf(mealType))
        }

    companion object {
        operator fun invoke(slot: SlotRef?, cuisineId: Long? = null, mainId: Long? = null) =
            ComposeMeal(cuisineId, mainId, slot?.date?.toString(), slot?.mealType?.name)
    }
}

/**
 * Picks the day and slot to plan recipe [recipeId] in (#36 AC1), then opens [AddMeal] for it,
 * pre-filled, in its place. Open it with [openAddToPlan].
 *
 * For a composed meal (#34), [recipeId] is its main and the rest goes on to [AddMeal] as they are:
 * [sideRecipeIds], [portions] (null: the default), and its rub or marinade [seasoningId] and its
 * sides' seasonings [sideSeasoningIds] (as [AddMeal] reads them) when [seasoningChosen] (null: "None
 * this time").
 */
@Serializable
data class AddToPlan(
    val recipeId: Long,
    val sideRecipeIds: List<Long> = emptyList(),
    val portions: Int? = null,
    val seasoningId: Long? = null,
    val seasoningChosen: Boolean = false,
    val sideSeasoningIds: List<Long> = emptyList(),
)

/** First-launch setup; the start destination until setup completes. */
@Serializable data object Setup
