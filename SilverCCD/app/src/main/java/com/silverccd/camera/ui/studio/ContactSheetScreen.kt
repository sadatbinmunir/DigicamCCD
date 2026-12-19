package com.silverccd.camera.ui.studio

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.silverccd.camera.data.db.CaptureNegativeEntity
import com.silverccd.camera.data.export.ContactSheetExporter
import com.silverccd.camera.data.export.ContactSheetItem
import com.silverccd.camera.data.export.ContactSheetTemplate
import com.silverccd.camera.data.repository.GalleryDevelopRepository
import com.silverccd.camera.ui.theme.OnSurfacePrimary
import com.silverccd.camera.ui.theme.OnSurfaceSecondary
import com.silverccd.camera.ui.theme.SurfaceContainerLow
import com.silverccd.camera.ui.theme.SurfaceVoid
import com.silverccd.camera.ui.theme.TertiaryXenonAmber
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactSheetScreen(
    negativeIds: List<String>,
    repository: GalleryDevelopRepository,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var template by remember {
        mutableStateOf(
            if (negativeIds.size == 1) ContactSheetTemplate.CYBER_SHOT_BACK_FRAME
            else ContactSheetTemplate.MEMORY_STICK_PRO_DUO
        )
    }
    var entities by remember { mutableStateOf<List<CaptureNegativeEntity>>(emptyList()) }
    var previewSheets by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    var isBuilding by remember { mutableStateOf(true) }
    var isExporting by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(negativeIds) {
        entities = negativeIds.mapNotNull { repository.getNegative(it) }
    }

    LaunchedEffect(entities, template) {
        if (entities.isEmpty()) return@LaunchedEffect
        isBuilding = true
        val built = withContext(Dispatchers.Default) {
            val items = entities.mapNotNull { e ->
                val bmp = repository.renderPreviewForNegative(e, repository.decodeParams(e), maxEdge = 640)
                    ?: return@mapNotNull null
                val summary = "${e.cameraModel.replace("DSC_", "")} • ${e.focalLengthMm.toInt()}mm"
                ContactSheetItem(bmp, e.displayName, summary)
            }
            val sheets = ContactSheetExporter.renderContactSheet(items, template)
            items.forEach { it.bitmap.recycle() }
            sheets
        }
        previewSheets.forEach { it.recycle() }
        previewSheets = built
        isBuilding = false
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
                        Text("Photo Dump Studio", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "${entities.size} frames selected",
                            style = MaterialTheme.typography.bodyMedium,
                            color = OnSurfaceSecondary
                        )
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ContactSheetTemplate.entries.forEach { t ->
                    FilterChip(
                        selected = template == t,
                        onClick = { template = t },
                        label = { Text(t.label) }
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(SurfaceContainerLow, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                if (isBuilding) {
                    CircularProgressIndicator()
                } else if (previewSheets.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .horizontalScroll(rememberScrollState())
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        previewSheets.forEach { bmp ->
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Contact Sheet Preview",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }

            statusText?.let {
                Text(it, color = TertiaryXenonAmber, style = MaterialTheme.typography.labelLarge)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        scope.launch {
                            isExporting = true
                            val uris = repository.exportContactSheet(entities, template)
                            isExporting = false
                            statusText = "Saved ${uris.size} export(s) → DCIM/CyberShot"
                        }
                    },
                    enabled = !isExporting && entities.isNotEmpty(),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.weight(1f)
                ) {
                    if (isExporting) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                    } else {
                        Icon(Icons.Rounded.Download, null)
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Save to DCIM")
                }

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            isExporting = true
                            val uris: List<Uri> = repository.exportContactSheet(entities, template)
                            isExporting = false
                            if (uris.isNotEmpty()) {
                                val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                                    type = "image/jpeg"
                                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(intent, "Share Photo Dump"))
                            }
                        }
                    },
                    enabled = !isExporting && entities.isNotEmpty(),
                    shape = RoundedCornerShape(50)
                ) {
                    Icon(Icons.Rounded.Share, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Share")
                }
            }
        }
    }
}
