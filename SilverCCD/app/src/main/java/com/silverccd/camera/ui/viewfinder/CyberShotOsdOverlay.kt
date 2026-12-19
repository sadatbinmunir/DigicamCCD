package com.silverccd.camera.ui.viewfinder

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silverccd.camera.datepreview.formatPreviewDateStamp
import com.silverccd.camera.domain.model.CameraModelSpec
import com.silverccd.camera.domain.model.CaptureMode
import com.silverccd.camera.domain.model.DateStampMode
import com.silverccd.camera.domain.model.LensAccessory
import com.silverccd.camera.domain.model.PictureEffect
import com.silverccd.camera.domain.model.ProExposureSettings
import com.silverccd.camera.domain.model.SelfTimerOption
import com.silverccd.camera.domain.model.ShutterDriveMode
import com.silverccd.camera.ui.theme.OnSurfacePrimary
import com.silverccd.camera.ui.theme.OsdAfGreen
import com.silverccd.camera.ui.theme.OsdBatteryGreen
import com.silverccd.camera.ui.theme.OsdDateAmber
import com.silverccd.camera.ui.theme.OsdScrimBlack
import com.silverccd.camera.ui.theme.OsdTelemetryStyle
import com.silverccd.camera.ui.theme.OsdsSonyBluePill
import com.silverccd.camera.ui.theme.PrimaryCyberCobalt
import com.silverccd.camera.ui.theme.SecondaryIceCyan
import com.silverccd.camera.ui.theme.StatusBionzEmerald
import com.silverccd.camera.ui.theme.TertiaryXenonAmber
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun CyberShotOsdOverlay(
    state: ViewfinderUiState,
    onSwitchModel: (CameraModelSpec) -> Unit,
    onCycleSelfTimer: () -> Unit,
    onCycleDriveMode: () -> Unit,
    onCycleVideoQuality: () -> Unit,
    onStepZoom: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()

        // Rule-of-Thirds 3x3 Framing Grid
        if (state.gridEnabled) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val color = Color.White.copy(alpha = 0.24f)
                val sw = 0.9.dp.toPx()
                val x1 = size.width / 3f
                val x2 = size.width * 2f / 3f
                val y1 = size.height / 3f
                val y2 = size.height * 2f / 3f
                drawLine(color, Offset(x1, 0f), Offset(x1, size.height), strokeWidth = sw)
                drawLine(color, Offset(x2, 0f), Offset(x2, size.height), strokeWidth = sw)
                drawLine(color, Offset(0f, y1), Offset(size.width, y1), strokeWidth = sw)
                drawLine(color, Offset(0f, y2), Offset(size.width, y2), strokeWidth = sw)
            }
        }

        // Horizon Spirit Level Bar (turns emerald within ±1.5°)
        if (state.horizonLevelEnabled && !state.isSweepingPano && state.timerCountdownSec == null) {
            val isLevel = abs(state.rollDegrees) <= 1.5f
            val levelColor = if (isLevel) StatusBionzEmerald else Color.White.copy(alpha = 0.85f)
            val clampedRoll = state.rollDegrees.coerceIn(-45f, 45f)
            Box(
                modifier = Modifier.align(Alignment.Center),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(width = 148.dp, height = 40.dp)) {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val tickOuter = size.width * 0.48f
                    val tickInner = size.width * 0.36f
                    val refColor = if (isLevel) StatusBionzEmerald.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.38f)
                    val refStroke = 1.4.dp.toPx()
                    drawLine(refColor, Offset(cx - tickOuter, cy), Offset(cx - tickInner, cy), strokeWidth = refStroke)
                    drawLine(refColor, Offset(cx + tickInner, cy), Offset(cx + tickOuter, cy), strokeWidth = refStroke)
                    drawLine(refColor, Offset(cx, cy - 5.dp.toPx()), Offset(cx, cy + 5.dp.toPx()), strokeWidth = 1.dp.toPx())

                    rotate(degrees = clampedRoll, pivot = Offset(cx, cy)) {
                        val barHalf = size.width * 0.30f
                        val gap = 7.dp.toPx()
                        val barStroke = if (isLevel) 2.6.dp.toPx() else 2.0.dp.toPx()
                        drawLine(levelColor, Offset(cx - barHalf, cy), Offset(cx - gap, cy), strokeWidth = barStroke)
                        drawLine(levelColor, Offset(cx + gap, cy), Offset(cx + barHalf, cy), strokeWidth = barStroke)
                        drawCircle(
                            color = levelColor,
                            radius = 3.dp.toPx(),
                            center = Offset(cx, cy),
                            style = Stroke(width = 1.6.dp.toPx())
                        )
                    }
                }
            }
        }

        // Multi-Face Tracking & Smile Shutter Brackets
        if (state.trackedFaces.isNotEmpty()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                state.trackedFaces.forEach { face ->
                    val l = face.normLeft * size.width
                    val t = face.normTop * size.height
                    val r = face.normRight * size.width
                    val b = face.normBottom * size.height
                    val fw = (r - l).coerceAtLeast(24f)
                    val fh = (b - t).coerceAtLeast(24f)
                    val len = minOf(fw, fh) * 0.24f
                    val boxColor = when {
                        state.smileShutterEnabled && face.smilingProbability >= 0.55f -> OsdAfGreen
                        face.isPrimary -> TertiaryXenonAmber
                        else -> Color(0xAAFFFFFF)
                    }
                    val sw = if (face.isPrimary) 2.4.dp.toPx() else 1.5.dp.toPx()
                    drawLine(boxColor, Offset(l, t), Offset(l + len, t), strokeWidth = sw)
                    drawLine(boxColor, Offset(l, t), Offset(l, t + len), strokeWidth = sw)
                    drawLine(boxColor, Offset(r, t), Offset(r - len, t), strokeWidth = sw)
                    drawLine(boxColor, Offset(r, t), Offset(r, t + len), strokeWidth = sw)
                    drawLine(boxColor, Offset(l, b), Offset(l + len, b), strokeWidth = sw)
                    drawLine(boxColor, Offset(l, b), Offset(l, b - len), strokeWidth = sw)
                    drawLine(boxColor, Offset(r, b), Offset(r - len, b), strokeWidth = sw)
                    drawLine(boxColor, Offset(r, b), Offset(r, b - len), strokeWidth = sw)

                    if (state.smileShutterEnabled && face.isPrimary) {
                        val barW = fw * face.smilingProbability.coerceIn(0f, 1f)
                        drawRect(
                            color = Color(0x88000000),
                            topLeft = Offset(l, (b + 6f).coerceAtMost(size.height - 8f)),
                            size = Size(fw, 5f)
                        )
                        drawRect(
                            color = OsdAfGreen,
                            topLeft = Offset(l, (b + 6f).coerceAtMost(size.height - 8f)),
                            size = Size(barW, 5f)
                        )
                    }
                }
            }
        }

        // Top HUD Strip
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val models = CameraModelSpec.entries
                    val nextModel = models[(models.indexOf(state.params.cameraModel) + 1) % models.size]

                    OsdBadge(
                        text = state.params.cameraModel.shortBadge,
                        bg = OsdsSonyBluePill,
                        border = PrimaryCyberCobalt,
                        modifier = Modifier.clickable { onSwitchModel(nextModel) }
                    )
                    OsdBadge(
                        text = state.params.captureMode.osdBadge,
                        bg = when (state.params.captureMode) {
                            CaptureMode.CYBERFUSION -> Color(0xCC0D4A52)
                            CaptureMode.FLASH -> Color(0xCC5A3206)
                            CaptureMode.TWILIGHT -> Color(0xCC1E1B4B)
                            CaptureMode.PRO_MANUAL -> Color(0xCC1E293B)
                            CaptureMode.SWEEP_PANO -> Color(0xCC164E63)
                            CaptureMode.VIDEO_720P -> Color(0xCC7F1D1D)
                            CaptureMode.DAYLIGHT -> OsdScrimBlack
                        },
                        border = when (state.params.captureMode) {
                            CaptureMode.CYBERFUSION -> SecondaryIceCyan
                            CaptureMode.FLASH -> TertiaryXenonAmber
                            CaptureMode.TWILIGHT -> Color(0xFFA5B4FC)
                            CaptureMode.PRO_MANUAL -> PrimaryCyberCobalt
                            CaptureMode.SWEEP_PANO -> SecondaryIceCyan
                            CaptureMode.VIDEO_720P -> Color(0xFFF87171)
                            CaptureMode.DAYLIGHT -> Color(0x88FFFFFF)
                        }
                    )
                    OsdBadge(
                        text = state.params.imageSize.label,
                        bg = OsdScrimBlack,
                        border = Color(0x66FFFFFF)
                    )
                    if (state.isFrontCamera) {
                        OsdBadge("SELFIE", Color(0xCC3B1D5E), SecondaryIceCyan)
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (state.params.captureMode == CaptureMode.DAYLIGHT) {
                        OsdBadge(
                            text = state.sceneDetection.badgeText,
                            bg = Color(0xCC113826),
                            border = OsdBatteryGreen
                        )
                    }
                    CyberBatteryMeter(percent = state.batteryPercent)
                }
            }

            // Secondary HUD telemetry & quick toggles row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (state.params.captureMode == CaptureMode.VIDEO_720P) {
                        OsdBadge(
                            text = state.videoQuality.badge,
                            bg = Color(0xCC5D1818),
                            border = TertiaryXenonAmber,
                            modifier = Modifier.clickable(onClick = onCycleVideoQuality)
                        )
                    } else if (state.params.captureMode != CaptureMode.SWEEP_PANO) {
                        OsdBadge(
                            text = if (state.selfTimer == SelfTimerOption.OFF) "⏱ OFF" else "⏱ ${state.selfTimer.label}",
                            bg = if (state.selfTimer != SelfTimerOption.OFF) Color(0xCC5A3206) else OsdScrimBlack,
                            border = if (state.selfTimer != SelfTimerOption.OFF) TertiaryXenonAmber else Color(0x55FFFFFF),
                            modifier = Modifier.clickable(onClick = onCycleSelfTimer)
                        )
                        OsdBadge(
                            text = state.driveMode.shortBadge,
                            bg = if (state.driveMode != ShutterDriveMode.SINGLE) Color(0xCC123A63) else OsdScrimBlack,
                            border = if (state.driveMode != ShutterDriveMode.SINGLE) PrimaryCyberCobalt else Color(0x55FFFFFF),
                            modifier = Modifier.clickable(onClick = onCycleDriveMode)
                        )
                    }
                    if (state.smileShutterEnabled) {
                        OsdBadge("☺ SMILE", Color(0xCC113826), OsdBatteryGreen)
                    }
                    if (state.params.pictureEffect != PictureEffect.STANDARD) {
                        OsdBadge(state.params.pictureEffect.label.uppercase(), OsdScrimBlack, SecondaryIceCyan)
                    }
                    if (state.params.lensAccessory != LensAccessory.NONE) {
                        OsdBadge(state.params.lensAccessory.label.uppercase(), OsdScrimBlack, TertiaryXenonAmber)
                    }
                    if (state.lcdSimulationEnabled) {
                        OsdBadge("230k", OsdScrimBlack, PrimaryCyberCobalt)
                    }
                    if (state.params.pipEnabled) {
                        OsdBadge(
                            text = if (state.supportsConcurrentPip) "PiP LIVE" else "PiP SEQ",
                            bg = OsdScrimBlack,
                            border = SecondaryIceCyan
                        )
                    }
                }

                val isoDisplay = if (state.params.captureMode == CaptureMode.PRO_MANUAL && state.proExposure.isManual) {
                    state.proExposure.manualIso
                } else state.liveIso
                val shutterStr = if (state.params.captureMode == CaptureMode.PRO_MANUAL && state.proExposure.isManual) {
                    ProExposureSettings.formatShutter(state.proExposure.manualShutterNs)
                } else {
                    ProExposureSettings.formatShutter(state.liveExposureNs)
                }
                Text(
                    text = "ISO$isoDisplay  $shutterStr",
                    style = OsdTelemetryStyle,
                    color = OnSurfacePrimary,
                    modifier = Modifier
                        .background(OsdScrimBlack, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }

        // Self-Timer Countdown & Pulsing LED
        state.timerCountdownSec?.let { sec ->
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color(0xBB0B0D11), RoundedCornerShape(20.dp))
                    .border(
                        width = 1.5.dp,
                        color = if (state.timerLedLit) Color(0xFFEF4444) else TertiaryXenonAmber,
                        shape = RoundedCornerShape(20.dp)
                    )
                    .padding(horizontal = 26.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(if (state.timerLedLit) Color(0xFFFF3B30) else Color(0x44FF3B30))
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "$sec",
                    style = OsdTelemetryStyle.copy(fontSize = 44.sp, fontWeight = FontWeight.ExtraBold),
                    color = TertiaryXenonAmber
                )
                Text(
                    text = "TAP SHUTTER TO CANCEL",
                    style = OsdTelemetryStyle.copy(fontSize = 9.sp),
                    color = Color(0xCCFFFFFF)
                )
            }
        }

        // iSweep Panorama Guide Rail
        if (state.params.captureMode == CaptureMode.SWEEP_PANO) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth(0.84f)
                    .background(Color(0xAA0B0D11), RoundedCornerShape(14.dp))
                    .border(1.dp, SecondaryIceCyan.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = if (state.isSweepingPano) {
                        "SWEEPING  ${state.panoCapturedCount}/7  ►  (TAP TO FINISH)"
                    } else {
                        "iSWEEP PANORAMA  •  TAP SHUTTER & PAN RIGHT ►"
                    },
                    style = OsdTelemetryStyle.copy(fontSize = 11.sp),
                    color = SecondaryIceCyan
                )
                LinearProgressIndicator(
                    progress = { state.panoProgress.coerceIn(0f, 1f) },
                    color = TertiaryXenonAmber,
                    trackColor = Color(0x33FFFFFF),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                )
            }
        }

        // Recording Timer
        if (state.isRecordingVideo) {
            val mins = state.recordingSeconds / 60
            val secs = state.recordingSeconds % 60
            Row(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 64.dp)
                    .background(Color(0xCC991B1B), RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.White)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "REC %02d:%02d  %s".format(mins, secs, state.videoQuality.badge),
                    style = OsdTelemetryStyle,
                    color = Color.White
                )
            }
        }

        // Animated Multi-Point Green AF Brackets
        AnimatedVisibility(
            visible = state.afState.visible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.offset {
                val px = (state.afState.normX * boxW).roundToInt() - 44
                val py = (state.afState.normY * boxH).roundToInt() - 44
                IntOffset(px, py)
            }
        ) {
            AfBracketsGraphic(locked = state.afState.locked)
        }

        // Vertical EV Gesture Indicator
        AnimatedVisibility(
            visible = state.evGestureVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 14.dp)
        ) {
            Column(
                modifier = Modifier
                    .background(OsdScrimBlack, RoundedCornerShape(12.dp))
                    .border(1.dp, TertiaryXenonAmber.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("EV", style = OsdTelemetryStyle.copy(fontSize = 10.sp), color = TertiaryXenonAmber)
                val evNorm = ((state.evBiasStops + 2.0f) / 4.0f).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .width(6.dp)
                        .height(92.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color(0x33FFFFFF)),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height((92f * evNorm).dp)
                            .background(TertiaryXenonAmber)
                    )
                }
                Text(
                    text = "%+.1f".format(state.evBiasStops),
                    style = OsdTelemetryStyle.copy(fontSize = 10.sp),
                    color = Color.White
                )
            }
        }

        // Bottom inside-viewfinder bar: W [||||----] T Zoom Rocker + Live Date Preview
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (state.params.dateStampMode != DateStampMode.OFF) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = formatPreviewDateStamp(
                            state.params.dateStampMode,
                            state.params.dateStampYear
                        ),
                        style = OsdTelemetryStyle.copy(fontSize = 13.sp, letterSpacing = 1.1.sp),
                        color = OsdDateAmber,
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .background(Color(0x55000000), RoundedCornerShape(3.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }

            SteppedZoomBar(
                zoomRatio = state.params.zoomRatio,
                maxZoom = state.params.cameraModel.maxZoom,
                eqFocalMm = state.params.cameraModel.eqFocalMm(state.params.zoomRatio),
                onZoomOut = { onStepZoom(-1) },
                onZoomIn = { onStepZoom(+1) }
            )
        }
    }
}

