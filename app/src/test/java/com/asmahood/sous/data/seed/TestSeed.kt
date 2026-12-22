package com.asmahood.sous.data.seed

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * Builds a small seed database file with the real seed schema
 * (`tools/seed_schema.sql`). Like `tools/build_seed.py`, ingredient ids follow
 * `seed_key` order, so adding an ingredient renumbers the ones after it.
 */
class TestSeed(private val version: Int) {

    class Ingredient(
        val seedKey: String,
        val name: String,
        val category: String,
        val fridgeDays: Int?,
        val shelfLifeSource: String,
        val protein: String?,
        val aliases: List<String>,
        val units: Map<String, Double>,
        val caloriesKcal: Double?,
        val trackingMode: String,
        /** Seeds the nutrition as label values ([caloriesKcal] needed) named by this, not as a CNF link. */
        val nutritionLabel: String? = null,
    )

    class Substitution(
        val seedKey: String,
        val ingredient: String,
        val amount: Double,
        val unit: String,
        val twoWay: Boolean,
        val note: String?,
        /** (ingredient seed_key, amount, unit) per part. */
        val parts: List<Triple<String, Double, String>>,
    )

    private val categories = mutableListOf<String>()
    private val substitutions = mutableListOf<Substitution>()
    private val ingredients = mutableListOf<Ingredient>()
    private val cuisines = mutableListOf<String>()
    private val cnfFoods = mutableMapOf<Int, CnfFoodRow>()

    fun category(name: String) = apply { categories += name }

    fun ingredient(
        seedKey: String,
        name: String,
        category: String = "Produce",
        fridgeDays: Int? = 7,
        shelfLifeSource: String = "FOODKEEPER",
        protein: String? = null,
        aliases: List<String> = emptyList(),
        units: Map<String, Double> = emptyMap(),
        caloriesKcal: Double? = null,
        trackingMode: String = "EXACT",
        nutritionLabel: String? = null,
    ) = apply {
        ingredients += Ingredient(
            seedKey, name, category, fridgeDays, shelfLifeSource, protein, aliases, units, caloriesKcal, trackingMode,
            nutritionLabel,
        )
    }

    fun cuisine(name: String) = apply { cuisines += name }

    /** Ids follow `seed_key` order, as in `tools/build_seed.py`. */
    fun substitution(
        seedKey: String,
        ingredient: String,
        parts: List<Triple<String, Double, String>>,
        amount: Double = 1.0,
        unit: String = "cup",
        twoWay: Boolean = false,
        note: String? = null,
    ) = apply { substitutions += Substitution(seedKey, ingredient, amount, unit, twoWay, note, parts) }

    fun cnfFood(code: Int, name: String, servingGrams: Double? = null, servingLabel: String? = null) = apply {
        cnfFoods[code] = CnfFoodRow(name, servingGrams, servingLabel)
    }

