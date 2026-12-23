package com.asmahood.sous.ui.asksous

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.ai.AiRecipeDraft
import com.asmahood.sous.ai.AiWaitHint
import com.asmahood.sous.ai.ChatCard
import com.asmahood.sous.ai.ChatReply
import com.asmahood.sous.ai.gemini.GeminiNoticeDialog
import com.asmahood.sous.engine.match.Bucket
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.components.AiWaitHintText
import com.asmahood.sous.ui.recipes.DraftLine
import com.asmahood.sous.ui.recipes.DraftLineRow
import com.asmahood.sous.ui.recipes.DraftLineStatus
import com.asmahood.sous.ui.recipes.RecipeBucketBadge
import com.asmahood.sous.ui.recipes.inSentence
import com.asmahood.sous.ui.recipes.proteinLabel
import com.asmahood.sous.ui.recipes.suggestWords
import com.asmahood.sous.ui.theme.SousTheme
import com.asmahood.sous.ui.theme.extendedColors
import com.asmahood.sous.ui.today.formatDuration

/** The starter chips on an empty chat; tapping one sends it. */
private val STARTERS = listOf(
    R.string.ask_sous_starter_tonight,
    R.string.ask_sous_starter_expiring,
    R.string.ask_sous_starter_quick,
    R.string.ask_sous_starter_seasoning,
)

/** Ask Sous (#353): the cooking chat, opened from Today. The conversation is forgotten when it closes. */
@Composable
fun AskSousScreen(
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenRecipe: (Long) -> Unit,
    onOpenRecipeForm: (String) -> Unit,
    onComposeMeal: (Long) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AskSousViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (state.notice) {
        GeminiNoticeDialog(onTurnOn = viewModel::onNoticeAccept, onNotNow = viewModel::onNoticeDismiss)
    }
    val openForm by rememberUpdatedState(onOpenRecipeForm)
    LaunchedEffect(viewModel) { viewModel.openForm.collect { openForm(it) } }
    AskSousScreen(
        state = state,
        input = viewModel.input,
        onClose = onClose,
        onNewChat = viewModel::onNewChat,
        onInputChange = viewModel::onInputChange,
        onSend = viewModel::onSend,
        onStarter = viewModel::onStarter,
        onCancel = viewModel::onCancel,
        onTryAgain = viewModel::onTryAgain,
        onOpenSettings = onOpenSettings,
        cardActions = CardActions(onOpenRecipe = onOpenRecipe, onSave = viewModel::onSave, onComposeMeal = onComposeMeal),
        modifier = modifier,
    )
}

/** What the cards in a reply do: open a saved recipe, save a new one or a rub, compose a meal in a cuisine. */
internal data class CardActions(
    val onOpenRecipe: (Long) -> Unit = {},
    val onSave: (AskCard) -> Unit = {},
    val onComposeMeal: (Long) -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AskSousScreen(
    state: AskSousUiState,
    input: String,
    onClose: () -> Unit,
    onNewChat: () -> Unit,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStarter: (String) -> Unit,
    onCancel: () -> Unit,
    onTryAgain: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    cardActions: CardActions = CardActions(),
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.ask_sous_title), modifier = Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
                actions = {
                    if (state.messages.isNotEmpty()) {
                        TextButton(onClick = onNewChat) { Text(stringResource(R.string.ask_sous_new_chat)) }
                    }
                },
            )
        },
        bottomBar = {
            Column(Modifier.navigationBarsPadding().imePadding()) {
                HorizontalDivider()
                if (state.blocked != null) {
                    Blocked(state.blocked, state.settingsFix, onOpenSettings)
                } else {
                    ChatInput(input, enabled = !state.asking, onInputChange, onSend)
                }
            }
        },
    ) { innerPadding ->
        val listState = rememberLazyListState()
        val lastIndex = state.messages.size + if (state.status == AskStatus.Idle) 0 else 1
        LaunchedEffect(lastIndex, state.status::class) {
            if (state.messages.isNotEmpty()) listState.animateScrollToItem(lastIndex)
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "intro") {
                if (state.messages.isEmpty()) {
                    Intro(showStarters = state.blocked == null, onStarter = onStarter)
                }
            }
            itemsIndexed(state.messages) { _, message ->
                when (message) {
                    is ChatMessage.User -> UserMessage(message.text)
                    is ChatMessage.Sous -> SousMessage(message, cardActions)
                }
            }
            if (state.status != AskStatus.Idle) {
                item(key = "status") {
                    when (val status = state.status) {
                        is AskStatus.Asking -> Asking(status, onCancel)
                        AskStatus.Failed -> Problem(stringResource(R.string.ask_sous_failed), onTryAgain)
                        is AskStatus.Unavailable -> Problem(
                            stringResource(status.reason ?: R.string.ask_sous_unavailable),
                            onTryAgain,
                        )
                        AskStatus.Idle -> Unit
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Intro(showStarters: Boolean, onStarter: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(R.string.ask_sous_intro),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (showStarters) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                STARTERS.forEach { id ->
                    val text = stringResource(id)
                    SuggestionChip(onClick = { onStarter(text) }, label = { Text(text) })
                }
            }
        }
    }
}

@Composable
private fun UserMessage(text: String) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.widthIn(max = 320.dp).padding(start = 48.dp),
        ) {
            Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
        }
    }
}

