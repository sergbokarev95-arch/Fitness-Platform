package dev.appleuikit.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlin.math.floor

// Dialog curve from Liquid Glass UI glass-dialog.tsx (MIT).
// Compose interpolation of the published samples.
private val dialogSamples = floatArrayOf(0f,.094f,.303f,.54f,.752f,.914f,1.02f,1.076f,1.094f,1.089f,1.07f,1.048f,1.027f,1.011f,1f,.993f,.991f,.991f,.993f,.995f,1f)
private val dialogEntrance = Easing { fraction ->
    val at = fraction.coerceIn(0f,1f)*(dialogSamples.size-1)
    val index=floor(at).toInt().coerceIn(0,dialogSamples.lastIndex)
    val next=(index+1).coerceAtMost(dialogSamples.lastIndex)
    dialogSamples[index]+(dialogSamples[next]-dialogSamples[index])*(at-index)
}
private val closeEase=CubicBezierEasing(.23f,1f,.32f,1f)
/** Shared with native Dialog windows that must retain OS focus/lifecycle. */
fun hybridDialogOpenSpec(durationScale:Float=.67f)=tween<Float>((540*durationScale).toInt().coerceAtLeast(1),easing=dialogEntrance)
fun hybridDialogCloseSpec(durationScale:Float=.67f)=tween<Float>((220*durationScale).toInt().coerceAtLeast(1),easing=closeEase)
private val menuEase=CubicBezierEasing(.32f,.08f,.2f,1f)

enum class HybridPresentation { Dialog, Popover, PopoverAbove, PopoverCenter, Select, Dropdown, Menu, Morph, BottomSheet, Fullscreen, SlidePage;
    val isCompactPopover: Boolean get() = this==Popover || this==PopoverAbove || this==PopoverCenter || this==Select || this==Dropdown || this==Menu
}

/**
 * Native motion adapter, using the existing independent Backdrop layers.
 * An anchored menu grows from the measured source and returns to it; a dialog
 * retains the centered Rise curve. The menu is an approximation of Morph,
 * not a port of its WebGL metaball shader.
 *
 * Keep composed even when closed until the exit motion actually completes.
 */
