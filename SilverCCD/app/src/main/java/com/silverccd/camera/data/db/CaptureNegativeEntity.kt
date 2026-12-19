package com.silverccd.camera.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "capture_negatives")
data class CaptureNegativeEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val mediaStoreUri: String,
    val negativePath: String,
    val negativeFormat: String,
    val rawMetadataJson: String?,
    val depthMaskPath: String?,
    val pipFramePath: String?,
    val thumbnailPath: String,
    val cameraModel: String,
    val captureMode: String,
    val developParamsJson: String,
    val width: Int,
    val height: Int,
    val iso: Int,
    val shutterSpeedNs: Long,
    val focalLengthMm: Float,
    val isImported: Boolean,
    val createdAtEpochMs: Long
)
