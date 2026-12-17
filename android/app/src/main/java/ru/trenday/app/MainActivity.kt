package ru.trenday.app

import android.os.Build
import android.os.Bundle
import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.appleuikit.glass.GlassCard
import java.time.LocalDate
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private var foreground by mutableStateOf(false)
    override fun onResume(){super.onResume();foreground=true}
    override fun onPause(){foreground=false;super.onPause()}
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NativeOfflineCache.init(applicationContext)
        NativeSystemNotifications.createChannels(applicationContext)
        val prefs = getSharedPreferences("appearance", MODE_PRIVATE)
        val storedMode=TrenThemeMode.normalize(prefs.getString("theme_mode",null)
            ?:if(prefs.getBoolean("dark",true))"dark" else "light")
        val storedBlur=TrenGlassAppearance.normalize(runCatching { prefs.getInt("glass_blur",TrenGlassAppearance.DEFAULT_BLUR) }.getOrDefault(TrenGlassAppearance.DEFAULT_BLUR))
        val initialSystemDark=(resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES
        val initialDark=TrenThemeMode.resolve(storedMode,initialSystemDark)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(
            (if(initialDark)TrenDesignTokens.nightBg else TrenDesignTokens.dayBg).toInt()))
        val initialStyle=if(initialDark)SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            else SystemBarStyle.light(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle=initialStyle,navigationBarStyle=initialStyle)
        setContent {
            var themeMode by rememberSaveable { mutableStateOf(storedMode) }
            var glassBlur by rememberSaveable { mutableIntStateOf(storedBlur) }
            val dark=TrenThemeMode.resolve(themeMode,isSystemInDarkTheme())
            SideEffect {
                val style = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle=style,navigationBarStyle=style)
                window.isNavigationBarContrastEnforced=false
                window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(
                    (if(dark)TrenDesignTokens.nightBg else TrenDesignTokens.dayBg).toInt()))
            }
            val bg = if (dark) Color(TrenDesignTokens.nightBg) else Color(TrenShellLayout.dayBackground)
            val surface = if (dark) Color(TrenDesignTokens.nightSurface) else Color(TrenShellLayout.daySurface)
            val ink = if (dark) Color(TrenDesignTokens.nightText) else Color(TrenDesignTokens.dayText)
            val accent = if (dark) Color(TrenDesignTokens.nightAccentText) else Color(TrenDesignTokens.dayAccentText)
            val muted = if (dark) Color(TrenDesignTokens.nightMuted) else Color(TrenDesignTokens.dayMuted)
            val line=if(dark) Color(TrenDesignTokens.nightLine) else Color(TrenDesignTokens.dayLine)
            val brand=Color(if(dark)TrenDesignTokens.nightAccent else TrenDesignTokens.dayAccent)
            val soft=Color(if(dark)TrenDesignTokens.nightSurfaceHover else TrenDesignTokens.daySurfaceHover)
            val danger=Color(if(dark)TrenDesignTokens.nightDanger else TrenDesignTokens.dayDanger)
            MaterialTheme(colorScheme = if(dark) darkColorScheme(
                background=bg,surface=surface,onSurface=ink,primary=accent,onPrimary=if(dark) Color(TrenDesignTokens.nightBg) else Color(TrenDesignTokens.dayOnAccent),
                onBackground=ink,onSurfaceVariant=muted,outline=line,surfaceVariant=soft,error=danger,
                secondaryContainer=brand,onSecondaryContainer=Color(if(dark)TrenDesignTokens.nightOnAccent else TrenDesignTokens.dayOnAccent),
                primaryContainer=brand,onPrimaryContainer=Color(if(dark)TrenDesignTokens.nightOnAccent else TrenDesignTokens.dayOnAccent)
            ) else lightColorScheme(background=bg,surface=surface,onSurface=ink,primary=accent,onPrimary=if(dark) Color(TrenDesignTokens.nightBg) else Color(TrenDesignTokens.dayOnAccent),
                onBackground=ink,onSurfaceVariant=muted,outline=line,surfaceVariant=soft,error=danger,
                secondaryContainer=brand,onSecondaryContainer=Color(if(dark)TrenDesignTokens.nightOnAccent else TrenDesignTokens.dayOnAccent),
                primaryContainer=brand,onPrimaryContainer=Color(if(dark)TrenDesignTokens.nightOnAccent else TrenDesignTokens.dayOnAccent))) {
                val setTheme:(String)->Unit={mode->
                    themeMode=TrenThemeMode.normalize(mode)
                    prefs.edit().putString("theme_mode",themeMode).apply()
                }
                val setBlur:(Int)->Unit={value->
                    val normalized=TrenGlassAppearance.normalize(value)
                    if(glassBlur!=normalized){
                        glassBlur=normalized
                        prefs.edit().putInt("glass_blur",normalized).apply()
                    }
                }
                CompositionLocalProvider(LocalTrenGlassTheme provides TrenGlassAppearance.theme(dark,glassBlur,brand)){
                    Surface(Modifier.fillMaxSize(),color=bg){
                        NativeSessionGate(dark,themeMode,setTheme,foreground){account,token,reload,logout,busy,message,offline->
                            key(account.id){
                                NativeShell(dark,bg,surface,ink,muted,accent,themeMode,setTheme,glassBlur,setBlur,foreground,
                                    account,token,reload,logout,busy,message,offline)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NativeShell(dark:Boolean,bg:Color,surface:Color,ink:Color,muted:Color,accent:Color,themeMode:String,onTheme:(String)->Unit,glassBlur:Int,onGlassBlur:(Int)->Unit,
    foreground:Boolean,account:NativeAccount,token:String,onReload:()->Unit,onLogout:()->Unit,busy:Boolean,sessionMessage:String?,offline:JSONObject?) {
    val isOffline=offline!=null
    var chatUnread by remember(token){mutableStateOf<Map<String,Int>>(emptyMap())}
    var chatRefresh by remember(token){mutableIntStateOf(0)}
    val activeChatUnread=if(isOffline||!foreground)emptyMap() else chatUnread.filterKeys{id->account.groups.any{it.id==id}}
    LaunchedEffect(isOffline,foreground){if(isOffline||!foreground)chatUnread=emptyMap()}
    var groupId by remember(account.id){mutableStateOf(offline?.optString("lastGroup")?.takeIf{id->account.groups.any{it.id==id}}?:account.groups.firstOrNull()?.id)}
    val group=account.groups.firstOrNull{it.id==groupId}?:account.groups.firstOrNull()
    val savedGroup=offline?.optJSONObject("entries")?.optJSONObject(group?.id.orEmpty())
    val savedCalendar=savedGroup?.optJSONObject("calendar")
    val savedRequests=savedGroup?.optJSONObject("requests")
    var requestedWeek by remember(group?.id,group?.role){mutableStateOf<LocalDate?>(null)}
    var dayIndex by remember(group?.id){mutableIntStateOf(-1)}
    var calendar by remember(group?.id,group?.role){mutableStateOf<JSONObject?>(null)}
    var detail by remember(group?.id,group?.role){mutableStateOf<JSONObject?>(null)}
    var dataError by remember(group?.id,requestedWeek){mutableStateOf<String?>(null)}
    var diaryReset by remember{mutableIntStateOf(0)}
    var dataRefresh by remember{mutableIntStateOf(0)}
    var showAlternatives by remember(group?.id,calendar?.optString("week"),calendar?.optJSONObject("draft")!=null){mutableStateOf(false)}
    var editDay by remember(group?.id){mutableStateOf<JSONObject?>(null)}
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable("dock-five-v1") { mutableIntStateOf(0) }
    var scheduleMenu by remember(group?.id,selected,dayIndex,requestedWeek,isOffline){mutableStateOf(false)}
    var dockReset by remember { mutableIntStateOf(0) }
    var history by rememberSaveable("dock-five-v1") { mutableStateOf(intArrayOf()) }
    val requestState=remember(group?.id,group?.role,token){NativeRequestsState()}
    var requestGuard by remember{mutableStateOf(false)}
    // Read markers are scoped to this signed-in session and group/week, never persisted.
    val seenRequests=remember(account.id,token){mutableStateMapOf<String,Map<String,Int>>()}
    var requestBadgeData by remember(group?.id,group?.role,token){mutableStateOf<JSONObject?>(null)}
    val badgeWeek=calendar?.optString("week").orEmpty()
    fun responseRevisions(data:JSONObject?):Map<String,Int> =
        if(data?.optString("role")!="trainer")emptyMap()
        else data.optJSONArray("clients")?.objects().orEmpty().mapNotNull{client->
            client.optJSONObject("response")?.let{client.optString("id") to it.optInt("revision")}
        }.filter{it.first.isNotBlank()&&it.second>0}.toMap()
    val showRequestsButton=!settingsOpen&&selected==0&&group!=null
    val newResponses=if(showRequestsButton&&!isOffline&&foreground&&group?.role=="trainer"&&
        badgeWeek.isNotBlank()&&requestBadgeData?.optString("week")==badgeWeek){
        val seen=seenRequests["${group.id}/$badgeWeek"].orEmpty()
        responseRevisions(requestBadgeData).count{(id,revision)->revision>(seen[id]?:0)}
    }else 0
    LaunchedEffect(group?.id,group?.role,badgeWeek,token,showRequestsButton,foreground,isOffline,dataRefresh){
        requestBadgeData=null
        if(!showRequestsButton||!foreground||isOffline||group?.role!="trainer"||badgeWeek.isBlank())return@LaunchedEffect
        while(true){
            try{
                requestBadgeData=withContext(Dispatchers.IO){NativeApi.requests(token,group.id,LocalDate.parse(badgeWeek),cache=false)}
            }catch(e:CancellationException){throw e}
            catch(e:Exception){requestBadgeData=null;if((e as? NativeFailure)?.status in listOf(401,403,404)){onReload();return@LaunchedEffect}}
            delay(NativeUiRules.refreshIntervalMillis)
        }
    }
    LaunchedEffect(selected,settingsOpen,requestState.data,group?.id,token,isOffline,foreground){
        val data=requestState.data
        if(selected==1&&!settingsOpen&&!isOffline&&foreground&&group?.role=="trainer"&&data?.optString("role")=="trainer"){
            val week=data.optString("week")
            if(week.isNotBlank()){
                val key="${group.id}/$week"
                seenRequests[key]=seenRequests[key].orEmpty()+responseRevisions(data)
            }
        }
    }
    var syncing by remember { mutableStateOf(false) }
    var confirmLogout by remember{mutableStateOf(false)}
    var groupAction by remember{mutableStateOf<String?>(null)}
    var groupBusy by remember{mutableStateOf(false)}
    var groupError by remember{mutableStateOf<String?>(null)}
    var groupSettings by remember(group?.id){mutableStateOf<JSONObject?>(null)}
    var memberEditor by remember(group?.id){mutableStateOf<JSONObject?>(null)}
    var myPayments by remember(group?.id){mutableStateOf(false)}
    var showExercises by remember(group?.id){mutableStateOf(false)}
    var showAnnouncements by remember(account.id,token){mutableStateOf(false)}
    var showSupport by remember(account.id){mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    var editBusy by remember{mutableStateOf(false)}
    var editError by remember{mutableStateOf<String?>(null)}
    val line=MaterialTheme.colorScheme.outline
    val brand=Color(if(dark)TrenDesignTokens.nightAccent else TrenDesignTokens.dayAccent)
    LaunchedEffect(isOffline,group?.id,savedCalendar,savedRequests){
        if(isOffline){
            calendar=savedCalendar?.optJSONObject("data");detail=null;dataError=null
            calendar?.let{cal->
                requestedWeek=LocalDate.parse(cal.getString("week"))
                if(dayIndex !in 0..6)dayIndex=cal.getJSONArray("days").objects().indexOfFirst{it.getString("date")==cal.getString("today")}.coerceAtLeast(0)
            }
            val savedRequestData=savedRequests?.optJSONObject("data")
            if(savedRequestData==null)requestState.clear() else if(!requestState.dirty)requestState.accept(savedRequestData)
            groupAction=null;groupSettings=null;memberEditor=null;myPayments=false;showExercises=false;showSupport=false;showAnnouncements=false;editDay=null
        }
    }
    fun openGroupAction(action:String){if(!isOffline&&!busy&&!groupBusy){groupError=null;groupAction=action}}
    fun changeGroup(action:String,value:String){
        if(isOffline||groupBusy||busy)return
        groupBusy=true;groupError=null
        scope.launch{
            try{
                val id=withContext(Dispatchers.IO){if(action=="create")NativeApi.createGroup(token,value) else NativeApi.joinGroup(token,value)}
                groupId=id;groupAction=null;selected=3;onReload();dataRefresh++
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                if((e as? NativeFailure)?.status==401)onReload()
                groupError=groupOperationError(e,action)
            }finally{groupBusy=false}
        }
    }
    groupAction?.takeUnless{isOffline}?.let{action->
        if(action=="invite"){
            group?.let{g->key(g.id){NativeInvitationDialog(token,g.id,g.name,onDismiss={groupAction=null;dataRefresh++},onAuthFailure=onReload)}}
        }else GroupActionDialog(action,groupBusy,groupError,{if(!groupBusy)groupAction=null},{changeGroup(action,it)})
    }
    val trainerDetail=detail?.takeIf{it.optJSONObject("group")?.optString("role")=="trainer"&&it.optJSONObject("group")?.optString("id")==group?.id}
    val settingsSnapshot=groupSettings
    if(!isOffline&&settingsSnapshot!=null&&group?.role=="trainer"){
        key(group.id){NativeGroupSettings(token,group.id,settingsSnapshot,dark,
            onDismiss={groupSettings=null;onReload()},onChanged={dataRefresh++},onAuthFailure=onReload)}
    }
    memberEditor?.takeUnless{isOffline}?.let{member->
        if(group?.role=="trainer"){
            key(group.id,member.getString("id")){NativeMemberDialog(token,group.id,member,foreground,
                onDismiss={memberEditor=null},onChanged={memberEditor=null;dataRefresh++},onAuthFailure=onReload)}
        }
    }
    if(showAnnouncements&&!isOffline)NativeAnnouncementsDialog(token,onDismiss={showAnnouncements=false},onAuthFailure=onReload)
    if(showSupport&&!isOffline&&account.canCreateGroup)NativeSupportDialog(token,onDismiss={showSupport=false},onAuthFailure=onReload)
    if(showExercises&&!isOffline&&group?.role=="trainer")key(group.id){NativeExerciseDialog(token,group.id,onDismiss={showExercises=false},onAuthFailure=onReload)}
    if(myPayments&&!isOffline&&group?.role=="client")key(group.id){NativePaymentsDialog(token,group.id,null,"Моя карточка",foreground,onDismiss={myPayments=false},onAuthFailure=onReload)}
    fun saveException(body:JSONObject){
        val id=group?.id?:return
        if(isOffline||editBusy)return
        editBusy=true;editError=null
        scope.launch{
            try{
                withContext(Dispatchers.IO){NativeApi.setException(token,id,body)}
                editDay=null;dataRefresh++
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                if((e as? NativeFailure)?.status==401)onReload()
                editError=when((e as? NativeFailure)?.status){
                    400->"Проверь интервалы: ЧЧ:ММ, внутри рабочего дня, без пересечений."
                    409->"Изменение недоступно: сбор заявок открыт или график не настроен."
                    404->"Группа недоступна."
                    else->"Не удалось сохранить. Проверь соединение и актуальный календарь."
                }
            }finally{editBusy=false}
        }
    }
    if(confirmLogout){
        TrenPopupDialog(onDismissRequest={confirmLogout=false},title={Text("Выйти из аккаунта?")},
            text={if(isOffline)Text("Локальная копия будет удалена. Серверный выход без сети подтвердить нельзя.")},
            confirmButton={TrenTextButton(onClick={confirmLogout=false;onLogout()}){Text("Выйти",color=MaterialTheme.colorScheme.error)}},
            dismissButton={TrenTextButton(onClick={confirmLogout=false}){Text("Отмена")}})
    }
    // Refresh on tab entry, foreground resume, date/group changes and every 30 s
    // while a data tab is visible. No background polling; do not clear successful
    // data on each poll. On authorization/error, discard the previous group data.
    LaunchedEffect(group?.id,group?.role,requestedWeek,dataRefresh,token,foreground,selected,settingsOpen,isOffline){
        if(isOffline||!foreground||!NativeUiRules.shouldLoad(selected,settingsOpen))return@LaunchedEffect
        val id=group?.id?:return@LaunchedEffect
        do{
            syncing=true
            try{
                val values=withContext(Dispatchers.IO){
                    NativeApi.group(token,id) to NativeApi.calendar(token,id,requestedWeek)
                }
                detail=values.first;calendar=values.second;dataError=null
                if(dayIndex<0){
                    val today=values.second.getString("today")
                    dayIndex=values.second.getJSONArray("days").objects().indexOfFirst{it.getString("date")==today}.coerceAtLeast(0)
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                val status=(e as? NativeFailure)?.status
                if(status==401||status==403||status==404){calendar=null;detail=null}
                dataError=when(status){
                    401->"Сессия истекла."
                    404->"Группа недоступна."
                    else->"Не удалось загрузить данные. Повторим автоматически."
                }
                if(status==401||status==403||status==404||status==null||status>=500){
                    onReload()
                    if(status==401||status==403||status==404)return@LaunchedEffect
                }
            }finally{syncing=false}
            if(settingsOpen)break
            delay(NativeUiRules.refreshIntervalMillis)
        }while(true)
    }
    // A membership refresh is necessary when entering the group list, even
    // if the previous account snapshot did not contain any groups.
    LaunchedEffect(foreground,selected,settingsOpen,isOffline){
        if(!isOffline&&foreground&&selected==3&&!settingsOpen)onReload()
    }
    var refresh by remember { mutableIntStateOf(0) }
    var connection by remember { mutableStateOf<ProbeStatus>(ProbeStatus.Loading) }
    LaunchedEffect(settingsOpen,refresh,foreground) {
        if(isOffline||!settingsOpen||!foreground)return@LaunchedEffect
        connection=ProbeStatus.Loading
        connection=withContext(Dispatchers.IO){ServerProbe.check()}
    }
    fun mayLeaveRequests():Boolean {
        if(selected==1&&!settingsOpen&&(requestState.dirty||requestState.busy)){
            requestGuard=true;return false
        }
        return true
    }
    fun navigate(i:Int){
        if(i!=selected&&!mayLeaveRequests())return
        settingsOpen=false
        if(selected==1&&i==0){
            if(history.lastOrNull()==0)history=history.copyOf(history.size-1)
            selected=0;return
        }
        if(i!=selected){
            history=(history+selected).takeLast(32).toIntArray()
            selected=i
        }
    }
    editDay?.takeUnless{isOffline}?.let{day->
        key(day.getString("date")){
            DayExceptionDialog(day,editBusy,editError,calendar?.optJSONObject("publication")?.optString("state")=="published",
                calendar?.optString("requestState")=="closed"||calendar?.optJSONObject("draft")!=null,
                onSchedule={
                    editDay=null
                    if(calendar?.optJSONObject("draft")!=null){showAlternatives=false;scheduleMenu=true;diaryReset++}
                    else{
                        val week=calendar?.optString("week")?.let{LocalDate.parse(it)}
                        if(requestState.week!=week){requestState.clear();requestState.week=week}
                        navigate(1)
                    }
                },onDismiss={if(!editBusy)editDay=null},onSave=::saveException)
        }
    }
    fun goBack(){
        if(!mayLeaveRequests())return
        if(settingsOpen){settingsOpen=false;return}
        if(selected==1){navigate(0);return}
        if(history.isNotEmpty()){
            selected=history.last()
            history=history.copyOf(history.size-1)
        }
    }
    BackHandler(settingsOpen||history.isNotEmpty()||selected==1){goBack()}
    if(requestGuard)TrenPopupDialog(onDismissRequest={requestGuard=false},
        title={Text("Заявки")},text={Text(if(requestState.busy)"Дождись завершения текущего запроса." else "Сохрани заявку или отмени несохранённые изменения перед переходом.")},
        confirmButton={TrenTextButton(onClick={requestGuard=false}){Text("Готово")}})
    // Real scene capture: page as one layer, dock as a sibling above it.
    val backdrop=rememberLayerBackdrop()
    val controlBackdrop=rememberLayerBackdrop()
    val navigationBottom=WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val tappableBottom=WindowInsets.tappableElement.asPaddingValues().calculateBottomPadding()
    val dockBottom=TrenShellLayout.dockBottomDp(navigationBottom.value,tappableBottom.value).dp
    val safeSides=WindowInsets.safeDrawing.asPaddingValues()
    val direction=LocalLayoutDirection.current
    val dockSide=TrenShellLayout.dockSideDp(safeSides.calculateLeftPadding(direction).value,safeSides.calculateRightPadding(direction).value).dp
    Box(Modifier.fillMaxSize().background(bg)){
        // The controls sample a static sibling layer; only the floating dock samples scrolling content.
        Box(Modifier.matchParentSize().then(if(Build.VERSION.SDK_INT>=33) Modifier.layerBackdrop(controlBackdrop) else Modifier).background(surface))
        CompositionLocalProvider(LocalTrenControlBackdrop provides controlBackdrop){
        Column(Modifier.fillMaxSize().then(if(Build.VERSION.SDK_INT>=33) Modifier.layerBackdrop(backdrop) else Modifier).background(bg).statusBarsPadding()){
            Row(Modifier.fillMaxWidth().padding(horizontal=TrenDesignTokens.edge.dp,vertical=8.dp),
                horizontalArrangement=Arrangement.spacedBy(9.dp),verticalAlignment=Alignment.CenterVertically){
                Image(painterResource(R.drawable.ic_trenday),contentDescription=null,
                    modifier=Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)))
                Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically){
                    Text("Tren",color=ink,fontWeight=FontWeight.Bold,fontSize=23.sp,letterSpacing=(-.6).sp,maxLines=1)
                    Text("Day",color=accent,fontWeight=FontWeight.Bold,fontSize=23.sp,letterSpacing=(-.6).sp,maxLines=1)
                }
                if(settingsOpen){
                    TrenTextButton(onClick={settingsOpen=false}){Text("Готово",fontWeight=FontWeight.SemiBold)}
                }else {
                    key(token){NativeNotificationCenter(token,foreground,isOffline,onReload,chatRefresh){chatUnread=it}}
                    SettingsIcon{if(mayLeaveRequests())settingsOpen=true}
                }
            }
            HorizontalDivider(color=line)
            if(isOffline){
                val at=(if(selected==1)savedRequests else if(selected==0)savedCalendar else null)?.optLong("at")?:offline?.optLong("verifiedAt")?:0L
                Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(12.dp),
                    modifier=Modifier.fillMaxWidth().padding(horizontal=TrenDesignTokens.edge.dp,vertical=6.dp)){
                    Row(Modifier.padding(start=12.dp,end=4.dp,top=4.dp,bottom=4.dp),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){
                            Text("Нет соединения",fontSize=13.sp,fontWeight=FontWeight.SemiBold)
                            if(at>0)Text("Сохранено: "+java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM HH:mm")),fontSize=11.sp,color=muted)
                        }
                        TrenTextButton(onClick=onReload,enabled=!busy){Text(if(busy)"Проверяем…" else "Обновить",fontSize=13.sp)}
                    }
                }
            }
            key(selected,settingsOpen,diaryReset){
                LazyColumn(
                    modifier=Modifier.fillMaxSize(),
                    contentPadding=PaddingValues(start=TrenDesignTokens.edge.dp,end=TrenDesignTokens.edge.dp,top=14.dp,
                        bottom=if(settingsOpen)navigationBottom+16.dp else maxOf(navigationBottom,dockBottom+APPLE_DOCK_HEIGHT_DP.dp)+16.dp+(if(showRequestsButton)68.dp else 0.dp)),
                    verticalArrangement=Arrangement.spacedBy(9.dp)
                ){
                    item{
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                            if(!settingsOpen&&selected==1)TrenIconButton(R.drawable.ic_chevron_left,"Назад в дневник",{goBack()})
                            Text(if(settingsOpen)"Настройки" else TrenLiquidDockTabs.titleForScreen(selected),
                                color=ink,fontSize=28.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                        }
                    }
                    if(!settingsOpen&&group!=null && selected==1){
                        item{Text(group.name,color=muted,fontSize=13.sp)}
                    }
                    if(settingsOpen){
                        item{
                            Panel{
                                Text("Оформление",fontWeight=FontWeight.Bold,fontSize=16.sp)
                                TrenThemePicker(themeMode,dark,onTheme)
                                HorizontalDivider(color=line)
                                TrenGlassBlurSetting(glassBlur,onGlassBlur)
                            }
                        }
                        item{
                            Panel{
                                NativePushSettings(token,dark,foreground,isOffline,onReload)
                            }
                        }
                        item{
                            Panel{
                                Text("Синхронизация",fontWeight=FontWeight.Bold,fontSize=16.sp)
                                Text("Данные обновляются автоматически при открытии календаря или группы и во время просмотра.",
                                    color=muted,fontSize=13.sp)
                                calendar?.optString("timezone")?.takeIf{it.isNotBlank()}?.let{zone->
                                    Text("Часовой пояс группы",fontSize=13.sp,color=muted)
                                    Text(zone,fontSize=14.sp,color=ink)
                                }
                                ShellButton("Обновить данные",{onReload();dataRefresh++},enabled=!busy&&!syncing)
                                if(syncing||busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                                dataError?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=13.sp)}
                                sessionMessage?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=13.sp)}
                            }
                        }
                        item{
                            Panel{
                                Text("Диагностика",fontWeight=FontWeight.Bold,fontSize=16.sp)
                                Text(when(val state=connection){
                                    ProbeStatus.Loading->"Проверка соединения…"
                                    is ProbeStatus.Online->"Сервер доступен · API "+state.version
                                    ProbeStatus.Offline->"Не удалось подтвердить связь с сервером"
                                },color=muted,fontSize=13.sp)
                                ShellButton("Проверить соединение",{refresh++})
                            }
                        }
                        item{InfoCard(ink,muted,"О приложении","TrenDay ${BuildConfig.VERSION_NAME} · закрытый тест. Уведомления и OTA пока не подключены.")}
                    }else if(selected!=4&&selected!=3&&group==null){
                        item{InfoCard(ink,muted,"Нет групп","Создай группу или прими приглашение.")}
                        item{ShellButton("Мои группы",{navigate(3)},primary=true)}
                    }else when(selected){
                        0 -> {
                            val cal=calendar
                            if(cal==null){
                                item{InfoCard(ink,muted,"Календарь",if(isOffline)"Нет сохранённого календаря. Обнови при подключении." else dataError?:"Загрузка календаря…")}
                                if(dataError!=null)item{Text("Проверка соединения и ручная синхронизация — в настройках.",color=muted,fontSize=12.sp)}
                            }else{
                                val days=cal.getJSONArray("days").objects()
                                val current=days.getOrNull(dayIndex.coerceAtLeast(0))
                                item{
                                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                                        horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                        TrenIconButton(R.drawable.ic_chevron_left,"Предыдущая неделя",{requestedWeek=LocalDate.parse(cal.getString("week")).minusWeeks(1);dayIndex=0},enabled=!isOffline)
                                        BoxWithConstraints(Modifier.weight(1f)){
                                            val count=((maxWidth.value+5)/49).toInt().coerceIn(1,7)
                                            val width=(maxWidth-5.dp*(count-1))/count
                                            val strip=rememberLazyListState()
                                            LaunchedEffect(dayIndex,count,cal.optString("week")){
                                                strip.scrollToItem((dayIndex-count/2).coerceIn(0,7-count))
                                            }
                                            LazyRow(state=strip,horizontalArrangement=Arrangement.spacedBy(5.dp),
                                                flingBehavior=rememberSnapFlingBehavior(strip,SnapPosition.Start)){
                                                items(days.size){index->
                                                    val d=days[index]
                                                    val date=LocalDate.parse(d.getString("date"))
                                                    val chosen=dayIndex==index
                                                    val today=d.getString("date")==cal.getString("today")
                                                    val weekend=Color(if(dark)TrenDesignTokens.nightDanger else TrenDesignTokens.dayDanger)
                                                    val number=if(chosen)Color(if(dark)TrenDesignTokens.nightOnAccent else TrenDesignTokens.dayOnAccent) else if(index>=5)weekend else ink
                                                    val secondary=if(chosen||index>=5)number else muted
                                                    Surface(onClick={dayIndex=index},modifier=Modifier.width(width).heightIn(min=74.dp)
                                                        .semantics{contentDescription=TrenCalendarText.day(date)},
                                                        color=if(chosen)brand else surface,
                                                        shape=RoundedCornerShape(11.dp),
                                                        border=BorderStroke(1.dp,if(chosen)brand else if(today)accent else line)){
                                                        Column(Modifier.padding(vertical=5.dp),horizontalAlignment=Alignment.CenterHorizontally,
                                                            verticalArrangement=Arrangement.spacedBy(2.dp)){
                                                            Text(TrenCalendarText.shortDay(date),color=secondary,fontSize=12.sp)
                                                            Text(date.dayOfMonth.toString(),color=number,fontSize=19.sp,fontWeight=FontWeight.Bold)
                                                            Text(monthAbbr(date),color=secondary,fontSize=11.sp)
                                                        }
                                                    }
                                                }
                                                }
                                        }
                                        TrenIconButton(R.drawable.ic_chevron_right,"Следующая неделя",{requestedWeek=LocalDate.parse(cal.getString("week")).plusWeeks(1);dayIndex=0},enabled=!isOffline)
                                    }
                                }
                                if(current!=null)item{
                                    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                        Text(TrenCalendarText.day(LocalDate.parse(current.getString("date"))),
                                            color=ink,fontSize=14.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                                        if(cal.getString("role")=="trainer"&&cal.getBoolean("configured"))
                                            TrenTextButton(onClick={editError=null;editDay=current},enabled=!editBusy&&!isOffline,
                                                contentPadding=PaddingValues(horizontal=18.dp,vertical=9.dp)){
                                                Text("Изменить день",color=ink,fontWeight=FontWeight.Medium,fontSize=14.sp)
                                            }
                                    }
                                }
                                val draft=cal.optJSONObject("draft")
                                if(draft!=null&&cal.getString("role")=="trainer")item{
                                    TrenSegments(listOf(if(cal.optJSONObject("publication")?.optString("state")=="published")"Расписание" else "Черновик","Заявки"),
                                        if(showAlternatives)1 else 0){index->showAlternatives=index==1}
                                }
                                if(draft!=null&&!showAlternatives&&cal.getString("role")=="trainer"){
                                    if(current!=null&&group!=null)item{
                                        NativeDraftDay(cal,current,token,group.id,isOffline,scope,onReload,scheduleMenu,{scheduleMenu=false},onPublicationChanged={result->
                                            val updated=JSONObject(cal.toString()).put("publication",result.getJSONObject("publication")).put("publishedSessions",result.getJSONArray("publishedSessions"))
                                            updated.put("cancelledSessions",result.optJSONArray("cancelledSessions")?:org.json.JSONArray())
                                            result.optJSONObject("draft")?.let{updated.put("draft",it)}
                                            calendar=updated;dataRefresh++
                                            scope.launch(Dispatchers.IO){NativeOfflineCache.put(token,group.id,"calendar",updated)}
                                        },onAttendanceChanged={sid,marks->
                                            val latest=calendar
                                            if(latest?.optString("week")==cal.getString("week")){
                                                val updated=JSONObject(latest.toString())
                                                val all=updated.optJSONObject("attendance")?:JSONObject()
                                                all.put(sid,marks);updated.put("attendance",all);calendar=updated
                                            }
                                            dataRefresh++
                                        }){updated->
                                            calendar=JSONObject(cal.toString()).put("draft",updated)
                                            dataRefresh++
                                        }
                                    }
                                }else if(cal.getString("role")=="client"){
                                    val sessions=current?.optJSONArray("sessions")?.objects().orEmpty()+current?.optJSONArray("cancelledSessions")?.objects().orEmpty()
                                    if(sessions.isEmpty())item{InfoCard(ink,muted,"Нет утверждённых тренировок","На этот день нет опубликованных занятий.")}
                                    else{
                                        item{Text("Мои тренировки · "+cal.getString("timezone"),fontSize=13.sp,color=muted)}
                                        items(sessions){session->NativePublishedSessionCard(session)}
                                    }
                                }else if(!cal.getBoolean("configured")){
                                    item{InfoCard(ink,muted,"Рабочий график","Настрой рабочие дни, время и перерывы.")}
                                    item{ShellButton("Настроить график",{groupSettings=trainerDetail},enabled=trainerDetail!=null&&!busy&&!isOffline,primary=true)}
                                }else if(current==null||!current.optBoolean("working")){
                                    item{InfoCard(ink,muted,if(current?.optJSONObject("exception")?.optBoolean("closed")==true)"Выходной на эту дату" else "Выходной","Нет доступных начал.")}
                                }else{
                                    val closed=cal.optString("requestState")=="closed"
                                    val slots=current.optJSONArray("slots")?.objects().orEmpty().filter{!closed||(it.optJSONArray("requests")?.length()?:0)>0}
                                    if(!closed)item{
                                        Surface(color=surface,shape=RoundedCornerShape(11.dp),modifier=Modifier.fillMaxWidth()){
                                            Text(current.getString("start")+" — "+current.getString("end")+" · "+TrenCalendarText.slotCount(slots.size),
                                                color=muted,fontSize=13.sp,modifier=Modifier.padding(12.dp))
                                        }
                                    }
                                    if(!closed)items(current.optJSONArray("breaks")?.objects().orEmpty()){interval->
                                        Surface(color=surface,shape=RoundedCornerShape(11.dp),modifier=Modifier.fillMaxWidth()){
                                            Text(interval.getString("start")+" — "+interval.getString("end")+" · Перерыв",
                                                color=muted,fontSize=13.sp,modifier=Modifier.padding(10.dp))
                                        }
                                    }
                                    items(slots){slot->
                                        CalendarSlotCard(slot,surface,ink,muted,line)
                                    }
                                    if(slots.isEmpty())item{Text(if(closed)"Нет заявок на этот день" else "Нет доступных начал.",color=muted)}
                                }
                                val conflicts=current?.optJSONArray("unavailableRequests")?.objects().orEmpty()
                                if(conflicts.isNotEmpty()&&(draft==null||showAlternatives)){
                                    item{Text("Заявки вне графика",color=MaterialTheme.colorScheme.error,fontWeight=FontWeight.SemiBold)}
                                    items(conflicts){request->Text(request.getString("start")+" · "+request.getString("name"),color=ink)}
                                }
                                if(cal.getString("role")=="trainer"&&cal.getBoolean("configured")&&(draft==null||showAlternatives))item{
                                    Text("Заявки — альтернативы, не утверждённые тренировки. "+cal.getInt("duration")+" мин · шаг "+cal.getInt("step")+" мин.",
                                        color=muted,fontSize=12.sp)
                                }
                            }
                        }
                        1 -> if(group!=null){
                            item{NativeRequestsPanel(token,group.id,dark,foreground,requestState,scope,onReload,{dataRefresh++},isOffline)}
                        }
                        2 -> if(group!=null){
                            item{key(group.id,token){NativeChatPanel(token,group,foreground,isOffline,onReload){count,read->
                                chatUnread=if(count>0)chatUnread+(group.id to count) else chatUnread-group.id
                                if(read)chatRefresh++
                            }}}
                        }
                        3 -> {
                            item{Text("Мои группы",fontWeight=FontWeight.SemiBold,color=ink)}
                            if(account.groups.isEmpty())item{Text("Пока нет групп.",color=muted)}
                            items(account.groups){g->
                                val chosen=group?.id==g.id
                                Surface(onClick={groupId=g.id},shape=RoundedCornerShape(TrenDesignTokens.buttonRadius.dp),
                                    color=if(chosen)brand else surface,modifier=Modifier.fillMaxWidth(),
                                    border=if(chosen)null else BorderStroke(1.dp,line)){
                                    Row(Modifier.padding(13.dp),verticalAlignment=Alignment.CenterVertically){
                                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                                            Text(g.name,fontWeight=FontWeight.SemiBold,fontSize=15.sp,color=if(chosen)Color(if(dark)TrenDesignTokens.nightOnAccent else TrenDesignTokens.dayOnAccent)else ink)
                                            Text(if(g.role=="trainer")"Тренер" else "Клиент",fontSize=12.sp,color=if(chosen)Color(if(dark)TrenDesignTokens.nightOnAccent else TrenDesignTokens.dayOnAccent)else muted)
                                        }
                                        val unread=activeChatUnread[g.id]?:0
                                        if(unread>0)TrenUnreadBadge(unread,Modifier.padding(end=8.dp))
                                        if(chosen)Text("✓",fontWeight=FontWeight.SemiBold,color=Color(if(dark)TrenDesignTokens.nightOnAccent else TrenDesignTokens.dayOnAccent))
                                    }
                                }
                            }
                            if(!isOffline&&group!=null){
                                detail?.takeIf{it.optJSONObject("group")?.optString("id")==group.id}?.optJSONObject("profile")?.let{profile->
                                    item{NativeGroupProfileSummary(profile)}
                                }
                            }
                            item{
                                Panel{
                                    if(account.canCreateGroup)ShellButton("Создать группу",{openGroupAction("create")},enabled=!busy&&!groupBusy&&!isOffline,primary=true)
                                    ShellButton("Вступить по приглашению",{openGroupAction("join")},enabled=!busy&&!groupBusy&&!isOffline)
                                    if(group?.role=="client")ShellButton("Моя карточка",{myPayments=true},enabled=!busy&&!isOffline)
                                    if(group?.role=="trainer"){
                                        ShellButton("Настройки группы",{groupSettings=trainerDetail},enabled=!busy&&!groupBusy&&!isOffline&&trainerDetail!=null)
                                        ShellButton("Справочник упражнений",{showExercises=true},enabled=!busy&&!isOffline)
                                        ShellButton("Приглашения клиентов",{openGroupAction("invite")},enabled=!busy&&!groupBusy&&!isOffline)
                                    }
                                }
                            }
                            if(busy||groupBusy)item{LinearProgressIndicator(Modifier.fillMaxWidth())}
                            sessionMessage?.let{msg->item{Text(msg,color=MaterialTheme.colorScheme.error)}}
                            if(isOffline)item{Text("Сведения об участниках обновятся после подключения.",color=muted,fontSize=13.sp)}
                            val d=detail
                            if(group?.role=="trainer"&&d!=null){
                                val clients=NativeUiRules.clients(d.optJSONArray("members")?.objects().orEmpty(),account.id)
                                item{Text("Клиенты",fontWeight=FontWeight.SemiBold,color=ink)}
                                if(clients.isEmpty())item{Text("Пока нет клиентов.",color=muted,fontSize=13.sp)}
                                items(clients){member->
                                    Surface(onClick={memberEditor=member},enabled=!busy&&!isOffline,shape=RoundedCornerShape(TrenDesignTokens.panelRadius.dp),
                                        color=surface,border=BorderStroke(1.dp,line),modifier=Modifier.fillMaxWidth()){
                                        Row(Modifier.padding(14.dp),verticalAlignment=Alignment.CenterVertically){
                                            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                                                Text(member.getString("name"),fontWeight=FontWeight.SemiBold,fontSize=16.sp,color=ink)
                                                Text(when(member.getString("status")){"blocked"->"Заблокирован";"removed"->"Исключён";else->"Клиент"},color=muted,fontSize=13.sp)
                                            }
                                            Icon(painterResource(R.drawable.ic_chevron_right),contentDescription="Управление клиентом",tint=muted,modifier=Modifier.size(20.dp))
                                        }
                                    }
                                }
                            }
                            if(dataError!=null)item{Text(dataError.orEmpty(),color=MaterialTheme.colorScheme.error)}

                        }
                        else -> {
                            item{
                                Panel{
                                    Text(account.name,color=ink,fontSize=17.sp,fontWeight=FontWeight.Bold)
                                    if(account.email.isNotBlank())Text(account.email,color=muted,fontSize=15.sp)
                                    ShellButton("Мои группы",{navigate(3)})
                                }
                            }
                            item{
                                Panel{
                                    Text("Только вымышленные данные",color=muted,fontSize=13.sp)
                                    ShellButton("Системные объявления",{showAnnouncements=true},enabled=!busy&&!isOffline)
                                    if(account.canCreateGroup)ShellButton("Техническая поддержка",{showSupport=true},enabled=!busy&&!isOffline)
                                    NativeRecoveryCreateSection(token,foreground,isOffline)
                                    ShellButton("Выйти из аккаунта",{confirmLogout=true},enabled=!busy,danger=true)
                                }
                            }
                            if(busy)item{LinearProgressIndicator(Modifier.fillMaxWidth())}
                            sessionMessage?.let{msg->item{Text(msg,color=MaterialTheme.colorScheme.error)}}
                        }
                    }
                }
            }
        }
        }
        if(showRequestsButton){
            if(group!=null&&foreground&&!isOffline)calendar?.let{data->
                var opened by remember(group.id,token){mutableStateOf(false)}
                Box(Modifier.align(Alignment.BottomStart).padding(start=dockSide,bottom=maxOf(navigationBottom,dockBottom+APPLE_DOCK_HEIGHT_DP.dp)+12.dp)){
                    CompositionLocalProvider(LocalTrenControlBackdrop provides backdrop){
                        TrenGlassIconButton(onClick={opened=true},modifier=Modifier.size(52.dp).semantics{contentDescription="Календарь"}){
                            TrenDockGlyph("month",MaterialTheme.colorScheme.onSurface,Modifier.size(26.dp))
                        }
                    }
                }
                if(opened)DiaryMonth(token,group.id,LocalDate.parse(data.getString("week")).plusDays(dayIndex.coerceIn(0,6).toLong()),
                    group.role=="trainer",onReload,{opened=false}){chosen->
                    opened=false;requestedWeek=chosen.minusDays(chosen.dayOfWeek.value-1L)
                    dayIndex=chosen.dayOfWeek.value-1;showAlternatives=false;dataRefresh++;diaryReset++
                }
            }
            Box(Modifier.align(Alignment.BottomEnd).padding(end=dockSide,bottom=maxOf(navigationBottom,dockBottom+APPLE_DOCK_HEIGHT_DP.dp)+12.dp)){
                CompositionLocalProvider(LocalTrenControlBackdrop provides backdrop){
                    TrenGlassIconButton(onClick={
                        if(!isOffline){
                            val week=calendar?.optString("week")?.takeIf{it.isNotBlank()}?.let{LocalDate.parse(it)}
                            if(requestState.week!=week){requestState.clear();requestState.week=week}
                        }
                        navigate(1)
                    },modifier=Modifier.size(52.dp).semantics{contentDescription="Заявки"}){
                        TrenDockGlyph("requests",MaterialTheme.colorScheme.onSurface,Modifier.size(26.dp))
                    }
                }
                TrenUnreadBadge(newResponses,Modifier.align(Alignment.TopEnd),"$newResponses новых ответов")
            }
        }
        if(!settingsOpen)key(dockReset){
            TrenLiquidGlassBottomBar(
                dark=dark,selected=TrenLiquidDockTabs.dockForScreen(selected),backdrop=backdrop,chatUnread=activeChatUnread.values.sumOf{it.toLong()}.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                modifier=Modifier.align(Alignment.BottomCenter)
                    .padding(horizontal=dockSide).padding(top=8.dp,bottom=dockBottom),
                onSelect={index->
                    val before=selected
                    val target=TrenLiquidDockTabs.screenForDock(index)
                    if(target==0&&before==0&&!settingsOpen&&group!=null&&!isOffline){
                        requestedWeek=null
                        dayIndex=-1
                        dataRefresh++
                        diaryReset++
                    }else navigate(target)
                    // A vetoed navigation must restore the kit's optical selection.
                    if(target!=before && selected==before)dockReset++
                }
            )
        }
    }
}

