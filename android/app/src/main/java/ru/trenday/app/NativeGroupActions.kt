package ru.trenday.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import com.kyant.backdrop.backdrops.LayerBackdrop
import dev.appleuikit.glass.GlassPopup
import dev.appleuikit.glass.GlassCard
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
internal fun GroupGlassPopup(backdrop:LayerBackdrop,title:String,onDismiss:()->Unit,content:@Composable ColumnScope.()->Unit){
    val theme=LocalTrenGlassTheme.current
    BackHandler { onDismiss() }
    GlassPopup(backdrop,theme,onDismiss,Modifier.semantics{paneTitle=title}){popup->
        val fixed=theme.copy(blur=6f,depth=12f,popupControls=true)
        CompositionLocalProvider(LocalTrenControlBackdrop provides popup,LocalTrenGlassTheme provides fixed,
            LocalContentColor provides theme.text){
            Text(title,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeHeading.sp)
            content()
        }
    }
}

@Composable
private fun GroupPopupField(value:String,label:String,enabled:Boolean,onChange:((String)->Unit)?=null){
    val theme=LocalTrenGlassTheme.current
    GlassCard(theme,contentPadding=PaddingValues(horizontal=14.dp,vertical=12.dp),spacing=4.dp,shape=RoundedCornerShape(16.dp)){
        Text(label,fontSize=TrenDesignTokens.typeCaption.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        BasicTextField(value=value,onValueChange={onChange?.invoke(it)},enabled=enabled,readOnly=onChange==null,
            singleLine=onChange!=null,modifier=Modifier.fillMaxWidth().heightIn(min=24.dp),
            cursorBrush=SolidColor(MaterialTheme.colorScheme.primary),
            textStyle=MaterialTheme.typography.bodyLarge.copy(color=theme.text))
    }
}

@Composable
internal fun GroupActionDialog(backdrop:LayerBackdrop,action:String,busy:Boolean,error:String?,onDismiss:()->Unit,onSave:(String)->Unit){
    var value by remember(action){mutableStateOf("")}
    val create=action=="create"
    val valid=if(create)value.trim().length in 1..80 else NativeApi.validToken(value.trim())
    GroupGlassPopup(backdrop,if(create)"Создать группу" else "Вступить в группу",{if(!busy)onDismiss()}){
        GroupPopupField(value,if(create)"Название группы" else "Код приглашения",!busy){value=it}
        if(!create)Text("Введи одноразовый код от тренера.",fontSize=TrenDesignTokens.typeCaption.sp)
        error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        ShellButton(if(create)"Создать" else "Вступить",{onSave(value.trim())},enabled=valid&&!busy,primary=true)
        ShellButton("Отмена",onDismiss,enabled=!busy)
    }
}

@Composable
internal fun NativeInvitationDialog(backdrop:LayerBackdrop,token:String,groupId:String,groupName:String,onDismiss:()->Unit,onAuthFailure:()->Unit){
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
    val target=revokeId
    if(target!=null){
        GroupGlassPopup(backdrop,"Отозвать приглашение?",{revokeId=null}){
            Text("Клиент больше не сможет вступить по этому коду.")
            ShellButton("Отозвать",{
                revokeId=null
                mutate{
                    withContext(Dispatchers.IO){NativeApi.revokeInvitation(token,groupId,target)}
                    if(fresh?.optString("id")==target)fresh=null
                }
            },danger=true)
            ShellButton("Отмена",{revokeId=null})
        }
        return
    }
    GroupGlassPopup(backdrop,"Приглашения",{if(!busy)onDismiss()}){
        Text(groupName,fontWeight=FontWeight.Medium)
        Text("Одноразовый код действует 7 дней. Передай его клиенту.",fontSize=TrenDesignTokens.typeCaption.sp)
        ShellButton("Создать приглашение",{mutate{
            val created=withContext(Dispatchers.IO){NativeApi.makeInvitation(token,groupId)}
            check(NativeApi.validToken(created.getString("token")))
            fresh=created
        }},enabled=!busy,primary=true)
        fresh?.let{inv->
            val code=inv.getString("token")
            val url="https://trenday.ru/api/pwa/account.html#join="+code
            GroupPopupField(code,"Код приглашения",true)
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
        Text("Активные приглашения",fontWeight=FontWeight.Medium)
        if(!busy&&active.isEmpty())Text("Нет активных приглашений.",fontSize=TrenDesignTokens.typeCaption.sp)
        active.forEach{inv->
            Text("До "+inv.getString("expiresAt").substringBefore("T"),fontSize=TrenDesignTokens.typeCaption.sp)
            ShellButton("Отозвать",{revokeId=inv.getString("id")},enabled=!busy,danger=true)
        }
        ShellButton("Готово",onDismiss,enabled=!busy)
    }
}
