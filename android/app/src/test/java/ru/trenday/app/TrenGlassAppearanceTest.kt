package ru.trenday.app

import androidx.compose.ui.graphics.Color
import com.kyant.backdrop.catalog.components.liquidSliderFraction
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
    @Test fun sliderUsesAccumulatedDisplacementRatherThanRoundedEvents() {
        val width=320f
        assertEquals(.5f, liquidSliderFraction(0f,0f,160f,width,24f,true),.001f)
        assertEquals(.5f, liquidSliderFraction(1f,320f,-160f,width,24f,true),.001f)
        assertEquals(.5f, liquidSliderFraction(0f,320f,-160f,width,24f,false),.001f)
        assertEquals(1f, liquidSliderFraction(.9f,288f,80f,width,24f,true),.001f)
        assertEquals(.625f, liquidSliderFraction(0f,160f,40f,width,24f,true),.001f)
        assertEquals(.25f, liquidSliderFraction(.25f,80f,0f,0f,24f,true),.001f)
        // 2px deltas each are below one 1/16 step, but total displacement still advances.
        for (dx in 2..80 step 2) {
            assertEquals(dx/width,liquidSliderFraction(0f,0f,dx.toFloat(),width,24f,true),.001f)
        }
    }
}
