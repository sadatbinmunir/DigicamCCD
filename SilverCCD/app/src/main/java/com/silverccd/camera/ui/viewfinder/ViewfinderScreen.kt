package com.silverccd.camera.ui.viewfinder

import android.app.Activity
import android.content.Context
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.silverccd.camera.domain.model.CaptureMode
import com.silverccd.camera.domain.model.ProExposureSettings
import com.silverccd.camera.gl.ViewfinderGlView
import com.silverccd.camera.ui.theme.OnSurfacePrimary
import com.silverccd.camera.ui.theme.OnSurfaceSecondary
import com.silverccd.camera.ui.theme.OsdSilverBezel
import com.silverccd.camera.ui.theme.OsdTelemetryStyle
import com.silverccd.camera.ui.theme.PrimaryContainerDark
import com.silverccd.camera.ui.theme.PrimaryCyberCobalt
import com.silverccd.camera.ui.theme.PrimaryCyberCobaltFill
import com.silverccd.camera.ui.theme.SecondaryIceCyan
import com.silverccd.camera.ui.theme.SurfaceContainer
import com.silverccd.camera.ui.theme.SurfaceContainerHigh
import com.silverccd.camera.ui.theme.SurfaceVoid
import com.silverccd.camera.ui.theme.TertiaryXenonAmber
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

