package ru.trenday.app

import org.junit.Assert.*
import org.junit.Test

class NativeShellTest {
    @Test fun onlyClientGroupTabChanges(){
        assertEquals(listOf("Дневник","Тренировки","Анкета","Профиль"),TrenLiquidDockTabs.forRole(true).map{it.label})
        assertEquals("Группа",TrenLiquidDockTabs.forRole(false)[2].label)
        assertEquals(3,TrenLiquidDockTabs.screenForDock(2))
    }
    @Test fun opticsAndMotionMatchAcceptedDock(){
        assertEquals(56f,TrenLiquidDockTabs.dockHeightDp,0f)
        assertEquals(52f,TrenLiquidDockTabs.restingLensHeightDp,0f)
        assertEquals(1.30f,TrenLiquidDockTabs.movingScale,0f)
        assertEquals(350f,TrenLiquidDockMotion.positionStiffness,0f)
        assertEquals(.86f,TrenLiquidDockMotion.positionDamping,0f)
        assertEquals(471,TrenLiquidDockMotion.normalMotionEndMillis)
        assertEquals(1.27f,TrenLiquidDockMotion.peakScaleForTap(1f,false),.001f)
        assertEquals(36f,TrenLiquidDockOptics.bar.refractionAmountDp,0f)
        assertEquals(18f,TrenLiquidDockOptics.selection.refractionAmountDp,0f)
        assertEquals(listOf("calendar","workouts","group","profile"),TrenLiquidDockTabs.items.map{it.glyph})
        assertEquals(3,TrenLiquidDockTabs.destinationForDrag(4.5f))
        assertEquals(0,TrenLiquidDockTabs.destinationForDrag(-2f))
        assertEquals(2,TrenLiquidDockTabs.destinationForDrag(1.6f))
    }
    @Test fun grayCanvasWhiteCardsAndGestureAwareDockPlacement(){
        assertEquals(0xFFF2F2F7,TrenShellLayout.dayBackground)
        assertEquals(0xFFFFFFFF,TrenShellLayout.daySurface)
        assertEquals(10f,TrenShellLayout.dockBottomDp(24f,0f),0f)
        assertEquals(20f,TrenShellLayout.dockBottomDp(34f,0f),0f)
        assertEquals(18f,TrenShellLayout.dockSideDp(0f,0f),0f)
        assertEquals(28f,TrenShellLayout.dockSideDp(28f,0f),0f)
        assertEquals(28f,TrenShellLayout.dockSideDp(0f,28f),0f)
        assertEquals(52f,TrenShellLayout.dockBottomDp(48f,48f),0f)
        assertEquals(4f,TrenShellLayout.dockBottomDp(0f,0f),0f)
        assertEquals(4f,TrenShellLayout.dockBottomDp(6f,0f),0f)
    }
    @Test fun probeRequiresExpectedServerAndDatabase(){
        val h="""{"app":"TrenDay","status":"online","database":"connected"}"""
        val v="""{"app":"TrenDay","version":"0.1.6"}"""
        assertEquals(ProbeStatus.Online("0.1.6"),ServerProbe.parse(h,v))
        assertEquals(ProbeStatus.Offline,ServerProbe.parse(h.replace("connected","offline"),v))
        assertEquals(ProbeStatus.Offline,ServerProbe.parse(h,"{}"))
    }

    @Test fun clientDiaryComparesOffsetsOnSelectedDate(){
        assertEquals(false,showDiaryZone("2026-12-29","Asia/Chita",java.time.ZoneId.of("Asia/Tokyo")))
        assertEquals(true,showDiaryZone("2026-12-29","Asia/Chita",java.time.ZoneId.of("UTC")))
    }
}
