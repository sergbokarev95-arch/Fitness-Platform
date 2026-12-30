package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun eventTitle(event:JSONObject)=when(event.optString("operation")){
    "published"->"Расписание утверждено"
    "withdrawn"->"Неделя возвращена в черновик"
    "move"->"Тренировка перенесена"
    "cancel"->"Тренировка отменена"
    "book"->"Клиент записан"
    "swap"->"Тренировки поменяли местами"
    "addRegular"->"Назначена обычная тренировка"
    "addPersonal"->"Назначена персональная тренировка"
    "replaceMember"->"Состав тренировки изменён"
    else->"Изменение расписания"
}

private fun eventTime(event:JSONObject)=runCatching{
    val timezone=event.getString("timezone")
    OffsetDateTime.parse(event.getString("at")).atZoneSameInstant(ZoneId.of(timezone))
        .format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))
}.getOrDefault(event.optString("at"))

@Composable
internal fun NativePublicationHistoryButton(token:String,groupId:String,week:LocalDate,trainer:Boolean,
    foreground:Boolean,offline:Boolean,onAuthFailure:()->Unit){
    // Local to this week and session; dispose and cancel reads on group/week/foreground change.
    key(token,groupId,week,trainer,foreground,offline){
        var opened by remember{mutableStateOf(false)}
        ShellButton(if(trainer)"Изменения за неделю" else "История расписания",
            {opened=true},enabled=foreground&&!offline)
        if(opened&&foreground&&!offline)PublicationHistoryDialog(token,groupId,week,trainer,
            onClose={opened=false},onAuthFailure=onAuthFailure)
    }
}

@Composable
private fun PublicationHistoryDialog(token:String,groupId:String,week:LocalDate,trainer:Boolean,
    onClose:()->Unit,onAuthFailure:()->Unit){
    val scope=rememberCoroutineScope()
    var page by remember{mutableStateOf<JSONObject?>(null)}
    var detail by remember{mutableStateOf<JSONObject?>(null)}
    var before by remember{mutableStateOf<Int?>(null)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    suspend fun fetch(cursor:Int?=null,revision:Int?=null){
        if(busy)return
        busy=true;error=null
        try{
            val data=withContext(Dispatchers.IO){NativeApi.publicationHistory(token,groupId,week,cursor,revision)}
            if(revision==null){page=data;detail=null;before=cursor}
            else detail=data
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            page=null;detail=null
            error="Не удалось загрузить историю. Проверь соединение и повтори."
            if((e as? NativeFailure)?.status in listOf(401,403,404)||e is java.io.IOException)onAuthFailure()
        }finally{busy=false}
    }
    fun load(cursor:Int?=null,revision:Int?=null){scope.launch{fetch(cursor,revision)}}
    LaunchedEffect(Unit){fetch()}
    val color=MaterialTheme.colorScheme
    val current=detail
    CalendarPopup(onClose){
        Text(if(trainer)"Изменения за неделю" else "История расписания",fontSize=TrenDesignTokens.typeHeading.sp,fontWeight=FontWeight.Medium)
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        key(current,before){
            LazyColumn(Modifier.fillMaxWidth().weight(1f,fill=false),verticalArrangement=Arrangement.spacedBy(16.dp)){
                item { Text(TrenCalendarText.week(week),fontSize=TrenDesignTokens.typeCaption.sp,color=color.onSurfaceVariant) }
                error?.let{message->item{Text(message,color=color.error);ShellButton("Повторить",{load()},enabled=!busy)}}
                if(current!=null){
                    item {
                        Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
                            val event=current.getJSONObject("event")
                            Text(eventTitle(event),fontWeight=FontWeight.Medium)
                            Text(eventTime(event),fontSize=TrenDesignTokens.typeCaption.sp,color=color.onSurfaceVariant)
                            Text(if(event.optString("operation")=="withdrawn")"Расписание до возврата в черновик." else "Расписание на момент изменения",fontSize=TrenDesignTokens.typeCaption.sp)
                        }
                    }
                    val sessions=(current.getJSONArray("sessions").objects()+current.getJSONArray("cancelledSessions").objects())
                        .sortedBy{it.getString("date")+it.getString("start")}
                    if(sessions.isEmpty())item{Text("Нет назначенных тренировок.")}
                    items(sessions){s->
                        Column(verticalArrangement=Arrangement.spacedBy(3.dp)){
                            Text(TrenCalendarText.day(LocalDate.parse(s.getString("date")))+" · "+s.getString("start")+"–"+s.getString("end"),fontWeight=FontWeight.Medium)
                            val kind=when(s.getString("trainingType")){"window"->"Личная тренировка тренера";"personal"->"Персональная";else->"Обычная"}
                            Text(kind+(if(s.optBoolean("cancelled"))" · Отменено" else ""),fontSize=TrenDesignTokens.typeCaption.sp)
                            val names=s.optJSONArray(if(trainer)"members" else "partners")
                            if(names!=null&&names.length()>0)Text((if(trainer)"" else "Вместе с: ")+(0 until names.length()).joinToString(", "){names.getString(it)},fontSize=TrenDesignTokens.typeCaption.sp)
                            s.optJSONObject("previous")?.let{p->Text("Перенесено: "+TrenCalendarText.date(p.optString("date"))+" · "+p.optString("start"),fontSize=TrenDesignTokens.typeCaption.sp)}
                            if(!current.isNull("affectedSessionId")&&s.getString("id")==current.optString("affectedSessionId"))Text("Изменённая тренировка",color=color.primary,fontSize=TrenDesignTokens.typeCaption.sp)
                        }
                    }
                }else page?.let{p->
                    val events=p.getJSONArray("items").objects()
                    if(events.isEmpty())item{Text("За неделю изменений нет.")}
                    items(events){event->
                        Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                            Text(eventTitle(event),fontWeight=FontWeight.Medium)
                            val revision=event.getInt("revision")
                            Text(eventTime(event),fontSize=TrenDesignTokens.typeCaption.sp,color=color.onSurfaceVariant)
                            ShellButton("Посмотреть расписание",{load(revision=revision)},enabled=!busy)
                        }
                    }
                    if(!p.isNull("next"))item{ShellButton("Более ранние события",{load(p.getInt("next"))},enabled=!busy)}
                    if(before!=null)item{ShellButton("К последним событиям",{load()},enabled=!busy)}
                }
            }
        }
        if(current!=null)ShellButton("К истории",{detail=null},enabled=!busy)
        ShellButton("Готово",onClose,primary=true)
    }
}
