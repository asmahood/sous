package com.asmahood.sous.ui.recipes

import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.asmahood.sous.R
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.ui.ingredient.SectionLabel

/**
 * Cuisines, the main protein (or, for rubs, marinades, glazes and dressings, what it suits; a snack
 * or dessert has neither) and free-form tags.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaggingSection(state: RecipeFormUiState, actions: RecipeFormActions) {
    val form = state.form
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel(stringResource(R.string.recipe_form_tagging))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FieldLabel(stringResource(R.string.recipe_form_cuisine))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                form.cuisines.forEach { name -> RemovableChip(name, onRemove = { actions.onRemoveCuisine(name) }) }
                AssistChip(
                    onClick = actions.onOpenCuisineSheet,
                    label = { Text(stringResource(R.string.recipe_form_add_cuisine)) },
                    leadingIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_add),
                            contentDescription = null,
                            modifier = Modifier.size(AssistChipDefaults.IconSize),
                        )
                    },
                )
            }
        }
        if (form.hasMainProtein) {
            MainProteinField(state, actions.onMainProteinChange)
        } else if (form.hasSuits) {
            SuitsChoice(form.suits, actions.onToggleSuits)
        }
        TagsField(state, actions)
    }
    if (state.cuisineSheetOpen) CuisineSheet(state, actions)
}

@Composable
private fun FieldLabel(text: String) {
    Text(text = text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A picked cuisine or tag; tapping it removes it. */
@Composable
private fun RemovableChip(name: String, onRemove: () -> Unit) {
    val description = stringResource(R.string.recipe_form_remove_chip, name)
    InputChip(
        selected = false,
        onClick = onRemove,
        label = { Text(name) },
        modifier = Modifier.semantics { contentDescription = description },
        trailingIcon = {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = null,
                modifier = Modifier.size(InputChipDefaults.IconSize),
            )
        },
    )
}

/** The main protein: the suggestion until the user picks one, with a way back to it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainProteinField(state: RecipeFormUiState, onChange: (Protein?) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val suggested = stringResource(proteinLabel(state.suggestedProtein))
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = stringResource(proteinLabel(state.mainProtein)),
            onValueChange = {},
            readOnly = true,
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
            label = { Text(stringResource(R.string.recipe_form_main_protein)) },
            supportingText = {
                Text(
                    if (state.followsSuggestion) {
                        stringResource(R.string.recipe_form_main_protein_suggested)
                    } else {
                        stringResource(R.string.recipe_form_main_protein_picked, suggested)
                    },
                )
            },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            singleLine = true,
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (!state.followsSuggestion) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.recipe_form_main_protein_use_suggestion, suggested)) },
                    onClick = {
                        onChange(null)
                        expanded = false
                    },
                )
            }
            RecipeFormFields.MAIN_PROTEINS.forEach { protein ->
                DropdownMenuItem(
                    text = { Text(stringResource(proteinLabel(protein))) },
                    onClick = {
                        onChange(protein)
                        expanded = false
                    },
                    trailingIcon = if (protein == state.mainProtein) {
                        { Icon(painterResource(R.drawable.ic_check), contentDescription = null) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

/** What a rub or marinade suits: any of the proteins, or Vegetables. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SuitsChoice(suits: Set<Protein>, onToggle: (Protein) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FieldLabel(stringResource(R.string.recipe_form_suits))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            RecipeFormFields.SUITS.forEach { protein ->
                val selected = protein in suits
                FilterChip(
                    selected = selected,
                    onClick = { onToggle(protein) },
                    label = { Text(stringResource(proteinLabel(protein))) },
                    leadingIcon = if (selected) {
                        {
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
                                contentDescription = null,
                                modifier = Modifier.size(FilterChipDefaults.IconSize),
                            )
                        }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

/**
 * The recipe's tags, a field to add one, and tags used before that match what's typed. While the
 * field is focused the suggestions under it are kept in view, above the keyboard.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun TagsField(state: RecipeFormUiState, actions: RecipeFormActions) {
    val bringIntoViewRequester = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible
    LaunchedEffect(focused, state.tagSuggestions, state.form.tags.size, imeVisible) {
        if (focused) bringIntoViewRequester.bringIntoView()
    }
    Column(
        modifier = Modifier.bringIntoViewRequester(bringIntoViewRequester),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FieldLabel(stringResource(R.string.recipe_form_tags))
        if (state.form.tags.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.form.tags.forEach { name -> RemovableChip(name, onRemove = { actions.onRemoveTag(name) }) }
            }
        }
        OutlinedTextField(
            value = state.tagQuery,
            onValueChange = actions.onTagQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused },
            placeholder = { Text(stringResource(R.string.recipe_form_add_tag)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { actions.onAddTag(state.tagQuery) }),
        )
        if (state.tagSuggestions.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                state.tagSuggestions.forEach { name ->
                    val description = stringResource(R.string.recipe_form_add_tag_suggestion, name)
                    SuggestionChip(
                        onClick = { actions.onAddTag(name) },
                        label = { Text(name) },
                        modifier = Modifier.semantics { contentDescription = description },
                    )
                }
            }
        }
    }
}

/** Every cuisine to toggle, plus the user's own: picked ones not in the list yet and a field to add more. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CuisineSheet(state: RecipeFormUiState, actions: RecipeFormActions) {
    var own by rememberSaveable { mutableStateOf("") }
    val addOwn = {
        actions.onAddCuisine(own)
        own = ""
    }
    val listed = state.allCuisines.map { it.name }
    val pending = state.form.cuisines.filter { name -> listed.none { it.equals(name, ignoreCase = true) } }
    ModalBottomSheet(
        onDismissRequest = actions.onDismissCuisineSheet,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.recipe_cuisine_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listed + pending).forEach { name ->
                    val selected = state.form.cuisines.any { it.equals(name, ignoreCase = true) }
                    FilterChip(
                        selected = selected,
                        onClick = { actions.onToggleCuisine(name) },
                        label = { Text(name) },
                        leadingIcon = if (selected) {
                            {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    modifier = Modifier.size(FilterChipDefaults.IconSize),
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
            }
            val addDescription = stringResource(R.string.recipe_cuisine_own_add, own.trim())
            OutlinedTextField(
                value = own,
                onValueChange = { own = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.recipe_cuisine_own)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { addOwn() }),
                trailingIcon = {
                    IconButton(onClick = addOwn, enabled = own.isNotBlank()) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = addDescription)
                    }
                },
            )
        }
    }
}

@StringRes
internal fun proteinLabel(protein: Protein): Int = when (protein) {
    Protein.CHICKEN -> R.string.protein_chicken
    Protein.TURKEY -> R.string.protein_turkey
    Protein.BEEF -> R.string.protein_beef
    Protein.PORK -> R.string.protein_pork
    Protein.LAMB -> R.string.protein_lamb
    Protein.FISH -> R.string.protein_fish
    Protein.SEAFOOD -> R.string.protein_seafood
    Protein.TOFU -> R.string.protein_tofu
    Protein.LEGUMES -> R.string.protein_legumes
    Protein.EGGS -> R.string.protein_eggs
    Protein.VEGETABLES -> R.string.protein_vegetables
    Protein.NONE -> R.string.protein_none
}
