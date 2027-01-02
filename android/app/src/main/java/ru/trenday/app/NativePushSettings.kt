package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun NativePushSettings(token:String,dark:Boolean,foreground:Boolean,offline:Boolean,onReload:()->Unit){
    val scheme=MaterialTheme.colorScheme
    val scope=rememberCoroutineScope()
    var chat by remember(token){mutableStateOf(false)}
    var schedule by remember(token){mutableStateOf(false)}
    var savedChat by remember(token){mutableStateOf(false)}
    var savedSchedule by remember(token){mutableStateOf(false)}
    var loaded by remember(token){mutableStateOf(false)}
    var busy by remember(token){mutableStateOf(false)}
    var note by remember(token){mutableStateOf("")}
    var retry by remember(token){mutableIntStateOf(0)}
    val connected by rememberUpdatedState(foreground&&!offline)
    val reload by rememberUpdatedState(onReload)
    LaunchedEffect(token,foreground,offline,retry){
        if(!foreground||offline){loaded=false;return@LaunchedEffect}
        loaded=false;busy=true;note=""
        try{
            val p=withContext(Dispatchers.IO){NativeApi.notificationPreferences(token)}
            chat=p.getBoolean("chat");schedule=p.getBoolean("schedule");savedChat=chat;savedSchedule=schedule;loaded=true
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            note="Не удалось загрузить настройки."
            if((e as? NativeFailure)?.status==401)reload()
        }finally{busy=false}
    }
    val editable=loaded&&!busy&&foreground&&!offline
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
    Panel{
    Text("Уведомления",fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp)
    Text("Настройки действуют на всех устройствах.",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
    dev.appleuikit.glass.GlassDivider(LocalTrenGlassTheme.current)
    Row(Modifier.fillMaxWidth().heightIn(min=36.dp),verticalAlignment=Alignment.CenterVertically){
        Text("Чат",modifier=Modifier.weight(1f),fontSize=TrenDesignTokens.typeBody.sp)
        TrenSwitch(chat,dark,{chat=it},enabled=editable,label="Чат")
    }
    dev.appleuikit.glass.GlassDivider(LocalTrenGlassTheme.current)
    Row(Modifier.fillMaxWidth().heightIn(min=36.dp),verticalAlignment=Alignment.CenterVertically){
        Text("Расписание и заявки",modifier=Modifier.weight(1f),fontSize=TrenDesignTokens.typeBody.sp)
        TrenSwitch(schedule,dark,{schedule=it},enabled=editable,label="Расписание и заявки")
    }
    }
    TrenActionGroup{
    ShellButton("Сохранить",{
        val chatValue=chat;val scheduleValue=schedule;busy=true;note=""
        scope.launch{
            try{
                val p=withContext(Dispatchers.IO){NativeApi.saveNotificationPreferences(token,chatValue,scheduleValue)}
                if(connected){chat=p.getBoolean("chat");schedule=p.getBoolean("schedule");savedChat=chat;savedSchedule=schedule;note="Настройки сохранены."}
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                note="Не удалось сохранить настройки."
                if((e as? NativeFailure)?.status==401)reload()
            }finally{busy=false}
        }
    },enabled=editable&&(chat!=savedChat||schedule!=savedSchedule),primary=true)
    if(!loaded&&!busy&&!offline)ShellButton("Повторить",{retry++},enabled=foreground)
    if(note.isNotBlank())Text(note,fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
    }
    NativeSystemNotificationSettings(foreground)
    NativeFcmSettings(token,foreground,offline,onReload)
    }
}
