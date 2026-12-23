package com.asmahood.sous.data.db.mapper

import com.asmahood.sous.data.db.entity.CookNoteEntity
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.RecipeCuisineEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import com.asmahood.sous.data.db.entity.RecipeStepEntity
import com.asmahood.sous.data.db.entity.RecipeSuitsEntity
import com.asmahood.sous.data.db.entity.RecipeTagEntity
import com.asmahood.sous.data.db.entity.TagEntity
import com.asmahood.sous.engine.model.CookNote
import com.asmahood.sous.engine.model.Cuisine
import com.asmahood.sous.engine.model.Recipe
import com.asmahood.sous.engine.model.RecipeCuisine
import com.asmahood.sous.engine.model.RecipeIngredient
import com.asmahood.sous.engine.model.RecipeStep
import com.asmahood.sous.engine.model.RecipeSuits
import com.asmahood.sous.engine.model.RecipeTag
import com.asmahood.sous.engine.model.Tag

fun RecipeEntity.toModel() = Recipe(
    id = id,
    name = name,
    type = type,
    servings = servings,
    prepMinutes = prepMinutes,
    cookMinutes = cookMinutes,
    photoPath = photoPath,
    mainProtein = mainProtein,
    leftoversKeepDays = leftoversKeepDays,
    freezesWell = freezesWell,
    seasoning = seasoning,
    marinateMinHours = marinateMinHours,
    marinateMaxHours = marinateMaxHours,
    defaultSeasoningId = defaultSeasoningId,
    libraryStatus = libraryStatus,
    source = source,
    sourceUrl = sourceUrl,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun Recipe.toEntity() = RecipeEntity(
    id = id,
    name = name,
    type = type,
    servings = servings,
    prepMinutes = prepMinutes,
    cookMinutes = cookMinutes,
    photoPath = photoPath,
    mainProtein = mainProtein,
    leftoversKeepDays = leftoversKeepDays,
    freezesWell = freezesWell,
    seasoning = seasoning,
    marinateMinHours = marinateMinHours,
    marinateMaxHours = marinateMaxHours,
    defaultSeasoningId = defaultSeasoningId,
    libraryStatus = libraryStatus,
    source = source,
    sourceUrl = sourceUrl,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun RecipeIngredientEntity.toModel() = RecipeIngredient(
    id = id,
    recipeId = recipeId,
    position = position,
    originalText = originalText,
    ingredientId = ingredientId,
    amount = amount,
    unit = unit,
    prepNote = prepNote,
    optional = optional,
)

fun RecipeIngredient.toEntity() = RecipeIngredientEntity(
    id = id,
    recipeId = recipeId,
    position = position,
    originalText = originalText,
    ingredientId = ingredientId,
    amount = amount,
    unit = unit,
    prepNote = prepNote,
    optional = optional,
)

fun RecipeStepEntity.toModel() = RecipeStep(id = id, recipeId = recipeId, position = position, text = text)

fun RecipeStep.toEntity() = RecipeStepEntity(id = id, recipeId = recipeId, position = position, text = text)

fun CuisineEntity.toModel() = Cuisine(id = id, name = name, isSeeded = isSeeded)

fun Cuisine.toEntity() = CuisineEntity(id = id, name = name, isSeeded = isSeeded)

fun RecipeCuisineEntity.toModel() = RecipeCuisine(recipeId = recipeId, cuisineId = cuisineId)

fun RecipeCuisine.toEntity() = RecipeCuisineEntity(recipeId = recipeId, cuisineId = cuisineId)

fun TagEntity.toModel() = Tag(id = id, name = name)

fun Tag.toEntity() = TagEntity(id = id, name = name)

fun RecipeTagEntity.toModel() = RecipeTag(recipeId = recipeId, tagId = tagId)

fun RecipeTag.toEntity() = RecipeTagEntity(recipeId = recipeId, tagId = tagId)

fun RecipeSuitsEntity.toModel() = RecipeSuits(recipeId = recipeId, protein = protein)

fun RecipeSuits.toEntity() = RecipeSuitsEntity(recipeId = recipeId, protein = protein)

fun CookNoteEntity.toModel() = CookNote(
    id = id,
    recipeId = recipeId,
    mealId = mealId,
    text = text,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

fun CookNote.toEntity() = CookNoteEntity(
    id = id,
    recipeId = recipeId,
    mealId = mealId,
    text = text,
    createdAt = createdAt,
    updatedAt = updatedAt,
)
