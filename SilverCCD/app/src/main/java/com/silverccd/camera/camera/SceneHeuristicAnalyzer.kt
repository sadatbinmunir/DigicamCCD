package com.silverccd.camera.camera

import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import com.silverccd.camera.domain.model.SceneDetectionType

class SceneHeuristicAnalyzer {

    fun inferScene(result: TotalCaptureResult, hasForegroundPerson: Boolean): SceneDetectionType {
        val faces = result.get(CaptureResult.STATISTICS_FACES)
        val iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: 100
        val expNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 10_000_000L
        val focusDist = result.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: 0f

        return when {
            (faces != null && faces.isNotEmpty()) || hasForegroundPerson -> SceneDetectionType.PORTRAIT
            focusDist > 5.0f -> SceneDetectionType.MACRO
            iso >= 640 || expNs >= 33_000_000L -> SceneDetectionType.NIGHT
            iso <= 125 && expNs <= 2_500_000L -> SceneDetectionType.LANDSCAPE
            else -> SceneDetectionType.AUTO
        }
    }
}
