package com.asmahood.sous.ui.recipes

import androidx.annotation.StringRes
import com.asmahood.sous.R
import com.asmahood.sous.ai.SeasoningKind
import com.asmahood.sous.engine.model.Seasoning

/**
 * The words for a main's rub or marinade, or a side's seasoning, glaze or dressing (#364), by how
 * the base is seasoned (a sauce, #387): the slot's [title] ("Glaze"), [named] ("Glaze: %s"), the Change button's
 * [change] description, and the picker's [pickerTitle], [suitsOnly] switch, [noneSuit] and
 * [noneYet] empty states.
 */
internal data class SeasoningWords(
    @param:StringRes val title: Int,
    @param:StringRes val named: Int,
    @param:StringRes val change: Int,
    @param:StringRes val pickerTitle: Int,
    @param:StringRes val suitsOnly: Int,
    @param:StringRes val noneSuit: Int,
    @param:StringRes val noneYet: Int,
)

private val RUB = SeasoningWords(
    title = R.string.recipe_seasoning_slot_rub,
    named = R.string.plan_detail_rub,
    change = R.string.recipe_seasoning_change_rub,
    pickerTitle = R.string.recipe_seasoning_picker_rub,
    suitsOnly = R.string.recipe_seasoning_suits_only_rub,
    noneSuit = R.string.recipe_seasoning_none_suit_rub,
    noneYet = R.string.recipe_seasoning_none_rub,
)

private val MARINADE = SeasoningWords(
    title = R.string.recipe_seasoning_slot_marinade,
    named = R.string.plan_detail_marinade,
    change = R.string.recipe_seasoning_change_marinade,
    pickerTitle = R.string.recipe_seasoning_picker_marinade,
    suitsOnly = R.string.recipe_seasoning_suits_only_marinade,
    noneSuit = R.string.recipe_seasoning_none_suit_marinade,
    noneYet = R.string.recipe_seasoning_none_marinade,
)

private val SIDE_SEASONING = SeasoningWords(
    title = R.string.recipe_seasoning_slot_seasoning,
    named = R.string.plan_detail_seasoning,
    change = R.string.recipe_seasoning_change_seasoning,
    pickerTitle = R.string.recipe_seasoning_picker_seasoning,
    suitsOnly = R.string.recipe_seasoning_suits_only_seasoning,
    noneSuit = R.string.recipe_seasoning_none_suit_seasoning,
    noneYet = R.string.recipe_seasoning_none_seasoning,
)

private val GLAZE = SeasoningWords(
    title = R.string.recipe_seasoning_slot_glaze,
    named = R.string.plan_detail_glaze,
    change = R.string.recipe_seasoning_change_glaze,
    pickerTitle = R.string.recipe_seasoning_picker_glaze,
    suitsOnly = R.string.recipe_seasoning_suits_only_glaze,
    noneSuit = R.string.recipe_seasoning_none_suit_glaze,
    noneYet = R.string.recipe_seasoning_none_glaze,
)

private val DRESSING = SeasoningWords(
    title = R.string.recipe_seasoning_slot_dressing,
    named = R.string.plan_detail_dressing,
    change = R.string.recipe_seasoning_change_dressing,
    pickerTitle = R.string.recipe_seasoning_picker_dressing,
    suitsOnly = R.string.recipe_seasoning_suits_only_dressing,
    noneSuit = R.string.recipe_seasoning_none_suit_dressing,
    noneYet = R.string.recipe_seasoning_none_dressing,
)

private val SAUCE = SeasoningWords(
    title = R.string.recipe_seasoning_slot_sauce,
    named = R.string.plan_detail_sauce,
    change = R.string.recipe_seasoning_change_sauce,
    pickerTitle = R.string.recipe_seasoning_picker_sauce,
    suitsOnly = R.string.recipe_seasoning_suits_only_sauce,
    noneSuit = R.string.recipe_seasoning_none_suit_sauce,
    noneYet = R.string.recipe_seasoning_none_sauce,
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
 * The words for Suggest a rub, marinade, seasoning, glaze or dressing (#51, #367): the button's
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
    }
