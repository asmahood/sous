package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Transaction
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.asmahood.sous.data.db.entity.IngredientAliasEntity
import com.asmahood.sous.data.db.entity.IngredientEntity
import com.asmahood.sous.data.db.entity.IngredientFtsEntity
import kotlinx.coroutines.flow.Flow

/**
 * The `ingredient_fts` search index: one row per ingredient, rowid = ingredient
 * id, `name` = the ingredient's name, `aliases` = its aliases joined with ", ".
 *
 * Nothing updates the index automatically. Whoever writes ingredients or
 * aliases calls [rebuild] for the changed ids in the same transaction.
 */
@Dao
abstract class IngredientSearchDao {

    /**
     * Rewrites the search rows of [ingredientIds] from the current ingredient
     * and alias rows. Ids whose ingredient no longer exists lose their row, so
     * this also handles deletes.
     */
    @Transaction
    open suspend fun rebuild(ingredientIds: Collection<Long>) {
        ingredientIds.distinct().chunked(MAX_IDS_PER_STATEMENT).forEach { ids ->
            deleteRows(ids)
            insertRows(ids)
        }
    }

    /** Rewrites every search row, e.g. after a seed merge or to repair the index. */
    @Transaction
    open suspend fun rebuildAll() {
        deleteAllRows()
        insertAllRows()
    }

    /**
     * Ingredients matching every expression in [matchExpressions] (FTS4 MATCH
     * syntax, one per typed word), in no particular order. Re-emits when
     * ingredients or the index change.
     */
    fun observeMatches(matchExpressions: List<String>): Flow<List<IngredientEntity>> {
        require(matchExpressions.isNotEmpty()) { "need at least one match expression" }
        val sql = matchExpressions.joinToString(
            separator = " AND ",
            prefix = "SELECT * FROM ingredient WHERE ",
        ) { "id IN (SELECT rowid FROM ingredient_fts WHERE ingredient_fts MATCH ?)" }
        return observeRaw(SimpleSQLiteQuery(sql, matchExpressions.toTypedArray()))
    }

    @Query("SELECT rowid, name, aliases FROM ingredient_fts WHERE rowid = :ingredientId")
    abstract suspend fun row(ingredientId: Long): IngredientFtsEntity?

    @Query("DELETE FROM ingredient_fts WHERE rowid IN (:ids)")
    protected abstract suspend fun deleteRows(ids: List<Long>)

    @Query("DELETE FROM ingredient_fts")
    protected abstract suspend fun deleteAllRows()

    @Query(
        """
        INSERT INTO ingredient_fts (rowid, name, aliases)
        SELECT i.id, i.name, IFNULL((SELECT group_concat(a.alias, ', ') FROM ingredient_alias a WHERE a.ingredient_id = i.id), '')
        FROM ingredient i WHERE i.id IN (:ids)
        """,
    )
    protected abstract suspend fun insertRows(ids: List<Long>)

    @Query(
        """
        INSERT INTO ingredient_fts (rowid, name, aliases)
        SELECT i.id, i.name, IFNULL((SELECT group_concat(a.alias, ', ') FROM ingredient_alias a WHERE a.ingredient_id = i.id), '')
        FROM ingredient i
        """,
    )
    protected abstract suspend fun insertAllRows()

    @RawQuery(observedEntities = [IngredientEntity::class, IngredientAliasEntity::class, IngredientFtsEntity::class])
    protected abstract fun observeRaw(query: SupportSQLiteQuery): Flow<List<IngredientEntity>>

    private companion object {
        /** Stays under SQLite's 999 bound-variable limit on older Android versions. */
        const val MAX_IDS_PER_STATEMENT = 500
    }
}
