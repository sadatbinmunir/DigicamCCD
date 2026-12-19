package com.silverccd.camera.data.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.silverccd.camera.camera.CapturedFramePayload
import com.silverccd.camera.domain.model.RawCaptureMetadata
import com.silverccd.camera.ml.MaskBufferData
import com.silverccd.camera.ml.MaskTextureHelper
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

class NegativeVaultManager(private val context: Context) {

    private val rootDir = File(context.filesDir, "silverccd").apply { mkdirs() }
    private val negativesDir = File(rootDir, "negatives").apply { mkdirs() }
    private val masksDir = File(rootDir, "masks").apply { mkdirs() }
    private val pipDir = File(rootDir, "pip").apply { mkdirs() }
    private val thumbsDir = File(rootDir, "thumbs").apply { mkdirs() }

    private val json = Json { ignoreUnknownKeys = true }

    companion object {
        const val FORMAT_RAW16 = "RAW16_BIN"
        const val FORMAT_YUV = "YUV_LOSSLESS"
        const val FORMAT_IMPORTED_PNG = "IMPORTED_PNG"
        const val SOFT_VAULT_CAP_BYTES = 2L * 1024L * 1024L * 1024L // 2.0 GB
    }

    fun saveCapturedNegative(id: String, payload: CapturedFramePayload): Pair<String, String> {
        return if (payload.isRaw) {
            val file = File(negativesDir, "$id.raw16")
            DataOutputStream(FileOutputStream(file).buffered()).use { dos ->
                dos.writeInt(payload.width)
                dos.writeInt(payload.height)
                dos.writeInt(payload.rowStride)
                dos.writeInt(payload.rotationDegrees)
                dos.writeInt(payload.iso)
                dos.writeLong(payload.exposureNs)
                dos.writeFloat(payload.focalLengthMm)
                dos.writeInt(payload.data.size)
                dos.write(payload.data)
            }
            "negatives/$id.raw16" to FORMAT_RAW16
        } else {
            val file = File(negativesDir, "$id.yuv")
            val u = payload.yuvU ?: ByteArray(0)
            val v = payload.yuvV ?: ByteArray(0)
            DataOutputStream(FileOutputStream(file).buffered()).use { dos ->
                dos.writeInt(payload.width)
                dos.writeInt(payload.height)
                dos.writeInt(payload.rotationDegrees)
                dos.writeInt(payload.iso)
                dos.writeLong(payload.exposureNs)
                dos.writeFloat(payload.focalLengthMm)
                dos.writeInt(payload.data.size)
                dos.write(payload.data)
                dos.writeInt(u.size)
                dos.write(u)
                dos.writeInt(v.size)
                dos.write(v)
            }
            "negatives/$id.yuv" to FORMAT_YUV
        }
    }

    fun saveImportedNegative(id: String, bitmap: Bitmap): String {
        val file = File(negativesDir, "$id.png")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        return "negatives/$id.png"
    }

