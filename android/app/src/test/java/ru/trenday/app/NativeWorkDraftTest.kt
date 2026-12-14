package ru.trenday.app
import org.junit.Assert.*
import org.junit.Test

class NativeWorkDraftTest {
    @Test fun existingSettingsRoundTrip(){
        val days=List(7){i->WorkDayDraft(i==0,breaks=if(i==0)listOf(WorkInterval())else emptyList())}
        val draft=NativeWorkDraft("Asia/Chita",days=days)
        val body=draft.body()
        assertEquals(draft,NativeWorkDraft.from(body,"UTC"))
        assertEquals(1,body.getJSONArray("days").getJSONObject(0).getJSONArray("breaks").length())
        assertFalse(body.getJSONArray("days").getJSONObject(1).has("start"))
    }
    @Test(expected=IllegalArgumentException::class) fun noWorkingDayCannotBeSaved(){
        NativeWorkDraft("UTC").body()
    }
    @Test fun membershipActionsMatchBrowser(){
        assertEquals(listOf("block","remove"),memberActions("active").map{it.action})
        assertEquals(listOf("unblock"),memberActions("blocked").map{it.action})
        assertEquals(listOf("block"),memberActions("removed").map{it.action})
        assertTrue(memberActions("unknown").isEmpty())
    }
}
