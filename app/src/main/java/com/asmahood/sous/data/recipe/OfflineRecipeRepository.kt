package com.asmahood.sous.data.recipe

import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import com.asmahood.sous.data.db.entity.RecipeStepEntity
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.Seasoning
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/** [RecipeRepository] backed by the Room database. */
@Singleton
class OfflineRecipeRepository @Inject constructor(
    private val db: SousDatabase,
    private val clock: Clock,
) : RecipeRepository {

    private val recipeDao = db.recipeDao()

    override suspend fun createRecipe(draft: RecipeDraft): SaveRecipeResult {
        checkValues(draft)
        val name = draft.name.trim()
        val type = draft.type
        val servings = draft.servings?.takeIf { it > 0 }
        val rows = draft.lines.withIndex().filterNot { it.value.isEmpty }
        val unlinked = rows.filter { it.value.ingredientId == null }.map { it.index }

        val missing = buildSet {
            if (name.isEmpty()) add(RecipeField.NAME)
            if (type == null) add(RecipeField.TYPE)
            if (servings == null) add(RecipeField.SERVINGS)
            if (rows.isEmpty()) add(RecipeField.INGREDIENTS)
        }
        if (missing.isNotEmpty() || unlinked.isNotEmpty()) return SaveRecipeResult.Invalid(missing, unlinked)
        checkNotNull(type)
        checkNotNull(servings)

        val hasLeftovers = RecipeDefaults.hasLeftovers(type)
        val now = clock.instant()
        val recipe = RecipeEntity(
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
        val steps = draft.steps.map { it.trim() }.filter { it.isNotEmpty() }

        return db.withTransaction {
            val id = recipeDao.insert(recipe)
            recipeDao.insertIngredients(
                rows.mapIndexed { position, (_, line) ->
                    RecipeIngredientEntity(
                        recipeId = id,
                        position = position,
                        originalText = line.originalText,
                        ingredientId = line.ingredientId!!,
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