@Composable
private fun SousMessage(message: ChatMessage.Sous, actions: CardActions) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (message.reply.text.isNotBlank()) {
            Text(chatText(message.reply.text), style = MaterialTheme.typography.bodyLarge)
        }
        message.cards.forEach { card ->
            when (card) {
                is AskCard.MyRecipe -> MyRecipeCard(card, onClick = { actions.onOpenRecipe(card.recipeId) })
                is AskCard.NewRecipe -> NewRecipeCard(card, onSave = { actions.onSave(card) })
                is AskCard.Seasoning -> SeasoningCard(card, onSave = { actions.onSave(card) })
                is AskCard.Compose -> ComposeCard(card, onClick = { actions.onComposeMeal(card.cuisineId) })
            }
        }
        if (message.cards.any { it is AskCard.NewRecipe || it is AskCard.Seasoning }) {
            Text(
                stringResource(R.string.recipe_ai_rub_disclaimer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun cardColors() = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)

/** One of my recipes: its type, the Matcher's bucket and what's missing; tap opens it. */
@Composable
private fun MyRecipeCard(card: AskCard.MyRecipe, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(), colors = cardColors()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(card.name, style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    card.bucket?.let { RecipeBucketBadge(it) }
                    Text(
                        stringResource(R.string.ask_sous_card_my_recipe, stringResource(typeLabel(card.type)).inSentence()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (card.bucket != null) Readiness(card.missing)
            }
            Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null)
        }
    }
}

/** A new recipe idea: time, portions, bucket and what's missing; its lines and steps on demand; Save. */
@Composable
private fun NewRecipeCard(card: AskCard.NewRecipe, onSave: () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth(), colors = cardColors()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(card.draft.name, style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(R.string.ask_sous_card_new_recipe, stringResource(typeLabel(card.type)).inSentence()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            card.draft.description?.trim()?.takeIf { it.isNotEmpty() }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RecipeBucketBadge(card.bucket)
                val minutes = card.draft.totalMinutes()?.takeIf { it > 0 }
                Text(
                    minutes?.let { pluralStringResource(R.plurals.suggest_new_time_portions, card.portions, formatDuration(it), card.portions) }
                        ?: pluralStringResource(R.plurals.suggest_new_portions_only, card.portions, card.portions),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Readiness(card.missing)
            if (expanded) {
                card.lines.forEach { DraftLineRow(it) }
                Steps(card.draft.steps)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.ask_sous_card_hide_recipe else R.string.ask_sous_card_show_recipe))
                }
                FilledTonalButton(onClick = onSave) { Text(stringResource(R.string.recipe_ai_rub_save)) }
            }
        }
    }
}

/** A rub, marinade, seasoning, glaze or dressing idea: its kind and what it suits, each line's stock status and the steps; Save. */
@Composable
private fun SeasoningCard(card: AskCard.Seasoning, onSave: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth(), colors = cardColors()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(card.draft.name, style = MaterialTheme.typography.titleMedium)
            val kind = stringResource(card.kind.suggestWords.label)
            val suits = card.suits.map { stringResource(proteinLabel(it)).inSentence() }
            Text(
                if (suits.isEmpty()) kind else stringResource(R.string.recipe_ai_rub_suits, kind, suits.joinToString(", ")),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Readiness(card.missing)
            card.lines.forEach { DraftLineRow(it) }
            Steps(card.draft.steps)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                FilledTonalButton(onClick = onSave) { Text(stringResource(R.string.recipe_ai_rub_save)) }
            }
        }
    }
}

/** Compose a meal in a cuisine; tap opens Compose meal with it picked. */
@Composable
private fun ComposeCard(card: AskCard.Compose, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(), colors = cardColors()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.ask_sous_card_compose, card.cuisine), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.ask_sous_card_compose_detail),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null)
        }
    }
}

/** "You have everything", or what's missing, in the ready or error colour. */
@Composable
private fun Readiness(missing: List<String>) {
    Text(
        if (missing.isEmpty()) {
            stringResource(R.string.recipe_ai_rub_ready)
        } else {
            pluralStringResource(R.plurals.recipe_ai_rub_missing, missing.size, missing.size, missing.joinToString(", ") { it.inSentence() })
        },
        style = MaterialTheme.typography.labelLarge,
        color = if (missing.isEmpty()) MaterialTheme.extendedColors.ready.color else MaterialTheme.colorScheme.error,
    )
}

