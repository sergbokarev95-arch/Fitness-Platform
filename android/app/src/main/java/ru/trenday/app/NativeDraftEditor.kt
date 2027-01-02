package ru.trenday.app
import androidx.compose.foundation.background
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.*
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
private data class AwaitingCredit(val marks:JSONObject,val choices:Map<String,String>,val saved:Boolean)
private data class EditTarget(val calendar:JSONObject,val index:Int,val day:String,val time:String?=null)
private fun titleFor(kind:String)=when(kind){"window"->"Личная тренировка тренера";"personal"->"Персональная";else->"Обычная"}
// A regular receipt funds the balance. Only an explicit debit belongs to a particular slot.
internal fun diaryOutcomes(cal:JSONObject,s:JSONObject):List<Pair<String,String>>{
    if(cal.optString("role")!="trainer"||cal.optJSONObject("publication")?.optString("state")!="published")return emptyList()
    val marks=cal.optJSONObject("attendance")?.optJSONObject(s.optString("id"))?:return emptyList()
    val rows=s.optJSONArray("members")?.objects().orEmpty().map{person->
        val id=person.getString("id")
        val visit=when(marks.optJSONObject("statuses")?.optString(id)){
            "present"->"Пришёл"
            "absent"->"Пропуск"
            else->""
        }
        val paid=marks.optJSONObject("personalPaid")
        val billing=when{
            s.optString("trainingType")=="personal"->if(paid?.has(id)==true){
                if(paid.optBoolean(id))"Оплачено" else "Не оплачено"
            }else ""
            visit.isEmpty()->""
            marks.optJSONObject("charges")?.optBoolean(id)==true->"Списано"
            else->"Без списания"
        }
        person.getString("name") to listOf(visit,billing).filter{it.isNotEmpty()}.joinToString(" · ")
    }
    return if(rows.any{it.second.isNotEmpty()})rows else emptyList()
}

private enum class PaymentMark(val label:String){
    PAID("Оплачено"), DEBIT("Занятие списано"),
    CREDIT("Есть предоплата на эту дату. Занятие ещё не списано."), UNPAID("Не оплачено")
}

private fun paymentMark(cal:JSONObject,s:JSONObject,id:String):PaymentMark?{
    if(cal.optString("role")!="trainer"||cal.optJSONObject("publication")?.optString("state")!="published")return null
    val sid=s.optString("id")
    val marks=cal.optJSONObject("attendance")?.optJSONObject(sid)
    if(s.optString("trainingType")=="personal"){
        val paid=marks?.optJSONObject("personalPaid")
        if(paid?.has(id)==true)return if(paid.optBoolean(id))PaymentMark.PAID else PaymentMark.UNPAID
        return if(cal.has("diaryCredits")&&marks==null)PaymentMark.UNPAID else null
    }
    if(s.optString("trainingType")!="regular")return null
    if(marks?.optJSONObject("charges")?.optBoolean(id)==true)return PaymentMark.DEBIT
    val credits=cal.optJSONObject("diaryCredits")?.optJSONObject(sid)
    if(credits?.has(id)!=true)return null
    return if(credits.optBoolean(id))PaymentMark.CREDIT else PaymentMark.UNPAID
}

@Composable
private fun PaymentDot(mark:PaymentMark?){
    if(mark==null)return
    val dark=LocalTrenGlassTheme.current.dark
    val color=with(TrenDesignTokens){
        when(mark){
            PaymentMark.UNPAID->if(dark)nightPaymentUnpaid else dayPaymentUnpaid
            PaymentMark.CREDIT->if(dark)nightPaymentCredit else dayPaymentCredit
            else->if(dark)nightPaymentPaid else dayPaymentPaid
        }
    }
    Box(Modifier.padding(end=5.dp).size(9.dp).background(androidx.compose.ui.graphics.Color(color),
        androidx.compose.foundation.shape.CircleShape).semantics{contentDescription=mark.label})
}

