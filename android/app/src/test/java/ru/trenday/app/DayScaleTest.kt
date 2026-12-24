package ru.trenday.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DayScaleTest {
    private fun lesson(id:String,kind:String="regular",end:String="10:00")=
        JSONObject("""{"start":"09:00","end":"$end","trainingType":"$kind","members":[{"id":"$id"}]}""")
    @Test fun exactWorkBounds(){
        assertEquals(listOf(510,540,600,645),workTicks(510,645,19))
        assertEquals(listOf(540,600,615),workTicks(540,615,10))
        assertEquals(listOf(548,600,622),workTicks(548,622,19))
        assertEquals("08:30",clockLabel(510))
        assertEquals("18:15",clockLabel(1095))
        assertTrue(workTicks(0,0,20).isEmpty())
    }
    @Test fun dragUsesVerticalPositionAndSkipsBreaks(){
        val drag=MemberDrag()
        drag.width=350;drag.height=740;drag.gap=2f
        drag.times=listOf("09:00","10:30")
        drag.cards["09:00"]=androidx.compose.ui.geometry.Rect(55f,100f,320f,158f)
        drag.cards["10:30"]=androidx.compose.ui.geometry.Rect(55f,190f,320f,248f)
        drag.move(androidx.compose.ui.geometry.Offset(11f,159f))
        assertEquals("09:00",drag.hover)
        drag.move(androidx.compose.ui.geometry.Offset(240f,172f))
        assertNull(drag.hover)
        drag.move(androidx.compose.ui.geometry.Offset(250f,200f))
        assertEquals("10:30",drag.hover)
        drag.reset()
        assertNull(drag.hover)
    }
    @Test fun clockAndCombinationRules(){
        assertEquals(570,clockMinute("09:30"))
        assertTrue(canCombine(lesson("a"),lesson("b"),2))
        assertFalse(canCombine(lesson("a"),lesson("a"),3))
        assertFalse(canCombine(lesson("a"),lesson("b"),1))
        assertFalse(canCombine(lesson("a"),lesson("b","personal"),3))
        assertFalse(canCombine(lesson("a"),lesson("b",end="10:30"),3))
    }
}
