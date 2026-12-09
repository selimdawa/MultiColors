package io.selimdawa.multicolors

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt

/**
 * Centralized constants repository for Multi Colors library.
 * Contains default dimensions, durations, keys, and rainbow color palettes.
 */
object DATA {
    const val PREFS_NAME = "multicolor_prefs"
    const val KEY_THEME = "color_option"
    const val KEY_NIGHT_MODE = "night_mode"
    const val KEY_HIDDEN_THEMES = "hidden_themes"

    const val DEFAULT_THEME_ID = "S_1"

    object Durations {
        const val DEFAULT_BORDER_ROTATION = 3000L
        const val DEFAULT_IMAGE_ROTATION = 5000L
        const val REVEAL_ANIM_SLOW = 1000L
        const val REVEAL_ANIM_FAST = 400L
        const val ACTION_INTERVAL_THEME = 1200L
        const val ACTION_INTERVAL_NIGHT = 800L
    }

    object Dimensions {
        val DEFAULT_BORDER_THICKNESS: Dp = 4.dp
        val DEFAULT_RECT_BORDER_THICKNESS: Dp = 2.dp
        val DEFAULT_CORNER_RADIUS: Dp = 8.dp
        val DEFAULT_GLOW_RADIUS: Dp = 0.dp
        const val DEFAULT_GLOW_ALPHA: Float = 0.5f
        const val DEFAULT_CONTRAST_SIZE: Float = 0.3f
    }

    object Rainbow {
        val colorsInt: IntArray
            get() = intArrayOf(
                "#FF0000".toColorInt(),
                "#FF7F00".toColorInt(),
                "#FFFF00".toColorInt(),
                "#00FF00".toColorInt(),
                "#0000FF".toColorInt(),
                "#4B0082".toColorInt(),
                "#8B00FF".toColorInt()
            )

        val colorsCompose: List<Color>
            get() = listOf(
                Color(0xFFFF0000.toInt()),
                Color(0xFFFF7F00.toInt()),
                Color(0xFFFFFF00.toInt()),
                Color(0xFF00FF00.toInt()),
                Color(0xFF0000FF.toInt()),
                Color(0xFF4B0082.toInt()),
                Color(0xFF8B00FF.toInt())
            )
    }
}