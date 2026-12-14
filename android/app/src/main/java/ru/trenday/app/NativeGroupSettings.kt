package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.ZoneId

internal fun settingsError(e:Exception,work:Boolean=false)=when((e as? NativeFailure)?.status){
    400->if(work)"Проверь часовой пояс, время работы, продолжительность и перерывы. Интервалы не должны пересекаться." else "Проверь введённые данные."
    401->"Сессия истекла."
    403,404->"Действие недоступно для этого аккаунта или группы."
    409->if(work)"Сначала закрой открытый сбор заявок." else "Статус изменился. Открой карточку клиента заново."
    else->"Сервер не подтвердил сохранение. Проверь актуальные данные перед повтором."
}

@Composable
private fun SettingsPanel(content:@Composable ColumnScope.()->Unit){
    Surface(color=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(TrenDesignTokens.panelRadius.dp),modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp),content=content)
    }
}

@Composable
internal fun NativeGroupSettings(token:String,groupId:String,detail:JSONObject,dark:Boolean,
    onDismiss:()->Unit,onChanged:()->Unit,onAuthFailure:()->Unit){
    val scope=rememberCoroutineScope()
    var name by remember{mutableStateOf(detail.getJSONObject("group").getString("name"))}
    var savedName by remember{mutableStateOf(name)}
    var saved by remember{mutableStateOf(detail.optJSONObject("workSettings"))}
    var work by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    var success by remember{mutableStateOf<String?>(null)}
    var discard by remember{mutableStateOf(false)}
    fun saveName(){
        if(busy)return
        val value=name.trim()
        busy=true;error=null;success=null
        scope.launch{
            try{
                withContext(Dispatchers.IO){NativeApi.renameGroup(token,groupId,value)}
                name=value;savedName=value;success="Название сохранено.";onChanged()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=settingsError(e);if((e as? NativeFailure)?.status==401)onAuthFailure()}
            finally{busy=false}
        }
    }
    if(work){
        NativeWorkEditor(token,groupId,saved,dark,onDismiss={work=false},onSaved={saved=it;work=false;success="Рабочий график сохранён.";onChanged()},onAuthFailure=onAuthFailure)
        return
    }
    fun close(){if(!busy){if(name.trim()!=savedName)discard=true else onDismiss()}}
    Dialog(onDismissRequest=::close,properties=DialogProperties(usePlatformDefaultWidth=false,dismissOnBackPress=!busy,dismissOnClickOutside=false)){
        Surface(color=MaterialTheme.colorScheme.background,modifier=Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal=16.dp)){
                Row(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
                    Text("Настройки группы",fontSize=24.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                    TextButton(onClick=::close,enabled=!busy){Text("Готово")}
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                    SettingsPanel{
                        Text("Название группы",fontWeight=FontWeight.SemiBold)
                        OutlinedTextField(name,{name=it},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth(),
                            shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp),label={Text("Название")})
                        ShellButton("Сохранить название",::saveName,enabled=!busy&&name.trim().length in 1..80&&name.trim()!=savedName,primary=true)
                    }
                    SettingsPanel{
                        Text("Рабочий график",fontWeight=FontWeight.SemiBold)
                        val config=saved
                        Text(if(config==null)"График пока не настроен." else
                            config.getJSONArray("days").objects().count{it.getBoolean("enabled")}.toString()+" рабочих дней · "+config.getInt("duration")+" мин · шаг "+config.getInt("step")+" мин",
                            fontSize=14.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        ShellButton("Настроить график",{work=true;error=null;success=null},enabled=!busy)
                    }
                    if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                    error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                    success?.let{Text(it,color=MaterialTheme.colorScheme.primary)}
                }
            }
        }
        if(discard)AlertDialog(onDismissRequest={discard=false},title={Text("Не сохранять изменения?")},
            shape=RoundedCornerShape(TrenDesignTokens.dialogRadius.dp),text={Text("Новое название не сохранено.")},
            confirmButton={TextButton(onClick={discard=false;onDismiss()}){Text("Не сохранять",color=MaterialTheme.colorScheme.error)}},
            dismissButton={TextButton(onClick={discard=false}){Text("Продолжить")}})
    }
}