@Composable
private fun Steps(steps: List<String>) {
    steps.map { it.trim() }.filter { it.isNotEmpty() }.forEachIndexed { index, step ->
        Row {
            Text(
                "${index + 1}.",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.width(24.dp),
            )
            Text(step, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun typeLabel(type: RecipeType): Int = when (type) {
    RecipeType.MAIN -> R.string.recipe_type_main
    RecipeType.SIDE -> R.string.recipe_type_side
    RecipeType.SPICE_RUB -> R.string.recipe_type_spice_rub
    RecipeType.MARINADE -> R.string.recipe_type_marinade
    RecipeType.GLAZE -> R.string.recipe_type_glaze
    RecipeType.DRESSING -> R.string.recipe_type_dressing
    RecipeType.SNACK -> R.string.recipe_type_snack
    RecipeType.DESSERT -> R.string.recipe_type_dessert
    RecipeType.SAUCE -> R.string.recipe_type_sauce
}

@Composable
private fun Asking(status: AskStatus.Asking, onCancel: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Column(Modifier.weight(1f)) {
            Text(
                status.model?.let { stringResource(R.string.ask_sous_asking, it) } ?: stringResource(R.string.ask_sous_asking_ai),
                style = MaterialTheme.typography.bodyLarge,
            )
            AiWaitHintText(status.hint)
        }
        TextButton(onClick = onCancel) { Text(stringResource(R.string.ask_sous_cancel)) }
    }
}

@Composable
private fun Problem(message: String, onTryAgain: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onTryAgain) { Text(stringResource(R.string.ask_sous_try_again)) }
    }
}

@Composable
private fun ChatInput(text: String, enabled: Boolean, onInputChange: (String) -> Unit, onSend: () -> Unit) {
    val canSend = enabled && text.isNotBlank()
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = onInputChange,
            placeholder = { Text(stringResource(R.string.ask_sous_input_label)) },
            maxLines = 4,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onSend, enabled = canSend) {
            Icon(painterResource(R.drawable.ic_send), contentDescription = stringResource(R.string.ask_sous_send))
        }
    }
}

@Composable
private fun Blocked(reason: Int, settingsFix: Boolean, onOpenSettings: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(reason), style = MaterialTheme.typography.bodyLarge)
        if (settingsFix) {
            Button(onClick = onOpenSettings) { Text(stringResource(R.string.ask_sous_open_settings)) }
        }
    }
}

/**
 * A reply's text as shown: `**bold**` in bold, and lines starting `- ` or `* ` as bullets. Anything
 * else stays as written.
 */
internal fun chatText(text: String): AnnotatedString = buildAnnotatedString {
    text.trim().lines().forEachIndexed { index, line ->
        if (index > 0) append('\n')
        val bullet = BULLET.find(line)
        val body = if (bullet != null) {
            append(bullet.groupValues[1])
            append("• ")
            line.substring(bullet.range.last + 1)
        } else {
            line
        }
        val pieces = body.split("**")
        pieces.forEachIndexed { part, piece ->
            when {
                // Odd pieces sit between a pair of **; after a lone ** at the end, the text stays as written.
                part % 2 == 0 -> append(piece)
                part < pieces.lastIndex -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(piece) }
                else -> append("**").also { append(piece) }
            }
        }
    }
}

private val BULLET = Regex("""^(\s*)[-*]\s+""")

@Preview
@Composable
private fun AskSousScreenPreview() {
    SousTheme(darkTheme = true) {
        AskSousScreen(
            state = AskSousUiState(
                messages = listOf(
                    ChatMessage.User("What can I make tonight?"),
                    previewReply(),
                ),
                status = AskStatus.Asking("Gemini", AiWaitHint.CLOUD),
            ),
            input = "",
            onClose = {},
            onNewChat = {},
            onInputChange = {},
            onSend = {},
            onStarter = {},
            onCancel = {},
            onTryAgain = {},
            onOpenSettings = {},
        )
    }
}

private fun previewReply(): ChatMessage.Sous {
    val mine = ChatCard.MyRecipe("Garlic chicken")
    val rub = ChatCard.Seasoning(AiRecipeDraft(name = "Smoky paprika rub", type = RecipeType.SPICE_RUB, ingredientLines = listOf("1 tbsp paprika")))
    val compose = ChatCard.Compose("Chinese")
    val snack = ChatCard.NewRecipe(
        AiRecipeDraft(name = "Peanut butter protein shake", type = RecipeType.SNACK, portions = 1, ingredientLines = listOf("1 scoop protein powder")),
    )
    return ChatMessage.Sous(
        ChatReply("You have chicken thighs to **use soon**:\n- Garlic chicken is ready\n- Or try a quick rub", listOf(mine, rub, compose, snack)),
        listOf(
            AskCard.MyRecipe(mine, recipeId = 1, name = "Garlic chicken", type = RecipeType.MAIN, bucket = Bucket.READY, missing = emptyList()),
            AskCard.Seasoning(
                rub,
                rub.draft,
                portions = 2,
                cuisine = null,
                missing = emptyList(),
                lines = listOf(DraftLine("1 tbsp paprika", DraftLineStatus.InStock)),
            ),
            AskCard.Compose(compose, cuisineId = 3, cuisine = "Chinese"),
            AskCard.NewRecipe(
                snack,
                snack.draft,
                portions = 1,
                cuisine = null,
                bucket = Bucket.READY,
                missing = emptyList(),
                lines = listOf(DraftLine("1 scoop protein powder", DraftLineStatus.InStock)),
            ),
        ),
    )
}
