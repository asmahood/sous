package com.asmahood.sous.ui.recipes

import com.asmahood.sous.data.importer.UnsureField
import com.asmahood.sous.data.recipe.IngredientLineDraft
import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.data.recipe.RecipeField
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.engine.importer.ImportedComponent
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.Ingredient
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SeasoningRules
import com.asmahood.sous.engine.recipes.IngredientLineParser
import com.asmahood.sous.engine.protein.MainProteinSuggestion
import com.asmahood.sous.engine.recipes.ParsedIngredientLine
import com.asmahood.sous.engine.search.IngredientName
import com.asmahood.sous.engine.units.GlobalUnit
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.ui.ingredient.IngredientPickerRow

/** An ingredient and one of its units, by the name the unit converter reads ("cup", "tbsp"). */
data class UnitKey(val ingredientId: Long, val unit: String)

/**
 * The "1 cup ≈ ___ g" question for a row whose unit doesn't convert to its ingredient's base unit.
 * When the ingredient is counted and the row's unit is a weight or volume ([perEach]), the
 * question is asked the other way round: "1 can ≈ ___ g". A row with no unit on a gram or
 * millilitre ingredient ([plainCount]) asks what one whole item is: "1 broccoli ≈ ___ g".
 *
 * @property unit the row's unit, normalised as the converter reads it; for a [plainCount],
 *   [UnitConverter.PLAIN_COUNT_UNIT]
 * @property eachUnitName the ingredient's each unit ("egg") when [baseUnit] is each
 */
data class UnitPrompt(
    val ingredientId: Long,
    val ingredientName: String,
    val unit: String,
    val baseUnit: BaseUnit,
    val eachUnitName: String? = null,
) {
    val key: UnitKey get() = UnitKey(ingredientId, unit)

    /**
     * Whether the answer is how much of [unit] one item is ("1 can ≈ 400 g"): the ingredient is
     * counted and [unit] is a weight or volume. Otherwise it's how many base units one [unit] is
     * ("1 cup ≈ 90 g", "1 dozen ≈ 12 egg").
     */
    val perEach: Boolean get() = baseUnit == BaseUnit.EACH && GlobalUnit.of(unit) != null

    /**
     * Whether the row has no unit and the ingredient is tracked by weight or volume: the answer is
     * how many base units one whole item is ("1 broccoli ≈ 300 g"), saved as the
     * [UnitConverter.PLAIN_COUNT_UNIT] unit.
     */
    val plainCount: Boolean get() = baseUnit != BaseUnit.EACH && unit == UnitConverter.PLAIN_COUNT_UNIT

    /**
     * The factor to the base unit that [answer] gives [unit]: the answer itself, or for a
     * [perEach] question its inverse (400 g a can is g worth 1/400 can), the way the catalog
     * stores a counted ingredient's weight or volume. The converter scales that unit to the rest
     * of its dimension, so kg and oz convert too.
     */
    fun factorFor(answer: Double): Double = if (perEach) 1 / answer else answer

    companion object {
        /** Longest answer the field takes. */
        const val MAX_ANSWER_LENGTH = 8

        /** [text] reduced to what the answer field holds: digits and decimal separators, at most [MAX_ANSWER_LENGTH]. */
        fun answerText(text: String): String = text.filter { it in '0'..'9' || it == '.' || it == ',' }.take(MAX_ANSWER_LENGTH)

        /** The equivalent [text] gives, accepting a comma as the decimal separator; null unless positive. */
        fun parseAnswer(text: String?): Double? =
            text?.trim()?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
    }
}

/** The catalog ingredient a row is linked to. */
data class LineLink(val ingredientId: Long, val name: String)

/**
 * One ingredient row of the form: the line as typed and its catalog link. [id] stays the same
 * for the life of the form, so the row keeps its place and focus while rows around it are added
 * or removed.
 */
