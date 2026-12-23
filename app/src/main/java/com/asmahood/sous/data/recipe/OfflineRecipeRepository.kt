package com.asmahood.sous.data.recipe

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import com.asmahood.sous.data.db.entity.RecipeStepEntity
import com.asmahood.sous.data.db.entity.RecipeSuitsEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.data.tag.TagRepository
import com.asmahood.sous.engine.importer.SourceUrl
import com.asmahood.sous.engine.model.CookNote
import com.asmahood.sous.engine.model.DishRole
import com.asmahood.sous.engine.model.LibraryStatus
import com.asmahood.sous.engine.model.MealStatus
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import com.asmahood.sous.engine.model.SeasoningRules
import com.asmahood.sous.engine.model.SlotKind
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** [RecipeRepository] backed by the Room database. */
@Singleton
class OfflineRecipeRepository @Inject constructor(
    private val db: SousDatabase,
    private val clock: Clock,
    private val tagRepository: TagRepository,
    private val photos: RecipePhotos,
) : RecipeRepository {

    private val recipeDao = db.recipeDao()

    override fun observeRecipeSummaries(): Flow<List<RecipeSummary>> = recipeDao.observeSummaries()

    override fun observeLibrarySummaries(): Flow<List<RecipeSummary>> = recipeDao.observeSummariesWithStatus(LibraryStatus.LIBRARY)

    override fun observeSuits(): Flow<Map<Long, Set<Protein>>> =
        recipeDao.observeAllSuits().map { rows ->
            rows.groupBy({ it.recipeId }, { it.protein }).mapValues { (_, proteins) -> proteins.toSet() }
        }

    override suspend fun setLibraryStatus(id: Long, status: LibraryStatus): Boolean =
        recipeDao.setLibraryStatus(id, status, clock.instant()) > 0

    override suspend fun createRecipe(draft: RecipeDraft): SaveRecipeResult {
        checkValues(draft)
        return db.withTransaction {
            val valid = when (val checked = validate(draft)) {
                is Checked.Invalid -> return@withTransaction checked.result
                is Checked.Valid -> checked
            }
            val now = clock.instant()
            val id = recipeDao.insert(
                RecipeEntity(
                    name = valid.name,
                    type = valid.type,
                    servings = valid.servings,
                    prepMinutes = draft.prepMinutes,
                    cookMinutes = draft.cookMinutes,
                    photoPath = draft.photoPath?.takeIf { it.isNotBlank() },
                    mainProtein = valid.mainProtein,
                    leftoversKeepDays = leftoversKeepDays(draft, valid.type),
                    freezesWell = RecipeDefaults.hasLeftovers(valid.type) && draft.freezesWell,
                    seasoning = valid.seasoning,
                    marinateMinHours = valid.marinateMinHours,
                    marinateMaxHours = valid.marinateMaxHours,
                    defaultSeasoningId = comesWith(draft, valid, recipeId = null),
                    libraryStatus = draft.libraryStatus,
                    source = draft.source,
                    sourceUrl = draft.sourceUrl?.takeIf { it.isNotBlank() }?.let(SourceUrl::normalise),
                    createdAt = now,
                    updatedAt = now,
                ),
            )
            recipeDao.insertIngredients(valid.lines.mapIndexed { position, line -> valid.lineEntity(id, position, line) })
            insertSteps(id, valid.steps)
            insertSuits(id, valid.suits)
            SaveRecipeResult.Saved(id)
        }
    }

    override suspend fun getRecipeDraft(id: Long): RecipeDraft? = db.withTransaction {
        val recipe = recipeDao.getById(id) ?: return@withTransaction null
        RecipeDraft(
            name = recipe.name,
            type = recipe.type,
            servings = recipe.servings,
            prepMinutes = recipe.prepMinutes,
            cookMinutes = recipe.cookMinutes,
            photoPath = recipe.photoPath,
            leftoversKeepDays = recipe.leftoversKeepDays,
            freezesWell = recipe.freezesWell,
            lines = recipeDao.getIngredients(id).map {
                IngredientLineDraft(
                    originalText = it.originalText,
                    ingredientId = it.ingredientId,
                    amount = it.amount,
                    unit = it.unit,
                    prepNote = it.prepNote,
                    optional = it.optional,
                    id = it.id,
                )
            },
            steps = recipeDao.getSteps(id).map { it.text },
            mainProtein = recipe.mainProtein,
            suits = recipeDao.getSuits(id).mapTo(mutableSetOf()) { it.protein },
            seasoning = recipe.seasoning,
            marinateMinHours = recipe.marinateMinHours,
            marinateMaxHours = recipe.marinateMaxHours,
            defaultSeasoningId = recipe.defaultSeasoningId,
            libraryStatus = recipe.libraryStatus,
            source = recipe.source,
            sourceUrl = recipe.sourceUrl,
        )
    }

    override suspend fun findBySourceUrl(url: String): RecipeSummary? =
        if (url.isBlank()) null else recipeDao.findBySourceUrl(SourceUrl.normalise(url))

    override fun observeRecipeExtras(id: Long): Flow<RecipeExtras?> =
        recipeDao.observeExtras(id).map { row ->
            row?.let {
                RecipeExtras(
                    steps = it.steps.sortedBy { step -> step.position }.map { step -> step.text },
                    suits = it.suits.mapTo(mutableSetOf()) { suits -> suits.protein },
                    notes = it.notes.map { note -> note.toModel() }
                        .sortedWith(compareByDescending<CookNote> { note -> note.createdAt }.thenByDescending { note -> note.id }),
                )
            }
        }

    override suspend fun updateRecipe(id: Long, draft: RecipeDraft): SaveRecipeResult? {
        checkValues(draft)
        var replacedPhoto: String? = null
        val result = db.withTransaction {
            val saved = recipeDao.getById(id) ?: return@withTransaction null
            val valid = when (val checked = validate(draft)) {
                is Checked.Invalid -> return@withTransaction checked.result
                is Checked.Valid -> checked
            }
            val photoPath = draft.photoPath?.takeIf { it.isNotBlank() }
            recipeDao.update(
                saved.copy(
                    name = valid.name,
                    type = valid.type,
                    servings = valid.servings,
                    prepMinutes = draft.prepMinutes,
                    cookMinutes = draft.cookMinutes,
                    photoPath = photoPath,
                    leftoversKeepDays = leftoversKeepDays(draft, valid.type),
                    freezesWell = RecipeDefaults.hasLeftovers(valid.type) && draft.freezesWell,
                    mainProtein = valid.mainProtein,
                    seasoning = valid.seasoning,
                    marinateMinHours = valid.marinateMinHours,
                    marinateMaxHours = valid.marinateMaxHours,
                    defaultSeasoningId = comesWith(draft, valid, recipeId = id),
                    updatedAt = clock.instant(),
                ),
            )
            replaceLines(id, valid)
            recipeDao.deleteSteps(id)
            insertSteps(id, valid.steps)
            recipeDao.deleteSuits(id)
            insertSuits(id, valid.suits)
            recipeDao.renamePlannedDishes(id, valid.name, MealStatus.PLANNED)
            replacedPhoto = saved.photoPath?.takeIf { it != photoPath }
            SaveRecipeResult.Saved(id)
        }
        replacedPhoto?.let { photos.delete(it) }
        return result
    }

    /** Updates rows that name one of the recipe's lines in place, adds the rest and deletes the leftovers. */
    private suspend fun replaceLines(recipeId: Long, valid: Checked.Valid) {
        val unclaimed = recipeDao.getIngredients(recipeId).mapTo(mutableSetOf()) { it.id }
        val entities = valid.lines.mapIndexed { position, line ->
            val id = line.id?.takeIf { unclaimed.remove(it) } ?: 0L
            valid.lineEntity(recipeId, position, line).copy(id = id)
        }
        val (kept, added) = entities.partition { it.id != 0L }
        recipeDao.deleteIngredientsExcept(recipeId, kept.map { it.id })
        recipeDao.updateIngredients(kept)
        recipeDao.insertIngredients(added)
    }

    override suspend fun duplicateRecipe(id: Long): Long? {
        val original = recipeDao.getById(id) ?: return null
        val cuisineIds = tagRepository.observeRecipeCuisines(id).first().mapTo(mutableSetOf()) { it.id }
        val tagNames = tagRepository.observeRecipeTags(id).first().map { it.name }
        val photoCopy = original.photoPath?.let { photos.copy(it) }
        val copyId = try {
            db.withTransaction {
                val recipe = recipeDao.getById(id) ?: return@withTransaction null
                val now = clock.instant()
                val copyId = recipeDao.insert(
                    recipe.copy(id = 0, name = "${recipe.name} (copy)", photoPath = photoCopy, createdAt = now, updatedAt = now),
                )
                recipeDao.insertIngredients(recipeDao.getIngredients(id).map { it.copy(id = 0, recipeId = copyId) })
                recipeDao.insertSteps(recipeDao.getSteps(id).map { it.copy(id = 0, recipeId = copyId) })
                recipeDao.insertSuits(recipeDao.getSuits(id).map { it.copy(recipeId = copyId) })
                tagRepository.setRecipeCuisines(copyId, cuisineIds)
                tagRepository.setRecipeTags(copyId, tagNames)
                copyId
            }
        } catch (e: Throwable) {
            photoCopy?.let { photos.delete(it) }
            throw e
        }
        if (copyId == null) photoCopy?.let { photos.delete(it) }
        return copyId
    }

    override suspend fun upcomingPlannedDays(id: Long): List<LocalDate> = db.withTransaction {
        val today = LocalDate.now(clock)
        recipeDao.getSlotDays(upcomingDishes(id, today).map { it.mealId }.distinct(), today)
    }

    override suspend fun deleteRecipe(id: Long): DeleteRecipeResult {
        var photoPath: String? = null
        val result = db.withTransaction {
            val recipe = recipeDao.getById(id) ?: return@withTransaction DeleteRecipeResult.NotFound
            val today = LocalDate.now(clock)
            val dishes = upcomingDishes(id, today)
            val mealIds = dishes.map { it.mealId }.distinct()
            val affectedDays = recipeDao.getSlotDays(mealIds, today)
            val (mains, others) = dishes.partition { it.role == DishRole.MAIN }
            recipeDao.deleteMeals(mains.map { it.mealId })
            recipeDao.deleteDishes(others.map { it.dishId })
            recipeDao.deleteMealsWithoutDishes(mealIds)
            // Clears the recipe's tags through the tag repository so tags nothing uses any more go too.
            tagRepository.setRecipeTags(id, emptyList())
            recipeDao.delete(id)
            photoPath = recipe.photoPath
            DeleteRecipeResult.Deleted(affectedDays)
        }
        photoPath?.let { photos.delete(it) }
        return result
    }

    override suspend fun deleteOrphanPhotos() {
        val referenced = recipeDao.getPhotoPaths().toSet()
        photos.deleteUnreferenced(referenced, olderThan = clock.instant() - RecipeRepository.ORPHAN_PHOTO_AGE)
    }

    private suspend fun upcomingDishes(recipeId: Long, today: LocalDate) =
        recipeDao.getUpcomingDishes(recipeId, today, MealStatus.PLANNED, SlotKind.COOK)

    private suspend fun insertSteps(recipeId: Long, steps: List<String>) {
        recipeDao.insertSteps(
            steps.mapIndexed { position, text -> RecipeStepEntity(recipeId = recipeId, position = position, text = text) },
        )
    }

    private suspend fun insertSuits(recipeId: Long, suits: Set<Protein>) {
        recipeDao.insertSuits(suits.sorted().map { RecipeSuitsEntity(recipeId = recipeId, protein = it) })
    }

    /** A draft that passed [validate]: trimmed name, the non-empty rows, all linked, and non-blank steps. */
    private sealed interface Checked {
        data class Invalid(val result: SaveRecipeResult.Invalid) : Checked

        data class Valid(
            val name: String,
            val type: RecipeType,
            val servings: Int,
            val lines: List<IngredientLineDraft>,
            val ingredientNames: Map<Long, String>,
            val steps: List<String>,
            /** Null for rubs and marinades. */
            val mainProtein: Protein?,
            /** Empty for mains and sides. */
            val suits: Set<Protein>,
            /** One [SeasoningRules.choicesFor] the type: [Seasoning.NONE] for rubs, marinades, glazes and dressings. */
            val seasoning: Seasoning,
            /** Null for everything but marinated mains. */
            val marinateMinHours: Double?,
            val marinateMaxHours: Double?,
        ) : Checked {
            fun lineEntity(recipeId: Long, position: Int, line: IngredientLineDraft): RecipeIngredientEntity {
                val ingredientId = checkNotNull(line.ingredientId)
                return RecipeIngredientEntity(
                    recipeId = recipeId,
                    position = position,
                    originalText = line.originalText.ifBlank { ingredientNames.getValue(ingredientId) },
                    ingredientId = ingredientId,
                    amount = line.amount,
                    unit = line.unit.trimToNull(),
                    prepNote = line.prepNote.trimToNull(),
                    optional = line.optional,
                )
            }
        }
    }

    /** Checks the required fields and line links; must run in the saving transaction. */
    private suspend fun validate(draft: RecipeDraft): Checked {
        val name = draft.name.trim()
        val type = draft.type
        val servings = draft.servings?.takeIf { it > 0 }
        val rows = draft.lines.withIndex().filterNot { it.value.isEmpty }
        val missing = buildSet {
            if (name.isEmpty()) add(RecipeField.NAME)
            if (type == null) add(RecipeField.TYPE)
            if (servings == null) add(RecipeField.SERVINGS)
            if (rows.isEmpty()) add(RecipeField.INGREDIENTS)
        }
        // Looked up in the transaction: a linked ingredient may have been deleted since.
        val linked = recipeDao.getLinkedIngredients(rows.mapNotNull { it.value.ingredientId }.distinct())
            .associate { it.id to it.name }
        val unlinked = rows.filter { it.value.ingredientId !in linked }.map { it.index }
        val hasHours = type != null && RecipeDefaults.hasMarinateHours(type, draft.seasoning)
        val minHours = draft.marinateMinHours.takeIf { hasHours }
        val maxHours = draft.marinateMaxHours.takeIf { hasHours }
        val hoursMissing = if (maxHours != null && minHours == null) setOf(RecipeField.MARINATE_MIN_HOURS) else emptySet()
        val outOfRange = buildSet {
            if (minHours != null && minHours <= 0) add(RecipeField.MARINATE_MIN_HOURS)
            if (maxHours != null && (maxHours <= 0 || (minHours != null && maxHours < minHours))) {
                add(RecipeField.MARINATE_MAX_HOURS)
            }
        }
        if (missing.isNotEmpty() || unlinked.isNotEmpty() || hoursMissing.isNotEmpty() || outOfRange.isNotEmpty()) {
            return Checked.Invalid(SaveRecipeResult.Invalid(missing + hoursMissing, unlinked, outOfRange))
        }
        val hasMainProtein = RecipeDefaults.hasMainProtein(checkNotNull(type))
        return Checked.Valid(
            name = name,
            type = type,
            servings = checkNotNull(servings),
            lines = rows.map { it.value },
            ingredientNames = linked,
            steps = draft.steps.map { it.trim() }.filter { it.isNotEmpty() },
            mainProtein = draft.mainProtein.takeIf { hasMainProtein },
            suits = if (RecipeDefaults.hasSuits(type)) draft.suits else emptySet(),
            seasoning = SeasoningRules.normalise(type, draft.seasoning),
            marinateMinHours = minHours,
            marinateMaxHours = maxHours,
        )
    }

    /**
     * The "Comes with" to store for [draft] (#387): its [RecipeDraft.defaultSeasoningId] when that
     * recipe exists, isn't the recipe itself ([recipeId]) or discarded, and is of the type the
     * stored seasoning pairs with; else null, which also clears one left from a seasoning since
     * changed. Must run in the saving transaction.
     */
    private suspend fun comesWith(draft: RecipeDraft, valid: Checked.Valid, recipeId: Long?): Long? {
        val id = draft.defaultSeasoningId ?: return null
        val type = SeasoningRules.pairedType(valid.seasoning) ?: return null
        val seasoning = recipeDao.getById(id) ?: return null
        return id.takeIf { it != recipeId && seasoning.type == type && seasoning.libraryStatus != LibraryStatus.DISCARDED }
    }

    private fun leftoversKeepDays(draft: RecipeDraft, type: RecipeType): Int? =
        if (RecipeDefaults.hasLeftovers(type)) draft.leftoversKeepDays ?: RecipeDefaults.leftoversKeepDays(type) else null

    /** Values the form never sends; a bug, not a user mistake. */
    private fun checkValues(draft: RecipeDraft) {
        draft.prepMinutes?.let { require(it >= 0) { "prep minutes must not be negative, was $it" } }
        draft.cookMinutes?.let { require(it >= 0) { "cook minutes must not be negative, was $it" } }
        draft.leftoversKeepDays?.let { require(it > 0) { "leftovers keep days must be positive, was $it" } }
        draft.lines.forEachIndexed { index, line ->
            line.amount?.let { require(it > 0) { "line $index: amount must be positive, was $it" } }
            require(line.amount != null || line.unit.isNullOrBlank()) { "line $index: a \"to taste\" line has no unit" }
        }
        require(draft.mainProtein != Protein.VEGETABLES) { "Vegetables is only for suits, not a main protein" }
        require(Protein.NONE !in draft.suits) { "suits can't contain NONE" }
        draft.marinateMinHours?.let { require(it.isFinite()) { "marinate min hours must be finite, was $it" } }
        draft.marinateMaxHours?.let { require(it.isFinite()) { "marinate max hours must be finite, was $it" } }
    }
}

private fun String?.trimToNull(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
