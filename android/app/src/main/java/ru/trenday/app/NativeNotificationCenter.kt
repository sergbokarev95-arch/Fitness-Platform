package ru.trenday.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal object NotificationText {
    fun display(n:JSONObject):Pair<String,String>{
        val week=TrenCalendarText.date(n.optString("week"))
        val data=n.optJSONObject("data")?:JSONObject()
        fun slot(d:String,t:String)=TrenCalendarText.date(data.optString(d))+" "+data.optString(t)
        val zone=data.optString("timezone")
        return when(n.optString("kind")){
            "chat_message"->"Новое сообщение" to "Открой чат группы."
            "requests_reminder"->"Напоминание о заявке" to "Неделя с $week. Выбери удобное время или отметь, что не тренируешься."
            "requests_open"->"Открыт сбор заявок" to "Неделя с $week. Можно выбрать удобное время."
            "requests_closed"->"Сбор заявок завершён" to "Неделя с $week"
            "schedule_published"->"Расписание утверждено" to "Неделя с $week. Проверь свои тренировки в календаре."
            "schedule_withdrawn"->"Неделя возвращена в черновик" to "Неделя с $week. Расписание будет уточнено."
            "session_moved"->"Тренировка перенесена" to (slot("previousDate","previousStart")+" → "+slot("date","start")+" · "+zone)
            "session_reminder"->"Скоро тренировка" to (slot("date","start")+" · "+zone)
            "session_cancelled"->"Тренировка отменена" to (slot("date","start")+" · "+zone)
            "session_removed"->"Ты снят с тренировки" to (slot("date","start")+" · "+zone)
            "session_added"->"Тебе назначена тренировка" to (slot("date","start")+" · "+zone)
            "session_members_changed"->"Состав тренировки изменён" to (slot("date","start")+" · "+zone)
            else->"Обновление" to "Проверь календарь."
        }
    }
}

