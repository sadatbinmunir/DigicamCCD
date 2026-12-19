package com.silverccd.camera.data.export

import android.graphics.Bitmap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class FrameAlignment(
    val stepX: Int,
    val shiftY: Int,
    val score: Long
)

object SweepPanoramaStitcher {

    /**
     * Finds horizontal stepX (advance from left frame's origin to right frame's origin)
     * and small vertical shiftY by minimizing SAD on downsampled grayscale tiles.
     */
    fun findHorizontalAlignment(
        leftLuma: IntArray,
        leftW: Int,
        leftH: Int,
        rightLuma: IntArray,
        rightW: Int,
        rightH: Int,
        minStepRatio: Float = 0.35f,
        maxStepRatio: Float = 0.85f
    ): FrameAlignment {
        val minStep = (leftW * minStepRatio).roundToInt().coerceIn(8, leftW - 12)
        val maxStep = (leftW * maxStepRatio).roundToInt().coerceIn(minStep + 4, leftW - 6)
        val maxDy = (min(leftH, rightH) * 0.05f).roundToInt().coerceIn(2, 16)
        val yMargin = maxDy + 4

        var bestStep = ((minStep + maxStep) / 2)
        var bestDy = 0
        var bestScore = Long.MAX_VALUE

        for (stepX in minStep..maxStep) {
            val overlapW = min(leftW - stepX, rightW)
            if (overlapW < 12) continue

            for (dy in -maxDy..maxDy) {
                var sad = 0L
                var count = 0
                val yStart = yMargin
                val yEnd = min(leftH, rightH) - yMargin
                if (yEnd <= yStart) continue

                for (y in yStart until yEnd step 2) {
                    val ly = y
                    val ry = y - dy
                    if (ry < 0 || ry >= rightH) continue
                    val lRow = ly * leftW
                    val rRow = ry * rightW
                    for (ox in 0 until overlapW step 2) {
                        val diff = abs(leftLuma[lRow + stepX + ox] - rightLuma[rRow + ox])
                        sad += diff
                        count++
                    }
                }
                if (count > 0) {
                    val normSad = (sad * 1000L) / count
                    if (normSad < bestScore) {
                        bestScore = normSad
                        bestStep = stepX
                        bestDy = dy
                    }
                }
            }
        }
        return FrameAlignment(stepX = bestStep, shiftY = bestDy, score = bestScore)
    }

    fun stitchHorizontal(frames: List<Bitmap>): Bitmap? {
        if (frames.isEmpty()) return null
        if (frames.size == 1) return frames.first().copy(Bitmap.Config.ARGB_8888, false)

        val baseH = frames.minOf { it.height }
        val normalized = frames.map { bmp ->
            if (bmp.height == baseH) bmp
            else {
                val nw = (bmp.width * (baseH.toFloat() / bmp.height.toFloat())).roundToInt().coerceAtLeast(64)
                Bitmap.createScaledBitmap(bmp, nw, baseH, true)
            }
        }

        val dsScale = 8
        val dsLumas = normalized.map { bmp ->
            val dw = (bmp.width / dsScale).coerceAtLeast(32)
            val dh = (bmp.height / dsScale).coerceAtLeast(24)
            val small = Bitmap.createScaledBitmap(bmp, dw, dh, true)
            val px = IntArray(dw * dh)
            small.getPixels(px, 0, dw, 0, 0, dw, dh)
            small.recycle()
            Triple(
                IntArray(px.size) { i ->
                    val c = px[i]
                    ((c shr 16) and 0xFF) * 3 / 10 + ((c shr 8) and 0xFF) * 6 / 10 + (c and 0xFF) / 10
                },
                dw,
                dh
            )
        }

        val xOffsets = IntArray(normalized.size)
        val yOffsets = IntArray(normalized.size)
        for (i in 1 until normalized.size) {
            val (lLum, lw, lh) = dsLumas[i - 1]
            val (rLum, rw, rh) = dsLumas[i]
            val align = findHorizontalAlignment(lLum, lw, lh, rLum, rw, rh)
            xOffsets[i] = xOffsets[i - 1] + align.stepX * dsScale
            yOffsets[i] = yOffsets[i - 1] + align.shiftY * dsScale
        }

        val minY = yOffsets.minOrNull() ?: 0
        val maxY = yOffsets.maxOrNull() ?: 0
        val totalW = xOffsets.last() + normalized.last().width
        val validTop = maxY - minY
        val validH = (baseH - validTop).coerceAtLeast(baseH / 2)

        val outPixels = IntArray(totalW * validH)
        val featherAcc = FloatArray(totalW)

        normalized.forEachIndexed { idx, bmp ->
            val fw = bmp.width
            val fh = bmp.height
            val px = IntArray(fw * fh)
            bmp.getPixels(px, 0, fw, 0, 0, fw, fh)

            val ox = xOffsets[idx]
            val oy = yOffsets[idx] - minY
            val overlapLeft = if (idx == 0) 0 else (xOffsets[idx - 1] + normalized[idx - 1].width - ox).coerceAtLeast(0)
            val overlapRight = if (idx == normalized.lastIndex) 0 else (ox + fw - xOffsets[idx + 1]).coerceAtLeast(0)

            for (y in 0 until validH) {
                val srcY = (y + validTop - oy).coerceIn(0, fh - 1)
                val outRow = y * totalW
                val srcRow = srcY * fw
                for (x in 0 until fw) {
                    val dstX = ox + x
                    if (dstX !in 0 until totalW) continue

                    val wLeft = if (overlapLeft > 8 && x < overlapLeft) {
                        val t = x.toFloat() / overlapLeft.toFloat()
                        0.5f - 0.5f * cos(t * PI).toFloat()
                    } else 1f
                    val wRight = if (overlapRight > 8 && x >= fw - overlapRight) {
                        val t = (fw - 1 - x).toFloat() / overlapRight.toFloat()
                        0.5f - 0.5f * cos(t * PI).toFloat()
                    } else 1f
                    val w = min(wLeft, wRight).coerceIn(0.01f, 1f)

                    val prevW = if (y == 0) featherAcc[dstX] else 0f
                    val c = px[srcRow + x]
                    val nr = (c shr 16) and 0xFF
                    val ng = (c shr 8) and 0xFF
                    val nb = c and 0xFF

                    val cur = outPixels[outRow + dstX]
                    if (cur == 0 && idx == 0) {
                        outPixels[outRow + dstX] = c
                    } else {
                        val cr = (cur shr 16) and 0xFF
                        val cg = (cur shr 8) and 0xFF
                        val cb = cur and 0xFF
                        val mixFactor = if (idx == 0) 1f else w
                        val rr = (cr * (1f - mixFactor) + nr * mixFactor).roundToInt().coerceIn(0, 255)
                        val rg = (cg * (1f - mixFactor) + ng * mixFactor).roundToInt().coerceIn(0, 255)
                        val rb = (cb * (1f - mixFactor) + nb * mixFactor).roundToInt().coerceIn(0, 255)
                        outPixels[outRow + dstX] = (0xFF shl 24) or (rr shl 16) or (rg shl 8) or rb
                    }
                    if (y == 0) featherAcc[dstX] = prevW + w
                }
            }
        }

        normalized.forEachIndexed { idx, bmp ->
            if (bmp !== frames[idx]) bmp.recycle()
        }

        return Bitmap.createBitmap(outPixels, totalW, validH, Bitmap.Config.ARGB_8888)
    }
}
