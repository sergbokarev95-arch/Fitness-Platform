package ru.trenday.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

private data class EditTarget(val calendar:JSONObject,val index:Int,val day:String)
private fun titleFor(kind:String)=when(kind){"window"->"Личная тренировка тренера";"personal"->"Персональная";else->"Обычная"}
private fun sessionNames(s:JSONObject)=s.getJSONArray("members").objects().joinToString(", "){it.getString("name")}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NativeDraftDay(calendar:JSONObject,day:JSONObject,showFree:Boolean,token:String,groupId:String,offline:Boolean,scope:CoroutineScope,
    onAuthFailure:()->Unit,drag:MemberDrag,reviewPrompt:Boolean,consumePrompt:()->Unit,onBreak:(JSONObject)->Unit,onPublicationChanged:(JSONObject)->Unit,onAttendanceChanged:(String,JSONObject)->Unit,onChanged:(JSONObject)->Unit){
    val draft=calendar.getJSONObject("draft")
    val publication=calendar.optJSONObject("publication")
    val published=publication?.optString("state")=="published"
    val date=day.getString("date")
    val scheme=MaterialTheme.colorScheme
    var target by remember(groupId,calendar.getString("week")){mutableStateOf<EditTarget?>(null)}
    var publicationTarget by remember{mutableStateOf<JSONObject?>(null)}
    var amendTarget by remember(groupId,calendar.getString("week")){mutableStateOf<EditTarget?>(null)}
    var moveTarget by remember(groupId,calendar.getString("week")){mutableStateOf<EditTarget?>(null)}
    var attendanceTarget by remember(groupId,calendar.getString("week")){mutableStateOf<EditTarget?>(null)}
    val week=calendar.getString("week")
    val review=calendar.optJSONObject("review")
    val ready=review?.optBoolean("ready")==true&&review.optInt("revision")==draft.getInt("revision")
    LaunchedEffect(reviewPrompt,ready){
        if(reviewPrompt){
            if(ready&&!published)publicationTarget=calendar
            consumePrompt()
        }
    }
    var slotMenu by remember(groupId,week,date,published,draft.getInt("revision"),offline){mutableStateOf<IndexedValue<JSONObject>?>(null)}
    var personMenu by remember(groupId,week,date,published,draft.getInt("revision"),offline){mutableStateOf<JSONObject?>(null)}
    var payment by remember(groupId,week,date,offline){mutableStateOf<JSONObject?>(null)}
    var waitingId by remember(groupId,week,date,published,draft.getInt("revision"),offline){mutableStateOf<String?>(null)}
    var attendanceId by remember{mutableStateOf<String?>(null)}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    LaunchedEffect(offline,published){if(offline||published){target=null};if(offline||!published){amendTarget=null;attendanceTarget=null};publicationTarget=null;moveTarget=null}
    fun save(body:JSONObject){
        if(offline||busy||published)return
        busy=true;error=null
        scope.launch{
            try{
                val result=withContext(Dispatchers.IO){NativeApi.editSchedule(token,groupId,body)}
                slotMenu=null;waitingId=null;target=null;moveTarget=null;onChanged(result)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                val failure=e as? NativeFailure
                error=failure?.detail?.takeIf{it.isNotBlank()}?:when(failure?.status){
                    401,403,404->"Доступ изменился. Обнови данные."
                    409->"Конфликт расписания или устаревшая версия."
                    else->"Изменение не подтверждено сервером."
                }
                if(failure?.status in listOf(401,403,404)||e is java.io.IOException||failure?.status?.let{it>=500}==true)onAuthFailure()
            }finally{busy=false}
        }
    }
    fun changePublication(snapshot:JSONObject,withdraw:Boolean){
        if(offline||busy)return
        val confirmedDraft=snapshot.getJSONObject("draft")
        val confirmedPublication=snapshot.optJSONObject("publication")
        busy=true;error=null
        val body=JSONObject().put("week",snapshot.getString("week")).put("publicationRevision",confirmedPublication?.optInt("revision")?:0)
        if(!withdraw)body.put("reviewDays",true).put("revision",confirmedDraft.getInt("revision")).put("acceptIncomplete",confirmedDraft.getJSONArray("unassigned").length()>0||confirmedDraft.getJSONArray("missingWindows").length()>0)
        scope.launch{
            try{
                val result=withContext(Dispatchers.IO){if(withdraw)NativeApi.withdrawSchedule(token,groupId,body) else NativeApi.publishSchedule(token,groupId,body)}
                publicationTarget=null;onPublicationChanged(result)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                val failure=e as? NativeFailure
                error=failure?.detail?.takeIf{it.isNotBlank()}?:"Не удалось подтвердить изменение недели. Обнови дневник."
                if(failure?.status in listOf(401,403,404)||e is java.io.IOException||failure?.status?.let{it>=500}==true)onAuthFailure()
            }finally{busy=false}
        }
    }
    fun amend(snapshot:JSONObject,body:JSONObject){
        if(offline||busy||!published)return
        busy=true;error=null
        scope.launch{
            try{
                val result=withContext(Dispatchers.IO){NativeApi.amendSchedule(token,groupId,body.put("week",snapshot.getString("week")).put("publicationRevision",snapshot.getJSONObject("publication").getInt("revision")))}
                slotMenu=null;amendTarget=null;moveTarget=null;onPublicationChanged(result)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                val failure=e as? NativeFailure
                error=failure?.detail?.takeIf{it.isNotBlank()}?:"Изменение не подтверждено сервером. Обнови календарь."
                if(failure?.status in listOf(401,403,404)||e is java.io.IOException||failure?.status?.let{it>=500}==true)onAuthFailure()
            }finally{busy=false}
        }
    }
    fun mark(snapshot:JSONObject,session:JSONObject,marks:JSONObject,statuses:JSONObject,charges:JSONObject){
        if(offline||busy||!published)return
        busy=true;error=null
        val body=JSONObject().put("week",snapshot.getString("week")).put("sessionId",session.getString("id"))
            .put("publicationRevision",snapshot.getJSONObject("publication").getInt("revision"))
            .put("revision",marks.getInt("revision")).put("statuses",statuses).put("charges",charges)
        scope.launch{
            try{
                val result=withContext(Dispatchers.IO){NativeApi.markAttendance(token,groupId,body)}
                attendanceTarget=null;onAttendanceChanged(session.getString("id"),result.getJSONObject("attendance"))
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                val failure=e as? NativeFailure
                error=failure?.detail?.takeIf{it.isNotBlank()}?:"Сохранение не подтверждено. Обнови календарь."
                if(failure?.status in listOf(401,403,404)||e is java.io.IOException||failure?.status?.let{it>=500}==true){attendanceTarget=null;onAuthFailure()}
            }finally{busy=false}
        }
    }
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        if(!published&&review!=null&&!ready){
            val remaining=review.getJSONArray("required").length()-review.getJSONArray("saved").length()
            Text("Проверь дни с красной точкой · осталось $remaining",fontSize=13.sp,color=scheme.onSurfaceVariant)
        }
        val source=if(published)calendar.optJSONArray("publishedSessions")?:draft.getJSONArray("sessions") else draft.getJSONArray("sessions")
        val rows=source.objects().withIndex().filter{it.value.getString("date")==date}
        payment?.let{person->
            NativePaymentsDialog(token,groupId,person.getString("id"),person.getString("name"),true,{payment=null},onAuthFailure)
        }
        slotMenu?.let{entry->
            val s=entry.value
            val index=entry.index
            val member=personMenu
            val edit=EditTarget(calendar,index,date)
            val marks=calendar.optJSONObject("attendance")?.optJSONObject(s.optString("id"))?.optJSONArray("editableMembers")
            val markable=marks!=null&&(0 until marks.length()).any{member==null||marks.getString(it)==member.optString("id")}
            fun submit(operation:String,id:String,dayText:String=date,time:String=s.getString("start")){
                val body=JSONObject().put("week",week).put("date",dayText).put("start",time)
                if(published){
                    body.put("operation",operation).put("memberId",id)
                    if(index>=0)body.put("sessionId",s.getString("id"))
                    amend(calendar,body)
                }else{
                    val action=when(operation){"cancel"->"removeMember";"move"->"moveMember";else->operation}
                    save(body.put("revision",draft.getInt("revision")).put("index",index).put("operation",action)
                        .put("members",JSONArray().put(id)).put("trainingType","personal"))
                }
            }
            val available=if(index<0&&!published)availableApplicants(s,rows.map{it.value}) else emptyList()
            var selectedIds by remember(entry){mutableStateOf(emptySet<String>())}
            var mode by remember(entry,member){mutableStateOf("")}
            var chosen by remember(entry,member){mutableStateOf<JSONObject?>(null)}
            var destination by remember(entry,member){mutableStateOf<Pair<String,String>?>(null)}
            fun dismiss(){if(!busy){slotMenu=null;personMenu=null;error=null}}
            TrenPopupDialog(onDismissRequest={dismiss()},title={Text(member?.optString("name")?:if(index<0)"Свободное время" else "Тренировка")},
                text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp)){
                    Text(TrenCalendarText.day(LocalDate.parse(date))+" · "+s.getString("start")+"–"+s.getString("end"),fontSize=14.sp)
                    when{
                        mode=="regular"->{
                            val limit=draft.getInt("capacity")
                            Text("Клиенты на это время · до $limit")
                            for(p in available){
                                val id=p.getString("id")
                                ShellButton(p.getString("name"),{
                                    selectedIds=if(id in selectedIds)selectedIds-id else selectedIds+id
                                },enabled=!busy&&(id in selectedIds||selectedIds.size<limit),primary=id in selectedIds)
                            }
                            ShellButton("Сохранить",{
                                save(JSONObject().put("week",week).put("revision",draft.getInt("revision"))
                                    .put("operation","add").put("trainingType","regular").put("date",date)
                                    .put("start",s.getString("start")).put("members",JSONArray(selectedIds.toList())))
                            },enabled=!busy&&selectedIds.isNotEmpty(),primary=true)
                        }
                        mode=="personal"->{
                            val clients=calendar.optJSONArray("personalClients")?.objects().orEmpty().filter{p->
                                rows.none{(_,r)->r.getJSONArray("members").objects().any{it.getString("id")==p.getString("id")}}
                            }
                            if(clients.isEmpty())Text("Нет доступных клиентов на этот день.")
                            for(p in clients)ShellButton(p.getString("name"),{chosen=p},enabled=!busy,primary=chosen===p)
                            Text(if(published)"Клиент получит уведомление. Оплата отдельно." else "Оплата отдельно. Клиент увидит занятие после утверждения.",fontSize=13.sp)
                            ShellButton("Сохранить",{chosen?.let{submit("addPersonal",it.getString("id"))}},enabled=!busy&&chosen!=null,primary=true)
                        }
                        mode=="cancel"&&member!=null->{
                            Text(if(published)"Отменить занятие только для этого клиента? Списания не будет." else "Убрать клиента из этого времени? Его заявка останется в списке нераспределённых.")
                            ShellButton("Отменить тренировку",{submit("cancel",member.getString("id"))},enabled=!busy,danger=true)
                        }
                        mode=="move"&&member!=null->{
                            val id=member.getString("id")
                            val choices=memberDestinations(calendar,source.objects(),index,id)
                            if(choices.isEmpty())Text("Нет других доступных вариантов на этой неделе.")
                            for((d,t) in choices)ShellButton(TrenCalendarText.day(LocalDate.parse(d))+" · "+t,{destination=d to t},enabled=!busy,primary=destination==(d to t))
                            ShellButton("Сохранить перенос",{destination?.let{submit("move",id,it.first,it.second)}},enabled=!busy&&destination!=null,primary=true)
                        }
                        member!=null->{
                            if(!published||s.optLong("a")>System.currentTimeMillis()/60000){
                                ShellButton("Перенести тренировку",{mode="move"},enabled=!busy)
                                ShellButton("Отменить тренировку",{mode="cancel"},enabled=!busy,danger=true)
                            }
                            if(markable)ShellButton("Посещение и списание",{attendanceId=member.getString("id");dismiss();attendanceTarget=edit},enabled=!busy)
                            if(published)ShellButton("Записать оплату",{dismiss();payment=member},enabled=!busy)
                        }
                        index<0->{
                            if(available.isNotEmpty())ShellButton("Выбрать из заявок",{mode="regular"},enabled=!busy)
                            if(!published&&day.optJSONArray("windowSlots")?.objects().orEmpty().any{it.getString("start")==s.getString("start")})
                                ShellButton("Личное окно тренера",{
                                    save(JSONObject().put("week",week).put("revision",draft.getInt("revision"))
                                        .put("operation","add").put("trainingType","window").put("date",date)
                                        .put("start",s.getString("start")).put("members",JSONArray()))
                                },enabled=!busy)
                            if(!published)ShellButton("+ Перерыв",{dismiss();onBreak(s)},enabled=!busy)
                            ShellButton("Назначить персональную тренировку",{mode="personal"},enabled=!busy)
                        }
                        else->{
                            for(p in s.getJSONArray("members").objects())ShellButton(p.getString("name"),{personMenu=p},enabled=!busy)
                            if(markable)ShellButton("Посещаемость",{attendanceId=null;dismiss();attendanceTarget=edit},enabled=!busy)
                            if(!published||s.optLong("a")>System.currentTimeMillis()/60000){
                                ShellButton("Изменить всё занятие",{dismiss();if(published)amendTarget=edit else target=edit},enabled=!busy)
                            }
                            if(!published)ShellButton("+ Перерыв",{dismiss();onBreak(s)},enabled=!busy)
                        }
                    }
                    if(mode.isNotEmpty()||member!=null)ShellButton("Назад",{error=null;if(mode.isNotEmpty())mode="" else personMenu=null},enabled=!busy)
                    error?.let{Text(it,color=scheme.error)}
                }},confirmButton={ShellButton("Закрыть",{dismiss()},enabled=!busy)})
        }
        val timeline=diaryTimeline(day,rows,showFree)
        if(timeline.isEmpty())Text(if(!day.optBoolean("working"))"Выходной" else "Нет назначенных тренировок.",color=scheme.onSurfaceVariant,fontSize=14.sp)
        DiaryGroup(timeline){(index,s)->
            if(index<0){
                Column(Modifier.fillMaxWidth().clickable(enabled=!busy&&!offline){error=null;slotMenu=IndexedValue(index,s)}.padding(horizontal=TrenDesignTokens.edge.dp,vertical=13.dp)){
                    SlotHeading(s,0,requests=true)
                }
                return@DiaryGroup
            }
            val marks=if(published)calendar.optJSONObject("attendance")?.optJSONObject(s.optString("id")) else null
            val markable=(marks?.optJSONArray("editableMembers")?.length()?:0)>0
            val movable=!published||(s.has("id")&&s.optLong("a")>System.currentTimeMillis()/60000)
            val editable=!offline&&!busy&&(markable||movable||published&&s.getJSONArray("members").length()>0)
            val start=s.getString("start")
            DisposableEffect(drag,start){onDispose{drag.cards.remove(start)}}
            Surface(color=scheme.surface,border=if(drag.hover==start)BorderStroke(2.dp,scheme.primary) else null,
                modifier=Modifier.fillMaxWidth().onGloballyPositioned{drag.cards[start]=it.boundsInRoot()}.combinedClickable(enabled=editable,onLongClickLabel=if(movable)"Перенести тренировку" else null,
                    onLongClick=if(movable) ({error=null;moveTarget=EditTarget(calendar,index,date)}) else null,
                    onClick={error=null;slotMenu=IndexedValue(index,s)})){
                Column(Modifier.fillMaxWidth().padding(horizontal=TrenDesignTokens.edge.dp,vertical=13.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                    val people=s.getJSONArray("members").objects()
                    SlotHeading(s,people.size)
                    if(s.optString("trainingType")=="personal")Text("Персональная",fontSize=12.sp,color=scheme.onSurfaceVariant)
                    for(person in people)key(person.getString("id"),draft.optInt("revision")){
                        val id=person.getString("id")
                        val canDrag=editable&&!published
                        MemberPill(person.getString("name"),if(canDrag)drag else null,
                            if(canDrag)memberTimes(day,draft,s,id) else emptyList(),
                            onOpen=if(editable)({error=null;slotMenu=IndexedValue(index,s);personMenu=person}) else null){time->
                            save(JSONObject().put("week",calendar.getString("week")).put("revision",draft.getInt("revision"))
                                .put("operation","moveMember").put("index",index).put("members",JSONArray().put(id)).put("start",time))
                        }
                    }
                    Column{
                        s.optJSONArray("changes")?.objects()?.lastOrNull()?.let{old->Text("Перенесено: "+old.getString("date")+" · "+old.getString("start"),fontSize=12.sp,color=scheme.onSurfaceVariant)}
                        marks?.optJSONObject("statuses")?.let{status->
                            val present=status.keys().asSequence().count{status.optString(it)=="present"}
                            Text("Посещаемость: "+status.length()+"/"+s.getJSONArray("members").length()+" · посетили "+present,fontSize=12.sp,color=scheme.onSurfaceVariant)
                        }
                    }

                }
            }
        }
        if(!offline&&rows.any{!published||(it.value.has("id")&&it.value.optLong("a")>System.currentTimeMillis()/60000)})
            Text(if(published)"Удерживай карточку для переноса." else "Потяни за ≡ или нажми на имя для переноса участника.",color=scheme.onSurfaceVariant,fontSize=12.sp)
        if(published)for(s in calendar.optJSONArray("cancelledSessions")?.objects().orEmpty().filter{it.getString("date")==date}){
            Text(s.getString("start")+" — "+s.getString("end")+" · Отменено"+if(s.getString("trainingType")!="window")" · "+sessionNames(s) else "",color=scheme.error,fontSize=13.sp)
        }
        val missing=draft.getJSONArray("unassigned").objects().filter{it.getString("date")==date}
        if(missing.isNotEmpty()){
            val past=date<calendar.getString("today")
            Text(if(past||published)"Без записи" else "Ожидают назначения",fontWeight=FontWeight.SemiBold)
            for(v in missing){
                val id=v.getString("id")
                val times=v.getJSONArray("times").let{a->(0 until a.length()).joinToString(", "){a.getString(it)}}
                val options=if(calendar.optInt("waitingRevision",-1)==draft.getInt("revision"))
                    day.optJSONArray("waiting")?.objects()?.firstOrNull{it.getString("id")==id}
                        ?.optJSONArray("choices")?.objects().orEmpty() else emptyList()
                val reason=when{
                    offline->"Для записи нужен интернет."
                    past->"День прошёл. Записать задним числом нельзя."
                    published&&publication?.optBoolean("canWithdraw")==true->"Чтобы назначить время, верни неделю в черновик."
                    published->"Неделя утверждена, занятия уже начались."
                    options.isEmpty()->"Обнови дневник, чтобы проверить время."
                    options.all{it.has("reason")}->"Нет доступного времени из заявки."
                    else->null
                }
                Surface(onClick={error=null;waitingId=id},enabled=!offline&&!busy,modifier=Modifier.fillMaxWidth(),
                    shape=RoundedCornerShape(16.dp),color=scheme.surfaceVariant){
                    Row(Modifier.padding(horizontal=14.dp,vertical=11.dp),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                            Text(v.getString("name"),fontSize=16.sp,fontWeight=FontWeight.SemiBold)
                            Text(times,fontSize=14.sp,color=scheme.onSurfaceVariant)
                        }
                        Text(if(offline)"Офлайн" else if(reason==null)"Назначить" else "Подробнее",fontSize=14.sp,color=scheme.error)
                    }
                }
                if(waitingId==id){
                    fun closeWaiting(){if(!busy){waitingId=null;error=null}}
                    CalendarPopup({closeWaiting()}){
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                            Text(v.getString("name"),fontWeight=FontWeight.SemiBold,fontSize=20.sp)
                            Text(TrenCalendarText.day(LocalDate.parse(date)),fontSize=15.sp,color=scheme.onSurfaceVariant)
                            Text(reason?:"Выбери время из заявки",fontSize=16.sp)
                            if(!past&&!published){
                                var selected by remember(id){mutableStateOf<String?>(null)}
                                for(option in options){
                                    val start=option.getString("start")
                                    val label=waitingLabel(option,draft)
                                    if(option.has("reason"))Text(label,color=scheme.onSurfaceVariant,fontSize=15.sp)
                                    else ShellButton(label,{selected=start},enabled=!busy,primary=selected==start)
                                }
                                val chosen=options.firstOrNull{it.getString("start")==selected&&!it.has("reason")}
                                if(reason==null)ShellButton("Записать"+(selected?.let{" на $it"}?:""),{
                                    chosen?.let{save(waitingEdit(week,draft,date,id,it))}
                                },enabled=!busy&&chosen!=null,primary=true)
                            }else if(!past&&publication?.optBoolean("canWithdraw")==true){
                                ShellButton("Вернуть неделю в черновик",{closeWaiting();publicationTarget=calendar},enabled=!busy)
                            }
                            error?.let{Text(it,color=scheme.error)}
                            ShellButton(if(reason==null)"Отмена" else "Закрыть",{closeWaiting()},enabled=!busy,danger=true)
                        }
                    }
                }
            }
        }
        if(draft.getJSONArray("missingWindows").let{a->(0 until a.length()).any{a.getString(it)==date}})
            Text("Личное окно не распределено.",color=scheme.error,fontSize=13.sp)
        if(published){
            if(publication?.optBoolean("canWithdraw")==true)ShellButton("Вернуть неделю в черновик",{error=null;publicationTarget=calendar},enabled=!offline&&!busy,danger=true)
            else Text("Начавшиеся занятия защищены. Будущие можно переносить или отменять.",fontSize=12.sp,color=scheme.onSurfaceVariant)
        }else{
            if(ready)ShellButton("Утвердить неделю",{error=null;publicationTarget=calendar},enabled=!offline&&!busy,primary=true)
        }
        if(waitingId==null&&slotMenu==null&&error!=null&&target==null&&publicationTarget==null&&amendTarget==null&&moveTarget==null&&attendanceTarget==null)Text(error.orEmpty(),color=scheme.error,fontSize=13.sp)
    }
    publicationTarget?.takeUnless{offline}?.let{confirmed->
        val withdrawing=confirmed.optJSONObject("publication")?.optString("state")=="published"
        val prompt=weekPrompt(confirmed.getJSONObject("draft"),withdrawing)
        fun dismissWeek(){if(!busy){publicationTarget=null;error=null}}
        CalendarPopup({dismissWeek()}){
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Text(prompt.title,fontWeight=FontWeight.SemiBold,fontSize=20.sp,lineHeight=24.sp)
                Text(TrenCalendarText.week(LocalDate.parse(confirmed.getString("week"))),color=scheme.onSurfaceVariant,fontSize=15.sp)
                Text(prompt.message,fontSize=16.sp,lineHeight=21.sp)
                if(prompt.warning.isNotEmpty())Text(prompt.warning,color=scheme.error,fontSize=15.sp,lineHeight=20.sp)
                error?.let{Text(it,color=scheme.error)}
                ShellButton(if(busy)"Сохранение…" else prompt.action,{changePublication(confirmed,withdrawing)},enabled=!busy,primary=true)
                ShellButton("Отмена",{dismissWeek()},enabled=!busy,danger=true)
            }
        }
    }
    attendanceTarget?.takeUnless{offline||!published}?.let{edit->
        val session=edit.calendar.getJSONArray("publishedSessions").getJSONObject(edit.index)
        val marks=edit.calendar.getJSONObject("attendance").getJSONObject(session.getString("id"))
        NativeAttendanceDialog(session,marks,busy,error,{if(!busy){attendanceTarget=null;error=null}},attendanceId){statuses,charges->mark(edit.calendar,session,marks,statuses,charges)}
    }
    moveTarget?.takeUnless{offline}?.let{edit->
        ScheduleMoveDialog(edit.calendar,edit.index,busy,error,{if(!busy){moveTarget=null;error=null}}){body->
            if(published)amend(edit.calendar,body) else save(body)
        }
    }
    amendTarget?.takeUnless{offline||!published}?.let{edit->
        PublishedAmendDialog(edit.calendar,edit.index,busy,error,{if(!busy){amendTarget=null;error=null}}){body->amend(edit.calendar,body)}
    }
    target?.takeUnless{offline||published}?.let{edit->
        DraftEditorDialog(edit.calendar,edit.index,edit.day,busy,error,{if(!busy){target=null;error=null}},{save(it)})
    }
}