@Composable
fun HybridGlassPopup(
    visible:Boolean,
    anchor:Rect?,
    backdrop:LayerBackdrop,
    theme:GlassTheme,
    onDismiss:()->Unit,
    presentation:HybridPresentation=if(anchor==null) HybridPresentation.Dialog else HybridPresentation.Morph,
    durationScale:Float=1f,
    onClosed:()->Unit={},
    content:@Composable ColumnScope.(LayerBackdrop)->Unit
) {
    if(presentation.isCompactPopover) {
        HybridCompactPopover(visible,anchor,backdrop,theme,onDismiss,presentation,durationScale,onClosed,content)
        return
    }
    val progress=remember { Animatable(0f) }
    val popupBackdrop=rememberLayerBackdrop()
    val fixedTheme=theme.copy(blur=6f,depth=12f)
    var rootSize by remember { mutableStateOf(IntSize.Zero) }
    val running by remember { derivedStateOf { progress.value > .001f } }
    val fromAnchor=(presentation==HybridPresentation.Morph || presentation==HybridPresentation.Fullscreen) && anchor!=null && anchor.width>0f && anchor.height>0f
    val isPage=presentation==HybridPresentation.Fullscreen || presentation==HybridPresentation.SlidePage
    val isSheet=presentation==HybridPresentation.BottomSheet
    val density=LocalDensity.current
    val margin=with(density){16.dp.toPx()}
    val bottomInset=WindowInsets.navigationBars.getBottom(density).toFloat()
    LaunchedEffect(visible,presentation,durationScale) {
        val openMs=when(presentation) {
            HybridPresentation.Dialog -> 540
            HybridPresentation.Popover, HybridPresentation.PopoverAbove, HybridPresentation.PopoverCenter, HybridPresentation.Select, HybridPresentation.Dropdown, HybridPresentation.Menu, HybridPresentation.Morph -> 520
            HybridPresentation.BottomSheet -> 420
            HybridPresentation.Fullscreen -> 560
            HybridPresentation.SlidePage -> 400
        }
        val closeMs=when(presentation) {
            HybridPresentation.Dialog -> 220
            HybridPresentation.Popover, HybridPresentation.PopoverAbove, HybridPresentation.PopoverCenter, HybridPresentation.Select, HybridPresentation.Dropdown, HybridPresentation.Menu, HybridPresentation.Morph -> 360
            HybridPresentation.BottomSheet -> 300
            HybridPresentation.Fullscreen -> 380
            HybridPresentation.SlidePage -> 320
        }
        val ease=if(presentation==HybridPresentation.Dialog)dialogEntrance else menuEase
        if(visible) progress.animateTo(1f, if(presentation==HybridPresentation.Dialog) hybridDialogOpenSpec(durationScale) else tween((openMs*durationScale).toInt().coerceAtLeast(1),easing=ease))
        else progress.animateTo(0f,if(presentation==HybridPresentation.Dialog) hybridDialogCloseSpec(durationScale) else tween((closeMs*durationScale).toInt().coerceAtLeast(1),easing=if(fromAnchor)menuEase else closeEase))
    }
    if(!visible && !running)return
    BoxWithConstraints(Modifier.fillMaxSize().onSizeChanged{rootSize=it},contentAlignment=Alignment.Center) {
        val availableHeight=(maxHeight-64.dp).coerceAtLeast(120.dp)
        Box(Modifier.matchParentSize().graphicsLayer{alpha=progress.value.coerceIn(0f,1f)}
            .background(theme.scrim)
            .clickable(interactionSource=null,indication=null,onClick=onDismiss))
        val frame=if(isPage) Modifier.fillMaxSize() else Modifier.padding(horizontal=if(isSheet)12.dp else 24.dp).widthIn(max=420.dp).fillMaxWidth()
        Box(frame) {
            val shape=if(isPage) RoundedCornerShape(0.dp) else RoundedCornerShape(26.dp)
            val layout=if(isPage) Modifier.fillMaxSize() else Modifier.fillMaxWidth().heightIn(max=availableHeight)
            Box(layout.graphicsLayer {
                val t=progress.value
                val clamped=t.coerceIn(0f,1f)
                val rootW=rootSize.width.toFloat()
                val rootH=rootSize.height.toFloat()
                val cx=rootW/2f
                val cy=rootH/2f
                if(fromAnchor && anchor!=null && size.width>0f && size.height>0f && rootW>0f && rootH>0f) {
                    val initialX=(anchor.width/size.width).coerceIn(.05f,1f)
                    val initialY=(anchor.height/size.height).coerceIn(.05f,1f)
                    scaleX=initialX+(1f-initialX)*clamped
                    scaleY=initialY+(1f-initialY)*clamped
                    translationX=(anchor.center.x-cx)*(1f-clamped)
                    translationY=(anchor.center.y-cy)*(1f-clamped)
                    alpha=(clamped*12f).coerceIn(0f,1f)
                    // The fullscreen destination starts as a rounded source-sized surface.
                    // Only the moving page is clipped; optical menu shadows remain untouched.
                    if(isPage && clamped<.999f) {
                        this.shape=RoundedCornerShape(percent=((1f-clamped)*50f).toInt())
                        clip=true
                    } else { clip=false }
                } else if(isSheet && rootH>0f) {
                    val end=(rootH-size.height)/2f-margin-bottomInset
                    translationY=end+(size.height+margin+bottomInset)*(1f-clamped)
                } else if(presentation==HybridPresentation.SlidePage) {
                    translationX=size.width*(1f-clamped)
                } else {
                    scaleX=.92f+.08f*t
                    scaleY=scaleX
                    alpha=(clamped/.33f).coerceIn(0f,1f)
                }
            }.pointerInput(Unit){detectTapGestures{} }) {
                // A page is an opaque destination, never a giant live optical layer.
                // All glass overlays retain the existing independent Backdrop recording.
                Box(Modifier.matchParentSize().layerBackdrop(popupBackdrop).then(
                    if(isPage) Modifier.background(theme.background)
                    else Modifier.frostedPopupSurface(backdrop,fixedTheme,shape)
                ))
                val safety=if(isPage) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier
                Column(Modifier.fillMaxWidth().then(safety).graphicsLayer {
                    alpha=if(fromAnchor)((progress.value-.24f)/.58f).coerceIn(0f,1f)
                    else (progress.value/.40f).coerceIn(0f,1f)
                }.verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                    content(popupBackdrop)
                }
            }
        }
    }
}
