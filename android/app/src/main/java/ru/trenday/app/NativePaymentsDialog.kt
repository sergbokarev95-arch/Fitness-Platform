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
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

private fun rub(minor:Long)=BigDecimal.valueOf(minor,2).toPlainString()+" ₽"
private fun minor(value:String):Long?=try{
    val text=value.trim().replace(',','.')
    require(Regex("[0-9]{1,8}(\\.[0-9]{1,2})?").matches(text))
    text.toBigDecimal().movePointRight(2).longValueExact().takeIf{it in 1L..1000000000L}
}catch(_:Exception){null}

@Composable
internal fun NativePaymentsDialog(token:String,groupId:String,clientId:String?,title:String,onDismiss:()->Unit,onAuthFailure:()->Unit){
    val scope=rememberCoroutineScope()
    var data by remember{mutableStateOf<JSONObject?>(null)}
    var busy by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    var amount by remember{mutableStateOf("")}
    var paidOn by remember{mutableStateOf("")}
    var periodStart by remember{mutableStateOf("")}
    var periodEnd by remember{mutableStateOf("")}
    var pending by remember{mutableStateOf<JSONObject?>(null)}
    var confirmation by remember{mutableStateOf<JSONObject?>(null)}
    fun accept(result:JSONObject){
        data=result;pending=null
        amount=result.optJSONObject("tariff")?.optLong("priceMinor")?.let{BigDecimal.valueOf(it,2).stripTrailingZeros().toPlainString()}?:""
        paidOn=result.optString("today");periodStart="";periodEnd=""
    }
    fun failure(e:Exception){
        error=when((e as? NativeFailure)?.status){401->"Сессия истекла.";404->"Данные недоступны.";409->"История или тариф изменились. Обнови данные.";400->"Проверь сумму и даты.";else->"Сервер не подтвердил операцию. Обнови историю перед новой записью."}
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
            try{accept(withContext(Dispatchers.IO){NativeApi.recordPayment(token,groupId,body)})}
            catch(e:CancellationException){throw e}
            catch(e:Exception){failure(e);if(e is NativeFailure&&e.status in 400..499)pending=null}
            finally{busy=false}
        }
    }
    val current=data
    val tariff=current?.optJSONObject("tariff")
    val price=tariff?.optLong("priceMinor")?:0L
    val value=minor(amount)
    val monthly=tariff?.optString("mode")=="monthly"
    val units=if(value==null||price<=0)0L else if(monthly){if(value==price)tariff?.optLong("sessionCount")?:0L else 0L}else if(value%price==0L)value/price else 0L
    fun base(action:String)=JSONObject().put("action",action).put("clientId",clientId).put("operationId",UUID.randomUUID().toString()).put("revision",current?.optInt("revision")?:0)
    fun prepare(){
        if(value==null||units !in 1L..10000L||tariff==null)return
        try{
            val date=LocalDate.parse(paidOn);require(date.toString()==paidOn&&date<=LocalDate.parse(current!!.getString("today")))
            if(monthly){val start=LocalDate.parse(periodStart);val end=LocalDate.parse(periodEnd);require(start.toString()==periodStart&&end.toString()==periodEnd&&end>=start)}
        }catch(_:Exception){error="Укажи корректные даты (ГГГГ-ММ-ДД).";return}
        confirmation=base("receipt").put("amountMinor",value).put("units",units).put("tariffRevision",tariff.getInt("revision"))
            .put("paidOn",paidOn).put("periodStart",if(monthly)periodStart else JSONObject.NULL).put("periodEnd",if(monthly)periodEnd else JSONObject.NULL)
    }
    Dialog(onDismissRequest={if(!busy)onDismiss()},properties=DialogProperties(usePlatformDefaultWidth=false,dismissOnBackPress=!busy,dismissOnClickOutside=false)){
        Surface(color=MaterialTheme.colorScheme.background,modifier=Modifier.fillMaxSize()){
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal=16.dp)){
                Row(Modifier.fillMaxWidth().padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
                    Text(title,fontSize=22.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                    TextButton(onClick=onDismiss,enabled=!busy){Text("Готово")}
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom=12.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    if(current!=null){
                        Text("Оплачено: "+rub(current.optLong("paidMinor")),fontWeight=FontWeight.SemiBold)
                        Text("Начислено занятий: "+current.optLong("purchasedUnits"),fontWeight=FontWeight.SemiBold)
                        Text("Списания и доступный остаток пока не рассчитываются.",fontSize=13.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        if(clientId!=null&&tariff!=null){
                            Text("Зарегистрировать оплату",fontWeight=FontWeight.Bold)
                            Text(if(monthly)"Один абонемент: "+rub(price) else "За занятие: "+rub(price))
                            PayField(amount,{amount=it},"Сумма, ₽",!busy&&pending==null,true)
                            PayField(paidOn,{paidOn=it},"Дата оплаты (ГГГГ-ММ-ДД)",!busy&&pending==null)
                            if(monthly){
                                PayField(periodStart,{periodStart=it},"Начало периода (ГГГГ-ММ-ДД)",!busy&&pending==null)
                                PayField(periodEnd,{periodEnd=it},"Конец периода (ГГГГ-ММ-ДД)",!busy&&pending==null)
                            }
                            Text(if(units in 1L..10000L)"Начислить занятий: "+units else "Сумма не соответствует тарифу.")
                            ShellButton("Подтвердить оплату",::prepare,enabled=!busy&&pending==null&&units in 1L..10000L,primary=true)
                        }else if(clientId!=null)Text("Сначала настрой тариф группы.")
                        Text("История оплат",fontWeight=FontWeight.Bold)
                        val events=current.optJSONArray("events")?.objects().orEmpty()
                        val reversed=events.filter{it.optString("kind")=="reverse"}.map{it.optString("receiptId")}.toSet()
                        if(events.isEmpty())Text("Пока нет оплат.")
                        events.forEach{e->
                            Surface(color=MaterialTheme.colorScheme.surface,shape=RoundedCornerShape(TrenDesignTokens.panelRadius.dp),modifier=Modifier.fillMaxWidth()){
                                Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                                    Text((if(e.optString("kind")=="reverse")"Сторно: " else "Оплата: ")+rub(e.optLong("amountMinor")),fontWeight=FontWeight.SemiBold)
                                    Text(e.optString("paidOn")+" · "+e.optInt("units")+" занятий",fontSize=13.sp)
                                    if(!e.isNull("periodStart"))Text(e.optString("periodStart")+" — "+e.optString("periodEnd"),fontSize=13.sp)
                                    if(clientId!=null&&e.optString("kind")=="receipt"&&e.optString("receiptId") !in reversed)
                                        ShellButton("Сторнировать запись",{confirmation=base("reverse").put("receiptId",e.getString("receiptId"))},enabled=!busy&&pending==null,danger=true)
                                }
                            }
                        }
                        if(current.optBoolean("hasOlder"))Text("Показаны последние 100 операций; итог включает всю историю.",fontSize=12.sp)
                    }
                    if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                    error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
                    if(pending!=null)ShellButton("Повторить ту же операцию",{pending?.let{send(it)}},enabled=!busy)
                    ShellButton("Обновить историю",::reload,enabled=!busy)
                }
            }
        }
        confirmation?.let{body->
            AlertDialog(onDismissRequest={confirmation=null},title={Text("Подтверждение")},
                text={Text(if(body.optString("action")=="reverse")"Отменить ошибочную запись оплаты? Это не банковский возврат." else "Зарегистрировать "+rub(body.optLong("amountMinor"))+" и начислить "+body.optLong("units")+" занятий?")},
                confirmButton={TextButton(onClick={confirmation=null;send(body)}){Text("Подтвердить")}},
                dismissButton={TextButton(onClick={confirmation=null}){Text("Отмена")}})
        }
    }
}
@Composable
private fun PayField(value:String,onChange:(String)->Unit,label:String,enabled:Boolean,decimal:Boolean=false){
    OutlinedTextField(value,onChange,singleLine=true,enabled=enabled,label={Text(label)},modifier=Modifier.fillMaxWidth(),
        keyboardOptions=KeyboardOptions(keyboardType=if(decimal)KeyboardType.Decimal else KeyboardType.Text),
        shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp))
}
