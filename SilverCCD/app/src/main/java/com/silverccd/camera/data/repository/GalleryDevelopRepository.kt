package com.silverccd.camera.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.silverccd.camera.data.db.CameraRecipeEntity
import com.silverccd.camera.data.db.CaptureNegativeEntity
import com.silverccd.camera.data.db.NegativeDao
import com.silverccd.camera.data.db.RecipeDao
import com.silverccd.camera.data.export.ContactSheetExporter
import com.silverccd.camera.data.export.ContactSheetItem
import com.silverccd.camera.data.export.ContactSheetTemplate
import com.silverccd.camera.data.export.Stereo3dExporter
import com.silverccd.camera.data.storage.ExifMetadataInput
import com.silverccd.camera.data.storage.MediaStoreExporter
import com.silverccd.camera.data.storage.NegativeVaultManager
import com.silverccd.camera.domain.model.CameraModelSpec
import com.silverccd.camera.domain.model.CaptureMode
import com.silverccd.camera.domain.model.DateStampMode
import com.silverccd.camera.domain.model.DevelopParameters
import com.silverccd.camera.domain.model.LensAccessory
import com.silverccd.camera.domain.model.PictureEffect
import com.silverccd.camera.gl.OffscreenDevelopEngine
import com.silverccd.camera.ml.MaskBufferData
import com.silverccd.camera.ml.SegmentationEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

