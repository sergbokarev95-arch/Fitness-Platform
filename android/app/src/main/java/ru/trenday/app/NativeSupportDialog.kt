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
    var categoryOpen by remember{mutableStateOf(false)}
    var diagnostics by remember{mutableStateOf(false)}
    var issue by remember{mutableStateOf("unknown")}
    var issueOpen by remember{mutableStateOf(false)}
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
    Dialog(onDismissRequest={if(!busy)onDismiss()},properties=DialogProperties(usePlatformDefaultWidth=false,dismissOnBackPress=!busy,dismissOnClickOutside=false)){
        TrenPopupWindowEffects(blur=false)
        Surface(color=MaterialTheme.colorScheme.background,modifier=Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text("Техническая поддержка",fontSize=20.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f));TrenTextButton(onClick=onDismiss,enabled=!busy){Text("Готово")}}
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    val current=detail
                    if(creating||current!=null){
                        ShellButton("К обращениям",{refresh(null)},enabled=!busy)
                        val t=current?.getJSONObject("ticket")
                        if(t!=null){
                            Text(supportCategories[t.getString("category")].orEmpty()+" · "+supportStatuses[t.getString("status")].orEmpty(),fontWeight=FontWeight.Bold)
                            ShellButton("Обновить",{refresh(t.getString("id"))},enabled=!busy)
                            current.optJSONObject("diagnostics")?.let{d->Text("Диагностика: "+d.optString("platform")+" · "+d.optString("version")+" · "+supportIssues[d.optString("issue")],fontSize=13.sp)}
                            if(current.optBoolean("hasOlder"))Text("Последние 200 событий.",fontSize=13.sp)
                            current.getJSONArray("events").objects().forEach{e->
                                Text(if(e.getString("actor")=="trainer")"Ты" else "Поддержка",fontWeight=FontWeight.SemiBold)
                                Text(if(e.getString("kind")=="status")supportStatuses[e.getString("status")].orEmpty() else e.getString("body"))
                                Text(e.getString("createdAt").take(16).replace('T',' '),fontSize=12.sp)
                                HorizontalDivider()
                            }
                        }
                        if(t?.optString("status")!="closed"){
                            if(creating)Box{
                                ShellButton(supportCategories[category].orEmpty(),{categoryOpen=true},enabled=!busy)
                                DropdownMenu(expanded=categoryOpen,onDismissRequest={categoryOpen=false}){supportCategories.forEach{(key,title)->DropdownMenuItem(text={Text(title)},onClick={category=key;categoryOpen=false})}}
                            }
                            if(creating){
                                Row(verticalAlignment=Alignment.CenterVertically){Checkbox(diagnostics,{diagnostics=it},enabled=!busy);Text("Приложить диагностику",fontSize=13.sp)}
                                Text("Только Android, версия "+BuildConfig.VERSION_NAME+" и выбранный тип проблемы.",fontSize=13.sp)
                                if(diagnostics)Box{
                                    ShellButton(supportIssues[issue].orEmpty(),{issueOpen=true},enabled=!busy)
                                    DropdownMenu(expanded=issueOpen,onDismissRequest={issueOpen=false}){supportIssues.forEach{(key,title)->DropdownMenuItem(text={Text(title)},onClick={issue=key;issueOpen=false})}}
                                }
                            }
                            OutlinedTextField(message,{if(it.length<=1000)message=it},label={Text("Техническая проблема")},enabled=!busy,modifier=Modifier.fillMaxWidth(),minLines=3)
                            Text("Не отправляй имена, контакты, медицинские данные клиентов, пароли или токены.",fontSize=13.sp)
                            Row(verticalAlignment=Alignment.CenterVertically){Checkbox(confirmed,{confirmed=it},enabled=!busy);Text("Подтверждаю отсутствие чужих личных данных",fontSize=13.sp)}
                            ShellButton("Отправить",{send()},enabled=!busy&&confirmed&&message.isNotBlank(),primary=true)
                        }
                    }else{
                        ShellButton("Новое обращение",{creating=true;reset()},enabled=!busy,primary=true)
                        ShellButton("Обновить",{refresh(null)},enabled=!busy)
                        val tickets=data?.optJSONArray("tickets")?.objects().orEmpty()
                        if(tickets.isEmpty()&&!busy)Text("Обращений пока нет.")
                        tickets.forEach{t->ShellButton(supportCategories[t.getString("category")].orEmpty()+" · "+supportStatuses[t.getString("status")].orEmpty()+" · "+t.getString("createdAt").take(10)+(if(t.optInt("unread")>0)" · Новых: "+t.optInt("unread") else ""),{refresh(t.getString("id"))},enabled=!busy)}
                        if(data?.optBoolean("hasOlder")==true)Text("Последние 100 обращений.",fontSize=13.sp)
                    }
                }
            }
        }
    }
}
