package ru.trenday.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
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
import com.kyant.backdrop.backdrops.LayerBackdrop
import androidx.compose.ui.text.style.TextAlign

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
    var profile by remember{mutableStateOf(detail.optJSONObject("profile"))}
    var gym by remember{mutableStateOf(profile?.optString("gym").orEmpty())}
    var address by remember{mutableStateOf(profile?.optString("address").orEmpty())}
    var logo by remember{mutableStateOf(NativeGroupLogo.value(profile))}
    fun profileDirty()=gym.trim()!=profile?.optString("gym").orEmpty()||
        address.trim()!=profile?.optString("address").orEmpty()||logo!=NativeGroupLogo.value(profile)

    var saved by remember{mutableStateOf(detail.optJSONObject("workSettings"))}
    var tariff by remember{mutableStateOf(detail.optJSONObject("tariff"))}
    fun priceText(key:String):String=tariff?.takeUnless{it.isNull(key)}?.optLong(key)?.let{java.math.BigDecimal.valueOf(it,2).stripTrailingZeros().toPlainString()}?:""
    var tariffMode by remember{mutableStateOf(tariff?.optString("mode")?:"per_session")}
    var price by remember{mutableStateOf(priceText("priceMinor"))}
    var personal by remember{mutableStateOf(priceText("personalPriceMinor"))}
    var count by remember{mutableStateOf(if(tariffMode=="monthly")tariff?.optInt("sessionCount")?.toString()?:"" else "")}
    fun tariffDirty():Boolean=tariffMode!=(tariff?.optString("mode")?:"per_session")||
        price!=priceText("priceMinor")||personal!=priceText("personalPriceMinor")||
        (tariffMode=="monthly"&&count!=(tariff?.takeIf{it.optString("mode")=="monthly"}?.optInt("sessionCount")?.toString()?:""))
    var work by remember{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    var saveConfirmed by remember{mutableStateOf(false)}
    var discard by remember{mutableStateOf(false)}
    val context=LocalContext.current
    val logoPicker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()){uri->
        if(uri!=null&&!busy){
            busy=true;error=null;saveConfirmed=false
            scope.launch{
                try{logo=withContext(Dispatchers.IO){NativeGroupLogo.prepare(context.contentResolver,uri)}}
                catch(e:CancellationException){throw e}
                catch(e:Exception){error="Не удалось обработать логотип. Выбери PNG или JPEG до 15 МБ."}
                finally{busy=false}
            }
        }
    }
    fun saveProfile(){
        if(busy)return
        val body=JSONObject().put("revision",profile?.optInt("revision")?:0).put("gym",gym.trim()).put("address",address.trim())
        if(logo!=NativeGroupLogo.value(profile))body.put("logo",if(logo.isBlank())JSONObject.NULL else logo)
        busy=true;error=null;saveConfirmed=false
        scope.launch{
            try{
                profile=withContext(Dispatchers.IO){NativeApi.saveGroupProfile(token,groupId,body)}
                gym=profile?.optString("gym").orEmpty();address=profile?.optString("address").orEmpty();logo=NativeGroupLogo.value(profile)
                saveConfirmed=true;onChanged()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                error=if((e as? NativeFailure)?.status==409)"Данные группы изменились. Открой настройки заново." else (e as? NativeFailure)?.detail?:settingsError(e)
                if((e as? NativeFailure)?.status in listOf(401,403,404))onAuthFailure()
            }finally{busy=false}
        }
    }

    fun saveName(){
        if(busy)return
        val value=name.trim()
        busy=true;error=null;saveConfirmed=false
        scope.launch{
            try{
                withContext(Dispatchers.IO){NativeApi.renameGroup(token,groupId,value)}
                name=value;savedName=value;saveConfirmed=true;onChanged()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=settingsError(e);if((e as? NativeFailure)?.status==401)onAuthFailure()}
            finally{busy=false}
        }
    }
    fun saveTariff(){
        if(busy)return
        val body=try{
            fun minor(value:String,optional:Boolean=false):Long?{
                val s=value.trim().replace(',','.')
                if(optional&&s.isEmpty())return null
                require(Regex("[0-9]{1,8}(\\.[0-9]{1,2})?").matches(s))
                return s.toBigDecimal().movePointRight(2).longValueExact().also{require(it in 1L..1000000000L)}
            }
            val n=if(tariffMode=="monthly")count.toInt() else 1
            require(n in 1..100)
            JSONObject().put("revision",tariff?.optInt("revision")?:0).put("mode",tariffMode)
                .put("currency","RUB").put("priceMinor",minor(price))
                .put("sessionCount",n).put("personalPriceMinor",minor(personal,true)?:JSONObject.NULL)
        }catch(e:Exception){error="Проверь стоимость и количество занятий.";return}
        busy=true;error=null;saveConfirmed=false
        scope.launch{
            try{
                tariff=withContext(Dispatchers.IO){NativeApi.saveTariff(token,groupId,body)}
                price=priceText("priceMinor");personal=priceText("personalPriceMinor")
                count=if(tariffMode=="monthly")tariff?.optInt("sessionCount")?.toString()?:"" else ""
                saveConfirmed=true;onChanged()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){error=if((e as? NativeFailure)?.status==409)"Тариф изменился. Открой настройки группы заново." else settingsError(e);if((e as? NativeFailure)?.status==401)onAuthFailure()}
            finally{busy=false}
        }
    }
    if(work){
        NativeWorkEditor(token,groupId,saved,dark,onDismiss={work=false},onSaved={saved=it;work=false;saveConfirmed=true;onChanged()},onAuthFailure=onAuthFailure)
        return
    }
    fun close(){if(!busy){if(name.trim()!=savedName||tariffDirty()||profileDirty())discard=true else onDismiss()}}
    Dialog(onDismissRequest=::close,properties=DialogProperties(usePlatformDefaultWidth=false,dismissOnBackPress=!busy,dismissOnClickOutside=false)){
        TrenPopupWindowEffects(blur=false)
        Surface(color=MaterialTheme.colorScheme.background,modifier=Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal=16.dp)){
                Row(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
                    Text("Настройки группы",fontSize=24.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                    SettingsPanel{
                        Text("Название группы",fontWeight=FontWeight.SemiBold)
                        OutlinedTextField(name,{name=it},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth(),
                            shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp),label={Text("Название")})
                        ShellButton("Сохранить название",::saveName,enabled=!busy&&name.trim().length in 1..80&&name.trim()!=savedName,primary=true)
                    }
                    SettingsPanel{
                        Text("Зал и логотип",fontWeight=FontWeight.SemiBold)
                        OutlinedTextField(gym,{if(it.length<=100)gym=it},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth(),
                            label={Text("Название зала")},placeholder={Text("Необязательно")},shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp))
                        OutlinedTextField(address,{if(it.length<=240)address=it},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth(),
                            label={Text("Адрес зала")},placeholder={Text("Необязательно")},shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp))
                        if(logo.isNotBlank())NativeGroupLogoView(logo)
                        ShellButton("Выбрать логотип",{logoPicker.launch("image/*")},enabled=!busy)
                        if(logo.isNotBlank())ShellButton("Удалить логотип",{logo=""},enabled=!busy,danger=true)
                        ShellButton("Сохранить данные группы",::saveProfile,enabled=!busy&&profileDirty(),primary=true)
                    }
                    SettingsPanel{
                        Text("Рабочий график",fontWeight=FontWeight.SemiBold)
                        val config=saved
                        Text(if(config==null)"График пока не настроен." else
                            config.getJSONArray("days").objects().count{it.getBoolean("enabled")}.toString()+" рабочих дней · "+config.getInt("duration")+" мин · шаг "+config.getInt("step")+" мин",
                            fontSize=14.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        ShellButton("Настроить график",{work=true;error=null;saveConfirmed=false},enabled=!busy)
                    }
                    SettingsPanel{
                        Text("Тарифы",fontWeight=FontWeight.SemiBold)
                        Text(if(tariff==null)"Тарифы ещё не настроены." else "Текущая версия: "+tariff?.optInt("revision"),fontSize=14.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Обычные тренировки",fontSize=14.sp)
                        ShellButton("За тренировку",{tariffMode="per_session"},enabled=!busy,primary=tariffMode=="per_session")
                        ShellButton("Месячный абонемент",{tariffMode="monthly"},enabled=!busy,primary=tariffMode=="monthly")
                        OutlinedTextField(price,{price=it},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth(),label={Text(if(tariffMode=="monthly")"Стоимость абонемента, ₽" else "Стоимость тренировки, ₽")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp))
                        if(tariffMode=="monthly")WorkField(count,{count=it},"Занятий в абонементе",!busy,Modifier.fillMaxWidth(),true)
                        OutlinedTextField(personal,{personal=it},singleLine=true,enabled=!busy,modifier=Modifier.fillMaxWidth(),label={Text("Персональная тренировка, ₽")},placeholder={Text("Не задано")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp))
                        Text("Персональная тренировка оплачивается отдельно. Тариф не начисляет и не списывает занятия.",fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        ShellButton("Сохранить тарифы",::saveTariff,enabled=!busy&&price.isNotBlank()&&(tariff==null||tariffDirty()),primary=true)
                    }
                    if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                    error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                    ShellButton("Готово",::close,enabled=!busy,primary=true)
                    if(saveConfirmed&&!busy&&error==null){
                        val pending=name.trim()!=savedName||profileDirty()||tariffDirty()
                        Text(if(pending)"Есть несохранённые изменения" else "Данные сохранены",
                            modifier=Modifier.fillMaxWidth(),textAlign=TextAlign.Center,
                            fontSize=14.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if(discard)TrenPopupDialog(onDismissRequest={discard=false},title={Text("Не сохранять изменения?")},
            text={Text("Изменения настроек не сохранены.")},
            confirmButton={TrenTextButton(onClick={discard=false;onDismiss()}){Text("Не сохранять",color=MaterialTheme.colorScheme.error)}},
            dismissButton={TrenTextButton(onClick={discard=false}){Text("Продолжить")}})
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
        TrenPopupWindowEffects(blur=false)
        Surface(color=MaterialTheme.colorScheme.background,modifier=Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal=16.dp)){
                Row(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
                    Text("Рабочий график",fontSize=24.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                    TrenTextButton(onClick=::close,enabled=!busy){Text("Отмена")}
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
                                    TimeWheelField(day.start,{update(i,day.copy(start=it))},"С",!busy,Modifier.weight(1f))
                                    TimeWheelField(day.end,{update(i,day.copy(end=it))},"До",!busy,Modifier.weight(1f))
                                }
                                day.breaks.forEachIndexed{j,interval->
                                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                        TimeWheelField(interval.start,{v->update(i,day.copy(breaks=day.breaks.mapIndexed{k,b->if(k==j)b.copy(start=v) else b}))},"Перерыв с",!busy,Modifier.weight(1f))
                                        TimeWheelField(interval.end,{v->update(i,day.copy(breaks=day.breaks.mapIndexed{k,b->if(k==j)b.copy(end=v) else b}))},"До",!busy,Modifier.weight(1f))
                                        TrenTextButton(onClick={update(i,day.copy(breaks=day.breaks.filterIndexed{k,_->k!=j}))},enabled=!busy,contentPadding=PaddingValues(0.dp),modifier=Modifier.width(38.dp)){Text("×",fontSize=22.sp,color=MaterialTheme.colorScheme.error)}
                                    }
                                }
                                TrenTextButton(onClick={update(i,day.copy(breaks=day.breaks+WorkInterval()))},enabled=!busy&&day.breaks.size<6){Text("+ Перерыв")}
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
        if(discard)TrenPopupDialog(onDismissRequest={discard=false},title={Text("Не сохранять изменения?")},
            text={Text("Изменения рабочего графика будут потеряны.")},
            confirmButton={TrenTextButton(onClick={discard=false;onDismiss()}){Text("Не сохранять",color=MaterialTheme.colorScheme.error)}},
            dismissButton={TrenTextButton(onClick={discard=false}){Text("Продолжить")}})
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
    val block=MemberAction("block","Заблокировать","Клиент потеряет доступ к группе до разблокировки. Медицинская анкета и согласие будут сброшены.")
    return when(status){
        "active"->listOf(block,MemberAction("remove","Исключить из группы","Клиент потеряет доступ, но сможет вступить по новому приглашению. Медицинская анкета и согласие будут сброшены."))
        "blocked"->listOf(MemberAction("unblock","Разблокировать","Вернуть клиенту доступ к группе?"))
        "removed"->listOf(MemberAction("block","Заблокировать","Запретить повторное вступление по приглашению?"))
        else->emptyList()
    }
}
@Composable
internal fun NativeMemberDialog(backdrop:LayerBackdrop,token:String,groupId:String,member:JSONObject,foreground:Boolean,onDismiss:()->Unit,onChanged:()->Unit,onAuthFailure:()->Unit){
    if(member.getString("status")=="active"){
        NativePaymentsDialog(token,groupId,member.getString("id"),member.getString("name"),foreground,onDismiss,onAuthFailure,
            actions={layer,close->MemberStatusMenu(layer,token,groupId,member,close,onChanged,onAuthFailure)})
    }else MemberStatusMenu(backdrop,token,groupId,member,onDismiss,onChanged,onAuthFailure)
}

@Composable
private fun MemberStatusMenu(backdrop:LayerBackdrop,token:String,groupId:String,member:JSONObject,onDismiss:()->Unit,onChanged:()->Unit,onAuthFailure:()->Unit){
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
    fun cancel(){
        if(busy)return
        if(action!=null){action=null;error=null}else onDismiss()
    }
    GroupGlassPopup(backdrop,member.getString("name"),::cancel){
        val chosen=action
        if(chosen==null){
            Text("Действия относятся только к этой группе.",fontSize=14.sp)
            memberActions(member.getString("status")).forEach{option->
                ShellButton(option.label,{action=option;error=null},enabled=!busy,danger=option.action!="unblock",primary=option.action=="unblock")
            }
        }else{
            Text(chosen.explanation)
            ShellButton("Подтвердить",{confirm(chosen)},enabled=!busy,danger=chosen.action!="unblock",primary=chosen.action=="unblock")
        }
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
        error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
        ShellButton("Отмена",::cancel,enabled=!busy)
    }
}