@Composable
private fun DraftEditorDialog(calendar:JSONObject,index:Int,initialDay:String,busy:Boolean,error:String?,onDismiss:()->Unit,onSave:(JSONObject)->Unit){
    val draft=calendar.getJSONObject("draft")
    val original=if(index>=0)draft.getJSONArray("sessions").getJSONObject(index) else null
    val days=calendar.getJSONArray("days").objects()
    var date by remember{mutableStateOf(original?.getString("date")?:initialDay)}
    var kind by remember{mutableStateOf(original?.getString("trainingType")?:"regular")}
    var start by remember{mutableStateOf(original?.getString("start")?:"")}
    var selected by remember{mutableStateOf(original?.getJSONArray("members")?.objects()?.map{it.getString("id")}?.toSet().orEmpty())}
    var remove by remember{mutableStateOf(false)}
    var regroup by remember{mutableStateOf("")}
    var mergeTarget by remember{mutableStateOf(-1)}
    var swapTarget by remember{mutableStateOf(-1)}
    var splitMember by remember{mutableStateOf("")}
    var splitStart by remember{mutableStateOf("")}
    val originalMembers=original?.getJSONArray("members")?.objects().orEmpty()
    val sessions=draft.getJSONArray("sessions").objects()
    val originalDay=original?.getString("date")
    val originalSlots=days.firstOrNull{it.getString("date")==originalDay}?.optJSONArray("slots")?.objects().orEmpty()
    fun eligible(slot:JSONObject?,id:String)=slot?.optJSONArray("requests")?.objects().orEmpty()
        .any{it.getString("id")==id&&it.getString("trainingType")=="regular"}
    val mergeTargets=sessions.withIndex().filter{(i,s)->
        i!=index&&s.getString("date")==originalDay&&s.getString("trainingType")=="regular"&&
            s.getJSONArray("members").length()+originalMembers.size<=draft.getInt("capacity")&&
            (originalMembers+s.getJSONArray("members").objects()).all{m->eligible(originalSlots.firstOrNull{it.getString("start")==s.getString("start")},m.getString("id"))}
    }
    fun clientTraining(session:JSONObject?)=session?.optString("trainingType") in listOf("regular","personal")
    fun fits(session:JSONObject,time:String)=session.getJSONArray("members").objects().all{m->
        originalSlots.firstOrNull{it.getString("start")==time}?.optJSONArray("requests")?.objects().orEmpty()
            .any{it.getString("id")==m.getString("id")&&it.getString("trainingType")==session.getString("trainingType")}
    }
    val swapTargets=sessions.withIndex().filter{(i,s)->
        original!=null&&i!=index&&clientTraining(original)&&clientTraining(s)&&s.getString("date")==originalDay&&
            fits(original,s.getString("start"))&&fits(s,original.getString("start"))
    }
    val splitSlots=originalSlots.filter{slot->
        originalMembers.size>1&&originalMembers.any{it.getString("id")==splitMember}&&eligible(slot,splitMember)&&
            sessions.none{s->s.getString("date")==originalDay&&slot.getString("start")<s.getString("end")&&s.getString("start")<slot.getString("end")}
    }
    val day=days.first{it.getString("date")==date}
    val slots=day.optJSONArray(if(kind=="window")"windowSlots" else "slots")?.objects().orEmpty()
        .filter{kind=="window"||it.optJSONArray("requests")?.objects().orEmpty().any{p->p.getString("trainingType")==kind}}
    val slot=slots.firstOrNull{it.getString("start")==start}
    val candidates=slot?.optJSONArray("requests")?.objects().orEmpty().filter{it.getString("trainingType")==kind}
    val limit=if(kind=="personal")1 else draft.getInt("capacity")
    val valid=slot!=null&&(kind=="window"||selected.isNotEmpty()&&selected.size<=limit&&selected.all{id->candidates.any{it.getString("id")==id}})
    fun body(operation:String)=JSONObject().put("week",calendar.getString("week")).put("revision",draft.getInt("revision"))
        .put("operation",operation).put("index",index)
    TrenPopupDialog(onDismissRequest=onDismiss,shape=RoundedCornerShape(TrenDesignTokens.dialogRadius.dp),
        title={Text(if(index<0)"Добавить тренировку" else "Изменить тренировку")},
        text={
            Column(Modifier.heightIn(max=480.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(regroup.isNotEmpty()){
                    Text(original?.getString("start").orEmpty()+" · "+originalMembers.joinToString(", "){it.getString("name")})
                    TrenTextButton(onClick={regroup=""},enabled=!busy){Text("Назад")}
                    if(regroup=="swap"){
                        Text("Поменять местами с",fontWeight=FontWeight.SemiBold)
                        if(swapTargets.isEmpty())Text("Нет тренировок, которые можно поменять местами.")
                        for((i,session) in swapTargets)ShellButton(session.getString("start")+" · "+sessionNames(session),{swapTarget=i},enabled=!busy,primary=swapTarget==i)
                        val selectedTarget=swapTargets.firstOrNull{it.index==swapTarget}?.value
                        if(original!=null&&selectedTarget!=null){
                            Text(original.getString("start")+" → "+selectedTarget.getString("start")+" · "+sessionNames(original))
                            Text(selectedTarget.getString("start")+" → "+original.getString("start")+" · "+sessionNames(selectedTarget))
                        }
                    }else if(regroup=="merge"){
                        Text("Объединить с",fontWeight=FontWeight.SemiBold)
                        if(mergeTargets.isEmpty())Text("Нет подходящих тренировок для объединения.")
                        for((i,session) in mergeTargets)ShellButton(session.getString("start")+" · "+sessionNames(session),{mergeTarget=i},enabled=!busy,primary=mergeTarget==i)
                    }else{
                        Text("Отделить участника",fontWeight=FontWeight.SemiBold)
                        for(person in originalMembers)ShellButton(person.getString("name"),{splitMember=person.getString("id");splitStart=""},enabled=!busy,primary=splitMember==person.getString("id"))
                        Text("Новое время",fontWeight=FontWeight.SemiBold)
                        if(splitMember.isNotEmpty()&&splitSlots.isEmpty())Text("Нет свободного времени, выбранного участником.")
                        for(row in splitSlots.chunked(3))Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                            row.forEach{s->val time=s.getString("start");DraftOption(time,time==splitStart,busy){splitStart=time}}
                            repeat(3-row.size){Spacer(Modifier.weight(1f))}
                        }
                    }
                }else{
                Text("День",fontWeight=FontWeight.SemiBold)
                days.chunked(4).forEach{row->Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    row.forEach{d->
                        val dstr=d.getString("date");val local=LocalDate.parse(dstr)
                        DraftOption(TrenCalendarText.shortDay(local)+" "+local.dayOfMonth,date==dstr,busy){date=dstr;start="";selected=emptySet()}
                    }
                    repeat(4-row.size){Spacer(Modifier.weight(1f))}
                }}
                Text("Формат",fontWeight=FontWeight.SemiBold)
                Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    DraftOption("Обычная",kind=="regular",busy){kind="regular";start="";selected=emptySet()}
                    DraftOption("Персональная",kind=="personal",busy){kind="personal";start="";selected=emptySet()}
                }
                if((day.optJSONArray("windowSlots")?.length()?:0)>0)ShellButton("Личное окно тренера",{kind="window";start="";selected=emptySet()},enabled=!busy,primary=kind=="window")
                Text("Время",fontWeight=FontWeight.SemiBold)
                if(slots.isEmpty())Text("Нет доступных вариантов.")
                for(row in slots.chunked(3))Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                    row.forEach{s->val t=s.getString("start");DraftOption(t,start==t,busy){
                        start=t
                        val allowed=s.optJSONArray("requests")?.objects().orEmpty().filter{it.getString("trainingType")==kind}.map{it.getString("id")}.toSet()
                        selected=selected.intersect(allowed)
                    }}
                    repeat(3-row.size){Spacer(Modifier.weight(1f))}
                }
                if(kind!="window"){
                    Text("Участники · до "+limit,fontWeight=FontWeight.SemiBold)
                    for(person in candidates){
                        val id=person.getString("id")
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Checkbox(checked=id in selected,onCheckedChange={checked->selected=if(!checked)selected-id else if(limit==1)setOf(id) else selected+id},
                                enabled=!busy&&(id in selected||selected.size<limit||limit==1))
                            Text(person.getString("name"),modifier=Modifier.weight(1f))
                        }
                    }
                }
                if(clientTraining(original)&&!remove)ShellButton("Поменять тренировки местами",{regroup="swap";swapTarget=-1},enabled=!busy)
                if(original?.getString("trainingType")=="regular"&&!remove){
                    ShellButton("Объединить тренировки",{regroup="merge";mergeTarget=-1},enabled=!busy)
                    if(originalMembers.size>1)ShellButton("Разделить тренировку",{regroup="split";splitMember="";splitStart=""},enabled=!busy)
                }
                if(index>=0)TrenTextButton(onClick={remove=true},enabled=!busy){Text("Удалить тренировку",color=MaterialTheme.colorScheme.error)}
                if(remove){
                    Text("Снять это назначение? Заявка клиента останется.")
                    ShellButton("Подтвердить удаление",{onSave(body("delete"))},enabled=!busy,danger=true)
                    TrenTextButton(onClick={remove=false},enabled=!busy){Text("Отмена удаления")}
                }
                }
                error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=13.sp)}
            }
        },
        confirmButton={
            when(regroup){
                "swap"->TrenTextButton(enabled=!busy&&swapTargets.any{it.index==swapTarget},onClick={onSave(body("swap").put("targetIndex",swapTarget))}){Text("Поменять местами")}
                "merge"->TrenTextButton(enabled=!busy&&mergeTargets.any{it.index==mergeTarget},onClick={onSave(body("merge").put("targetIndex",mergeTarget))}){Text("Объединить")}
                "split"->TrenTextButton(enabled=!busy&&splitSlots.any{it.getString("start")==splitStart},onClick={onSave(body("split").put("start",splitStart).put("members",JSONArray(listOf(splitMember))))}){Text("Разделить")}
                else->TrenTextButton(enabled=valid&&!busy&&!remove,onClick={onSave(body(if(index<0)"add" else "replace").put("date",date).put("start",start).put("trainingType",kind).put("members",JSONArray(selected.sorted())))}){Text(if(busy)"Сохранение…" else "Сохранить")}
            }
        },
        dismissButton={TrenTextButton(onClick=onDismiss,enabled=!busy){Text("Отмена")}})
}


