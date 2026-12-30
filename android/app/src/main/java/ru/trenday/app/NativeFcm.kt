package ru.trenday.app

import android.app.NotificationManager
import android.app.Application
import java.security.MessageDigest
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Firebase public app options come from authenticated TrenDay API. No server key in APK. */
internal object NativeFcm {
    private fun prefs(context:Context)=context.getSharedPreferences("trenday_fcm",Context.MODE_PRIVATE)
    private fun fingerprint(session:String)=MessageDigest.getInstance("SHA-256").digest(session.toByteArray()).joinToString(""){"%02x".format(it)}
    private fun sessionMatches(context:Context,session:String)=runCatching{NativeTokenStore(context).load()==session}.getOrDefault(false)
    private fun binding(context:Context):String?{
        val session=runCatching{NativeTokenStore(context).load()}.getOrNull()?:return null
        val p=prefs(context)
        return p.getString("binding",null)?.takeIf{p.getString("session",null)==fingerprint(session)}
    }
    fun hasBinding(context:Context)=binding(context)!=null
    fun matchesBinding(context:Context,server:String?)=binding(context)?.let{it==server}==true
    fun restoreConfiguration(context:Context){
        // Public Firebase options only. Needed when Android starts a fresh
        // process for an incoming message rather than opening the activity.
        val raw=prefs(context).getString("public_options",null)?:return
        runCatching{initialize(context,JSONObject(raw))}
    }
    @Synchronized private fun initialize(context:Context,config:JSONObject){
        val options=FirebaseOptions.Builder().setApplicationId(config.getString("appId"))
            .setApiKey(config.getString("apiKey")).setProjectId(config.getString("projectId"))
            .setGcmSenderId(config.getString("senderId")).build()
        val app=runCatching{FirebaseApp.getInstance()}.getOrNull()
        if(app==null)FirebaseApp.initializeApp(context.applicationContext,options)
        else require(app.options.applicationId==options.applicationId&&app.options.projectId==options.projectId)
    }
    private fun saveBinding(context:Context,session:String,response:JSONObject){
        val binding=response.getString("binding")
        require(binding.matches(Regex("[0-9a-f-]{36}"))&&response.getBoolean("registered"))
        if(sessionMatches(context,session))check(prefs(context).edit().putString("binding",binding)
            .putString("session",fingerprint(session)).commit())
    }
    @Synchronized fun enable(context:Context,session:String,state:JSONObject){
        require(state.optBoolean("configured")&&NativeSystemNotifications.enabled(context)&&sessionMatches(context,session))
        val cfg=state.getJSONObject("config")
        initialize(context,cfg)
        check(prefs(context).edit().putString("public_options",cfg.toString()).commit())
        val messaging=FirebaseMessaging.getInstance()
        // Explicit registration after opt-in. Auto-init is enabled only after
        // the server binding is safely associated with the current session.
        val registration=Tasks.await(messaging.token,15,TimeUnit.SECONDS)
        require(sessionMatches(context,session))
        val response=NativeApi.registerAndroidPush(session,registration)
        saveBinding(context,session,response)
        if(hasBinding(context))messaging.isAutoInitEnabled=true
    }
    @Synchronized fun refreshExisting(context:Context,session:String){
        if(!hasBinding(context)||!sessionMatches(context,session))return
        if(!NativeSystemNotifications.enabled(context)){
            clearLocal(context)
            runCatching{NativeApi.disableAndroidPush(session)}
            return
        }
        val state=NativeApi.androidPushState(session)
        if(!state.optBoolean("configured"))return
        enable(context,session,state)
    }
    @Synchronized fun clearLocal(context:Context){
        // Keep only public options for SDK startup; remove the session binding.
        prefs(context).edit().remove("binding").remove("session").commit()
        runCatching{FirebaseMessaging.getInstance().isAutoInitEnabled=false}
        context.getSystemService(NotificationManager::class.java).cancelAll()
    }
    @Synchronized fun disable(context:Context,session:String){
        clearLocal(context)
        NativeApi.disableAndroidPush(session)
        runCatching{Tasks.await(FirebaseMessaging.getInstance().deleteToken(),10,TimeUnit.SECONDS)}
    }
    @Synchronized fun onToken(context:Context,registration:String){
        if(!hasBinding(context)||!NativeSystemNotifications.enabled(context))return
        val session=runCatching{NativeTokenStore(context).load()}.getOrNull()?:return
        runCatching{
            val response=NativeApi.registerAndroidPush(session,registration)
            if(hasBinding(context))saveBinding(context,session,response)
        }
    }
    fun receive(context:Context,data:Map<String,String>){
        val binding=binding(context)?:return
        if(data["binding"]!=binding)return
        NativeSystemNotifications.createChannels(context)
        val category=when{
            data["category"]=="schedule"&&data["kind"]=="session_reminder"->"reminder"
            data["category"]=="schedule"&&data["kind"]=="requests_reminder"->"request_reminder"
            else->data["category"].orEmpty()
        }
        val job=data["job"].orEmpty()
        val preview=if(category=="chat")runCatching{
            val session=NativeTokenStore(context).load()?:return
            NativeApi.chatPreview(session,job.toLong())
        }.getOrNull() else null
        if(!matchesBinding(context,binding))return
        NativeSystemNotifications.postRemote(context,category,job,preview?.optString("title"),preview?.optString("body"))
    }
}

