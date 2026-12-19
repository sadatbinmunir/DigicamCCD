package com.silverccd.camera.di

import android.content.Context
import androidx.room.Room
import com.silverccd.camera.audio.CyberShotSoundEngine
import com.silverccd.camera.camera.CameraCapabilityScanner
import com.silverccd.camera.camera.CameraHardwareProfile
import com.silverccd.camera.data.db.SilverCcdDatabase
import com.silverccd.camera.data.repository.CameraRepository
import com.silverccd.camera.data.repository.GalleryDevelopRepository
import com.silverccd.camera.data.storage.CameraPreferencesStore
import com.silverccd.camera.data.storage.MediaStoreExporter
import com.silverccd.camera.data.storage.NegativeVaultManager
import com.silverccd.camera.gl.OffscreenDevelopEngine
import com.silverccd.camera.ml.FaceAnalysisEngine
import com.silverccd.camera.ml.SegmentationEngine
import com.silverccd.camera.video.Video720pRecorder

class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext

    val database: SilverCcdDatabase by lazy {
        Room.databaseBuilder(appContext, SilverCcdDatabase::class.java, "silverccd.db")
            .fallbackToDestructiveMigration(false)
            .build()
    }

    val hardwareProfile: CameraHardwareProfile by lazy {
        CameraCapabilityScanner(appContext).scan()
    }

    val soundEngine: CyberShotSoundEngine by lazy {
        CyberShotSoundEngine(appContext)
    }

    val segmentationEngine: SegmentationEngine by lazy {
        SegmentationEngine(appContext)
    }

    val faceAnalysisEngine: FaceAnalysisEngine by lazy {
        FaceAnalysisEngine()
    }

    val offscreenDevelopEngine: OffscreenDevelopEngine by lazy {
        OffscreenDevelopEngine(appContext)
    }

    val vaultManager: NegativeVaultManager by lazy {
        NegativeVaultManager(appContext)
    }

    val mediaExporter: MediaStoreExporter by lazy {
        MediaStoreExporter(appContext)
    }

    val preferencesStore: CameraPreferencesStore by lazy {
        CameraPreferencesStore(appContext)
    }

    val videoRecorder: Video720pRecorder by lazy {
        Video720pRecorder(appContext)
    }

    val cameraRepository: CameraRepository by lazy {
        CameraRepository(
            negativeDao = database.negativeDao(),
            vaultManager = vaultManager,
            mediaExporter = mediaExporter,
            developEngine = offscreenDevelopEngine,
            segmentationEngine = segmentationEngine
        )
    }

    val galleryDevelopRepository: GalleryDevelopRepository by lazy {
        GalleryDevelopRepository(
            context = appContext,
            negativeDao = database.negativeDao(),
            recipeDao = database.recipeDao(),
            vaultManager = vaultManager,
            mediaExporter = mediaExporter,
            developEngine = offscreenDevelopEngine,
            segmentationEngine = segmentationEngine
        )
    }
}