@Composable
private fun ScheduleMoveDialog(calendar:JSONObject,index:Int,busy:Boolean,error:String?,onDismiss:()->Unit,onSave:(JSONObject)->Unit){
    val published=calendar.optJSONObject("publication")?.optString("state")=="published"
    val draft=calendar.getJSONObject("draft")
    val original=(if(published)calendar.getJSONArray("publishedSessions") else draft.getJSONArray("sessions")).getJSONObject(index)
    val kind=original.getString("trainingType")
    val members=original.getJSONArray("members").objects().map{it.getString("id")}.sorted()
    val days=calendar.getJSONArray("days").objects()
    var date by remember{mutableStateOf(original.getString("date"))}
    var start by remember{mutableStateOf("")}
    var hover by remember(date){mutableStateOf<String?>(null)}
    var dragging by remember(date){mutableStateOf(false)}
    val slots=remember(calendar,index,date){scheduleMoveSlots(calendar,index,date)}
    val rects=remember(date){mutableMapOf<String,Rect>()}
    var origin by remember{mutableStateOf(Offset.Zero)}
    val scheme=MaterialTheme.colorScheme
    val currentSlots=rememberUpdatedState(slots.map{it.getString("start")}.toSet())
    val valid=slots.any{it.getString("start")==start}
    fun hit(p:Offset):String?=rects.entries.firstOrNull{(id,rect)->id in currentSlots.value&&rect.width>0&&rect.height>0&&rect.contains(p)}?.key
    TrenPopupDialog(onDismissRequest=onDismiss,shape=RoundedCornerShape(TrenDesignTokens.dialogRadius.dp),title={Text("Перенос тренировки")},
        text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Выбери день, перетащи карточку на время или нажми на слот. Затем подтверди перенос.",fontSize=12.sp,color=scheme.onSurfaceVariant)
            for(row in days.chunked(4))Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                row.forEach{d->
                    val value=d.getString("date");val local=LocalDate.parse(value)
                    DraftOption(TrenCalendarText.shortDay(local)+" "+local.dayOfMonth,date==value,busy||dragging){date=value;start=""}
                }
                repeat(4-row.size){Spacer(Modifier.weight(1f))}
            }
            Surface(color=if(dragging)scheme.primaryContainer else scheme.surfaceVariant,
                shape=RoundedCornerShape(TrenDesignTokens.slotRadius.dp),
                border=BorderStroke(1.dp,if(dragging)scheme.primary else scheme.outline),
                modifier=Modifier.fillMaxWidth().onGloballyPositioned{origin=it.positionInRoot()}.pointerInput(date,busy){
                    if(!busy)detectDragGestures(
                        onDragStart={dragging=true;hover=hit(origin+it)},
                        onDragEnd={hover?.let{start=it};hover=null;dragging=false},
                        onDragCancel={hover=null;dragging=false},
                        onDrag={change,_->change.consume();hover=hit(origin+change.position)}
                    )
                }){
                Text(original.getString("start")+" — "+original.getString("end")+" · "+titleFor(kind)+
                    (if(kind!="window")" · "+sessionNames(original) else ""),fontSize=14.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(12.dp))
            }
            if(slots.isEmpty())Text("Нет подходящего времени на этот день.",fontSize=13.sp)
            Column(Modifier.heightIn(max=220.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(5.dp)){
                for(row in slots.chunked(3))Row(horizontalArrangement=Arrangement.spacedBy(5.dp)){
                    row.forEach{s->
                        val value=s.getString("start")
                        val chosen=start==value
                        Surface(onClick={start=value},enabled=!busy&&!dragging,
                            color=if(chosen||hover==value)scheme.primaryContainer else scheme.surfaceVariant,
                            shape=RoundedCornerShape(TrenDesignTokens.buttonRadius.dp),
                            border=BorderStroke(1.dp,if(hover==value)scheme.primary else scheme.outline),
                            modifier=Modifier.weight(1f).heightIn(min=44.dp).onGloballyPositioned{rects[value]=it.boundsInRoot()}){
                            Box(Modifier.padding(6.dp),contentAlignment=Alignment.Center){Text(value,fontSize=14.sp,fontWeight=FontWeight.SemiBold)}
                        }
                    }
                    repeat(3-row.size){Spacer(Modifier.weight(1f))}
                }
            }
            Text(if(start.isBlank())"Время не выбрано." else "Выбрано: "+date+" · "+start,fontSize=12.sp,color=scheme.onSurfaceVariant)
            error?.let{Text(it,color=scheme.error,fontSize=13.sp)}
        }},
        confirmButton={TrenTextButton(enabled=valid&&!busy&&!dragging,onClick={
            val body=JSONObject().put("date",date).put("start",start)
            if(published)body.put("operation","move").put("sessionId",original.getString("id"))
            else body.put("week",calendar.getString("week")).put("revision",draft.getInt("revision")).put("operation","replace")
                .put("index",index).put("trainingType",kind).put("members",JSONArray(members))
            onSave(body)
        }){Text(if(busy)"Сохранение…" else "Подтвердить перенос")}},
        dismissButton={TrenTextButton(onClick=onDismiss,enabled=!busy){Text("Отмена")}})
}

