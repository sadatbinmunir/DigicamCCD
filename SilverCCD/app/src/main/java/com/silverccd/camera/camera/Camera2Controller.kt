package com.silverccd.camera.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.silverccd.camera.domain.model.CaptureMode
import com.silverccd.camera.domain.model.ProExposureSettings
import com.silverccd.camera.domain.model.RawCaptureMetadata
import com.silverccd.camera.domain.model.SceneDetectionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import kotlin.math.roundToInt

data class CapturedFramePayload(
    val isRaw: Boolean,
    val width: Int,
    val height: Int,
    val rowStride: Int,
    val data: ByteArray,
    val yuvU: ByteArray? = null,
    val yuvV: ByteArray? = null,
    val yuvUPlaneRowStride: Int = 0,
    val yuvUVPixelStride: Int = 0,
    val iso: Int,
    val exposureNs: Long,
    val focalLengthMm: Float,
    val rawMetadata: RawCaptureMetadata?,
    val rotationDegrees: Int,
    val isFrontFacing: Boolean = false
)

class Camera2Controller(
    context: Context,
    private val hardwareProfile: CameraHardwareProfile,
    private val onAnalysisYuvFrame: (nv21: ByteArray, width: Int, height: Int, rotationDeg: Int, isFrontFacing: Boolean) -> Unit,
    private val onSceneInferred: (SceneDetectionType) -> Unit,
    private val onLivePipBitmap: (Bitmap) -> Unit = {}
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val cameraThread = HandlerThread("SilverCcdCamera2").apply { start() }
    private val cameraHandler = Handler(cameraThread.looper)
    private val callbackExecutor = Executors.newSingleThreadExecutor()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val stateMutex = Mutex()

    private val sceneAnalyzer = SceneHeuristicAnalyzer()

    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var stillRawReader: ImageReader? = null
    private var stillYuvReader: ImageReader? = null
    private var analysisYuvReader: ImageReader? = null

    private var activeCameraId: String = hardwareProfile.backMainId
    private var activePhysicalTeleId: String? = null
    private var useFrontCamera: Boolean = false
    private var pipEnabled: Boolean = false
    private var proExposure: ProExposureSettings = ProExposureSettings()
    private var currentZoomRatio: Float = 1.0f
    private var currentMode: CaptureMode = CaptureMode.DAYLIGHT
    private var torchEnabled: Boolean = false
    private var evCompensationSteps: Int = 0
    private var currentDeviceRotationDeg: Int = 0
    private var lastPipFrameMs: Long = 0L
    private var lastPipJpegMs: Long = 0L
    private var lastFaceMeterMs: Long = 0L

    @Volatile
    private var lastCaptureResult: TotalCaptureResult? = null

    @Volatile
    private var pendingCaptureDeferred: CompletableDeferred<CapturedFramePayload>? = null

    @Volatile
    private var pendingAfDeferred: CompletableDeferred<Boolean>? = null

    @Volatile
    private var pendingAePrecaptureDeferred: CompletableDeferred<Boolean>? = null

    private val _liveIso = MutableStateFlow(100)
    val liveIso: StateFlow<Int> = _liveIso.asStateFlow()

    private val _liveExposureNs = MutableStateFlow(16_666_666L)
    val liveExposureNs: StateFlow<Long> = _liveExposureNs.asStateFlow()

    private val _hardwareZoomApplied = MutableStateFlow(1.0f)
    val hardwareZoomApplied: StateFlow<Float> = _hardwareZoomApplied.asStateFlow()

    // Front camera concurrent or sequential PiP capture
    private var pipCameraDevice: CameraDevice? = null
    private var pipSession: CameraCaptureSession? = null
    private var pipReader: ImageReader? = null

    @Volatile
    var latestPipYuvFrame: ByteArray? = null
        private set

    fun updateDeviceOrientation(degrees: Int) {
        currentDeviceRotationDeg = OrientationHelper.snapToRightAngle(degrees)
    }

    fun getCurrentCharacteristics(): CameraCharacteristics {
        return cameraManager.getCameraCharacteristics(activeCameraId)
    }

    fun openForPreview(
        surfaceTexture: SurfaceTexture,
        mode: CaptureMode,
        zoomRatio: Float
    ) {
        scope.launch {
            stateMutex.withLock {
                currentMode = mode
                currentZoomRatio = zoomRatio
                closeInternalLocked()

                surfaceTexture.setDefaultBufferSize(
                    hardwareProfile.previewSize.width,
                    hardwareProfile.previewSize.height
                )
                previewSurface = Surface(surfaceTexture)

                val targetId = resolveCameraIdForMode(mode)
                activeCameraId = targetId.first
                activePhysicalTeleId = targetId.second

                openCameraLocked(activeCameraId)
                createSessionLocked()
            }
        }
    }

    fun isUsingFrontCamera(): Boolean = useFrontCamera

    fun setFrontCamera(
        surfaceTexture: SurfaceTexture,
        front: Boolean,
        mode: CaptureMode,
        zoomRatio: Float
    ) {
        if (hardwareProfile.frontCameraId == null) return
        if (useFrontCamera == front) return
        useFrontCamera = front
        torchEnabled = false
        openForPreview(surfaceTexture, mode, zoomRatio)
    }

    fun setProExposure(settings: ProExposureSettings) {
        proExposure = settings
        scope.launch {
            stateMutex.withLock {
                updateRepeatingPreviewLocked()
            }
        }
    }

    fun setPipEnabled(
        enabled: Boolean
    ) {
        if (pipEnabled == enabled) return
        pipEnabled = enabled
        scope.launch {
            stateMutex.withLock {
                if (!enabled) {
                    closePipLocked()
                    latestPipYuvFrame = null
                } else if (hardwareProfile.supportsConcurrentDualCam && !useFrontCamera && hardwareProfile.frontCameraId != null) {
                    openConcurrentPipLocked(hardwareProfile.frontCameraId)
                }
            }
        }
    }

    fun setFaceMeteringRegion(normX: Float, normY: Float) {
        val now = System.currentTimeMillis()
        if (now - lastFaceMeterMs < 1200L) return
        lastFaceMeterMs = now
        scope.launch {
            stateMutex.withLock {
                val session = captureSession ?: return@withLock
                val device = cameraDevice ?: return@withLock
                val chars = cameraManager.getCameraCharacteristics(activeCameraId)
                val activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return@withLock
                val cx = (normX.coerceIn(0f, 1f) * activeArray.width()).toInt()
                val cy = (normY.coerceIn(0f, 1f) * activeArray.height()).toInt()
                val half = (activeArray.width() * 0.10f).toInt().coerceAtLeast(48)
                val rect = Rect(
                    (cx - half).coerceIn(0, activeArray.width() - 1),
                    (cy - half).coerceIn(0, activeArray.height() - 1),
                    (cx + half).coerceIn(1, activeArray.width()),
                    (cy + half).coerceAtLeast(1).coerceAtMost(activeArray.height())
                )
                val meter = arrayOf(MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX - 150))
                val builder = buildBasePreviewRequestLocked(device) ?: return@withLock
                builder.set(CaptureRequest.CONTROL_AF_REGIONS, meter)
                builder.set(CaptureRequest.CONTROL_AE_REGIONS, meter)
                runCatching { session.setRepeatingRequest(builder.build(), captureCallback, cameraHandler) }
            }
        }
    }

    fun blinkTorchOnce() {
        if (useFrontCamera || !hardwareProfile.hasFlash) return
        scope.launch {
            stateMutex.withLock {
                val device = cameraDevice ?: return@withLock
                val session = captureSession ?: return@withLock
                val onBuilder = buildBasePreviewRequestLocked(device) ?: return@withLock
                onBuilder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
                runCatching { session.setRepeatingRequest(onBuilder.build(), captureCallback, cameraHandler) }
            }
            delay(85L)
            stateMutex.withLock {
                updateRepeatingPreviewLocked()
            }
        }
    }

    fun switchMode(surfaceTexture: SurfaceTexture, newMode: CaptureMode, zoomRatio: Float) {
        val neededTarget = resolveCameraIdForMode(newMode)
        val needsReopen = neededTarget.first != activeCameraId || neededTarget.second != activePhysicalTeleId
        currentMode = newMode
        currentZoomRatio = zoomRatio
        if (needsReopen) {
            openForPreview(surfaceTexture, newMode, zoomRatio)
        } else {
            scope.launch {
                stateMutex.withLock {
                    updateRepeatingPreviewLocked()
                }
            }
        }
    }

    fun setZoom(zoomRatio: Float): Float {
        currentZoomRatio = zoomRatio
        val hwMax = hardwareProfile.zoomRatioRange?.upper ?: hardwareProfile.maxDigitalZoom
        val hwApplied = zoomRatio.coerceIn(1.0f, hwMax)
        _hardwareZoomApplied.value = hwApplied
        scope.launch {
            stateMutex.withLock {
                updateRepeatingPreviewLocked()
            }
        }
        return (zoomRatio / hwApplied).coerceAtLeast(1.0f)
    }

    fun setTorch(enabled: Boolean) {
        torchEnabled = enabled
        scope.launch {
            stateMutex.withLock {
                updateRepeatingPreviewLocked()
            }
        }
    }

    fun setEvOffset(evBiasStops: Float) {
        val chars = getCurrentCharacteristics()
        val step = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0.333f
        val range = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val rawSteps = (evBiasStops / step).roundToInt()
        evCompensationSteps = if (range != null) rawSteps.coerceIn(range.lower, range.upper) else rawSteps
        scope.launch {
            stateMutex.withLock {
                updateRepeatingPreviewLocked()
            }
        }
    }

    fun triggerTapToFocus(normX: Float, normY: Float, onLocked: (Boolean) -> Unit) {
        scope.launch {
            val afWaiter = stateMutex.withLock {
                val session = captureSession ?: return@withLock null
                val device = cameraDevice ?: return@withLock null
                val chars = cameraManager.getCameraCharacteristics(activeCameraId)
                val activeArray = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return@withLock null

                val cx = (normX.coerceIn(0f, 1f) * activeArray.width()).toInt()
                val cy = (normY.coerceIn(0f, 1f) * activeArray.height()).toInt()
                val half = (activeArray.width() * 0.08f).toInt().coerceAtLeast(48)
                val rect = Rect(
                    (cx - half).coerceIn(0, activeArray.width() - 1),
                    (cy - half).coerceIn(0, activeArray.height() - 1),
                    (cx + half).coerceIn(1, activeArray.width()),
                    (cy + half).coerceIn(1, activeArray.height())
                )
                val meter = arrayOf(MeteringRectangle(rect, MeteringRectangle.METERING_WEIGHT_MAX - 100))

                val triggerBuilder = buildBasePreviewRequestLocked(device) ?: return@withLock null
                triggerBuilder.set(CaptureRequest.CONTROL_AF_REGIONS, meter)
                triggerBuilder.set(CaptureRequest.CONTROL_AE_REGIONS, meter)
                triggerBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                triggerBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)

                val waiter = CompletableDeferred<Boolean>()
                pendingAfDeferred?.cancel()
                pendingAfDeferred = waiter
                val sent = runCatching {
                    session.capture(triggerBuilder.build(), captureCallback, cameraHandler)
                }.isSuccess
                if (!sent) {
                    if (pendingAfDeferred === waiter) pendingAfDeferred = null
                    null
                } else {
                    waiter
                }
            }
            if (afWaiter == null) {
                onLocked(false)
                return@launch
            }
            val result = try {
                withTimeoutOrNull(1100L) { afWaiter.await() } ?: true
            } catch (ce: CancellationException) {
                if (!isActive) throw ce
                false
            } finally {
                if (pendingAfDeferred === afWaiter) pendingAfDeferred = null
            }
            onLocked(result)
        }
    }

    suspend fun captureSingleFrame(evOverrideStops: Float? = null): CapturedFramePayload? = stateMutex.withLock {
        captureSingleFrameLocked(evOverrideStops = evOverrideStops, allowModePrecapture = true)
    }

    suspend fun captureBurstPayloads(
        count: Int,
        delayMs: Long = 50L
    ): List<CapturedFramePayload> {
        val safeCount = count.coerceAtLeast(0)
        if (safeCount == 0) return emptyList()
        val frames = ArrayList<CapturedFramePayload>(safeCount)
        for (i in 0 until safeCount) {
            val frame = stateMutex.withLock {
                captureSingleFrameLocked(evOverrideStops = null, allowModePrecapture = false)
            } ?: break
            frames.add(frame)
            if (i < safeCount - 1 && delayMs > 0L) {
                delay(delayMs)
            }
        }
        return frames
    }

    private suspend fun captureSingleFrameLocked(
        evOverrideStops: Float?,
        allowModePrecapture: Boolean
    ): CapturedFramePayload? {
        val device = cameraDevice ?: return null
        val session = captureSession ?: return null
        val chars = cameraManager.getCameraCharacteristics(activeCameraId)
        val isFront = useFrontCamera && hardwareProfile.frontCameraId != null

        if (allowModePrecapture && currentMode == CaptureMode.FLASH && !isFront && evOverrideStops == null) {
            runFlashPreCaptureSequenceLocked(device, session, chars)
        } else if (allowModePrecapture && currentMode == CaptureMode.CYBERFUSION && evOverrideStops == null) {
            // Brief AF settle for portrait sharpness
            val afBuilder = buildBasePreviewRequestLocked(device)
            if (afBuilder != null) {
                afBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                val afDef = CompletableDeferred<Boolean>()
                pendingAfDeferred?.cancel()
                pendingAfDeferred = afDef
                val sent = runCatching {
                    session.capture(afBuilder.build(), captureCallback, cameraHandler)
                }.isSuccess
                if (sent) {
                    try {
                        withTimeoutOrNull(850L) { afDef.await() }
                    } catch (ce: CancellationException) {
                        if (!currentCoroutineContext().isActive) throw ce
                    }
                }
                if (pendingAfDeferred === afDef) pendingAfDeferred = null
            }
        }

        val useRaw = !isFront && hardwareProfile.supportsRawSensor && stillRawReader != null &&
            activePhysicalTeleId == null // logical physical tele stream prefers YUV on most OEMs
        val targetSurface = if (useRaw) stillRawReader!!.surface else stillYuvReader!!.surface

        val captureBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
            addTarget(targetSurface)
            applyAntiHdrControls(this, chars)
            applyZoomToBuilder(this, chars)

            when {
                evOverrideStops != null -> {
                    val step = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0.333f
                    val steps = (evOverrideStops / step).roundToInt() + evCompensationSteps
                    val range = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                    set(
                        CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                        if (range != null) steps.coerceIn(range.lower, range.upper) else steps
                    )
                    set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }
                currentMode == CaptureMode.PRO_MANUAL && proExposure.isManual -> {
                    applyManualExposureToBuilder(this, chars)
                    set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }
                currentMode == CaptureMode.DAYLIGHT -> {
                    val step = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0.333f
                    val plus03 = (0.3f / step).roundToInt() + evCompensationSteps
                    val range = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                    set(
                        CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                        if (range != null) plus03.coerceIn(range.lower, range.upper) else plus03
                    )
                    set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }
                allowModePrecapture && currentMode == CaptureMode.FLASH && !isFront -> {
                    val lastExp = lastCaptureResult?.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 16_666_666L
                    if (lastExp > 16_666_666L) {
                        // Lock fast shutter (1/80s) to freeze motion and kill warm ambient spill
                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                        val expRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
                        val fastExp = if (expRange != null) 12_500_000L.coerceIn(expRange.lower, expRange.upper) else 12_500_000L
                        val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
                        val curIso = lastCaptureResult?.get(CaptureResult.SENSOR_SENSITIVITY) ?: 400
                        val clampedIso = if (isoRange != null) curIso.coerceIn(isoRange.lower, isoRange.upper.coerceAtMost(1600)) else curIso
                        set(CaptureRequest.SENSOR_EXPOSURE_TIME, fastExp)
                        set(CaptureRequest.SENSOR_SENSITIVITY, clampedIso)
                    } else {
                        set(CaptureRequest.CONTROL_AE_LOCK, true)
                    }
                    if (hardwareProfile.hasFlash) {
                        set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_SINGLE)
                    }
                }
                else -> {
                    set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, evCompensationSteps)
                    set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }
            }
        }

        val deferred = CompletableDeferred<CapturedFramePayload>()
        pendingCaptureDeferred?.cancel()
        pendingCaptureDeferred = deferred
        runCatching {
            session.capture(captureBuilder.build(), captureCallback, cameraHandler)
        }.onFailure {
            if (pendingCaptureDeferred === deferred) pendingCaptureDeferred = null
            return null
        }

        val payload = try {
            withTimeoutOrNull(4000L) { deferred.await() }
        } catch (ce: CancellationException) {
            if (!currentCoroutineContext().isActive) throw ce
            null
        } finally {
            if (pendingCaptureDeferred === deferred) pendingCaptureDeferred = null
        }

        // Restore repeating preview (unlock AE/AF & reset flash)
        updateRepeatingPreviewLocked()
        return payload
    }

    private suspend fun runFlashPreCaptureSequenceLocked(
        device: CameraDevice,
        session: CameraCaptureSession,
        chars: CameraCharacteristics
    ) {
        val step = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0.333f
        val minus17 = (-1.7f / step).roundToInt()
        val range = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val clampedEv = if (range != null) minus17.coerceIn(range.lower, range.upper) else minus17

        val preBuilder = buildBasePreviewRequestLocked(device) ?: return
        preBuilder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, clampedEv)
        preBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
        preBuilder.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_START)

        val afDef = CompletableDeferred<Boolean>()
        val aeDef = CompletableDeferred<Boolean>()
        pendingAfDeferred?.cancel()
        pendingAePrecaptureDeferred?.cancel()
        pendingAfDeferred = afDef
        pendingAePrecaptureDeferred = aeDef

        val sent = runCatching {
            session.capture(preBuilder.build(), captureCallback, cameraHandler)
        }.isSuccess
        if (sent) {
            try {
                withTimeoutOrNull(900L) { afDef.await() }
            } catch (ce: CancellationException) {
                if (!currentCoroutineContext().isActive) throw ce
            }
            try {
                withTimeoutOrNull(1200L) { aeDef.await() }
            } catch (ce: CancellationException) {
                if (!currentCoroutineContext().isActive) throw ce
            }
        }
        if (pendingAfDeferred === afDef) pendingAfDeferred = null
        if (pendingAePrecaptureDeferred === aeDef) pendingAePrecaptureDeferred = null
    }

    fun closeCamera() {
        scope.launch {
            stateMutex.withLock {
                closeInternalLocked()
            }
        }
    }

    fun release() {
        closeCamera()
        cameraThread.quitSafely()
        callbackExecutor.shutdown()
    }

    private fun resolveCameraIdForMode(mode: CaptureMode): Pair<String, String?> {
        if (useFrontCamera && hardwareProfile.frontCameraId != null) {
            return hardwareProfile.frontCameraId to null
        }
        if (mode == CaptureMode.CYBERFUSION) {
            hardwareProfile.directTeleId?.let { return it to null }
            hardwareProfile.logicalPhysicalTeleId?.let { return hardwareProfile.backMainId to it }
        }
        return hardwareProfile.backMainId to null
    }

    @SuppressLint("MissingPermission")
    private suspend fun openCameraLocked(cameraId: String) {
        val opened = CompletableDeferred<CameraDevice?>()
        cameraManager.openCamera(
            cameraId,
            object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    opened.complete(camera)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    if (cameraDevice === camera) cancelPendingDeferreds()
                    camera.close()
                    if (!opened.isCompleted) opened.complete(null)
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    if (cameraDevice === camera) cancelPendingDeferreds()
                    camera.close()
                    if (!opened.isCompleted) opened.complete(null)
                }
            },
            cameraHandler
        )
        cameraDevice = opened.await()
    }

    private suspend fun createSessionLocked() {
        val device = cameraDevice ?: return
        val preview = previewSurface ?: return
        val chars = cameraManager.getCameraCharacteristics(activeCameraId)
        val sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val isFront = useFrontCamera && hardwareProfile.frontCameraId != null

        stillYuvReader?.close()
        stillRawReader?.close()
        analysisYuvReader?.close()

        val yuvSize = if (isFront) hardwareProfile.frontYuvStillSize else hardwareProfile.yuvStillSize
        stillYuvReader = ImageReader.newInstance(yuvSize.width, yuvSize.height, ImageFormat.YUV_420_888, 2).apply {
            setOnImageAvailableListener({ reader ->
                val img = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                img.use { image ->
                    handleStillImage(image, isRaw = false, sensorOrientation = sensorOrientation, isFrontFacing = isFront)
                }
            }, cameraHandler)
        }

        if (!isFront && hardwareProfile.supportsRawSensor && hardwareProfile.rawSize != null && activePhysicalTeleId == null) {
            val rs = hardwareProfile.rawSize
            stillRawReader = ImageReader.newInstance(rs.width, rs.height, ImageFormat.RAW_SENSOR, 2).apply {
                setOnImageAvailableListener({ reader ->
                    val img = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                    img.use { image ->
                        handleStillImage(image, isRaw = true, sensorOrientation = sensorOrientation, isFrontFacing = false)
                    }
                }, cameraHandler)
            }
        }

        val includeAnalysis = hardwareProfile.hardwareLevel != CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY
        if (includeAnalysis) {
            analysisYuvReader = ImageReader.newInstance(480, 360, ImageFormat.YUV_420_888, 2).apply {
                setOnImageAvailableListener({ reader ->
                    val img = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                    img.use { image ->
                        val nv21 = yuv420ToNv21(image)
                        val rot = OrientationHelper.computeCaptureRotationDegrees(
                            sensorOrientation, currentDeviceRotationDeg, isFront
                        )
                        onAnalysisYuvFrame(nv21, image.width, image.height, rot, isFront)
                    }
                }, cameraHandler)
            }
        }

        val outputs = mutableListOf<Surface>(preview, stillYuvReader!!.surface)
        stillRawReader?.let { outputs.add(it.surface) }
        analysisYuvReader?.let { outputs.add(it.surface) }

        val sessionDeferred = CompletableDeferred<CameraCaptureSession?>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val configs = outputs.map { surface ->
                OutputConfiguration(surface).apply {
                    if (activePhysicalTeleId != null) {
                        runCatching { setPhysicalCameraId(activePhysicalTeleId) }
                    }
                }
            }
            val sc = SessionConfiguration(
                SessionConfiguration.SESSION_REGULAR,
                configs,
                callbackExecutor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        sessionDeferred.complete(session)
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        sessionDeferred.complete(null)
                    }
                }
            )
            device.createCaptureSession(sc)
        } else {
            @Suppress("DEPRECATION")
            device.createCaptureSession(
                outputs,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        sessionDeferred.complete(session)
                    }

                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        sessionDeferred.complete(null)
                    }
                },
                cameraHandler
            )
        }

        captureSession = sessionDeferred.await()
        updateRepeatingPreviewLocked()
        if (pipEnabled && hardwareProfile.supportsConcurrentDualCam && !isFront && hardwareProfile.frontCameraId != null) {
            openConcurrentPipLocked(hardwareProfile.frontCameraId)
        }
    }

    private fun updateRepeatingPreviewLocked() {
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val builder = buildBasePreviewRequestLocked(device) ?: return
        runCatching {
            session.setRepeatingRequest(builder.build(), captureCallback, cameraHandler)
        }.onFailure {
            Log.w("SilverCCD", "Repeating request failed: ${it.message}")
        }
    }

    private fun buildBasePreviewRequestLocked(device: CameraDevice): CaptureRequest.Builder? {
        val preview = previewSurface ?: return null
        val chars = cameraManager.getCameraCharacteristics(activeCameraId)
        return device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(preview)
            analysisYuvReader?.surface?.let { addTarget(it) }
            applyAntiHdrControls(this, chars)
            applyZoomToBuilder(this, chars)

            if (currentMode == CaptureMode.PRO_MANUAL && proExposure.isManual) {
                applyManualExposureToBuilder(this, chars)
            } else {
                val step = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0.333f
                val modeBias = when (currentMode) {
                    CaptureMode.DAYLIGHT -> (0.3f / step).roundToInt()
                    CaptureMode.FLASH -> (-1.7f / step).roundToInt()
                    else -> 0
                }
                val range = chars.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
                val totalEv = modeBias + evCompensationSteps
                set(
                    CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                    if (range != null) totalEv.coerceIn(range.lower, range.upper) else totalEv
                )
            }

            set(
                CaptureRequest.FLASH_MODE,
                if (torchEnabled && currentMode == CaptureMode.VIDEO_720P && hardwareProfile.hasFlash && !useFrontCamera) {
                    CaptureRequest.FLASH_MODE_TORCH
                } else {
                    CaptureRequest.FLASH_MODE_OFF
                }
            )
        }
    }

    private fun applyManualExposureToBuilder(builder: CaptureRequest.Builder, chars: CameraCharacteristics) {
        builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
        val isoRange = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        val expRange = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val clampedIso = if (isoRange != null) {
            proExposure.manualIso.coerceIn(isoRange.lower, isoRange.upper)
        } else proExposure.manualIso
        val clampedExp = if (expRange != null) {
            proExposure.manualShutterNs.coerceIn(expRange.lower, expRange.upper)
        } else proExposure.manualShutterNs
        builder.set(CaptureRequest.SENSOR_SENSITIVITY, clampedIso)
        builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, clampedExp)
    }

    private fun applyAntiHdrControls(builder: CaptureRequest.Builder, chars: CameraCharacteristics) {
        builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
        builder.set(CaptureRequest.CONTROL_SCENE_MODE, CaptureRequest.CONTROL_SCENE_MODE_DISABLED)
        builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.set(
                CaptureRequest.CONTROL_EXTENDED_SCENE_MODE,
                CaptureRequest.CONTROL_EXTENDED_SCENE_MODE_DISABLED
            )
        }
        val edgeModes = chars.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES) ?: IntArray(0)
        if (edgeModes.contains(CaptureRequest.EDGE_MODE_OFF)) {
            builder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_OFF)
        }
        val nrModes = chars.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: IntArray(0)
        when {
            nrModes.contains(CaptureRequest.NOISE_REDUCTION_MODE_OFF) ->
                builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_OFF)
            nrModes.contains(CaptureRequest.NOISE_REDUCTION_MODE_MINIMAL) ->
                builder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_MINIMAL)
        }
    }

    private fun applyZoomToBuilder(builder: CaptureRequest.Builder, chars: CameraCharacteristics) {
        val targetZoom = if (currentMode == CaptureMode.CYBERFUSION &&
            hardwareProfile.directTeleId == null &&
            hardwareProfile.logicalPhysicalTeleId == null
        ) {
            currentZoomRatio.coerceAtLeast(1.7f)
        } else {
            currentZoomRatio
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val zRange = chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            if (zRange != null) {
                val applied = targetZoom.coerceIn(zRange.lower, zRange.upper)
                builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, applied)
                _hardwareZoomApplied.value = applied
                return
            }
        }

        val active = chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
        val maxZoom = (chars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f).coerceAtLeast(1f)
        val applied = targetZoom.coerceIn(1f, maxZoom)
        _hardwareZoomApplied.value = applied
        val cropW = (active.width() / applied).toInt().coerceAtLeast(100)
        val cropH = (active.height() / applied).toInt().coerceAtLeast(100)
        val left = (active.width() - cropW) / 2
        val top = (active.height() - cropH) / 2
        builder.set(CaptureRequest.SCALER_CROP_REGION, Rect(left, top, left + cropW, top + cropH))
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureProgressed(
            session: CameraCaptureSession,
            request: CaptureRequest,
            partialResult: CaptureResult
        ) {
            checkTriggers(partialResult)
        }

        override fun onCaptureCompleted(
            session: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult
        ) {
            lastCaptureResult = result
            result.get(CaptureResult.SENSOR_SENSITIVITY)?.let { _liveIso.value = it }
            result.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { _liveExposureNs.value = it }
            checkTriggers(result)
            onSceneInferred(sceneAnalyzer.inferScene(result, false))
        }

        override fun onCaptureFailed(
            session: CameraCaptureSession,
            request: CaptureRequest,
            failure: CaptureFailure
        ) {
            pendingAfDeferred?.complete(false)
            pendingAePrecaptureDeferred?.complete(false)
        }

        private fun checkTriggers(res: CaptureResult) {
            val afState = res.get(CaptureResult.CONTROL_AF_STATE)
            if (pendingAfDeferred?.isCompleted == false && afState != null) {
                if (afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                    afState == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED ||
                    afState == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED
                ) {
                    pendingAfDeferred?.complete(afState != CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED)
                }
            }
            val aeState = res.get(CaptureResult.CONTROL_AE_STATE)
            if (pendingAePrecaptureDeferred?.isCompleted == false && aeState != null) {
                if (aeState == CaptureResult.CONTROL_AE_STATE_CONVERGED ||
                    aeState == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED ||
                    aeState == CaptureResult.CONTROL_AE_STATE_LOCKED
                ) {
                    pendingAePrecaptureDeferred?.complete(true)
                }
            }
        }
    }

    private fun handleStillImage(
        image: Image,
        isRaw: Boolean,
        sensorOrientation: Int,
        isFrontFacing: Boolean
    ) {
        val deferred = pendingCaptureDeferred ?: return
        val res = lastCaptureResult
        val chars = cameraManager.getCameraCharacteristics(activeCameraId)
        val rot = OrientationHelper.computeCaptureRotationDegrees(
            sensorOrientation, currentDeviceRotationDeg, isFrontFacing
        )
        val iso = res?.get(CaptureResult.SENSOR_SENSITIVITY) ?: 100
        val expNs = res?.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 16_666_666L
        val focal = res?.get(CaptureResult.LENS_FOCAL_LENGTH) ?: 4.5f

        val payload = if (isRaw) {
            val plane = image.planes[0]
            val buf = plane.buffer
            val bytes = ByteArray(buf.remaining())
            buf.get(bytes)
            val meta = extractRawMetadata(image.width, image.height, chars, res, sensorOrientation, rot)
            CapturedFramePayload(
                isRaw = true,
                width = image.width,
                height = image.height,
                rowStride = plane.rowStride,
                data = bytes,
                iso = iso,
                exposureNs = expNs,
                focalLengthMm = focal,
                rawMetadata = meta,
                rotationDegrees = rot,
                isFrontFacing = isFrontFacing
            )
        } else {
            val yPlane = image.planes[0]
            val uPlane = image.planes[1]
            val vPlane = image.planes[2]
            val yBytes = extractCompactPlane(yPlane.buffer, image.width, image.height, yPlane.rowStride, 1)
            val cw = image.width / 2
            val ch = image.height / 2
            val uBytes = extractCompactPlane(uPlane.buffer, cw, ch, uPlane.rowStride, uPlane.pixelStride)
            val vBytes = extractCompactPlane(vPlane.buffer, cw, ch, vPlane.rowStride, vPlane.pixelStride)
            CapturedFramePayload(
                isRaw = false,
                width = image.width,
                height = image.height,
                rowStride = image.width,
                data = yBytes,
                yuvU = uBytes,
                yuvV = vBytes,
                yuvUPlaneRowStride = cw,
                yuvUVPixelStride = 1,
                iso = iso,
                exposureNs = expNs,
                focalLengthMm = focal,
                rawMetadata = null,
                rotationDegrees = rot,
                isFrontFacing = isFrontFacing
            )
        }
        deferred.complete(payload)
    }

    private fun extractRawMetadata(
        w: Int,
        h: Int,
        chars: CameraCharacteristics,
        res: TotalCaptureResult?,
        sensorOrientation: Int,
        rot: Int
    ): RawCaptureMetadata {
        val cfa = chars.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)
            ?: CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB
        val blackRect = chars.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)
        val blackList = if (blackRect != null) {
            listOf(
                blackRect.getOffsetForIndex(0, 0).toFloat(),
                blackRect.getOffsetForIndex(1, 0).toFloat(),
                blackRect.getOffsetForIndex(0, 1).toFloat(),
                blackRect.getOffsetForIndex(1, 1).toFloat()
            )
        } else listOf(64f, 64f, 64f, 64f)

        val white = (res?.get(CaptureResult.SENSOR_DYNAMIC_WHITE_LEVEL)
            ?: chars.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL)
            ?: 1023).toFloat()

        val gains = res?.get(CaptureResult.COLOR_CORRECTION_GAINS)
        val wbList = if (gains != null) {
            listOf(gains.red, (gains.greenEven + gains.greenOdd) * 0.5f, gains.blue)
        } else listOf(1.85f, 1.0f, 1.55f)

        val ccm = res?.get(CaptureResult.COLOR_CORRECTION_TRANSFORM)
        val matList = if (ccm != null) {
            List(9) { idx -> ccm.getElement(idx % 3, idx / 3).toFloat() }
        } else {
            listOf(1.35f, -0.25f, -0.10f, -0.18f, 1.28f, -0.10f, -0.04f, -0.26f, 1.30f)
        }

        return RawCaptureMetadata(
            width = w,
            height = h,
            cfaPattern = cfa.coerceIn(0, 3),
            blackLevel = blackList,
            whiteLevel = white,
            wbGains = wbList,
            colorMatrix = matList,
            sensorOrientation = sensorOrientation,
            rotationDegrees = rot
        )
    }

    private fun extractPlaneRaw(buf: ByteBuffer): ByteArray {
        buf.rewind()
        val arr = ByteArray(buf.remaining())
        buf.get(arr)
        return arr
    }

    private fun extractCompactPlane(
        buf: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int
    ): ByteArray {
        buf.rewind()
        if (rowStride == width && pixelStride == 1 && buf.remaining() >= width * height) {
            val out = ByteArray(width * height)
            buf.get(out)
            return out
        }
        val out = ByteArray(width * height)
        val rowBuf = ByteArray(rowStride)
        for (y in 0 until height) {
            val toRead = rowStride.coerceAtMost(buf.remaining())
            buf.get(rowBuf, 0, toRead)
            for (x in 0 until width) {
                out[y * width + x] = rowBuf[x * pixelStride]
            }
        }
        return out
    }

    private fun yuv420ToNv21(image: Image): ByteArray {
        val w = image.width
        val h = image.height
        val nv21 = ByteArray(w * h + (w * h) / 2)
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yCompact = extractCompactPlane(yPlane.buffer, w, h, yPlane.rowStride, 1)
        System.arraycopy(yCompact, 0, nv21, 0, yCompact.size)

        val cw = w / 2
        val ch = h / 2
        val uBuf = uPlane.buffer.apply { rewind() }
        val vBuf = vPlane.buffer.apply { rewind() }
        val uRow = ByteArray(uPlane.rowStride)
        val vRow = ByteArray(vPlane.rowStride)
        var outIdx = w * h

        for (y in 0 until ch) {
            uBuf.get(uRow, 0, uPlane.rowStride.coerceAtMost(uBuf.remaining()))
            vBuf.get(vRow, 0, vPlane.rowStride.coerceAtMost(vBuf.remaining()))
            for (x in 0 until cw) {
                nv21[outIdx++] = vRow[x * vPlane.pixelStride]
                nv21[outIdx++] = uRow[x * uPlane.pixelStride]
            }
        }
        return nv21
    }

    private fun cancelPendingDeferreds() {
        pendingCaptureDeferred?.cancel()
        pendingCaptureDeferred = null
        pendingAfDeferred?.cancel()
        pendingAfDeferred = null
        pendingAePrecaptureDeferred?.cancel()
        pendingAePrecaptureDeferred = null
    }

    private fun closeInternalLocked() {
        cancelPendingDeferreds()
        runCatching { captureSession?.stopRepeating() }
        runCatching { captureSession?.close() }
        captureSession = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { previewSurface?.release() }
        previewSurface = null
        runCatching { stillRawReader?.close() }
        stillRawReader = null
        runCatching { stillYuvReader?.close() }
        stillYuvReader = null
        runCatching { analysisYuvReader?.close() }
        analysisYuvReader = null
        closePipLocked()
    }

    @SuppressLint("MissingPermission")
    fun captureSequentialPipFrame(onResult: (ByteArray?) -> Unit) {
        val frontId = hardwareProfile.frontCameraId ?: run {
            onResult(null)
            return
        }
        scope.launch {
            stateMutex.withLock {
                closeInternalLocked()
                val reader = ImageReader.newInstance(640, 480, ImageFormat.JPEG, 1)
                val jpegDeferred = CompletableDeferred<ByteArray?>()
                reader.setOnImageAvailableListener({ r ->
                    val img = r.acquireLatestImage()
                    val bytes = img?.use {
                        val b = it.planes[0].buffer
                        ByteArray(b.remaining()).also { arr -> b.get(arr) }
                    }
                    jpegDeferred.complete(bytes)
                }, cameraHandler)

                val opened = CompletableDeferred<CameraDevice?>()
                cameraManager.openCamera(frontId, object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) { opened.complete(camera) }
                    override fun onDisconnected(camera: CameraDevice) { camera.close(); opened.complete(null) }
                    override fun onError(camera: CameraDevice, error: Int) { camera.close(); opened.complete(null) }
                }, cameraHandler)
                val dev = opened.await()
                if (dev == null) {
                    reader.close()
                    onResult(null)
                    return@withLock
                }

                val sessDef = CompletableDeferred<CameraCaptureSession?>()
                @Suppress("DEPRECATION")
                dev.createCaptureSession(listOf(reader.surface), object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) { sessDef.complete(session) }
                    override fun onConfigureFailed(session: CameraCaptureSession) { sessDef.complete(null) }
                }, cameraHandler)
                val sess = sessDef.await()
                if (sess != null) {
                    val req = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                        addTarget(reader.surface)
                        val rot = OrientationHelper.computeCaptureRotationDegrees(
                            hardwareProfile.frontSensorOrientation,
                            currentDeviceRotationDeg,
                            isFrontFacing = true
                        )
                        set(CaptureRequest.JPEG_ORIENTATION, rot)
                    }
                    sess.capture(req.build(), null, cameraHandler)
                    val bytes = withTimeoutOrNull(2500L) { jpegDeferred.await() }
                    sess.close()
                    dev.close()
                    reader.close()
                    onResult(bytes)
                } else {
                    dev.close()
                    reader.close()
                    onResult(null)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun openConcurrentPipLocked(frontId: String) {
        closePipLocked()
        val opened = CompletableDeferred<CameraDevice?>()
        runCatching {
            cameraManager.openCamera(frontId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) { opened.complete(camera) }
                override fun onDisconnected(camera: CameraDevice) { camera.close(); if (!opened.isCompleted) opened.complete(null) }
                override fun onError(camera: CameraDevice, error: Int) { camera.close(); if (!opened.isCompleted) opened.complete(null) }
            }, cameraHandler)
        }.onFailure {
            if (!opened.isCompleted) opened.complete(null)
        }

        val dev = opened.await() ?: return
        pipCameraDevice = dev

        val reader = ImageReader.newInstance(320, 240, ImageFormat.YUV_420_888, 2).apply {
            setOnImageAvailableListener({ r ->
                val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                img.use { image ->
                    val now = System.currentTimeMillis()
                    if (now - lastPipFrameMs < 65L) return@use
                    lastPipFrameMs = now
                    val rot = OrientationHelper.computeCaptureRotationDegrees(
                        hardwareProfile.frontSensorOrientation,
                        currentDeviceRotationDeg,
                        isFrontFacing = true
                    )
                    val uprightBmp = yuv420ImageToUprightBitmap(image, rot)
                    if (now - lastPipJpegMs > 240L) {
                        lastPipJpegMs = now
                        val baos = ByteArrayOutputStream()
                        uprightBmp.compress(Bitmap.CompressFormat.JPEG, 85, baos)
                        latestPipYuvFrame = baos.toByteArray()
                    }
                    onLivePipBitmap(uprightBmp)
                }
            }, cameraHandler)
        }
        pipReader = reader

        val sessDef = CompletableDeferred<CameraCaptureSession?>()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val sc = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    listOf(OutputConfiguration(reader.surface)),
                    callbackExecutor,
                    object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(session: CameraCaptureSession) { sessDef.complete(session) }
                        override fun onConfigureFailed(session: CameraCaptureSession) { sessDef.complete(null) }
                    }
                )
                dev.createCaptureSession(sc)
            } else {
                @Suppress("DEPRECATION")
                dev.createCaptureSession(listOf(reader.surface), object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) { sessDef.complete(session) }
                    override fun onConfigureFailed(session: CameraCaptureSession) { sessDef.complete(null) }
                }, cameraHandler)
            }
        }.onFailure {
            if (!sessDef.isCompleted) sessDef.complete(null)
        }

        val sess = sessDef.await()
        if (sess == null) {
            closePipLocked()
            return
        }
        pipSession = sess
        val previewReq = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(reader.surface)
        }
        runCatching { sess.setRepeatingRequest(previewReq.build(), null, cameraHandler) }
    }

    private fun yuv420ImageToUprightBitmap(image: Image, rotationDegrees: Int): Bitmap {
        val w = image.width
        val h = image.height
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yArr = extractCompactPlane(yPlane.buffer, w, h, yPlane.rowStride, 1)
        val cw = w / 2
        val ch = h / 2
        val uArr = extractCompactPlane(uPlane.buffer, cw, ch, uPlane.rowStride, uPlane.pixelStride)
        val vArr = extractCompactPlane(vPlane.buffer, cw, ch, vPlane.rowStride, vPlane.pixelStride)

        val argb = IntArray(w * h)
        for (py in 0 until h) {
            val yRow = py * w
            val uvRow = (py shr 1) * cw
            for (px in 0 until w) {
                val yVal = (yArr[yRow + px].toInt() and 0xFF)
                val uvIdx = uvRow + (px shr 1)
                val uVal = (uArr[uvIdx].toInt() and 0xFF) - 128
                val vVal = (vArr[uvIdx].toInt() and 0xFF) - 128

                val r = (yVal + (1.370705f * vVal)).toInt().coerceIn(0, 255)
                val g = (yVal - (0.337633f * uVal) - (0.698001f * vVal)).toInt().coerceIn(0, 255)
                val b = (yVal + (1.732446f * uVal)).toInt().coerceIn(0, 255)
                argb[yRow + px] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        val rawBmp = Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888)
        if (rotationDegrees == 0) return rawBmp
        val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
        val rotated = Bitmap.createBitmap(rawBmp, 0, 0, w, h, matrix, true)
        rawBmp.recycle()
        return rotated
    }

    private fun closePipLocked() {
        runCatching { pipSession?.close() }
        pipSession = null
        runCatching { pipCameraDevice?.close() }
        pipCameraDevice = null
        runCatching { pipReader?.close() }
        pipReader = null
    }
}
