package com.silverccd.camera.gl

import android.opengl.GLES11Ext
import android.opengl.GLES30
import kotlin.math.max

data class FboTarget(
    val fboId: Int,
    val textureId: Int,
    val width: Int,
    val height: Int
)

class GlFrameBufferPool {

    private var pingA: FboTarget? = null
    private var pingB: FboTarget? = null
    private var bloomA: FboTarget? = null
    private var bloomB: FboTarget? = null

    val maxTextureSize: Int by lazy {
        val maxTex = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, maxTex, 0)
        maxTex[0].coerceAtLeast(2048)
    }

    private val supportsFloatColorBuffer: Boolean by lazy {
        val exts = GLES30.glGetString(GLES30.GL_EXTENSIONS).orEmpty()
        exts.contains("GL_EXT_color_buffer_float") || exts.contains("GL_EXT_color_buffer_half_float")
    }

    fun ensureSize(width: Int, height: Int) {
        val clampedW = width.coerceAtMost(maxTextureSize).coerceAtLeast(16)
        val clampedH = height.coerceAtMost(maxTextureSize).coerceAtLeast(16)
        if (pingA?.width == clampedW && pingA?.height == clampedH) return

        release()

        val useFloat = supportsFloatColorBuffer
        pingA = createFbo(clampedW, clampedH, useFloat)
        pingB = createFbo(clampedW, clampedH, useFloat)

        val bw = max(clampedW / 4, 16)
        val bh = max(clampedH / 4, 16)
        bloomA = createFbo(bw, bh, useFloat)
        bloomB = createFbo(bw, bh, useFloat)
    }

    fun primaryA(): FboTarget = pingA ?: error("FBO pool not initialized")
    fun primaryB(): FboTarget = pingB ?: error("FBO pool not initialized")
    fun bloomA(): FboTarget = bloomA ?: error("Bloom FBO not initialized")
    fun bloomB(): FboTarget = bloomB ?: error("Bloom FBO not initialized")

    private fun createFbo(width: Int, height: Int, useFloat: Boolean): FboTarget {
        val texIds = IntArray(1)
        val fboIds = IntArray(1)
        GLES30.glGenTextures(1, texIds, 0)
        GLES30.glGenFramebuffers(1, fboIds, 0)

        val tex = texIds[0]
        val fbo = fboIds[0]

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        val internalFormat = if (useFloat) GLES30.GL_RGBA16F else GLES30.GL_RGBA8
        val type = if (useFloat) GLES30.GL_HALF_FLOAT else GLES30.GL_UNSIGNED_BYTE
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, internalFormat,
            width, height, 0, GLES30.GL_RGBA, type, null
        )

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, tex, 0
        )

        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE && useFloat) {
            // Fallback immediately to RGBA8 if half-float FBO is rejected by driver
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8,
                width, height, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
            )
            GLES30.glFramebufferTexture2D(
                GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
                GLES30.GL_TEXTURE_2D, tex, 0
            )
        }

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return FboTarget(fbo, tex, width, height)
    }

    fun release() {
        listOfNotNull(pingA, pingB, bloomA, bloomB).forEach { target ->
            GLES30.glDeleteFramebuffers(1, intArrayOf(target.fboId), 0)
            GLES30.glDeleteTextures(1, intArrayOf(target.textureId), 0)
        }
        pingA = null
        pingB = null
        bloomA = null
        bloomB = null
    }

    companion object {
        fun createExternalOesTexture(): Int {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, ids[0])
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            return ids[0]
        }
    }
}
