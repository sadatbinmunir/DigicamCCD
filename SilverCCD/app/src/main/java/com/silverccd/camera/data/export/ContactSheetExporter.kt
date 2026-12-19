package com.silverccd.camera.data.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.min

enum class ContactSheetTemplate(val label: String) {
    MEMORY_STICK_PRO_DUO("Memory Stick Contact Sheet"),
    RETRO_OS_2012_GRID("2012 Retro OS Grid"),
    IG_CAROUSEL_SPLIT("Seamless IG Carousel"),
    CYBER_SHOT_BACK_FRAME("Cyber-shot LCD Frame"),
    PHOTO_BOOTH_4CUT("4-Cut Photo Strip"),
    THERMAL_RECEIPT("Thermal Receipt")
}

data class ContactSheetItem(
    val bitmap: Bitmap,
    val displayName: String,
    val exifSummary: String
)

object ContactSheetExporter {

    fun renderContactSheet(
        items: List<ContactSheetItem>,
        template: ContactSheetTemplate
    ): List<Bitmap> {
        if (items.isEmpty()) return emptyList()
        return when (template) {
            ContactSheetTemplate.MEMORY_STICK_PRO_DUO -> listOf(renderMemoryStickSheet(items))
            ContactSheetTemplate.RETRO_OS_2012_GRID -> listOf(renderRetroOsGrid(items))
            ContactSheetTemplate.IG_CAROUSEL_SPLIT -> renderSeamlessIgCarousel(items)
            ContactSheetTemplate.CYBER_SHOT_BACK_FRAME -> items.take(4).map { renderCyberShotBackFrame(it) }
            ContactSheetTemplate.PHOTO_BOOTH_4CUT -> listOf(renderPhotoBooth4Cut(items))
            ContactSheetTemplate.THERMAL_RECEIPT -> listOf(renderThermalReceipt(items))
        }
    }

    private fun renderMemoryStickSheet(items: List<ContactSheetItem>): Bitmap {
        val cols = if (items.size <= 4) 2 else 3
        val rows = ceil(items.size / cols.toFloat()).toInt()
        val cellW = 540
        val cellH = 440
        val pad = 44
        val headerH = 160
        val footerH = 72
        val outW = cols * cellW + (cols + 1) * pad
        val outH = headerH + rows * cellH + (rows + 1) * pad + footerH

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.parseColor("#0D1016"))

        // Filmstrip sprocket rails
        val sprocketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1D2432") }
        var sx = 24f
        while (sx < outW - 24f) {
            canvas.drawRoundRect(RectF(sx, 14f, sx + 22f, 28f), 4f, 4f, sprocketPaint)
            canvas.drawRoundRect(RectF(sx, outH - 28f, sx + 22f, outH - 14f), 4f, 4f, sprocketPaint)
            sx += 44f
        }

