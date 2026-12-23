package com.asmahood.sous.data.recipe

import com.asmahood.sous.engine.model.CookNote
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.RecipeTypes
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SeasoningRules
import java.time.Duration
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow

/**
 * A recipe as the recipe form holds it. Nothing is checked until it is saved;
 * see [RecipeRepository.createRecipe] and [RecipeRepository.updateRecipe].
 */
data class RecipeDraft(
    val name: String = "",
    /** Main by default; null means the user cleared it. */
    val type: RecipeType? = RecipeType.MAIN,
    val servings: Int? = null,
    val prepMinutes: Int? = null,
    val cookMinutes: Int? = null,
    val photoPath: String? = null,
    /** Main and Side only; null uses [RecipeDefaults.leftoversKeepDays]. */
    val leftoversKeepDays: Int? = null,
    /** Main and Side only. */
    val freezesWell: Boolean = false,
    /** The form's ingredient rows, in order. */
    val lines: List<IngredientLineDraft> = emptyList(),
    /** The method steps, in order. Optional. */
    val steps: List<String> = emptyList(),
    /** Main and Side only; null means not set. Never [Protein.VEGETABLES], which only Suits use. */
    val mainProtein: Protein? = null,
    /** Spice rub, Marinade, Glaze and Dressing only: the proteins, or [Protein.VEGETABLES], it works with. Never [Protein.NONE]. */
    val suits: Set<Protein> = emptySet(),
    /** Main and Side only: how it's seasoned, one of [SeasoningRules.choicesFor] its type. */
    val seasoning: Seasoning = Seasoning.NONE,
    /** Marinated main only (#387): the shortest time it marinates, in hours; null for "not set" (no lead time). */
    val marinateMinHours: Double? = null,
    /** Marinated main only: the longest time it marinates, in hours; null for no limit. Needs [marinateMinHours]. */
    val marinateMaxHours: Double? = null,
    /**
     * Seasoned main or side only (#387): the recipe it comes with ("Comes with"), of the type its
     * [seasoning] pairs with ([SeasoningRules.pairedType]); null for none.
     */
    val defaultSeasoningId: Long? = null,
    /** Whether it is in the library or an AI trial (#387); [LibraryStatus.LIBRARY] unless saved as a trial. */
    val libraryStatus: LibraryStatus = LibraryStatus.LIBRARY,
    /** Where the recipe came from: [RecipeSource.MANUAL] unless it was imported. Kept by [RecipeRepository.updateRecipe]. */
    val source: RecipeSource = RecipeSource.MANUAL,
    /**
     * The page an imported recipe came from; null for none. Saved normalised by
     * [RecipeRepository.createRecipe] and kept by [RecipeRepository.updateRecipe].
     */
    val sourceUrl: String? = null,
)

/** One ingredient row of a [RecipeDraft]. */
data class IngredientLineDraft(
    /** The line as typed ("2 cloves garlic, minced"); blank saves the linked ingredient's name. */
    val originalText: String,
    /** The linked catalog ingredient; null until the line is linked. */
    val ingredientId: Long? = null,
    /** Null means "to taste": the line then has no unit. */
    val amount: Double? = null,
    val unit: String? = null,
    val prepNote: String? = null,
    val optional: Boolean = false,
    /** The saved line this row edits; null for a new row. Ignored by [RecipeRepository.createRecipe]. */
    val id: Long? = null,
) {
    /** A row the user left empty: no text and no ingredient. Skipped on save. */
    val isEmpty: Boolean
        get() = originalText.isBlank() && ingredientId == null
}

/** A saved recipe as the recipe list shows it. */
data class RecipeSummary(val id: Long, val name: String, val type: RecipeType)

/** The parts of a saved recipe the kitchen snapshot doesn't carry, for its detail screen. */
data class RecipeExtras(
    /** The method steps, in order. */
    val steps: List<String>,
    /** Spice rub and Marinade only: the proteins it works with. */
    val suits: Set<Protein>,
    /** The recipe's cook notes, newest first. */
    val notes: List<CookNote>,
)