/** Live inbox across active memberships. No persistence of notification text or badges. */
@Composable
internal fun NativeNotificationCenter(token:String,foreground:Boolean,offline:Boolean,onAuthFailure:()->Unit,
    chatRefresh:Int=0,hitSize:androidx.compose.ui.unit.Dp=44.dp,onChatUnread:(Map<String,Int>)->Unit={}){
    val scheme=MaterialTheme.colorScheme
    val scope=rememberCoroutineScope()
    var open by remember(token){mutableStateOf(false)}
    var count by remember(token){mutableIntStateOf(0)}
    var page by remember(token){mutableStateOf<JSONObject?>(null)}
    var before by remember(token){mutableLongStateOf(0)}
    var refresh by remember(token){mutableIntStateOf(0)}
    var loading by remember(token){mutableStateOf(false)}
    var marking by remember(token){mutableStateOf(false)}
    var error by remember(token){mutableStateOf<String?>(null)}
    val connected by rememberUpdatedState(foreground&&!offline)
    val reload by rememberUpdatedState(onAuthFailure)
    val updateChatUnread by rememberUpdatedState(onChatUnread)
    fun close(){open=false;page=null;before=0L;error=null}
    fun failure(e:Exception){
        val status=(e as? NativeFailure)?.status
        if(status==401||status==403||status==null||status>=500){
            close();count=0;updateChatUnread(emptyMap());reload()
        }else{
            page=null;error="Не удалось обновить уведомления."
        }
    }
    LaunchedEffect(token,foreground,offline,open,before,refresh,chatRefresh){
        if(!foreground||offline){close();count=0;updateChatUnread(emptyMap());return@LaunchedEffect}
        while(true){
            if(!marking){
                loading=true
                try{
                    val data=withContext(Dispatchers.IO){NativeApi.notifications(token,before,summary=!open)}
                    if(connected){
                        count=data.optInt("unread").coerceAtLeast(0)
                        updateChatUnread(ChatUnreadCounts.parse(data))
                        if(open)page=data
                        error=null
                    }
                }catch(e:CancellationException){throw e}
                catch(e:Exception){failure(e)}
                finally{loading=false}
            }
            delay(15000)
        }
    }
    Box(contentAlignment=Alignment.Center,modifier=Modifier.size(hitSize)){
        TrenGlassIconButton(onClick={if(!offline){page=null;before=0L;open=true}},enabled=!offline,
            modifier=Modifier.fillMaxSize().semantics{contentDescription=if(count>0)"Уведомления: $count непрочитанных" else "Уведомления"}){
            TrenDockGlyph("bell",if(offline)scheme.onSurfaceVariant.copy(alpha=.45f) else scheme.onSurface,Modifier.size(24.dp))
        }
        if(count>0&&foreground&&!offline){
            TrenUnreadBadge(count,Modifier.align(Alignment.TopEnd),"$count непрочитанных уведомлений")
        }
    }
    if(!open||!foreground||offline)return
    var clearThrough by remember{mutableStateOf<Long?>(null)}
    fun update(id:Long,clear:Boolean){
        marking=true
        scope.launch{
            try{
                val result=withContext(Dispatchers.IO){NativeApi.readNotifications(token,id,clear)}
                if(connected){count=result.optInt("unread");if(clear)page=null;refresh++}
            }catch(e:CancellationException){throw e}
            catch(e:Exception){failure(e)}
            finally{marking=false}
        }
    }
    val rows=page?.optJSONArray("notifications")?.objects().orEmpty()
    val scroll=rememberScrollState()
    LaunchedEffect(before){scroll.scrollTo(0)}
    DiaryDialog(onDismissRequest={close()},
        title={Text("Уведомления",fontWeight=FontWeight.Medium)},
        text={
            Column(verticalArrangement=Arrangement.spacedBy(9.dp)){
                if(count>0)Text("Непрочитанных: $count",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                if(page?.optBoolean("hasOlder")==true&&rows.isNotEmpty())
                    ShellButton("Ранее",{before=rows.last().getLong("id")},enabled=!loading&&!marking)
                Column(Modifier.fillMaxWidth().heightIn(max=360.dp).verticalScroll(scroll),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    if(page==null)Text(if(loading)"Загрузка…" else error?:"Уведомления недоступны.",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                    else if(rows.isEmpty())Text("Пока нет уведомлений.",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                    DiaryGroup(rows){n->
                        val (title,body)=NotificationText.display(n)
                        val unread=!n.optBoolean("read")
                        Row(Modifier.fillMaxWidth().padding(12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            Box(Modifier.width(8.dp).padding(top=7.dp)){
                                if(unread)Box(Modifier.size(8.dp).background(scheme.primary,RoundedCornerShape(50)))
                            }
                            Column(Modifier.weight(1f).then(if(unread)Modifier.semantics{contentDescription="Непрочитанное уведомление"} else Modifier),verticalArrangement=Arrangement.spacedBy(4.dp)){
                                Text(title,fontSize=TrenDesignTokens.typeBody.sp,fontWeight=FontWeight.Medium)
                                Text(body,fontSize=TrenDesignTokens.typeBody.sp)
                                val time=runCatching{OffsetDateTime.parse(n.getString("createdAt")).atZoneSameInstant(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))}.getOrDefault("")
                                Text(n.optString("groupName")+" · "+time,fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if(count>0&&before==0L&&rows.isNotEmpty()){
                    ShellButton("Отметить прочитанными",enabled=!loading&&!marking,onClick={
                        val id=rows.first().getLong("id")
                        update(id,false)
                    })
                }
                if(before==0L&&rows.isNotEmpty()){
                    ShellButton("Очистить уведомления",{clearThrough=rows.first().getLong("id")},enabled=!loading&&!marking,danger=true)
                }
                error?.let{Text(it,color=scheme.error,fontSize=TrenDesignTokens.typeCaption.sp)}
            }
        },
        confirmButton={ShellButton("Готово",{close()})})
    clearThrough?.let{id->
        DiaryDialog(onDismissRequest={clearThrough=null},title={Text("Очистить уведомления?")},
            text={Text("Вся история уведомлений исчезнет на всех устройствах этого аккаунта. Сообщения чата останутся.")},
            confirmButton={ShellButton("Очистить",{clearThrough=null;update(id,true)},danger=true)},
            dismissButton={ShellButton("Отмена",{clearThrough=null})})
    }
}