    fun loadCapturedNegative(
        relPath: String,
        format: String,
        rawMetadataJson: String?
    ): CapturedFramePayload? {
        val file = File(rootDir, relPath)
        if (!file.exists()) return null
        return when (format) {
            FORMAT_RAW16 -> DataInputStream(FileInputStream(file).buffered()).use { dis ->
                val w = dis.readInt()
                val h = dis.readInt()
                val stride = dis.readInt()
                val rot = dis.readInt()
                val iso = dis.readInt()
                val exp = dis.readLong()
                val focal = dis.readFloat()
                val len = dis.readInt()
                val data = ByteArray(len)
                dis.readFully(data)
                val meta = rawMetadataJson?.let { runCatching { json.decodeFromString<RawCaptureMetadata>(it) }.getOrNull() }
                CapturedFramePayload(
                    isRaw = true,
                    width = w,
                    height = h,
                    rowStride = stride,
                    data = data,
                    iso = iso,
                    exposureNs = exp,
                    focalLengthMm = focal,
                    rawMetadata = meta,
                    rotationDegrees = rot
                )
            }
            FORMAT_YUV -> DataInputStream(FileInputStream(file).buffered()).use { dis ->
                val w = dis.readInt()
                val h = dis.readInt()
                val rot = dis.readInt()
                val iso = dis.readInt()
                val exp = dis.readLong()
                val focal = dis.readFloat()
                val yLen = dis.readInt()
                val y = ByteArray(yLen).also { dis.readFully(it) }
                val uLen = dis.readInt()
                val u = ByteArray(uLen).also { dis.readFully(it) }
                val vLen = dis.readInt()
                val v = ByteArray(vLen).also { dis.readFully(it) }
                CapturedFramePayload(
                    isRaw = false,
                    width = w,
                    height = h,
                    rowStride = w,
                    data = y,
                    yuvU = u,
                    yuvV = v,
                    yuvUPlaneRowStride = w / 2,
                    yuvUVPixelStride = 1,
                    iso = iso,
                    exposureNs = exp,
                    focalLengthMm = focal,
                    rawMetadata = null,
                    rotationDegrees = rot
                )
            }
            else -> null
        }
    }

    fun loadImportedBitmap(relPath: String): Bitmap? {
        val file = File(rootDir, relPath)
        return if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
    }

    fun saveMask(id: String, mask: MaskBufferData): String {
        val file = File(masksDir, "${id}_mask.png")
        MaskTextureHelper.saveMaskPng(mask, file)
        return "masks/${id}_mask.png"
    }

    fun loadMask(relPath: String?): MaskBufferData? {
        if (relPath.isNullOrBlank()) return null
        return MaskTextureHelper.loadMaskPng(File(rootDir, relPath))
    }

    fun savePipBitmap(id: String, bitmap: Bitmap): String {
        val file = File(pipDir, "${id}_pip.jpg")
        FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out) }
        return "pip/${id}_pip.jpg"
    }

    fun loadPipBitmap(relPath: String?): Bitmap? {
        if (relPath.isNullOrBlank()) return null
        val file = File(rootDir, relPath)
        return if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
    }

    fun saveThumbnail(id: String, fullBitmap: Bitmap): String {
        val maxEdge = 360f
        val scale = maxEdge / max(fullBitmap.width, fullBitmap.height).toFloat()
        val tw = (fullBitmap.width * scale).roundToInt().coerceAtLeast(64)
        val th = (fullBitmap.height * scale).roundToInt().coerceAtLeast(64)
        val thumb = Bitmap.createScaledBitmap(fullBitmap, tw, th, true)
        val file = File(thumbsDir, "${id}_thumb.jpg")
        FileOutputStream(file).use { out -> thumb.compress(Bitmap.CompressFormat.JPEG, 86, out) }
        if (thumb !== fullBitmap) thumb.recycle()
        return "thumbs/${id}_thumb.jpg"
    }

    fun resolveFile(relPath: String): File = File(rootDir, relPath)

    fun totalVaultSizeBytes(): Long {
        return rootDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun deleteEntryFiles(negativePath: String, maskPath: String?, pipPath: String?, thumbPath: String) {
        if (negativePath.isNotBlank()) File(rootDir, negativePath).delete()
        maskPath?.let { File(rootDir, it).delete() }
        pipPath?.let { File(rootDir, it).delete() }
        File(rootDir, thumbPath).delete()
    }

    fun purgeHeavyNegativeKeepThumb(negativePath: String, maskPath: String?, pipPath: String?): Long {
        var freed = 0L
        if (negativePath.isNotBlank()) {
            val f = File(rootDir, negativePath)
            if (f.exists()) {
                freed += f.length()
                f.delete()
            }
        }
        maskPath?.let {
            val f = File(rootDir, it)
            if (f.exists()) {
                freed += f.length()
                f.delete()
            }
        }
        pipPath?.let {
            val f = File(rootDir, it)
            if (f.exists()) {
                freed += f.length()
                f.delete()
            }
        }
        return freed
    }
}
