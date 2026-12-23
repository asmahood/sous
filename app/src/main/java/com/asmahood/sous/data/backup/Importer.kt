package com.asmahood.sous.data.backup

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.room.withTransaction
import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.entity.CookNoteEntity
import com.asmahood.sous.data.db.entity.CuisineEntity
import com.asmahood.sous.data.db.entity.GroceryBuyOriginalEntity
import com.asmahood.sous.data.db.entity.GroceryCartEntryEntity
import com.asmahood.sous.data.db.entity.GroceryDismissalEntity
import com.asmahood.sous.data.db.entity.GroceryManualItemEntity
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientNutritionEntity
import com.asmahood.sous.data.db.entity.IngredientUnitEntity
import com.asmahood.sous.data.db.entity.InventoryEventEntity
import com.asmahood.sous.data.db.entity.InventoryItemEntity
import com.asmahood.sous.data.db.entity.MealDishEntity
import com.asmahood.sous.data.db.entity.MealEntity
import com.asmahood.sous.data.db.entity.MealSubstitutionEntity
import com.asmahood.sous.data.db.entity.PlanSlotEntity
import com.asmahood.sous.data.db.entity.PlanSlotPortionsEntity
import com.asmahood.sous.data.db.entity.RecipeCuisineEntity
import com.asmahood.sous.data.db.entity.RecipeEntity
import com.asmahood.sous.data.db.entity.RecipeIngredientEntity
import com.asmahood.sous.data.db.entity.RecipeStepEntity
import com.asmahood.sous.data.db.entity.RecipeSuitsEntity
import com.asmahood.sous.data.db.mapper.toModel
import com.asmahood.sous.engine.model.SeasoningRules
import com.asmahood.sous.engine.pairing.MarinateHoursBackfill
import com.asmahood.sous.data.db.entity.RecipeTagEntity
import com.asmahood.sous.data.db.entity.SubstitutionEntity
import com.asmahood.sous.data.db.entity.SubstitutionPartEntity
import com.asmahood.sous.data.db.entity.TagEntity
import com.asmahood.sous.data.recipe.RecipePhotos
import com.asmahood.sous.data.seed.SeedMerger
import com.asmahood.sous.di.IoDispatcher
import com.asmahood.sous.notifications.digest.DigestScheduler
import com.asmahood.sous.notifications.nudge.NudgeScheduler
import com.asmahood.sous.notifications.timer.CookTimerScheduler
import com.asmahood.sous.notifications.timer.CookTimerStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.time.DateTimeException
import java.time.Instant
import java.util.UUID
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Replaces all the user's data with an export file (see [ExportFormat]): [validate] reads and
 * checks the whole file without changing anything, then [replaceAll] swaps it in. A file that
 * isn't a valid export, or comes from a newer Sous, never gets past [validate].
 */
interface Importer {
    /**
     * Reads [source] in full into a staging directory in the cache and checks it: the version,
     * every table, every link between rows, and every photo a recipe points at. Changes nothing
     * else. A [ImportValidation.Valid] result holds the staging directory until it is passed to
     * [replaceAll] or [discard]; any other result has already removed it.
     */
    suspend fun validate(source: Uri): ImportValidation

    /**
     * Replaces every table, the recipe photos and the settings with [import]'s, then rebuilds the
     * search index, merges a newer bundled seed, reschedules the digest and weekly nudge, and
     * cancels the cook timers. Consumes [import]: its staging directory is removed either way.
     */
    suspend fun replaceAll(import: ValidatedImport): ImportResult

    /** Drops a [ImportValidation.Valid] import the user didn't confirm. */
    suspend fun discard(import: ValidatedImport)

    /**
     * Finishes (or, if the data never changed, undoes) a photo swap a crash or failure
     * interrupted, and removes staging directories left behind. Run once when the app starts.
     */
    suspend fun recover()
}

sealed interface ImportValidation {
    data class Valid(val import: ValidatedImport, val summary: ImportSummary) : ImportValidation

    data class Invalid(val reason: Reason, val message: String? = null) : ImportValidation

    enum class Reason {
        /** The picked document couldn't be read (gone, or no permission). */
        CantOpen,

        /** Not a zip, or a zip without `data.json`: not something Sous exported. */
        NotAnExport,

        /** Written by a newer Sous: a higher format or database version than this one reads. */
        NewerVersion,

        /** An export, but damaged: truncated, unreadable data, broken links, or missing photos. */
        Corrupt,
    }
}

/** What a valid file holds, to show before the user confirms replacing their data. */
data class ImportSummary(val recipes: Int, val inventoryItems: Int, val meals: Int, val exportedAt: Instant)