/** A required field of a recipe. */
enum class RecipeField { NAME, TYPE, SERVINGS, INGREDIENTS, MARINATE_MIN_HOURS, MARINATE_MAX_HOURS }

sealed interface SaveRecipeResult {
    data class Saved(val id: Long) : SaveRecipeResult

    /**
     * Nothing was saved.
     *
     * @property missing the required fields that are empty
     * @property outOfRange fields holding a value that isn't allowed: marinating hours that
     *   aren't positive, or a maximum below the minimum
     * @property unlinkedLines indexes into [RecipeDraft.lines] of rows with text but no linked
     *   ingredient, or linked to one that no longer exists
     */
    data class Invalid(
        val missing: Set<RecipeField> = emptySet(),
        val unlinkedLines: List<Int> = emptyList(),
        val outOfRange: Set<RecipeField> = emptySet(),
    ) : SaveRecipeResult
}

sealed interface DeleteRecipeResult {
    /**
     * The recipe is gone.
     *
     * @property affectedDays the days, today or later, whose plan changed, in order
     */
    data class Deleted(val affectedDays: List<LocalDate>) : DeleteRecipeResult

    data object NotFound : DeleteRecipeResult
}

/** Defaults for new recipes. */
object RecipeDefaults {
    /**
     * Days cooked leftovers keep in the fridge: the lower bound of Health Canada's safe food
     * storage chart (3–4 days for cooked meat, poultry, fish, stews, egg and vegetable dishes).
     */
    const val LEFTOVERS_KEEP_DAYS = 3

    /**
     * Days cooked leftovers keep in the freezer: the lower bound of Health Canada's safe food
     * storage chart (2–3 months for frozen cooked dishes).
     */
    const val LEFTOVERS_FREEZER_DAYS = 60

    /** Days a spice rub made ahead keeps in the pantry: homemade blends are best within about 6 months. */
    const val RUB_KEEP_DAYS = 180

    /** Days a marinade made ahead keeps in the fridge, like cooked leftovers. */
    const val MARINADE_KEEP_DAYS = 3

    /** Days a glaze made ahead keeps in the fridge: about a week, like other homemade sauces. */
    const val GLAZE_KEEP_DAYS = 7

    /** Days a dressing made ahead keeps in the fridge: about a week for a homemade dressing. */
    const val DRESSING_KEEP_DAYS = 7

    /** Days a sauce made ahead keeps in the fridge (#387): about a week, like a glaze or dressing. */
    const val SAUCE_KEEP_DAYS = 7

    /**
     * Days a snack made ahead keeps in the fridge (#368): most homemade snacks (protein balls,
     * energy bites, muffins) keep 3 to 5 days; a recipe can set its own (a smoothie, 1).
     */
    const val SNACK_KEEP_DAYS = 4

    /** Days a dessert keeps in the fridge (#368): brownies, puddings and baked desserts keep 3 to 5 days. */
    const val DESSERT_KEEP_DAYS = 4

    /** Whether recipes of [type] have a main protein: mains and sides do. */
    fun hasMainProtein(type: RecipeType): Boolean = RecipeTypes.isPlannable(type)

    /** Whether recipes of [type] have Suits (the proteins they go with): rubs, marinades, glazes and dressings do. */
    fun hasSuits(type: RecipeType): Boolean = SeasoningRules.isSeasoningType(type)

    /** Whether recipes of [type] have a seasoning choice ([SeasoningRules.choicesFor]): mains and sides do. */
    fun hasSeasoning(type: RecipeType): Boolean = SeasoningRules.choicesFor(type).size > 1

    /**
     * Whether a recipe of [type] seasoned [seasoning] has a marinating time (#387): only a
     * [Seasoning.MARINATED] main does. The time belongs to the dish, not to its marinade.
     */
    fun hasMarinateHours(type: RecipeType, seasoning: Seasoning): Boolean =
        type == RecipeType.MAIN && SeasoningRules.normalise(type, seasoning) == Seasoning.MARINATED

