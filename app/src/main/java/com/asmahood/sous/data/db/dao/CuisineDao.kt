package com.asmahood.sous.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.asmahood.sous.data.db.entity.CuisineEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CuisineDao {
    @Query("SELECT * FROM cuisine ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<CuisineEntity>>

    @Insert
    suspend fun insert(cuisine: CuisineEntity): Long

    @Insert
    suspend fun insertAll(cuisines: List<CuisineEntity>): List<Long>
}
