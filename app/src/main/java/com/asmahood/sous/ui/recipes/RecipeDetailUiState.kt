package com.asmahood.sous.ui.recipes

import com.asmahood.sous.ai.AiWaitHint
import com.asmahood.sous.data.plan.SlotRef
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.match.MatchedDish
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.MealType
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.ui.plan.MealAdded
import com.asmahood.sous.ui.history.UsedSubstituteView
import com.asmahood.sous.ui.nutrition.NutritionView
import com.asmahood.sous.ui.suggest.ReasonUi
import java.time.LocalDate

/** What the recipe detail screen shows. */
sealed interface RecipeDetailUiState {
    /** The recipe or the kitchen state hasn't loaded yet. */
    data object Loading : RecipeDetailUiState

    /** The recipe doesn't exist (deleted here or elsewhere); the screen leaves. */
    data object Gone : RecipeDetailUiState

    data class Loaded(
        val recipe: RecipeDetailView,
        /** True while Duplicate or Delete is working; the menu is off meanwhile. */
        val busy: Boolean = false,
        /** The Delete confirmation, while it's showing. */
        val confirmDelete: ConfirmDelete? = null,
        /**
         * The portions chosen with the portions control, which the control shows and Cooked it uses. It
         * follows a tap at once; [RecipeDetailView.portions], what the lines are matched at, catches up
         * when the match does.
         */
        val portions: Int = recipe.portions,
        /**
         * The substitutes chosen on this view off the plan (recipe line id to substitution id, null
         * for the original), which Cooked it starts the review with; empty for a planned meal, whose
         * choices are saved to it.
         */
        val substitutes: Map<Long, Long?> = emptyMap(),
        /** The rub or marinade matched with the recipe, which Cooked it cooks with it; null for none. */
        val seasoningId: Long? = null,
        /** The seasoning picker, while it's open. */
        val picker: SeasoningPickerView? = null,
        /**
         * Opened from a suggestion: every reason it's suggested, positives then drawbacks, for the
         * "Why this" section (#32 AC3); null hides the section.
         */
        val whyThis: List<ReasonUi>? = null,
        /** AI can suggest substitutes now, so lines that [DetailLine.canAskForSubstitute] offer it (#50 AC1). */
        val aiSubstitutes: Boolean = false,
    ) : RecipeDetailUiState
}

/**
 * The Ask for a substitute sheet for line [lineId], whose ingredient reads [missing] ("buttermilk")
 * (#50 AC1-AC4).
 */
sealed interface AiSubstituteSheet {
    val lineId: Long
    val missing: String

    /** The request is running (5-25 s on the phone); [model] answers ("Gemini Nano"), null if unknown. Cancel stops it. */
    data class Asking(
        override val lineId: Long,
        override val missing: String,
        val model: String?,
        /** How long to expect, or that it's slow or retrying after a fallback to the cloud (#349). */
        val hint: AiWaitHint = AiWaitHint.ON_DEVICE,
    ) : AiSubstituteSheet

    /** Up to 3 suggestions, each to use this time or save. */
    data class Suggestions(
        override val lineId: Long,
        override val missing: String,
        val suggestions: List<AiSuggestionView>,
    ) : AiSubstituteSheet

    /** Nothing in stock works (or nothing AI named is a catalog ingredient in stock, AC4). */
    data class NoneInStock(override val lineId: Long, override val missing: String) : AiSubstituteSheet

    /** The request gave nothing usable; Try again. */
    data class Failed(override val lineId: Long, override val missing: String) : AiSubstituteSheet

    /** AI can't run now, for [reason] (a string resource), null when there's no better word for it. */
    data class Unavailable(override val lineId: Long, override val missing: String, val reason: Int?) : AiSubstituteSheet
}

/**
 * One AI suggestion as shown: [amounts] ("1 cup milk + 1 tbsp lemon juice") replace [original]
 * ("1 cup buttermilk"), with its [note] ("a little thinner").
 */
data class AiSuggestionView(val amounts: String, val original: String, val note: String?)

/**
 * Delete the recipe named [name]?
 *
 * @property plannedDays the days, today or later, whose plan deleting it changes, in order
 */
