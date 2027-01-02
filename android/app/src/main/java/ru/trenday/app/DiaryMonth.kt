package ru.trenday.app

import androidx.compose.ui.res.painterResource
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import androidx.compose.foundation.*
import androidx.compose.foundation.lazy.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import dev.appleuikit.glass.hybridDisclosureDuration
import androidx.compose.ui.semantics.semantics
import dev.appleuikit.glass.GlassDivider
import java.math.BigDecimal
import java.text.NumberFormat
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
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.*
import org.json.JSONObject

internal fun monthAbbr(date:LocalDate) =
    listOf("янв","фев","мар","апр","май","июн","июл","авг","сен","окт","ноя","дек")[date.monthValue-1]

private fun journalMoney(minor:Long):String {
    val format=NumberFormat.getNumberInstance(Locale.forLanguageTag("ru"))
    format.minimumFractionDigits=if(minor%100L==0L)0 else 2
    return format.format(BigDecimal.valueOf(minor,2))+" ₽"
}

private fun journalDate(date:String)=LocalDate.parse(date).format(DateTimeFormatter.ofPattern("dd.MM.yyyy",Locale.forLanguageTag("ru")))

internal fun journalStatus(event:JSONObject,person:JSONObject):String{
    when(event.optString("state")){
        "cancelled","scheduled","ongoing"->return ""
    }
    val status=person.optString("status")
    val attendance=attendanceLabel(status)
    return when{
        person.optBoolean("charged")->if(status=="absent")"Не пришёл · списано" else "Посетил · списано"
        person.has("charged")&&status in listOf("present","absent")->"$attendance · без списания"
        person.optBoolean("paid")->"$attendance · оплачено "+journalMoney(person.getLong("paidMinor"))+" ("+journalDate(person.getString("paidOn"))+")"
        person.has("paid")->"$attendance · нет оплаты"
        else->attendance
    }
}

@Composable
private fun JournalDay(events:List<JSONObject>){
    val color=MaterialTheme.colorScheme
    val theme=LocalTrenGlassTheme.current
    val green=Color(if(theme.dark)TrenDesignTokens.nightOccupied else TrenDesignTokens.dayOccupied)
    val (payments,sessions)=events.partition{it.has("amountMinor")}
    val people=sessions.filter{it.optString("state")=="finished"}.flatMap{it.getJSONArray("people").objects()}
    if(people.isNotEmpty()){
        val visits=people.count{it.optString("status")=="present"}
        val absent=people.count{it.optString("status")=="absent"}
        val charged=people.count{it.optBoolean("charged")}
        Text("Посетили $visits · Пропустили $absent · Списано $charged",color=color.onSurfaceVariant,fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=18.sp)
    }
    for(e in sessions){
        val state=e.optString("state")
        val kind=when(e.optString("trainingType")){
            "personal"->"Персональная"
            "window"->"Моя тренировка"
            else->"Обычная"
        }
        val suffix=when(state){
            "cancelled"->" · Отменено"
            "scheduled"->" · В плане"
            "ongoing"->" · Идёт"
            else->""
        }
        GlassDivider(theme,Modifier.padding(vertical=5.dp))
        Text(e.getString("start")+" – "+e.getString("end"),fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp)
        Text(kind+suffix,color=if(state=="cancelled")color.error else color.onSurfaceVariant,fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=17.sp)
        e.optJSONObject("previous")?.let{old->
            Text("Перенос с "+journalDate(old.getString("date"))+", "+old.getString("start"),fontSize=TrenDesignTokens.typeCaption.sp,color=color.onSurfaceVariant)
        }
        for(person in e.getJSONArray("people").objects()){
            val detail=journalStatus(e,person)
            Text(person.getString("name"),fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp)
            if(detail.isNotEmpty())Text(detail,fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=18.sp,color=when(person.optString("status")){
                "present"->green
                "absent"->color.error
                else->color.onSurfaceVariant
            })
        }
    }
    if(payments.isNotEmpty()){
        GlassDivider(theme,Modifier.padding(vertical=5.dp))
        Text("Оплаты за день · "+journalMoney(payments.sumOf{it.getLong("amountMinor")}),color=green,fontWeight=FontWeight.Medium)
        for(p in payments){
            val kind=if(p.optString("category")=="personal")"Персональные" else "Обычные · занятий "+p.optInt("units")
            Text(p.getString("name")+" · "+journalMoney(p.getLong("amountMinor")),fontWeight=FontWeight.Medium)
            Text(kind,fontSize=TrenDesignTokens.typeCaption.sp,color=color.onSurfaceVariant)
        }
    }
}

