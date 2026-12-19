package com.silverccd.camera.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class RawCaptureMetadata(
    val width: Int,
    val height: Int,
    val cfaPattern: Int, // 0=RGGB, 1=GRBG, 2=GBRG, 3=BGGR
    val blackLevel: List<Float>,
    val whiteLevel: Float,
    val wbGains: List<Float>, // R, G, B
    val colorMatrix: List<Float>, // 3x3 row-major
    val sensorOrientation: Int,
    val rotationDegrees: Int
)
