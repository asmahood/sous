package com.asmahood.sous.ui.recipes

import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiFailure
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiSeasoningOption
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.LibrarySeasoning
import com.asmahood.sous.ai.SeasoningDish
import com.asmahood.sous.ai.SeasoningIdeasRequest
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.ai.chatgpt.ChatGptPrompts
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.recipe.IngredientLineDraft
import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.recipe.SaveRecipeResult
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.Seasoning
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** One option Ask AI gave for a dish (#390), checked: a library seasoning, or a new one ready to save as a trial. */
sealed interface SeasoningIdea {
    val name: String

    /** Why it suits the dish, in a line; null when AI gave none. */
    val reason: String?

    /** The user's library seasoning [recipeId]. */
    data class FromLibrary(val recipeId: Long, override val name: String, override val reason: String?) : SeasoningIdea

    /**
     * A new seasoning: [draft] as AI wrote it (typed as asked), its [lines] with their stock status,
     * what's [missing], the [save] lines it saves with (every required one linked), and the
     * [marinateHours] AI suggested for this dish, if any.
     */
    data class New(
        val draft: AiRecipeDraft,
        override val reason: String?,
        val lines: List<DraftLine>,
        val missing: List<String>,
        val save: List<IngredientLineDraft>,
        val marinateHours: Double?,
    ) : SeasoningIdea {
        override val name: String get() = draft.name.trim()
    }
}

/**
 * What Ask AI answered for a dish (#390): the [ideas] to show, and whether AI gave some that were
 * all dropped ([allDropped]: unknown library references, ones already used, or new ones with
 * ingredients Sous can't link), so the sheet can say so rather than show an empty list.
 */
data class SeasoningIdeas(
    /** The dish's name, as asked about. */
    val dish: String,
    val ideas: List<SeasoningIdea>,
    val allDropped: Boolean = false,
    /** Whether the dish already has a marinate time (then a new marinade's suggested hours are only a note). */
    val dishHasMarinateTime: Boolean = false,
)

/**
 * Ask AI in the seasoning picker (#390, design section 6): asks the cloud AI for up to 3 seasonings
 * for a dish, each one from the library or a new one made mostly from the kitchen, then checks them.
 *
 * - **Request:** the dish (name, main protein, first cuisine, portions and up to [MAX_STEPS] of its
 *   steps, which say how it's cut and cooked); its library seasonings of the kind asked (not trials
 *   or discarded, not the ones already used with it, those suiting its protein first, at most
 *   [MAX_LIBRARY]) as short references with cuisine and [MAX_KEY_INGREDIENTS] key ingredients; the
 *   in-stock names [AiRubs] sends; and the names of the ones already used, to avoid.
 * - **Checking:** a library option must name a reference that was sent (or a sent name exactly);
 *   others are dropped, as are repeats. A new one is typed as the kind, dropped when named like a
 *   recipe of that type, and kept only when every required line links to a catalog ingredient (an
 *   unlinked optional line is left out), so it can save as a trial without the recipe form. A new one
 *   whose name names a flavour none of its kept lines has (#407, "Citrus marinade" with no citrus) is
 *   dropped too.
 */
class AiSeasoningIdeas @Inject constructor(
    private val router: AiRouter,
    private val kitchen: KitchenStateRepository,
    private val catalog: CatalogRepository,
    private val recipes: RecipeRepository,
    private val tags: TagRepository,
) {

    /** Whether a cloud AI can answer now, so Ask AI shows in the picker. */
    fun availability(): Flow<AiAvailability> = router.availability(AiTask.SEASONING_IDEAS)

    /** The name of the model that answers ("Gemini"); null when none can now. */
    fun answeringModel(): Flow<String?> = router.providers().map { statuses ->
        statuses.firstOrNull { AiTask.SEASONING_IDEAS in it.provider.tasks && it.availability == AiAvailability.Available }?.provider?.name
    }.distinctUntilChanged()

    /** Options for [ask]; [AiResult.Failed] when the dish or its kind can't be asked about. */
    suspend fun suggest(ask: AskAiSeasoning): AiResult<SeasoningIdeas> {
        val kind = SeasoningKind.of(ask.kind) ?: return AiResult.Failed(AiFailure.Error)
        val state = kitchen.computeNow()
        val snapshot = state.snapshot
        val base = snapshot.recipe(ask.baseId) ?: return AiResult.Failed(AiFailure.Error)
        val cuisineNames = tags.observeCuisines().first().associate { it.id to it.name }
        val cuisineOf = { id: Long -> snapshot.cuisinesOf(id).mapNotNull { cuisineNames[it] }.minOrNull() }
        val protein = base.mainProtein?.takeIf { it != Protein.NONE }
        val avoid = ask.avoid.toSet()
        val library = snapshot.recipes
            .filter { it.type == kind.type && it.id != base.id && it.libraryStatus == LibraryStatus.LIBRARY && it.id !in avoid }
            .sortedWith(
                compareBy<Recipe> { protein == null || protein !in snapshot.suitsOf(it.id) }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
            )
            .take(MAX_LIBRARY)
        val refs = library.mapIndexed { index, recipe -> "L${index + 1}" to recipe }.toMap()
        val steps = try {
            recipes.observeRecipeExtras(base.id).first()?.steps.orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        val dishHasTime = base.marinateMinHours != null
        val request = SeasoningIdeasRequest(
            dish = SeasoningDish(
                name = base.name,
                protein = protein,
                cuisine = cuisineOf(base.id),
                kind = kind,
                portions = ask.portions,
                method = steps.map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_STEPS).map { it.take(MAX_STEP_CHARS) },
                hasMarinateTime = dishHasTime,
            ),
            library = refs.map { (ref, recipe) ->
                LibrarySeasoning(
                    ref = ref,
                    name = recipe.name,
                    cuisine = cuisineOf(recipe.id),
                    ingredients = snapshot.linesOf(recipe.id).filterNot { it.optional }.map { it.ingredient.name }
                        .distinct().take(MAX_KEY_INGREDIENTS),
                )
            },
            inStock = AiRubs.inStock(snapshot),
            avoidNames = ask.avoid.mapNotNull { snapshot.recipe(it)?.name },
        )
        val options = when (val result = router.suggestSeasonings(request)) {
            is AiResult.Success -> result.value
            is AiResult.Failed -> return result
            is AiResult.Unavailable -> return result
        }
        val checker = AiDraftLines.of(state, catalog)
        val byName = refs.values.associateBy { it.name.trim().lowercase() }
        val taken = snapshot.recipes.filter { it.type == kind.type }.map { it.name.trim().lowercase() }.toMutableSet()
        val chosen = mutableSetOf<Long>()
        val ideas = options.mapNotNull { option ->
            when (option) {
                is AiSeasoningOption.Library -> {
                    val key = option.ref.trim()
                    val recipe = refs.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value
                        ?: byName[key.lowercase()]
                    recipe?.takeIf { chosen.add(it.id) }?.let { SeasoningIdea.FromLibrary(it.id, it.name, option.reason?.trim()) }
                }
                is AiSeasoningOption.New -> {
                    val draft = option.draft.copy(type = kind.type)
                    val name = draft.name.trim()
                    if (name.isEmpty() || !taken.add(name.lowercase())) return@mapNotNull null
                    val check = checker.check(name, kind.type, draft.ingredientLines, ask.portions)
                    if (!check.linked || !check.requiredLinked) return@mapNotNull null
                    val keep = check.texts.indices.filter { check.links[it] != null }
                    if (namesMissingFlavour(name, keep.map { check.texts[it] })) return@mapNotNull null
                    SeasoningIdea.New(
                        draft = draft.copy(ingredientLines = keep.map { check.texts[it] }),
                        reason = option.reason?.trim(),
                        lines = keep.map { check.lines[it] },
                        missing = check.missing,
                        save = keep.map { index ->
                            val line = check.links[index]!!
                            IngredientLineDraft(
                                originalText = check.texts[index],
                                ingredientId = line.ingredientId,
                                amount = line.amount,
                                unit = line.unit,
                                optional = line.optional,
                            )
                        },
                        marinateHours = option.marinateHours?.takeIf { kind == SeasoningKind.MARINADE },
                    )
                }
            }
        }.take(ChatGptPrompts.MAX_SEASONING_OPTIONS)
        return AiResult.Success(
            SeasoningIdeas(
                dish = base.name,
                ideas = ideas,
                allDropped = ideas.isEmpty() && options.isNotEmpty(),
                dishHasMarinateTime = dishHasTime,
            ),
        )
    }

    /**
     * Saves new idea [idea] for [ask] as a trial (#390, AC8): out of the library until kept, source
     * AI, amounts for the dish's portions, suiting what AI said (else the dish's protein), in AI's
     * cuisine when it's one of the user's. Returns its id; null when it couldn't be saved.
     */
    suspend fun saveTrial(ask: AskAiSeasoning, idea: SeasoningIdea.New): Long? {
        val kind = SeasoningKind.of(ask.kind) ?: return null
        val protein = kitchen.computeNow().snapshot.recipe(ask.baseId)?.mainProtein
        return saveSeasoningTrial(recipes, tags, idea, kind, ask.portions, protein)
    }

    /** Sets dish [baseId]'s marinate time to [hours] (#390): the time AI suggested, as confirmed. False if it couldn't. */
    suspend fun setMarinateHours(baseId: Long, hours: Double): Boolean {
        val draft = recipes.getRecipeDraft(baseId) ?: return false
        if (draft.seasoning != Seasoning.MARINATED || hours <= 0) return false
        val max = draft.marinateMaxHours?.takeIf { it >= hours }
        return recipes.updateRecipe(baseId, draft.copy(marinateMinHours = hours, marinateMaxHours = max)) is SaveRecipeResult.Saved
    }

    companion object {
        /**
         * Flavour words checked in a new seasoning's name (#407), each with the words one of its lines
         * must contain for the name to hold. Kept small on purpose: other name words aren't checked.
         */
        private val NAME_FLAVOURS: Map<String, List<String>> = mapOf(
            "citrus" to listOf("citrus", "lemon", "lime", "orange", "yuzu", "grapefruit"),
            "lemon" to listOf("lemon"),
            "lime" to listOf("lime"),
            "orange" to listOf("orange"),
            "honey" to listOf("honey"),
            "maple" to listOf("maple"),
            "ginger" to listOf("ginger"),
        )

        private val WORD = Regex("[a-z]+")

        /**
         * Whether [name] names a flavour (citrus, lemon, honey, ...) that none of [lines] has (#407).
         * A name word matches whole; a line matches a word's start, so "2 limes" or "lemon zest" count.
         */
        internal fun namesMissingFlavour(name: String, lines: List<String>): Boolean {
            val words = WORD.findAll(name.lowercase()).map { it.value }.toSet()
            val lineWords = lines.flatMap { line -> WORD.findAll(line.lowercase()).map { it.value } }
            return NAME_FLAVOURS.any { (flavour, satisfiedBy) ->
                flavour in words && lineWords.none { word -> satisfiedBy.any { word.startsWith(it) } }
            }
        }

        /** The most library seasonings sent. */
        const val MAX_LIBRARY = 40

        /** The most key ingredients sent per library seasoning. */
        const val MAX_KEY_INGREDIENTS = 6

        /** The most steps of the dish sent, for how it's cooked. */
        const val MAX_STEPS = 5

        /** Each step is cut to this many characters. */
        const val MAX_STEP_CHARS = 200
    }
}

/**
 * Saves new seasoning [idea] of [kind] as a trial (#390, #399): out of the library until kept,
 * source AI, amounts for [portions], suiting what AI said (else [protein], the dish's), in AI's
 * cuisine when it's one of the user's. Returns its id; null when it couldn't be saved.
 */
internal suspend fun saveSeasoningTrial(
    recipes: RecipeRepository,
    tags: TagRepository,
    idea: SeasoningIdea.New,
    kind: SeasoningKind,
    portions: Int,
    protein: Protein?,
): Long? {
    val draft = RecipeDraft(
        name = idea.name,
        type = kind.type,
        servings = portions.coerceAtLeast(1),
        lines = idea.save,
        steps = idea.draft.steps.map { it.trim() }.filter { it.isNotEmpty() },
        suits = idea.draft.suits.filterTo(mutableSetOf()) { it != Protein.NONE }.ifEmpty { setOfNotNull(protein?.takeIf { it != Protein.NONE }) },
        libraryStatus = LibraryStatus.TRIAL,
        source = RecipeSource.AI,
    )
    val id = (recipes.createRecipe(draft) as? SaveRecipeResult.Saved)?.id ?: return null
    val cuisine = idea.draft.cuisine?.trim()?.let { name -> tags.observeCuisines().first().firstOrNull { it.name.equals(name, ignoreCase = true) } }
    if (cuisine != null) {
        try {
            tags.setRecipeCuisines(id, setOf(cuisine.id))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The trial is saved; a missing cuisine doesn't stop it.
        }
    }
    return id
}