sealed interface ImportResult {
    /**
     * The data was replaced: [recipes] recipes and [photos] photos. [photosRestored] is false when
     * the photos couldn't be moved into place (they are retried on the next start, and recipes
     * show no photo until then); [settingsRestored] is false when the settings couldn't be
     * written (the old ones stay).
     */
    data class Success(
        val recipes: Int,
        val photos: Int,
        val photosRestored: Boolean = true,
        val settingsRestored: Boolean = true,
    ) : ImportResult

    /** Nothing changed: the data, photos and settings are as they were. */
    data class Failed(val reason: Reason, val message: String? = null) : ImportResult

    enum class Reason {
        /** The photos couldn't be staged or the database write failed and was rolled back. */
        WriteFailed,
    }
}

/** A file [Importer.validate] accepted, ready for [Importer.replaceAll]. */
class ValidatedImport internal constructor(
    internal val staging: File,
    internal val rows: ImportRows,
    internal val settings: Map<String, ExportSetting>,
    /** File names of the photos extracted into the staging directory's photos folder. */
    internal val photoNames: Set<String>,
) {
    internal val stagedPhotos: File get() = File(staging, PHOTOS)

    internal companion object {
        const val PHOTOS = "photos"
    }
}

/** Every table of a validated file, as entities ready to insert. */
internal class ImportRows(
    val category: List<CategoryEntity>,
    val ingredient: List<IngredientEntity>,
    val ingredientAlias: List<IngredientAliasEntity>,
    val ingredientUnit: List<IngredientUnitEntity>,
    val ingredientNutrition: List<IngredientNutritionEntity>,
    val substitution: List<SubstitutionEntity>,
    val substitutionPart: List<SubstitutionPartEntity>,
    val recipe: List<RecipeEntity>,
    val recipeIngredient: List<RecipeIngredientEntity>,
    val recipeStep: List<RecipeStepEntity>,
    val cuisine: List<CuisineEntity>,
    val recipeCuisine: List<RecipeCuisineEntity>,
    val tag: List<TagEntity>,
    val recipeTag: List<RecipeTagEntity>,
    val recipeSuits: List<RecipeSuitsEntity>,
    val cookNote: List<CookNoteEntity>,
    val inventoryItem: List<InventoryItemEntity>,
    val inventoryEvent: List<InventoryEventEntity>,
    val groceryManualItem: List<GroceryManualItemEntity>,
    val groceryCartEntry: List<GroceryCartEntryEntity>,
    val groceryDismissal: List<GroceryDismissalEntity>,
    val groceryBuyOriginal: List<GroceryBuyOriginalEntity>,
    val meal: List<MealEntity>,
    val mealDish: List<MealDishEntity>,
    val planSlot: List<PlanSlotEntity>,
    val planSlotPortions: List<PlanSlotPortionsEntity>,
    val mealSubstitution: List<MealSubstitutionEntity>,
)

/** Renames a file or directory; true if it moved. A seam so tests can make a rename fail. */
fun interface FileRenamer {
    fun rename(from: File, to: File): Boolean
}

/**
 * [Importer] over the Room database, the settings DataStore and the photo files.
 *
 * ## Photos
 *
 * The new photos are copied to `photos-new` beside `photos` before the database changes. Once the
 * transaction commits, a `photos-swap` marker records that `photos-new` holds the photos the
 * database now points at, and the directories swap: `photos` → `photos-old`, `photos-new` →
 * `photos`, then `photos-old` is deleted. If the second rename fails, `photos-old` goes back, and
 * [recover] finishes the swap on the next start. Without the marker the database never changed
 * (or a crash hit between the commit and the marker), so [recover] keeps the current photos and
 * only adds the ones they lack; any the database doesn't use are swept as orphans later.
 */
