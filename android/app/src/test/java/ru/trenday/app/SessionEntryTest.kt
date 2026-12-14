package ru.trenday.app
import org.junit.Assert.*
import org.junit.Test
class SessionEntryTest {
    @Test fun startupNeverShowsLoginWhileChecking(){
        assertEquals(SessionEntry.LOADING,SessionEntry.resolve(false,false,false,false))
        assertEquals(SessionEntry.LOADING,SessionEntry.resolve(false,false,true,true))
        assertEquals(SessionEntry.LOADING,SessionEntry.resolve(true,false,true,true))
    }
    @Test fun authorizedAndExpiredAndNetworkFailureAreDistinct(){
        assertEquals(SessionEntry.CONTENT,SessionEntry.resolve(true,true,true,false))
        assertEquals(SessionEntry.CONTENT,SessionEntry.resolve(true,true,true,true))
        assertEquals(SessionEntry.LOGIN,SessionEntry.resolve(true,false,false,false))
        assertEquals(SessionEntry.RETRY,SessionEntry.resolve(true,false,true,false))
    }
}