        // Memory Stick Pro Duo Header Banner
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F1F4F9")
            textSize = 44f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF9B26")
            textSize = 24f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText("100MSDCF // MEMORY STICK PRO DUO", pad.toFloat(), 92f, titlePaint)
        canvas.drawText("SILVERCCD CONTACT INDEX  •  ${items.size} FRAMES", pad.toFloat(), 132f, accentPaint)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2A3242")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#A3AEBF")
            textSize = 20f
            typeface = Typeface.MONOSPACE
        }

        items.forEachIndexed { idx, item ->
            val r = idx / cols
            val c = idx % cols
            val left = pad + c * (cellW + pad)
            val top = headerH + pad + r * (cellH + pad)
            val photoH = cellH - 52
            val dstRect = RectF(left.toFloat(), top.toFloat(), (left + cellW).toFloat(), (top + photoH).toFloat())
            drawCenterCrop(canvas, item.bitmap, dstRect)
            canvas.drawRect(dstRect, borderPaint)

            canvas.drawText("${item.displayName}  ${item.exifSummary}", left.toFloat(), top + photoH + 30f, capPaint)
        }

        canvas.drawText("SONY BIONZ CCD EMULATION  •  ZERO WATERMARK RAW ARCHIVE", pad.toFloat(), outH - 36f, capPaint)
        return out
    }

    private fun renderRetroOsGrid(items: List<ContactSheetItem>): Bitmap {
        val cols = if (items.size <= 4) 2 else 3
        val rows = ceil(items.size / cols.toFloat()).toInt()
        val cellW = 500
        val cellH = 420
        val pad = 36
        val chromeH = 128
        val outW = cols * cellW + (cols + 1) * pad + 32
        val outH = chromeH + rows * cellH + (rows + 1) * pad + 64

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.parseColor("#DDE4EE"))

        // Early-2010s Aero/Glass Window Title Bar
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, chromeH.toFloat(),
                Color.parseColor("#3B82F6"),
                Color.parseColor("#1D4ED8"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, outW.toFloat(), chromeH.toFloat(), barPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 36f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText("Computer ▸ MemoryStick (E:) ▸ DCIM ▸ 100MSDCF", 32f, 76f, titlePaint)

        // Fake traffic/window buttons
        val closePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EF4444") }
        canvas.drawRoundRect(RectF(outW - 96f, 24f, outW - 24f, 68f), 10f, 10f, closePaint)

        val cardBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val cardBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E293B")
            textSize = 22f
            typeface = Typeface.SANS_SERIF
        }

        items.forEachIndexed { idx, item ->
            val r = idx / cols
            val c = idx % cols
            val left = 16f + pad + c * (cellW + pad)
            val top = chromeH + pad + r * (cellH + pad).toFloat()
            val cardRect = RectF(left, top, left + cellW, top + cellH)
            canvas.drawRoundRect(cardRect, 12f, 12f, cardBg)
            canvas.drawRoundRect(cardRect, 12f, 12f, cardBorder)

            val photoRect = RectF(left + 14f, top + 14f, left + cellW - 14f, top + cellH - 54f)
            drawCenterCrop(canvas, item.bitmap, photoRect)
            canvas.drawText(item.displayName, left + 16f, top + cellH - 20f, labelPaint)
        }

        val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#475569")
            textSize = 22f
            typeface = Typeface.MONOSPACE
        }
        canvas.drawText("${items.size} items selected   |   SilverCCD 2012 Explorer", 28f, outH - 22f, statusPaint)
        return out
    }

    private fun renderSeamlessIgCarousel(items: List<ContactSheetItem>): List<Bitmap> {
        val sliceW = 1080
        val sliceH = 1350
        val sliceCount = min(items.size, 6).coerceAtLeast(2)
        val totalW = sliceW * sliceCount

        val panorama = Bitmap.createBitmap(totalW, sliceH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(panorama)
        canvas.drawColor(Color.parseColor("#0B0D11"))

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF9B26")
            textSize = 28f
            typeface = Typeface.MONOSPACE
        }
        canvas.drawText("100MSDCF // SEAMLESS ROLL", 56f, 76f, labelPaint)

        // Distribute photos across the continuous panoramic canvas so every frame bridges across slice edges
        val spanPerShot = (totalW - 160f) / items.size.toFloat()
        items.forEachIndexed { idx, item ->
            val centerX = 80f + spanPerShot * (idx + 0.5f)
            val frameW = min(spanPerShot * 1.12f, 940f)
            val frameH = frameW * 0.75f
            val yOffset = if (idx % 2 == 0) 210f else 390f
            val rect = RectF(centerX - frameW / 2f, yOffset, centerX + frameW / 2f, yOffset + frameH)
            val mat = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F8FAFC") }
            canvas.drawRoundRect(
                RectF(rect.left - 14f, rect.top - 14f, rect.right + 14f, rect.bottom + 54f),
                10f, 10f, mat
            )
            drawCenterCrop(canvas, item.bitmap, rect)
            val cap = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#1E293B")
                textSize = 22f
                typeface = Typeface.MONOSPACE
            }
            canvas.drawText(item.displayName, rect.left, rect.bottom + 34f, cap)
        }

        val slices = List(sliceCount) { i ->
            Bitmap.createBitmap(panorama, i * sliceW, 0, sliceW, sliceH)
        }
        panorama.recycle()
        return slices
    }

    private fun renderCyberShotBackFrame(item: ContactSheetItem): Bitmap {
        val outW = 1680
        val outH = 1080
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // Deep obsidian studio backdrop with radial cobalt glow
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, outW.toFloat(), outH.toFloat(),
                Color.parseColor("#080B10"),
                Color.parseColor("#13203A"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, outW.toFloat(), outH.toFloat(), bgPaint)

        // Soft drop shadow beneath camera chassis
        val bodyRect = RectF(90f, 120f, outW - 90f, outH - 110f)
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#88000000")
        }
        canvas.drawRoundRect(RectF(bodyRect.left + 12f, bodyRect.top + 22f, bodyRect.right + 12f, bodyRect.bottom + 22f), 58f, 58f, shadowPaint)

        // Brushed titanium/silver Sony Cyber-shot back shell
        val shellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, bodyRect.top, 0f, bodyRect.bottom,
                Color.parseColor("#D5DCE6"),
                Color.parseColor("#8E98A8"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(bodyRect, 56f, 56f, shellPaint)

        // Fine brushed horizontal grain lines
        val brushPaint = Paint().apply {
            color = Color.parseColor("#14FFFFFF")
            strokeWidth = 1.5f
        }
        var by = bodyRect.top + 18f
        while (by < bodyRect.bottom - 18f) {
            canvas.drawLine(bodyRect.left + 20f, by, bodyRect.right - 20f, by, brushPaint)
            by += 7f
        }

        // Chamfered metallic outer rim
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F1F5F9")
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        canvas.drawRoundRect(bodyRect, 56f, 56f, rimPaint)

        // Right-side matte charcoal thumb grip zone
        val gripRect = RectF(outW - 415f, bodyRect.top + 24f, bodyRect.right - 24f, bodyRect.bottom - 24f)
        val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                gripRect.left, 0f, gripRect.right, 0f,
                Color.parseColor("#252B36"),
                Color.parseColor("#141820"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(gripRect, 40f, 40f, gripPaint)

        // Glossy black 3.0" LCD glass bezel
        val bezelRect = RectF(132f, 166f, 1228f, 920f)
        val bezelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B0E14") }
        canvas.drawRoundRect(bezelRect, 24f, 24f, bezelPaint)
        val bezelEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#475569")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawRoundRect(bezelRect, 24f, 24f, bezelEdge)

        // Photo inside LCD screen
        val lcdRect = RectF(158f, 194f, 1202f, 892f)
        drawCenterCrop(canvas, item.bitmap, lcdRect)

        // Authentic subtle LCD OSD telemetry bar over photo
        val osdBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#8807090D") }
        canvas.drawRoundRect(RectF(lcdRect.left + 18f, lcdRect.top + 16f, lcdRect.left + 218f, lcdRect.top + 52f), 8f, 8f, osdBg)
        canvas.drawRoundRect(RectF(lcdRect.right - 140f, lcdRect.top + 16f, lcdRect.right - 18f, lcdRect.top + 52f), 8f, 8f, osdBg)

        val osdText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText("100MSDCF", lcdRect.left + 32f, lcdRect.top + 42f, osdText)
        canvas.drawText("█ █ █ ▄", lcdRect.right - 126f, lcdRect.top + 42f, Paint(osdText).apply { color = Color.parseColor("#4ADE80") })

        // Bottom LCD EXIF bar
        canvas.drawRect(RectF(lcdRect.left, lcdRect.bottom - 52f, lcdRect.right, lcdRect.bottom), osdBg)
        canvas.drawText(
            "${item.displayName}   •   ${item.exifSummary}",
            lcdRect.left + 22f,
            lcdRect.bottom - 18f,
            Paint(osdText).apply { color = Color.parseColor("#FF9B26"); textSize = 21f }
        )

        // Subtle top-left diagonal LCD glass glare
        val glarePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                lcdRect.left, lcdRect.top, lcdRect.left + 440f, lcdRect.top + 380f,
                Color.parseColor("#22FFFFFF"),
                Color.parseColor("#00FFFFFF"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(lcdRect, glarePaint)

        // SONY & Cyber-shot branding
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E293B")
            textSize = 24f
            letterSpacing = 0.22f
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        }
        canvas.drawText("SONY", 616f, 152f, brandPaint)
        canvas.drawText(
            "Cyber-shot",
            gripRect.left + 58f,
            196f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#CBD5E1")
                textSize = 30f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC)
            }
        )

        // Power LED + W / T zoom lever
        val ledPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#34D399") }
        canvas.drawCircle(gripRect.left + 305f, 186f, 8f, ledPaint)

        val rockerRect = RectF(gripRect.left + 68f, 240f, gripRect.right - 68f, 304f)
        val chromeBtn = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, rockerRect.top, 0f, rockerRect.bottom,
                Color.parseColor("#E2E8F0"),
                Color.parseColor("#64748B"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rockerRect, 30f, 30f, chromeBtn)
        val btnLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 26f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText("W", rockerRect.left + 32f, rockerRect.centerY() + 9f, btnLabel)
        canvas.drawText("T", rockerRect.right - 52f, rockerRect.centerY() + 9f, btnLabel)

        // PLAY button
        val playCx = gripRect.left + 112f
        val playCy = 374f
        canvas.drawCircle(playCx, playCy, 32f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#334155") })
        canvas.drawCircle(playCx, playCy, 29f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#60A5FA")
            style = Paint.Style.STROKE
            strokeWidth = 3f
        })
        canvas.drawText("▶", playCx - 10f, playCy + 9f, Paint(btnLabel).apply { color = Color.parseColor("#60A5FA"); textSize = 24f })

        // Movie / Mode badge
        val movieCx = gripRect.right - 112f
        canvas.drawCircle(movieCx, playCy, 32f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#334155") })
        canvas.drawCircle(movieCx, playCy, 11f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#EF4444") })

        // Circular brushed-silver D-Pad
        val padCx = gripRect.centerX()
        val padCy = 576f
        val padR = 112f
        canvas.drawCircle(padCx, padCy, padR + 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0B0D11") })
        canvas.drawCircle(padCx, padCy, padR, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                padCx - padR, padCy - padR, padCx + padR, padCy + padR,
                Color.parseColor("#CBD5E1"),
                Color.parseColor("#475569"),
                Shader.TileMode.CLAMP
            )
        })
        canvas.drawCircle(padCx, padCy, 42f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E293B") })
        canvas.drawCircle(padCx, padCy, 38f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#94A3B8") })
        val dpadTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 18f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText("DISP", padCx, padCy - 66f, dpadTxt)
        canvas.drawText("⚡", padCx + 72f, padCy + 7f, dpadTxt)
        canvas.drawText("⏱", padCx - 72f, padCy + 7f, dpadTxt)
        canvas.drawText("✿", padCx, padCy + 80f, dpadTxt)

        // MENU & DELETE buttons
        val bottomY = 786f
        listOf(playCx to "MENU", movieCx to "DEL").forEach { (cx, label) ->
            canvas.drawCircle(cx, bottomY, 34f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#334155") })
            canvas.drawText(label, cx, bottomY + 6f, Paint(dpadTxt).apply { color = Color.WHITE; textSize = 16f })
        }

        // Bottom silver caption stamp
        canvas.drawText(
            "SILVERCCD  •  MEMORY STICK PRO DUO EDITION",
            96f,
            outH - 42f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#94A3B8")
                textSize = 22f
                letterSpacing = 0.08f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
        )
        return out
    }

    private fun renderPhotoBooth4Cut(items: List<ContactSheetItem>): Bitmap {
        val outW = 720
        val outH = 2160
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // Sleek dark obsidian strip backdrop with subtle vertical sheen
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, outW.toFloat(), outH.toFloat(),
                Color.parseColor("#0E1117"),
                Color.parseColor("#181D27"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, outW.toFloat(), outH.toFloat(), bgPaint)

        // Outer hairline metallic frame
        canvas.drawRect(
            RectF(18f, 18f, outW - 18f, outH - 18f),
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#2E3748")
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }
        )

        // Minimal vertical sprocket perforations along both sides
        val sprocketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#202634") }
        var sy = 44f
        while (sy < outH - 52f) {
            canvas.drawRoundRect(RectF(28f, sy, 38f, sy + 18f), 3f, 3f, sprocketPaint)
            canvas.drawRoundRect(RectF(outW - 38f, sy, outW - 28f, sy + 18f), 3f, 3f, sprocketPaint)
            sy += 48f
        }

        // 100MSDCF Header
        val centerX = outW / 2f
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F4F6FA")
            textSize = 40f
            letterSpacing = 0.24f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText("100MSDCF", centerX, 92f, headerPaint)

        val subHeaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF9B26")
            textSize = 17f
            letterSpacing = 0.20f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText("SILVERCCD • 4-CUT STRIP", centerX, 126f, subHeaderPaint)

        val rulePaint = Paint().apply {
            color = Color.parseColor("#334155")
            strokeWidth = 1.5f
        }
        canvas.drawLine(64f, 150f, outW - 64f, 150f, rulePaint)

        // Always 4 stacked cuts, repeating gracefully when < 4 photos are supplied
        val frames = List(4) { idx -> items[idx % items.size] }
        val mattePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F4F5F7") }
        val innerBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#CBD5E1")
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
        }
        val cutIndexPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E293B")
            textSize = 15f
            letterSpacing = 0.08f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val cutMetaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = 14f
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.MONOSPACE
        }

        val cardLeft = 58f
        val cardRight = outW - 58f
        val cardH = 428f
        val gap = 22f
        val startY = 176f

        frames.forEachIndexed { idx, item ->
            val top = startY + idx * (cardH + gap)
            val cardRect = RectF(cardLeft, top, cardRight, top + cardH)
            canvas.drawRoundRect(cardRect, 6f, 6f, mattePaint)

            val photoRect = RectF(cardRect.left + 12f, cardRect.top + 12f, cardRect.right - 12f, cardRect.bottom - 34f)
            drawCenterCrop(canvas, item.bitmap, photoRect)
            canvas.drawRect(photoRect, innerBorderPaint)

            val labelY = cardRect.bottom - 12f
            canvas.drawText("0${idx + 1} // ${item.displayName.take(16)}", photoRect.left, labelY, cutIndexPaint)
            canvas.drawText(item.exifSummary.take(22), photoRect.right, labelY, cutMetaPaint)
        }

        // Date Footer
        val footerRuleY = startY + 4 * cardH + 3 * gap + 24f
        canvas.drawLine(64f, footerRuleY, outW - 64f, footerRuleY, rulePaint)

        val dateStr = SimpleDateFormat("yyyy.MM.dd", Locale.US).format(Date())
        canvas.drawText(
            dateStr,
            centerX,
            footerRuleY + 58f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FF8F1F")
                textSize = 36f
                letterSpacing = 0.16f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
        )
        canvas.drawText(
            "SONY BIONZ CCD  •  MEMORY STICK PRO DUO",
            centerX,
            footerRuleY + 94f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#94A3B8")
                textSize = 15f
                letterSpacing = 0.12f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.MONOSPACE
            }
        )
        canvas.drawText(
            "DCIM/100MSDCF  •  ${items.size} SOURCE FRAME${if (items.size == 1) "" else "S"}",
            centerX,
            footerRuleY + 120f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#64748B")
                textSize = 13f
                letterSpacing = 0.10f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.MONOSPACE
            }
        )
        return out
    }

    private fun renderThermalReceipt(items: List<ContactSheetItem>): Bitmap {
        val outW = 960
        val paperLeft = 64f
        val paperRight = outW - 64f
        val paperW = paperRight - paperLeft
        val toothW = 26f
        val toothH = 18f

        val prints = items.take(4)
        val photoW = paperW - 104f
        val photoH = if (prints.size == 1) 560f else 440f
        val printBlockH = photoH + 64f
        val headerBlockH = 560f
        val footerBlockH = 420f
        val paperBodyH = headerBlockH + prints.size * printBlockH + footerBlockH
        val paperTop = 52f
        val outH = maxOf(1800, ceil((paperTop + paperBodyH + 76f).toDouble()).toInt())
        val paperBottom = outH - 52f

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.parseColor("#181C23"))

        // Build jagged sawtooth top & bottom receipt path
        val paperPath = Path().apply {
            moveTo(paperLeft, paperTop + toothH)
            var x = paperLeft
            var up = true
            while (x < paperRight) {
                val nextX = min(x + toothW / 2f, paperRight)
                val y = if (up) paperTop else paperTop + toothH
                lineTo(nextX, y)
                x = nextX
                up = !up
            }
            lineTo(paperRight, paperBottom - toothH)
            x = paperRight
            up = true
            while (x > paperLeft) {
                val nextX = maxOf(x - toothW / 2f, paperLeft)
                val y = if (up) paperBottom else paperBottom - toothH
                lineTo(nextX, y)
                x = nextX
                up = !up
            }
            close()
        }

        // Subtle drop shadow beneath paper roll
        val shadowPath = Path(paperPath).apply { offset(8f, 12f) }
        canvas.drawPath(shadowPath, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#66000000") })

        // Warm off-white thermal paper base + slight center roll aging gradient
        canvas.save()
        canvas.clipPath(paperPath)
        canvas.drawRect(
            RectF(paperLeft, paperTop, paperRight, paperBottom),
            Paint().apply {
                shader = LinearGradient(
                    paperLeft, 0f, paperRight, 0f,
                    Color.parseColor("#EDE7D9"),
                    Color.parseColor("#F7F3EA"),
                    Shader.TileMode.CLAMP
                )
            }
        )

        // Subtle thermal paper fiber & feed grain texture
        val grainPaint = Paint().apply { strokeWidth = 1f }
        var gy = paperTop + 6f
        var rowIdx = 0
        while (gy < paperBottom) {
            val shade = if ((rowIdx * 37) % 5 == 0) Color.parseColor("#0C4A4236") else Color.parseColor("#05FFFFFF")
            grainPaint.color = shade
            canvas.drawLine(paperLeft, gy, paperRight, gy, grainPaint)
            gy += 4f
            rowIdx++
        }

        val ink = Color.parseColor("#1D1D1F")
        val inkMuted = Color.parseColor("#5C5850")
        val padX = paperLeft + 52f
        val rightX = paperRight - 52f
        val centerX = (paperLeft + paperRight) / 2f

        val boldCenter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = 40f
            letterSpacing = 0.08f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val monoCenter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkMuted
            textSize = 20f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.MONOSPACE
        }
        val monoLeft = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = 22f
            typeface = Typeface.MONOSPACE
        }
        val monoRight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = 22f
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val dashPaint = Paint().apply {
            color = Color.parseColor("#8A857B")
            strokeWidth = 2f
            pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
        }

        var cursorY = paperTop + 82f
        canvas.drawText("*** SILVERCCD ***", centerX, cursorY, boldCenter)
        cursorY += 34f
        canvas.drawText("100MSDCF THERMAL PHOTO TERMINAL", centerX, cursorY, monoCenter)
        cursorY += 28f
        canvas.drawText("SONY BIONZ CCD ARCHIVE • 80MM ROLL", centerX, cursorY, monoCenter)
        cursorY += 28f
        canvas.drawLine(padX, cursorY, rightX, cursorY, dashPaint)
        cursorY += 34f

        val timestamp = SimpleDateFormat("yyyy-MM-dd  HH:mm:ss", Locale.US).format(Date())
        canvas.drawText("DATE", padX, cursorY, monoLeft)
        canvas.drawText(timestamp, rightX, cursorY, monoRight)
        cursorY += 30f
        canvas.drawText("TERMINAL", padX, cursorY, monoLeft)
        canvas.drawText("CYBER-SHOT #01", rightX, cursorY, monoRight)
        cursorY += 28f
        canvas.drawLine(padX, cursorY, rightX, cursorY, dashPaint)
        cursorY += 34f

        // Parse telemetry from first item's exifSummary (e.g. "W690 • 25mm • ISO200")
        val tokens = items[0].exifSummary.split("•").map { it.trim() }.filter { it.isNotEmpty() }
        val modelToken = tokens.firstOrNull()?.let { if (it.startsWith("DSC")) it else "DSC-$it" } ?: "DSC-W690"
        val lensToken = tokens.firstOrNull { it.contains("mm", ignoreCase = true) }?.uppercase(Locale.US)?.plus(" EQ.") ?: "25MM EQ."
        val isoToken = tokens.firstOrNull { it.contains("ISO", ignoreCase = true) }?.uppercase(Locale.US) ?: "AUTO"

        val telemetryRows = listOf(
            "MODEL" to modelToken,
            "LENS" to lensToken,
            "ISO" to isoToken,
            "SHOTS" to "${items.size} FRAME${if (items.size == 1) "" else "S"}",
            "PAPER" to "MATTE THERMAL B&W"
        )
        telemetryRows.forEach { (k, v) ->
            canvas.drawText(k, padX, cursorY, monoLeft)
            canvas.drawText(v, rightX, cursorY, monoRight)
            cursorY += 32f
        }
        cursorY += 8f
        canvas.drawLine(padX, cursorY, rightX, cursorY, dashPaint)
        cursorY += 34f

        // Monochrome high-contrast thermal photo print(s)
        val thermalFilter = buildThermalMonoColorFilter()
        val thermalPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = thermalFilter
        }
        val printFramePaint = Paint().apply {
            color = Color.parseColor("#3B3A36")
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val scanlinePaint = Paint().apply {
            color = Color.parseColor("#16F7F3EA")
            strokeWidth = 1f
        }
        val capLeft = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = 18f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val capRight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = inkMuted
            textSize = 17f
            textAlign = Paint.Align.RIGHT
            typeface = Typeface.MONOSPACE
        }

        prints.forEachIndexed { idx, item ->
            val dst = RectF(padX, cursorY, padX + photoW, cursorY + photoH)
            drawCenterCrop(canvas, item.bitmap, dst, thermalPaint)

            // Faint thermal head line texture across image
            var ly = dst.top + 3f
            while (ly < dst.bottom) {
                canvas.drawLine(dst.left, ly, dst.right, ly, scanlinePaint)
                ly += 4f
            }
            canvas.drawRect(dst, printFramePaint)

            val capY = dst.bottom + 28f
            canvas.drawText("0${idx + 1} ${item.displayName}", dst.left, capY, capLeft)
            canvas.drawText(item.exifSummary.take(28), dst.right, capY, capRight)
            cursorY = dst.bottom + 64f
        }

        // Totals + Barcode footer
        canvas.drawLine(padX, cursorY, rightX, cursorY, dashPaint)
        cursorY += 36f
        canvas.drawText("PRINTED FRAMES", padX, cursorY, monoLeft)
        canvas.drawText("${prints.size} / ${items.size}", rightX, cursorY, monoRight)
        cursorY += 30f
        canvas.drawText("TOTAL DUE", padX, cursorY, Paint(monoLeft).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        })
        canvas.drawText("0.00 CR", rightX, cursorY, monoRight)
        cursorY += 32f
        canvas.drawLine(padX, cursorY, rightX, cursorY, dashPaint)
        cursorY += 42f

        canvas.drawText("THANK YOU FOR SHOOTING", centerX, cursorY, Paint(monoCenter).apply {
            color = ink
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = 22f
        })
        cursorY += 30f

        // Deterministic barcode graphic
        val barcodeSeed = "10042012" + "%04d".format(items.size * 137 + ((prints[0].displayName.hashCode() and 0x7FFFFFFF) % 900))
        val barcodeTop = cursorY
        val barcodeH = 104f
        val barWidths = barcodeSeed.flatMap { ch ->
            val v = (ch - '0').coerceIn(0, 9)
            listOf(2 + (v % 3) * 2, 2 + ((v / 2) % 3), 3 + ((v + 1) % 3) * 2, 2 + (v % 2) * 2)
        }
        val totalBarUnits = barWidths.sum().toFloat()
        val barAreaW = 540f
        val scale = barAreaW / totalBarUnits
        var bx = centerX - barAreaW / 2f
        val barPaint = Paint().apply { color = ink }
        barWidths.forEachIndexed { idx, units ->
            val w = units * scale
            if (idx % 2 == 0) {
                canvas.drawRect(RectF(bx, barcodeTop, bx + w, barcodeTop + barcodeH), barPaint)
            }
            bx += w
        }
        cursorY = barcodeTop + barcodeH + 28f
        canvas.drawText(
            barcodeSeed.chunked(4).joinToString("  "),
            centerX,
            cursorY,
            Paint(monoCenter).apply {
                color = ink
                letterSpacing = 0.14f
                textSize = 18f
            }
        )
        cursorY += 34f
        canvas.drawText("* KEEP AWAY FROM HEAT & DIRECT LIGHT *", centerX, cursorY, Paint(monoCenter).apply {
            textSize = 16f
        })

        canvas.restore()
        return out
    }

    private fun buildThermalMonoColorFilter(): ColorMatrixColorFilter {
        val bw = ColorMatrix().apply { setSaturation(0f) }
        val contrast = 1.52f
        val translate = (-0.5f * contrast + 0.5f) * 255f + 10f
        val highContrast = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        bw.postConcat(highContrast)
        return ColorMatrixColorFilter(bw)
    }

    private fun drawCenterCrop(
        canvas: Canvas,
        src: Bitmap,
        dst: RectF,
        paint: Paint = Paint(Paint.FILTER_BITMAP_FLAG)
    ) {
        val srcAspect = src.width.toFloat() / src.height.toFloat()
        val dstAspect = dst.width() / dst.height()
        val srcRect = if (srcAspect > dstAspect) {
            val cropW = (src.height * dstAspect).toInt()
            val left = (src.width - cropW) / 2
            Rect(left, 0, left + cropW, src.height)
        } else {
            val cropH = (src.width / dstAspect).toInt()
            val top = (src.height - cropH) / 2
            Rect(0, top, src.width, top + cropH)
        }
        canvas.drawBitmap(src, srcRect, dst, paint)
    }
}
