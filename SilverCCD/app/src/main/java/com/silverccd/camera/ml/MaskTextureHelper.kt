package com.silverccd.camera.ml

import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.GLES30
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

data class MaskBufferData(
    val width: Int,
    val height: Int,
    val bytes: ByteBuffer
)

object MaskTextureHelper {

    fun fromFloatBuffer(buffer: FloatBuffer, width: Int, height: Int): MaskBufferData {
        buffer.rewind()
        val count = (width * height).coerceAtMost(buffer.remaining())
        val out = ByteBuffer.allocateDirect(width * height).order(ByteOrder.nativeOrder())
        for (i in 0 until count) {
            val v = (buffer.get().coerceIn(0f, 1f) * 255f).toInt().toByte()
            out.put(v)
        }
        while (out.position() < width * height) {
            out.put(0.toByte())
        }
        out.position(0)
        return MaskBufferData(width, height, out)
    }

    fun fromFloatByteBuffer(buffer: ByteBuffer, width: Int, height: Int): MaskBufferData {
        buffer.rewind()
        val floatBuf = buffer.order(ByteOrder.nativeOrder()).asFloatBuffer()
        return fromFloatBuffer(floatBuf, width, height)
    }

    fun uploadR8Texture(existingTexId: Int, mask: MaskBufferData): Int {
        val texId = if (existingTexId != 0) existingTexId else {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            ids[0]
        }
        mask.bytes.position(0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8,
            mask.width, mask.height, 0,
            GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, mask.bytes
        )
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return texId
    }

    fun saveMaskPng(mask: MaskBufferData, outFile: File) {
        outFile.parentFile?.mkdirs()
        mask.bytes.position(0)
        val bmp = Bitmap.createBitmap(mask.width, mask.height, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(mask.width * mask.height)
        for (i in pixels.indices) {
            val g = mask.bytes.get().toInt() and 0xFF
            pixels[i] = Color.argb(255, g, g, g)
        }
        bmp.setPixels(pixels, 0, mask.width, 0, 0, mask.width, mask.height)
        FileOutputStream(outFile).use { fos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        bmp.recycle()
    }

    fun loadMaskPng(file: File): MaskBufferData? {
        if (!file.exists()) return null
        val bmp = android.graphics.BitmapFactory.decodeFile(file.absolutePath) ?: return null
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        bmp.recycle()
        val buf = ByteBuffer.allocateDirect(w * h).order(ByteOrder.nativeOrder())
        for (px in pixels) {
            buf.put(Color.red(px).toByte())
        }
        buf.position(0)
        return MaskBufferData(w, h, buf)
    }
}
