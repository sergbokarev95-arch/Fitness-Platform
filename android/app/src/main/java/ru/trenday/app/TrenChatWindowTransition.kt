package ru.trenday.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import android.view.animation.PathInterpolator
import android.view.inputmethod.InputMethodManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils

/** Geometry in window pixels; independent of Android drawing and Compose. */
internal data class ChatWindowRect(val left:Float,val top:Float,val right:Float,val bottom:Float){
    fun isInside(width:Int,height:Int)=left>=0f&&top>=0f&&right<=width&&bottom<=height&&right>left&&bottom>top
    fun expanded(width:Int,height:Int,progress:Float):ChatWindowRect{
        val p=progress.coerceIn(0f,1f)
        fun mix(a:Float,b:Float)=a+(b-a)*p
        return ChatWindowRect(mix(left,0f),mix(top,0f),mix(right,width.toFloat()),mix(bottom,height.toFloat()))
    }
}

internal enum class FloatingRoute(val glyph:String,val label:String){
    CHAT("chat","Чат"), REQUESTS("requests","Заявки")
}

/** Window-owned visual-only overlay. No Compose animation, snapshots, clipping,
 * backdrop capture, or second live screen. The normal route changes under it. */
internal class TrenChatWindowTransition(private val host:View){
    private val anchors=mutableMapOf<FloatingRoute,ChatWindowRect>()
    private var cover:Cover?=null
    private var animator:ValueAnimator?=null
    private var generation=0
    val running:Boolean get()=cover!=null

    fun measure(route:FloatingRoute,left:Float,top:Float,right:Float,bottom:Float){
        val origin=IntArray(2)
        host.getLocationInWindow(origin)
        val rect=ChatWindowRect(left-origin[0],top-origin[1],right-origin[0],bottom-origin[1])
        if(rect.isInside(host.width,host.height))anchors[route]=rect
    }

    fun reset(){
        cancelMotion()
        anchors.clear()
    }

    fun cancelMotion(){
        generation++
        val old=animator
        animator=null
        old?.cancel()
        cover?.let{host.overlay.remove(it)}
        cover=null
    }

    private fun finish(){
        cover?.let{host.overlay.remove(it)}
        cover=null
        animator=null
    }

    private fun begin(route:FloatingRoute,bg:Int,surface:Int,ink:Int,opening:Boolean,swap:()->Unit):Cover?{
        if(running)return null
        val source=anchors[route]?.takeIf{it.isInside(host.width,host.height)}
        if(source==null||!host.isAttachedToWindow||!ValueAnimator.areAnimatorsEnabled()){
            swap()
            return null
        }
        generation++
        val shape=Cover(route,source,bg,surface,ink,host.resources.displayMetrics.density)
        shape.setBounds(0,0,host.width,host.height)
        shape.progress=if(opening)0f else 1f
        shape.coverage=if(opening)1f else 0f
        try{
            host.overlay.add(shape)
        }catch(e:RuntimeException){
            swap()
            return null
        }
        cover=shape
        return shape
    }

    private fun animate(duration:Long,update:(Float)->Unit,done:()->Unit){
        val flight=generation
        val anim=ValueAnimator.ofFloat(0f,1f).apply{
            this.duration=duration
            interpolator=PathInterpolator(.2f,.75f,.2f,1f)
            addUpdateListener{
                if(flight==generation){
                    update(it.animatedValue as Float)
                    cover?.invalidateSelf()
                }
            }
            addListener(object:AnimatorListenerAdapter(){
                override fun onAnimationEnd(animation:Animator){
                    if(flight==generation){
                        animator=null
                        done()
                    }
                }
            })
        }
        animator=anim
        anim.start()
    }

    private fun afterRouteDraw(done:()->Unit){
        val flight=generation
        host.postOnAnimation{
            host.postOnAnimation{
                if(flight==generation&&cover!=null)done()
            }
        }
    }

    fun open(route:FloatingRoute,bg:Int,surface:Int,ink:Int,swap:()->Unit){
        val shape=begin(route,bg,surface,ink,true,swap)?:return
        animate(260,{shape.progress=it}){
            swap()
            afterRouteDraw{animate(110,{shape.coverage=1f-it}){finish()}}
        }
    }

