package com.asmahood.sous.ai

import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.search.IngredientName

/*
 * Ask Sous (#353): a short cooking chat. The caller keeps the conversation (it's never stored) and
 * sends it whole each time, with a compact [KitchenContext]; the reply is text plus up to
 * [ChatReply.MAX_CARDS] cards. Drafts only: nothing here writes to the database.
 */

/** One message of the conversation. */
data class ChatTurn(val role: Role, val text: String) {
    enum class Role { USER, ASSISTANT }

    companion object {
        fun user(text: String) = ChatTurn(Role.USER, text)

        fun assistant(text: String) = ChatTurn(Role.ASSISTANT, text)
    }
}

/** The conversation so far, ending with the user's new message, and the kitchen it's about. */
data class ChatRequest(val turns: List<ChatTurn>, val kitchen: KitchenContext) {
    init {
        require(turns.lastOrNull()?.role == ChatTurn.Role.USER) { "the last turn must be the user's" }
    }
}

/**
 * What the chat knows about the kitchen. Minimal data: names, amounts, types and cuisines; no ids,
 * dates, ratings, history or anything about the user.
 */
data class KitchenContext(
    /** In-stock items, use-soon ones first (see [KitchenInventory.lines]). */
    val inStock: List<InventoryLine>,
    /** The user's mains, sides, snacks and desserts. */
    val recipes: List<KitchenRecipe>,
    /** The user's rubs, marinades, glazes and dressings. */
    val seasonings: List<KitchenRecipe>,
    /** The catalog's cuisine names, for a [ChatCard.Compose]. */
    val cuisines: List<String>,
)

/** One of the user's recipes, as the chat sees it. */
data class KitchenRecipe(
    val name: String,
    val type: RecipeType,
    val cuisine: String? = null,
    /** How many ingredients the app's matcher says are missing now (0: ready); null when not matched. */
    val missing: Int? = null,
)

/** The chat's answer: [text] and up to [MAX_CARDS] [cards]. */
data class ChatReply(val text: String, val cards: List<ChatCard> = emptyList()) {

    /**
     * This reply as a turn for the next request: the text, then a line per card, so a follow-up
     * ("make it spicier") can see the recipe it refers to.
     */
    fun asTurn(): ChatTurn = ChatTurn.assistant(
        buildString {
            append(text)
            cards.forEach { card ->
                append('\n')
                append(
                    when (card) {
                        is ChatCard.MyRecipe -> "[Card: my recipe ${card.name}]"
                        is ChatCard.NewRecipe -> "[Card: new recipe ${describe(card.draft)}]"
                        is ChatCard.Seasoning -> "[Card: ${card.kind.word} ${describe(card.draft)}]"
                        is ChatCard.Compose -> "[Card: compose a meal: ${card.cuisine}]"
                    },
                )
            }
        },
    )

    /**
     * Cards checked against [kitchen]: a [ChatCard.MyRecipe] must name one of the user's recipes or
     * seasonings, exactly or confidently (the same words ignoring case, accents, punctuation and
     * plurals, and only one recipe so), and takes its spelling; a [ChatCard.Compose] must name a catalog cuisine and takes
     * its spelling; an untyped new recipe is a main (a main, side, snack or dessert stays a new recipe), and a rub, marinade, glaze or dressing sent as
     * a new recipe is a [ChatCard.Seasoning]; a seasoning card must save as its kind's type. Others are dropped; at most [MAX_CARDS] are kept.
     */
    fun fitTo(kitchen: KitchenContext): ChatReply {
        val all = kitchen.recipes + kitchen.seasonings
        val mine = all.associateBy { it.name.key() }
        val resolve = { name: String ->
            mine[name.key()] ?: all.filter { IngredientName.same(it.name, name) }.singleOrNull()
        }
        val cuisines = kitchen.cuisines.associateBy { it.key() }
        val kept = cards.mapNotNull { card ->
            when (card) {
                is ChatCard.MyRecipe -> resolve(card.name)?.let { ChatCard.MyRecipe(it.name) }
                is ChatCard.Compose -> cuisines[card.cuisine.key()]?.let { ChatCard.Compose(it) }
                is ChatCard.NewRecipe -> when (card.draft.type) {
                    null -> ChatCard.NewRecipe(card.draft.copy(type = RecipeType.MAIN))
                    RecipeType.MAIN, RecipeType.SIDE, RecipeType.SNACK, RecipeType.DESSERT -> card
                    else -> ChatCard.Seasoning(card.draft)
                }
                is ChatCard.Seasoning -> card.takeIf { it.draft.type == it.kind.type }
            }
        }
        return copy(cards = kept.take(MAX_CARDS))
    }

    companion object {
        /** At most this many cards per reply. */
        const val MAX_CARDS = 3

        private fun String.key() = trim().lowercase()

        private fun describe(draft: AiRecipeDraft): String = buildString {
            append(draft.name)
            append(": ")
            append(draft.ingredientLines.joinToString("; "))
            if (draft.steps.isNotEmpty()) append(". Steps: ").append(draft.steps.joinToString(" "))
        }
    }
}

/** Something the chat suggests that the screen can show and act on. */
sealed interface ChatCard {
    /** One of the user's own recipes, by name; the screen adds the app's own readiness. */
    data class MyRecipe(val name: String) : ChatCard

    /** A new main, side, snack or dessert (#371) to save through the recipe form (source AI), as its type. */
    data class NewRecipe(val draft: AiRecipeDraft) : ChatCard

    /**
     * A new rub, marinade, seasoning, glaze or dressing (#367): its [kind] as AI named it, which
     * [AiRecipeDraft.type] saves as ([SeasoningKind.type]; a side's seasoning is a Spice rub).
     */
    data class Seasoning(
        val draft: AiRecipeDraft,
        val kind: SeasoningKind = draft.type?.let { SeasoningKind.of(it) } ?: SeasoningKind.RUB,
    ) : ChatCard

    /** Compose a meal in [cuisine]. */
    data class Compose(val cuisine: String) : ChatCard
}
