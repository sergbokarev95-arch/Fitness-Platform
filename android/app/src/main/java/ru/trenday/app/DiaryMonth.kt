package ru.trenday.app

import androidx.compose.foundation.layout.*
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

@Composable internal fun DiaryMonth(token:String,gid:String,initial:LocalDate,trainer:Boolean,
    reload:()->Unit,dismiss:()->Unit,choose:(LocalDate)->Unit){
    var date by remember{mutableStateOf(initial)}
    val month=YearMonth.from(date)
    val color=MaterialTheme.colorScheme
    var rows by remember(month){mutableStateOf<JSONObject?>(null)}
    var failed by remember(month){mutableStateOf(false)}
    LaunchedEffect(month){
        try{rows=withContext(Dispatchers.IO){NativeApi.month(token,gid,month.toString()).getJSONObject("days")}}
        catch(e:CancellationException){throw e}
        catch(e:Exception){failed=true;if((e as? NativeFailure)?.status in listOf(401,403,404)){dismiss();reload()}}
    }
    val start=month.atDay(1).dayOfWeek.value-1
    val week=date.minusDays(date.dayOfWeek.value-1L)
    TrenPopupDialog(onDismissRequest=dismiss,title={
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween,modifier=Modifier.fillMaxWidth()){
            TrenIconButton(R.drawable.ic_chevron_left,"Предыдущий месяц",{date=date.minusMonths(1)},month>YearMonth.of(2000,1))
            Text(date.format(DateTimeFormatter.ofPattern("LLLL yyyy",Locale.forLanguageTag("ru"))),fontSize=16.sp,fontWeight=FontWeight.Bold)
            TrenIconButton(R.drawable.ic_chevron_right,"Следующий месяц",{date=date.plusMonths(1)},month<YearMonth.of(2099,12))
        }
    },text={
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
                            val marked=rows?.has(d.toString())==true
                            Surface(onClick={date=d},shape=RoundedCornerShape(12.dp),
                                color=if(chosen)color.primary else if(marked)color.primary.copy(alpha=.12f) else androidx.compose.ui.graphics.Color.Transparent){
                                Box(Modifier.fillMaxWidth().heightIn(min=36.dp),contentAlignment=Alignment.Center){
                                    Text("$n",fontWeight=if(marked)FontWeight.Bold else FontWeight.Normal,
                                        color=if(chosen)color.onPrimary else if(i>=5)color.error else color.onSurface,fontSize=14.sp)
                                }
                            }
                        }
                    }
                }}
            }
            Text(TrenCalendarText.day(date),fontWeight=FontWeight.Bold)
            val events=rows?.optJSONArray(date.toString())?.objects().orEmpty()
            if(events.isEmpty())Text(if(failed)"Не удалось загрузить месяц" else if(rows==null)"Загрузка…" else "Нет записей",color=color.onSurfaceVariant)
            for(e in events){
                if(e.has("amountMinor"))Text("Оплата · "+e.getString("name")+" · "+String.format(Locale.forLanguageTag("ru"),"%.2f ₽",e.getLong("amountMinor")/100.0))
                else{
                    Text(e.getString("start")+" — "+e.getString("end"),fontWeight=FontWeight.SemiBold)
                    for(p in e.getJSONArray("people").objects())Text(p.getString("name")+if(p.has("status"))" · "+attendanceLabel(p.optString("status")) else "")
                }
            }
            NativePublicationHistoryButton(token,gid,week,trainer,true,false,reload)
            NativeWeekArchiveButton(token,gid,"calendar",week,true,true,reload,choose)
        }
    },confirmButton={TrenTextButton(onClick={choose(date)}){Text("Открыть день")}},
      dismissButton={TrenTextButton(onClick=dismiss){Text("Закрыть")}})
}
