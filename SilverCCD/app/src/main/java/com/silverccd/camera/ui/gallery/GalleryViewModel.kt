package com.silverccd.camera.ui.gallery

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.silverccd.camera.data.db.CameraRecipeEntity
import com.silverccd.camera.data.db.CaptureNegativeEntity
import com.silverccd.camera.data.repository.GalleryDevelopRepository
import com.silverccd.camera.domain.model.CameraModelSpec
import com.silverccd.camera.domain.model.CaptureMode
import com.silverccd.camera.domain.model.DevelopParameters
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

enum class GalleryFilter(val label: String) {
    ALL("All"),
    W650("W650"),
    W690("W690"),
    T99("T99"),
    HX9V("HX9V"),
    FUSION("CyberFusion"),
    FLASH("Flash"),
    PANO("iSweep"),
    IMPORTED("Imported")
}

data class GalleryUiState(
    val items: List<CaptureNegativeEntity> = emptyList(),
    val recipes: List<CameraRecipeEntity> = emptyList(),
    val filter: GalleryFilter = GalleryFilter.ALL,
    val selectedIds: Set<String> = emptySet(),
    val isSelectionMode: Boolean = false,
    val isImporting: Boolean = false,
    val isBusyAction: Boolean = false,
    val vaultSizeMb: Int = 0,
    val vaultCapMb: Int = 2048,
    val statusMessage: String? = null
)

class GalleryViewModel(
    private val repository: GalleryDevelopRepository
) : ViewModel() {

    private val filterFlow = MutableStateFlow(GalleryFilter.ALL)
    private val selectionFlow = MutableStateFlow(emptySet<String>())
    private val selectionModeFlow = MutableStateFlow(false)
    private val importingFlow = MutableStateFlow(false)
    private val busyFlow = MutableStateFlow(false)
    private val messageFlow = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch { repository.ensureBuiltInRecipes() }
    }

    val uiState: StateFlow<GalleryUiState> = combine(
        combine(repository.observeNegatives(), repository.observeRecipes()) { negs, recs -> negs to recs },
        filterFlow,
        selectionFlow,
        selectionModeFlow,
        combine(importingFlow, busyFlow, messageFlow) { imp, busy, msg -> Triple(imp, busy, msg) }
    ) { negAndRecipes, filter, sel, selMode, actionState ->
        val (all, recipes) = negAndRecipes
        val (importing, busy, msg) = actionState
        val filtered = when (filter) {
            GalleryFilter.ALL -> all
            GalleryFilter.W650 -> all.filter { it.cameraModel == CameraModelSpec.DSC_W650.name }
            GalleryFilter.W690 -> all.filter { it.cameraModel == CameraModelSpec.DSC_W690.name }
            GalleryFilter.T99 -> all.filter { it.cameraModel == CameraModelSpec.DSC_T99.name }
            GalleryFilter.HX9V -> all.filter { it.cameraModel == CameraModelSpec.DSC_HX9V.name }
            GalleryFilter.FUSION -> all.filter { it.captureMode == CaptureMode.CYBERFUSION.name }
            GalleryFilter.FLASH -> all.filter { it.captureMode == CaptureMode.FLASH.name }
            GalleryFilter.PANO -> all.filter { it.captureMode == CaptureMode.SWEEP_PANO.name }
            GalleryFilter.IMPORTED -> all.filter { it.isImported }
        }
        GalleryUiState(
            items = filtered,
            recipes = recipes,
            filter = filter,
            selectedIds = sel,
            isSelectionMode = selMode,
            isImporting = importing,
            isBusyAction = busy,
            vaultSizeMb = repository.vaultSizeMb(),
            vaultCapMb = repository.vaultCapMb(),
            statusMessage = msg
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), GalleryUiState())

    fun setFilter(filter: GalleryFilter) {
        filterFlow.value = filter
    }

    fun toggleSelectionMode() {
        val next = !selectionModeFlow.value
        selectionModeFlow.value = next
        if (!next) selectionFlow.value = emptySet()
    }

    fun toggleSelectItem(id: String) {
        selectionFlow.update { cur ->
            if (cur.contains(id)) cur - id else if (cur.size < 9) cur + id else cur
        }
    }

    fun importPhoto(uri: Uri, activeParams: DevelopParameters) {
        viewModelScope.launch {
            importingFlow.value = true
            val res = repository.importExternalPhoto(uri, activeParams)
            importingFlow.value = false
            messageFlow.value = if (res != null) {
                "Developed ${res.displayName} → DCIM/CyberShot"
            } else {
                "Could not import selected photo"
            }
        }
    }

    fun deleteItem(entity: CaptureNegativeEntity) {
        viewModelScope.launch {
            repository.deleteNegative(entity)
        }
    }

    fun exportWigglegram(entity: CaptureNegativeEntity) {
        viewModelScope.launch {
            busyFlow.value = true
            messageFlow.value = "Rendering 3D Wigglegram GIF..."
            val uri = repository.exportWigglegramGif(entity)
            busyFlow.value = false
            messageFlow.value = if (uri != null) {
                "Saved 3D Wigglegram GIF → DCIM/CyberShot"
            } else {
                "Could not export Wigglegram GIF"
            }
        }
    }

    fun exportAnaglyph(entity: CaptureNegativeEntity) {
        viewModelScope.launch {
            busyFlow.value = true
            messageFlow.value = "Rendering Red/Cyan 3D Anaglyph..."
            val uri = repository.exportStereoAnaglyph(entity)
            busyFlow.value = false
            messageFlow.value = if (uri != null) {
                "Saved 3D Anaglyph JPEG → DCIM/CyberShot"
            } else {
                "Could not export 3D Anaglyph"
            }
        }
    }

    fun purgeOldestNegativesKeepJpegs(keepNewest: Int = 5) {
        viewModelScope.launch {
            busyFlow.value = true
            val (count, freedMb) = repository.purgeOldestNegativesKeepJpegs(keepNewest)
            busyFlow.value = false
            messageFlow.value = if (count > 0) {
                "Purged $count raw negative(s), freed ~${freedMb} MB (DCIM JPEGs kept)"
            } else {
                "Vault is already trimmed (<= $keepNewest raw negatives)"
            }
        }
    }

    fun batchApplyRecipe(recipe: CameraRecipeEntity) {
        val selected = selectionFlow.value.toList()
        if (selected.isEmpty()) return
        viewModelScope.launch {
            busyFlow.value = true
            messageFlow.value = "Applying \"${recipe.name}\" to ${selected.size} shot(s)..."
            val targets = selected.mapNotNull { repository.getNegative(it) }
            val params = repository.decodeRecipeParams(recipe)
            val count = repository.batchApplyRecipe(targets, params)
            busyFlow.value = false
            selectionFlow.value = emptySet()
            selectionModeFlow.value = false
            messageFlow.value = if (count > 0) {
                "Applied \"${recipe.name}\" to $count/${targets.size} shot(s) → DCIM/CyberShot"
            } else {
                "Could not apply recipe to selected shots"
            }
        }
    }

    fun clearMessage() {
        messageFlow.value = null
    }

    fun resolveFile(relPath: String): File = repository.resolveFile(relPath)
}
