package ru.trenday.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

internal fun memberTimes(day:JSONObject,draft:JSONObject,source:JSONObject,id:String):List<String>{
    val kind=source.getString("trainingType")
    val sessions=draft.getJSONArray("sessions").objects().filter{it.getString("date")==day.getString("date")}
    val choices=day.optJSONArray("slots")?.objects().orEmpty()+sessions
    return choices.distinctBy{it.getString("start")}.sortedBy{it.getString("start")}.filter{slot->
        val start=slot.getString("start")
        val end=slot.getString("end")
        start!=source.getString("start")&&source.getJSONArray("members").objects().any{it.getString("id")==id}&&sessions.all{s->
            s.getString("end")<=start||s.getString("start")>=end||
            (s.getString("start")==source.getString("start")&&s.getJSONArray("members").length()==1)||
            (s.getString("start")==start&&s.getString("end")==end&&kind=="regular"&&s.optString("trainingType")=="regular"&&s.getJSONArray("members").length()<draft.optInt("capacity"))
        }
    }.map{it.getString("start")}
}

internal class MemberDrag {
    var name by mutableStateOf("")
    var times:List<String> = emptyList()
    var point by mutableStateOf(Offset.Zero)
    var width=0
    var height=0
    var hover by mutableStateOf<String?>(null)
    val cards=mutableMapOf<String,Rect>()
    fun move(p:Offset){
        point=p
        // The finger can drift into the time gutter. A break remains a dead zone.
        hover=if(p.x !in 0f..width.toFloat()||p.y !in 0f..height.toFloat())null else
            times.firstOrNull{time->cards[time]?.let{!it.isEmpty&&p.y>=it.top&&p.y<it.bottom+gap}==true}
    }
    var gap=0f
    fun reset(){name="";times=emptyList();hover=null}
}

@Composable internal fun dragGesture(drag:MemberDrag,times:List<String>,name:String,onMove:(String)->Unit):Modifier{
    val haptic=androidx.compose.ui.platform.LocalHapticFeedback.current
    var origin by remember{mutableStateOf(Offset.Zero)}
    val commit by rememberUpdatedState(onMove)
    return Modifier.onGloballyPositioned{origin=it.positionInRoot()}
            .pointerInput(drag,times,name){
                try{
                    detectDragGesturesAfterLongPress(onDragStart={p->
                        haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        drag.reset();drag.gap=2.dp.toPx();drag.name=name;drag.times=times;drag.move(origin+p)
                    },onDragCancel={drag.reset()},onDragEnd={
                        val dest=drag.hover;drag.reset()
                        if(dest!=null)commit(dest)
                    }){change,_->change.consume();drag.move(origin+change.position)}
                }finally{if(drag.name==name)drag.reset()}
            }
}

@Composable internal fun BoxScope.MemberTargets(drag:MemberDrag,list:LazyListState,header:Dp,dock:Dp){
    Box(Modifier.matchParentSize().onGloballyPositioned{drag.height=it.size.height;drag.width=it.size.width})
    if(drag.name.isEmpty())return
    val scheme=MaterialTheme.colorScheme
    val density=LocalDensity.current
    LaunchedEffect(drag,list,header,dock){
        val edge=with(density){56.dp.toPx()}
        val top=with(density){header.toPx()}+edge
        val bottom=drag.height-with(density){dock.toPx()}-edge
        var last=withFrameNanos{it}
        while(drag.name.isNotEmpty()){
            val frame=withFrameNanos{it}
            val dt=((frame-last)/1_000_000_000f).coerceAtMost(.05f)
            last=frame
            val y=drag.point.y
            val speed=when{y<top->y-top;y>bottom->y-bottom;else->0f}
            if(speed!=0f)list.scrollBy(speed.coerceIn(-edge,edge)*dt*9f)
            drag.move(drag.point)
        }
    }
    var ghostWidth by remember{mutableIntStateOf(0)}
    Text((drag.hover?:"—")+"  "+drag.name,Modifier.widthIn(max=300.dp).onGloballyPositioned{ghostWidth=it.size.width}.offset{
        IntOffset((drag.point.x.toInt()-ghostWidth/2).coerceIn(0,(drag.width-ghostWidth).coerceAtLeast(0)),
            (drag.point.y.toInt()-60.dp.roundToPx()).coerceAtLeast(0))
    }
        .background(scheme.primaryContainer,RoundedCornerShape(18.dp)).padding(10.dp),color=scheme.onPrimaryContainer,maxLines=1)
}

