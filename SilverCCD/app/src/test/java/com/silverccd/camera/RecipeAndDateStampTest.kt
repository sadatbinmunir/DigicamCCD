package com.silverccd.camera

import com.silverccd.camera.data.export.RecipeQrCodec
import com.silverccd.camera.domain.model.CameraModelSpec
import com.silverccd.camera.domain.model.CaptureMode
import com.silverccd.camera.domain.model.DateStampMode
import com.silverccd.camera.domain.model.DevelopParameters
import com.silverccd.camera.domain.model.LensAccessory
import com.silverccd.camera.domain.model.PictureEffect
import com.silverccd.camera.gl.DateStampAtlasGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class RecipeAndDateStampTest {
    @Test
    fun qrRecipePayload_roundTripsExactParameters() {
        val params = DevelopParameters(
            cameraModel = CameraModelSpec.DSC_W690,
            captureMode = CaptureMode.CYBERFUSION,
            pictureEffect = PictureEffect.TOY_CAMERA,
            lensAccessory = LensAccessory.STARBURST_4PT,
            zoomRatio = 3.0f,
            highlightBloom = 0.28f,
            bokehRadius = 21.5f,
            dateStampMode = DateStampMode.DATE_TIME,
            dateStampYear = 2012
        )
        val encoded = RecipeQrCodec.encodeToPayload("Neon 2012", "User", params)
        val decoded = RecipeQrCodec.decodePayload(encoded)
        assertNotNull(decoded)
        assertEquals("Neon 2012", decoded!!.name)
        assertEquals(params, decoded.params)
    }

    @Test
    fun cameraModelSpecs_compute35mmEquivFocal() {
        assertEquals(25, CameraModelSpec.DSC_W650.eqFocalMm(1.0f))
        assertEquals(125, CameraModelSpec.DSC_W650.eqFocalMm(5.0f))
        assertEquals(250, CameraModelSpec.DSC_W690.eqFocalMm(10.0f))
    }

    @Test
    fun dateStampEncoder_formatsDateAndDateTimeLengths() {
        val fixedEpoch = 1344979500000L // 2012-08-14
        val (_, offLen) = DateStampAtlasGenerator.encodeTimestamp(DateStampMode.OFF, 2012, fixedEpoch)
        val (_, dateLen) = DateStampAtlasGenerator.encodeTimestamp(DateStampMode.DATE, 2012, fixedEpoch)
        val (_, dtLen) = DateStampAtlasGenerator.encodeTimestamp(DateStampMode.DATE_TIME, 2012, fixedEpoch)

        assertEquals(0, offLen)
        assertEquals(9, dateLen)
        assertEquals(16, dtLen)
    }
}