    /**
     * Whether recipes of [type] have leftovers: mains and sides do, and so do snacks and desserts
     * (the servings not eaten when made, #368); seasonings don't.
     */
    fun hasLeftovers(type: RecipeType): Boolean = RecipeTypes.isPlannable(type) || RecipeTypes.isOffPlan(type)

    /** The default leftovers-keep days for [type]; null for types without leftovers. */
    fun leftoversKeepDays(type: RecipeType): Int? = when {
        type == RecipeType.SNACK -> SNACK_KEEP_DAYS
        type == RecipeType.DESSERT -> DESSERT_KEEP_DAYS
        hasLeftovers(type) -> LEFTOVERS_KEEP_DAYS
        else -> null
    }
}

/** The single entry point for recipe reads and writes. */
interface RecipeRepository {

    /** Every saved recipe, by name ignoring case; re-emits whenever recipes change. */
    fun observeRecipeSummaries(): Flow<List<RecipeSummary>>

    /**
     * The recipes in the library ([LibraryStatus.LIBRARY]), by name ignoring case, for the recipe
     * list (#387): no AI trial and nothing discarded. Re-emits whenever recipes change.
     */
    fun observeLibrarySummaries(): Flow<List<RecipeSummary>>

    /**
     * Moves recipe [id] to [status] (#387): [LibraryStatus.LIBRARY] keeps an AI trial,
     * [LibraryStatus.DISCARDED] hides it but keeps its meals' history. False if it doesn't exist.
     */
    suspend fun setLibraryStatus(id: Long, status: LibraryStatus): Boolean

    /**
     * The proteins each rub, marinade, glaze, dressing or sauce suits, by recipe id (#388), for
     * listing the ones that suit a dish first; a recipe with no suits isn't in the map. Re-emits
     * whenever suits change.
     */
    fun observeSuits(): Flow<Map<Long, Set<Protein>>>

    /**
     * Saves [draft] as a new recipe, with its ingredient lines and steps, in one transaction.
     *
     * Nothing is saved, and the result is [SaveRecipeResult.Invalid], when the name is blank,
     * the type is null, servings are missing or not positive, no ingredient row has anything in
     * it, or a row has text but no linked ingredient or one that no longer exists. A marinated main is
     * also invalid when a marinating time isn't positive, its maximum is below its minimum, or it
     * has a maximum but no minimum ([RecipeField.MARINATE_MIN_HOURS] is then missing).
     *
     * - The name is trimmed. Empty ingredient rows ([IngredientLineDraft.isEmpty]) and blank
     *   steps are skipped; the rest keep their order, numbered from 0.
     * - Line text is kept as typed, or is the ingredient's name when blank; unit and prep note
     *   are trimmed, blank ones stored as null.
     * - Mains and sides without [RecipeDraft.leftoversKeepDays] get
     *   [RecipeDefaults.LEFTOVERS_KEEP_DAYS]. Rubs and marinades store no leftovers days and
     *   don't freeze well.
     * - Mains and sides store [RecipeDraft.mainProtein] and no suits; rubs and marinades store
     *   [RecipeDraft.suits] and no main protein.
     * - The seasoning is stored when the type can have it ([SeasoningRules.choicesFor]: a main
     *   None, Rubbed, Marinated or Sauced, a side None, Seasoned, Glazed, Dressed or Sauced), else
     *   [Seasoning.NONE]. Only a Marinated main stores the marinating hours ([RecipeDefaults.hasMarinateHours]).
     * - [RecipeDraft.defaultSeasoningId] is stored when it names a recipe, other than this one and
     *   not discarded, of the type the stored seasoning pairs with; any other ("Comes with" left
     *   from a seasoning since changed, or a deleted recipe) is stored as null.
     * - [RecipeDraft.libraryStatus] is stored as given.
     * - [RecipeDraft.source] is stored as given, and [RecipeDraft.sourceUrl] normalised with
     *   [com.asmahood.sous.engine.importer.SourceUrl.normalise] so [findBySourceUrl] can match it; a blank URL is stored as null.
     * - Cuisines and tags aren't part of the draft: save them through the tag repository with the
     *   new id.
     *
     * @throws IllegalArgumentException for values the form never sends: negative prep or cook
     *   minutes, leftovers days that aren't positive, a line amount that isn't positive, a unit
     *   on a "to taste" line, a main protein of [Protein.VEGETABLES], suits with [Protein.NONE] or
     *   marinating hours that aren't finite
     */
    suspend fun createRecipe(draft: RecipeDraft): SaveRecipeResult

