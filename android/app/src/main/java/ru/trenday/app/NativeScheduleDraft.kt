package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

internal fun draftReason(v:JSONObject):String = when(v.optString("detail",v.optString("reason"))){
    "full" -> "Все места на подходящее время заняты"
    "personal" -> "В это время уже стоит персональная тренировка"
    "window" -> "Время занято личным окном тренера"
    "occupied" -> "Подходящее время пересекается с другими занятиями или окном тренера"
    "unavailable" -> "Нет доступного времени по заявке"
    "manual" -> "Не назначено после ручной правки"
    else -> "Не вошло в найденный вариант"
}

@Composable
internal fun RowScope.DraftOption(label:String,chosen:Boolean,busy:Boolean,onClick:()->Unit){
    val scheme=MaterialTheme.colorScheme
    Surface(onClick=onClick,enabled=!busy,shape=RoundedCornerShape(TrenDesignTokens.buttonRadius.dp),
        color=if(chosen)scheme.primaryContainer else scheme.surfaceVariant,
        modifier=Modifier.weight(1f).heightIn(min=44.dp).semantics{selected=chosen}){
        Box(Modifier.padding(10.dp),contentAlignment=Alignment.Center){
            Text(label,color=if(chosen)scheme.onPrimaryContainer else scheme.onSurface,fontWeight=FontWeight.SemiBold,fontSize=14.sp)
        }
    }
}

@Composable
internal fun NativeScheduleDraft(data:JSONObject,week:LocalDate,dark:Boolean,busy:Boolean,onGenerate:(JSONObject)->Unit){
    val draft=data.optJSONObject("draft")
    if(data.optJSONObject("publication")?.optString("state")=="published"){
        Text("Расписание опубликовано. Посмотреть его можно в календаре.",fontWeight=FontWeight.SemiBold)
        return
    }
    var capacity by remember{mutableIntStateOf(draft?.optInt("capacity",3)?:3)}
    var duration by remember{mutableIntStateOf(draft?.optInt("windowDuration",60)?:60)}
    var personal by remember{mutableStateOf(draft?.optJSONArray("personalDays")?.let{a->(0 until a.length()).map{a.getInt(it)}.toSet()}.orEmpty())}
    var configure by remember{mutableStateOf(draft==null)}
    val scheme=MaterialTheme.colorScheme
    Surface(color=scheme.surface,shape=RoundedCornerShape(TrenDesignTokens.panelRadius.dp),modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Расписание · черновик",fontWeight=FontWeight.Bold,fontSize=17.sp)
            Text("Только для тренера. Клиенты пока не видят назначения.",color=scheme.onSurfaceVariant,fontSize=13.sp)
            if(configure){
                Text("Максимум клиентов на обычной тренировке",fontSize=14.sp)
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    (1..3).forEach{n->DraftOption(n.toString(),capacity==n,busy){capacity=n}}
                }
                Text("Дни личной тренировки тренера",fontWeight=FontWeight.SemiBold)
                Text("Выбери дни, когда нужно окно между занятиями. Если не выбраны — расчёт без личных окон.",fontSize=12.sp,color=scheme.onSurfaceVariant)
                for(i in 0..6){
                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                        Text(TrenCalendarText.day(week.plusDays(i.toLong())),modifier=Modifier.weight(1f),fontSize=14.sp)
                        TrenSwitch(i in personal,dark,{checked->personal=if(checked)personal+i else personal-i},enabled=!busy,label=TrenCalendarText.day(week.plusDays(i.toLong())))
                    }
                }
                if(personal.isNotEmpty())Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                    listOf(60,90).forEach{n->DraftOption("$n мин",duration==n,busy){duration=n}}
                }
                ShellButton(if(busy)"Расчёт…" else if(personal.isEmpty())"Рассчитать без личных окон" else "Рассчитать расписание",{
                    onGenerate(JSONObject().put("week",week.toString()).put("revision",draft?.optInt("revision")?:0)
                        .put("capacity",capacity).put("windowDuration",duration).put("personalDays",JSONArray(personal.sorted())))
                },primary=true,enabled=!busy)
            }else ShellButton("Пересчитать расписание",{configure=true},enabled=!busy)
            if(draft!=null){
                Text("Распределено "+draft.getInt("assigned")+" из "+draft.getInt("requested")+" посещений",fontWeight=FontWeight.SemiBold)
                Text("Версия "+draft.getInt("revision")+" · "+(when(draft.getString("status")){"optimal"->"Оптимум подтверждён";"manual"->"Изменён вручную";else->"Допустимый вариант, оптимум не доказан"}),fontSize=12.sp,color=scheme.onSurfaceVariant)
                val missing=draft.getJSONArray("missingWindows")
                for(i in 0 until missing.length())Text("Не помещается личное окно: "+TrenCalendarText.day(LocalDate.parse(missing.getString(i))),color=scheme.error,fontSize=13.sp)
                val sessions=draft.getJSONArray("sessions").objects()
                for((date,items) in sessions.groupBy{it.getString("date")}.toSortedMap()){
                    Text(TrenCalendarText.day(LocalDate.parse(date)),fontWeight=FontWeight.Bold,fontSize=14.sp)
                    for(s in items){
                        val kind=s.getString("trainingType")
                        val names=s.getJSONArray("members").objects().joinToString(", "){it.getString("name")}
                        Text(s.getString("start")+"–"+s.getString("end")+" · "+when(kind){"window"->"Личная тренировка тренера";"personal"->"Персональная: "+names;else->names},fontSize=14.sp)
                    }
                }
                val unassigned=draft.getJSONArray("unassigned").objects()
                if(unassigned.isNotEmpty()){
                    Text("Не распределены",fontWeight=FontWeight.Bold,color=scheme.error)
                    for(v in unassigned)Text(v.getString("name")+" · "+TrenCalendarText.day(LocalDate.parse(v.getString("date")))+": "+draftReason(v),fontSize=13.sp)
                }
                Text("Перед будущей публикацией черновик будет повторно проверен. Изменения графика и состава группы не обновляют его автоматически.",fontSize=12.sp,color=scheme.onSurfaceVariant)
            }
        }
    }
}
