package com.silverccd.camera.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class CameraModelSpec(
    val modelTag: String,
    val shortBadge: String,
    val maxZoom: Float,
    val zoomSteps: List<Float>,
    val wideFocalMm: Float,
    val baseSaturation: Float,
    val baseContrast: Float,
    val warmthBias: Float,
    val teleSoftnessStartZoom: Float
) {
    DSC_W650(
        modelTag = "DSC-W650",
        shortBadge = "W650",
        maxZoom = 5.0f,
        zoomSteps = listOf(1.0f, 1.4f, 2.0f, 3.0f, 4.0f, 5.0f),
        wideFocalMm = 25f,
        baseSaturation = 1.05f,
        baseContrast = 1.04f,
        warmthBias = 0.04f,
        teleSoftnessStartZoom = 99.0f
    ),
    DSC_W690(
        modelTag = "DSC-W690",
        shortBadge = "W690",
        maxZoom = 10.0f,
        zoomSteps = listOf(1.0f, 1.5f, 2.0f, 3.0f, 5.0f, 6.0f, 8.0f, 10.0f),
        wideFocalMm = 25f,
        baseSaturation = 1.08f,
        baseContrast = 1.12f,
        warmthBias = 0.01f,
        teleSoftnessStartZoom = 6.0f
    ),
    DSC_T99(
        modelTag = "DSC-T99",
        shortBadge = "T99",
        maxZoom = 4.0f,
        zoomSteps = listOf(1.0f, 1.4f, 2.0f, 3.0f, 4.0f),
        wideFocalMm = 25f,
        baseSaturation = 1.12f,
        baseContrast = 1.18f,
        warmthBias = -0.04f,
        teleSoftnessStartZoom = 99.0f
    ),
    DSC_HX9V(
        modelTag = "DSC-HX9V",
        shortBadge = "HX9V",
        maxZoom = 16.0f,
        zoomSteps = listOf(1.0f, 1.5f, 2.0f, 3.0f, 5.0f, 8.0f, 12.0f, 16.0f),
        wideFocalMm = 24f,
        baseSaturation = 1.10f,
        baseContrast = 1.08f,
        warmthBias = 0.06f,
        teleSoftnessStartZoom = 8.0f
    );

    fun eqFocalMm(zoom: Float): Int = (wideFocalMm * zoom).toInt().coerceAtLeast(wideFocalMm.toInt())
}
