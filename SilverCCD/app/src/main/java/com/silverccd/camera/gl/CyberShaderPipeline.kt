package com.silverccd.camera.gl

import android.content.Context
import android.opengl.GLES11Ext
import android.opengl.GLES30
import android.opengl.Matrix
import com.silverccd.camera.R
import com.silverccd.camera.domain.model.CameraModelSpec
import com.silverccd.camera.domain.model.CaptureMode
import com.silverccd.camera.domain.model.DevelopParameters
import com.silverccd.camera.domain.model.LensAccessory
import com.silverccd.camera.domain.model.PictureEffect
import com.silverccd.camera.domain.model.RawCaptureMetadata
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

data class PipelineInputTextures(
    val inputKind: Int, // 0=OES, 1=RAW16, 2=YUV420, 3=RGBA8
    val sourceWidth: Int,
    val sourceHeight: Int,
    val oesTexId: Int = 0,
    val rawTexId: Int = 0,
    val yTexId: Int = 0,
    val uTexId: Int = 0,
    val vTexId: Int = 0,
    val rgbaTexId: Int = 0,
    val maskTexId: Int = 0,
    val hasMask: Boolean = false,
    val pipTexId: Int = 0,
    val hasPipFrame: Boolean = false,
    val texMatrix: FloatArray = FloatArray(16).apply { Matrix.setIdentityM(this, 0) },
    val mvpMatrix: FloatArray = FloatArray(16).apply { Matrix.setIdentityM(this, 0) },
    val rawMetadata: RawCaptureMetadata? = null
)

