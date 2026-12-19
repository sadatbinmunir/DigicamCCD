package com.silverccd.camera.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface RecipeDao {
    @Query("SELECT * FROM camera_recipes ORDER BY isBuiltIn DESC, createdAtEpochMs DESC")
    fun observeAll(): Flow<List<CameraRecipeEntity>>

    @Query("SELECT COUNT(*) FROM camera_recipes")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CameraRecipeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<CameraRecipeEntity>)

    @Query("DELETE FROM camera_recipes WHERE id = :id AND isBuiltIn = 0")
    suspend fun deleteCustomById(id: String)
}
