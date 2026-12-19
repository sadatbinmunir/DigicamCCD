package com.silverccd.camera.ui.viewfinder

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.SurfaceTexture
import android.os.BatteryManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.silverccd.camera.audio.CyberShotSoundEngine
import com.silverccd.camera.camera.Camera2Controller
import com.silverccd.camera.camera.CameraHardwareProfile
import com.silverccd.camera.camera.CapturedFramePayload
import com.silverccd.camera.camera.OrientationHelper
import com.silverccd.camera.data.repository.CameraRepository
import com.silverccd.camera.data.storage.CameraPreferencesStore
import com.silverccd.camera.data.storage.MediaStoreExporter
import com.silverccd.camera.data.storage.PersistedCameraSettings
import com.silverccd.camera.domain.model.CameraModelSpec
import com.silverccd.camera.domain.model.CaptureMode
import com.silverccd.camera.domain.model.DateStampMode
import com.silverccd.camera.domain.model.DevelopParameters
import com.silverccd.camera.domain.model.ImageSizePreset
import com.silverccd.camera.domain.model.LensAccessory
import com.silverccd.camera.domain.model.PictureEffect
import com.silverccd.camera.domain.model.ProExposureSettings
import com.silverccd.camera.domain.model.SceneDetectionType
import com.silverccd.camera.domain.model.SelfTimerOption
import com.silverccd.camera.domain.model.ShutterDriveMode
import com.silverccd.camera.domain.model.VideoQualityPreset
import com.silverccd.camera.gl.ViewfinderGlView
import com.silverccd.camera.ml.FaceAnalysisEngine
import com.silverccd.camera.ml.SegmentationEngine
import com.silverccd.camera.ml.TrackedFace
import com.silverccd.camera.video.Video720pRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

data class AfOverlayState(
    val visible: Boolean = false,
    val normX: Float = 0.5f,
    val normY: Float = 0.5f,
    val locked: Boolean = false
)

data class ViewfinderUiState(
    val params: DevelopParameters = DevelopParameters(),
    val sceneDetection: SceneDetectionType = SceneDetectionType.AUTO,
    val lcdSimulationEnabled: Boolean = false,
    val soundMuted: Boolean = false,
    val torchEnabled: Boolean = false,
    val isFrontCamera: Boolean = false,
    val hasFrontCamera: Boolean = false,
    val selfTimer: SelfTimerOption = SelfTimerOption.OFF,
    val timerCountdownSec: Int? = null,
    val timerLedLit: Boolean = false,
    val driveMode: ShutterDriveMode = ShutterDriveMode.SINGLE,
    val videoQuality: VideoQualityPreset = VideoQualityPreset.HD_720P,
    val proExposure: ProExposureSettings = ProExposureSettings(),
    val faceTrackingEnabled: Boolean = true,
    val smileShutterEnabled: Boolean = false,
    val hasMr1: Boolean = false,
    val hasMr2: Boolean = false,
    val trackedFaces: List<TrackedFace> = emptyList(),
    val isSweepingPano: Boolean = false,
    val panoProgress: Float = 0f,
    val panoCapturedCount: Int = 0,
    val screenFlashColorArgb: Long? = null,
    val evGestureVisible: Boolean = false,
    val isRecordingVideo: Boolean = false,
    val recordingSeconds: Int = 0,
    val isCapturing: Boolean = false,
    val shutterFlashPulse: Boolean = false,
    val latestThumbnailPath: String? = null,
    val totalShotsCount: Int = 0,
    val batteryPercent: Int = 88,
    val liveIso: Int = 100,
    val liveExposureNs: Long = 16_666_666L,
    val digitalZoomCrop: Float = 1.0f,
    val evBiasStops: Float = 0f,
    val afState: AfOverlayState = AfOverlayState(),
    val statusBanner: String? = null,
    val hasRawSupport: Boolean = false,
    val hasTelephoto: Boolean = false,
    val hasHardwareFlash: Boolean = false,
    val supportsConcurrentPip: Boolean = false,
    val gridEnabled: Boolean = false,
    val horizonLevelEnabled: Boolean = false,
    val rollDegrees: Float = 0f
)