    fun writeTo(file: File): File {
        file.delete()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            schemaStatements().forEach(db::execSQL)
            db.insert("seed_version", null, ContentValues().apply { put("version", version) })
            val categoryIds = categories.mapIndexed { index, name ->
                name to db.insertOrThrow(
                    "category",
                    null,
                    ContentValues().apply {
                        put("name", name)
                        put("sort_order", index)
                        put("default_tracking_mode", "EXACT")
                        put("default_base_unit", "GRAM")
                        put("default_location", "FRIDGE")
                        put("default_fridge_days", 7)
                    },
                )
            }.toMap()
            ingredients.sortedBy { it.seedKey }.forEachIndexed { index, ing ->
                val id = index + 1L
                db.insertOrThrow(
                    "ingredient",
                    null,
                    ContentValues().apply {
                        put("id", id)
                        put("name", ing.name)
                        put("category_id", categoryIds.getValue(ing.category))
                        put("tracking_mode", ing.trackingMode)
                        put("base_unit", "GRAM")
                        put("usual_location", "FRIDGE")
                        put("fridge_days", ing.fridgeDays)
                        put("never_expires", 0)
                        put("shelf_life_source", ing.shelfLifeSource)
                        put("protein", ing.protein)
                        put("seed_key", ing.seedKey)
                        put("user_modified", 0)
                    },
                )
                ing.aliases.forEach { alias ->
                    db.insertOrThrow(
                        "ingredient_alias",
                        null,
                        ContentValues().apply {
                            put("ingredient_id", id)
                            put("alias", alias)
                            put("is_seeded", 1)
                        },
                    )
                }
                ing.units.forEach { (unit, factor) ->
                    db.insertOrThrow(
                        "ingredient_unit",
                        null,
                        ContentValues().apply {
                            put("ingredient_id", id)
                            put("unit", unit)
                            put("factor", factor)
                            put("is_seeded", 1)
                        },
                    )
                }
                ing.caloriesKcal?.let { kcal ->
                    db.insertOrThrow(
                        "ingredient_nutrition",
                        null,
                        ContentValues().apply {
                            put("ingredient_id", id)
                            if (ing.nutritionLabel == null) {
                                put("cnf_food_code", 1000 + id)
                                put("cnf_food_name", "${ing.name}, raw")
                                put("source", "SEED")
                            } else {
                                putNull("cnf_food_code")
                                put("cnf_food_name", ing.nutritionLabel)
                                put("source", "SEED_LABEL")
                            }
                            put("calories_kcal", kcal)
                        },
                    )
                }
            }
            val ingredientIds = ingredients.map { it.seedKey }.sorted()
                .mapIndexed { index, key -> key to index + 1L }.toMap()
            substitutions.sortedBy { it.seedKey }.forEachIndexed { index, sub ->
                val id = index + 1L
                db.insertOrThrow(
                    "substitution",
                    null,
                    ContentValues().apply {
                        put("id", id)
                        put("ingredient_id", ingredientIds.getValue(sub.ingredient))
                        put("original_amount", sub.amount)
                        put("original_unit", sub.unit)
                        put("two_way", if (sub.twoWay) 1 else 0)
                        put("note", sub.note)
                        put("source", "SEED")
                        put("seed_key", sub.seedKey)
                        put("hidden", 0)
                    },
                )
                sub.parts.forEach { (ingredient, amount, unit) ->
                    db.insertOrThrow(
                        "substitution_part",
                        null,
                        ContentValues().apply {
                            put("substitution_id", id)
                            put("ingredient_id", ingredientIds.getValue(ingredient))
                            put("amount", amount)
                            put("unit", unit)
                        },
                    )
                }
            }
            cuisines.forEach { name ->
                db.insertOrThrow(
                    "cuisine",
                    null,
                    ContentValues().apply {
                        put("name", name)
                        put("is_seeded", 1)
                    },
                )
            }
            cnfFoods.forEach { (code, food) ->
                db.insertOrThrow(
                    "cnf_food",
                    null,
                    ContentValues().apply {
                        put("food_code", code)
                        put("name", food.name)
                        put("protein_g", 3.5)
                        put("serving_grams", food.servingGrams)
                        put("serving_label", food.servingLabel)
                    },
                )
            }
        }
        return file
    }

    private data class CnfFoodRow(val name: String, val servingGrams: Double?, val servingLabel: String?)

    private companion object {
        /** The seed schema, shared with tools/build_seed.py. Tests run from the app module. */
        fun schemaStatements(): List<String> {
            val schema = generateSequence(File("").absoluteFile) { it.parentFile }
                .map { File(it, "tools/seed_schema.sql") }
                .first { it.isFile }
            return schema.readLines()
                .filterNot { it.trimStart().startsWith("--") }
                .joinToString("\n")
                .split(";")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        }
    }
}

/** A [SeedDatabase] for tests that never read the seed: any read fails. */
val NoSeed = SeedDatabase { error("this test has no seed") }