private fun YearMonth.caption()=atDay(1).format(DateTimeFormatter.ofPattern("LLLL",Locale.forLanguageTag("ru"))).replaceFirstChar{it.uppercase()}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun MonthGrid(month:YearMonth,today:String,date:LocalDate,days:JSONObject?,mini:Boolean,
    choose:(LocalDate)->Unit,inspect:(LocalDate)->Unit){
    val scheme=MaterialTheme.colorScheme
    val dark=LocalTrenGlassTheme.current.dark
    val offset=month.atDay(1).dayOfWeek.value-1
    val accent=Color(if(dark)TrenDesignTokens.nightAccent else TrenDesignTokens.dayAccent)
    Text(month.caption(),fontSize=if(mini)TrenDesignTokens.typeCaption.sp else TrenDesignTokens.typeHeading.sp,fontWeight=FontWeight.Medium,
        color=if(mini&&today.startsWith(month.toString()))scheme.primary else scheme.onSurface)
    repeat(if(mini)6 else (offset+month.lengthOfMonth()+6)/7){r->
        if(!mini)GlassDivider(LocalTrenGlassTheme.current)
        Row(Modifier.fillMaxWidth()){
            repeat(7){i->
                val n=r*7+i-offset+1
                val d=if(n in 1..month.lengthOfMonth())month.atDay(n) else null
                val action=if(d==null||mini)Modifier else Modifier.semantics{contentDescription=TrenCalendarText.day(d)}
                    .combinedClickable(interactionSource=null,indication=null,role=Role.Button,onClick={choose(d)},onLongClickLabel="Журнал дня",onLongClick={inspect(d)})
                Box(Modifier.weight(1f).height(if(mini)24.dp else 60.dp).then(action),contentAlignment=Alignment.Center){
                    if(d!=null){
                        val current=d.toString()==today
                        val selected=!mini&&d==date
                        Column(horizontalAlignment=Alignment.CenterHorizontally){
                            Box(Modifier.size(if(mini)20.dp else 33.dp).background(when{
                                current->accent;selected->scheme.onSurface;else->Color.Transparent
                            },CircleShape),contentAlignment=Alignment.Center){
                                Text(n.toString(),fontSize=if(mini)TrenDesignTokens.typeCaption.sp else TrenDesignTokens.typeBody.sp,lineHeight=if(mini)18.sp else 20.sp,
                                    color=when{current->Color.White;selected->scheme.surface;i>=5->scheme.onSurfaceVariant;else->scheme.onSurface})
                            }
                            if(!mini)Row(Modifier.height(9.dp),verticalAlignment=Alignment.CenterVertically){
                                val types=days?.optJSONArray(d.toString())?.objects().orEmpty().map{e->
                                    when{e.has("amountMinor")->"done";e.optString("state")=="cancelled"->"cancelled";else->e.optString("trainingType")}
                                }.distinct()
                                types.take(5).forEach{kind->Box(Modifier.padding(horizontal=0.5.dp).size(7.dp,5.dp).background(eventColor(kind,dark),CircleShape))}
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun DiaryMonth(token:String,gid:String,initial:LocalDate,trainer:Boolean,today:String,
    reload:()->Unit,dismiss:()->Unit,choose:(LocalDate)->Unit){
    val first=YearMonth.of(2000,1)
    val state=rememberLazyListState((initial.year-2000)*12+initial.monthValue-1)
    val month by remember{derivedStateOf{first.plusMonths(state.firstVisibleItemIndex.toLong())}}
    val scope=rememberCoroutineScope()
    var year by remember{mutableStateOf(false)}
    var journal by remember{mutableStateOf<LocalDate?>(null)}
    val cache=remember{mutableStateMapOf<YearMonth,JSONObject>()}
    val scheme=MaterialTheme.colorScheme
    fun back(){if(year)year=false else dismiss()}
    Dialog(onDismissRequest=::back,properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false,dismissOnClickOutside=false)){
        TrenFullScreenWindow()
        ClientSheet(true,::back,nested=true,fullPage=true){_ ->
        val calendarBackdrop=rememberLayerBackdrop()
        Box(Modifier.fillMaxSize().background(scheme.background).windowInsetsPadding(WindowInsets.safeDrawing).padding(start=16.dp,end=16.dp,top=8.dp)){
            androidx.compose.animation.Crossfade(targetState=year,modifier=Modifier.fillMaxSize()
                .then(if(android.os.Build.VERSION.SDK_INT>=33)Modifier.layerBackdrop(calendarBackdrop) else Modifier)
                .background(scheme.background),animationSpec=androidx.compose.animation.core.tween(hybridDisclosureDuration()),label="calendar"){mini->
                if(mini){
                    LazyColumn(state=rememberLazyListState(month.year-2000),contentPadding=PaddingValues(bottom=56.dp)){
                        items(100){offset->
                            val y=2000+offset
                            Text(y.toString(),Modifier.fillMaxWidth().padding(vertical=14.dp),textAlign=TextAlign.Center,
                                color=if(today.startsWith(y.toString()))scheme.primary else scheme.onSurface,fontSize=TrenDesignTokens.typeHeading.sp,fontWeight=FontWeight.Medium)
                            repeat(6){r->
                                Row(Modifier.padding(bottom=18.dp),horizontalArrangement=Arrangement.spacedBy(9.dp)){
                                    repeat(2){c->
                                        val m=YearMonth.of(y,r*2+c+1)
                                        Column(Modifier.weight(1f).semantics{contentDescription=m.caption()+" "+y}.clickable(interactionSource=null,indication=null,role=Role.Button){
                                            scope.launch{state.scrollToItem(offset*12+m.monthValue-1)}
                                            year=false
                                        }){MonthGrid(m,today,initial,null,true,choose,{})}
                                    }
                                }
                            }
                        }
                    }
                }else Column(Modifier.fillMaxSize()){
                    Row{repeat(7){i->Text(TrenCalendarText.shortDay(LocalDate.of(2024,1,1).plusDays(i.toLong())),
                        Modifier.weight(1f),fontSize=TrenDesignTokens.typeCaption.sp,textAlign=TextAlign.Center,color=scheme.onSurfaceVariant)}}
                    LazyColumn(state=state,modifier=Modifier.weight(1f),contentPadding=PaddingValues(bottom=56.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                        items(1200){offset->
                            val m=first.plusMonths(offset.toLong())
                            var retry by remember{mutableIntStateOf(0)}
                            var failed by remember{mutableStateOf(false)}
                            LaunchedEffect(m,retry){
                                if(cache.containsKey(m))return@LaunchedEffect
                                failed=false
                                try{
                                    delay(110)
                                    cache[m]=withContext(Dispatchers.IO){NativeApi.month(token,gid,m.toString()).getJSONObject("days")}
                                }catch(e:CancellationException){throw e}
                                catch(e:Exception){failed=true;if((e as? NativeFailure)?.status in listOf(401,403,404)){dismiss();reload()}}
                            }
                            Column{
                                MonthGrid(m,today,initial,cache[m],false,choose,{journal=it})
                                if(failed)ShellButton("Повторить загрузку",{retry++})
                            }
                        }
                    }
                }
            }
            CompositionLocalProvider(LocalTrenControlBackdrop provides calendarBackdrop){
                Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom=8.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    CalendarToolbarButton({year=!year}){
                        Icon(painterResource(R.drawable.ic_chevron_left),null,Modifier.size(16.dp))
                        Text(if(year)month.caption() else month.year.toString())
                    }
                    Spacer(Modifier.weight(1f))
                    if(!year)CalendarToolbarButton({journal=initial}){Text("Журнал")}
                    CalendarToolbarButton(dismiss){Text("Готово")}
                }
            }
            journal?.let{date->
                val week=date.minusDays(date.dayOfWeek.value-1L)
                CalendarPopup({journal=null}){
                    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                        Text(TrenCalendarText.day(date),fontWeight=FontWeight.Medium)
                        val days=cache[YearMonth.from(date)]
                        val events=days?.optJSONArray(date.toString())?.objects().orEmpty()
                        if(days==null)Text("Открой месяц для загрузки записей")
                        else if(events.isEmpty())Text("Нет записей")
                        else if(trainer)JournalDay(events) else for(e in events)Text(e.getString("start")+" – "+e.getString("end"))
                        ShellButton("Открыть день",{choose(date)},primary=true)
                        NativePublicationHistoryButton(token,gid,week,trainer,true,false,reload)
                        if(!trainer)NativeWeekArchiveButton(token,gid,"calendar",week,true,true,reload,choose)
                        ShellButton("Готово",{journal=null})
                    }
                }
            }
        }
        }
    }
}


/** Same compact geometry as the old calendar buttons; neutral glass, not a red text action. */
@Composable
private fun CalendarToolbarButton(onClick:()->Unit,content:@Composable RowScope.()->Unit){
    TrenGlassAction(onClick=onClick,glass=true,compact=false,
        contentPadding=PaddingValues(horizontal=12.dp,vertical=6.dp),
        minHeight=TrenDesignTokens.compactActionHeight.dp,content=content)
}