@Singleton
class RoomImporter internal constructor(
    private val context: Context,
    private val db: SousDatabase,
    private val settings: DataStore<Preferences>,
    private val seedMerger: SeedMerger,
    private val digestScheduler: DigestScheduler,
    private val nudgeScheduler: NudgeScheduler,
    private val cookTimerStore: CookTimerStore,
    private val cookTimerScheduler: CookTimerScheduler,
    private val ioDispatcher: CoroutineDispatcher,
    private val renamer: FileRenamer,
) : Importer {

    @Inject constructor(
        @ApplicationContext context: Context,
        db: SousDatabase,
        settings: DataStore<Preferences>,
        seedMerger: SeedMerger,
        digestScheduler: DigestScheduler,
        nudgeScheduler: NudgeScheduler,
        cookTimerStore: CookTimerStore,
        cookTimerScheduler: CookTimerScheduler,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ) : this(
        context, db, settings, seedMerger, digestScheduler, nudgeScheduler, cookTimerStore, cookTimerScheduler,
        ioDispatcher, FileRenamer { from, to -> from.renameTo(to) },
    )

    private val mutex = Mutex()

    private val filesDir: File get() = context.filesDir
    private val photosDir: File get() = File(filesDir, RecipePhotos.DIRECTORY)
    private val newPhotosDir: File get() = File(filesDir, "${RecipePhotos.DIRECTORY}$NEW_SUFFIX")
    private val oldPhotosDir: File get() = File(filesDir, "${RecipePhotos.DIRECTORY}$OLD_SUFFIX")
    private val swapMarker: File get() = File(filesDir, "${RecipePhotos.DIRECTORY}$SWAP_MARKER_SUFFIX")

    // -----------------------------------------------------------------------------------------
    // Validate

    override suspend fun validate(source: Uri): ImportValidation = withContext(ioDispatcher) {
        mutex.withLock {
            val staging = File(context.cacheDir, "$STAGING_PREFIX${UUID.randomUUID()}")
            var result: ImportValidation? = null
            try {
                result = try {
                    stage(source, staging)
                } catch (e: Rejected) {
                    ImportValidation.Invalid(e.reason, e.message)
                }
                result
            } finally {
                if (result !is ImportValidation.Valid) staging.deleteRecursively()
            }
        }
    }

    private class Rejected(val reason: ImportValidation.Reason, message: String? = null) : Exception(message)

    private fun corrupt(message: String): Nothing = throw Rejected(ImportValidation.Reason.Corrupt, message)

    private fun stage(source: Uri, staging: File): ImportValidation.Valid {
        if (!staging.mkdirs()) throw Rejected(ImportValidation.Reason.CantOpen, "Can't create $staging")
        val zipCopy = File(staging, SOURCE_ZIP)
        val input: InputStream = try {
            context.contentResolver.openInputStream(source)
        } catch (e: FileNotFoundException) {
            null
        } catch (e: SecurityException) {
            null
        } ?: throw Rejected(ImportValidation.Reason.CantOpen)
        try {
            input.use { from -> zipCopy.outputStream().use { from.copyTo(it) } }
        } catch (e: IOException) {
            throw Rejected(ImportValidation.Reason.CantOpen, e.message)
        }
        if (!hasZipSignature(zipCopy)) throw Rejected(ImportValidation.Reason.NotAnExport, "Not a zip file")
        return try {
            ZipFile(zipCopy).use { zip -> read(zip, staging) }
        } catch (e: IOException) {
            // ZipException included: truncated, or a broken central directory or entry.
            corrupt(e.message ?: "Unreadable zip")
        } catch (e: IllegalArgumentException) {
            // A malformed entry name.
            corrupt(e.message ?: "Unreadable zip")
        } finally {
            zipCopy.delete()
        }
    }

    /** True if [file] starts like a zip: a local file header, or the end record of an empty zip. */
    private fun hasZipSignature(file: File): Boolean {
        val head = ByteArray(4)
        val read = file.inputStream().use { it.readNBytes(head, 0, head.size) }
        if (read < head.size || head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte()) return false
        return (head[2] == 3.toByte() && head[3] == 4.toByte()) || (head[2] == 5.toByte() && head[3] == 6.toByte())
    }

    private fun read(zip: ZipFile, staging: File): ImportValidation.Valid {
        val dataEntry = zip.getEntry(ExportFormat.DATA_JSON)
            ?: throw Rejected(ImportValidation.Reason.NotAnExport, "No ${ExportFormat.DATA_JSON}")
        val text = zip.getInputStream(dataEntry).use { it.readCapped(MAX_DATA_JSON_BYTES) }.decodeToString()

        val header = try {
            ExportFormat.readHeader(text)
        } catch (e: IllegalArgumentException) {
            corrupt("Unreadable header: ${e.message}")
        }
        if (header.formatVersion > ExportFormat.FORMAT_VERSION || header.databaseVersion > SousDatabase.VERSION) {
            throw Rejected(
                ImportValidation.Reason.NewerVersion,
                "Format ${header.formatVersion}, database ${header.databaseVersion}",
            )
        }
        val document = try {
            ExportFormat.decode(text)
        } catch (e: IllegalArgumentException) {
            corrupt("Unreadable data: ${e.message}")
        }

        val photoNames = extractPhotos(zip, File(staging, ValidatedImport.PHOTOS))
        checkIntegrity(document.tables, photoNames)
        val rows = try {
            document.tables.toImportRows(photosDir, header.databaseVersion)
        } catch (e: IllegalArgumentException) {
            // An unknown enum constant, a bad photo entry, or an unreadable item snapshot.
            corrupt("Unreadable value: ${e.message}")
        } catch (e: DateTimeException) {
            corrupt("Unreadable date: ${e.message}")
        }
        val tables = document.tables
        return ImportValidation.Valid(
            import = ValidatedImport(staging, rows, document.settings, photoNames),
            summary = ImportSummary(
                recipes = tables.recipe.size,
                inventoryItems = tables.inventoryItem.size,
                meals = tables.meal.size,
                exportedAt = document.exportedAt,
            ),
        )
    }

    /** Extracts every photo entry into [dir]; returns their file names. */
    private fun extractPhotos(zip: ZipFile, dir: File): Set<String> {
        val names = mutableSetOf<String>()
        var total = 0L
        for (entry in zip.entries()) {
            if (entry.isDirectory || !entry.name.startsWith(ExportFormat.PHOTOS_DIR)) continue
            val name = try {
                ExportFormat.photoFileName(entry.name)
            } catch (e: IllegalArgumentException) {
                corrupt(e.message ?: "Bad photo entry")
            }
            dir.mkdirs()
            val bytes = zip.getInputStream(entry).use { it.readCapped(MAX_EXTRACTED_BYTES - total) }
            total += bytes.size
            File(dir, name).writeBytes(bytes)
            names += name
        }
        return names
    }

    /** Reads the rest of this stream; a stream longer than [limit] bytes is [corrupt]. */
    private fun InputStream.readCapped(limit: Long): ByteArray {
        val bytes = readNBytes((limit.coerceAtMost(Int.MAX_VALUE - 1L) + 1).toInt())
        if (bytes.size > limit) corrupt("Larger than an export can be")
        return bytes
    }

    /**
     * Fails if a row would break the schema: a repeated primary key or unique value, a foreign key
     * pointing at no row, or a recipe photo the file doesn't hold. Mirrors the entities' keys,
     * foreign keys and unique indices; the database enforces them again on insert.
     */
    private fun checkIntegrity(t: ExportTables, photoNames: Set<String>) {
        // Primary keys.
        unique("category", "id", t.category) { it.id }
        unique("ingredient", "id", t.ingredient) { it.id }
        unique("ingredient_alias", "id", t.ingredientAlias) { it.id }
        unique("ingredient_unit", "id", t.ingredientUnit) { it.id }
        unique("ingredient_nutrition", "ingredient_id", t.ingredientNutrition) { it.ingredientId }
        unique("substitution", "id", t.substitution) { it.id }
        unique("substitution_part", "id", t.substitutionPart) { it.id }
        unique("recipe", "id", t.recipe) { it.id }
        unique("recipe_ingredient", "id", t.recipeIngredient) { it.id }
        unique("recipe_step", "id", t.recipeStep) { it.id }
        unique("cuisine", "id", t.cuisine) { it.id }
        unique("recipe_cuisine", "key", t.recipeCuisine) { it.recipeId to it.cuisineId }
        unique("tag", "id", t.tag) { it.id }
        unique("recipe_tag", "key", t.recipeTag) { it.recipeId to it.tagId }
        unique("recipe_suits", "key", t.recipeSuits) { it.recipeId to it.protein }
        unique("cook_note", "id", t.cookNote) { it.id }
        unique("inventory_item", "id", t.inventoryItem) { it.id }
        unique("inventory_event", "id", t.inventoryEvent) { it.id }
        unique("grocery_manual_item", "id", t.groceryManualItem) { it.id }
        unique("grocery_cart_entry", "id", t.groceryCartEntry) { it.id }
        unique("grocery_dismissal", "ingredient_id", t.groceryDismissal) { it.ingredientId }
        unique("grocery_buy_original", "key", t.groceryBuyOriginal) { it.mealId to it.ingredientId }
        unique("meal", "id", t.meal) { it.id }
        unique("meal_dish", "id", t.mealDish) { it.id }
        unique("plan_slot", "key", t.planSlot) { it.date to it.mealType }
        unique("plan_slot_portions", "key", t.planSlotPortions) { it.date to it.mealType }
        unique("meal_substitution", "key", t.mealSubstitution) { it.mealId to it.recipeIngredientId }

        // Unique indices (NULLs never clash).
        unique("category", "name", t.category) { it.name }
        unique("ingredient", "name", t.ingredient) { it.name }
        unique("ingredient", "seed_key", t.ingredient) { it.seedKey }
        unique("ingredient_alias", "alias", t.ingredientAlias) { it.alias }
        unique("ingredient_unit", "ingredient_id, unit", t.ingredientUnit) { it.ingredientId to it.unit }
        unique("substitution", "seed_key", t.substitution) { it.seedKey }
        unique("cuisine", "name", t.cuisine) { it.name }
        unique("tag", "name", t.tag) { it.name }

        // Foreign keys.
        val categories = t.category.mapTo(HashSet()) { it.id }
        val ingredients = t.ingredient.mapTo(HashSet()) { it.id }
        val substitutions = t.substitution.mapTo(HashSet()) { it.id }
        val recipes = t.recipe.mapTo(HashSet()) { it.id }
        val recipeIngredients = t.recipeIngredient.mapTo(HashSet()) { it.id }
        val cuisines = t.cuisine.mapTo(HashSet()) { it.id }
        val tags = t.tag.mapTo(HashSet()) { it.id }
        val meals = t.meal.mapTo(HashSet()) { it.id }
        val manualItems = t.groceryManualItem.mapTo(HashSet()) { it.id }

        references("ingredient", "category_id", t.ingredient, categories) { it.categoryId }
        references("ingredient_alias", "ingredient_id", t.ingredientAlias, ingredients) { it.ingredientId }
        references("ingredient_unit", "ingredient_id", t.ingredientUnit, ingredients) { it.ingredientId }
        references("ingredient_nutrition", "ingredient_id", t.ingredientNutrition, ingredients) { it.ingredientId }
        references("substitution", "ingredient_id", t.substitution, ingredients) { it.ingredientId }
        references("substitution_part", "substitution_id", t.substitutionPart, substitutions) { it.substitutionId }
        references("substitution_part", "ingredient_id", t.substitutionPart, ingredients) { it.ingredientId }
        references("recipe_ingredient", "recipe_id", t.recipeIngredient, recipes) { it.recipeId }
        references("recipe_ingredient", "ingredient_id", t.recipeIngredient, ingredients) { it.ingredientId }
        references("recipe_step", "recipe_id", t.recipeStep, recipes) { it.recipeId }
        references("recipe_cuisine", "recipe_id", t.recipeCuisine, recipes) { it.recipeId }
        references("recipe_cuisine", "cuisine_id", t.recipeCuisine, cuisines) { it.cuisineId }
        references("recipe_tag", "recipe_id", t.recipeTag, recipes) { it.recipeId }
        references("recipe_tag", "tag_id", t.recipeTag, tags) { it.tagId }
        references("recipe_suits", "recipe_id", t.recipeSuits, recipes) { it.recipeId }
        references("cook_note", "recipe_id", t.cookNote, recipes) { it.recipeId }
        references("cook_note", "meal_id", t.cookNote, meals) { it.mealId }
        references("inventory_item", "ingredient_id", t.inventoryItem, ingredients) { it.ingredientId }
        references("inventory_item", "meal_id", t.inventoryItem, meals) { it.mealId }
        references("inventory_item", "recipe_id", t.inventoryItem, recipes) { it.recipeId }
        references("inventory_event", "ingredient_id", t.inventoryEvent, ingredients) { it.ingredientId }
        references("inventory_event", "meal_id", t.inventoryEvent, meals) { it.mealId }
        references("grocery_manual_item", "ingredient_id", t.groceryManualItem, ingredients) { it.ingredientId }
        references("grocery_manual_item", "recipe_id", t.groceryManualItem, recipes) { it.recipeId }
        references("grocery_cart_entry", "ingredient_id", t.groceryCartEntry, ingredients) { it.ingredientId }
        references("grocery_cart_entry", "manual_item_id", t.groceryCartEntry, manualItems) { it.manualItemId }
        references("grocery_dismissal", "ingredient_id", t.groceryDismissal, ingredients) { it.ingredientId }
        references("grocery_buy_original", "meal_id", t.groceryBuyOriginal, meals) { it.mealId }
        references("grocery_buy_original", "ingredient_id", t.groceryBuyOriginal, ingredients) { it.ingredientId }
        references("meal_dish", "meal_id", t.mealDish, meals) { it.mealId }
        references("meal_dish", "recipe_id", t.mealDish, recipes) { it.recipeId }
        val dishMeals = t.mealDish.associate { it.id to it.mealId }
        for (dish in t.mealDish) {
            val base = dish.forDishId ?: continue
            if (dishMeals[base] != dish.mealId) corrupt("meal_dish.for_dish_id $base isn't a dish of meal ${dish.mealId}")
        }
        references("plan_slot", "meal_id", t.planSlot, meals) { it.mealId }
        references("meal_substitution", "meal_id", t.mealSubstitution, meals) { it.mealId }
        references("meal_substitution", "recipe_ingredient_id", t.mealSubstitution, recipeIngredients) {
            it.recipeIngredientId
        }
        references("meal_substitution", "substitution_id", t.mealSubstitution, substitutions) { it.substitutionId }

        // Photos.
        for (recipe in t.recipe) {
            val entry = recipe.photoPath ?: continue
            val name = try {
                ExportFormat.photoFileName(entry)
            } catch (e: IllegalArgumentException) {
                corrupt("recipe ${recipe.id} has a bad photo_path $entry")
            }
            if (name !in photoNames) corrupt("recipe ${recipe.id}'s photo $entry isn't in the file")
        }
    }

    private inline fun <R> unique(table: String, column: String, rows: List<R>, key: (R) -> Any?) {
        val seen = HashSet<Any>()
        for (row in rows) {
            val value = key(row) ?: continue
            if (!seen.add(value)) corrupt("$table has two rows with $column $value")
        }
    }

    private inline fun <R> references(table: String, column: String, rows: List<R>, ids: Set<Long>, key: (R) -> Long?) {
        for (row in rows) {
            val id = key(row) ?: continue
            if (id !in ids) corrupt("$table.$column $id points at no row")
        }
    }

    // -----------------------------------------------------------------------------------------
    // Replace

    override suspend fun replaceAll(import: ValidatedImport): ImportResult = withContext(ioDispatcher) {
        mutex.withLock {
            try {
                replace(import)
            } finally {
                import.staging.deleteRecursively()
            }
        }
    }

    private suspend fun replace(import: ValidatedImport): ImportResult {
        // A swap left over from an earlier import has to settle before photos-new is reused.
        recoverPhotos()

        if (!stagePhotos(import)) {
            newPhotosDir.deleteRecursively()
            return ImportResult.Failed(ImportResult.Reason.WriteFailed, "Couldn't copy the photos")
        }
        try {
            writeTables(import.rows)
        } catch (e: CancellationException) {
            newPhotosDir.deleteRecursively()
            throw e
        } catch (e: Exception) {
            // Rolled back: the old data and photos are untouched.
            Log.e(TAG, "Import transaction failed", e)
            newPhotosDir.deleteRecursively()
            return ImportResult.Failed(ImportResult.Reason.WriteFailed, e.message)
        }

        // The database now points at photos-new's files; from here the swap must finish.
        try {
            swapMarker.createNewFile()
        } catch (e: IOException) {
            Log.e(TAG, "Couldn't write the photo swap marker", e)
        }
        val photosRestored = swapPhotos()
        val settingsRestored = writeSettings(import.settings)
        afterImport()
        return ImportResult.Success(
            recipes = import.rows.recipe.size,
            photos = import.photoNames.size,
            photosRestored = photosRestored,
            settingsRestored = settingsRestored,
        )
    }

    /** Copies the staged photos into an empty photos-new; false if that failed. */
    private fun stagePhotos(import: ValidatedImport): Boolean = try {
        newPhotosDir.deleteRecursively()
        if (!newPhotosDir.mkdirs()) throw IOException("Can't create $newPhotosDir")
        for (name in import.photoNames) {
            File(import.stagedPhotos, name).copyTo(File(newPhotosDir, name), overwrite = true)
        }
        true
    } catch (e: IOException) {
        Log.e(TAG, "Couldn't stage the photos", e)
        false
    }

    /** Every table cleared and refilled, and the search index rebuilt, in one transaction. */
    private suspend fun writeTables(rows: ImportRows) {
        val dao = db.backupDao()
        db.withTransaction {
            // Children before parents.
            dao.deleteMealSubstitution()
            dao.deletePlanSlotPortions()
            dao.deletePlanSlot()
            dao.deleteMealDish()
            dao.deleteGroceryBuyOriginal()
            dao.deleteGroceryDismissal()
            dao.deleteGroceryCartEntry()
            dao.deleteGroceryManualItem()
            dao.deleteInventoryEvent()
            dao.deleteInventoryItem()
            dao.deleteCookNote()
            dao.deleteRecipeSuits()
            dao.deleteRecipeTag()
            dao.deleteTag()
            dao.deleteRecipeCuisine()
            dao.deleteCuisine()
            dao.deleteRecipeStep()
            dao.deleteRecipeIngredient()
            dao.deleteSubstitutionPart()
            dao.deleteSubstitution()
            dao.deleteIngredientNutrition()
            dao.deleteIngredientUnit()
            dao.deleteIngredientAlias()
            dao.deleteRecipe()
            dao.deleteMeal()
            dao.deleteIngredient()
            dao.deleteCategory()
            // Parents before children.
            dao.insertCategory(rows.category)
            dao.insertIngredient(rows.ingredient)
            dao.insertIngredientAlias(rows.ingredientAlias)
            dao.insertIngredientUnit(rows.ingredientUnit)
            dao.insertIngredientNutrition(rows.ingredientNutrition)
            dao.insertSubstitution(rows.substitution)
            dao.insertSubstitutionPart(rows.substitutionPart)
            // A recipe before the one it comes with (#387): those come with nothing ([comesWithChecked]).
            dao.insertRecipe(rows.recipe.sortedBy { it.defaultSeasoningId != null })
            dao.insertRecipeIngredient(rows.recipeIngredient)
            dao.insertRecipeStep(rows.recipeStep)
            dao.insertCuisine(rows.cuisine)
            dao.insertRecipeCuisine(rows.recipeCuisine)
            dao.insertTag(rows.tag)
            dao.insertRecipeTag(rows.recipeTag)
            dao.insertRecipeSuits(rows.recipeSuits)
            dao.insertMeal(rows.meal)
            dao.insertCookNote(rows.cookNote)
            dao.insertMealDish(rows.mealDish)
            dao.insertPlanSlot(rows.planSlot)
            dao.insertPlanSlotPortions(rows.planSlotPortions)
            dao.insertMealSubstitution(rows.mealSubstitution)
            dao.insertInventoryItem(rows.inventoryItem)
            dao.insertInventoryEvent(rows.inventoryEvent)
            dao.insertGroceryManualItem(rows.groceryManualItem)
            dao.insertGroceryCartEntry(rows.groceryCartEntry)
            dao.insertGroceryDismissal(rows.groceryDismissal)
            dao.insertGroceryBuyOriginal(rows.groceryBuyOriginal)
            db.ingredientSearchDao().rebuildAll()
        }
    }

    /**
     * photos → photos-old, photos-new → photos, then photos-old and the marker go. True when the
     * new photos are in place; false leaves the old photos in place and photos-new with the marker
     * for [recover] to finish.
     */
    private fun swapPhotos(): Boolean {
        oldPhotosDir.deleteRecursively()
        val hadPhotos = photosDir.exists()
        if (hadPhotos && !renamer.rename(photosDir, oldPhotosDir)) {
            Log.e(TAG, "Couldn't move the old photos aside")
            return false
        }
        if (!renamer.rename(newPhotosDir, photosDir)) {
            Log.e(TAG, "Couldn't move the new photos into place")
            if (hadPhotos && !renamer.rename(oldPhotosDir, photosDir)) {
                Log.e(TAG, "Couldn't put the old photos back; the next start finishes the swap")
            }
            return false
        }
        oldPhotosDir.deleteRecursively()
        swapMarker.delete()
        return true
    }

    /** The settings DataStore replaced by the file's; false if it couldn't be written. */
    private suspend fun writeSettings(values: Map<String, ExportSetting>): Boolean = try {
        settings.edit { prefs ->
            prefs.clear()
            values.writeTo(prefs)
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(TAG, "Couldn't write the imported settings", e)
        false
    }

    /** The app state that follows the data. Each step is best effort: the import already happened. */
    private suspend fun afterImport() {
        step("cancel the cook timers") {
            // Their cook mode targets are recipe and meal ids from the replaced data.
            for (timer in cookTimerStore.all()) cookTimerScheduler.cancel(timer.id)
        }
        // A file from an older seed gets the bundled seed's newer ingredients and substitutions.
        step("merge the seed") { seedMerger.mergeIfNeeded() }
        step("reschedule the digest") { digestScheduler.reschedule() }
        step("reschedule the weekly nudge") { nudgeScheduler.reschedule() }
    }

    private suspend fun step(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "After import, couldn't $what", e)
        }
    }

    // -----------------------------------------------------------------------------------------
    // Discard and recover

    override suspend fun discard(import: ValidatedImport) = withContext(ioDispatcher) {
        mutex.withLock { import.staging.deleteRecursively() }
        Unit
    }

    override suspend fun recover() = withContext(ioDispatcher) {
        mutex.withLock {
            recoverPhotos()
            context.cacheDir.listFiles { file -> file.name.startsWith(STAGING_PREFIX) }
                ?.forEach { it.deleteRecursively() }
        }
        Unit
    }

    /** Settles photos, photos-new and photos-old after an interrupted swap; see the class doc. */
    private fun recoverPhotos() {
        val committed = swapMarker.exists()
        if (committed && newPhotosDir.exists()) {
            // The database points at photos-new's files: finish the swap.
            if (photosDir.exists()) {
                oldPhotosDir.deleteRecursively()
                if (!renamer.rename(photosDir, oldPhotosDir)) return
            }
            if (!renamer.rename(newPhotosDir, photosDir)) {
                if (!photosDir.exists()) renamer.rename(oldPhotosDir, photosDir)
                return
            }
        } else if (newPhotosDir.exists()) {
            // No commit recorded. Keep the current photos and add any they lack, in case the
            // crash came between the commit and the marker; unused ones are swept as orphans.
            if (photosDir.exists() || photosDir.mkdirs()) {
                newPhotosDir.listFiles()?.forEach { file ->
                    val target = File(photosDir, file.name)
                    if (!target.exists() && !renamer.rename(file, target)) {
                        try {
                            file.copyTo(target)
                        } catch (e: IOException) {
                            Log.e(TAG, "Couldn't recover photo ${file.name}", e)
                        }
                    }
                }
            }
            newPhotosDir.deleteRecursively()
        }
        if (oldPhotosDir.exists()) {
            if (photosDir.exists()) oldPhotosDir.deleteRecursively() else renamer.rename(oldPhotosDir, photosDir)
        }
        swapMarker.delete()
    }

    companion object {
        /** Staging directories in the cache directory start with this. */
        const val STAGING_PREFIX = "import-"

        internal const val NEW_SUFFIX = "-new"
        internal const val OLD_SUFFIX = "-old"
        internal const val SWAP_MARKER_SUFFIX = "-swap"

        private const val SOURCE_ZIP = "source.zip"
        private const val TAG = "RoomImporter"

        /** `data.json` is read into memory; no real export comes near this. */
        private const val MAX_DATA_JSON_BYTES = 64L * 1024 * 1024

        /** All photos together, so a zip bomb can't fill the disk. */
        private const val MAX_EXTRACTED_BYTES = 1024L * 1024 * 1024
    }
}

