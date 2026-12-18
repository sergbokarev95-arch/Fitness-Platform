package ru.trenday.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

@Composable internal fun SlotHeading(slot:JSONObject,n:Int,requests:Boolean=false){
    val green=Color(if(LocalTrenGlassTheme.current.dark)TrenDesignTokens.nightOccupied else TrenDesignTokens.dayOccupied)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        Text(slot.getString("start")+"  –  "+slot.getString("end"),Modifier.weight(1f),color=if(requests&&n==0)MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,fontSize=16.sp,fontWeight=FontWeight.Medium)
        Text(when{
            slot.optString("trainingType")=="window"->"Личное окно"
            n==0->"Свободно"
            requests->"Заявок: $n"
            else->"Занято: $n"
        },color=if(n>0)green else MaterialTheme.colorScheme.onSurfaceVariant,fontSize=14.sp,fontWeight=FontWeight.Medium)
    }
}

internal fun memberTimes(day:JSONObject,draft:JSONObject,source:JSONObject,id:String):List<String>{
    val kind=source.getString("trainingType")
    val sessions=draft.getJSONArray("sessions").objects().filter{it.getString("date")==day.getString("date")}
    return day.optJSONArray("slots")?.objects().orEmpty().filter{slot->
        val start=slot.getString("start")
        val end=slot.getString("end")
        start!=source.getString("start")&&slot.optJSONArray("requests")?.objects().orEmpty().any{
            it.optString("id")==id&&it.optString("trainingType")==kind
        }&&sessions.all{s->
            s.getString("end")<=start||s.getString("start")>=end||
            (s===source&&s.getJSONArray("members").length()==1)||
            (s.getString("start")==start&&kind=="regular"&&s.optString("trainingType")=="regular"&&s.getJSONArray("members").length()<draft.optInt("capacity"))
        }
    }.map{it.getString("start")}
}

internal class MemberDrag {
    var name by mutableStateOf("")
    var times by mutableStateOf(emptyList<String>())
    var point by mutableStateOf(Offset.Zero)
    var top by mutableStateOf(false)
    var height=0
    var width=0
    var hover by mutableStateOf<String?>(null)
    val cards=mutableMapOf<String,Rect>()
    val buttons=mutableMapOf<String,Rect>()
    var panel:Rect?=null
    fun move(p:Offset){
        point=p
        val targets=if(panel?.contains(p)==true)buttons else cards
        hover=targets.entries.firstOrNull{it.key in times&&it.value.contains(p)}?.key
    }
    fun reset(){name="";times=emptyList();hover=null;buttons.clear();panel=null}
}

@Composable internal fun MemberPill(name:String,drag:MemberDrag?=null,times:List<String> = emptyList(),onOpen:(()->Unit)?=null,onMove:(String)->Unit={}){
    val color=MaterialTheme.colorScheme
    var pick by remember{mutableStateOf(false)}
    var origin by remember{mutableStateOf(Offset.Zero)}
    val commit by rememberUpdatedState(onMove)
    val action=if(onOpen!=null)Modifier.clickable(onClickLabel="Открыть тренировку",onClick=onOpen) else if(drag==null)Modifier else Modifier.clickable(onClickLabel="Перенести участника"){pick=true}
    Row(Modifier.fillMaxWidth().background(color.surfaceVariant,RoundedCornerShape(13.dp)).then(action).padding(start=12.dp,end=4.dp),
        verticalAlignment=Alignment.CenterVertically){
        Text(name,Modifier.weight(1f).padding(vertical=7.dp),fontSize=14.sp,color=color.onSurface)
        if(drag!=null)Box(Modifier.size(44.dp).onGloballyPositioned{origin=it.positionInRoot()}
            .pointerInput(drag,times,name){
                try{
                    detectDragGestures(onDragStart={p->
                        drag.reset();drag.top=origin.y>drag.height/2;drag.name=name;drag.times=times;drag.move(origin+p)
                    },onDragCancel={drag.reset()},onDragEnd={
                        val dest=drag.hover;drag.reset()
                        if(dest!=null)commit(dest)
                    }){change,_->change.consume();drag.move(origin+change.position)}
                }finally{if(drag.name==name)drag.reset()}
            },contentAlignment=Alignment.Center){Text("≡",fontSize=22.sp,color=color.onSurfaceVariant)}
    }
    if(pick&&drag!=null)TrenPopupDialog(onDismissRequest={pick=false},title={Text(name)},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(5.dp)){
            Text(if(times.isEmpty())"Нет другого подходящего времени в заявке" else "Перенести на")
            for(t in times)ShellButton(t,{pick=false;commit(t)})
        }
    },confirmButton={TrenTextButton(onClick={pick=false}){Text("Отмена")}})
}

@Composable internal fun BoxScope.MemberTargets(drag:MemberDrag){
    Box(Modifier.matchParentSize().onGloballyPositioned{drag.height=it.size.height;drag.width=it.size.width})
    if(drag.name.isEmpty())return
    val scheme=MaterialTheme.colorScheme
    Surface(Modifier.align(if(drag.top)Alignment.TopCenter else Alignment.BottomCenter).systemBarsPadding().padding(12.dp)
        .onGloballyPositioned{drag.panel=it.boundsInRoot()},shape=RoundedCornerShape(24.dp),color=scheme.surface,shadowElevation=8.dp){
        Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Text(if(drag.times.isEmpty())"Нет другого подходящего времени" else "Перенести на",fontWeight=FontWeight.Bold)
            drag.times.chunked(5).forEach{row->
                Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    for(t in row)Box(Modifier.weight(1f).height(40.dp).onGloballyPositioned{drag.buttons[t]=it.boundsInRoot()}
                        .background(if(t==drag.hover)scheme.primaryContainer else scheme.surfaceVariant,RoundedCornerShape(12.dp)),contentAlignment=Alignment.Center){
                        Text(t,color=if(t==drag.hover)scheme.onPrimaryContainer else scheme.onSurface,fontSize=13.sp)
                    }
                    if(row.size<5)Spacer(Modifier.weight((5-row.size).toFloat()))
                }
            }
        }
    }
    var ghostWidth by remember{mutableIntStateOf(0)}
    Text(drag.name,Modifier.onGloballyPositioned{ghostWidth=it.size.width}.offset{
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

internal fun diaryTotal(calendar:JSONObject,day:JSONObject,alternatives:Boolean):DiaryTotal {
    if(calendar.optString("role")!="trainer")
        return DiaryTotal("Мои тренировки",day.optJSONArray("sessions")?.length()?:0)
    val draft=calendar.optJSONObject("draft")
    if(draft==null || alternatives)return DiaryTotal("Заявок",dayRequestCount(day))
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
