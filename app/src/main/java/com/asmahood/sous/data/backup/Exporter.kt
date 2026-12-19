package com.asmahood.sous.data.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.room.withTransaction
import com.asmahood.sous.BuildConfig
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.CookNoteEntity
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.RecipeCuisineEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import com.asmahood.sous.data.db.entity.RecipeStepEntity
import com.asmahood.sous.data.db.entity.RecipeTagEntity
import com.asmahood.sous.data.db.entity.TagEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.di.IoDispatcher
import com.asmahood.sous.engine.backup.MarkdownRecipe
import com.asmahood.sous.engine.backup.RecipeMarkdown
import com.asmahood.sous.engine.backup.recipeSlugs
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.time.Clock
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** Writes all the user's data to an export file (see [ExportFormat]). Changes nothing. */
interface Exporter {
    /**
     * Writes the export zip to [target], a document the user picked. Never throws for an I/O
     * problem; a failure is reported as [ExportResult.Failed] and leaves no partial file where
     * the target allows deleting it.
     */
    suspend fun export(target: Uri): ExportResult
}

sealed interface ExportResult {
    /**
     * [recipes] recipes and [photos] photos written, [bytes] in all. [skippedPhotos] recipe photos
     * couldn't be read and were left out; those recipes are exported without a photo.
     */
    data class Success(val recipes: Int, val photos: Int, val bytes: Long, val skippedPhotos: Int) : ExportResult

    data class Failed(val reason: Reason, val message: String? = null) : ExportResult

    enum class Reason {
        /** The target couldn't be opened for writing (gone, or no permission). */
        CantOpenTarget,

        /** Building or writing the file failed part way (out of space, storage removed). */
        WriteFailed,
    }
}

/**
 * [Exporter] over the Room database, the settings DataStore and the photo files.
 *
 * Reads every table in one transaction, so the file is a consistent snapshot. Builds the zip in
 * the cache directory first, so a failure while building never touches the target, then copies
 * it to the target. The staged file is deleted whatever happens.
 */
