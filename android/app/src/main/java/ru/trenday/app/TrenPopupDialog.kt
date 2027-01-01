package ru.trenday.app

import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.launch

/** The system dialog keeps focus, scrolling, outside dismissal and secure flags.
 * Fixed frosted material is independent of the adjustable dock/control blur.
 * Android's window compositor blurs the background where supported; no screen
 * content is read into an application bitmap or shared backdrop. */
@Composable
internal fun TrenPopupWindowEffects(blur:Boolean=true,dim:Float=.16f){
    val view=LocalView.current
    val blurPx=with(LocalDensity.current){TrenDesignTokens.glassPopupBlur.dp.roundToPx()}
    SideEffect {
        val window=(view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        // A Compose Dialog must never leave the platform's rectangular decor behind the rounded surface.
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        window.decorView.background=android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
        window.decorView.elevation=0f
        window.setDimAmount(dim)
        if(!blur)window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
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

// Only a recent touch is used. Keyboard/programmatic openings use a central origin.
private var popupTouch:Offset?=null
private var popupTouchTime=0L
@Composable
internal fun Modifier.capturePopupAnchor():Modifier{
    val view=LocalView.current
    var coordinates by remember{mutableStateOf<LayoutCoordinates?>(null)}
    return onGloballyPositioned{coordinates=it}.pointerInput(view){
        awaitPointerEventScope{
            while(true){
                val event=awaitPointerEvent(PointerEventPass.Initial)
                val down=event.changes.firstOrNull{it.pressed&&!it.previousPressed}?:continue
                val layout=coordinates?:continue
                if(!layout.isAttached)continue
                val screen=IntArray(2);val window=IntArray(2)
                view.getLocationOnScreen(screen);view.getLocationInWindow(window)
                popupTouch=layout.localToWindow(down.position)+Offset((screen[0]-window[0]).toFloat(),(screen[1]-window[1]).toFloat())
                popupTouchTime=android.os.SystemClock.uptimeMillis()
            }
        }
    }
}

@Composable
private fun Modifier.popupEntrance(progress:Animatable<Float, androidx.compose.animation.core.AnimationVector1D>):Modifier{
    val view=LocalView.current
    val anchor=remember{popupTouch?.takeIf{android.os.SystemClock.uptimeMillis()-popupTouchTime<1800L}}
    var origin by remember{mutableStateOf(TransformOrigin.Center)}
    return onGloballyPositioned{c->
        if(anchor!=null&&c.size.width>0&&c.size.height>0){
            val screen=IntArray(2);val window=IntArray(2)
            view.getLocationOnScreen(screen);view.getLocationInWindow(window)
            val top=c.positionInWindow()+Offset((screen[0]-window[0]).toFloat(),(screen[1]-window[1]).toFloat())
            origin=TransformOrigin((anchor.x-top.x)/c.size.width,(anchor.y-top.y)/c.size.height)
        }
    }.graphicsLayer{
        transformOrigin=origin
        scaleX=.12f+.88f*progress.value;scaleY=scaleX
        alpha=progress.value
        compositingStrategy=CompositingStrategy.ModulateAlpha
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
    // Keep the translucent panel and its shadow in a single canvas pass. A
    // hardware elevation layer plus a transparent Material Surface can leave
    // rectangular compositing artifacts on some Android renderers.
    return drawBehind {
        val radius=TrenDesignTokens.glassPopupRadius.dp.toPx()
        // The soft shadow is outside the card, not a second backing surface.
        for(step in 6 downTo 1){
            val spread=step*1.5.dp.toPx()
            drawRoundRect(Color.Black.copy(alpha=.025f),Offset(-spread,-spread),
                Size(size.width+2*spread,size.height+2*spread),
                CornerRadius(radius+spread),style=androidx.compose.ui.graphics.drawscope.Stroke(width=1.5.dp.toPx()))
        }
        drawRoundRect(fill,cornerRadius=CornerRadius(radius))
    }.clip(capsule)
}

internal val LocalTrenPopupExit=compositionLocalOf<((()->Unit)->Unit)?>{null}

@Composable
internal fun CalendarPopup(onClose:()->Unit,properties:DialogProperties=DialogProperties(),content:@Composable ColumnScope.()->Unit){
    val theme=LocalTrenGlassTheme.current.copy(blur=6f,depth=12f,popupControls=true)
    val progress=remember{Animatable(0f)}
    val scope=rememberCoroutineScope()
    var closing by remember{mutableStateOf(false)}
    val exit:(()->Unit)->Unit={ action->
        if(!closing){closing=true;scope.launch{progress.animateTo(0f,tween(180));action();closing=false;progress.animateTo(1f,tween(220))}}
    }
    LaunchedEffect(Unit){progress.animateTo(1f,tween(220))}
    Dialog(onDismissRequest={exit(onClose)},properties=DialogProperties(
        dismissOnBackPress=properties.dismissOnBackPress,dismissOnClickOutside=properties.dismissOnClickOutside,
        securePolicy=properties.securePolicy,usePlatformDefaultWidth=false,decorFitsSystemWindows=properties.decorFitsSystemWindows)){
        TrenPopupWindowEffects()
        CompositionLocalProvider(LocalTrenControlBackdrop provides null,LocalTrenGlassTheme provides theme,LocalTrenPopupExit provides exit){
            CompositionLocalProvider(LocalContentColor provides theme.text){
                Column(Modifier.padding(horizontal=theme.popupEdge,vertical=theme.popupEdge).widthIn(max=420.dp).fillMaxWidth()
                    .popupEntrance(progress).capturePopupAnchor().popupGlass().padding(16.dp),
                    verticalArrangement=Arrangement.spacedBy(TrenDesignTokens.formInnerGap.dp),content=content)
            }
        }
    }
}

@Composable
internal fun DiaryDialog(onDismissRequest:()->Unit,title:@Composable ()->Unit,text:@Composable ()->Unit,
    confirmButton:@Composable ()->Unit,dismissButton:(@Composable ()->Unit)?=null,properties:DialogProperties=DialogProperties()){
    CalendarPopup(onDismissRequest,properties){
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(TrenDesignTokens.formGap.dp)){
            ProvideTextStyle(androidx.compose.ui.text.TextStyle(fontSize=TrenDesignTokens.typeHeading.sp,fontWeight=androidx.compose.ui.text.font.FontWeight.Medium)){title()}
            text()
            confirmButton()
            dismissButton?.invoke()
        }
    }
}
