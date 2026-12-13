package com.asmahood.sous.ui.importer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asmahood.sous.R
import com.asmahood.sous.engine.importer.ImportedRecipe
import com.asmahood.sous.engine.importer.PastedRecipeText

/**
 * The import of a page shared to Sous (#16): progress while it's fetched, a warning when a saved
 * recipe already comes from the page, what went wrong when it can't be fetched, and boxes to paste
 * the ingredients and steps when the page has no recipe data (or instead of a failed fetch).
 *
 * Calls [onReady] with the [com.asmahood.sous.data.importer.ImportedRecipeStore] token once the
 * recipe is ready for the form, and [onOpenExisting] with the saved recipe's id.
 */
@Composable
fun ImportRecipeScreen(
    viewModel: ImportRecipeViewModel,
    onReady: (token: String) -> Unit,
    onOpenExisting: (recipeId: Long) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state) {
        (state as? ImportState.Ready)?.let { onReady(it.token) }
    }
    ImportRecipeContent(
        state = state,
        onBack = onBack,
        onOpenExisting = onOpenExisting,
        onImportAnyway = viewModel::importAnyway,
        onRetry = viewModel::retry,
        onPasted = { ingredients, steps ->
            viewModel.importPasted(pastedRecipe(ingredients, steps, viewModel.sourceUrl))
        },
        modifier = modifier,
    )
}

/** The recipe in the paste boxes: one ingredient or step per line, from the page at [sourceUrl]. */
internal fun pastedRecipe(ingredients: String, steps: String, sourceUrl: String?) = ImportedRecipe(
    name = "",
    servings = null,
    prepMinutes = null,
    cookMinutes = null,
    totalMinutes = null,
    ingredientLines = PastedRecipeText.ingredientLines(ingredients),
    steps = PastedRecipeText.steps(steps),
    imageUrl = null,
    sourceUrl = sourceUrl.orEmpty(),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ImportRecipeContent(
    state: ImportState,
    onBack: () -> Unit,
    onOpenExisting: (Long) -> Unit,
    onImportAnyway: () -> Unit,
    onRetry: () -> Unit,
    onPasted: (ingredients: String, steps: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Paste instead, chosen after a failed fetch or a share without a link.
    var pasting by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.import_recipe_title), modifier = Modifier.semantics { heading() })
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(R.drawable.ic_arrow_back),
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when {
                state == ImportState.NoRecipe ->
                    PasteRecipe(title = stringResource(R.string.import_no_recipe_title), onContinue = onPasted)
                pasting && (state == ImportState.Offline || state == ImportState.Failed || state == ImportState.NoLink) ->
                    PasteRecipe(title = null, onContinue = onPasted)
                else -> when (state) {
                    ImportState.Checking, ImportState.Fetching, is ImportState.Ready -> Fetching()
                    is ImportState.Duplicate -> Duplicate(
                        name = state.existing.name,
                        onOpenExisting = { onOpenExisting(state.existing.id) },
                        onImportAnyway = onImportAnyway,
                    )
                    ImportState.Offline -> Problem(
                        title = stringResource(R.string.import_offline_title),
                        body = stringResource(R.string.import_offline_body),
                        onRetry = onRetry,
                        onPasteInstead = { pasting = true },
                    )
                    ImportState.Failed -> Problem(
                        title = stringResource(R.string.import_failed_title),
                        body = stringResource(R.string.import_failed_body),
                        onRetry = onRetry,
                        onPasteInstead = { pasting = true },
                    )
                    ImportState.NoLink -> Problem(
                        title = stringResource(R.string.import_no_link_title),
                        body = null,
                        onRetry = null,
                        onPasteInstead = { pasting = true },
                    )
                    ImportState.NoRecipe -> Unit // Handled above.
                }
            }
        }
    }
}

@Composable
private fun Fetching() {
    CircularProgressIndicator()
    Text(
        text = stringResource(R.string.import_fetching),
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Message(title: String?, body: String?) {
    if (title != null) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
    }
    if (body != null) {
        Text(
            text = body,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Duplicate(name: String, onOpenExisting: () -> Unit, onImportAnyway: () -> Unit) {
    Message(
        title = stringResource(R.string.import_duplicate_title),
        body = stringResource(R.string.import_duplicate_body, name),
    )
    Button(onClick = onOpenExisting, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.import_action_open_existing))
    }
    OutlinedButton(onClick = onImportAnyway, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.import_action_import_anyway))
    }
}

@Composable
private fun Problem(title: String, body: String?, onRetry: (() -> Unit)?, onPasteInstead: () -> Unit) {
    Message(title, body)
    if (onRetry != null) {
        Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.import_action_try_again))
        }
    }
    OutlinedButton(onClick = onPasteInstead, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.import_action_paste_instead))
    }
}

/** Boxes for the ingredients and steps, one per line; [title] heads them when the page had no recipe data. */
@Composable
private fun PasteRecipe(title: String?, onContinue: (ingredients: String, steps: String) -> Unit) {
    var ingredients by rememberSaveable { mutableStateOf("") }
    var steps by rememberSaveable { mutableStateOf("") }
    Message(title = title, body = stringResource(R.string.import_paste_body))
    OutlinedTextField(
        value = ingredients,
        onValueChange = { ingredients = it },
        label = { Text(stringResource(R.string.import_paste_ingredients_label)) },
        placeholder = { Text(stringResource(R.string.import_paste_hint)) },
        minLines = 4,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = steps,
        onValueChange = { steps = it },
        label = { Text(stringResource(R.string.import_paste_steps_label)) },
        placeholder = { Text(stringResource(R.string.import_paste_hint)) },
        minLines = 4,
        modifier = Modifier.fillMaxWidth(),
    )
    Button(
        onClick = { onContinue(ingredients, steps) },
        enabled = ingredients.isNotBlank() || steps.isNotBlank(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(stringResource(R.string.import_action_continue))
    }
}
