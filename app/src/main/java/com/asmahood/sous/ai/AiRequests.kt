package com.asmahood.sous.ai

import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning

/*
 * What a feature sends to AI. Minimal data: ingredient names and amounts, recipe text and the
 * user's constraints only; no ids, history, ratings or anything else about the user.
 */

/** An ingredient by name, with an amount when it matters. */
data class IngredientAmount(
    val name: String,
    /** Null for "to taste" or unknown. */
    val amount: Double? = null,
    val unit: String? = null,
)

/** Substitutes for [missing] in [recipeName], chosen from [inStock] only (#50). */
data class SubstituteRequest(
    val missing: IngredientAmount,
    val recipeName: String,
    val dishRole: DishRole,
    /** Names of the catalog ingredients in stock. */
    val inStock: List<String>,
    /** At most this many suggestions. */
    val maxSuggestions: Int = 3,
)

/**
 * What seasons a dish, as AI is asked for it and names it (#51, #367, #390): a main's [RUB] or
 * [MARINADE], a side's [SEASONING], [GLAZE] or [DRESSING], or either's [SAUCE]. [type] is what it
 * saves as: a side's seasoning reuses Spice rub recipes (#364). [word] is how prompts and AI write it.
 */
enum class SeasoningKind(val type: RecipeType, val word: String, val plural: String) {
    RUB(RecipeType.SPICE_RUB, "rub", "spice rubs"),
    MARINADE(RecipeType.MARINADE, "marinade", "marinades"),
    SEASONING(RecipeType.SPICE_RUB, "seasoning", "seasonings"),
    GLAZE(RecipeType.GLAZE, "glaze", "glazes"),
    DRESSING(RecipeType.DRESSING, "dressing", "dressings"),
    SAUCE(RecipeType.SAUCE, "sauce", "sauces"),
    ;

    /** Whether this seasons a side (a seasoning, glaze or dressing) rather than a main. */
    val forSide: Boolean get() = this == SEASONING || this == GLAZE || this == DRESSING

    companion object {
        /** The kind a dish seasoned as [seasoning] asks for; null for [Seasoning.NONE]. */
        fun of(seasoning: Seasoning): SeasoningKind? = when (seasoning) {
            Seasoning.NONE -> null
            Seasoning.RUBBED -> RUB
            Seasoning.MARINATED -> MARINADE
            Seasoning.SEASONED -> SEASONING
            Seasoning.GLAZED -> GLAZE
            Seasoning.DRESSED -> DRESSING
            Seasoning.SAUCED -> SAUCE
        }

        /** The kind for a recipe of [type] (a rub is a [RUB]); null for a main, side, snack or dessert. */
        fun of(type: RecipeType): SeasoningKind? = when (type) {
            RecipeType.SPICE_RUB -> RUB
            RecipeType.MARINADE -> MARINADE
            RecipeType.GLAZE -> GLAZE
            RecipeType.DRESSING -> DRESSING
            RecipeType.SAUCE -> SAUCE
            RecipeType.MAIN, RecipeType.SIDE, RecipeType.SNACK, RecipeType.DESSERT -> null
        }

        /** The kind AI wrote as [word] ("glaze", "dry rub", "Dressings"); null if it names none. */
        fun fromWord(word: String): SeasoningKind? = when (word.lowercase().replace('_', ' ').trim().removeSuffix("s")) {
            "rub", "spice rub", "dry rub" -> RUB
            "marinade" -> MARINADE
            "seasoning" -> SEASONING
            "glaze" -> GLAZE
            "dressing" -> DRESSING
            "sauce" -> SAUCE
            else -> null
        }
    }
}

/** Rub, marinade, seasoning, glaze, dressing or sauce ideas for a base recipe (#51, #367, #390). */
data class RubRequest(
    val protein: Protein?,
    val baseCuisine: String?,
    /** A cuisine the user chose for the ideas, if any. */
    val chosenCuisine: String?,
    /** Names of the spices and staples in stock. */
    val inStock: List<String>,
    /** The user's recipes of [type] already, so ideas don't repeat them. */
    val avoidNames: List<String>,
    /** Which kind to suggest. */
    val kind: SeasoningKind = SeasoningKind.RUB,
    /** The portions the amounts are for; null when not said. */
    val portions: Int? = null,
) {
    /** The recipe type the ideas save as. */
    val type: RecipeType get() = kind.type
}

/** Of [drafts], the type asked for only (untyped counts as it), without the ones the user already has. */
internal fun RubRequest.keepAsked(drafts: List<AiRecipeDraft>): List<AiRecipeDraft> {
    val avoid = avoidNames.map { it.trim().lowercase() }.toSet()
    return drafts
        .map { if (it.type == null) it.copy(type = type) else it }
        .filter { it.type == type }
        .filterNot { it.name.trim().lowercase() in avoid }
}

/**
 * The dish Ask AI in the seasoning picker seasons (#390, design section 6): its [name] (which often
 * says the cut: "Whole roast chicken"), main [protein], [cuisine], the [kind] of seasoning asked
 * for, the [portions] amounts are for, and its [method] steps, which say how it's cooked.
 */
