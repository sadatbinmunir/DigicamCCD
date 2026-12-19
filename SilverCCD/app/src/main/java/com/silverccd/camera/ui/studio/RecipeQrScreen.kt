package com.silverccd.camera.ui.studio

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.silverccd.camera.data.db.CameraRecipeEntity
import com.silverccd.camera.data.export.RecipeQrCodec
import com.silverccd.camera.data.repository.GalleryDevelopRepository
import com.silverccd.camera.domain.model.DevelopParameters
import com.silverccd.camera.ui.theme.OnSurfacePrimary
import com.silverccd.camera.ui.theme.OnSurfaceSecondary
import com.silverccd.camera.ui.theme.PrimaryCyberCobalt
import com.silverccd.camera.ui.theme.SurfaceContainer
import com.silverccd.camera.ui.theme.SurfaceContainerLow
import com.silverccd.camera.ui.theme.SurfaceVoid
import com.silverccd.camera.ui.theme.TertiaryXenonAmber
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecipeQrScreen(
    currentCameraParams: DevelopParameters,
    repository: GalleryDevelopRepository,
    onApplyRecipe: (DevelopParameters) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val recipes by repository.observeRecipes().collectAsStateWithLifecycle(initialValue = emptyList())

    var activeQrEntity by remember { mutableStateOf<CameraRecipeEntity?>(null) }
    var qrCardBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var showLiveScanner by remember { mutableStateOf(false) }
    var newRecipeName by remember { mutableStateOf("My CCD Preset") }
    var statusText by remember { mutableStateOf<String?>(null) }

    val qrImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            val decoded = bmp?.let { RecipeQrCodec.decodeFromBitmap(it) }
            bmp?.recycle()
            if (decoded != null) {
                scope.launch {
                    repository.saveCustomRecipe(decoded.name, decoded.author, decoded.params)
                    statusText = "Imported QR Recipe: ${decoded.name}"
                }
            } else {
                statusText = "No valid SilverCCD QR recipe found in image"
            }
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
                        Text("Camera Recipes & QR", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Export & scan 2012 BIONZ look presets",
                            style = MaterialTheme.typography.bodyMedium,
                            color = OnSurfaceSecondary
                        )
                    }
                },
                actions = {
                    IconButton(onClick = {
                        qrImagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) {
                        Icon(Icons.Rounded.QrCodeScanner, contentDescription = "Scan QR Image")
                    }
                    IconButton(onClick = { showCreateDialog = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = "Save Current")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            statusText?.let {
                Text(it, color = TertiaryXenonAmber, style = MaterialTheme.typography.labelLarge)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { showLiveScanner = true },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.CameraAlt, null)
                    Spacer(Modifier.width(4.dp))
                    Text("Live Scan")
                }
                OutlinedButton(
                    onClick = { showCreateDialog = true },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Add, null)
                    Spacer(Modifier.width(4.dp))
                    Text("Save Look")
                }
                OutlinedButton(
                    onClick = {
                        qrImagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    shape = RoundedCornerShape(50)
                ) {
                    Icon(Icons.Rounded.QrCodeScanner, null)
                }
            }

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(recipes, key = { it.id }) { recipe ->
                    val parsed = remember(recipe) { repository.decodeRecipeParams(recipe) }
                    Card(
                        colors = CardDefaults.cardColors(containerColor = SurfaceContainer),
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(recipe.name, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${parsed.cameraModel.modelTag} • ${parsed.captureMode.displayLabel} • ${parsed.pictureEffect.label}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = OnSurfaceSecondary
                                    )
                                }
                                Row {
                                    IconButton(onClick = {
                                        qrCardBitmap?.recycle()
                                        qrCardBitmap = RecipeQrCodec.generateQrCardBitmap(
                                            recipe.name,
                                            recipe.author,
                                            parsed
                                        )
                                        activeQrEntity = recipe
                                    }) {
                                        Icon(Icons.Rounded.QrCode2, contentDescription = "Show QR", tint = PrimaryCyberCobalt)
                                    }
                                    if (!recipe.isBuiltIn) {
                                        IconButton(onClick = {
                                            scope.launch { repository.deleteCustomRecipe(recipe.id) }
                                        }) {
                                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete")
                                        }
                                    }
                                }
                            }

                            Button(
                                onClick = {
                                    onApplyRecipe(parsed)
                                    onBack()
                                },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Load into Camera")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Save Current Camera Look") },
            text = {
                OutlinedTextField(
                    value = newRecipeName,
                    onValueChange = { newRecipeName = it },
                    label = { Text("Recipe Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        repository.saveCustomRecipe(newRecipeName, "SilverCCD User", currentCameraParams)
                        showCreateDialog = false
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (activeQrEntity != null && qrCardBitmap != null) {
        AlertDialog(
            onDismissRequest = { activeQrEntity = null },
            title = { Text(activeQrEntity!!.name) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(
                        bitmap = qrCardBitmap!!.asImageBitmap(),
                        contentDescription = "Recipe QR Card",
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val bmp = qrCardBitmap ?: return@TextButton
                    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                    val file = File(dir, "silverccd_recipe_${System.currentTimeMillis()}.png")
                    FileOutputStream(file).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "image/png"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, "Share SilverCCD QR Recipe"))
                }) {
                    Icon(Icons.Rounded.Share, null)
                    Spacer(Modifier.width(4.dp))
                    Text("Share QR")
                }
            },
            dismissButton = {
                TextButton(onClick = { activeQrEntity = null }) { Text("Close") }
            }
        )
    }

    if (showLiveScanner) {
        LiveQrScannerDialog(
            onDecoded = { decoded ->
                showLiveScanner = false
                scope.launch {
                    repository.saveCustomRecipe(decoded.name, decoded.author, decoded.params)
                    statusText = "Scanned QR Recipe: ${decoded.name}"
                }
            },
            onDismiss = { showLiveScanner = false }
        )
    }
}
