package com.asmahood.sous.ui.nutrition

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Nutrient
import com.asmahood.sous.engine.model.NutrientUnit
import com.asmahood.sous.engine.nutrition.NutritionBadge
import com.asmahood.sous.engine.nutrition.NutritionFacts
import com.asmahood.sous.engine.nutrition.RecipeNutrition
import com.asmahood.sous.engine.nutrition.UncountedReason
import com.asmahood.sous.ui.theme.SousTheme
import java.text.DecimalFormat
import kotlin.math.roundToInt

/**
 * A recipe's nutrition per serving as the Nutrition section shows it (#66 AC1-AC4).
 *
 * @property rows The 12 nutrients in Nutrition Facts order; empty when no nutrient is reported
 *   ("No nutrition data for this recipe yet").
 * @property badges High in first; empty when [rows] is.
 * @property uncounted Lines left out, in line order: "Incomplete — N ingredients not counted".
 * @property optional Names of the optional lines: "Optional, not included".
 * @property saltToTaste Sodium leaves out salt added to taste.
 * @property seasoningName The rub or marinade included in the values; null for none.
 */
data class NutritionView(
    val rows: List<NutrientRow>,
    val badges: List<NutritionBadge>,
    val uncounted: List<UncountedView>,
    val optional: List<String>,
    val saltToTaste: Boolean,
    val seasoningName: String? = null,
) {
    /** True when at least one nutrient is reported. */
    val hasData: Boolean get() = rows.isNotEmpty()
}

/**
 * One nutrient: its [amount] per serving in [Nutrient.unit] (null: not reported, a dash) and its
 * [percentDv] rounded (null when not reported or it has no Daily Value).
 */
data class NutrientRow(val nutrient: Nutrient, val amount: Double?, val percentDv: Int?)

/** A line not counted: its ingredient [name] and the [reason]. */
data class UncountedView(val name: String, val reason: UncountedReason)

/** Nutrition Facts order: fat, then its saturated + trans; carbohydrate, then fibre and sugars. */
private val ROW_ORDER = listOf(
    Nutrient.CALORIES,
    Nutrient.FAT,
    Nutrient.SAT_TRANS_FAT,
    Nutrient.CHOLESTEROL,
    Nutrient.SODIUM,
    Nutrient.CARBOHYDRATE,
    Nutrient.FIBRE,
    Nutrient.SUGARS,
    Nutrient.PROTEIN,
    Nutrient.POTASSIUM,
    Nutrient.CALCIUM,
    Nutrient.IRON,
)

/** Nutrients shown indented under the one above them. */
private val SUB_ROWS = setOf(Nutrient.SAT_TRANS_FAT, Nutrient.FIBRE, Nutrient.SUGARS)

/** This nutrition as the Nutrition section shows it, with [seasoningName] when a rub or marinade is included. */
fun RecipeNutrition.toView(seasoningName: String? = null): NutritionView {
    val facts = perServing
    val hasData = facts.values.isNotEmpty()
    return NutritionView(
        rows = if (hasData) facts.toRows() else emptyList(),
        badges = if (hasData) badges else emptyList(),
        uncounted = uncounted.map { UncountedView(it.line.ingredient.name, it.reason) },
        optional = optional.map { it.ingredient.name }.distinct(),
        saltToTaste = saltToTaste,
        seasoningName = seasoningName,
    )
}

/** All 12 nutrients of these facts as rows, in Nutrition Facts order, with % DV rounded. */
fun NutritionFacts.toRows(): List<NutrientRow> =
    ROW_ORDER.map { NutrientRow(it, amount(it), percentDv(it)?.roundToInt()) }

/**
 * [amount] of [nutrient] as shown, without its unit: calories and milligrams whole, grams to one
 * decimal under 10 g (dropping ".0") and whole from 10 g.
 */
fun formatNutrientAmount(nutrient: Nutrient, amount: Double): String = when (nutrient.unit) {
    NutrientUnit.GRAM -> if (amount < 10) DecimalFormat("0.#").format(amount) else amount.roundToInt().toString()
    NutrientUnit.KILOCALORIE, NutrientUnit.MILLIGRAM -> amount.roundToInt().toString()
}

/**
 * The Nutrition section's body (its title is the screen's): badges, the per-serving rows with
 * % DV, then the Incomplete list, the optional line and the salt note. [heading] replaces the
 * "Per serving" line above the rows (an ingredient's "Per serving (78 g)" or "Per 100 g").
 */
