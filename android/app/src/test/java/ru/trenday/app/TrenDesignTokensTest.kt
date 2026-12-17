package ru.trenday.app
import org.junit.Assert.*
import org.junit.Test
class TrenDesignTokensTest {
    @Test fun sharedRedBrand(){
        assertEquals(0xFFD91E25,TrenDesignTokens.dayAccent)
        assertEquals(TrenDesignTokens.dayAccent,TrenDesignTokens.nightAccent)
        assertEquals(0xFFFFFFFF,TrenDesignTokens.dayOnAccent)
        assertEquals(0xFFFFFFFF,TrenDesignTokens.nightOnAccent)
        assertEquals(0xFF000000,TrenDesignTokens.nightBg)
        assertNotEquals(TrenDesignTokens.dayAccentText,TrenDesignTokens.dayDanger)
        assertNotEquals(TrenDesignTokens.nightAccentText,TrenDesignTokens.nightDanger)
    }
    @Test fun sharedAppleStyleControlGeometry(){
        assertEquals(44,TrenDesignTokens.iconHit)
        assertEquals(24,TrenDesignTokens.iconSize)
        assertEquals(51,TrenDesignTokens.switchWidth)
        assertEquals(31,TrenDesignTokens.switchHeight)
        assertEquals(27,TrenDesignTokens.switchKnob)
        assertEquals(24,TrenDesignTokens.panelRadius)
        assertEquals(0xFF202020,TrenDesignTokens.nightSurface)
        assertEquals(0xFF393939,TrenDesignTokens.nightLine)
        assertEquals(0xFFD8D8DC,TrenDesignTokens.dayLine)
        assertEquals(14,TrenDesignTokens.buttonRadius)
        assertEquals(0xFFF2F2F7,TrenDesignTokens.dayBg)
    }
    @Test fun approvedKitControlGeometry(){
        assertEquals(64,TrenDesignTokens.glassSwitchWidth)
        assertEquals(28,TrenDesignTokens.glassSwitchHeight)
        assertEquals(40,TrenDesignTokens.glassSwitchThumbWidth)
        assertEquals(24,TrenDesignTokens.glassSwitchThumbHeight)
        assertEquals(26,TrenDesignTokens.glassPopupRadius)
        assertEquals(44,TrenDesignTokens.glassSegmentHeight)
        assertEquals(40,TrenDesignTokens.glassLensDepth)
    }
}
