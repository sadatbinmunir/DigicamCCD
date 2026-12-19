package com.silverccd.camera.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class DateStampMode(val label: String) {
    OFF("OFF"),
    DATE("DATE"),
    DATE_TIME("DATE & TIME")
}

@Serializable
data class DevelopParameters(
    val cameraModel: CameraModelSpec = CameraModelSpec.DSC_W690,
    val captureMode: CaptureMode = CaptureMode.DAYLIGHT,
    val pictureEffect: PictureEffect = PictureEffect.STANDARD,
    val lensAccessory: LensAccessory = LensAccessory.NONE,
    val imageSize: ImageSizePreset = ImageSizePreset.M16_4_3,
    val zoomRatio: Float = 1.0f,
    val highlightBloom: Float = 0.18f,
    val shadowCrush: Float = 0.24f,
    val flashCoolness: Float = 0.55f,
    val ccdGrain: Float = 0.22f,
    val ccdSmear: Float = 0.0f,
    val vignette: Float = 0.20f,
    val bokehRadius: Float = 16.0f,
    val dateStampMode: DateStampMode = DateStampMode.DATE,
    val dateStampYear: Int = 2012,
    val pipEnabled: Boolean = false
) {
    companion object {
        fun defaultsFor(mode: CaptureMode, model: CameraModelSpec): DevelopParameters {
            return when (mode) {
                CaptureMode.DAYLIGHT -> DevelopParameters(
                    cameraModel = model,
                    captureMode = mode,
                    highlightBloom = 0.18f,
                    shadowCrush = 0.24f,
                    flashCoolness = 0.35f,
                    ccdGrain = 0.18f,
                    ccdSmear = 0.06f,
                    vignette = 0.22f,
                    bokehRadius = 0.0f
                )
                CaptureMode.FLASH -> DevelopParameters(
                    cameraModel = model,
                    captureMode = mode,
                    highlightBloom = 0.14f,
                    shadowCrush = 0.34f,
                    flashCoolness = 0.68f,
                    ccdGrain = 0.36f,
                    ccdSmear = 0.30f,
                    vignette = 0.32f,
                    bokehRadius = 0.0f
                )
                CaptureMode.CYBERFUSION -> DevelopParameters(
                    cameraModel = model,
                    captureMode = mode,
                    highlightBloom = 0.22f,
                    shadowCrush = 0.22f,
                    flashCoolness = 0.45f,
                    ccdGrain = 0.22f,
                    ccdSmear = 0.12f,
                    vignette = 0.20f,
                    bokehRadius = 18.0f
                )
                CaptureMode.TWILIGHT -> DevelopParameters(
                    cameraModel = model,
                    captureMode = mode,
                    highlightBloom = 0.20f,
                    shadowCrush = 0.16f,
                    flashCoolness = 0.40f,
                    ccdGrain = 0.24f,
                    ccdSmear = 0.28f,
                    vignette = 0.22f,
                    bokehRadius = 0.0f
                )
                CaptureMode.PRO_MANUAL -> DevelopParameters(
                    cameraModel = model,
                    captureMode = mode,
                    highlightBloom = 0.16f,
                    shadowCrush = 0.24f,
                    flashCoolness = 0.40f,
                    ccdGrain = 0.20f,
                    ccdSmear = 0.14f,
                    vignette = 0.22f,
                    bokehRadius = 0.0f
                )
                CaptureMode.SWEEP_PANO -> DevelopParameters(
                    cameraModel = model,
                    captureMode = mode,
                    highlightBloom = 0.14f,
                    shadowCrush = 0.20f,
                    flashCoolness = 0.35f,
                    ccdGrain = 0.16f,
                    ccdSmear = 0.0f,
                    vignette = 0.12f,
                    bokehRadius = 0.0f
                )
                CaptureMode.VIDEO_720P -> DevelopParameters(
                    cameraModel = model,
                    captureMode = mode,
                    highlightBloom = 0.16f,
                    shadowCrush = 0.22f,
                    flashCoolness = 0.40f,
                    ccdGrain = 0.26f,
                    ccdSmear = 0.20f,
                    vignette = 0.22f,
                    bokehRadius = 0.0f
                )
            }
        }
    }
}