/** Every row as an entity; recipe photos point into [photosDir]. Throws for a value a row can't hold. */
/**
 * The file's rows as entities. A file from before database version 7 ([databaseVersion], #387) gets
 * the marinate times moved onto its marinated mains, as the migration does ([MarinateHoursBackfill]).
 */
internal fun ExportTables.toImportRows(photosDir: File, databaseVersion: Int = SousDatabase.VERSION): ImportRows {
    val dishes = mealDish.map { it.toEntity() }
    val suits = recipeSuits.map { it.toEntity() }
    val recipes = recipe.map { it.toEntity(photosDir) }.comesWithChecked()
        .let { if (databaseVersion < 7) it.withMarinateHoursBackfilled(dishes, suits) else it }
    return toImportRows(recipes, dishes, suits)
}

/**
 * [this] with each "Comes with" ([RecipeEntity.defaultSeasoningId]) that doesn't name another
 * recipe of the type the recipe's seasoning pairs with cleared, as the recipe repository saves it.
 * So only a main or side comes with anything, and only with a seasoning, which comes with nothing.
 */
private fun List<RecipeEntity>.comesWithChecked(): List<RecipeEntity> {
    val types = associate { it.id to it.type }
    return map { recipe ->
        val id = recipe.defaultSeasoningId ?: return@map recipe
        val ok = id != recipe.id && SeasoningRules.pairedType(recipe.seasoning)?.let { it == types[id] } == true
        if (ok) recipe else recipe.copy(defaultSeasoningId = null)
    }
}

