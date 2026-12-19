package com.silverccd.camera

import com.silverccd.camera.camera.OrientationHelper
import org.junit.Assert.assertEquals
import org.junit.Test

class OrientationHelperTest {
    @Test
    fun snapToRightAngle_snapsBoundariesCorrectly() {
        assertEquals(0, OrientationHelper.snapToRightAngle(10))
        assertEquals(0, OrientationHelper.snapToRightAngle(350))
        assertEquals(90, OrientationHelper.snapToRightAngle(85))
        assertEquals(180, OrientationHelper.snapToRightAngle(190))
        assertEquals(270, OrientationHelper.snapToRightAngle(265))
    }

    @Test
    fun computeCaptureRotation_handlesBackAndFrontSensors() {
        assertEquals(90, OrientationHelper.computeCaptureRotationDegrees(90, 0, isFrontFacing = false))
        assertEquals(0, OrientationHelper.computeCaptureRotationDegrees(90, 90, isFrontFacing = false))
        assertEquals(270, OrientationHelper.computeCaptureRotationDegrees(270, 0, isFrontFacing = true))
        assertEquals(0, OrientationHelper.computeCaptureRotationDegrees(270, 90, isFrontFacing = true))
    }
}
