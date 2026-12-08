package com.asmahood.sous.data.db.relation

import androidx.room.Embedded
import androidx.room.Relation
import com.asmahood.sous.data.db.entity.CookNoteEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeStepEntity
import com.asmahood.sous.data.db.entity.RecipeSuitsEntity

/** A recipe with its steps, suits and cook notes, each in no particular order. */
data class RecipeExtrasRow(
    @Embedded val recipe: RecipeEntity,
    @Relation(parentColumn = "id", entityColumn = "recipe_id")
    val steps: List<RecipeStepEntity>,
    @Relation(parentColumn = "id", entityColumn = "recipe_id")
    val suits: List<RecipeSuitsEntity>,
    @Relation(parentColumn = "id", entityColumn = "recipe_id")
    val notes: List<CookNoteEntity>,
)
