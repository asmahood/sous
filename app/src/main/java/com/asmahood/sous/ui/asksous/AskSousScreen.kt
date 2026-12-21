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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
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
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.ui.components.AiWaitHintText
import com.asmahood.sous.ui.theme.SousTheme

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
    modifier: Modifier = Modifier,
    viewModel: AskSousViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (state.notice) {
        GeminiNoticeDialog(onTurnOn = viewModel::onNoticeAccept, onNotNow = viewModel::onNoticeDismiss)
    }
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
        modifier = modifier,
    )
}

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
                    is ChatMessage.Sous -> SousMessage(message.reply)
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
private fun SousMessage(reply: ChatReply) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (reply.text.isNotBlank()) {
            Text(chatText(reply.text), style = MaterialTheme.typography.bodyLarge)
        }
        // Placeholders until the real cards (#356): the title only.
        reply.cards.forEach { card ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Text(
                    cardTitle(card),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun cardTitle(card: ChatCard): String = when (card) {
    is ChatCard.MyRecipe -> card.name
    is ChatCard.NewRecipe -> card.draft.name
    is ChatCard.Seasoning -> card.draft.name
    is ChatCard.Compose -> stringResource(R.string.ask_sous_card_compose, card.cuisine)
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
                    ChatMessage.Sous(
                        ChatReply(
                            "You have chicken thighs to **use soon**:\n- Garlic chicken is ready\n- Or try a quick rub",
                            listOf(
                                ChatCard.MyRecipe("Garlic chicken"),
                                ChatCard.Seasoning(AiRecipeDraft(name = "Smoky paprika rub", type = RecipeType.SPICE_RUB, ingredientLines = listOf("1 tbsp paprika"))),
                            ),
                        ),
                    ),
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