class ViewfinderViewModel(
    private val context: Context,
    private val hardwareProfile: CameraHardwareProfile,
    private val cameraRepository: CameraRepository,
    private val mediaExporter: MediaStoreExporter,
    private val preferencesStore: CameraPreferencesStore,
    private val segmentationEngine: SegmentationEngine,
    private val faceAnalysisEngine: FaceAnalysisEngine,
    private val soundEngine: CyberShotSoundEngine,
    private val videoRecorder: Video720pRecorder
) : ViewModel() {

    private val initialPrefs = preferencesStore.load()
    private val hudPrefs = context.getSharedPreferences("silverccd_hud_prefs", Context.MODE_PRIVATE)
    private var rearZoomRatio: Float = initialPrefs.params.zoomRatio
    private var frontZoomRatio: Float = 1.0f

    private val _uiState = MutableStateFlow(
        ViewfinderUiState(
            params = initialPrefs.params,
            lcdSimulationEnabled = initialPrefs.lcdSimulationEnabled,
            soundMuted = initialPrefs.soundMuted,
            selfTimer = initialPrefs.selfTimer,
            driveMode = initialPrefs.driveMode,
            videoQuality = initialPrefs.videoQuality,
            faceTrackingEnabled = initialPrefs.faceTrackingEnabled,
            smileShutterEnabled = initialPrefs.smileShutterEnabled,
            hasMr1 = preferencesStore.hasMemoryRecallSlot(1),
            hasMr2 = preferencesStore.hasMemoryRecallSlot(2),
            batteryPercent = readBatteryPercent(),
            hasFrontCamera = hardwareProfile.frontCameraId != null,
            hasRawSupport = hardwareProfile.supportsRawSensor,
            hasTelephoto = hardwareProfile.directTeleId != null || hardwareProfile.logicalPhysicalTeleId != null,
            hasHardwareFlash = hardwareProfile.hasFlash,
            supportsConcurrentPip = hardwareProfile.supportsConcurrentDualCam,
            gridEnabled = hudPrefs.getBoolean("grid_enabled", false),
            horizonLevelEnabled = hudPrefs.getBoolean("horizon_level_enabled", false)
        )
    )
    val uiState: StateFlow<ViewfinderUiState> = _uiState.asStateFlow()

    private var activeSurfaceTexture: SurfaceTexture? = null
    private var glViewRef: ViewfinderGlView? = null
    private val mlBusy = AtomicBoolean(false)
    private val faceBusy = AtomicBoolean(false)
    private var lastMlTimestamp = 0L
    private var lastFaceTimestamp = 0L
    private var lastSmileTriggerMs = 0L
    private var lastZoomTickInt = 1

    private var recordingTimerJob: Job? = null
    private var selfTimerJob: Job? = null
    private var sweepPanoJob: Job? = null
    private var evHideJob: Job? = null
    private var activeVideoTempFile: File? = null

    val cameraController: Camera2Controller = Camera2Controller(
        context = context,
        hardwareProfile = hardwareProfile,
        onAnalysisYuvFrame = { nv21, w, h, rot, isFront ->
            val st = _uiState.value
            val mode = st.params.captureMode
            val now = System.currentTimeMillis()

            if ((mode == CaptureMode.CYBERFUSION || mode == CaptureMode.FLASH) &&
                now - lastMlTimestamp > 75 && mlBusy.compareAndSet(false, true)
            ) {
                lastMlTimestamp = now
                viewModelScope.launch(Dispatchers.Default) {
                    try {
                        val mask = segmentationEngine.segmentLiveNv21(nv21, w, h, rot)
                        if (mask != null) {
                            glViewRef?.submitLiveMask(mask)
                        }
                    } finally {
                        mlBusy.set(false)
                    }
                }
            }

            if ((st.faceTrackingEnabled || st.smileShutterEnabled) &&
                !st.isRecordingVideo && !st.isSweepingPano &&
                now - lastFaceTimestamp > 120 && faceBusy.compareAndSet(false, true)
            ) {
                lastFaceTimestamp = now
                viewModelScope.launch(Dispatchers.Default) {
                    try {
                        val faces = faceAnalysisEngine.detectFacesNv21(nv21, w, h, rot, isFront)
                        _uiState.update { it.copy(trackedFaces = faces) }
                        val primary = faces.firstOrNull { it.isPrimary }
                        if (primary != null) {
                            cameraController.setFaceMeteringRegion(primary.centerX, primary.centerY)
                        }
                        if (st.smileShutterEnabled &&
                            !st.isCapturing &&
                            st.timerCountdownSec == null &&
                            st.params.captureMode != CaptureMode.VIDEO_720P &&
                            st.params.captureMode != CaptureMode.SWEEP_PANO
                        ) {
                            val smiling = faces.any { it.smilingProbability >= 0.72f }
                            val triggerNow = System.currentTimeMillis()
                            if (smiling && triggerNow - lastSmileTriggerMs > 2600L) {
                                lastSmileTriggerMs = triggerNow
                                showBanner("Smile Detected!")
                                executeDriveCapture()
                            }
                        }
                    } finally {
                        faceBusy.set(false)
                    }
                }
            }
        },
        onSceneInferred = { scene ->
            _uiState.update { it.copy(sceneDetection = scene) }
        },
        onLivePipBitmap = { bmp ->
            glViewRef?.submitLivePipBitmap(bmp)
        }
    )

    init {
        soundEngine.isMuted = initialPrefs.soundMuted
        viewModelScope.launch {
            cameraRepository.observeAllNegatives().collect { list ->
                _uiState.update {
                    it.copy(
                        latestThumbnailPath = list.firstOrNull()?.thumbnailPath,
                        totalShotsCount = list.size
                    )
                }
            }
        }
        viewModelScope.launch {
            cameraController.liveIso.collect { iso ->
                _uiState.update { it.copy(liveIso = iso) }
            }
        }
        viewModelScope.launch {
            cameraController.liveExposureNs.collect { exp ->
                _uiState.update { it.copy(liveExposureNs = exp) }
            }
        }
    }

    fun bindGlView(glView: ViewfinderGlView) {
        glViewRef = glView
        glView.setStreamDimensions(hardwareProfile.previewSize.width, hardwareProfile.previewSize.height)
    }

    fun onSurfaceTextureReady(surfaceTexture: SurfaceTexture) {
        activeSurfaceTexture = surfaceTexture
        val st = _uiState.value
        if (st.isFrontCamera && hardwareProfile.frontCameraId != null && !cameraController.isUsingFrontCamera()) {
            cameraController.setFrontCamera(surfaceTexture, true, st.params.captureMode, st.params.zoomRatio)
        } else {
            cameraController.openForPreview(surfaceTexture, st.params.captureMode, st.params.zoomRatio)
        }
        soundEngine.playStartup()
        syncGlViewState()
    }

    fun onResumeCamera() {
        _uiState.update { it.copy(batteryPercent = readBatteryPercent()) }
        activeSurfaceTexture?.let { st ->
            val state = _uiState.value
            if (state.isFrontCamera && hardwareProfile.frontCameraId != null && !cameraController.isUsingFrontCamera()) {
                cameraController.setFrontCamera(st, true, state.params.captureMode, state.params.zoomRatio)
            } else {
                cameraController.openForPreview(st, state.params.captureMode, state.params.zoomRatio)
            }
        }
    }

    fun onPauseCamera() {
        cancelSelfTimer()
        if (_uiState.value.isSweepingPano) {
            sweepPanoJob?.cancel()
            _uiState.update { it.copy(isSweepingPano = false, panoProgress = 0f, panoCapturedCount = 0) }
        }
        if (_uiState.value.isRecordingVideo) {
            stopVideoRecording()
        }
        cameraController.closeCamera()
    }

    fun updateDeviceOrientation(degrees: Int) {
        cameraController.updateDeviceOrientation(degrees)
    }

    fun toggleFrontCamera() {
        if (!hardwareProfile.frontCameraId.isNullOrBlank() &&
            !_uiState.value.isRecordingVideo &&
            !_uiState.value.isSweepingPano &&
            !_uiState.value.isCapturing
        ) {
            cancelSelfTimer()
            val curState = _uiState.value
            val nextFront = !curState.isFrontCamera
            val model = curState.params.cameraModel
            if (nextFront) {
                rearZoomRatio = curState.params.zoomRatio
            } else {
                frontZoomRatio = curState.params.zoomRatio
            }
            val nextZoom = (if (nextFront) frontZoomRatio else rearZoomRatio).coerceIn(1.0f, model.maxZoom)
            val hwMax = hardwareProfile.zoomRatioRange?.upper ?: hardwareProfile.maxDigitalZoom
            val nextCrop = if (nextFront && nextZoom <= 1.0f) 1.0f else (nextZoom / nextZoom.coerceIn(1.0f, hwMax)).coerceAtLeast(1.0f)
            val updatedParams = (if (nextFront && curState.params.pipEnabled) {
                cameraController.setPipEnabled(false)
                glViewRef?.clearPip()
                curState.params.copy(pipEnabled = false)
            } else curState.params).copy(zoomRatio = nextZoom)
            lastZoomTickInt = nextZoom.toInt()

            _uiState.update {
                it.copy(
                    isFrontCamera = nextFront,
                    params = updatedParams,
                    digitalZoomCrop = nextCrop,
                    torchEnabled = false,
                    trackedFaces = emptyList()
                )
            }
            activeSurfaceTexture?.let { st ->
                cameraController.setFrontCamera(
                    surfaceTexture = st,
                    front = nextFront,
                    mode = updatedParams.captureMode,
                    zoomRatio = nextZoom
                )
            }
            soundEngine.playZoomTick()
            syncGlViewState()
            showBanner(if (nextFront) "Front Selfie CCD Active" else "Rear Cyber-shot Lens Active")
        }
    }

    fun switchModel(model: CameraModelSpec) {
        val current = _uiState.value.params
        val clampedZoom = current.zoomRatio.coerceIn(1.0f, model.maxZoom)
        if (_uiState.value.isFrontCamera) {
            frontZoomRatio = clampedZoom
        } else {
            rearZoomRatio = clampedZoom
        }
        val updated = current.copy(cameraModel = model, zoomRatio = clampedZoom)
        _uiState.update { it.copy(params = updated) }
        val crop = cameraController.setZoom(clampedZoom)
        _uiState.update { it.copy(digitalZoomCrop = crop) }
        soundEngine.playZoomTick()
        persistPreferences()
        syncGlViewState()
    }

    fun switchCaptureMode(mode: CaptureMode) {
        if (_uiState.value.isRecordingVideo || _uiState.value.isSweepingPano) return
        cancelSelfTimer()
        val currentModel = _uiState.value.params.cameraModel
        val defaults = DevelopParameters.defaultsFor(mode, currentModel)
        val updated = _uiState.value.params.copy(
            captureMode = mode,
            highlightBloom = defaults.highlightBloom,
            shadowCrush = defaults.shadowCrush,
            flashCoolness = defaults.flashCoolness,
            ccdGrain = defaults.ccdGrain,
            ccdSmear = defaults.ccdSmear,
            vignette = defaults.vignette,
            bokehRadius = defaults.bokehRadius
        )
        _uiState.update { it.copy(params = updated, torchEnabled = false) }
        activeSurfaceTexture?.let { st ->
            cameraController.switchMode(st, mode, updated.zoomRatio)
        }
        soundEngine.playZoomTick()
        persistPreferences()
        syncGlViewState()
    }

    fun stepZoom(deltaStep: Int) {
        val model = _uiState.value.params.cameraModel
        val steps = model.zoomSteps
        val cur = _uiState.value.params.zoomRatio
        val nearestIdx = steps.indices.minByOrNull { abs(steps[it] - cur) } ?: 0
        val nextIdx = (nearestIdx + deltaStep).coerceIn(0, steps.lastIndex)
        setZoomRatio(steps[nextIdx])
    }

    fun scaleZoomBy(scaleFactor: Float) {
        val model = _uiState.value.params.cameraModel
        val target = (_uiState.value.params.zoomRatio * scaleFactor).coerceIn(1.0f, model.maxZoom)
        if (_uiState.value.isFrontCamera) {
            frontZoomRatio = target
        } else {
            rearZoomRatio = target
        }
        val crop = cameraController.setZoom(target)
        _uiState.update {
            it.copy(
                params = it.params.copy(zoomRatio = target),
                digitalZoomCrop = crop
            )
        }
        val roundedStep = target.toInt()
        if (roundedStep != lastZoomTickInt) {
            lastZoomTickInt = roundedStep
            soundEngine.playZoomTick()
        }
        syncGlViewState()
    }

    fun setZoomRatio(zoom: Float) {
        val model = _uiState.value.params.cameraModel
        val clamped = zoom.coerceIn(1.0f, model.maxZoom)
        if (_uiState.value.isFrontCamera) {
            frontZoomRatio = clamped
        } else {
            rearZoomRatio = clamped
        }
        val crop = cameraController.setZoom(clamped)
        _uiState.update {
            it.copy(
                params = it.params.copy(zoomRatio = clamped),
                digitalZoomCrop = crop
            )
        }
        lastZoomTickInt = clamped.toInt()
        soundEngine.playZoomTick()
        syncGlViewState()
    }

    fun adjustEvByDelta(deltaStops: Float) {
        val next = (_uiState.value.evBiasStops + deltaStops).coerceIn(-2.0f, 2.0f)
        setEvBias(next)
        _uiState.update { it.copy(evGestureVisible = true) }
        evHideJob?.cancel()
        evHideJob = viewModelScope.launch {
            delay(1400)
            _uiState.update { it.copy(evGestureVisible = false) }
        }
    }

    fun setProManual(isManual: Boolean) {
        val next = _uiState.value.proExposure.copy(isManual = isManual)
        _uiState.update { it.copy(proExposure = next) }
        cameraController.setProExposure(next)
    }

    fun setProIso(iso: Int) {
        val next = _uiState.value.proExposure.copy(isManual = true, manualIso = iso)
        _uiState.update { it.copy(proExposure = next) }
        cameraController.setProExposure(next)
    }

    fun setProShutter(shutterNs: Long) {
        val next = _uiState.value.proExposure.copy(isManual = true, manualShutterNs = shutterNs)
        _uiState.update { it.copy(proExposure = next) }
        cameraController.setProExposure(next)
    }

    fun setSelfTimer(option: SelfTimerOption) {
        cancelSelfTimer()
        _uiState.update { it.copy(selfTimer = option) }
        persistPreferences()
    }

    fun cycleSelfTimer() {
        setSelfTimer(_uiState.value.selfTimer.next())
    }

    fun setDriveMode(mode: ShutterDriveMode) {
        _uiState.update { it.copy(driveMode = mode) }
        persistPreferences()
    }

    fun cycleDriveMode() {
        setDriveMode(_uiState.value.driveMode.next())
    }

    fun setVideoQuality(preset: VideoQualityPreset) {
        if (_uiState.value.isRecordingVideo) return
        _uiState.update { it.copy(videoQuality = preset) }
        persistPreferences()
        soundEngine.playZoomTick()
        showBanner("Video: ${preset.label}")
    }

    fun cycleVideoQuality() {
        setVideoQuality(_uiState.value.videoQuality.next())
    }

    fun setCcdSmear(amount: Float) {
        _uiState.update { it.copy(params = it.params.copy(ccdSmear = amount.coerceIn(0f, 1f))) }
        persistPreferences()
        syncGlViewState()
    }

    fun saveMemoryRecall(slot: Int) {
        preferencesStore.saveMemoryRecallSlot(slot, _uiState.value.params)
        _uiState.update {
            if (slot == 1) it.copy(hasMr1 = true) else it.copy(hasMr2 = true)
        }
        soundEngine.playAfLock()
        showBanner("Saved Memory Recall MR$slot")
    }

    fun loadMemoryRecall(slot: Int) {
        val saved = preferencesStore.loadMemoryRecallSlot(slot)
        if (saved == null) {
            showBanner("MR$slot is empty — tap Save first")
            return
        }
        applyRecipe(saved)
        soundEngine.playAfLock()
        showBanner("Loaded MR$slot (${saved.cameraModel.shortBadge} • ${saved.captureMode.osdBadge})")
    }

    fun toggleFaceTracking() {
        val next = !_uiState.value.faceTrackingEnabled
        _uiState.update {
            it.copy(
                faceTrackingEnabled = next,
                trackedFaces = if (!next && !it.smileShutterEnabled) emptyList() else it.trackedFaces
            )
        }
        persistPreferences()
    }

    fun toggleSmileShutter() {
        val next = !_uiState.value.smileShutterEnabled
        _uiState.update {
            it.copy(
                smileShutterEnabled = next,
                faceTrackingEnabled = if (next) true else it.faceTrackingEnabled
            )
        }
        persistPreferences()
        showBanner(if (next) "Smile Shutter Armed" else "Smile Shutter Off")
    }

    fun setPictureEffect(effect: PictureEffect) {
        _uiState.update { it.copy(params = it.params.copy(pictureEffect = effect)) }
        persistPreferences()
        syncGlViewState()
    }

    fun setLensAccessory(lens: LensAccessory) {
        _uiState.update { it.copy(params = it.params.copy(lensAccessory = lens)) }
        persistPreferences()
        syncGlViewState()
    }

    fun setImageSize(size: ImageSizePreset) {
        _uiState.update { it.copy(params = it.params.copy(imageSize = size)) }
        persistPreferences()
        syncGlViewState()
    }

    fun setDateStamp(mode: DateStampMode, year: Int) {
        _uiState.update {
            it.copy(params = it.params.copy(dateStampMode = mode, dateStampYear = year))
        }
        persistPreferences()
        syncGlViewState()
    }

    fun togglePip() {
        val next = !_uiState.value.params.pipEnabled
        if (next && _uiState.value.isFrontCamera) {
            showBanner("Switch to rear lens for Dual-Cam PiP")
            return
        }
        _uiState.update { it.copy(params = it.params.copy(pipEnabled = next)) }
        cameraController.setPipEnabled(next)
        if (!next) {
            glViewRef?.clearPip()
        }
        persistPreferences()
        syncGlViewState()
    }

    fun toggleLcdSimulation() {
        _uiState.update { it.copy(lcdSimulationEnabled = !it.lcdSimulationEnabled) }
        persistPreferences()
        syncGlViewState()
    }

    fun toggleSoundMute() {
        val muted = !_uiState.value.soundMuted
        soundEngine.isMuted = muted
        _uiState.update { it.copy(soundMuted = muted) }
        persistPreferences()
    }

    fun toggleGrid() {
        val next = !_uiState.value.gridEnabled
        _uiState.update { it.copy(gridEnabled = next) }
        hudPrefs.edit().putBoolean("grid_enabled", next).apply()
    }

    fun toggleHorizonLevel() {
        val next = !_uiState.value.horizonLevelEnabled
        _uiState.update {
            it.copy(
                horizonLevelEnabled = next,
                rollDegrees = if (!next) 0f else it.rollDegrees
            )
        }
        hudPrefs.edit().putBoolean("horizon_level_enabled", next).apply()
    }

    fun updateRollDegrees(degrees: Float) {
        if (!_uiState.value.horizonLevelEnabled) return
        if (abs(degrees - _uiState.value.rollDegrees) >= 0.15f) {
            _uiState.update { it.copy(rollDegrees = degrees) }
        }
    }

    fun hardwareDiagnostics(): String {
        val renderer = glViewRef?.glRendererInfo?.takeIf { it.isNotBlank() } ?: "Initializing GL..."
        val maxTex = glViewRef?.glMaxTextureSize ?: 0
        return buildString {
            append(hardwareProfile.toDiagnosticSummary())
            append('\n')
            append("GL_RENDERER: ")
            append(renderer)
            append('\n')
            append("MAX_TEXTURE_SIZE: ")
            append(if (maxTex > 0) "${maxTex}px" else "n/a")
        }
    }

    fun applyLaunchPreset(key: String) {
        when (key.trim().lowercase()) {
            "flash" -> {
                switchCaptureMode(CaptureMode.FLASH)
                showBanner("Preset: Flash Night")
            }
            "cyberfusion" -> {
                switchCaptureMode(CaptureMode.CYBERFUSION)
                showBanner("Preset: CyberFusion Portrait")
            }
            "selfie_gel" -> {
                val cur = _uiState.value
                val model = cur.params.cameraModel
                val defaults = DevelopParameters.defaultsFor(CaptureMode.FLASH, model)
                if (!cur.isFrontCamera && hardwareProfile.frontCameraId != null) {
                    rearZoomRatio = cur.params.zoomRatio
                    val nextZoom = frontZoomRatio.coerceIn(1.0f, model.maxZoom)
                    val updated = cur.params.copy(
                        captureMode = CaptureMode.FLASH,
                        lensAccessory = LensAccessory.FLASH_GEL_ROSE,
                        zoomRatio = nextZoom,
                        highlightBloom = defaults.highlightBloom,
                        shadowCrush = defaults.shadowCrush,
                        flashCoolness = defaults.flashCoolness,
                        ccdGrain = defaults.ccdGrain,
                        ccdSmear = defaults.ccdSmear,
                        vignette = defaults.vignette,
                        bokehRadius = defaults.bokehRadius,
                        pipEnabled = false
                    )
                    cameraController.setPipEnabled(false)
                    glViewRef?.clearPip()
                    lastZoomTickInt = nextZoom.toInt()
                    _uiState.update {
                        it.copy(
                            isFrontCamera = true,
                            params = updated,
                            digitalZoomCrop = 1.0f,
                            torchEnabled = false,
                            trackedFaces = emptyList()
                        )
                    }
                    activeSurfaceTexture?.let { st ->
                        cameraController.setFrontCamera(
                            surfaceTexture = st,
                            front = true,
                            mode = CaptureMode.FLASH,
                            zoomRatio = nextZoom
                        )
                    }
                } else {
                    val updated = cur.params.copy(
                        captureMode = CaptureMode.FLASH,
                        lensAccessory = LensAccessory.FLASH_GEL_ROSE,
                        highlightBloom = defaults.highlightBloom,
                        shadowCrush = defaults.shadowCrush,
                        flashCoolness = defaults.flashCoolness,
                        ccdGrain = defaults.ccdGrain,
                        ccdSmear = defaults.ccdSmear,
                        vignette = defaults.vignette,
                        bokehRadius = defaults.bokehRadius
                    )
                    _uiState.update { it.copy(params = updated, torchEnabled = false) }
                    activeSurfaceTexture?.let { st ->
                        cameraController.switchMode(st, CaptureMode.FLASH, updated.zoomRatio)
                    }
                }
                persistPreferences()
                syncGlViewState()
                showBanner("Preset: Selfie Gel Flash")
            }
            "retro_240p" -> {
                setVideoQuality(VideoQualityPreset.RETRO_240P)
                switchCaptureMode(CaptureMode.VIDEO_720P)
                showBanner("Preset: 240p Retro Video")
            }
        }
    }

    fun triggerHardwareShutter(
        hasAudioPermission: Boolean = false,
        onNeedAudioPermission: () -> Unit = {}
    ) {
        onShutterPressed(hasAudioPermission, onNeedAudioPermission)
    }

    fun toggleTorch() {
        val next = !_uiState.value.torchEnabled
        _uiState.update { it.copy(torchEnabled = next) }
        cameraController.setTorch(next)
    }

    fun setEvBias(stops: Float) {
        val clamped = stops.coerceIn(-2.0f, 2.0f)
        _uiState.update { it.copy(evBiasStops = clamped) }
        cameraController.setEvOffset(clamped)
    }

    fun applyRecipe(recipeParams: DevelopParameters) {
        val clampedZoom = recipeParams.zoomRatio.coerceIn(1.0f, recipeParams.cameraModel.maxZoom)
        if (_uiState.value.isFrontCamera) {
            frontZoomRatio = clampedZoom
        } else {
            rearZoomRatio = clampedZoom
        }
        val updated = recipeParams.copy(zoomRatio = clampedZoom)
        _uiState.update { it.copy(params = updated) }
        activeSurfaceTexture?.let { st ->
            cameraController.switchMode(st, updated.captureMode, updated.zoomRatio)
        }
        cameraController.setPipEnabled(updated.pipEnabled && !_uiState.value.isFrontCamera)
        if (!updated.pipEnabled) glViewRef?.clearPip()
        syncGlViewState()
    }

    fun onTapFocus(normX: Float, normY: Float) {
        _uiState.update {
            it.copy(
                afState = AfOverlayState(visible = true, normX = normX, normY = normY, locked = false),
                evGestureVisible = true
            )
        }
        cameraController.triggerTapToFocus(normX, normY) { locked ->
            _uiState.update {
                it.copy(afState = it.afState.copy(visible = true, locked = locked))
            }
            if (locked) soundEngine.playAfLock()
            viewModelScope.launch {
                delay(1500)
                _uiState.update {
                    it.copy(
                        afState = it.afState.copy(visible = false),
                        evGestureVisible = false
                    )
                }
            }
        }
    }

    fun onShutterPressed(hasAudioPermission: Boolean, onNeedAudioPermission: () -> Unit) {
        val st = _uiState.value
        when (st.params.captureMode) {
            CaptureMode.VIDEO_720P -> {
                if (st.isRecordingVideo) {
                    stopVideoRecording()
                } else {
                    if (!hasAudioPermission) {
                        onNeedAudioPermission()
                    }
                    startVideoRecording(recordAudio = hasAudioPermission)
                }
            }
            CaptureMode.SWEEP_PANO -> {
                if (st.isSweepingPano) {
                    finishSweepPanoramaEarly()
                } else {
                    startSweepPanorama()
                }
            }
            else -> {
                if (st.timerCountdownSec != null) {
                    cancelSelfTimer()
                    showBanner("Timer cancelled")
                } else if (st.selfTimer != SelfTimerOption.OFF) {
                    startSelfTimerCountdown(st.selfTimer.seconds)
                } else {
                    executeDriveCapture()
                }
            }
        }
    }

    private fun startSelfTimerCountdown(totalSeconds: Int) {
        if (_uiState.value.isCapturing) return
        selfTimerJob?.cancel()
        selfTimerJob = viewModelScope.launch {
            for (sec in totalSeconds downTo 1) {
                val urgent = sec <= 2
                _uiState.update { it.copy(timerCountdownSec = sec, timerLedLit = true) }
                soundEngine.playTimerBeep(urgent)
                if (urgent) cameraController.blinkTorchOnce()
                delay(240)
                _uiState.update { it.copy(timerLedLit = false) }
                if (urgent) {
                    delay(260)
                    _uiState.update { it.copy(timerLedLit = true) }
                    soundEngine.playTimerBeep(true)
                    delay(220)
                    _uiState.update { it.copy(timerLedLit = false) }
                    delay(280)
                } else {
                    delay(760)
                }
            }
            _uiState.update { it.copy(timerCountdownSec = null, timerLedLit = false) }
            executeDriveCapture()
        }
    }

    private fun cancelSelfTimer() {
        selfTimerJob?.cancel()
        selfTimerJob = null
        _uiState.update { it.copy(timerCountdownSec = null, timerLedLit = false) }
    }

    private fun executeDriveCapture() {
        val st = _uiState.value
        if (st.isCapturing) return

        if (st.params.captureMode == CaptureMode.TWILIGHT) {
            captureHandheldTwilight()
            return
        }

        when (st.driveMode) {
            ShutterDriveMode.SINGLE -> captureStillPhoto()
            ShutterDriveMode.BURST_4 -> captureBurstSequence()
            ShutterDriveMode.EV_BRACKET -> captureBracketSequence()
        }
    }

    private suspend fun triggerScreenFlashIfNeeded(): Boolean {
        val st = _uiState.value
        val needsScreenFlash = st.isFrontCamera && (
            st.params.captureMode == CaptureMode.FLASH ||
                st.params.lensAccessory == LensAccessory.FLASH_GEL_AMBER ||
                st.params.lensAccessory == LensAccessory.FLASH_GEL_ROSE ||
                st.params.lensAccessory == LensAccessory.FLASH_GEL_CYAN
            )
        if (!needsScreenFlash) return false
        val flashColor = when (st.params.lensAccessory) {
            LensAccessory.FLASH_GEL_AMBER -> 0xFFFFD89BL
            LensAccessory.FLASH_GEL_ROSE -> 0xFFFFB2D8L
            LensAccessory.FLASH_GEL_CYAN -> 0xFF9CEEFFL
            else -> 0xFFF5FAFFL
        }
        _uiState.update { it.copy(screenFlashColorArgb = flashColor) }
        delay(140)
        return true
    }

    private fun captureStillPhoto() {
        if (_uiState.value.isCapturing) return
        _uiState.update { it.copy(isCapturing = true) }

        viewModelScope.launch(Dispatchers.Default) {
            try {
                val flashed = triggerScreenFlashIfNeeded()
                _uiState.update { it.copy(shutterFlashPulse = true) }
                soundEngine.playShutter()

                launch {
                    delay(110)
                    _uiState.update { it.copy(shutterFlashPulse = false) }
                }

                val payload = cameraController.captureSingleFrame()
                if (flashed) {
                    delay(90)
                    _uiState.update { it.copy(screenFlashColorArgb = null) }
                }
                if (payload == null) {
                    showBanner("Capture failed — camera busy")
                    return@launch
                }

                val params = _uiState.value.params
                val crop = _uiState.value.digitalZoomCrop

                var pipBytes: ByteArray? = cameraController.latestPipYuvFrame
                if (params.pipEnabled && pipBytes == null && !_uiState.value.isFrontCamera) {
                    showBanner("Look at front camera for PiP!")
                    val pipWait = kotlinx.coroutines.CompletableDeferred<ByteArray?>()
                    cameraController.captureSequentialPipFrame { bytes -> pipWait.complete(bytes) }
                    pipBytes = pipWait.await()
                    activeSurfaceTexture?.let { st ->
                        cameraController.openForPreview(st, params.captureMode, params.zoomRatio)
                    }
                }

                val saved = cameraRepository.processAndSaveCapture(
                    payload = payload,
                    params = params,
                    digitalZoomCrop = crop,
                    pipJpegBytes = pipBytes
                )
                showBanner("Saved ${saved.displayName} → DCIM/CyberShot")
            } catch (t: Throwable) {
                showBanner("Develop error: ${t.message ?: "unknown"}")
            } finally {
                _uiState.update { it.copy(isCapturing = false, screenFlashColorArgb = null) }
            }
        }
    }

    private fun captureHandheldTwilight() {
        if (_uiState.value.isCapturing) return
        _uiState.update { it.copy(isCapturing = true) }

        viewModelScope.launch(Dispatchers.Default) {
            try {
                val flashed = triggerScreenFlashIfNeeded()
                _uiState.update { it.copy(shutterFlashPulse = true) }
                soundEngine.playShutter()
                launch {
                    delay(110)
                    _uiState.update { it.copy(shutterFlashPulse = false) }
                }

                showBanner("Hold steady — capturing 4 night frames...")
                val frames = cameraController.captureBurstPayloads(4, 40L)
                if (flashed) {
                    delay(90)
                    _uiState.update { it.copy(screenFlashColorArgb = null) }
                }
                if (frames.isEmpty()) {
                    showBanner("Twilight capture failed — camera busy")
                    return@launch
                }
                showBanner("Aligning & stacking ${frames.size} frames...")
                val saved = cameraRepository.processAndSaveHandheldTwilight(
                    frames = frames,
                    params = _uiState.value.params,
                    digitalZoomCrop = _uiState.value.digitalZoomCrop
                )
                if (saved != null) {
                    showBanner("Saved ${saved.displayName} → DCIM/CyberShot")
                } else {
                    showBanner("Twilight stacking failed")
                }
            } catch (t: Throwable) {
                showBanner("Twilight error: ${t.message ?: "unknown"}")
            } finally {
                _uiState.update { it.copy(isCapturing = false, shutterFlashPulse = false, screenFlashColorArgb = null) }
            }
        }
    }

    fun snapStillDuringVideo() {
        val st = _uiState.value
        if (!st.isRecordingVideo || st.isCapturing) return
        _uiState.update { it.copy(isCapturing = true, shutterFlashPulse = true) }
        soundEngine.playShutter()

        viewModelScope.launch(Dispatchers.Default) {
            try {
                launch {
                    delay(110)
                    _uiState.update { it.copy(shutterFlashPulse = false) }
                }
                val payload = cameraController.captureSingleFrame()
                if (payload == null) {
                    showBanner("Snap unavailable during video on this device")
                    return@launch
                }
                val params = _uiState.value.params
                val crop = _uiState.value.digitalZoomCrop
                val pipBytes = cameraController.latestPipYuvFrame
                val saved = cameraRepository.processAndSaveCapture(
                    payload = payload,
                    params = params,
                    digitalZoomCrop = crop,
                    pipJpegBytes = pipBytes,
                    filenameSuffix = "_SNAP"
                )
                showBanner("Snapped ${saved.displayName} while recording")
            } catch (t: Throwable) {
                showBanner("Snap error: ${t.message ?: "unknown"}")
            } finally {
                _uiState.update { it.copy(isCapturing = false, shutterFlashPulse = false) }
            }
        }
    }

    private fun captureBurstSequence() {
        if (_uiState.value.isCapturing) return
        _uiState.update { it.copy(isCapturing = true) }
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val params = _uiState.value.params
                val crop = _uiState.value.digitalZoomCrop
                val payloads = mutableListOf<CapturedFramePayload>()
                for (i in 1..4) {
                    _uiState.update { it.copy(shutterFlashPulse = true) }
                    soundEngine.playShutter()
                    val frame = cameraController.captureSingleFrame()
                    _uiState.update { it.copy(shutterFlashPulse = false) }
                    if (frame != null) payloads.add(frame)
                    delay(70)
                }
                if (payloads.isEmpty()) {
                    showBanner("Burst capture failed")
                    return@launch
                }
                showBanner("Developing ${payloads.size} burst frames...")
                var lastSaved = ""
                payloads.forEachIndexed { idx, frame ->
                    val saved = cameraRepository.processAndSaveCapture(
                        payload = frame,
                        params = params,
                        digitalZoomCrop = crop,
                        pipJpegBytes = null,
                        filenameSuffix = "_B${idx + 1}"
                    )
                    lastSaved = saved.displayName
                }
                showBanner("Saved ${payloads.size} burst shots (last: $lastSaved)")
            } catch (t: Throwable) {
                showBanner("Burst error: ${t.message ?: "unknown"}")
            } finally {
                _uiState.update { it.copy(isCapturing = false, shutterFlashPulse = false) }
            }
        }
    }

    private fun captureBracketSequence() {
        if (_uiState.value.isCapturing) return
        _uiState.update { it.copy(isCapturing = true) }
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val params = _uiState.value.params
                val crop = _uiState.value.digitalZoomCrop
                val evSteps = listOf(-1.0f to "_M1", 0.0f to "_0", 1.0f to "_P1")
                val captured = mutableListOf<Pair<CapturedFramePayload, String>>()
                for ((ev, tag) in evSteps) {
                    _uiState.update { it.copy(shutterFlashPulse = true) }
                    soundEngine.playShutter()
                    val frame = cameraController.captureSingleFrame(evOverrideStops = ev)
                    _uiState.update { it.copy(shutterFlashPulse = false) }
                    if (frame != null) captured.add(frame to tag)
                    delay(120)
                }
                if (captured.isEmpty()) {
                    showBanner("EV Bracket failed")
                    return@launch
                }
                showBanner("Developing ${captured.size} EV bracket frames...")
                captured.forEach { (frame, tag) ->
                    cameraRepository.processAndSaveCapture(
                        payload = frame,
                        params = params,
                        digitalZoomCrop = crop,
                        pipJpegBytes = null,
                        filenameSuffix = tag
                    )
                }
                showBanner("Saved EV Bracket (-1 / 0 / +1 EV) → 100MSDCF")
            } catch (t: Throwable) {
                showBanner("Bracket error: ${t.message ?: "unknown"}")
            } finally {
                _uiState.update { it.copy(isCapturing = false, shutterFlashPulse = false) }
            }
        }
    }

    private val panoCollectedFrames = mutableListOf<CapturedFramePayload>()

    private fun startSweepPanorama() {
        if (_uiState.value.isCapturing || _uiState.value.isSweepingPano) return
        panoCollectedFrames.clear()
        _uiState.update { it.copy(isSweepingPano = true, panoProgress = 0f, panoCapturedCount = 0) }
        soundEngine.playAfLock()

        sweepPanoJob = viewModelScope.launch(Dispatchers.Default) {
            try {
                val maxFrames = 7
                for (i in 1..maxFrames) {
                    if (!_uiState.value.isSweepingPano) break
                    val frame = cameraController.captureSingleFrame()
                    if (frame != null) {
                        panoCollectedFrames.add(frame)
                        soundEngine.playZoomTick()
                        _uiState.update {
                            it.copy(
                                panoCapturedCount = panoCollectedFrames.size,
                                panoProgress = panoCollectedFrames.size / maxFrames.toFloat()
                            )
                        }
                    }
                    delay(430)
                }
                finalizeSweepPanorama()
            } catch (t: Throwable) {
                _uiState.update { it.copy(isSweepingPano = false, isCapturing = false, panoProgress = 0f) }
                showBanner("Panorama failed: ${t.message ?: "error"}")
            }
        }
    }

    private fun finishSweepPanoramaEarly() {
        if (!_uiState.value.isSweepingPano) return
        _uiState.update { it.copy(isSweepingPano = false) }
    }

    private suspend fun finalizeSweepPanorama() {
        val frames = panoCollectedFrames.toList()
        panoCollectedFrames.clear()
        _uiState.update { it.copy(isSweepingPano = false, isCapturing = true, panoProgress = 1f) }
        if (frames.size < 2) {
            _uiState.update { it.copy(isCapturing = false, panoProgress = 0f, panoCapturedCount = 0) }
            showBanner("Sweep wider (need at least 2 frames)")
            return
        }
        soundEngine.playShutter()
        showBanner("Stitching ${frames.size}-frame iSweep Panorama...")
        val saved = cameraRepository.processAndSaveSweepPanorama(
            frames = frames,
            params = _uiState.value.params,
            digitalZoomCrop = _uiState.value.digitalZoomCrop
        )
        _uiState.update { it.copy(isCapturing = false, panoProgress = 0f, panoCapturedCount = 0) }
        if (saved != null) {
            showBanner("Saved ${saved.displayName} (${saved.width}x${saved.height})")
        } else {
            showBanner("Panorama stitch failed")
        }
    }

    private fun startVideoRecording(recordAudio: Boolean) {
        val glView = glViewRef ?: return
        val file = File(context.cacheDir, "rec_${System.currentTimeMillis()}.mp4")
        activeVideoTempFile = file

        val preset = _uiState.value.videoQuality
        glView.queueEvent {
            val sharedCtx = glView.getSharedEglContext()
            val started = videoRecorder.start(sharedCtx, file, recordAudio, preset)
            if (started) {
                val activePreset = videoRecorder.actualActivePreset
                val srcW = hardwareProfile.previewSize.width
                val srcH = hardwareProfile.previewSize.height
                val mvp = OrientationHelper.buildAspectCropMvpMatrix(
                    srcH.toFloat() / srcW.toFloat(),
                    activePreset.width.toFloat() / activePreset.height.toFloat()
                )
                glView.setVideoFrameHook { oesTex, texMat, _, extras ->
                    val st = _uiState.value
                    videoRecorder.onVideoFrame(
                        oesTexId = oesTex,
                        texMatrix = texMat,
                        mvpMatrix = mvp,
                        sourceW = srcW,
                        sourceH = srcH,
                        params = st.params,
                        iso = st.liveIso,
                        digitalZoomCrop = st.digitalZoomCrop,
                        maskTexId = extras.maskTexId,
                        hasMask = extras.hasMask,
                        pipTexId = extras.pipTexId,
                        hasPip = extras.hasPip
                    )
                }
            }
        }

        soundEngine.playAfLock()
        _uiState.update { it.copy(isRecordingVideo = true, recordingSeconds = 0) }
        recordingTimerJob?.cancel()
        recordingTimerJob = viewModelScope.launch {
            while (true) {
                delay(1000)
                _uiState.update { it.copy(recordingSeconds = it.recordingSeconds + 1) }
            }
        }
    }

    private fun stopVideoRecording() {
        recordingTimerJob?.cancel()
        glViewRef?.setVideoFrameHook(null)
        _uiState.update { it.copy(isRecordingVideo = false, recordingSeconds = 0) }
        soundEngine.playShutter()

        viewModelScope.launch(Dispatchers.IO) {
            val outFile = videoRecorder.stop()
            if (outFile != null && outFile.exists()) {
                val name = mediaExporter.nextVideoDisplayName()
                mediaExporter.saveVideoToGallery(outFile, name)
                outFile.delete()
                showBanner("Saved $name → Movies/CyberShot")
            }
        }
    }

    private fun showBanner(msg: String) {
        _uiState.update { it.copy(statusBanner = msg) }
        viewModelScope.launch {
            delay(2600)
            _uiState.update { cur -> if (cur.statusBanner == msg) cur.copy(statusBanner = null) else cur }
        }
    }

    private fun persistPreferences() {
        val st = _uiState.value
        val paramsToSave = if (st.isFrontCamera) st.params.copy(zoomRatio = rearZoomRatio) else st.params
        preferencesStore.save(
            PersistedCameraSettings(
                params = paramsToSave,
                lcdSimulationEnabled = st.lcdSimulationEnabled,
                soundMuted = st.soundMuted,
                selfTimer = st.selfTimer,
                driveMode = st.driveMode,
                videoQuality = st.videoQuality,
                faceTrackingEnabled = st.faceTrackingEnabled,
                smileShutterEnabled = st.smileShutterEnabled
            )
        )
    }

    private fun syncGlViewState() {
        val st = _uiState.value
        glViewRef?.updateRenderState(
            params = st.params,
            lcdSimulation = st.lcdSimulationEnabled,
            iso = st.liveIso,
            zoomCrop = st.digitalZoomCrop
        )
    }

    private fun readBatteryPercent(): Int {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        return if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt() else 85
    }

    override fun onCleared() {
        super.onCleared()
        cancelSelfTimer()
        sweepPanoJob?.cancel()
        cameraController.release()
        faceAnalysisEngine.release()
    }
}
