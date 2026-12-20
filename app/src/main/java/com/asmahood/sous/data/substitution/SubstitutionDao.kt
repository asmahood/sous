package com.asmahood.sous.data.substitution

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.asmahood.sous.data.db.entity.SubstitutionEntity
import com.asmahood.sous.data.db.entity.SubstitutionPartEntity
import kotlinx.coroutines.flow.Flow

/** One part of a substitution, with the substitution and both ingredients' names. */
data class SubstitutionPartRow(
    @Embedded val substitution: SubstitutionEntity,
    @ColumnInfo(name = "original_name") val originalName: String,
    @ColumnInfo(name = "part_id") val partId: Long,
    @ColumnInfo(name = "part_ingredient_id") val partIngredientId: Long,
    @ColumnInfo(name = "part_name") val partName: String,
    @ColumnInfo(name = "part_amount") val partAmount: Double,
    @ColumnInfo(name = "part_unit") val partUnit: String,
)

/** Substitutions that show on :ingredientId's screen, with the table aliased `s`. */
private const val SHOWN_FOR = """
    s.ingredient_id = :ingredientId OR (s.two_way = 1 AND s.id IN (
        SELECT substitution_id FROM substitution_part GROUP BY substitution_id
        HAVING COUNT(*) = 1 AND MIN(ingredient_id) = :ingredientId
    ))
"""

/** [SHOWN_FOR] without the alias, for UPDATE. */
private const val SHOWN_FOR_BARE = """
    ingredient_id = :ingredientId OR (two_way = 1 AND id IN (
        SELECT substitution_id FROM substitution_part GROUP BY substitution_id
        HAVING COUNT(*) = 1 AND MIN(ingredient_id) = :ingredientId
    ))
"""

@Dao
interface SubstitutionDao {
    /**
     * One row per part of every substitution that shows on [ingredientId]'s screen, hidden ones
     * included: those that replace it, and two-way ones whose only part it is. One-offs never show.
     * Ordered by substitution, then part.
     */
    @Query(
        """
        SELECT s.*, oi.name AS original_name,
               p.id AS part_id, p.ingredient_id AS part_ingredient_id, pi.name AS part_name,
               p.amount AS part_amount, p.unit AS part_unit
        FROM substitution s
        JOIN ingredient oi ON oi.id = s.ingredient_id
        JOIN substitution_part p ON p.substitution_id = s.id
        JOIN ingredient pi ON pi.id = p.ingredient_id
        WHERE s.one_off = 0 AND ($SHOWN_FOR)
        ORDER BY s.id, p.id
        """,
    )
    fun observeFor(ingredientId: Long): Flow<List<SubstitutionPartRow>>

    @Query("SELECT * FROM substitution WHERE id = :id")
    suspend fun get(id: Long): SubstitutionEntity?

    @Query("SELECT * FROM substitution_part WHERE substitution_id = :substitutionId ORDER BY id")
    suspend fun getParts(substitutionId: Long): List<SubstitutionPartEntity>

    @Insert
    suspend fun insert(substitution: SubstitutionEntity): Long

    @Insert
    suspend fun insertParts(parts: List<SubstitutionPartEntity>)

    @Update
    suspend fun update(substitution: SubstitutionEntity)

    @Query("DELETE FROM substitution_part WHERE substitution_id = :substitutionId")
    suspend fun deleteParts(substitutionId: Long)

    /** Its parts cascade. Returns the rows deleted. */
    @Query("DELETE FROM substitution WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("UPDATE substitution SET hidden = :hidden WHERE id = :id")
    suspend fun setHidden(id: Long, hidden: Boolean): Int

    /**
     * Deletes the one-offs no meal's substitution choice points at, except [keep]. Their parts
     * cascade. Returns how many.
     */
    @Query(
        """
        DELETE FROM substitution WHERE one_off = 1 AND id NOT IN (:keep)
            AND id NOT IN (SELECT substitution_id FROM meal_substitution WHERE substitution_id IS NOT NULL)
        """,
    )
    suspend fun deleteUnusedOneOffs(keep: Collection<Long>): Int

    /** Un-hides the seeded substitutions that show on [ingredientId]'s screen. Returns how many. */
    @Query("UPDATE substitution SET hidden = 0 WHERE hidden = 1 AND seed_key IS NOT NULL AND ($SHOWN_FOR_BARE)")
    suspend fun restoreHidden(ingredientId: Long): Int
}
