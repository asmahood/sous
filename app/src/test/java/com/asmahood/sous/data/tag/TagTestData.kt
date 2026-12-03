package com.asmahood.sous.data.tag

import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import com.asmahood.sous.engine.model.Seasoning
import java.time.Instant

/** Inserts a minimal recipe and returns its id. */
suspend fun SousDatabase.insertRecipe(name: String): Long = recipeDao().insert(
    RecipeEntity(
        name = name,
        type = RecipeType.MAIN,
        servings = 4,
        prepMinutes = null,
        cookMinutes = null,
        photoPath = null,
        mainProtein = null,
        leftoversKeepDays = 3,
        freezesWell = false,
        seasoning = Seasoning.NONE,
        marinateMinHours = null,
        marinateMaxHours = null,
        source = RecipeSource.MANUAL,
        sourceUrl = null,
        createdAt = Instant.EPOCH,
        updatedAt = Instant.EPOCH,
    ),
)

fun SousDatabase.count(table: String): Int =
    openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }
