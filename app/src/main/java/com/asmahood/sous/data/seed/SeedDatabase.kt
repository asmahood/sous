package com.asmahood.sous.data.seed

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.asmahood.sous.data.db.entity.CategoryEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientNutritionEntity
import com.asmahood.sous.engine.model.BaseUnit
import com.asmahood.sous.engine.model.Location
import com.asmahood.sous.engine.model.NutritionSource
import com.asmahood.sous.engine.model.Protein
import com.asmahood.sous.engine.model.ShelfLifeSource
import com.asmahood.sous.engine.model.TrackingMode
import java.io.File

/**
 * Read-only access to the bundled seed database (`assets/seed/sous-seed.db`,
 * schema in `tools/seed_schema.sql`).
 *
 * Ids in the seed are local to the file and renumber whenever an ingredient is
 * added, so callers match rows by name (categories) and `seed_key`
 * (ingredients), never by id. Every call opens the file read-only and closes
 * it again; [seedFile] returns the file to open (see [AssetSeedFile]).
 */
class SeedDatabase(private val seedFile: () -> File) {

    /** The seed's `seed_version`; the merger re-merges when it's newer than the applied one. */
    fun version(): Int = read { db ->
        db.rawQuery("SELECT version FROM seed_version", null).use { c ->
            check(c.moveToFirst()) { "seed has no seed_version row" }
            c.getInt(0)
        }
    }

    /** Every category, with seed-local ids. */
    fun categories(): List<CategoryEntity> = read { db ->
        db.rawQuery("SELECT * FROM category ORDER BY id", null).use { c ->
            c.map { it.toCategory() }
        }
    }

    /** Every ingredient with its aliases, units and nutrition, in `seed_key` order. */
    fun ingredients(): List<SeedIngredient> = read { db -> db.ingredients(where = null) }

    /** The ingredient with [seedKey], or `null` if the seed doesn't have it. */
    fun ingredient(seedKey: String): SeedIngredient? = read { db ->
        db.ingredients(where = "i.seed_key = ?", seedKey).singleOrNull()
    }

    /** Cuisine names, alphabetical. */
    fun cuisines(): List<String> = read { db ->
        db.rawQuery("SELECT name FROM cuisine ORDER BY name", null).use { c -> c.map { it.getString(0) } }
    }

    /**
     * Every substitution with its parts, in `seed_key` order. Ingredients are
     * given by `seed_key`, since the seed's ids are local to the file.
     */
    fun substitutions(): List<SeedSubstitution> = read { db ->
        val parts = db.rawQuery(
            "SELECT p.substitution_id, i.seed_key, p.amount, p.unit FROM substitution_part p " +
                "JOIN ingredient i ON i.id = p.ingredient_id ORDER BY p.substitution_id, i.seed_key",
            null,
        ).use { c ->
            c.map {
                it.long("substitution_id") to
                    SeedSubstitutionPart(it.string("seed_key"), it.double("amount"), it.string("unit"))
            }
        }.groupBy({ it.first }, { it.second })
        db.rawQuery(
            "SELECT s.*, i.seed_key AS ingredient_seed_key FROM substitution s " +
                "JOIN ingredient i ON i.id = s.ingredient_id ORDER BY s.seed_key",
            null,
        ).use { c ->
            c.map {
                SeedSubstitution(
                    seedKey = it.string("seed_key"),
                    ingredientSeedKey = it.string("ingredient_seed_key"),
                    originalAmount = it.double("original_amount"),
                    originalUnit = it.string("original_unit"),
                    twoWay = it.int("two_way") != 0,
                    note = it.stringOrNull("note"),
                    parts = parts[it.long("id")].orEmpty(),
                )
            }
        }
    }

    /** The whole Canadian Nutrient File food list, for linking custom ingredients. */
    fun cnfFoods(): List<CnfFood> = read { db ->
        db.rawQuery("SELECT * FROM cnf_food ORDER BY food_code", null).use { c ->
            c.map {
                CnfFood(
                    foodCode = it.int("food_code"),
                    name = it.string("name"),
                    caloriesKcal = it.doubleOrNull("calories_kcal"),
                    fatG = it.doubleOrNull("fat_g"),
                    satTransFatG = it.doubleOrNull("sat_trans_fat_g"),
                    cholesterolMg = it.doubleOrNull("cholesterol_mg"),
                    sodiumMg = it.doubleOrNull("sodium_mg"),
                    carbohydrateG = it.doubleOrNull("carbohydrate_g"),
                    fibreG = it.doubleOrNull("fibre_g"),
                    sugarsG = it.doubleOrNull("sugars_g"),
                    proteinG = it.doubleOrNull("protein_g"),
                    potassiumMg = it.doubleOrNull("potassium_mg"),
                    calciumMg = it.doubleOrNull("calcium_mg"),
                    ironMg = it.doubleOrNull("iron_mg"),
                    servingGrams = it.doubleOrNull("serving_grams"),
                    servingLabel = it.stringOrNull("serving_label"),
                )
            }
        }
    }

    private fun <T> read(block: (SQLiteDatabase) -> T): T =
        SQLiteDatabase.openDatabase(seedFile().path, null, SQLiteDatabase.OPEN_READONLY).use(block)

    private fun SQLiteDatabase.ingredients(where: String?, vararg args: String): List<SeedIngredient> {
        val filter = where?.let { "WHERE $it" }.orEmpty()
        val rows = rawQuery(
            "SELECT i.*, c.name AS category_name FROM ingredient i " +
                "JOIN category c ON c.id = i.category_id $filter ORDER BY i.seed_key",
            args,
        ).use { c -> c.map { it.toIngredient() to it.string("category_name") } }
        if (rows.isEmpty()) return emptyList()

        val ids = rows.joinToString(",") { it.first.id.toString() }
        val aliases = rawQuery(
            "SELECT ingredient_id, alias FROM ingredient_alias WHERE ingredient_id IN ($ids) ORDER BY alias",
            null,
        ).use { c -> c.map { it.long("ingredient_id") to it.string("alias") } }
            .groupBy({ it.first }, { it.second })
        val units = rawQuery(
            "SELECT ingredient_id, unit, factor FROM ingredient_unit WHERE ingredient_id IN ($ids) ORDER BY unit",
            null,
        ).use { c -> c.map { it.long("ingredient_id") to SeedUnit(it.string("unit"), it.double("factor")) } }
            .groupBy({ it.first }, { it.second })
        val nutrition = rawQuery("SELECT * FROM ingredient_nutrition WHERE ingredient_id IN ($ids)", null)
            .use { c -> c.map { it.toNutrition() } }
            .associateBy { it.ingredientId }

        return rows.map { (ingredient, categoryName) ->
            SeedIngredient(
                ingredient = ingredient,
                categoryName = categoryName,
                aliases = aliases[ingredient.id].orEmpty(),
                units = units[ingredient.id].orEmpty(),
                nutrition = nutrition[ingredient.id],
            )
        }
    }
}

/**
 * A seeded ingredient and its children. [ingredient]'s `id` and `categoryId`,
 * and [nutrition]'s `ingredientId`, are seed-local: map them to user-database
 * ids by `seed_key` and [categoryName] before writing.
 */
data class SeedIngredient(
    val ingredient: IngredientEntity,
    val categoryName: String,
    val aliases: List<String>,
    val units: List<SeedUnit>,
    val nutrition: IngredientNutritionEntity?,
) {
    val seedKey: String get() = checkNotNull(ingredient.seedKey)
}

data class SeedUnit(val unit: String, val factor: Double)

/**
 * A seeded substitution: [originalAmount] [originalUnit] of the ingredient
 * with [ingredientSeedKey] can be replaced by [parts].
 */
data class SeedSubstitution(
    val seedKey: String,
    val ingredientSeedKey: String,
    val originalAmount: Double,
    val originalUnit: String,
    val twoWay: Boolean,
    val note: String?,
    val parts: List<SeedSubstitutionPart>,
)

data class SeedSubstitutionPart(val ingredientSeedKey: String, val amount: Double, val unit: String)

/**
 * A Canadian Nutrient File food: nutrients per 100 g, `null` where CNF doesn't report one.
 * [servingGrams] is its typical serving and [servingLabel] the CNF measure it comes from
 * (e.g. "30g", "15ml", "1 envelope"); both are `null` for the few foods CNF gives no measure.
 */
data class CnfFood(
    val foodCode: Int,
    val name: String,
    val caloriesKcal: Double?,
    val fatG: Double?,
    val satTransFatG: Double?,
    val cholesterolMg: Double?,
    val sodiumMg: Double?,
    val carbohydrateG: Double?,
    val fibreG: Double?,
    val sugarsG: Double?,
    val proteinG: Double?,
    val potassiumMg: Double?,
    val calciumMg: Double?,
    val ironMg: Double?,
    val servingGrams: Double?,
    val servingLabel: String?,
)

private fun Cursor.toCategory() = CategoryEntity(
    id = long("id"),
    name = string("name"),
    sortOrder = int("sort_order"),
    defaultTrackingMode = TrackingMode.valueOf(string("default_tracking_mode")),
    defaultBaseUnit = BaseUnit.valueOf(string("default_base_unit")),
    defaultLocation = Location.valueOf(string("default_location")),
    defaultPantryDays = intOrNull("default_pantry_days"),
    defaultFridgeDays = intOrNull("default_fridge_days"),
    defaultFreezerDays = intOrNull("default_freezer_days"),
)

private fun Cursor.toIngredient() = IngredientEntity(
    id = long("id"),
    name = string("name"),
    categoryId = long("category_id"),
    trackingMode = TrackingMode.valueOf(string("tracking_mode")),
    baseUnit = BaseUnit.valueOf(string("base_unit")),
    eachUnitName = stringOrNull("each_unit_name"),
    usualLocation = Location.valueOf(string("usual_location")),
    pantryDays = intOrNull("pantry_days"),
    fridgeDays = intOrNull("fridge_days"),
    freezerDays = intOrNull("freezer_days"),
    openedDays = intOrNull("opened_days"),
    openedLocation = stringOrNull("opened_location")?.let(Location::valueOf),
    neverExpires = int("never_expires") != 0,
    shelfLifeSource = ShelfLifeSource.valueOf(string("shelf_life_source")),
    // An empty protein means "no protein"; Protein.NONE is only for recipes.
    protein = stringOrNull("protein")?.takeIf { it.isNotBlank() }?.let(Protein::valueOf),
    keepStockedMin = null,
    seedKey = string("seed_key"),
    userModified = false,
)

private fun Cursor.toNutrition() = IngredientNutritionEntity(
    ingredientId = long("ingredient_id"),
    cnfFoodCode = intOrNull("cnf_food_code"),
    cnfFoodName = stringOrNull("cnf_food_name"),
    servingGrams = doubleOrNull("serving_grams"),
    caloriesKcal = doubleOrNull("calories_kcal"),
    fatG = doubleOrNull("fat_g"),
    satTransFatG = doubleOrNull("sat_trans_fat_g"),
    cholesterolMg = doubleOrNull("cholesterol_mg"),
    sodiumMg = doubleOrNull("sodium_mg"),
    carbohydrateG = doubleOrNull("carbohydrate_g"),
    fibreG = doubleOrNull("fibre_g"),
    sugarsG = doubleOrNull("sugars_g"),
    proteinG = doubleOrNull("protein_g"),
    potassiumMg = doubleOrNull("potassium_mg"),
    calciumMg = doubleOrNull("calcium_mg"),
    ironMg = doubleOrNull("iron_mg"),
    source = NutritionSource.valueOf(string("source")),
)

private inline fun <T> Cursor.map(transform: (Cursor) -> T): List<T> {
    val result = ArrayList<T>(count)
    while (moveToNext()) result += transform(this)
    return result
}

private fun Cursor.string(column: String): String = getString(getColumnIndexOrThrow(column))
private fun Cursor.long(column: String): Long = getLong(getColumnIndexOrThrow(column))
private fun Cursor.int(column: String): Int = getInt(getColumnIndexOrThrow(column))
private fun Cursor.double(column: String): Double = getDouble(getColumnIndexOrThrow(column))

private fun Cursor.stringOrNull(column: String): String? =
    getColumnIndexOrThrow(column).let { if (isNull(it)) null else getString(it) }

private fun Cursor.intOrNull(column: String): Int? =
    getColumnIndexOrThrow(column).let { if (isNull(it)) null else getInt(it) }

private fun Cursor.doubleOrNull(column: String): Double? =
    getColumnIndexOrThrow(column).let { if (isNull(it)) null else getDouble(it) }