data class ConfirmDelete(val name: String, val plannedDays: List<LocalDate>)

/** A recipe as the detail screen shows it, matched against the kitchen at [portions]. */
data class RecipeDetailView(
    val id: Long,
    val name: String,
    val type: RecipeType,
    val servings: Int,
    /** The portions the lines and statuses are for: the recipe's own servings until the user picks others. */
    val portions: Int,
    /** The household default (Settings › dinner portions), offered as a quick pick. */
    val householdPortions: Int,
    val prepMinutes: Int?,
    val cookMinutes: Int?,
    val photoPath: String?,
    /** Mains and sides: their main protein; null when not set. */
    val mainProtein: Protein?,
    /** Rubs and marinades: the proteins they suit, in enum order. */
    val suits: List<Protein>,
    /** Cuisine names, by name. */
    val cuisines: List<String>,
    /** Tag names, by name. */
    val tags: List<String>,
    val bucket: Bucket,
    /** Distinct ingredients counted missing (#8 AC2). */
    val missingCount: Int,
    /** What stands in the way of cooking it tonight. */
    val caveats: List<CaveatView>,
    /** When it was last cooked and how it was rated; null if never cooked. */
    val lastCooked: LastCooked?,
    /** Every cook of it, newest first (#46 AC1). */
    val cookHistory: CookHistoryView,
    /** Cook notes, newest first. */
    val notes: List<NoteView>,
    val lines: List<DetailLine>,
    val steps: List<String>,
    /** Today, for reading reservation days ("today", "Thu"). */
    val today: LocalDate,
    /** The seasoning slot of a rubbed or marinated recipe (#14 AC3); null otherwise. */
    val seasoning: SeasoningSlotView? = null,
    /**
     * Nutrition per serving of the recipe's own servings, whatever the portions (#66 AC5), with the
     * chosen rub or marinade; null if the kitchen state doesn't know the recipe yet.
     */
    val nutrition: NutritionView? = null,
    /** The web page it was imported from, http(s) only; null hides the From row (#16 AC5). */
    val sourceUrl: String? = null,
    /** An AI seasoning tried on a meal and not kept yet (#388): the screen offers Save to library. */
    val trial: Boolean = false,
)

/**
 * A rubbed or marinated recipe's seasoning slot: the rub or marinade [name] chosen for it (null:
 * "None this time"), the level of the [madeAhead] batch standing in for its ingredients, and how
 * long to [marinate] a marinated dish (its own time, #387; null with [marinateNotSet] when it has
 * none). [protein] is the base's main protein, which the picker can filter by. [comesWith] is the
 * recipe's own seasoning (#388), if it has one.
 */
data class SeasoningSlotView(
    val kind: Seasoning,
    val protein: Protein?,
    val name: String?,
    val madeAhead: Level? = null,
    val marinate: MarinateView? = null,
    val comesWith: ComesWithView? = null,
    /** A marinated dish without a marinate time (#388): "Marinate time not set". */
    val marinateNotSet: Boolean = false,
    /** With no [name]: None this time was picked on purpose; false shows "No rub · Choose" (#389). */
    val noneChosen: Boolean = false,
)

/** "Comes with: [name]" (#388), the recipe [id] a seasoned dish comes with; a tap opens it. */
data class ComesWithView(val id: Long, val name: String)

/** "Marinate at least [minHours] h (no more than [maxHours] h) before cooking" (#15 AC2). */
data class MarinateView(val minHours: Double, val maxHours: Double?)

/**
 * The seasoning picker (#14, #389) for a base seasoned as [kind] with main [protein]: what was
 * [usedBefore] with it (what it comes with first), then the rest of the [library] (suiting [protein]
 * first), then None this time. [selected] is the one chosen; with none, [noneChosen] says whether
 * None this time was picked on purpose (false: nothing chosen yet, or a planned meal, which can't
 * tell). [askAi] is what Ask AI would ask about (#390).
 */
