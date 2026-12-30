package ru.trenday.app

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clip
import dev.appleuikit.glass.popupTopRim
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider

/** The system dialog keeps focus, scrolling, outside dismissal and secure flags.
 * Fixed frosted material is independent of the adjustable dock/control blur.
 * Android's window compositor blurs the background where supported; no screen
 * content is read into an application bitmap or shared backdrop. */
@Composable
internal fun TrenPopupWindowEffects(blur:Boolean=true){
    val view=LocalView.current
    val blurPx=with(LocalDensity.current){TrenDesignTokens.glassPopupBlur.dp.roundToPx()}
    SideEffect {
        val window=(view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        window.setDimAmount(.16f)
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
    DiaryDialog(onDismissRequest,title,text={if(text!=null)text()},confirmButton={
        CompositionLocalProvider(LocalTrenDialogConfirmation provides true){confirmButton()}
    },dismissButton=if(dismissButton!=null){{CompositionLocalProvider(LocalTrenDialogConfirmation provides true){dismissButton()}}}else null,
        properties=properties)
}

@Composable
internal fun Modifier.popupGlass():Modifier {
    val theme=LocalTrenGlassTheme.current
    val capsule=RoundedCornerShape(TrenDesignTokens.glassPopupRadius.dp)
    val view=LocalView.current
    val blurAvailable=Build.VERSION.SDK_INT>=31 &&
        (view.parent as? DialogWindowProvider)?.window?.windowManager?.isCrossWindowBlurEnabled==true
    val fill=theme.popupFill.copy(alpha=if(!blurAvailable)1f else if(theme.dark).84f else .88f)
    return shadow(12.dp,capsule,clip=false)
        .background(fill,capsule).clip(capsule).popupTopRim(theme)
}

@Composable
internal fun CalendarPopup(onClose:()->Unit,properties:DialogProperties=DialogProperties(),content:@Composable ColumnScope.()->Unit){
    val theme=LocalTrenGlassTheme.current.copy(blur=6f,depth=12f,popupControls=true)
    Dialog(onDismissRequest=onClose,properties=DialogProperties(
        dismissOnBackPress=properties.dismissOnBackPress,dismissOnClickOutside=properties.dismissOnClickOutside,
        securePolicy=properties.securePolicy,usePlatformDefaultWidth=false,decorFitsSystemWindows=properties.decorFitsSystemWindows)){
        TrenPopupWindowEffects()
        CompositionLocalProvider(LocalTrenControlBackdrop provides null,LocalTrenGlassTheme provides theme){
            Surface(modifier=Modifier.padding(horizontal=theme.popupEdge,vertical=theme.popupEdge).widthIn(max=420.dp).fillMaxWidth().popupGlass(),color=Color.Transparent,
                contentColor=theme.text,shape=RoundedCornerShape(TrenDesignTokens.glassPopupRadius.dp)){
                Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
            }
        }
    }
}

@Composable
internal fun DiaryDialog(onDismissRequest:()->Unit,title:@Composable ()->Unit,text:@Composable ()->Unit,
    confirmButton:@Composable ()->Unit,dismissButton:(@Composable ()->Unit)?=null,properties:DialogProperties=DialogProperties()){
    CalendarPopup(onDismissRequest,properties){
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
            ProvideTextStyle(androidx.compose.ui.text.TextStyle(fontSize=TrenDesignTokens.typeHeading.sp,fontWeight=androidx.compose.ui.text.font.FontWeight.Medium)){title()}
            text()
            confirmButton()
            dismissButton?.invoke()
        }
    }
}
