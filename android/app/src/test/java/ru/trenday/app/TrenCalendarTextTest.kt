package ru.trenday.app
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
class TrenCalendarTextTest {
    @Test fun dayDotTracksEachBookingIndependentlyOfPayment(){
        val day=org.json.JSONObject("""{"date":"d"}""")
        val cal=org.json.JSONObject("""{"role":"trainer","draft":{"revision":2,"sessions":[]},
            "review":{"revision":2,"required":["d"],"saved":[]}}""")
        assertEquals(DiaryDot.DEFAULT,diaryDot(cal,day))
        cal.getJSONObject("review").getJSONArray("saved").put("d")
        assertEquals(DiaryDot.SAVED,diaryDot(cal,day))
        cal.put("publication",org.json.JSONObject("""{"state":"published"}"""))
        val sessions=org.json.JSONArray("""[{"id":"s","date":"d","trainingType":"regular","members":[{"id":"a"},{"id":"b"}]},
            {"date":"d","trainingType":"window","members":[{"id":"c"}]},
            {"date":"e","trainingType":"regular","members":[{"id":"b"}]}]""")
        cal.put("publishedSessions",sessions)
        assertEquals(DiaryDot.OUTSTANDING,diaryDot(cal,day))
        val marks=org.json.JSONObject("""{"statuses":{"a":"present","b":"unmarked"},"editableMembers":["a","b"]}""")
        cal.put("attendance",org.json.JSONObject().put("s",marks))
        assertEquals(DiaryDot.OUTSTANDING,diaryDot(cal,day))
        marks.getJSONObject("statuses").put("b","absent")
        assertEquals(DiaryDot.NONE,diaryDot(cal,day))
        assertEquals(2,diaryTotal(cal,day).count)
        marks.getJSONObject("statuses").remove("b")
        assertEquals(DiaryDot.OUTSTANDING,diaryDot(cal,day))
        marks.put("editableMembers",org.json.JSONArray("""["a"]"""))
        assertEquals(DiaryDot.NONE,diaryDot(cal,day))
        sessions.put(org.json.JSONObject("""{"date":"d","id":"p","trainingType":"personal","members":[{"id":"a"}]}"""))
        assertEquals(DiaryDot.OUTSTANDING,diaryDot(cal,day))
        cal.put("cancelledSessions",sessions).put("publishedSessions",org.json.JSONArray())
        assertEquals(DiaryDot.NONE,diaryDot(cal,day))
    }

    @Test fun waitingEditKeepsCurrentMembersAndRevision(){
        val draft=org.json.JSONObject("""{"revision":7,"sessions":[{"members":[{"id":"a","name":"Test"}]}]}""")
        val option=org.json.JSONObject("""{"start":"16:00","trainingType":"regular"}""")
        val free=waitingEdit("week",draft,"day","b",option)
        assertEquals("add",free.getString("operation"))
        assertEquals("b",free.getJSONArray("members").getString(0))
        option.put("index",0)
        assertEquals("16:00 · Test",waitingLabel(option,draft))
        val joined=waitingEdit("week",draft,"day","b",option)
        assertEquals("replace",joined.getString("operation"))
        assertEquals(7,joined.getInt("revision"))
        assertEquals(listOf("a","b"),(0..1).map{joined.getJSONArray("members").getString(it)})
    }

    @Test fun weekPromptMakesEmptyWeeksExplicit(){
        val draft=org.json.JSONObject("""{"requested":2,"sessions":[],"unassigned":[{},{}],"missingWindows":[]}""")
        val empty=weekPrompt(draft,false)
        assertEquals("Утвердить без тренировок",empty.action)
        assertEquals("Посещения без времени: 2 из 2.",empty.warning)
        assertEquals("",weekPrompt(draft,true).warning)
        assertEquals("Вернуть в черновик",weekPrompt(draft,true).action)
        draft.put("sessions",org.json.JSONArray("""[{"members":[{}]}]"""))
        assertEquals("Утвердить неделю",weekPrompt(draft,false).action)
    }

    @Test fun freeSlotOnlyOffersUnassignedRegularApplicants(){
        val slot=org.json.JSONObject("""{"requests":[{"id":"a","trainingType":"regular"},
          {"id":"b","trainingType":"regular"},{"id":"c","trainingType":"personal"}]}""")
        val session=org.json.JSONObject("""{"members":[{"id":"a"}]}""")
        assertEquals(listOf("b"),availableApplicants(slot,listOf(session)).map{it.getString("id")})
        assertTrue(availableApplicants(org.json.JSONObject(),emptyList()).isEmpty())
    }

