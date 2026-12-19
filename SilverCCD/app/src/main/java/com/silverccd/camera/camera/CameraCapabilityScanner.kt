package com.silverccd.camera.camera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.util.Range
import android.util.Size

data class CameraHardwareProfile(
    val backMainId: String,
    val frontCameraId: String?,
    val directTeleId: String?,
    val logicalPhysicalTeleId: String?,
    val supportsRawSensor: Boolean,
    val rawSize: Size?,
    val yuvStillSize: Size,
    val frontYuvStillSize: Size,
    val previewSize: Size,
    val hasFlash: Boolean,
    val hardwareLevel: Int,
    val maxDigitalZoom: Float,
    val zoomRatioRange: Range<Float>?,
    val supportsConcurrentDualCam: Boolean,
    val sensorOrientation: Int,
    val frontSensorOrientation: Int
) {
    fun toDiagnosticSummary(): String {
        val hwName = when (hardwareLevel) {
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
            else -> "LVL_$hardwareLevel"
        }
        val rawLabel = if (supportsRawSensor && rawSize != null) {
            "RAW16 ${rawSize.width}x${rawSize.height}"
        } else if (supportsRawSensor) {
            "RAW16 YES"
        } else {
            "RAW16 NO"
        }
        val teleLabel = when {
            directTeleId != null -> "direct($directTeleId)"
            logicalPhysicalTeleId != null -> "phys($logicalPhysicalTeleId)"
            else -> "none"
        }
        val zoomLabel = if (zoomRatioRange != null) {
            "%.1f-%.1fx".format(java.util.Locale.US, zoomRatioRange.lower, zoomRatioRange.upper)
        } else {
            "1.0-%.1fx".format(java.util.Locale.US, maxDigitalZoom)
        }
        return buildString {
            appendLine("CAM back=$backMainId front=${frontCameraId ?: "none"} tele=$teleLabel")
            appendLine("HW  $hwName | FLASH=${if (hasFlash) "YES" else "NO"} | PIP=${if (supportsConcurrentDualCam) "YES" else "NO"}")
            appendLine("FMT $rawLabel | YUV=${yuvStillSize.width}x${yuvStillSize.height} | FRONT=${frontYuvStillSize.width}x${frontYuvStillSize.height}")
            append("PRV ${previewSize.width}x${previewSize.height} | ZOOM $zoomLabel")
        }
    }
}

class CameraCapabilityScanner(context: Context) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    fun scan(): CameraHardwareProfile {
        val ids = cameraManager.cameraIdList.toList()
        var backMainId: String? = null
        var frontId: String? = null
        var directTeleId: String? = null
        var logicalPhysicalTeleId: String? = null

        for (id in ids) {
            val chars = cameraManager.getCameraCharacteristics(id)
            val facing = chars.get(CameraCharacteristics.LENS_FACING)
            if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                if (backMainId == null) backMainId = id
                val eq = estimate35mmFocal(chars)
                if (eq in 45f..88f && id != backMainId && directTeleId == null) {
                    directTeleId = id
                }
            } else if (facing == CameraCharacteristics.LENS_FACING_FRONT && frontId == null) {
                frontId = id
            }
        }

        val resolvedBackId = backMainId ?: ids.firstOrNull()
            ?: error("No camera available on device")
        val backChars = cameraManager.getCameraCharacteristics(resolvedBackId)

        // Probe logical multi-camera physical sub-cameras (API 28+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val caps = backChars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
            if (caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)) {
                for (physId in backChars.physicalCameraIds) {
                    runCatching {
                        val pChars = cameraManager.getCameraCharacteristics(physId)
                        val eq = estimate35mmFocal(pChars)
                        if (eq in 45f..88f && logicalPhysicalTeleId == null) {
                            logicalPhysicalTeleId = physId
                        }
                    }
                }
            }
        }

        val map = backChars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val caps = backChars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        val rawSizes = map?.getOutputSizes(ImageFormat.RAW_SENSOR)?.toList().orEmpty()
        val supportsRaw = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW) && rawSizes.isNotEmpty()
        val bestRaw = rawSizes.maxByOrNull { it.width.toLong() * it.height.toLong() }

        val yuvSizes = map?.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty()
        val bestYuv = chooseBest4By3OrMax(yuvSizes, maxWidth = 4608)
        val previewSize = choosePreviewSize(yuvSizes)

        val concurrentSupported = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && frontId != null) {
            runCatching {
                cameraManager.concurrentCameraIds.any { set ->
                    set.contains(resolvedBackId) && set.contains(frontId)
                }
            }.getOrDefault(false)
        } else false

        val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            backChars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
        } else null

        val maxDigitalZoom = backChars.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 4.0f
        val hasFlash = backChars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) ?: false
        val hwLevel = backChars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
            ?: CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED
        val sensorOrientation = backChars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        val frontChars = frontId?.let { runCatching { cameraManager.getCameraCharacteristics(it) }.getOrNull() }
        val frontYuvSizes = frontChars?.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.YUV_420_888)?.toList().orEmpty()
        val frontBestYuv = if (frontYuvSizes.isNotEmpty()) chooseBest4By3OrMax(frontYuvSizes, maxWidth = 3264) else bestYuv
        val frontSensorOrientation = frontChars?.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270

        return CameraHardwareProfile(
            backMainId = resolvedBackId,
            frontCameraId = frontId,
            directTeleId = directTeleId,
            logicalPhysicalTeleId = logicalPhysicalTeleId,
            supportsRawSensor = supportsRaw,
            rawSize = bestRaw,
            yuvStillSize = bestYuv,
            frontYuvStillSize = frontBestYuv,
            previewSize = previewSize,
            hasFlash = hasFlash,
            hardwareLevel = hwLevel,
            maxDigitalZoom = maxDigitalZoom.coerceAtLeast(1.0f),
            zoomRatioRange = zoomRange,
            supportsConcurrentDualCam = concurrentSupported,
            sensorOrientation = sensorOrientation,
            frontSensorOrientation = frontSensorOrientation
        )
    }

    private fun estimate35mmFocal(chars: CameraCharacteristics): Float {
        val focal = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return 26f
        val physSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return 26f
        if (physSize.width <= 0.1f) return 26f
        return focal * (36.0f / physSize.width)
    }

    private fun chooseBest4By3OrMax(sizes: List<Size>, maxWidth: Int): Size {
        val filtered = sizes.filter { it.width <= maxWidth }
        val fourThirds = filtered.filter {
            val r = it.width.toFloat() / it.height.toFloat()
            r in 1.28f..1.38f
        }
        return fourThirds.maxByOrNull { it.width.toLong() * it.height.toLong() }
            ?: filtered.maxByOrNull { it.width.toLong() * it.height.toLong() }
            ?: sizes.firstOrNull()
            ?: Size(1920, 1440)
    }

    private fun choosePreviewSize(sizes: List<Size>): Size {
        val target = sizes.filter {
            it.width in 960..1920 && it.height in 720..1440 &&
                (it.width.toFloat() / it.height.toFloat()) in 1.28f..1.42f
        }
        return target.maxByOrNull { it.width * it.height }
            ?: sizes.firstOrNull { it.width <= 1440 }
            ?: Size(1280, 960)
    }
}