/** [this] with marinate times copied onto marinated mains from [dishes] and [suits] ([MarinateHoursBackfill]). */
private fun List<RecipeEntity>.withMarinateHoursBackfilled(dishes: List<MealDishEntity>, suits: List<RecipeSuitsEntity>): List<RecipeEntity> {
    val hours = MarinateHoursBackfill.compute(
        recipes = map { MarinateHoursBackfill.RecipeHours(it.id, it.type, it.seasoning, it.mainProtein, it.marinateMinHours, it.marinateMaxHours) },
        dishes = dishes.map { it.toModel() },
        suits = suits.groupBy({ it.recipeId }, { it.protein }).mapValues { it.value.toSet() },
    )
    return map { recipe -> hours[recipe.id]?.let { recipe.copy(marinateMinHours = it.min, marinateMaxHours = it.max) } ?: recipe }
}

private fun ExportTables.toImportRows(recipes: List<RecipeEntity>, dishes: List<MealDishEntity>, suits: List<RecipeSuitsEntity>) = ImportRows(
    category = category.map { it.toEntity() },
    ingredient = ingredient.map { it.toEntity() },
    ingredientAlias = ingredientAlias.map { it.toEntity() },
    ingredientUnit = ingredientUnit.map { it.toEntity() },
    ingredientNutrition = ingredientNutrition.map { it.toEntity() },
    substitution = substitution.map { it.toEntity() },
    substitutionPart = substitutionPart.map { it.toEntity() },
    recipe = recipes,
    recipeIngredient = recipeIngredient.map { it.toEntity() },
    recipeStep = recipeStep.map { it.toEntity() },
    cuisine = cuisine.map { it.toEntity() },
    recipeCuisine = recipeCuisine.map { it.toEntity() },
    tag = tag.map { it.toEntity() },
    recipeTag = recipeTag.map { it.toEntity() },
    recipeSuits = suits,
    cookNote = cookNote.map { it.toEntity() },
    inventoryItem = inventoryItem.map { it.toEntity() },
    inventoryEvent = inventoryEvent.map { it.toEntity() },
    groceryManualItem = groceryManualItem.map { it.toEntity() },
    groceryCartEntry = groceryCartEntry.map { it.toEntity() },
    groceryDismissal = groceryDismissal.map { it.toEntity() },
    groceryBuyOriginal = groceryBuyOriginal.map { it.toEntity() },
    meal = meal.map { it.toEntity() },
    mealDish = dishes,
    planSlot = planSlot.map { it.toEntity() },
    planSlotPortions = planSlotPortions.map { it.toEntity() },
    mealSubstitution = mealSubstitution.map { it.toEntity() },
)