data class IngredientLineRow(
    val id: Long,
    val text: String = "",
    /** The linked ingredient: the suggested match, or one the user picked. Null while unlinked. */
    val link: LineLink? = null,
    /**
     * The ingredient text the link and suggestion are for. While the row's ingredient text stays
     * the same as this (see [sameIngredientText]), they're kept; null until a match is looked up.
     */
    val matchedText: String? = null,
    /** The ingredient suggested for [matchedText], or null when there was no best match. */
    val suggestedId: Long? = null,
    /** The suggestion's shortlist for [matchedText], best first; the picker lists them first. */
    val candidates: List<Ingredient> = emptyList(),
    /** Whether the user chose [link] in the picker, rather than keeping the suggestion. */
    val userPicked: Boolean = false,
    /** The equivalent to ask for, while the line's unit doesn't convert to its ingredient's base unit. */
    val unitPrompt: UnitPrompt? = null,
    /** The saved line this row edits, when editing a recipe; null for a row added in this form. */
    val savedLineId: Long? = null,
    /**
     * Whether the user must check this row's link before saving: an imported line whose catalog
     * match isn't [confident][com.asmahood.sous.data.catalog.MatchSuggestion.confident], or has no
     * best match. Cleared by "Looks right", by picking an ingredient, or by typing another ingredient.
     */
    val needsConfirm: Boolean = false,
    /**
     * Whether AI wasn't sure it read this imported line right (#17 AC3): it stays [needsConfirm]
     * whatever the match, until "Looks right", picking an ingredient or editing the line.
     */
    val unsureText: Boolean = false,
    /** Whether the catalog's match for [matchedText] was confident, so editing an unsure line needs no other check. */
    val matchConfident: Boolean = false,
) {
    /** The typed line split into amount, unit, ingredient and prep note; null while blank. */
    val parsed: ParsedIngredientLine? = if (text.isBlank()) null else IngredientLineParser.parse(text)

    /** The ingredient part of the line ("scallions" in "2 scallions, sliced"); blank if none. */
    val ingredientText: String get() = parsed?.ingredient?.trim().orEmpty()

    /** Whether [text] names the same ingredient as this row's text, so its link still applies. */
    fun sameIngredientText(text: String): Boolean = IngredientName.same(ingredientText, text)

    /**
     * Whether saving should teach the catalog this row's ingredient text: the user picked a
     * different ingredient than the one suggested (or picked one when nothing was suggested).
     */
    val correctsSuggestion: Boolean
        get() = userPicked && link != null && link.ingredientId != suggestedId && ingredientText.isNotEmpty()

    /** The row as saved. A blank row goes as an empty line, which the repository skips. */
    fun toDraft(): IngredientLineDraft = IngredientLineDraft(
        originalText = text,
        ingredientId = link?.ingredientId,
        // A range ("2-3 tbsp") saves its higher amount; the text keeps the range.
        amount = parsed?.let { it.amountMax ?: it.amount },
        unit = parsed?.unit,
        prepNote = parsed?.prepNote,
        optional = parsed?.optional ?: false,
        id = savedLineId,
    )
}

/**
 * One step of the method. [id] stays the same for the life of the form, like
 * [IngredientLineRow.id], so the row keeps its place and focus while steps move around it.
 */
data class StepRow(val id: Long, val text: String = "") {
    companion object {
        /** [text] as a step holds it: one paragraph, line breaks turned into single spaces. */
        fun stepText(text: String): String = text.replace(Regex("\\s*[\\r\\n]+\\s*"), " ")
    }
}

/**
 * The open ingredient picker: which row it links, the search text, and the matches to list
 * (the row's suggestion candidates first while [query] is still the row's own text).
 */
data class LinePickerState(
    val lineId: Long,
    val query: String,
    val rows: List<IngredientPickerRow> = emptyList(),
)

/**
 * The New recipe form as entered. Number fields hold their text as typed (digits only, see
 * [digitsOnly]); blank means not set.
 */
