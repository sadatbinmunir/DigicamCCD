package com.silverccd.camera.data.storage

import android.content.Context
import com.silverccd.camera.domain.model.DevelopParameters
import com.silverccd.camera.domain.model.SelfTimerOption
import com.silverccd.camera.domain.model.ShutterDriveMode
import com.silverccd.camera.domain.model.VideoQualityPreset
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class PersistedCameraSettings(
    val params: DevelopParameters = DevelopParameters(),
    val lcdSimulationEnabled: Boolean = false,
    val soundMuted: Boolean = false,
    val selfTimer: SelfTimerOption = SelfTimerOption.OFF,
    val driveMode: ShutterDriveMode = ShutterDriveMode.SINGLE,
    val videoQuality: VideoQualityPreset = VideoQualityPreset.HD_720P,
    val faceTrackingEnabled: Boolean = true,
    val smileShutterEnabled: Boolean = false
)

class CameraPreferencesStore(context: Context) {

    private val prefs = context.getSharedPreferences("silverccd_camera_prefs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun load(): PersistedCameraSettings {
        val rawParams = prefs.getString(KEY_PARAMS, null)
        val params = rawParams?.let {
            runCatching { json.decodeFromString<DevelopParameters>(it) }.getOrNull()
        } ?: DevelopParameters()

        val timer = runCatching {
            SelfTimerOption.valueOf(prefs.getString(KEY_SELF_TIMER, SelfTimerOption.OFF.name)!!)
        }.getOrDefault(SelfTimerOption.OFF)

        val drive = runCatching {
            ShutterDriveMode.valueOf(prefs.getString(KEY_DRIVE_MODE, ShutterDriveMode.SINGLE.name)!!)
        }.getOrDefault(ShutterDriveMode.SINGLE)

        val videoQ = runCatching {
            VideoQualityPreset.valueOf(prefs.getString(KEY_VIDEO_QUALITY, VideoQualityPreset.HD_720P.name)!!)
        }.getOrDefault(VideoQualityPreset.HD_720P)

        return PersistedCameraSettings(
            params = params,
            lcdSimulationEnabled = prefs.getBoolean(KEY_LCD_SIM, false),
            soundMuted = prefs.getBoolean(KEY_SOUND_MUTED, false),
            selfTimer = timer,
            driveMode = drive,
            videoQuality = videoQ,
            faceTrackingEnabled = prefs.getBoolean(KEY_FACE_TRACKING, true),
            smileShutterEnabled = prefs.getBoolean(KEY_SMILE_SHUTTER, false)
        )
    }

    fun save(settings: PersistedCameraSettings) {
        prefs.edit()
            .putString(KEY_PARAMS, json.encodeToString(settings.params))
            .putBoolean(KEY_LCD_SIM, settings.lcdSimulationEnabled)
            .putBoolean(KEY_SOUND_MUTED, settings.soundMuted)
            .putString(KEY_SELF_TIMER, settings.selfTimer.name)
            .putString(KEY_DRIVE_MODE, settings.driveMode.name)
            .putString(KEY_VIDEO_QUALITY, settings.videoQuality.name)
            .putBoolean(KEY_FACE_TRACKING, settings.faceTrackingEnabled)
            .putBoolean(KEY_SMILE_SHUTTER, settings.smileShutterEnabled)
            .apply()
    }

    fun saveMemoryRecallSlot(slot: Int, params: DevelopParameters) {
        prefs.edit()
            .putString("mr_slot_$slot", json.encodeToString(params))
            .apply()
    }

    fun loadMemoryRecallSlot(slot: Int): DevelopParameters? {
        val raw = prefs.getString("mr_slot_$slot", null) ?: return null
        return runCatching { json.decodeFromString<DevelopParameters>(raw) }.getOrNull()
    }

    fun hasMemoryRecallSlot(slot: Int): Boolean = prefs.contains("mr_slot_$slot")

    companion object {
        private const val KEY_PARAMS = "last_params_json"
        private const val KEY_LCD_SIM = "lcd_sim_enabled"
        private const val KEY_SOUND_MUTED = "sound_muted"
        private const val KEY_SELF_TIMER = "self_timer"
        private const val KEY_DRIVE_MODE = "drive_mode"
        private const val KEY_VIDEO_QUALITY = "video_quality"
        private const val KEY_FACE_TRACKING = "face_tracking"
        private const val KEY_SMILE_SHUTTER = "smile_shutter"
    }
}
