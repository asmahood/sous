package com.asmahood.sous.ui.asksous

import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.ChatCard
import com.asmahood.sous.ai.ChatReply
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.kitchen.KitchenState
import com.asmahood.sous.data.kitchen.KitchenStateRepository
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.Matcher
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.recipes.AiDraftLines
import com.asmahood.sous.ui.recipes.DraftLine
import javax.inject.Inject
import kotlinx.coroutines.flow.first

/** A card in an Ask Sous reply, checked against the kitchen by the app (#356): readiness is never AI's. */
sealed interface AskCard {
    /** The [ChatCard] it shows, for the reply kept in the conversation. */
    val card: ChatCard

    /**
     * One of the user's recipes: [recipeId], with the Matcher's [bucket] and the names of what's
     * [missing]; [bucket] is null when it isn't matched (it should always be).
     */
    data class MyRecipe(
        override val card: ChatCard.MyRecipe,
        val recipeId: Long,
        val name: String,
        val type: RecipeType,
        val bucket: Bucket?,
        val missing: List<String>,
    ) : AskCard

    /**
     * A new main, side, snack or dessert (its [type], #371): [draft] as AI wrote it, with its lines merged and its [portions] set; its
     * [lines] with their stock status, the names of what's [missing] and its [bucket]; [cuisine] is
     * AI's cuisine when it's a catalog one (as the catalog spells it).
     */
    data class NewRecipe(
        override val card: ChatCard.NewRecipe,
        val draft: AiRecipeDraft,
        val portions: Int,
        val cuisine: String?,
        val bucket: Bucket,
        val missing: List<String>,
        val lines: List<DraftLine>,
    ) : AskCard {
        val type: RecipeType get() = draft.type ?: RecipeType.MAIN
    }

    /**
     * A new rub, marinade, seasoning, glaze or dressing (its [kind], #367) at [portions], with its
     * [lines]' stock status and what's [missing]; [cuisine] as for [NewRecipe].
     */
    data class Seasoning(
        override val card: ChatCard.Seasoning,
        val draft: AiRecipeDraft,
        val portions: Int,
        val cuisine: String?,
        val missing: List<String>,
        val lines: List<DraftLine>,
    ) : AskCard {
        val kind: SeasoningKind get() = card.kind

        /** What it saves as: the kind's type (a side's seasoning is a Spice rub, #364). */
        val type: RecipeType get() = kind.type
        val suits: List<Protein> get() = draft.suits.filter { it != Protein.NONE }.sortedBy { it.ordinal }
    }

    /** Compose a meal in catalog cuisine [cuisineId] ([cuisine]). */
    data class Compose(override val card: ChatCard.Compose, val cuisineId: Long, val cuisine: String) : AskCard
}

/**
 * Checks an Ask Sous reply's cards against the kitchen now, with the app's own matching (#356):
 * once, when the reply arrives.
 */
class AskSousCards @Inject constructor(
    private val kitchen: KitchenStateRepository,
    private val catalog: CatalogRepository,
    private val tags: TagRepository,
) {

    suspend fun resolve(reply: ChatReply): List<AskCard> {
        if (reply.cards.isEmpty()) return emptyList()
        val state = kitchen.computeNow()
        return of(reply.cards, state, AiDraftLines.of(state, catalog), tags.observeCuisines().first())
    }

    companion object {
        /**
         * [cards] checked against [state]:
         * - a [ChatCard.MyRecipe] names a saved recipe (any type; [ChatReply.fitTo] gave it the saved
         *   spelling) and takes its bucket and missing ingredients from [KitchenState.matches];
         * - a [ChatCard.NewRecipe] is checked with [checker] at its portions (else [KitchenState.portions]),
         *   its bucket [Matcher.bucketOf] what counts as missing; one named like a saved recipe shows
         *   that recipe instead;
         * - a [ChatCard.Seasoning] is checked with [checker] at [KitchenState.portions];
         * - a [ChatCard.Compose] takes its cuisine's id from [cuisines].
         * A card that names nothing saved (a recipe or cuisine since deleted) is dropped, and so is a
         * second card for the same saved recipe.
         */
        fun of(cards: List<ChatCard>, state: KitchenState, checker: AiDraftLines, cuisines: List<Cuisine>): List<AskCard> {
            val saved = state.snapshot.recipes.associateBy { it.name.trim().lowercase() }
            val cuisineIds = cuisines.associateBy { it.name.trim().lowercase() }
            val shown = mutableSetOf<Long>()
            val catalogCuisine = { draft: AiRecipeDraft -> draft.cuisine?.let { cuisineIds[it.trim().lowercase()]?.name } }

            fun mine(name: String, card: ChatCard.MyRecipe): AskCard? {
                val recipe = saved[name.trim().lowercase()] ?: return null
                if (!shown.add(recipe.id)) return null
                val match = state.matches[recipe.id]
                return AskCard.MyRecipe(
                    card = card,
                    recipeId = recipe.id,
                    name = recipe.name,
                    type = recipe.type,
                    bucket = match?.bucket,
                    missing = match?.missing.orEmpty().map { it.name },
                )
            }

            return cards.mapNotNull { card ->
                when (card) {
                    is ChatCard.MyRecipe -> mine(card.name, card)
                    is ChatCard.NewRecipe -> {
                        val name = card.draft.name.trim()
                        if (name.lowercase() in saved) {
                            mine(name, ChatCard.MyRecipe(saved.getValue(name.lowercase()).name))
                        } else {
                            val type = card.draft.type ?: RecipeType.MAIN
                            val portions = card.draft.portions?.takeIf { it > 0 } ?: state.portions
                            val check = checker.check(name, type, card.draft.ingredientLines, portions)
                            AskCard.NewRecipe(
                                card = card,
                                draft = card.draft.copy(name = name, type = type, portions = portions, ingredientLines = check.texts),
                                portions = portions,
                                cuisine = catalogCuisine(card.draft),
                                bucket = Matcher.bucketOf(check.missing.size),
                                missing = check.missing,
                                lines = check.lines,
                            )
                        }
                    }
                    is ChatCard.Seasoning -> {
                        val type = card.kind.type
                        val check = checker.check(card.draft.name.trim(), type, card.draft.ingredientLines, state.portions)
                        AskCard.Seasoning(
                            card = card,
                            draft = card.draft.copy(name = card.draft.name.trim(), type = type, ingredientLines = check.texts),
                            portions = state.portions,
                            cuisine = catalogCuisine(card.draft),
                            missing = check.missing,
                            lines = check.lines,
                        )
                    }
                    is ChatCard.Compose -> cuisineIds[card.cuisine.trim().lowercase()]?.let { AskCard.Compose(card, it.id, it.name) }
                }
            }
        }
    }
}
