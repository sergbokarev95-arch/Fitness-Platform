package ru.trenday.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ClientLedgerTest {
    @Test fun amountsKeepKopecks(){
        assertEquals("11\u00a0000 ₽",rub(1100000))
        assertEquals("1\u00a0000,05 ₽",rub(100005))
    }
    @Test fun russianCounts(){
        assertEquals("1 занятие",lessons(1))
        assertEquals("22 занятия",lessons(22))
        assertEquals("11 занятий",lessons(11))
        assertEquals("114 занятий",lessons(114))
    }
}
