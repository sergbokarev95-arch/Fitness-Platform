package ru.trenday.app

import android.os.Build
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.appleuikit.glass.GlassButton
import dev.appleuikit.glass.GlassButtonStyle
import dev.appleuikit.glass.GlassSegments
import dev.appleuikit.glass.GlassSlider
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

@Composable
internal fun TrenSwitch(checked:Boolean,dark:Boolean,onCheckedChange:(Boolean)->Unit,enabled:Boolean=true,label:String="Тёмная тема"){
    val width=TrenDesignTokens.switchWidth
    val height=TrenDesignTokens.switchHeight
    val knob=TrenDesignTokens.switchKnob
    val inset=(height-knob)/2
    val x by animateDpAsState((if(checked)width-knob-inset else inset).dp,tween(160),label="theme switch")
    val track=if(checked)MaterialTheme.colorScheme.primaryContainer
        else Color(if(dark)TrenDesignTokens.nightSwitchOff else TrenDesignTokens.daySwitchOff)
    Box(Modifier.width(width.dp).height(TrenDesignTokens.iconHit.dp)
        .semantics{contentDescription=label}.toggleable(checked,enabled=enabled,role=Role.Switch,onValueChange=onCheckedChange),
        contentAlignment=Alignment.Center){
        Box(Modifier.size(width.dp,height.dp).background(track,CircleShape)){
            Box(Modifier.align(Alignment.CenterStart).offset(x=x).size(knob.dp)
                .shadow(1.dp,CircleShape).background(Color.White,CircleShape))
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
    val backdrop=LocalTrenControlBackdrop.current
    val theme=LocalTrenGlassTheme.current
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(6.dp)){
        if(LocalDensity.current.fontScale<=1.15f){
            val source=backdrop?:rememberLayerBackdrop()
            GlassSegments(options.map{it.second},options.indexOfFirst{it.first==mode}.coerceAtLeast(0),
                theme.copy(dark=dark,enabled=backdrop!=null),source){index->onChange(options[index].first)}
        }else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(5.dp)){
            for((value,label) in options){
                val chosen=mode==value
                Surface(onClick={onChange(value)},modifier=Modifier.weight(1f).heightIn(min=44.dp)
                    .semantics{selected=chosen},shape=RoundedCornerShape(TrenDesignTokens.buttonRadius.dp),
                    color=if(chosen)scheme.primaryContainer else scheme.surfaceVariant,
                    contentColor=if(chosen)scheme.onPrimaryContainer else scheme.onSurface){
                    Box(Modifier.padding(horizontal=2.dp,vertical=8.dp),contentAlignment=Alignment.Center){
                        Text(label,fontSize=12.sp,fontWeight=FontWeight.SemiBold,textAlign=TextAlign.Center,maxLines=1)
                    }
                }
            }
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
