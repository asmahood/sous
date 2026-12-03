package com.asmahood.sous.ui.recipes

import com.asmahood.sous.data.recipe.RecipeDraft
import com.asmahood.sous.data.recipe.RecipeRepository
import com.asmahood.sous.data.recipe.RecipeSummary
import com.asmahood.sous.data.recipe.SaveRecipeResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/** A [RecipeRepository] whose recipe list a test emits by hand; nothing is listed until it does. */
class FakeRecipeRepository : RecipeRepository {

    val summaries = MutableSharedFlow<List<RecipeSummary>>(replay = 1)

    override fun observeRecipeSummaries(): Flow<List<RecipeSummary>> = summaries

    override suspend fun createRecipe(draft: RecipeDraft): SaveRecipeResult = error("not used")
}
