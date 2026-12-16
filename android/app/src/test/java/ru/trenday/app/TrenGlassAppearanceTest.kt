package ru.trenday.app

import androidx.compose.ui.graphics.Color
import org.junit.Assert.*
import org.junit.Test

class TrenGlassAppearanceTest {
    @Test fun depthIsFixedAndBlurIsClamped() {
        assertEquals(40, TrenGlassAppearance.LENS_DEPTH)
        assertEquals(0, TrenGlassAppearance.DEFAULT_BLUR)
        assertEquals(0, TrenGlassAppearance.normalize(-7))
        assertEquals(16, TrenGlassAppearance.normalize(99))
        for (blur in 0..16) {
            val theme = TrenGlassAppearance.theme(true, blur, Color.Red)
            assertEquals(40f, theme.depth, 0f)
            assertEquals(blur.toFloat(), theme.blur, 0f)
        }
    }
}