@Composable
private fun NativeWorkEditor(token:String,groupId:String,settings:JSONObject?,dark:Boolean,
    onDismiss:()->Unit,onSaved:(JSONObject)->Unit,onAuthFailure:()->Unit){
    val initial=remember{NativeWorkDraft.from(settings,ZoneId.systemDefault().id.let{if(it=="UTC"||it.contains("/"))it else "UTC"})}
    var draft by remember{mutableStateOf(initial)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    var discard by remember{mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    val days=listOf("Понедельник","Вторник","Среда","Четверг","Пятница","Суббота","Воскресенье")
    fun update(i:Int,day:WorkDayDraft){draft=draft.copy(days=draft.days.mapIndexed{j,old->if(i==j)day else old})}
    fun close(){if(!busy){if(draft!=initial)discard=true else onDismiss()}}
    fun save(){
        if(busy)return
        val body=try{draft.body()}catch(_:IllegalArgumentException){error="Укажи рабочие дни, время ЧЧ:ММ, длительность 15–180 и шаг 5–120 минут.";return}
        busy=true;error=null
        scope.launch{
            try{onSaved(withContext(Dispatchers.IO){NativeApi.saveWorkSettings(token,groupId,body)})}
            catch(e:CancellationException){throw e}
            catch(e:Exception){error=settingsError(e,true);if((e as? NativeFailure)?.status==401)onAuthFailure()}
            finally{busy=false}
        }
    }
    Dialog(onDismissRequest=::close,properties=DialogProperties(usePlatformDefaultWidth=false,dismissOnBackPress=!busy,dismissOnClickOutside=false)){
        Surface(color=MaterialTheme.colorScheme.background,modifier=Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal=16.dp)){
                Row(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
                    Text("Рабочий график",fontSize=24.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                    TextButton(onClick=::close,enabled=!busy){Text("Отмена")}
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    SettingsPanel{
                        Text("Параметры занятий",fontWeight=FontWeight.SemiBold)
                        WorkField(draft.timezone,{draft=draft.copy(timezone=it)},"Часовой пояс группы",!busy,Modifier.fillMaxWidth())
                        Text("Например Asia/Chita или Europe/Moscow. Выбери часовой пояс места занятий.",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            WorkField(draft.duration,{draft=draft.copy(duration=it)},"Занятие, мин",!busy,Modifier.weight(1f),true)
                            WorkField(draft.step,{draft=draft.copy(step=it)},"Шаг, мин",!busy,Modifier.weight(1f),true)
                        }
                    }
                    Text("Рабочие дни",fontSize=17.sp,fontWeight=FontWeight.SemiBold)
                    draft.days.forEachIndexed{i,day->
                        SettingsPanel{
                            Row(verticalAlignment=Alignment.CenterVertically){
                                Text(days[i],fontWeight=FontWeight.SemiBold,modifier=Modifier.weight(1f))
                                TrenSwitch(day.enabled,dark,{update(i,day.copy(enabled=it))},enabled=!busy,label=days[i])
                            }
                            if(day.enabled){
                                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                    WorkField(day.start,{update(i,day.copy(start=it))},"С",!busy,Modifier.weight(1f))
                                    WorkField(day.end,{update(i,day.copy(end=it))},"До",!busy,Modifier.weight(1f))
                                }
                                day.breaks.forEachIndexed{j,interval->
                                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                        WorkField(interval.start,{v->update(i,day.copy(breaks=day.breaks.mapIndexed{k,b->if(k==j)b.copy(start=v) else b}))},"Перерыв с",!busy,Modifier.weight(1f))
                                        WorkField(interval.end,{v->update(i,day.copy(breaks=day.breaks.mapIndexed{k,b->if(k==j)b.copy(end=v) else b}))},"До",!busy,Modifier.weight(1f))
                                        TextButton(onClick={update(i,day.copy(breaks=day.breaks.filterIndexed{k,_->k!=j}))},enabled=!busy,contentPadding=PaddingValues(0.dp),modifier=Modifier.width(38.dp)){Text("×",fontSize=22.sp,color=MaterialTheme.colorScheme.error)}
                                    }
                                }
                                TextButton(onClick={update(i,day.copy(breaks=day.breaks+WorkInterval()))},enabled=!busy&&day.breaks.size<6){Text("+ Перерыв")}
                            }
                        }
                    }
                }
                error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=13.sp,modifier=Modifier.padding(vertical=6.dp))}
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                ShellButton("Сохранить график",::save,enabled=!busy,primary=true)
                Spacer(Modifier.height(10.dp))
            }
        }
        if(discard)AlertDialog(onDismissRequest={discard=false},title={Text("Не сохранять изменения?")},
            shape=RoundedCornerShape(TrenDesignTokens.dialogRadius.dp),text={Text("Изменения рабочего графика будут потеряны.")},
            confirmButton={TextButton(onClick={discard=false;onDismiss()}){Text("Не сохранять",color=MaterialTheme.colorScheme.error)}},
            dismissButton={TextButton(onClick={discard=false}){Text("Продолжить")}})
    }
}

@Composable
private fun WorkField(value:String,onChange:(String)->Unit,label:String,enabled:Boolean,modifier:Modifier,number:Boolean=false){
    OutlinedTextField(value,onChange,label={Text(label)},singleLine=true,enabled=enabled,modifier=modifier,
        shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp),
        keyboardOptions=KeyboardOptions(keyboardType=if(number)KeyboardType.Number else KeyboardType.Text))
}

internal data class MemberAction(val action:String,val label:String,val explanation:String)
internal fun memberActions(status:String):List<MemberAction>{
    val block=MemberAction("block","Заблокировать","Клиент потеряет доступ к группе до разблокировки.")
    return when(status){
        "active"->listOf(block,MemberAction("remove","Исключить из группы","Клиент потеряет доступ, но сможет вступить по новому приглашению."))
        "blocked"->listOf(MemberAction("unblock","Разблокировать","Вернуть клиенту доступ к группе?"))
        "removed"->listOf(MemberAction("block","Заблокировать","Запретить повторное вступление по приглашению?"))
        else->emptyList()
    }
}
@Composable
internal fun NativeMemberDialog(token:String,groupId:String,member:JSONObject,onDismiss:()->Unit,onChanged:()->Unit,onAuthFailure:()->Unit){
    var action by remember{mutableStateOf<MemberAction?>(null)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    val scope=rememberCoroutineScope()
    fun confirm(value:MemberAction){
        if(busy)return
        busy=true;error=null
        scope.launch{
            try{withContext(Dispatchers.IO){NativeApi.changeMemberStatus(token,groupId,member.getString("id"),value.action)};onChanged()}
            catch(e:CancellationException){throw e}
            catch(e:Exception){error=settingsError(e);if((e as? NativeFailure)?.status==401)onAuthFailure()}
            finally{busy=false}
        }
    }
    AlertDialog(onDismissRequest={if(!busy)onDismiss()},shape=RoundedCornerShape(TrenDesignTokens.dialogRadius.dp),
        containerColor=MaterialTheme.colorScheme.surface,title={Text(member.getString("name"))},
        text={
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
                val chosen=action
                if(chosen==null){
                    Text("Действия относятся только к этой группе.",fontSize=14.sp)
                    memberActions(member.getString("status")).forEach{option->
                        ShellButton(option.label,{action=option;error=null},enabled=!busy,danger=option.action!="unblock",primary=option.action=="unblock")
                    }
                }else Text(chosen.explanation)
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
            }
        },
        confirmButton={action?.let{chosen->TextButton(enabled=!busy,onClick={confirm(chosen)}){Text("Подтвердить",color=if(chosen.action=="unblock")MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)}}},
        dismissButton={TextButton(enabled=!busy,onClick={if(action!=null){action=null;error=null}else onDismiss()}){Text("Отмена")}})
}