private fun sessionNames(s:JSONObject)=s.getJSONArray("members").objects().joinToString(" - "){it.getString("name")}
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NativeDraftDay(calendar:JSONObject,day:JSONObject,token:String,groupId:String,offline:Boolean,scope:CoroutineScope,
    onAuthFailure:()->Unit,drag:MemberDrag,reviewPrompt:Boolean,consumePrompt:()->Unit,onBreak:(JSONObject?)->Unit,foreground:Boolean,onPaymentClosed:()->Unit,onCard:(String)->Unit,onPublicationChanged:(JSONObject)->Unit,onAttendanceChanged:(String,JSONObject)->Unit,onChanged:(JSONObject)->Unit){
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
                slotMenu=null;waitingId=null;amendTarget=null;moveTarget=null;onPublicationChanged(result)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                val failure=e as? NativeFailure
                error=failure?.detail?.takeIf{it.isNotBlank()}?:"Изменение не подтверждено сервером. Обнови календарь."
                if(failure?.status in listOf(401,403,404)||e is java.io.IOException||failure?.status?.let{it>=500}==true)onAuthFailure()
            }finally{busy=false}
        }
    }
    var awaiting by remember(attendanceTarget){mutableStateOf<AwaitingCredit?>(null)}
    fun mark(snapshot:JSONObject,session:JSONObject,marks:JSONObject,statuses:JSONObject,charges:JSONObject){
        if(offline||busy||!published)return
        busy=true;error=null
        val body=JSONObject().put("week",snapshot.getString("week")).put("sessionId",session.getString("id"))
            .put("publicationRevision",snapshot.getJSONObject("publication").getInt("revision"))
            .put("saveFundedSeparately",true).put("revision",marks.getInt("revision")).put("statuses",statuses).put("charges",charges)
        scope.launch{
            try{
                val result=withContext(Dispatchers.IO){NativeApi.markAttendance(token,groupId,body)}
                val updated=result.getJSONObject("attendance")
                val missing=result.optJSONArray("unfunded")?:JSONArray()
                val remaining=awaiting?.choices.orEmpty().toMutableMap()
                statuses.keys().forEach{remaining.remove(it)}
                for(i in 0 until missing.length()){
                    val id=missing.getString(i)
                    remaining[id]=statuses.getString(id)
                }
                if(remaining.isEmpty())attendanceTarget=null
                else awaiting=AwaitingCredit(updated,remaining,awaiting?.saved==true||updated.getInt("revision")>marks.getInt("revision"))
                onAttendanceChanged(session.getString("id"),updated)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                val failure=e as? NativeFailure
                error=failure?.detail?.takeIf{it.isNotBlank()}?:"Нет ответа сервера. Проверь отметки в Дневнике перед повтором."
                if(failure?.status in listOf(401,403,404)){attendanceTarget=null;onAuthFailure()}
                else if(failure?.status==409||failure==null||failure.status>=500){
                    attendanceTarget=null
                    onPaymentClosed()
                }
            }finally{busy=false}
        }
    }
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        if(!published&&review!=null&&!ready){
            val remaining=review.getJSONArray("required").length()-review.getJSONArray("saved").length()
            Text("Проверь дни с красной точкой · осталось $remaining",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
        }
        val source=if(published)calendar.optJSONArray("publishedSessions")?:draft.getJSONArray("sessions") else draft.getJSONArray("sessions")
        val rows=source.objects().withIndex().filter{it.value.getString("date")==date}
        var receipt by remember(groupId,week,date,offline){mutableStateOf<Pair<JSONObject,CardPage>?>(null)}
        receipt?.let{(person,page)->
            NativePaymentsDialog(token,groupId,person.getString("id"),person.getString("name"),foreground,
                onDismiss={receipt=null;onPaymentClosed()},onAuthFailure=onAuthFailure,entry=page)
        }
        payment?.let{person->
            var result by remember(person){mutableStateOf<JSONObject?>(null)}
            var failed by remember(person){mutableStateOf(false)}
            LaunchedEffect(person,token,groupId){
                try{result=withContext(Dispatchers.IO){NativeApi.diaryBalance(token,groupId,person.getString("id"))}}
                catch(e:CancellationException){throw e}
                catch(e:Exception){
                    failed=true
                    if((e as? NativeFailure)?.status in listOf(401,403,404))onAuthFailure()
                }
            }
            DiaryDialog(onDismissRequest={payment=null},title={Text(person.getString("name"))},text={
                val balance=result
                when{
                    failed->Text("Не удалось загрузить баланс.",color=scheme.error)
                    balance==null->Text("Загружаю баланс…")
                    balance.optBoolean("needsReview")->Text("Проверь списания в карточке клиента.",color=scheme.error)
                    else->{
                        val total=balance.optLong("purchasedUnits")
                        val visits=balance.optLong("chargedPresent")
                        val missed=balance.optLong("chargedAbsent")
                        Text("Посещено из оплаченных · за всё время",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                        Text("$visits/$total",fontSize=TrenDesignTokens.typeHeading.sp,fontWeight=FontWeight.Medium)
                        if(total>0&&visits==total)Text("Все занятия выполнены",color=scheme.primary)
                        if(missed>0)Text("Пропусков со списанием: $missed")
                        Text("Остаток тренировок: "+balance.getLong("remainingUnits"),fontWeight=FontWeight.Medium)
                        Text("Персональные тренировки оплачиваются отдельно.",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                    }
                }
            },confirmButton={ShellButton("Готово",{payment=null})})
        }
        slotMenu?.let{entry->
            val s=entry.value
            val index=entry.index
            val member=personMenu
            val edit=EditTarget(calendar,index,date)
            val marks=calendar.optJSONObject("attendance")?.optJSONObject(s.optString("id"))?.optJSONArray("editableMembers")
            val markable=marks!=null&&(0 until marks.length()).any{member==null||marks.getString(it)==member.optString("id")}
            var length by remember(entry){mutableIntStateOf(calendar.optInt("duration",60))}
            fun submit(operation:String,id:String,dayText:String=date,time:String=s.getString("start")){
                val body=JSONObject().put("week",week).put("date",dayText).put("start",time)
                if(operation in listOf("addRegular","addPersonal")&&length!=calendar.optInt("duration",60))body.put("lessonMinutes",length)
                if(operation=="move")body.put("manualTime",true)
                if(published){
                    body.put("operation",operation).put("memberId",id)
                    if(index>=0)body.put("sessionId",s.getString("id"))
                    amend(calendar,body)
                }else{
                    val action=when(operation){"cancel"->"removeMember";"move"->"moveMember";else->operation}
                    save(body.put("revision",draft.getInt("revision")).put("index",index).put("operation",action)
                        .put("members",JSONArray().put(id)).put("trainingType",if(operation=="addRegular")"regular" else "personal"))
                }
            }
            val available=if(index<0&&!published)availableApplicants(s,rows.map{it.value}) else emptyList()
            var selectedIds by remember(entry){mutableStateOf(emptySet<String>())}
            var mode by remember(entry,member){mutableStateOf(if(index==-4)"extra" else "")}
            var chosen by remember(entry,member){mutableStateOf<JSONObject?>(null)}
            var destination by remember(entry,member){mutableStateOf<Pair<String,String>?>(null)}
            fun dismiss(){if(!busy){slotMenu=null;personMenu=null;error=null}}
            DiaryDialog(onDismissRequest={dismiss()},title={Text(member?.optString("name")?:if(index<0)"Свободное время" else "Тренировка")},
                text={Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    val displayEnd=if(mode in listOf("extra","personal"))java.time.LocalTime.parse(s.getString("start")).plusMinutes(length.toLong()).toString() else s.getString("end")
                    Text(TrenCalendarText.day(LocalDate.parse(date))+" · "+s.getString("start")+"–"+displayEnd,fontSize=TrenDesignTokens.typeCaption.sp)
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
                        mode=="personal"||mode=="extra"->{
                            val regular=mode=="extra"
                            Text("Длительность · $length мин")
                            Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                                for(n in (listOf(30,45,60,90,120)+calendar.optInt("duration",60)).distinct().sorted())
                                    TrenTextButton({length=n}){Text(n.toString(),color=if(n==length)scheme.primary else scheme.onSurface)}
                            }
                            val clients=calendar.optJSONArray("personalClients")?.objects().orEmpty()
                            var expanded by remember{mutableStateOf(false)}
                            if(clients.isEmpty())Text("В группе нет доступных клиентов.")
                            else {
                                TrenDisclosureButton(chosen?.getString("name")?:"Выбрать клиента",expanded,{expanded=!expanded},enabled=!busy)
                                dev.appleuikit.glass.HybridDisclosure(expanded){
                                Column(Modifier.fillMaxWidth().heightIn(max=232.dp)
                                    .background(LocalTrenGlassTheme.current.card,RoundedCornerShape(18.dp)).verticalScroll(rememberScrollState())){
                                    for(p in clients){
                                        val other=rows.filter{(_,r)->r.getJSONArray("members").objects().any{it.getString("id")==p.getString("id")}}
                                        Column(Modifier.fillMaxWidth().clickable(enabled=!busy){chosen=p;expanded=false}
                                            .padding(horizontal=16.dp,vertical=12.dp)){
                                            Text(p.getString("name"),fontWeight=FontWeight.Medium)
                                            if(other.isNotEmpty())Text("Уже есть занятие в "+other.joinToString(", "){it.value.getString("start")},fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                                        }
                                    }
                                }
                                }
                            }
                            Text(if(regular)"Обычная тренировка без заявки. Списать занятие можно после тренировки." else if(published)"Клиент получит уведомление. Оплата отдельно." else "Оплата отдельно. Клиент увидит занятие после утверждения.",fontSize=TrenDesignTokens.typeCaption.sp)
                            ShellButton("Сохранить",{chosen?.let{submit(if(regular)"addRegular" else "addPersonal",it.getString("id"))}},enabled=!busy&&chosen!=null,primary=true)
                        }
                        mode=="cancel"&&member!=null->{
                            Text(if(published)"Отменить занятие только для этого клиента? Списания не будет." else "Убрать клиента из этого времени? Его заявка останется в списке нераспределённых.")
                            ShellButton("Отменить тренировку",{submit("cancel",member.getString("id"))},enabled=!busy,danger=true)
                        }
                        mode=="move"&&member!=null->{
                            val id=member.getString("id")
                            val d=destination?.first?:date
                            val t=destination?.second?:s.getString("start")
                            ScheduleWheels(calendar,d,t,{destination=it to t},{destination=d to it})
                            val joining=source.objects().firstOrNull{it!==s&&it.getString("date")==d&&it.getString("start")==t}
                            if(joining!=null&&joining.optString("trainingType")=="regular"&&s.optString("trainingType")=="regular")
                                Text("Вместе с "+sessionNames(joining),fontSize=TrenDesignTokens.typeCaption.sp)
                            ShellButton("Сохранить перенос",{submit("move",id,d,t)},enabled=!busy&&(d!=date||t!=s.getString("start")),primary=true)
                        }
                        member!=null->{
                            paymentMark(calendar,s,member.getString("id"))?.let{mark->
                                Row(verticalAlignment=Alignment.CenterVertically){
                                    PaymentDot(mark)
                                    Text(mark.label,fontSize=TrenDesignTokens.typeCaption.sp)
                                }
                            }
                            if(!published||s.optLong("a")>System.currentTimeMillis()/60000){
                                ShellButton("Перенести тренировку",{mode="move"},enabled=!busy,primary=true)
                                ShellButton("Отменить тренировку",{mode="cancel"},enabled=!busy,danger=true)
                            }
                            val action=if(s.optString("trainingType")=="regular")"Посещение и списание" else "Посещение"
                            if(markable)ShellButton(action,{attendanceId=member.getString("id");dismiss();attendanceTarget=edit},enabled=!busy,primary=true)
                            else Text(when{
                                !published->"$action — после утверждения недели и окончания занятия."
                                marks!=null->"Участник больше не в группе."
                                s.optLong("b")<=System.currentTimeMillis()/60000->"Обнови дневник для отметки посещения."
                                else->"$action — "+TrenCalendarText.day(LocalDate.parse(date))+" после "+s.getString("end")
                            },fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                            val personal=s.optString("trainingType")=="personal"
                            if(!personal||markable)ShellButton("Зарегистрировать оплату",{
                                dismiss();receipt=member to (if(personal)CardPage.PERSONAL else CardPage.PAY)
                            },enabled=!busy)
                            TrenNavigationGroup(TrenDestination("Анкета",{dismiss();onCard(member.getString("id"))},!busy),
                                TrenDestination("Остаток тренировок",{dismiss();payment=member},!busy))
                        }
                        index<0->{
                            if(available.isNotEmpty())ShellButton("Выбрать из заявок",{mode="regular"},enabled=!busy)
                            if(!published&&day.optJSONArray("windowSlots")?.objects().orEmpty().any{it.getString("start")==s.getString("start")})
                                ShellButton("Личное окно тренера",{
                                    save(JSONObject().put("week",week).put("revision",draft.getInt("revision"))
                                        .put("operation","add").put("trainingType","window").put("date",date)
                                        .put("start",s.getString("start")).put("members",JSONArray()))
                                },enabled=!busy)
                            ShellButton("Добавить перерыв",{dismiss();onBreak(s)},enabled=!busy)
                            ShellButton("Назначить обычную тренировку",{chosen=null;mode="extra"},enabled=!busy,primary=true)
                            ShellButton("Назначить персональную тренировку",{chosen=null;mode="personal"},enabled=!busy)
                        }
                        else->{
                            DiaryGroup(s.getJSONArray("members").objects()){p->
                                TrenNavigationRow(p.getString("name"),{personMenu=p},enabled=!busy,grouped=true)
                            }
                            if(markable)ShellButton("Посещаемость",{attendanceId=null;dismiss();attendanceTarget=edit},enabled=!busy)
                            if(!published||s.optLong("a")>System.currentTimeMillis()/60000){
                                ShellButton("Изменить всё занятие",{dismiss();if(published)amendTarget=edit else target=edit},enabled=!busy,primary=true)
                            }
                        }
                    }
                    if(mode.isNotEmpty()||member!=null)ShellButton("Назад",{error=null;if(mode.isNotEmpty())mode="" else personMenu=null},enabled=!busy)
                    error?.let{Text(it,color=scheme.error)}
                }},confirmButton={ShellButton("Закрыть",{dismiss()},enabled=!busy)})
        }
        val timeline=diaryTimeline(day,rows,day.optBoolean("working")&&date>=calendar.getString("today"))
        var pair by remember(week,date,draft.getInt("revision"),offline){mutableStateOf<Pair<Int,Int>?>(null)}
        pair?.let{(a,b)->
            val left=source.getJSONObject(a)
            val right=source.getJSONObject(b)
            fun send(swap:Boolean){
                val body=JSONObject().put("manualTime",true)
                if(published){
                    body.put("sessionId",left.getString("id"))
                    if(swap)body.put("operation","swap").put("targetId",right.getString("id"))
                    else body.put("operation","move").put("date",date).put("start",right.getString("start"))
                    amend(calendar,body)
                }else save(body.put("week",week).put("revision",draft.getInt("revision")).put("index",a)
                    .put("targetIndex",b).put("operation",if(swap)"swap" else "merge"))
            }
            DiaryDialog(onDismissRequest={if(!busy)pair=null},title={Text("Две тренировки")},text={
                for(item in listOf(left,right))Text(item.getString("start")+" · "+sessionNames(item))
                if(canCombine(left,right,draft.optInt("capacity")))ShellButton("Объединить в "+right.getString("start"),{send(false)},enabled=!busy,primary=true)
                if(sameLength(left,right))ShellButton("Поменять местами",{send(true)},enabled=!busy)
                error?.let{Text(it,color=scheme.error)}
            },confirmButton={ShellButton("Отмена",{pair=null;error=null},enabled=!busy)})
        }
        if(!day.optBoolean("working")&&timeline.isEmpty()){
            if(calendar.optString("requestState")=="open")Text("Выходной",Modifier.fillMaxWidth(),color=scheme.onSurfaceVariant,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
        }else DayScale(calendar,day,timeline){entry->
            val (index,s)=entry
            val start=s.getString("start")
            val range=start+" – "+s.getString("end")
            val active=!busy&&!offline
            if(index==-2){
                EventBlock("break",Modifier.clickable(enabled=active&&calendar.optString("requestState")!="open"){onBreak(s)}){
                    Text("Перерыв · "+range,color=it,fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=16.sp)
                }
                return@DayScale
            }
            DisposableEffect(drag,start){onDispose{drag.cards.remove(start)}}
            val base=Modifier.fillMaxSize().onGloballyPositioned{drag.cards[start]=it.boundsInRoot()}
                .background(if(drag.hover==start)scheme.primary.copy(alpha=.22f) else androidx.compose.ui.graphics.Color.Transparent)
            if(index<0){
                Box(base.combinedClickable(enabled=active,onLongClick={error=null;slotMenu=IndexedValue(-4,s)},
                    onClick={error=null;slotMenu=entry}).semantics{contentDescription="Свободно · "+range})
                return@DayScale
            }
            val people=s.getJSONArray("members").objects()
            val marks=calendar.optJSONObject("attendance")?.optJSONObject(s.optString("id"))
            val statuses=marks?.optJSONObject("statuses")
            val done=published&&people.any{statuses?.optString(it.getString("id"))=="present"}&&people.all{statuses?.optString(it.getString("id")) in listOf("present","absent")}
            val kind=s.optString("trainingType")
            val movable=active&&(!published||s.optLong("a")>System.currentTimeMillis()/60000)
            val targets=timeline.filter{(i,t)->i==-1||i>=0&&i!=index&&kind!="window"&&t.optString("trainingType")!="window"&&
                (!published||t.optLong("a")>System.currentTimeMillis()/60000)&&
                (sameLength(s,t)||canCombine(s,t,draft.optInt("capacity")))}
            fun drop(time:String){
                error=null
                val other=targets.firstOrNull{it.value.getString("start")==time}?:return
                if(other.index>=0)pair=index to other.index else moveTarget=EditTarget(calendar,index,date,time)
            }
            val whole=if(movable)dragGesture(drag,targets.map{it.value.getString("start")},sessionNames(s).ifEmpty{"Моя тренировка"},::drop) else Modifier
            EventBlock(if(done)"done" else kind,base.then(whole).clickable(enabled=active,onClickLabel="Тренировка"){
                error=null;personMenu=null;slotMenu=entry
            }){ink->
                val outcomes=diaryOutcomes(calendar,s)
                if(outcomes.isNotEmpty()){
                    Column(Modifier.fillMaxWidth().weight(1f),verticalArrangement=Arrangement.Center){
                        outcomes.forEachIndexed{i,(name,status)->
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                PaymentDot(paymentMark(calendar,s,people[i].getString("id")))
                                Text(name,Modifier.weight(1f).padding(end=4.dp),color=ink,fontWeight=FontWeight.Medium,
                                    fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=18.sp,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                Text(status.ifEmpty{"Не отмечено"},color=if(status.startsWith("Пропуск"))MaterialTheme.colorScheme.error else ink,fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=18.sp,maxLines=1)
                            }
                        }
                    }
                }else if(people.any{paymentMark(calendar,s,it.getString("id"))!=null}){
                    Row(Modifier.fillMaxWidth().weight(1f),verticalAlignment=Alignment.CenterVertically){
                        people.forEachIndexed{i,person->
                            if(i>0)Text(" - ",color=ink,fontSize=TrenDesignTokens.typeCaption.sp)
                            Row(Modifier.weight(1f,fill=false),verticalAlignment=Alignment.CenterVertically){
                                PaymentDot(paymentMark(calendar,s,person.getString("id")))
                                Text(person.getString("name"),color=ink,fontWeight=FontWeight.Medium,
                                    fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=16.sp,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                        }
                    }
                }else if(people.isNotEmpty())Text(sessionNames(s),Modifier.fillMaxWidth().weight(1f).wrapContentHeight(),
                    color=ink,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=16.sp,maxLines=2,
                    overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(3.dp)){
                    if(people.isNotEmpty())Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_lesson_clock),null,Modifier.size(13.dp),tint=ink)
                    Text(range+when{kind=="window"->" · Моя тренировка";kind=="personal"->" · Персональная";else->""},
                        color=ink,fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=15.sp,maxLines=1)
                }
            }
        }
        if(published&&calendar.optInt("bookingRevision",-1)==publication?.optInt("revision")){
            for(item in day.optJSONArray("bookings")?.objects().orEmpty()){
                val id=item.getString("id")
                val previous=item.optString("previous")
                val current=item.optString("current")
                val choices=item.getJSONArray("choices").objects()
                val action=when{
                    current.isNotBlank()->"Перенести"
                    previous.isNotBlank()->"Вернуть"
                    else->"Записать"
                }
                val subtitle=when{
                    current.isNotBlank()->"Уже есть запись на $current"
                    previous.isNotBlank()->"Отменено · $previous"
                    else->"Без записи"
                }
                val enabled=choices.isNotEmpty()&&!offline&&!busy
                Surface(onClick={error=null;waitingId=id},enabled=enabled,modifier=Modifier.fillMaxWidth(),
                    shape=RoundedCornerShape(18.dp),color=scheme.surfaceVariant){
                    Row(Modifier.padding(14.dp),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                            Text(item.getString("name"),fontWeight=FontWeight.Medium)
                            Text(subtitle,fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                            if(choices.isEmpty()&&date>=calendar.getString("today"))
                                Text(item.optString("reason","Нет свободного времени"),fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                        }
                        if(enabled)Text(action,color=scheme.primary,fontWeight=FontWeight.Medium)
                    }
                }
                if(waitingId==id){
                    fun closeBooking(){if(!busy){waitingId=null;error=null}}
                    var selected by remember(item){mutableStateOf(choices.firstOrNull()?.getString("start"))}
                    DiaryDialog(onDismissRequest=::closeBooking,title={Text(item.getString("name"))},text={
                        Text(TrenCalendarText.day(LocalDate.parse(date))+" · "+subtitle,fontSize=TrenDesignTokens.typeCaption.sp)
                        if(previous.isNotEmpty()&&choices.none{it.getString("start")==previous})
                            Text("Время $previous недоступно. Выбери другое.",color=scheme.onSurfaceVariant)
                        val times=item.getJSONArray("times")
                        Column(Modifier.fillMaxWidth().heightIn(max=232.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)){
                            for(option in choices){
                                val time=option.getString("start")
                                val hint=when{
                                    option.optBoolean("join")->" · в группу"
                                    time==previous->" · прежнее время"
                                    (0 until times.length()).any{times.getString(it)==time}->" · из заявки"
                                    else->""
                                }
                                ShellButton(time+hint,{selected=time},enabled=!busy,selected=selected==time)
                            }
                        }
                        error?.let{Text(it,color=scheme.error)}
                    },confirmButton={
                        ShellButton("$action на "+selected.orEmpty(),{
                            val body=JSONObject().put("memberId",id).put("date",date).put("start",selected)
                            if(current.isNotBlank())body.put("operation","move").put("sessionId",item.getString("currentId")).put("manualTime",true)
                            else body.put("operation","book").put("cancelledId",item.opt("cancelledId"))
                            amend(calendar,body)
                        },enabled=!busy&&selected!=null,primary=true)
                    },dismissButton={ShellButton("Отмена",::closeBooking,enabled=!busy)})
                }
            }
        }
        val missing=draft.getJSONArray("unassigned").objects().filter{!published&&it.getString("date")==date}
        if(missing.isNotEmpty()){
            val past=date<calendar.getString("today")
            Text(if(past||published)"Без записи" else "Ожидают назначения",fontWeight=FontWeight.Medium)
            for(v in missing){
                val id=v.getString("id")
                val times=v.getJSONArray("times").let{a->(0 until a.length()).joinToString(", "){a.getString(it)}}
                val options=if(calendar.optInt("waitingRevision",-1)==draft.getInt("revision"))
                    day.optJSONArray("waiting")?.objects()?.firstOrNull{it.getString("id")==id}
                        ?.optJSONArray("choices")?.objects().orEmpty() else emptyList()
                val reason=when{
                    offline->"Для записи нужен интернет."
                    past->"День прошёл. Записать задним числом нельзя."
                    options.isEmpty()->"Обнови дневник, чтобы проверить время."
                    options.all{it.has("reason")}->"Нет доступного времени из заявки."
                    else->null
                }
                Surface(onClick={error=null;waitingId=id},enabled=!offline&&!busy,modifier=Modifier.fillMaxWidth(),
                    shape=RoundedCornerShape(16.dp),color=scheme.surfaceVariant){
                    Row(Modifier.padding(horizontal=14.dp,vertical=11.dp),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                            Text(v.getString("name"),fontSize=TrenDesignTokens.typeBody.sp,fontWeight=FontWeight.Medium)
                            Text(times,fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                        }
                        Text(if(offline)"Офлайн" else if(reason==null)"Назначить" else "Подробнее",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.error)
                    }
                }
                if(waitingId==id){
                    fun closeWaiting(){if(!busy){waitingId=null;error=null}}
                    CalendarPopup({closeWaiting()}){
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                            Text(v.getString("name"),fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeHeading.sp)
                            Text(TrenCalendarText.day(LocalDate.parse(date)),fontSize=TrenDesignTokens.typeBody.sp,color=scheme.onSurfaceVariant)
                            Text(reason?:"Выбери время из заявки",fontSize=TrenDesignTokens.typeBody.sp)
                            if(!past&&!published){
                                var selected by remember(id){mutableStateOf<String?>(null)}
                                for(option in options){
                                    val start=option.getString("start")
                                    val label=waitingLabel(option,draft)
                                    if(option.has("reason"))Text(label,color=scheme.onSurfaceVariant,fontSize=TrenDesignTokens.typeBody.sp)
                                    else ShellButton(label,{selected=start},enabled=!busy,selected=selected==start)
                                }
                                val chosen=options.firstOrNull{it.getString("start")==selected&&!it.has("reason")}
                                if(reason==null)ShellButton("Записать"+(selected?.let{" на $it"}?:""),{
                                    chosen?.let{save(waitingEdit(week,draft,date,id,it))}
                                },enabled=!busy&&chosen!=null,primary=true)

                            }
                            error?.let{Text(it,color=scheme.error)}
                            ShellButton(if(reason==null)"Отмена" else "Закрыть",{closeWaiting()},enabled=!busy,danger=true)
                        }
                    }
                }
            }
        }
        if(draft.getJSONArray("missingWindows").let{a->(0 until a.length()).any{a.getString(it)==date}})
            Text("Личное окно не распределено.",color=scheme.error,fontSize=TrenDesignTokens.typeCaption.sp)
        if(!published&&ready)ShellButton("Утвердить неделю",{error=null;publicationTarget=calendar},enabled=!offline&&!busy,primary=true)
        if(waitingId==null&&slotMenu==null&&error!=null&&target==null&&publicationTarget==null&&amendTarget==null&&moveTarget==null&&attendanceTarget==null)Text(error.orEmpty(),color=scheme.error,fontSize=TrenDesignTokens.typeCaption.sp)
    }
    publicationTarget?.takeUnless{offline}?.let{confirmed->
        val withdrawing=confirmed.optJSONObject("publication")?.optString("state")=="published"
        val prompt=weekPrompt(confirmed.getJSONObject("draft"),withdrawing)
        fun dismissWeek(){if(!busy){publicationTarget=null;error=null}}
        CalendarPopup({dismissWeek()}){
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Text(prompt.title,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeHeading.sp,lineHeight=24.sp)
                Text(TrenCalendarText.week(LocalDate.parse(confirmed.getString("week"))),color=scheme.onSurfaceVariant,fontSize=TrenDesignTokens.typeBody.sp)
                Text(prompt.message,fontSize=TrenDesignTokens.typeBody.sp,lineHeight=21.sp)
                if(prompt.warning.isNotEmpty())Text(prompt.warning,color=scheme.error,fontSize=TrenDesignTokens.typeBody.sp,lineHeight=20.sp)
                error?.let{Text(it,color=scheme.error)}
                ShellButton(if(busy)"Сохранение…" else prompt.action,{changePublication(confirmed,withdrawing)},enabled=!busy,primary=true)
                ShellButton("Отмена",{dismissWeek()},enabled=!busy)
            }
        }
    }
    attendanceTarget?.takeUnless{offline||!published}?.let{edit->
        val session=edit.calendar.getJSONArray("publishedSessions").getJSONObject(edit.index)
        val marks=edit.calendar.getJSONObject("attendance").getJSONObject(session.getString("id"))
        val pending=awaiting
        val dismiss:()->Unit={if(!busy){attendanceTarget=null;error=null}}
        if(pending==null){
            NativeAttendanceDialog(session,marks,busy,error,dismiss,attendanceId){statuses,charges->
                mark(edit.calendar,session,marks,statuses,charges)
            }
        }else{
            val person=session.getJSONArray("members").objects().first{it.getString("id") in pending.choices}
            val id=person.getString("id")
            val status=pending.choices.getValue(id)
            var paying by remember(pending){mutableStateOf(false)}
            var paid by remember(pending){mutableStateOf(false)}
            fun resolve(debit:Boolean){
                mark(edit.calendar,session,pending.marks,JSONObject().put(id,status),JSONObject().put(id,debit))
            }
            if(paying)NativePaymentsDialog(token,groupId,id,person.getString("name"),foreground,
                onDismiss={paying=false},onAuthFailure=onAuthFailure,entry=CardPage.PAY,
                onReceiptSaved={paid=true;paying=false;onPaymentClosed()})
            else DiaryDialog(onDismissRequest=dismiss,title={Text(person.getString("name"))},text={
                Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
                    Text(if(paid)"Оплата записана. Занятие ещё не списано." else "На дату тренировки нет оплаченных занятий.")
                    Text(TrenCalendarText.day(LocalDate.parse(session.getString("date")))+" · "+session.getString("start")+" · "+attendanceLabel(status))
                    if(pending.saved)Text("Другие отметки сохранены.",fontSize=TrenDesignTokens.typeCaption.sp)
                    if(pending.choices.size>1)Text("Клиентов без доступных занятий: "+pending.choices.size,fontSize=TrenDesignTokens.typeCaption.sp)
                    if(paid)ShellButton("Списать занятие",{resolve(true)},enabled=!busy,primary=true)
                    else ShellButton("Зарегистрировать оплату",{paying=true},enabled=!busy,primary=true)
                    ShellButton("Отметить без списания",{resolve(false)},enabled=!busy)
                    error?.let{Text(it,color=scheme.error)}
                }
            },confirmButton={ShellButton("Отмена",dismiss,enabled=!busy)})
        }
    }
    moveTarget?.takeUnless{offline}?.let{edit->
        ScheduleMoveDialog(edit.calendar,edit.index,edit.time,busy,error,{if(!busy){moveTarget=null;error=null}}){body->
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
    var start by remember{mutableStateOf(original?.getString("start")?:"08:00")}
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
    val keep=if(kind==original?.optString("trainingType"))originalMembers else emptyList()
    val candidates=(keep+slot?.optJSONArray("requests")?.objects().orEmpty().filter{it.getString("trainingType")==kind}).distinctBy{it.getString("id")}
    val limit=if(kind=="personal")1 else draft.getInt("capacity")
    val valid=if(kind=="window")slot!=null else selected.isNotEmpty()&&selected.size<=limit&&selected.all{id->candidates.any{it.getString("id")==id}}
    fun body(operation:String)=JSONObject().put("week",calendar.getString("week")).put("revision",draft.getInt("revision"))
        .put("operation",operation).put("index",index)
    DiaryDialog(onDismissRequest=onDismiss,
        title={Text(if(index<0)"Добавить тренировку" else "Изменить тренировку")},
        text={
            Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(regroup.isNotEmpty()){
                    Text(original?.getString("start").orEmpty()+" · "+originalMembers.joinToString(", "){it.getString("name")})
                    ShellButton("Назад",{regroup=""},enabled=!busy)
                    if(regroup=="swap"){
                        Text("Поменять местами с",fontWeight=FontWeight.Medium)
                        if(swapTargets.isEmpty())Text("Нет тренировок, которые можно поменять местами.")
                        for((i,session) in swapTargets)ShellButton(session.getString("start")+" · "+sessionNames(session),{swapTarget=i},enabled=!busy,selected=swapTarget==i)
                        val selectedTarget=swapTargets.firstOrNull{it.index==swapTarget}?.value
                        if(original!=null&&selectedTarget!=null){
                            Text(original.getString("start")+" → "+selectedTarget.getString("start")+" · "+sessionNames(original))
                            Text(selectedTarget.getString("start")+" → "+original.getString("start")+" · "+sessionNames(selectedTarget))
                        }
                    }else if(regroup=="merge"){
                        Text("Объединить с",fontWeight=FontWeight.Medium)
                        if(mergeTargets.isEmpty())Text("Нет подходящих тренировок для объединения.")
                        for((i,session) in mergeTargets)ShellButton(session.getString("start")+" · "+sessionNames(session),{mergeTarget=i},enabled=!busy,selected=mergeTarget==i)
                    }else{
                        Text("Отделить участника",fontWeight=FontWeight.Medium)
                        for(person in originalMembers)ShellButton(person.getString("name"),{splitMember=person.getString("id");splitStart=""},enabled=!busy,selected=splitMember==person.getString("id"))
                        Text("Новое время",fontWeight=FontWeight.Medium)
                        if(splitMember.isNotEmpty()&&splitSlots.isEmpty())Text("Нет свободного времени, выбранного участником.")
                        for(row in splitSlots.chunked(3))Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                            row.forEach{s->val time=s.getString("start");DraftOption(time,time==splitStart,busy){splitStart=time}}
                            repeat(3-row.size){Spacer(Modifier.weight(1f))}
                        }
                    }
                }else{
                ScheduleWheels(calendar,date,start,{date=it},{start=it})
                if(original?.optString("trainingType")!="window"){
                    TrenSegments(listOf("Обычная","Персональная"),if(kind=="regular")0 else 1,!busy){n->
                        val next=if(n==0)"regular" else "personal"
                        if(kind!=next){kind=next;selected=emptySet()}
                    }
                }
                if((day.optJSONArray("windowSlots")?.length()?:0)>0)ShellButton("Личное окно тренера",{kind="window";selected=emptySet()},enabled=!busy,selected=kind=="window")
                if(kind!="window"){
                    Text("Участники · до "+limit,fontWeight=FontWeight.Medium)
                    for(person in candidates){
                        val id=person.getString("id")
                        ShellButton(person.getString("name"),{
                            selected=if(id in selected)selected-id else if(limit==1)setOf(id) else selected+id
                        },enabled=!busy&&(id in selected||selected.size<limit||limit==1),primary=id in selected)
                    }
                }
                if(clientTraining(original)&&!remove)ShellButton("Поменять тренировки местами",{regroup="swap";swapTarget=-1},enabled=!busy)
                if(original?.getString("trainingType")=="regular"&&!remove){
                    ShellButton("Объединить тренировки",{regroup="merge";mergeTarget=-1},enabled=!busy)
                    if(originalMembers.size>1)ShellButton("Разделить тренировку",{regroup="split";splitMember="";splitStart=""},enabled=!busy)
                }
                if(index>=0)ShellButton("Удалить тренировку",{remove=true},enabled=!busy,danger=true)
                if(remove){
                    Text("Снять это назначение? Заявка клиента останется.")
                    ShellButton("Подтвердить удаление",{onSave(body("delete"))},enabled=!busy,danger=true)
                    ShellButton("Отмена удаления",{remove=false},enabled=!busy,danger=true)
                }
                }
                error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=TrenDesignTokens.typeCaption.sp)}
            }
        },
        confirmButton={
            when(regroup){
                "swap"->ShellButton("Поменять местами",{onSave(body("swap").put("targetIndex",swapTarget))},enabled=!busy&&swapTargets.any{it.index==swapTarget},primary=true)
                "merge"->ShellButton("Объединить",{onSave(body("merge").put("targetIndex",mergeTarget))},enabled=!busy&&mergeTargets.any{it.index==mergeTarget},primary=true)
                "split"->ShellButton("Разделить",{onSave(body("split").put("start",splitStart).put("members",JSONArray(listOf(splitMember))))},enabled=!busy&&splitSlots.any{it.getString("start")==splitStart},primary=true)
                else->ShellButton(if(busy)"Сохранение…" else "Сохранить",{onSave(body(if(index<0)"add" else "replace").put("manualTime",index>=0).put("date",date).put("start",start).put("trainingType",kind).put("members",JSONArray(selected.sorted())))},enabled=valid&&!busy&&!remove,primary=true)
            }
        },
        dismissButton={ShellButton("Отмена",onDismiss,enabled=!busy)})
}
@Composable
private fun ScheduleMoveDialog(calendar:JSONObject,index:Int,initialTime:String?,busy:Boolean,error:String?,onDismiss:()->Unit,onSave:(JSONObject)->Unit){
    val published=calendar.optJSONObject("publication")?.optString("state")=="published"
    val draft=calendar.getJSONObject("draft")
    val original=(if(published)calendar.getJSONArray("publishedSessions") else draft.getJSONArray("sessions")).getJSONObject(index)
    val kind=original.getString("trainingType")
    val members=original.getJSONArray("members").objects().map{it.getString("id")}.sorted()
    val days=calendar.getJSONArray("days").objects()
    var date by remember{mutableStateOf(original.getString("date"))}
    var start by remember{mutableStateOf(initialTime?:original.getString("start"))}
    val valid=date!=original.getString("date")||start!=original.getString("start")
    DiaryDialog(onDismissRequest=onDismiss,title={Text("Перенос тренировки")},text={
        if(members.isNotEmpty())Text(sessionNames(original))
        ScheduleWheels(calendar,date,start,{date=it},{start=it})
        error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
    },
        confirmButton={ShellButton("Подтвердить перенос",enabled=valid&&!busy,primary=true,onClick={
            val body=JSONObject().put("manualTime",true).put("date",date).put("start",start)
            if(published)body.put("operation","move").put("sessionId",original.getString("id"))
            else body.put("week",calendar.getString("week")).put("revision",draft.getInt("revision")).put("operation","replace")
                .put("index",index).put("trainingType",kind).put("members",JSONArray(members))
            onSave(body)
        })},
        dismissButton={ShellButton("Отмена",onDismiss,enabled=!busy)})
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
    val valid=date!=original.getString("date")||start!=original.getString("start")
    fun body(operation:String)=JSONObject().put("sessionId",original.getString("id")).put("operation",operation)
    DiaryDialog(onDismissRequest=onDismiss,title={Text("Изменить тренировку")},
        text={Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(titleFor(kind)+(if(kind!="window")" · "+sessionNames(original) else ""))
            if(replacing){
                Text(TrenCalendarText.date(original.getString("date"))+" · "+original.getString("start")+" — "+original.getString("end"))
                ShellButton("Назад",{replacing=false},enabled=!busy)
                Text("Кого заменить",fontWeight=FontWeight.Medium)
                for(person in originalMembers)ShellButton(person.getString("name"),{removedMember=person.getString("id")},enabled=!busy,selected=removedMember==person.getString("id"))
                Text("Новый участник",fontWeight=FontWeight.Medium)
                if(candidates.isEmpty())Text("Нет подходящих активных клиентов.")
                for(person in candidates){
                    val id=person.getString("id")
                    ShellButton(person.getString("name")+(if(requested(id))"" else " · вне заявки"),{newMember=id;confirmOutside=false},enabled=!busy,selected=newMember==id)
                }
                if(newMember.isNotBlank()&&!requested(newMember))Row(verticalAlignment=Alignment.CenterVertically){
                    TrenSwitch(confirmOutside,LocalTrenGlassTheme.current.dark,{confirmOutside=it},enabled=!busy,label="Вне заявки")
                    Text("Подтверждаю назначение вне заявки клиента",modifier=Modifier.weight(1f))
                }
                Text("Участники получат уведомления. Время и формат останутся прежними.")
            }else{
            ScheduleWheels(calendar,date,start,{date=it},{start=it})
            if(!cancel&&kind!="window")ShellButton("Заменить участника",{replacing=true;removedMember="";newMember="";confirmOutside=false},enabled=!busy)
            if(!cancel)ShellButton("Отменить тренировку",{cancel=true},enabled=!busy,danger=true)
            else{
                Text("Тренировка будет отменена. Списаний не будет.")
                ShellButton("Подтвердить отмену",{onSave(body("cancel"))},enabled=!busy,danger=true)
                ShellButton("Назад",{cancel=false},enabled=!busy)
            }
            }
            error?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=TrenDesignTokens.typeCaption.sp)}
        }},confirmButton={
            if(replacing)ShellButton("Подтвердить замену",enabled=replacementValid&&!busy,primary=true,onClick={
                onSave(body("replaceMember").put("removedMemberId",removedMember).put("newMemberId",newMember).put("confirmOutsideRequest",confirmOutside))
            })
            else ShellButton(if(busy)"Сохранение…" else "Подтвердить перенос",{onSave(body("move").put("manualTime",true).put("date",date).put("start",start))},enabled=valid&&!busy&&!cancel,primary=true)
        },
        dismissButton={ShellButton("Закрыть",onDismiss,enabled=!busy)})
}
@Composable
internal fun NativePublishedSessionCard(session:JSONObject){
    val scheme=MaterialTheme.colorScheme
    val partners=session.optJSONArray("partners")?.let{a->(0 until a.length()).map{a.getString(it)}}.orEmpty()
    Surface(color=scheme.surface,modifier=Modifier.fillMaxWidth()){
        Row(Modifier.padding(horizontal=TrenDesignTokens.edge.dp,vertical=12.dp),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.widthIn(min=48.dp)){
                Text(session.getString("start"),fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp)
                Text(session.getString("end"),fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                Text(if(session.getString("trainingType")=="personal")"Персональная тренировка" else "Тренировка",fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeCaption.sp)
                if(partners.isNotEmpty())Text("Вместе с: "+partners.joinToString(", "),fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                if(session.optBoolean("cancelled"))Text("Отменено",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.error)
                else session.optJSONObject("previous")?.let{old->Text("Перенесено: "+TrenCalendarText.date(old.getString("date"))+" · "+old.getString("start"),fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)}
                session.optString("attendanceStatus").takeIf{it.isNotBlank()||session.has("paidMinor")}?.let{status->
                    if(status.isNotBlank())Text(attendanceLabel(status),fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                    if(session.has("paidMinor")){
                        val label=if(session.optString("trainingType")=="personal")"Оплачено" else "Оплачено (расчётно)"
                        Text("$label · "+rub(session.getLong("paidMinor")).replace(' ','\u00a0'),fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeCaption.sp)
                    }else if(status=="present")Text(if(session.optString("trainingType")=="personal")"Оплата не отмечена" else "Без списания",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                }
            }

        }
    }
}
// Keep server indices stable even when inserting rows before a training.
internal fun diaryTimeline(day:JSONObject,rows:List<IndexedValue<JSONObject>>,showFree:Boolean):List<IndexedValue<JSONObject>>{
    val pauses=day.optJSONArray("breaks")?.objects().orEmpty().map{IndexedValue(-2,it)}
    if(!showFree)return (rows+pauses).sortedBy{it.value.getString("start")}
    val free=day.optJSONArray("slots")?.objects().orEmpty().filter{slot->
        rows.none{(_,session)->slot.getString("start")<session.getString("end") &&
            session.getString("start")<slot.getString("end")}
    }
    return (rows+pauses+free.map{IndexedValue(-1,it)}).sortedBy{it.value.getString("start")}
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
    val assigned=sessionsOnDay.filterNot{it.optBoolean("manualPersonal")}.flatMap{it.getJSONArray("members").objects()}.filterNot{it.optBoolean("extraRegular")}.map{it.getString("id")}.toSet()
    return slot.optJSONArray("requests")?.objects().orEmpty().filter{
        it.optString("trainingType")=="regular"&&it.getString("id") !in assigned
    }
}
internal data class WeekPrompt(val title:String,val message:String,val warning:String,val action:String)
internal fun weekPrompt(draft:JSONObject,withdraw:Boolean):WeekPrompt{
    if(withdraw)return WeekPrompt("Скрыть неделю у клиентов?",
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
            .getJSONArray("members").objects().joinToString(" - "){it.getString("name")}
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

@Composable internal fun BreakRow(interval:JSONObject,enabled:Boolean,onOpen:()->Unit){
    val dark=LocalTrenGlassTheme.current.dark
    val amber=androidx.compose.ui.graphics.Color(if(dark)0xFFFFC46B else 0xFF874700)
    Row(Modifier.fillMaxWidth().background(amber.copy(alpha=if(dark).15f else .09f))
        .clickable(enabled=enabled,onClickLabel="Изменить перерыв",onClick=onOpen)
        .padding(horizontal=TrenDesignTokens.edge.dp,vertical=15.dp),verticalAlignment=Alignment.CenterVertically){
        Text(interval.getString("start")+"  –  "+interval.getString("end"),Modifier.weight(1f),fontSize=TrenDesignTokens.typeBody.sp,color=amber)
        Text(if(enabled)"Перерыв  ›" else "Перерыв",fontSize=TrenDesignTokens.typeCaption.sp,color=amber,fontWeight=FontWeight.Medium)
    }
}
