package com.silverccd.camera.ml

import android.content.Context
import android.graphics.Bitmap
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.Segmenter
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.tasks.await
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

class SegmentationEngine(private val context: Context) {

    private val streamSegmenter: Segmenter by lazy {
        Segmentation.getClient(
            SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.STREAM_MODE)
                .enableRawSizeMask()
                .build()
        )
    }

    private val stillFallbackSegmenter: Segmenter by lazy {
        Segmentation.getClient(
            SelfieSegmenterOptions.Builder()
                .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
                .enableRawSizeMask()
                .build()
        )
    }

    private val subjectSegmenter: SubjectSegmenter by lazy {
        SubjectSegmentation.getClient(
            SubjectSegmenterOptions.Builder()
                .enableForegroundConfidenceMask()
                .build()
        )
    }

    @Volatile
    private var subjectModuleReady: Boolean? = null

    suspend fun warmUpSubjectModule() {
        runCatching {
            val client = ModuleInstall.getClient(context)
            val resp = client.areModulesAvailable(subjectSegmenter).await()
            subjectModuleReady = resp.areModulesAvailable()
            if (subjectModuleReady == false) {
                val request = com.google.android.gms.common.moduleinstall.ModuleInstallRequest.newBuilder()
                    .addApi(subjectSegmenter)
                    .build()
                client.installModules(request).await()
                subjectModuleReady = true
            }
        }.onFailure {
            subjectModuleReady = false
        }
    }

    suspend fun segmentLiveNv21(
        nv21Bytes: ByteArray,
        width: Int,
        height: Int,
        rotationDegrees: Int
    ): MaskBufferData? {
        return runCatching {
            val image = InputImage.fromByteArray(
                nv21Bytes,
                width,
                height,
                rotationDegrees,
                InputImage.IMAGE_FORMAT_NV21
            )
            val mask = streamSegmenter.process(image).await()
            // Flip/store upright buffer matching image coordinates
            val raw = MaskTextureHelper.fromFloatByteBuffer(mask.buffer, mask.width, mask.height)
            flipMaskVerticallyForGl(raw)
        }.getOrNull()
    }

    suspend fun segmentStillBitmap(uprightBitmap: Bitmap): MaskBufferData? {
        val proxy = scaleDownForMl(uprightBitmap, maxEdge = 768)
        val input = InputImage.fromBitmap(proxy, 0)

        val useSubject = subjectModuleReady ?: run {
            warmUpSubjectModule()
            subjectModuleReady == true
        }

        val result = if (useSubject) {
            runCatching {
                val res = subjectSegmenter.process(input).await()
                val buf = res.foregroundConfidenceMask ?: return@runCatching null
                val raw = MaskTextureHelper.fromFloatBuffer(buf, proxy.width, proxy.height)
                flipMaskVerticallyForGl(raw)
            }.getOrNull()
        } else null

        val finalMask = result ?: runCatching {
            val mask = stillFallbackSegmenter.process(input).await()
            val raw = MaskTextureHelper.fromFloatByteBuffer(mask.buffer, mask.width, mask.height)
            flipMaskVerticallyForGl(raw)
        }.getOrNull()

        if (proxy !== uprightBitmap) proxy.recycle()
        return finalMask
    }

    private fun scaleDownForMl(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxEdge) return bitmap
        val scale = maxEdge.toFloat() / longest.toFloat()
        val nw = (bitmap.width * scale).roundToInt().coerceAtLeast(64)
        val nh = (bitmap.height * scale).roundToInt().coerceAtLeast(64)
        return Bitmap.createScaledBitmap(bitmap, nw, nh, true)
    }

    // OpenGL FBO UV y=0 is bottom while Bitmap y=0 is top
    private fun flipMaskVerticallyForGl(src: MaskBufferData): MaskBufferData {
        val w = src.width
        val h = src.height
        val dst = ByteBuffer.allocateDirect(w * h)
        val row = ByteArray(w)
        for (y in 0 until h) {
            val srcY = h - 1 - y
            src.bytes.position(srcY * w)
            src.bytes.get(row, 0, w)
            dst.put(row)
        }
        dst.position(0)
        return MaskBufferData(w, h, dst)
    }

    fun release() {
        runCatching { streamSegmenter.close() }
        runCatching { stillFallbackSegmenter.close() }
        runCatching { subjectSegmenter.close() }
    }
}
