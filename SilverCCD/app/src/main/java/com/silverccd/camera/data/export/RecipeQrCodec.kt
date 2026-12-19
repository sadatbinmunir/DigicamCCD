package com.silverccd.camera.data.export

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.silverccd.camera.domain.model.DevelopParameters
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class RecipeQrPayload(
    val v: Int = 1,
    val name: String,
    val author: String = "SilverCCD",
    val params: DevelopParameters
)

object RecipeQrCodec {

    private const val PREFIX = "silverccd://r/v1/"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encodeToPayload(name: String, author: String, params: DevelopParameters): String {
        val obj = RecipeQrPayload(v = 1, name = name, author = author, params = params)
        return PREFIX + json.encodeToString(obj)
    }

    fun decodePayload(rawText: String): RecipeQrPayload? {
        val trimmed = rawText.trim()
        val body = if (trimmed.startsWith(PREFIX)) trimmed.removePrefix(PREFIX) else trimmed
        return runCatching { json.decodeFromString<RecipeQrPayload>(body) }.getOrNull()
    }

    fun generateQrCardBitmap(name: String, author: String, params: DevelopParameters): Bitmap {
        val payload = encodeToPayload(name, author, params)
        val qrSize = 520
        val matrix = QRCodeWriter().encode(payload, BarcodeFormat.QR_CODE, qrSize, qrSize)

        val cardW = 720
        val cardH = 920
        val bmp = Bitmap.createBitmap(cardW, cardH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, cardW.toFloat(), cardH.toFloat(),
                Color.parseColor("#111722"),
                Color.parseColor("#192948"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(RectF(0f, 0f, cardW.toFloat(), cardH.toFloat()), 36f, 36f, bgPaint)

        // Memory Stick Pro Duo header notch & cobalt badge
        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2563EB") }
        canvas.drawRoundRect(RectF(40f, 36f, 260f, 84f), 24f, 24f, headerPaint)

        val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 26f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        canvas.drawText("SILVERCCD RECIPE", 58f, 68f, badgeText)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#F1F4F9")
            textSize = 40f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        canvas.drawText(name.take(24), 40f, 148f, titlePaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#A3AEBF")
            textSize = 24f
            typeface = Typeface.MONOSPACE
        }
        canvas.drawText(
            "${params.cameraModel.modelTag} • ${params.captureMode.displayLabel} • ${params.pictureEffect.label}",
            40f, 188f, subPaint
        )

        // White rounded QR well
        val qrLeft = (cardW - qrSize) / 2f
        val qrTop = 228f
        val wellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        canvas.drawRoundRect(
            RectF(qrLeft - 24f, qrTop - 24f, qrLeft + qrSize + 24f, qrTop + qrSize + 24f),
            28f, 28f, wellPaint
        )

        val qrBmp = Bitmap.createBitmap(qrSize, qrSize, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(qrSize * qrSize)
        for (y in 0 until qrSize) {
            for (x in 0 until qrSize) {
                pixels[y * qrSize + x] = if (matrix.get(x, y)) Color.parseColor("#0B0D11") else Color.WHITE
            }
        }
        qrBmp.setPixels(pixels, 0, qrSize, 0, 0, qrSize, qrSize)
        canvas.drawBitmap(qrBmp, qrLeft, qrTop, null)
        qrBmp.recycle()

        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF9B26")
            textSize = 22f
            typeface = Typeface.MONOSPACE
        }
        canvas.drawText(
            "BLOOM:${(params.highlightBloom * 100).toInt()}  CRUSH:${(params.shadowCrush * 100).toInt()}  GRAIN:${(params.ccdGrain * 100).toInt()}",
            40f, 828f, footerPaint
        )
        canvas.drawText("by $author • Scan inside SilverCCD", 40f, 868f, subPaint)
        return bmp
    }

    fun decodeFromBitmap(bitmap: Bitmap): RecipeQrPayload? {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val source = RGBLuminanceSource(w, h, pixels)
        val binary = BinaryBitmap(HybridBinarizer(source))
        val hints = mapOf(DecodeHintType.TRY_HARDER to true)
        return runCatching {
            val res = MultiFormatReader().decode(binary, hints)
            decodePayload(res.text)
        }.getOrNull()
    }

    fun decodeFromNv21(nv21: ByteArray, width: Int, height: Int): RecipeQrPayload? {
        val source = PlanarYUVLuminanceSource(
            nv21, width, height, 0, 0, width, height, false
        )
        val binary = BinaryBitmap(HybridBinarizer(source))
        return runCatching {
            val res = MultiFormatReader().decode(binary)
            decodePayload(res.text)
        }.getOrNull()
    }
}
