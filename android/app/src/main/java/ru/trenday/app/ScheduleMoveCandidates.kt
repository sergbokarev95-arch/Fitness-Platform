package ru.trenday.app

import org.json.JSONObject

/** UI candidates only; server revalidates the exact revision and all UTC constraints. */
internal fun scheduleMoveSlots(calendar:JSONObject,index:Int,date:String):List<JSONObject>{
    val published=calendar.optJSONObject("publication")?.optString("state")=="published"
    val source=(if(published)calendar.optJSONArray("publishedSessions") else calendar.optJSONObject("draft")?.optJSONArray("sessions"))?.objects().orEmpty()
    val original=source.getOrNull(index)?:return emptyList()
    val day=calendar.optJSONArray("days")?.objects()?.firstOrNull{it.getString("date")==date}?:return emptyList()
    if(calendar.optString("today").isNotBlank()&&date<calendar.optString("today"))return emptyList()
    val kind=original.getString("trainingType")
    val ids=original.getJSONArray("members").objects().map{it.getString("id")}.toSet()
    val others=source.filterIndexed{i,s->i!=index&&s.getString("date")==date}
    if(others.any{s->(kind=="window"&&s.getString("trainingType")=="window")||s.getJSONArray("members").objects().any{it.getString("id") in ids}})return emptyList()
    return day.optJSONArray(if(kind=="window")"windowSlots" else "slots")?.objects().orEmpty().filter{s->
        val start=s.getString("start");val end=s.getString("end")
        !(date==original.getString("date")&&start==original.getString("start"))&&
        (kind=="window"||ids.all{id->s.optJSONArray("requests")?.objects().orEmpty().any{p->p.getString("id")==id&&p.getString("trainingType")==kind}})&&
        !others.any{o->start<o.getString("end")&&o.getString("start")<end}
    }
}
