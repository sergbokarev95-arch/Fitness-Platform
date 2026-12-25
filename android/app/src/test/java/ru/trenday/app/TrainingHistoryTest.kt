package ru.trenday.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TrainingHistoryTest {
    @Test fun overviewClosesOnlyWhenOnTop(){
        assertTrue(canDismissCard(CardPage.HOME,false,false))
        assertFalse(canDismissCard(CardPage.HOME,true,false))
        assertFalse(canDismissCard(CardPage.HOME,false,true))
        assertFalse(canDismissCard(CardPage.TRAINING,false,false))
        assertEquals(CardBack.OVERVIEW,cardBackAction(CardPage.HOME,CardPage.TRAINING,CardPage.TRAINING,false,false,false))
        assertTrue(canDismissCard(CardPage.HOME,false,false))
    }

    @Test fun attendanceAndDeductionAreIndependent(){
        val s=JSONObject().put("trainingType","regular").put("attendanceStatus","absent").put("charged",true)
        assertEquals("Пропуск",trainingStatus(s))
        assertEquals("Списано 1 занятие",trainingDebit(s))
        s.put("charged",false).put("returned",true)
        assertEquals("Списание отменено",trainingDebit(s))
        s.put("cancelled",true)
        assertEquals("Отменена",trainingStatus(s))
        assertEquals("",trainingDebit(s))
        s.put("cancelled",false).put("trainingType","personal")
        assertEquals("Отдельная оплата",trainingDebit(s))
    }
}
