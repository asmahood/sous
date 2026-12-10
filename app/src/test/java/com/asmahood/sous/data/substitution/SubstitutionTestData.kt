package com.asmahood.sous.data.substitution

import com.asmahood.sous.data.db.SousDatabase
import com.asmahood.sous.data.db.category
import com.asmahood.sous.data.db.entity.SubstitutionEntity
import com.asmahood.sous.data.db.entity.SubstitutionPartEntity
import com.asmahood.sous.data.db.ingredient
import com.asmahood.sous.engine.model.SubstitutionSource

/** Ingredient ids for the substitution tests. */
class SubstitutionFixture(private val db: SousDatabase) {
    private var categoryId: Long? = null

    suspend fun ingredient(name: String): Long {
        val category = categoryId ?: db.categoryDao().insertAll(listOf(category())).single().also { categoryId = it }
        return db.ingredientDao().insert(ingredient(category, name))
    }

    /** Inserts a seeded substitution of 1 cup [original] by 1 cup of each of [parts]. */
    suspend fun seeded(
        seedKey: String,
        original: Long,
        vararg parts: Long,
        twoWay: Boolean = false,
        hidden: Boolean = false,
    ): Long {
        val dao = db.substitutionDao()
        val id = dao.insert(
            SubstitutionEntity(
                ingredientId = original,
                originalAmount = 1.0,
                originalUnit = "cup",
                twoWay = twoWay,
                note = null,
                source = SubstitutionSource.SEED,
                seedKey = seedKey,
                hidden = hidden,
            ),
        )
        dao.insertParts(parts.map { SubstitutionPartEntity(substitutionId = id, ingredientId = it, amount = 1.0, unit = "cup") })
        return id
    }
}

fun amount(ingredientId: Long, amount: Double = 1.0, unit: String = "cup") = SubstitutionAmount(ingredientId, amount, unit)
