package com.asmahood.sous.ui.recipes

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.asmahood.sous.R
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.engine.model.Seasoning

/**
 * The words for a main's rub or marinade, or a side's seasoning, glaze or dressing (#364), by how
 * the base is seasoned (a sauce, #387): the slot's [title] ("Glaze"), [named] ("Glaze: %s"), the Change button's
 * [change] description, the picker's [pickerTitle] and [noneYet] empty state, and [unset] for a
 * dish with none chosen ("No marinade", #389).
 */
internal data class SeasoningWords(
    @param:StringRes val title: Int,
    @param:StringRes val named: Int,
    @param:StringRes val change: Int,
    @param:StringRes val pickerTitle: Int,
    @param:StringRes val noneYet: Int,
    @param:StringRes val unset: Int,
)

private val RUB = SeasoningWords(
    title = R.string.recipe_seasoning_slot_rub,
    named = R.string.plan_detail_rub,
    change = R.string.recipe_seasoning_change_rub,
    pickerTitle = R.string.recipe_seasoning_picker_rub,
    noneYet = R.string.recipe_seasoning_none_rub,
    unset = R.string.recipe_seasoning_unset_rub,
)

private val MARINADE = SeasoningWords(
    title = R.string.recipe_seasoning_slot_marinade,
    named = R.string.plan_detail_marinade,
    change = R.string.recipe_seasoning_change_marinade,
    pickerTitle = R.string.recipe_seasoning_picker_marinade,
    noneYet = R.string.recipe_seasoning_none_marinade,
    unset = R.string.recipe_seasoning_unset_marinade,
)

private val SIDE_SEASONING = SeasoningWords(
    title = R.string.recipe_seasoning_slot_seasoning,
    named = R.string.plan_detail_seasoning,
    change = R.string.recipe_seasoning_change_seasoning,
    pickerTitle = R.string.recipe_seasoning_picker_seasoning,
    noneYet = R.string.recipe_seasoning_none_seasoning,
    unset = R.string.recipe_seasoning_unset_seasoning,
)

private val GLAZE = SeasoningWords(
    title = R.string.recipe_seasoning_slot_glaze,
    named = R.string.plan_detail_glaze,
    change = R.string.recipe_seasoning_change_glaze,
    pickerTitle = R.string.recipe_seasoning_picker_glaze,
    noneYet = R.string.recipe_seasoning_none_glaze,
    unset = R.string.recipe_seasoning_unset_glaze,
)

private val DRESSING = SeasoningWords(
    title = R.string.recipe_seasoning_slot_dressing,
    named = R.string.plan_detail_dressing,
    change = R.string.recipe_seasoning_change_dressing,
    pickerTitle = R.string.recipe_seasoning_picker_dressing,
    noneYet = R.string.recipe_seasoning_none_dressing,
    unset = R.string.recipe_seasoning_unset_dressing,
)

private val SAUCE = SeasoningWords(
    title = R.string.recipe_seasoning_slot_sauce,
    named = R.string.plan_detail_sauce,
    change = R.string.recipe_seasoning_change_sauce,
    pickerTitle = R.string.recipe_seasoning_picker_sauce,
    noneYet = R.string.recipe_seasoning_none_sauce,
    unset = R.string.recipe_seasoning_unset_sauce,
)

/** The words for a base seasoned this way; a rub's for [Seasoning.NONE], which has no slot. */
internal val Seasoning.words: SeasoningWords
    get() = when (this) {
        Seasoning.NONE, Seasoning.RUBBED -> RUB
        Seasoning.MARINATED -> MARINADE
        Seasoning.SEASONED -> SIDE_SEASONING
        Seasoning.GLAZED -> GLAZE
        Seasoning.DRESSED -> DRESSING
        Seasoning.SAUCED -> SAUCE
    }

/**
 * The words for Suggest a rub, marinade, seasoning, glaze, dressing or sauce (#51, #367, #390): the button's
 * [entry], the sheet's [title], an idea's type [label] ("Glaze") and what to say when AI can't
 * suggest that kind now ([unavailable]).
 */
internal data class SuggestWords(
    @param:StringRes val entry: Int,
    @param:StringRes val title: Int,
    @param:StringRes val label: Int,
    @param:StringRes val unavailable: Int,
)

internal val SeasoningKind.suggestWords: SuggestWords
    get() = when (this) {
        SeasoningKind.RUB -> SuggestWords(
            entry = R.string.recipe_ai_rub_entry_rub,
            title = R.string.recipe_ai_rub_title_rub,
            label = R.string.recipe_type_spice_rub,
            unavailable = R.string.recipe_ai_rub_unavailable_rub,
        )
        SeasoningKind.MARINADE -> SuggestWords(
            entry = R.string.recipe_ai_rub_entry_marinade,
            title = R.string.recipe_ai_rub_title_marinade,
            label = R.string.recipe_type_marinade,
            unavailable = R.string.recipe_ai_rub_unavailable_marinade,
        )
        SeasoningKind.SEASONING -> SuggestWords(
            entry = R.string.recipe_ai_rub_entry_seasoning,
            title = R.string.recipe_ai_rub_title_seasoning,
            label = R.string.recipe_seasoning_slot_seasoning,
            unavailable = R.string.recipe_ai_rub_unavailable_seasoning,
        )
        SeasoningKind.GLAZE -> SuggestWords(
            entry = R.string.recipe_ai_rub_entry_glaze,
            title = R.string.recipe_ai_rub_title_glaze,
            label = R.string.recipe_type_glaze,
            unavailable = R.string.recipe_ai_rub_unavailable_glaze,
        )
        SeasoningKind.DRESSING -> SuggestWords(
            entry = R.string.recipe_ai_rub_entry_dressing,
            title = R.string.recipe_ai_rub_title_dressing,
            label = R.string.recipe_type_dressing,
            unavailable = R.string.recipe_ai_rub_unavailable_dressing,
        )
        SeasoningKind.SAUCE -> SuggestWords(
            entry = R.string.recipe_ai_rub_entry_sauce,
            title = R.string.recipe_ai_rub_title_sauce,
            label = R.string.recipe_type_sauce,
            unavailable = R.string.recipe_ai_rub_unavailable_sauce,
        )
    }

/**
 * A seasoning slot's name (#389): the one chosen ([name]), "None this time" when that was picked on
 * purpose ([noneChosen]), else "No rub", "No marinade" and so on: nothing chosen yet, or a planned
 * meal, which can't tell the two apart.
 */
@Composable
internal fun seasoningSlotName(kind: Seasoning, name: String?, noneChosen: Boolean): String = when {
    name != null -> name
    noneChosen -> stringResource(R.string.recipe_seasoning_none_this_time)
    else -> stringResource(kind.words.unset)
}

/** The slot's action: Change once something (or None this time) is chosen, else Choose (#389). */
@Composable
internal fun seasoningSlotAction(name: String?, noneChosen: Boolean): String =
    stringResource(if (name != null || noneChosen) R.string.recipe_seasoning_change else R.string.recipe_seasoning_choose)
