package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.appleuikit.glass.GlassDivider
import java.math.BigDecimal
import java.text.NumberFormat
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.*
import org.json.JSONObject

internal fun monthAbbr(date:LocalDate) =
    listOf("янв","фев","мар","апр","май","июн","июл","авг","сен","окт","ноя","дек")[date.monthValue-1]

private fun journalMoney(minor:Long):String {
    val format=NumberFormat.getNumberInstance(Locale.forLanguageTag("ru"))
    format.minimumFractionDigits=if(minor%100L==0L)0 else 2
    return format.format(BigDecimal.valueOf(minor,2))+" ₽"
}

private fun journalDate(date:String)=LocalDate.parse(date).format(DateTimeFormatter.ofPattern("d MMM",Locale.forLanguageTag("ru")))

internal fun journalStatus(event:JSONObject,person:JSONObject):String{
    when(event.optString("state")){
        "cancelled","scheduled","ongoing"->return ""
    }
    val status=person.optString("status")
    val attendance=attendanceLabel(status)
    return when{
        person.optBoolean("charged")->if(status=="absent")"Не пришёл · списано" else "Посетил · списано"
        person.has("charged")&&status in listOf("present","absent")->"$attendance · без списания"
        person.optBoolean("paid")->"$attendance · оплачено "+journalMoney(person.getLong("paidMinor"))+" ("+journalDate(person.getString("paidOn"))+")"
        person.has("paid")->"$attendance · нет оплаты"
        else->attendance
    }
}

@Composable
private fun JournalDay(events:List<JSONObject>){
    val color=MaterialTheme.colorScheme
    val theme=LocalTrenGlassTheme.current
    val green=Color(if(theme.dark)TrenDesignTokens.nightOccupied else TrenDesignTokens.dayOccupied)
    val (payments,sessions)=events.partition{it.has("amountMinor")}
    val people=sessions.filter{it.optString("state")=="finished"}.flatMap{it.getJSONArray("people").objects()}
    if(people.isNotEmpty()){
        val visits=people.count{it.optString("status")=="present"}
        val absent=people.count{it.optString("status")=="absent"}
        val charged=people.count{it.optBoolean("charged")}
        Text("Посетили $visits · Пропустили $absent · Списано $charged",color=color.onSurfaceVariant,fontSize=13.sp,lineHeight=18.sp)
    }
    for(e in sessions){
        val state=e.optString("state")
        val kind=when(e.optString("trainingType")){
            "personal"->"Персональная"
            "window"->"Моя тренировка"
            else->"Обычная"
        }
        val suffix=when(state){
            "cancelled"->" · Отменено"
            "scheduled"->" · В плане"
            "ongoing"->" · Идёт"
            else->""
        }
        GlassDivider(theme,Modifier.padding(vertical=5.dp))
        Text(e.getString("start")+" – "+e.getString("end"),fontWeight=FontWeight.SemiBold,fontSize=16.sp)
        Text(kind+suffix,color=if(state=="cancelled")color.error else color.onSurfaceVariant,fontSize=13.sp,lineHeight=17.sp)
        e.optJSONObject("previous")?.let{old->
            Text("Перенос с "+journalDate(old.getString("date"))+", "+old.getString("start"),fontSize=13.sp,color=color.onSurfaceVariant)
        }
        for(person in e.getJSONArray("people").objects()){
            val detail=journalStatus(e,person)
            Text(person.getString("name"),fontWeight=FontWeight.Medium,fontSize=15.sp)
            if(detail.isNotEmpty())Text(detail,fontSize=13.sp,lineHeight=18.sp,color=when(person.optString("status")){
                "present"->green
                "absent"->color.error
                else->color.onSurfaceVariant
            })
        }
    }
    if(payments.isNotEmpty()){
        GlassDivider(theme,Modifier.padding(vertical=5.dp))
        Text("Оплаты за день · "+journalMoney(payments.sumOf{it.getLong("amountMinor")}),color=green,fontWeight=FontWeight.Bold)
        for(p in payments){
            val kind=if(p.optString("category")=="personal")"Персональные" else "Обычные · занятий "+p.optInt("units")
            Text(p.getString("name")+" · "+journalMoney(p.getLong("amountMinor")),fontWeight=FontWeight.Medium)
            Text(kind,fontSize=13.sp,color=color.onSurfaceVariant)
        }
    }
}

