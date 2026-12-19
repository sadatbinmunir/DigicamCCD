package com.silverccd.camera.camera

import android.opengl.Matrix
import android.view.Surface

object OrientationHelper {

    fun snapToRightAngle(degrees: Int): Int {
        val norm = ((degrees % 360) + 360) % 360
        return when {
            norm < 45 || norm >= 315 -> 0
            norm in 45 until 135 -> 90
            norm in 135 until 225 -> 180
            else -> 270
        }
    }

    fun displayRotationToDegrees(surfaceRotation: Int): Int = when (surfaceRotation) {
        Surface.ROTATION_0 -> 0
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }

    fun computeCaptureRotationDegrees(
        sensorOrientation: Int,
        deviceOrientationDegrees: Int,
        isFrontFacing: Boolean
    ): Int {
        val snapped = snapToRightAngle(deviceOrientationDegrees)
        return if (isFrontFacing) {
            (sensorOrientation + snapped) % 360
        } else {
            (sensorOrientation - snapped + 360) % 360
        }
    }

    /**
     * Builds an OpenGL texture matrix that maps top-down sensor/buffer images
     * into upright OpenGL FBO coordinates (where v=1 is top, v=0 is bottom).
     */
    fun buildUprightBufferTexMatrix(
        rotationDegrees: Int,
        mirrorHorizontal: Boolean = false,
        flipVerticalForTopDownBuffer: Boolean = true
    ): FloatArray {
        val m = FloatArray(16)
        Matrix.setIdentityM(m, 0)
        Matrix.translateM(m, 0, 0.5f, 0.5f, 0f)
        if (rotationDegrees != 0) {
            Matrix.rotateM(m, 0, rotationDegrees.toFloat(), 0f, 0f, 1f)
        }
        val sx = if (mirrorHorizontal) -1f else 1f
        val sy = if (flipVerticalForTopDownBuffer) -1f else 1f
        Matrix.scaleM(m, 0, sx, sy, 1f)
        Matrix.translateM(m, 0, -0.5f, -0.5f, 0f)
        return m
    }

    /**
     * Builds an MVP matrix to center-crop/fit a camera stream aspect ratio
     * inside a target viewport/FBO without stretching.
     */
    fun buildAspectCropMvpMatrix(
        sourceAspect: Float,
        targetAspect: Float
    ): FloatArray {
        val m = FloatArray(16)
        Matrix.setIdentityM(m, 0)
        if (sourceAspect <= 0f || targetAspect <= 0f) return m
        if (sourceAspect > targetAspect) {
            Matrix.scaleM(m, 0, sourceAspect / targetAspect, 1f, 1f)
        } else {
            Matrix.scaleM(m, 0, 1f, targetAspect / sourceAspect, 1f)
        }
        return m
    }
}
