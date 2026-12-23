package com.asmahood.sous.ai

import com.asmahood.sous.engine.importer.ImportedComponent
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType

/*
 * What AI gives back: drafts, never saved as they are. The app checks each one with its own
 * matching (catalog linker, Matcher) and the user saves it, labelled source AI.
 *
 * Providers ask for these JSON shapes and read them with [AiDraftParser]:
 *
 * Recipes (ideas, rubs and marinades, a recipe from photos):
 * ```
 * {"recipes": [{
 *   "name": "Smoky black bean tacos", "description": "…", "type": "main",
 *   "prep_minutes": 10, "cook_minutes": 20, "portions": 2,
 *   "ingredients": ["400 g black beans", "1 tsp smoked paprika"],
 *   "steps": ["Warm the beans…", "…"],
 *   "suits": ["chicken", "pork"], "cuisine": "Mexican",
 *   "confidence": {"name": 0.9, "times": 0.5, "portions": 0.4, "ingredients": [0.9, 0.3]}
 * }]}
 * ```
 * A main or side whose source lists its own rub, marinade, sauce, glaze or dressing apart (#391) may
 * also carry it, its lines left out of `ingredients`:
 * `"component": {"kind": "marinade", "name": "…", "ingredients": […], "steps": […], "marinate_hours": 2}`.
 *
 * `type` is one of main, side, rub, marinade. Times come as `prep_minutes` and `cook_minutes`, or as
 * `minutes` (the total) when a source gives only a total. `confidence` is optional: 0..1 per field,
 * `times` for the times as a whole, and for `ingredients` a list parallel to the lines.
 *
 * Substitutes, each one or more in-stock ingredients together, with amounts for an amount of the
 * missing ingredient:
 * ```
 * {"substitutes": [{"for": "1 cup", "parts": [{"ingredient": "Milk", "amount": "1 cup"},
 *   {"ingredient": "Lemon juice", "amount": "1 tbsp"}], "note": "a little thinner"}]}
 * ```
 * A single ingredient may also come as `{"ingredient": "Greek yogurt", "ratio": 1.0, "note": "…"}`,
 * where `ratio` is substitute per unit of the original, in the original's unit.
 *
 * Seasoning options for a dish (#390), each a library seasoning by its reference or a new recipe in
 * the recipe shape above, with a one-line reason and, for a new marinade, hours for this dish:
 * ```
 * {"options": [{"library": "L3", "reason": "…"},
 *   {"recipe": {…, "type": "marinade"}, "reason": "…", "marinate_hours": 4}]}
 * ```
 *
 * A cooking plan (#396): timed lines, each [minutes_before] the eat time, about one dish by its
 * reference ("D1") or none:
 * ```
 * {"lines": [{"minutes_before": 45, "dish": "D1", "text": "Preheat the oven to 220°C."}]}
 * ```
 *
 * A chat reply (#354, see AiChat.kt), its recipes in the recipe shape above:
 * ```
 * {"text": "…", "cards": [{"kind": "my_recipe", "name": "…"}, {"kind": "new_recipe", "recipe": {…}},
 *   {"kind": "seasoning", "recipe": {…, "type": "rub"}}, {"kind": "compose", "cuisine": "…"}]}
 * ```
 */

/** A recipe drafted by AI. Ingredient lines are text; the app's linker matches them to the catalog. */
data class AiRecipeDraft(
    val name: String,
    val description: String? = null,
    val type: RecipeType? = null,
    /** Total time in minutes, for a source that gives only a total; see [prepMinutes] and [cookMinutes]. */
    val minutes: Int? = null,
    /** Prep time in minutes, when given apart from the cook time. */
    val prepMinutes: Int? = null,
    /** Cook time in minutes, when given apart from the prep time. */
    val cookMinutes: Int? = null,
    val portions: Int? = null,
    val ingredientLines: List<String>,
    val steps: List<String> = emptyList(),
    /** For a rub or marinade: the proteins it suits. */
    val suits: Set<Protein> = emptySet(),
    /** A cuisine name; the caller maps it to a catalog cuisine. */
    val cuisine: String? = null,
    /** How sure the model is of each field, 0..1; a field it didn't rate is absent. */
    val confidence: Map<DraftField, Double> = emptyMap(),
    /** How sure the model is of each ingredient line, parallel to [ingredientLines]; null where not rated. */
    val lineConfidence: List<Double?> = ingredientLines.map { null },
    /** Its own rub, marinade, sauce, glaze or dressing, listed apart (#391); null for none. */
    val component: ImportedComponent? = null,
) {
    /** The total time: [minutes], else prep and cook added up; null when no time is given. */
    fun totalMinutes(): Int? =
        minutes ?: if (prepMinutes == null && cookMinutes == null) null else (prepMinutes ?: 0) + (cookMinutes ?: 0)
}

/** One option Ask AI gave for a dish's seasoning (#390): from the library, or a new recipe. */
sealed interface AiSeasoningOption {
    /** Why it suits the dish, in a line; null when AI gave none. */
    val reason: String?

    /** The library seasoning AI named by [ref] ("L3"), as sent in the request. */
    data class Library(val ref: String, override val reason: String?) : AiSeasoningOption

    /** A new seasoning, [draft], with [marinateHours] for this dish when AI suggested some (above zero). */
    data class New(val draft: AiRecipeDraft, override val reason: String?, val marinateHours: Double? = null) : AiSeasoningOption
}

/**
 * A line of an AI cooking plan (#396): [text] to do [minutesBefore] minutes before the eat time
 * (negative when AI put it after), about dish [dish] as the request referred to it ("D1"), or none.
 */
data class AiCookPlanLine(val minutesBefore: Int, val dish: String?, val text: String)

/** A field of an [AiRecipeDraft] the model can rate its confidence in. */
enum class DraftField(val key: String) {
    NAME("name"),
    DESCRIPTION("description"),
    /** The times as a whole (prep, cook, total): one highlight in the form. */
    MINUTES("minutes"),
    PORTIONS("portions"),
    INGREDIENTS("ingredients"),
    STEPS("steps"),
    SUITS("suits"),
    CUISINE("cuisine"),
}

/**
 * A substitute drafted by AI: all of [parts] together replace [forAmount] [forUnit] of the missing
 * ingredient (1 cup milk + 1 tbsp lemon juice for 1 cup buttermilk).
 */
data class AiSubstituteDraft(
    val parts: List<AiSubstitutePart>,
    /** How much of the missing ingredient [parts] replace; null when not said. */
    val forAmount: Double? = null,
    /** [forAmount]'s unit; null for none given (then the missing ingredient's own unit). */
    val forUnit: String? = null,
    /** How it changes the dish ("less tangy"). */
    val note: String? = null,
) {
    /** One ingredient: [ratio] of it per unit of the missing ingredient, in that unit. */
    constructor(ingredientName: String, ratio: Double, note: String? = null) :
        this(listOf(AiSubstitutePart(ingredientName, ratio, unit = null)), note = note)
}

/** One ingredient of an [AiSubstituteDraft]. */
data class AiSubstitutePart(
    val ingredientName: String,
    /** Above zero. */
    val amount: Double,
    /** Null for none given: the unit of the amount it's for. */
    val unit: String?,
)
