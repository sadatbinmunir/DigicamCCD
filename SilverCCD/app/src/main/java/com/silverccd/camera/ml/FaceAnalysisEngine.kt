package com.silverccd.camera.ml

import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.tasks.await

data class TrackedFace(
    val normLeft: Float,
    val normTop: Float,
    val normRight: Float,
    val normBottom: Float,
    val smilingProbability: Float,
    val isPrimary: Boolean
) {
    val centerX: Float get() = (normLeft + normRight) * 0.5f
    val centerY: Float get() = (normTop + normBottom) * 0.5f
}

class FaceAnalysisEngine {

    private val detector: FaceDetector by lazy {
        val opts = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.10f)
            .enableTracking()
            .build()
        FaceDetection.getClient(opts)
    }

    suspend fun detectFacesNv21(
        nv21Bytes: ByteArray,
        width: Int,
        height: Int,
        rotationDegrees: Int,
        isFrontFacing: Boolean
    ): List<TrackedFace> {
        return runCatching {
            val image = InputImage.fromByteArray(
                nv21Bytes,
                width,
                height,
                rotationDegrees,
                InputImage.IMAGE_FORMAT_NV21
            )
            val faces = detector.process(image).await()
            if (faces.isEmpty()) return@runCatching emptyList()

            val uprightW = if (rotationDegrees == 90 || rotationDegrees == 270) height.toFloat() else width.toFloat()
            val uprightH = if (rotationDegrees == 90 || rotationDegrees == 270) width.toFloat() else height.toFloat()

            var primaryIdx = 0
            var bestArea = -1
            faces.forEachIndexed { idx, f ->
                val area = f.boundingBox.width() * f.boundingBox.height()
                if (area > bestArea) {
                    bestArea = area
                    primaryIdx = idx
                }
            }

            faces.mapIndexed { idx, f ->
                val box = f.boundingBox
                val l = (box.left / uprightW).coerceIn(0f, 1f)
                val t = (box.top / uprightH).coerceIn(0f, 1f)
                val r = (box.right / uprightW).coerceIn(0f, 1f)
                val b = (box.bottom / uprightH).coerceIn(0f, 1f)
                val finalL = if (isFrontFacing) 1f - r else l
                val finalR = if (isFrontFacing) 1f - l else r
                TrackedFace(
                    normLeft = minOf(finalL, finalR),
                    normTop = minOf(t, b),
                    normRight = maxOf(finalL, finalR),
                    normBottom = maxOf(t, b),
                    smilingProbability = f.smilingProbability ?: 0f,
                    isPrimary = idx == primaryIdx
                )
            }
        }.getOrDefault(emptyList())
    }

    fun release() {
        runCatching { detector.close() }
    }
}
