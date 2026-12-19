package com.silverccd.camera

import com.silverccd.camera.data.export.RecipeQrCodec
import com.silverccd.camera.data.export.SweepPanoramaStitcher
import com.silverccd.camera.domain.model.CameraModelSpec
import com.silverccd.camera.domain.model.CaptureMode
import com.silverccd.camera.domain.model.DevelopParameters
import com.silverccd.camera.domain.model.PictureEffect
import com.silverccd.camera.domain.model.ProExposureSettings
import com.silverccd.camera.domain.model.SelfTimerOption
import com.silverccd.camera.domain.model.ShutterDriveMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewFeaturesTest {

    @Test
    fun newCameraBodies_computeFocalLengthsAndZoomRanges() {
        assertEquals(25, CameraModelSpec.DSC_T99.eqFocalMm(1.0f))
        assertEquals(100, CameraModelSpec.DSC_T99.eqFocalMm(4.0f))
        assertEquals(24, CameraModelSpec.DSC_HX9V.eqFocalMm(1.0f))
        assertEquals(384, CameraModelSpec.DSC_HX9V.eqFocalMm(16.0f))
    }

    @Test
    fun pictureEffects_haveUniqueShaderIndicesAndRoundTripQr() {
        val indices = PictureEffect.entries.map { it.shaderIndex }
        assertEquals(indices.size, indices.toSet().size)

        listOf(
            PictureEffect.RICH_MONOCHROME,
            PictureEffect.SOFT_HIGH_KEY,
            PictureEffect.MINIATURE,
            PictureEffect.POP_POSTER
        ).forEach { effect ->
            val params = DevelopParameters.defaultsFor(CaptureMode.PRO_MANUAL, CameraModelSpec.DSC_T99)
                .copy(pictureEffect = effect)
            val encoded = RecipeQrCodec.encodeToPayload(effect.label, "Test", params)
            val decoded = RecipeQrCodec.decodePayload(encoded)
            assertNotNull(decoded)
            assertEquals(params, decoded!!.params)
        }
    }

    @Test
    fun shootingOptions_cycleAndFormatCleanly() {
        assertEquals(SelfTimerOption.SEC_2, SelfTimerOption.OFF.next())
        assertEquals(SelfTimerOption.SEC_10, SelfTimerOption.SEC_2.next())
        assertEquals(SelfTimerOption.OFF, SelfTimerOption.SEC_10.next())

        assertEquals(ShutterDriveMode.BURST_4, ShutterDriveMode.SINGLE.next())
        assertEquals(ShutterDriveMode.EV_BRACKET, ShutterDriveMode.BURST_4.next())
        assertEquals(ShutterDriveMode.SINGLE, ShutterDriveMode.EV_BRACKET.next())

        assertEquals("1/125s", ProExposureSettings.formatShutter(8_000_000L))
        assertEquals("1/4s", ProExposureSettings.formatShutter(250_000_000L))
    }

    @Test
    fun sweepPanoramaStitcher_recoversKnownHorizontalOverlap() {
        val w = 60
        val h = 40
        val sceneW = 96
        val scene = IntArray(sceneW * h) { idx ->
            val x = idx % sceneW
            val y = idx / sceneW
            ((x * 17 + y * 31 + (x * x) % 53) % 255)
        }
        val left = IntArray(w * h)
        val right = IntArray(w * h)
        val expectedStepX = 30 // 50% overlap (stepRatio = 0.5f)
        for (y in 0 until h) {
            for (x in 0 until w) {
                left[y * w + x] = scene[y * sceneW + x]
                right[y * w + x] = scene[y * sceneW + (x + expectedStepX)]
            }
        }
        val align = SweepPanoramaStitcher.findHorizontalAlignment(left, w, h, right, w, h)
        assertTrue("Expected stepX near $expectedStepX, got ${align.stepX}", kotlin.math.abs(align.stepX - expectedStepX) <= 2)
        assertEquals(0, align.shiftY)
    }
}
