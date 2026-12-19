package com.silverccd.camera

import com.silverccd.camera.data.export.ContactSheetTemplate
import com.silverccd.camera.data.export.LowLightStacker
import com.silverccd.camera.data.export.RecipeQrCodec
import com.silverccd.camera.domain.model.CameraModelSpec
import com.silverccd.camera.domain.model.CaptureMode
import com.silverccd.camera.domain.model.DevelopParameters
import com.silverccd.camera.domain.model.VideoQualityPreset
import com.silverccd.camera.gl.ViewfinderGlView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

class FinalizationPackTest {

    @Test
    fun lowLightStacker_alignsShiftedFramesAndReducesNoisePreservingLuminance() {
        val w = 64
        val h = 64
        val baseLuma = 70

        // Structured reference scene with bright crisp target and edges so alignment is unambiguous.
        val cleanRef = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val lum = when {
                x in 26..37 && y in 26..37 -> 210
                x in 18..22 && y in 30..44 -> 150
                x in 38..46 && y in 18..22 -> 130
                else -> baseLuma
            }
            packArgb(lum, lum, lum)
        }

        // Shift content by (dx=2, dy=-1) relative to reference so frame[y-1, x+2] == ref[y, x].
        val shiftDx = 2
        val shiftDy = -1
        fun shiftFrame(src: IntArray, dx: Int, dy: Int): IntArray {
            val out = IntArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val refX = (x - dx).coerceIn(0, w - 1)
                    val refY = (y - dy).coerceIn(0, h - 1)
                    out[y * w + x] = src[refY * w + refX]
                }
            }
            return out
        }

        val rng = Random(20120814)
        val frameCount = 4
        val noisyFrames = ArrayList<IntArray>(frameCount)

        // Generate 4 zero-mean noisy frames (frame 0 reference, frames 1..3 shifted by dx=2, dy=-1).
        for (f in 0 until frameCount) {
            val base = if (f == 0) cleanRef else shiftFrame(cleanRef, shiftDx, shiftDy)
            val noisy = IntArray(w * h) { i ->
                val c = base[i]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val noise = (rng.nextInt(-24, 25))
                packArgb(
                    (r + noise).coerceIn(0, 255),
                    (g + noise).coerceIn(0, 255),
                    (b + noise).coerceIn(0, 255)
                )
            }
            noisyFrames.add(noisy)
        }

        val stacked = LowLightStacker.stackArgbFrames(noisyFrames, w, h)
        assertEquals(w * h, stacked.size)

        // 1. Measure noise reduction in flat interior background region (avoid shifted borders).
        var singleVar = 0.0
        var stackedVar = 0.0
        var singleSum = 0.0
        var stackedSum = 0.0
        var bgCount = 0
        for (y in 10..16) {
            for (x in 10..52) {
                val s0 = luma(noisyFrames[0][y * w + x]).toDouble()
                val st = luma(stacked[y * w + x]).toDouble()
                singleSum += s0
                stackedSum += st
                singleVar += (s0 - baseLuma) * (s0 - baseLuma)
                stackedVar += (st - baseLuma) * (st - baseLuma)
                bgCount++
            }
        }
        val singleStd = sqrt(singleVar / bgCount)
        val stackedStd = sqrt(stackedVar / bgCount)
        val singleMean = singleSum / bgCount
        val stackedMean = stackedSum / bgCount

        assertTrue(
            "Expected stacked noise std ($stackedStd) < 0.7 * single std ($singleStd)",
            stackedStd < singleStd * 0.70
        )
        assertTrue(
            "Expected mean luminance preserved (single=$singleMean, stacked=$stackedMean, target=$baseLuma)",
            abs(stackedMean - baseLuma) < 3.5
        )

        // 2. Verify sharp feature alignment inside the bright square (x=26..37, y=26..37).
        var squareMean = 0.0
        var squareCount = 0
        for (y in 27..36) {
            for (x in 27..36) {
                squareMean += luma(stacked[y * w + x])
                squareCount++
            }
        }
        squareMean /= squareCount
        assertTrue("Expected bright target aligned (~210), got $squareMean", squareMean > 195.0)

        // Pixel just outside original left edge (x=25, y=31) must remain dark (~70), not blurred bright.
        val outsideLeft = luma(stacked[31 * w + 24])
        assertTrue("Expected outside-left pixel near background (~70), got $outsideLeft", outsideLeft < 105)
        // Pixel just inside original right edge (x=37, y=31) must remain bright (~210).
        val insideRight = luma(stacked[31 * w + 37])
        assertTrue("Expected inside-right pixel aligned bright (~210), got $insideRight", insideRight > 175)
    }

    @Test
    fun lowLightStacker_handlesEmptyAndSingleFrame() {
        assertEquals(0, LowLightStacker.stackArgbFrames(emptyList(), 16, 16).size)
        val single = IntArray(4 * 4) { packArgb(10, 20, 30) }
        val out = LowLightStacker.stackArgbFrames(listOf(single), 4, 4)
        assertEquals(single.toList(), out.toList())
        // Returned array must be a copy, not the same reference.
        out[0] = 0
        assertEquals(packArgb(10, 20, 30), single[0])
    }

    @Test
    fun captureModeTwilight_hasExpectedDefaultsAndQrRoundTrips() {
        assertEquals("TWILIGHT", CaptureMode.TWILIGHT.displayLabel)
        assertEquals("NIGHT", CaptureMode.TWILIGHT.osdBadge)

        val defaults = DevelopParameters.defaultsFor(CaptureMode.TWILIGHT, CameraModelSpec.DSC_W690)
        assertEquals(CaptureMode.TWILIGHT, defaults.captureMode)
        assertEquals(CameraModelSpec.DSC_W690, defaults.cameraModel)
        assertEquals(0.20f, defaults.highlightBloom, 0.0001f)
        assertEquals(0.16f, defaults.shadowCrush, 0.0001f)
        assertEquals(0.40f, defaults.flashCoolness, 0.0001f)
        assertEquals(0.24f, defaults.ccdGrain, 0.0001f)
        assertEquals(0.28f, defaults.ccdSmear, 0.0001f)
        assertEquals(0.22f, defaults.vignette, 0.0001f)
        assertEquals(0.0f, defaults.bokehRadius, 0.0001f)

        val encoded = RecipeQrCodec.encodeToPayload("Handheld Night", "SilverCCD", defaults)
        val decoded = RecipeQrCodec.decodePayload(encoded)
        assertNotNull(decoded)
        assertEquals("Handheld Night", decoded!!.name)
        assertEquals(CaptureMode.TWILIGHT, decoded.params.captureMode)
        assertEquals(defaults, decoded.params)
    }

    @Test
    fun contactSheetTemplate_containsPhotoBoothAndThermalReceipt() {
        val entries = ContactSheetTemplate.entries
        assertTrue(entries.contains(ContactSheetTemplate.PHOTO_BOOTH_4CUT))
        assertTrue(entries.contains(ContactSheetTemplate.THERMAL_RECEIPT))
        assertEquals("4-Cut Photo Strip", ContactSheetTemplate.PHOTO_BOOTH_4CUT.label)
        assertEquals("Thermal Receipt", ContactSheetTemplate.THERMAL_RECEIPT.label)
    }

    @Test
    fun videoQualityPreset_andVideoFrameGlExtras_haveConsistentDefaults() {
        assertEquals(VideoQualityPreset.VGA_480P, VideoQualityPreset.HD_720P.next())
        assertEquals(VideoQualityPreset.RETRO_240P, VideoQualityPreset.VGA_480P.next())
        assertEquals(VideoQualityPreset.HD_720P, VideoQualityPreset.RETRO_240P.next())

        assertTrue(VideoQualityPreset.RETRO_240P.width < VideoQualityPreset.VGA_480P.width)
        assertTrue(VideoQualityPreset.VGA_480P.width < VideoQualityPreset.HD_720P.width)
        assertTrue(VideoQualityPreset.RETRO_240P.height < VideoQualityPreset.VGA_480P.height)
        assertTrue(VideoQualityPreset.VGA_480P.height < VideoQualityPreset.HD_720P.height)

        val defaultExtras = ViewfinderGlView.VideoFrameGlExtras()
        assertEquals(0, defaultExtras.maskTexId)
        assertFalse(defaultExtras.hasMask)
        assertEquals(0, defaultExtras.pipTexId)
        assertFalse(defaultExtras.hasPip)

        val activeExtras = ViewfinderGlView.VideoFrameGlExtras(
            maskTexId = 7,
            hasMask = true,
            pipTexId = 11,
            hasPip = true
        )
        assertEquals(7, activeExtras.maskTexId)
        assertTrue(activeExtras.hasMask)
        assertEquals(11, activeExtras.pipTexId)
        assertTrue(activeExtras.hasPip)
    }

    private fun packArgb(r: Int, g: Int, b: Int): Int {
        return (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    }

    private fun luma(argb: Int): Int {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return (77 * r + 150 * g + 29 * b) ushr 8
    }
}
