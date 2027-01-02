package ru.trenday.app

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import dev.appleuikit.glass.GlassTheme

/** Appearance is local to this device; depth is deliberately not user-editable. */
internal object TrenGlassAppearance {
    const val MAX_BLUR = TrenDesignTokens.glassBlurMax
    const val DEFAULT_BLUR = TrenDesignTokens.glassBlurDefault
    const val LENS_DEPTH = TrenDesignTokens.glassLensDepth
    fun normalize(blur: Int): Int = blur.coerceIn(0, MAX_BLUR)
    fun theme(dark: Boolean, blur: Int, accent: Color): GlassTheme =
        GlassTheme(dark = dark, accent = accent, blur = normalize(blur).toFloat(), depth = LENS_DEPTH.toFloat(), hybridMotion=true,
            background=Color(if(dark)TrenDesignTokens.nightBg else TrenDesignTokens.dayBg),
            card=Color(if(dark)TrenDesignTokens.nightSurface else TrenDesignTokens.daySurface),
            text=Color(if(dark)TrenDesignTokens.nightText else TrenDesignTokens.dayText),
            muted=Color(if(dark)TrenDesignTokens.nightMuted else TrenDesignTokens.dayMuted),
            separator=Color(if(dark)TrenDesignTokens.nightLine else TrenDesignTokens.dayLine),
            fieldFill=Color(if(dark)TrenDesignTokens.nightFieldFill else TrenDesignTokens.dayFieldFill),
            popupBlur=TrenDesignTokens.glassPopupBlur.dp,popupEdge=TrenDesignTokens.glassPopupEdge.dp,
            popupRadius=TrenDesignTokens.glassPopupRadius.dp,popupFill=Color(if(dark)TrenDesignTokens.nightPopupFill else TrenDesignTokens.dayPopupFill))
}

internal val LocalTrenGlassTheme = staticCompositionLocalOf {
    TrenGlassAppearance.theme(true, TrenGlassAppearance.DEFAULT_BLUR, Color(TrenDesignTokens.nightAccent))
}
// A separate static layer behind the shell. Never sample the content recording from a control inside it.
internal val LocalTrenControlBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }
