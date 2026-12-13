package com.asmahood.sous.data.importer

import com.asmahood.sous.engine.importer.ImportedRecipe
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** An import waiting for the recipe form: the recipe read from a page, and its downloaded photo. */
data class ImportedRecipeEntry(
    val recipe: ImportedRecipe,
    /** The photo saved through [com.asmahood.sous.data.recipe.RecipePhotos]; null when there's none. */
    val photoPath: String?,
)

/**
 * Hands an import from the import screen to the recipe form, which is opened with a token rather
 * than the recipe itself (a route argument can't carry it). In memory only: after process death
 * a token is unknown and the user shares the page again. A photo whose entry is never taken is an
 * orphan that [com.asmahood.sous.data.recipe.RecipePhotos.deleteUnreferenced] sweeps.
 */
@Singleton
class ImportedRecipeStore @Inject constructor() {

    private val entries = ConcurrentHashMap<String, ImportedRecipeEntry>()

    /** Holds [recipe] and its [photoPath]; returns the token that [take]s them. */
    fun put(recipe: ImportedRecipe, photoPath: String?): String {
        val token = UUID.randomUUID().toString()
        entries[token] = ImportedRecipeEntry(recipe, photoPath)
        return token
    }

    /** The entry put under [token], removed from the store; null when it's unknown or already taken. */
    fun take(token: String): ImportedRecipeEntry? = entries.remove(token)
}
