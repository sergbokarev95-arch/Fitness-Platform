package ru.trenday.app

import androidx.compose.foundation.background
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun trainingLabel(value:String)=if(value=="personal")"Персональная" else "Обычная"

@Composable
private fun RequestCard(content:@Composable ColumnScope.()->Unit){
    dev.appleuikit.glass.GlassCard(LocalTrenGlassTheme.current,contentPadding=PaddingValues(14.dp),spacing=8.dp,content=content)
}

@Composable
private fun RequestSummary(response:JSONObject?){
    val muted=MaterialTheme.colorScheme.onSurfaceVariant
    if(response==null){Text("Не ответил",color=muted,fontSize=TrenDesignTokens.typeCaption.sp);return}
    if(response.getBoolean("noTraining")){Text("Не тренируется на этой неделе",color=muted,fontSize=TrenDesignTokens.typeCaption.sp);return}
    val selections=response.getJSONObject("selections")
    Text(trainingLabel(response.getString("trainingType"))+" · "+selections.length()+" дн.",color=muted,fontSize=TrenDesignTokens.typeCaption.sp)
    selections.keys().asSequence().sorted().forEach{date->
        val times=selections.getJSONArray(date)
        Text(TrenCalendarText.day(LocalDate.parse(date))+": "+(0 until times.length()).joinToString(", "){times.getString(it)},fontSize=TrenDesignTokens.typeCaption.sp)
    }
}

@Composable
private fun RequestHistory(token:String,groupId:String,week:LocalDate,clientId:String?,revision:Int,enabled:Boolean,foreground:Boolean,onAuthFailure:()->Unit){
    // Local to the card and cleared on navigation, new submission, offline or background.
    if(!foreground)return
    key(token,groupId,week,clientId,revision,enabled){
        val scope=rememberCoroutineScope()
        var page by remember{mutableStateOf<JSONObject?>(null)}
        var cursor by remember{mutableStateOf<Int?>(null)}
        var loading by remember{mutableStateOf(false)}
        var error by remember{mutableStateOf<String?>(null)}
        fun load(before:Int?){
            if(!enabled||loading)return
            loading=true;error=null
            scope.launch{
                try{
                    val data=withContext(Dispatchers.IO){NativeApi.requestHistory(token,groupId,week,clientId,before)}
                    page=data;cursor=before
                }catch(e:CancellationException){throw e}
                catch(e:Exception){
                    page=null
                    error="Не удалось загрузить историю. Обнови данные и повтори."
                    if((e as? NativeFailure)?.status in listOf(401,403,404)||e is java.io.IOException)onAuthFailure()
                }finally{loading=false}
            }
        }
        ShellButton(if(page!=null)"Скрыть историю" else "История заявки",{
            if(page!=null){page=null;cursor=null;error=null}else load(null)
        },enabled=enabled&&!loading)
        if(loading)Text("Загрузка истории…",fontSize=TrenDesignTokens.typeCaption.sp)
        error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=TrenDesignTokens.typeCaption.sp)}
        page?.let{data->
            val items=data.getJSONArray("items").objects()
            if(items.isEmpty())Text("История пуста.",fontSize=TrenDesignTokens.typeCaption.sp)
            val zone=data.optString("timezone")
            items.forEach{item->
                Column(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    Text("Версия "+item.getInt("revision"),fontWeight=FontWeight.Medium)
                    val stamp=runCatching{OffsetDateTime.parse(item.getString("submittedAt")).atZoneSameInstant(ZoneId.of(zone)).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))+" · "+zone}.getOrDefault(item.getString("submittedAt"))
                    Text(stamp,fontSize=TrenDesignTokens.typeCaption.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    RequestSummary(item)
                }
            }
            if(!data.isNull("next"))ShellButton("Более ранние версии",{load(data.getInt("next"))},enabled=enabled&&!loading)
            if(cursor!=null)ShellButton("К последним версиям",{load(null)},enabled=enabled&&!loading)
        }
    }
}

