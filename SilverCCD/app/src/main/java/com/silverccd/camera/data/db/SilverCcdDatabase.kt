package com.silverccd.camera.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [CaptureNegativeEntity::class, CameraRecipeEntity::class],
    version = 1,
    exportSchema = true
)
abstract class SilverCcdDatabase : RoomDatabase() {
    abstract fun negativeDao(): NegativeDao
    abstract fun recipeDao(): RecipeDao
}