class TrenDayApplication:Application(){
    override fun onCreate(){
        super.onCreate()
        NativeOfflineCache.init(this)
        expireSharedPhotos(this)
        NativeFcm.restoreConfiguration(this)
    }
}

class TrenFirebaseService:FirebaseMessagingService(){
    override fun onNewToken(token:String){NativeFcm.onToken(applicationContext,token)}
    override fun onMessageReceived(message:RemoteMessage){NativeFcm.receive(applicationContext,message.data)}
}

@Composable
internal fun NativeFcmSettings(token:String,foreground:Boolean,offline:Boolean,onReload:()->Unit){
    val context=LocalContext.current.applicationContext
    val scheme=MaterialTheme.colorScheme
    val scope=rememberCoroutineScope()
    var state by remember(token){mutableStateOf<JSONObject?>(null)}
    var busy by remember(token){mutableStateOf(false)}
    var note by remember(token){mutableStateOf("")}
    var refresh by remember(token){mutableIntStateOf(0)}
    val connected by rememberUpdatedState(foreground&&!offline)
    val reload by rememberUpdatedState(onReload)
    suspend fun update(){
        state=withContext(Dispatchers.IO){NativeApi.androidPushState(token)}
    }
    LaunchedEffect(token,foreground,offline,refresh){
        if(!foreground||offline){state=null;return@LaunchedEffect}
        busy=true
        try{update()}
        catch(e:CancellationException){throw e}
        catch(e:Exception){state=null;note="Не удалось проверить сервер push.";if((e as? NativeFailure)?.status==401)reload()}
        finally{busy=false}
    }
    val configured=state?.optBoolean("configured")==true
    val registered=state?.optBoolean("registered")==true&&NativeFcm.matchesBinding(context,state?.optString("binding"))
    Text("Серверные push",fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp)
    Text(when{
        offline->"Нет соединения."
        state==null->"Состояние сервера не подтверждено."
        !configured->"Firebase ещё не настроен на сервере."
        registered->"Устройство зарегистрировано для push."
        else->"Push на этом устройстве выключен."
    },fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
    TrenActionGroup{
    if(configured){
        ShellButton(if(registered)"Отключить push" else "Включить push",{
            val current=state?:return@ShellButton
            busy=true;note=""
            scope.launch{
                try{
                    withContext(Dispatchers.IO){if(registered)NativeFcm.disable(context,token) else NativeFcm.enable(context,token,current)}
                    if(connected){update();note=if(registered)"Push отключён." else "Устройство зарегистрировано. Проверь серверным тестом."}
                }catch(e:CancellationException){throw e}
                catch(e:Exception){note="Не удалось настроить push. Проверь системные уведомления, сервисы Google Play и интернет.";if((e as? NativeFailure)?.status==401)reload()}
                finally{busy=false}
            }
        },enabled=foreground&&!offline&&!busy&&(registered||NativeSystemNotifications.enabled(context)))
        if(registered)ShellButton("Серверное тестовое уведомление",{
            busy=true;note=""
            scope.launch{
                try{
                    withContext(Dispatchers.IO){NativeApi.testAndroidPush(token)}
                    note="Тест в очереди на 15 секунд. Закрой приложение обычным способом."
                }catch(e:CancellationException){throw e}
                catch(e:Exception){note="Не удалось поставить тест в очередь.";if((e as? NativeFailure)?.status==401)reload()}
                finally{busy=false}
            }
        },enabled=foreground&&!offline&&!busy)
    }
    ShellButton("Проверить сервер push",{refresh++},enabled=foreground&&!offline&&!busy)
    if(note.isNotBlank())Text(note,fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
    }
}
