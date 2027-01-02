package ru.trenday.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import dev.appleuikit.glass.HybridDisclosure
import dev.appleuikit.glass.hybridDisclosureDuration
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.appleuikit.glass.GlassCard
import dev.appleuikit.glass.GlassDivider
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun rub(minor:Long):String {
    val digits=(minor/100).toString().reversed().chunked(3).joinToString("\u00a0").reversed()
    val cents=minor%100
    return digits+(if(cents==0L)"" else ","+cents.toString().padStart(2,'0'))+" ₽"
}

internal fun lessons(n:Long):String {
    val noun=when{n%100 in 11L..14L->"занятий"; n%10==1L->"занятие"; n%10 in 2L..4L->"занятия"; else->"занятий"}
    return "$n $noun"
}

@Composable
internal fun LedgerHeading(label:String){
    Text(label,Modifier.padding(start=6.dp,top=6.dp),fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun Figures(vararg fields:Pair<String,String>){
    GlassCard(LocalTrenGlassTheme.current,contentPadding=PaddingValues(vertical=14.dp,horizontal=6.dp)){
        Row(verticalAlignment=Alignment.CenterVertically){
            fields.forEachIndexed{i,(label,value)->
                if(i>0)VerticalDivider(Modifier.height(36.dp),color=LocalTrenGlassTheme.current.separator)
                Column(Modifier.weight(1f).padding(horizontal=8.dp),horizontalAlignment=Alignment.Start){
                    val match=Regex("^(.+?)(\\s+(?:₽|мин|ч|кг|занятие|занятия|занятий))$").matchEntire(value)
                    val number=match?.groupValues?.get(1)?:value
                    val hero=fields.size==1&&number.length<=5&&number.any{it.isDigit()}
                    val unitColor=MaterialTheme.colorScheme.onSurfaceVariant
                    val metric=androidx.compose.ui.text.buildAnnotatedString{
                        append(number)
                        match?.groupValues?.get(2)?.let{unit->
                            pushStyle(androidx.compose.ui.text.SpanStyle(fontSize=TrenDesignTokens.typeCaption.sp,
                                color=unitColor,fontWeight=FontWeight.Normal))
                            append(unit)
                            pop()
                        }
                    }
                    Text(metric,fontWeight=FontWeight.Medium,
                        fontSize=if(hero)TrenDesignTokens.typeDisplay.sp else TrenDesignTokens.typeHeading.sp,
                        lineHeight=if(hero)80.sp else 28.sp,textAlign=TextAlign.Start,
                        style=androidx.compose.material3.LocalTextStyle.current.copy(fontFeatureSettings=if(hero)"pnum" else "tnum",letterSpacing=0.sp))
                    Text(label,fontSize=TrenDesignTokens.typeCaption.sp,textAlign=TextAlign.Start,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Values(rows:List<Pair<String,String>>){
    val theme=LocalTrenGlassTheme.current
    GlassCard(theme,contentPadding=PaddingValues(vertical=3.dp),spacing=0.dp){
        rows.forEachIndexed{i,(label,value)->
            if(i>0)GlassDivider(theme,Modifier.padding(start=16.dp))
            Row(Modifier.fillMaxWidth().padding(16.dp,13.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                Text(label,Modifier.weight(1f),fontSize=TrenDesignTokens.typeBody.sp)
                Text(value,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp)
            }
        }
    }
}

@Composable
internal fun AttendanceStats(data:JSONObject){
    val months=data.optJSONArray("attendanceMonths")?.objects().orEmpty()
    val format=remember{DateTimeFormatter.ofPattern("LLLL yyyy",Locale.forLanguageTag("ru"))}
    val labels=listOf("За всё время")+months.map{YearMonth.parse(it.getString("month")).format(format).replaceFirstChar{c->c.uppercase()}}
    var selected by remember(data){mutableIntStateOf(0)}
    val row=months.getOrNull(selected-1)?:data
    if(months.isNotEmpty()){
        CardChoice("Период посещаемости",labels.mapIndexed{i,label->i.toString() to label}.toMap(),selected.toString(),true){selected=it.toInt()}
    }
    fun count(key:String)=row.optLong(key)
    Figures("Посещено" to count("presentCount").toString(),"Пропущено" to count("absentCount").toString())
    if(count("presentCount")+count("absentCount")==0L){Text("За этот период нет отметок.");return}
    if(!data.has("attendanceMonths"))return
    if(count("chargedPresent")+count("unchargedPresent")+count("chargedAbsent")+count("unchargedAbsent")>0){
        LedgerHeading("Обычные тренировки")
        GlassCard(LocalTrenGlassTheme.current,spacing=10.dp){
            listOf(" " to ("Посещено" to "Пропущено"),"Списано" to (count("chargedPresent").toString() to count("chargedAbsent").toString()),
                "Без списания" to (count("unchargedPresent").toString() to count("unchargedAbsent").toString())).forEachIndexed{i,(title,values)->
                if(i>0)GlassDivider(LocalTrenGlassTheme.current)
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text(title,Modifier.weight(1.15f),fontSize=TrenDesignTokens.typeCaption.sp)
                    for(value in listOf(values.first,values.second))Text(value,Modifier.weight(1f),textAlign=TextAlign.Center,
                        fontSize=if(i==0)TrenDesignTokens.typeCaption.sp else TrenDesignTokens.typeBody.sp,fontWeight=if(i==0)FontWeight.Normal else FontWeight.Medium)
                }
            }
        }
    }
    if(count("personalPresent")+count("personalAbsent")>0){
        LedgerHeading("Персональные тренировки")
        Values(listOf("Посещено" to count("personalPresent").toString(),"Пропущено" to count("personalAbsent").toString()))
    }
}

@Composable
internal fun ClientBalance(data:JSONObject){
    val review=data.optLong("unmatchedUnits")>0
    fun value(key:String)=if(data.isNull(key))"—" else data.getLong(key).toString()
    Figures("Остаток тренировок" to if(review)"—" else value("remainingUnits"))
    if(review)Text("Проверьте списания вне оплаченных периодов. Остаток требует сверки.",color=MaterialTheme.colorScheme.error)
    else if(data.isNull("remainingUnits"))Text("Остаток пока недоступен.")
    LedgerHeading("Обычные тренировки")
    Values(buildList{
        add("Оплачено за всё время" to rub(data.optLong("paidMinor")))
        add("Начислено" to value("purchasedUnits"))
        add("Списано" to value("usedUnits"))
        if(data.optLong("expiredUnits")>0)add("Сгорело" to value("expiredUnits"))
        if(data.optLong("futureUnits")>0)add("Ещё не действует" to value("futureUnits"))
    })
    if(!review&&!data.isNull("prepaidUnits")&&data.optLong("remainingUnits")>0){
        val prepaid=data.getLong("prepaidUnits")
        val active=data.getLong("remainingUnits")-prepaid
        LedgerHeading("Доступно сейчас")
        Values(buildList{
            if(prepaid>0)add("Без срока действия" to prepaid.toString())
            if(active>0)add("По абонементу" to active.toString())
        })
        if(active>0)Text("Остаток абонемента сгорает после последнего дня действия.",fontSize=TrenDesignTokens.typeCaption.sp)
    }
    val personal=data.optJSONObject("personal")?.optLong("paidMinor")?:0L
    if(personal>0){LedgerHeading("Персональные тренировки");Values(listOf("Оплачено отдельно" to rub(personal)))}
}

@Composable
private fun LedgerItem(title:String,subtitle:String,value:String,details:@Composable ColumnScope.()->Unit){
    var open by remember{mutableStateOf(false)}
    val rotation by animateFloatAsState(if(open)90f else 0f,tween(hybridDisclosureDuration()),label="Ledger disclosure")
    Row(Modifier.fillMaxWidth().semantics{stateDescription=if(open)"Развёрнуто" else "Свёрнуто"}.clickable(interactionSource=null,indication=null,role=Role.Button){open=!open}.padding(14.dp,14.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Column(Modifier.weight(1f)){
            Text(title,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp)
            Text(subtitle,fontSize=TrenDesignTokens.typeCaption.sp,color=MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(value,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp)
        Icon(painterResource(R.drawable.ic_chevron_right),null,Modifier.size(14.dp).rotate(rotation),tint=MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HybridDisclosure(open){
        Column(Modifier.fillMaxWidth().padding(start=14.dp,end=14.dp,bottom=14.dp),verticalArrangement=Arrangement.spacedBy(8.dp),content=details)
    }
}

private fun deviceStamp(e:JSONObject)=runCatching{OffsetDateTime.parse(e.getString("createdAt")).atZoneSameInstant(java.time.ZoneId.systemDefault())
    .format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm"))+" (время устройства)"}.getOrDefault("")

@Composable
internal fun ClientHistory(data:JSONObject,items:List<JSONObject>,payments:Boolean,trainer:Boolean,enabled:Boolean,onReverse:(JSONObject)->Unit){
    if(payments)Figures("Оплачено за всё время" to rub(data.optLong("paidMinor")))
    else if(!data.isNull("usedUnits"))Figures("Списано за всё время" to lessons(data.getLong("usedUnits")))
    // Newest revision first. A reversal carries the original receipt payload.
    val rows=if(payments)items.distinctBy{it.getString("receiptId")} else items
    if(rows.isEmpty()){Text(if(payments)"Пока нет оплат." else "Пока нет списаний.");return}
    LedgerHeading(if(payments)"Оплаты и отмены" else "Списания и возвраты")
    val theme=LocalTrenGlassTheme.current
    GlassCard(theme,contentPadding=PaddingValues(vertical=2.dp),spacing=0.dp){
        rows.forEachIndexed{i,e->
            if(i>0)GlassDivider(theme,Modifier.padding(start=14.dp))
            key(e){
                if(payments){
                    val reversed=e.optString("kind")=="reverse"
                    val period=!e.isNull("periodStart")
                    val units=lessons(e.getLong("units"))
                    val type=if(period)"Абонемент" else "Разовая оплата"
                    LedgerItem(TrenCalendarText.date(e.optString("paidOn")),if(reversed)"Оплата отменена · $units" else "$type · $units",rub(e.getLong("amountMinor"))){
                        if(period)Text("Срок действия "+TrenCalendarText.date(e.getString("periodStart"))+" — "+TrenCalendarText.date(e.getString("periodEnd")))
                        if(reversed)Text("Запись отменена "+deviceStamp(e)+". В итог не входит.")
                        else if(trainer)ShellButton("Отменить запись об оплате",{onReverse(e)},enabled=enabled,danger=true)
                        else if(!period)Text("Оплаченные занятия не сгорают")
                    }
                }else{
                    val debit=e.optInt("delta")==1
                    val whenText=if(!e.isNull("date"))TrenCalendarText.date(e.getString("date"))+" · "+e.optString("start")+"–"+e.optString("end")
                        else "Неделя с "+TrenCalendarText.date(e.optString("week"))
                    val verb=if(debit)"Списано" else "Возвращено"
                    val mark=when(e.optString("markAtEvent")){"present"->"Посещение";"absent"->"Пропуск";else->"Без отметки"}
                    LedgerItem(whenText,"$mark · $verb",if(debit)"−1" else "+1"){
                        val local=e.optString("operationLocal")
                        val stamp=if(local.isNotBlank())TrenCalendarText.date(local.take(10))+" "+local.drop(11)+" · "+e.optString("timezone") else deviceStamp(e)
                        Text("$verb 1 занятие · $stamp",fontSize=TrenDesignTokens.typeCaption.sp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun PersonalLedger(items:List<JSONObject>,history:Boolean,actions:@Composable (JSONObject)->Unit){
    if(items.isEmpty()){Text(if(history)"Пока нет оплат." else "Нет завершённых персональных тренировок.");return}
    val theme=LocalTrenGlassTheme.current
    GlassCard(theme,contentPadding=PaddingValues(vertical=2.dp),spacing=0.dp){
        items.forEachIndexed{i,e->
            if(i>0)GlassDivider(theme,Modifier.padding(start=14.dp))
            key(e){
                val paid=if(history)e.optString("kind")=="receipt" else e.optBoolean("paid")
                val status=if(paid)"Оплачено" else if(history)"Запись отменена" else "Без оплаты"
                val time=TrenCalendarText.date(e.getString("date"))+" · "+e.getString("start")
                LedgerItem(time,status,if(paid||history)rub(e.getLong("amountMinor")) else "—"){
                    if(history)Text(if(paid)"Дата оплаты "+TrenCalendarText.date(e.getString("paidOn")) else "Отменено "+deviceStamp(e))
                    else Text("Время группы · "+e.optString("timezone"),fontSize=TrenDesignTokens.typeCaption.sp)
                    actions(e)
                }
            }
        }
    }
}

internal fun trainingStatus(session:JSONObject)=when {
    session.optBoolean("cancelled")->"Отменена"
    session.optString("attendanceStatus")=="present"->"Посещение"
    session.optString("attendanceStatus")=="absent"->"Пропуск"
    else->"Без отметки"
}

internal fun trainingDebit(session:JSONObject)=when {
    session.optBoolean("cancelled")->""
    session.optString("trainingType")=="personal"->"Отдельная оплата"
    session.optBoolean("charged")->"Списано 1 занятие"
    session.optBoolean("returned")->"Списание отменено"
    session.optString("attendanceStatus") in listOf("present","absent")->"Без списания"
    else->""
}

@Composable
internal fun TrainingHistory(history:List<JSONObject>){
    if(history.isEmpty()){Text("Пока нет завершённых или отменённых тренировок.");return}
    val theme=LocalTrenGlassTheme.current
    val format=remember{DateTimeFormatter.ofPattern("LLLL yyyy",Locale.forLanguageTag("ru"))}
    for((month,sessions) in history.groupBy{it.getString("date").take(7)}){
        LedgerHeading(YearMonth.parse(month).format(format).replaceFirstChar{it.uppercase()})
        GlassCard(theme,contentPadding=PaddingValues(vertical=3.dp),spacing=0.dp){
            sessions.forEachIndexed{i,s->
                if(i>0)GlassDivider(theme,Modifier.padding(start=14.dp))
                val scheme=MaterialTheme.colorScheme
                val color=when{
                    s.optBoolean("cancelled")->scheme.onSurfaceVariant
                    s.optString("attendanceStatus")=="present"->if(!theme.dark)androidx.compose.ui.graphics.Color(0xFF18734A) else androidx.compose.ui.graphics.Color(0xFF78DDA2)
                    s.optString("attendanceStatus")=="absent"->scheme.error
                    else->scheme.onSurfaceVariant
                }
                val kind=if(s.optString("trainingType")=="personal")"Персональная" else "Обычная"
                val time=TrenCalendarText.date(s.getString("date"))+" · "+s.getString("start")+"–"+s.getString("end")
                Column(Modifier.fillMaxWidth().padding(14.dp,13.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp),verticalAlignment=Alignment.CenterVertically){
                        Text(time,Modifier.weight(1f),fontSize=TrenDesignTokens.typeCaption.sp,fontWeight=FontWeight.Medium)
                        Text(trainingStatus(s),fontSize=TrenDesignTokens.typeCaption.sp,color=color,fontWeight=FontWeight.Medium)
                    }
                    Text(listOf(kind,trainingDebit(s)).filter{it.isNotEmpty()}.joinToString(" · "),fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
                }
            }
        }
    }
}
