package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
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
import org.json.JSONArray
import java.math.BigDecimal
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

private fun rub(minor:Long)=BigDecimal.valueOf(minor,2).toPlainString()+" ₽"
private fun minor(value:String):Long?=try{
    val text=value.trim().replace(',','.')
    require(Regex("[0-9]{1,8}(\\.[0-9]{1,2})?").matches(text))
    text.toBigDecimal().movePointRight(2).longValueExact().takeIf{it in 1L..1000000000L}
}catch(_:Exception){null}

@Composable
private fun ChargeRow(event:JSONObject){
    fun dateText(iso:String)=TrenCalendarText.date(iso)
    val session=if(event.has("date"))dateText(event.getString("date"))+" · "+event.optString("start")+"–"+event.optString("end")
        else "Неделя с "+dateText(event.getString("week"))
    val mark=if(event.has("markAtEvent"))" · "+attendanceLabel(event.optString("markAtEvent")) else ""
    val local=event.optString("operationLocal")
    val operation=if(local.isNotEmpty())dateText(local.take(10))+" "+local.drop(11)+" · "+event.optString("timezone") else event.optString("createdAt")
    Column(Modifier.fillMaxWidth().padding(vertical=4.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
        Text(session,fontWeight=FontWeight.Medium)
        Text((if(event.optInt("delta")==1)"Списано 1 занятие" else "Возвращено 1 занятие")+mark,fontSize=14.sp)
        Text("Операция: "+operation,fontSize=12.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AttendanceStats(data:JSONObject){
    val months=data.optJSONArray("attendanceMonths")?.objects().orEmpty()
    val formatter=remember{DateTimeFormatter.ofPattern("LLLL yyyy",Locale.forLanguageTag("ru"))}
    var selected by remember(data){mutableStateOf(-1)}
    var expanded by remember(data){mutableStateOf(false)}
    val row=months.getOrNull(selected)?:data
    fun title(item:JSONObject)=YearMonth.parse(item.getString("month")).format(formatter)
    if(months.isNotEmpty()){
        Box{
            ShellButton(if(selected<0)"За всё время" else title(row),{expanded=true})
            DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}){
                DropdownMenuItem(text={Text("За всё время")},onClick={selected=-1;expanded=false})
                months.forEachIndexed{i,item->
                    DropdownMenuItem(text={Text(title(item))},onClick={selected=i;expanded=false})
                }
            }
        }
    }
    Text("Посещено: "+row.optLong("presentCount")+" · Пропущено: "+row.optLong("absentCount"),fontWeight=FontWeight.SemiBold)
    if(!data.has("attendanceMonths"))return
    if(row.optLong("presentCount")+row.optLong("absentCount")==0L){
        Text("Пока нет отметок.",fontSize=13.sp)
        return
    }
    Text("Обычные занятия",fontSize=13.sp)
    Text("Посещено со списанием: "+row.optLong("chargedPresent")+" · без списания: "+row.optLong("unchargedPresent"),fontSize=14.sp)
    Text("Пропущено со списанием: "+row.optLong("chargedAbsent")+" · без списания: "+row.optLong("unchargedAbsent"),fontSize=14.sp)
    if(row.optLong("personalPresent")+row.optLong("personalAbsent")>0L)
        Text("Персональные · посещено: "+row.optLong("personalPresent")+" · пропущено: "+row.optLong("personalAbsent"),fontSize=13.sp)
}

private class LedgerRows(source:JSONObject?,val kind:String,key:String){
    val items=source?.optJSONArray(key)?.objects().orEmpty().toMutableStateList()
    var before by mutableStateOf(if(source==null||source.isNull(kind+"Before"))"" else source.getString(kind+"Before"))
}

@Composable
internal fun NativePaymentsDialog(token:String,groupId:String,clientId:String?,title:String,foreground:Boolean,onDismiss:()->Unit,onAuthFailure:()->Unit,
    entry:CardPage=CardPage.HOME,onReceiptSaved:(()->Unit)?=null,actions:(@Composable (LayerBackdrop,()->Unit)->Unit)?=null){
    val scope=rememberCoroutineScope()
    var data by remember{mutableStateOf<JSONObject?>(null)}
    var busy by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    var amount by remember{mutableStateOf("")}
    var paidOn by remember{mutableStateOf("")}
    var personalPaidOn by remember{mutableStateOf("")}
    var periodStart by remember{mutableStateOf("")}
    var periodEnd by remember{mutableStateOf("")}
    var pending by remember{mutableStateOf<JSONObject?>(null)}
    var confirmation by remember{mutableStateOf<JSONObject?>(null)}
    var screen by remember{mutableStateOf(entry)}
    val homeScroll=rememberScrollState()
    var editing by remember{mutableStateOf(false)}
    var discard by remember{mutableStateOf(false)}
    var menu by remember{mutableStateOf(false)}
    var profileMessage by remember{mutableStateOf<String?>(null)}
    var showHealth by remember{mutableStateOf(false)}
    LaunchedEffect(foreground){if(!foreground)showHealth=false}
    var showPrograms by remember{mutableStateOf(false)}
    var showProgress by remember{mutableStateOf(false)}
    fun accept(result:JSONObject){
        data=result;pending=null
        amount=result.optJSONObject("tariff")?.optLong("priceMinor")?.let{BigDecimal.valueOf(it,2).stripTrailingZeros().toPlainString()}?:""
        paidOn=result.optString("today");personalPaidOn=paidOn;periodStart="";periodEnd=""
    }
    fun failure(e:Exception){
        error=when((e as? NativeFailure)?.status){401->"Сессия истекла.";404->"Данные недоступны.";409->(e as? NativeFailure)?.detail?.takeIf{it.isNotBlank()}?:"История или тариф изменились. Обнови данные.";400->"Проверь сумму и даты.";else->"Сервер не подтвердил операцию. Обнови историю перед новой записью."}
        if((e as? NativeFailure)?.status==401)onAuthFailure()
    }
    fun reload(){
        if(busy)return
        busy=true;error=null
        scope.launch{
            try{accept(withContext(Dispatchers.IO){NativeApi.payments(token,groupId,clientId)})}
            catch(e:CancellationException){throw e}
            catch(e:Exception){failure(e)}
            finally{busy=false}
        }
    }
    LaunchedEffect(token,groupId,clientId){
        try{accept(withContext(Dispatchers.IO){NativeApi.payments(token,groupId,clientId)})}
        catch(e:CancellationException){throw e}
        catch(e:Exception){failure(e)}
        finally{busy=false}
    }
    fun send(body:JSONObject){
        if(busy)return
        busy=true;error=null;pending=body
        scope.launch{
            try{
                accept(withContext(Dispatchers.IO){NativeApi.recordPayment(token,groupId,body)})
                if(screen==CardPage.PAY)screen=CardPage.BALANCE
                profileMessage="Запись сохранена."
                if(body.optString("action")=="receipt")onReceiptSaved?.invoke()
            }
            catch(e:CancellationException){throw e}
            catch(e:Exception){failure(e);if(e is NativeFailure&&e.status in 400..499)pending=null}
            finally{busy=false}
        }
    }
    val current=data
    val charges=remember(current){LedgerRows(current,"charges","chargeEvents")}
    val receipts=remember(current){LedgerRows(current,"payments","events")}
    val individual=remember(current){LedgerRows(current?.optJSONObject("personal"),"personal","events")}
    val training=remember(current){LedgerRows(current?.optJSONObject("card"),"training","history")}
    val completed=remember(current){LedgerRows(current?.optJSONObject("personal"),"completed","sessions")}
    fun older(rows:LedgerRows){
        val before=rows.before
        if(busy||before.isEmpty()||pending!=null)return
        busy=true;error=null
        scope.launch{
            try{
                val page=withContext(Dispatchers.IO){NativeApi.olderOperations(token,groupId,clientId,rows.kind,before)}
                if(data!==current||rows.before!=before)return@launch
                val next=if(page.isNull("next"))"" else page.getString("next")
                check(next!=before)
                rows.items.addAll(page.getJSONArray("items").objects())
                rows.before=next
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                if(e is NativeFailure && e.status==401)onAuthFailure()
                else error="Не удалось загрузить историю. Попробуй ещё раз."
            }finally{busy=false}
        }
    }
    val tariff=current?.optJSONObject("tariff")
    val price=tariff?.optLong("priceMinor")?:0L
    val value=minor(amount)
    val monthly=tariff?.optString("mode")=="monthly"
    val units=if(value==null||price<=0)0L else if(monthly){if(value==price)tariff?.optLong("sessionCount")?:0L else 0L}else if(value%price==0L)value/price else 0L
    fun base(action:String)=JSONObject().put("action",action).put("clientId",clientId).put("operationId",UUID.randomUUID().toString()).put("revision",current?.optInt("revision")?:0)
    fun personalBase(action:String,sid:String)=base(action).put("sessionId",sid)
        .put("revision",current?.optJSONObject("personal")?.optInt("revision")?:0)
    fun preparePersonal(session:JSONObject){
        val personalPrice=tariff?.optLong("personalPriceMinor")?:0L
        if(personalPrice<=0)return
        try{
            val date=LocalDate.parse(personalPaidOn);require(date.toString()==personalPaidOn&&date<=LocalDate.parse(current!!.getString("today")))
        }catch(_:Exception){error="Укажи корректную дату оплаты.";return}
        confirmation=personalBase("personal_receipt",session.getString("sessionId"))
            .put("week",session.getString("week")).put("publicationRevision",session.getInt("publicationRevision"))
            .put("tariffRevision",tariff!!.getInt("revision")).put("amountMinor",personalPrice).put("paidOn",personalPaidOn)
    }
    fun prepare(){
        if(value==null||units !in 1L..10000L||tariff==null)return
        try{
            val date=LocalDate.parse(paidOn);require(date.toString()==paidOn&&date<=LocalDate.parse(current!!.getString("today")))
            if(monthly){val start=LocalDate.parse(periodStart);val end=LocalDate.parse(periodEnd);require(start.toString()==periodStart&&end.toString()==periodEnd&&end>=start)}
        }catch(_:Exception){error="Укажи корректные даты (ДД.ММ.ГГГГ).";return}
        confirmation=base("receipt").put("amountMinor",value).put("units",units).put("tariffRevision",tariff.getInt("revision"))
            .put("paidOn",paidOn).put("periodStart",if(monthly)periodStart else JSONObject.NULL).put("periodEnd",if(monthly)periodEnd else JSONObject.NULL)
    }
    val home=screen==CardPage.HOME
    val childOpen=showHealth||showProgress||showPrograms
    val rootActive=home&&!busy&&!menu&&!childOpen
    fun closeRoot(){
        if(rootActive&&screen==CardPage.HOME)onDismiss()
    }
    fun leaveSection(from:CardPage){
        when(cardBackAction(entry,screen,from,busy||menu||childOpen,editing,pending!=null)){
            CardBack.IGNORE->return
            CardBack.DISCARD->discard=true
            CardBack.CHECK->error="Сначала проверь результат операции."
            CardBack.DIRECT_EXIT->onDismiss()
            CardBack.OVERVIEW->{screen=CardPage.HOME;profileMessage=null;error=null}
        }
    }
    @Composable fun overview(active:Boolean){
        if(current!=null){
            ClientOverview(current,active&&!busy,training.items.size.toString()+(if(training.before.isNotEmpty())"+" else ""),
                rub(current.optLong("paidMinor"))){target->
                error=null;profileMessage=null
                when(target){
                    CardPage.HEALTH->if(foreground)showHealth=true
                    CardPage.PROGRAM->showPrograms=true
                    CardPage.PROGRESS->showProgress=true
                    else->screen=target
                }
            }
            ShellButton("Готово",::closeRoot,enabled=active&&!busy)
        }
    }
    // Keep the real overview mounted. Section gestures only own the foreground layer.
    val page=screen
    Dialog(onDismissRequest={if(page==CardPage.HOME)closeRoot() else leaveSection(page)},
        properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false,
            dismissOnBackPress=!busy&&!menu&&!childOpen,dismissOnClickOutside=false)){
        val layer=rememberLayerBackdrop()
        Box(Modifier.fillMaxSize()){
        if(entry==CardPage.HOME){
            ClientSheet(rootActive,::closeRoot,Modifier
                .then(if(android.os.Build.VERSION.SDK_INT>=33)Modifier.layerBackdrop(layer) else Modifier)
                .then(if(!home||menu||childOpen)Modifier.clearAndSetSemantics{} else Modifier)){close->
                Column(Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal=16.dp)){
                    Row(Modifier.fillMaxWidth().padding(bottom=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        TrenIconButton(R.drawable.ic_card_close,"Закрыть карточку",close,rootActive)
                        Text(if(clientId==null)title else CardPage.HOME.title,Modifier.weight(1f),fontSize=20.sp,fontWeight=FontWeight.Bold,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                        if(actions!=null)TrenIconButton(R.drawable.ic_card_more,"Действия с клиентом",{menu=true},rootActive)
                        else Spacer(Modifier.width(TrenDesignTokens.iconHit.dp))
                    }
                    Column(Modifier.weight(1f).verticalScroll(homeScroll,enabled=rootActive).padding(bottom=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                        if(home){
                            ClientLoading(busy)
                            error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                            if(current==null&&!busy&&error!=null)ShellButton("Повторить загрузку",::reload)
                        }
                        overview(rootActive)
                    }
                }
            }
        }
        if(!home)ClientSheet(!busy&&!menu,{leaveSection(page)},nested=true,guarded=editing||pending!=null){navigate->
            Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(horizontal=16.dp)){
                Row(Modifier.fillMaxWidth().padding(bottom=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    TrenIconButton(R.drawable.ic_chevron_left,"Назад",navigate,!busy)
                    Text(page.title,fontSize=20.sp,fontWeight=FontWeight.Bold,textAlign=androidx.compose.ui.text.style.TextAlign.Center,modifier=Modifier.weight(1f))
                    Spacer(Modifier.width(TrenDesignTokens.iconHit.dp))
                }
                val scroll=key(page,editing){rememberScrollState()}
                Column(Modifier.weight(1f).verticalScroll(scroll).padding(bottom=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    ClientLoading(busy)
                    error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                    if(current!=null){
                        if(screen in listOf(CardPage.PROFILE,CardPage.GOALS,CardPage.FORMAT,CardPage.TRAINING))
                        current.optJSONObject("card")?.let{card->
                            NativeClientCardSection(screen,editing,{editing=true;profileMessage=null},card,clientId!=null,!busy&&pending==null,
                                history=training.items,hasMore=training.before.isNotEmpty(),loadMore={older(training)},
                                onSave={fields->
                                    if(!busy&&pending==null&&(clientId!=null||!card.optJSONObject("profile")!!.optBoolean("clientSubmitted"))){
                                        busy=true;error=null;profileMessage=null
                                        scope.launch{
                                            try{accept(withContext(Dispatchers.IO){NativeApi.recordPayment(token,groupId,fields.put("action",if(clientId==null)"card_initial" else "card_profile").apply{if(clientId!=null)put("clientId",clientId)})});editing=false;profileMessage="Карточка сохранена."}
                                            catch(e:CancellationException){throw e}
                                            catch(e:Exception){failure(e)}
                                            finally{busy=false}
                                        }
                                    }
                                },onFormat={kind->
                                    if(clientId!=null&&!busy&&pending==null){
                                        busy=true;error=null;profileMessage=null
                                        scope.launch{
                                            try{val result=withContext(Dispatchers.IO){NativeApi.setTrainingType(token,groupId,clientId,kind);NativeApi.payments(token,groupId,clientId)}
                                                accept(result);profileMessage="Формат изменён."}
                                            catch(e:CancellationException){throw e}
                                            catch(e:Exception){failure(e)}
                                            finally{busy=false}
                                        }
                                    }
                                })
                        }
                        if(screen==CardPage.ATTENDANCE)AttendanceStats(current)
                        if(screen==CardPage.BALANCE){
                        Text("Оплачено: "+rub(current.optLong("paidMinor")),fontWeight=FontWeight.SemiBold)
                        Text("Начислено занятий: "+current.optLong("purchasedUnits"),fontWeight=FontWeight.SemiBold)
                        if(current.has("remainingUnits")){
                            Text("Осталось: "+current.optLong("remainingUnits"),fontWeight=FontWeight.Bold,fontSize=20.sp)
                            Text("Использовано: "+current.optLong("usedUnits")+" из "+current.optLong("purchasedUnits"))
                            if(current.has("expiredUnits")){
                                if(current.optLong("unmatchedUnits")>0L) Text("Есть списания вне оплаченных периодов. Тренеру нужно проверить историю.",color=MaterialTheme.colorScheme.error)
                                else Text("Из остатка бессрочно: "+current.optLong("prepaidUnits")+" · Сгорело: "+current.optLong("expiredUnits")+" · Ещё не действует: "+current.optLong("futureUnits"),fontSize=13.sp)
                                Text("Абонемент действует по последний день включительно. Неиспользованные занятия сгорают. Разовая предоплата бессрочна.",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }else Text("Остаток пока недоступен.")
                        }
                        if(screen==CardPage.CHARGES){
                            val debits=charges.items
                            if(debits.isEmpty())Text("Пока нет списаний.")
                            debits.forEach{e->ChargeRow(e)}
                            if(charges.before.isNotEmpty())ShellButton("Показать более ранние операции",{older(charges)},enabled=!busy&&pending==null)
                        }
                        if(screen==CardPage.PAY&&clientId!=null){
                            if(tariff!=null){
                            Text(if(monthly)"Один абонемент: "+rub(price) else "За занятие: "+rub(price))
                            PayField(amount,{amount=it},"Сумма, ₽",!busy&&pending==null,true)
                            PaymentDateWheel(paidOn,"Дата оплаты",current.getString("today"),!busy&&pending==null,allowFuture=false){paidOn=it}
                            if(monthly){
                                PaymentDateWheel(periodStart,"Начало периода",current.getString("today"),!busy&&pending==null,allowFuture=true){periodStart=it}
                                PaymentDateWheel(periodEnd,"Конец периода",current.getString("today"),!busy&&pending==null,allowFuture=true){periodEnd=it}
                            }
                            Text(if(units in 1L..10000L)"Начислить занятий: "+units else "Сумма не соответствует тарифу.")
                            ShellButton("Подтвердить оплату",::prepare,enabled=!busy&&pending==null&&units in 1L..10000L,primary=true)
                            }else Text("Сначала настрой тариф группы.")
                        }
                        if(screen==CardPage.RECEIPTS){
                        val events=receipts.items
                        val reversed=events.filter{it.optString("kind")=="reverse"}.map{it.optString("receiptId")}.toSet()
                        if(events.isEmpty())Text("Пока нет оплат.")
                        events.forEach{e->
                            Surface(color=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(TrenDesignTokens.panelRadius.dp),modifier=Modifier.fillMaxWidth()){
                                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                                    Text((if(e.optString("kind")=="reverse")"Запись об оплате отменена · " else "Оплата: ")+rub(e.optLong("amountMinor")),fontWeight=FontWeight.SemiBold)
                                    Text(TrenCalendarText.date(e.optString("paidOn"))+" · "+e.optInt("units")+" занятий",fontSize=13.sp)
                                    if(!e.isNull("periodStart"))Text(TrenCalendarText.date(e.optString("periodStart"))+" — "+TrenCalendarText.date(e.optString("periodEnd")),fontSize=13.sp)
                                    if(clientId!=null&&e.optString("kind")=="receipt"&&e.optString("receiptId") !in reversed)
                                        ShellButton("Отменить запись об оплате",{confirmation=base("reverse").put("receiptId",e.getString("receiptId"))},enabled=!busy&&pending==null,danger=true)
                                }
                            }
                        }
                        if(receipts.before.isNotEmpty())ShellButton("Показать более ранние операции",{older(receipts)},enabled=!busy&&pending==null)
                        }
                        if(screen==CardPage.PERSONAL)current.optJSONObject("personal")?.let{personal->
                            val personalPrice=tariff?.optLong("personalPriceMinor")?:0L
                            Text("Оплачено отдельно: "+rub(personal.optLong("paidMinor")),fontWeight=FontWeight.SemiBold)
                            Text("Не расходуют абонемент. Оплата привязана к завершённому занятию.",fontSize=13.sp)
                            if(clientId!=null&&personalPrice>0)PaymentDateWheel(personalPaidOn,"Дата персональной оплаты",current.getString("today"),!busy&&pending==null,allowFuture=false){personalPaidOn=it}
                            if(clientId!=null&&personalPrice<=0)Text("Настрой персональный тариф группы.")
                            val sessions=completed.items
                            if(sessions.isEmpty())Text("Нет завершённых персональных тренировок.")
                            sessions.forEach{s->
                                Surface(color=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(TrenDesignTokens.panelRadius.dp),modifier=Modifier.fillMaxWidth()){
                                    Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                                        Text(TrenCalendarText.date(s.optString("date"))+" · "+s.optString("start"),fontWeight=FontWeight.SemiBold)
                                        Text(s.optString("timezone")+" · "+if(s.optBoolean("paid"))"Оплачено: "+rub(s.optLong("amountMinor")) else "Оплата не зарегистрирована",fontSize=13.sp)
                                        if(clientId!=null&&s.optBoolean("paid"))ShellButton("Отменить запись об оплате",{confirmation=personalBase("personal_reverse",s.getString("sessionId"))},enabled=!busy&&pending==null,danger=true)
                                        if(clientId!=null&&!s.optBoolean("paid")&&personalPrice>0)ShellButton("Отметить оплату "+rub(personalPrice),{preparePersonal(s)},enabled=!busy&&pending==null,primary=true)
                                    }
                                }
                            }
                            if(completed.before.isNotEmpty())ShellButton("Показать более ранние тренировки",{older(completed)},enabled=!busy&&pending==null)
                            Text("История персональных оплат",fontWeight=FontWeight.Bold)
                            individual.items.forEach{e->
                                Text((if(e.optString("kind")=="reverse")"Запись об оплате отменена · " else "Оплата: ")+rub(e.optLong("amountMinor"))+" · "+TrenCalendarText.date(e.optString("date"))+" "+e.optString("start")+" · "+TrenCalendarText.date(e.optString("paidOn")),fontSize=13.sp)
                            }
                            if(individual.before.isNotEmpty())ShellButton("Показать более ранние операции",{older(individual)},enabled=!busy&&pending==null)
                        }
                    }
                    if(pending!=null)ShellButton("Повторить ту же операцию",{pending?.let{send(it)}},enabled=!busy)
                    if((current==null&&!busy&&error!=null)||pending!=null||screen in listOf(CardPage.TRAINING,CardPage.RECEIPTS,CardPage.CHARGES,CardPage.PERSONAL))
                        ShellButton("Обновить историю",::reload,enabled=!busy)
                    profileMessage?.let{Text(it,color=MaterialTheme.colorScheme.primary)}
                }
            }
        }
        if(menu&&actions!=null)actions(layer){menu=false}
        }
        if(discard)DiaryDialog(onDismissRequest={discard=false},title={Text("Выйти без сохранения?")},
            text={Text("Изменения анкеты не сохранятся.")},
            confirmButton={ShellButton("Выйти",{discard=false;editing=false;screen=CardPage.HOME;error=null},danger=true)},
            dismissButton={ShellButton("Продолжить редактирование",{discard=false})})
        confirmation?.let{body->
            DiaryDialog(onDismissRequest={confirmation=null},title={Text("Подтверждение")},
                text={Text(when(body.optString("action")){
                    "reverse","personal_reverse"->"Отменить запись об оплате? Приложение пересчитает баланс. Деньги клиенту автоматически не вернутся."
                    "personal_receipt"->"Зарегистрировать "+rub(body.optLong("amountMinor"))+" за одну персональную тренировку?"
                    else->"Зарегистрировать "+rub(body.optLong("amountMinor"))+" и начислить "+body.optLong("units")+" занятий?"
                })},
                confirmButton={ShellButton("Подтвердить",{confirmation=null;send(body)},primary=true)},
                dismissButton={ShellButton("Отмена",{confirmation=null},danger=true)})
        }
    }
    if(showHealth&&foreground){NativeHealthFormDialog(token,groupId,clientId,onDismiss={showHealth=false},onAuthFailure=onAuthFailure)}
    if(showProgress){NativeProgressDialog(token,groupId,clientId,onDismiss={showProgress=false},onAuthFailure=onAuthFailure)}
    if(showPrograms){NativeProgramDialog(token,groupId,clientId,onDismiss={showPrograms=false},onAuthFailure=onAuthFailure)}
}
@Composable
private fun PayField(value:String,onChange:(String)->Unit,label:String,enabled:Boolean,decimal:Boolean=false){
    OutlinedTextField(value,onChange,singleLine=true,enabled=enabled,label={Text(label)},modifier=Modifier.fillMaxWidth(),
        keyboardOptions=KeyboardOptions(keyboardType=if(decimal)KeyboardType.Decimal else KeyboardType.Text),
        shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp))
}

