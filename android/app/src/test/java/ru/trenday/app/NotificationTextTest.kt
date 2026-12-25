package ru.trenday.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NotificationTextTest {
    @Test fun moveShowsOnlyOwnOldAndNewTime(){
        val n=JSONObject().put("kind","session_moved").put("week","2026-12-14")
            .put("data",JSONObject().put("previousDate","2026-12-14").put("previousStart","08:00")
                .put("date","2026-12-15").put("start","09:00").put("timezone","UTC"))
        assertEquals("Тренировка перенесена" to "14.12.2026 08:00 → 15.12.2026 09:00 · UTC",NotificationText.display(n))
    }
    @Test fun chatDoesNotExposeMessageText(){
        val n=JSONObject().put("kind","chat_message").put("week","2026-12-14")
            .put("data",JSONObject().put("text","private"))
        assertEquals("Новое сообщение" to "Открой чат группы.",NotificationText.display(n))
    }
    @Test fun reminderShowsLocalStart(){
        val n=JSONObject().put("kind","session_reminder").put("week","2026-12-14")
            .put("data",JSONObject().put("date","2026-12-15").put("start","09:00").put("timezone","UTC"))
        assertEquals("Скоро тренировка" to "15.12.2026 09:00 · UTC",NotificationText.display(n))
    }
    @Test fun collectionHasWeek(){
        val n=JSONObject().put("kind","requests_open").put("week","2026-12-14")
        assertTrue(NotificationText.display(n).second.contains("14.12.2026"))
    }
}
