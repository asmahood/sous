package com.asmahood.sous.ui.today

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Rating
import com.asmahood.sous.ui.components.NoteDialog
import com.asmahood.sous.ui.theme.SousTheme

/**
 * The Today tab's rating card (#44 AC1, AC3, AC4): "How was Chili?" with 👍 / 😐 / 👎. One tap
 * rates the main ([onRate] with just its rating), and a rubbed or marinated meal's pairing alike
 * (#242: "How was Roast chicken + Cajun rub?"). A meal with sides or a pairing can expand to choose
 * a rating for each (main, pairing, then sides) and save them together. ✕ dismisses it ([onDismiss]). Everything waits while
 * [busy]. Whether it's expanded, and the choices, are kept per meal.
 *
 * Add a note (#45 AC1) opens the note dialog for the main's recipe and gives [onAddNote] the text;
 * the card stays up for its rating. It's offered only with [onAddNote].
 */
@Composable
fun RatingCard(
    card: RatingCard,
    onRate: (Map<Long, Rating>) -> Unit,
    onDismiss: () -> Unit,
    busy: Boolean,
    modifier: Modifier = Modifier,
    onAddNote: ((String) -> Unit)? = null,
) {
    var addingNote by rememberSaveable(card.mealId) { mutableStateOf(false) }
    if (addingNote && onAddNote != null) {
        NoteDialog(
            title = stringResource(R.string.note_add_to_title, card.main.name),
            onSave = { text ->
                onAddNote(text)
                addingNote = false
            },
            onDismiss = { addingNote = false },
        )
    }
    var expanded by rememberSaveable(card.mealId) { mutableStateOf(false) }
    var choices by rememberSaveable(card.mealId, stateSaver = ChoicesSaver) { mutableStateOf(emptyMap<Long, Rating>()) }
    val expandable = card.sides.isNotEmpty() || card.pairing != null
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.today_rating_title, card.subject),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            IconButton(onClick = onDismiss, enabled = !busy) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.today_rating_dismiss))
            }
        }
        Column(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = if (expandable || onAddNote != null) 4.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!expanded) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Rating.entries.forEach { rating ->
                        val description = stringResource(rating.description, card.main.name)
                        OutlinedButton(
                            onClick = { onRate(card.oneTap(rating)) },
                            enabled = !busy,
                            // The default outline barely shows on the card's container.
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.weight(1f).semantics { contentDescription = description },
                        ) { Text(rating.emoji, style = MaterialTheme.typography.titleLarge) }
                    }
                }
            } else {
                (listOfNotNull(card.main, card.pairing) + card.sides).forEach { dish ->
                    DishChoice(
                        dish = dish,
                        selected = choices[dish.dishId],
                        busy = busy,
                        onChoose = { choices = choices + (dish.dishId to it) },
                    )
                }
            }
            if (expandable || onAddNote != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onAddNote != null) {
                        TextButton(onClick = { addingNote = true }, enabled = !busy) {
                            Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(stringResource(R.string.today_rating_add_note), modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                    if (expandable) {
                        ExpandButton(card, expanded, onClick = { expanded = !expanded })
                    }
                    if (expanded) {
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
                            Button(
                                onClick = { onRate(choices) },
                                enabled = !busy && card.main.dishId in choices,
                            ) { Text(stringResource(R.string.today_rating_save)) }
                        }
                    }
                }
            }
        }
    }
}

/** Rate sides or Rate separately, or Hide once [expanded]. */
@Composable
private fun ExpandButton(card: RatingCard, expanded: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Icon(
            painterResource(if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Text(
            stringResource(
                when {
                    card.pairing == null && expanded -> R.string.today_rating_hide_sides
                    card.pairing == null -> R.string.today_rating_rate_sides
                    expanded -> R.string.today_rating_hide_each
                    else -> R.string.today_rating_rate_each
                },
            ),
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/** A dish's name and its three ratings as a single choice. */
@Composable
private fun DishChoice(dish: RatingDish, selected: Rating?, busy: Boolean, onChoose: (Rating) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(dish.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            Rating.entries.forEachIndexed { index, rating ->
                val description = stringResource(rating.description, dish.name)
                SegmentedButton(
                    selected = rating == selected,
                    onClick = { onChoose(rating) },
                    enabled = !busy,
                    shape = SegmentedButtonDefaults.itemShape(index, Rating.entries.size),
                    // The default active colour is the card's own container, so a choice wouldn't show.
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = MaterialTheme.colorScheme.primary,
                        activeContentColor = MaterialTheme.colorScheme.onPrimary,
                        activeBorderColor = MaterialTheme.colorScheme.outline,
                        inactiveContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    ),
                    modifier = Modifier.semantics { contentDescription = description },
                    icon = {},
                ) { Text(rating.emoji, style = MaterialTheme.typography.titleMedium, modifier = Modifier.clearAndSetSemantics {}) }
            }
        }
    }
}

private val Rating.emoji: String
    get() = when (this) {
        Rating.UP -> "👍"
        Rating.MEH -> "😐"
        Rating.DOWN -> "👎"
    }

/** "Good: Chili" and so on, for screen readers. */
@get:StringRes
private val Rating.description: Int
    get() = when (this) {
        Rating.UP -> R.string.today_rating_up
        Rating.MEH -> R.string.today_rating_meh
        Rating.DOWN -> R.string.today_rating_down
    }

/** Saves the expanded card's choices as dish ids and rating names. */
private val ChoicesSaver = Saver<Map<Long, Rating>, ArrayList<String>>(
    save = { map -> ArrayList(map.map { (id, rating) -> "$id:${rating.name}" }) },
    restore = { saved ->
        saved.associate { entry ->
            val (id, rating) = entry.split(":")
            id.toLong() to Rating.valueOf(rating)
        }
    },
)

internal val previewRatingCard = RatingCard(
    mealId = 1,
    subject = "Roast chicken + Cajun rub",
    main = RatingDish(1, "Roast chicken"),
    sides = listOf(RatingDish(2, "Roast potatoes"), RatingDish(3, "Green beans")),
    pairing = RatingDish(4, "Roast chicken + Cajun rub"),
)

@PreviewLightDark
@Composable
private fun RatingCardPreview() {
    SousTheme {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RatingCard(previewRatingCard.copy(subject = "Chili", main = RatingDish(1, "Chili"), sides = emptyList(), pairing = null), {}, {}, busy = false)
            RatingCard(previewRatingCard, {}, {}, busy = false, onAddNote = {})
        }
    }
}