class GalleryDevelopRepository(
    private val context: Context,
    private val negativeDao: NegativeDao,
    private val recipeDao: RecipeDao,
    private val vaultManager: NegativeVaultManager,
    private val mediaExporter: MediaStoreExporter,
    private val developEngine: OffscreenDevelopEngine,
    private val segmentationEngine: SegmentationEngine
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun observeNegatives(): Flow<List<CaptureNegativeEntity>> = negativeDao.observeAll()
    fun observeRecipes(): Flow<List<CameraRecipeEntity>> = recipeDao.observeAll()

    suspend fun getNegative(id: String): CaptureNegativeEntity? = negativeDao.getById(id)

    fun decodeParams(entity: CaptureNegativeEntity): DevelopParameters {
        return runCatching { json.decodeFromString<DevelopParameters>(entity.developParamsJson) }
            .getOrDefault(DevelopParameters())
    }

    fun decodeRecipeParams(entity: CameraRecipeEntity): DevelopParameters {
        return runCatching { json.decodeFromString<DevelopParameters>(entity.recipeParamsJson) }
            .getOrDefault(DevelopParameters())
    }

    suspend fun ensureBuiltInRecipes() {
        if (recipeDao.count() > 0) return
        val now = System.currentTimeMillis()
        val presets = listOf(
            CameraRecipeEntity(
                id = "builtin_w650_summer",
                name = "2012 Summer Cyan",
                author = "Sony BIONZ",
                isBuiltIn = true,
                recipeParamsJson = json.encodeToString(
                    DevelopParameters.defaultsFor(CaptureMode.DAYLIGHT, CameraModelSpec.DSC_W650)
                        .copy(highlightBloom = 0.24f, vignette = 0.22f)
                ),
                schemaVersion = 1,
                createdAtEpochMs = now
            ),
            CameraRecipeEntity(
                id = "builtin_w690_party_flash",
                name = "Party Xenon Strobe",
                author = "Sony BIONZ",
                isBuiltIn = true,
                recipeParamsJson = json.encodeToString(
                    DevelopParameters.defaultsFor(CaptureMode.FLASH, CameraModelSpec.DSC_W690)
                        .copy(flashCoolness = 0.75f, ccdGrain = 0.42f)
                ),
                schemaVersion = 1,
                createdAtEpochMs = now
            ),
            CameraRecipeEntity(
                id = "builtin_cyberfusion_portrait",
                name = "CyberFusion 2026",
                author = "SilverCCD Lab",
                isBuiltIn = true,
                recipeParamsJson = json.encodeToString(
                    DevelopParameters.defaultsFor(CaptureMode.CYBERFUSION, CameraModelSpec.DSC_W690)
                        .copy(bokehRadius = 20f, highlightBloom = 0.24f)
                ),
                schemaVersion = 1,
                createdAtEpochMs = now
            ),
            CameraRecipeEntity(
                id = "builtin_toy_cam",
                name = "Toy Camera 1999",
                author = "Sony BIONZ",
                isBuiltIn = true,
                recipeParamsJson = json.encodeToString(
                    DevelopParameters.defaultsFor(CaptureMode.DAYLIGHT, CameraModelSpec.DSC_W650)
                        .copy(pictureEffect = PictureEffect.TOY_CAMERA, vignette = 0.48f)
                ),
                schemaVersion = 1,
                createdAtEpochMs = now
            )
        )
        recipeDao.upsertAll(presets)
    }

    suspend fun saveCustomRecipe(name: String, author: String, params: DevelopParameters) {
        val entity = CameraRecipeEntity(
            id = UUID.randomUUID().toString(),
            name = name.ifBlank { "Custom Recipe" },
            author = author.ifBlank { "SilverCCD User" },
            isBuiltIn = false,
            recipeParamsJson = json.encodeToString(params),
            schemaVersion = 1,
            createdAtEpochMs = System.currentTimeMillis()
        )
        recipeDao.upsert(entity)
    }

    suspend fun deleteCustomRecipe(id: String) = recipeDao.deleteCustomById(id)

    suspend fun renderPreviewForNegative(
        entity: CaptureNegativeEntity,
        params: DevelopParameters,
        maxEdge: Int = 1080
    ): Bitmap? = withContext(Dispatchers.Default) {
        val mask: MaskBufferData? = vaultManager.loadMask(entity.depthMaskPath)
        val pipBmp = vaultManager.loadPipBitmap(entity.pipFramePath)

        val result = if (entity.negativePath.isBlank()) {
            val bmp = context.contentResolver.openInputStream(Uri.parse(entity.mediaStoreUri))
                ?.use { BitmapFactory.decodeStream(it) } ?: return@withContext null
            val out = developEngine.developBitmap(
                sourceBitmap = bmp,
                params = params,
                mask = mask,
                pipBitmap = pipBmp,
                timestampMs = entity.createdAtEpochMs,
                previewCapMaxEdge = maxEdge,
                preserveSourceAspect = entity.captureMode == CaptureMode.SWEEP_PANO.name
            )
            bmp.recycle()
            out
        } else if (entity.negativeFormat == NegativeVaultManager.FORMAT_IMPORTED_PNG) {
            val bmp = vaultManager.loadImportedBitmap(entity.negativePath) ?: return@withContext null
            val out = developEngine.developBitmap(
                sourceBitmap = bmp,
                params = params,
                mask = mask,
                pipBitmap = pipBmp,
                timestampMs = entity.createdAtEpochMs,
                previewCapMaxEdge = maxEdge,
                preserveSourceAspect = entity.captureMode == CaptureMode.SWEEP_PANO.name
            )
            bmp.recycle()
            out
        } else {
            val payload = vaultManager.loadCapturedNegative(
                entity.negativePath,
                entity.negativeFormat,
                entity.rawMetadataJson
            ) ?: return@withContext null
            developEngine.developCapturedFrame(
                payload = payload,
                params = params,
                mask = mask,
                pipBitmap = pipBmp,
                timestampMs = entity.createdAtEpochMs,
                digitalZoomCrop = 1.0f,
                previewCapMaxEdge = maxEdge
            )
        }
        pipBmp?.recycle()
        result
    }

    /**
     * Loads the ungraded/original reference bitmap for Press-and-Hold "Before / After" compare.
     * Uses the saved MediaStore JPEG for purged negatives, the raw vault PNG for imported photos,
     * or a neutral ungraded decode for RAW16/YUV negatives.
     */
    suspend fun loadOriginalBitmap(
        entity: CaptureNegativeEntity,
        maxEdge: Int = 1080
    ): Bitmap? = withContext(Dispatchers.IO) {
        when {
            entity.negativePath.isBlank() -> decodeDownsampledFromUri(Uri.parse(entity.mediaStoreUri), maxEdge)
            entity.negativeFormat == NegativeVaultManager.FORMAT_IMPORTED_PNG -> {
                decodeDownsampledFromFile(vaultManager.resolveFile(entity.negativePath).absolutePath, maxEdge)
            }
            else -> {
                val base = decodeParams(entity)
                val neutral = base.copy(
                    pictureEffect = PictureEffect.STANDARD,
                    lensAccessory = LensAccessory.NONE,
                    highlightBloom = 0f,
                    shadowCrush = 0f,
                    flashCoolness = 0f,
                    ccdGrain = 0f,
                    ccdSmear = 0f,
                    vignette = 0f,
                    bokehRadius = 0f,
                    dateStampMode = DateStampMode.OFF,
                    pipEnabled = false
                )
                renderPreviewForNegative(entity, neutral, maxEdge = maxEdge)
            }
        }
    }

    /**
     * Computes a 64-bin luminance histogram and clipped highlight ratio (luma >= 250).
     */
    fun computeLuminanceHistogram(bitmap: Bitmap): Pair<IntArray, Float> {
        val bins = IntArray(64)
        if (bitmap.isRecycled) return bins to 0f
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return bins to 0f

        val step = maxOf(1, maxOf(w, h) / 360)
        val row = IntArray(w)
        var total = 0
        var clipped = 0
        var y = 0
        while (y < h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            var x = 0
            while (x < w) {
                val c = row[x]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val luma = (77 * r + 150 * g + 29 * b) ushr 8
                bins[(luma ushr 2).coerceIn(0, 63)]++
                if (luma >= 250) clipped++
                total++
                x += step
            }
            y += step
        }
        val clippedRatio = if (total > 0) clipped.toFloat() / total.toFloat() else 0f
        return bins to clippedRatio
    }

    /**
     * Re-develops and exports each selected entity using [recipeParams] while preserving
     * each shot's original timestamp and EXIF metadata. Returns the number of shots exported.
     */
    suspend fun batchApplyRecipe(
        entities: List<CaptureNegativeEntity>,
        recipeParams: DevelopParameters
    ): Int = withContext(Dispatchers.Default) {
        var exported = 0
        for (entity in entities) {
            val res = runCatching { exportReDevelopedNegative(entity, recipeParams) }.getOrNull()
            if (res != null) exported++
        }
        exported
    }

    private fun decodeDownsampledFromUri(uri: Uri, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
        }
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }.getOrNull()
    }

    private fun decodeDownsampledFromFile(path: String, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
        }
        return runCatching { BitmapFactory.decodeFile(path, opts) }.getOrNull()
    }

    private fun computeSampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var sample = 1
        val largest = maxOf(width, height)
        if (largest <= 0 || maxEdge <= 0) return 1
        while (largest / (sample * 2) >= maxEdge) {
            sample *= 2
        }
        return sample
    }

    suspend fun exportReDevelopedNegative(
        entity: CaptureNegativeEntity,
        params: DevelopParameters
    ): CaptureNegativeEntity? = withContext(Dispatchers.Default) {
        val fullBmp = renderPreviewForNegative(entity, params, maxEdge = 4608) ?: return@withContext null
        val displayName = mediaExporter.nextImageDisplayName("_EDIT")
        val uri = mediaExporter.saveJpegToGallery(
            bitmap = fullBmp,
            displayName = displayName,
            exifInput = ExifMetadataInput(
                model = params.cameraModel,
                focalLength35mm = entity.focalLengthMm,
                iso = entity.iso,
                exposureNs = entity.shutterSpeedNs,
                width = fullBmp.width,
                height = fullBmp.height,
                timestampMs = entity.createdAtEpochMs
            )
        )
        val newThumb = vaultManager.saveThumbnail(entity.id, fullBmp)
        fullBmp.recycle()

        val updated = entity.copy(
            displayName = displayName,
            mediaStoreUri = uri.toString(),
            thumbnailPath = newThumb,
            cameraModel = params.cameraModel.name,
            captureMode = params.captureMode.name,
            developParamsJson = json.encodeToString(params)
        )
        negativeDao.upsert(updated)
        updated
    }

    suspend fun importExternalPhoto(uri: Uri, params: DevelopParameters): CaptureNegativeEntity? =
        withContext(Dispatchers.IO) {
            val rawBmp = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            } ?: return@withContext null

            val id = UUID.randomUUID().toString()
            val timestampMs = System.currentTimeMillis()
            val mask = segmentationEngine.segmentStillBitmap(rawBmp)
            val maskPath = mask?.let { vaultManager.saveMask(id, it) }
            val negPath = vaultManager.saveImportedNegative(id, rawBmp)

            val developed = developEngine.developBitmap(
                sourceBitmap = rawBmp,
                params = params,
                mask = mask,
                pipBitmap = null,
                timestampMs = timestampMs
            )
            rawBmp.recycle()

            val displayName = mediaExporter.nextImageDisplayName("_IMP")
            val outUri = mediaExporter.saveJpegToGallery(
                bitmap = developed,
                displayName = displayName,
                exifInput = ExifMetadataInput(
                    model = params.cameraModel,
                    focalLength35mm = 25f,
                    iso = 200,
                    exposureNs = 8_000_000L,
                    width = developed.width,
                    height = developed.height,
                    timestampMs = timestampMs
                )
            )
            val thumbPath = vaultManager.saveThumbnail(id, developed)
            val w = developed.width
            val h = developed.height
            developed.recycle()

            val entity = CaptureNegativeEntity(
                id = id,
                displayName = displayName,
                mediaStoreUri = outUri.toString(),
                negativePath = negPath,
                negativeFormat = NegativeVaultManager.FORMAT_IMPORTED_PNG,
                rawMetadataJson = null,
                depthMaskPath = maskPath,
                pipFramePath = null,
                thumbnailPath = thumbPath,
                cameraModel = params.cameraModel.name,
                captureMode = params.captureMode.name,
                developParamsJson = json.encodeToString(params),
                width = w,
                height = h,
                iso = 200,
                shutterSpeedNs = 8_000_000L,
                focalLengthMm = 25f,
                isImported = true,
                createdAtEpochMs = timestampMs
            )
            negativeDao.upsert(entity)
            entity
        }

    suspend fun exportContactSheet(
        entities: List<CaptureNegativeEntity>,
        template: ContactSheetTemplate
    ): List<Uri> = withContext(Dispatchers.Default) {
        val items = entities.mapNotNull { e ->
            val bmp = renderPreviewForNegative(e, decodeParams(e), maxEdge = 1280) ?: return@mapNotNull null
            val summary = "${e.cameraModel.replace("DSC_", "")} • ${e.focalLengthMm.toInt()}mm • ISO${e.iso}"
            ContactSheetItem(bmp, e.displayName, summary)
        }
        val sheets = ContactSheetExporter.renderContactSheet(items, template)
        items.forEach { it.bitmap.recycle() }

        val uris = sheets.mapIndexed { idx, sheet ->
            val suffix = if (sheets.size > 1) "_CAROUSEL_${idx + 1}" else "_SHEET"
            val name = mediaExporter.nextImageDisplayName(suffix)
            val uri = mediaExporter.saveJpegToGallery(sheet, name, null)
            sheet.recycle()
            uri
        }
        uris
    }

    suspend fun deleteNegative(entity: CaptureNegativeEntity) {
        vaultManager.deleteEntryFiles(
            entity.negativePath,
            entity.depthMaskPath,
            entity.pipFramePath,
            entity.thumbnailPath
        )
        negativeDao.deleteById(entity.id)
    }

    suspend fun exportStereoAnaglyph(
        entity: CaptureNegativeEntity,
        params: DevelopParameters = decodeParams(entity)
    ): Uri? = withContext(Dispatchers.Default) {
        val src = renderPreviewForNegative(entity, params, maxEdge = 1280) ?: return@withContext null
        val mask = vaultManager.loadMask(entity.depthMaskPath)
        val anaglyph = Stereo3dExporter.renderAnaglyph(src, mask, maxEdge = 1280)
        src.recycle()
        val displayName = mediaExporter.nextImageDisplayName("_3D")
        val uri = mediaExporter.saveJpegToGallery(
            bitmap = anaglyph,
            displayName = displayName,
            exifInput = ExifMetadataInput(
                model = params.cameraModel,
                focalLength35mm = entity.focalLengthMm,
                iso = entity.iso,
                exposureNs = entity.shutterSpeedNs,
                width = anaglyph.width,
                height = anaglyph.height,
                timestampMs = entity.createdAtEpochMs
            )
        )
        anaglyph.recycle()
        uri
    }

    suspend fun exportWigglegramGif(
        entity: CaptureNegativeEntity,
        params: DevelopParameters = decodeParams(entity)
    ): Uri? = withContext(Dispatchers.Default) {
        val src = renderPreviewForNegative(entity, params, maxEdge = 560) ?: return@withContext null
        val mask = vaultManager.loadMask(entity.depthMaskPath)
        val gifBytes = Stereo3dExporter.renderWigglegramGif(src, mask, maxEdge = 560, delayMs = 125)
        src.recycle()
        val baseName = mediaExporter.nextImageDisplayName("_WIGGLE").replace(".JPG", ".GIF")
        mediaExporter.saveGifToGallery(gifBytes, baseName)
    }

    suspend fun purgeOldestNegativesKeepJpegs(keepNewestCount: Int = 5): Pair<Int, Int> =
        withContext(Dispatchers.IO) {
            val allOldestFirst = negativeDao.getAllOldestFirst()
            val candidates = allOldestFirst.filter { it.negativePath.isNotBlank() }
            if (candidates.size <= keepNewestCount) return@withContext 0 to 0
            val toPurge = candidates.take(candidates.size - keepNewestCount)
            var freedBytes = 0L
            toPurge.forEach { entity ->
                freedBytes += vaultManager.purgeHeavyNegativeKeepThumb(
                    entity.negativePath,
                    entity.depthMaskPath,
                    entity.pipFramePath
                )
                negativeDao.upsert(
                    entity.copy(
                        negativePath = "",
                        depthMaskPath = null,
                        pipFramePath = null
                    )
                )
            }
            toPurge.size to (freedBytes / (1024L * 1024L)).toInt()
        }

    fun vaultSizeMb(): Int = (vaultManager.totalVaultSizeBytes() / (1024L * 1024L)).toInt()
    fun vaultCapMb(): Int = (NegativeVaultManager.SOFT_VAULT_CAP_BYTES / (1024L * 1024L)).toInt()
    fun resolveFile(relPath: String) = vaultManager.resolveFile(relPath)
}
