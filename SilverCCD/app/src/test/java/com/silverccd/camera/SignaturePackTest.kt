package com.silverccd.camera

import com.silverccd.camera.data.export.AnimatedGifEncoder
import com.silverccd.camera.data.export.ContactSheetTemplate
import com.silverccd.camera.data.export.RecipeQrCodec
import com.silverccd.camera.data.export.Stereo3dExporter
import com.silverccd.camera.domain.model.CameraModelSpec
import com.silverccd.camera.domain.model.CaptureMode
import com.silverccd.camera.domain.model.DevelopParameters
import com.silverccd.camera.domain.model.VideoQualityPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignaturePackTest {

    @Test
    fun ccdSmear_defaultsAndRoundTripsQrRecipe() {
        val daylight = DevelopParameters.defaultsFor(CaptureMode.DAYLIGHT, CameraModelSpec.DSC_W690)
        val flash = DevelopParameters.defaultsFor(CaptureMode.FLASH, CameraModelSpec.DSC_W690)
        assertTrue(flash.ccdSmear > daylight.ccdSmear)

        val custom = flash.copy(ccdSmear = 0.62f)
        val encoded = RecipeQrCodec.encodeToPayload("Smear Night", "User", custom)
        val decoded = RecipeQrCodec.decodePayload(encoded)
        assertNotNull(decoded)
        assertEquals(0.62f, decoded!!.params.ccdSmear, 0.0001f)
    }

    @Test
    fun animatedGifEncoder_writesValidLoopingGif89a() {
        val w = 16
        val h = 12
        val f1 = IntArray(w * h) { 0xFFFF2222.toInt() }
        val f2 = IntArray(w * h) { 0xFF2288FF.toInt() }
        val gif = AnimatedGifEncoder.encodeLoopingGif(listOf(f1, f2), w, h, frameDelayMs = 120)

        assertTrue(gif.size > 800)
        assertEquals("GIF89a", String(gif, 0, 6, Charsets.US_ASCII))
        assertEquals(w, (gif[6].toInt() and 0xFF) or ((gif[7].toInt() and 0xFF) shl 8))
        assertEquals(h, (gif[8].toInt() and 0xFF) or ((gif[9].toInt() and 0xFF) shl 8))
        assertTrue(String(gif, Charsets.ISO_8859_1).contains("NETSCAPE2.0"))
        assertEquals(0x3B, gif.last().toInt() and 0xFF)
    }

    @Test
    fun stereo3dExporter_shiftsForegroundAndCombinesAnaglyph() {
        val w = 40
        val h = 20
        val src = IntArray(w * h) { idx ->
            val x = idx % w
            if (x == 20) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }
        val depth = FloatArray(w * h) { 1.0f } // uniform foreground
        val (left, dims) = Stereo3dExporter.shiftParallaxPixels(src, depth, w, h, -6f, cropMarginPx = 4)
        val (right, _) = Stereo3dExporter.shiftParallaxPixels(src, depth, w, h, +6f, cropMarginPx = 4)

        assertEquals(32 to 20, dims)
        val leftBrightX = (0 until dims.first).maxByOrNull { x -> left[10 * dims.first + x] and 0xFF }!!
        val rightBrightX = (0 until dims.first).maxByOrNull { x -> right[10 * dims.first + x] and 0xFF }!!
        assertTrue("Expected left ($leftBrightX) != right ($rightBrightX)", leftBrightX != rightBrightX)

        val ana = Stereo3dExporter.combineRedCyanAnaglyph(
            intArrayOf(0xFFFF0000.toInt()),
            intArrayOf(0xFF0080FF.toInt())
        )
        val r = (ana[0] shr 16) and 0xFF
        val g = (ana[0] shr 8) and 0xFF
        val b = ana[0] and 0xFF
        assertTrue(r > 160)
        assertEquals(0x80, g)
        assertEquals(0xFF, b)
    }

    @Test
    fun videoQualityPresets_cycleAndScaleProperly() {
        assertEquals(VideoQualityPreset.VGA_480P, VideoQualityPreset.HD_720P.next())
        assertEquals(VideoQualityPreset.RETRO_240P, VideoQualityPreset.VGA_480P.next())
        assertEquals(VideoQualityPreset.HD_720P, VideoQualityPreset.RETRO_240P.next())

        assertTrue(VideoQualityPreset.HD_720P.bitrate > VideoQualityPreset.VGA_480P.bitrate)
        assertTrue(VideoQualityPreset.VGA_480P.bitrate > VideoQualityPreset.RETRO_240P.bitrate)
        assertTrue(VideoQualityPreset.RETRO_240P.micCrunch > VideoQualityPreset.HD_720P.micCrunch)
        assertTrue(ContactSheetTemplate.entries.contains(ContactSheetTemplate.CYBER_SHOT_BACK_FRAME))
    }
}
