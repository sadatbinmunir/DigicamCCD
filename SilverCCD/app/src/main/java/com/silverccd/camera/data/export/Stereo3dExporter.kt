package com.silverccd.camera.data.export

import android.graphics.Bitmap
import com.silverccd.camera.ml.MaskBufferData
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

object Stereo3dExporter {

    /**
     * Shifts an ARGB pixel buffer horizontally based on a normalized [0..1] depth array
     * (1.0 = foreground subject closest to camera, 0.0 = background).
     * Pure JVM function so stereo parallax math is directly unit-testable.
     */
    fun shiftParallaxPixels(
        srcArgb: IntArray,
        depthNorm: FloatArray,
        width: Int,
        height: Int,
        parallaxOffsetPx: Float,
        cropMarginPx: Int
    ): Pair<IntArray, Pair<Int, Int>> {
        val outW = (width - cropMarginPx * 2).coerceAtLeast(1)
        val outH = height
        val dst = IntArray(outW * outH)

        for (y in 0 until outH) {
            val row = y * width
            val outRow = y * outW
            for (x in 0 until outW) {
                val sx = x + cropMarginPx
                val d = depthNorm[row + sx].coerceIn(0f, 1f)
                // Center pivot around mid-depth 0.45 so foreground pops forward and background recedes
                val shiftedX = (sx - (d - 0.45f) * parallaxOffsetPx).coerceIn(0f, (width - 1).toFloat())
                val x0 = shiftedX.toInt()
                val x1 = (x0 + 1).coerceAtMost(width - 1)
                val frac = shiftedX - x0

                val c0 = srcArgb[row + x0]
                val c1 = srcArgb[row + x1]
                val r = (((c0 shr 16) and 0xFF) * (1f - frac) + ((c1 shr 16) and 0xFF) * frac).roundToInt()
                val g = (((c0 shr 8) and 0xFF) * (1f - frac) + ((c1 shr 8) and 0xFF) * frac).roundToInt()
                val b = ((c0 and 0xFF) * (1f - frac) + (c1 and 0xFF) * frac).roundToInt()
                dst[outRow + x] = (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
            }
        }
        return dst to (outW to outH)
    }

    fun combineRedCyanAnaglyph(leftArgb: IntArray, rightArgb: IntArray): IntArray {
        val out = IntArray(leftArgb.size)
        for (i in leftArgb.indices) {
            val l = leftArgb[i]
            val r = rightArgb[i]
            val lr = (l shr 16) and 0xFF
            val lg = (l shr 8) and 0xFF
            val lb = l and 0xFF
            val rg = (r shr 8) and 0xFF
            val rb = r and 0xFF

            // Optimized half-color red/cyan anaglyph reduces retinal rivalry
            val outR = (0.7f * lr + 0.2f * lg + 0.1f * lb).roundToInt().coerceIn(0, 255)
            out[i] = (0xFF shl 24) or (outR shl 16) or (rg shl 8) or rb
        }
        return out
    }

    fun renderAnaglyph(
        source: Bitmap,
        mask: MaskBufferData?,
        maxEdge: Int = 1280
    ): Bitmap {
        val scaled = scaleDown(source, maxEdge)
        val w = scaled.width
        val h = scaled.height
        val srcPx = IntArray(w * h)
        scaled.getPixels(srcPx, 0, w, 0, 0, w, h)
        val depth = buildDepthMap(w, h, mask)
        val maxShift = (w * 0.022f).coerceIn(4f, 26f)
        val cropMargin = (maxShift * 0.65f).roundToInt().coerceAtLeast(2)

        val (left, dims) = shiftParallaxPixels(srcPx, depth, w, h, -maxShift, cropMargin)
        val (right, _) = shiftParallaxPixels(srcPx, depth, w, h, +maxShift, cropMargin)
        val anaglyph = combineRedCyanAnaglyph(left, right)

        if (scaled !== source) scaled.recycle()
        return Bitmap.createBitmap(anaglyph, dims.first, dims.second, Bitmap.Config.ARGB_8888)
    }

    fun renderWigglegramGif(
        source: Bitmap,
        mask: MaskBufferData?,
        maxEdge: Int = 560,
        delayMs: Int = 125
    ): ByteArray {
        val scaled = scaleDown(source, maxEdge)
        val w = scaled.width
        val h = scaled.height
        val srcPx = IntArray(w * h)
        scaled.getPixels(srcPx, 0, w, 0, 0, w, h)
        val depth = buildDepthMap(w, h, mask)
        val maxShift = (w * 0.026f).coerceIn(4f, 18f)
        val cropMargin = (maxShift * 0.65f).roundToInt().coerceAtLeast(2)

        val (left, dims) = shiftParallaxPixels(srcPx, depth, w, h, -maxShift, cropMargin)
        val (center, _) = shiftParallaxPixels(srcPx, depth, w, h, 0f, cropMargin)
        val (right, _) = shiftParallaxPixels(srcPx, depth, w, h, +maxShift, cropMargin)

        if (scaled !== source) scaled.recycle()
        return AnimatedGifEncoder.encodeLoopingGif(
            framesArgb = listOf(left, center, right, center),
            width = dims.first,
            height = dims.second,
            frameDelayMs = delayMs
        )
    }

    private fun buildDepthMap(width: Int, height: Int, mask: MaskBufferData?): FloatArray {
        val out = FloatArray(width * height)
        if (mask != null && mask.width > 0 && mask.height > 0) {
            val mw = mask.width
            val mh = mask.height
            val bytes = mask.bytes.duplicate()
            for (y in 0 until height) {
                // Note: stored masks are vertically flipped for OpenGL (row 0 = bottom)
                val my = (mh - 1 - ((y * mh) / height)).coerceIn(0, mh - 1)
                val outRow = y * width
                val mRow = my * mw
                for (x in 0 until width) {
                    val mx = ((x * mw) / width).coerceIn(0, mw - 1)
                    val v = (bytes.get(mRow + mx).toInt() and 0xFF) / 255f
                    out[outRow + x] = v
                }
            }
        } else {
            // Gentle portrait radial depth fallback when no ML segmentation mask exists
            val cx = width * 0.5f
            val cy = height * 0.48f
            val invR = 1f / (max(width, height) * 0.55f)
            for (y in 0 until height) {
                val dy = (y - cy) * invR
                val outRow = y * width
                for (x in 0 until width) {
                    val dx = (x - cx) * invR
                    val d = sqrt(dx * dx + dy * dy)
                    out[outRow + x] = (1f - d).coerceIn(0f, 1f)
                }
            }
        }
        return out
    }

    private fun scaleDown(src: Bitmap, maxEdge: Int): Bitmap {
        val longest = max(src.width, src.height)
        if (longest <= maxEdge) return src
        val scale = maxEdge.toFloat() / longest.toFloat()
        val nw = (src.width * scale).roundToInt().coerceAtLeast(64)
        val nh = (src.height * scale).roundToInt().coerceAtLeast(64)
        return Bitmap.createScaledBitmap(src, nw, nh, true)
    }
}
