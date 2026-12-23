package com.asmahood.sous.ui.suggest

import com.asmahood.sous.ai.AiAvailability
import com.asmahood.sous.ai.AiDishSeasoningDraft
import com.asmahood.sous.ai.AiMealDraft
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiResult
import com.asmahood.sous.ai.AiRouter
import com.asmahood.sous.ai.AiSideDraft
import com.asmahood.sous.ai.AiTask
import com.asmahood.sous.ai.ExistingRecipe
import com.asmahood.sous.ai.IdeaKind
import com.asmahood.sous.ai.KitchenInventory
import com.asmahood.sous.ai.LibraryDish
import com.asmahood.sous.ai.LibrarySeasoning
import com.asmahood.sous.ai.RecipeIdeasRequest
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.ai.SidesWanted
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.recipe.IngredientLineDraft
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.pairing.MarinadeTiming
import com.asmahood.sous.engine.pairing.SeasoningPicker
import com.asmahood.sous.ui.recipes.AiDraftLines
import com.asmahood.sous.ui.recipes.DraftCheck
import com.asmahood.sous.ui.recipes.DraftLine
import com.asmahood.sous.ui.recipes.SeasoningIdea
import java.time.Duration
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * What new ideas are asked for (#49 AC2, #398): a whole meal, a snack or a dessert ([kind]), an
 * optional [cuisine] and [maxMinutes] (for a meal, the whole meal), the [portions], the ingredients
 * each idea [mustUse] and, for a meal, how many [sides].
 */
data class IdeaAsk(
    val kind: IdeaKind,
    val cuisine: String?,
    val maxMinutes: Int?,
    val portions: Int,
    val mustUse: List<String>,
    val sides: SidesWanted = SidesWanted.ANY,
)

/**
 * A snack or dessert AI suggested (#49 AC4, AC5), checked against the stock by the app: [draft] as AI
 * wrote it (typed as asked), its [lines] with their status, the names of what's [missing], its
 * [bucket], and [why] it fits the request.
 */
data class RecipeIdea(
    val draft: AiRecipeDraft,
    val lines: List<DraftLine>,
    val missing: List<String>,
    val bucket: Bucket,
    val why: String? = null,
)

/**
 * A whole meal AI suggested (#398): a new [main] and its [sides], [why] it fits the request, and what
 * the whole meal is [missing] (every dish and seasoning, each item once) with the [bucket] that makes.
 */
data class MealIdea(
    val main: NewDish,
    val sides: List<MealSide>,
    val why: String?,
    val missing: List<String>,
    val bucket: Bucket,
) {
    /** No side survived checking: shown main-only, "No side suggested". */
    val noSide: Boolean get() = sides.isEmpty()
}

/**
 * A dish AI wrote for a meal idea (#398): [draft] (typed main or side, ingredient lines as checked),
 * its [lines] with their status, its [seasoning] if any, [marinateHours] for a marinated main (null
 * when AI gave none: Sous never guesses), and what it's [missing], its seasoning's included. [links]
 * is each line as it would save, parallel to [lines], null where it links to no catalog ingredient
 * (#399: left out when the dish is saved).
 */
data class NewDish(
    val draft: AiRecipeDraft,
    val lines: List<DraftLine>,
    val seasoning: MealSeasoning?,
    val marinateHours: Double?,
    val missing: List<String>,
    val links: List<RecipeIngredient?> = lines.map { null },
) {
    val name: String get() = draft.name

    /** The lines that link to nothing, as AI wrote them: left out when the dish is saved (#399). */
    val leftOut: List<String> get() = lines.indices.filter { links.getOrNull(it) == null }.map { lines[it].text }
}

/**
 * What seasons a dish of a meal idea (#398), as a 2.5 seasoning [kind] (a marinade makes the main
 * Marinated): a library one ([SeasoningIdea.FromLibrary]) or a new one to save as a trial
 * ([SeasoningIdea.New], every required line linked).
 */
data class MealSeasoning(val kind: SeasoningKind, val idea: SeasoningIdea)

/** A side of a meal idea (#398): one of the user's, or a new one. */
sealed interface MealSide {
    val name: String

    /** Why it goes with the main, in a line; null when AI gave none. */
    val reason: String?

    /** What it's missing, its seasoning's included. */
    val missing: List<String>

    /**
     * The user's side [recipeId] ("Yours"), seasoned with its 2.5 default pick [seasoningId] (last
     * used, else the one it comes with; null for none), named [seasoningName], taking [minutes]
     * (prep and cook; null when not set).
     */
    data class Yours(
        val recipeId: Long,
        override val name: String,
        override val reason: String?,
        val seasoningId: Long?,
        override val missing: List<String>,
        val seasoningName: String? = null,
        val minutes: Int? = null,
    ) : MealSide

    /** A new side ("New"). */
    data class New(val dish: NewDish, override val reason: String?) : MealSide {
        override val name: String get() = dish.name
        override val missing: List<String> get() = dish.missing
    }
}

/**
 * Asks AI for new ideas (#49 AC2-AC5, #398, design docs/design/suggest-a-meal.md).
 *
 * - **Request:** the [IdeaAsk]; the kitchen's unreserved stock ([KitchenInventory.lines]: use-soon
 *   items flagged and first), only a tie-breaker; the user's recipes of the kinds asked for (mains
 *   and sides for a meal), by name and cuisine, at most [MAX_EXISTING], for new dishes to be clearly
 *   different from. For a meal also its library sides (the picked cuisine first, at most
 *   [MAX_LIBRARY_SIDES]) and library seasonings (at most [MAX_LIBRARY_SEASONINGS]) as short
 *   references ("S1", "L1"), never ids, with [MAX_KEY_INGREDIENTS] key ingredients each, and the
 *   minutes until the next meal for the cookable-now idea's marinade.
 * - **Checking:** readiness is the app's own, never AI's: draft lines are checked with
 *   [AiDraftLines] (an unlinked line counts as missing), the user's own dishes with [Matcher]. A
 *   new dish named like a saved main, side, snack or dessert, or like an earlier dish, is dropped
 *   ([sameName]: case and plural don't count); a meal whose main is dropped is dropped whole. A side
 *   by a reference that wasn't sent, or that isn't a side, is dropped, and sides beyond what was
 *   asked are cut; a meal left with none is main-only. A seasoning that doesn't fit its dish, names
 *   a reference that wasn't sent or (new) has a required line that doesn't link is dropped, the dish
 *   kept. With a cuisine picked (#406), a dish AI says is of another ([fitsCuisine]) is dropped (a
 *   main drops its meal), and only library sides of that cuisine or none are sent. A dish's lines
 *   that repeat its new seasoning's are dropped, and its time is at least what its steps state
 *   ([StepTimes]).
 * - **Order:** by the whole idea's missing count, fewest first, ties in AI's order; at most [MAX_IDEAS].
 */
class AiRecipeIdeas @Inject constructor(
    private val router: AiRouter,
    private val catalog: CatalogRepository,
    private val kitchen: KitchenStateRepository,
    private val tags: TagRepository,
) {

    /** Whether ideas can be asked for now, and if not, why. */
    fun availability(): Flow<AiAvailability> = router.availability(AiTask.RECIPES)

    /** The name of the model that answers ("Gemini"); null when none can now. */
    fun answeringModel(): Flow<String?> = router.providers().map { statuses ->
        statuses.firstOrNull { AiTask.RECIPES in it.provider.tasks && it.availability == AiAvailability.Available }?.provider?.name
    }.distinctUntilChanged()

    /** Names of the in-stock catalog ingredients, use-soon ones first, for picking what an idea must use. */
    suspend fun inStockNames(): List<String> = KitchenInventory.lines(kitchen.computeNow()).map { it.name }

    /** Snack or dessert ideas for [ask], checked against the kitchen now. An empty list when none survive. */
    suspend fun suggest(ask: IdeaAsk): AiResult<List<RecipeIdea>> {
        require(ask.kind != IdeaKind.MEAL) { "a meal is asked for with suggestMeals" }
        val type = if (ask.kind == IdeaKind.SNACK) RecipeType.SNACK else RecipeType.DESSERT
        val state = kitchen.computeNow()
        val cuisineOf = cuisineNames(state)
        val request = baseRequest(ask, state, cuisineOf, setOf(type))
        return when (val result = router.generateRecipes(request)) {
            is AiResult.Success -> {
                val checker = AiDraftLines.of(state, catalog)
                val taken = Names(state.snapshot.recipes.filter { it.type in IDEA_TYPES }.map { it.name })
                val ideas = result.value
                    .filter { fitsCuisine(it.cuisine, ask.cuisine) && taken.add(it.name) }
                    .map { StepTimes.floor(it) }
                    .map { draft ->
                        val portions = draft.portions?.takeIf { it > 0 } ?: ask.portions
                        val check = checker.check(draft.name, type, draft.ingredientLines, portions)
                        RecipeIdea(
                            draft = draft.copy(name = draft.name.trim(), type = type, portions = portions, ingredientLines = check.texts),
                            lines = check.lines,
                            missing = check.missing,
                            bucket = Matcher.bucketOf(check.missing.size),
                            why = draft.why?.trim(),
                        )
                    }
                    .sortedBy { it.missing.size }
                    .take(MAX_IDEAS)
                AiResult.Success(ideas)
            }
            is AiResult.Failed -> result
            is AiResult.Unavailable -> result
        }
    }

    /** Whole-meal ideas for [ask] (#398), checked against the kitchen now. An empty list when none survive. */
    suspend fun suggestMeals(ask: IdeaAsk): AiResult<List<MealIdea>> {
        require(ask.kind == IdeaKind.MEAL) { "snacks and desserts are asked for with suggest" }
        val state = kitchen.computeNow()
        val snapshot = state.snapshot
        val cuisineOf = cuisineNames(state)
        val cuisineFirst = compareBy<Recipe> { recipe ->
            val names = cuisineOf(recipe.id)
            when {
                ask.cuisine != null && names.any { it.equals(ask.cuisine, ignoreCase = true) } -> 0
                names.isEmpty() -> 1
                else -> 2
            }
        }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        val library = snapshot.recipes.filter { it.libraryStatus == LibraryStatus.LIBRARY }
        // With a cuisine picked, only its sides and untagged ones: one of another cuisine never fits (#406).
        val sideRefs = library
            .filter { it.type == RecipeType.SIDE }
            .filter { side -> ask.cuisine == null || cuisineOf(side.id).let { it.isEmpty() || it.any { name -> name.equals(ask.cuisine, ignoreCase = true) } } }
            .sortedWith(cuisineFirst).take(MAX_LIBRARY_SIDES)
            .mapIndexed { index, recipe -> "S${index + 1}" to recipe }.toMap()
        val seasoningRefs = library.filter { SeasoningKind.of(it.type) != null }.sortedWith(cuisineFirst).take(MAX_LIBRARY_SEASONINGS)
            .mapIndexed { index, recipe -> "L${index + 1}" to recipe }.toMap()
        val keyIngredients = { recipe: Recipe ->
            snapshot.linesOf(recipe.id).filterNot { it.optional }.map { it.ingredient.name }.distinct().take(MAX_KEY_INGREDIENTS)
        }
        val request = baseRequest(ask, state, cuisineOf, setOf(RecipeType.MAIN, RecipeType.SIDE)).copy(
            sides = ask.sides,
            librarySides = sideRefs.map { (ref, recipe) -> LibraryDish(ref, recipe.name, cuisineOf(recipe.id).firstOrNull(), keyIngredients(recipe)) },
            librarySeasonings = seasoningRefs.map { (ref, recipe) ->
                LibrarySeasoning(ref, recipe.name, cuisineOf(recipe.id).firstOrNull(), keyIngredients(recipe), SeasoningKind.of(recipe.type))
            },
            minutesToNextMeal = minutesToNextMeal(state),
        )
        val meals = when (val result = router.generateMeals(request)) {
            is AiResult.Success -> result.value
            is AiResult.Failed -> return result
            is AiResult.Unavailable -> return result
        }
        val checking = MealChecking(state, AiDraftLines.of(state, catalog), ask, sideRefs, seasoningRefs)
        val ideas = meals.mapNotNull(checking::check)
            .sortedBy { it.missing.size }
            .take(MAX_IDEAS)
        return AiResult.Success(ideas)
    }

    /** The request's common part: [ask], the kitchen, and the user's recipes of [types] to stay different from. */
    private fun baseRequest(ask: IdeaAsk, state: KitchenState, cuisineOf: (Long) -> List<String>, types: Set<RecipeType>) =
        RecipeIdeasRequest(
            kind = ask.kind,
            cuisine = ask.cuisine,
            maxMinutes = ask.maxMinutes,
            portions = ask.portions,
            mustUse = ask.mustUse,
            inventory = KitchenInventory.lines(state),
            existing = state.snapshot.recipes
                .filter { it.type in types && it.libraryStatus != LibraryStatus.DISCARDED }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                .take(MAX_EXISTING)
                .map { ExistingRecipe(it.name, cuisineOf(it.id).firstOrNull()) },
        )

    /** Each recipe's cuisine names, sorted. */
    private suspend fun cuisineNames(state: KitchenState): (Long) -> List<String> {
        val names = tags.observeCuisines().first().associate { it.id to it.name }
        return { id -> state.snapshot.cuisinesOf(id).mapNotNull { names[it] }.sorted() }
    }

    /**
     * Minutes from now until the next of today's lunch (noon) and dinner (the dinner time in
     * Settings); 0 when both have passed (eating now).
     */
    private fun minutesToNextMeal(state: KitchenState): Int {
        val snapshot = state.snapshot
        val now = snapshot.now.atZone(snapshot.zone)
        return MealType.entries
            .map { snapshot.today.atTime(MarinadeTiming.mealTime(snapshot.settings, it)).atZone(snapshot.zone) }
            .filter { it.isAfter(now) }
            .minOfOrNull { Duration.between(now, it).toMinutes().toInt() } ?: 0
    }

    /** Checks AI's meals for one request (#398), dropping repeats across them. */
    private class MealChecking(
        private val state: KitchenState,
        private val checker: AiDraftLines,
        private val ask: IdeaAsk,
        private val sideRefs: Map<String, Recipe>,
        private val seasoningRefs: Map<String, Recipe>,
    ) {
        private val snapshot = state.snapshot

        /** Saved mains, sides, snacks and desserts, and every new dish kept so far. */
        private val taken = Names(snapshot.recipes.filter { it.type in IDEA_TYPES }.map { it.name })

        /** Saved seasonings by type, and every new one kept so far. */
        private val takenSeasonings = mutableMapOf<RecipeType, Names>()

        fun check(meal: AiMealDraft): MealIdea? {
            if (!fitsCuisine(meal.main.cuisine, ask.cuisine) || !taken.add(meal.main.name)) return null
            val main = newDish(meal.main, RecipeType.MAIN, meal.mainSeasoning, meal.marinateHours)
            val chosen = mutableSetOf<Long>()
            val sides = meal.sides.mapNotNull { side ->
                when (side) {
                    is AiSideDraft.Existing -> yours(side, chosen)
                    is AiSideDraft.New -> if (fitsCuisine(side.draft.cuisine, ask.cuisine) && taken.add(side.draft.name)) {
                        MealSide.New(newDish(side.draft, RecipeType.SIDE, side.seasoning, hours = null), side.reason?.trim())
                    } else {
                        null
                    }
                }
            }.take(ask.sides.max)
            val missing = (main.missing + sides.flatMap { it.missing }).distinctBy { it.lowercase() }
            return MealIdea(main, sides, meal.why?.trim(), missing, Matcher.bucketOf(missing.size))
        }

        /** The user's side AI named, by a sent reference or a sent side's exact name; null if neither, or already in the meal. */
        private fun yours(side: AiSideDraft.Existing, chosen: MutableSet<Long>): MealSide.Yours? {
            val key = side.ref.trim()
            val recipe = sideRefs.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value
                ?: sideRefs.values.firstOrNull { it.name.trim().equals(key, ignoreCase = true) }
                ?: return null
            if (snapshot.recipe(recipe.id)?.type != RecipeType.SIDE || !chosen.add(recipe.id)) return null
            val seasoningId = SeasoningPicker.defaultPick(snapshot, state.simulation, recipe.id, ask.portions)?.recipe?.id
            val match = Matcher.match(snapshot, state.simulation, recipe.id, ask.portions, seasoningId = seasoningId)
            return MealSide.Yours(
                recipeId = recipe.id,
                name = recipe.name,
                reason = side.reason?.trim(),
                seasoningId = seasoningId,
                missing = match?.missing.orEmpty().map { it.name },
                seasoningName = seasoningId?.let { snapshot.recipe(it)?.name },
                minutes = recipe.prepMinutes.plusOrNull(recipe.cookMinutes),
            )
        }

        private fun newDish(draft: AiRecipeDraft, type: RecipeType, seasoning: AiDishSeasoningDraft?, hours: Double?): NewDish {
            val portions = draft.portions?.takeIf { it > 0 } ?: ask.portions
            val name = draft.name.trim()
            val seasoned = seasoning?.let { seasoningOf(it, type, portions, hours) }
            val check = checker.check(name, type, draft.ingredientLines, portions).let { full ->
                val own = (seasoned?.first?.idea as? SeasoningIdea.New)?.let { repeats(full, it) }.orEmpty()
                if (own.isEmpty()) full else checker.check(name, type, full.texts.filterIndexed { index, _ -> index !in own }, portions)
            }
            return NewDish(
                draft = StepTimes.floor(draft).copy(name = name, type = type, portions = portions, ingredientLines = check.texts),
                lines = check.lines,
                seasoning = seasoned?.first,
                marinateHours = hours?.takeIf { seasoned?.first?.kind == SeasoningKind.MARINADE },
                missing = (check.missing + seasoned?.second.orEmpty()).distinctBy { it.lowercase() },
                links = check.links,
            )
        }

        /**
         * The lines of a dish's [check] that repeat a line of its new [seasoning] (#406): the same
         * text, or the same ingredient in the same amount. Garlic in both, in different amounts, stays.
         */
        private fun repeats(check: DraftCheck, seasoning: SeasoningIdea.New): Set<Int> {
            val texts = seasoning.save.map { tidy(it.originalText) }.toSet()
            val amounts = seasoning.save.map { Triple(it.ingredientId, it.amount, it.unit?.lowercase()) }.toSet()
            return check.texts.indices.filterTo(mutableSetOf()) { index ->
                val link = check.links.getOrNull(index)
                tidy(check.texts[index]) in texts || (link != null && Triple(link.ingredientId, link.amount, link.unit?.lowercase()) in amounts)
            }
        }

        private fun tidy(text: String) = text.trim().lowercase().replace(Regex("\\s+"), " ")

        /** [seasoning] checked for a dish of [type]: what it is and what it's missing; null when dropped. */
        private fun seasoningOf(
            seasoning: AiDishSeasoningDraft,
            type: RecipeType,
            portions: Int,
            hours: Double?,
        ): Pair<MealSeasoning, List<String>>? {
            val kind = fit(seasoning.kind, type) ?: return null
            return when (seasoning) {
                is AiDishSeasoningDraft.Library -> {
                    val key = seasoning.ref.trim()
                    val recipe = seasoningRefs.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value
                        ?: seasoningRefs.values.firstOrNull { it.name.trim().equals(key, ignoreCase = true) }
                        ?: return null
                    if (recipe.type != kind.type) return null
                    val missing = Matcher.match(snapshot, state.simulation, recipe.id, portions)?.missing.orEmpty().map { it.name }
                    MealSeasoning(kind, SeasoningIdea.FromLibrary(recipe.id, recipe.name, reason = null)) to missing
                }
                is AiDishSeasoningDraft.New -> {
                    val draft = seasoning.draft.copy(type = kind.type)
                    val name = draft.name.trim()
                    val names = takenSeasonings.getOrPut(kind.type) { Names(snapshot.recipes.filter { it.type == kind.type }.map { it.name }) }
                    if (!names.add(name)) return null
                    val check = checker.check(name, kind.type, draft.ingredientLines, portions)
                    if (!check.linked || !check.requiredLinked) return null
                    val keep = check.texts.indices.filter { check.links[it] != null }
                    val idea = SeasoningIdea.New(
                        draft = draft.copy(name = name, ingredientLines = keep.map { check.texts[it] }),
                        reason = null,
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
                        marinateHours = hours?.takeIf { kind == SeasoningKind.MARINADE },
                    )
                    MealSeasoning(kind, idea) to check.missing
                }
            }
        }

        /**
         * [kind] as it seasons a dish of [type] (a rub on a side is its seasoning, a seasoning on a
         * main its rub: the same Spice rub recipes); null when it doesn't season one (a dressing on a main).
         */
        private fun fit(kind: SeasoningKind, type: RecipeType): SeasoningKind? = when (type) {
            RecipeType.MAIN -> when (kind) {
                SeasoningKind.RUB, SeasoningKind.SEASONING -> SeasoningKind.RUB
                SeasoningKind.MARINADE, SeasoningKind.SAUCE -> kind
                SeasoningKind.GLAZE, SeasoningKind.DRESSING -> null
            }
            else -> when (kind) {
                SeasoningKind.RUB, SeasoningKind.SEASONING -> SeasoningKind.SEASONING
                SeasoningKind.GLAZE, SeasoningKind.DRESSING, SeasoningKind.SAUCE -> kind
                SeasoningKind.MARINADE -> null
            }
        }
    }

    /** Dish names taken so far, compared with [sameName]. */
    private class Names(names: List<String>) {
        private val keys = names.flatMap(::variants).toMutableSet()

        /** Adds [name] and returns true, unless it is blank or matches a name taken already. */
        fun add(name: String): Boolean {
            val forms = variants(name)
            if (name.isBlank() || forms.any { it in keys }) return false
            keys += forms
            return true
        }
    }

    companion object {
        /** At most this many ideas are shown (#49 AC4). */
        const val MAX_IDEAS = 3

        /** The most saved recipe names sent, for new dishes to be clearly different from. */
        const val MAX_EXISTING = 100

        /** The most library sides sent with a meal request (#398). */
        const val MAX_LIBRARY_SIDES = 30

        /** The most library seasonings sent with a meal request (#398). */
        const val MAX_LIBRARY_SEASONINGS = 40

        /** The most key ingredients sent per library side or seasoning. */
        const val MAX_KEY_INGREDIENTS = 6

        /** The types a suggested dish could repeat. */
        private val IDEA_TYPES = setOf(RecipeType.MAIN, RecipeType.SIDE, RecipeType.SNACK, RecipeType.DESSERT)

        /**
         * Whether [a] and [b] name the same dish (#398, AC5): the same ignoring case, spacing and a
         * plural ending ("Kimchi pancakes" and "kimchi pancake", "Tomatoes" and "tomato").
         */
        fun sameName(a: String, b: String): Boolean = variants(a).any { it in variants(b) }

        /**
         * Whether a dish AI says is of [stated] cuisine fits the [picked] one (#406): always with no
         * cuisine picked, or none stated (not trusted to be wrong); else when it names the picked
         * cuisine as a word, ignoring case ("Korean", "korean street food"), not another ("Japanese").
         */
        fun fitsCuisine(stated: String?, picked: String?): Boolean {
            if (picked.isNullOrBlank() || stated.isNullOrBlank()) return true
            return Regex("\\b${Regex.escape(picked.trim().lowercase())}\\b").containsMatchIn(stated.lowercase())
        }

        /** [name] lowercased with its spacing tidied, and that without a plural "s" or "es". */
        private fun variants(name: String): Set<String> {
            val tidy = name.trim().lowercase().replace(Regex("\\s+"), " ")
            return setOf(tidy, tidy.removeSuffix("s"), tidy.removeSuffix("es")).filterTo(mutableSetOf()) { it.isNotEmpty() }
        }
    }
}

/** This and [other] added up; null when neither is set. */
private fun Int?.plusOrNull(other: Int?): Int? = if (this == null && other == null) null else (this ?: 0) + (other ?: 0)