data class SeasoningDish(
    val name: String,
    val protein: Protein?,
    val cuisine: String?,
    val kind: SeasoningKind,
    val portions: Int,
    val method: List<String>,
    /** Whether the dish already has a marinate time, so a new marinade's hours aren't needed. */
    val hasMarinateTime: Boolean,
)

/**
 * One of the user's library seasonings sent with a [SeasoningIdeasRequest]: [ref] is a short
 * reference ("L3") AI answers with, never a database id; its [name], [cuisine] and a few
 * [ingredients] by name.
 */
data class LibrarySeasoning(
    val ref: String,
    val name: String,
    val cuisine: String?,
    val ingredients: List<String>,
    /** What it is, for a list of several kinds (#398, meal ideas); null when the request asks for one kind. */
    val kind: SeasoningKind? = null,
)

/**
 * Ask AI in the seasoning picker (#390): up to 3 options for [dish], each one of its [library]
 * seasonings that suits it, or a new one made mostly from [inStock]; never one of [avoidNames]
 * (the ones already used with the dish).
 */
data class SeasoningIdeasRequest(
    val dish: SeasoningDish,
    val library: List<LibrarySeasoning>,
    /** Names of the spices and staples in stock. */
    val inStock: List<String>,
    val avoidNames: List<String>,
)

/** A kitchen item by name, flagged when it should be used soon. */
data class InventoryLine(
    val name: String,
    val amount: Double? = null,
    val unit: String? = null,
    val useSoon: Boolean = false,
)

/** What Suggest something new asks for (#398): a whole meal (a new main plus sides), a snack or a dessert. */
enum class IdeaKind { MEAL, SNACK, DESSERT }

/** How many sides a meal idea has (#398): one, two, or [ANY] (AI picks one or two). */
enum class SidesWanted(val min: Int, val max: Int) {
    ONE(1, 1),
    TWO(2, 2),
    ANY(1, 2),
}

/** One of the user's recipes, by [name] and [cuisine], that a new idea must be clearly different from (#398). */
data class ExistingRecipe(val name: String, val cuisine: String?)

/**
 * One of the user's library sides sent with a meal [RecipeIdeasRequest] (#398): [ref] is a short
 * reference ("S1") AI answers with, never a database id; its [name], [cuisine] and a few
 * [ingredients] by name.
 */
data class LibraryDish(
    val ref: String,
    val name: String,
    val cuisine: String?,
    val ingredients: List<String>,
)

/**
 * New recipe ideas (#49, #398): a whole meal, a snack or a dessert ([kind]), true to the [cuisine]
 * and the user's other picks first, the [inventory] only a tie-breaker.
 */
data class RecipeIdeasRequest(
    val kind: IdeaKind,
    val cuisine: String?,
    /** For a meal, the whole meal ready, its dishes cooked side by side. */
    val maxMinutes: Int?,
    val portions: Int,
    val mustUse: List<String>,
    val inventory: List<InventoryLine>,
    /** The user's recipes of the kinds asked for: new dishes must be clearly different from them. */
    val existing: List<ExistingRecipe>,
    /** For a meal: how many sides. */
    val sides: SidesWanted = SidesWanted.ANY,
    /** For a meal: the user's library sides, which AI may use by reference. */
    val librarySides: List<LibraryDish> = emptyList(),
    /** For a meal: the user's library rubs, marinades, glazes, dressings and sauces, each with its [LibrarySeasoning.kind]. */
    val librarySeasonings: List<LibrarySeasoning> = emptyList(),
    /** Minutes until the next meal, so the cookable-now idea avoids longer marinades; 0 when eating now, null when not known. */
    val minutesToNextMeal: Int? = null,
)

/** A recipe read from photos of its pages (#17). */
class PhotoExtractRequest(
    /** JPEG bytes of each page, in order, already downscaled. */
    val pages: List<ByteArray>,
)

/**
 * A dish of a meal cooked now, for an AI cooking plan (#396): [ref] is a short reference ("D1") AI
 * answers with, never a database id. [ingredients] are its checklist lines as text ("200 g rice");
 * [steps] its own steps; [seasonings] the rub, marinade, glaze and so on whose steps come first.
 */
data class CookPlanDish(
    val ref: String,
    val name: String,
    val role: DishRole,
    val ingredients: List<String>,
    val steps: List<String>,
    val prepMinutes: Int?,
    val cookMinutes: Int?,
    /** Minutes the user said the dish takes, for this meal only, in place of the recipe's; null when not said. */
    val enteredMinutes: Int? = null,
    /** Made ahead or a leftover: only reheated. */
    val reheatOnly: Boolean = false,
    val seasonings: List<CookPlanSeasoning> = emptyList(),
)

/** A dish's seasoning in a [CookPlanDish]: its [kind] as prompts write it ("marinade"), [name] and [steps]. */
data class CookPlanSeasoning(val kind: String, val name: String, val steps: List<String>)

/**
 * An AI cooking plan for [dishes] (#396, design section 4): a short timed plan so everything is
 * ready together in [minutesUntilEat] minutes (0 when eating now).
 */
data class CookPlanRequest(
    val dishes: List<CookPlanDish>,
    val minutesUntilEat: Int,
)
