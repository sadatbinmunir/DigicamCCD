package com.silverccd.camera.ui.develop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.silverccd.camera.domain.model.CameraModelSpec
import com.silverccd.camera.domain.model.CaptureMode
import com.silverccd.camera.domain.model.DateStampMode
import com.silverccd.camera.domain.model.LensAccessory
import com.silverccd.camera.domain.model.PictureEffect
import com.silverccd.camera.ui.theme.OnSurfacePrimary
import com.silverccd.camera.ui.theme.OnSurfaceSecondary
import com.silverccd.camera.ui.theme.PrimaryCyberCobalt
import com.silverccd.camera.ui.theme.StatusWarningRed
import com.silverccd.camera.ui.theme.SurfaceContainerLow
import com.silverccd.camera.ui.theme.SurfaceVoid
import com.silverccd.camera.ui.theme.TertiaryXenonAmber

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReDevelopScreen(
    negativeId: String,
    viewModel: ReDevelopViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var showSaveRecipeDialog by remember { mutableStateOf(false) }
    var recipeName by remember { mutableStateOf("My 2012 Look") }

    LaunchedEffect(negativeId) {
        viewModel.loadNegative(negativeId)
    }

    Scaffold(
        containerColor = SurfaceVoid,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = SurfaceContainerLow,
                    titleContentColor = OnSurfacePrimary
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                title = {
                    Column {
                        Text("Re-Develop Lab", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = state.entity?.displayName ?: "Loading negative...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = OnSurfaceSecondary
                        )
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::toggleHistogram) {
                        Icon(
                            imageVector = Icons.Rounded.BarChart,
                            contentDescription = "Toggle Histogram",
                            tint = if (state.showHistogram) PrimaryCyberCobalt else OnSurfaceSecondary
                        )
                    }
                    IconButton(onClick = { showSaveRecipeDialog = true }) {
                        Icon(Icons.Rounded.BookmarkAdd, contentDescription = "Save Recipe")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            val showingOriginal = state.isComparingOriginal && state.originalBitmap != null
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.52f)
                    .background(SurfaceVoid)
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                viewModel.setComparingOriginal(true)
                                try {
                                    tryAwaitRelease()
                                } finally {
                                    viewModel.setComparingOriginal(false)
                                }
                            }
                        )
                    }
                    .padding(10.dp),
                contentAlignment = Alignment.Center
            ) {
                val bmp = if (showingOriginal) state.originalBitmap else state.previewBitmap
                if (bmp != null && !bmp.isRecycled) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = if (showingOriginal) "Original Negative" else "Edited Preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )

                    // Crisp ORIGINAL vs EDITED pill badge
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .background(
                                color = if (showingOriginal) TertiaryXenonAmber.copy(alpha = 0.92f)
                                else Color(0xCC0B0D11),
                                shape = RoundedCornerShape(50)
                            )
                            .border(
                                width = 1.dp,
                                color = if (showingOriginal) TertiaryXenonAmber
                                else PrimaryCyberCobalt.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(50)
                            )
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (showingOriginal) "ORIGINAL" else "EDITED",
                            color = if (showingOriginal) Color(0xFF0B0D11) else OnSurfacePrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            letterSpacing = 0.8.sp
                        )
                    }

                    if (state.originalBitmap != null && !showingOriginal) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(6.dp)
                                .background(Color(0x990B0D11), RoundedCornerShape(50))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "HOLD FOR ORIGINAL",
                                color = OnSurfaceSecondary,
                                fontSize = 9.sp,
                                fontFamily = FontFamily.Monospace,
                                letterSpacing = 0.5.sp
                            )
                        }
                    }
                }
                if (state.isRendering) {
                    CircularProgressIndicator(
                        color = PrimaryCyberCobalt,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(22.dp)
                    )
                }
                if (state.showHistogram && state.previewBitmap != null && !showingOriginal) {
                    HistogramOverlayCard(
                        bins = state.histogramBins,
                        clippedRatio = state.clippedHighlightRatio,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(0.48f)
                    .background(SurfaceContainerLow, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                state.statusMessage?.let {
                    Text(it, color = TertiaryXenonAmber, style = MaterialTheme.typography.labelLarge)
                }

                Text("Develop Mode & Body", style = MaterialTheme.typography.labelLarge, color = PrimaryCyberCobalt)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(CaptureMode.DAYLIGHT, CaptureMode.FLASH, CaptureMode.CYBERFUSION).forEach { m ->
                        FilterChip(
                            selected = state.params.captureMode == m,
                            onClick = { viewModel.switchMode(m) },
                            label = { Text(m.displayLabel) }
                        )
                    }
                    CameraModelSpec.entries.forEach { body ->
                        FilterChip(
                            selected = state.params.cameraModel == body,
                            onClick = { viewModel.switchModel(body) },
                            label = { Text(body.shortBadge) }
                        )
                    }
                }

                if (state.params.captureMode == CaptureMode.CYBERFUSION) {
                    SliderControl(
                        label = "CyberFusion Bokeh Radius",
                        value = state.params.bokehRadius,
                        range = 0f..28f,
                        onChange = { v -> viewModel.updateParams { it.copy(bokehRadius = v) } }
                    )
                }
                SliderControl(
                    label = "CCD Highlight Bloom",
                    value = state.params.highlightBloom,
                    range = 0f..0.45f,
                    onChange = { v -> viewModel.updateParams { it.copy(highlightBloom = v) } }
                )
                SliderControl(
                    label = "Shadow Crush",
                    value = state.params.shadowCrush,
                    range = 0f..0.55f,
                    onChange = { v -> viewModel.updateParams { it.copy(shadowCrush = v) } }
                )
                if (state.params.captureMode == CaptureMode.FLASH) {
                    SliderControl(
                        label = "Xenon Flash Coolness",
                        value = state.params.flashCoolness,
                        range = 0f..1f,
                        onChange = { v -> viewModel.updateParams { it.copy(flashCoolness = v) } }
                    )
                }
                SliderControl(
                    label = "CCD Sensor Grain",
                    value = state.params.ccdGrain,
                    range = 0f..0.65f,
                    onChange = { v -> viewModel.updateParams { it.copy(ccdGrain = v) } }
                )
                SliderControl(
                    label = "CCD Vertical Smear",
                    value = state.params.ccdSmear,
                    range = 0f..1.0f,
                    onChange = { v -> viewModel.updateParams { it.copy(ccdSmear = v) } }
                )
                SliderControl(
                    label = "25mm Corner Vignette",
                    value = state.params.vignette,
                    range = 0f..0.65f,
                    onChange = { v -> viewModel.updateParams { it.copy(vignette = v) } }
                )

                Text("Picture Effect & Clip-On Lens", style = MaterialTheme.typography.labelLarge, color = PrimaryCyberCobalt)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PictureEffect.entries.forEach { eff ->
                        FilterChip(
                            selected = state.params.pictureEffect == eff,
                            onClick = { viewModel.setEffect(eff) },
                            label = { Text(eff.label) }
                        )
                    }
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LensAccessory.entries.forEach { lens ->
                        FilterChip(
                            selected = state.params.lensAccessory == lens,
                            onClick = { viewModel.setLens(lens) },
                            label = { Text(lens.label) }
                        )
                    }
                }

                Text("Date Stamp & Year", style = MaterialTheme.typography.labelLarge, color = PrimaryCyberCobalt)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DateStampMode.entries.forEach { dm ->
                            FilterChip(
                                selected = state.params.dateStampMode == dm,
                                onClick = { viewModel.setDateStamp(dm, state.params.dateStampYear) },
                                label = { Text(dm.label) }
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            viewModel.setDateStamp(
                                state.params.dateStampMode,
                                (state.params.dateStampYear - 1).coerceAtLeast(1998)
                            )
                        }) { Icon(Icons.Rounded.Remove, null) }
                        Text("${state.params.dateStampYear}", color = TertiaryXenonAmber)
                        IconButton(onClick = {
                            viewModel.setDateStamp(
                                state.params.dateStampMode,
                                (state.params.dateStampYear + 1).coerceAtMost(2035)
                            )
                        }) { Icon(Icons.Rounded.Add, null) }
                    }
                }

                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = { viewModel.exportToGallery(onBack) },
                    enabled = !state.isExporting,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (state.isExporting) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                    } else {
                        Icon(Icons.Rounded.Check, contentDescription = null)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("Export Copy to DCIM/CyberShot")
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { viewModel.exportWigglegram() },
                        enabled = !state.isExporting,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("3D Wiggle GIF")
                    }
                    OutlinedButton(
                        onClick = { viewModel.exportAnaglyph() },
                        enabled = !state.isExporting,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("3D Anaglyph")
                    }
                }
            }
        }
    }

    if (showSaveRecipeDialog) {
        AlertDialog(
            onDismissRequest = { showSaveRecipeDialog = false },
            title = { Text("Save Camera Recipe") },
            text = {
                OutlinedTextField(
                    value = recipeName,
                    onValueChange = { recipeName = it },
                    label = { Text("Recipe Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.saveAsRecipe(recipeName)
                    showSaveRecipeDialog = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showSaveRecipeDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun HistogramOverlayCard(
    bins: IntArray,
    clippedRatio: Float,
    modifier: Modifier = Modifier
) {
    val clipPercent = (clippedRatio * 100f).coerceIn(0f, 100f)
    val isClipped = clipPercent > 2.0f
    Column(
        modifier = modifier
            .background(Color(0xCC0B0D11), RoundedCornerShape(10.dp))
            .border(
                width = 1.dp,
                color = if (isClipped) StatusWarningRed.copy(alpha = 0.8f) else Color(0x33FFFFFF),
                shape = RoundedCornerShape(10.dp)
            )
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.width(136.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "LUMA",
                color = OnSurfaceSecondary,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "CLIP %.1f%%".format(clipPercent),
                color = if (isClipped) StatusWarningRed else OnSurfaceSecondary,
                fontSize = 9.sp,
                fontWeight = if (isClipped) FontWeight.Bold else FontWeight.Normal,
                fontFamily = FontFamily.Monospace
            )
        }
        Canvas(
            modifier = Modifier
                .width(136.dp)
                .height(44.dp)
        ) {
            val w = size.width
            val h = size.height
            // Subtle quartile grid lines
            val gridColor = Color(0x22FFFFFF)
            for (q in 1..3) {
                val gx = w * (q / 4f)
                drawLine(gridColor, Offset(gx, 0f), Offset(gx, h), strokeWidth = 1f)
            }
            val binCount = bins.size.coerceAtLeast(1)
            val maxVal = (bins.maxOrNull() ?: 0).coerceAtLeast(1).toFloat()
            val barW = w / binCount.toFloat()
            for (i in 0 until binCount) {
                val norm = (bins[i] / maxVal).coerceIn(0f, 1f)
                val barH = norm * (h - 2f)
                if (barH <= 0f) continue
                val color = when {
                    i >= 62 && isClipped -> StatusWarningRed
                    i >= 62 -> TertiaryXenonAmber.copy(alpha = 0.85f)
                    else -> Color(0xFFDCEBFF).copy(alpha = 0.88f)
                }
                drawRect(
                    color = color,
                    topLeft = Offset(i * barW, h - barH),
                    size = Size((barW - 0.5f).coerceAtLeast(1f), barH)
                )
            }
            if (isClipped) {
                drawRect(
                    color = StatusWarningRed,
                    topLeft = Offset(w - 3.dp.toPx(), 0f),
                    size = Size(3.dp.toPx(), h)
                )
            }
        }
    }
}

@Composable
private fun SliderControl(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text("%.2f".format(value), style = MaterialTheme.typography.labelSmall, color = OnSurfaceSecondary)
        }
        Slider(value = value, onValueChange = onChange, valueRange = range)
    }
}