data class RecipeFormFields(
    val name: String = "",
    val type: RecipeType = RecipeType.MAIN,
    val servings: String = "",
    val prepMinutes: String = "",
    val cookMinutes: String = "",
    /** Main and Side only; kept while another type is picked so switching back restores it. */
    val leftoversKeepDays: String = RecipeDefaults.LEFTOVERS_KEEP_DAYS.toString(),
    /** Main and Side only; kept like [leftoversKeepDays]. */
    val freezesWell: Boolean = false,
    /** The ingredient rows, in order, blank ones included. */
    val lines: List<IngredientLineRow> = emptyList(),
    /** The method steps, in order, blank ones included. */
    val steps: List<StepRow> = emptyList(),
    /** The cuisines picked, by name, in the order picked. New ones are added to the list on save. */
    val cuisines: List<String> = emptyList(),
    /**
     * The main protein the user picked; null follows the suggestion from the ingredients
     * ([RecipeFormUiState.suggestedProtein]). Main and Side only; kept like [leftoversKeepDays].
     */
    val mainProtein: Protein? = null,
    /** What a rub or marinade suits. Spice rub and Marinade only; kept like [leftoversKeepDays]. */
    val suits: Set<Protein> = emptySet(),
    /** The free-form tags, in the order added. */
    val tags: List<String> = emptyList(),
    /** The photo file, imported into app storage ([com.asmahood.sous.data.recipe.RecipePhotos]); null for none. */
    val photoPath: String? = null,
    /** Main and Side only; kept like [leftoversKeepDays]. */
    val seasoning: Seasoning = Seasoning.NONE,
    /** Marinated main only (#387), as typed (see [hoursText]); blank for not set. Kept like [leftoversKeepDays]. */
    val marinateMinHours: String = "",
    /** Marinated main only, as typed; blank for no limit. Kept like [leftoversKeepDays]. */
    val marinateMaxHours: String = "",
    /** What a seasoned main or side comes with (#387); the repository clears one of the wrong type. */
    val defaultSeasoningId: Long? = null,
) {
    /** Whether the leftovers row shows: Main and Side have leftovers, rubs and marinades don't. */
    val hasLeftovers: Boolean get() = RecipeDefaults.hasLeftovers(type)

    /** Whether the Main protein field shows. */
    val hasMainProtein: Boolean get() = RecipeDefaults.hasMainProtein(type)

    /** Whether Suits shows: rubs, marinades, glazes and dressings; never a snack or dessert (#368). */
    val hasSuits: Boolean get() = RecipeDefaults.hasSuits(type)

    /**
     * The form switched to [newType]: its seasoning normalised, and the leftovers days moved to the
     * new type's default (#368: 4 for a snack or dessert) while they are blank or some type's
     * default; days the user typed are kept.
     */
    fun withType(newType: RecipeType): RecipeFormFields {
        val newDefault = RecipeDefaults.leftoversKeepDays(newType)?.toString()
        val untouched = leftoversKeepDays.isBlank() || leftoversKeepDays in DEFAULT_KEEP_DAYS
        return copy(
            type = newType,
            seasoning = SeasoningRules.normalise(newType, seasoning),
            leftoversKeepDays = if (untouched && newDefault != null) newDefault else leftoversKeepDays,
        )
    }

    /** Whether the Seasoning choice shows: Main and Side have one. */
    val hasSeasoning: Boolean get() = RecipeDefaults.hasSeasoning(type)

    /** The Seasoning choices for the type ([SeasoningRules.choicesFor]); just None when it has none. */
    val seasoningChoices: List<Seasoning> get() = SeasoningRules.choicesFor(type)

    /** [seasoning] as the type has it ([SeasoningRules.normalise]): what the form shows and saves. */
    val effectiveSeasoning: Seasoning get() = SeasoningRules.normalise(type, seasoning)

    /** Whether the marinating time fields show: only a Marinated main has them (#387). */
    val hasMarinateHours: Boolean get() = RecipeDefaults.hasMarinateHours(type, seasoning)

    /**
     * The draft to save, with [suggestedProtein] as the main protein unless the user picked one.
     * Blank leftovers days fall back to the repository's default. Only the main protein or the
     * suits go, whichever the type has; likewise the seasoning and the marinating hours. Cuisines
     * and tags are saved separately.
     */
    fun toDraft(suggestedProtein: Protein): RecipeDraft = RecipeDraft(
        name = name,
        type = type,
        servings = servings.toIntOrNull(),
        prepMinutes = prepMinutes.toIntOrNull(),
        cookMinutes = cookMinutes.toIntOrNull(),
        leftoversKeepDays = leftoversKeepDays.toIntOrNull(),
        freezesWell = freezesWell,
        // Every row, so the indexes in SaveRecipeResult.Invalid.unlinkedLines are row indexes.
        lines = lines.map(IngredientLineRow::toDraft),
        // Blank steps too; the repository drops them.
        steps = steps.map(StepRow::text),
        mainProtein = if (hasMainProtein) mainProtein ?: suggestedProtein else null,
        suits = if (hasSuits) suits else emptySet(),
        photoPath = photoPath,
        seasoning = effectiveSeasoning,
        marinateMinHours = if (hasMarinateHours) parseHours(marinateMinHours) else null,
        marinateMaxHours = if (hasMarinateHours) parseHours(marinateMaxHours) else null,
        defaultSeasoningId = defaultSeasoningId,
    )

    /**
     * The form as far as unsaved changes go: blank rows and steps don't count, and neither do row
     * and step ids or links, which follow from the text.
     * Two forms with the same [content] hold the same recipe.
     */
    fun content(): RecipeFormFields = copy(
        lines = lines.filter { it.text.isNotBlank() }.mapIndexed { index, row -> IngredientLineRow(index.toLong(), row.text) },
        steps = steps.filter { it.text.isNotBlank() }.mapIndexed { index, step -> StepRow(index.toLong(), step.text) },
    )

    companion object {
        /** Longest number a number field takes. */
        const val MAX_DIGITS = 3

        /**
         * [text] reduced to what a number field holds: digits only, without leading zeros, at most
         * [MAX_DIGITS] long. "0" becomes blank, so a field is never zero.
         */
        fun digitsOnly(text: String): String = text.filter { it in '0'..'9' }.trimStart('0').take(MAX_DIGITS)

        /** Longest text an hours field takes. */
        const val MAX_HOURS_LENGTH = 5

        /**
         * [text] reduced to what an hours field holds: digits and one decimal separator ("." or
         * ","), at most [MAX_HOURS_LENGTH] long.
         */
        fun hoursText(text: String): String {
            var separator = false
            return text.filter { char ->
                when {
                    char in '0'..'9' -> true
                    (char == '.' || char == ',') && !separator -> true.also { separator = true }
                    else -> false
                }
            }.take(MAX_HOURS_LENGTH)
        }

        /** The hours [text] gives, accepting a comma as the decimal separator; null when blank or not a number. */
        fun parseHours(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

        /** [hours] as an hours field shows it: "4" for whole hours, "1.5" otherwise. */
        fun formatHours(hours: Double?): String = when {
            hours == null -> ""
            hours % 1.0 == 0.0 -> hours.toLong().toString()
            else -> hours.toString()
        }

        /** Every type's default leftovers days, as the form holds them. */
        private val DEFAULT_KEEP_DAYS: Set<String> =
            RecipeType.entries.mapNotNullTo(HashSet()) { RecipeDefaults.leftoversKeepDays(it)?.toString() }

        /** Proteins a Main or Side can be built around, in menu order: no Vegetables, which only Suits use. */
        val MAIN_PROTEINS: List<Protein> = Protein.entries - Protein.VEGETABLES

        /** What a rub or marinade can suit: every protein and Vegetables, not None. */
        val SUITS: List<Protein> = Protein.entries - Protein.NONE

        /** [name] as cuisines and tags store it: trimmed, runs of whitespace made one space. */
        fun tagName(name: String): String = name.trim().replace(Regex("\\s+"), " ")
    }
}

/**
 * A rub, marinade, glaze, dressing or sauce a seasoned dish can come with (#388): its [type] and
 * the proteins it [suits]. [inLibrary] is false for an AI trial (or a discarded one), which is
 * listed only while the dish already comes with it.
 */
data class SeasoningRecipeOption(
    val id: Long,
    val name: String,
    val type: RecipeType,
    val suits: Set<Protein> = emptySet(),
    val inLibrary: Boolean = true,
)

/** What the New recipe and Edit recipe screens show. */
data class RecipeFormUiState(
    /** The saved recipe being edited; null on New recipe. */
    val recipeId: Long? = null,
    /** True while an edited recipe loads; the form shows nothing to edit until it has. */
    val isLoading: Boolean = false,
    val form: RecipeFormFields = RecipeFormFields(),
    /** True once anything differs from how the form opened; closing then asks to discard. */
    val isDirty: Boolean = false,
    /** Required fields the last Save found empty; each clears once that field is edited. */
    val missing: Set<RecipeField> = emptySet(),
    /**
     * Indexes into [RecipeFormFields.lines] of rows the last Save found unlinked; each clears
     * once that row is edited or linked.
     */
    val unlinkedLines: List<Int> = emptyList(),
    /**
     * Indexes into [RecipeFormFields.lines] of rows the last Save found still needing a check
     * ([IngredientLineRow.needsConfirm]); each clears once that row is confirmed, picked or edited.
     */
    val unconfirmedLines: List<Int> = emptyList(),
    /** The row to scroll into view, set when Save finds rows to fix. */
    val scrollToLineId: Long? = null,
    /** The site an imported recipe came from ("bbcgoodfood.com"); null when it wasn't imported from a page. */
    val importedFrom: String? = null,
    /** True when the import this form was opened for is gone (the app was stopped); the page must be shared again. */
    val importExpired: Boolean = false,
    /**
     * Fields AI wasn't sure it read right, from an import read from photos (#17 AC3), highlighted
     * for review; each clears once that field is edited. They don't hold up Save.
     */
    val unsureFields: Set<UnsureField> = emptySet(),
    /** The photos an import was read from (JPEG bytes, in page order), shown for reference; not saved. */
    val pages: List<ByteArray> = emptyList(),
    /** A saved recipe with the same source URL as this import, while Save asks whether to save another. */
    val duplicateOf: RecipeSummary? = null,
    /** Fields the last Save found holding a value that isn't allowed; each clears once edited. */
    val outOfRange: Set<RecipeField> = emptySet(),
    /** The ingredient picker, while it's open. */
    val picker: LinePickerState? = null,
    /**
     * The answers typed into rows' [UnitPrompt]s, as typed. Rows asking the same question share
     * one answer; valid ones are saved to the catalog once the recipe saves.
     */
    val unitAnswers: Map<UnitKey, String> = emptyMap(),
    /** The row whose field should take focus, set when a row is added or Next moves on. */
    val focusLineId: Long? = null,
    /** The step whose field should take focus, set when a step is added or Next moves on. */
    val focusStepId: Long? = null,
    /** The main protein suggested from the linked ingredient rows; see [MainProteinSuggestion]. */
    val suggestedProtein: Protein = Protein.NONE,
    /** Every cuisine, seeded and custom, by name, for the cuisine sheet. */
    val allCuisines: List<Cuisine> = emptyList(),
    /** Whether the cuisine sheet is open. */
    val cuisineSheetOpen: Boolean = false,
    /** The text in the Add a tag field. */
    val tagQuery: String = "",
    /** Tags already used elsewhere matching [tagQuery], not yet on this recipe. */
    val tagSuggestions: List<String> = emptyList(),
    /** True while a picked or taken photo is being imported. */
    val photoImporting: Boolean = false,
    val isSaving: Boolean = false,
    /** The saved recipe's id; set once, after which the screen closes. */
    val savedId: Long? = null,
    /** True once the edited recipe is found missing (deleted elsewhere); the screen then closes. */
    val recipeGone: Boolean = false,
    /** Every rub, marinade, glaze, dressing and sauce, by name, for Comes with (#388). */
    val seasoningRecipes: List<SeasoningRecipeOption> = emptyList(),
    /** Whether the Comes with sheet is open. */
    val comesWithSheetOpen: Boolean = false,
    /**
     * The import's own rub, marinade, sauce, glaze or dressing (#391), its lines taken out of the
     * dish's: Save offers to save it as its own recipe and link it. Null once saved or kept in the
     * recipe, and for any other form.
     */
    val ownSeasoning: ImportedComponent? = null,
    /** Whether the dish comes with [ownSeasoning]: true until another Comes with (or None) is picked. */
    val ownSeasoningPicked: Boolean = false,
    /** Whether Save is asking to save [ownSeasoning] first. */
    val ownSeasoningOffer: Boolean = false,
) {
    /** Whether this form edits a saved recipe rather than creating one. */
    val isEdit: Boolean get() = recipeId != null

    /** Whether Save can be used: loaded, and nothing else running or finished. */
    val canAct: Boolean
        get() = !isLoading && !isSaving && savedId == null && !recipeGone && !importExpired

    /** The main protein shown and saved: the user's pick, or else the suggestion. */
    val mainProtein: Protein get() = form.mainProtein ?: suggestedProtein

    /** Whether [mainProtein] is the suggestion rather than the user's pick. */
    val followsSuggestion: Boolean get() = form.mainProtein == null

    /** The type of recipe the dish comes with, for its Seasoning; null when it isn't seasoned (no Comes with). */
    val comesWithType: RecipeType?
        get() = if (form.hasSeasoning) SeasoningRules.pairedType(form.effectiveSeasoning) else null

    /**
     * The protein the dish's seasonings should suit: its main protein, or Vegetables for a side
     * without one (as the seasoning picker does, #364 AC2); null for a main without one.
     */
    val suitsProtein: Protein?
        get() = mainProtein.takeIf { it != Protein.NONE } ?: Protein.VEGETABLES.takeIf { form.type == RecipeType.SIDE }

    /**
     * What the dish can come with (#388): the library's recipes of [comesWithType], those that
     * suit [suitsProtein] first and then the rest, each by name; plus the one it comes with now
     * if that isn't in the library (an AI trial). Empty when it isn't seasoned.
     */
    val comesWithOptions: List<SeasoningRecipeOption>
        get() {
            val type = comesWithType ?: return emptyList()
            val protein = suitsProtein
            return seasoningRecipes
                .filter { it.type == type && (it.inLibrary || it.id == form.defaultSeasoningId) }
                .sortedBy { protein == null || protein !in it.suits }
        }

    /**
     * The import's own seasoning while the dish comes with it (#391): picked, nothing else
     * linked, and of the type its Seasoning pairs with. Shown as Comes with, and Save offers it.
     */
    val pendingOwnSeasoning: ImportedComponent?
        get() = ownSeasoning?.takeIf { ownSeasoningPicked && form.defaultSeasoningId == null && it.type == comesWithType }

    /** The recipe the dish comes with, while it's of the right type and known; null for none. */
    val comesWith: SeasoningRecipeOption?
        get() = form.defaultSeasoningId?.let { id -> seasoningRecipes.firstOrNull { it.id == id && it.type == comesWithType } }
}
