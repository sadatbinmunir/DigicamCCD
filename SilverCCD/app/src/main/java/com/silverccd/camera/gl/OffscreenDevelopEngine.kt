package com.silverccd.camera.gl

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.GLUtils
import com.silverccd.camera.camera.CapturedFramePayload
import com.silverccd.camera.camera.OrientationHelper
import com.silverccd.camera.domain.model.DevelopParameters
import com.silverccd.camera.domain.model.ImageSizePreset
import com.silverccd.camera.domain.model.RawCaptureMetadata
import com.silverccd.camera.ml.MaskBufferData
import com.silverccd.camera.ml.MaskTextureHelper
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import kotlin.math.roundToInt

class OffscreenDevelopEngine(private val context: Context) {

    private val glDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SilverCcdOffscreenGL")
    }.asCoroutineDispatcher()

    private var eglCore: EglCore? = null
    private var pbufferSurface: EGLSurface? = null
    private var pipeline: CyberShaderPipeline? = null

    suspend fun developCapturedFrame(
        payload: CapturedFramePayload,
        params: DevelopParameters,
        mask: MaskBufferData?,
        pipBitmap: Bitmap?,
        timestampMs: Long,
        digitalZoomCrop: Float = 1.0f,
        previewCapMaxEdge: Int? = null
    ): Bitmap = withContext(glDispatcher) {
        ensureGlContext()
        val pipe = pipeline!!

        val uprightW = if (payload.rotationDegrees == 90 || payload.rotationDegrees == 270) payload.height else payload.width
        val uprightH = if (payload.rotationDegrees == 90 || payload.rotationDegrees == 270) payload.width else payload.height

        val (targetW, targetH) = computeExportDimensions(
            sourceW = uprightW,
            sourceH = uprightH,
            preset = params.imageSize,
            maxTex = pipe.maxTextureSize(),
            previewCap = previewCapMaxEdge
        )

        val texMatrix = OrientationHelper.buildUprightBufferTexMatrix(
            rotationDegrees = payload.rotationDegrees,
            mirrorHorizontal = payload.isFrontFacing,
            flipVerticalForTopDownBuffer = true
        )
        val mvpMatrix = OrientationHelper.buildAspectCropMvpMatrix(
            sourceAspect = uprightW.toFloat() / uprightH.toFloat(),
            targetAspect = targetW.toFloat() / targetH.toFloat()
        )

        var rawTex = 0
        var yTex = 0
        var uTex = 0
        var vTex = 0
        var maskTex = 0
        var pipTex = 0

        try {
            if (payload.isRaw) {
                rawTex = uploadRaw16Texture(payload.width, payload.height, payload.rowStride, payload.data)
            } else {
                yTex = uploadR8Plane(payload.width, payload.height, payload.data)
                uTex = uploadR8Plane(payload.width / 2, payload.height / 2, payload.yuvU ?: ByteArray(0))
                vTex = uploadR8Plane(payload.width / 2, payload.height / 2, payload.yuvV ?: ByteArray(0))
            }

            if (mask != null) {
                maskTex = MaskTextureHelper.uploadR8Texture(0, mask)
            }
            if (pipBitmap != null) {
                pipTex = uploadRgbaBitmap(pipBitmap)
            }

            val input = PipelineInputTextures(
                inputKind = if (payload.isRaw) 1 else 2,
                sourceWidth = payload.width,
                sourceHeight = payload.height,
                rawTexId = rawTex,
                yTexId = yTex,
                uTexId = uTex,
                vTexId = vTex,
                maskTexId = maskTex,
                hasMask = mask != null,
                pipTexId = pipTex,
                hasPipFrame = pipBitmap != null,
                texMatrix = texMatrix,
                mvpMatrix = mvpMatrix,
                rawMetadata = payload.rawMetadata
            )

            renderAndReadbackBitmap(
                pipe = pipe,
                outW = targetW,
                outH = targetH,
                input = input,
                params = params,
                iso = payload.iso,
                timestampMs = timestampMs,
                digitalZoomCrop = digitalZoomCrop
            )
        } finally {
            deleteTextures(rawTex, yTex, uTex, vTex, maskTex, pipTex)
        }
    }

    suspend fun developBitmap(
        sourceBitmap: Bitmap,
        params: DevelopParameters,
        mask: MaskBufferData?,
        pipBitmap: Bitmap?,
        timestampMs: Long,
        previewCapMaxEdge: Int? = null,
        preserveSourceAspect: Boolean = false
    ): Bitmap = withContext(glDispatcher) {
        ensureGlContext()
        val pipe = pipeline!!

        val (targetW, targetH) = computeExportDimensions(
            sourceW = sourceBitmap.width,
            sourceH = sourceBitmap.height,
            preset = params.imageSize,
            maxTex = pipe.maxTextureSize(),
            previewCap = previewCapMaxEdge,
            preserveSourceAspect = preserveSourceAspect
        )

        val texMatrix = OrientationHelper.buildUprightBufferTexMatrix(
            rotationDegrees = 0,
            mirrorHorizontal = false,
            flipVerticalForTopDownBuffer = true
        )
        val mvpMatrix = OrientationHelper.buildAspectCropMvpMatrix(
            sourceAspect = sourceBitmap.width.toFloat() / sourceBitmap.height.toFloat(),
            targetAspect = targetW.toFloat() / targetH.toFloat()
        )

        var rgbaTex = 0
        var maskTex = 0
        var pipTex = 0
        try {
            rgbaTex = uploadRgbaBitmap(sourceBitmap)
            if (mask != null) maskTex = MaskTextureHelper.uploadR8Texture(0, mask)
            if (pipBitmap != null) pipTex = uploadRgbaBitmap(pipBitmap)

            val input = PipelineInputTextures(
                inputKind = 3,
                sourceWidth = sourceBitmap.width,
                sourceHeight = sourceBitmap.height,
                rgbaTexId = rgbaTex,
                maskTexId = maskTex,
                hasMask = mask != null,
                pipTexId = pipTex,
                hasPipFrame = pipBitmap != null,
                texMatrix = texMatrix,
                mvpMatrix = mvpMatrix
            )

            renderAndReadbackBitmap(
                pipe = pipe,
                outW = targetW,
                outH = targetH,
                input = input,
                params = params,
                iso = 200,
                timestampMs = timestampMs,
                digitalZoomCrop = 1.0f
            )
        } finally {
            deleteTextures(rgbaTex, maskTex, pipTex)
        }
    }

    private fun renderAndReadbackBitmap(
        pipe: CyberShaderPipeline,
        outW: Int,
        outH: Int,
        input: PipelineInputTextures,
        params: DevelopParameters,
        iso: Int,
        timestampMs: Long,
        digitalZoomCrop: Float
    ): Bitmap {
        // Render into temporary readback FBO sized exactly to outW x outH
        val fboIds = IntArray(1)
        val texIds = IntArray(1)
        GLES30.glGenFramebuffers(1, fboIds, 0)
        GLES30.glGenTextures(1, texIds, 0)
        val outFbo = fboIds[0]
        val outTex = texIds[0]

        try {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, outTex)
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8,
                outW, outH, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
            )
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, outFbo)
            GLES30.glFramebufferTexture2D(
                GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
                GLES30.GL_TEXTURE_2D, outTex, 0
            )

            pipe.render(
                targetFboId = outFbo,
                outputWidth = outW,
                outputHeight = outH,
                input = input,
                params = params,
                iso = iso,
                isLcdPreview = false,
                flipYForBitmapReadback = true,
                timestampMs = timestampMs,
                digitalZoomCrop = digitalZoomCrop
            )

            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, outFbo)
            GLES30.glFinish()
            val pixelBuf = ByteBuffer.allocateDirect(outW * outH * 4).order(ByteOrder.nativeOrder())
            GLES30.glReadPixels(0, 0, outW, outH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pixelBuf)
            pixelBuf.rewind()

            val outBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            outBmp.copyPixelsFromBuffer(pixelBuf)
            return outBmp
        } finally {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            GLES30.glDeleteFramebuffers(1, intArrayOf(outFbo), 0)
            GLES30.glDeleteTextures(1, intArrayOf(outTex), 0)
        }
    }

    private fun computeExportDimensions(
        sourceW: Int,
        sourceH: Int,
        preset: ImageSizePreset,
        maxTex: Int,
        previewCap: Int?,
        preserveSourceAspect: Boolean = false
    ): Pair<Int, Int> {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val ramCap = if (memInfo.lowMemory || memInfo.availMem < 600L * 1024L * 1024L) 3072 else 4608
        val hardMax = minOf(maxTex, ramCap, previewCap ?: 4608)

        if (preserveSourceAspect) {
            val scale = minOf(1f, hardMax.toFloat() / maxOf(sourceW, sourceH).toFloat())
            val w = ((sourceW * scale).roundToInt() and 0xFFFE).coerceAtLeast(64)
            val h = ((sourceH * scale).roundToInt() and 0xFFFE).coerceAtLeast(64)
            return w to h
        }

        val isLandscapeSource = sourceW >= sourceH
        val targetAspect = if (isLandscapeSource) preset.aspectRatio else (1f / preset.aspectRatio)
        val baseLong = maxOf(preset.exportWidth, preset.exportHeight).coerceAtMost(hardMax)

        val outW: Int
        val outH: Int
        if (isLandscapeSource) {
            outW = baseLong
            outH = (baseLong / targetAspect).roundToInt()
        } else {
            outH = baseLong
            outW = (baseLong * targetAspect).roundToInt()
        }
        return (outW and 0xFFFE).coerceAtLeast(64) to (outH and 0xFFFE).coerceAtLeast(64)
    }

    private fun uploadRaw16Texture(w: Int, h: Int, rowStride: Int, bytes: ByteArray): Int {
        val texId = genTex()
        val buf = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply {
            put(bytes)
            position(0)
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        val unpackRowLen = (rowStride / 2).coerceAtLeast(w)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, unpackRowLen)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R16UI,
            w, h, 0, GLES30.GL_RED_INTEGER, GLES30.GL_UNSIGNED_SHORT, buf
        )
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ROW_LENGTH, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return texId
    }

    private fun uploadR8Plane(w: Int, h: Int, bytes: ByteArray): Int {
        val texId = genTex()
        val expected = w * h
        val buf = ByteBuffer.allocateDirect(expected).order(ByteOrder.nativeOrder()).apply {
            if (bytes.size >= expected) put(bytes, 0, expected) else put(bytes)
            position(0)
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 1)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_R8,
            w, h, 0, GLES30.GL_RED, GLES30.GL_UNSIGNED_BYTE, buf
        )
        GLES30.glPixelStorei(GLES30.GL_UNPACK_ALIGNMENT, 4)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return texId
    }

    private fun uploadRgbaBitmap(bitmap: Bitmap): Int {
        val texId = genTex()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return texId
    }

    private fun genTex(): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        return ids[0]
    }

    private fun deleteTextures(vararg ids: Int) {
        val valid = ids.filter { it != 0 }.toIntArray()
        if (valid.isNotEmpty()) GLES30.glDeleteTextures(valid.size, valid, 0)
    }

    private fun ensureGlContext() {
        if (eglCore == null) {
            val core = EglCore(recordable = false)
            val surf = core.createPbufferSurface(1, 1)
            core.makeCurrent(surf)
            eglCore = core
            pbufferSurface = surf
            pipeline = CyberShaderPipeline(context, enableOesInput = false)
        } else {
            eglCore?.makeCurrent(pbufferSurface!!)
        }
    }

    fun release() {
        glDispatcher.close()
        pipeline?.release()
        pipeline = null
        pbufferSurface?.let { eglCore?.destroySurface(it) }
        eglCore?.release()
        eglCore = null
    }
}
