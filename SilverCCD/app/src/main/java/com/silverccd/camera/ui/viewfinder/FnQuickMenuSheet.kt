package com.silverccd.camera.ui.viewfinder

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silverccd.camera.domain.model.CameraModelSpec
import com.silverccd.camera.domain.model.DateStampMode
import com.silverccd.camera.domain.model.ImageSizePreset
import com.silverccd.camera.domain.model.LensAccessory
import com.silverccd.camera.domain.model.PictureEffect
import com.silverccd.camera.domain.model.SelfTimerOption
import com.silverccd.camera.domain.model.ShutterDriveMode
import com.silverccd.camera.domain.model.VideoQualityPreset
import com.silverccd.camera.ui.theme.OnSurfacePrimary
import com.silverccd.camera.ui.theme.OnSurfaceSecondary
import com.silverccd.camera.ui.theme.OutlineSubtle
import com.silverccd.camera.ui.theme.PrimaryContainerDark
import com.silverccd.camera.ui.theme.PrimaryCyberCobalt
import com.silverccd.camera.ui.theme.SurfaceContainer
import com.silverccd.camera.ui.theme.SurfaceContainerLow
import com.silverccd.camera.ui.theme.TertiaryXenonAmber

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FnQuickMenuSheet(
    state: ViewfinderUiState,
    onDismiss: () -> Unit,
    onSwitchModel: (CameraModelSpec) -> Unit,
    onSelectPictureEffect: (PictureEffect) -> Unit,
    onSelectLensAccessory: (LensAccessory) -> Unit,
    onSelectImageSize: (ImageSizePreset) -> Unit,
    onSetDateStamp: (DateStampMode, Int) -> Unit,
    onEvChange: (Float) -> Unit,
    onToggleLcdSim: () -> Unit,
    onTogglePip: () -> Unit,
    onToggleSoundMute: () -> Unit,
    onSelectSelfTimer: (SelfTimerOption) -> Unit,
    onSelectDriveMode: (ShutterDriveMode) -> Unit,
    onSelectVideoQuality: (VideoQualityPreset) -> Unit,
    onCcdSmearChange: (Float) -> Unit,
    onSaveMr: (Int) -> Unit,
    onLoadMr: (Int) -> Unit,
    onToggleFaceTracking: () -> Unit,
    onToggleSmileShutter: () -> Unit,
    onToggleGrid: () -> Unit,
    onToggleHorizonLevel: () -> Unit,
    diagnosticsText: String,
    onOpenRecipes: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = SurfaceContainerLow,
        contentColor = OnSurfacePrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Cyber-shot Fn Menu", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = buildString {
                            append(if (state.hasRawSupport) "RAW16 Bayer" else "YUV Fallback")
                            append(" • ")
                            append(if (state.hasTelephoto) "Optical Tele" else "1.7x Crop Fusion")
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = OnSurfaceSecondary
                    )
                }
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onOpenRecipes()
                    },
                    shape = RoundedCornerShape(50)
                ) {
                    Icon(Icons.Rounded.QrCode2, contentDescription = null)
                    Text(" Recipes", modifier = Modifier.padding(start = 4.dp))
                }
            }

            SectionTitle("Camera Body")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CameraModelSpec.entries.forEach { model ->
                    val selected = state.params.cameraModel == model
                    FilterChip(
                        selected = selected,
                        onClick = { onSwitchModel(model) },
                        label = { Text("${model.modelTag} (1–${model.maxZoom.toInt()}x)") },
                        colors = chipColors()
                    )
                }
            }

            SectionTitle("Memory Recall (Persistent Slots)")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedButton(onClick = { onSaveMr(1) }, shape = RoundedCornerShape(50)) {
                    Text("Save MR1")
                }
                FilterChip(
                    selected = false,
                    enabled = state.hasMr1,
                    onClick = { onLoadMr(1) },
                    label = { Text("Load MR1") },
                    colors = chipColors()
                )
                OutlinedButton(onClick = { onSaveMr(2) }, shape = RoundedCornerShape(50)) {
                    Text("Save MR2")
                }
                FilterChip(
                    selected = false,
                    enabled = state.hasMr2,
                    onClick = { onLoadMr(2) },
                    label = { Text("Load MR2") },
                    colors = chipColors()
                )
            }

            SectionTitle("Self-Timer, Drive & Video Quality")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SelfTimerOption.entries.forEach { timer ->
                    FilterChip(
                        selected = state.selfTimer == timer,
                        onClick = { onSelectSelfTimer(timer) },
                        label = { Text("Timer ${timer.label}") },
                        colors = chipColors()
                    )
                }
                ShutterDriveMode.entries.forEach { drive ->
                    FilterChip(
                        selected = state.driveMode == drive,
                        onClick = { onSelectDriveMode(drive) },
                        label = { Text(drive.label) },
                        colors = chipColors()
                    )
                }
                VideoQualityPreset.entries.forEach { vq ->
                    FilterChip(
                        selected = state.videoQuality == vq,
                        onClick = { onSelectVideoQuality(vq) },
                        label = { Text(vq.label) },
                        colors = chipColors()
                    )
                }
            }

            SectionTitle("Picture Effect (2012 BIONZ)")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                PictureEffect.entries.forEach { eff ->
                    FilterChip(
                        selected = state.params.pictureEffect == eff,
                        onClick = { onSelectPictureEffect(eff) },
                        label = { Text(eff.label) },
                        colors = chipColors()
                    )
                }
            }

            SectionTitle("Clip-On Virtual Lens & Flash Gel")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LensAccessory.entries.forEach { lens ->
                    FilterChip(
                        selected = state.params.lensAccessory == lens,
                        onClick = { onSelectLensAccessory(lens) },
                        label = { Text(lens.label) },
                        colors = chipColors()
                    )
                }
            }

            SectionTitle("Image Size")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ImageSizePreset.entries.forEach { size ->
                    FilterChip(
                        selected = state.params.imageSize == size,
                        onClick = { onSelectImageSize(size) },
                        label = { Text(size.label) },
                        colors = chipColors()
                    )
                }
            }

            SectionTitle("Write Date (Orange LCD Stamp)")
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DateStampMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.params.dateStampMode == mode,
                            onClick = { onSetDateStamp(mode, state.params.dateStampYear) },
                            label = { Text(mode.label) },
                            colors = chipColors()
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Stamp Year", style = MaterialTheme.typography.bodyLarge)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        onSetDateStamp(state.params.dateStampMode, (state.params.dateStampYear - 1).coerceAtLeast(1998))
                    }) {
                        Icon(Icons.Rounded.Remove, contentDescription = "Year -1")
                    }
                    Text(
                        text = state.params.dateStampYear.toString(),
                        style = MaterialTheme.typography.titleMedium,
                        color = TertiaryXenonAmber
                    )
                    IconButton(onClick = {
                        onSetDateStamp(state.params.dateStampMode, (state.params.dateStampYear + 1).coerceAtMost(2035))
                    }) {
                        Icon(Icons.Rounded.Add, contentDescription = "Year +1")
                    }
                }
            }

            SectionTitle("CCD Vertical Smear (${(state.params.ccdSmear * 100).toInt()}%)")
            Slider(
                value = state.params.ccdSmear,
                onValueChange = onCcdSmearChange,
                valueRange = 0f..1f
            )

            SectionTitle("Exposure Bias (%.1f EV)".format(state.evBiasStops))
            Slider(
                value = state.evBiasStops,
                onValueChange = onEvChange,
                valueRange = -2.0f..2.0f,
                steps = 11
            )

            HorizontalDivider(color = OutlineSubtle)

            ToggleRow(
                title = "Face-Tracking AF Brackets",
                subtitle = "Real-time multi-face detection & AE priority",
                checked = state.faceTrackingEnabled,
                onCheckedChange = { onToggleFaceTracking() }
            )
            ToggleRow(
                title = "Smile Shutter Auto-Capture",
                subtitle = "2012 Cyber-shot signature auto-snap on big smiles",
                checked = state.smileShutterEnabled,
                onCheckedChange = { onToggleSmileShutter() }
            )
            ToggleRow(
                title = "230k-Dot 3.0\" LCD Simulation",
                subtitle = "Authentic high-contrast viewfinder preview (clean exports)",
                checked = state.lcdSimulationEnabled,
                onCheckedChange = { onToggleLcdSim() }
            )
            ToggleRow(
                title = "Dual-Camera PiP Reaction",
                subtitle = if (state.supportsConcurrentPip) "Concurrent front+back" else "Sequential reaction capture",
                checked = state.params.pipEnabled,
                onCheckedChange = { onTogglePip() }
            )
            ToggleRow(
                title = "Cyber-shot Shutter Audio & Haptics",
                subtitle = "Startup whir, zoom tick, AF chirp & mechanical shutter",
                checked = !state.soundMuted,
                onCheckedChange = { onToggleSoundMute() }
            )
            ToggleRow(
                title = "Rule-of-Thirds Grid",
                subtitle = "Subtle 3×3 viewfinder framing overlay",
                checked = state.gridEnabled,
                onCheckedChange = { onToggleGrid() }
            )
            ToggleRow(
                title = "Horizon Spirit Level",
                subtitle = "Center tilt bar (turns emerald within ±1.5°)",
                checked = state.horizonLevelEnabled,
                onCheckedChange = { onToggleHorizonLevel() }
            )

            Surface(
                color = SurfaceContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, OutlineSubtle, RoundedCornerShape(12.dp))
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "HARDWARE DIAGNOSTICS",
                        style = MaterialTheme.typography.labelSmall,
                        color = PrimaryCyberCobalt
                    )
                    Text(
                        text = diagnosticsText,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = OnSurfaceSecondary
                    )
                }
            }

            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(50)
            ) {
                Text("Done")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = PrimaryCyberCobalt
    )
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = OnSurfaceSecondary)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun chipColors() = FilterChipDefaults.filterChipColors(
    containerColor = SurfaceContainer,
    selectedContainerColor = PrimaryContainerDark,
    selectedLabelColor = OnSurfacePrimary
)