@Composable internal fun DiaryMonth(token:String,gid:String,initial:LocalDate,trainer:Boolean,
    reload:()->Unit,dismiss:()->Unit,choose:(LocalDate)->Unit){
    var date by remember{mutableStateOf(initial)}
    val month=YearMonth.from(date)
    val color=MaterialTheme.colorScheme
    var rows by remember(month){mutableStateOf<JSONObject?>(null)}
    var failed by remember(month){mutableStateOf(false)}
    var retry by remember(month){mutableIntStateOf(0)}
    val theme=LocalTrenGlassTheme.current
    val green=Color(if(theme.dark)TrenDesignTokens.nightOccupied else TrenDesignTokens.dayOccupied)
    LaunchedEffect(month,retry){
        failed=false
        try{rows=withContext(Dispatchers.IO){NativeApi.month(token,gid,month.toString()).getJSONObject("days")}}
        catch(e:CancellationException){throw e}
        catch(e:Exception){failed=true;if((e as? NativeFailure)?.status in listOf(401,403,404)){dismiss();reload()}}
    }
    val start=month.atDay(1).dayOfWeek.value-1
    val week=date.minusDays(date.dayOfWeek.value-1L)
    CalendarPopup(dismiss){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween,modifier=Modifier.fillMaxWidth()){
            TrenIconButton(R.drawable.ic_chevron_left,"Предыдущий месяц",{date=date.minusMonths(1)},month>YearMonth.of(2000,1))
            Text(date.format(DateTimeFormatter.ofPattern("LLLL yyyy",Locale.forLanguageTag("ru"))).replaceFirstChar{it.uppercase()},
                Modifier.weight(1f),textAlign=androidx.compose.ui.text.style.TextAlign.Center,fontSize=17.sp,fontWeight=FontWeight.Bold)
            TrenIconButton(R.drawable.ic_chevron_right,"Следующий месяц",{date=date.plusMonths(1)},month<YearMonth.of(2099,12))
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Row{repeat(7){i->Box(Modifier.weight(1f),contentAlignment=Alignment.Center){
                Text(TrenCalendarText.shortDay(week.plusDays(i.toLong())),fontSize=12.sp,color=if(i>=5)color.error else color.onSurfaceVariant)
            }}}
            repeat((start+month.lengthOfMonth()+6)/7){r->
                Row{repeat(7){i->
                    val n=r*7+i-start+1
                    Box(Modifier.weight(1f)){
                        if(n in 1..month.lengthOfMonth()){
                            val d=month.atDay(n)
                            val chosen=d==date
                            val records=rows?.optJSONArray(d.toString())?.objects().orEmpty()
                            val marked=records.isNotEmpty()
                            val training=records.any{!it.has("amountMinor")}
                            val paid=records.any{it.has("amountMinor")}
                            val caption=TrenCalendarText.day(d)+(if(training)", есть записи" else "")+(if(paid)", есть оплаты" else "")
                            Surface(onClick={date=d},modifier=Modifier.semantics{contentDescription=caption},shape=CircleShape,
                                color=if(chosen)color.primary else if(marked)color.primary.copy(alpha=.12f) else androidx.compose.ui.graphics.Color.Transparent){
                                Column(Modifier.fillMaxWidth().heightIn(min=36.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                                    Text("$n",fontWeight=if(marked)FontWeight.Bold else FontWeight.Normal,
                                        color=if(chosen)color.onPrimary else if(i>=5)color.error else color.onSurface,fontSize=14.sp,lineHeight=18.sp)
                                    if(trainer)Row(Modifier.height(5.dp),horizontalArrangement=Arrangement.spacedBy(3.dp)){
                                        if(training)Box(Modifier.size(4.dp).background(if(chosen)color.onPrimary else color.primary,CircleShape))
                                        if(paid)Box(Modifier.size(4.dp).background(if(chosen)Color(0xFFAAFFCB) else green,CircleShape))
                                    }
                                }
                            }
                        }
                    }
                }}
            }
            if(trainer)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically){
                Box(Modifier.size(6.dp).background(color.primary,CircleShape))
                Text(" Записи    ",fontSize=12.sp,color=color.onSurfaceVariant)
                Box(Modifier.size(6.dp).background(green,CircleShape))
                Text(" Оплаты",fontSize=12.sp,color=color.onSurfaceVariant)
            }
            GlassDivider(theme,Modifier.padding(vertical=6.dp))
            Text(TrenCalendarText.day(date).replaceFirstChar{it.uppercase()},fontWeight=FontWeight.Bold,fontSize=17.sp)
            val events=rows?.optJSONArray(date.toString())?.objects().orEmpty()
            if(events.isEmpty())Text(if(failed)"Не удалось загрузить месяц" else if(rows==null)"Загрузка…" else "Нет записей",color=color.onSurfaceVariant)
            if(failed)ShellButton("Повторить",{retry++})
            if(trainer)JournalDay(events) else for(e in events){
                Text(e.getString("start")+" — "+e.getString("end"),fontWeight=FontWeight.SemiBold)
                for(p in e.getJSONArray("people").objects())Text(p.getString("name")+if(p.has("status"))" · "+attendanceLabel(p.optString("status")) else "")
            }
            Column(Modifier.fillMaxWidth().padding(top=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                ShellButton("Открыть день",{choose(date)},primary=true)
                NativePublicationHistoryButton(token,gid,week,trainer,true,false,reload)
                if(!trainer)NativeWeekArchiveButton(token,gid,"calendar",week,true,true,reload,choose)
                ShellButton("Закрыть",dismiss,danger=true)
            }
        }
    }
}
