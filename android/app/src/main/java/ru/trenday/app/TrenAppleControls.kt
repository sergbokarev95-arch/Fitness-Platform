package ru.trenday.app

import android.os.Build
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import dev.appleuikit.glass.GlassButton
import dev.appleuikit.glass.GlassButtonStyle
import dev.appleuikit.glass.GlassSegments
import dev.appleuikit.glass.GlassSlider
import dev.appleuikit.glass.GlassSwitch
import kotlin.math.roundToInt

/** TrenDay's own Apple-inspired controls; geometry and icon paths shared with PWA. */
@Composable
internal fun TrenIconButton(drawable:Int,label:String,onClick:()->Unit,enabled:Boolean=true){
    Surface(onClick=onClick,enabled=enabled,modifier=Modifier.size(TrenDesignTokens.iconHit.dp)
        .semantics{contentDescription=label},shape=CircleShape,
        color=MaterialTheme.colorScheme.surface){
        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center){
            Icon(painterResource(drawable),contentDescription=null,
                tint=MaterialTheme.colorScheme.onSurface.copy(alpha=if(enabled)1f else .38f),modifier=Modifier.size(TrenDesignTokens.iconSize.dp))
        }
    }
}

/** Use kit switch visuals, but route changes through a real accessible toggleable.
 * The pinned kit's raw drag cancellation invokes onSelect; a scroll/cancel must
 * never change a request, work day or notification preference. The visual
 * receives only committed state, and its own gesture surface is covered. */
@Composable
internal fun TrenSwitch(checked:Boolean,dark:Boolean,onCheckedChange:(Boolean)->Unit,enabled:Boolean=true,label:String="Тёмная тема"){
    val width=TrenDesignTokens.glassSwitchWidth
    val height=TrenDesignTokens.glassSwitchHeight
    val thumbWidth=TrenDesignTokens.glassSwitchThumbWidth
    val thumbHeight=TrenDesignTokens.glassSwitchThumbHeight
    val inset=(height-thumbHeight)/2
    val theme=LocalTrenGlassTheme.current
    val source=LocalTrenControlBackdrop.current
    val ownSource=rememberLayerBackdrop()
    val interaction=remember{MutableInteractionSource()}
    Box(Modifier.size(width.dp,TrenDesignTokens.glassControlHeight.dp),contentAlignment=Alignment.Center){
        if(enabled && Build.VERSION.SDK_INT>=33){
            // A small independent static layer is safe inside a separate dialog window.
            if(source==null)Box(Modifier.matchParentSize().layerBackdrop(ownSource).background(theme.card))
            Box(Modifier.clearAndSetSemantics {}){
                GlassSwitch(checked,theme.copy(dark=dark),source?:ownSource){ /* visual only */ }
            }
        }else{
            val x by animateDpAsState((if(checked)width-thumbWidth-inset else inset).dp,tween(160),label="glass switch")
            val track=if(checked)Color(if(dark)0xFF30D158 else 0xFF34C759)
                else Color(if(dark)TrenDesignTokens.nightSwitchOff else TrenDesignTokens.daySwitchOff)
            Box(Modifier.size(width.dp,height.dp).background(track.copy(alpha=if(enabled)1f else .50f),CircleShape)){
                Box(Modifier.align(Alignment.CenterStart).offset(x=x).size(thumbWidth.dp,thumbHeight.dp)
                    .shadow(1.dp,CircleShape).background(Color.White.copy(alpha=if(enabled)1f else .75f),CircleShape))
            }
        }
        // Topmost sibling consumes actual touch; one callback, with keyboard/AT checked state.
        Box(Modifier.matchParentSize().semantics{contentDescription=label}
            .toggleable(value=checked,enabled=enabled,role=Role.Switch,interactionSource=interaction,
                indication=null,onValueChange=onCheckedChange))
    }
}