@Composable
private fun PublishedAmendDialog(calendar:JSONObject,index:Int,busy:Boolean,error:String?,onDismiss:()->Unit,onSave:(JSONObject)->Unit){
    val original=calendar.getJSONArray("publishedSessions").getJSONObject(index)
    val kind=original.getString("trainingType")
    val members=original.getJSONArray("members").objects().map{it.getString("id")}.toSet()
    val days=calendar.getJSONArray("days").objects()
    var date by remember{mutableStateOf(original.getString("date"))}
    var start by remember{mutableStateOf(original.getString("start"))}
    var cancel by remember{mutableStateOf(false)}
    var replacing by remember{mutableStateOf(false)}
    var removedMember by remember{mutableStateOf("")}
    var newMember by remember{mutableStateOf("")}
    var confirmOutside by remember{mutableStateOf(false)}
    val originalMembers=original.getJSONArray("members").objects()
    val taken=calendar.getJSONArray("publishedSessions").objects().filter{it.getString("id")!=original.getString("id")&&it.getString("date")==original.getString("date")}
        .flatMap{it.getJSONArray("members").objects().map{m->m.getString("id")}}.toSet()
    val requests=days.first{it.getString("date")==original.getString("date")}.optJSONArray("slots")?.objects().orEmpty()
        .firstOrNull{it.getString("start")==original.getString("start")}?.optJSONArray("requests")?.objects().orEmpty()
    val candidates=calendar.optJSONArray("replacementClients")?.objects().orEmpty().filter{
        it.getString("trainingType")==kind&&it.getString("id") !in members&&it.getString("id") !in taken
    }
    fun requested(id:String)=requests.any{it.getString("id")==id&&it.getString("trainingType")==kind}
    val replacementValid=removedMember in members&&candidates.any{it.getString("id")==newMember}&&(requested(newMember)||confirmOutside)

    val day=days.first{it.getString("date")==date}
    val slots=day.optJSONArray(if(kind=="window")"windowSlots" else "slots")?.objects().orEmpty().filter{s->
        kind=="window"||members.all{id->s.optJSONArray("requests")?.objects().orEmpty().any{p->p.getString("id")==id&&p.getString("trainingType")==kind}}
    }
    val valid=slots.any{it.getString("start")==start}&&(date!=original.getString("date")||start!=original.getString("start"))
    fun body(operation:String)=JSONObject().put("sessionId",original.getString("id")).put("operation",operation)
    TrenPopupDialog(onDismissRequest=onDismiss,shape=RoundedCornerShape(TrenDesignTokens.dialogRadius.dp),title={Text("Изменить тренировку")},
        text={Column(Modifier.heightIn(max=480.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(titleFor(kind)+(if(kind!="window")" · "+sessionNames(original) else ""))
            if(replacing){
                Text(original.getString("date")+" · "+original.getString("start")+" — "+original.getString("end"))
                TrenTextButton(onClick={replacing=false},enabled=!busy){Text("Назад")}
                Text("Кого заменить",fontWeight=FontWeight.SemiBold)
                for(person in originalMembers)ShellButton(person.getString("name"),{removedMember=person.getString("id")},enabled=!busy,primary=removedMember==person.getString("id"))
                Text("Новый участник",fontWeight=FontWeight.SemiBold)
                if(candidates.isEmpty())Text("Нет подходящих активных клиентов.")
                for(person in candidates){
                    val id=person.getString("id")
                    ShellButton(person.getString("name")+(if(requested(id))"" else " · вне заявки"),{newMember=id;confirmOutside=false},enabled=!busy,primary=newMember==id)
                }
                if(newMember.isNotBlank()&&!requested(newMember))Row(verticalAlignment=Alignment.CenterVertically){
                    Checkbox(checked=confirmOutside,onCheckedChange={confirmOutside=it},enabled=!busy)
                    Text("Подтверждаю назначение вне заявки клиента",modifier=Modifier.weight(1f))
                }
                Text("Участники получат уведомления. Время и формат останутся прежними.")
            }else{
            Text("День",fontWeight=FontWeight.SemiBold)
            for(row in days.chunked(4))Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                row.forEach{d->val value=d.getString("date");val local=LocalDate.parse(value);DraftOption(TrenCalendarText.shortDay(local)+" "+local.dayOfMonth,date==value,busy){date=value;start=""}}
                repeat(4-row.size){Spacer(Modifier.weight(1f))}
            }
            Text("Время",fontWeight=FontWeight.SemiBold)
            if(slots.isEmpty())Text("Нет доступных вариантов.")
            for(row in slots.chunked(3))Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                row.forEach{s->val value=s.getString("start");DraftOption(value,start==value,busy){start=value}}
                repeat(3-row.size){Spacer(Modifier.weight(1f))}
            }
            if(!cancel&&kind!="window")ShellButton("Заменить участника",{replacing=true;removedMember="";newMember="";confirmOutside=false},enabled=!busy)
            if(!cancel)TrenTextButton(onClick={cancel=true},enabled=!busy){Text("Отменить тренировку",color=MaterialTheme.colorScheme.error)}
            else{
                Text("Тренировка будет отменена. Списаний не будет.")
                ShellButton("Подтвердить отмену",{onSave(body("cancel"))},enabled=!busy,danger=true)
                TrenTextButton(onClick={cancel=false},enabled=!busy){Text("Назад")}
            }
            }
            error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=13.sp)}
        }},confirmButton={
            if(replacing)TrenTextButton(enabled=replacementValid&&!busy,onClick={
                onSave(body("replaceMember").put("removedMemberId",removedMember).put("newMemberId",newMember).put("confirmOutsideRequest",confirmOutside))
            }){Text("Подтвердить замену")}
            else TrenTextButton(enabled=valid&&!busy&&!cancel,onClick={onSave(body("move").put("date",date).put("start",start))}){Text(if(busy)"Сохранение…" else "Подтвердить перенос")}
        },
        dismissButton={TrenTextButton(onClick=onDismiss,enabled=!busy){Text("Закрыть")}})
}