data class SeasoningPickerView(
    val kind: Seasoning,
    val protein: Protein?,
    val usedBefore: List<UsedSeasoningView>,
    val library: List<LibrarySeasoningView>,
    val selected: Long?,
    val noneChosen: Boolean = false,
    val askAi: AskAiSeasoning? = null,
) {
    /** Every option offered, Used before then the library. */
    val options: List<SeasoningOptionView> get() = usedBefore.map { it.option } + library.map { it.option }
}

/** A seasoning used before with the base: last used on [lastUsed] (null: never), and whether the base [comesWith] it. */
data class UsedSeasoningView(val option: SeasoningOptionView, val lastUsed: LocalDate?, val comesWith: Boolean)

/** A seasoning from the library, and whether it [suits] the base's protein. */
data class LibrarySeasoningView(val option: SeasoningOptionView, val suits: Boolean)

/**
 * One rub or marinade in the picker: its pairing [rating] with the base (null: untried) and how the
 * base and it stand together ([bucket], [missingCount]), or the level of its [madeAhead] batch.
 */
data class SeasoningOptionView(
    val recipeId: Long,
    val name: String,
    val rating: Rating?,
    val bucket: Bucket,
    val missingCount: Int,
    val madeAhead: Level? = null,
)

/** A tonight caveat ready to show. */
sealed interface CaveatView {
    /** These ingredients ([names]) have to come out of the freezer first. */
    data class Thaw(val names: List<String>) : CaveatView

    /** The marinade needs [minHours]; dinner is [hoursLeft] away. */
    data class MarinadeWontFit(val minHours: Double, val hoursLeft: Double) : CaveatView
}

/** The latest cook: [date], and the rating of the latest rated cook if there is one. */
data class LastCooked(val date: LocalDate, val rating: Rating?)

/**
 * The recipe's cook history: [timesCooked] and each cook, newest first; empty if never cooked. A
 * rub or marinade also lists the bases it was [pairings] with (#242).
 */
data class CookHistoryView(
    val timesCooked: Int,
    val entries: List<CookEntryView>,
    val pairings: List<PairingView> = emptyList(),
) {
    companion object {
        val NONE = CookHistoryView(0, emptyList())
    }
}

/**
 * One cook: the meal [mealId] cooked on [date] for [mealType] (null when not on the plan), for
 * [portions], with this recipe's [rating], the other dishes it was [pairedWith] and the
 * [substitutions] it used.
 */
data class CookEntryView(
    val mealId: Long,
    val date: LocalDate,
    val mealType: MealType?,
    val portions: Int,
    val rating: Rating?,
    val pairedWith: List<String>,
    /** The substitutes the cook used ("Used onion for shallot"), in line order. */
    val substitutions: List<UsedSubstituteView> = emptyList(),
    /** The notes linked to this cook, newest first (#45 AC2). */
    val notes: List<NoteView> = emptyList(),
)

/**
 * A base a rub or marinade was paired with: [baseName], [timesPaired] times, with the [rating] of
 * its newest rated pairing (null if never rated). Most recently paired first.
 */
data class PairingView(val baseName: String, val timesPaired: Int, val rating: Rating?)

/**
 * A cook note (#45): its [text], the day it was [addedOn], the date of the cook it is linked to
 * ([cookedOn], null when not linked), and whether it was [edited] since.
 */
data class NoteView(
    val id: Long,
    val text: String,
    val addedOn: LocalDate,
    val cookedOn: LocalDate? = null,
    val edited: Boolean = false,
)

/** One ingredient line and how it stands. */
data class DetailLine(
    /** The recipe line's id, for choosing its substitute. */
    val lineId: Long,
    /**
     * The line as shown: as typed ("500 g chicken thighs, diced") at the recipe's own servings;
     * see [detailLineText] for other portions.
     */
    val text: String,
    /** The linked catalog ingredient's name, used behind the scenes (not shown on the line). */
    val ingredientName: String,
    val status: LineStatusView,
    val optional: Boolean,
    /** Some of it is only in the freezer. */
    val needsThaw: Boolean,
    /** What's set aside for planned meals, in cooking order. */
    val reserved: List<ReservedView>,
    /**
     * The substitutes the line can switch between (#30 AC3): set when a substitute covers it
     * ([LineStatusView.Substitute]), or when it uses the original by choice and a substitute is in
     * stock ([SubstituteChoices.originalChosen]); null otherwise.
     */
    val substitute: SubstituteChoices? = null,
    /** The base's line, or the seasoning's (listed in their own group). */
    val dish: MatchedDish = MatchedDish.BASE,
    /**
     * It counts as missing and no substitute in the table covers it: AI can be asked for one when
     * it's available (#50 AC1).
     */
    val canAskForSubstitute: Boolean = false,
)

