package ru.trenday.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RequestDraftTest {
    @Test fun preservesRevisionAndMultipleAlternatives(){
        val response=JSONObject("""{"revision":2,"noTraining":false,"selections":{"2026-12-14":["08:00","08:30"]}}""")
        val draft=RequestDraft.from(response)
        assertEquals(2,draft.revision)
        assertEquals(1,draft.choices.size)
        assertEquals(2,draft.body("2026-12-14").getJSONObject("selections").getJSONArray("2026-12-14").length())
        val changed=draft.toggle("2026-12-14","08:00",false)
        assertEquals(setOf("08:30"),changed.choices["2026-12-14"])
        assertEquals(changed,changed.toggle("2026-12-14","07:30",false))
    }
    @Test fun skipDoesNotSendSelections(){
        val draft=RequestDraft(3,true,mapOf("2026-12-14" to setOf("08:00")))
        val body=draft.body("2026-12-14")
        assertTrue(body.getBoolean("noTraining"))
        assertEquals(0,body.getJSONObject("selections").length())
        assertEquals(3,body.getInt("revision"))
    }
    @Test(expected=IllegalArgumentException::class) fun emptyResponseCannotBeSubmitted(){
        RequestDraft().body("2026-12-14")
    }
}