@Composable
internal fun NativePublishedSessionCard(session:JSONObject){
    val scheme=MaterialTheme.colorScheme
    val partners=session.optJSONArray("partners")?.let{a->(0 until a.length()).map{a.getString(it)}}.orEmpty()
    Surface(color=scheme.surface,modifier=Modifier.fillMaxWidth()){
        Row(Modifier.padding(horizontal=TrenDesignTokens.edge.dp,vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.width(62.dp)){
                Text(session.getString("start"),fontWeight=FontWeight.Bold,fontSize=15.sp)
                Text(session.getString("end"),fontSize=12.sp,color=scheme.onSurfaceVariant)
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                Text(if(session.getString("trainingType")=="personal")"Персональная тренировка" else "Тренировка",fontWeight=FontWeight.SemiBold,fontSize=14.sp)
                if(partners.isNotEmpty())Text("Вместе с: "+partners.joinToString(", "),fontSize=13.sp,color=scheme.onSurfaceVariant)
                if(session.optBoolean("cancelled"))Text("Отменено",fontSize=13.sp,color=scheme.error)
                else session.optJSONObject("previous")?.let{old->Text("Перенесено: "+old.getString("date")+" · "+old.getString("start"),fontSize=12.sp,color=scheme.onSurfaceVariant)}
                session.optString("attendanceStatus").takeIf{it.isNotBlank()}?.let{Text(attendanceLabel(it),fontSize=12.sp,color=scheme.onSurfaceVariant)}
            }
        }
    }
}


