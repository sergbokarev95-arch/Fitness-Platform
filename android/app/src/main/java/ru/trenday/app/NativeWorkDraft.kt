package ru.trenday.app

import org.json.JSONArray
import org.json.JSONObject

internal data class WorkInterval(val start:String="12:00",val end:String="13:00")
internal data class WorkDayDraft(val enabled:Boolean=false,val start:String="08:00",val end:String="18:00",
    val breaks:List<WorkInterval> = emptyList())
internal data class NativeWorkDraft(val timezone:String,val duration:String="60",val step:String="30",
    val days:List<WorkDayDraft> = List(7){WorkDayDraft()}){
    companion object {
        fun from(settings:JSONObject?,deviceZone:String):NativeWorkDraft {
            if(settings==null)return NativeWorkDraft(deviceZone)
            val days=settings.getJSONArray("days").objects()
            require(days.size==7)
            return NativeWorkDraft(settings.getString("timezone"),settings.getInt("duration").toString(),
                settings.getInt("step").toString(),days.map { day->
                    WorkDayDraft(day.getBoolean("enabled"),day.optString("start","08:00"),day.optString("end","18:00"),
                        day.optJSONArray("breaks")?.objects()?.map{WorkInterval(it.getString("start"),it.getString("end"))}.orEmpty())
                })
        }
    }
    fun body():JSONObject {
        require(timezone.trim().isNotEmpty()&&timezone.trim().length<=80)
        val d=duration.toIntOrNull()?:throw IllegalArgumentException()
        val s=step.toIntOrNull()?:throw IllegalArgumentException()
        require(d in 15..180&&s in 5..120&&days.size==7&&days.any{it.enabled})
        val result=JSONArray()
        for(day in days){
            val obj=JSONObject().put("enabled",day.enabled)
            if(day.enabled){
                require(TrenCalendarText.validTime(day.start)&&TrenCalendarText.validTime(day.end)&&day.start<day.end)
                require(day.breaks.size<=6)
                val intervals=JSONArray()
                day.breaks.forEach{
                    require(TrenCalendarText.validTime(it.start)&&TrenCalendarText.validTime(it.end)&&it.start<it.end)
                    intervals.put(JSONObject().put("start",it.start).put("end",it.end))
                }
                obj.put("start",day.start).put("end",day.end).put("breaks",intervals)
            }
            result.put(obj)
        }
        // The shared server validator remains authoritative for time zones,
        // intervals, overlap, available slots, permissions and open collections.
        return JSONObject().put("timezone",timezone.trim()).put("duration",d).put("step",s).put("days",result)
    }
}
