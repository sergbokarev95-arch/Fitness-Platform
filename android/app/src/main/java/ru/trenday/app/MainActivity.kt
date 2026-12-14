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
                NativeShell(dark,bg,surface,ink,muted,accent) {
                    dark=!dark
                    prefs.edit().putBoolean("dark",dark).apply()
                }
            }
        }
    }
}

@Composable
private fun NativeShell(dark:Boolean,bg:Color,surface:Color,ink:Color,muted:Color,accent:Color,onTheme:()->Unit) {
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
                    item{
                        Text("Android Preview 0.0.2 · тест оболочки",color=muted,fontSize=12.sp)
                    }
                    when(selected){
                        0 -> {
                            item{Text("Тестовый календарь",color=ink,fontSize=16.sp,fontWeight=FontWeight.SemiBold)}
                            item{Text("Искусственные строки для проверки стекла при прокрутке. Не данные сервера.",color=muted,fontSize=13.sp)}
                            items((0..18).toList()){n->
                                val minute=8*60+n*30
                                val start="%02d:%02d".format(minute/60,minute%60)
                                Surface(color=surface,shape=RoundedCornerShape(14.dp)){
                                    Row(Modifier.fillMaxWidth().padding(13.dp),verticalAlignment=Alignment.CenterVertically){
                                        Text(start,color=ink,fontWeight=FontWeight.SemiBold,modifier=Modifier.width(68.dp))
                                        Text(if(n%3==0)"Тестовая строка" else "—",color=if(n%3==0)accent else muted,fontSize=14.sp)
                                    }
                                }
                            }
                        }
                        1 -> item{InfoCard(surface,ink,muted,"Заявки","Будут загружаться из общего API после подключения авторизации.")}
                        2 -> item{InfoCard(surface,ink,muted,"Группа","Группы и участники пока не загружаются. В этой сборке нет входа и записи данных.")}
                        else -> {
                            item{InfoCard(surface,ink,muted,"Подключение к trenday.ru",when(val state=connection){
                                ProbeStatus.Loading -> "Проверка HTTPS…"
                                is ProbeStatus.Online -> "Сервер доступен · API "+state.version+" · База данных подключена"
                                ProbeStatus.Offline -> "Не удалось подтвердить связь с сервером"
                            })}
                            item{OutlinedButton(onClick={refresh++}){Text("Проверить соединение")}}
                            item{InfoCard(surface,ink,muted,"Рендерер",if(backdrop!=null)"Нативный Kyant Backdrop · Liquid Glass" else "Android 12: статический запасной материал")}
                            item{InfoCard(surface,ink,muted,"Тестовая сборка","Отдельный пакет ru.trenday.app.preview. Авторизация, OTA и push пока не подключены.")}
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
