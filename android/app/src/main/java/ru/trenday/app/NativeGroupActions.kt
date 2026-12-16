package ru.trenday.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal fun groupOperationError(e:Exception,action:String):String=when((e as? NativeFailure)?.status){
    400->if(action=="join")"Приглашение недействительно, использовано или истекло." else "Проверь введённые данные."
    401->"Сессия истекла."
    403->"Действие недоступно для этого аккаунта."
    404->"Группа или приглашение недоступны."
    409->"Ты уже состоишь в этой группе."
    429->"Достигнут лимит тестового режима."
    else->"Сервер не подтвердил действие. Проверь соединение и актуальный список перед повтором."
}

@Composable
internal fun GroupActionDialog(action:String,busy:Boolean,error:String?,onDismiss:()->Unit,onSave:(String)->Unit){
    var value by remember(action){mutableStateOf("")}
    val create=action=="create"
    val valid=if(create)value.trim().length in 1..80 else NativeApi.validToken(value.trim())
    TrenPopupDialog(onDismissRequest={if(!busy)onDismiss()},shape=RoundedCornerShape(TrenDesignTokens.dialogRadius.dp),
        containerColor=MaterialTheme.colorScheme.surface,
        title={Text(if(create)"Создать группу" else "Вступить в группу")},
        text={
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
                OutlinedTextField(value,{value=it},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth(),
                    shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp),
                    label={Text(if(create)"Название группы" else "Код приглашения")})
                if(!create)Text("Введи одноразовый код от тренера.",fontSize=13.sp)
                error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton={TrenTextButton(enabled=valid&&!busy,onClick={onSave(value.trim())}){Text(if(create)"Создать" else "Вступить")}},
        dismissButton={TrenTextButton(enabled=!busy,onClick=onDismiss){Text("Отмена")}})
}

@Composable
internal fun NativeInvitationDialog(token:String,groupId:String,groupName:String,onDismiss:()->Unit,onAuthFailure:()->Unit){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var active by remember{mutableStateOf<List<JSONObject>>(emptyList())}
    var fresh by remember{mutableStateOf<JSONObject?>(null)}
    var busy by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    var copied by remember{mutableStateOf(false)}
    var revokeId by remember{mutableStateOf<String?>(null)}
    suspend fun refresh(){
        val d=withContext(Dispatchers.IO){NativeApi.group(token,groupId)}
        check(d.getJSONObject("group").getString("role")=="trainer")
        active=d.optJSONArray("invitations")?.objects().orEmpty()
    }
    fun failure(e:Exception){
        error=groupOperationError(e,"invite")
        if((e as? NativeFailure)?.status==401)onAuthFailure()
        if((e as? NativeFailure)?.status in listOf(401,403,404)){fresh=null;active=emptyList()}
    }
    LaunchedEffect(groupId){
        try{refresh()}catch(e:CancellationException){throw e}catch(e:Exception){failure(e)}finally{busy=false}
    }
    fun mutate(action:suspend ()->Unit){
        if(busy)return
        busy=true;error=null;copied=false
        scope.launch{
            try{action();refresh()}catch(e:CancellationException){throw e}catch(e:Exception){failure(e)}finally{busy=false}
        }
    }
    revokeId?.let{id->
        TrenPopupDialog(onDismissRequest={revokeId=null},shape=RoundedCornerShape(TrenDesignTokens.dialogRadius.dp),
            containerColor=MaterialTheme.colorScheme.surface,title={Text("Отозвать приглашение?")},
            text={Text("Клиент больше не сможет вступить по этому коду.")},
            confirmButton={TrenTextButton(onClick={revokeId=null;mutate{
                withContext(Dispatchers.IO){NativeApi.revokeInvitation(token,groupId,id)}
                if(fresh?.optString("id")==id)fresh=null
            }}){Text("Отозвать",color=MaterialTheme.colorScheme.error)}},
            dismissButton={TrenTextButton(onClick={revokeId=null}){Text("Отмена")}})
    }
    TrenPopupDialog(onDismissRequest={if(!busy)onDismiss()},shape=RoundedCornerShape(TrenDesignTokens.dialogRadius.dp),
        containerColor=MaterialTheme.colorScheme.surface,title={Text("Приглашения")},
        text={
            Column(Modifier.fillMaxWidth().heightIn(max=450.dp).verticalScroll(rememberScrollState()),
                verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text(groupName,fontWeight=FontWeight.SemiBold)
                Text("Одноразовый код действует 7 дней. Передай его клиенту.",fontSize=13.sp)
                ShellButton("Создать приглашение",{mutate{
                    val created=withContext(Dispatchers.IO){NativeApi.makeInvitation(token,groupId)}
                    check(NativeApi.validToken(created.getString("token")))
                    fresh=created
                }},enabled=!busy,primary=true)
                fresh?.let{inv->
                    val code=inv.getString("token")
                    val url="https://trenday.ru/api/pwa/account.html#join="+code
                    OutlinedTextField(code,{},readOnly=true,label={Text("Код приглашения")},
                        modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp))
                    ShellButton(if(copied)"Код скопирован" else "Копировать код",{
                        val clipboard=context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("TrenDay",code));copied=true
                    },enabled=!busy)
                    ShellButton("Поделиться ссылкой",{
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply{
                            type="text/plain";putExtra(Intent.EXTRA_TEXT,url)
                        },"Приглашение TrenDay"))
                    },enabled=!busy)
                }
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let{Text(it,color=MaterialTheme.colorScheme.error);ShellButton("Обновить список",{mutate{}},enabled=!busy)}
                Text("Активные приглашения",fontWeight=FontWeight.SemiBold)
                if(!busy&&active.isEmpty())Text("Нет активных приглашений.",fontSize=13.sp)
                active.forEach{inv->
                    HorizontalDivider(color=MaterialTheme.colorScheme.outline)
                    Text("До "+inv.getString("expiresAt").substringBefore("T"),fontSize=13.sp)
                    ShellButton("Отозвать",{revokeId=inv.getString("id")},enabled=!busy,danger=true)
                }
            }
        },
        confirmButton={TrenTextButton(enabled=!busy,onClick=onDismiss){Text("Готово")}})
}
