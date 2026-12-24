package ru.trenday.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DayScaleTest {
    private fun lesson(id:String,kind:String="regular",end:String="10:00")=
        JSONObject("""{"start":"09:00","end":"$end","trainingType":"$kind","members":[{"id":"$id"}]}""")
    @Test fun clockAndCombinationRules(){
        assertEquals(570,clockMinute("09:30"))
        assertTrue(canCombine(lesson("a"),lesson("b"),2))
        assertFalse(canCombine(lesson("a"),lesson("a"),3))
        assertFalse(canCombine(lesson("a"),lesson("b"),1))
        assertFalse(canCombine(lesson("a"),lesson("b","personal"),3))
        assertFalse(canCombine(lesson("a"),lesson("b",end="10:30"),3))
    }
}
