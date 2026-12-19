package com.silverccd.camera

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.OrientationEventListener
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.silverccd.camera.ui.develop.ReDevelopViewModel
import com.silverccd.camera.ui.gallery.GalleryViewModel
import com.silverccd.camera.ui.navigation.Routes
import com.silverccd.camera.ui.navigation.SilverCcdNavHost
import com.silverccd.camera.ui.theme.OnSurfaceSecondary
import com.silverccd.camera.ui.theme.SilverCcdTheme
import com.silverccd.camera.ui.theme.SurfaceVoid
import com.silverccd.camera.ui.viewfinder.ViewfinderViewModel

class MainActivity : ComponentActivity() {

    private lateinit var viewfinderViewModel: ViewfinderViewModel
    private lateinit var galleryViewModel: GalleryViewModel
    private lateinit var reDevelopViewModel: ReDevelopViewModel
    private var activeRoute: String = Routes.VIEWFINDER
    private var orientationListener: OrientationEventListener? = null
    private var latestHasCameraPermission: Boolean = false
    private var requestAudioPermissionCallback: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        latestHasCameraPermission =
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED

        val container = (application as SilverCcdApp).container
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return when (modelClass) {
                    ViewfinderViewModel::class.java -> ViewfinderViewModel(
                        context = applicationContext,
                        hardwareProfile = container.hardwareProfile,
                        cameraRepository = container.cameraRepository,
                        mediaExporter = container.mediaExporter,
                        preferencesStore = container.preferencesStore,
                        segmentationEngine = container.segmentationEngine,
                        faceAnalysisEngine = container.faceAnalysisEngine,
                        soundEngine = container.soundEngine,
                        videoRecorder = container.videoRecorder
                    ) as T
                    GalleryViewModel::class.java -> GalleryViewModel(container.galleryDevelopRepository) as T
                    ReDevelopViewModel::class.java -> ReDevelopViewModel(container.galleryDevelopRepository) as T
                    else -> error("Unknown ViewModel: $modelClass")
                }
            }
        }

        viewfinderViewModel = ViewModelProvider(this, factory)[ViewfinderViewModel::class.java]
        galleryViewModel = ViewModelProvider(this, factory)[GalleryViewModel::class.java]
        reDevelopViewModel = ViewModelProvider(this, factory)[ReDevelopViewModel::class.java]

        if (savedInstanceState == null) {
            handleLaunchIntent(intent)
        }

        orientationListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation != ORIENTATION_UNKNOWN) {
                    viewfinderViewModel.updateDeviceOrientation(orientation)
                }
            }
        }.also { it.enable() }

        setContent {
            SilverCcdTheme {
                var hasCameraPerm by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                            PackageManager.PERMISSION_GRANTED
                    )
                }
                var hasAudioPerm by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                            PackageManager.PERMISSION_GRANTED
                    )
                }

                val camPermLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    hasCameraPerm = granted
                    latestHasCameraPermission = granted
                }

                val audioPermLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    hasAudioPerm = granted
                }

                val onRequestAudio = remember(audioPermLauncher) {
                    { audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                }

                SideEffect {
                    latestHasCameraPermission = hasCameraPerm
                    requestAudioPermissionCallback = onRequestAudio
                }

                if (hasCameraPerm) {
                    SilverCcdNavHost(
                        container = container,
                        viewfinderViewModel = viewfinderViewModel,
                        galleryViewModel = galleryViewModel,
                        reDevelopViewModel = reDevelopViewModel,
                        hasAudioPermission = hasAudioPerm,
                        onRequestAudioPermission = onRequestAudio,
                        onRouteChanged = { route -> activeRoute = route }
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(SurfaceVoid)
                            .padding(28.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("SilverCCD Camera Access", style = MaterialTheme.typography.headlineMedium)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "Grant camera access to run the native Camera2 + OpenGL ES 3.0 2012 Cyber-shot pipeline.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = OnSurfaceSecondary
                        )
                        Spacer(Modifier.height(20.dp))
                        Button(
                            onClick = { camPermLauncher.launch(Manifest.permission.CAMERA) },
                            shape = RoundedCornerShape(50)
                        ) {
                            Text("Enable Camera")
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        val presetKey = intent?.getStringExtra(EXTRA_LAUNCH_PRESET)
            ?.takeIf { it.isNotBlank() }
            ?: return
        intent.removeExtra(EXTRA_LAUNCH_PRESET)
        viewfinderViewModel.applyLaunchPreset(presetKey)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (activeRoute == Routes.VIEWFINDER) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    viewfinderViewModel.stepZoom(+1)
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    viewfinderViewModel.stepZoom(-1)
                    return true
                }
                KeyEvent.KEYCODE_CAMERA -> {
                    if (event?.repeatCount == 0 && latestHasCameraPermission) {
                        val hasAudio =
                            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                                PackageManager.PERMISSION_GRANTED
                        viewfinderViewModel.onShutterPressed(
                            hasAudioPermission = hasAudio,
                            onNeedAudioPermission = {
                                requestAudioPermissionCallback?.invoke()
                            }
                        )
                    }
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        super.onDestroy()
        requestAudioPermissionCallback = null
        orientationListener?.disable()
    }

    companion object {
        const val EXTRA_LAUNCH_PRESET = "silverccd_launch_preset"
    }
}
