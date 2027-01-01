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
import java.util.UUID

private fun minor(value:String):Long?=try{
    val text=value.trim().replace(',','.')
    require(Regex("[0-9]{1,8}(\\.[0-9]{1,2})?").matches(text))
    text.toBigDecimal().movePointRight(2).longValueExact().takeIf{it in 1L..1000000000L}
}catch(_:Exception){null}

private class LedgerRows(source:JSONObject?,val kind:String,key:String){
    val items=source?.optJSONArray(key)?.objects().orEmpty().toMutableStateList()
    var before by mutableStateOf(if(source==null||source.isNull(kind+"Before"))"" else source.getString(kind+"Before"))
}

@Composable
internal fun NativePaymentsDialog(token:String,groupId:String,clientId:String?,title:String,foreground:Boolean,onDismiss:()->Unit,onAuthFailure:()->Unit,
    inline:Boolean=false,entry:CardPage=CardPage.HOME,trainingOnly:Boolean=false,trainingDay:String?=null,onReceiptSaved:(()->Unit)?=null,actions:(@Composable (LayerBackdrop,()->Unit)->Unit)?=null){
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
    var loadingHistory by remember{mutableStateOf(false)}
    fun older(rows:LedgerRows){
        val before=rows.before
        if(busy||before.isEmpty()||pending!=null)return
        val sourcePage=screen
        loadingHistory=true;busy=true;error=null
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
                else if(screen==sourcePage)error="Не удалось загрузить историю. Попробуй ещё раз."
            }finally{loadingHistory=false;busy=false}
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
    // Loading the overview is read-only. Read the current page at gesture completion.
    val rootActive=home&&!menu&&!childOpen
    val closeRoot:()->Unit={
        if(canDismissCard(screen,menu,showHealth||showPrograms||showProgress))onDismiss()
    }
    val sectionActive=(!busy||loadingHistory)&&!menu&&!childOpen
    fun leaveSection(from:CardPage){
        when(cardBackAction(entry,screen,from,(busy&&!loadingHistory)||menu||childOpen,editing,pending!=null)){
            CardBack.IGNORE->return
            CardBack.DISCARD->discard=true
            CardBack.CHECK->error="Сначала проверь результат операции."
            CardBack.DIRECT_EXIT->onDismiss()
            CardBack.OVERVIEW->{screen=CardPage.HOME;profileMessage=null;error=null}
        }
    }
    @Composable fun overview(active:Boolean){
        if(current!=null){
            val go:(CardPage)->Unit={target->
                error=null;profileMessage=null
                when(target){
                    CardPage.HEALTH->if(foreground)showHealth=true
                    CardPage.PROGRAM->showPrograms=true
                    CardPage.PROGRESS->showProgress=true
                    else->screen=target
                }
            }
            if(trainingOnly)TrainingSections(if(inline)null else current.optJSONObject("card")?.optString("name"),active&&!busy,go)
            else ClientOverview(current,active&&!busy,clientId!=null,training.items.size.toString()+(if(training.before.isNotEmpty())"+" else ""),
                rub(current.optLong("paidMinor")),go)
            if(!inline)ShellButton("Готово",closeRoot,enabled=active)
        }
    }
    // Keep the real overview mounted. Section gestures only own the foreground layer.
    val page=screen
    if(inline)Column(verticalArrangement=Arrangement.spacedBy(TrenDesignTokens.formGap.dp)){
        ClientLoading(busy)
        error?.takeIf{home}?.let{Text(it,color=MaterialTheme.colorScheme.error)}
        if(current==null&&!busy&&error!=null)ShellButton("Повторить загрузку",::reload)
        overview(rootActive)
    }
    if(!inline||!home)Dialog(onDismissRequest={if(page==CardPage.HOME)closeRoot() else leaveSection(page)},
        properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false,
            dismissOnBackPress=rootActive||(!home&&sectionActive),dismissOnClickOutside=false)){
        val layer=rememberLayerBackdrop()
        Box(Modifier.fillMaxSize()){
        if(!inline&&entry==CardPage.HOME){
            ClientSheet(rootActive,closeRoot,Modifier
                .then(if(android.os.Build.VERSION.SDK_INT>=33)Modifier.layerBackdrop(layer) else Modifier)
                .then(if(!home||menu||childOpen)Modifier.clearAndSetSemantics{} else Modifier)){close->
                Column(Modifier.fillMaxSize().navigationBarsPadding().padding(horizontal=TrenDesignTokens.formEdge.dp)){
                    Row(Modifier.fillMaxWidth().padding(bottom=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        TrenIconButton(R.drawable.ic_card_close,"Закрыть карточку",close,rootActive)
                        Text(if(clientId==null)title else if(trainingOnly)"Тренировки" else CardPage.HOME.title,Modifier.weight(1f),fontSize=TrenDesignTokens.typeHeading.sp,fontWeight=FontWeight.Medium,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                        if(actions!=null)TrenIconButton(R.drawable.ic_card_more,"Действия с клиентом",{menu=true},rootActive&&!busy)
                        else Spacer(Modifier.width(TrenDesignTokens.iconHit.dp))
                    }
                    Column(Modifier.weight(1f).verticalScroll(homeScroll,enabled=rootActive).padding(bottom=12.dp),verticalArrangement=Arrangement.spacedBy(TrenDesignTokens.formGap.dp)){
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
        if(!home)ClientSheet(sectionActive,{leaveSection(page)},nested=true,guarded=editing||pending!=null){navigate->
            Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(horizontal=TrenDesignTokens.formEdge.dp)){
                Row(Modifier.fillMaxWidth().padding(bottom=8.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    TrenIconButton(R.drawable.ic_chevron_left,"Назад",navigate,sectionActive)
                    Text(page.title,fontSize=TrenDesignTokens.typeHeading.sp,fontWeight=FontWeight.Medium,textAlign=androidx.compose.ui.text.style.TextAlign.Center,modifier=Modifier.weight(1f))
                    Spacer(Modifier.width(TrenDesignTokens.iconHit.dp))
                }
                val scroll=key(page,editing){rememberScrollState()}
                Column(Modifier.weight(1f).verticalScroll(scroll).padding(bottom=12.dp),verticalArrangement=Arrangement.spacedBy(TrenDesignTokens.formGap.dp)){
                    ClientLoading(busy)
                    error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                    if(current!=null){
                        if(screen==CardPage.TRAINING){
                            TrainingHistory(training.items)
                            if(training.before.isNotEmpty())ShellButton("Показать более ранние тренировки",{older(training)},enabled=!busy)
                        }
                        if(screen in listOf(CardPage.PROFILE,CardPage.GOALS,CardPage.FORMAT))
                        current.optJSONObject("card")?.let{card->
                            NativeClientCardSection(screen,editing,{editing=true;profileMessage=null},card,clientId!=null,!busy&&pending==null,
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
                        if(screen==CardPage.BALANCE)ClientBalance(current)
                        if(screen==CardPage.CHARGES||screen==CardPage.RECEIPTS){
                            val payments=screen==CardPage.RECEIPTS
                            val ledger=if(payments)receipts else charges
                            ClientHistory(current,ledger.items,payments,clientId!=null,!busy&&pending==null){e->
                                confirmation=base("reverse").put("receiptId",e.getString("receiptId"))
                            }
                            if(ledger.before.isNotEmpty())ShellButton("Показать более ранние операции",{older(ledger)},enabled=!busy&&pending==null)
                        }
                        if(screen==CardPage.PAY&&clientId!=null){
                            Text(current.optJSONObject("card")?.optString("name")?.ifBlank{title}?:title,fontWeight=FontWeight.Medium)
                            if(tariff!=null){
                            Text(if(monthly)"Один абонемент: "+rub(price) else "За занятие: "+rub(price),color=LocalTrenGlassTheme.current.muted)
                            SettingsPanel(padding=0.dp,spacing=0.dp) {
                            PayField(amount,{amount=it},"Сумма, ₽",!busy&&pending==null,true)
                            HorizontalDivider(color=LocalTrenGlassTheme.current.separator,thickness=.5.dp,modifier=Modifier.padding(horizontal=16.dp))
                            PaymentDateWheel(paidOn,"Дата оплаты",current.getString("today"),!busy&&pending==null,allowFuture=false){paidOn=it}
                            if(monthly){
                                HorizontalDivider(color=LocalTrenGlassTheme.current.separator,thickness=.5.dp,modifier=Modifier.padding(horizontal=16.dp))
                                PaymentDateWheel(periodStart,"Начало периода",current.getString("today"),!busy&&pending==null,allowFuture=true){periodStart=it}
                                HorizontalDivider(color=LocalTrenGlassTheme.current.separator,thickness=.5.dp,modifier=Modifier.padding(horizontal=16.dp))
                                PaymentDateWheel(periodEnd,"Конец периода",current.getString("today"),!busy&&pending==null,allowFuture=true){periodEnd=it}
                            }
                            }
                            Text(if(units in 1L..10000L)"Будет начислено "+lessons(units) else "Сумма не соответствует тарифу.",
                                color=if(units in 1L..10000L)LocalTrenGlassTheme.current.text else MaterialTheme.colorScheme.error)
                            ShellButton("Подтвердить оплату",::prepare,enabled=!busy&&pending==null&&units in 1L..10000L,primary=true)
                            }else Text("Сначала настрой тариф группы.")
                        }
                        if(screen==CardPage.PERSONAL)current.optJSONObject("personal")?.let{personal->
                            val personalPrice=tariff?.optLong("personalPriceMinor")?:0L
                            Figures("Оплачено отдельно" to rub(personal.optLong("paidMinor")))
                            Text("Не расходуют абонемент. Оплата привязана к завершённому занятию.",fontSize=TrenDesignTokens.typeCaption.sp)
                            if(clientId!=null&&personalPrice>0)PaymentDateWheel(personalPaidOn,"Дата персональной оплаты",current.getString("today"),!busy&&pending==null,allowFuture=false){personalPaidOn=it}
                            if(clientId!=null&&personalPrice<=0)Text("Настрой персональный тариф группы.")
                            LedgerHeading("Завершённые тренировки")
                            PersonalLedger(completed.items,false){s->
                                if(clientId!=null&&s.optBoolean("paid"))ShellButton("Отменить запись об оплате",{confirmation=personalBase("personal_reverse",s.getString("sessionId"))},enabled=!busy&&pending==null,danger=true)
                                if(clientId!=null&&!s.optBoolean("paid")&&personalPrice>0)ShellButton("Отметить оплату "+rub(personalPrice),{preparePersonal(s)},enabled=!busy&&pending==null,primary=true)
                            }
                            if(completed.before.isNotEmpty())ShellButton("Показать более ранние тренировки",{older(completed)},enabled=!busy&&pending==null)
                            LedgerHeading("История персональных оплат")
                            PersonalLedger(individual.items,true){}
                            if(individual.before.isNotEmpty())ShellButton("Показать более ранние операции",{older(individual)},enabled=!busy&&pending==null)
                        }
                    }
                    if(pending!=null)ShellButton("Повторить ту же операцию",{pending?.let{send(it)}},enabled=!busy)
                    if(pending!=null||error!=null)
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
                    "reverse"->{
                        val receipt=receipts.items.firstOrNull{it.optString("receiptId")==body.optString("receiptId")&&it.optString("kind")=="receipt"}
                        val detail=receipt?.let{rub(it.getLong("amountMinor"))+" от "+TrenCalendarText.date(it.getString("paidOn"))}.orEmpty()
                        "Отменить запись об оплате $detail? Баланс изменится. Деньги автоматически не вернутся."
                    }
                    "personal_reverse"->"Отменить запись об оплате? Приложение пересчитает баланс. Деньги клиенту автоматически не вернутся."
                    "personal_receipt"->"Зарегистрировать "+rub(body.optLong("amountMinor"))+" за одну персональную тренировку?"
                    else->title+" · "+TrenCalendarText.date(body.getString("paidOn"))+"\nЗарегистрировать "+rub(body.optLong("amountMinor"))+" и начислить "+lessons(body.optLong("units"))+"?"
                })},
                confirmButton={ShellButton("Подтвердить",{confirmation=null;send(body)},primary=true)},
                dismissButton={ShellButton("Отмена",{confirmation=null})})
        }
    }
    if(showHealth&&foreground){NativeHealthFormDialog(token,groupId,clientId,onDismiss={showHealth=false},onAuthFailure=onAuthFailure)}
    if(showProgress){NativeProgressDialog(token,groupId,clientId,onDismiss={showProgress=false},onAuthFailure=onAuthFailure)}
    if(showPrograms){NativeProgramDialog(token,groupId,clientId,onDismiss={showPrograms=false},onAuthFailure=onAuthFailure,initialDay=trainingDay)}
}
@Composable
private fun PayField(value:String,onChange:(String)->Unit,label:String,enabled:Boolean,decimal:Boolean=false){
    TrenFormField(value,onChange,singleLine=true,enabled=enabled,label={Text(label)},modifier=Modifier.fillMaxWidth(),outlined=false,
        keyboardOptions=KeyboardOptions(keyboardType=if(decimal)KeyboardType.Decimal else KeyboardType.Text),
        shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp))
}