// Keep server indices stable even when inserting rows before a training.
internal fun diaryTimeline(day:JSONObject,rows:List<IndexedValue<JSONObject>>,showFree:Boolean):List<IndexedValue<JSONObject>>{
    if(!showFree)return rows
    val free=day.optJSONArray("slots")?.objects().orEmpty().filter{slot->
        rows.none{(_,session)->slot.getString("start")<session.getString("end") &&
            session.getString("start")<slot.getString("end")}
    }
    return (rows+free.map{IndexedValue(-1,it)}).sortedBy{it.value.getString("start")}
}

internal fun memberDestinations(calendar:JSONObject,sessions:List<JSONObject>,index:Int,id:String):List<Pair<String,String>>{
    val source=sessions[index]
    val solo=source.getJSONArray("members").length()==1
    val kind=source.getString("trainingType")
    val published=calendar.optJSONObject("publication")?.optString("state")=="published"
    val capacity=calendar.getJSONObject("draft").optInt("capacity",1)
    return calendar.getJSONArray("days").objects().flatMap{day->
        val date=day.getString("date")
        val others=sessions.filterIndexed{i,s->s.getString("date")==date&&(i!=index||!solo)}
        day.getJSONArray("slots").objects().mapNotNull{slot->
            val start=slot.getString("start")
            val end=slot.getString("end")
            val allowed=source.optBoolean("manualPersonal")||slot.optJSONArray("requests")?.objects().orEmpty().any{
                it.optString("id")==id&&it.optString("trainingType")==kind
            }
            val blocked=others.any{other->
                val people=other.getJSONArray("members").objects()
                val join=!published&&kind=="regular"&&other.getString("trainingType")==kind&&other.getString("start")==start&&people.size<capacity
                (other!==source&&people.any{it.getString("id")==id})||
                    (!join&&other.getString("start")<end&&start<other.getString("end"))
            }
            if(!allowed||blocked||date==source.getString("date")&&start==source.getString("start"))null else date to start
        }
    }
}

