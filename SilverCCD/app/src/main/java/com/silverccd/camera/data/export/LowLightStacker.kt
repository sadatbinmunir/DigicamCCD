package com.silverccd.camera.data.export

import android.graphics.Bitmap

object LowLightStacker {

    private const val MAX_SHIFT = 6

    /**
     * Pure-JVM low-light frame stacker.
     * Aligns each frame against frame 0 within a small ±6px grid using fast
     * center-tile Sum of Absolute Differences (SAD) on luma, then averages RGB
     * linearly with rounding to preserve deep shadows and natural sensor grain
     * without HDR tone-mapping.
     */
    fun stackArgbFrames(frames: List<IntArray>, width: Int, height: Int): IntArray {
        if (frames.isEmpty()) return IntArray(0)
        require(width > 0 && height > 0) { "Frame dimensions must be positive: ${width}x$height" }
        val pixelCount = width * height
        require(frames.all { it.size >= pixelCount }) {
            "All frames must contain at least $pixelCount pixels"
        }

        val ref = frames[0]
        if (frames.size == 1) return ref.copyOf(pixelCount)

        val maxShiftX = minOf(MAX_SHIFT, maxOf(0, (width - 8) / 2))
        val maxShiftY = minOf(MAX_SHIFT, maxOf(0, (height - 8) / 2))

        val tileW = minOf(128, (width - 2 * maxShiftX).coerceAtLeast(1))
        val tileH = minOf(128, (height - 2 * maxShiftY).coerceAtLeast(1))
        val tileX0 = (width - tileW) / 2
        val tileY0 = (height - tileH) / 2
        val step = if (tileW * tileH > 8192) 2 else 1

        val shiftsX = IntArray(frames.size)
        val shiftsY = IntArray(frames.size)

        for (fIdx in 1 until frames.size) {
            val cur = frames[fIdx]
            var bestDx = 0
            var bestDy = 0
            var bestSad = computeTileSad(ref, cur, width, tileX0, tileY0, tileW, tileH, step, 0, 0)

            for (dy in -maxShiftY..maxShiftY) {
                for (dx in -maxShiftX..maxShiftX) {
                    if (dx == 0 && dy == 0) continue
                    val sad = computeTileSad(
                        ref, cur, width, tileX0, tileY0, tileW, tileH, step, dx, dy
                    )
                    if (sad < bestSad) {
                        bestSad = sad
                        bestDx = dx
                        bestDy = dy
                    }
                }
            }
            shiftsX[fIdx] = bestDx
            shiftsY[fIdx] = bestDy
        }

        val out = IntArray(pixelCount)
        val frameCount = frames.size

        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                var sumA = 0
                var sumR = 0
                var sumG = 0
                var sumB = 0
                var used = 0

                for (fIdx in 0 until frameCount) {
                    val sx = x + shiftsX[fIdx]
                    val sy = y + shiftsY[fIdx]
                    if (sx in 0 until width && sy in 0 until height) {
                        val c = frames[fIdx][sy * width + sx]
                        sumA += (c ushr 24) and 0xFF
                        sumR += (c ushr 16) and 0xFF
                        sumG += (c ushr 8) and 0xFF
                        sumB += c and 0xFF
                        used++
                    }
                }

                val half = used ushr 1
                val a = (sumA + half) / used
                val r = (sumR + half) / used
                val g = (sumG + half) / used
                val b = (sumB + half) / used
                out[rowOffset + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return out
    }

    /**
     * Aligns and averages a list of Android Bitmaps into a single ARGB_8888 Bitmap.
     * Returns null when [frames] is empty or contains no valid bitmaps.
     */
    fun stackBitmaps(frames: List<Bitmap>): Bitmap? {
        val valid = frames.filter { !it.isRecycled && it.width > 0 && it.height > 0 }
        if (valid.isEmpty()) return null

        val width = valid[0].width
        val height = valid[0].height
        val pixelCount = width * height

        if (valid.size == 1) {
            return valid[0].copy(Bitmap.Config.ARGB_8888, false)
        }

        val argbFrames = ArrayList<IntArray>(valid.size)
        for (bmp in valid) {
            val needsScale = bmp.width != width || bmp.height != height
            val needsSoftware = bmp.config == Bitmap.Config.HARDWARE
            var temp: Bitmap? = null
            val readable = when {
                needsSoftware && needsScale -> {
                    val sw = bmp.copy(Bitmap.Config.ARGB_8888, false)
                    val scaled = Bitmap.createScaledBitmap(sw, width, height, true)
                    if (scaled !== sw) sw.recycle()
                    temp = scaled
                    scaled
                }
                needsSoftware -> {
                    bmp.copy(Bitmap.Config.ARGB_8888, false).also { temp = it }
                }
                needsScale -> {
                    Bitmap.createScaledBitmap(bmp, width, height, true).also {
                        if (it !== bmp) temp = it
                    }
                }
                else -> bmp
            }
            val pixels = IntArray(pixelCount)
            readable.getPixels(pixels, 0, width, 0, 0, width, height)
            temp?.recycle()
            argbFrames.add(pixels)
        }

        val stacked = stackArgbFrames(argbFrames, width, height)
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        out.setPixels(stacked, 0, width, 0, 0, width, height)
        return out
    }

    private fun computeTileSad(
        ref: IntArray,
        cur: IntArray,
        width: Int,
        tileX0: Int,
        tileY0: Int,
        tileW: Int,
        tileH: Int,
        step: Int,
        dx: Int,
        dy: Int
    ): Long {
        var sad = 0L
        val yEnd = tileY0 + tileH
        val xEnd = tileX0 + tileW
        var y = tileY0
        while (y < yEnd) {
            val refRow = y * width
            val curRow = (y + dy) * width
            var x = tileX0
            while (x < xEnd) {
                val rLuma = luma(ref[refRow + x])
                val cLuma = luma(cur[curRow + x + dx])
                val diff = rLuma - cLuma
                sad += if (diff >= 0) diff else -diff
                x += step
            }
            y += step
        }
        return sad
    }

    private fun luma(argb: Int): Int {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return (77 * r + 150 * g + 29 * b) ushr 8
    }
}
