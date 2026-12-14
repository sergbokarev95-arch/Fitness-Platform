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
}
