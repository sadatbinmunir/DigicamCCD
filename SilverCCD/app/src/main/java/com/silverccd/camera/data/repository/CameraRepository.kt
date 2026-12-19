package com.silverccd.camera.data.repository

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.silverccd.camera.camera.CapturedFramePayload
import com.silverccd.camera.data.db.CaptureNegativeEntity
import com.silverccd.camera.data.db.NegativeDao
import com.silverccd.camera.data.export.LowLightStacker
import com.silverccd.camera.data.export.SweepPanoramaStitcher
import com.silverccd.camera.data.storage.ExifMetadataInput
import com.silverccd.camera.data.storage.MediaStoreExporter
import com.silverccd.camera.data.storage.NegativeVaultManager
import com.silverccd.camera.domain.model.CaptureMode
import com.silverccd.camera.domain.model.DateStampMode
import com.silverccd.camera.domain.model.DevelopParameters
import com.silverccd.camera.domain.model.LensAccessory
import com.silverccd.camera.domain.model.PictureEffect
import com.silverccd.camera.gl.OffscreenDevelopEngine
import com.silverccd.camera.ml.SegmentationEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

class CameraRepository(
    private val negativeDao: NegativeDao,
    private val vaultManager: NegativeVaultManager,
    private val mediaExporter: MediaStoreExporter,
    private val developEngine: OffscreenDevelopEngine,
    private val segmentationEngine: SegmentationEngine
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun observeAllNegatives(): Flow<List<CaptureNegativeEntity>> = negativeDao.observeAll()

    suspend fun processAndSaveCapture(
        payload: CapturedFramePayload,
        params: DevelopParameters,
        digitalZoomCrop: Float,
        pipJpegBytes: ByteArray?,
        filenameSuffix: String = ""
    ): CaptureNegativeEntity = withContext(Dispatchers.Default) {
        val id = UUID.randomUUID().toString()
        val timestampMs = System.currentTimeMillis()
        val displayName = mediaExporter.nextImageDisplayName(filenameSuffix)

        val pipBitmap = pipJpegBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }

        // First quick upright pass at <=768px for accurate ML Kit Subject/Selfie segmentation
        val maskData = runCatching {
            val proxyBmp = developEngine.developCapturedFrame(
                payload = payload,
                params = params.copy(bokehRadius = 0f, dateStampMode = com.silverccd.camera.domain.model.DateStampMode.OFF),
                mask = null,
                pipBitmap = null,
                timestampMs = timestampMs,
                digitalZoomCrop = digitalZoomCrop,
                previewCapMaxEdge = 768
            )
            val m = segmentationEngine.segmentStillBitmap(proxyBmp)
            proxyBmp.recycle()
            m
        }.getOrNull()

        // Full-res GPU development pass
        val finalBitmap = developEngine.developCapturedFrame(
            payload = payload,
            params = params,
            mask = maskData,
            pipBitmap = pipBitmap,
            timestampMs = timestampMs,
            digitalZoomCrop = digitalZoomCrop
        )

        val eqFocal = params.cameraModel.eqFocalMm(params.zoomRatio).toFloat()
        val uri: Uri = mediaExporter.saveJpegToGallery(
            bitmap = finalBitmap,
            displayName = displayName,
            exifInput = ExifMetadataInput(
                model = params.cameraModel,
                focalLength35mm = eqFocal,
                iso = payload.iso,
                exposureNs = payload.exposureNs,
                width = finalBitmap.width,
                height = finalBitmap.height,
                timestampMs = timestampMs
            )
        )

        val (negPath, negFormat) = vaultManager.saveCapturedNegative(id, payload)
        val maskPath = maskData?.let { vaultManager.saveMask(id, it) }
        val pipPath = pipBitmap?.let { vaultManager.savePipBitmap(id, it) }
        val thumbPath = vaultManager.saveThumbnail(id, finalBitmap)
        val outW = finalBitmap.width
        val outH = finalBitmap.height

        pipBitmap?.recycle()
        finalBitmap.recycle()

        val entity = CaptureNegativeEntity(
            id = id,
            displayName = displayName,
            mediaStoreUri = uri.toString(),
            negativePath = negPath,
            negativeFormat = negFormat,
            rawMetadataJson = payload.rawMetadata?.let { json.encodeToString(it) },
            depthMaskPath = maskPath,
            pipFramePath = pipPath,
            thumbnailPath = thumbPath,
            cameraModel = params.cameraModel.name,
            captureMode = params.captureMode.name,
            developParamsJson = json.encodeToString(params),
            width = outW,
            height = outH,
            iso = payload.iso,
            shutterSpeedNs = payload.exposureNs,
            focalLengthMm = eqFocal,
            isImported = false,
            createdAtEpochMs = timestampMs
        )
        negativeDao.upsert(entity)
        entity
    }

    suspend fun processAndSaveSweepPanorama(
        frames: List<CapturedFramePayload>,
        params: DevelopParameters,
        digitalZoomCrop: Float
    ): CaptureNegativeEntity? = withContext(Dispatchers.Default) {
        if (frames.isEmpty()) return@withContext null
        val timestampMs = System.currentTimeMillis()
        val neutralParams = params.copy(
            captureMode = CaptureMode.DAYLIGHT,
            bokehRadius = 0f,
            highlightBloom = 0f,
            vignette = 0.04f,
            ccdGrain = 0f,
            dateStampMode = DateStampMode.OFF,
            pipEnabled = false
        )
        val stripBitmaps = frames.map { payload ->
            developEngine.developCapturedFrame(
                payload = payload,
                params = neutralParams,
                mask = null,
                pipBitmap = null,
                timestampMs = timestampMs,
                digitalZoomCrop = digitalZoomCrop,
                previewCapMaxEdge = 960
            )
        }
        val rawPano = SweepPanoramaStitcher.stitchHorizontal(stripBitmaps)
        stripBitmaps.forEach { it.recycle() }
        rawPano ?: return@withContext null

        val id = UUID.randomUUID().toString()
        val negPath = vaultManager.saveImportedNegative(id, rawPano)
        val finalPano = developEngine.developBitmap(
            sourceBitmap = rawPano,
            params = params,
            mask = null,
            pipBitmap = null,
            timestampMs = timestampMs,
            preserveSourceAspect = true
        )
        rawPano.recycle()

        val displayName = mediaExporter.nextImageDisplayName("_PANO")
        val eqFocal = params.cameraModel.eqFocalMm(params.zoomRatio).toFloat()
        val lead = frames.first()
        val uri = mediaExporter.saveJpegToGallery(
            bitmap = finalPano,
            displayName = displayName,
            exifInput = ExifMetadataInput(
                model = params.cameraModel,
                focalLength35mm = eqFocal,
                iso = lead.iso,
                exposureNs = lead.exposureNs,
                width = finalPano.width,
                height = finalPano.height,
                timestampMs = timestampMs
            )
        )
        val thumbPath = vaultManager.saveThumbnail(id, finalPano)
        val outW = finalPano.width
        val outH = finalPano.height
        finalPano.recycle()

        val entity = CaptureNegativeEntity(
            id = id,
            displayName = displayName,
            mediaStoreUri = uri.toString(),
            negativePath = negPath,
            negativeFormat = NegativeVaultManager.FORMAT_IMPORTED_PNG,
            rawMetadataJson = null,
            depthMaskPath = null,
            pipFramePath = null,
            thumbnailPath = thumbPath,
            cameraModel = params.cameraModel.name,
            captureMode = CaptureMode.SWEEP_PANO.name,
            developParamsJson = json.encodeToString(params),
            width = outW,
            height = outH,
            iso = lead.iso,
            shutterSpeedNs = lead.exposureNs,
            focalLengthMm = eqFocal,
            isImported = false,
            createdAtEpochMs = timestampMs
        )
        negativeDao.upsert(entity)
        entity
    }

    suspend fun processAndSaveHandheldTwilight(
        frames: List<CapturedFramePayload>,
        params: DevelopParameters,
        digitalZoomCrop: Float
    ): CaptureNegativeEntity? = withContext(Dispatchers.Default) {
        if (frames.isEmpty()) return@withContext null
        val timestampMs = System.currentTimeMillis()
        val neutralParams = params.copy(
            captureMode = CaptureMode.DAYLIGHT,
            pictureEffect = PictureEffect.STANDARD,
            lensAccessory = LensAccessory.NONE,
            bokehRadius = 0f,
            highlightBloom = 0f,
            shadowCrush = 0f,
            vignette = 0f,
            ccdGrain = 0f,
            ccdSmear = 0f,
            dateStampMode = DateStampMode.OFF,
            pipEnabled = false
        )
        val developedFrames = frames.map { payload ->
            developEngine.developCapturedFrame(
                payload = payload,
                params = neutralParams,
                mask = null,
                pipBitmap = null,
                timestampMs = timestampMs,
                digitalZoomCrop = digitalZoomCrop,
                previewCapMaxEdge = 1600
            )
        }
        val stackedBitmap = LowLightStacker.stackBitmaps(developedFrames)
        developedFrames.forEach { if (it !== stackedBitmap && !it.isRecycled) it.recycle() }
        stackedBitmap ?: return@withContext null

        val id = UUID.randomUUID().toString()
        val negPath = vaultManager.saveImportedNegative(id, stackedBitmap)
        val finalBitmap = developEngine.developBitmap(
            sourceBitmap = stackedBitmap,
            params = params,
            mask = null,
            pipBitmap = null,
            timestampMs = timestampMs,
            preserveSourceAspect = true
        )
        if (!stackedBitmap.isRecycled) stackedBitmap.recycle()

        val displayName = mediaExporter.nextImageDisplayName("_NIGHT")
        val eqFocal = params.cameraModel.eqFocalMm(params.zoomRatio).toFloat()
        val lead = frames.first()
        val uri = mediaExporter.saveJpegToGallery(
            bitmap = finalBitmap,
            displayName = displayName,
            exifInput = ExifMetadataInput(
                model = params.cameraModel,
                focalLength35mm = eqFocal,
                iso = lead.iso,
                exposureNs = lead.exposureNs,
                width = finalBitmap.width,
                height = finalBitmap.height,
                timestampMs = timestampMs
            )
        )
        val thumbPath = vaultManager.saveThumbnail(id, finalBitmap)
        val outW = finalBitmap.width
        val outH = finalBitmap.height
        finalBitmap.recycle()

        val entity = CaptureNegativeEntity(
            id = id,
            displayName = displayName,
            mediaStoreUri = uri.toString(),
            negativePath = negPath,
            negativeFormat = NegativeVaultManager.FORMAT_IMPORTED_PNG,
            rawMetadataJson = null,
            depthMaskPath = null,
            pipFramePath = null,
            thumbnailPath = thumbPath,
            cameraModel = params.cameraModel.name,
            captureMode = CaptureMode.TWILIGHT.name,
            developParamsJson = json.encodeToString(params),
            width = outW,
            height = outH,
            iso = lead.iso,
            shutterSpeedNs = lead.exposureNs,
            focalLengthMm = eqFocal,
            isImported = false,
            createdAtEpochMs = timestampMs
        )
        negativeDao.upsert(entity)
        entity
    }
}
