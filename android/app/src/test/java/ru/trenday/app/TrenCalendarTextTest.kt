package ru.trenday.app
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
class TrenCalendarTextTest {
    @Test fun russianWeekAndDays(){
        val monday=LocalDate.of(2026,12,14)
        assertEquals("Пн",TrenCalendarText.shortDay(monday))
        assertEquals("Вс",TrenCalendarText.shortDay(monday.plusDays(6)))
        assertTrue(TrenCalendarText.week(monday).contains("2026"))
        assertTrue(TrenCalendarText.day(monday).contains("14"))
        assertEquals("19 вариантов начала",TrenCalendarText.slotCount(19))
        assertEquals("21 вариант начала",TrenCalendarText.slotCount(21))
        assertEquals("22 варианта начала",TrenCalendarText.slotCount(22))
        assertFalse(TrenCalendarText.validTime("25:00"))
        assertTrue(TrenCalendarText.validTime("12:30"))
    }
    @Test fun oneDailyRequestPerClientAcrossAlternatives(){
        val day=org.json.JSONObject("""{"slots":[{"requests":[{"id":"a"},{"id":"b"}]},
            {"requests":[{"id":"a"}]}],"unavailableRequests":[{"id":"b"},{"id":"c"}]}""")
        assertEquals(3,dayRequestCount(day))
        assertEquals(0,dayRequestCount(org.json.JSONObject()))
    }
    @Test fun totalsFollowTheVisibleScheduleAndExcludeOtherDates(){
        val day=org.json.JSONObject("""{"date":"d","slots":[{"requests":[{"id":"a"}]}]}""")
        val cal=org.json.JSONObject("""{"role":"trainer","draft":{"sessions":[
            {"date":"d","members":[{"id":"a"},{"id":"b"}]},
            {"date":"d","members":[{"id":"a"}]},{"date":"e","members":[{"id":"c"}]}]},
            "publishedSessions":[{"date":"d","members":[{"id":"a"}]}]}""")
        assertEquals("В плане: 2",diaryTotal(cal,day,false).text)
        cal.put("publication",org.json.JSONObject().put("state","published"))
        assertEquals("Записано: 1",diaryTotal(cal,day,false).text)
        assertEquals("Заявок: 1",diaryTotal(cal,day,true).text)
        cal.put("role","client")
        assertEquals("Мои тренировки: 0",diaryTotal(cal,day,false).text)
    }
}
