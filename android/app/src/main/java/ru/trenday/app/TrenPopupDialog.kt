package ru.trenday.app

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.Surface
import androidx.compose.material3.AlertDialog as MaterialAlertDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import dev.appleuikit.glass.GlassDivider

/** The system dialog keeps focus, scrolling, outside dismissal and secure flags.
 * Fixed frosted material is independent of the adjustable dock/control blur.
 * Android's window compositor blurs the background where supported; no screen
 * content is read into an application bitmap or shared backdrop. */
@Composable
internal fun TrenPopupWindowEffects(blur:Boolean=true){
    val view=LocalView.current
    val blurPx=with(LocalDensity.current){26.dp.roundToPx()}
    SideEffect {
        val window=(view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        window.setDimAmount(.42f)
        if(blur&&Build.VERSION.SDK_INT>=31){
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            val params=window.attributes
            if(params.blurBehindRadius!=blurPx){
                params.blurBehindRadius=blurPx
                window.attributes=params
            }
        }
    }
}

@Suppress("UNUSED_PARAMETER")
@Composable
internal fun TrenPopupDialog(
    onDismissRequest:()->Unit,
    title:@Composable ()->Unit,
    text:(@Composable ()->Unit)?=null,
    confirmButton:@Composable ()->Unit,
    dismissButton:(@Composable ()->Unit)?=null,
    properties:DialogProperties=DialogProperties(),
    shape:Shape=RoundedCornerShape(TrenDesignTokens.glassPopupRadius.dp),
    containerColor:Color=Color.Unspecified,
    modifier:Modifier=Modifier
){
    val theme=LocalTrenGlassTheme.current
    val capsule=RoundedCornerShape(TrenDesignTokens.glassPopupRadius.dp)
    MaterialAlertDialog(
        onDismissRequest=onDismissRequest,properties=properties,shape=capsule,
        modifier=modifier.popupGlass(),
        containerColor=Color.Transparent,tonalElevation=0.dp,
        title={
            TrenPopupWindowEffects()
            CompositionLocalProvider(LocalTrenControlBackdrop provides null){
                Column { title(); GlassDivider(theme,Modifier.padding(top=10.dp)) }
            }
        },
        text=if(text!=null){{CompositionLocalProvider(LocalTrenControlBackdrop provides null){text()}}}else null,
        confirmButton={CompositionLocalProvider(LocalTrenControlBackdrop provides null){confirmButton()}},
        dismissButton=if(dismissButton!=null){{CompositionLocalProvider(LocalTrenControlBackdrop provides null){dismissButton()}}}else null
    )
}

@Composable
internal fun Modifier.popupGlass():Modifier {
    val theme=LocalTrenGlassTheme.current
    val capsule=RoundedCornerShape(TrenDesignTokens.glassPopupRadius.dp)
    val fill=if(theme.dark) Color(0xED1C1C20) else Color(0xEDFFFFFF)
    val rim=if(theme.dark) listOf(Color.White.copy(alpha=.35f),Color.White.copy(alpha=.10f),Color.White.copy(alpha=.24f))
        else listOf(Color.White,Color(0xFFC1C2C9).copy(alpha=.60f),Color.White)
    return shadow(12.dp,capsule,clip=false)
        .background(fill,capsule).border(1.dp,Brush.linearGradient(rim),capsule)
}

@Composable
internal fun CalendarPopup(onClose:()->Unit,properties:DialogProperties=DialogProperties(),content:@Composable ColumnScope.()->Unit){
    val theme=LocalTrenGlassTheme.current.copy(blur=6f,depth=12f,popupControls=true)
    Dialog(onDismissRequest=onClose,properties=properties){
        TrenPopupWindowEffects()
        CompositionLocalProvider(LocalTrenControlBackdrop provides null,LocalTrenGlassTheme provides theme){
            Surface(modifier=Modifier.fillMaxWidth().popupGlass(),color=Color.Transparent,
                contentColor=theme.text,shape=RoundedCornerShape(TrenDesignTokens.glassPopupRadius.dp)){
                Column(Modifier.padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp),content=content)
            }
        }
    }
}

@Composable
internal fun DiaryDialog(onDismissRequest:()->Unit,title:@Composable ()->Unit,text:@Composable ()->Unit,
    confirmButton:@Composable ()->Unit,dismissButton:(@Composable ()->Unit)?=null,properties:DialogProperties=DialogProperties()){
    CalendarPopup(onDismissRequest,properties){
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
            ProvideTextStyle(androidx.compose.ui.text.TextStyle(fontSize=20.sp,fontWeight=androidx.compose.ui.text.font.FontWeight.SemiBold)){title()}
            text()
            confirmButton()
            dismissButton?.invoke()
        }
    }
}
