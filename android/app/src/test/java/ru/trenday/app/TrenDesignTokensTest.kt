package ru.trenday.app
import org.junit.Assert.*
import org.junit.Test
class TrenDesignTokensTest {
    @Test fun sharedAppleStyleControlGeometry(){
        assertEquals(44,TrenDesignTokens.iconHit)
        assertEquals(24,TrenDesignTokens.iconSize)
        assertEquals(51,TrenDesignTokens.switchWidth)
        assertEquals(31,TrenDesignTokens.switchHeight)
        assertEquals(27,TrenDesignTokens.switchKnob)
        assertEquals(18,TrenDesignTokens.panelRadius)
        assertEquals(14,TrenDesignTokens.buttonRadius)
        assertEquals(0xFFF2F3F7,TrenDesignTokens.dayBg)
    }
}
