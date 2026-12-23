package com.asmahood.sous.ui.recipes

import android.database.sqlite.SQLiteException
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.asmahood.sous.data.catalog.CatalogRepository
import com.asmahood.sous.data.catalog.IngredientDetail
import com.asmahood.sous.data.importer.ImportedRecipeEntry
import com.asmahood.sous.data.importer.ImportedRecipeStore
import com.asmahood.sous.data.importer.UnsureField
import com.asmahood.sous.data.recipe.IngredientLineDraft
import com.asmahood.sous.data.recipe.RecipeDefaults
import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.data.recipe.RecipeField
import com.asmahood.sous.data.recipe.RecipePhotos
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.recipe.SaveRecipeResult
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.importer.ImportedRecipe
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SeasoningRules
import com.asmahood.sous.engine.model.TrackingMode
import com.asmahood.sous.engine.protein.MainProteinSuggestion
import com.asmahood.sous.engine.units.ConversionResult
import com.asmahood.sous.engine.units.UnitConverter
import com.asmahood.sous.ui.navigation.RecipeForm
import com.asmahood.sous.ui.ingredient.IngredientPickerRow
import com.asmahood.sous.ui.recipes.RecipeFormFields.Companion.digitsOnly
import com.asmahood.sous.ui.recipes.RecipeFormFields.Companion.tagName
import dagger.hilt.android.lifecycle.HiltViewModel
import java.net.URI
import java.net.URISyntaxException
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Creates a recipe, or edits a saved one when the [RecipeForm] route carries its id. What's
 * required is decided by [RecipeRepository.createRecipe]: Save sends the form as it is, and the
 * fields it reports missing are highlighted until they're edited.
 *
 * Each ingredient row is linked to the catalog as it's typed: the catalog's best match
 * ([CatalogRepository.suggestMatch]) is linked straight away, and the user can change it, or pick
 * one when there's no best match, in the picker. Once the recipe saves, the ingredient text of
 * each row whose match the user changed is learned as an alias of the chosen ingredient.
 *
 * A linked row whose unit doesn't convert to its ingredient's base unit ("1 cup broccoli" with
 * broccoli tracked in grams) asks for the equivalent ([IngredientLineRow.unitPrompt]). The answer
 * doesn't hold up Save: once the recipe saves, each valid answer is learned as a unit of the
 * ingredient ([CatalogRepository.learnUnit]), so the question isn't asked again.
 *
 * A Main or Side's main protein follows [MainProteinSuggestion] over the linked rows as they
 * change, until the user picks one. Cuisines and tags are saved through [TagRepository] once the
 * recipe has saved, using its new id. If that fails the recipe is already saved: the form stays,
 * says so, and the next Save updates that recipe instead of creating another.
 *
 * A photo picked or taken is imported into app storage straight away ([RecipePhotos]). The form
 * owns that file until a Save stores it: replacing or removing it deletes it, and so does closing
 * the form without saving. A photo a saved recipe already stores ([savedPhoto]) is never deleted
 * here; the repository deletes it when a Save replaces it. Files left by a form the system stopped
 * are swept up by [RecipeRepository.deleteOrphanPhotos] when the form next opens.
 *
 * Editing loads the saved recipe into the same form. Its rows come back linked as saved and keep
 * their line ids ([IngredientLineRow.savedLineId]); they count as already matched, so no suggestion
 * replaces a saved link until the row's ingredient words change, and the saved ingredient counts as
 * the suggestion, so only picking a different one teaches an alias. A saved main protein is the
 * user's pick. Save updates the recipe. Duplicate and Delete are on the recipe's detail screen.
 *
 * Opened with an import token ([RecipeForm.importToken]), the form is filled from the recipe in
 * [ImportedRecipeStore]. Each line is looked up straight away, and one whose match isn't confident
 * is flagged ([IngredientLineRow.needsConfirm]) until the user confirms or changes it; Save refuses
 * while any are left. The downloaded photo is the form's like a picked one. Before the recipe is
 * first saved, its source URL is looked up again and a saved recipe with the same URL is shown for
 * the user to save another copy or not. It's saved as [RecipeSource.URL] with that URL; a recipe
 * pasted without a link is saved as [RecipeSource.MANUAL]. An entry drafted by AI (#51 AC4) also
 * sets the type, the proteins it suits and a cuisine, and saves with its own source,
 * [RecipeSource.AI]. An unknown token (the app was stopped since the import) shows the import has
 * expired.
 *
 * A recipe read from photos (#17) also brings the photos, shown for reference
 * ([RecipeFormUiState.pages]); Use as recipe photo imports one like a picked photo. The fields AI
 * wasn't sure of are highlighted ([RecipeFormUiState.unsureFields]) until edited, without holding up
 * Save, and its unsure lines ([IngredientLineRow.unsureText]) stay flagged whatever their match until
 * the user checks them.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class RecipeFormViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: RecipeRepository,
    private val catalog: CatalogRepository,
    private val tagRepository: TagRepository,
    private val photos: RecipePhotos,
    private val importStore: ImportedRecipeStore,
) : ViewModel() {

    private val route = savedStateHandle.toRoute<RecipeForm>()

    /** The saved recipe this form edits; null on New recipe. */
    private val editedId: Long? = route.recipeId

    /** The page an imported recipe came from; null when the form wasn't filled from a page. */
    private var sourceUrl: String? = null

    /** How an import is saved when it says so (AI); null to go by [sourceUrl]. */
    private var importSource: RecipeSource? = null

    /** The user chose to save an import whose page another recipe already has. */
    private var duplicateAccepted = false

    /** The form as it opened, for [RecipeFormUiState.isDirty]: empty, or the recipe as loaded. */
    private var initialForm = RecipeFormFields()

    /** The id for the next ingredient row; ids are never reused within a form. */
    private var nextLineId = 0L

    /** The id for the next step; ids are never reused within a form. */
    private var nextStepId = 0L

    /** Compose state, so text fields update synchronously while typing. */
    var uiState by mutableStateOf(RecipeFormUiState(recipeId = editedId, isLoading = editedId != null, form = initialForm))
        private set

    /** The pending match lookup per row id, replaced as the row's ingredient text changes. */
    private val suggestionJobs = mutableMapOf<Long, Job>()

    /** The picker's search text, feeding [pickerJob]. */
    private val pickerQuery = MutableStateFlow("")
    private var pickerJob: Job? = null

    /** Linked ingredients with their units, by id, for working out rows' unit prompts. */
    private val linkedDetails = mutableMapOf<Long, IngredientDetail>()

    /** Ingredient ids whose detail has been asked for, so each is loaded once. */
    private val detailLoads = mutableSetOf<Long>()

    /** Save's offer opened the import's own seasoning (#391): the dish saves once it comes back. */
    private var saveAfterOwnSeasoning = false

    private val _ownSeasoningForms = Channel<OwnSeasoningForm>(Channel.BUFFERED)

    /** Emits the new recipe form to open for the import's own seasoning (#391). */
    val ownSeasoningForms: Flow<OwnSeasoningForm> = _ownSeasoningForms.receiveAsFlow()

    /** The row "Add as a new ingredient" was chosen for, until New ingredient returns. */
    private var newIngredientLineId: Long? = null

    private val _saveFailures = Channel<Unit>(Channel.BUFFERED)

    /** Emits when a save fails in the database; the screen says so and the form stays as it was. */
    val saveFailures: Flow<Unit> = _saveFailures.receiveAsFlow()

    private val _tagSaveFailures = Channel<Unit>(Channel.BUFFERED)

    /**
     * Emits when the recipe saved but its cuisines and tags didn't; the screen says so and the form
     * stays, so Save can try them again.
     */
    val tagSaveFailures: Flow<Unit> = _tagSaveFailures.receiveAsFlow()

    /**
     * The recipe Save updates: the one being edited, or the one an earlier Save created whose
     * cuisines and tags then failed. Null until then, and Save creates one.
     */
    private var createdId: Long? = editedId

    /** The Add a tag field's text, feeding [RecipeFormUiState.tagSuggestions]. */
    private val tagQuery = MutableStateFlow("")

    /** The photo path the saved recipe stores, if any; the form leaves that file to the repository. */
    private var savedPhoto: String? = null

    /** The photo the Save in progress is storing. */
    private var savingPhoto: String? = null

    /** The photo import running, if any; a newer pick cancels it. */
    private var photoJob: Job? = null

    private val _photoFailures = Channel<Unit>(Channel.BUFFERED)

    /** Emits when a picked or taken photo can't be read; the screen says so and the photo stays as it was. */
    val photoFailures: Flow<Unit> = _photoFailures.receiveAsFlow()

    init {
        editedId?.let(::load)
        route.newRecipeType?.let(::startNewSeasoning)
        route.importToken?.let { token ->
            val entry = importStore.take(token)
            if (entry == null) uiState = uiState.copy(importExpired = true) else prefill(entry)
        }
        viewModelScope.launch {
            try {
                repository.deleteOrphanPhotos()
            } catch (e: SQLiteException) {
                // Best effort: the files are swept the next time the form opens.
            }
        }
        viewModelScope.launch {
            tagRepository.observeCuisines().collect { uiState = uiState.copy(allCuisines = it) }
        }
        viewModelScope.launch {
            combine(
                repository.observeRecipeSummaries(),
                repository.observeLibrarySummaries(),
                repository.observeSuits(),
            ) { all, library, suits ->
                val inLibrary = library.mapTo(HashSet()) { it.id }
                all.filter { SeasoningRules.isSeasoningType(it.type) }.map {
                    SeasoningRecipeOption(it.id, it.name, it.type, suits[it.id].orEmpty(), inLibrary = it.id in inLibrary)
                }
            }.collect { uiState = uiState.copy(seasoningRecipes = it) }
        }
        viewModelScope.launch {
            tagQuery.map { tagName(it) }.distinctUntilChanged().debounce(SUGGEST_DELAY_MS).flatMapLatest { q ->
                if (q.isEmpty()) flowOf(emptyList()) else tagRepository.suggestTags(q, TAG_SUGGESTIONS * 2).map { found -> found.map { it.name } }
            }.collect { names ->
                uiState = uiState.copy(tagSuggestions = names.notChosen(uiState.form.tags))
            }
        }
    }

    /**
     * A dish form's Comes with › New (#388): a new recipe of [type], suiting the route's protein.
     * That's how the form opened, so leaving it untouched doesn't ask to discard.
     */
    private fun startNewSeasoning(type: RecipeType) {
        val suits = if (RecipeDefaults.hasSuits(type)) setOfNotNull(route.suitsProtein) else emptySet()
        val form = RecipeFormFields().withType(type).copy(suits = suits)
        initialForm = form
        updateForm(form)
    }

    // ---- Loading a saved recipe ---------------------------------------------------------------

    /** Fills the form with recipe [id] as saved, or closes it if the recipe doesn't exist. */
    private fun load(id: Long) {
        viewModelScope.launch {
            val form = try {
                loadForm(id)
            } catch (e: SQLiteException) {
                null
            }
            if (form == null) {
                uiState = uiState.copy(isLoading = false, recipeGone = true)
                return@launch
            }
            savedPhoto = form.photoPath
            initialForm = form
            uiState = uiState.copy(isLoading = false)
            updateForm(form)
            // Rows whose ingredient is gone load unlinked and get a suggestion like a typed row.
            form.lines.filter { it.link == null }.forEach(::suggest)
        }
    }

    private suspend fun loadForm(id: Long): RecipeFormFields? {
        val draft = repository.getRecipeDraft(id) ?: return null
        val cuisines = tagRepository.observeRecipeCuisines(id).first().map { it.name }
        val tags = tagRepository.observeRecipeTags(id).first().map { it.name }
        val type = draft.type ?: RecipeType.MAIN
        return RecipeFormFields(
            name = draft.name,
            type = type,
            servings = draft.servings.digits(),
            prepMinutes = draft.prepMinutes.digits(),
            cookMinutes = draft.cookMinutes.digits(),
            leftoversKeepDays = draft.leftoversKeepDays?.let { digitsOnly(it.toString()) }
                ?: RecipeDefaults.leftoversKeepDays(type)?.toString()
                ?: RecipeFormFields().leftoversKeepDays,
            freezesWell = draft.freezesWell,
            lines = draft.lines.map { loadedRow(it) },
            steps = draft.steps.map { StepRow(id = nextStepId++, text = StepRow.stepText(it)) },
            cuisines = cuisines,
            mainProtein = draft.mainProtein.takeIf { RecipeDefaults.hasMainProtein(type) },
            suits = draft.suits,
            tags = tags,
            photoPath = draft.photoPath,
            seasoning = draft.seasoning,
            marinateMinHours = RecipeFormFields.formatHours(draft.marinateMinHours),
            marinateMaxHours = RecipeFormFields.formatHours(draft.marinateMaxHours),
            defaultSeasoningId = draft.defaultSeasoningId,
        )
    }

    /**
     * Fills the form from an import. Its photo isn't [savedPhoto], so the form deletes it if it closes
     * unsaved. The form as it opened stays empty, so closing asks to discard the import.
     */
    private fun prefill(entry: ImportedRecipeEntry) {
        val recipe = entry.recipe
        sourceUrl = recipe.sourceUrl.takeIf { it.isNotBlank() }
        importSource = entry.source
        // Its own seasoning (#391) sets the dish's Seasoning; a page doesn't say main or side, so a
        // glaze or dressing makes it a side. One the type can't have stays among the dish's lines.
        var type = entry.type
        var own = recipe.component
        val ownSeasoning = own?.let { component ->
            SeasoningRules.seasoningWith(type ?: RecipeType.MAIN, component.type)
                ?: SeasoningRules.seasoningWith(RecipeType.SIDE, component.type)?.takeIf { type == null }?.also { type = RecipeType.SIDE }
        }
        if (ownSeasoning == null) own = null
        val ingredientLines = if (own == null) recipe.ingredientLines + recipe.component?.ingredientLines.orEmpty() else recipe.ingredientLines
        val lines = ingredientLines.mapIndexedNotNull { index, text ->
            if (text.isBlank()) return@mapIndexedNotNull null
            // Flagged until the lookup says the match is confident, so a quick Save can't skip it;
            // a line AI wasn't sure it read stays flagged until the user checks it.
            IngredientLineRow(id = nextLineId++, text = text.trim(), needsConfirm = true, unsureText = index in entry.unsureLines)
        }
        val form = RecipeFormFields(
            name = recipe.name,
            servings = recipe.servings.digits(),
            prepMinutes = recipe.prepMinutes.digits(),
            cookMinutes = importedCookMinutes(recipe.prepMinutes, recipe.cookMinutes, recipe.totalMinutes).digits(),
            lines = lines,
            steps = recipe.steps.map(StepRow::stepText).filter { it.isNotBlank() }
                .map { StepRow(id = nextStepId++, text = it) },
            photoPath = entry.photoPath,
        ).let { form ->
            val dishType = type ?: return@let form
            form.withType(dishType).copy(
                suits = entry.suits.takeIf { RecipeDefaults.hasSuits(dishType) }.orEmpty(),
                cuisines = listOfNotNull(entry.cuisine),
            )
        }.let { form ->
            if (ownSeasoning == null || own == null) return@let form
            val hours = own.marinateHours.takeIf { ownSeasoning == Seasoning.MARINATED }
            form.copy(seasoning = ownSeasoning, marinateMinHours = hours?.let { RecipeFormFields.formatHours(it) } ?: form.marinateMinHours)
        }
        uiState = uiState.copy(
            importedFrom = sourceUrl?.let(::hostOf),
            unsureFields = entry.unsure,
            pages = entry.pages,
            ownSeasoning = own,
            ownSeasoningPicked = own != null,
        )
        updateForm(form)
        lines.forEach { suggest(it, immediate = true) }
    }

    private fun Int?.digits(): String = this?.let { digitsOnly(it.toString()) }.orEmpty()

    /**
     * A saved line as a row: linked to its ingredient and matched to its ingredient text, with
     * that ingredient as the suggestion, so it's neither looked up again nor learned as an alias
     * unless the user changes it. The text carries the optional flag, as on a typed row.
     */
    private suspend fun loadedRow(line: IngredientLineDraft): IngredientLineRow {
        val text = if (line.optional) IngredientLineText.withOptional(line.originalText, true) else line.originalText
        val row = IngredientLineRow(id = nextLineId++, text = text, savedLineId = line.id)
        val detail = line.ingredientId?.let { catalog.observeIngredient(it).first() } ?: return row
        val ingredient = detail.ingredient
        linkedDetails[ingredient.id] = detail
        detailLoads += ingredient.id
        return row.copy(
            link = LineLink(ingredient.id, ingredient.name),
            matchedText = row.ingredientText,
            suggestedId = ingredient.id,
        )
    }

    // ---- Basics ------------------------------------------------------------------------------

    fun onNameChange(name: String) {
        checked(UnsureField.NAME)
        updateForm(uiState.form.copy(name = name), RecipeField.NAME)
    }

    /** Changes the type; a seasoning the new type can't have goes back to None (or Rubbed and Seasoned carry over, #364 AC1). */
    fun onTypeChange(type: RecipeType) = updateForm(uiState.form.withType(type).withFittingComesWith(), RecipeField.TYPE)

    fun onServingsChange(text: String) {
        checked(UnsureField.SERVINGS)
        updateForm(uiState.form.copy(servings = digitsOnly(text)), RecipeField.SERVINGS)
    }

    fun onPrepMinutesChange(text: String) {
        checked(UnsureField.TIMES)
        updateForm(uiState.form.copy(prepMinutes = digitsOnly(text)))
    }

    fun onCookMinutesChange(text: String) {
        checked(UnsureField.TIMES)
        updateForm(uiState.form.copy(cookMinutes = digitsOnly(text)))
    }

    /** The user has edited [field], so its highlight from an import read from photos goes. */
    private fun checked(field: UnsureField) {
        if (field in uiState.unsureFields) uiState = uiState.copy(unsureFields = uiState.unsureFields - field)
    }

    fun onLeftoversKeepDaysChange(text: String) =
        updateForm(uiState.form.copy(leftoversKeepDays = digitsOnly(text)))

    fun onFreezesWellChange(freezesWell: Boolean) = updateForm(uiState.form.copy(freezesWell = freezesWell))

    /** Changes the Seasoning; a Comes with of the wrong type is dropped (#388). */
    fun onSeasoningChange(seasoning: Seasoning) = updateForm(uiState.form.copy(seasoning = seasoning).withFittingComesWith())

    fun onOpenComesWith() {
        saveAfterOwnSeasoning = false
        if (uiState.comesWithType != null) uiState = uiState.copy(comesWithSheetOpen = true)
    }

    fun onDismissComesWith() {
        uiState = uiState.copy(comesWithSheetOpen = false)
    }

    /** Picks what the dish comes with from the sheet: a recipe's id, or null for None. */
    fun onComesWithChange(id: Long?) {
        uiState = uiState.copy(comesWithSheetOpen = false, ownSeasoningPicked = false)
        updateForm(uiState.form.copy(defaultSeasoningId = id))
    }

    /** Picks the import's own seasoning from the sheet (#391): saved and linked when the dish saves. */
    fun onComesWithOwn() {
        uiState = uiState.copy(comesWithSheetOpen = false, ownSeasoningPicked = uiState.ownSeasoning != null)
        updateForm(uiState.form.copy(defaultSeasoningId = null))
    }

    /**
     * From Save's offer (#391): opens the import's own seasoning in a new recipe form of its type
     * ([ownSeasoningForms]), filled from the import, making the dish's servings and suiting the dish.
     * The recipe it saves comes back through [onNewSeasoning], which links it and saves the dish.
     */
    fun onSaveOwnSeasoning() {
        val own = uiState.pendingOwnSeasoning ?: return
        val entry = ImportedRecipeEntry(
            recipe = ImportedRecipe(
                name = own.name,
                // Enough for the dish it comes with.
                servings = uiState.form.servings.toIntOrNull(),
                prepMinutes = null,
                cookMinutes = null,
                totalMinutes = null,
                ingredientLines = own.ingredientLines,
                steps = own.steps,
                imageUrl = null,
                // No page, so it's never taken for another copy of the dish's page.
                sourceUrl = "",
            ),
            photoPath = null,
            type = own.type,
            suits = setOfNotNull(uiState.suitsProtein),
            cuisine = uiState.form.cuisines.firstOrNull(),
            source = importSource ?: sourceUrl?.let { RecipeSource.URL },
            pages = uiState.pages,
        )
        saveAfterOwnSeasoning = true
        uiState = uiState.copy(ownSeasoningOffer = false)
        _ownSeasoningForms.trySend(OwnSeasoningForm(importStore.put(entry), own.type, uiState.suitsProtein))
    }

    /**
     * From Save's offer (#391): its lines go back among the dish's, to check like the rest, and
     * nothing is linked.
     */
    fun onKeepOwnSeasoning() {
        val own = uiState.ownSeasoning ?: return
        val rows = own.ingredientLines.filter { it.isNotBlank() }.map { IngredientLineRow(id = nextLineId++, text = it.trim(), needsConfirm = true) }
        uiState = uiState.copy(ownSeasoning = null, ownSeasoningPicked = false, ownSeasoningOffer = false)
        updateForm(uiState.form.copy(lines = uiState.form.lines + rows), RecipeField.INGREDIENTS)
        rows.forEach { suggest(it, immediate = true) }
    }

    /** Closes Save's offer without saving (#391). */
    fun onDismissOwnSeasoning() {
        uiState = uiState.copy(ownSeasoningOffer = false)
    }

    /** Closes the sheet for its New …, which opens a new recipe form (#388). */
    fun onNewComesWith() = onDismissComesWith()

    /**
     * The recipe Comes with › New saved, [id]: the dish now comes with it, unless the Seasoning
     * has changed to another type since (then it's only saved).
     */
    fun onNewSeasoning(id: Long) {
        viewModelScope.launch {
            val draft = try {
                repository.getRecipeDraft(id)
            } catch (e: SQLiteException) {
                null
            } ?: return@launch
            val type = draft.type ?: return@launch
            if (type != uiState.comesWithType) {
                saveAfterOwnSeasoning = false
                return@launch
            }
            if (uiState.seasoningRecipes.none { it.id == id }) {
                // Listed straight away; the next list from the database replaces it.
                val option = SeasoningRecipeOption(id, draft.name.trim(), type, draft.suits, draft.libraryStatus == LibraryStatus.LIBRARY)
                uiState = uiState.copy(seasoningRecipes = (uiState.seasoningRecipes + option).sortedBy { it.name.lowercase() })
            }
            updateForm(uiState.form.copy(defaultSeasoningId = id))
            if (saveAfterOwnSeasoning) {
                // The import's own seasoning, saved from Save's offer (#391): the dish saves now.
                saveAfterOwnSeasoning = false
                uiState = uiState.copy(ownSeasoning = null, ownSeasoningPicked = false)
                save()
            }
        }
    }

    /**
     * This form without a Comes with that its Seasoning no longer pairs with (#388): none when it
     * isn't seasoned, or one of another type. A spice rub stays between a Rubbed main and a
     * Seasoned side. Kept while the list hasn't loaded; the repository checks the type on save.
     */
    private fun RecipeFormFields.withFittingComesWith(): RecipeFormFields {
        val id = defaultSeasoningId ?: return this
        val wanted = if (hasSeasoning) SeasoningRules.pairedType(effectiveSeasoning) else null
        val linked = uiState.seasoningRecipes.firstOrNull { it.id == id }?.type
        return if (wanted == null || (linked != null && linked != wanted)) copy(defaultSeasoningId = null) else this
    }

    /** The maximum is checked against the minimum, so editing the minimum clears both highlights. */
    fun onMarinateMinHoursChange(text: String) = updateForm(
        uiState.form.copy(marinateMinHours = RecipeFormFields.hoursText(text)),
        RecipeField.MARINATE_MIN_HOURS,
        RecipeField.MARINATE_MAX_HOURS,
    )

    fun onMarinateMaxHoursChange(text: String) = updateForm(
        uiState.form.copy(marinateMaxHours = RecipeFormFields.hoursText(text)),
        RecipeField.MARINATE_MAX_HOURS,
    )

    /** Adds an empty row at the end and focuses it. */
    fun onAddLine() {
        val row = IngredientLineRow(id = nextLineId++)
        updateForm(uiState.form.copy(lines = uiState.form.lines + row), RecipeField.INGREDIENTS)
        uiState = uiState.copy(focusLineId = row.id)
    }

    /**
     * Updates the row's text. Its link stays while the ingredient words name the same thing
     * ("2 scallions" → "3 scallions, sliced"); otherwise it's dropped and the catalog is asked again.
     */
    fun onLineChange(id: Long, text: String) {
        val lines = uiState.form.lines
        val index = lines.indexOfFirst { it.id == id }
        if (index < 0) return
        val old = lines[index]
        var row = old.copy(text = text)
        val matched = old.matchedText
        if (matched == null || !row.sameIngredientText(matched)) {
            // Still the same saved line, now for another ingredient. A typed ingredient needs no check.
            row = IngredientLineRow(id = id, text = text, savedLineId = old.savedLineId)
            suggest(row)
        } else if (old.unsureText) {
            // The user has corrected the line AI wasn't sure of; only an unsure match still needs a check.
            row = row.copy(unsureText = false, needsConfirm = old.needsConfirm && !old.matchConfident)
        }
        updateForm(uiState.form.copy(lines = lines.map { if (it.id == id) row else it }), RecipeField.INGREDIENTS)
        uiState = uiState.copy(
            unlinkedLines = uiState.unlinkedLines - index,
            unconfirmedLines = uiState.unconfirmedLines - index,
        )
    }

    /** "Looks right" on a flagged row: the user accepts its link as it is. */
    fun onConfirmLine(id: Long) {
        val index = uiState.form.lines.indexOfFirst { it.id == id }
        if (index < 0) return
        updateLine(id) { it.copy(needsConfirm = false, unsureText = false) }
        uiState = uiState.copy(unconfirmedLines = uiState.unconfirmedLines - index)
    }

    /** The screen has scrolled to [RecipeFormUiState.scrollToLineId]. */
    fun onLineScrolled() {
        uiState = uiState.copy(scrollToLineId = null)
    }

    /**
     * Marks the row optional or not by editing its text (see [IngredientLineText.withOptional]),
     * so the text stays the one place the flag lives. The ingredient words don't change, so the
     * link is kept.
     */
    fun onLineOptionalChange(id: Long, optional: Boolean) {
        val row = uiState.form.lines.firstOrNull { it.id == id } ?: return
        val text = IngredientLineText.withOptional(row.text, optional)
        if (text != row.text) onLineChange(id, text)
    }

    /**
     * Looks up [row]'s match, after a short pause unless [immediate], so typing doesn't run one
     * lookup per key. The answer is dropped if the row's ingredient text has changed by then. A
     * flagged row stays flagged unless the match is confident and AI was sure of the line.
     */
    private fun suggest(row: IngredientLineRow, immediate: Boolean = false) {
        suggestionJobs.remove(row.id)?.cancel()
        val text = row.ingredientText
        if (text.isEmpty()) return
        suggestionJobs[row.id] = viewModelScope.launch {
            if (!immediate) delay(SUGGEST_DELAY_MS)
            val suggestion = catalog.suggestMatch(text)
            val best = suggestion.best
            updateLine(row.id) { current ->
                if (current.matchedText != null || current.ingredientText != text) return@updateLine current
                current.copy(
                    link = best?.let { LineLink(it.id, it.name) },
                    matchedText = text,
                    suggestedId = best?.id,
                    candidates = suggestion.candidates,
                    matchConfident = suggestion.confident && best != null,
                    needsConfirm = current.needsConfirm && (current.unsureText || !(suggestion.confident && best != null)),
                )
            }
            suggestionJobs.remove(row.id)
        }
    }

    /** Replaces the row with [id] by [change] of it, clearing its unlinked error once linked. */
    private fun updateLine(id: Long, change: (IngredientLineRow) -> IngredientLineRow) {
        val lines = uiState.form.lines
        val index = lines.indexOfFirst { it.id == id }
        if (index < 0) return
        val row = change(lines[index])
        if (row == lines[index]) return
        updateForm(uiState.form.copy(lines = lines.map { if (it.id == id) row else it }))
        if (row.link != null) uiState = uiState.copy(unlinkedLines = uiState.unlinkedLines - index)
    }

    /** Links the row with [lineId] to the ingredient the user chose, which also confirms it. */
    private fun link(lineId: Long, ingredientId: Long, name: String) {
        suggestionJobs.remove(lineId)?.cancel()
        val index = uiState.form.lines.indexOfFirst { it.id == lineId }
        updateLine(lineId) { row ->
            row.copy(
                link = LineLink(ingredientId, name),
                // A pick made before the lookup answered is for the text as it is now.
                matchedText = row.matchedText ?: row.ingredientText,
                userPicked = true,
                needsConfirm = false,
                unsureText = false,
            )
        }
        if (index >= 0) uiState = uiState.copy(unconfirmedLines = uiState.unconfirmedLines - index)
    }

    // ---- Picker ------------------------------------------------------------------------------

    /** Opens the picker for the row with [lineId], searching for its ingredient text. */
    fun onOpenPicker(lineId: Long) {
        val row = uiState.form.lines.firstOrNull { it.id == lineId } ?: return
        val query = row.ingredientText
        uiState = uiState.copy(picker = LinePickerState(lineId = lineId, query = query))
        pickerQuery.value = query
        pickerJob?.cancel()
        pickerJob = viewModelScope.launch {
            val searches = pickerQuery.map { it.trim() }.distinctUntilChanged().flatMapLatest { q ->
                if (q.isEmpty()) flowOf(q to emptyList()) else catalog.search(q).map { q to it }
            }
            combine(searches, catalog.observeAliases(), catalog.observeCatalog()) { (q, matches), aliases, groups ->
                val categories = groups.associate { it.category.id to it.category.name }
                // The suggestion's shortlist first while the search is still the row's own text.
                val first = if (q == query) row.candidates else emptyList()
                (first + matches).distinctBy { it.id }.map { ingredient ->
                    IngredientPickerRow(
                        id = ingredient.id,
                        name = ingredient.name,
                        aliases = aliases[ingredient.id].orEmpty(),
                        detail = categories[ingredient.categoryId],
                    )
                }
            }.collect { rows ->
                uiState.picker?.let { uiState = uiState.copy(picker = it.copy(rows = rows)) }
            }
        }
    }

    fun onPickerQueryChange(query: String) {
        val picker = uiState.picker ?: return
        uiState = uiState.copy(picker = picker.copy(query = query))
        pickerQuery.value = query
    }

    /** Links the picker's row to the ingredient with [ingredientId] and closes the picker. */
    fun onPick(ingredientId: Long) {
        val picker = uiState.picker ?: return
        val name = picker.rows.firstOrNull { it.id == ingredientId }?.name ?: return
        link(picker.lineId, ingredientId, name)
        onDismissPicker()
    }

    fun onDismissPicker() {
        pickerJob?.cancel()
        pickerJob = null
        uiState = uiState.copy(picker = null)
    }

    /**
     * "Add as a new ingredient" in the picker: closes it and remembers its row, which
     * [onNewIngredient] links once New ingredient returns.
     */
    fun onAddNewIngredient() {
        val picker = uiState.picker ?: return
        newIngredientLineId = picker.lineId
        onDismissPicker()
    }

    /** New ingredient returned [ingredientId]: links it to the row it was added for. */
    fun onNewIngredient(ingredientId: Long) {
        val lineId = newIngredientLineId ?: return
        newIngredientLineId = null
        viewModelScope.launch {
            val name = catalog.observeIngredient(ingredientId).first()?.ingredient?.name ?: return@launch
            link(lineId, ingredientId, name)
        }
    }

    fun onRemoveLine(id: Long) {
        val lines = uiState.form.lines
        val index = lines.indexOfFirst { it.id == id }
        if (index < 0) return
        suggestionJobs.remove(id)?.cancel()
        updateForm(uiState.form.copy(lines = lines.filterNot { it.id == id }))
        fun List<Int>.without() = filter { it != index }.map { if (it > index) it - 1 else it }
        uiState = uiState.copy(
            unlinkedLines = uiState.unlinkedLines.without(),
            unconfirmedLines = uiState.unconfirmedLines.without(),
        )
    }

    /**
     * The keyboard's Next on a row: from the last row, adds a new one unless the last is blank;
     * from any other row, moves to the next.
     */
    fun onLineNext(id: Long) {
        val lines = uiState.form.lines
        val index = lines.indexOfFirst { it.id == id }
        when {
            index < 0 -> return
            index < lines.lastIndex -> uiState = uiState.copy(focusLineId = lines[index + 1].id)
            lines[index].text.isNotBlank() -> onAddLine()
        }
    }

    /** The screen has moved focus to [RecipeFormUiState.focusLineId]. */
    fun onLineFocused() {
        uiState = uiState.copy(focusLineId = null)
    }

    // ---- Cuisines, main protein and tags ------------------------------------------------------

    fun onOpenCuisineSheet() {
        uiState = uiState.copy(cuisineSheetOpen = true)
    }

    fun onDismissCuisineSheet() {
        uiState = uiState.copy(cuisineSheetOpen = false)
    }

    /** Picks the cuisine named [name], or un-picks it if it's picked (ignoring case). */
    fun onToggleCuisine(name: String) {
        val cuisines = uiState.form.cuisines
        if (cuisines.any { it.equals(name, ignoreCase = true) }) onRemoveCuisine(name) else onAddCuisine(name)
    }

    /**
     * Picks the cuisine named [name]: an existing one by its own spelling, or the user's own,
     * which is added to the cuisine list when the recipe saves. Blank or already picked does nothing.
     */
    fun onAddCuisine(name: String) {
        val trimmed = tagName(name)
        if (trimmed.isEmpty()) return
        val cuisines = uiState.form.cuisines
        if (cuisines.any { it.equals(trimmed, ignoreCase = true) }) return
        val spelled = uiState.allCuisines.firstOrNull { it.name.equals(trimmed, ignoreCase = true) }?.name ?: trimmed
        updateForm(uiState.form.copy(cuisines = cuisines + spelled))
    }

    fun onRemoveCuisine(name: String) {
        updateForm(uiState.form.copy(cuisines = uiState.form.cuisines.filterNot { it.equals(name, ignoreCase = true) }))
    }

    /** Picks the main protein; null goes back to following the suggestion. */
    fun onMainProteinChange(protein: Protein?) {
        require(protein != Protein.VEGETABLES) { "Vegetables is only for suits" }
        updateForm(uiState.form.copy(mainProtein = protein))
    }

    /** Adds [protein] to what the rub or marinade suits, or takes it off. */
    fun onToggleSuits(protein: Protein) {
        require(protein != Protein.NONE) { "suits can't contain NONE" }
        val suits = uiState.form.suits
        updateForm(uiState.form.copy(suits = if (protein in suits) suits - protein else suits + protein))
    }

    /** The Add a tag field's text. A comma adds what's before it as a tag. */
    fun onTagQueryChange(text: String) {
        if (',' in text) {
            val parts = text.split(',')
            parts.dropLast(1).forEach { addTag(it) }
            setTagQuery(parts.last())
        } else {
            setTagQuery(text)
        }
    }

    /** Adds [name] as a tag (a suggestion, or the field's text on Done) and clears the field. */
    fun onAddTag(name: String) {
        addTag(name)
        setTagQuery("")
    }

    fun onRemoveTag(name: String) {
        updateForm(uiState.form.copy(tags = uiState.form.tags.filterNot { it.equals(name, ignoreCase = true) }))
    }

    private fun addTag(name: String) {
        val trimmed = tagName(name)
        val chosen = uiState.form.tags
        if (trimmed.isEmpty() || chosen.any { it.equals(trimmed, ignoreCase = true) }) return
        updateForm(uiState.form.copy(tags = chosen + trimmed))
        uiState = uiState.copy(tagSuggestions = uiState.tagSuggestions.notChosen(uiState.form.tags))
    }

    private fun setTagQuery(text: String) {
        uiState = uiState.copy(tagQuery = text, tagSuggestions = if (tagName(text).isEmpty()) emptyList() else uiState.tagSuggestions)
        tagQuery.value = text
    }

    /** Up to [TAG_SUGGESTIONS] of these names that aren't among [chosen] (ignoring case). */
    private fun List<String>.notChosen(chosen: List<String>): List<String> =
        filter { name -> chosen.none { it.equals(name, ignoreCase = true) } }.take(TAG_SUGGESTIONS)

    // ---- Steps -------------------------------------------------------------------------------

    /** Adds an empty step at the end and focuses it. */
    fun onAddStep() {
        checked(UnsureField.STEPS)
        val step = StepRow(id = nextStepId++)
        updateForm(uiState.form.copy(steps = uiState.form.steps + step))
        uiState = uiState.copy(focusStepId = step.id)
    }

    /** Updates the step's text, line breaks turned into spaces (see [StepRow.stepText]). */
    fun onStepChange(id: Long, text: String) {
        val steps = uiState.form.steps
        if (steps.none { it.id == id }) return
        val stepText = StepRow.stepText(text)
        checked(UnsureField.STEPS)
        updateForm(uiState.form.copy(steps = steps.map { if (it.id == id) it.copy(text = stepText) else it }))
    }

    fun onRemoveStep(id: Long) {
        val steps = uiState.form.steps
        if (steps.none { it.id == id }) return
        checked(UnsureField.STEPS)
        updateForm(uiState.form.copy(steps = steps.filterNot { it.id == id }))
    }

    /**
     * The keyboard's Next on a step: from the last step, adds a new one unless the last is blank;
     * from any other step, moves to the next.
     */
    fun onStepNext(id: Long) {
        val steps = uiState.form.steps
        val index = steps.indexOfFirst { it.id == id }
        when {
            index < 0 -> return
            index < steps.lastIndex -> uiState = uiState.copy(focusStepId = steps[index + 1].id)
            steps[index].text.isNotBlank() -> onAddStep()
        }
    }

    /** The screen has moved focus to [RecipeFormUiState.focusStepId]. */
    fun onStepFocused() {
        uiState = uiState.copy(focusStepId = null)
    }

    /**
     * Moves the step with [id] to [toIndex] among the steps, clamped to the list; the steps
     * between shift over. Drag and the Move up / Move down accessibility actions both land here.
     */
    fun onMoveStep(id: Long, toIndex: Int) {
        val steps = uiState.form.steps
        val from = steps.indexOfFirst { it.id == id }
        if (from < 0) return
        val to = toIndex.coerceIn(0, steps.lastIndex)
        if (to == from) return
        val moved = steps.toMutableList().apply { add(to, removeAt(from)) }
        checked(UnsureField.STEPS)
        updateForm(uiState.form.copy(steps = moved))
    }

    /** Sets the answer to the unit prompt with [key], shared by every row asking it. */
    /** The uri to hand the camera app (TakePicture). */
    fun photoCaptureUri(): Uri = photos.captureUri()

    /** The photo picker's result; null when the user backed out. */
    fun onPhotoPicked(uri: Uri?) {
        if (uri != null) importPhoto { photos.import(uri) }
    }

    /** The camera's result: true when it wrote a photo to [photoCaptureUri]. */
    fun onPhotoTaken(success: Boolean) {
        if (success) {
            importPhoto { photos.importCapture() }
        } else {
            viewModelScope.launch { photos.discardCapture() }
        }
    }

    /** Use as recipe photo on photo [index] of an import read from photos (#17 AC4): imported like a picked one. */
    fun onUsePageAsPhoto(index: Int) {
        val page = uiState.pages.getOrNull(index) ?: return
        importPhoto { photos.importBytes(page) }
    }

    fun onRemovePhoto() {
        photoJob?.cancel()
        uiState = uiState.copy(photoImporting = false)
        setPhoto(null)
    }

    /** Imports a photo with [import] and shows it in place of the current one. */
    private fun importPhoto(import: suspend () -> String?) {
        // A newer pick wins; the one it cancels deletes its own file.
        photoJob?.cancel()
        uiState = uiState.copy(photoImporting = true)
        photoJob = viewModelScope.launch {
            val path = import()
            uiState = uiState.copy(photoImporting = false)
            if (path == null) _photoFailures.send(Unit) else setPhoto(path)
        }
    }

    /** Shows [path] as the photo, deleting the one it replaces if only this form holds it. */
    private fun setPhoto(path: String?) {
        val old = uiState.form.photoPath
        if (old == path) return
        updateForm(uiState.form.copy(photoPath = path))
        // A Save in progress may be storing the old photo; it deletes it afterwards if not.
        val saving = uiState.isSaving && old == savingPhoto
        if (old != null && old != savedPhoto && !saving) viewModelScope.launch { photos.delete(old) }
    }

    override fun onCleared() {
        // Closed without saving this photo: nothing else will ever use the file.
        val photo = uiState.form.photoPath
        if (photo != null && photo != savedPhoto) photos.deleteInBackground(photo)
    }

    fun onUnitAnswerChange(key: UnitKey, text: String) {
        uiState = uiState.copy(unitAnswers = uiState.unitAnswers + (key to UnitPrompt.answerText(text)))
    }

    /**
     * Saves the form. Rows still flagged for a check stop it first: they're highlighted and the
     * first is scrolled to. An import not yet saved is then looked up by its source URL; a match
     * asks the user ([RecipeFormUiState.duplicateOf]) instead of saving.
     */
    fun save() {
        val state = uiState
        if (!state.canAct) return
        val unconfirmed = state.form.lines.indices.filter { state.form.lines[it].let { row -> row.needsConfirm && row.text.isNotBlank() } }
        if (unconfirmed.isNotEmpty()) {
            uiState = state.copy(unconfirmedLines = unconfirmed, scrollToLineId = state.form.lines[unconfirmed.first()].id)
            return
        }
        uiState = state.copy(isSaving = true)
        savingPhoto = state.form.photoPath
        viewModelScope.launch {
            try {
                if (isDuplicate()) return@launch
                if (uiState.pendingOwnSeasoning != null) {
                    // Its own seasoning first (#391); the offer saves the dish once that's saved.
                    uiState = uiState.copy(ownSeasoningOffer = true)
                    return@launch
                }
                var draft = state.form.toDraft(state.suggestedProtein)
                sourceUrl?.let { draft = draft.copy(source = RecipeSource.URL, sourceUrl = it) }
                importSource?.let { draft = draft.copy(source = it) }
                when (val result = saveRecipe(draft)) {
                    // The edited recipe was deleted meanwhile.
                    null -> uiState = uiState.copy(recipeGone = true)
                    is SaveRecipeResult.Saved -> {
                        createdId = result.id
                        savedPhoto = state.form.photoPath
                        if (saveCuisinesAndTags(result.id, state.form)) {
                            learnUnits(state)
                            learnAliases(state.form.lines)
                            uiState = uiState.copy(savedId = result.id)
                        }
                    }
                    is SaveRecipeResult.Invalid ->
                        uiState = uiState.copy(
                            missing = result.missing,
                            outOfRange = result.outOfRange,
                            unlinkedLines = result.unlinkedLines,
                            scrollToLineId = result.unlinkedLines.firstOrNull()?.let { state.form.lines.getOrNull(it)?.id },
                        )
                }
            } catch (e: SQLiteException) {
                // Nothing was saved; the form stays as entered so the user can try again.
                _saveFailures.send(Unit)
            } finally {
                uiState = uiState.copy(isSaving = false)
                // Replaced while saving and not stored after all: only this form held it.
                val stored = savingPhoto
                savingPhoto = null
                if (stored != null && stored != uiState.form.photoPath && stored != savedPhoto) {
                    photos.deleteInBackground(stored)
                }
            }
        }
    }

    /** From the duplicate question: save another recipe from the same page. */
    fun onSaveAnyway() {
        if (uiState.duplicateOf == null) return
        duplicateAccepted = true
        uiState = uiState.copy(duplicateOf = null)
        save()
    }

    /** From the duplicate question: don't save. */
    fun onDismissDuplicate() {
        uiState = uiState.copy(duplicateOf = null)
    }

    /**
     * Whether an import about to be created first has a saved recipe from the same page, which is
     * then put to the user. A failed lookup doesn't stop the save.
     */
    private suspend fun isDuplicate(): Boolean {
        val url = sourceUrl ?: return false
        if (duplicateAccepted || createdId != null) return false
        val existing = try {
            repository.findBySourceUrl(url)
        } catch (e: SQLiteException) {
            null
        } ?: return false
        uiState = uiState.copy(duplicateOf = existing)
        return true
    }

    /**
     * Updates the edited recipe or the one an earlier Save created; otherwise creates one. Null when
     * the recipe to update no longer exists.
     */
    private suspend fun saveRecipe(draft: RecipeDraft): SaveRecipeResult? =
        createdId.let { id -> if (id != null) repository.updateRecipe(id, draft) else repository.createRecipe(draft) }

    /**
     * Saves the form's cuisines (adding the user's own to the list) and tags on recipe [id]. Returns
     * false, after telling the screen, if the database fails: the recipe itself is already saved.
     */
    private suspend fun saveCuisinesAndTags(id: Long, form: RecipeFormFields): Boolean = try {
        val cuisineIds = form.cuisines.mapTo(mutableSetOf()) { tagRepository.addCuisine(it) }
        tagRepository.setRecipeCuisines(id, cuisineIds)
        tagRepository.setRecipeTags(id, form.tags)
        true
    } catch (e: SQLiteException) {
        _tagSaveFailures.send(Unit)
        false
    }

    /**
     * Teaches the catalog the ingredient text of each row whose match the user changed, so the
     * next recipe with that text matches it. Learning is a convenience and the recipe is already
     * saved, so a row that fails is skipped: its text will simply be suggested again next time.
     */
    private suspend fun learnAliases(lines: List<IngredientLineRow>) {
        lines.filter { it.correctsSuggestion }.forEach { row ->
            try {
                catalog.learnAlias(row.link!!.ingredientId, row.ingredientText)
            } catch (e: SQLiteException) {
                // Skipped; see above.
            }
        }
    }

    /**
     * Teaches the catalog the equivalent answered for each unit prompt still showing, once per
     * ingredient and unit. Like [learnAliases], a failure is skipped: the prompt simply shows again
     * the next time that unit is used.
     */
    private suspend fun learnUnits(state: RecipeFormUiState) {
        state.form.lines.mapNotNull { it.unitPrompt }.distinctBy { it.key }.forEach { prompt ->
            val answer = UnitPrompt.parseAnswer(state.unitAnswers[prompt.key]) ?: return@forEach
            try {
                catalog.learnUnit(prompt.ingredientId, prompt.unit, prompt.factorFor(answer))
            } catch (e: SQLiteException) {
                // Skipped; see above.
            }
        }
    }

    /**
     * Sets the form, with each row's unit prompt worked out afresh, and clears the highlights of
     * the [edited] fields.
     */
    private fun updateForm(form: RecipeFormFields, vararg edited: RecipeField) {
        val prompted = form.copy(lines = form.lines.map { it.copy(unitPrompt = unitPrompt(it)) })
        uiState = uiState.copy(
            form = prompted,
            isDirty = prompted.content() != initialForm.content(),
            missing = uiState.missing - edited.toSet(),
            outOfRange = uiState.outOfRange - edited.toSet(),
            suggestedProtein = suggestProtein(prompted.lines),
        )
        loadDetails(prompted.lines)
    }

    /** The main protein [MainProteinSuggestion] picks from the rows whose ingredient detail has loaded. */
    private fun suggestProtein(lines: List<IngredientLineRow>): Protein {
        val linked = lines.mapNotNull { row -> row.link?.let { linkedDetails[it.ingredientId] }?.let { row to it } }
        val recipeLines = linked.mapIndexed { position, (row, detail) ->
            val draft = row.toDraft()
            RecipeIngredient(
                recipeId = 0,
                position = position,
                originalText = row.text,
                ingredientId = detail.ingredient.id,
                amount = draft.amount,
                unit = draft.unit.takeIf { draft.amount != null },
                optional = draft.optional,
            )
        }
        val details = linked.associate { (_, detail) -> detail.ingredient.id to detail }
        return MainProteinSuggestion.suggest(
            recipeLines,
            details.mapValues { it.value.ingredient },
            details.mapValues { it.value.units },
        )
    }

    /** Loads the detail of each newly linked ingredient, then works out the rows' prompts again. */
    private fun loadDetails(lines: List<IngredientLineRow>) {
        lines.mapNotNull { it.link?.ingredientId }.filter { detailLoads.add(it) }.forEach { id ->
            viewModelScope.launch {
                val detail = catalog.observeIngredient(id).first() ?: return@launch
                linkedDetails[id] = detail
                updateForm(uiState.form)
            }
        }
    }

    /** The row's unit prompt: see [unitPromptFor]. Null until its ingredient's detail has loaded. */
    private fun unitPrompt(row: IngredientLineRow): UnitPrompt? {
        val detail = row.link?.let { linkedDetails[it.ingredientId] } ?: return null
        return unitPromptFor(row.parsed?.unit, detail)
    }

    internal companion object {
        /** How long typing pauses before a row's match is looked up. */
        private const val SUGGEST_DELAY_MS = 300L

        /**
         * The cook time to fill from an import: the page's cook time, or when it gives only a total,
         * the total less the prep time, if anything is left.
         */
        fun importedCookMinutes(prep: Int?, cook: Int?, total: Int?): Int? =
            cook ?: total?.let { it - (prep ?: 0) }?.takeIf { it > 0 }

        /** The site [url] is on, without "www."; null when it has no host. */
        fun hostOf(url: String): String? = try {
            URI(url.trim()).host?.removePrefix("www.")?.takeIf { it.isNotEmpty() }
        } catch (e: URISyntaxException) {
            null
        }

        /** Most tag suggestions shown under the Add a tag field. */
        const val TAG_SUGGESTIONS = 5

        /**
         * What to ask about a line in [unit] of the ingredient in [detail]: null when the unit
         * converts to its base unit, and also when there is nothing worth asking, as for a
         * level-tracked ingredient, which has no amounts to convert to. A plain count (no unit) on a
         * gram or millilitre ingredient asks for one whole item, saved as
         * [UnitConverter.PLAIN_COUNT_UNIT].
         */
        fun unitPromptFor(unit: String?, detail: IngredientDetail): UnitPrompt? {
            val ingredient = detail.ingredient
            if (ingredient.trackingMode == TrackingMode.LEVEL) return null
            val result = UnitConverter.toBase(1.0, unit, ingredient, detail.units)
            if (result !is ConversionResult.NeedsConversion) return null
            return UnitPrompt(
                ingredientId = ingredient.id,
                ingredientName = ingredient.name,
                unit = result.unit ?: UnitConverter.PLAIN_COUNT_UNIT,
                baseUnit = ingredient.baseUnit,
                eachUnitName = ingredient.eachUnitName,
            )
        }
    }
}

/** A new recipe form for an import's own seasoning (#391): [token] in the import store, of [type], suiting [protein]. */
data class OwnSeasoningForm(val token: String, val type: RecipeType, val protein: Protein?)