class CyberShaderPipeline(
    context: Context,
    enableOesInput: Boolean
) {
    private val quadVertices: FloatBuffer = ByteBuffer.allocateDirect(16 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(
                floatArrayOf(
                    // x, y, u, v
                    -1f, -1f, 0f, 0f,
                    1f, -1f, 1f, 0f,
                    -1f, 1f, 0f, 1f,
                    1f, 1f, 1f, 1f
                )
            )
            position(0)
        }

    private val vaoId: Int
    private val vboId: Int

    private val passInput: GlShaderProgram
    private val passBokeh: GlShaderProgram
    private val passBloomExtract: GlShaderProgram
    private val passGaussianBlur: GlShaderProgram
    private val passLutOptics: GlShaderProgram
    private val passCcdGrainNr: GlShaderProgram
    private val passPipDateStamp: GlShaderProgram

    private val fboPool = GlFrameBufferPool()
    private val lutLoader = Lut3dLoader()
    private val dateAtlasTexId: Int = DateStampAtlasGenerator.uploadAtlasTexture()
    private val identityMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }

    init {
        val defines = if (enableOesInput) listOf("USE_OES_INPUT") else emptyList()
        passInput = GlShaderProgram(context, R.raw.pass_vertex, R.raw.pass_input_demosaic, defines)
        passBokeh = GlShaderProgram(context, R.raw.pass_vertex, R.raw.pass_bokeh)
        passBloomExtract = GlShaderProgram(context, R.raw.pass_vertex, R.raw.pass_bloom_extract)
        passGaussianBlur = GlShaderProgram(context, R.raw.pass_vertex, R.raw.pass_gaussian_blur)
        passLutOptics = GlShaderProgram(context, R.raw.pass_vertex, R.raw.pass_lut_optics)
        passCcdGrainNr = GlShaderProgram(context, R.raw.pass_vertex, R.raw.pass_ccd_grain_nr)
        passPipDateStamp = GlShaderProgram(context, R.raw.pass_vertex, R.raw.pass_pip_datestamp)

        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)
        vaoId = vaos[0]
        vboId = vbos[0]

        GLES30.glBindVertexArray(vaoId)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, 16 * 4, quadVertices, GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 16, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, 16, 8)
        GLES30.glBindVertexArray(0)
    }

    fun maxTextureSize(): Int = fboPool.maxTextureSize

    fun render(
        targetFboId: Int,
        outputWidth: Int,
        outputHeight: Int,
        input: PipelineInputTextures,
        params: DevelopParameters,
        iso: Int,
        isLcdPreview: Boolean,
        flipYForBitmapReadback: Boolean,
        timestampMs: Long,
        digitalZoomCrop: Float = 1.0f
    ) {
        fboPool.ensureSize(outputWidth, outputHeight)
        val fboA = fboPool.primaryA()
        val fboB = fboPool.primaryB()
        val bloomA = fboPool.bloomA()
        val bloomB = fboPool.bloomB()

        val w = fboA.width
        val h = fboA.height
        val texelX = 1f / w
        val texelY = 1f / h

        // --- PASS 0: Input / Demosaic -> fboA ---
        bindFbo(fboA.fboId, w, h)
        passInput.use()
        passInput.setMat4("uMvpMatrix", input.mvpMatrix)
        passInput.setMat4("uTexMatrix", input.texMatrix)
        passInput.setInt("uInputKind", input.inputKind)
        passInput.setVec2("uSourceSize", input.sourceWidth.toFloat(), input.sourceHeight.toFloat())
        passInput.setFloat("uZoomCropScale", digitalZoomCrop.coerceAtLeast(1.0f))

        val teleSoftness = if (params.cameraModel == CameraModelSpec.DSC_W690 &&
            params.zoomRatio > params.cameraModel.teleSoftnessStartZoom
        ) {
            ((params.zoomRatio - 6.0f) / 4.0f).coerceIn(0f, 1f) * 0.42f
        } else 0f
        passInput.setFloat("uTeleSoftness", teleSoftness)

        val meta = input.rawMetadata
        if (meta != null) {
            passInput.setInt("uCfaPattern", meta.cfaPattern)
            passInput.setVec4(
                "uBlackLevel",
                meta.blackLevel.getOrElse(0) { 64f },
                meta.blackLevel.getOrElse(1) { 64f },
                meta.blackLevel.getOrElse(2) { 64f },
                meta.blackLevel.getOrElse(3) { 64f }
            )
            passInput.setFloat("uWhiteLevel", meta.whiteLevel)
            passInput.setVec3(
                "uWbGains",
                meta.wbGains.getOrElse(0) { 1.8f },
                meta.wbGains.getOrElse(1) { 1.0f },
                meta.wbGains.getOrElse(2) { 1.5f }
            )
            passInput.setMat3("uColorMatrix", meta.colorMatrix.toFloatArray())
        } else {
            passInput.setInt("uCfaPattern", 0)
            passInput.setVec4("uBlackLevel", 0f, 0f, 0f, 0f)
            passInput.setFloat("uWhiteLevel", 1023f)
            passInput.setVec3("uWbGains", 1f, 1f, 1f)
            passInput.setMat3("uColorMatrix", floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f))
        }

        passInput.setFloat("uHighlightShoulder", 0.72f)
        passInput.setFloat("uShadowCrush", params.shadowCrush)
        val isFlash = params.captureMode == CaptureMode.FLASH
        passInput.setInt("uFlashMode", if (isFlash) 1 else 0)
        passInput.setFloat("uFlashFalloffStrength", 1.0f)
        passInput.setInt("uHasMask", if (input.hasMask) 1 else 0)

        if (input.oesTexId != 0) bindOes(0, input.oesTexId, passInput, "uOesTex")
        if (input.rawTexId != 0) bind2D(1, input.rawTexId, passInput, "uRawTex")
        if (input.yTexId != 0) bind2D(2, input.yTexId, passInput, "uYTex")
        if (input.uTexId != 0) bind2D(3, input.uTexId, passInput, "uUTex")
        if (input.vTexId != 0) bind2D(4, input.vTexId, passInput, "uVTex")
        if (input.rgbaTexId != 0) bind2D(5, input.rgbaTexId, passInput, "uRgbaTex")
        if (input.maskTexId != 0) bind2D(6, input.maskTexId, passInput, "uMaskTex")
        drawQuad()

        // --- PASS 1: CyberFusion Depth-Guided Bokeh or Miniature Tilt-Shift (fboA -> fboB) ---
        var current = fboA
        var scratch = fboB
        val isMiniature = params.pictureEffect == PictureEffect.MINIATURE
        val fusionBokehRadius = if (params.captureMode == CaptureMode.CYBERFUSION && input.hasMask && params.bokehRadius > 0.1f) {
            params.bokehRadius * (w / 1080f).coerceAtLeast(0.75f)
        } else 0f
        val miniatureRadius = if (isMiniature) 18.0f * (w / 1080f).coerceAtLeast(0.75f) else 0f
        val scaledBokehRadius = maxOf(fusionBokehRadius, miniatureRadius)

        if (scaledBokehRadius > 0.1f) {
            bindFbo(scratch.fboId, w, h)
            passBokeh.use()
            passBokeh.setMat4("uMvpMatrix", identityMatrix)
            passBokeh.setMat4("uTexMatrix", identityMatrix)
            bind2D(0, current.textureId, passBokeh, "uMainTex")
            bind2D(1, input.maskTexId, passBokeh, "uMaskTex")
            passBokeh.setVec2("uTexelSize", texelX, texelY)
            passBokeh.setFloat("uBokehRadius", scaledBokehRadius)
            passBokeh.setFloat("uMaskFeather", 0.08f)
            passBokeh.setFloat("uBokehSpecularBoost", if (isMiniature && fusionBokehRadius <= 0.1f) 0.25f else 0.85f)
            passBokeh.setInt("uMiniatureMode", if (isMiniature && fusionBokehRadius <= 0.1f) 1 else 0)
            passBokeh.setFloat("uMiniatureBandCenter", 0.5f)
            drawQuad()
            current = scratch
            scratch = fboA
        }

        // --- PASS 2: Quarter-Res Bloom, Starburst & CCD Vertical Charge Smear ---
        val starburst = params.lensAccessory == LensAccessory.STARBURST_4PT
        val hasBloomPass = params.highlightBloom > 0.005f ||
            starburst ||
            params.ccdSmear > 0.005f ||
            params.pictureEffect == PictureEffect.SOFT_HIGH_KEY
        if (hasBloomPass) {
            bindFbo(bloomA.fboId, bloomA.width, bloomA.height)
            passBloomExtract.use()
            passBloomExtract.setMat4("uMvpMatrix", identityMatrix)
            passBloomExtract.setMat4("uTexMatrix", identityMatrix)
            bind2D(0, current.textureId, passBloomExtract, "uMainTex")
            passBloomExtract.setVec2("uTexelSize", 1f / bloomA.width, 1f / bloomA.height)
            passBloomExtract.setFloat("uBloomThreshold", 0.85f)
            passBloomExtract.setInt("uStarburstEnabled", if (starburst) 1 else 0)
            passBloomExtract.setFloat("uStarburstIntensity", 1.15f)
            passBloomExtract.setFloat("uSmearIntensity", params.ccdSmear.coerceIn(0f, 1f))
            drawQuad()

            // Horizontal blur: bloomA -> bloomB
            bindFbo(bloomB.fboId, bloomB.width, bloomB.height)
            passGaussianBlur.use()
            passGaussianBlur.setMat4("uMvpMatrix", identityMatrix)
            passGaussianBlur.setMat4("uTexMatrix", identityMatrix)
            bind2D(0, bloomA.textureId, passGaussianBlur, "uInputTex")
            passGaussianBlur.setVec2("uDirection", 1f, 0f)
            passGaussianBlur.setVec2("uTexelSize", 1f / bloomA.width, 1f / bloomA.height)
            passGaussianBlur.setFloat("uBlurRadius", if (params.ccdSmear > 0.1f) 1.3f else 2.2f)
            drawQuad()

            // Vertical blur: bloomB -> bloomA
            bindFbo(bloomA.fboId, bloomA.width, bloomA.height)
            passGaussianBlur.setVec2("uDirection", 0f, 1f)
            passGaussianBlur.setFloat("uBlurRadius", 2.2f)
            bind2D(0, bloomB.textureId, passGaussianBlur, "uInputTex")
            drawQuad()
        }

        // --- PASS 3: 3D LUT, 25mm Optics, Split Flash WB, Picture Effects, LCD Sim ---
        bindFbo(scratch.fboId, w, h)
        passLutOptics.use()
        passLutOptics.setMat4("uMvpMatrix", identityMatrix)
        passLutOptics.setMat4("uTexMatrix", identityMatrix)
        bind2D(0, current.textureId, passLutOptics, "uMainTex")
        bind2D(1, bloomA.textureId, passLutOptics, "uBloomTex")

        val lutProfile = when {
            params.pictureEffect == PictureEffect.TOY_CAMERA -> LutProfile.TOY_CAMERA
            isFlash -> LutProfile.FLASH_SPLIT
            params.cameraModel == CameraModelSpec.DSC_W650 -> LutProfile.W650_DAYLIGHT
            params.cameraModel == CameraModelSpec.DSC_T99 -> LutProfile.T99_ZEISS
            params.cameraModel == CameraModelSpec.DSC_HX9V -> LutProfile.HX9V_GOLDEN
            else -> LutProfile.W690_DAYLIGHT
        }
        val lutTex = lutLoader.getOrCreate(lutProfile)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_3D, lutTex)
        passLutOptics.setInt("uLut3dTex", 2)
        if (input.maskTexId != 0) bind2D(3, input.maskTexId, passLutOptics, "uMaskTex")

        val activeBloom = when {
            params.pictureEffect == PictureEffect.SOFT_HIGH_KEY -> maxOf(params.highlightBloom, 0.26f)
            params.ccdSmear > 0.01f -> maxOf(params.highlightBloom, params.ccdSmear * 0.55f)
            else -> params.highlightBloom
        }
        passLutOptics.setFloat("uBloomIntensity", activeBloom)
        passLutOptics.setFloat("uBarrelDistortion", -0.055f)
        passLutOptics.setFloat(
            "uFisheyeStrength",
            if (params.lensAccessory == LensAccessory.WIDE_FISHEYE) -0.45f else 0f
        )
        passLutOptics.setVec2("uCaStrength", 0.012f, -0.014f)
        passLutOptics.setFloat("uVignetteStrength", params.vignette)

        passLutOptics.setInt("uFlashMode", if (isFlash) 1 else 0)
        passLutOptics.setFloat("uFlashCoolness", params.flashCoolness)
        passLutOptics.setInt("uHasMask", if (input.hasMask) 1 else 0)
        when (params.lensAccessory) {
            LensAccessory.FLASH_GEL_AMBER -> {
                passLutOptics.setVec3("uFlashGelColor", 1.25f, 0.88f, 0.55f)
                passLutOptics.setFloat("uFlashGelMix", 0.55f)
            }
            LensAccessory.FLASH_GEL_ROSE -> {
                passLutOptics.setVec3("uFlashGelColor", 1.24f, 0.72f, 0.96f)
                passLutOptics.setFloat("uFlashGelMix", 0.55f)
            }
            LensAccessory.FLASH_GEL_CYAN -> {
                passLutOptics.setVec3("uFlashGelColor", 0.65f, 1.08f, 1.28f)
                passLutOptics.setFloat("uFlashGelMix", 0.55f)
            }
            else -> {
                passLutOptics.setVec3("uFlashGelColor", 1f, 1f, 1f)
                passLutOptics.setFloat("uFlashGelMix", 0f)
            }
        }

        passLutOptics.setInt("uPictureEffect", params.pictureEffect.shaderIndex)
        passLutOptics.setFloat("uLutMix", 0.92f)
        passLutOptics.setFloat("uContrastBoost", params.cameraModel.baseContrast)
        passLutOptics.setFloat("uWarmthBias", params.cameraModel.warmthBias)
        passLutOptics.setInt("uIsLcdPreview", if (isLcdPreview) 1 else 0)
        passLutOptics.setVec2("uResolution", w.toFloat(), h.toFloat())
        drawQuad()
        val postLut = scratch
        scratch = current
        current = postLut

        // --- PASS 4: CCD Grain & BIONZ Bilateral NR ---
        bindFbo(scratch.fboId, w, h)
        passCcdGrainNr.use()
        passCcdGrainNr.setMat4("uMvpMatrix", identityMatrix)
        passCcdGrainNr.setMat4("uTexMatrix", identityMatrix)
        bind2D(0, current.textureId, passCcdGrainNr, "uMainTex")
        passCcdGrainNr.setVec2("uTexelSize", texelX, texelY)
        passCcdGrainNr.setFloat("uIsoValue", iso.toFloat().coerceAtLeast(100f))
        val effectiveGrain = if (params.pictureEffect == PictureEffect.RICH_MONOCHROME) {
            (params.ccdGrain + 0.08f).coerceAtMost(0.75f)
        } else {
            params.ccdGrain
        }
        passCcdGrainNr.setFloat("uGrainAmount", effectiveGrain)
        passCcdGrainNr.setFloat("uShadowGrainBoost", if (isFlash) 1.35f else 0.35f)
        passCcdGrainNr.setFloat("uNrStrength", if (isFlash) 0.45f else 0.18f)
        passCcdGrainNr.setFloat("uSeed", ((timestampMs % 10000L) / 100f))
        drawQuad()
        current = scratch

        // --- PASS 5: Dual-Cam PiP & Orange Date/Time Stamp -> Target Surface ---
        bindFbo(targetFboId, outputWidth, outputHeight)
        passPipDateStamp.use()
        passPipDateStamp.setMat4("uMvpMatrix", identityMatrix)
        passPipDateStamp.setMat4("uTexMatrix", identityMatrix)
        bind2D(0, current.textureId, passPipDateStamp, "uMainTex")
        if (input.pipTexId != 0) bind2D(1, input.pipTexId, passPipDateStamp, "uPipTex")
        bind2D(2, dateAtlasTexId, passPipDateStamp, "uDateAtlasTex")

        passPipDateStamp.setInt("uFlipY", if (flipYForBitmapReadback) 1 else 0)
        passPipDateStamp.setInt("uPipEnabled", if (params.pipEnabled && input.hasPipFrame) 1 else 0)
        passPipDateStamp.setVec4("uPipRect", 0.04f, 0.70f, 0.26f, 0.26f)

        val (digits, count) = DateStampAtlasGenerator.encodeTimestamp(
            params.dateStampMode,
            params.dateStampYear,
            timestampMs
        )
        passPipDateStamp.setInt("uDateMode", params.dateStampMode.ordinal)
        passPipDateStamp.setIntArray("uDateChars", digits)
        passPipDateStamp.setInt("uDateCharCount", count)
        passPipDateStamp.setVec3("uDateColor", 1.0f, 0.56f, 0.12f)
        drawQuad()
    }

    private fun bindFbo(fboId: Int, width: Int, height: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fboId)
        GLES30.glViewport(0, 0, width, height)
    }

    private fun bindOes(unit: Int, texId: Int, program: GlShaderProgram, uniformName: String) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        program.setInt(uniformName, unit)
    }

    private fun bind2D(unit: Int, texId: Int, program: GlShaderProgram, uniformName: String) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texId)
        program.setInt(uniformName, unit)
    }

    private fun drawQuad() {
        GLES30.glBindVertexArray(vaoId)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glBindVertexArray(0)
    }

    fun release() {
        passInput.release()
        passBokeh.release()
        passBloomExtract.release()
        passGaussianBlur.release()
        passLutOptics.release()
        passCcdGrainNr.release()
        passPipDateStamp.release()
        fboPool.release()
        lutLoader.release()
        GLES30.glDeleteTextures(1, intArrayOf(dateAtlasTexId), 0)
        GLES30.glDeleteBuffers(1, intArrayOf(vboId), 0)
        GLES30.glDeleteVertexArrays(1, intArrayOf(vaoId), 0)
    }
}
