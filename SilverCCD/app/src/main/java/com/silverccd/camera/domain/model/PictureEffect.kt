package com.silverccd.camera.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class PictureEffect(val label: String, val shaderIndex: Int) {
    STANDARD("Standard", 0),
    VIVID("Vivid", 1),
    TOY_CAMERA("Toy Camera", 2),
    PARTIAL_RED("Partial Red", 3),
    PARTIAL_BLUE("Partial Blue", 4),
    PARTIAL_YELLOW("Partial Yellow", 5),
    RICH_MONOCHROME("Rich Mono", 6),
    SOFT_HIGH_KEY("Soft High-Key", 7),
    MINIATURE("Miniature", 8),
    POP_POSTER("Pop Poster", 9)
}
