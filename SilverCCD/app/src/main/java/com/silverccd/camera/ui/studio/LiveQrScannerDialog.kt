package com.silverccd.camera.ui.studio

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.silverccd.camera.data.export.RecipeQrCodec
import com.silverccd.camera.data.export.RecipeQrPayload
import com.silverccd.camera.ui.theme.OnSurfacePrimary
import com.silverccd.camera.ui.theme.OsdTelemetryStyle
import com.silverccd.camera.ui.theme.SecondaryIceCyan
import com.silverccd.camera.ui.theme.SurfaceVoid
import java.util.concurrent.atomic.AtomicBoolean

@SuppressLint("MissingPermission")
@Composable
fun LiveQrScannerDialog(
    onDecoded: (RecipeQrPayload) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val alreadyDecoded = remember { AtomicBoolean(false) }

    val cameraState = remember { LiveQrCameraHelper(context) }

    DisposableEffect(Unit) {
        onDispose { cameraState.close() }
    }

    Dialog(
        onDismissRequest = {
            cameraState.close()
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SurfaceVoid)
        ) {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                cameraState.open(
                                    previewSurface = holder.surface,
                                    onQrDecoded = { payload ->
                                        if (alreadyDecoded.compareAndSet(false, true)) {
                                            post {
                                                cameraState.close()
                                                onDecoded(payload)
                                            }
                                        }
                                    },
                                    onError = { msg -> post { errorMsg = msg } }
                                )
                            }

                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                cameraState.close()
                            }
                        })
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            // Reticle overlay
            Box(
                modifier = Modifier
                    .size(250.dp)
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(24.dp))
                    .border(2.5.dp, SecondaryIceCyan, RoundedCornerShape(24.dp))
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 16.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = Color(0xBB0B0D11),
                    shape = RoundedCornerShape(50)
                ) {
                    Text(
                        text = "LIVE RECIPE QR SCAN",
                        style = OsdTelemetryStyle,
                        color = SecondaryIceCyan,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
                IconButton(
                    onClick = {
                        cameraState.close()
                        onDismiss()
                    },
                    modifier = Modifier.background(Color(0xBB0B0D11), RoundedCornerShape(50))
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = OnSurfacePrimary)
                }
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    color = Color(0xCC0B0D11),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text(
                        text = errorMsg ?: "Point at any SilverCCD QR Recipe Card",
                        style = MaterialTheme.typography.bodyMedium,
                        color = OnSurfacePrimary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

private class LiveQrCameraHelper(context: Context) {
    private val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var lastScanMs = 0L

    @SuppressLint("MissingPermission")
    fun open(
        previewSurface: android.view.Surface,
        onQrDecoded: (RecipeQrPayload) -> Unit,
        onError: (String) -> Unit
    ) {
        close()
        val backId = manager.cameraIdList.firstOrNull { id ->
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                CameraCharacteristics.LENS_FACING_BACK
        } ?: manager.cameraIdList.firstOrNull()

        if (backId == null) {
            onError("No camera available for QR scanning")
            return
        }

        val t = HandlerThread("SilverCcdQrScan").apply { start() }
        val h = Handler(t.looper)
        thread = t
        handler = h

        val reader = ImageReader.newInstance(640, 480, ImageFormat.YUV_420_888, 2).apply {
            setOnImageAvailableListener({ r ->
                val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                img.use { image ->
                    val now = System.currentTimeMillis()
                    if (now - lastScanMs < 160L) return@use
                    lastScanMs = now
                    val nv21 = imageToNv21(image)
                    val decoded = RecipeQrCodec.decodeFromNv21(nv21, image.width, image.height)
                    if (decoded != null) {
                        onQrDecoded(decoded)
                    }
                }
            }, h)
        }
        imageReader = reader

        runCatching {
            manager.openCamera(backId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    runCatching {
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(
                            listOf(previewSurface, reader.surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(s: CameraCaptureSession) {
                                    session = s
                                    runCatching {
                                        val req = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                                            addTarget(previewSurface)
                                            addTarget(reader.surface)
                                            set(
                                                android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE,
                                                android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                                            )
                                        }
                                        s.setRepeatingRequest(req.build(), null, h)
                                    }
                                }

                                override fun onConfigureFailed(s: CameraCaptureSession) {
                                    onError("QR scanner session failed")
                                }
                            },
                            h
                        )
                    }.onFailure { onError("Unable to start QR preview") }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    camera.close()
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    onError("Camera error ($error)")
                }
            }, h)
        }.onFailure {
            onError("Camera permission required for live QR scan")
        }
    }

    private fun imageToNv21(image: Image): ByteArray {
        val w = image.width
        val h = image.height
        val nv21 = ByteArray(w * h + (w * h) / 2)
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuf = yPlane.buffer.apply { rewind() }
        if (yPlane.rowStride == w) {
            yBuf.get(nv21, 0, w * h)
        } else {
            val row = ByteArray(yPlane.rowStride)
            for (y in 0 until h) {
                yBuf.get(row, 0, yPlane.rowStride.coerceAtMost(yBuf.remaining()))
                System.arraycopy(row, 0, nv21, y * w, w)
            }
        }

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

    fun close() {
        runCatching { session?.stopRepeating() }
        runCatching { session?.close() }
        session = null
        runCatching { cameraDevice?.close() }
        cameraDevice = null
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { thread?.quitSafely() }
        thread = null
        handler = null
    }
}