@Composable
private fun OsdBadge(
    text: String,
    bg: Color,
    border: Color,
    modifier: Modifier = Modifier
) {
    Text(
        text = text,
        style = OsdTelemetryStyle,
        color = Color.White,
        modifier = modifier
            .background(bg, RoundedCornerShape(4.dp))
            .border(1.dp, border, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

@Composable
private fun CyberBatteryMeter(percent: Int) {
    val segments = ((percent / 25f).roundToInt()).coerceIn(1, 4)
    Row(
        modifier = Modifier
            .background(OsdScrimBlack, RoundedCornerShape(4.dp))
            .border(1.dp, Color(0x88FFFFFF), RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        for (i in 1..4) {
            Box(
                modifier = Modifier
                    .width(5.dp)
                    .height(9.dp)
                    .background(
                        if (i <= segments) OsdBatteryGreen else Color(0x33FFFFFF),
                        RoundedCornerShape(1.dp)
                    )
            )
        }
        Spacer(Modifier.width(3.dp))
        Text(text = "$percent%", style = OsdTelemetryStyle.copy(fontSize = 10.sp), color = Color.White)
    }
}

@Composable
private fun SteppedZoomBar(
    zoomRatio: Float,
    maxZoom: Float,
    eqFocalMm: Int,
    onZoomOut: () -> Unit,
    onZoomIn: () -> Unit
) {
    val progress = ((zoomRatio - 1.0f) / (maxZoom - 1.0f).coerceAtLeast(1f)).coerceIn(0f, 1f)
    val totalTicks = 10
    val filledTicks = (progress * totalTicks).roundToInt()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(OsdScrimBlack, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "W",
            style = OsdTelemetryStyle.copy(fontWeight = FontWeight.ExtraBold, fontSize = 13.sp),
            color = PrimaryCyberCobalt,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .clickable(onClick = onZoomOut)
                .padding(horizontal = 8.dp, vertical = 2.dp)
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (i in 0 until totalTicks) {
                Box(
                    modifier = Modifier
                        .width(10.dp)
                        .height(if (i < filledTicks) 10.dp else 6.dp)
                        .background(
                            color = if (i < filledTicks) PrimaryCyberCobalt else Color(0x44FFFFFF),
                            shape = RoundedCornerShape(1.5.dp)
                        )
                )
            }
        }

        Text(
            text = "T",
            style = OsdTelemetryStyle.copy(fontWeight = FontWeight.ExtraBold, fontSize = 13.sp),
            color = PrimaryCyberCobalt,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .clickable(onClick = onZoomIn)
                .padding(horizontal = 8.dp, vertical = 2.dp)
        )

        Text(
            text = "%.1fx (%dmm)".format(zoomRatio, eqFocalMm),
            style = OsdTelemetryStyle.copy(fontSize = 11.sp),
            color = Color.White
        )
    }
}

@Composable
private fun AfBracketsGraphic(locked: Boolean) {
    val color = if (locked) OsdAfGreen else Color.White
    Canvas(modifier = Modifier.size(64.dp)) {
        val len = size.width * 0.28f
        val stroke = Stroke(width = 2.6.dp.toPx())
        drawLine(color, Offset(0f, 0f), Offset(len, 0f), strokeWidth = stroke.width)
        drawLine(color, Offset(0f, 0f), Offset(0f, len), strokeWidth = stroke.width)
        drawLine(color, Offset(size.width, 0f), Offset(size.width - len, 0f), strokeWidth = stroke.width)
        drawLine(color, Offset(size.width, 0f), Offset(size.width, len), strokeWidth = stroke.width)
        drawLine(color, Offset(0f, size.height), Offset(len, size.height), strokeWidth = stroke.width)
        drawLine(color, Offset(0f, size.height), Offset(0f, size.height - len), strokeWidth = stroke.width)
        drawLine(color, Offset(size.width, size.height), Offset(size.width - len, size.height), strokeWidth = stroke.width)
        drawLine(color, Offset(size.width, size.height), Offset(size.width, size.height - len), strokeWidth = stroke.width)

        if (locked) {
            drawRect(
                color = color.copy(alpha = 0.45f),
                topLeft = Offset(size.width * 0.35f, size.height * 0.35f),
                size = Size(size.width * 0.30f, size.height * 0.30f),
                style = Stroke(width = 1.5.dp.toPx())
            )
        }
    }
}