/**
 * What a line's substitute sheet offers: each substitute in stock ([options], the one in use first,
 * then the others best first) and the [original] ingredient, which stands as [originalStatus]
 * without a substitute. [originalChosen] when the line uses the original by choice.
 */
data class SubstituteChoices(
    val original: String,
    val originalStatus: LineStatusView,
    val options: List<SubstituteOptionView>,
    val originalChosen: Boolean,
) {
    /** The substitute in use; null when the original is. */
    val selected: Long? get() = if (originalChosen) null else options.firstOrNull()?.substitutionId
}

/**
 * One substitute: substitution [substitutionId] replaces the line with [names] ("milk + lemon
 * juice"), [amounts] at the line's amount ("1 cup milk + 1 tbsp lemon juice"; null when the line has
 * no amount), and its [note].
 */
data class SubstituteOptionView(
    val substitutionId: Long,
    val names: String,
    val amounts: String?,
    val note: String?,
)

/** A line's stock status, amounts formatted in the ingredient's base unit. */
sealed interface LineStatusView {
    data object InStock : LineStatusView

    /** Close enough to cook with. */
    data class SlightlyShort(val have: String, val need: String) : LineStatusView

    /** "have 300 g of 800 g"; counts as missing. */
    data class Short(val have: String, val need: String) : LineStatusView

    data object Missing : LineStatusView

    /** A staple at [level]. */
    data class Staple(val level: Level) : LineStatusView

    /** An always-on-hand ingredient (water): never checked against stock. */
    data object AlwaysOnHand : LineStatusView

    /** In stock, but the amount isn't checked: "to taste", or a unit with no conversion. */
    data class Present(val toTaste: Boolean) : LineStatusView

    /** Covered by [option] in stock (#30 AC2): "Use onion instead · 1 onion". */
    data class Substitute(val option: SubstituteOptionView) : LineStatusView

    /** A rub or marinade line covered by its made-ahead batch at [level] (#14 AC6). */
    data class MadeAhead(val level: Level) : LineStatusView
}

/** [amount] reserved for the [mealType] planned on [date]. */
data class ReservedView(val amount: String, val date: LocalDate, val mealType: MealType)

/** The detail screen's actions that can fail in the database, for saying which one did. */
enum class RecipeMenuAction { DUPLICATE, DELETE, ADD_TO_LIST, SUBSTITUTE, SEASONING, NOTE, SAVE_TO_LIBRARY }

/** One-off results of the detail screen's actions. */
sealed interface RecipeDetailEvent {
    /** Duplicate made [copyId]; the screen opens it in place of this one. */
    data class Duplicated(val copyId: Long) : RecipeDetailEvent

    /** [action] failed in the database; the screen says so and stays. */
    data class Failed(val action: RecipeMenuAction) : RecipeDetailEvent

    /** Add to plan came back from Add meal having planned [added]; the screen says so. */
    data class Planned(val added: MealAdded) : RecipeDetailEvent

    /**
     * The planned meal's rub or marinade was changed: its leftovers no longer cover [clearedSlots],
     * now empty, and/or it is already too late to marinate for [tooLateHours] (#15 AC5).
     */
    data class SeasoningSet(val clearedSlots: List<SlotRef>, val tooLateHours: Double?) : RecipeDetailEvent

    /** An AI suggestion was saved to the substitutions for [ingredient] (#50 AC3). */
    data class SubstituteSaved(val ingredient: String) : RecipeDetailEvent

    /** A trial was saved to the library (#388); the screen says so. */
    data object SavedToLibrary : RecipeDetailEvent
}
