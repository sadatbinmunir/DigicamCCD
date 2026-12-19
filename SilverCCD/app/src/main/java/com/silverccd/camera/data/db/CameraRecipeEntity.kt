package com.silverccd.camera.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "camera_recipes")
data class CameraRecipeEntity(
    @PrimaryKey val id: String,
    val name: String,
    val author: String,
    val isBuiltIn: Boolean,
    val recipeParamsJson: String,
    val schemaVersion: Int,
    val createdAtEpochMs: Long
)
