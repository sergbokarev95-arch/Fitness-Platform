package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun NativeRecoveryCreateSection(token:String,foreground:Boolean,offline:Boolean,enabled:Boolean=true){
    var open by remember(token){mutableStateOf(false)}
    LaunchedEffect(foreground,offline){if(!foreground||offline)open=false}
    TrenNavigationRow("Резервный код восстановления",{open=true},enabled=foreground&&!offline&&enabled,grouped=true,gridAligned=true)
    if(!open||!foreground||offline)return
    val scope=rememberCoroutineScope()
    var password by remember{mutableStateOf("")}
    var code by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var note by remember{mutableStateOf("")}
    DiaryDialog(onDismissRequest={if(!busy)open=false},title={Text("Резервный код")},
        text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Если забудешь пароль, этот одноразовый код позволит восстановить доступ к аккаунту без почты. Сохрани его в надёжном месте и никому не передавай. Новый код отменяет предыдущий.")
            if(code.isEmpty())TrenFormField(password,{password=it},shape=androidx.compose.foundation.shape.RoundedCornerShape(18.dp),label={Text("Текущий пароль")},singleLine=true,enabled=!busy,visualTransformation=PasswordVisualTransformation(),modifier=Modifier.fillMaxWidth())
            else SelectionContainer{Text(code)}
            if(note.isNotEmpty())Text(note)
        }},
        confirmButton={ShellButton(if(code.isEmpty())"Создать код" else "Готово",primary=true,enabled=!busy&&(code.isNotEmpty()||password.length in 12..128),onClick={
            if(code.isNotEmpty()){open=false;return@ShellButton}
            val p=password;password="";busy=true;note=""
            scope.launch{try{
                code=withContext(Dispatchers.IO){NativeApi.createRecovery(token,p)}
                note="Сохрани код сейчас. Повторно он не показывается."
            }catch(e:CancellationException){throw e}
            catch(e:Exception){note=when((e as? NativeFailure)?.status){400->"Неверный пароль.";429->"Слишком много попыток.";else->"Не удалось получить код."}}
            finally{busy=false}}
        })},
        dismissButton={if(code.isEmpty())ShellButton("Отмена",{open=false},enabled=!busy)})
}

@Composable
internal fun NativeRecoveryResetDialog(initialEmail:String,onClose:()->Unit,onSuccess:(String)->Unit){
    val scope=rememberCoroutineScope()
    var email by remember{mutableStateOf(initialEmail)}
    var code by remember{mutableStateOf("")}
    var password by remember{mutableStateOf("")}
    var repeat by remember{mutableStateOf("")}
    var busy by remember{mutableStateOf(false)}
    var note by remember{mutableStateOf("")}
    TrenFullScreen("Восстановление доступа",busy,onClose,nested=true){
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom=16.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
            Text("Введи резервный код из профиля. Восстановление по почте пока недоступно.",color=LocalTrenGlassTheme.current.muted)
            AccessFields{
                AccessField("Почта",email,!busy,first=true,type=KeyboardType.Email){email=it}
                AccessField("Резервный код",code,!busy,type=KeyboardType.Password){code=it}
                AccessField("Новый пароль",password,!busy,type=KeyboardType.Password){password=it}
                AccessField("Повтори пароль",repeat,!busy,type=KeyboardType.Password,last=true){repeat=it}
            }
            Text("Новый пароль должен содержать от 12 до 128 символов.",color=LocalTrenGlassTheme.current.muted)
            ShellButton("Изменить пароль",primary=true,enabled=!busy&&email.isNotBlank()&&NativeApi.validToken(code.trim())&&password.length in 12..128&&password==repeat,onClick={
                val e=email.trim();val c=code.trim();val p=password
                code="";password="";repeat="";busy=true;note=""
                scope.launch{try{
                    withContext(Dispatchers.IO){NativeApi.resetRecovery(e,c,p)}
                    onSuccess(e)
                }catch(ex:CancellationException){throw ex}
                catch(ex:Exception){note=when((ex as? NativeFailure)?.status){400->"Неверный код или данные аккаунта.";429->"Слишком много попыток.";else->"Не удалось подтвердить восстановление."}}
                finally{busy=false}}
            })
            if(note.isNotEmpty())Text(note,color=MaterialTheme.colorScheme.error)
        }
    }
}
