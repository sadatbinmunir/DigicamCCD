package com.silverccd.camera.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class ImageSizePreset(
    val label: String,
    val exportWidth: Int,
    val exportHeight: Int,
    val aspectRatio: Float,
    val is16By9: Boolean
) {
    M16_4_3("16M", 4608, 3456, 4f / 3f, false),
    M10_4_3("10M", 3648, 2736, 4f / 3f, false),
    M5_4_3("5M", 2592, 1944, 4f / 3f, false),
    VGA_4_3("VGA", 640, 480, 4f / 3f, false),
    M12_16_9("12M 16:9", 4608, 2592, 16f / 9f, true)
}
