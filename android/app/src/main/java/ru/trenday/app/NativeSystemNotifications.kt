package ru.trenday.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/** OS permission and channels only. Does not imply registration with a push provider. */
internal object NativeSystemNotifications {
    const val CHAT="trenday_chat"
    const val SCHEDULE="trenday_schedule"
    const val SUPPORT="trenday_support"
    const val TEST="trenday_test"
    private const val TEST_ID=27001

    private fun manager(context:Context)=context.getSystemService(NotificationManager::class.java)
    fun createChannels(context:Context){
        // Re-creating an existing channel preserves the user's system settings.
        manager(context).createNotificationChannels(listOf(
            NotificationChannel(CHAT,"Чат",NotificationManager.IMPORTANCE_DEFAULT).apply{
                description="Новые сообщения групп";lockscreenVisibility=Notification.VISIBILITY_PRIVATE
            },
            NotificationChannel(SCHEDULE,"Расписание и заявки",NotificationManager.IMPORTANCE_HIGH).apply{
                description="Публикации, переносы, отмены и напоминания";lockscreenVisibility=Notification.VISIBILITY_PRIVATE
            },
            NotificationChannel(SUPPORT,"Техническая поддержка",NotificationManager.IMPORTANCE_DEFAULT).apply{
                description="Ответы и изменение статуса обращения";lockscreenVisibility=Notification.VISIBILITY_PRIVATE
            },
            NotificationChannel(TEST,"Тестовые уведомления",NotificationManager.IMPORTANCE_HIGH).apply{
                description="Проверка системных уведомлений TrenDay";lockscreenVisibility=Notification.VISIBILITY_PRIVATE
            }
        ))
    }
    fun hasPermission(context:Context):Boolean =
        Build.VERSION.SDK_INT<33 || ContextCompat.checkSelfPermission(context,Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED

    fun enabled(context:Context)=hasPermission(context)&&manager(context).areNotificationsEnabled()
    fun testEnabled(context:Context)=enabled(context)&&manager(context).getNotificationChannel(TEST)?.importance?.let{it!=NotificationManager.IMPORTANCE_NONE}==true

    fun settings(context:Context){
        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,context.packageName))
    }
    fun postRemote(context:Context,category:String,job:String,title:String?=null,preview:String?=null):Boolean{
        val channel=when(category){"chat"->CHAT;"schedule","reminder","request_reminder"->SCHEDULE;"support"->SUPPORT;"test"->TEST;else->return false}
        if(!enabled(context)||manager(context).getNotificationChannel(channel)?.importance==NotificationManager.IMPORTANCE_NONE)return false
        if(!job.matches(Regex("[0-9]{1,18}")))return false
        val open=PendingIntent.getActivity(context,TEST_ID,
            Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text=preview?.takeIf{it.isNotBlank()}?:when(category){"chat"->"Новое сообщение в TrenDay.";"schedule"->"Обновление расписания или заявок в TrenDay.";"reminder"->"Скоро тренировка в TrenDay.";"request_reminder"->"Не забудь подать заявку в TrenDay.";"support"->"Новое событие технической поддержки TrenDay.";else->"Серверное тестовое уведомление TrenDay."}
        val message=NotificationCompat.Builder(context,channel)
            .setSmallIcon(R.drawable.ic_notification_trenday)
            .setContentTitle(title?.takeIf{it.isNotBlank()}?:"TrenDay").setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true).setContentIntent(open).build()
        return try{manager(context).notify((if(category=="support")"td-fcm-support-" else "td-fcm-")+job,27002,message);true}catch(_:SecurityException){false}
    }

    fun postTest(context:Context):Boolean{
        if(!testEnabled(context))return false
        val open=PendingIntent.getActivity(context,TEST_ID,
            Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val message=NotificationCompat.Builder(context,TEST)
            .setSmallIcon(R.drawable.ic_notification_trenday)
            .setContentTitle("TrenDay")
            .setContentText("Локальная проверка уведомлений.")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        return try{
            manager(context).notify(TEST_ID,message)
            true
        }catch(_:SecurityException){false}
    }
}

@Composable
internal fun NativeSystemNotificationSettings(foreground:Boolean){
    val context=LocalContext.current
    val scheme=MaterialTheme.colorScheme
    val prefs=remember(context){context.getSharedPreferences("notification_permission",Context.MODE_PRIVATE)}
    var requested by remember(context){mutableStateOf(prefs.getBoolean("asked",false))}
    var enabled by remember(context){mutableStateOf(NativeSystemNotifications.enabled(context))}
    var testEnabled by remember(context){mutableStateOf(NativeSystemNotifications.testEnabled(context))}
    var note by remember{mutableStateOf("")}
    fun refresh(){
        enabled=NativeSystemNotifications.enabled(context)
        testEnabled=NativeSystemNotifications.testEnabled(context)
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){granted->
        refresh()
        note=if(granted&&enabled)"Разрешение получено." else "Уведомления не разрешены. Проверь системные настройки."
    }
    LaunchedEffect(foreground){
        if(foreground)refresh()
    }
    Text("Это устройство",fontSize=TrenDesignTokens.typeBody.sp,fontWeight=FontWeight.Medium)
    Text(if(enabled)"Системные уведомления разрешены." else "Системные уведомления выключены.",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
    TrenNavigationRow("Системные настройки уведомлений",{NativeSystemNotifications.settings(context)},enabled=foreground)
    TrenActionGroup{
    if(!enabled){
        ShellButton("Разрешить уведомления",{
            note=""
            if(Build.VERSION.SDK_INT>=33&&!NativeSystemNotifications.hasPermission(context)&&!requested){
                requested=true;prefs.edit().putBoolean("asked",true).apply()
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }else{
                NativeSystemNotifications.settings(context)
            }
        },enabled=foreground)
    }
    ShellButton("Тестовое уведомление",{
        refresh()
        note=if(NativeSystemNotifications.postTest(context))"Локальное уведомление отправлено." else "Проверь системное разрешение и канал тестовых уведомлений."
    },enabled=foreground&&testEnabled)
    if(enabled&&!testEnabled)Text("Канал тестовых уведомлений выключен в системе.",fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
    if(note.isNotBlank())Text(note,fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
    }
}