// A submission may contain multiple alternatives, including now unavailable times.
internal fun dayRequestCount(day:JSONObject):Int {
    val ids=mutableSetOf<String>()
    fun collect(people:org.json.JSONArray?){
        people?.objects()?.forEach{person->person.optString("id").takeIf{it.isNotBlank()}?.let{ids.add(it)}}
    }
    day.optJSONArray("slots")?.objects()?.forEach{collect(it.optJSONArray("requests"))}
    collect(day.optJSONArray("unavailableRequests"))
    return ids.size
}

internal data class DiaryTotal(val label:String,val count:Int){
    val text get()="$label: $count"
}

internal fun diaryTotal(calendar:JSONObject,day:JSONObject):DiaryTotal {
    if(calendar.optString("role")!="trainer")
        return DiaryTotal("Мои тренировки",day.optJSONArray("sessions")?.length()?:0)
    val draft=calendar.optJSONObject("draft")
    if(draft==null)return DiaryTotal("Заявок",dayRequestCount(day))
    val published=calendar.optJSONObject("publication")?.optString("state")=="published"
    val sessions=if(published)calendar.optJSONArray("publishedSessions")?:draft.optJSONArray("sessions")
        else draft.optJSONArray("sessions")
    val ids=sessions?.objects().orEmpty().filter{it.optString("date")==day.optString("date")}
        .flatMap{it.optJSONArray("members")?.objects().orEmpty()}
        .map{it.optString("id")}.filter{it.isNotBlank()}.toSet()
    return DiaryTotal(if(published)"Записано" else "В плане",ids.size)
}


internal fun JSONObject.reviewHas(key:String,date:String):Boolean{
    val review=optJSONObject("review")?:return false
    if(review.optInt("revision")!=optJSONObject("draft")?.optInt("revision"))return false
    val dates=review.optJSONArray(key)?:return false
    return (0 until dates.length()).any{dates.optString(it)==date}
}

internal enum class DiaryDot { NONE, DEFAULT, SAVED, OUTSTANDING }

internal fun diaryDot(calendar:JSONObject,day:JSONObject,count:Int=diaryTotal(calendar,day).count):DiaryDot {
    val date=day.getString("date")
    val fallback=if(count>0)DiaryDot.DEFAULT else DiaryDot.NONE
    if(calendar.optString("role")!="trainer")return fallback
    if(calendar.optJSONObject("publication")?.optString("state")!="published"){
        return when {
            calendar.reviewHas("saved",date) -> DiaryDot.SAVED
            calendar.reviewHas("required",date) -> DiaryDot.DEFAULT
            else -> fallback
        }
    }
    val sessions=calendar.optJSONArray("publishedSessions")?:calendar.optJSONObject("draft")?.optJSONArray("sessions")
    val attendance=calendar.optJSONObject("attendance")
    // Future sessions have no attendance projection yet. Check each booking separately.
    for(session in sessions?.objects().orEmpty()){
        if(session.optString("date")!=date || session.optString("trainingType") !in listOf("regular","personal"))continue
        val marks=attendance?.optJSONObject(session.optString("id"))
        val editable=marks?.optJSONArray("editableMembers")
        val statuses=marks?.optJSONObject("statuses")
        for(member in session.optJSONArray("members")?.objects().orEmpty()){
            val id=member.optString("id")
            if(id.isBlank() || (editable!=null && (0 until editable.length()).none{editable.optString(it)==id}))continue
            val status=statuses?.optString(id)
            if(status!="present" && status!="absent")return DiaryDot.OUTSTANDING
        }
    }
    return DiaryDot.NONE
}
