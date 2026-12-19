package com.silverccd.camera

import android.app.Application
import com.silverccd.camera.di.AppContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SilverCcdApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        appScope.launch {
            container.galleryDevelopRepository.ensureBuiltInRecipes()
            container.segmentationEngine.warmUpSubjectModule()
        }
    }
}
