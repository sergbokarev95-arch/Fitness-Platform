package ru.trenday.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ScheduleMoveCandidatesTest {
    private val fixture=JSONObject("""{
        "today":"2027-01-04","draft":{"sessions":[
            {"date":"2027-01-04","start":"08:00","end":"09:00","trainingType":"regular","members":[{"id":"a"},{"id":"b"}]},
            {"date":"2027-01-04","start":"11:00","end":"12:00","trainingType":"regular","members":[{"id":"c"}]},
            {"date":"2027-01-05","start":"09:00","end":"10:00","trainingType":"regular","members":[{"id":"a"}]}
        ]},"days":[
          {"date":"2027-01-04","slots":[
            {"start":"08:00","end":"09:00","requests":[{"id":"a","trainingType":"regular"},{"id":"b","trainingType":"regular"}]},
            {"start":"09:00","end":"10:00","requests":[{"id":"a","trainingType":"regular"},{"id":"b","trainingType":"regular"}]},
            {"start":"10:00","end":"11:00","requests":[{"id":"a","trainingType":"regular"}]},
            {"start":"10:30","end":"11:30","requests":[{"id":"a","trainingType":"regular"},{"id":"b","trainingType":"regular"}]}
          ]},{"date":"2027-01-05","slots":[{"start":"10:00","end":"11:00","requests":[{"id":"a","trainingType":"regular"},{"id":"b","trainingType":"regular"}]}]}
        ]}""")
    @Test fun preservesMembersAndExcludesOverlapAndSource(){
        assertEquals(listOf("09:00"),scheduleMoveSlots(fixture,0,"2027-01-04").map{it.getString("start")})
        assertTrue(scheduleMoveSlots(fixture,0,"2027-01-05").isEmpty())
        assertTrue(scheduleMoveSlots(fixture,99,"2027-01-04").isEmpty())
    }
    @Test fun onlyMovedMemberMustBeAvailableAndTargetMustHaveRoom(){
        val draft=fixture.getJSONObject("draft").put("capacity",2)
        val day=fixture.getJSONArray("days").getJSONObject(0)
        val source=draft.getJSONArray("sessions").getJSONObject(0)
        day.getJSONArray("slots").put(JSONObject("""{"start":"11:00","end":"12:00","requests":[{"id":"a","trainingType":"regular"}]}"""))
        assertEquals(listOf("09:00","10:00","11:00"),memberTimes(day,draft,source,"a"))
        assertEquals(listOf("09:00","10:00","11:00"),memberTimes(day,draft,source,"b"))
        draft.put("capacity",1)
        assertFalse("11:00" in memberTimes(day,draft,source,"a"))
    }
    @Test fun publishedUsesPublicationNotDraft(){
        val published=JSONObject(fixture.toString()).put("publication",JSONObject().put("state","published"))
            .put("publishedSessions",fixture.getJSONObject("draft").getJSONArray("sessions"))
        assertEquals(listOf("09:00"),scheduleMoveSlots(published,0,"2027-01-04").map{it.getString("start")})
    }
}
