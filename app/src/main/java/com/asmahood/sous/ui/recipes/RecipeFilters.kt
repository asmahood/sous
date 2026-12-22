package com.asmahood.sous.ui.recipes

import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.nutrition.BadgeKind
import com.asmahood.sous.engine.nutrition.NutritionBadge
import java.time.LocalDate

/** How the Recipes tab orders the library (#11 AC4). Ties keep name order. */
enum class RecipeSort {
    /** A to Z. */
    NAME,

    /** Ready, Almost, Needs shopping, then not matched yet; within a bucket by score, highest first. */
    READINESS,

    /** Latest rating: Loved it, It was OK, Didn't like it, then never rated. */
    RATING,

    /** Shortest first; no time last. */
    TOTAL_TIME,

    /** Most recently cooked first; never cooked last. */
    RECENTLY_COOKED,

    /** Never cooked first, then the longest ago. */
    LEAST_RECENTLY_COOKED,

    /** Most protein per serving first (#368 AC5); recipes without nutrition data last. */
    PROTEIN,
}

/** The fields the library can be filtered on, each with its own chip. */
enum class FilterField { INGREDIENT, TYPE, CUISINE, PROTEIN, TAG, MAX_TIME, NUTRITION }

/**
 * The Nutrition filter (#68 AC1): recipes High in any of [highIn] (OR, as within any field) and
 * with none of the cautions in [exclude]. A recipe without nutrition data has no badges, so it never
 * matches a High in pick but isn't left out by an exclude: it isn't known to be high in anything.
 * It works on a plain badge list so other screens can filter with it too.
 */
data class NutritionFilter(
    /** High in badges, any of which a recipe needs. */
    val highIn: Set<NutritionBadge> = emptySet(),
    /** Caution badges a recipe mustn't have. */
    val exclude: Set<NutritionBadge> = emptySet(),
) {
    init {
        require(highIn.all { it.kind == BadgeKind.HIGH_IN }) { "highIn takes High in badges only: $highIn" }
        require(exclude.all { it.kind == BadgeKind.CAUTION }) { "exclude takes caution badges only: $exclude" }
    }

    val isSet: Boolean get() = highIn.isNotEmpty() || exclude.isNotEmpty()

    /** Every pick, High in first, each group in badge order. */
    val picks: List<NutritionBadge> get() = NutritionBadge.entries.filter { it in highIn || it in exclude }

    fun isPicked(badge: NutritionBadge): Boolean = badge in highIn || badge in exclude

    /** Adds or removes [badge]: a High in badge to [highIn], a caution to [exclude]. */
    fun toggle(badge: NutritionBadge): NutritionFilter = when (badge.kind) {
        BadgeKind.HIGH_IN -> copy(highIn = if (badge in highIn) highIn - badge else highIn + badge)
        BadgeKind.CAUTION -> copy(exclude = if (badge in exclude) exclude - badge else exclude + badge)
    }

    fun matches(badges: Collection<NutritionBadge>): Boolean =
        (highIn.isEmpty() || badges.any { it in highIn }) && badges.none { it in exclude }

    companion object {
        /**
         * The filter for saved badge names, dropping unknown ones and any of the wrong kind, so an
         * odd saved value can't fail the checks.
         */
        fun fromNames(highIn: Array<String>, exclude: Array<String>): NutritionFilter = NutritionFilter(
            highIn = NutritionBadge.entries.filterTo(LinkedHashSet()) { it.kind == BadgeKind.HIGH_IN && it.name in highIn },
            exclude = NutritionBadge.entries.filterTo(LinkedHashSet()) { it.kind == BadgeKind.CAUTION && it.name in exclude },
        )
    }
}

/**
 * The Recipes tab's filters (#11 AC2): a recipe shows when it matches every field that is set
 * (AND), and it matches a field when it has any of that field's values (OR). An empty field
 * doesn't filter. Ingredients are the exception (#12 AC2): a recipe needs all of them.
 */
data class RecipeFilters(
    /**
     * Catalog ingredients the recipe must use, every one of them, in the order picked. A recipe
     * uses an ingredient when any of its lines is linked to it, optional lines included.
     */
    val ingredientIds: Set<Long> = emptySet(),
    val types: Set<RecipeType> = emptySet(),
    val cuisineIds: Set<Long> = emptySet(),
    val proteins: Set<Protein> = emptySet(),
    val tagIds: Set<Long> = emptySet(),
    /** Longest total time to show, in minutes; recipes with no time are left out while set. */
    val maxMinutes: Int? = null,
    val nutrition: NutritionFilter = NutritionFilter(),
) {
    fun isSet(field: FilterField): Boolean = when (field) {
        FilterField.INGREDIENT -> ingredientIds.isNotEmpty()
        FilterField.TYPE -> types.isNotEmpty()
        FilterField.CUISINE -> cuisineIds.isNotEmpty()
        FilterField.PROTEIN -> proteins.isNotEmpty()
        FilterField.TAG -> tagIds.isNotEmpty()
        FilterField.MAX_TIME -> maxMinutes != null
        FilterField.NUTRITION -> nutrition.isSet
    }

    val isActive: Boolean get() = FilterField.entries.any(::isSet)

    fun cleared(field: FilterField): RecipeFilters = when (field) {
        FilterField.INGREDIENT -> copy(ingredientIds = emptySet())
        FilterField.TYPE -> copy(types = emptySet())
        FilterField.CUISINE -> copy(cuisineIds = emptySet())
        FilterField.PROTEIN -> copy(proteins = emptySet())
        FilterField.TAG -> copy(tagIds = emptySet())
        FilterField.MAX_TIME -> copy(maxMinutes = null)
        FilterField.NUTRITION -> copy(nutrition = NutritionFilter())
    }

    fun toggleIngredient(id: Long) = copy(ingredientIds = ingredientIds.toggle(id))
    fun toggleType(type: RecipeType) = copy(types = types.toggle(type))
    fun toggleCuisine(id: Long) = copy(cuisineIds = cuisineIds.toggle(id))
    fun toggleProtein(protein: Protein) = copy(proteins = proteins.toggle(protein))
    fun toggleTag(id: Long) = copy(tagIds = tagIds.toggle(id))
    fun toggleNutrition(badge: NutritionBadge) = copy(nutrition = nutrition.toggle(badge))

    internal fun matches(facts: RecipeFacts): Boolean =
        facts.ingredientIds.containsAll(ingredientIds) &&
            (types.isEmpty() || facts.type in types) &&
            (cuisineIds.isEmpty() || facts.cuisineIds.any { it in cuisineIds }) &&
            (proteins.isEmpty() || facts.protein in proteins) &&
            (tagIds.isEmpty() || facts.tagIds.any { it in tagIds }) &&
            (maxMinutes == null || (facts.totalMinutes != null && facts.totalMinutes <= maxMinutes)) &&
            nutrition.matches(facts.badges)

    private companion object {
        fun <T> Set<T>.toggle(value: T): Set<T> = if (value in this) this - value else this + value
    }
}