/** Kit segments for local options; accessible wrapping fallback during busy/large text. */
@Composable
internal fun TrenSegments(labels:List<String>,selectedIndex:Int,enabled:Boolean=true,onSelect:(Int)->Unit){
    require(labels.isNotEmpty())
    val theme=LocalTrenGlassTheme.current
    val backdrop=LocalTrenControlBackdrop.current
    val latestEnabled by rememberUpdatedState(enabled)
    val latestSelect by rememberUpdatedState(onSelect)
    BoxWithConstraints(Modifier.fillMaxWidth()){
        val slot=maxWidth/labels.size
        val fontScale=LocalDensity.current.fontScale
        val compact=enabled&&selectedIndex in labels.indices&&fontScale<=1.15f&&
            labels.all{it.length<=12}&&slot>=56.dp
        if(compact){
            val source=backdrop?:rememberLayerBackdrop()
            GlassSegments(labels,selectedIndex,theme.copy(enabled=backdrop!=null),source){index->
                if(latestEnabled&&index in labels.indices)latestSelect(index)
            }
        }else{
            val track=if(theme.dark)Color(0xFF343438) else Color(0xFFE6E6E9)
            val thumb=if(theme.dark)Color(0xFF57575D) else Color.White
            Row(Modifier.fillMaxWidth().selectableGroup().background(track,CircleShape).padding(3.dp),
                horizontalArrangement=Arrangement.spacedBy(2.dp)){
                labels.forEachIndexed{index,label->
                    val chosen=index==selectedIndex
                    Box(Modifier.weight(1f).heightIn(min=(TrenDesignTokens.glassSegmentHeight-6).dp)
                        .clip(CircleShape).background(if(chosen)thumb else Color.Transparent)
                        .selectable(selected=chosen,enabled=enabled,role=Role.Tab,onClick={if(latestEnabled)latestSelect(index)})
                        .padding(horizontal=4.dp,vertical=6.dp),contentAlignment=Alignment.Center){
                        Text(label,color=theme.text.copy(alpha=if(enabled)1f else .55f),fontSize=14.sp,
                            fontWeight=FontWeight.Medium,textAlign=TextAlign.Center)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ShellButton(label:String,onClick:()->Unit,enabled:Boolean=true,danger:Boolean=false,primary:Boolean=false){
    val backdrop=LocalTrenControlBackdrop.current
    val theme=LocalTrenGlassTheme.current
    // The pinned kit's LiquidButton has fixed height and no disabled API.
    // Preserve disabled semantics, danger contrast and wrapping for large text/long labels.
    if(enabled && !danger && backdrop!=null && LocalDensity.current.fontScale<=1.15f && label.length<=24){
        GlassButton(label,backdrop,theme,Modifier.fillMaxWidth(),
            if(primary)GlassButtonStyle.Primary else GlassButtonStyle.Neutral,onClick)
        return
    }
    val scheme=MaterialTheme.colorScheme
    val background=if(primary)scheme.primaryContainer else scheme.surfaceVariant
    val ink=when{danger->scheme.error;primary->scheme.onPrimaryContainer;else->scheme.onSurface}
    Button(onClick=onClick,enabled=enabled,modifier=Modifier.fillMaxWidth().heightIn(min=TrenDesignTokens.glassControlHeight.dp),
        shape=CircleShape,
        colors=ButtonDefaults.buttonColors(containerColor=background,contentColor=ink),
        elevation=null,contentPadding=PaddingValues(horizontal=10.dp,vertical=9.dp)){
        Text(label,fontWeight=FontWeight.SemiBold,fontSize=14.sp,textAlign=TextAlign.Center)
    }
}


internal object TrenThemeMode {
    fun normalize(mode:String?)=if(mode in listOf("light","dark","system"))mode!! else "dark"
    fun resolve(mode:String?,systemDark:Boolean)=when(normalize(mode)){
        "light"->false
        "system"->systemDark
        else->true
    }
}

@Composable
internal fun TrenThemePicker(mode:String,dark:Boolean,onChange:(String)->Unit){
    val scheme=MaterialTheme.colorScheme
    val options=listOf("light" to "День","dark" to "Ночь","system" to "Системная")
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
        TrenSegments(options.map{it.second},options.indexOfFirst{it.first==mode}.coerceAtLeast(0)){index->
            onChange(options[index].first)
        }
        Text(if(mode=="system")"Как в системе · "+(if(dark)"ночной" else "дневной")
            else if(dark)"Ночной режим" else "Дневной режим",
            fontSize=12.sp,color=scheme.onSurfaceVariant)
    }
}

/** Same 0–16dp range as the approved kit demo, accessibility progress adjustment included. */
@Composable
internal fun TrenGlassBlurSetting(blur:Int,onChange:(Int)->Unit){
    val max=TrenGlassAppearance.MAX_BLUR
    val value=TrenGlassAppearance.normalize(blur)
    val update:(Float)->Unit={onChange(TrenGlassAppearance.normalize((it*max).roundToInt()))}
    val backdrop=LocalTrenControlBackdrop.current
    val theme=LocalTrenGlassTheme.current
    Text("Размытие: $value dp",fontSize=14.sp,fontWeight=FontWeight.Medium)
    if(backdrop!=null && Build.VERSION.SDK_INT>=33){
        Box(Modifier.fillMaxWidth().semantics{
            contentDescription="Размытие стекла"
            progressBarRangeInfo=ProgressBarRangeInfo(value.toFloat(),0f..max.toFloat(),max-1)
            setProgress{target->onChange(TrenGlassAppearance.normalize(target.roundToInt()));true}
        }){
            GlassSlider(value.toFloat()/max,backdrop,theme,update)
        }
    }else{
        Slider(value=value.toFloat(),onValueChange={onChange(TrenGlassAppearance.normalize(it.roundToInt()))},
            valueRange=0f..max.toFloat(),steps=max-1,
            modifier=Modifier.fillMaxWidth().semantics{contentDescription="Размытие стекла"})
    }
}
