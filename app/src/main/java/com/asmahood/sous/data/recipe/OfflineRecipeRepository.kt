package com.asmahood.sous.data.recipe

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import com.asmahood.sous.data.db.entity.RecipeStepEntity
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** [RecipeRepository] backed by the Room database. */
@Singleton
class OfflineRecipeRepository @Inject constructor(
    private val db: SousDatabase,
    private val clock: Clock,
) : RecipeRepository {

    private val recipeDao = db.recipeDao()

    override fun observeRecipeSummaries(): Flow<List<RecipeSummary>> =
        recipeDao.observeSummaries().map { rows -> rows.map { RecipeSummary(it.id, it.name, it.type) } }

    override suspend fun createRecipe(draft: RecipeDraft): SaveRecipeResult {
        checkValues(draft)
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
        val steps = draft.steps.map { it.trim() }.filter { it.isNotEmpty() }

        return db.withTransaction {
            // Looked up in the transaction: a linked ingredient may have been deleted since.
            val linked = recipeDao.getLinkedIngredients(rows.mapNotNull { it.value.ingredientId }.distinct())
                .associate { it.id to it.name }
            val unlinked = rows.filter { it.value.ingredientId !in linked }.map { it.index }
            if (missing.isNotEmpty() || unlinked.isNotEmpty()) {
                return@withTransaction SaveRecipeResult.Invalid(missing, unlinked)
            }
            val id = recipeDao.insert(newRecipe(draft, name, checkNotNull(type), checkNotNull(servings)))
            recipeDao.insertIngredients(
                rows.mapIndexed { position, (_, line) ->
                    val ingredientId = checkNotNull(line.ingredientId)
                    RecipeIngredientEntity(
                        recipeId = id,
                        position = position,
                        originalText = line.originalText.ifBlank { linked.getValue(ingredientId) },
                        ingredientId = ingredientId,
                        amount = line.amount,
                        unit = line.unit.trimToNull(),
                        prepNote = line.prepNote.trimToNull(),
                        optional = line.optional,
                    )
                },
            )
            recipeDao.insertSteps(
                steps.mapIndexed { position, text -> RecipeStepEntity(recipeId = id, position = position, text = text) },
            )
            SaveRecipeResult.Saved(id)
        }
    }

    private fun newRecipe(draft: RecipeDraft, name: String, type: RecipeType, servings: Int): RecipeEntity {
        val hasLeftovers = RecipeDefaults.hasLeftovers(type)
        val now = clock.instant()
        return RecipeEntity(
            name = name,
            type = type,
            servings = servings,
            prepMinutes = draft.prepMinutes,
            cookMinutes = draft.cookMinutes,
            photoPath = draft.photoPath?.takeIf { it.isNotBlank() },
            mainProtein = null,
            leftoversKeepDays = if (hasLeftovers) draft.leftoversKeepDays ?: RecipeDefaults.LEFTOVERS_KEEP_DAYS else null,
            freezesWell = hasLeftovers && draft.freezesWell,
            seasoning = Seasoning.NONE,
            marinateMinHours = null,
            marinateMaxHours = null,
            source = RecipeSource.MANUAL,
            sourceUrl = null,
            createdAt = now,
            updatedAt = now,
        )
    }

    /** Values the form never sends; a bug, not a user mistake. */
    private fun checkValues(draft: RecipeDraft) {
        draft.prepMinutes?.let { require(it >= 0) { "prep minutes must not be negative, was $it" } }
        draft.cookMinutes?.let { require(it >= 0) { "cook minutes must not be negative, was $it" } }
        draft.leftoversKeepDays?.let { require(it > 0) { "leftovers keep days must be positive, was $it" } }
        draft.lines.forEachIndexed { index, line ->
            line.amount?.let { require(it > 0) { "line $index: amount must be positive, was $it" } }
            require(line.amount != null || line.unit.isNullOrBlank()) { "line $index: a \"to taste\" line has no unit" }
        }
    }

    private fun String?.trimToNull(): String? = this?.trim()?.takeIf { it.isNotEmpty() }
}
