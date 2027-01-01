package ru.trenday.app

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

internal fun chatOriginBounds(source:Rect,width:Float,height:Float,progress:Float):Rect{
    val p=progress.coerceIn(0f,1f)
    fun mix(a:Float,b:Float)=a+(b-a)*p
    return Rect(mix(source.left,0f),mix(source.top,0f),mix(source.right,width),mix(source.bottom,height))
}

/** Keep coroutine state machines out of the large NativeShell composable. */
@Composable
internal fun TrenChatMotionEffect(
    direction:Int,progress:Animatable<Float,AnimationVector1D>,cover:Animatable<Float,AnimationVector1D>,
    onOpen:()->Unit,onClose:()->Unit,onFinished:()->Unit
){
    LaunchedEffect(direction,progress,cover){
        if(direction==0)return@LaunchedEffect
        try{
            if(direction>0){
                progress.snapTo(0f)
                cover.snapTo(1f)
                progress.animateTo(1f,spring(dampingRatio=1f,stiffness=380f,visibilityThreshold=.002f))
                // Swap the route only under the fully opaque cover.
                onOpen()
                withFrameNanos{}
                cover.animateTo(0f,tween(120))
            }else{
                progress.snapTo(1f)
                cover.snapTo(0f)
                cover.animateTo(1f,tween(100))
                onClose()
                withFrameNanos{}
                progress.animateTo(0f,spring(dampingRatio=1f,stiffness=380f,visibilityThreshold=.002f))
            }
        }finally{
            onFinished()
        }
    }
}

/** A temporary opaque shape, not a second live page. No content clipping,
 * graphics layers, backdrop capture, or transform on the real chat. */
@Composable
internal fun TrenChatOriginCover(
    anchor:Rect,progress:State<Float>,cover:State<Float>,bg:Color,surface:Color,ink:Color,modifier:Modifier
){
    Canvas(modifier.pointerInput(Unit){
        awaitPointerEventScope{
            while(true)awaitPointerEvent(PointerEventPass.Initial).changes.forEach{it.consume()}
        }
    }){
        val p=progress.value.coerceIn(0f,1f)
        val a=cover.value.coerceIn(0f,1f)
        val rect=chatOriginBounds(anchor,size.width,size.height,p)
        val radius=anchor.width/2*(1-p)
        val fill=lerp(surface,bg,p).copy(alpha=a)
        drawRoundRect(fill,topLeft=rect.topLeft,size=rect.size,cornerRadius=CornerRadius(radius,radius))
        val iconAlpha=(1-p*4f).coerceIn(0f,1f)*a
        if(iconAlpha>0f){
            val iconSize=26.dp.toPx()
            val origin=rect.center-Offset(iconSize/2,iconSize/2)
            drawTrenChatGlyph(ink.copy(alpha=iconAlpha),iconSize/24f,origin)
        }
    }
}