@Composable
fun ViewfinderScreen(
    viewModel: ViewfinderViewModel,
    hasAudioPermission: Boolean,
    onRequestAudioPermission: () -> Unit,
    onOpenGallery: () -> Unit,
    onOpenRecipes: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showFnSheet by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current

    val glView = remember {
        ViewfinderGlView(
            context = context,
            onSurfaceTextureReady = { st -> viewModel.onSurfaceTextureReady(st) },
            onTapFocus = { x, y -> viewModel.onTapFocus(x, y) },
            onPinchZoom = { factor -> viewModel.scaleZoomBy(factor) },
            onDragEvDelta = { delta -> viewModel.adjustEvByDelta(delta) }
        ).also { viewModel.bindGlView(it) }
    }

    // Temporarily boost display brightness during front-camera Screen-Flash Gel pulse
    val activity = context as? Activity
    val savedBrightness = remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(state.screenFlashColorArgb) {
        val win = activity?.window ?: return@LaunchedEffect
        val lp = win.attributes
        if (state.screenFlashColorArgb != null) {
            if (savedBrightness.value == null) savedBrightness.value = lp.screenBrightness
            lp.screenBrightness = 1.0f
            win.attributes = lp
        } else if (savedBrightness.value != null) {
            lp.screenBrightness = savedBrightness.value!!
            win.attributes = lp
            savedBrightness.value = null
        }
    }

    DisposableEffect(lifecycleOwner, glView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    glView.onResume()
                    viewModel.onResumeCamera()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    viewModel.onPauseCamera()
                    glView.onPause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(context, state.horizonLevelEnabled) {
        if (!state.horizonLevelEnabled) {
            onDispose { }
        } else {
            val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            val accel = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (sensorManager == null || accel == null) {
                onDispose { }
            } else {
                var smoothedRoll = 0f
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        val x = event.values[0]
                        val y = event.values[1]
                        val z = event.values[2]
                        if (abs(z) > 8.8f && (x * x + y * y) < 4.0f) return
                        val rawDeg = Math.toDegrees(atan2(x.toDouble(), y.toDouble())).toFloat()
                        val nearestCardinal = (rawDeg / 90f).roundToInt() * 90f
                        val relDeg = (rawDeg - nearestCardinal).coerceIn(-45f, 45f)
                        smoothedRoll = smoothedRoll * 0.80f + relDeg * 0.20f
                        viewModel.updateRollDegrees(smoothedRoll)
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                }
                sensorManager.registerListener(listener, accel, SensorManager.SENSOR_DELAY_UI)
                onDispose {
                    sensorManager.unregisterListener(listener)
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(SurfaceVoid)
                .statusBarsPadding()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Viewfinder Frame (4:3 or 16:9 depending on ImageSizePreset / Video preset)
            val previewAspect = when {
                state.params.captureMode == CaptureMode.VIDEO_720P ->
                    if (state.videoQuality == com.silverccd.camera.domain.model.VideoQualityPreset.HD_720P) 9f / 16f else 3f / 4f
                state.params.imageSize.is16By9 -> 9f / 16f
                else -> 3f / 4f
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(previewAspect)
                        .clip(RoundedCornerShape(14.dp))
                        .border(1.dp, Color(0xFF1F2735), RoundedCornerShape(14.dp))
                ) {
                    AndroidView(
                        factory = { glView },
                        modifier = Modifier.fillMaxSize()
                    )

                    CyberShotOsdOverlay(
                        state = state,
                        onSwitchModel = viewModel::switchModel,
                        onCycleSelfTimer = viewModel::cycleSelfTimer,
                        onCycleDriveMode = viewModel::cycleDriveMode,
                        onCycleVideoQuality = viewModel::cycleVideoQuality,
                        onStepZoom = viewModel::stepZoom
                    )

                    // Mechanical shutter flash feedback
                    androidx.compose.animation.AnimatedVisibility(
                        visible = state.shutterFlashPulse,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.White.copy(alpha = 0.55f))
                        )
                    }
                }

                state.statusBanner?.let { banner ->
                    Surface(
                        color = SurfaceContainerHigh.copy(alpha = 0.94f),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 12.dp)
                    ) {
                        Text(
                            text = banner,
                            style = MaterialTheme.typography.labelLarge,
                            color = OnSurfacePrimary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            // Bottom Google-Ergonomic Tonal Camera Deck
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (state.params.captureMode == CaptureMode.PRO_MANUAL) {
                    ProManualControlStrip(
                        proExposure = state.proExposure,
                        onSetManual = viewModel::setProManual,
                        onSelectIso = viewModel::setProIso,
                        onSelectShutter = viewModel::setProShutter
                    )
                }

                // Mode Dial Pills
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .background(SurfaceContainer, RoundedCornerShape(50))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    CaptureMode.entries.forEach { mode ->
                        val selected = state.params.captureMode == mode
                        val pillColor = when {
                            !selected -> Color.Transparent
                            mode == CaptureMode.CYBERFUSION -> Color(0xFF124652)
                            mode == CaptureMode.FLASH -> Color(0xFF513008)
                            mode == CaptureMode.TWILIGHT -> Color(0xFF1E1B4B)
                            mode == CaptureMode.PRO_MANUAL -> Color(0xFF1D3557)
                            mode == CaptureMode.SWEEP_PANO -> Color(0xFF0E4D5C)
                            mode == CaptureMode.VIDEO_720P -> Color(0xFF5D1818)
                            else -> PrimaryContainerDark
                        }
                        val textColor = when {
                            !selected -> OnSurfaceSecondary
                            mode == CaptureMode.CYBERFUSION || mode == CaptureMode.SWEEP_PANO -> SecondaryIceCyan
                            mode == CaptureMode.FLASH -> TertiaryXenonAmber
                            mode == CaptureMode.TWILIGHT -> Color(0xFFA5B4FC)
                            mode == CaptureMode.PRO_MANUAL -> PrimaryCyberCobalt
                            else -> OnSurfacePrimary
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(pillColor)
                                .clickable { viewModel.switchCaptureMode(mode) }
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = mode.displayLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = textColor
                            )
                        }
                    }
                }

                // Bottom Action Row: 100MSDCF Thumb | Fn | SHUTTER | Flip/Torch/QR
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GalleryThumbButton(
                            thumbRelPath = state.latestThumbnailPath,
                            onClick = onOpenGallery
                        )
                        Surface(
                            color = SurfaceContainer,
                            shape = CircleShape,
                            modifier = Modifier
                                .size(44.dp)
                                .clickable { showFnSheet = true }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = "Fn Menu",
                                    tint = PrimaryCyberCobalt
                                )
                            }
                        }
                    }

                    // Brushed-Silver Cyber-shot Two-Step Shutter Button
                    ShutterButton(
                        isVideoMode = state.params.captureMode == CaptureMode.VIDEO_720P,
                        isRecording = state.isRecordingVideo,
                        isSweepingPano = state.isSweepingPano,
                        isTimerActive = state.timerCountdownSec != null,
                        isCapturing = state.isCapturing,
                        onClick = {
                            viewModel.onShutterPressed(
                                hasAudioPermission = hasAudioPermission,
                                onNeedAudioPermission = onRequestAudioPermission
                            )
                        }
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (state.isRecordingVideo) {
                            IconButton(
                                onClick = viewModel::snapStillDuringVideo,
                                enabled = !state.isCapturing,
                                modifier = Modifier
                                    .size(44.dp)
                                    .background(SurfaceContainer, CircleShape)
                                    .border(1.dp, SecondaryIceCyan.copy(alpha = 0.5f), CircleShape)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CameraAlt,
                                    contentDescription = "Snap Still",
                                    tint = if (state.isCapturing) OnSurfaceSecondary else SecondaryIceCyan
                                )
                            }
                        }

                        if (state.hasFrontCamera && !state.isRecordingVideo && !state.isSweepingPano) {
                            IconButton(
                                onClick = viewModel::toggleFrontCamera,
                                modifier = Modifier
                                    .size(44.dp)
                                    .background(
                                        if (state.isFrontCamera) PrimaryContainerDark else SurfaceContainer,
                                        CircleShape
                                    )
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Cameraswitch,
                                    contentDescription = "Flip Camera",
                                    tint = if (state.isFrontCamera) SecondaryIceCyan else OnSurfacePrimary
                                )
                            }
                        }

                        if (state.params.captureMode == CaptureMode.VIDEO_720P) {
                            IconButton(
                                onClick = viewModel::toggleTorch,
                                modifier = Modifier
                                    .size(44.dp)
                                    .background(SurfaceContainer, CircleShape)
                            ) {
                                Icon(
                                    imageVector = if (state.torchEnabled) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                                    contentDescription = "Video Torch",
                                    tint = if (state.torchEnabled) TertiaryXenonAmber else OnSurfaceSecondary
                                )
                            }
                        } else {
                            IconButton(
                                onClick = onOpenRecipes,
                                modifier = Modifier
                                    .size(44.dp)
                                    .background(SurfaceContainer, CircleShape)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.QrCodeScanner,
                                    contentDescription = "QR Recipes",
                                    tint = OnSurfacePrimary
                                )
                            }
                        }
                    }
                }
            }
        }

        // Front-Camera Screen-Flash Gel Pulse Overlay
        state.screenFlashColorArgb?.let { argb ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(argb))
            )
        }
    }

    if (showFnSheet) {
        val diagnostics = remember(
            showFnSheet,
            state.hasRawSupport,
            state.hasTelephoto,
            state.supportsConcurrentPip
        ) {
            viewModel.hardwareDiagnostics()
        }
        FnQuickMenuSheet(
            state = state,
            onDismiss = { showFnSheet = false },
            onSwitchModel = viewModel::switchModel,
            onSelectPictureEffect = viewModel::setPictureEffect,
            onSelectLensAccessory = viewModel::setLensAccessory,
            onSelectImageSize = viewModel::setImageSize,
            onSetDateStamp = viewModel::setDateStamp,
            onEvChange = viewModel::setEvBias,
            onToggleLcdSim = viewModel::toggleLcdSimulation,
            onTogglePip = viewModel::togglePip,
            onToggleSoundMute = viewModel::toggleSoundMute,
            onSelectSelfTimer = viewModel::setSelfTimer,
            onSelectDriveMode = viewModel::setDriveMode,
            onSelectVideoQuality = viewModel::setVideoQuality,
            onCcdSmearChange = viewModel::setCcdSmear,
            onSaveMr = viewModel::saveMemoryRecall,
            onLoadMr = viewModel::loadMemoryRecall,
            onToggleFaceTracking = viewModel::toggleFaceTracking,
            onToggleSmileShutter = viewModel::toggleSmileShutter,
            onToggleGrid = viewModel::toggleGrid,
            onToggleHorizonLevel = viewModel::toggleHorizonLevel,
            diagnosticsText = diagnostics,
            onOpenRecipes = onOpenRecipes
        )
    }
}

