package ru.trenday.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.appleuikit.glass.HybridGlassPopup
import dev.appleuikit.glass.HybridPresentation

// Capture the actual control, not the last tap. Both shell and nested Dialog
// anchors are converted from their own window to screen coordinates.
private fun LayoutCoordinates.screenOrigin(view:android.view.View):Offset {
    val screen=IntArray(2)
    val window=IntArray(2)
    view.getLocationOnScreen(screen)
    view.getLocationInWindow(window)
    return positionInWindow()+Offset((screen[0]-window[0]).toFloat(),(screen[1]-window[1]).toFloat())
}

@Composable
internal fun Modifier.trenMenuAnchor(onBounds:(Rect)->Unit):Modifier {
    val view=LocalView.current
    return onGloballyPositioned { c->
        if(c.isAttached){
            val p=c.screenOrigin(view)
            onBounds(Rect(p.x,p.y,p.x+c.size.width,p.y+c.size.height))
        }
    }
}

/** Reuse the Kit's compact spring in its own safe native window. No capture of
 * another window, no modal dimmer, and dispatch the action only after closing. */
@Composable
internal fun TrenAnchoredPopup(anchor:Rect?,presentation:HybridPresentation,onDismiss:()->Unit,
    content:@Composable ColumnScope.((()->Unit)->Unit)->Unit){
    var visible by remember{mutableStateOf(true)}
    var pending by remember{mutableStateOf<(() -> Unit)?>(null)}
    val dismiss by rememberUpdatedState(onDismiss)
    val exit:(()->Unit)->Unit={ action->if(visible){pending=action;visible=false} }
    val theme=LocalTrenGlassTheme.current.copy(enabled=false,popupControls=true)
    Dialog(onDismissRequest={exit(dismiss)},properties=DialogProperties(usePlatformDefaultWidth=false)){
        TrenPopupWindowEffects(blur=false,dim=0f)
        val view=LocalView.current
        var rootOrigin by remember{mutableStateOf<Offset?>(null)}
        val backdrop=rememberLayerBackdrop()
        Box(Modifier.fillMaxSize().onGloballyPositioned{if(it.isAttached)rootOrigin=it.screenOrigin(view)}){
            rootOrigin?.let{origin->
                HybridGlassPopup(visible=visible,anchor=anchor?.let{Rect(it.left-origin.x,it.top-origin.y,it.right-origin.x,it.bottom-origin.y)},
                    backdrop=backdrop,theme=theme,onDismiss={exit(dismiss)},presentation=presentation,durationScale=.67f,
                    onClosed={pending?.invoke()}){
                    CompositionLocalProvider(LocalTrenGlassTheme provides theme,LocalTrenControlBackdrop provides null){
                        content(exit)
                    }
                }
            }
        }
    }
}

@Composable
internal fun TrenCompactMenuRow(label:String,onClick:()->Unit,enabled:Boolean=true,selected:Boolean?=null,danger:Boolean=false,icon:Int?=null){
    val theme=LocalTrenGlassTheme.current
    val interaction=if(selected==null)Modifier.clickable(interactionSource=null,indication=null,enabled=enabled,role=Role.Button,onClick=onClick)
        else Modifier.selectable(selected=selected,interactionSource=null,indication=null,enabled=enabled,role=Role.RadioButton,onClick=onClick)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).then(interaction).heightIn(min=48.dp)
        .padding(horizontal=12.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically){
        val ink=if(!enabled)theme.muted else if(danger)androidx.compose.material3.MaterialTheme.colorScheme.error else theme.text
        Text(label,Modifier.weight(1f),fontSize=TrenDesignTokens.typeBody.sp,color=ink)
        if(icon!=null)Icon(painterResource(icon),null,Modifier.size(21.dp),tint=ink)
        if(selected==true)Text("✓",color=theme.accent,fontSize=TrenDesignTokens.typeBody.sp)
    }
}
