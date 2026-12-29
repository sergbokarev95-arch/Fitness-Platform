package ru.trenday.app
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
class NativeUiRulesTest {
    @Test fun listShowsClientsOnlyAndRetainsInactive(){
        fun member(id:String,role:String,status:String)=JSONObject().put("id",id).put("role",role).put("status",status)
        val rows=listOf(member("me","trainer","active"),member("other","trainer","active"),
            member("c1","client","active"),member("c2","client","blocked"),member("c3","client","removed"))
        assertEquals(listOf("c1","c2","c3"),NativeUiRules.clients(rows,"me").map{it.getString("id")})
        assertEquals(listOf("c2","c3"),NativeUiRules.clients(rows,"c1").map{it.getString("id")})
    }
    @Test fun fourDockTabsKeepRequestsUnderDiary(){
        assertEquals(listOf("Дневник","Тренировки","Группа","Профиль"),TrenLiquidDockTabs.items.map{it.label})
        assertEquals(listOf(0,5,3,4),(0..3).map(TrenLiquidDockTabs::screenForDock))
        assertEquals(listOf(0,0,0,2,3,1),(0..5).map(TrenLiquidDockTabs::dockForScreen))
        assertEquals("Заявки",TrenLiquidDockTabs.titleForScreen(1))
        assertEquals(3,TrenLiquidDockTabs.destinationForDrag(8f))
    }
    @Test fun onlyDataTabsOrSettingsLoad(){
        assertTrue(NativeUiRules.shouldLoad(0,false))
        assertTrue(NativeUiRules.shouldLoad(3,false))
        assertFalse(NativeUiRules.shouldLoad(1,false))
        assertFalse(NativeUiRules.shouldLoad(2,false))
        assertFalse(NativeUiRules.shouldLoad(4,false))
        assertTrue(NativeUiRules.shouldLoad(4,true))
        assertEquals(30_000L,NativeUiRules.refreshIntervalMillis)
    }
}
