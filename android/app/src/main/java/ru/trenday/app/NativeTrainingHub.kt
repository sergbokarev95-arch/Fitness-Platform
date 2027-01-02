package ru.trenday.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import dev.appleuikit.glass.GlassCard
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.*
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun NativeTrainingHub(token:String,gid:String,client:Boolean,foreground:Boolean,offline:Boolean,onAuthFailure:()->Unit,initialDay:String?=null){
    var month by remember{mutableStateOf(initialDay?.let{YearMonth.from(LocalDate.parse(it))})}
    var selected by remember{mutableStateOf(initialDay?.let{LocalDate.parse(it)})}
    var data by remember{mutableStateOf<JSONObject?>(null)}
    var error by remember{mutableStateOf(false)}
    var refresh by remember{mutableIntStateOf(0)}
    var member by remember{mutableStateOf<JSONObject?>(null)}
    var chooseClient by remember{mutableStateOf(false)}
    val scheme=MaterialTheme.colorScheme
    val dark=LocalTrenGlassTheme.current.dark
    val green=Color(if(dark)TrenDesignTokens.nightOccupied else TrenDesignTokens.dayOccupied)
    val orange=Color(if(dark)TrenDesignTokens.nightPaymentCredit else TrenDesignTokens.dayPaymentCredit)
    LaunchedEffect(token,gid,month,foreground,offline,refresh){
        if(!foreground)return@LaunchedEffect
        if(offline){data=null;member=null;chooseClient=false;return@LaunchedEffect}
        error=false
        try{
            val result=withContext(Dispatchers.IO){NativeApi.workouts(token,gid,month?.toString())}
            data=result
            val loaded=YearMonth.parse(result.getString("month"))
            val today=LocalDate.parse(result.getString("today"))
            if(selected?.let{YearMonth.from(it)}!=loaded)selected=if(YearMonth.from(today)==loaded)today else loaded.atDay(1)
        }catch(e:CancellationException){throw e}
        catch(e:Exception){data=null;error=true;if((e as? NativeFailure)?.status==401)onAuthFailure()}
    }
    Column(verticalArrangement=Arrangement.spacedBy(16.dp)){
        if(offline){Text("Тренировки доступны после подключения к интернету.");return@Column}
        val d=data
        if(d==null){
            if(error)ShellButton("Повторить загрузку",{refresh++}) else ClientLoading(true)
            return@Column
        }
        val visible=YearMonth.parse(d.getString("month"))
        val days=d.getJSONObject("days")
        val today=d.getString("today")
        val day=selected?.toString()?:today
        if(!client)Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            val date=LocalDate.parse(day)
            val locale=Locale.forLanguageTag("ru-RU")
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)){
                Text(date.dayOfMonth.toString(),fontSize=TrenDesignTokens.typeDisplay.sp,lineHeight=TrenDesignTokens.typeDisplay.sp,
                    fontWeight=FontWeight.Medium,maxLines=1,softWrap=false,style=androidx.compose.material3.LocalTextStyle.current.copy(fontFeatureSettings="pnum",letterSpacing=0.sp))
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text(date.format(DateTimeFormatter.ofPattern("EEEE",locale)).replaceFirstChar{it.uppercase()},
                        fontSize=TrenDesignTokens.typeHeading.sp,fontWeight=FontWeight.Medium,maxLines=1)
                    Text(date.format(DateTimeFormatter.ofPattern("d MMMM yyyy",locale)).substringAfter(' '),
                        fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant,maxLines=1)
                }
            }
            if((d.optJSONArray("clients")?.length()?:0)>0){
                CompositionLocalProvider(LocalTrenStandaloneAction provides true){
                    ShellButton("Выбрать клиента",{chooseClient=true})
                }
            }
        }
        val dayHit=TrenDesignTokens.workoutControlHeight.dp
        GlassCard(LocalTrenGlassTheme.current,contentPadding=PaddingValues(if(client)14.dp else 8.dp),spacing=if(client)6.dp else TrenDesignTokens.workoutUnit.dp){
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(if(client)0.dp else 8.dp)){
                TrenIconButton(R.drawable.ic_chevron_left,"Предыдущий месяц",{month=visible.minusMonths(1);data=null},hitSize=dayHit)
                Text(visible.atDay(1).format(DateTimeFormatter.ofPattern("LLLL yyyy",Locale.forLanguageTag("ru"))).replaceFirstChar{it.uppercase()},Modifier.weight(1f),fontSize=TrenDesignTokens.typeBody.sp,fontWeight=FontWeight.Medium,textAlign=androidx.compose.ui.text.style.TextAlign.Center,maxLines=1)
                TrenIconButton(R.drawable.ic_chevron_right,"Следующий месяц",{month=visible.plusMonths(1);data=null},hitSize=dayHit)
            }
            Row{listOf("Пн","Вт","Ср","Чт","Пт","Сб","Вс").forEach{Text(it,Modifier.weight(1f),fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant,textAlign=androidx.compose.ui.text.style.TextAlign.Center)}}
            val offset=visible.atDay(1).dayOfWeek.value-1
            Column(verticalArrangement=Arrangement.spacedBy(0.dp)){
            repeat((offset+visible.lengthOfMonth()+6)/7){r->
                Row{
                    repeat(7){i->
                        val n=r*7+i-offset+1
                        if(n !in 1..visible.lengthOfMonth())Spacer(Modifier.weight(1f).height(dayHit))
                        else{
                            val day=visible.atDay(n)
                            val rows=days.optJSONArray(day.toString())?.objects().orEmpty()
                            val done=rows.any{it.optBoolean("completed")}
                            val pending=rows.any{!it.optBoolean("completed")}
                            Column(Modifier.weight(1f).height(dayHit).semantics{contentDescription=TrenCalendarText.day(day)+(if(done)" · есть состоявшиеся" else "")+(if(pending)" · есть незавершённые" else "")}.clickable(interactionSource=null,indication=null,role=Role.Button){selected=day},horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(2.dp,Alignment.CenterVertically)){
                                Box(Modifier.size(30.dp).background(if(selected==day)scheme.surfaceVariant else Color.Transparent,CircleShape),contentAlignment=Alignment.Center){
                                    Text(n.toString(),fontSize=TrenDesignTokens.typeBody.sp,color=if(selected==day||day.toString()==today)scheme.primary else scheme.onSurface)
                                }
                                Row(Modifier.height(6.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)){
                                    if(done)Box(Modifier.size(6.dp).background(green,CircleShape))
                                    if(pending)Box(Modifier.size(6.dp).background(orange,CircleShape))
                                }
                            }
                        }
                    }
                }
            }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Text("● Состоялась",color=green,fontSize=TrenDesignTokens.typeCaption.sp);Text("● Не завершена",color=orange,fontSize=TrenDesignTokens.typeCaption.sp)
            }
        }
        if(client)Text(TrenCalendarText.day(LocalDate.parse(day)),fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp)
        if(client){
            key(day){NativePaymentsDialog(token,gid,null,"Тренировки",foreground,{},onAuthFailure,inline=true,trainingOnly=true,trainingDay=day)}
            key(day){ClientTrainingPlan(token,gid,onAuthFailure,day){refresh++}}
        }else{
            val rows=days.optJSONArray(day)?.objects().orEmpty()
            if(rows.isEmpty())Text("На этот день тренировок нет.",color=scheme.onSurfaceVariant)
            else DiaryGroup(rows){row->
                val times=row.getJSONArray("times").objects().map{it.getString("start")+"–"+it.getString("end")}
                val status=if(row.optBoolean("completed"))"Состоялась" else if(row.optBoolean("absent"))"Пропуск" else "Не завершена"
                TrenNavigationRow(row.getString("name"),{member=row},subtitle=status,grouped=true,gridAligned=true,trailingValues=times)
            }
        }
        if(!client&&(d.optJSONArray("clients")?.length()?:0)>0){
            if(chooseClient)DiaryDialog({chooseClient=false},title={Text("Выбрать клиента")},text={
                val exit=LocalTrenPopupExit.current
                androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max=400.dp)){
                    val clients=d.getJSONArray("clients").objects()
                    items(clients.size){index->
                        val row=clients[index]
                        TrenNavigationRow(row.getString("name"),{
                            val select={chooseClient=false;member=row}
                            if(exit!=null)exit(select) else select()
                        },grouped=true,gridAligned=true)
                        if(index<clients.lastIndex)dev.appleuikit.glass.GlassDivider(LocalTrenGlassTheme.current,Modifier.padding(start=16.dp))
                    }
                }
            },confirmButton={ShellButton("Закрыть",{chooseClient=false})})
        }
        member?.let{row->
            NativePaymentsDialog(token,gid,row.getString("clientId"),row.getString("name"),foreground,{member=null;refresh++},onAuthFailure,trainingOnly=true,trainingDay=day)
        }
    }
}
