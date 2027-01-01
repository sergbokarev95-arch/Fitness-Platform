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
import java.util.UUID

private val supportCategories=linkedMapOf("login" to "Вход","schedule" to "Расписание","notifications" to "Уведомления","application" to "Приложение","other" to "Другое")
private val supportIssues=linkedMapOf("unknown" to "Не определено","network" to "Связь","server" to "Сервер","authentication" to "Авторизация","notifications" to "Уведомления","display" to "Отображение")
private val supportStatuses=mapOf("new" to "Новое","in_progress" to "В работе","resolved" to "Решено","closed" to "Закрыто")

@Composable
internal fun NativeSupportDialog(token:String,onDismiss:()->Unit,onAuthFailure:()->Unit){
    val scope=rememberCoroutineScope()
    var data by remember{mutableStateOf<JSONObject?>(null)}
    var detail by remember{mutableStateOf<JSONObject?>(null)}
    var creating by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    var category by remember{mutableStateOf("application")}
    var diagnostics by remember{mutableStateOf(false)}
    var issue by remember{mutableStateOf("unknown")}
    var message by remember{mutableStateOf("")}
    var confirmed by remember{mutableStateOf(false)}
    var pending by remember{mutableStateOf<JSONObject?>(null)}
    var pendingKey by remember{mutableStateOf("")}
    fun reset(){message="";confirmed=false;pending=null;pendingKey="";diagnostics=false;issue="unknown"}
    fun failure(e:Exception){error=(e as? NativeFailure)?.detail?.takeIf{it.isNotBlank()}?:"Не удалось выполнить операцию. Обнови данные.";if((e as? NativeFailure)?.status==401)onAuthFailure()}
    suspend fun load(id:String?){
        try{
            if(id==null){data=withContext(Dispatchers.IO){NativeApi.support(token)};detail=null;creating=false}
            else{val next=withContext(Dispatchers.IO){NativeApi.supportDetail(token,id)};detail=next;creating=false;withContext(Dispatchers.IO){NativeApi.supportSeen(token,id,next.getJSONObject("ticket").getInt("revision"))}}
            reset()
        }catch(e:CancellationException){throw e}catch(e:Exception){failure(e)}finally{busy=false}
    }
    LaunchedEffect(token){load(null)}
    fun refresh(id:String?){if(!busy){busy=true;error=null;scope.launch{load(id)}}}
    fun send(){
        if(busy||!confirmed||message.isBlank())return
        val ticket=detail?.getJSONObject("ticket")
        val id=ticket?.getString("id")
        val key=category+"|"+message.trim()+"|"+(ticket?.optInt("revision")?:0)+"|"+diagnostics+"|"+issue
        val body=if(pendingKey==key&&pending!=null)pending!! else if(creating)
            JSONObject().put("id",UUID.randomUUID().toString()).put("category",category).put("body",message.trim()).put("privacyConfirmed",true).apply{if(diagnostics)put("diagnostics",JSONObject().put("platform","android").put("version",BuildConfig.VERSION_NAME).put("issue",issue))}
        else JSONObject().put("operationId",UUID.randomUUID().toString()).put("revision",ticket?.getInt("revision")?:return).put("action","message").put("body",message.trim()).put("status",JSONObject.NULL).put("privacyConfirmed",true)
        pending=body;pendingKey=key;busy=true;error=null
        scope.launch{try{
            detail=withContext(Dispatchers.IO){if(id==null)NativeApi.createSupport(token,body) else NativeApi.replySupport(token,id,body)}
            creating=false;reset()
        }catch(e:CancellationException){throw e}catch(e:Exception){failure(e)}finally{busy=false}}
    }
    val nested=creating||detail!=null
    fun back(){if(!busy){if(nested){detail=null;creating=false;reset();refresh(null)} else onDismiss()}}
    TrenFullScreen(if(creating)"Новое обращение" else if(nested)"Обращение" else "Техническая поддержка",busy,::back,nested){
        if(busy)Text("Загрузка…",color=MaterialTheme.colorScheme.onSurfaceVariant)
        error?.let{
            Text(it,color=MaterialTheme.colorScheme.error)
            if(!nested)ShellButton("Повторить загрузку",{refresh(null)},enabled=!busy)
        }
        val tickets=data?.optJSONArray("tickets")?.objects().orEmpty()
        if(!nested&&tickets.isEmpty()&&!busy&&error==null){
            Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){
                Text("Обращений пока нет",color=MaterialTheme.colorScheme.onSurfaceVariant,textAlign=TextAlign.Center)
            }
        }else Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            val current=detail
            if(creating||current!=null){
                val t=current?.getJSONObject("ticket")
                if(t!=null){
                    Text(supportCategories[t.getString("category")].orEmpty()+" · "+supportStatuses[t.getString("status")].orEmpty(),fontWeight=FontWeight.Medium)
                    current.optJSONObject("diagnostics")?.let{d->Text("Диагностика: "+d.optString("platform")+" · "+d.optString("version")+" · "+supportIssues[d.optString("issue")],fontSize=TrenDesignTokens.typeCaption.sp)}
                    if(current.optBoolean("hasOlder"))Text("Последние 200 событий.",fontSize=TrenDesignTokens.typeCaption.sp)
                    current.getJSONArray("events").objects().forEach{e->
                        Text(if(e.getString("actor")=="trainer")"Ты" else "Поддержка",fontWeight=FontWeight.Medium)
                        Text(if(e.getString("kind")=="status")supportStatuses[e.getString("status")].orEmpty() else e.getString("body"))
                        Text(TrenCalendarText.date(e.getString("createdAt").take(10))+" · "+e.getString("createdAt").drop(11).take(5),fontSize=TrenDesignTokens.typeCaption.sp)
                        HorizontalDivider()
                    }
                }
                if(t?.optString("status")!="closed"){
                    if(creating)CardChoice("Категория",supportCategories,category,!busy){category=it}
                    if(creating){
                        SupportToggle("Приложить диагностику",diagnostics,!busy){diagnostics=it}
                        Text("Только Android, версия "+BuildConfig.VERSION_NAME+" и выбранный тип проблемы.",fontSize=TrenDesignTokens.typeCaption.sp)
                        if(diagnostics)CardChoice("Тип проблемы",supportIssues,issue,!busy){issue=it}
                    }
                    TrenFormField(message,{if(it.length<=1000)message=it},placeholder={Text("Опиши техническую проблему")},enabled=!busy,modifier=Modifier.fillMaxWidth(),minLines=3,standalone=true)
                    Text("Не отправляй имена, контакты, медицинские данные клиентов, пароли или токены.",fontSize=TrenDesignTokens.typeCaption.sp)
                    SupportToggle("Подтверждаю отсутствие чужих личных данных",confirmed,!busy){confirmed=it}
                    ShellButton("Отправить",{send()},enabled=!busy&&confirmed&&message.isNotBlank(),primary=true)
                }
            }else{
                tickets.forEach{t->TrenNavigationRow(supportCategories[t.getString("category")].orEmpty()+" · "+supportStatuses[t.getString("status")].orEmpty()+" · "+TrenCalendarText.date(t.getString("createdAt").take(10))+(if(t.optInt("unread")>0)" · Новых: "+t.optInt("unread") else ""),{refresh(t.getString("id"))},enabled=!busy)}
                if(data?.optBoolean("hasOlder")==true)Text("Последние 100 обращений.",fontSize=TrenDesignTokens.typeCaption.sp)
            }
        }
        if(!nested)CompositionLocalProvider(LocalTrenStandaloneAction provides true){
            ShellButton("Новое обращение",{creating=true;reset()},enabled=!busy,primary=false)
        }
    }
}
@Composable
private fun SupportToggle(label:String,checked:Boolean,enabled:Boolean,onChange:(Boolean)->Unit){
    SettingsPanel{
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            Text(label,Modifier.weight(1f),fontSize=TrenDesignTokens.typeBody.sp)
            TrenSwitch(checked,LocalTrenGlassTheme.current.dark,onChange,enabled,label)
        }
    }
}
