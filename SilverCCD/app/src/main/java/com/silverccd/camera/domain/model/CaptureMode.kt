package com.silverccd.camera.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class CaptureMode(
    val displayLabel: String,
    val osdBadge: String
) {
    DAYLIGHT("DAYLIGHT", "iAUTO"),
    FLASH("FLASH", "FLASH"),
    CYBERFUSION("FUSION", "FUSION"),
    TWILIGHT("TWILIGHT", "NIGHT"),
    PRO_MANUAL("PRO M/P", "M"),
    SWEEP_PANO("iSWEEP", "PANO"),
    VIDEO_720P("720p REC", "MP4")
}
