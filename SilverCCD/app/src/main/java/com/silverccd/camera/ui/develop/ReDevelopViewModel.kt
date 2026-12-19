package com.silverccd.camera.ui.develop

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.silverccd.camera.data.db.CaptureNegativeEntity
import com.silverccd.camera.data.repository.GalleryDevelopRepository
import com.silverccd.camera.domain.model.CameraModelSpec
import com.silverccd.camera.domain.model.CaptureMode
import com.silverccd.camera.domain.model.DateStampMode
import com.silverccd.camera.domain.model.DevelopParameters
import com.silverccd.camera.domain.model.LensAccessory
import com.silverccd.camera.domain.model.PictureEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ReDevelopUiState(
    val entity: CaptureNegativeEntity? = null,
    val params: DevelopParameters = DevelopParameters(),
    val previewBitmap: Bitmap? = null,
    val originalBitmap: Bitmap? = null,
    val histogramBins: IntArray = IntArray(64),
    val clippedHighlightRatio: Float = 0f,
    val showHistogram: Boolean = true,
    val isComparingOriginal: Boolean = false,
    val isRendering: Boolean = false,
    val isExporting: Boolean = false,
    val statusMessage: String? = null
)

class ReDevelopViewModel(
    private val repository: GalleryDevelopRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(ReDevelopUiState())
    val uiState: StateFlow<ReDevelopUiState> = _uiState.asStateFlow()

    private var previewJob: Job? = null
    private var originalJob: Job? = null

    fun loadNegative(id: String) {
        previewJob?.cancel()
        originalJob?.cancel()
        viewModelScope.launch {
            val entity = repository.getNegative(id) ?: return@launch
            val params = repository.decodeParams(entity)
            _uiState.update {
                it.copy(
                    entity = entity,
                    params = params,
                    originalBitmap = null,
                    isComparingOriginal = false
                )
            }
            schedulePreviewRender()
            originalJob = viewModelScope.launch {
                val orig = repository.loadOriginalBitmap(entity, maxEdge = 1080)
                _uiState.update { cur ->
                    if (cur.entity?.id == entity.id) cur.copy(originalBitmap = orig) else cur
                }
            }
        }
    }

    fun setComparingOriginal(comparing: Boolean) {
        _uiState.update {
            it.copy(isComparingOriginal = comparing && it.originalBitmap != null)
        }
    }

    fun toggleHistogram() {
        _uiState.update { it.copy(showHistogram = !it.showHistogram) }
    }

    fun updateParams(transform: (DevelopParameters) -> DevelopParameters) {
        _uiState.update { it.copy(params = transform(it.params)) }
        schedulePreviewRender()
    }

    fun switchMode(mode: CaptureMode) {
        val current = _uiState.value.params
        val defaults = DevelopParameters.defaultsFor(mode, current.cameraModel)
        updateParams {
            it.copy(
                captureMode = mode,
                highlightBloom = defaults.highlightBloom,
                shadowCrush = defaults.shadowCrush,
                flashCoolness = defaults.flashCoolness,
                ccdGrain = defaults.ccdGrain,
                ccdSmear = defaults.ccdSmear,
                vignette = defaults.vignette,
                bokehRadius = if (mode == CaptureMode.CYBERFUSION) 18f else 0f
            )
        }
    }

    fun switchModel(model: CameraModelSpec) = updateParams { it.copy(cameraModel = model) }
    fun setEffect(effect: PictureEffect) = updateParams { it.copy(pictureEffect = effect) }
    fun setLens(lens: LensAccessory) = updateParams { it.copy(lensAccessory = lens) }
    fun setDateStamp(mode: DateStampMode, year: Int) = updateParams {
        it.copy(dateStampMode = mode, dateStampYear = year)
    }

    private fun schedulePreviewRender() {
        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            delay(80)
            val entity = _uiState.value.entity ?: return@launch
            val params = _uiState.value.params
            _uiState.update { it.copy(isRendering = true) }
            val bmp = repository.renderPreviewForNegative(entity, params, maxEdge = 1080)
            val (bins, clipped) = if (bmp != null) {
                withContext(Dispatchers.Default) {
                    repository.computeLuminanceHistogram(bmp)
                }
            } else {
                IntArray(64) to 0f
            }
            _uiState.update { cur ->
                cur.copy(
                    previewBitmap = bmp,
                    histogramBins = bins,
                    clippedHighlightRatio = clipped,
                    isRendering = false
                )
            }
        }
    }

    fun exportToGallery(onComplete: () -> Unit) {
        val entity = _uiState.value.entity ?: return
        val params = _uiState.value.params
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true) }
            val res = repository.exportReDevelopedNegative(entity, params)
            _uiState.update {
                it.copy(
                    isExporting = false,
                    statusMessage = if (res != null) "Exported ${res.displayName} → DCIM/CyberShot" else "Export failed"
                )
            }
            if (res != null) onComplete()
        }
    }

    fun saveAsRecipe(name: String) {
        val params = _uiState.value.params
        viewModelScope.launch {
            repository.saveCustomRecipe(name, "SilverCCD Lab", params)
            _uiState.update { it.copy(statusMessage = "Saved recipe \"$name\"") }
        }
    }

    fun exportWigglegram() {
        val entity = _uiState.value.entity ?: return
        val params = _uiState.value.params
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true, statusMessage = "Rendering 3D Wigglegram GIF...") }
            val uri = repository.exportWigglegramGif(entity, params)
            _uiState.update {
                it.copy(
                    isExporting = false,
                    statusMessage = if (uri != null) "Saved 3D Wigglegram GIF → DCIM/CyberShot" else "3D export failed"
                )
            }
        }
    }

    fun exportAnaglyph() {
        val entity = _uiState.value.entity ?: return
        val params = _uiState.value.params
        viewModelScope.launch {
            _uiState.update { it.copy(isExporting = true, statusMessage = "Rendering Red/Cyan 3D Anaglyph...") }
            val uri = repository.exportStereoAnaglyph(entity, params)
            _uiState.update {
                it.copy(
                    isExporting = false,
                    statusMessage = if (uri != null) "Saved 3D Anaglyph JPEG → DCIM/CyberShot" else "3D export failed"
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        previewJob?.cancel()
        originalJob?.cancel()
        _uiState.update { it.copy(previewBitmap = null, originalBitmap = null) }
    }
}
