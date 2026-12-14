package ru.trenday.app

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import java.time.LocalDate
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("appearance", MODE_PRIVATE)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            var dark by rememberSaveable { mutableStateOf(prefs.getBoolean("dark",true)) }
            SideEffect {
                val style = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle=style,navigationBarStyle=style)
                window.isNavigationBarContrastEnforced=false
            }
            val bg = if (dark) Color(0xFF14191C) else Color(TrenShellLayout.dayBackground)
            val surface = if (dark) Color(0xFF1D2529) else Color(TrenShellLayout.daySurface)
            val ink = if (dark) Color(0xFFF4F6F1) else Color(0xFF1D2921)
            val accent = if (dark) Color(0xFFC9F85C) else Color(0xFF426519)
            val muted = if (dark) Color(0xFFA9B5B5) else Color(0xFF536357)
            MaterialTheme(colorScheme = if(dark) darkColorScheme(
                background=bg,surface=surface,onSurface=ink,primary=accent
            ) else lightColorScheme(background=bg,surface=surface,onSurface=ink,primary=accent)) {
                val toggleTheme:()->Unit={
                    dark=!dark
                    prefs.edit().putBoolean("dark",dark).apply()
                }
                Surface(Modifier.fillMaxSize(),color=bg){
                    NativeSessionGate(dark,toggleTheme){account,token,reload,logout,busy,message->
                        key(account.id){
                            NativeShell(dark,bg,surface,ink,muted,accent,toggleTheme,
                                account,token,reload,logout,busy,message)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeShell(dark:Boolean,bg:Color,surface:Color,ink:Color,muted:Color,accent:Color,onTheme:()->Unit,
    account:NativeAccount,token:String,onReload:()->Unit,onLogout:()->Unit,busy:Boolean,sessionMessage:String?) {
    var groupId by remember(account.id){mutableStateOf(account.groups.firstOrNull()?.id)}
    val group=account.groups.firstOrNull{it.id==groupId}?:account.groups.firstOrNull()
    var requestedWeek by remember(group?.id){mutableStateOf<LocalDate?>(null)}
    var dayIndex by remember(group?.id){mutableIntStateOf(-1)}
    var calendar by remember(group?.id,requestedWeek){mutableStateOf<JSONObject?>(null)}
    var detail by remember(group?.id){mutableStateOf<JSONObject?>(null)}
    var dataError by remember(group?.id,requestedWeek){mutableStateOf<String?>(null)}
    var dataRefresh by remember{mutableIntStateOf(0)}
    LaunchedEffect(group?.id,requestedWeek,dataRefresh,token){
        calendar=null;detail=null;dataError=null
        val id=group?.id?:return@LaunchedEffect
        try{
            val values=withContext(Dispatchers.IO){
                NativeApi.group(token,id) to NativeApi.calendar(token,id,requestedWeek)
            }
            detail=values.first;calendar=values.second
            if(dayIndex<0){
                val today=values.second.getString("today")
                dayIndex=values.second.getJSONArray("days").objects().indexOfFirst{it.getString("date")==today}.coerceAtLeast(0)
            }
        }catch(e:CancellationException){throw e}
        catch(e:Exception){
            if((e as? NativeFailure)?.status==401)onReload()
            dataError=when((e as? NativeFailure)?.status){
                401->"Сессия истекла. Обнови профиль."
                404->"Группа недоступна. Обнови профиль."
                else->"Не удалось загрузить данные."
            }
        }
    }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    var history by rememberSaveable { mutableStateOf(intArrayOf()) }
    var refresh by remember { mutableIntStateOf(0) }
    var connection by remember { mutableStateOf<ProbeStatus>(ProbeStatus.Loading) }
    LaunchedEffect(refresh) {
        connection=ProbeStatus.Loading
        connection=withContext(Dispatchers.IO){ServerProbe.check()}
    }
    fun navigate(i:Int){
        if(i!=selected){
            history=(history+selected).takeLast(32).toIntArray()
            selected=i
        }
    }
    BackHandler(history.isNotEmpty()){
        selected=history.last()
        history=history.copyOf(history.size-1)
    }
    // Real scene capture: page as one layer, dock as a sibling above it.
    val backdrop=if(Build.VERSION.SDK_INT>=33) rememberLayerBackdrop() else null
    val navigationBottom=WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val tappableBottom=WindowInsets.tappableElement.asPaddingValues().calculateBottomPadding()
    val dockBottom=TrenShellLayout.dockBottomDp(navigationBottom.value,tappableBottom.value).dp
    Box(Modifier.fillMaxSize().background(bg)){
        Column(Modifier.fillMaxSize().then(if(backdrop!=null) Modifier.layerBackdrop(backdrop) else Modifier).background(bg).statusBarsPadding()){
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
                Text("Tren",color=ink,fontWeight=FontWeight.Bold,fontSize=24.sp)
                Text("Day",color=accent,fontWeight=FontWeight.Bold,fontSize=24.sp)
                Spacer(Modifier.weight(1f))
                TextButton(onClick=onTheme){Text(if(dark) "День" else "Ночь",color=ink)}
            }
            HorizontalDivider(color=muted.copy(alpha=.20f))
            key(selected){
                LazyColumn(
                    modifier=Modifier.fillMaxSize(),
                    contentPadding=PaddingValues(start=16.dp,end=16.dp,top=14.dp,bottom=maxOf(navigationBottom,dockBottom+56.dp)+16.dp),
                    verticalArrangement=Arrangement.spacedBy(9.dp)
                ){
                    item{
                        Text(TrenLiquidDockTabs.items[selected].label,color=ink,fontSize=27.sp,fontWeight=FontWeight.Bold)
                    }
                    if(group!=null && selected!=3){
                        item{Text(group.name,color=muted,fontSize=13.sp)}
                    }
                    if(selected!=3&&group==null){
                        item{InfoCard(surface,ink,muted,"Нет групп","Создай группу или прими приглашение в веб-версии, затем обнови профиль.")}
                    }else when(selected){
                        0 -> {
                            val cal=calendar
                            if(cal==null){
                                item{InfoCard(surface,ink,muted,"Календарь",dataError?:"Загрузка календаря…")}
                                if(dataError!=null)item{OutlinedButton(onClick={dataRefresh++}){Text("Повторить")}}
                            }else{
                                val days=cal.getJSONArray("days").objects()
                                val current=days.getOrNull(dayIndex.coerceAtLeast(0))
                                item{
                                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                        TextButton(onClick={requestedWeek=LocalDate.parse(cal.getString("week")).minusWeeks(1);dayIndex=0}){Text("‹")}
                                        Text(cal.getString("week"),modifier=Modifier.weight(1f),fontWeight=FontWeight.SemiBold)
                                        TextButton(onClick={requestedWeek=LocalDate.parse(cal.getString("week")).plusWeeks(1);dayIndex=0}){Text("›")}
                                        TextButton(onClick={requestedWeek=null;dayIndex=-1;dataRefresh++}){Text("Сегодня")}
                                    }
                                }
                                item{
                                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(2.dp)){
                                        days.forEachIndexed{index,d->
                                            val date=LocalDate.parse(d.getString("date"))
                                            FilterChip(selected=dayIndex==index,onClick={dayIndex=index},
                                                label={Text(date.dayOfMonth.toString(),fontSize=12.sp)},modifier=Modifier.weight(1f))
                                        }
                                    }
                                }
                                item{
                                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                        Text(cal.getString("timezone"),color=muted,fontSize=12.sp,modifier=Modifier.weight(1f))
                                        TextButton(onClick={dataRefresh++}){Text("Обновить")}
                                    }
                                }
                                if(cal.getString("role")=="client"){
                                    item{InfoCard(surface,ink,muted,"Мои тренировки","Утверждённых занятий пока нет. Чужие заявки и график тренера недоступны.")}
                                }else if(!cal.getBoolean("configured")){
                                    item{InfoCard(surface,ink,muted,"Рабочий график","Настрой график в веб-версии.")}
                                }else if(current==null||!current.optBoolean("working")){
                                    item{InfoCard(surface,ink,muted,"Нерабочий день","Нет доступных начал.")}
                                }else{
                                    val slots=current.optJSONArray("slots")?.objects().orEmpty()
                                    items(slots){slot->
                                        val names=slot.optJSONArray("requests")?.objects().orEmpty().joinToString(", "){
                                            it.getString("name")+if(it.getString("trainingType")=="personal")" (персональная)" else ""
                                        }
                                        Surface(color=surface,shape=RoundedCornerShape(14.dp)){
                                            Row(Modifier.fillMaxWidth().padding(13.dp),verticalAlignment=Alignment.CenterVertically){
                                                Text(slot.getString("start"),color=ink,fontWeight=FontWeight.SemiBold,modifier=Modifier.width(68.dp))
                                                Text(names.ifEmpty{"—"},color=if(names.isEmpty())muted else ink,fontSize=14.sp)
                                            }
                                        }
                                    }
                                    if(slots.isEmpty())item{Text("Нет доступных начал.",color=muted)}
                                }
                                val conflicts=current?.optJSONArray("unavailableRequests")?.objects().orEmpty()
                                if(conflicts.isNotEmpty()){
                                    item{Text("Заявки вне графика",color=MaterialTheme.colorScheme.error,fontWeight=FontWeight.SemiBold)}
                                    items(conflicts){request->Text(request.getString("start")+" · "+request.getString("name"),color=ink)}
                                }
                                if(cal.getString("role")=="trainer")item{Text("Альтернативы заявок, не утверждённые тренировки.",color=muted,fontSize=12.sp)}
                            }
                        }
                        1 -> item{InfoCard(surface,ink,muted,"Заявки","Подача и управление сбором пока доступны в PWA.")}
                        2 -> {
                            item{Text("Мои группы",fontWeight=FontWeight.SemiBold,color=ink)}
                            items(account.groups){g->
                                FilterChip(selected=group?.id==g.id,onClick={groupId=g.id},
                                    label={Text(g.name+" · "+if(g.role=="trainer")"Тренер" else "Клиент")})
                            }
                            val d=detail
                            if(group?.role=="trainer"&&d!=null){
                                item{Text("Участники",fontWeight=FontWeight.SemiBold,color=ink)}
                                items(d.optJSONArray("members")?.objects().orEmpty()){member->
                                    InfoCard(surface,ink,muted,member.getString("name"),
                                        when(member.getString("status")){"blocked"->"Заблокирован";"removed"->"Исключён";else->if(member.getString("role")=="trainer")"Тренер" else "Клиент"})
                                }
                            }
                            if(dataError!=null)item{Text(dataError.orEmpty(),color=MaterialTheme.colorScheme.error)}
                            item{OutlinedButton(onClick={onReload();dataRefresh++},enabled=!busy){Text("Обновить группы")}}
                        }
                        else -> {
                            item{InfoCard(surface,ink,muted,account.name,account.email)}
                            item{OutlinedButton(onClick=onReload,enabled=!busy){Text("Обновить профиль")}}
                            item{OutlinedButton(onClick=onLogout,enabled=!busy){Text("Выйти")}}
                            if(busy)item{LinearProgressIndicator(Modifier.fillMaxWidth())}
                            sessionMessage?.let{msg->item{Text(msg,color=MaterialTheme.colorScheme.error)}}
                            item{InfoCard(surface,ink,muted,"Подключение к trenday.ru",when(val state=connection){
                                ProbeStatus.Loading -> "Проверка HTTPS…"
                                is ProbeStatus.Online -> "Сервер доступен · API "+state.version
                                ProbeStatus.Offline -> "Не удалось подтвердить связь с сервером"
                            })}
                            item{OutlinedButton(onClick={refresh++}){Text("Проверить соединение")}}
                            item{InfoCard(surface,ink,muted,"Android Preview 0.0.3","Закрытый тест. Запись заявок, настройки, приглашения, push и OTA пока не подключены.")}
                        }
                    }
                }
            }
        }
        TrenLiquidGlassBottomBar(
            dark=dark,selected=selected,backdrop=backdrop,
            modifier=Modifier.align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))
                .padding(horizontal=15.dp).padding(top=8.dp,bottom=dockBottom),
            onSelect=::navigate
        )
    }
}

@Composable private fun InfoCard(surface:Color,ink:Color,muted:Color,title:String,body:String){
    Surface(color=surface,shape=RoundedCornerShape(16.dp),modifier=Modifier.fillMaxWidth()){
        Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text(title,color=ink,fontWeight=FontWeight.SemiBold,fontSize=16.sp)
            Text(body,color=muted,fontSize=14.sp)
        }
    }
}
