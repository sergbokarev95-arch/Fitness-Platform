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
    dark:Boolean,onTheme:()->Unit,
    content:@Composable (NativeAccount,String,()->Unit,()->Unit,Boolean,String?)->Unit
){
    val context=LocalContext.current
    val store=remember(context){NativeTokenStore(context.applicationContext)}
    val scope=rememberCoroutineScope()
    var token by remember{mutableStateOf<String?>(null)}
    var account by remember{mutableStateOf<NativeAccount?>(null)}
    var initialized by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var message by remember{mutableStateOf<String?>(null)}
    suspend fun forget(){
        withContext(Dispatchers.IO){store.clear()}
        token=null
        account=null
    }
    suspend fun readSession(value:String){
        try{
            val loaded=withContext(Dispatchers.IO){NativeApi.me(value)}
            if(token==value)account=loaded
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            if(token!=value)return
            if((e as? NativeFailure)?.status==401){
                try{forget();message="Сессия истекла. Войди снова."}
                catch(_:Exception){account=null;message="Не удалось очистить локальную сессию."}
            }else{
                account=null
                message=errorText(e)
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
                withContext(Dispatchers.IO){NativeApi.logout(value)}
                forget()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){message="Выход не подтверждён сервером. "+errorText(e)}
            finally{busy=false}
        }
    }
    val a=account
    val t=token
    if(a!=null&&t!=null){
        content(a,t,::reload,::logout,busy,message)
        return
    }
    var email by remember{mutableStateOf("")}
    var password by remember{mutableStateOf("")}
    var appearanceOpen by remember{mutableStateOf(false)}
    when(SessionEntry.resolve(initialized,a!=null,t!=null,busy)){
        SessionEntry.LOADING -> { TrenStartupScreen(); return }
        SessionEntry.RETRY -> {
            TrenStartupScreen(error=message?:"Не удалось подключиться. Проверь интернет.",onRetry=::reload,onLogout=::logout)
            return
        }
        else -> Unit
    }
    if(appearanceOpen)AlertDialog(onDismissRequest={appearanceOpen=false},shape=RoundedCornerShape(TrenDesignTokens.dialogRadius.dp),containerColor=MaterialTheme.colorScheme.surface,
        title={Text("Настройки")},text={
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text("Тёмная тема",modifier=Modifier.weight(1f))
                TrenSwitch(checked=dark,dark=dark,onCheckedChange={onTheme()})
            }
        },confirmButton={TextButton(onClick={appearanceOpen=false}){Text("Готово")}})
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
        .verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text("TrenDay",style=MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.weight(1f))
            SettingsIcon{appearanceOpen=true}
        }
        Text("Вход в TrenDay",style=MaterialTheme.typography.headlineSmall)
        Text("Закрытый тест. Используй существующий тестовый аккаунт .test из веб-версии. Не вводи реальные данные.")
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        run {
            OutlinedTextField(email,{email=it},label={Text("Почта")},singleLine=true,
                enabled=initialized&&!busy,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp),
                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Email))
            OutlinedTextField(password,{password=it},label={Text("Пароль")},singleLine=true,
                enabled=initialized&&!busy,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp),
                visualTransformation=PasswordVisualTransformation(),
                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password))
            ShellButton("Войти",enabled=initialized&&!busy&&email.trim().endsWith(".test",true)&&password.length in 12..128,
                primary=true,onClick={
                    val inputEmail=email.trim();val inputPassword=password
                    password="";busy=true;message=null
                    scope.launch{
                        try{
                            val issued=withContext(Dispatchers.IO){
                                val result=NativeApi.login(inputEmail,inputPassword)
                                try{store.save(result.token)}
                                catch(e:Exception){try{NativeApi.logout(result.token)}catch(_:Exception){};throw e}
                                result.token
                            }
                            token=issued
                            readSession(issued)
                        }catch(e:CancellationException){throw e}
                        catch(e:Exception){message=errorText(e)}
                        finally{busy=false}
                    }
                })
        }
        message?.let{Text(it,color=MaterialTheme.colorScheme.error)}
        Text("Android Preview 0.0.8 · регистрация и приглашения пока через PWA",
            style=MaterialTheme.typography.bodySmall)
    }
}
