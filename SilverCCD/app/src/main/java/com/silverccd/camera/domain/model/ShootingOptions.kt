package com.silverccd.camera.domain.model

enum class SelfTimerOption(val seconds: Int, val label: String) {
    OFF(0, "OFF"),
    SEC_2(2, "2s"),
    SEC_10(10, "10s");

    fun next(): SelfTimerOption = when (this) {
        OFF -> SEC_2
        SEC_2 -> SEC_10
        SEC_10 -> OFF
    }
}

enum class ShutterDriveMode(val label: String, val shortBadge: String) {
    SINGLE("Single", "1x"),
    BURST_4("Burst 4x", "BURST 4"),
    EV_BRACKET("EV Bracket ±1", "BRK ±1");

    fun next(): ShutterDriveMode = when (this) {
        SINGLE -> BURST_4
        BURST_4 -> EV_BRACKET
        EV_BRACKET -> SINGLE
    }
}

enum class VideoQualityPreset(
    val label: String,
    val badge: String,
    val width: Int,
    val height: Int,
    val bitrate: Int,
    val fps: Int,
    val audioBitrate: Int,
    val micCrunch: Float
) {
    HD_720P("720p HD", "720p", 1280, 720, 7_500_000, 30, 96_000, 0.0f),
    VGA_480P("480p VGA '08", "480p", 640, 480, 1_800_000, 30, 64_000, 0.40f),
    RETRO_240P("240p Retro '05", "240p", 320, 240, 480_000, 15, 32_000, 0.85f);

    fun next(): VideoQualityPreset = when (this) {
        HD_720P -> VGA_480P
        VGA_480P -> RETRO_240P
        RETRO_240P -> HD_720P
    }
}

data class ProExposureSettings(
    val isManual: Boolean = false,
    val manualIso: Int = 200,
    val manualShutterNs: Long = 8_000_000L // 1/125s
) {
    companion object {
        val ISO_PRESETS = listOf(80, 100, 200, 400, 800, 1600, 3200)
        val SHUTTER_PRESETS: List<Pair<String, Long>> = listOf(
            "1/2000" to 500_000L,
            "1/1000" to 1_000_000L,
            "1/500" to 2_000_000L,
            "1/250" to 4_000_000L,
            "1/125" to 8_000_000L,
            "1/60" to 16_666_666L,
            "1/30" to 33_333_333L,
            "1/15" to 66_666_666L,
            "1/8" to 125_000_000L,
            "1/4" to 250_000_000L
        )

        fun formatShutter(ns: Long): String {
            val match = SHUTTER_PRESETS.minByOrNull { kotlin.math.abs(it.second - ns) }
            if (match != null && kotlin.math.abs(match.second - ns) < match.second * 0.2) {
                return "${match.first}s"
            }
            val denom = (1_000_000_000L / ns.coerceAtLeast(1L)).coerceIn(1L, 8000L)
            return "1/${denom}s"
        }
    }
}
