package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.VisualTransformation
import dev.appleuikit.glass.GlassCard
import dev.appleuikit.glass.GlassDivider
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.json.JSONObject

private fun errorText(e:Exception)=when((e as? NativeFailure)?.status){
    400 -> "Проверь тестовую почту и пароль."
    401 -> "Неверные данные или сессия истекла."
    403 -> "Доступ запрещён."
    404 -> "Нативный API ещё не развёрнут или группа недоступна."
    429 -> "Слишком много попыток. Попробуй позже."
    else -> "Не удалось выполнить запрос. Проверь соединение."
}

@Composable
internal fun NativeSessionGate(
    dark:Boolean,themeMode:String,onTheme:(String)->Unit,foreground:Boolean,
    content:@Composable (NativeAccount,String,()->Unit,()->Unit,Boolean,String?,JSONObject?)->Unit
){
    val context=LocalContext.current
    val store=remember(context){NativeTokenStore(context.applicationContext)}
    val scope=rememberCoroutineScope()
    var token by remember{mutableStateOf<String?>(null)}
    var account by remember{mutableStateOf<NativeAccount?>(null)}
    var offline by remember{mutableStateOf<JSONObject?>(null)}
    var initialized by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf<String?>(null)}
    suspend fun forget(){
        withContext(Dispatchers.IO){NativeFcm.clearLocal(context);store.clear()}
        token=null
        account=null;offline=null
    }
    suspend fun readSession(value:String){
        try{
            val loaded=withContext(Dispatchers.IO){NativeApi.me(value)}
            if(token==value){account=loaded;offline=null;message=null}
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            if(token!=value)return
            if((e as? NativeFailure)?.status==401){
                try{forget();message="Сессия истекла. Войди снова."}
                catch(_:Exception){account=null;message="Не удалось очистить локальную сессию."}
            }else{
                val status=(e as? NativeFailure)?.status
                val cached=if(e is java.io.IOException||status!=null&&status>=500)
                    withContext(Dispatchers.IO){NativeOfflineCache.load(value)} else null
                val restored=cached?.let{runCatching{NativeOfflineCache.account(it)}.getOrNull()}
                offline=if(restored!=null)cached else null
                account=restored?.let{local->account?.takeIf{it.id==local.id}?.let{local.copy(email=it.email,canCreateGroup=it.canCreateGroup)}?:local}
                message=if(cached==null)errorText(e) else null
            }
        }
    }
    LaunchedEffect(Unit){
        busy=true
        try{
            token=withContext(Dispatchers.IO){store.load()}
            token?.let{readSession(it)}
        }catch(e:CancellationException){throw e}
        catch(_:Exception){
            try{forget();message="Локальная сессия недоступна. Войди снова."}
            catch(_:Exception){message="Не удалось открыть хранилище сессии."}
        }finally{initialized=true;busy=false}
    }
    fun reload(){
        val value=token?:return
        if(busy)return
        busy=true;message=null
        scope.launch{try{readSession(value)}finally{busy=false}}
    }
    fun logout(){
        val value=token?:return
        if(busy)return
        busy=true;message=null
        scope.launch{
            try{
                if(offline==null)withContext(Dispatchers.IO){NativeOfflineCache.clear(value);NativeApi.logout(value)}
                forget()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){message="Выход не подтверждён сервером. "+errorText(e)}
            finally{busy=false}
        }
    }
    val snapshot=offline
    LaunchedEffect(foreground,token,snapshot!=null){
        if(!foreground||token==null)return@LaunchedEffect
        var wasDisconnected=NativeOfflineCache.disconnected()
        var ticks=0
        while(true){
            kotlinx.coroutines.delay(1000)
            val value=token?:break
            val disconnected=NativeOfflineCache.disconnected()
            ticks++
            if(!busy){
                if(offline!=null){
                    if(ticks>=30||wasDisconnected&&!disconnected){
                        ticks=0
                        val local=withContext(Dispatchers.IO){NativeOfflineCache.load(value)}
                        if(local==null){offline=null;account=null;reload();break}
                        offline=local;reload()
                    }
                }else if(account!=null&&disconnected){reload()}
            }
            wasDisconnected=disconnected
        }
    }
    val a=account
    val t=token
    if(a!=null&&t!=null){
        LaunchedEffect(t,foreground,snapshot!=null){
            if(foreground&&snapshot==null&&NativeFcm.hasBinding(context)){
                withContext(Dispatchers.IO){runCatching{NativeFcm.refreshExisting(context,t)}}
            }
        }
        content(a,t,::reload,::logout,busy,message,snapshot)
        return
    }
    var email by remember{mutableStateOf("")}
    var password by remember{mutableStateOf("")}
    var appearanceOpen by remember{mutableStateOf(false)}
    var recoveryOpen by remember{mutableStateOf(false)}
    var registration by remember{mutableStateOf<String?>(null)}
    var name by remember{mutableStateOf("")}
    var invite by remember{mutableStateOf("")}
    var testCode by remember{mutableStateOf("")}
    when(SessionEntry.resolve(initialized,a!=null,t!=null,busy)){
        SessionEntry.LOADING -> { TrenStartupScreen(); return }
        SessionEntry.RETRY -> {
            TrenStartupScreen(error=message?:"Не удалось подключиться. Проверь интернет.",onRetry=::reload,onLogout=::logout)
            return
        }
        else -> Unit
    }
    fun cancelRegistration(){registration=null;password="";testCode="";invite="";message=null}
    BackHandler(registration!=null&&!busy){cancelRegistration()}
    LaunchedEffect(foreground){if(!foreground)recoveryOpen=false}
    if(recoveryOpen&&foreground)NativeRecoveryResetDialog(email,{recoveryOpen=false},{email=it;password="";recoveryOpen=false;message="Пароль изменён. Войди с новым паролем."})
    if(appearanceOpen)DiaryDialog(onDismissRequest={appearanceOpen=false},
        title={Text("Оформление")},text={TrenThemePicker(themeMode,dark,onTheme)},
        confirmButton={ShellButton("Готово",{appearanceOpen=false})})
    val kind=registration
    val theme=LocalTrenGlassTheme.current
    val focus=androidx.compose.ui.platform.LocalFocusManager.current
    Column(Modifier.fillMaxSize().safeDrawingPadding(),horizontalAlignment=Alignment.CenterHorizontally){
        Row(Modifier.fillMaxWidth().padding(horizontal=TrenDesignTokens.edge.dp,vertical=8.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(9.dp)){
            Image(painterResource(R.drawable.ic_trenday),null,Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)))
            Row(Modifier.weight(1f)){
                Text("Tren",fontSize=TrenDesignTokens.typeHeading.sp,letterSpacing=(-.6).sp,fontWeight=FontWeight.Medium,color=theme.text)
                Text("Day",fontSize=TrenDesignTokens.typeHeading.sp,letterSpacing=(-.6).sp,fontWeight=FontWeight.Medium,color=theme.accent)
            }
            SettingsIcon{focus.clearFocus();appearanceOpen=true}
        }
        GlassDivider(theme)
        key(kind){
            Column(Modifier.weight(1f).widthIn(max=520.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(TrenDesignTokens.edge.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    if(kind!=null)TrenIconButton(R.drawable.ic_chevron_left,"Назад ко входу",::cancelRegistration,!busy)
                    Text(when(kind){"trainer"->"Аккаунт тренера";"client"->"Аккаунт клиента";else->"Вход"},
                        fontSize=TrenDesignTokens.typeHeading.sp,fontWeight=FontWeight.Medium)
                }
                if(kind!=null)Text("Укажи фамилию и имя. Пароль должен содержать от 12 до 128 символов.",fontSize=TrenDesignTokens.typeCaption.sp,color=theme.muted)
                AccessFields{
                    if(kind!=null)AccessField("ФИО",name,!busy,first=true){name=it}
                    AccessField("Почта",email,!busy,first=kind==null,type=KeyboardType.Email){email=it}
                    AccessField("Пароль",password,!busy,type=KeyboardType.Password,last=kind==null){password=it}
                    if(kind=="client")AccessField("Код приглашения",invite,!busy,type=KeyboardType.Ascii){invite=it}
                    if(kind!=null)AccessField("Код тестирования",testCode,!busy,type=KeyboardType.Password,last=true){testCode=it}
                }
                val valid=if(kind==null)true else name.trim().length in 1..60&&name.trim().any{it.isWhitespace()}&&Regex("[a-fA-F0-9]{16}").matches(testCode)&&(kind!="client"||NativeApi.validToken(invite.trim()))
                ShellButton(if(busy)"Подождите…" else if(kind==null)"Войти" else "Создать аккаунт",enabled=initialized&&!busy&&email.trim().endsWith(".test",true)&&password.length in 12..128&&valid,
                    primary=true,onClick={
                        focus.clearFocus()
                        val inputEmail=email.trim();val inputPassword=password
                        val body=if(kind==null)null else JSONObject().put("kind",kind).put("name",name.trim()).put("email",inputEmail).put("password",inputPassword).put("testCode",testCode).apply{if(kind=="client")put("invite",invite.trim())}
                        password="";testCode="";busy=true;message=null
                        scope.launch{
                            try{
                                val issued=withContext(Dispatchers.IO){
                                    val result=if(body==null)NativeApi.login(inputEmail,inputPassword) else NativeApi.register(body)
                                    try{store.save(result.token)}
                                    catch(e:Exception){try{NativeApi.logout(result.token)}catch(_:Exception){};throw e}
                                    result.token
                                }
                                token=issued
                                readSession(issued)
                            }catch(e:CancellationException){throw e}
                            catch(e:Exception){message=if(body==null)errorText(e) else when((e as? NativeFailure)?.status){
                                400->"Проверь данные и код приглашения."
                                403->"Проверь тестовый код или доступ к группе."
                                409->"Аккаунт уже существует. Войди в него."
                                else->"Регистрация не подтверждена. Проверь соединение или попробуй войти в созданный аккаунт."
                            }}
                            finally{busy=false}
                        }
                    })
                message?.let{Text(it,color=theme.text,fontSize=TrenDesignTokens.typeCaption.sp)}
                if(kind==null){
                    Text("Забыли пароль?",Modifier.align(Alignment.CenterHorizontally).clickable(enabled=!busy){
                        focus.clearFocus();recoveryOpen=true
                    }.padding(horizontal=16.dp,vertical=12.dp),fontWeight=FontWeight.Medium,color=theme.text,fontSize=TrenDesignTokens.typeBody.sp)
                    Text("Регистрация",Modifier.padding(start=6.dp),color=theme.muted,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp)
                    GlassCard(theme,contentPadding=PaddingValues(vertical=3.dp),spacing=0.dp){
                        AccessRole(R.drawable.ic_card_profile,"Я клиент","Вступить по приглашению",!busy){
                            registration="client";message=null;password=""
                        }
                        GlassDivider(theme,Modifier.padding(start=50.dp))
                        AccessRole(R.drawable.ic_card_program,"Я тренер","Создать аккаунт тренера",!busy){
                            registration="trainer";message=null;password=""
                        }
                    }
                }
                Text("Закрытый тест · "+BuildConfig.VERSION_NAME+"\nИспользуй вымышленное имя, почту .test и тестовый пароль.",
                    Modifier.padding(horizontal=6.dp,vertical=4.dp),fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=18.sp,color=theme.muted)
            }
        }
    }
}