    /**
     * The saved recipe as the form edits it, its lines carrying their ids; null if it doesn't
     * exist. Cuisines and tags come from the tag repository.
     */
    suspend fun getRecipeDraft(id: Long): RecipeDraft?

    /**
     * The oldest saved recipe whose source URL is [url], compared after [com.asmahood.sous.engine.importer.SourceUrl.normalise] so
     * links to the same page match however they're written; null if there's none or [url] is blank.
     */
    suspend fun findBySourceUrl(url: String): RecipeSummary?

    /**
     * Recipe [id]'s steps, suits and cook notes; re-emits whenever any of them change, and emits
     * null while the recipe doesn't exist.
     */
    fun observeRecipeExtras(id: Long): Flow<RecipeExtras?>

    /**
     * Saves [draft] over recipe [id] in one transaction, validating and normalising exactly as
     * [createRecipe] does and throwing for the same values. Returns null if the recipe doesn't
     * exist.
     *
     * - Rows whose [IngredientLineDraft.id] is one of the recipe's lines update that line in
     *   place, keeping its id; other rows are added, and saved lines not in the draft deleted.
     *   Steps are replaced.
     * - Main protein, suits, seasoning and marinating hours are saved from the draft as
     *   [createRecipe] does. Source and creation time are kept; cuisines and tags are left to the
     *   tag repository.
     * - Cook history and ratings are unchanged: cooked meals keep the name they were cooked
     *   under. Meals still planned show the new name.
     * - A replaced or removed photo's file is deleted.
     */
    suspend fun updateRecipe(id: Long, draft: RecipeDraft): SaveRecipeResult?

    /**
     * Copies recipe [id] as "<name> (copy)" with its lines, steps, suits, seasoning, marinating
     * hours, cuisines, tags and a copy of its photo file, and returns the copy's id; null if it doesn't exist. Cook history and
     * notes aren't copied.
     */
    suspend fun duplicateRecipe(id: Long): Long?

    /** The days, today or later, whose plan [deleteRecipe] would change, in order. */
    suspend fun upcomingPlannedDays(id: Long): List<LocalDate>

    /**
     * Deletes recipe [id] in one transaction.
     *
     * Upcoming planned meals (cook day today or later) lose the recipe: a meal it is the main of
     * is removed with its leftovers days; a side or seasoning dish is removed and the meal stays.
     * Past meals, cooked or not, keep the recipe's name and their ratings, so history and pairing
     * ratings stay. Tags no other recipe uses are deleted, and so is the photo file.
     */
    suspend fun deleteRecipe(id: Long): DeleteRecipeResult

    /**
     * Deletes photo files no recipe stores that are more than [ORPHAN_PHOTO_AGE] old: photos a
     * form imported but never saved because the app was stopped while it was open. Newer ones are
     * kept, as a form that's open may still save them.
     */
    suspend fun deleteOrphanPhotos()

    companion object {
        /** How old an unused photo file must be before [deleteOrphanPhotos] deletes it. */
        val ORPHAN_PHOTO_AGE: Duration = Duration.ofDays(1)
    }
}
