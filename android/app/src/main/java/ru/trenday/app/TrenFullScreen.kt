package ru.trenday.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

@Composable
internal fun TrenFullScreen(title:String,busy:Boolean,back:()->Unit,nested:Boolean=false,
    add:(()->Unit)?=null,content:@Composable ColumnScope.()->Unit){
    Dialog(onDismissRequest=back,properties=DialogProperties(usePlatformDefaultWidth=false,
        decorFitsSystemWindows=false,dismissOnBackPress=!busy,dismissOnClickOutside=false)){
        TrenFullScreenWindow()
        CompositionLocalProvider(LocalTrenControlBackdrop provides null){
            ClientSheet(!busy,back,nested=true,fullPage=true){navigate->
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal=TrenDesignTokens.formEdge.dp)){
                    Row(Modifier.fillMaxWidth().padding(vertical=TrenDesignTokens.formInnerGap.dp),verticalAlignment=Alignment.CenterVertically){
                        if(nested)TrenIconButton(R.drawable.ic_chevron_left,"Назад",navigate,!busy)
                        else TrenIconButton(R.drawable.ic_card_close,"Закрыть",navigate,!busy)
                        Text(title,Modifier.weight(1f).padding(horizontal=6.dp),textAlign=TextAlign.Center,
                            fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp,lineHeight=21.sp)
                        if(add!=null)TrenIconButton(R.drawable.ic_exercise_add,"Добавить упражнение",add,!busy)
                        else Spacer(Modifier.width(TrenDesignTokens.iconHit.dp))
                    }
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(TrenDesignTokens.formGap.dp),content=content)
                }
            }
        }
    }
}

@Composable
internal fun TrenFullScreenWindow(){
    val view=LocalView.current
    val dark=LocalTrenGlassTheme.current.dark
    SideEffect {
        val window=(view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        window.setDimAmount(0f)
        window.setWindowAnimations(0)
        @Suppress("DEPRECATION")
        window.statusBarColor=android.graphics.Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor=android.graphics.Color.TRANSPARENT
        if(android.os.Build.VERSION.SDK_INT>=29)window.isNavigationBarContrastEnforced=false
        WindowCompat.getInsetsController(window,view).apply{
            isAppearanceLightStatusBars=!dark
            isAppearanceLightNavigationBars=!dark
        }
    }
}
