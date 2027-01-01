package ru.trenday.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import android.os.Build
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.appleuikit.glass.GlassDivider
import dev.appleuikit.glass.frostedHeader

internal fun chatOriginBounds(source:Rect,width:Float,height:Float,progress:Float):Rect{
    val p=progress.coerceIn(0f,1f)
    fun mix(a:Float,b:Float)=a+(b-a)*p
    return Rect(mix(source.left,0f),mix(source.top,0f),mix(source.right,width),mix(source.bottom,height))
}

/** Spatial transition: the chat is measured at its final size and clipped to
 * a rounded rectangle which grows from the real button's measured bounds.
 * No bitmap, text scaling, network dependency or extra navigation stack. */
@Composable
internal fun TrenChatOriginScreen(
    progress:State<Float>,anchor:Rect?,bg:Color,ink:Color,muted:Color,group:NativeGroup,token:String,
    foreground:Boolean,offline:Boolean,onReload:()->Unit,bottom:Dp,onClose:()->Unit,
    onUnread:(Int,Boolean)->Unit
){
    val p=progress.value.coerceIn(0f,1f)
    val density=LocalDensity.current
    val backdrop=rememberLayerBackdrop()
    var header by remember{mutableStateOf(0.dp)}
    val scroll=rememberLazyListState()
    fun smooth(a:Float,b:Float):Float{
        val t=((p-a)/(b-a)).coerceIn(0f,1f)
        return t*t*(3-2*t)
    }
    val contentAlpha=smooth(.15f,.8f)
    val seedAlpha=1f-smooth(.02f,.31f)
    BoxWithConstraints(Modifier.fillMaxSize()
        .then(if(p<.98f)Modifier.clearAndSetSemantics{} else Modifier)
        .pointerInput(p<.98f){
            awaitPointerEventScope{
                while(true){
                    val event=awaitPointerEvent(PointerEventPass.Initial)
                    if(p<.98f)event.changes.forEach{it.consume()}
                }
            }
        }){
        val w=with(density){maxWidth.toPx()}
        val h=with(density){maxHeight.toPx()}
        val fallback=with(density){52.dp.toPx()}
        val src=anchor?.takeIf{it.width>0&&it.height>0}?:Rect(with(density){18.dp.toPx()},h-fallback-with(density){88.dp.toPx()},with(density){18.dp.toPx()}+fallback,h-with(density){88.dp.toPx()})
        val rect=chatOriginBounds(src,w,h,p)
        val radius=src.width/2*(1-p)
        if(p<1f)Box(Modifier.matchParentSize().background(Color.Black.copy(alpha=.16f*smooth(0f,.82f))))
        Box(Modifier.matchParentSize().drawWithContent{
            if(p>=1f){drawContent()}else{
                val path=Path().apply{addRoundRect(RoundRect(rect,CornerRadius(radius,radius)))}
                clipPath(path){this@drawWithContent.drawContent()}
            }
        }.background(bg)){
            Box(Modifier.matchParentSize().graphicsLayer{alpha=contentAlpha}){
                Box(Modifier.matchParentSize().then(if(Build.VERSION.SDK_INT>=33)Modifier.layerBackdrop(backdrop) else Modifier)){
                    CompositionLocalProvider(LocalTrenControlBackdrop provides backdrop){
                        NativeChatPanel(token,group,foreground,offline,onReload,
                            Modifier.fillMaxSize().padding(horizontal=TrenDesignTokens.edge.dp),
                            bottom,scroll,top=header,onUnread=onUnread)
                    }
                }
                CompositionLocalProvider(LocalTrenControlBackdrop provides backdrop){
                    Column(Modifier.fillMaxWidth().onSizeChanged{header=with(density){it.height.toDp()}}
                        .frostedHeader(backdrop,LocalTrenGlassTheme.current).statusBarsPadding()){
                        Row(Modifier.fillMaxWidth().padding(horizontal=TrenDesignTokens.edge.dp,vertical=8.dp),
                            horizontalArrangement=Arrangement.spacedBy(9.dp),verticalAlignment=Alignment.CenterVertically){
                            TrenIconButton(R.drawable.ic_chevron_left,"Назад",onClose,enabled=p>=.98f)
                            Text(group.name,Modifier.weight(1f),color=ink,fontSize=TrenDesignTokens.typeBody.sp,fontWeight=FontWeight.Medium,maxLines=2)
                        }
                        GlassDivider(LocalTrenGlassTheme.current)
                        if(offline)Row(Modifier.fillMaxWidth().padding(horizontal=TrenDesignTokens.edge.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
                            Text("Нет соединения",Modifier.weight(1f),color=muted,fontSize=TrenDesignTokens.typeCaption.sp)
                            TrenTextButton(onClick=onReload){Text("Обновить")}
                        }
                    }
                }
            }
            if(seedAlpha>0f)Box(Modifier.offset(x=with(density){rect.center.x.toDp()-13.dp},y=with(density){rect.center.y.toDp()-13.dp})
                .size(26.dp).graphicsLayer{alpha=seedAlpha}){
                TrenDockGlyph("chat",ink,Modifier.fillMaxSize())
            }
        }
    }
}