@Composable private fun InfoCard(ink:Color,muted:Color,title:String,body:String){
    GlassCard(LocalTrenGlassTheme.current,contentPadding=PaddingValues(16.dp),spacing=6.dp){
        Text(title,color=ink,fontWeight=FontWeight.SemiBold,fontSize=16.sp)
        Text(body,color=muted,fontSize=14.sp)
    }
}

// Small shared components: no default purple Material selection or pill-shaped profile buttons.
@Composable internal fun SettingsIcon(onClick:()->Unit){
    TrenIconButton(R.drawable.ic_settings,"Настройки приложения",onClick)
}
@Composable private fun ShellIcon(symbol:String,label:String,onClick:()->Unit){
    TrenIconButton(if(symbol=="‹") R.drawable.ic_chevron_left else R.drawable.ic_chevron_right,label,onClick)
}
@Composable private fun Panel(content:@Composable ColumnScope.()->Unit){
    // Reading surfaces remain opaque. The kit's static card fallback avoids recursive capture.
    GlassCard(LocalTrenGlassTheme.current,contentPadding=PaddingValues(16.dp),spacing=10.dp,content=content)
}
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun CalendarSlotCard(slot:JSONObject,surface:Color,ink:Color,muted:Color,line:Color){
    Surface(color=surface,shape=RoundedCornerShape(TrenDesignTokens.slotRadius.dp),border=BorderStroke(1.dp,line),
        modifier=Modifier.fillMaxWidth().heightIn(min=TrenDesignTokens.slotHeight.dp)){
        Row(Modifier.fillMaxWidth().padding(horizontal=10.dp,vertical=7.dp),
            horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.width(63.dp),verticalArrangement=Arrangement.spacedBy(2.dp)){
                Text(slot.getString("start"),fontWeight=FontWeight.Bold,fontSize=15.sp,color=ink)
                Text(slot.getString("end"),fontSize=11.sp,color=muted)
            }
            val people=slot.optJSONArray("requests")?.objects().orEmpty()
            if(people.isEmpty())Text("—",color=muted,fontSize=13.sp)
            else FlowRow(Modifier.weight(1f),horizontalArrangement=Arrangement.spacedBy(5.dp),
                verticalArrangement=Arrangement.spacedBy(5.dp)){
                people.forEach{person->
                    Surface(color=Color(TrenDesignTokens.dayAccent).copy(alpha=.09f),shape=RoundedCornerShape(9.dp),
                        border=BorderStroke(1.dp,Color(TrenDesignTokens.dayAccent).copy(alpha=.30f))){
                        Column(Modifier.padding(horizontal=9.dp,vertical=6.dp)){
                            Text(person.getString("name"),fontSize=13.sp,fontWeight=FontWeight.SemiBold,color=ink)
                            if(person.getString("trainingType")=="personal")Text("Персональная",fontSize=10.sp,color=muted)
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun DayExceptionDialog(day:JSONObject,busy:Boolean,error:String?,published:Boolean,canSchedule:Boolean,onSchedule:()->Unit,onDismiss:()->Unit,onSave:(JSONObject)->Unit){
    val exception=day.optJSONObject("exception")
    var closed by remember{mutableStateOf(exception?.optBoolean("closed")==true)}
    var intervals by remember{mutableStateOf(exception?.optJSONArray("breaks")?.objects()
        ?.map{it.getString("start") to it.getString("end")}.orEmpty())}
    val date=day.getString("date")
    val reset=!closed&&intervals.isEmpty()&&exception!=null
    val valid=reset||closed||(intervals.isNotEmpty()&&intervals.all{TrenCalendarText.validTime(it.first)&&TrenCalendarText.validTime(it.second)&&it.first<it.second})
    TrenPopupDialog(onDismissRequest={if(!busy)onDismiss()},shape=RoundedCornerShape(TrenDesignTokens.dialogRadius.dp),containerColor=MaterialTheme.colorScheme.surface,title={Text("Изменить день")},
        text={
            Column(Modifier.fillMaxWidth().heightIn(max=420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(TrenCalendarText.day(LocalDate.parse(date)),fontWeight=FontWeight.SemiBold)
                if(canSchedule)ShellButton("Изменить расписание",onSchedule,enabled=!busy)
                if(!published){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Text("Выходной",Modifier.weight(1f))
                    TrenSwitch(closed,LocalTrenGlassTheme.current.dark,{closed=it},!busy,"Выходной")
                }
                if(!closed){
                    Text("Дополнительные перерывы",fontWeight=FontWeight.SemiBold)
                    intervals.forEachIndexed{index,pair->
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
                            OutlinedTextField(pair.first,{v->intervals=intervals.mapIndexed{i,p->if(i==index)v to p.second else p}},
                                modifier=Modifier.weight(1f),singleLine=true,enabled=!busy,shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp),label={Text("С")})
                            OutlinedTextField(pair.second,{v->intervals=intervals.mapIndexed{i,p->if(i==index)p.first to v else p}},
                                modifier=Modifier.weight(1f),singleLine=true,enabled=!busy,shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp),label={Text("До")})
                        }
                        ShellButton("Убрать перерыв",{intervals=intervals.filterIndexed{i,_->i!=index}},enabled=!busy)
                    }
                    ShellButton("+ Перерыв",{intervals=intervals+("12:00" to "13:00")},enabled=!busy&&intervals.size<6)
                }
                }else Text("График дня уже опубликован. Можно изменить отдельные тренировки.")
                if(error!=null)Text(error,color=MaterialTheme.colorScheme.error)
                if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton={if(!published)TrenTextButton(enabled=valid&&!busy,onClick={
            if(reset)onSave(JSONObject().put("date",date).put("reset",true))
            else{
            val breaks=org.json.JSONArray()
            if(!closed)intervals.forEach{breaks.put(JSONObject().put("start",it.first).put("end",it.second))}
            onSave(JSONObject().put("date",date).put("closed",closed).put("breaks",breaks))
            }
        }){Text("Сохранить")}},
        dismissButton={TrenTextButton(onClick=onDismiss,enabled=!busy){Text("Отмена")}})
}
