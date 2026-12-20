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
import androidx.compose.foundation.shape.CircleShape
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
    if(appearanceOpen)TrenPopupDialog(onDismissRequest={appearanceOpen=false},shape=RoundedCornerShape(TrenDesignTokens.dialogRadius.dp),containerColor=MaterialTheme.colorScheme.surface,
        title={Text("Настройки")},text={
            TrenThemePicker(themeMode,dark,onTheme)
        },confirmButton={TrenTextButton(onClick={appearanceOpen=false}){Text("Готово")}})
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
        .verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Image(painterResource(R.drawable.ic_trenday),contentDescription=null,modifier=Modifier.size(34.dp))
            Spacer(Modifier.width(8.dp))
            Text("Tren",fontSize=24.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.onBackground)
            Text("Day",fontSize=24.sp,fontWeight=FontWeight.Bold,color=MaterialTheme.colorScheme.primary)
            Spacer(Modifier.weight(1f))
            SettingsIcon{appearanceOpen=true}
        }
        val kind=registration
        if(kind!=null)TrenTextButton(onClick=::cancelRegistration,enabled=!busy){Text("‹ Вход")}
        Text(when(kind){"trainer"->"Аккаунт тренера";"client"->"Аккаунт клиента";else->"Вход в TrenDay"},style=MaterialTheme.typography.headlineSmall)
        Text("Закрытый тест. Только вымышленные имена, адреса .test и тестовые пароли.")
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        run {
            if(kind!=null)OutlinedTextField(name,{name=it},label={Text("ФИО")},placeholder={Text("Фамилия и имя, отчество по желанию")},singleLine=true,
                enabled=!busy,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp))
            OutlinedTextField(email,{email=it},label={Text("Почта")},singleLine=true,
                enabled=initialized&&!busy,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp),
                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Email))
            OutlinedTextField(password,{password=it},label={Text("Пароль")},singleLine=true,
                enabled=initialized&&!busy,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp),
                visualTransformation=PasswordVisualTransformation(),
                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password))
            if(kind=="client")OutlinedTextField(invite,{invite=it},label={Text("Код приглашения")},singleLine=true,
                enabled=!busy,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp))
            if(kind!=null)OutlinedTextField(testCode,{testCode=it},label={Text("Код тестирования")},singleLine=true,
                enabled=!busy,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp),visualTransformation=PasswordVisualTransformation())
            val valid=if(kind==null)true else name.trim().length in 1..60&&name.trim().any{it.isWhitespace()}&&Regex("[a-fA-F0-9]{16}").matches(testCode)&&(kind!="client"||NativeApi.validToken(invite.trim()))
            ShellButton(if(kind==null)"Войти" else "Создать аккаунт",enabled=initialized&&!busy&&email.trim().endsWith(".test",true)&&password.length in 12..128&&valid,
                primary=true,onClick={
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
        }
        message?.let{Text(it,color=MaterialTheme.colorScheme.error)}
        if(kind==null){
            ShellButton("Забыли пароль?",{recoveryOpen=true},enabled=!busy)
            ShellButton("Я тренер · создать аккаунт",{registration="trainer";message=null;password=""},enabled=!busy,primary=true)
            ShellButton("Я клиент · вступить по приглашению",{registration="client";message=null;password=""},enabled=!busy,primary=true)
        }
        Text("Android Preview ${BuildConfig.VERSION_NAME} · закрытый тест",
            style=MaterialTheme.typography.bodySmall)
    }
}