@Composable
internal fun NativeRequestsPanel(token:String,groupId:String,dark:Boolean,foreground:Boolean,state:NativeRequestsState,scope:CoroutineScope,
    onAuthFailure:()->Unit,onChanged:()->Unit,offline:Boolean=false,diaryDate:String?=null,onDiary:(LocalDate)->Unit){
    val scheme=MaterialTheme.colorScheme
    val brand=Color(if(dark)TrenDesignTokens.nightAccent else TrenDesignTokens.dayAccent)
    val onBrand=Color(if(dark)TrenDesignTokens.nightOnAccent else TrenDesignTokens.dayOnAccent)
    var expanded by remember(groupId,state.week){mutableStateOf(false)}
    val green=Color(if(dark)TrenDesignTokens.nightOccupied else TrenDesignTokens.dayOccupied)
    fun failure(e:Exception){
        val status=(e as? NativeFailure)?.status
        if(status==401||status==403||status==404){
            state.clear();onAuthFailure()
        }
        state.error=when(status){
            400->"Проверь выбранные дни и время. Некоторые варианты могли стать недоступны."
            401->"Сессия истекла."
            403,404->"Группа или действие недоступны."
            409->"Сбор завершён, заявка изменена на другом устройстве или операция недоступна. Обнови данные."
            429->"Достигнут лимит изменений."
            else->"Сервер не подтвердил операцию. Проверь интернет и актуальные данные перед повтором."
        }
    }
    suspend fun fetch(week:LocalDate?){
        val data=withContext(Dispatchers.IO){NativeApi.requests(token,groupId,week)}
        state.accept(data)
    }
    fun load(week:LocalDate?=state.week,discard:Boolean=false){
        if(offline||state.busy||state.dirty&&!discard)return
        if(discard)state.draft=state.initial
        state.busy=true;state.error=null;state.note=null
        scope.launch{
            try{fetch(week)}catch(e:CancellationException){throw e}
            catch(e:Exception){failure(e);if(e is java.io.IOException||(e as? NativeFailure)?.status?.let{it>=500}==true)onAuthFailure()}finally{state.busy=false}
        }
    }
    fun mutate(message:String?,goTo:LocalDate?=null,action:suspend ()->Unit){
        if(offline||state.busy)return
        state.busy=true;state.error=null;state.note=null
        scope.launch{
            try{
                action()
                if(goTo!=null){
                    state.busy=false
                    onDiary(goTo)
                    return@launch
                }
                onChanged()
                if(message!=null)state.note=message
                try{fetch(state.week)}catch(e:CancellationException){throw e}
                catch(e:Exception){
                    failure(e)
                    if(state.data!=null)state.error="Изменение принято сервером, но не удалось обновить экран. Нажми «Обновить»."
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){failure(e);if(e is java.io.IOException||(e as? NativeFailure)?.status?.let{it>=500}==true)onAuthFailure()}finally{state.busy=false}
        }
    }
    LaunchedEffect(foreground,token,groupId,offline){

        if(diaryDate==null&&!offline&&foreground&&!state.dirty&&!state.busy)load()
    }
    LaunchedEffect(foreground,token,groupId,offline,state.week,state.data?.optString("state")){
        if(foreground&&!offline&&state.data?.optString("role")=="trainer"&&state.data?.optString("state")=="open"){
            while(true){
                kotlinx.coroutines.delay(30000)
                if(!state.busy&&!state.dirty)load()
            }
        }
    }
    val data=state.data
    Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
        if(data==null){
            RequestCard{
                Text(if(offline)"Нет сохранённых заявок." else if(state.busy)"Загрузка заявок…" else "Заявки не загружены")
                if(!offline&&!state.busy)ShellButton("Повторить",{load()},primary=true)
            }
        }else{
            val week=LocalDate.parse(data.getString("week"))
            val weekText=data.getString("week")
            val collection=data.getString("state")
            val trainer=data.getString("role")=="trainer"
            if(diaryDate==null)Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
                TrenIconButton(R.drawable.ic_chevron_left,"Предыдущая неделя",{load(week.minusWeeks(1))},enabled=!state.busy&&!offline&&!state.dirty)
                Text(TrenCalendarText.week(week),modifier=Modifier.weight(1f),fontSize=TrenDesignTokens.typeBody.sp,fontWeight=FontWeight.Medium,textAlign=TextAlign.Center)
                TrenIconButton(R.drawable.ic_chevron_right,"Следующая неделя",{load(week.plusWeeks(1))},enabled=!state.busy&&!offline&&!state.dirty)
            }
            if(!trainer&&diaryDate==null){
                NativeWeekArchiveButton(token,groupId,"requests",week,foreground,!offline&&!state.busy&&!state.dirty,onAuthFailure){chosen->load(chosen)}
                ShellButton("Обновить",{load()},enabled=!state.busy&&!offline&&!state.dirty)
            }
            if(trainer){
                val monday=LocalDate.now(ZoneId.of(data.getString("timezone"))).with(java.time.DayOfWeek.MONDAY)
                val enabled=!state.busy&&!offline
                val clients=data.getJSONArray("clients").objects()
                val total=clients.count{!it.optBoolean("excluded")}
                val answered=clients.count{it.optJSONObject("response")!=null}
                val done=data.optJSONObject("draft")!=null
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    for(i in 0..1){
                        val target=monday.plusWeeks(i.toLong())
                        Box(Modifier.weight(1f)){
                            val selected=target==week
                            CompositionLocalProvider(LocalTrenStandaloneAction provides true){
                                ShellButton(if(i==0)"Эта неделя" else "Следующая",{if(!selected)load(target)},enabled=enabled,primary=selected)
                            }
                        }
                    }
                }
                if(state.error!=null)ShellButton("Обновить",{load()},enabled=enabled)
                RequestCard{
                    if(done){
                        Text(if(data.optJSONObject("publication")?.optString("state")=="published")"Неделя утверждена" else "Расписание составлено",fontWeight=FontWeight.Medium)
                        TrenNavigationRow("Перейти в дневник",{onDiary(week)},enabled=enabled)

                    }else if(collection=="not_open"){
                        if(data.optBoolean("canOpen"))ShellButton("Открыть сбор заявок",{mutate("Сбор открыт."){withContext(Dispatchers.IO){NativeApi.changeCollection(token,groupId,weekText,true)}}},enabled=enabled,primary=true)
                        else Text(if(data.optBoolean("configured"))"Выбери текущую или будущую неделю." else "Сначала настрой рабочий график.",fontSize=TrenDesignTokens.typeCaption.sp)
                    }else{
                        val fraction=if(total==0)0f else answered.toFloat()/total
                        Row(Modifier.fillMaxWidth()){
                            Text("Ответили $answered из $total",Modifier.weight(1f),fontWeight=FontWeight.Medium)
                            Text("${(fraction*100).toInt()}%",fontWeight=FontWeight.Medium)
                        }
                        Box(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(50)).background(scheme.onSurface.copy(alpha=0.09f))){
                            Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(green))
                        }
                        val ready=collection=="closed"||answered==total
                        if(!ready)Text("Дождись ответа или исключи клиента из этой недели.",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                        else Text("Проверь расписание в дневнике перед утверждением.",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                        ShellButton("Составить расписание",{
                            mutate(null,week){
                                val body=JSONObject().put("week",weekText).put("revision",0).put("capacity",3)
                                    .put("windowDuration",60).put("personalDays",org.json.JSONArray()).put("finishCollection",true)
                                val draft=withContext(Dispatchers.IO){NativeApi.generateSchedule(token,groupId,body)}
                                state.data=JSONObject(data.toString()).put("draft",draft).put("state","closed")
                                expanded=false
                            }
                        },enabled=enabled&&ready,primary=true)
                    }
                }
                if(done)CompositionLocalProvider(LocalTrenStandaloneAction provides true){TrenDisclosureButton(if(expanded)"Свернуть ответы" else "Показать ответы · $answered из $total",expanded,{expanded=!expanded})}
                androidx.compose.animation.AnimatedVisibility(visible=collection!="not_open"&&(!done||expanded),
                    enter=expandVertically(expandFrom=Alignment.Top)+fadeIn(),exit=shrinkVertically(shrinkTowards=Alignment.Top)+fadeOut()){
                    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                    for(client in clients.sortedBy{it.optBoolean("excluded")||it.optJSONObject("response")!=null}){
                    val id=client.getString("id")
                    val response=client.optJSONObject("response")
                    val excluded=client.optBoolean("excluded")
                    RequestCard{
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            Text(client.getString("name"),Modifier.weight(1f),fontWeight=FontWeight.Medium)
                            if(!excluded)Box(Modifier.size(10.dp).background(if(response!=null)green else scheme.error,androidx.compose.foundation.shape.CircleShape))
                        }
                        if(excluded)Text("Исключён из этой недели",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                        else RequestSummary(response)
                        if(collection=="open"&&response==null){
                            val previous=client.optString("reminderId")
                            if((client.optBoolean("canRemind")||previous.isNotBlank())&&!excluded)ShellButton(if(previous.isBlank())"Уведомить" else "Уведомить повторно",{
                                mutate(null){
                                    val n=withContext(Dispatchers.IO){NativeApi.remindRequests(token,groupId,weekText,id,previous)}
                                    state.note=if(n>0)"Напоминание создано." else "Напоминание уже не требуется."
                                }
                            },enabled=enabled,primary=true)
                            ShellButton(if(excluded)"Вернуть в неделю" else "Исключить из недели",{
                                mutate(null){withContext(Dispatchers.IO){NativeApi.excludeRequest(token,groupId,weekText,id,!excluded)}}
                            },enabled=enabled)
                        }
                    }
                }
                    }
                }
                if(clients.isEmpty())Text("В группе пока нет клиентов.",color=scheme.onSurfaceVariant)
            }else if(collection!="open"){
                RequestCard{
                    Text(if(collection=="closed")"Приём заявок завершён." else "Тренер ещё не открыл сбор на эту неделю.")
                    data.optJSONObject("response")?.let{RequestSummary(it);RequestHistory(token,groupId,week,null,it.getInt("revision"),!offline&&!state.busy,foreground,onAuthFailure)}
                }
            }else{
                if(diaryDate==null)Text("Заявка на неделю",fontSize=TrenDesignTokens.typeBody.sp,fontWeight=FontWeight.Medium)
                Text(trainingLabel(data.getString("trainingType"))+" тренировка · "+data.getInt("duration")+" мин",fontWeight=FontWeight.Medium)
                Text("Несколько вариантов в день — одна тренировка. Время группы · ${data.optString("timezone")}",color=scheme.onSurfaceVariant,fontSize=TrenDesignTokens.typeCaption.sp)
                RequestCard{
                    Row(verticalAlignment=Alignment.CenterVertically){
                        Text("Не тренируюсь на этой неделе",modifier=Modifier.weight(1f),fontSize=TrenDesignTokens.typeCaption.sp)
                        TrenSwitch(state.draft.skip,dark,{state.draft=state.draft.copy(skip=it)},enabled=!state.busy&&!offline,label="Не тренируюсь на этой неделе")
                    }
                }
                if(!state.draft.skip){
                    val days=data.getJSONArray("days").objects()
                    if(diaryDate==null)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                        days.forEach{d->
                            val date=d.getString("date")
                            val local=LocalDate.parse(date)
                            val chosen=date==state.day
                            Surface(onClick={state.day=date},enabled=!state.busy,modifier=Modifier.weight(1f).semantics{selected=chosen},
                                color=if(chosen)brand else scheme.surface,shape=RoundedCornerShape(11.dp),
                                border=BorderStroke(1.dp,if(chosen)brand else scheme.outline)){
                                Column(Modifier.padding(vertical=5.dp),horizontalAlignment=Alignment.CenterHorizontally){
                                    Text(TrenCalendarText.shortDay(local),fontSize=TrenDesignTokens.typeCaption.sp,color=if(chosen)onBrand else scheme.onSurfaceVariant)
                                    Text(local.dayOfMonth.toString(),fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp,color=if(chosen)onBrand else scheme.onSurface)
                                    Text(if(state.draft.choices[date].orEmpty().isNotEmpty())"✓" else " ",fontSize=TrenDesignTokens.typeCaption.sp,color=if(chosen)onBrand else scheme.primary)
                                }
                            }
                        }
                    }
                    val current=days.firstOrNull{it.getString("date")==(diaryDate?:state.day)}
                    if(current!=null){
                        val date=current.getString("date")
                        val available=current.getJSONArray("slots").objects().map{it.getString("start")}.toSet()
                        val selected=state.draft.choices[date].orEmpty()
                        val all=(available+selected).sorted()
                        Text(TrenCalendarText.day(LocalDate.parse(date)),fontWeight=FontWeight.Medium)
                        if(all.isEmpty())Text("Нет доступных вариантов.",color=scheme.onSurfaceVariant)
                        all.chunked(4).forEach{row->
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                row.forEach{time->
                                    val checked=time in selected
                                    val outdated=time !in available
                                    Surface(onClick={state.draft=state.draft.toggle(date,time,!outdated)},enabled=!state.busy&&!offline,
                                        modifier=Modifier.weight(1f).heightIn(min=44.dp).semantics{this.selected=checked},
                                        color=if(checked&&!outdated)brand else scheme.surface,
                                        border=BorderStroke(1.dp,if(outdated)scheme.error else if(checked)brand else scheme.outline),
                                        shape=RoundedCornerShape(TrenDesignTokens.buttonRadius.dp)){
                                        Column(Modifier.padding(vertical=8.dp),horizontalAlignment=Alignment.CenterHorizontally){
                                            Text(time,fontSize=TrenDesignTokens.typeCaption.sp,fontWeight=FontWeight.Medium,color=if(outdated)scheme.error else if(checked)onBrand else scheme.onSurface)
                                            if(outdated)Text("Убрать",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.error)
                                        }
                                    }
                                }
                                repeat(4-row.size){Spacer(Modifier.weight(1f))}
                            }
                        }
                    }
                    Text("Выбрано дней: "+state.draft.choices.count{it.value.isNotEmpty()},color=scheme.onSurfaceVariant,fontSize=TrenDesignTokens.typeCaption.sp)
                }
                if(diaryDate==null&&!state.dirty)data.optJSONObject("response")?.let{RequestHistory(token,groupId,week,null,it.getInt("revision"),!offline&&!state.busy,foreground,onAuthFailure)}
                val existing=data.optJSONObject("response")!=null
                if(existing||state.dirty)Text(if(state.dirty)"Есть несохранённые изменения." else "Заявка отправлена. Можно изменить до закрытия сбора.",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                if(state.dirty)ShellButton(if(existing)"Сохранить изменения" else "Отправить заявку",{
                    val body=state.draft.body(weekText)
                    mutate("Заявка сохранена.") {
                        val response=withContext(Dispatchers.IO){NativeApi.submitRequest(token,groupId,body)}
                        // Retain the acknowledged revision even if the follow-up GET fails.
                        state.initial=RequestDraft.from(response);state.draft=state.initial
                        state.data=JSONObject(data.toString()).put("response",response)
                    }
                },enabled=state.dirty&&!state.busy&&!offline&&(state.draft.skip||state.draft.choices.values.any{it.isNotEmpty()}),primary=true)
                if(state.dirty)ShellButton("Отменить изменения",{if(offline)state.draft=state.initial else load(discard=true)},enabled=!state.busy)
            }
        }
        if(state.busy)ClientLoading(true)
        state.error?.let{Text(it,color=scheme.error,fontSize=TrenDesignTokens.typeCaption.sp)}
        state.note?.let{Text(it,color=scheme.primary,fontSize=TrenDesignTokens.typeCaption.sp)}
    }
}

