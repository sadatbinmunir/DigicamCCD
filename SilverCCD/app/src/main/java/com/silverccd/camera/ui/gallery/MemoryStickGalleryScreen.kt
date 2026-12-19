package com.silverccd.camera.ui.gallery

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.silverccd.camera.data.db.CaptureNegativeEntity
import com.silverccd.camera.domain.model.DevelopParameters
import com.silverccd.camera.ui.theme.OnSurfacePrimary
import com.silverccd.camera.ui.theme.OnSurfaceSecondary
import com.silverccd.camera.ui.theme.PrimaryCyberCobalt
import com.silverccd.camera.ui.theme.PrimaryCyberCobaltFill
import com.silverccd.camera.ui.theme.SecondaryIceCyan
import com.silverccd.camera.ui.theme.SurfaceContainer
import com.silverccd.camera.ui.theme.SurfaceContainerHigh
import com.silverccd.camera.ui.theme.SurfaceContainerLow
import com.silverccd.camera.ui.theme.SurfaceVoid
import com.silverccd.camera.ui.theme.TertiaryXenonAmber

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoryStickGalleryScreen(
    viewModel: GalleryViewModel,
    activeCameraParams: DevelopParameters,
    onBack: () -> Unit,
    onReDevelop: (String) -> Unit,
    onOpenContactSheet: (List<String>) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var inspectedEntity by remember { mutableStateOf<CaptureNegativeEntity?>(null) }
    var showVaultDialog by remember { mutableStateOf(false) }
    var showBatchRecipeDialog by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.importPhoto(uri, activeCameraParams)
        }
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
                        Text("100MSDCF", style = MaterialTheme.typography.titleLarge)
                        Text(
                            text = "Memory Stick PRO Duo • ${state.items.size} negatives • ${state.vaultSizeMb} MB",
                            style = MaterialTheme.typography.bodyMedium,
                            color = OnSurfaceSecondary
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showVaultDialog = true }) {
                        Icon(
                            imageVector = Icons.Rounded.CleaningServices,
                            contentDescription = "Manage Vault Storage",
                            tint = if (state.vaultSizeMb > state.vaultCapMb * 0.75) TertiaryXenonAmber else OnSurfacePrimary
                        )
                    }
                    IconButton(onClick = viewModel::toggleSelectionMode) {
                        Icon(
                            imageVector = Icons.Rounded.GridView,
                            contentDescription = "Photo Dump Select",
                            tint = if (state.isSelectionMode) PrimaryCyberCobalt else OnSurfacePrimary
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            if (state.isSelectionMode && state.selectedIds.isNotEmpty()) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (state.selectedIds.size >= 2) {
                        FloatingActionButton(
                            onClick = { if (!state.isBusyAction) showBatchRecipeDialog = true },
                            containerColor = SurfaceContainerHigh,
                            contentColor = TertiaryXenonAmber
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (state.isBusyAction) {
                                    CircularProgressIndicator(
                                        color = TertiaryXenonAmber,
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(Icons.Rounded.AutoFixHigh, contentDescription = null)
                                }
                                Spacer(Modifier.width(8.dp))
                                Text("Apply Recipe (${state.selectedIds.size})")
                            }
                        }
                    }
                    FloatingActionButton(
                        onClick = { onOpenContactSheet(state.selectedIds.toList()) },
                        containerColor = PrimaryCyberCobaltFill,
                        contentColor = Color.White
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Collections, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (state.selectedIds.size == 1) "LCD Frame (1)"
                                else "Studio (${state.selectedIds.size})"
                            )
                        }
                    }
                }
            } else {
                FloatingActionButton(
                    onClick = {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    containerColor = PrimaryCyberCobaltFill,
                    contentColor = Color.White
                ) {
                    if (state.isImporting) {
                        CircularProgressIndicator(color = Color.White, modifier = Modifier.size(22.dp))
                    } else {
                        Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = "Import Photo")
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                GalleryFilter.entries.forEach { f ->
                    FilterChip(
                        selected = state.filter == f,
                        onClick = { viewModel.setFilter(f) },
                        label = { Text(f.label) }
                    )
                }
            }

            state.statusMessage?.let { msg ->
                Surface(
                    color = SurfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .clickable { viewModel.clearMessage() },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TertiaryXenonAmber,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            if (state.isSelectionMode) {
                Surface(
                    color = SurfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = "Select 1 photo for Cyber-shot LCD Frame, or 2–9 for Contact Sheet / IG Carousel (${state.selectedIds.size}/9)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = SecondaryIceCyan,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            if (state.items.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No negatives in 100MSDCF yet", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Shoot a photo or tap + to develop an existing gallery image.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = OnSurfaceSecondary
                        )
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(
                        start = 10.dp,
                        end = 10.dp,
                        top = 10.dp,
                        bottom = if (state.isSelectionMode && state.selectedIds.size >= 2) 152.dp else 88.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(state.items, key = { it.id }) { item ->
                        val isSelected = state.selectedIds.contains(item.id)
                        val thumbFile = remember(item.thumbnailPath) { viewModel.resolveFile(item.thumbnailPath) }
                        val thumbBmp = remember(thumbFile) {
                            if (thumbFile.exists()) BitmapFactory.decodeFile(thumbFile.absolutePath) else null
                        }

                        Box(
                            modifier = Modifier
                                .aspectRatio(4f / 3f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(SurfaceContainer)
                                .border(
                                    width = if (isSelected) 2.5.dp else 0.5.dp,
                                    color = if (isSelected) PrimaryCyberCobalt else Color(0xFF283040),
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable {
                                    if (state.isSelectionMode) {
                                        viewModel.toggleSelectItem(item.id)
                                    } else {
                                        inspectedEntity = item
                                    }
                                }
                        ) {
                            if (thumbBmp != null) {
                                Image(
                                    bitmap = thumbBmp.asImageBitmap(),
                                    contentDescription = item.displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }

                            Text(
                                text = item.cameraModel.replace("DSC_", ""),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White,
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(4.dp)
                                    .background(Color(0xAA000000), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            )

                            if (item.negativePath.isBlank()) {
                                Text(
                                    text = "JPG",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TertiaryXenonAmber,
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(4.dp)
                                        .background(Color(0xBB000000), RoundedCornerShape(4.dp))
                                        .padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }

                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = PrimaryCyberCobalt,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(4.dp)
                                        .background(Color.Black, CircleShape)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    inspectedEntity?.let { entity ->
        Dialog(
            onDismissRequest = { inspectedEntity = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                color = SurfaceVoid,
                modifier = Modifier.fillMaxSize()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { inspectedEntity = null }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Close", tint = OnSurfacePrimary)
                        }
                        Text(entity.displayName, style = MaterialTheme.typography.titleMedium, color = OnSurfacePrimary)
                        IconButton(onClick = {
                            viewModel.deleteItem(entity)
                            inspectedEntity = null
                        }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete", tint = Color(0xFFF87171))
                        }
                    }

                    AsyncImage(
                        model = entity.mediaStoreUri,
                        contentDescription = entity.displayName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(vertical = 8.dp)
                    )

                    Surface(
                        color = SurfaceContainerLow,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            val shutter = (1_000_000_000L / entity.shutterSpeedNs.coerceAtLeast(1L)).coerceIn(1L, 4000L)
                            Text(
                                text = "SONY ${entity.cameraModel.replace("_", "-")} • ${entity.captureMode}",
                                style = MaterialTheme.typography.titleMedium,
                                color = TertiaryXenonAmber
                            )
                            Text(
                                text = "${entity.focalLengthMm.toInt()}mm eq. • 1/${shutter}s • ISO ${entity.iso} • ${entity.width}x${entity.height}",
                                style = MaterialTheme.typography.labelSmall,
                                color = OnSurfaceSecondary
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { viewModel.exportWigglegram(entity) },
                                    enabled = !state.isBusyAction,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("3D Wiggle")
                                }
                                OutlinedButton(
                                    onClick = { viewModel.exportAnaglyph(entity) },
                                    enabled = !state.isBusyAction,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("3D Anaglyph")
                                }
                                OutlinedButton(
                                    onClick = {
                                        val id = entity.id
                                        inspectedEntity = null
                                        onOpenContactSheet(listOf(id))
                                    },
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("LCD Frame")
                                }
                            }
                            if (state.statusMessage != null) {
                                Text(
                                    text = state.statusMessage!!,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SecondaryIceCyan
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = {
                                        val id = entity.id
                                        inspectedEntity = null
                                        onReDevelop(id)
                                    },
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.AutoFixHigh, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Re-Develop Negative")
                                }
                                OutlinedButton(
                                    onClick = { inspectedEntity = null },
                                    shape = RoundedCornerShape(50)
                                ) {
                                    Text("Close")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showBatchRecipeDialog) {
        AlertDialog(
            onDismissRequest = { showBatchRecipeDialog = false },
            title = { Text("Batch Apply Recipe") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Re-develop ${state.selectedIds.size} selected shot(s) into DCIM/CyberShot while preserving each shot's original timestamp & EXIF.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = OnSurfaceSecondary
                    )
                    if (state.recipes.isEmpty()) {
                        Text(
                            text = "No saved recipes found yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TertiaryXenonAmber
                        )
                    } else {
                        state.recipes.forEach { recipe ->
                            Surface(
                                color = SurfaceContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showBatchRecipeDialog = false
                                        viewModel.batchApplyRecipe(recipe)
                                    }
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = recipe.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = OnSurfacePrimary
                                    )
                                    Text(
                                        text = "${recipe.author} • ${if (recipe.isBuiltIn) "Built-in" else "Custom"}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = OnSurfaceSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { showBatchRecipeDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showVaultDialog) {
        val ratio = (state.vaultSizeMb.toFloat() / state.vaultCapMb.coerceAtLeast(1)).coerceIn(0f, 1f)
        AlertDialog(
            onDismissRequest = { showVaultDialog = false },
            title = { Text("Negative Vault Storage") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "${state.vaultSizeMb} MB used of ${state.vaultCapMb} MB soft cap",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    LinearProgressIndicator(
                        progress = { ratio },
                        color = if (ratio > 0.75f) TertiaryXenonAmber else PrimaryCyberCobalt,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "Purging removes heavy raw negatives & depth masks for older shots while keeping your public DCIM/CyberShot JPEGs and gallery thumbnails untouched.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = OnSurfaceSecondary
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.purgeOldestNegativesKeepJpegs(keepNewest = 5)
                        showVaultDialog = false
                    }
                ) {
                    Text("Keep 5 Newest")
                }
            },
            dismissButton = {
                TextButton(onClick = { showVaultDialog = false }) { Text("Close") }
            }
        )
    }
}
