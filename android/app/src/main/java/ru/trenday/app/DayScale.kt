package ru.trenday.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.*
import kotlinx.coroutines.delay
import org.json.JSONObject

internal fun clockMinute(t:String)= (t.take(2).toIntOrNull()?:0)*60+(t.takeLast(2).toIntOrNull()?:0)
internal fun eventColor(kind:String,dark:Boolean):Color=with(TrenDesignTokens){
    Color(when(kind){
        "cancelled"->if(dark)nightMuted else dayMuted
        "done"->if(dark)nightOccupied else dayOccupied
        "personal"->if(dark)nightLessonPersonal else dayLessonPersonal
        "window"->if(dark)nightLessonWindow else dayLessonWindow
        "break"->if(dark)nightLessonBreak else dayLessonBreak
        else->if(dark)nightLessonRegular else dayLessonRegular
    })
}
internal fun Modifier.pageDays(key:String,change:(Int)->Unit)=pointerInput(key){
    var distance=0f
    detectHorizontalDragGestures(onDragStart={distance=0f},onDragEnd={
        if(kotlin.math.abs(distance)>60.dp.toPx())change(if(distance>0)-1 else 1)
    }){_,dx->distance+=dx}
}

@Composable
internal fun DayScale(cal:JSONObject,day:JSONObject,events:List<IndexedValue<JSONObject>>,
                     content:@Composable (IndexedValue<JSONObject>)->Unit){
    val date=day.getString("date")
    val zone=remember(cal.optString("timezone")){ZoneId.of(cal.getString("timezone"))}
    var now by remember(zone){mutableStateOf(ZonedDateTime.now(zone))}
    LaunchedEffect(zone){while(true){now=ZonedDateTime.now(zone);delay(60000L-now.second*1000L)}}
    val today=now.toLocalDate().toString()==date
    val current=now.hour*60+now.minute
    val hour=TrenDesignTokens.diaryHour
    val step=cal.optInt("step",30).coerceIn(5,60)
    val scale=maxOf(hour/60f,28f/step,46f/cal.optInt("duration",60).coerceAtLeast(15))
    val dark=LocalTrenGlassTheme.current.dark
    val scheme=MaterialTheme.colorScheme
    val start=clockMinute(day.optString("start"))
    val end=clockMinute(day.optString("end"))
    val focus=if(today&&current in start..end)current else events.firstOrNull{it.index>=0}?.value?.getString("start")?.let(::clockMinute)?:start
    val density=LocalDensity.current
    val scroll=key(date){rememberScrollState(with(density){((focus.coerceAtLeast(if(today)0 else start)-if(today)90 else 30).coerceAtLeast(0)*scale).dp.roundToPx()})}
    val height=(LocalConfiguration.current.screenHeightDp-360).coerceIn(288,720)
    Box(Modifier.fillMaxWidth().height(height.dp).clip(RoundedCornerShape(14.dp)).background(scheme.surface).verticalScroll(scroll)){
        Box(Modifier.fillMaxWidth().height((1440*scale+24).dp).padding(vertical=12.dp)){
            for(h in 0..24){
                Row(Modifier.fillMaxWidth().offset(y=(h*60*scale-10).dp).height(20.dp),verticalAlignment=Alignment.CenterVertically){
                    Text(h.toString().padStart(2,'0')+":00",Modifier.width(48.dp).padding(start=5.dp),fontSize=11.sp,lineHeight=14.sp,color=scheme.onSurfaceVariant)
                    Box(Modifier.weight(1f).height(1.dp).background(scheme.onSurface.copy(alpha=.11f)))
                }
            }
            if(end>start)Box(Modifier.offset(x=48.dp,y=(start*scale).dp).width(2.dp).height(((end-start)*scale).dp).background(scheme.primary.copy(alpha=.4f)))
            events.forEach{entry->
                val s=entry.value
                val minute=clockMinute(s.getString("start"))
                val duration=clockMinute(s.getString("end"))-minute
                val length=if(entry.index==-1||entry.index==-3)minOf(step,duration) else duration
                key(entry.index,minute){
                    Box(Modifier.padding(start=51.dp,end=3.dp).offset(y=(minute*scale).dp).fillMaxWidth()
                        .height((length*scale-2).coerceAtLeast(16f).dp).clip(RoundedCornerShape(7.dp))){
                        content(entry)
                    }
                }
            }
            if(today)Row(Modifier.fillMaxWidth().offset(y=(current*scale-9).dp),verticalAlignment=Alignment.CenterVertically){
                val red=Color(if(dark)TrenDesignTokens.nightAccent else TrenDesignTokens.dayAccent)
                Text(now.toLocalTime().toString().take(5),Modifier.background(red,RoundedCornerShape(50)).padding(horizontal=5.dp),
                    fontWeight=FontWeight.Bold,color=Color.White,fontSize=11.sp,lineHeight=18.sp)
                Box(Modifier.weight(1f).height(1.dp).background(red))
            }
        }
    }
}

@Composable internal fun EventBlock(kind:String,modifier:Modifier,content:@Composable ColumnScope.(Color)->Unit){
    val dark=LocalTrenGlassTheme.current.dark
    val ink=eventColor(kind,dark)
    Row(modifier.fillMaxSize().background(ink.copy(alpha=if(dark).2f else .13f)).padding(3.dp),verticalAlignment=Alignment.CenterVertically){
        Box(Modifier.width(3.dp).fillMaxHeight().background(ink,RoundedCornerShape(50)))
        Column(Modifier.weight(1f).padding(horizontal=6.dp)){content(ink)}
    }
}

internal fun sameLength(a:JSONObject,b:JSONObject):Boolean{
    fun span(s:JSONObject)=clockMinute(s.getString("end"))-clockMinute(s.getString("start"))
    return span(a)==span(b)
}
internal fun canCombine(a:JSONObject,b:JSONObject,capacity:Int)=sameLength(a,b)&&
    a.optString("trainingType")=="regular"&&b.optString("trainingType")=="regular"&&
    a.getJSONArray("members").length()+b.getJSONArray("members").length()<=capacity&&
    a.getJSONArray("members").objects().none{m->b.getJSONArray("members").objects().any{it.getString("id")==m.getString("id")}}
