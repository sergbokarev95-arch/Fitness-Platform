package dev.appleuikit.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

/**
 * Native adaptation of MIT Liquid Glass UI GlassPopover (edge/center overlap)
 * and engine.ts MORPH (30/1, 16/.58, 12/1; soft close 14/1, fade 120ms).
 * No WebGL shader or second optical renderer: only the existing Backdrop material.
 * Source and destination are in the same root coordinates. There is no dimmer.
 */
@Composable
internal fun HybridCompactPopover(
    visible:Boolean, anchor:Rect?, backdrop:LayerBackdrop, theme:GlassTheme,
    onDismiss:()->Unit, presentation:HybridPresentation, durationScale:Float,
    onClosed:()->Unit, content:@Composable ColumnScope.(LayerBackdrop)->Unit
) {
    val finished by rememberUpdatedState(onClosed)
    val lead=remember { Animatable(0f) }
    val cross=remember { Animatable(0f) }
    val calm=remember { Animatable(0f) }
    val contentGate=remember { Animatable(0f) }
    val popupBackdrop=rememberLayerBackdrop()
    var root by remember { mutableStateOf(IntSize.Zero) }
    val running by remember { derivedStateOf {
        lead.value>.003f || cross.value>.003f || calm.value>.003f
    } }
    val detached=presentation==HybridPresentation.Select || presentation==HybridPresentation.Dropdown
    val growing=presentation==HybridPresentation.Menu
    val pace=durationScale.coerceIn(.25f,3f)
    LaunchedEffect(visible,pace,presentation) {
        val goal=if(visible) 1f else 0f
        fun stiffness(omega:Float)=(omega/pace)*(omega/pace)
        coroutineScope {
            launch { lead.animateTo(goal,spring(dampingRatio=1f,stiffness=stiffness(if(visible) (if(growing)19f else if(detached)23f else 30f) else 14f),visibilityThreshold=.003f)) }
            launch { cross.animateTo(goal,spring(dampingRatio=if(visible) (if(growing).70f else .58f) else 1f,stiffness=stiffness(if(visible) (if(growing)15f else if(detached)20f else 16f) else 14f),visibilityThreshold=.003f)) }
            launch { calm.animateTo(goal,spring(dampingRatio=1f,stiffness=stiffness(if(visible)12f else 14f),visibilityThreshold=.003f)) }
            launch {
                if(visible) contentGate.snapTo(1f)
                else contentGate.animateTo(0f,tween((120*pace).toInt().coerceAtLeast(1)))
            }
        }
        if(!visible) finished()
    }
    if(!visible && !running)return
    val density=LocalDensity.current
    val margin=with(density){12.dp.toPx()}
    val topInset=WindowInsets.statusBars.getTop(density).toFloat()
    val bottomInset=WindowInsets.navigationBars.getBottom(density).toFloat()
    val shape=RoundedCornerShape(if(detached || growing)24.dp else 26.dp)
    BoxWithConstraints(Modifier.fillMaxSize().onSizeChanged{root=it},contentAlignment=Alignment.Center) {
        val availableHeight=(maxHeight-64.dp).coerceAtLeast(96.dp)
        // Transparent hit target: outside tap dismisses, the page remains undimmed.
        Box(Modifier.matchParentSize().clickable(interactionSource=null,indication=null,onClick=onDismiss))
        val targetWidth=if(presentation==HybridPresentation.Select && anchor!=null) with(density){anchor.width.toDp()}.coerceIn(120.dp,(maxWidth-24.dp).coerceAtLeast(120.dp)) else if(detached || growing) 220.dp else 288.dp
        Box(Modifier.padding(horizontal=12.dp).widthIn(max=targetWidth).fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().heightIn(max=availableHeight).graphicsLayer {
                val w=size.width
                val h=size.height
                val rw=root.width.toFloat()
                val rh=root.height.toFloat()
                if(w<=0f || h<=0f || rw<=0f || rh<=0f) {
                    alpha=0f
                } else {
                    val cx=rw/2f
                    val cy=rh/2f
                    val source=anchor?.takeIf{it.width>0f && it.height>0f}
                    val sx=source?.center?.x ?: cx
                    val sy=source?.center?.y ?: cy
                    val sw=source?.width ?: min(w,48.dp.toPx())
                    val sh=source?.height ?: min(h,48.dp.toPx())
                    val hw=w/2f
                    val hh=h/2f
                    fun fit(value:Float,lo:Float,hi:Float,otherwise:Float)=if(lo<=hi)value.coerceIn(lo,hi) else otherwise
                    val centerOver=presentation==HybridPresentation.PopoverCenter
                    val left=source?.left ?: sx-sw/2
                    val right=source?.right ?: sx+sw/2
                    val top=source?.top ?: sy-sh/2
                    val bottom=source?.bottom ?: sy+sh/2
                    val gap=if(detached || growing) 6.dp.toPx() else 0f
                    val separated=detached || growing
                    val spaceDown=rh-bottomInset-margin-(if(separated)bottom+gap else top)
                    val spaceUp=(if(separated)top-gap else bottom)-topInset-margin
                    val preferUp=presentation==HybridPresentation.PopoverAbove
                    val opensUp=if(preferUp) spaceUp>=h || spaceUp>=spaceDown else spaceDown<h && spaceUp>spaceDown
                    // Overlap the source edge, not a centered dialog and not a detached rectangle.
                    val tx=fit(if(centerOver || detached)sx else if(sx<=cx)left+hw else right-hw,hw+margin,rw-hw-margin,cx)
                    val ty=fit(if(centerOver)sy else if(opensUp)(if(separated)top-gap else bottom)-hh else (if(separated)bottom+gap else top)+hh,
                        hh+topInset+margin,rh-hh-bottomInset-margin,cy)
                    val tall=(h-sh)>(w-sw)
                    val x=(if(tall)cross.value else lead.value).coerceIn(0f,1.08f)
                    val y=(if(tall)lead.value else cross.value).coerceIn(0f,1.08f)
                    scaleX=(sw/w+(1f-sw/w)*x).coerceAtLeast(.02f)
                    scaleY=(sh/h+(1f-sh/h)*y).coerceAtLeast(.02f)
                    translationX=sx-cx+(tx-sx)*x
                    translationY=sy-cy+(ty-sy)*y
                    val amount=max(x,y)
                    alpha=(amount*18f).coerceIn(0f,1f)
                    val settle=((calm.value-.3f)/.7f).coerceIn(0f,1f)
                    // Rounded while travelling, exact 22dp card at rest.
                    clip=settle<.995f
                    this.shape=RoundedCornerShape(percent=(50f*(1f-settle)).toInt())
                }
            }.pointerInput(Unit){detectTapGestures{} }) {
                // A separate recording prevents choices sampling their own rendered layer.
                Box(Modifier.matchParentSize().layerBackdrop(popupBackdrop).frostedPopupSurface(backdrop,theme,shape))
                Column(Modifier.fillMaxWidth().graphicsLayer {
                    val t=(calm.value/.75f).coerceIn(0f,1f)
                    alpha=(t*t*(3f-2f*t))*contentGate.value
                    translationY=(1f-t)*6.dp.toPx()
                }.verticalScroll(rememberScrollState()).padding(if(detached || growing)6.dp else 16.dp),verticalArrangement=Arrangement.spacedBy(if(detached || growing)0.dp else 8.dp)) {
                    content(popupBackdrop)
                }
            }
        }
    }
}
