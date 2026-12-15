package ru.trenday.app
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChatUnreadCountsTest{
    @Test fun countsAreIndependentOfNotificationInbox(){
        val data=JSONObject().put("unread",0).put("chatUnread",JSONObject().put("a",3).put("b",0).put("c",2))
        assertEquals(mapOf("a" to 3,"c" to 2),ChatUnreadCounts.parse(data))
        assertTrue(ChatUnreadCounts.parse(JSONObject()).isEmpty())
    }
}
