package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
internal fun NativeAnnouncementsDialog(token:String,onDismiss:()->Unit,onAuthFailure:()->Unit){
    val scope=rememberCoroutineScope()
    var data by remember(token){mutableStateOf<JSONObject?>(null)}
    var busy by remember(token){mutableStateOf(true)}
    var error by remember(token){mutableStateOf<String?>(null)}
    suspend fun load(){
        try{
            data=withContext(Dispatchers.IO){NativeApi.announcements(token)}
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            data=null
            error=(e as? NativeFailure)?.detail?.takeIf{it.isNotBlank()}?:"Не удалось загрузить объявления."
            if((e as? NativeFailure)?.status==401)onAuthFailure()
        }finally{busy=false}
    }
    LaunchedEffect(token){load()}
    Dialog(onDismissRequest={if(!busy)onDismiss()},properties=DialogProperties(usePlatformDefaultWidth=false,dismissOnBackPress=!busy,dismissOnClickOutside=false)){
        TrenPopupWindowEffects(blur=false)
        Surface(color=MaterialTheme.colorScheme.background,modifier=Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Text("Системные объявления",fontSize=20.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                    TrenTextButton(onClick=onDismiss,enabled=!busy){Text("Готово")}
                }
                ShellButton("Обновить",{if(!busy){busy=true;error=null;data=null;scope.launch{load()}}},enabled=!busy)
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    val rows=data?.optJSONArray("announcements")?.objects().orEmpty()
                    if(data!=null&&rows.isEmpty())Text("Активных объявлений нет.")
                    rows.forEach{a->
                        Text(a.getString("title"),fontWeight=FontWeight.Bold)
                        Text(a.getString("body"))
                        Text(a.getString("createdAt").take(10),fontSize=12.sp)
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}
