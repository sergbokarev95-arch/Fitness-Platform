package ru.trenday.app

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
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

internal fun workTicks(start:Int,end:Int,spacing:Int):List<Int>{
    if(end<=start)return emptyList()
    return buildList{
        add(start)
        for(t in ((start/60+1)*60) until end step 60)
            if(t-start>=spacing&&end-t>=spacing)add(t)
        add(end)
    }
}
internal fun clockLabel(value:Int)=(value/60).toString().padStart(2,'0')+":"+(value%60).toString().padStart(2,'0')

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
    val scheme=MaterialTheme.colorScheme
    val dark=LocalTrenGlassTheme.current.dark
    val start=clockMinute(day.optString("start"))
    val end=clockMinute(day.optString("end"))
    val span=end-start
    // Historic bookings can remain after a change of working hours.
    val (inside,outside)=events.partition{
        span>0&&clockMinute(it.value.getString("start"))>=start&&clockMinute(it.value.getString("end"))<=end
    }
    val screen=LocalConfiguration.current.screenHeightDp
    val shortest=inside.filter{it.index>=0}.minOfOrNull{clockMinute(it.value.getString("end"))-clockMinute(it.value.getString("start"))}
    val textScale=LocalDensity.current.fontScale.coerceAtLeast(1f)
    val markedScale=inside.maxOfOrNull{(index,s)->
        val count=if(index>=0)diaryOutcomes(cal,s).size else 0
        if(count==0)0f else (31f+count*19f)*textScale/
            (clockMinute(s.getString("end"))-clockMinute(s.getString("start"))).coerceAtLeast(1)
    }?:0f
    val scale=maxOf(markedScale,hour/60f,28f/step,46f/(shortest?:cal.optInt("duration",60)).coerceAtLeast(15),
        (screen-260f)/span.coerceAtLeast(1))
    val focus=remember(date){BringIntoViewRequester()}
    val density=LocalDensity.current
    LaunchedEffect(date,start,end){
        if(today&&current in start..end&&span>0){
            val y=with(density){((current-start)*scale+12).dp.toPx()}
            val margin=with(density){130.dp.toPx()}
            focus.bringIntoView(Rect(0f,(y-margin).coerceAtLeast(0f),1f,y+margin))
        }
    }
    if(span>0)Box(Modifier.fillMaxWidth().bringIntoViewRequester(focus).background(scheme.surface)){
        Box(Modifier.fillMaxWidth().height((span*scale+24).dp).padding(vertical=12.dp)){
            for(t in workTicks(start,end,kotlin.math.ceil(19f/scale).toInt())){
                Row(Modifier.fillMaxWidth().offset(y=((t-start)*scale-10).dp).height(20.dp),verticalAlignment=Alignment.CenterVertically){
                    Text(clockLabel(t),Modifier.width(48.dp).padding(start=5.dp),fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=14.sp,fontWeight=FontWeight.Medium,color=scheme.onSurface.copy(alpha=.69f))
                    Box(Modifier.weight(1f).height(1.dp).background(scheme.onSurface.copy(alpha=.11f)))
                }
            }
            Box(Modifier.offset(x=48.dp).width(2.dp).height(((end-start)*scale).dp).background(scheme.primary.copy(alpha=.4f)))
            inside.forEach{entry->
                val s=entry.value
                val minute=clockMinute(s.getString("start"))
                val duration=clockMinute(s.getString("end"))-minute
                val length=if(entry.index==-1||entry.index==-3)minOf(step,duration) else duration
                key(entry.index,minute){
                    Box(Modifier.padding(start=51.dp,end=3.dp).offset(y=((minute-start)*scale).dp).fillMaxWidth()
                        .height((length*scale-2).coerceAtLeast(16f).dp).clip(RoundedCornerShape(7.dp))){
                        content(entry)
                    }
                }
            }
            if(today&&current in start..end)Row(Modifier.fillMaxWidth().offset(y=((current-start)*scale-9).dp),verticalAlignment=Alignment.CenterVertically){
                val red=Color(if(dark)TrenDesignTokens.nightAccent else TrenDesignTokens.dayAccent)
                Text(now.toLocalTime().toString().take(5),Modifier.background(red,RoundedCornerShape(50)).padding(horizontal=5.dp),
                    fontWeight=FontWeight.Medium,color=Color.White,fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=18.sp)
                Box(Modifier.weight(1f).height(1.dp).background(red))
            }
        }
    }
    val exceptions=outside.filter{it.index>=0}
    if(exceptions.isNotEmpty())Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
        Text("Занятия вне текущего графика",color=scheme.onSurfaceVariant,fontSize=TrenDesignTokens.typeCaption.sp)
        for(entry in exceptions)Box(Modifier.fillMaxWidth().height(maxOf(64f,(31f+19f*diaryOutcomes(cal,entry.value).size)*textScale).dp)){content(entry)}
    }
}

@Composable internal fun EventBlock(kind:String,modifier:Modifier,content:@Composable ColumnScope.(Color)->Unit){
    val dark=LocalTrenGlassTheme.current.dark
    val ink=eventColor(kind,dark)
    val (fill,stripe)=with(TrenDesignTokens){
        when(kind){
            "regular" -> if(dark)Color(nightRegularFill) to Color(nightRegularStripe) else Color(dayRegularFill) to Color(dayRegularStripe)
            "personal" -> if(dark)Color(nightPersonalFill) to Color(nightPersonalStripe) else Color(dayPersonalFill) to Color(dayPersonalStripe)
            else -> ink.copy(alpha=if(dark).2f else .13f) to ink
        }
    }
    Row(modifier.fillMaxSize().background(fill).padding(3.dp),verticalAlignment=Alignment.CenterVertically){
        Box(Modifier.width(3.dp).fillMaxHeight().background(stripe,RoundedCornerShape(50)))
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
