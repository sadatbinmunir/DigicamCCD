package com.silverccd.camera.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface NegativeDao {
    @Query("SELECT * FROM capture_negatives ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<CaptureNegativeEntity>>

    @Query("SELECT * FROM capture_negatives WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): CaptureNegativeEntity?

    @Query("SELECT * FROM capture_negatives ORDER BY createdAtEpochMs ASC")
    suspend fun getAllOldestFirst(): List<CaptureNegativeEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CaptureNegativeEntity)

    @Query("DELETE FROM capture_negatives WHERE id = :id")
    suspend fun deleteById(id: String)
}
