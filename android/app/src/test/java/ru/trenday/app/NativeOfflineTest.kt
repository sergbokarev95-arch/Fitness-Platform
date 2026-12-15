package ru.trenday.app
import org.junit.Assert.*
import org.junit.Test
class NativeOfflineTest {
    @Test fun snapshotsExpireAndRejectClockRollback(){
        val now=1700000000000L
        assertTrue(NativeOfflineCache.fresh(now,now))
        assertTrue(NativeOfflineCache.fresh(now,now+NativeOfflineCache.maxAge-1))
        assertFalse(NativeOfflineCache.fresh(now,now+NativeOfflineCache.maxAge))
        assertFalse(NativeOfflineCache.fresh(now,now-1))
        assertFalse(NativeOfflineCache.fresh(0,now))
    }
}
