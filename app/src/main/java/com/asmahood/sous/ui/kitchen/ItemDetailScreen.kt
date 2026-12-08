package com.asmahood.sous.ui.kitchen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Level
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.shelflife.UseByLabel
import com.asmahood.sous.engine.shelflife.UseByStatus
import com.asmahood.sous.ui.components.Badge
import com.asmahood.sous.ui.ingredient.locationLabel
import com.asmahood.sous.ui.theme.SousTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch

/** One inventory item: its details and use-by, with Edit use-by and Mark opened. */
@Composable
fun ItemDetailScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ItemDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            val text = when (message) {
                is ItemDetailMessage.Opened -> {
                    val inOtherYear = message.useBy.year != viewModel.today().year
                    val date = useByDateText(message.useBy, withYear = inOtherYear, locale = locale, withWeekday = true)
                    message.movedTo?.let {
                        resources.getString(R.string.item_detail_msg_opened_moved, date, resources.getString(it.labelRes).lowercase(locale))
                    } ?: resources.getString(R.string.item_detail_msg_opened, date)
                }
                ItemDetailMessage.ItemGone -> resources.getString(R.string.item_detail_msg_gone)
                ItemDetailMessage.SaveFailed -> resources.getString(R.string.item_detail_msg_save_failed)
            }
            launch { snackbarHostState.showSnackbar(text) }
        }
    }
    ItemDetailScreen(
        state = state,
        today = viewModel.today(),
        onBack = onBack,
        onSetUseBy = viewModel::onSetUseBy,
        onMarkOpened = viewModel::onMarkOpened,
        modifier = modifier,
        snackbarHostState = snackbarHostState,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ItemDetailScreen(
    state: ItemDetailUiState,
    today: LocalDate,
    onBack: () -> Unit,
    onSetUseBy: (LocalDate) -> Unit,
    onMarkOpened: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    Scaffold(
        modifier = modifier,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    val title = (state as? ItemDetailUiState.Loaded)?.item?.name.orEmpty()
                    Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { innerPadding ->
        val contentModifier = Modifier.fillMaxSize().padding(innerPadding)
        when (state) {
            ItemDetailUiState.Loading -> Box(contentModifier, contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            ItemDetailUiState.Gone -> Box(contentModifier.padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.item_detail_gone),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
            }
            is ItemDetailUiState.Loaded -> ItemDetailContent(
                item = state.item,
                busy = state.busy,
                today = today,
                onSetUseBy = onSetUseBy,
                onMarkOpened = onMarkOpened,
                modifier = contentModifier,
            )
        }
    }
}

@Composable
private fun ItemDetailContent(
    item: ItemDetailView,
    busy: Boolean,
    today: LocalDate,
    onSetUseBy: (LocalDate) -> Unit,
    onMarkOpened: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    val mediumDate = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (item.isLeftover) {
            Badge(
                text = stringResource(R.string.kitchen_leftovers_badge),
                container = MaterialTheme.colorScheme.tertiaryContainer,
                content = MaterialTheme.colorScheme.onTertiaryContainer,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        UseByCard(item, today, onSetUseBy, Modifier.padding(horizontal = 16.dp))

        Column {
            DetailRow(stringResource(R.string.item_detail_location), locationLabel(item.location))
            item.quantity?.let { quantity ->
                when (quantity) {
                    is Quantity.Amount -> DetailRow(stringResource(R.string.item_detail_amount), quantity.text)
                    is Quantity.AtLevel -> DetailRow(stringResource(R.string.item_detail_level), stringResource(quantity.level.label))
                }
            }
            item.portions?.let { DetailRow(stringResource(R.string.item_detail_portions), it) }
            DetailRow(stringResource(R.string.item_detail_added), item.addedOn.format(mediumDate))
            item.openedOn?.let { DetailRow(stringResource(R.string.item_detail_opened), it.format(mediumDate)) }
        }

        // Item actions. Adjust, used up, thrown out and move join Mark opened here.
        item.openAction?.let { action ->
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FilledTonalButton(onClick = onMarkOpened, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(
                            if (action == OpenAction.OPEN_ONE) R.string.item_detail_open_one else R.string.item_detail_mark_opened,
                        ),
                    )
                }
                if (action == OpenAction.OPEN_ONE) {
                    Text(
                        text = stringResource(R.string.item_detail_open_one_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** The use-by, relative to today and in full, with whether the user set it and an edit button. */
@Composable
private fun UseByCard(item: ItemDetailView, today: LocalDate, onSetUseBy: (LocalDate) -> Unit, modifier: Modifier = Modifier) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.item_detail_use_by),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                when {
                    item.useByDisplay != null -> UseByLine(item.useByDisplay, style = MaterialTheme.typography.titleMedium)
                    item.useBy == null -> Text(stringResource(R.string.item_detail_no_use_by), style = MaterialTheme.typography.titleMedium)
                }
                item.useBy?.let {
                    Text(
                        text = it.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (item.useByUserSet && item.useBy != null) {
                    Badge(
                        text = stringResource(R.string.item_detail_set_by_you),
                        container = MaterialTheme.colorScheme.secondaryContainer,
                        content = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
            IconButton(onClick = { picking = true }) {
                Icon(
                    painter = painterResource(R.drawable.ic_edit),
                    contentDescription = stringResource(
                        if (item.useBy == null) R.string.item_detail_set_use_by else R.string.item_detail_edit_use_by,
                    ),
                )
            }
        }
    }
    if (picking) {
        UseByDatePickerDialog(
            initial = item.useBy ?: today,
            today = today,
            // Bulk-added items are dated as if bought today; older ones are corrected here.
            allowPast = true,
            onPick = {
                onSetUseBy(it)
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    ListItem(
        overlineContent = { Text(label) },
        headlineContent = { Text(value) },
    )
}

private val Location.labelRes: Int
    get() = when (this) {
        Location.PANTRY -> R.string.location_pantry
        Location.FRIDGE -> R.string.location_fridge
        Location.FREEZER -> R.string.location_freezer
    }

private val previewToday = LocalDate.of(2026, 12, 7)

private fun previewItem(daysLeft: Long = 2) = ItemDetailView(
    itemId = 1,
    name = "Canned tomatoes",
    isLeftover = false,
    location = Location.PANTRY,
    quantity = Quantity.Amount("3 can"),
    portions = null,
    addedOn = previewToday.minusDays(4),
    openedOn = null,
    useBy = previewToday.plusDays(daysLeft),
    useByDisplay = UseByDisplay(
        UseByStatus.of(previewToday.plusDays(daysLeft), previewToday, 2),
        UseByLabel.of(previewToday.plusDays(daysLeft), previewToday)!!,
    ),
    useByUserSet = false,
    openAction = OpenAction.OPEN_ONE,
)

@PreviewLightDark
@Composable
private fun ItemDetailPreview() {
    SousTheme {
        ItemDetailScreen(ItemDetailUiState.Loaded(previewItem(daysLeft = 700)), previewToday, {}, {}, {})
    }
}

@PreviewLightDark
@Composable
private fun ItemDetailOpenedPreview() {
    SousTheme {
        ItemDetailScreen(
            ItemDetailUiState.Loaded(
                previewItem(daysLeft = 1).copy(
                    name = "Olive oil",
                    location = Location.FRIDGE,
                    quantity = Quantity.AtLevel(Level.LOW),
                    openedOn = previewToday,
                    useByUserSet = true,
                    openAction = null,
                ),
            ),
            previewToday,
            {},
            {},
            {},
        )
    }
}
