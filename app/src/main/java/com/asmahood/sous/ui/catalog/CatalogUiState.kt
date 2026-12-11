package com.asmahood.sous.ui.catalog

import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Category
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode

/** What the catalog screen shows. */
data class CatalogUiState(
    /** False until the catalog has loaded. */
    val isLoaded: Boolean = false,
    /** Every category, in store-section order, for the filter chips. */
    val categories: List<CategoryFilter> = emptyList(),
    /** The selected filter chip's category id; null shows all categories. */
    val selectedCategoryId: Long? = null,
    /** The No nutrition data filter is on: only ingredients without nutrition show. */
    val noNutritionOnly: Boolean = false,
    /** What the list shows: the grouped catalog, or search results. */
    val content: CatalogContent = CatalogContent.Browse(emptyList()),
)

data class CategoryFilter(val id: Long, val name: String)

sealed interface CatalogContent {
    /** No search: ingredients grouped by category, empty categories left out. */
    data class Browse(val sections: List<CatalogSection>) : CatalogContent

    /**
     * A search for [query]: matches best first (name matches, then alias matches).
     * [offerNewIngredient] when no ingredient (in any category) is named [query], by name or alias.
     */
    data class Results(
        val query: String,
        val rows: List<CatalogRow>,
        val offerNewIngredient: Boolean = rows.isEmpty(),
    ) : CatalogContent
}

data class CatalogSection(val categoryId: Long, val categoryName: String, val rows: List<CatalogRow>)

/** One ingredient row. */
data class CatalogRow(
    val id: Long,
    val name: String,
    /** Sorted; empty when the ingredient has none. */
    val aliases: List<String>,
    val trackingMode: TrackingMode,
    val baseUnit: BaseUnit,
    /** Name of one unit for [BaseUnit.EACH] ingredients ("egg"). */
    val eachUnitName: String?,
    val badge: SourceBadge,
)

/** The badge saying where a row's shelf-life values come from, or that the user added it. */
enum class SourceBadge {
    FOODKEEPER,
    HEALTH_CANADA,
    ESTIMATE,

    /** A seeded ingredient whose shelf life the user entered. */
    CUSTOM,

    /** A custom ingredient (not from the seed). */
    ADDED_BY_YOU,
}

internal fun Ingredient.toRow(aliases: List<String>): CatalogRow = CatalogRow(
    id = id,
    name = name,
    aliases = aliases,
    trackingMode = trackingMode,
    baseUnit = baseUnit,
    eachUnitName = eachUnitName,
    badge = sourceBadge(),
)

internal fun Ingredient.sourceBadge(): SourceBadge = when {
    !isSeeded -> SourceBadge.ADDED_BY_YOU
    else -> when (shelfLifeSource) {
        ShelfLifeSource.FOODKEEPER -> SourceBadge.FOODKEEPER
        ShelfLifeSource.HEALTH_CANADA -> SourceBadge.HEALTH_CANADA
        ShelfLifeSource.SOUS_ESTIMATE -> SourceBadge.ESTIMATE
        ShelfLifeSource.CUSTOM -> SourceBadge.CUSTOM
    }
}

internal fun Category.toFilter(): CategoryFilter = CategoryFilter(id, name)
