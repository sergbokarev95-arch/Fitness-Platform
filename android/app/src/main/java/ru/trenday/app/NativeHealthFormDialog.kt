package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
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

private val healthFields=linkedMapOf(
    "contraindications" to "Противопоказания","operations" to "Операции","births" to "Роды (КС/ЕР)",
    "chronic" to "Хронические заболевания","supplements" to "БАДы (что, сколько, кем назначены)",
    "medications" to "Лекарства (что, сколько, кем назначены)")
private const val consentText="Добровольно разрешаю хранение указанных сведений и доступ моему тренеру в этой группе для учёта ограничений тренировок. Могу отозвать согласие в любое время."

@Composable
internal fun NativeHealthFormDialog(token:String,groupId:String,clientId:String?,onDismiss:()->Unit,onAuthFailure:()->Unit){
    val trainer=clientId!=null
    val scope=rememberCoroutineScope()
    var data by remember{mutableStateOf<JSONObject?>(null)}
    var busy by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf("")}
    var confirmation by remember{mutableStateOf<JSONObject?>(null)}
    fun failure(e:Exception){
        error=when((e as? NativeFailure)?.status){401,404->"Анкета недоступна.";409->"Анкета изменилась. Открой её заново.";400->"Проверь поля и согласие.";else->"Сервер не подтвердил операцию. Открой анкету заново."}
        data=null
        if((e as? NativeFailure)?.status==401)onAuthFailure()
    }
    LaunchedEffect(token,groupId,clientId){
        try{data=withContext(Dispatchers.IO){NativeApi.healthForm(token,groupId,clientId)}}
        catch(e:CancellationException){throw e}
        catch(e:Exception){failure(e)}
        finally{busy=false}
    }
    fun send(body:JSONObject){
        if(busy)return
        busy=true;error=""
        scope.launch{
            try{data=withContext(Dispatchers.IO){NativeApi.saveHealthForm(token,groupId,body)}}
            catch(e:CancellationException){throw e}
            catch(e:Exception){failure(e)}
            finally{busy=false}
        }
    }
    var dirty by remember{mutableStateOf(false)}
    var discard by remember{mutableStateOf(false)}
    LaunchedEffect(data){dirty=false}
    fun close(){if(!busy||data==null){if(dirty)discard=true else onDismiss()}}
    Dialog(onDismissRequest={close()},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false,dismissOnBackPress=!busy||data==null,dismissOnClickOutside=false,securePolicy=androidx.compose.ui.window.SecureFlagPolicy.SecureOn)){
        ClientSheet(!busy||data==null,{close()},nested=true,guarded=dirty){navigate->
            Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(horizontal=TrenDesignTokens.formEdge.dp),verticalArrangement=Arrangement.spacedBy(TrenDesignTokens.formGap.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){TrenIconButton(R.drawable.ic_chevron_left,"Назад",navigate,!busy||data==null);Spacer(Modifier.width(8.dp));Text("Медицинская анкета",fontSize=TrenDesignTokens.typeHeading.sp,fontWeight=FontWeight.Medium,textAlign=androidx.compose.ui.text.style.TextAlign.Center,modifier=Modifier.weight(1f));Spacer(Modifier.width((TrenDesignTokens.iconHit+8).dp))}
                ClientLoading(busy)
                if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
                data?.let{d->
                    val active=d.optBoolean("consent")
                    val revision=d.optInt("revision")
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(TrenDesignTokens.formGap.dp)){
                        Text("Все поля необязательны. Не вводи реальные личные или медицинские сведения.",fontSize=TrenDesignTokens.typeCaption.sp)
                        if(trainer&&!active)Text("Клиент ещё не предоставил согласие или отозвал его.")
                        else if(!trainer&&active){
                            healthFields.forEach{(key,title)->Text(title,fontWeight=FontWeight.Medium);Text(d.optJSONObject("fields")?.optString(key).orEmpty().ifEmpty{"Не указано"})}
                            Text("Анкета заполнена. Изменения вносит тренер.",fontSize=TrenDesignTokens.typeCaption.sp)
                            ShellButton("Отозвать согласие",{confirmation=JSONObject().put("action","revoke").put("revision",revision)},enabled=!busy,danger=true)
                        }else{
                            val fields=remember(revision){mutableStateMapOf<String,String>().apply{healthFields.keys.forEach{put(it,d.optJSONObject("fields")?.optString(it).orEmpty())}}}
                            var consent by remember(revision){mutableStateOf(false)}
                            healthFields.forEach{(key,title)->TrenFormField(fields[key].orEmpty(),{if(it.length<=200){fields[key]=it;dirty=true}},label={Text(title+" (необязательно)")},keyboardOptions=androidx.compose.foundation.text.KeyboardOptions(
                                capitalization=androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
                                minLines=1,maxLines=4,enabled=!busy,modifier=Modifier.fillMaxWidth())}
                            if(!trainer)Row(verticalAlignment=Alignment.CenterVertically){Checkbox(consent,{consent=it;dirty=true},enabled=!busy);Text(consentText,fontSize=TrenDesignTokens.typeCaption.sp)}
                            ShellButton(if(trainer)"Сохранить изменения" else "Сохранить анкету и согласие",{
                                val body=JSONObject().put("action",if(trainer)"update" else "submit").put("revision",revision).put("fields",JSONObject(fields.mapValues{it.value.trim()}))
                                if(trainer){body.put("clientId",clientId);send(body)}
                                else{body.put("consentVersion",d.optInt("consentVersion")).put("acceptConsent",true);confirmation=body}
                            },enabled=!busy&&(trainer||consent),primary=true)
                        }
                    }
                }
            }
        }
    }
    if(discard)DiaryDialog(onDismissRequest={discard=false},title={Text("Выйти без сохранения?")},
        text={Text("Введённые данные не сохранятся.")},
        confirmButton={ShellButton("Выйти без сохранения",onDismiss,danger=true)},
        dismissButton={ShellButton("Продолжить заполнение",{discard=false})})
    confirmation?.let{body->
        val revoke=body.optString("action")=="revoke"
        DiaryDialog(onDismissRequest={confirmation=null},properties=DialogProperties(securePolicy=androidx.compose.ui.window.SecureFlagPolicy.SecureOn),title={Text(if(revoke)"Отозвать согласие?" else "Сохранить анкету?")},
            text={Text(if(revoke)"Текущие медицинские сведения будут удалены из анкеты." else "После первого заполнения изменения вносит тренер.")},
            confirmButton={ShellButton(if(revoke)"Отозвать согласие" else "Сохранить анкету",{confirmation=null;send(body)},primary=!revoke,danger=revoke)},
            dismissButton={ShellButton("Отмена",{confirmation=null})})
    }
}
