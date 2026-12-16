package ru.trenday.app

import android.os.Build
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.compositeOver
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
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.catalog.components.LiquidButton
import dev.appleuikit.glass.GlassSegments
import dev.appleuikit.glass.GlassSlider
import dev.appleuikit.glass.GlassSwitch
import kotlin.math.roundToInt

/** All action sizes use the approved capsule and press motion, including dialogs and icons.
 * An independent static layer is safe when the control has no shell backdrop. */
@Composable
internal fun TrenGlassAction(
    onClick:()->Unit,
    modifier:Modifier=Modifier,
    enabled:Boolean=true,
    primary:Boolean=false,
    danger:Boolean=false,
    compact:Boolean=false,
    contentPadding:PaddingValues=PaddingValues(horizontal=12.dp,vertical=8.dp),
    minHeight:Dp=TrenDesignTokens.glassControlHeight.dp,
    content:@Composable RowScope.()->Unit
){
    val theme=LocalTrenGlassTheme.current
    val scheme=MaterialTheme.colorScheme
    val shared=LocalTrenControlBackdrop.current
    val own=rememberLayerBackdrop()
    val base=theme.card
    val tint=androidx.compose.ui.graphics.lerp(theme.accent,Color.Black,.14f)
    val wash=if(theme.dark) Color.White.copy(alpha=.12f) else Color.Black.copy(alpha=.065f)
    val rim=if(theme.dark) Color.White.copy(alpha=.23f) else Color(0xFF82838C).copy(alpha=.24f)
    val ink=when{danger->scheme.error;primary->Color.White;compact->scheme.primary;else->theme.text}
    Box(modifier,contentAlignment=Alignment.Center,propagateMinConstraints=true){
        if(enabled && theme.enabled && Build.VERSION.SDK_INT>=33){
            if(shared==null)Box(Modifier.matchParentSize().layerBackdrop(own).background(base,CircleShape))
            CompositionLocalProvider(LocalContentColor provides ink){
                ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(color=ink)){
                    LiquidButton(onClick=onClick,backdrop=shared?:own,
                        modifier=Modifier.border(.65.dp,rim,CircleShape),
                        tint=if(primary)tint else Color.Unspecified,tintOpacity=.94f,
                        surfaceColor=if(primary)Color.Unspecified else wash,
                        opticalBlur=theme.blur*.5f,opticalDepth=theme.depth*24f/22f,
                        minHeight=minHeight,contentPadding=contentPadding,adaptiveHeight=true,content=content)
                }
            }
        }else{
            Surface(onClick=onClick,enabled=enabled,shape=CircleShape,
                color=if(primary&&enabled)tint else wash.compositeOver(base),
                contentColor=(if(enabled)ink else theme.text).copy(alpha=if(enabled)1f else .38f),border=BorderStroke(.65.dp,rim)){
                Row(Modifier.heightIn(min=minHeight).padding(contentPadding),
                    horizontalArrangement=Arrangement.spacedBy(6.dp,Alignment.CenterHorizontally),
                    verticalAlignment=Alignment.CenterVertically){
                    val color=LocalContentColor.current
                    ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(color=color)){content()}
                }
            }
        }
    }
}

@Composable
internal fun TrenTextButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
    contentPadding:PaddingValues=PaddingValues(horizontal=12.dp,vertical=6.dp),
    content:@Composable RowScope.()->Unit){
    TrenGlassAction(onClick=onClick,modifier=modifier,enabled=enabled,compact=true,
        contentPadding=contentPadding,minHeight=40.dp,content=content)
}

@Composable
internal fun TrenGlassIconButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,content:@Composable RowScope.()->Unit){
    TrenGlassAction(onClick=onClick,modifier=modifier,enabled=enabled,contentPadding=PaddingValues(0.dp),
        minHeight=TrenDesignTokens.iconHit.dp,content=content)
}

@Composable
internal fun TrenIconButton(drawable:Int,label:String,onClick:()->Unit,enabled:Boolean=true){
    TrenGlassIconButton(onClick=onClick,enabled=enabled,modifier=Modifier.size(TrenDesignTokens.iconHit.dp)
        .semantics{contentDescription=label}){
        Icon(painterResource(drawable),contentDescription=null,
            tint=MaterialTheme.colorScheme.onSurface.copy(alpha=if(enabled)1f else .38f),modifier=Modifier.size(TrenDesignTokens.iconSize.dp))
    }
}

/** Real horizontal kit drag; semantics provide keyboard/accessibility activation, not a touch overlay. */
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
        if(enabled && theme.enabled && Build.VERSION.SDK_INT>=33){
            if(source==null)Box(Modifier.matchParentSize().layerBackdrop(ownSource).background(theme.card,CircleShape))
            Box(Modifier.clearAndSetSemantics {
                contentDescription=label
                role=Role.Switch
                toggleableState=if(checked)ToggleableState.On else ToggleableState.Off
                onClick { onCheckedChange(!checked);true }
            }){
                GlassSwitch(checked,theme.copy(dark=dark),source?:ownSource,onCheckedChange)
            }
        }else{
            val x by animateDpAsState((if(checked)width-thumbWidth-inset else inset).dp,tween(160),label="glass switch")
            val track=if(checked)Color(if(dark)0xFF30D158 else 0xFF34C759)
                else Color(if(dark)TrenDesignTokens.nightSwitchOff else TrenDesignTokens.daySwitchOff)
            Box(Modifier.size(width.dp,height.dp).background(track.copy(alpha=if(enabled)1f else .50f),CircleShape)){
                Box(Modifier.align(Alignment.CenterStart).offset(x=x).size(thumbWidth.dp,thumbHeight.dp)
                    .shadow(1.dp,CircleShape).background(Color.White.copy(alpha=if(enabled)1f else .75f),CircleShape))
            }
            Box(Modifier.matchParentSize().semantics{contentDescription=label}
                .toggleable(value=checked,enabled=enabled,role=Role.Switch,interactionSource=interaction,
                    indication=null,onValueChange=onCheckedChange))
        }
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
            val ownSource=rememberLayerBackdrop()
            Box(Modifier.fillMaxWidth()){
                if(backdrop==null)Box(Modifier.matchParentSize().layerBackdrop(ownSource).background(theme.card,CircleShape))
                GlassSegments(labels,selectedIndex,theme,backdrop?:ownSource){index->
                    if(latestEnabled&&index in labels.indices)latestSelect(index)
                }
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
    TrenGlassAction(onClick=onClick,modifier=Modifier.fillMaxWidth(),enabled=enabled,danger=danger,primary=primary){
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
    val ownSource=rememberLayerBackdrop()
    Text("Размытие: $value dp",fontSize=14.sp,fontWeight=FontWeight.Medium)
    if(theme.enabled && Build.VERSION.SDK_INT>=33){
        Box(Modifier.fillMaxWidth().semantics{
            contentDescription="Размытие стекла"
            progressBarRangeInfo=ProgressBarRangeInfo(value.toFloat(),0f..max.toFloat(),max-1)
            setProgress{target->onChange(TrenGlassAppearance.normalize(target.roundToInt()));true}
        }){
            if(backdrop==null)Box(Modifier.matchParentSize().layerBackdrop(ownSource).background(theme.card))
            GlassSlider(value.toFloat()/max,backdrop?:ownSource,theme,update)
        }
    }else{
        Slider(value=value.toFloat(),onValueChange={onChange(TrenGlassAppearance.normalize(it.roundToInt()))},
            valueRange=0f..max.toFloat(),steps=max-1,
            modifier=Modifier.fillMaxWidth().semantics{contentDescription="Размытие стекла"})
    }
}