internal fun availableApplicants(slot:JSONObject,sessionsOnDay:List<JSONObject>):List<JSONObject>{
    val assigned=sessionsOnDay.flatMap{it.getJSONArray("members").objects()}.map{it.getString("id")}.toSet()
    return slot.optJSONArray("requests")?.objects().orEmpty().filter{
        it.optString("trainingType")=="regular"&&it.getString("id") !in assigned
    }
}

internal data class WeekPrompt(val title:String,val message:String,val warning:String,val action:String)

internal fun weekPrompt(draft:JSONObject,withdraw:Boolean):WeekPrompt{
    if(withdraw)return WeekPrompt("Вернуть неделю в черновик?",
        "Клиенты перестанут видеть тренировки этой недели до повторного утверждения. Все назначения сохранятся в дневнике.",
        "","Вернуть в черновик")
    val missing=draft.getJSONArray("unassigned").length()
    val windows=draft.getJSONArray("missingWindows").length()
    val empty=draft.getJSONArray("sessions").objects().none{it.getJSONArray("members").length()>0}
    val warning=listOfNotNull(
        if(missing>0)"Посещения без времени: $missing из ${draft.getInt("requested")}." else null,
        if(windows>0)"Не назначено личных тренировок тренера: $windows." else null
    ).joinToString(" ")
    return WeekPrompt("Утвердить неделю?",
        if(empty)"На этой неделе ни одному клиенту не назначена тренировка."
        else "Клиенты увидят свои тренировки на эту неделю. Занятия не спишутся.",
        warning,if(empty)"Утвердить без тренировок" else "Утвердить неделю")
}

internal fun waitingLabel(option:JSONObject,draft:JSONObject):String{
    val info=when{
        option.has("reason")->option.getString("reason")
        option.has("index")->draft.getJSONArray("sessions").getJSONObject(option.getInt("index"))
            .getJSONArray("members").objects().joinToString(", "){it.getString("name")}
        option.getString("trainingType")=="personal"->"Персональная"
        else->"Свободно"
    }
    return option.getString("start")+" · "+info
}

internal fun waitingEdit(week:String,draft:JSONObject,date:String,id:String,option:JSONObject):JSONObject{
    val edit=JSONObject().put("week",week).put("revision",draft.getInt("revision")).put("date",date)
        .put("start",option.getString("start")).put("trainingType",option.getString("trainingType"))
    val members=JSONArray()
    if(option.has("index")){
        val index=option.getInt("index")
        edit.put("operation","replace").put("index",index)
        draft.getJSONArray("sessions").getJSONObject(index).getJSONArray("members").objects().forEach{members.put(it.getString("id"))}
    }else edit.put("operation","add")
    return edit.put("members",members.put(id))
}
