package ru.trenday.app
import org.junit.Assert.*
import org.junit.Test

class TrenThemeModeTest{
    @Test fun systemTracksDeviceAndManualModesStayFixed(){
        assertFalse(TrenThemeMode.resolve("system",false))
        assertTrue(TrenThemeMode.resolve("system",true))
        assertFalse(TrenThemeMode.resolve("light",true))
        assertTrue(TrenThemeMode.resolve("dark",false))
        assertEquals("dark",TrenThemeMode.normalize(null))
    }
}