    fun close(route:FloatingRoute,bg:Int,surface:Int,ink:Int,swap:()->Unit){
        if(running)return
        host.context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(host.windowToken,0)
        val shape=begin(route,bg,surface,ink,false,swap)?:return
        animate(100,{shape.coverage=it}){
            swap()
            afterRouteDraw{
                anchors[route]?.takeIf{it.isInside(host.width,host.height)}?.let{shape.source=it}
                animate(260,{shape.progress=1f-it}){finish()}
            }
        }
    }

    private class Cover(route:FloatingRoute,var source:ChatWindowRect,val bg:Int,val surface:Int,val ink:Int,val density:Float):Drawable(){
        var progress=0f
        var coverage=1f
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect=RectF()
        private val glyph=Path().apply{
            if(route==FloatingRoute.CHAT){
                moveTo(21f,11.5f);cubicTo(21f,16.2f,17.2f,20f,12.5f,20f)
                lineTo(6f,20f);lineTo(3f,22f);lineTo(4.2f,17f)
                cubicTo(1f,13f,3.8f,3f,12.5f,3f)
                cubicTo(17.2f,3f,21f,6.8f,21f,11.5f);close()
                moveTo(8f,11.5f);lineTo(16f,11.5f)
            }else{
                addRoundRect(5f,4f,19f,21f,3f,3f,Path.Direction.CW)
                moveTo(9f,4f);lineTo(9f,3f);lineTo(15f,3f);lineTo(15f,4f)
                for(y in listOf(10f,15f)){
                    moveTo(9f,y);lineTo(10f,y+1f);lineTo(12f,y-1f)
                    moveTo(14f,y);lineTo(16f,y)
                }
            }
        }
        override fun draw(canvas:Canvas){
            val p=progress.coerceIn(0f,1f)
            val frame=source.expanded(bounds.width(),bounds.height(),p)
            rect.set(frame.left,frame.top,frame.right,frame.bottom)
            val radius=(source.right-source.left)*.5f*(1f-p)
            paint.style=Paint.Style.FILL
            paint.color=ColorUtils.blendARGB(surface,bg,p)
            paint.alpha=(coverage.coerceIn(0f,1f)*255).toInt()
            canvas.drawRoundRect(rect,radius,radius,paint)
            val iconAlpha=(1f-p*4f).coerceIn(0f,1f)*coverage
            if(iconAlpha>0f){
                val size=26f*density
                val save=canvas.save()
                canvas.translate(rect.centerX()-size/2,rect.centerY()-size/2)
                canvas.scale(size/24f,size/24f)
                paint.style=Paint.Style.STROKE
                paint.strokeWidth=1.7f
                paint.strokeCap=Paint.Cap.ROUND
                paint.strokeJoin=Paint.Join.ROUND
                paint.color=ink
                paint.alpha=(iconAlpha*255).toInt()
                canvas.drawPath(glyph,paint)
                canvas.restoreToCount(save)
            }
        }
        override fun setAlpha(alpha:Int){coverage=alpha/255f;invalidateSelf()}
        override fun setColorFilter(colorFilter:ColorFilter?){paint.colorFilter=colorFilter}
        @Deprecated("Deprecated in Android")
        override fun getOpacity()=PixelFormat.TRANSLUCENT
    }
}

internal val LocalChatWindowTransition=staticCompositionLocalOf<TrenChatWindowTransition?>{null}

@Composable
internal fun ChatTransitionLifetime(groupId:String?,token:String){
    val transition=LocalChatWindowTransition.current
    DisposableEffect(transition,groupId,token){
        onDispose{transition?.reset()}
    }
}

@Composable
internal fun TrenFloatingRouteButton(route:FloatingRoute,bg:Color,surface:Color,ink:Color,onOpen:()->Unit){
    val transition=LocalChatWindowTransition.current
    TrenGlassIconButton(onClick={
        if(transition!=null)transition.open(route,bg.toArgb(),surface.toArgb(),ink.toArgb(),onOpen) else onOpen()
    },modifier=Modifier.size(52.dp).onGloballyPositioned{
        val r=it.boundsInWindow()
        transition?.measure(route,r.left,r.top,r.right,r.bottom)
    }.semantics{contentDescription=route.label}){
        TrenDockGlyph(route.glyph,MaterialTheme.colorScheme.onSurface,Modifier.size(26.dp))
    }
}