class RoomExporter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val db: SousDatabase,
    private val settings: DataStore<Preferences>,
    private val clock: Clock,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : Exporter {

    override suspend fun export(target: Uri): ExportResult = withContext(ioDispatcher) {
        val staged = File(context.cacheDir, "$STAGING_PREFIX${UUID.randomUUID()}.zip")
        try {
            val snapshot = readSnapshot()
            val exportSettings = settings.data.first().toExportSettings()
            val counts = try {
                writeZip(snapshot, exportSettings, staged)
            } catch (e: IOException) {
                return@withContext ExportResult.Failed(ExportResult.Reason.WriteFailed, e.message)
            }
            copyTo(staged, target) ?: ExportResult.Success(
                recipes = snapshot.recipes.size,
                photos = counts.photos,
                bytes = staged.length(),
                skippedPhotos = counts.skipped,
            )
        } finally {
            staged.delete()
        }
    }

    private class Snapshot(
        val tables: ExportTables,
        val recipes: List<RecipeEntity>,
        val ingredients: List<RecipeIngredientEntity>,
        val steps: List<RecipeStepEntity>,
        val cuisines: List<CuisineEntity>,
        val recipeCuisines: List<RecipeCuisineEntity>,
        val tags: List<TagEntity>,
        val recipeTags: List<RecipeTagEntity>,
        val notes: List<CookNoteEntity>,
    )

    private class Counts(val photos: Int, val skipped: Int)

    /** Every table, read in one transaction. */
    private suspend fun readSnapshot(): Snapshot {
        val dao = db.backupDao()
        return db.withTransaction {
            val recipes = dao.recipe()
            val ingredients = dao.recipeIngredient()
            val steps = dao.recipeStep()
            val cuisines = dao.cuisine()
            val recipeCuisines = dao.recipeCuisine()
            val tags = dao.tag()
            val recipeTags = dao.recipeTag()
            val notes = dao.cookNote()
            val tables = ExportTables(
                category = dao.category().map { it.toRow() },
                ingredient = dao.ingredient().map { it.toRow() },
                ingredientAlias = dao.ingredientAlias().map { it.toRow() },
                ingredientUnit = dao.ingredientUnit().map { it.toRow() },
                ingredientNutrition = dao.ingredientNutrition().map { it.toRow() },
                substitution = dao.substitution().map { it.toRow() },
                substitutionPart = dao.substitutionPart().map { it.toRow() },
                recipe = recipes.map { it.toRow() },
                recipeIngredient = ingredients.map { it.toRow() },
                recipeStep = steps.map { it.toRow() },
                cuisine = cuisines.map { it.toRow() },
                recipeCuisine = recipeCuisines.map { it.toRow() },
                tag = tags.map { it.toRow() },
                recipeTag = recipeTags.map { it.toRow() },
                recipeSuits = dao.recipeSuits().map { it.toRow() },
                cookNote = notes.map { it.toRow() },
                inventoryItem = dao.inventoryItem().map { it.toRow() },
                inventoryEvent = dao.inventoryEvent().map { it.toRow() },
                groceryManualItem = dao.groceryManualItem().map { it.toRow() },
                groceryCartEntry = dao.groceryCartEntry().map { it.toRow() },
                groceryDismissal = dao.groceryDismissal().map { it.toRow() },
                groceryBuyOriginal = dao.groceryBuyOriginal().map { it.toRow() },
                meal = dao.meal().map { it.toRow() },
                mealDish = dao.mealDish().map { it.toRow() },
                planSlot = dao.planSlot().map { it.toRow() },
                planSlotPortions = dao.planSlotPortions().map { it.toRow() },
                mealSubstitution = dao.mealSubstitution().map { it.toRow() },
            )
            Snapshot(
                tables = tables,
                recipes = recipes,
                ingredients = ingredients,
                steps = steps,
                cuisines = cuisines,
                recipeCuisines = recipeCuisines,
                tags = tags,
                recipeTags = recipeTags,
                notes = notes,
            )
        }
    }

    /** Writes the whole export to [file]: the photos, then a Markdown file per recipe, then data.json. */
    private fun writeZip(snapshot: Snapshot, settings: Map<String, ExportSetting>, file: File): Counts {
        var skipped = 0
        val written = mutableSetOf<String>()
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            // Photos first: one that can't be read is dropped from its recipe before data.json is written.
            for (path in snapshot.recipes.mapNotNull { it.photoPath }.distinct()) {
                val entry = ExportFormat.photoEntry(path)
                if (entry in written) continue
                val bytes = try {
                    File(path).readBytes()
                } catch (e: IOException) {
                    skipped++
                    continue
                }
                zip.putNextEntry(ZipEntry(entry))
                zip.write(bytes)
                zip.closeEntry()
                written += entry
            }
            val hasPhoto = { recipe: RecipeEntity -> recipe.photoPath?.let(ExportFormat::photoEntry) in written }

            writeMarkdown(zip, snapshot, hasPhoto)

            val tables = snapshot.tables.copy(
                recipe = snapshot.tables.recipe.map { row ->
                    if (row.photoPath == null || row.photoPath in written) row else row.copy(photoPath = null)
                },
            )
            val document = ExportDocument(
                appVersion = BuildConfig.VERSION_NAME,
                databaseVersion = SousDatabase.VERSION,
                exportedAt = clock.instant(),
                tables = tables,
                settings = settings,
            )
            zip.putNextEntry(ZipEntry(ExportFormat.DATA_JSON))
            zip.write(ExportFormat.encode(document).toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return Counts(photos = written.size, skipped = skipped)
    }

    private fun writeMarkdown(zip: ZipOutputStream, snapshot: Snapshot, hasPhoto: (RecipeEntity) -> Boolean) {
        val slugs = recipeSlugs(snapshot.recipes.map { it.id to it.name })
        val ingredients = snapshot.ingredients.groupBy { it.recipeId }
        val steps = snapshot.steps.groupBy { it.recipeId }
        val notes = snapshot.notes.groupBy { it.recipeId }
        val cuisineNames = snapshot.cuisines.associate { it.id to it.name }
        val cuisines = snapshot.recipeCuisines.groupBy({ it.recipeId }, { cuisineNames.getValue(it.cuisineId) })
        val tagNames = snapshot.tags.associate { it.id to it.name }
        val tags = snapshot.recipeTags.groupBy({ it.recipeId }, { tagNames.getValue(it.tagId) })
        for (recipe in snapshot.recipes) {
            val markdown = RecipeMarkdown.format(
                MarkdownRecipe(
                    recipe = recipe.toModel(),
                    ingredients = ingredients[recipe.id].orEmpty().map { it.toModel() },
                    steps = steps[recipe.id].orEmpty().map { it.toModel() },
                    cuisines = cuisines[recipe.id].orEmpty().sortedWith(String.CASE_INSENSITIVE_ORDER),
                    tags = tags[recipe.id].orEmpty().sortedWith(String.CASE_INSENSITIVE_ORDER),
                    notes = notes[recipe.id].orEmpty().map { it.toModel() },
                    photoEntry = recipe.photoPath?.takeIf { hasPhoto(recipe) }?.let(ExportFormat::photoEntry),
                ),
                clock.zone,
            )
            zip.putNextEntry(ZipEntry(ExportFormat.recipeEntry(slugs.getValue(recipe.id))))
            zip.write(markdown.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
    }

    /** Copies [staged] to [target]; null when done, else why it failed (any partial target is removed). */
    private fun copyTo(staged: File, target: Uri): ExportResult.Failed? {
        val out: OutputStream = try {
            context.contentResolver.openOutputStream(target, "wt")
        } catch (e: FileNotFoundException) {
            null
        } catch (e: SecurityException) {
            null
        } ?: return ExportResult.Failed(ExportResult.Reason.CantOpenTarget)
        return try {
            // Closing flushes, so a full disk can fail there too: inside the try.
            out.use { staged.inputStream().use { input -> input.copyTo(it) } }
            null
        } catch (e: IOException) {
            deletePartial(target)
            ExportResult.Failed(ExportResult.Reason.WriteFailed, e.message)
        } catch (e: SecurityException) {
            deletePartial(target)
            ExportResult.Failed(ExportResult.Reason.WriteFailed, e.message)
        }
    }

    /** Best effort: a failed copy shouldn't leave a truncated export behind. */
    private fun deletePartial(target: Uri) {
        try {
            when {
                target.scheme == "file" -> target.path?.let { File(it).delete() }
                DocumentsContract.isDocumentUri(context, target) ->
                    DocumentsContract.deleteDocument(context.contentResolver, target)
            }
        } catch (e: Exception) {
            // Can't delete it (no delete support, or already gone): the failure is still reported.
        }
    }

    companion object {
        /** Staged zips in the cache directory start with this. */
        const val STAGING_PREFIX = "export-"
    }
}