@Composable
fun NutritionPanel(view: NutritionView, modifier: Modifier = Modifier, heading: String? = null) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (view.hasData) {
            NutritionBadgeRow(view.badges)
            Text(
                text = heading
                    ?: view.seasoningName?.let { stringResource(R.string.nutrition_per_serving_with, it) }
                    ?: stringResource(R.string.nutrition_per_serving),
                style = MaterialTheme.typography.labelLarge,
                color = muted,
            )
            Column {
                view.rows.forEachIndexed { index, row ->
                    if (index > 0) HorizontalDivider()
                    NutrientRowItem(row)
                }
            }
        } else {
            Text(stringResource(R.string.nutrition_no_data), style = MaterialTheme.typography.bodyMedium, color = muted)
        }
        if (view.uncounted.isNotEmpty()) Uncounted(view.uncounted, flagged = view.hasData)
        if (view.optional.isNotEmpty()) {
            Text(
                stringResource(R.string.nutrition_optional_not_included, view.optional.joinToString(", ")),
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
        }
        if (view.saltToTaste) {
            Text(stringResource(R.string.nutrition_salt_to_taste), style = MaterialTheme.typography.bodySmall, color = muted)
        }
    }
}

@Composable
private fun NutrientRowItem(row: NutrientRow) {
    val sub = row.nutrient in SUB_ROWS
    // Only the label is indented, so the amount and % DV columns line up on every row.
    Row(modifier = Modifier.padding(vertical = 6.dp)) {
        Text(
            text = nutrientLabel(row.nutrient),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (sub) FontWeight.Normal else FontWeight.Medium,
            modifier = Modifier.weight(1f).padding(start = if (sub) 16.dp else 0.dp),
        )
        Text(
            text = row.amount?.let { amountText(row.nutrient, it) } ?: stringResource(R.string.nutrition_not_reported),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(0.6f),
        )
        Text(
            text = row.percentDv?.let { stringResource(R.string.nutrition_percent_dv, it) }.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(0.5f),
        )
    }
}

/** "Incomplete — N ingredients not counted" (only when there are values) and each line with why. */
@Composable
private fun Uncounted(lines: List<UncountedView>, flagged: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            pluralStringResource(
                if (flagged) R.plurals.nutrition_incomplete else R.plurals.nutrition_not_counted,
                lines.size,
                lines.size,
            ),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        lines.forEach { line ->
            Text(
                stringResource(R.string.nutrition_uncounted_line, line.name, reasonText(line.reason)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

@Composable
private fun reasonText(reason: UncountedReason): String = stringResource(
    when (reason) {
        UncountedReason.TO_TASTE -> R.string.nutrition_reason_to_taste
        UncountedReason.NO_NUTRITION -> R.string.nutrition_reason_no_nutrition
        UncountedReason.NO_GRAM_CONVERSION -> R.string.nutrition_reason_no_grams
    },
)

@Composable
private fun amountText(nutrient: Nutrient, amount: Double): String {
    val number = formatNutrientAmount(nutrient, amount)
    return when (nutrient.unit) {
        NutrientUnit.KILOCALORIE -> number
        NutrientUnit.GRAM -> stringResource(R.string.nutrition_amount_g, number)
        NutrientUnit.MILLIGRAM -> stringResource(R.string.nutrition_amount_mg, number)
    }
}

@Composable
private fun nutrientLabel(nutrient: Nutrient): String = stringResource(
    when (nutrient) {
        Nutrient.CALORIES -> R.string.nutrient_calories
        Nutrient.FAT -> R.string.nutrient_fat
        Nutrient.SAT_TRANS_FAT -> R.string.nutrient_sat_trans_fat
        Nutrient.CHOLESTEROL -> R.string.nutrient_cholesterol
        Nutrient.SODIUM -> R.string.nutrient_sodium
        Nutrient.CARBOHYDRATE -> R.string.nutrient_carbohydrate
        Nutrient.FIBRE -> R.string.nutrient_fibre
        Nutrient.SUGARS -> R.string.nutrient_sugars
        Nutrient.PROTEIN -> R.string.nutrient_protein
        Nutrient.POTASSIUM -> R.string.nutrient_potassium
        Nutrient.CALCIUM -> R.string.nutrient_calcium
        Nutrient.IRON -> R.string.nutrient_iron
    },
)

@PreviewLightDark
@Composable
private fun NutritionPanelPreview() {
    SousTheme {
        Surface {
            NutritionPanel(
                NutritionView(
                    rows = ROW_ORDER.map { NutrientRow(it, if (it == Nutrient.CHOLESTEROL) null else 12.5, 8) },
                    badges = listOf(NutritionBadge.HIGH_FIBRE, NutritionBadge.CAUTION_SODIUM),
                    uncounted = listOf(UncountedView("Salt", UncountedReason.TO_TASTE)),
                    optional = listOf("Parsley"),
                    saltToTaste = true,
                    seasoningName = "Cajun rub",
                ),
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
