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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import dev.appleuikit.glass.frostedHeader
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import com.kyant.backdrop.backdrops.LayerBackdrop
import dev.appleuikit.glass.GlassDivider
import dev.appleuikit.glass.glassCardSurface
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
                primaryContainer=brand,onPrimaryContainer=Color(if(dark)TrenDesignTokens.nightOnAccent else TrenDesignTokens.dayOnAccent)),
                typography=run{
                    fun type(size:Int,height:Int,weight:FontWeight)=androidx.compose.ui.text.TextStyle(
                        fontFamily=androidx.compose.ui.text.font.FontFamily.SansSerif,fontSize=size.sp,lineHeight=height.sp,
                        fontWeight=weight,fontFeatureSettings="tnum")
                    val display=type(TrenDesignTokens.typeDisplay,80,FontWeight.Medium).copy(fontFeatureSettings="pnum")
                    val heading=type(TrenDesignTokens.typeHeading,28,FontWeight.Medium)
                    val body=type(TrenDesignTokens.typeBody,24,FontWeight.Normal)
                    val caption=type(TrenDesignTokens.typeCaption,20,FontWeight.Normal)
                    Typography(displayLarge=display,displayMedium=display,displaySmall=display,
                        headlineLarge=heading,headlineMedium=heading,headlineSmall=heading,
                        titleLarge=heading,titleMedium=heading,titleSmall=heading,
                        bodyLarge=body,bodyMedium=body,bodySmall=caption,
                        labelLarge=body.copy(fontWeight=FontWeight.Medium),labelMedium=body,labelSmall=caption)
                }) {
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
                    Surface(Modifier.fillMaxSize().capturePopupAnchor(),color=bg){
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
    var editDay by remember(group?.id){mutableStateOf<JSONObject?>(null)}
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var trainingDay by remember(group?.id){mutableStateOf<String?>(null)}
    var selected by rememberSaveable("dock-five-v1") { mutableIntStateOf(0) }
    var opened by remember(group?.id,selected,settingsOpen,diaryReset){mutableStateOf(false)}
    var reviewPrompt by remember(group?.id,selected,requestedWeek,isOffline){mutableStateOf(false)}
    var reviewing by remember{mutableStateOf(false)}
    var dockReset by remember { mutableIntStateOf(0) }
    var history by rememberSaveable("dock-five-v1") { mutableStateOf(intArrayOf()) }
    // Never compose the live chat and the live glass of the source page together.
    var chatButtonBounds by remember(group?.id,token){mutableStateOf<Rect?>(null)}
    var shellOrigin by remember{mutableStateOf(Offset.Zero)}
    var chatMotion by remember(group?.id,token){mutableIntStateOf(0)}
    var chatAnchor by remember(group?.id,token){mutableStateOf<Rect?>(null)}
    val chatProgress=remember(group?.id,token){Animatable(0f)}
    val chatCover=remember(group?.id,token){Animatable(1f)}
    val focus=LocalFocusManager.current
    val requestState=remember(group?.id,group?.role,token){NativeRequestsState()}
    var requestGuard by remember{mutableStateOf(false)}
    // Read markers are scoped to this signed-in session and group/week, never persisted.
    val seenRequests=remember(account.id,token){mutableStateMapOf<String,Map<String,Int>>()}
    var requestBadgeData by remember(group?.id,group?.role,token){mutableStateOf<JSONObject?>(null)}
    val badgeWeek=calendar?.optString("week").orEmpty()
    fun responseRevisions(data:JSONObject?):Map<String,Int> =
        if(data?.optString("role")!="trainer"||data.optString("state")!="open"||
            data.optJSONObject("publication")?.optString("state")=="published")emptyMap()
        else data.optJSONArray("clients")?.objects().orEmpty().mapNotNull{client->
            if(client.optBoolean("excluded"))null else client.optJSONObject("response")?.let{client.optString("id") to it.optInt("revision")}
        }.filter{it.first.isNotBlank()&&it.second>0}.toMap()
    val diaryVisible=!settingsOpen&&selected==0&&group!=null
    val client=group?.role=="client"
    val clientRequest=requestState.data?.takeIf{client&&(requestedWeek==null||requestedWeek.toString()==badgeWeek)&&it.optString("role")=="client"&&it.optString("week")==badgeWeek}
    val collecting=calendar?.optString("requestState")=="open"&&calendar?.optJSONObject("publication")?.optString("state")!="published"
    val newResponses=if(collecting&&diaryVisible&&!isOffline&&foreground&&group?.role=="trainer"&&
        badgeWeek.isNotBlank()&&requestBadgeData?.optString("week")==badgeWeek){
        val seen=seenRequests["${group.id}/$badgeWeek"].orEmpty()
        responseRevisions(requestBadgeData).count{(id,revision)->revision>(seen[id]?:0)}
    }else 0
    LaunchedEffect(group?.id,group?.role,badgeWeek,token,diaryVisible,collecting,foreground,isOffline,dataRefresh){
        requestBadgeData=null
        if(!collecting||!diaryVisible||!foreground||isOffline||group?.role!="trainer"||badgeWeek.isBlank())return@LaunchedEffect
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
    var chooseGroup by remember(account.id,group?.id){mutableStateOf(false)}
    var showExercises by remember(group?.id){mutableStateOf(false)}
    var showAnnouncements by remember(account.id,token){mutableStateOf(false)}
    var showSupport by remember(account.id){mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    var editBusy by remember{mutableStateOf(false)}
    var pendingOff by remember(group?.id){mutableStateOf<Pair<String,Boolean>?>(null)}
    var editError by remember(group?.id,requestedWeek,dayIndex){mutableStateOf<String?>(null)}
    fun openBreak(day:JSONObject,slot:JSONObject?){
        editError=null
        editDay=JSONObject(day.toString()).put("newBreak",slot)
    }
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
            if(!requestState.dirty){if(savedRequestData==null)requestState.clear() else requestState.accept(savedRequestData)}
            groupAction=null;groupSettings=null;memberEditor=null;showExercises=false;showSupport=false;showAnnouncements=false;editDay=null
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
    val trainerDetail=detail?.takeIf{it.optJSONObject("group")?.optString("role")=="trainer"&&it.optJSONObject("group")?.optString("id")==group?.id}
    val settingsSnapshot=groupSettings
    if(!isOffline&&settingsSnapshot!=null&&group?.role=="trainer"){
        key(group.id){NativeGroupSettings(token,group.id,settingsSnapshot,dark,
            onDismiss={groupSettings=null;onReload()},onChanged={dataRefresh++},onAuthFailure=onReload)}
    }
    if(showAnnouncements&&!isOffline)NativeAnnouncementsDialog(token,onDismiss={showAnnouncements=false},onAuthFailure=onReload)
    if(showSupport&&!isOffline&&account.canCreateGroup)NativeSupportDialog(token,onDismiss={showSupport=false},onAuthFailure=onReload)
    if(showExercises&&!isOffline&&group?.role=="trainer")key(group.id){NativeExerciseDialog(token,group.id,onDismiss={showExercises=false},onAuthFailure=onReload)}
    fun saveException(body:JSONObject){
        val id=group?.id?:return
        if(isOffline||editBusy)return
        val week=calendar?.getString("week")?:return
        val toggle=editDay==null
        if(toggle){
            val date=body.getString("date")
            if(body.optBoolean("closed")){
                val occupied=calendar?.optJSONObject("draft")?.optJSONArray("sessions")?.objects().orEmpty()
                    .firstOrNull{it.getString("date")==date}
                if(occupied!=null){
                    editError="Сначала перенеси или убери тренировку в "+occupied.getString("start")+"."
                    return
                }
            }
            pendingOff=date to body.optBoolean("closed")
        }
        editBusy=true;editError=null
        var committed=false
        scope.launch{
            try{
                withContext(Dispatchers.IO){NativeApi.setException(token,id,body)}
                committed=true
                editDay=null
                val fresh=withContext(Dispatchers.IO){NativeApi.calendar(token,id,LocalDate.parse(week))}
                if(group?.id==id&&calendar?.optString("week")==week){
                    calendar=fresh

                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                if((e as? NativeFailure)?.status==401)onReload()
                editError=if(committed)"Сохранено. Не удалось обновить дневник." else (e as? NativeFailure)?.detail?.takeIf{it.isNotBlank()}?:when((e as? NativeFailure)?.status){
                    400->"Проверь интервалы: ЧЧ:ММ, внутри рабочего дня, без пересечений."
                    409->"Изменение недоступно: сбор заявок открыт или график не настроен."
                    404->"Группа недоступна."
                    else->"Не удалось сохранить. Проверь соединение и актуальный календарь."
                }
            }finally{pendingOff=null;editBusy=false}
        }
    }
    if(confirmLogout){
        DiaryDialog(onDismissRequest={confirmLogout=false},title={Text("Выйти из аккаунта?")},
            text={if(isOffline)Text("Локальная копия будет удалена. Серверный выход без сети подтвердить нельзя.")},
            confirmButton={ShellButton("Выйти",{confirmLogout=false;onLogout()},danger=true)},
            dismissButton={ShellButton("Отмена",{confirmLogout=false})})
    }
    // Refresh on tab entry, foreground resume, date/group changes and every 30 s
    // while a data tab is visible. No background polling; do not clear successful
    // data on each poll. On authorization/error, discard the previous group data.
    LaunchedEffect(group?.id,group?.role,requestedWeek,dataRefresh,token,foreground,selected,settingsOpen,isOffline,editBusy){
        if(editBusy)return@LaunchedEffect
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
                if(client&&selected==0&&!requestState.busy&&!requestState.dirty){
                    val monday=LocalDate.parse(values.second.getString("week"))
                    val latest=withContext(Dispatchers.IO){NativeApi.requests(token,id,monday)}
                    if(!requestState.busy&&!requestState.dirty&&latest.optString("role")=="client"){
                        if(requestState.week!=monday){requestState.note=null;requestState.error=null}
                        requestState.accept(latest)
                    }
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
    fun mayLeaveRequests():Boolean {
        if((selected==1||client&&selected==0)&&!settingsOpen&&(requestState.dirty||requestState.busy)){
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
            if(i!=5&&i!=2)trainingDay=null
        }
    }
    fun goBackImmediate(){
        if(!mayLeaveRequests())return
        if(settingsOpen){settingsOpen=false;return}
        if(selected==1){navigate(0);return}
        if(selected==2&&history.isEmpty()){selected=0;return}
        if(history.isNotEmpty()){
            selected=history.last()
            history=history.copyOf(history.size-1)
        }
    }
    fun openChat(){
        if(chatMotion!=0||selected==2||group==null||!mayLeaveRequests())return
        focus.clearFocus()
        val bounds=chatButtonBounds?.takeIf{it.width>0f&&it.height>0f}
        if(bounds==null){navigate(2);return}
        chatAnchor=Rect(bounds.left-shellOrigin.x,bounds.top-shellOrigin.y,
            bounds.right-shellOrigin.x,bounds.bottom-shellOrigin.y)
        chatMotion=1
    }
    fun goBack(){
        if(chatMotion!=0)return
        if(selected==2&&!settingsOpen){
            focus.clearFocus()
            if(chatAnchor==null||history.isEmpty()){goBackImmediate();return}
            chatMotion=-1
        }else goBackImmediate()
    }
    LaunchedEffect(group?.id,token,chatMotion){
        if(chatMotion==0)return@LaunchedEffect
        val direction=chatMotion
        try{
            if(direction>0){
                chatProgress.snapTo(0f)
                chatCover.snapTo(1f)
                chatProgress.animateTo(1f,spring(dampingRatio=1f,stiffness=380f,visibilityThreshold=.002f))
                // Swap the route only under the fully opaque cover.
                navigate(2)
                withFrameNanos{}
                chatCover.animateTo(0f,tween(120))
            }else{
                chatProgress.snapTo(1f)
                chatCover.snapTo(0f)
                chatCover.animateTo(1f,tween(100))
                goBackImmediate()
                withFrameNanos{}
                chatProgress.animateTo(0f,spring(dampingRatio=1f,stiffness=380f,visibilityThreshold=.002f))
            }
        }finally{
            chatMotion=0
        }
    }
    BackHandler(chatMotion!=0||settingsOpen||history.isNotEmpty()||selected in 1..2||client&&selected==0&&(requestState.busy||requestState.dirty)){goBack()}
    if(requestGuard)TrenPopupDialog(onDismissRequest={requestGuard=false},
        title={Text("Заявки")},text={Text(if(requestState.busy)"Дождись завершения текущего запроса." else "Сохрани заявку или отмени несохранённые изменения перед переходом.")},
        confirmButton={ShellButton("Готово",{requestGuard=false})})
    // Real scene capture: page as one layer, dock as a sibling above it.
    val memberDrag=remember(group?.id,dayIndex,selected,foreground,isOffline,settingsOpen,calendar?.optString("week"),calendar?.optJSONObject("draft")?.optInt("revision"),calendar?.optJSONObject("publication")?.optString("state")){MemberDrag()}
    if(chooseGroup&&(selected==3||selected==4)&&!settingsOpen&&account.groups.size>1){
        CalendarPopup(onClose={chooseGroup=false}){
            Text("Мои группы",color=ink,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeHeading.sp)
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max=360.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                items(account.groups){g->
                    val unread=activeChatUnread[g.id]?:0
                    TrenChoiceOption(g.name,g.id==group?.id,{chooseGroup=false;groupId=g.id},unread=unread)

                }
            }
        }
    }
    val pageSelection=if(selected==2)history.lastOrNull{it!=2}?:0 else selected
    val listState=key(pageSelection,settingsOpen,diaryReset,if(pageSelection==3)group?.id else null,
        if(pageSelection==0&&!settingsOpen&&group!=null)dayIndex else -1){androidx.compose.foundation.lazy.rememberLazyListState()}
    val chatListState=key(selected,group?.id,token){androidx.compose.foundation.lazy.rememberLazyListState()}
    val backdrop=rememberLayerBackdrop()
    val controlBackdrop=rememberLayerBackdrop()
    val chatIme=if(selected==2&&!settingsOpen)WindowInsets.ime.asPaddingValues().calculateBottomPadding() else 0.dp
    val navigationBottom=WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val tappableBottom=WindowInsets.tappableElement.asPaddingValues().calculateBottomPadding()
    val dockBottom=TrenShellLayout.dockBottomDp(navigationBottom.value,tappableBottom.value).dp
    val safeSides=WindowInsets.safeDrawing.asPaddingValues()
    val direction=LocalLayoutDirection.current
    val workoutGrid=!settingsOpen&&selected==5&&group?.role=="trainer"
    val profileGrid=!settingsOpen&&selected==4
    val alignedGrid=workoutGrid||profileGrid
    val dockSide=maxOf(TrenShellLayout.dockSideDp(safeSides.calculateLeftPadding(direction).value,safeSides.calculateRightPadding(direction).value).dp,
        if(alignedGrid)TrenDesignTokens.formEdge.dp else 0.dp)
    val density=LocalDensity.current
    val initialHeight=60.dp+WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    var headerHeight by remember{mutableStateOf(initialHeight)}
    val gridEdge=if(alignedGrid)dockSide else if(diaryVisible&&group?.role=="trainer")0.dp else TrenDesignTokens.edge.dp
    val pinDiary=androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp>=500
    val diaryControls:@Composable (JSONObject)->Unit={cal->
        val days=cal.getJSONArray("days").objects()
        val current=days.getOrNull(dayIndex.coerceAtLeast(0))
        val totals=days.map{diaryTotal(cal,it)}
        val dots=days.mapIndexed{i,day->
            if(clientRequest?.optString("state")=="open"&&!requestState.draft.skip&&day.getString("date") in requestState.draft.choices)
                if(requestState.draft.choices[day.getString("date")]==requestState.initial.choices[day.getString("date")])DiaryDot.SAVED else DiaryDot.OUTSTANDING
            else diaryDot(cal,day,totals[i].count)
        }
        run{
            val first=LocalDate.parse(cal.getString("week"))
            val focus=first.plusDays(dayIndex.coerceIn(0,6).toLong())
            val range=focus.format(DateTimeFormatter.ofPattern("LLLL yyyy",Locale.forLanguageTag("ru"))).replaceFirstChar{it.uppercase()}
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                TrenIconButton(R.drawable.ic_chevron_left,"Предыдущая неделя",{if(mayLeaveRequests()){dayIndex=-1;requestedWeek=first.minusWeeks(1)}},enabled=!isOffline)
                CompositionLocalProvider(LocalTrenStandaloneAction provides true){
                    TrenGlassAction({if(mayLeaveRequests()){opened=true}},Modifier.weight(1f),enabled=!isOffline){
                        Text(range,fontSize=TrenDesignTokens.typeBody.sp,fontWeight=FontWeight.Medium)
                        Icon(painterResource(R.drawable.ic_chevron_right),"Открыть месяц",Modifier.size(16.dp))
                    }
                }
                TrenIconButton(R.drawable.ic_chevron_right,"Следующая неделя",{if(mayLeaveRequests()){dayIndex=-1;requestedWeek=first.plusWeeks(1)}},enabled=!isOffline)
            }
        }
        run{
            val dates=days.map{LocalDate.parse(it.getString("date"))}
            val theme=LocalTrenGlassTheme.current
            Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
                Box(Modifier.widthIn(max=414.dp)){
                    // Only the backing is clipped. The moving lens may extend past its edge.
                    Box(Modifier.matchParentSize().glassCardSurface(theme,controlBackdrop,RoundedCornerShape(50)))
                    Box(Modifier.padding(3.dp)){
                        dev.appleuikit.glass.GlassSegments(dates.map{TrenCalendarText.day(it)},dayIndex.coerceIn(0,6),theme,controlBackdrop,
                            circularItem={i,lens->
                                val date=dates[i]
                                val tint=if(lens)Color.White else if(date.toString()==cal.optString("today"))brand else if(i>=5)muted else ink
                                Column(Modifier.fillMaxSize().padding(1.dp).wrapContentSize().sizeIn(maxWidth=54.dp,maxHeight=54.dp)
                                    .aspectRatio(1f)
                                    .semantics{contentDescription=TrenCalendarText.day(date) + ", " + totals[i].text + if(client&&dots[i] in listOf(DiaryDot.SAVED,DiaryDot.OUTSTANDING))", выбрано время" else if(dots[i]==DiaryDot.OUTSTANDING)", есть неотмеченные участники" else ""},
                                    horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center){
                                    Text(TrenCalendarText.shortDay(date),color=if(!lens&&i<5)muted else tint,fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=12.sp,maxLines=1)
                                    Text(date.dayOfMonth.toString(),color=tint,fontSize=TrenDesignTokens.typeBody.sp,lineHeight=17.sp,fontWeight=FontWeight.Medium,maxLines=1)
                                    // Reserve the same space in every circle, including the refracted copy.
                                    val dot=when(dots[i]){
                                        DiaryDot.SAVED -> Color(0xFF21C568)
                                        DiaryDot.DEFAULT -> if(lens)Color.White else brand
                                        DiaryDot.OUTSTANDING -> if(lens)Color(0xFFFFBC54) else Color(0xFFFF9500)
                                        DiaryDot.NONE -> Color.Transparent
                                    }
                                    Box(Modifier.padding(top=1.dp).size(4.dp).background(dot,androidx.compose.foundation.shape.CircleShape))
                                }
                            }){dayIndex=it}
                    }
                }
            }
        }
        val pending=pendingOff?.takeIf{it.first==current?.optString("date")}?.second
        val total=totals.getOrNull(dayIndex.coerceAtLeast(0))
        val clientCollectionOpen=clientRequest?.optString("state")=="open"
        if(current!=null&&total!=null&&(!client||clientCollectionOpen||total.count>0)){
            Row(Modifier.fillMaxWidth().padding(horizontal=TrenDesignTokens.edge.dp),horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically){
                Text(if(clientCollectionOpen&&total.count==0)"Заявка на неделю" else total.text,
                    color=ink,fontSize=TrenDesignTokens.typeCaption.sp,fontWeight=FontWeight.Medium,textAlign=TextAlign.Start,modifier=Modifier.weight(1f))
                if(cal.getString("role")=="trainer"&&cal.getBoolean("configured")){
                    val closed=!current.optBoolean("working")
                    if(cal.optString("requestState")!="open"){
                        Text(if(pending!=null)"Сохраняю…" else "Выходной",fontSize=TrenDesignTokens.typeCaption.sp)
                        TrenSwitch(pending?:closed,dark,{off->
                            val body=JSONObject().put("date",current.getString("date"))
                            if(off)body.put("closed",true) else body.put("reopen",true)
                            saveException(body)
                        },!editBusy&&!isOffline,"Выходной")
                    }
                }
            }
        }
    }
    Box(Modifier.fillMaxSize().background(bg).onGloballyPositioned{shellOrigin=it.positionInRoot()}){
        Box(Modifier.fillMaxSize().then(if(chatMotion!=0)Modifier.clearAndSetSemantics{} else Modifier).then(if((editDay!=null||groupAction!=null||memberEditor!=null)&&!isOffline)Modifier.clearAndSetSemantics{} else Modifier)){
        // The controls sample a static sibling layer; the dock and header sample scrolling content.
        Box(Modifier.matchParentSize().then(if(Build.VERSION.SDK_INT>=33) Modifier.layerBackdrop(controlBackdrop) else Modifier).background(surface))
        CompositionLocalProvider(LocalTrenControlBackdrop provides controlBackdrop){
        Column(Modifier.fillMaxSize().then(if(Build.VERSION.SDK_INT>=33) Modifier.layerBackdrop(backdrop) else Modifier).background(bg)){
            key(selected,settingsOpen,diaryReset){
                if(selected==2&&!settingsOpen&&group!=null){
                    key(group.id,token){
                        NativeChatPanel(token,group,foreground,isOffline,onReload,
                            Modifier.fillMaxSize().padding(horizontal=TrenDesignTokens.edge.dp),
                            maxOf(chatIme+6.dp,navigationBottom+8.dp),chatListState,top=headerHeight
                        ){count,read->
                            chatUnread=if(count>0)chatUnread+(group.id to count) else chatUnread-group.id
                            if(read)chatRefresh++
                        }
                    }
                }else LazyColumn(state=listState,
                    modifier=Modifier.fillMaxSize().then(if(diaryVisible)Modifier.pageDays(calendar?.optString("week").orEmpty()+dayIndex+isOffline){step->
                        if(memberDrag.name.isEmpty()&&!editBusy&&dayIndex>=0){
                            val next=dayIndex+step
                            if(next in 0..6)dayIndex=next
                            else if(!isOffline&&mayLeaveRequests())calendar?.let{
                                requestedWeek=LocalDate.parse(it.getString("week")).plusWeeks(step.toLong())
                                dayIndex=if(step>0)0 else 6
                            }
                        }
                    } else Modifier),
                    contentPadding=PaddingValues(start=gridEdge,end=gridEdge,top=headerHeight+(if(alignedGrid)24.dp else if(gridEdge==0.dp)0.dp else 14.dp),
                        bottom=if(settingsOpen)navigationBottom+16.dp else maxOf(navigationBottom,dockBottom+APPLE_DOCK_HEIGHT_DP.dp)+16.dp+(if(!settingsOpen&&group!=null)68.dp else 0.dp)),
                    verticalArrangement=Arrangement.spacedBy(if(alignedGrid)16.dp else 9.dp)
                ){
                    if(settingsOpen||selected !in listOf(0,2)||group==null)item{
                        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            if(!settingsOpen&&selected==1)TrenIconButton(R.drawable.ic_chevron_left,"Назад в дневник",{goBack()})
                            Text(if(settingsOpen)"Настройки" else if(selected==3&&client)"Анкета" else if(selected==3&&group!=null)group.name else TrenLiquidDockTabs.titleForScreen(selected),
                                color=ink,fontSize=TrenDesignTokens.typeHeading.sp,fontWeight=FontWeight.Medium,modifier=Modifier.weight(1f))
                        }
                    }
                    if(!settingsOpen&&group!=null && selected==1){
                        item{Text(group.name,color=muted,fontSize=TrenDesignTokens.typeBody.sp)}
                    }
                    if(settingsOpen){
                        item{
                            Panel{
                                Text("Оформление",fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp)
                                TrenThemePicker(themeMode,dark,onTheme)
                                GlassDivider(LocalTrenGlassTheme.current)
                                TrenGlassBlurSetting(glassBlur,onGlassBlur)
                            }
                        }
                        item{
                            NativePushSettings(token,dark,foreground,isOffline,onReload)
                        }
                        item{
                            Panel{
                                Text("Синхронизация",fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp)
                                Text("Данные обновляются автоматически.",color=muted,fontSize=TrenDesignTokens.typeCaption.sp)
                                calendar?.optString("timezone")?.takeIf{it.isNotBlank()}?.let{zone->
                                    Text("Часовой пояс группы",fontSize=TrenDesignTokens.typeCaption.sp,color=muted)
                                    Text(zone,fontSize=TrenDesignTokens.typeCaption.sp,color=ink)
                                }
                                ShellButton("Обновить данные",{onReload();dataRefresh++},enabled=!busy&&!syncing)
                                if(syncing||busy)LinearProgressIndicator(Modifier.fillMaxWidth())
                                dataError?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=TrenDesignTokens.typeCaption.sp)}
                                sessionMessage?.let{Text(it,color=MaterialTheme.colorScheme.error,fontSize=TrenDesignTokens.typeCaption.sp)}
                            }
                        }
                        item{InfoCard(ink,muted,"О приложении","TrenDay ${BuildConfig.VERSION_NAME}")}
                    }else if(selected!=4&&selected!=3&&group==null){
                        item{InfoCard(ink,muted,"Нет групп","Создай группу или прими приглашение.")}
                        item{TrenNavigationRow("Мои группы",{navigate(3)})}
                    }else when(selected){
                        0 -> {
                            val cal=calendar
                            if(cal==null){
                                item{InfoCard(ink,muted,"Календарь",if(isOffline)"Нет сохранённого календаря. Обнови при подключении." else dataError?:"Загрузка календаря…")}
                                if(dataError!=null)item{Text("Проверка соединения и ручная синхронизация — в настройках.",color=muted,fontSize=TrenDesignTokens.typeCaption.sp)}
                            }else{
                                val days=cal.getJSONArray("days").objects()
                                val current=days.getOrNull(dayIndex.coerceAtLeast(0))
                                val pending=pendingOff?.takeIf{it.first==current?.optString("date")}?.second
                                if(!pinDiary)item{Column(Modifier.padding(horizontal=TrenDesignTokens.edge.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){diaryControls(cal)}}
                                if(editDay==null&&editError!=null)item{Text(editError.orEmpty(),color=MaterialTheme.colorScheme.error)}
                                val draft=cal.optJSONObject("draft")
                                if(pending!=null){
                                    // The switch label already shows the pending change.
                                }else if(draft!=null&&cal.getString("role")=="trainer"){
                                    if(current!=null&&group!=null)item{
                                        NativeDraftDay(cal,current,token,group.id,isOffline,scope,onReload,memberDrag,reviewPrompt,{reviewPrompt=false},{slot->openBreak(current,slot)},foreground=foreground,onPaymentClosed={dataRefresh++},onCard={id->
                                            val client=trainerDetail?.optJSONArray("members")?.objects()?.firstOrNull{it.optString("id")==id&&it.optString("role")=="client"}
                                            if(client!=null)memberEditor=client else dataError="Обнови дневник, чтобы открыть карточку клиента."
                                        },onPublicationChanged={result->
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
                                    if(group!=null&&current!=null&&clientRequest?.optString("state")=="open"){
                                        item{NativeRequestsPanel(token,group.id,dark,foreground,requestState,scope,onReload,{dataRefresh++},isOffline,current.getString("date")){}}
                                    }
                                    if(sessions.isNotEmpty()){
                                        val date=requireNotNull(current).getString("date")
                                        val zone=cal.getString("timezone")
                                        if(showDiaryZone(date,zone))item{Text("Часовой пояс · "+zone,fontSize=TrenDesignTokens.typeCaption.sp,color=muted,modifier=Modifier.padding(start=TrenDesignTokens.edge.dp))}
                                        item{DiaryGroup(sessions){NativePublishedSessionCard(it)}}
                                        if(!isOffline&&group?.role=="client"&&sessions.any{!it.optBoolean("cancelled")}){
                                            item{TrenNavigationRow("Тренировка",{trainingDay=date;navigate(5)})}
                                        }
                                    }
                                }else if(!cal.getBoolean("configured")){
                                    item{InfoCard(ink,muted,"Рабочий график","Настрой рабочие дни, время и перерывы.")}
                                    item{TrenNavigationRow("Настроить график",{groupSettings=trainerDetail},enabled=trainerDetail!=null&&!busy&&!isOffline)}
                                }else if(current==null||!current.optBoolean("working")){
                                    if(cal.optString("requestState")=="open")item{Text("Выходной",Modifier.fillMaxWidth(),color=muted,textAlign=TextAlign.Center)}
                                }else{
                                    val options=current.optJSONArray("slots")?.objects().orEmpty().map{IndexedValue(-3,it)}+
                                        current.optJSONArray("breaks")?.objects().orEmpty().map{IndexedValue(-2,it)}
                                    item{DayScale(cal,current,options){(index,slot)->
                                        val names=slot.optJSONArray("requests")?.objects().orEmpty()
                                        val editable=!editBusy&&!isOffline&&cal.optString("requestState")!="open"
                                        val action=Modifier.fillMaxSize().clickable(enabled=editable){openBreak(current,slot)}
                                        if(index==-2)EventBlock("break",action){Text("Перерыв · "+slot.getString("start")+" – "+slot.getString("end"),color=it,fontSize=TrenDesignTokens.typeCaption.sp)}
                                        else if(names.isNotEmpty())EventBlock("regular",action){Text(slot.getString("start")+" · Заявок: "+names.size+" · "+names.joinToString(", "){p->p.optString("name")},color=it,fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=16.sp)}
                                        else Box(action)
                                    }}
                                }
                                val conflicts=current?.optJSONArray("unavailableRequests")?.objects().orEmpty()
                                if(pending==null&&current?.optBoolean("working")==true&&conflicts.isNotEmpty()&&draft==null){
                                    item{Text("Заявки вне графика",color=MaterialTheme.colorScheme.error,fontWeight=FontWeight.Medium)}
                                    items(conflicts){request->Text(request.getString("start")+" · "+request.getString("name"),color=ink)}
                                }
                                if(pending==null&&current?.optBoolean("working")==true&&cal.getString("role")=="trainer"&&cal.getBoolean("configured")&&draft==null)item{
                                    Text("Заявки — альтернативы, не утверждённые тренировки. "+cal.getInt("duration")+" мин · шаг "+cal.getInt("step")+" мин.",
                                        color=muted,fontSize=TrenDesignTokens.typeCaption.sp)
                                }
                            }
                        }
                        1 -> if(group!=null){
                            item{NativeRequestsPanel(token,group.id,dark,foreground,requestState,scope,onReload,{dataRefresh++},isOffline){monday->
                                requestedWeek=monday;dayIndex=-1
                                diaryReset++;dataRefresh++;navigate(0)
                            }}
                        }
                        5 -> if(group!=null){
                            item(key="workouts-${group.id}"){key(token,group.id){NativeTrainingHub(token,group.id,client,foreground,isOffline,onReload,trainingDay)}}
                        }
                        3 -> {
                            if(group==null)item{Text("Пока нет групп.",color=muted)}
                            if(account.groups.size>1)item{
                                TrenTextButton(onClick={chooseGroup=true},enabled=!busy&&!groupBusy){
                                    Text("Сменить группу")
                                    val other=activeChatUnread.filterKeys{it!=group?.id}.values.sumOf{it.toLong()}.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                                    if(other>0)TrenUnreadBadge(other,Modifier.padding(start=8.dp))
                                }
                            }
                            if(group?.role=="client"){
                                item{Text(group.name,color=muted,fontSize=TrenDesignTokens.typeBody.sp)}
                                if(!isOffline)item(key="overview-${group.id}"){key(token){
                                    NativePaymentsDialog(token,group.id,null,"Анкета",foreground,onDismiss={},onAuthFailure=onReload,inline=true)
                                }}
                                else item{Text("Для просмотра анкеты подключись к интернету.",color=muted)}
                            }
                            if(!isOffline&&group?.role=="client"){
                                detail?.takeIf{it.optJSONObject("group")?.optString("id")==group.id}?.optJSONObject("profile")?.let{profile->
                                    item{NativeGroupProfileSummary(profile)}
                                }
                            }
                            if(busy||groupBusy)item{LinearProgressIndicator(Modifier.fillMaxWidth())}
                            sessionMessage?.let{msg->item{Text(msg,color=MaterialTheme.colorScheme.error)}}
                            if(isOffline&&!client)item{Text("Сведения об участниках обновятся после подключения.",color=muted,fontSize=TrenDesignTokens.typeCaption.sp)}
                            val d=trainerDetail
                            if(group?.role=="trainer"&&d!=null){
                                val clients=NativeUiRules.clients(d.optJSONArray("members")?.objects().orEmpty(),account.id)
                                item{Text("Клиенты",fontWeight=FontWeight.Medium,color=ink)}
                                if(clients.isEmpty())item{Text("Пока нет клиентов.",color=muted,fontSize=TrenDesignTokens.typeCaption.sp)}
                                if(clients.isNotEmpty())item{
                                    DiaryGroup(clients){member->
                                        TrenNavigationRow(member.getString("name"),{memberEditor=member},enabled=!busy&&!isOffline,
                                            subtitle=when(member.getString("status")){"blocked"->"Заблокирован";"removed"->"Исключён";else->"Клиент"},grouped=true)
                                    }
                                }
                            }
                            if(dataError!=null)item{Text(dataError.orEmpty(),color=MaterialTheme.colorScheme.error)}
                            if(!client&&group==null)item{
                                val ready=!busy&&!groupBusy&&!isOffline
                                TrenActionGroup{
                                    if(account.canCreateGroup)ShellButton("Создать группу",{openGroupAction("create")},enabled=ready,primary=true)
                                    else ShellButton("Вступить по приглашению",{openGroupAction("join")},enabled=ready)
                                }
                            }
                        }
                        else -> {
                            item{
                                val theme=LocalTrenGlassTheme.current
                                GlassCard(theme,contentPadding=PaddingValues(0.dp),spacing=0.dp,shape=RoundedCornerShape(TrenDesignTokens.glassCardRadius.dp)){
                                    Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                        Text(account.name,color=ink,fontSize=TrenDesignTokens.typeHeading.sp,fontWeight=FontWeight.Medium)
                                        if(account.email.isNotBlank())Text(account.email,color=muted,fontSize=TrenDesignTokens.typeCaption.sp)
                                        if(group!=null&&(group.role=="client"||account.groups.size>1))Text(group.name,color=muted,fontSize=TrenDesignTokens.typeCaption.sp)
                                    }
                                    GlassDivider(theme,Modifier.padding(start=16.dp))
                                    EditAccountName(token,account.name,!isOffline&&!busy){dataRefresh++;onReload()}
                                    GlassDivider(theme,Modifier.padding(start=16.dp))
                                    NativeRecoveryCreateSection(token,foreground,isOffline,enabled=!busy)
                                }
                            }
                            item{
                                val destinations=buildList<TrenDestination>{
                                    if(group?.role=="client"){
                                        if(account.groups.size>1)add(TrenDestination("Сменить группу",{chooseGroup=true},!busy&&!groupBusy))
                                        if(!account.canCreateGroup&&account.groups.none{it.role=="trainer"})
                                            add(TrenDestination("Вступить по приглашению",{openGroupAction("join")},!busy&&!groupBusy&&!isOffline))
                                    }
                                    if(group?.role=="trainer")add(TrenDestination("Справочник упражнений",{showExercises=true},!busy&&!isOffline))
                                    add(TrenDestination("Системные объявления",{showAnnouncements=true},!busy&&!isOffline))
                                    if(account.canCreateGroup)add(TrenDestination("Техническая поддержка",{showSupport=true},!busy&&!isOffline))
                                }
                                TrenNavigationGroup(*destinations.toTypedArray())
                            }
                            item{
                                ShellButton("Выйти из аккаунта",{confirmLogout=true},enabled=!busy,danger=true)
                            }
                            if(busy)item{LinearProgressIndicator(Modifier.fillMaxWidth())}
                            sessionMessage?.let{msg->item{Text(msg,color=MaterialTheme.colorScheme.error)}}
                        }
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().onSizeChanged{headerHeight=with(density){it.height.toDp()}}
            .frostedHeader(backdrop,LocalTrenGlassTheme.current)
            .pointerInput(Unit){awaitPointerEventScope{while(true)awaitPointerEvent()}}
            .statusBarsPadding()){
            Row(Modifier.fillMaxWidth().padding(horizontal=if(alignedGrid)dockSide else TrenDesignTokens.edge.dp,vertical=8.dp),
                horizontalArrangement=Arrangement.spacedBy(if(alignedGrid)8.dp else 9.dp),verticalAlignment=Alignment.CenterVertically){
                if(selected==2&&!settingsOpen){
                    TrenIconButton(R.drawable.ic_chevron_left,"Назад",{goBack()})
                    Text(group?.name?:"Чат",Modifier.weight(1f),color=ink,fontSize=TrenDesignTokens.typeBody.sp,fontWeight=FontWeight.Medium,maxLines=2)
                }else{
                Image(painterResource(R.drawable.ic_trenday),contentDescription=null,
                    modifier=Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)))
                Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically){
                    Text("Tren",color=ink,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeHeading.sp,letterSpacing=(-.6).sp,maxLines=1)
                    Text("Day",color=accent,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeHeading.sp,letterSpacing=(-.6).sp,maxLines=1)
                }
                if(settingsOpen){
                    TrenIconButton(R.drawable.ic_card_close,"Закрыть настройки",{settingsOpen=false})
                }else {
                    key(token){NativeNotificationCenter(token,foreground,isOffline,onReload,chatRefresh,hitSize=if(alignedGrid)48.dp else 44.dp){chatUnread=it}}
                    SettingsIcon(hitSize=if(alignedGrid)48.dp else TrenDesignTokens.iconHit.dp){if(mayLeaveRequests())settingsOpen=true}
                }
                }
            }
            GlassDivider(LocalTrenGlassTheme.current)
            if(isOffline){
                val at=(if(selected==1)savedRequests else if(selected==0)savedCalendar else null)?.optLong("at")?:offline?.optLong("verifiedAt")?:0L
                Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(12.dp),
                    modifier=Modifier.fillMaxWidth().padding(horizontal=TrenDesignTokens.edge.dp,vertical=6.dp)){
                    Row(Modifier.padding(start=12.dp,end=4.dp,top=4.dp,bottom=4.dp),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f)){
                            Text("Нет соединения",fontSize=TrenDesignTokens.typeCaption.sp,fontWeight=FontWeight.Medium)
                            if(at>0)Text("Сохранено: "+java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")),fontSize=TrenDesignTokens.typeCaption.sp,color=muted)
                        }
                        TrenTextButton(onClick=onReload,enabled=!busy){Text(if(busy)"Проверяем…" else "Обновить",fontSize=TrenDesignTokens.typeCaption.sp)}
                    }
                }
            }
            if(diaryVisible&&pinDiary)calendar?.let{cal->
                Column(Modifier.fillMaxWidth().padding(horizontal=TrenDesignTokens.edge.dp,vertical=8.dp),
                    verticalArrangement=Arrangement.spacedBy(9.dp)){diaryControls(cal)}
            }
        }
        }
        if(diaryVisible){
            if(group!=null&&foreground&&!isOffline)calendar?.let{data->
                val selectedDate=data.optJSONArray("days")?.optJSONObject(dayIndex)?.optString("date").orEmpty()
                if(data.reviewHas("required",selectedDate)&&!data.reviewHas("saved",selectedDate)){
                    Box(Modifier.align(Alignment.BottomCenter).padding(bottom=maxOf(navigationBottom,dockBottom+APPLE_DOCK_HEIGHT_DP.dp)+14.dp).width(146.dp)){
                        CompositionLocalProvider(LocalTrenControlBackdrop provides backdrop){
                            ShellButton(if(reviewing)"Сохраняю…" else "Сохранить",{
                                reviewing=true;editError=null
                                val body=JSONObject().put("week",data.getString("week")).put("date",selectedDate)
                                    .put("revision",data.getJSONObject("draft").getInt("revision"))
                                scope.launch{
                                    try{
                                        val result=withContext(Dispatchers.IO){NativeApi.reviewDay(token,group.id,body)}
                                        val latest=calendar
                                        if(latest!=null&&latest.optString("week")==data.optString("week")&&latest.optJSONObject("draft")?.optInt("revision")==result.optInt("revision")){
                                            calendar=JSONObject(latest.toString()).put("review",result)
                                            reviewPrompt=result.optBoolean("ready")
                                        }
                                        dataRefresh++
                                    }catch(e:CancellationException){throw e}
                                    catch(e:Exception){
                                        editError=(e as? NativeFailure)?.detail?:"Не удалось сохранить день. Проверь соединение."
                                        if((e as? NativeFailure)?.status==401)onReload()
                                        dataRefresh++
                                    }finally{reviewing=false}
                                }
                            },enabled=!reviewing&&!editBusy,primary=true)
                        }
                    }
                }
                if(opened)DiaryMonth(token,group.id,LocalDate.parse(data.getString("week")).plusDays(dayIndex.coerceIn(0,6).toLong()),
                    group.role=="trainer",data.getString("today"),onReload,{opened=false}){chosen->
                    opened=false;requestedWeek=chosen.minusDays(chosen.dayOfWeek.value-1L)
                    dayIndex=chosen.dayOfWeek.value-1;dataRefresh++;diaryReset++
                }
            }
            if(!client)Box(Modifier.align(Alignment.BottomEnd).padding(end=dockSide,bottom=maxOf(navigationBottom,dockBottom+APPLE_DOCK_HEIGHT_DP.dp)+12.dp)){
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
        if(!settingsOpen&&selected!=2&&group!=null){
            Box(Modifier.align(Alignment.BottomStart).padding(start=dockSide,bottom=maxOf(navigationBottom,dockBottom+APPLE_DOCK_HEIGHT_DP.dp)+(if(workoutGrid)16.dp else 12.dp))){
                CompositionLocalProvider(LocalTrenControlBackdrop provides backdrop){
                    TrenGlassIconButton(onClick={openChat()},modifier=Modifier.size(52.dp)
                        .onGloballyPositioned{chatButtonBounds=it.boundsInRoot()}.semantics{contentDescription="Чат"}){
                        TrenDockGlyph("chat",MaterialTheme.colorScheme.onSurface,Modifier.size(26.dp))
                    }
                }
                TrenUnreadBadge(activeChatUnread.values.sumOf{it.toLong()}.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),Modifier.align(Alignment.TopEnd))
            }
        }
        if(!settingsOpen&&selected==3&&group?.role=="trainer"){
            val ready=!busy&&!groupBusy&&!isOffline
            val bottom=maxOf(navigationBottom,dockBottom+APPLE_DOCK_HEIGHT_DP.dp)+12.dp
            CompositionLocalProvider(LocalTrenControlBackdrop provides backdrop){
                Box(Modifier.align(Alignment.BottomCenter).padding(bottom=bottom)){
                    TrenGlassAction(onClick={groupSettings=trainerDetail},enabled=ready&&trainerDetail!=null,
                        modifier=Modifier.height(52.dp),glass=true,minHeight=52.dp,contentPadding=PaddingValues(horizontal=18.dp)){
                        Text("Настроить",fontSize=TrenDesignTokens.typeBody.sp)
                    }
                }
                Box(Modifier.align(Alignment.BottomEnd).padding(end=dockSide,bottom=bottom)){
                    TrenGlassIconButton(onClick={openGroupAction("menu")},enabled=ready,
                        modifier=Modifier.size(52.dp).semantics{contentDescription="Действия группы"}){
                        Icon(painterResource(R.drawable.ic_exercise_add),contentDescription=null,modifier=Modifier.size(26.dp))
                    }
                }
            }
        }
        if(!settingsOpen&&selected!=2)key(dockReset){
            TrenLiquidGlassBottomBar(
                client=client,dark=dark,selected=TrenLiquidDockTabs.dockForScreen(if(selected==2)history.lastOrNull{it!=2}?:0 else selected),backdrop=backdrop,chatUnread=activeChatUnread.values.sumOf{it.toLong()}.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                modifier=Modifier.align(Alignment.BottomCenter)
                    .padding(horizontal=dockSide).padding(top=8.dp,bottom=dockBottom),
                onSelect={index->
                    val before=selected
                    val target=TrenLiquidDockTabs.screenForDock(index)
                    if(target==0&&before==0&&!mayLeaveRequests())return@TrenLiquidGlassBottomBar
                    navigate(target)
                    if(selected==target && target==0 && group!=null){
                        reviewPrompt=false
                        dayIndex=calendar?.let{data->data.getJSONArray("days").objects().indexOfFirst{it.getString("date")==data.getString("today")}}?:-1
                        if(isOffline)dayIndex=dayIndex.coerceAtLeast(0)
                        else{requestedWeek=null;dataRefresh++}
                        diaryReset++
                    }else if(target==before){
                        scope.launch{listState.scrollToItem(0)}
                    }
                    // A vetoed navigation must restore the kit's optical selection.
                    if(target!=before && selected==before)dockReset++
                }
            )
        }
        MemberTargets(memberDrag,listState,headerHeight,dockBottom+APPLE_DOCK_HEIGHT_DP.dp)
        }
        if(chatMotion!=0)chatAnchor?.let{anchor->
            TrenChatOriginCover(anchor,chatProgress.asState(),chatCover.asState(),bg,surface,ink,Modifier.matchParentSize())
        }
        groupAction?.takeUnless{isOffline}?.let{action->
            if(action=="menu"){
                if(group?.role=="trainer")GroupGlassPopup(backdrop,"Действия группы",{groupAction=null}){
                    ShellButton("Пригласить в группу",{openGroupAction("invite")},enabled=!busy&&!groupBusy)
                    if(account.canCreateGroup)ShellButton("Создать группу",{openGroupAction("create")},enabled=!busy&&!groupBusy)
                    ShellButton("Отмена",{groupAction=null})
                }
            }else if(action=="invite"){
                group?.takeIf{it.role=="trainer"}?.let{g->key(g.id){NativeInvitationDialog(backdrop,token,g.id,g.name,onDismiss={groupAction=null;dataRefresh++},onAuthFailure=onReload)}}
            }else GroupActionDialog(backdrop,action,groupBusy,groupError,{if(!groupBusy)groupAction=null},{changeGroup(action,it)})
        }
        memberEditor?.takeUnless{isOffline}?.let{member->
            if(group?.role=="trainer"){
                key(group.id,member.getString("id")){NativeMemberDialog(backdrop,token,group.id,member,foreground,
                    onDismiss={memberEditor=null;if(selected==0)dataRefresh++},onChanged={memberEditor=null;dataRefresh++},onAuthFailure=onReload)}
            }
        }
        editDay?.takeUnless{isOffline}?.let{day->
            key(day.getString("date")){
                DayExceptionDialog(backdrop,day,editBusy,editError,onDismiss={if(!editBusy)editDay=null},onSave=::saveException)
            }
        }
    }
}

@Composable private fun InfoCard(ink:Color,muted:Color,title:String,body:String){
    GlassCard(LocalTrenGlassTheme.current,contentPadding=PaddingValues(16.dp),spacing=6.dp){
        Text(title,color=ink,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp)
        Text(body,color=muted,fontSize=TrenDesignTokens.typeCaption.sp)
    }
}

// Small shared components: no default purple Material selection or pill-shaped profile buttons.
@Composable internal fun SettingsIcon(hitSize:androidx.compose.ui.unit.Dp=TrenDesignTokens.iconHit.dp,onClick:()->Unit){
    TrenIconButton(R.drawable.ic_settings,"Настройки приложения",onClick,hitSize=hitSize)
}
@Composable private fun ShellIcon(symbol:String,label:String,onClick:()->Unit){
    TrenIconButton(if(symbol=="‹") R.drawable.ic_chevron_left else R.drawable.ic_chevron_right,label,onClick)
}
@Composable internal fun Panel(content:@Composable ColumnScope.()->Unit){
    // Reading surfaces remain opaque. The kit's static card fallback avoids recursive capture.
    GlassCard(LocalTrenGlassTheme.current,contentPadding=PaddingValues(16.dp),spacing=8.dp){
        CompositionLocalProvider(LocalTrenCardContent provides true){content()}
    }
}
@Composable private fun Modifier.datePill() =
    glassCardSurface(LocalTrenGlassTheme.current,shape=RoundedCornerShape(50)).padding(horizontal=6.dp,vertical=12.dp)

@Composable internal fun <T> DiaryGroup(rows:List<T>,row:@Composable (T)->Unit){
    if(rows.isEmpty())return
    val theme=LocalTrenGlassTheme.current
    GlassCard(theme,contentPadding=PaddingValues(0.dp),spacing=0.dp,shape=RoundedCornerShape(TrenDesignTokens.glassCardRadius.dp)){
        rows.forEachIndexed{i,value->
            if(i>0)GlassDivider(theme,Modifier.padding(start=16.dp))
            row(value)
        }
    }
}

@Suppress("UNUSED_PARAMETER")
@Composable private fun DayExceptionDialog(backdrop:LayerBackdrop,day:JSONObject,busy:Boolean,error:String?,onDismiss:()->Unit,onSave:(JSONObject)->Unit){
    val extra=day.optJSONObject("newBreak")
    val all=day.optJSONArray("breaks")?.objects().orEmpty().map{it.getString("start") to it.getString("end")}
    val initial=extra?.let{it.getString("start") to it.getString("end")}
    val index=all.indexOfFirst{it==initial}
    val untouched=all.filterIndexed{i,_->i!=index}
    var intervals by remember{mutableStateOf(listOfNotNull(initial))}
    val date=day.getString("date")
    val valid=(index>=0||intervals.isNotEmpty())&&intervals.all{TrenCalendarText.validTime(it.first)&&TrenCalendarText.validTime(it.second)&&it.first<it.second}
    val theme=LocalTrenGlassTheme.current
    CalendarPopup(onClose={if(!busy)onDismiss()}){
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(if(index>=0)"Изменить перерыв" else "Добавить перерыв",color=theme.text,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeHeading.sp)
            Text(TrenCalendarText.day(LocalDate.parse(date)).replaceFirstChar{it.uppercase()},color=theme.text,fontSize=TrenDesignTokens.typeBody.sp)
                    intervals.forEachIndexed{index,pair->
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(4.dp)){
                            TimeWheelField(pair.first,{v->intervals=intervals.mapIndexed{i,p->if(i==index)v to p.second else p}},"С",!busy,Modifier.weight(1f))
                            TimeWheelField(pair.second,{v->intervals=intervals.mapIndexed{i,p->if(i==index)p.first to v else p}},"До",!busy,Modifier.weight(1f))
                        }
                    }
            if(intervals.isEmpty())Text("Убрать перерыв только на эту дату?")
            else if(index>=0)ShellButton("Убрать перерыв",{intervals=emptyList()},enabled=!busy,danger=true)
            if(error!=null)Text(error,color=MaterialTheme.colorScheme.error)
            if(busy)LinearProgressIndicator(Modifier.fillMaxWidth())
            ShellButton(if(intervals.isEmpty())"Подтвердить удаление" else "Сохранить",{
                val breaks=org.json.JSONArray()
                (untouched+intervals).forEach{breaks.put(JSONObject().put("start",it.first).put("end",it.second))}
                onSave(JSONObject().put("date",date).put("closed",false).put("replaceBreaks",true).put("breaks",breaks))
            },enabled=valid&&!busy,primary=intervals.isNotEmpty(),danger=intervals.isEmpty())
            ShellButton("Отмена",onDismiss,enabled=!busy)
        }
    }
}

