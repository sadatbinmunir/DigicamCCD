package com.silverccd.camera.gl

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import com.silverccd.camera.camera.OrientationHelper
import com.silverccd.camera.domain.model.DevelopParameters
import com.silverccd.camera.ml.MaskBufferData
import com.silverccd.camera.ml.MaskTextureHelper
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs

class ViewfinderGlView(
    context: Context,
    private val onSurfaceTextureReady: (SurfaceTexture) -> Unit,
    private val onTapFocus: (normX: Float, normY: Float) -> Unit,
    private val onPinchZoom: (scaleFactor: Float) -> Unit = {},
    private val onDragEvDelta: (evDelta: Float) -> Unit = {}
) : GLSurfaceView(context) {

    data class VideoFrameGlExtras(
        val maskTexId: Int = 0,
        val hasMask: Boolean = false,
        val pipTexId: Int = 0,
        val hasPip: Boolean = false
    )

    @Volatile
    var glRendererInfo: String = "GLES 3.0"
        private set

    @Volatile
    var glMaxTextureSize: Int = 4096
        private set

    @Volatile
    private var paramsSnapshot: DevelopParameters = DevelopParameters()

    @Volatile
    private var lcdSimEnabled: Boolean = false

    @Volatile
    private var liveIso: Int = 100

    @Volatile
    private var digitalZoomCrop: Float = 1.0f

    @Volatile
    private var streamWidth: Int = 1280

    @Volatile
    private var streamHeight: Int = 960

    @Volatile
    private var pendingMask: MaskBufferData? = null

    @Volatile
    private var pendingPipBitmap: Bitmap? = null

    @Volatile
    private var videoFrameListener: ((oesTexId: Int, texMatrix: FloatArray, timestampNs: Long, extras: VideoFrameGlExtras) -> Unit)? = null

    private var surfaceTexture: SurfaceTexture? = null
    private var oesTexId: Int = 0
    private var liveMaskTexId: Int = 0
    private var livePipTexId: Int = 0
    private var hasUploadedMask: Boolean = false
    private var hasUploadedPip: Boolean = false

    private var pipeline: CyberShaderPipeline? = null
    private var viewWidth: Int = 1
    private var viewHeight: Int = 1
    private val texMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private var frameAvailable = false

    @Volatile
    private var clearPipRequested: Boolean = false

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var didPinch = false
    private var didDragEv = false

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                didPinch = true
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                onPinchZoom(detector.scaleFactor)
                return true
            }
        }
    )

    init {
        setEGLContextClientVersion(3)
        setRenderer(ViewfinderRenderer())
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun updateRenderState(
        params: DevelopParameters,
        lcdSimulation: Boolean,
        iso: Int,
        zoomCrop: Float
    ) {
        paramsSnapshot = params
        lcdSimEnabled = lcdSimulation
        liveIso = iso
        digitalZoomCrop = zoomCrop
        requestRender()
    }

    fun setStreamDimensions(width: Int, height: Int) {
        streamWidth = width.coerceAtLeast(1)
        streamHeight = height.coerceAtLeast(1)
    }

    fun submitLiveMask(mask: MaskBufferData) {
        pendingMask = mask
        requestRender()
    }

    fun submitLivePipBitmap(bmp: Bitmap) {
        val old = pendingPipBitmap
        pendingPipBitmap = bmp
        if (old != null && old !== bmp && !old.isRecycled) {
            old.recycle()
        }
        requestRender()
    }

    fun clearPip() {
        val old = pendingPipBitmap
        pendingPipBitmap = null
        if (old != null && !old.isRecycled) old.recycle()
        clearPipRequested = true
        requestRender()
    }

    fun setVideoFrameHook(hook: ((oesTexId: Int, texMatrix: FloatArray, timestampNs: Long, extras: VideoFrameGlExtras) -> Unit)?) {
        videoFrameListener = hook
    }

    fun getSharedEglContext(): android.opengl.EGLContext = EGL14.eglGetCurrentContext()

    fun getSurfaceTexture(): SurfaceTexture? = surfaceTexture

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastY = event.y
                didPinch = false
                didDragEv = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                didPinch = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!didPinch && !scaleDetector.isInProgress && event.pointerCount == 1 && height > 0) {
                    val dyTotal = event.y - downY
                    val dxTotal = event.x - downX
                    if (didDragEv || (abs(dyTotal) > touchSlop * 1.8f && abs(dyTotal) > abs(dxTotal) * 1.3f)) {
                        didDragEv = true
                        val deltaEv = -(event.y - lastY) / (height * 0.36f) * 4.0f
                        if (abs(deltaEv) > 0.005f) {
                            onDragEvDelta(deltaEv)
                        }
                        lastY = event.y
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!didPinch && !didDragEv && width > 0 && height > 0) {
                    onTapFocus(
                        (event.x / width.toFloat()).coerceIn(0f, 1f),
                        (event.y / height.toFloat()).coerceIn(0f, 1f)
                    )
                    performClick()
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onPause() {
        super.onPause()
        queueEvent {
            pipeline?.release()
            pipeline = null
            if (liveMaskTexId != 0) {
                GLES30.glDeleteTextures(1, intArrayOf(liveMaskTexId), 0)
                liveMaskTexId = 0
                hasUploadedMask = false
            }
            if (livePipTexId != 0) {
                GLES30.glDeleteTextures(1, intArrayOf(livePipTexId), 0)
                livePipTexId = 0
                hasUploadedPip = false
            }
        }
    }

    private inner class ViewfinderRenderer : Renderer {
        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            glRendererInfo = GLES30.glGetString(GLES30.GL_RENDERER)?.takeIf { it.isNotBlank() } ?: "GLES 3.0"
            val maxTex = IntArray(1)
            GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, maxTex, 0)
            if (maxTex[0] > 0) {
                glMaxTextureSize = maxTex[0]
            }
            pipeline = CyberShaderPipeline(context, enableOesInput = true)
            oesTexId = GlFrameBufferPool.createExternalOesTexture()
            surfaceTexture?.release()
            surfaceTexture = SurfaceTexture(oesTexId).apply {
                setOnFrameAvailableListener {
                    frameAvailable = true
                    requestRender()
                }
            }
            post {
                surfaceTexture?.let(onSurfaceTextureReady)
            }
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            viewWidth = width.coerceAtLeast(1)
            viewHeight = height.coerceAtLeast(1)
        }

        override fun onDrawFrame(gl: GL10?) {
            val st = surfaceTexture ?: return
            val pipe = pipeline ?: return
            val hadNewFrame = frameAvailable
            if (hadNewFrame) {
                runCatching {
                    st.updateTexImage()
                    st.getTransformMatrix(texMatrix)
                }
                frameAvailable = false
            }

            var uploadedExtras = false
            pendingMask?.let { mask ->
                liveMaskTexId = MaskTextureHelper.uploadR8Texture(liveMaskTexId, mask)
                hasUploadedMask = true
                pendingMask = null
                uploadedExtras = true
            }

            if (clearPipRequested) {
                hasUploadedPip = false
                clearPipRequested = false
            }

            pendingPipBitmap?.let { bmp ->
                if (livePipTexId == 0) {
                    val ids = IntArray(1)
                    GLES30.glGenTextures(1, ids, 0)
                    livePipTexId = ids[0]
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, livePipTexId)
                    GLES30.glTexParameteri(
                        GLES30.GL_TEXTURE_2D,
                        GLES30.GL_TEXTURE_MIN_FILTER,
                        GLES30.GL_LINEAR
                    )
                    GLES30.glTexParameteri(
                        GLES30.GL_TEXTURE_2D,
                        GLES30.GL_TEXTURE_MAG_FILTER,
                        GLES30.GL_LINEAR
                    )
                }
                if (!bmp.isRecycled) {
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, livePipTexId)
                    GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
                    hasUploadedPip = true
                    bmp.recycle()
                    uploadedExtras = true
                }
                pendingPipBitmap = null
            }

            if (hadNewFrame) {
                val listener = videoFrameListener
                if (listener != null) {
                    if (uploadedExtras) GLES30.glFlush()
                    listener.invoke(
                        oesTexId,
                        texMatrix.copyOf(),
                        st.timestamp,
                        VideoFrameGlExtras(
                            maskTexId = liveMaskTexId,
                            hasMask = hasUploadedMask,
                            pipTexId = livePipTexId,
                            hasPip = hasUploadedPip
                        )
                    )
                }
            }

            // Compute portrait upright aspect (height/width since camera sensor is typically landscape)
            val sourcePortraitAspect = streamHeight.toFloat() / streamWidth.toFloat()
            val targetAspect = viewWidth.toFloat() / viewHeight.toFloat()
            val mvp = OrientationHelper.buildAspectCropMvpMatrix(sourcePortraitAspect, targetAspect)

            val input = PipelineInputTextures(
                inputKind = 0,
                sourceWidth = streamWidth,
                sourceHeight = streamHeight,
                oesTexId = oesTexId,
                maskTexId = liveMaskTexId,
                hasMask = hasUploadedMask,
                pipTexId = livePipTexId,
                hasPipFrame = hasUploadedPip,
                texMatrix = texMatrix,
                mvpMatrix = mvp
            )

            pipe.render(
                targetFboId = 0,
                outputWidth = viewWidth,
                outputHeight = viewHeight,
                input = input,
                params = paramsSnapshot,
                iso = liveIso,
                isLcdPreview = lcdSimEnabled,
                flipYForBitmapReadback = false,
                timestampMs = System.currentTimeMillis(),
                digitalZoomCrop = digitalZoomCrop
            )
        }
    }
}
