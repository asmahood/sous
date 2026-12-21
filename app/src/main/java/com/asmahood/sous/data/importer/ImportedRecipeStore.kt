package com.asmahood.sous.data.importer

import com.asmahood.sous.engine.importer.ImportedRecipe
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.RecipeSource
import com.asmahood.sous.engine.model.RecipeType
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * An import waiting for the recipe form: the recipe read from a page (or drafted by AI), and its
 * downloaded photo.
 */
data class ImportedRecipeEntry(
    val recipe: ImportedRecipe,
    /** The photo saved through [com.asmahood.sous.data.recipe.RecipePhotos]; null when there's none. */
    val photoPath: String?,
    /** The type to open the form with; null for the form's default. */
    val type: RecipeType? = null,
    /** For a rub or marinade: the proteins it suits. */
    val suits: Set<Protein> = emptySet(),
    /** A catalog cuisine's name to tag it with; null for none. */
    val cuisine: String? = null,
    /** How it was added, as saved; null to go by [ImportedRecipe.sourceUrl] (a page, or pasted text). */
    val source: RecipeSource? = null,
    /** The photos it was read from (#17), JPEG bytes in page order, for the form to show; not saved. */
    val pages: List<ByteArray> = emptyList(),
    /** Fields AI wasn't sure it read right, for the form to highlight. */
    val unsure: Set<UnsureField> = emptySet(),
    /** Indexes into [ImportedRecipe.ingredientLines] of lines AI wasn't sure it read right. */
    val unsureLines: Set<Int> = emptySet(),
)

/** A recipe form field AI can be unsure of when reading a recipe from photos (#17 AC3). */
enum class UnsureField { NAME, SERVINGS, TIMES, STEPS }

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
    fun put(recipe: ImportedRecipe, photoPath: String?): String = put(ImportedRecipeEntry(recipe, photoPath))

    /** Holds [entry]; returns the token that [take]s it. */
    fun put(entry: ImportedRecipeEntry): String {
        val token = UUID.randomUUID().toString()
        entries[token] = entry
        return token
    }

    /** The entry put under [token], removed from the store; null when it's unknown or already taken. */
    fun take(token: String): ImportedRecipeEntry? = entries.remove(token)
}
