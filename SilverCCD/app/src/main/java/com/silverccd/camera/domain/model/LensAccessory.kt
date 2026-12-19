package com.silverccd.camera.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class LensAccessory(val label: String) {
    NONE("No Accessory"),
    WIDE_FISHEYE("Wide Fisheye"),
    STARBURST_4PT("4-Pt Starburst"),
    FLASH_GEL_AMBER("Gel: Amber"),
    FLASH_GEL_ROSE("Gel: Rose"),
    FLASH_GEL_CYAN("Gel: Cyan")
}
