package ru.trenday.app

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * The ONLY user-requested optical change: soften a white-white outline in
 * Day without altering the shader, refraction, lens, highlight or Night.
 * All circular actions and the dock use this one brush.
 */
internal fun trenLiquidGlassRim(dark: Boolean): Brush =
    Brush.verticalGradient(
        listOf(
            if (dark) Color.White.copy(alpha = .36f)
                else Color(0xFFA3A3A9).copy(alpha = .48f),
            Color(0xFFAAAAB0).copy(alpha = if (dark) .12f else .18f),
            if (dark) Color.White.copy(alpha = .17f)
                else Color(0xFF98989E).copy(alpha = .34f),
        )
    )
