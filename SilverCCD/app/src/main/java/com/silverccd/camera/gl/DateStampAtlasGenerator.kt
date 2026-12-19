package com.silverccd.camera.gl

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.opengl.GLES30
import android.opengl.GLUtils
import com.silverccd.camera.domain.model.DateStampMode
import java.util.Calendar

object DateStampAtlasGenerator {

    // 16 glyphs in 4x4 grid: 0..9, '.', ':', '\'', '-', '/', ' '
    private val glyphMap = mapOf(
        '0' to 0, '1' to 1, '2' to 2, '3' to 3,
        '4' to 4, '5' to 5, '6' to 6, '7' to 7,
        '8' to 8, '9' to 9, '.' to 10, ':' to 11,
        '\'' to 12, '-' to 13, '/' to 14, ' ' to 15
    )

    // 7-segment bitmasks: A(1), B(2), C(4), D(8), E(16), F(32), G(64)
    private val digitSegments = intArrayOf(
        0b0111111, // 0
        0b0000110, // 1
        0b1011011, // 2
        0b1001111, // 3
        0b1100110, // 4
        0b1101101, // 5
        0b1111101, // 6
        0b0000111, // 7
        0b1111111, // 8
        0b1101111  // 9
    )

    fun encodeTimestamp(mode: DateStampMode, overrideYear: Int, epochMs: Long): Pair<IntArray, Int> {
        if (mode == DateStampMode.OFF) return IntArray(16) { 15 } to 0
        val cal = Calendar.getInstance().apply { timeInMillis = epochMs }
        val yy = (overrideYear % 100).let { if (it < 0) 12 else it }
        val yyyy = overrideYear.coerceIn(1998, 2099)
        val mm = cal.get(Calendar.MONTH) + 1
        val dd = cal.get(Calendar.DAY_OF_MONTH)
        val hh = cal.get(Calendar.HOUR_OF_DAY)
        val min = cal.get(Calendar.MINUTE)

        val text = when (mode) {
            DateStampMode.OFF -> ""
            DateStampMode.DATE -> "'%02d %02d %02d".format(yy, mm, dd)
            DateStampMode.DATE_TIME -> "%04d.%02d.%02d %02d:%02d".format(yyyy, mm, dd, hh, min)
        }
        val arr = IntArray(16) { 15 }
        val count = text.length.coerceAtMost(16)
        for (i in 0 until count) {
            arr[i] = glyphMap[text[i]] ?: 15
        }
        return arr to count
    }

    fun uploadAtlasTexture(): Int {
        val cellSize = 128
        val atlasSize = cellSize * 4
        val coreBitmap = Bitmap.createBitmap(atlasSize, atlasSize, Bitmap.Config.ARGB_8888)
        val glowBitmap = Bitmap.createBitmap(atlasSize, atlasSize, Bitmap.Config.ARGB_8888)

        val coreCanvas = Canvas(coreBitmap)
        val glowCanvas = Canvas(glowBitmap)

        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
            maskFilter = BlurMaskFilter(11f, BlurMaskFilter.Blur.NORMAL)
        }

        for (index in 0 until 15) {
            val gx = (index % 4) * cellSize.toFloat()
            val gy = (index / 4) * cellSize.toFloat()
            drawGlyph(coreCanvas, gx, gy, cellSize.toFloat(), index, corePaint)
            drawGlyph(glowCanvas, gx, gy, cellSize.toFloat(), index, glowPaint)
        }

        // Pack core into R channel and phosphor halo into G channel
        val packed = Bitmap.createBitmap(atlasSize, atlasSize, Bitmap.Config.ARGB_8888)
        val corePx = IntArray(atlasSize * atlasSize)
        val glowPx = IntArray(atlasSize * atlasSize)
        coreBitmap.getPixels(corePx, 0, atlasSize, 0, 0, atlasSize, atlasSize)
        glowBitmap.getPixels(glowPx, 0, atlasSize, 0, 0, atlasSize, atlasSize)

        val outPx = IntArray(atlasSize * atlasSize)
        for (i in outPx.indices) {
            val r = Color.alpha(corePx[i])
            val g = Color.alpha(glowPx[i])
            outPx[i] = Color.argb(255, r, g, 0)
        }
        packed.setPixels(outPx, 0, atlasSize, 0, 0, atlasSize, atlasSize)
        coreBitmap.recycle()
        glowBitmap.recycle()

        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, packed, 0)
        packed.recycle()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return ids[0]
    }

    private fun drawGlyph(canvas: Canvas, ox: Float, oy: Float, size: Float, index: Int, paint: Paint) {
        val left = ox + size * 0.20f
        val right = ox + size * 0.80f
        val top = oy + size * 0.14f
        val mid = oy + size * 0.50f
        val bottom = oy + size * 0.86f
        val t = size * 0.085f

        when (index) {
            in 0..9 -> {
                val mask = digitSegments[index]
                if ((mask and 1) != 0) drawHSeg(canvas, left, right, top, t, paint)
                if ((mask and 2) != 0) drawVSeg(canvas, right, top, mid, t, paint)
                if ((mask and 4) != 0) drawVSeg(canvas, right, mid, bottom, t, paint)
                if ((mask and 8) != 0) drawHSeg(canvas, left, right, bottom, t, paint)
                if ((mask and 16) != 0) drawVSeg(canvas, left, mid, bottom, t, paint)
                if ((mask and 32) != 0) drawVSeg(canvas, left, top, mid, t, paint)
                if ((mask and 64) != 0) drawHSeg(canvas, left, right, mid, t, paint)
            }
            10 -> canvas.drawCircle(ox + size * 0.5f, bottom - t * 0.3f, t * 0.85f, paint) // '.'
            11 -> { // ':'
                canvas.drawCircle(ox + size * 0.5f, oy + size * 0.36f, t * 0.8f, paint)
                canvas.drawCircle(ox + size * 0.5f, oy + size * 0.66f, t * 0.8f, paint)
            }
            12 -> canvas.drawRoundRect(ox + size * 0.45f, top, ox + size * 0.58f, oy + size * 0.34f, t, t, paint) // '\''
            13 -> drawHSeg(canvas, left + t, right - t, mid, t, paint) // '-'
            14 -> { // '/'
                val p = Path().apply {
                    moveTo(right - t, top)
                    lineTo(right, top)
                    lineTo(left + t, bottom)
                    lineTo(left, bottom)
                    close()
                }
                canvas.drawPath(p, paint)
            }
        }
    }

    private fun drawHSeg(canvas: Canvas, x1: Float, x2: Float, y: Float, t: Float, paint: Paint) {
        canvas.drawRoundRect(x1 + t * 0.35f, y - t * 0.5f, x2 - t * 0.35f, y + t * 0.5f, t * 0.45f, t * 0.45f, paint)
    }

    private fun drawVSeg(canvas: Canvas, x: Float, y1: Float, y2: Float, t: Float, paint: Paint) {
        canvas.drawRoundRect(x - t * 0.5f, y1 + t * 0.35f, x + t * 0.5f, y2 - t * 0.35f, t * 0.45f, t * 0.45f, paint)
    }
}
