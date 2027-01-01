package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Composable
internal fun NativeAnnouncementsDialog(token:String,onDismiss:()->Unit,onAuthFailure:()->Unit){
    val scope=rememberCoroutineScope()
    var data by remember(token){mutableStateOf<JSONObject?>(null)}
    var version by remember(token){mutableStateOf<String?>(null)}
    var busy by remember(token){mutableStateOf(true)}
    var error by remember(token){mutableStateOf<String?>(null)}
    suspend fun load(){
        try{
            data=withContext(Dispatchers.IO){NativeApi.announcements(token)}
            version=try{withContext(Dispatchers.IO){NativeApi.deployedVersion()}}catch(e:CancellationException){throw e}catch(_:Exception){null}
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            data=null
            error=(e as? NativeFailure)?.detail?.takeIf{it.isNotBlank()}?:"Не удалось загрузить объявления."
            if((e as? NativeFailure)?.status==401)onAuthFailure()
        }finally{busy=false}
    }
    LaunchedEffect(token){load()}
    TrenFullScreen("Системные объявления",busy,onDismiss){
        val rows=data?.optJSONArray("announcements")?.objects().orEmpty()
        if(data!=null&&rows.isEmpty()&&!busy&&error==null){
            Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
                Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text(if(version==BuildConfig.VERSION_NAME)"Установлена актуальная версия" else "Установленная версия",textAlign=TextAlign.Center,fontSize=TrenDesignTokens.typeHeading.sp)
                    Text("TrenDay "+BuildConfig.VERSION_NAME,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    if(version!=null&&version!=BuildConfig.VERSION_NAME)Text("Версия сервера: "+version,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Новых объявлений нет",color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=TrenDesignTokens.typeCaption.sp)
                }
            }
        }else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom=14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
            if(busy)Text("Загрузка…",color=MaterialTheme.colorScheme.onSurfaceVariant)
            error?.let{
                Text(it,color=MaterialTheme.colorScheme.error)
                ShellButton("Повторить загрузку",{busy=true;error=null;scope.launch{load()}},enabled=!busy)
            }
            rows.forEach{a->
                SettingsPanel{
                    Text(a.getString("title"),fontWeight=FontWeight.Medium)
                    Text(a.getString("body"))
                    Text(TrenCalendarText.date(a.getString("createdAt").take(10)),fontSize=TrenDesignTokens.typeCaption.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
