package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
    "published"->"Расписание опубликовано"
    "withdrawn"->"Публикация снята"
    "move"->"Тренировка перенесена"
    "cancel"->"Тренировка отменена"
    "addPersonal"->"Назначена персональная тренировка"
    "replaceMember"->"Состав тренировки изменён"
    else->"Изменение расписания"
}

private fun eventTime(event:JSONObject)=runCatching{
    val timezone=event.getString("timezone")
    OffsetDateTime.parse(event.getString("at")).atZoneSameInstant(ZoneId.of(timezone))
        .format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))+" · "+timezone
}.getOrDefault(event.optString("at"))

@Composable
internal fun NativePublicationHistoryButton(token:String,groupId:String,week:LocalDate,trainer:Boolean,
    foreground:Boolean,offline:Boolean,onAuthFailure:()->Unit){
    // Local to this week and session; dispose and cancel reads on group/week/foreground change.
    key(token,groupId,week,trainer,foreground,offline){
        var opened by remember{mutableStateOf(false)}
        TrenTextButton(onClick={opened=true},enabled=foreground&&!offline,modifier=Modifier.fillMaxWidth()){
            Text(if(trainer)"Изменения за неделю" else "История расписания")
        }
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
    TrenPopupDialog(onDismissRequest=onClose,shape=RoundedCornerShape(TrenDesignTokens.dialogRadius.dp),
        containerColor=color.surface,title={Text(if(trainer)"Изменения за неделю" else "История расписания")},
        text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(TrenCalendarText.week(week),fontSize=13.sp,color=color.onSurfaceVariant)
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let{Text(it,color=color.error,fontSize=13.sp);ShellButton("Повторить",{load()},enabled=!busy)}
                if(current!=null){
                    val event=current.getJSONObject("event")
                    Text(eventTitle(event),fontWeight=FontWeight.Bold)
                    Text(eventTime(event),fontSize=12.sp,color=color.onSurfaceVariant)
                    Text(if(event.optString("operation")=="withdrawn")"Расписание перед снятием публикации. Не является действующим." else "Исторический снимок, только просмотр.",fontSize=12.sp)
                    val sessions=(current.getJSONArray("sessions").objects()+current.getJSONArray("cancelledSessions").objects())
                        .sortedBy{it.getString("date")+it.getString("start")}
                    if(sessions.isEmpty())Text("Нет назначенных тренировок.")
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max=340.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        items(sessions){s->
                            Column(verticalArrangement=Arrangement.spacedBy(3.dp)){
                                Text(TrenCalendarText.day(LocalDate.parse(s.getString("date")))+" · "+s.getString("start")+"–"+s.getString("end"),fontWeight=FontWeight.SemiBold)
                                val kind=when(s.getString("trainingType")){"window"->"Личная тренировка тренера";"personal"->"Персональная";else->"Обычная"}
                                Text(kind+(if(s.optBoolean("cancelled"))" · Отменено" else ""),fontSize=13.sp)
                                val names=s.optJSONArray(if(trainer)"members" else "partners")
                                if(names!=null&&names.length()>0)Text((if(trainer)"" else "Вместе с: ")+(0 until names.length()).joinToString(", "){names.getString(it)},fontSize=13.sp)
                                s.optJSONObject("previous")?.let{p->Text("Перенесено: "+p.optString("date")+" · "+p.optString("start"),fontSize=12.sp)}
                                if(!current.isNull("affectedSessionId")&&s.getString("id")==current.optString("affectedSessionId"))Text("Изменено в этой версии",color=color.primary,fontSize=12.sp)
                            }
                            HorizontalDivider()
                        }
                    }
                }else page?.let{p->
                    val events=p.getJSONArray("items").objects()
                    if(events.isEmpty())Text("Нет событий истории за эту неделю.")
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max=400.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        items(events){event->
                            Column(verticalArrangement=Arrangement.spacedBy(3.dp)){
                                Text(eventTitle(event),fontWeight=FontWeight.SemiBold)
                                Text(eventTime(event),fontSize=12.sp,color=color.onSurfaceVariant)
                                if(trainer)Text("Версия "+event.getInt("revision"),fontSize=12.sp)
                                ShellButton("Посмотреть расписание",{load(revision=event.getInt("revision"))},enabled=!busy)
                            }
                            HorizontalDivider()
                        }
                        if(!p.isNull("next"))item{ShellButton("Более ранние события",{load(p.getInt("next"))},enabled=!busy)}
                        if(before!=null)item{ShellButton("К последним событиям",{load()},enabled=!busy)}
                    }
                }
            }
        },
        confirmButton={TrenTextButton(onClick=onClose){Text("Готово")}},
        dismissButton={if(current!=null)TrenTextButton(onClick={detail=null},enabled=!busy){Text("К истории")}})
}
