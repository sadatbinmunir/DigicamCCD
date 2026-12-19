package com.silverccd.camera.gl

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

enum class LutProfile {
    W650_DAYLIGHT,
    W690_DAYLIGHT,
    T99_ZEISS,
    HX9V_GOLDEN,
    FLASH_SPLIT,
    TOY_CAMERA
}

class Lut3dLoader {
    private val lutTextures = mutableMapOf<LutProfile, Int>()

    fun getOrCreate(profile: LutProfile): Int {
        return lutTextures.getOrPut(profile) { generate3dLutTexture(profile) }
    }

    fun release() {
        if (lutTextures.isNotEmpty()) {
            GLES30.glDeleteTextures(lutTextures.size, lutTextures.values.toIntArray(), 0)
            lutTextures.clear()
        }
    }

    private fun generate3dLutTexture(profile: LutProfile): Int {
        val size = 32
        val buf = ByteBuffer.allocateDirect(size * size * size * 4).order(ByteOrder.nativeOrder())

        for (bIdx in 0 until size) {
            val b = bIdx / (size - 1f)
            for (gIdx in 0 until size) {
                val g = gIdx / (size - 1f)
                for (rIdx in 0 until size) {
                    val r = rIdx / (size - 1f)
                    val (or, og, ob) = transformColor(r, g, b, profile)
                    buf.put((or.coerceIn(0f, 1f) * 255f).toInt().toByte())
                    buf.put((og.coerceIn(0f, 1f) * 255f).toInt().toByte())
                    buf.put((ob.coerceIn(0f, 1f) * 255f).toInt().toByte())
                    buf.put(255.toByte())
                }
            }
        }
        buf.position(0)

        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val texId = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, texId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_3D, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexImage3D(
            GLES30.GL_TEXTURE_3D, 0, GLES30.GL_RGBA8,
            size, size, size, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, 0)
        return texId
    }

    private fun sCurve(x: Float, strength: Float): Float {
        val c = x.coerceIn(0f, 1f)
        val smooth = c * c * (3f - 2f * c)
        return c + (smooth - c) * strength
    }

    private fun transformColor(r: Float, g: Float, b: Float, profile: LutProfile): Triple<Float, Float, Float> {
        var nr = r
        var ng = g
        var nb = b

        when (profile) {
            LutProfile.W650_DAYLIGHT -> {
                // Cyan-leaning cobalt skies, golden-peach skin, firm S-curve
                nr = sCurve(nr, 0.34f)
                ng = sCurve(ng, 0.30f)
                nb = sCurve(nb, 0.36f)
                val blueDom = (nb - nr).coerceAtLeast(0f)
                ng += blueDom * 0.08f
                nb += blueDom * 0.06f
                val skinDom = (nr - nb).coerceAtLeast(0f) * (1f - (nr - ng).coerceAtLeast(0f))
                nr += skinDom * 0.06f
                ng += skinDom * 0.02f
            }
            LutProfile.W690_DAYLIGHT -> {
                // Punchier contrast, crisp sky blues, slightly cleaner neutral skin
                nr = sCurve(nr, 0.48f)
                ng = sCurve(ng, 0.45f)
                nb = sCurve(nb, 0.50f)
                val blueDom = (nb - nr).coerceAtLeast(0f)
                ng += blueDom * 0.11f
                nb += blueDom * 0.09f
            }
            LutProfile.T99_ZEISS -> {
                // 2010 DSC-T99 Carl Zeiss Vario-Tessar: crisp cool contrast & deep obsidian blacks
                nr = sCurve(nr.pow(1.03f), 0.56f)
                ng = sCurve(ng.pow(1.01f), 0.54f)
                nb = sCurve(nb.pow(0.96f), 0.58f)
                val luma = 0.299f * nr + 0.587f * ng + 0.114f * nb
                nb += (1f - luma) * 0.035f
                nr -= (1f - luma) * 0.015f
            }
            LutProfile.HX9V_GOLDEN -> {
                // 2011 DSC-HX9V travel-zoom: golden-hour warmth with rich cobalt skies
                nr = sCurve(nr.pow(0.97f), 0.44f)
                ng = sCurve(ng.pow(0.99f), 0.42f)
                nb = sCurve(nb, 0.46f)
                val warmDom = (nr - nb).coerceAtLeast(0f)
                nr += warmDom * 0.07f
                ng += warmDom * 0.035f
                val blueDom = (nb - nr).coerceAtLeast(0f)
                nb += blueDom * 0.08f
            }
            LutProfile.FLASH_SPLIT -> {
                // Snappy midtone pop + clean dark shadow rolloff
                nr = sCurve(nr.pow(0.95f), 0.42f)
                ng = sCurve(ng.pow(0.96f), 0.40f)
                nb = sCurve(nb.pow(0.93f), 0.44f)
            }
            LutProfile.TOY_CAMERA -> {
                // Warm highlights + teal/cyan shadow split
                val luma = 0.299f * nr + 0.587f * ng + 0.114f * nb
                nr = sCurve(nr, 0.55f) + luma * 0.06f
                ng = sCurve(ng, 0.42f) + (1f - luma) * 0.04f
                nb = sCurve(nb, 0.35f) + (1f - luma) * 0.09f - luma * 0.06f
            }
        }
        return Triple(nr.coerceIn(0f, 1f), ng.coerceIn(0f, 1f), nb.coerceIn(0f, 1f))
    }
}
