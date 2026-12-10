package com.asmahood.sous.ui.history

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.asmahood.sous.R
import com.asmahood.sous.engine.snapshot.CookSubstitution
import com.asmahood.sous.ui.recipes.inSentence

/**
 * A substitution a cook used (#46 AC1), mid-sentence: [substitutes] ("milk + lemon juice") stood in
 * for [original] ("buttermilk").
 */
data class UsedSubstituteView(val substitutes: String, val original: String)

/** [substitutions] as History and a recipe's cook history list them. */
internal fun usedSubstitutes(substitutions: List<CookSubstitution>): List<UsedSubstituteView> =
    substitutions.map { used ->
        UsedSubstituteView(
            substitutes = used.substitutes.joinToString(" + ") { it.inSentence() },
            original = used.original.inSentence(),
        )
    }

/** "Used onion for shallot". */
@Composable
internal fun usedSubstituteText(used: UsedSubstituteView): String =
    stringResource(R.string.history_used_substitute, used.substitutes, used.original)
