package ru.trenday.app

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import org.json.JSONObject
import android.view.ContextThemeWrapper
import android.view.HapticFeedbackConstants
import android.widget.NumberPicker
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.util.Locale

/** Keep wheel edits local until confirmed, including when nested in a day draft. */
@Composable
internal fun TimeWheelField(value:String,onChange:(String)->Unit,label:String,enabled:Boolean,modifier:Modifier){
    var open by remember { mutableStateOf(false) }
    TrenGlassAction(onClick={open=true},modifier=modifier,enabled=enabled,contentPadding=PaddingValues(6.dp)){
        Column(horizontalAlignment=Alignment.CenterHorizontally){
            Text(label,color=LocalTrenGlassTheme.current.muted)
            Text(value)
        }
    }
    if(!open || !enabled)return
    var hours by remember(value){mutableIntStateOf(value.substringBefore(':').toIntOrNull()?:0)}
    var minutes by remember(value){mutableIntStateOf(value.substringAfter(':').toIntOrNull()?:0)}
    DiaryDialog(onDismissRequest={open=false},title={Text("Время · $label")},
        text={
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Wheel(hours,23,"Часы",Modifier.weight(1f)){hours=it}
                Text(":")
                Wheel(minutes,59,"Минуты",Modifier.weight(1f)){minutes=it}
            }
        },
        confirmButton={
            Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)){
                ShellButton("Готово",{
                    open=false
                    onChange(String.format(Locale.ROOT,"%02d:%02d",hours,minutes))
                },primary=true)
                ShellButton("Отмена",{open=false},danger=true)
            }
        })
}

@Composable
private fun Wheel(initial:Int,last:Int,label:String,modifier:Modifier,labels:List<String>?=null,onStep:(Int)->Unit){
    val dark=LocalTrenGlassTheme.current.dark
    val change by rememberUpdatedState(onStep)
    key(dark){
        AndroidView(modifier=modifier.height(156.dp),factory={context->
            val style=if(dark)android.R.style.Theme_Material else android.R.style.Theme_Material_Light
            NumberPicker(ContextThemeWrapper(context,style)).apply{
                contentDescription=label
                descendantFocusability=android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                minValue=0
                maxValue=last
                wrapSelectorWheel=labels==null
                if(android.os.Build.VERSION.SDK_INT>=29)selectionDividerHeight=0
                displayedValues=labels?.toTypedArray()?:Array(last+1){it.toString().padStart(2,'0')}
                value=initial
                setOnValueChangedListener{picker,_,next->
                    picker.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    change(next)
                }
            }
        })
    }
}

@Composable
internal fun ScheduleWheels(calendar:JSONObject,date:String,start:String,onDate:(String)->Unit,onTime:(String)->Unit){
    val dates=calendar.getJSONArray("days").objects().map{it.getString("date")}
    val labels=dates.map{
        val d=LocalDate.parse(it)
        TrenCalendarText.shortDay(d)+" "+d.dayOfMonth+" "+d.format(java.time.format.DateTimeFormatter.ofPattern("MMM",Locale.forLanguageTag("ru"))).trimEnd('.')
    }
    val h=start.substringBefore(':').toIntOrNull()?:0
    val m=start.substringAfter(':').toIntOrNull()?:0
    Text("Дата и время начала",fontSize=14.sp,color=LocalTrenGlassTheme.current.muted)
    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
        Box(Modifier.fillMaxWidth().height(44.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha=.07f),RoundedCornerShape(14.dp)))
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Wheel(dates.indexOf(date).coerceAtLeast(0),dates.lastIndex,"Дата",Modifier.weight(2.4f),labels){onDate(dates[it])}
            Wheel(h,23,"Часы",Modifier.weight(1f)){onTime(String.format(Locale.ROOT,"%02d:%02d",it,m))}
            Text(":")
            Wheel(m,59,"Минуты",Modifier.weight(1f)){onTime(String.format(Locale.ROOT,"%02d:%02d",h,it))}
        }
    }
}