@Composable
private fun ProManualControlStrip(
    proExposure: ProExposureSettings,
    onSetManual: (Boolean) -> Unit,
    onSelectIso: (Int) -> Unit,
    onSelectShutter: (Long) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(SurfaceContainer, RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (!proExposure.isManual) PrimaryContainerDark else Color.Transparent)
                    .border(1.dp, PrimaryCyberCobalt.copy(alpha = 0.5f), RoundedCornerShape(50))
                    .clickable { onSetManual(false) }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text("P AUTO", style = OsdTelemetryStyle.copy(fontSize = 11.sp), color = OnSurfacePrimary)
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (proExposure.isManual) PrimaryContainerDark else Color.Transparent)
                    .border(1.dp, TertiaryXenonAmber.copy(alpha = 0.6f), RoundedCornerShape(50))
                    .clickable { onSetManual(true) }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text("M MANUAL", style = OsdTelemetryStyle.copy(fontSize = 11.sp), color = TertiaryXenonAmber)
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = if (proExposure.isManual) {
                    "ISO${proExposure.manualIso}  ${ProExposureSettings.formatShutter(proExposure.manualShutterNs)}"
                } else "Program AE",
                style = OsdTelemetryStyle.copy(fontSize = 11.sp),
                color = SecondaryIceCyan
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("ISO", style = OsdTelemetryStyle.copy(fontSize = 10.sp), color = OnSurfaceSecondary)
            ProExposureSettings.ISO_PRESETS.forEach { iso ->
                val selected = proExposure.isManual && proExposure.manualIso == iso
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) PrimaryCyberCobaltFill else SurfaceContainerHigh)
                        .clickable { onSelectIso(iso) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text("$iso", style = OsdTelemetryStyle.copy(fontSize = 11.sp), color = Color.White)
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("SHUTTER", style = OsdTelemetryStyle.copy(fontSize = 10.sp), color = OnSurfaceSecondary)
            ProExposureSettings.SHUTTER_PRESETS.forEach { (label, ns) ->
                val selected = proExposure.isManual && proExposure.manualShutterNs == ns
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) Color(0xFF8A4B08) else SurfaceContainerHigh)
                        .clickable { onSelectShutter(ns) }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(label, style = OsdTelemetryStyle.copy(fontSize = 11.sp), color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun GalleryThumbButton(thumbRelPath: String?, onClick: () -> Unit) {
    val context = LocalContext.current
    val bmp = remember(thumbRelPath) {
        thumbRelPath?.let {
            val f = File(File(context.filesDir, "silverccd"), it)
            if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
        }
    }
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(SurfaceContainer)
            .border(1.5.dp, Color(0xFF394357), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "100MSDCF Gallery",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.PhotoLibrary,
                contentDescription = "100MSDCF Gallery",
                tint = OnSurfaceSecondary
            )
        }
    }
}

@Composable
private fun ShutterButton(
    isVideoMode: Boolean,
    isRecording: Boolean,
    isSweepingPano: Boolean,
    isTimerActive: Boolean,
    isCapturing: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(76.dp)
            .clip(CircleShape)
            .background(
                Brush.linearGradient(
                    colors = listOf(Color(0xFFE6ECF5), Color(0xFF94A3B8))
                )
            )
            .padding(4.dp)
            .clip(CircleShape)
            .background(Color(0xFF0E121A))
            .padding(4.dp)
            .clickable(enabled = !isCapturing, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        when {
            isCapturing -> CircularProgressIndicator(
                color = PrimaryCyberCobalt,
                strokeWidth = 3.dp,
                modifier = Modifier.size(30.dp)
            )
            isTimerActive -> Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(TertiaryXenonAmber)
            )
            isSweepingPano -> Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(SecondaryIceCyan)
            )
            isVideoMode && isRecording -> Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFFEF4444))
            )
            isVideoMode -> Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFEF4444))
            )
            else -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            colors = listOf(OsdSilverBezel, PrimaryCyberCobaltFill)
                        )
                    )
            )
        }
    }
}
