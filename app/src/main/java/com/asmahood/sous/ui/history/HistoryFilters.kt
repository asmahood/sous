package com.asmahood.sous.ui.history

import com.asmahood.sous.engine.model.Protein

/** The fields History can be filtered on (#46 AC3), each with its own chip. */
enum class HistoryFilterField { RECIPE, CUISINE, PROTEIN }

/**
 * History's filters, with the Recipes tab's rules: a cook shows when it matches every field that
 * is set (AND), and it matches a field when it has any of that field's values (OR). An empty field
 * doesn't filter.
 *
 * A cook matches a recipe when any of its dishes is that recipe. Cuisine and protein are the main
 * dish's (the dishes' when it has no main): a veg side shouldn't file every meal under Vegetables.
 */
data class HistoryFilters(
    val recipeIds: Set<Long> = emptySet(),
    val cuisineIds: Set<Long> = emptySet(),
    val proteins: Set<Protein> = emptySet(),
) {
    fun isSet(field: HistoryFilterField): Boolean = when (field) {
        HistoryFilterField.RECIPE -> recipeIds.isNotEmpty()
        HistoryFilterField.CUISINE -> cuisineIds.isNotEmpty()
        HistoryFilterField.PROTEIN -> proteins.isNotEmpty()
    }

    val isActive: Boolean get() = HistoryFilterField.entries.any(::isSet)

    fun cleared(field: HistoryFilterField): HistoryFilters = when (field) {
        HistoryFilterField.RECIPE -> copy(recipeIds = emptySet())
        HistoryFilterField.CUISINE -> copy(cuisineIds = emptySet())
        HistoryFilterField.PROTEIN -> copy(proteins = emptySet())
    }

    fun toggleRecipe(id: Long) = copy(recipeIds = recipeIds.toggle(id))
    fun toggleCuisine(id: Long) = copy(cuisineIds = cuisineIds.toggle(id))
    fun toggleProtein(protein: Protein) = copy(proteins = proteins.toggle(protein))

    internal fun matches(facts: CookFacts): Boolean =
        (recipeIds.isEmpty() || facts.recipeIds.any { it in recipeIds }) &&
            (cuisineIds.isEmpty() || facts.cuisineIds.any { it in cuisineIds }) &&
            (proteins.isEmpty() || facts.proteins.any { it in proteins })

    private companion object {
        fun <T> Set<T>.toggle(value: T): Set<T> = if (value in this) this - value else this + value
    }
}

/** What a cook is filtered on: every dish's recipe, and the main's cuisines and protein. */
internal data class CookFacts(val recipeIds: Set<Long>, val cuisineIds: Set<Long>, val proteins: Set<Protein>)

/** A recipe or cuisine the user can filter on. */
data class HistoryOption(val id: Long, val name: String)

/** What each filter offers: the recipes, cuisines and proteins some cook has. */
data class HistoryFilterOptions(
    /** Recipes cooked that still exist, by name. */
    val recipes: List<HistoryOption> = emptyList(),
    /** By name. */
    val cuisines: List<HistoryOption> = emptyList(),
    /** In [Protein] order. */
    val proteins: List<Protein> = emptyList(),
) {
    /** False when there's nothing to pick, so the field's chip is hidden. */
    fun offers(field: HistoryFilterField): Boolean = when (field) {
        HistoryFilterField.RECIPE -> recipes.isNotEmpty()
        HistoryFilterField.CUISINE -> cuisines.isNotEmpty()
        HistoryFilterField.PROTEIN -> proteins.isNotEmpty()
    }
}