@Composable
private fun AccessRole(icon:Int,title:String,detail:String,enabled:Boolean,open:()->Unit){
    val theme=LocalTrenGlassTheme.current
    Row(Modifier.fillMaxWidth().clickable(enabled=enabled,onClick=open).padding(14.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Icon(painterResource(icon),null,Modifier.size(23.dp),tint=theme.muted)
        Column(Modifier.weight(1f)){
            Text(title,fontSize=TrenDesignTokens.typeBody.sp,fontWeight=FontWeight.Medium,color=theme.text)
            Text(detail,fontSize=TrenDesignTokens.typeCaption.sp,color=theme.muted)
        }
        Icon(painterResource(R.drawable.ic_chevron_right),null,Modifier.size(16.dp),tint=theme.muted)
    }
}

@Composable
internal fun AccessFields(content:@Composable ColumnScope.()->Unit){
    GlassCard(LocalTrenGlassTheme.current,contentPadding=PaddingValues(vertical=4.dp),spacing=0.dp,content=content)
}

@Composable
internal fun AccessField(label:String,value:String,enabled:Boolean,first:Boolean=false,
    type:KeyboardType=KeyboardType.Text,last:Boolean=false,change:(String)->Unit){
    val theme=LocalTrenGlassTheme.current
    val clear=Color.Transparent
    if(!first)GlassDivider(theme,Modifier.padding(start=16.dp))
    TextField(value,change,Modifier.fillMaxWidth(),enabled=enabled,singleLine=true,placeholder={Text(label)},
        keyboardOptions=KeyboardOptions(keyboardType=type,imeAction=if(last)ImeAction.Done else ImeAction.Next),
        visualTransformation=if(type==KeyboardType.Password)PasswordVisualTransformation() else VisualTransformation.None,
        colors=TextFieldDefaults.colors(focusedContainerColor=clear,unfocusedContainerColor=clear,disabledContainerColor=clear,
            focusedIndicatorColor=clear,unfocusedIndicatorColor=clear,disabledIndicatorColor=clear,
            focusedPlaceholderColor=theme.muted,unfocusedPlaceholderColor=theme.muted,focusedTextColor=theme.text,unfocusedTextColor=theme.text))
}