@Composable
private fun EditAccountName(token:String,name:String,enabled:Boolean,onChanged:()->Unit){
    var open by remember{mutableStateOf(false)}
    TrenNavigationRow("Изменить ФИО",{open=true},enabled=enabled,grouped=true,gridAligned=true)
    if(!open)return
    val scope=rememberCoroutineScope()
    var value by remember{mutableStateOf(name)}
    var saving by remember{mutableStateOf(false)}
    var problem by remember{mutableStateOf<String?>(null)}
    fun close(){if(!saving)open=false}
    TrenFullScreen("Изменить ФИО",saving,::close,nested=true){
        TrenFormField(value,{if(it.length<=60)value=it},label={Text("Фамилия и имя")},
            singleLine=true,enabled=!saving,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(16.dp))
        Text("Отчество по желанию. Изменения будут видны во всех твоих группах.",fontSize=TrenDesignTokens.typeCaption.sp)
        problem?.let{Text(it,color=MaterialTheme.colorScheme.error)}
        Spacer(Modifier.weight(1f))
        ShellButton("Сохранить",{
            if(!saving){
                saving=true
                scope.launch{
                    try{
                        withContext(Dispatchers.IO){NativeApi.updateName(token,value.trim())}
                        open=false;onChanged()
                    }catch(e:CancellationException){throw e}
                    catch(e:Exception){problem=(e as? NativeFailure)?.detail?:"Не удалось сохранить ФИО."}
                    finally{saving=false}
                }
            }
        },enabled=enabled&&!saving&&value.trim()!=name&&value.trim().any{it.isWhitespace()},primary=true)
    }
}

internal fun showDiaryZone(date:String,zone:String,device:java.time.ZoneId=java.time.ZoneId.systemDefault())=runCatching{
    val group=java.time.ZoneId.of(zone)
    val instant=java.time.LocalDate.parse(date).atTime(12,0).atZone(group).toInstant()
    group.rules.getOffset(instant)!=device.rules.getOffset(instant)
}.getOrDefault(true)