/** A cuisine or tag the user can filter on. */
data class NamedOption(val id: Long, val name: String)

/**
 * What each filter offers: every type, and the cuisines, proteins and tags some recipe has.
 * Ingredients are searched for in the catalog rather than listed.
 */
data class RecipeFilterOptions(
    /**
     * The picked ingredients' names by id, for those still in the catalog; null until the
     * catalog is known, when picks are kept as they are.
     */
    val ingredientNames: Map<Long, String>? = null,
    val types: List<RecipeType> = RecipeType.entries,
    /** By name. */
    val cuisines: List<NamedOption> = emptyList(),
    /** In [Protein] order. */
    val proteins: List<Protein> = emptyList(),
    /** By name. */
    val tags: List<NamedOption> = emptyList(),
    val maxMinutes: List<Int> = MAX_TIME_STEPS,
) {
    /** False when there's nothing to pick, so the field's chip is hidden. */
    fun offers(field: FilterField): Boolean = when (field) {
        FilterField.INGREDIENT, FilterField.TYPE, FilterField.MAX_TIME, FilterField.NUTRITION -> true
        FilterField.CUISINE -> cuisines.isNotEmpty()
        FilterField.PROTEIN -> proteins.isNotEmpty()
        FilterField.TAG -> tags.isNotEmpty()
    }

    /**
     * [filters] without values that are no longer on offer (a deleted cuisine or ingredient, an
     * unused tag).
     */
    fun keepOffered(filters: RecipeFilters): RecipeFilters {
        val cuisineIds = cuisines.mapTo(HashSet()) { it.id }
        val tagIds = tags.mapTo(HashSet()) { it.id }
        return filters.copy(
            ingredientIds = ingredientNames?.let { names -> filters.ingredientIds.filterTo(LinkedHashSet()) { it in names } }
                ?: filters.ingredientIds,
            cuisineIds = filters.cuisineIds.filterTo(LinkedHashSet()) { it in cuisineIds },
            proteins = filters.proteins.filterTo(LinkedHashSet()) { it in proteins },
            tagIds = filters.tagIds.filterTo(LinkedHashSet()) { it in tagIds },
        )
    }

    companion object {
        val MAX_TIME_STEPS = listOf(15, 30, 45, 60, 90)
    }
}

/** What filtering and sorting need to know about one recipe; unknowns are null or empty. */
internal data class RecipeFacts(
    val type: RecipeType,
    /** Every ingredient a line links to, optional lines included. */
    val ingredientIds: Set<Long> = emptySet(),
    val cuisineIds: Set<Long> = emptySet(),
    val protein: Protein? = null,
    val tagIds: Set<Long> = emptySet(),
    val totalMinutes: Int? = null,
    val bucket: Bucket? = null,
    /** Today's dinner score; null for rubs, marinades and recipes not matched yet. */
    val score: Double? = null,
    val latestRating: Rating? = null,
    val lastCookedOn: LocalDate? = null,
    /** The recipe's own nutrition badges (no rub or marinade), High in first; empty without data. */
    val badges: List<NutritionBadge> = emptyList(),
    /** Grams of protein per serving (no rub or marinade); null without nutrition data. */
    val proteinPerServing: Double? = null,
)

/**
 * Orders recipes by [sort]; null for [RecipeSort.NAME], the order they already come in. Sorting is
 * stable, so ties keep name order.
 */
internal fun RecipeSort.comparator(): Comparator<RecipeFacts>? = when (this) {
    RecipeSort.NAME -> null
    RecipeSort.READINESS -> compareBy<RecipeFacts, Int?>(nullsLast()) { it.bucket?.ordinal }
        .thenBy(nullsLast(reverseOrder())) { it.score }
    RecipeSort.RATING -> compareBy(nullsLast()) { it.latestRating?.rank }
    RecipeSort.TOTAL_TIME -> compareBy(nullsLast()) { it.totalMinutes }
    RecipeSort.RECENTLY_COOKED -> compareBy(nullsLast(reverseOrder())) { it.lastCookedOn }
    RecipeSort.LEAST_RECENTLY_COOKED -> compareBy(nullsFirst()) { it.lastCookedOn }
    RecipeSort.PROTEIN -> compareBy(nullsLast(reverseOrder())) { it.proteinPerServing }
}

/** Best first. */
private val Rating.rank: Int
    get() = when (this) {
        Rating.UP -> 0
        Rating.MEH -> 1
        Rating.DOWN -> 2
    }