    @Test fun journalSeparatesAttendanceChargesAndPersonalReceipts(){
        val event=org.json.JSONObject().put("state","finished")
        val person=org.json.JSONObject().put("status","absent").put("charged",true)
        assertEquals("Не пришёл · списано",journalStatus(event,person))
        assertEquals("Не пришёл · без списания",journalStatus(event,person.put("charged",false)))
        assertEquals("Посетил · без списания",journalStatus(event,person.put("status","present")))
        val paid=org.json.JSONObject().put("status","present").put("paid",true)
            .put("paidMinor",250050L).put("paidOn","2026-12-13")
        assertTrue(journalStatus(event,paid).contains("500,50 ₽"))
        assertEquals("",journalStatus(event.put("state","cancelled"),person))
        assertEquals("",journalStatus(event.put("state","scheduled"),person))
    }
    @Test fun freeTimeRespectsOverlapsAndKeepsServerIndices(){
        val day=org.json.JSONObject("""{"slots":[{"start":"08:00","end":"09:00"},
            {"start":"08:30","end":"09:30"},{"start":"09:00","end":"10:00"},
            {"start":"10:00","end":"11:00"},{"start":"10:30","end":"11:30"}]}""")
        val sessions=listOf(IndexedValue(4,org.json.JSONObject("""{"start":"09:00","end":"10:00"}""")),
            IndexedValue(6,org.json.JSONObject("""{"start":"11:00","end":"12:30","trainingType":"window"}""")))
        assertEquals(sessions,diaryTimeline(day,sessions,false))
        day.put("breaks",org.json.JSONArray("""[{"start":"12:30","end":"13:15"}]"""))
        assertEquals(listOf(4,6,-2),diaryTimeline(day,sessions,false).map{it.index})
        assertEquals(listOf(-1,4,-1,6,-2),diaryTimeline(day,sessions,true).map{it.index})
        day.remove("breaks")
        val full=diaryTimeline(day,sessions,true)
        assertEquals(listOf(-1,4,-1,6),full.map{it.index})
        assertEquals(listOf("08:00","09:00","10:00","11:00"),full.map{it.value.getString("start")})
    }
    @Test fun reviewAndIndividualMoves(){
        val cal=org.json.JSONObject("""{"review":{"revision":2,"required":["d"],"saved":["d"]},
          "draft":{"revision":2,"capacity":3},"days":[{"date":"d","slots":[
            {"start":"08:30","end":"09:30","requests":[{"id":"a","trainingType":"regular"}]},
            {"start":"09:00","end":"10:00","requests":[{"id":"a","trainingType":"regular"}]},
            {"start":"11:00","end":"12:00","requests":[{"id":"b","trainingType":"regular"}]}]}]}""")
        val pair=org.json.JSONObject("""{"date":"d","start":"08:00","end":"09:00","trainingType":"regular","members":[{"id":"a"},{"id":"b"}]}""")
        assertTrue(cal.reviewHas("saved","d"))
        cal.getJSONObject("draft").put("revision",3)
        assertFalse(cal.reviewHas("saved","d"))
        assertEquals(listOf("d" to "09:00"),memberDestinations(cal,listOf(pair),0,"a"))
    }
    @Test fun russianWeekAndDays(){
        val monday=LocalDate.of(2026,12,14)
        assertEquals("Пн",TrenCalendarText.shortDay(monday))
        assertEquals("Вс",TrenCalendarText.shortDay(monday.plusDays(6)))
        assertEquals("14.12.2026 — 20.12.2026",TrenCalendarText.week(monday))
        assertEquals("02.01.2027",TrenCalendarText.date("2027-01-02"))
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
        assertEquals("В плане: 2",diaryTotal(cal,day).text)
        cal.put("publication",org.json.JSONObject().put("state","published"))
        assertEquals("Записано: 1",diaryTotal(cal,day).text)
        assertEquals("Заявок: 1",diaryTotal(org.json.JSONObject().put("role","trainer"),day).text)
        cal.put("role","client")
        assertEquals("Мои тренировки: 0",diaryTotal(cal,day).text)
    }
}
