package ru.trenday.app

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.toArgb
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
            Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
                Box(Modifier.fillMaxWidth().height(44.dp).background(LocalTrenGlassTheme.current.reelSelection,RoundedCornerShape(14.dp)))
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Wheel(hours,23,"Часы",Modifier.weight(1f)){hours=it}
                    Text(":",fontSize=TrenDesignTokens.typeHeading.sp)
                    Wheel(minutes,59,"Минуты",Modifier.weight(1f)){minutes=it}
                }
            }
        },
        confirmButton={
            Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)){
                ShellButton("Готово",{
                    open=false
                    onChange(String.format(Locale.ROOT,"%02d:%02d",hours,minutes))
                },primary=true)
                ShellButton("Отмена",{open=false})
            }
        })
}

@Composable
private fun Wheel(initial:Int,last:Int,label:String,modifier:Modifier,labels:List<String>?=null,onStep:(Int)->Unit){
    val theme=LocalTrenGlassTheme.current
    val dark=theme.dark
    val textSize=with(androidx.compose.ui.platform.LocalDensity.current){TrenDesignTokens.typeHeading.sp.toPx()}
    val textColor=theme.text.toArgb()
    val change by rememberUpdatedState(onStep)
    key(dark,last,labels){
        AndroidView(modifier=modifier.height(156.dp),factory={context->
            val style=if(dark)android.R.style.Theme_Material else android.R.style.Theme_Material_Light
            NumberPicker(ContextThemeWrapper(context,style)).apply{
                contentDescription=label
                descendantFocusability=android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
                minValue=0
                maxValue=last
                wrapSelectorWheel=labels==null
                if(android.os.Build.VERSION.SDK_INT>=29){
                    selectionDividerHeight=0
                    setTextSize(textSize)
                    setTextColor(textColor)
                }
                displayedValues=labels?.toTypedArray()?:Array(last+1){it.toString().padStart(2,'0')}
                value=initial
                setOnValueChangedListener{picker,_,next->
                    picker.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    change(next)
                }
            }
        },update={picker->
            if(picker.value!=initial)picker.value=initial
            if(android.os.Build.VERSION.SDK_INT>=29){
                picker.setTextSize(textSize)
                picker.setTextColor(textColor)
            }
        })
    }
}

@Composable
internal fun ChoiceWheel(options:List<String>,selected:Int,onSelect:(Int)->Unit){
    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
        Box(Modifier.fillMaxWidth().height(44.dp).background(LocalTrenGlassTheme.current.reelSelection,RoundedCornerShape(14.dp)))
        Wheel(selected,options.lastIndex,"Выбор",Modifier.fillMaxWidth(),options,onSelect)
    }
}

@Composable
internal fun ScheduleWheels(calendar:JSONObject,date:String,start:String,onDate:(String)->Unit,onTime:(String)->Unit){
    val dates=calendar.getJSONArray("days").objects().map{it.getString("date")}
    val labels=dates.map{
        val d=LocalDate.parse(it)
        TrenCalendarText.shortDay(d)+" "+TrenCalendarText.date(it)
    }
    val h=start.substringBefore(':').toIntOrNull()?:0
    val m=start.substringAfter(':').toIntOrNull()?:0
    Text("Дата и время начала",fontSize=TrenDesignTokens.typeCaption.sp,color=LocalTrenGlassTheme.current.muted)
    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
        Box(Modifier.fillMaxWidth().height(44.dp).background(LocalTrenGlassTheme.current.reelSelection,RoundedCornerShape(14.dp)))
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Wheel(dates.indexOf(date).coerceAtLeast(0),dates.lastIndex,"Дата",Modifier.weight(2.4f),labels){onDate(dates[it])}
            Wheel(h,23,"Часы",Modifier.weight(1f)){onTime(String.format(Locale.ROOT,"%02d:%02d",it,m))}
            Text(":")
            Wheel(m,59,"Минуты",Modifier.weight(1f)){onTime(String.format(Locale.ROOT,"%02d:%02d",h,it))}
        }
    }
}

@Composable
internal fun PaymentDateWheel(value:String,label:String,today:String,enabled:Boolean,allowFuture:Boolean,onChange:(String)->Unit){
    val limit=LocalDate.parse(today)
    val initial=if(value.isBlank())limit else LocalDate.parse(value)
    val format=remember{java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy",Locale.forLanguageTag("ru"))}
    var open by remember{mutableStateOf(false)}
    TrenValueRow(label,if(value.isBlank())"Выбрать" else initial.format(format),enabled){open=true}
    if(!open||!enabled)return
    var date by remember(initial){mutableStateOf(initial)}
    val years=remember(limit,allowFuture){(1900..(limit.year+if(allowFuture)100 else 0)).map{it.toString()}}
    val months=remember{(1..12).map{LocalDate.of(2000,it,1).format(java.time.format.DateTimeFormatter.ofPattern("MMMM",Locale.forLanguageTag("ru")))}}
    val monthCount=if(!allowFuture&&date.year==limit.year)limit.monthValue else 12
    val dayCount=if(!allowFuture&&date.year==limit.year&&date.month==limit.month)limit.dayOfMonth else date.lengthOfMonth()
    fun select(next:LocalDate){date=if(allowFuture)next else minOf(next,limit)}
    DiaryDialog(onDismissRequest={open=false},title={Text(label)},text={
        Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
            Box(Modifier.fillMaxWidth().height(44.dp).background(LocalTrenGlassTheme.current.reelSelection,RoundedCornerShape(14.dp)))
            Row(Modifier.fillMaxWidth()){
                key(date.year,date.monthValue){
                    Wheel(date.dayOfMonth-1,dayCount-1,"День",Modifier.weight(1f),(1..dayCount).map{it.toString()}){select(date.withDayOfMonth(it+1))}
                }
                key(date.year){
                    Wheel(date.monthValue-1,monthCount-1,"Месяц",Modifier.weight(2.3f),months.take(monthCount)){select(date.withMonth(it+1))}
                }
                Wheel(date.year-1900,years.lastIndex,"Год",Modifier.weight(1.4f),years){select(date.withYear(it+1900))}
            }
        }
    },confirmButton={
        Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
            ShellButton("Готово",{open=false;onChange(date.toString())},primary=true)
            ShellButton("Отмена",{open=false})
        }
    })
}
