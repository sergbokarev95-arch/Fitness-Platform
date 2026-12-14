package ru.trenday.app

import androidx.compose.runtime.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

internal data class RequestDraft(val revision:Int=0,val skip:Boolean=false,val choices:Map<String,Set<String>> = emptyMap()){
    companion object {
        fun from(response:JSONObject?):RequestDraft{
            if(response==null)return RequestDraft()
            val selections=response.getJSONObject("selections")
            val choices=selections.keys().asSequence().associateWith{date->
                val a=selections.getJSONArray(date)
                (0 until a.length()).map{a.getString(it)}.toSet()
            }.filterValues{it.isNotEmpty()}
            return RequestDraft(response.getInt("revision"),response.getBoolean("noTraining"),choices)
        }
    }
    fun toggle(date:String,time:String,available:Boolean):RequestDraft{
        val selected=choices[date].orEmpty()
        if(time !in selected&&!available)return this
        val updated=if(time in selected)selected-time else selected+time
        return copy(choices=(choices+(date to updated)).filterValues{it.isNotEmpty()})
    }
    fun body(week:String):JSONObject {
        require(skip||choices.values.any{it.isNotEmpty()})
        val result=JSONObject()
        if(!skip)choices.toSortedMap().forEach{(date,times)->
            if(times.isNotEmpty())result.put(date,JSONArray(times.sorted()))
        }
        return JSONObject().put("week",week).put("revision",revision).put("noTraining",skip).put("selections",result)
    }
}

internal class NativeRequestsState {
    var data by mutableStateOf<JSONObject?>(null)
    var draft by mutableStateOf(RequestDraft())
    var initial by mutableStateOf(RequestDraft())
    var week by mutableStateOf<LocalDate?>(null)
    var day by mutableStateOf("")
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var note by mutableStateOf<String?>(null)
    val dirty get()=draft!=initial
    fun accept(value:JSONObject){
        data=value;week=LocalDate.parse(value.getString("week"))
        initial=RequestDraft.from(value.optJSONObject("response"));draft=initial
        val days=value.optJSONArray("days")?.objects().orEmpty()
        day=day.takeIf{d->days.any{it.getString("date")==d}}?:days.firstOrNull{(it.optJSONArray("slots")?.length()?:0)>0}?.getString("date")?:value.getString("week")
    }
    fun clear(){data=null;initial=RequestDraft();draft=initial;day=""}
}
