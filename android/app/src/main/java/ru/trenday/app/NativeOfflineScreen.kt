package ru.trenday.app
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun offlineTime(at:Long)=Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))
private fun offlineNames(items:org.json.JSONArray?)=items?.objects().orEmpty().joinToString(", "){it.optString("name")}
@Composable
internal fun NativeOfflineScreen(snapshot:JSONObject,dark:Boolean,busy:Boolean,onTheme:()->Unit,onRetry:()->Unit,onLogout:()->Unit,message:String?){
    val entries=snapshot.getJSONObject("entries")
    val groups=snapshot.getJSONArray("groups").objects().filter{entries.has(it.getString("id"))}
    var groupId by remember(snapshot.optString("uid")){mutableStateOf(snapshot.optString("lastGroup"))}
    val group=groups.firstOrNull{it.optString("id")==groupId}?:groups.firstOrNull()
    val groupData=group?.let{entries.optJSONObject(it.getString("id"))}
    var kind by remember{mutableStateOf("calendar")}
    val actual=if(groupData?.has(kind)==true)kind else if(groupData?.has("calendar")==true)"calendar" else "requests"
    val cached=groupData?.optJSONObject(actual)
    val data=cached?.optJSONObject("data")
    var confirm by remember{mutableStateOf(false)}
    val scheme=MaterialTheme.colorScheme
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Удалить локальную сессию?")},
        text={Text("Сохранённые данные исчезнут. Серверный выход без сети подтвердить нельзя.")},
        confirmButton={TextButton(onClick={confirm=false;onLogout()}){Text("Выйти",color=scheme.error)}},
        dismissButton={TextButton(onClick={confirm=false}){Text("Отмена")}})
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
        contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
        item{
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Text("TrenDay",fontWeight=FontWeight.Bold,fontSize=24.sp);TextButton(onClick=onTheme){Text(if(dark)"День" else "Ночь")}
            }
            Surface(color=scheme.surfaceVariant,shape=RoundedCornerShape(14.dp)){
                Column(Modifier.fillMaxWidth().padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    Text("Нет подключения к серверу",fontWeight=FontWeight.Bold)
                    Text("Только чтение · данные могут устареть",fontSize=13.sp)
                    Text("Проверка сессии: "+offlineTime(snapshot.getLong("verifiedAt")),fontSize=12.sp)
                }
            }
            Text(snapshot.optString("name"),fontWeight=FontWeight.SemiBold)
            ShellButton(if(busy)"Проверяем связь…" else "Обновить",{onRetry()},enabled=!busy,primary=true)
            if(groups.isEmpty())Text("Расписание ещё не сохранено на устройстве. Открой календарь при подключении к интернету.")
            if(groups.size>1)for(g in groups)ShellButton((if(g==group)"✓ " else "")+g.getString("name"),{groupId=g.getString("id")},enabled=!busy)
            if(group!=null){
                Text(group.optString("name"),fontWeight=FontWeight.Bold,fontSize=18.sp)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    TextButton(onClick={kind="calendar"},enabled=groupData?.has("calendar")==true){Text("Календарь"+if(actual=="calendar")" ✓" else "")}
                    TextButton(onClick={kind="requests"},enabled=groupData?.has("requests")==true){Text("Заявки"+if(actual=="requests")" ✓" else "")}
                }
            }
            if(data!=null&&cached!=null){
                Text("Неделя "+data.optString("week")+" · "+data.optString("timezone"),fontWeight=FontWeight.SemiBold)
                Text("Сохранено: "+offlineTime(cached.getLong("at")),fontSize=12.sp,color=scheme.onSurfaceVariant)
            }
        }
        if(data!=null){
            if(actual=="calendar"){
                for(day in data.optJSONArray("days")?.objects().orEmpty())item{
                    Text(day.getString("date"),fontWeight=FontWeight.Bold)
                    val sessions=day.optJSONArray("sessions")?.objects().orEmpty()
                    val slots=day.optJSONArray("slots")?.objects().orEmpty()
                    if(sessions.isEmpty()&&slots.isEmpty())Text("Нет сохранённых тренировок",color=scheme.onSurfaceVariant)
                    for(s in sessions)Text(s.optString("start")+"–"+s.optString("end")+" · "+offlineNames(s.optJSONArray("members")))
                    for(s in slots)Text(s.optString("start")+"–"+s.optString("end")+" · "+offlineNames(s.optJSONArray("requests")).ifEmpty{"—"})
                    if(slots.isNotEmpty())Text("Варианты заявок, не утверждённые тренировки",fontSize=12.sp,color=scheme.onSurfaceVariant)
                }
            }else{
                item{Text(when(data.optString("state")){"open"->"Сбор открыт (на момент сохранения)";"closed"->"Сбор завершён";else->"Сбор не открыт"})}
                val clients=data.optJSONArray("clients")?.objects()?:listOf(data)
                for(c in clients)item{
                    Text(c.optString("name","Моя заявка"),fontWeight=FontWeight.Bold)
                    val response=c.optJSONObject("response")
                    if(response==null)Text("Не ответил")
                    else if(response.optBoolean("noTraining"))Text("Не тренируется")
                    else{
                        val selections=response.optJSONObject("selections")?:JSONObject()
                        for(d in selections.keys().asSequence().sorted()){
                            val times=selections.getJSONArray(d)
                            Text(d+": "+(0 until times.length()).joinToString(", "){times.getString(it)})
                        }
                    }
                }
                data.optJSONObject("draft")?.let{draft->
                    item{Text("Черновик · не опубликован",fontWeight=FontWeight.Bold);Text("Распределено "+draft.optInt("assigned")+" из "+draft.optInt("requested"))}
                    for(s in draft.optJSONArray("sessions")?.objects().orEmpty())item{
                        Text(s.optString("date")+" "+s.optString("start")+"–"+s.optString("end")+" · "+(if(s.optString("trainingType")=="window")"Личная тренировка тренера" else offlineNames(s.optJSONArray("members"))))
                    }
                }
            }
        }
        item{if(message!=null)Text(message,fontSize=12.sp,color=scheme.onSurfaceVariant);ShellButton("Выйти из аккаунта",{confirm=true},enabled=!busy,danger=true)}
    }
}
