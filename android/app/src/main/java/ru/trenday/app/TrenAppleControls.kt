package ru.trenday.app

import android.os.Build
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.focus.onFocusChanged
import dev.appleuikit.glass.hybridDisclosureDuration
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.rotate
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
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.error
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
import com.kyant.backdrop.backdrops.rememberBackdrop
import dev.appleuikit.glass.GlassButton
import dev.appleuikit.glass.GlassButtonStyle
import dev.appleuikit.glass.GlassSegments
import dev.appleuikit.glass.GlassSlider
import dev.appleuikit.glass.GlassSwitch
import kotlin.math.roundToInt

internal val LocalTrenStandaloneAction = compositionLocalOf { false }
internal val LocalTrenCardContent = compositionLocalOf { false }

@Composable internal fun trenInsetFill()=Color(if(LocalTrenGlassTheme.current.dark)TrenDesignTokens.nightSurfaceHover else TrenDesignTokens.daySurfaceHover)
internal val LocalTrenDialogConfirmation = compositionLocalOf { false }

/** A thin adapter to the approved kit button. No second silhouette or motion layer. */
@Composable
internal fun TrenGlassAction(
    onClick:()->Unit,
    modifier:Modifier=Modifier,
    enabled:Boolean=true,
    primary:Boolean=false,
    danger:Boolean=false,
    compact:Boolean=false,
    glass:Boolean=false,
    selectionFill:Boolean=false,
    contentPadding:PaddingValues=PaddingValues(horizontal=12.dp,vertical=8.dp),
    minHeight:Dp=TrenDesignTokens.glassControlHeight.dp,
    content:@Composable RowScope.()->Unit
){
    val theme=LocalTrenGlassTheme.current
    val scheme=MaterialTheme.colorScheme
    val shared=LocalTrenControlBackdrop.current
    // Separate dialog windows have no shell backdrop. Draw a flat colour only into
    // the kit's optical sampling pass, not as a stationary sibling painted on screen.
    val emptySource=rememberLayerBackdrop()
    val ownSource=rememberBackdrop(emptySource){ _ -> drawRect(if(theme.popupControls)theme.popupFill else theme.card) }
    val useGlass=glass && !theme.popupControls
    val style=when {
        danger -> GlassButtonStyle.Destructive
        primary -> GlassButtonStyle.Primary
        theme.popupControls -> GlassButtonStyle.Quiet
        else -> GlassButtonStyle.Neutral
    }
    val ink=when {
        danger -> scheme.error
        primary -> Color.White
        compact&&!theme.popupControls -> scheme.primary
        else -> theme.text
    }
    GlassButton(backdrop=shared?:ownSource,theme=if(useGlass)theme else theme.copy(enabled=false),modifier=modifier,style=style,
        enabled=enabled,minHeight=minHeight,contentPadding=contentPadding,adaptiveHeight=true,
        contentColor=ink,staticFill=if(!enabled||selectionFill)trenInsetFill() else if(!useGlass&&!primary){
            if(theme.popupControls)Color.Unspecified else if(LocalTrenCardContent.current)trenInsetFill() else theme.card
        }else Color.Unspecified,onClick=onClick,content=content)
}

@Composable
internal fun TrenTextButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,
    contentPadding:PaddingValues=PaddingValues(horizontal=12.dp,vertical=6.dp),
    primary:Boolean=false,danger:Boolean=false,
    content:@Composable RowScope.()->Unit){
    val confirmation=LocalTrenDialogConfirmation.current
    val exit=LocalTrenPopupExit.current
    TrenGlassAction(onClick=if(confirmation&&exit!=null){{exit(onClick)}} else onClick,modifier=if(confirmation)modifier.fillMaxWidth() else modifier,enabled=enabled,compact=true,primary=primary,danger=danger,
        contentPadding=contentPadding,minHeight=if(confirmation)TrenDesignTokens.fieldHeight.dp else TrenDesignTokens.compactActionHeight.dp,content=content)
}

@Composable
internal fun TrenGlassIconButton(onClick:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true,content:@Composable RowScope.()->Unit){
    TrenGlassAction(onClick=onClick,modifier=modifier,enabled=enabled,glass=true,contentPadding=PaddingValues(0.dp),
        minHeight=TrenDesignTokens.iconHit.dp,content=content)
}

@Composable
internal fun TrenIconButton(drawable:Int,label:String,onClick:()->Unit,enabled:Boolean=true,hitSize:Dp=TrenDesignTokens.iconHit.dp){
    TrenGlassIconButton(onClick=onClick,enabled=enabled,modifier=Modifier.size(hitSize)
        .semantics{contentDescription=label}){
        Icon(painterResource(drawable),contentDescription=null,
            tint=MaterialTheme.colorScheme.onSurface.copy(alpha=if(enabled)1f else .38f),modifier=Modifier.size(TrenDesignTokens.iconSize.dp))
    }
}

/** Real horizontal kit drag; semantics provide keyboard/accessibility activation, not a touch overlay. */
@Composable
internal fun TrenSwitch(checked:Boolean,dark:Boolean,onCheckedChange:(Boolean)->Unit,enabled:Boolean=true,label:String="Тёмная тема"){
    val view=androidx.compose.ui.platform.LocalView.current
    val change:(Boolean)->Unit={ next->
        if(enabled && next!=checked){
            view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            onCheckedChange(next)
        }
    }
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
                onClick { change(!checked);true }
            }){
                GlassSwitch(checked,theme.copy(dark=dark),source?:ownSource,change)
            }
        }else{
            val x by animateDpAsState((if(checked)width-thumbWidth-inset else inset).dp,tween(160),label="glass switch")
            val track=if(checked)theme.accent else theme.controlTrack
            Box(Modifier.size(width.dp,height.dp).background(track.copy(alpha=if(enabled)1f else .50f),CircleShape)){
                Box(Modifier.align(Alignment.CenterStart).offset(x=x).size(thumbWidth.dp,thumbHeight.dp)
                    .shadow(1.dp,CircleShape).background(Color.White.copy(alpha=if(enabled)1f else .75f),CircleShape))
            }
            Box(Modifier.matchParentSize().semantics{contentDescription=label}
                .toggleable(value=checked,enabled=enabled,role=Role.Switch,interactionSource=interaction,
                    indication=null,onValueChange=change))
        }
    }
}

/** Kit segments for local options; accessible wrapping fallback during busy/large text. */
@Composable
internal fun TrenSegments(labels:List<String>,selectedIndex:Int,enabled:Boolean=true,onSelect:(Int)->Unit){
    require(labels.isNotEmpty())
    val theme=LocalTrenGlassTheme.current
    val backdrop=LocalTrenControlBackdrop.current
    val hapticView=androidx.compose.ui.platform.LocalView.current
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
            val track=theme.segmentTrack
            val thumb=theme.segmentThumb
            Row(Modifier.fillMaxWidth().selectableGroup().background(track,CircleShape).padding(3.dp),
                horizontalArrangement=Arrangement.spacedBy(2.dp)){
                labels.forEachIndexed{index,label->
                    val chosen=index==selectedIndex
                    Box(Modifier.weight(1f).heightIn(min=(TrenDesignTokens.glassSegmentHeight-6).dp)
                        .clip(CircleShape).background(if(chosen)thumb else Color.Transparent)
                        .selectable(selected=chosen,enabled=enabled,role=Role.Tab,onClick={
                                if(latestEnabled){
                                    if(!chosen)hapticView.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                    latestSelect(index)
                                }
                            })
                        .padding(horizontal=4.dp,vertical=6.dp),contentAlignment=Alignment.Center){
                        Text(label,color=if(enabled&&chosen)theme.text else theme.muted,fontSize=TrenDesignTokens.typeCaption.sp,
                            fontWeight=FontWeight.Medium,textAlign=TextAlign.Center)
                    }
                }
            }
        }
    }
}

/** Shared rounded input surface; system keyboard, selection and accessibility stay native. */
@Composable
internal fun TrenFormField(
    value:String,onValueChange:(String)->Unit,modifier:Modifier=Modifier,
    enabled:Boolean=true,label:(@Composable ()->Unit)?=null,placeholder:(@Composable ()->Unit)?=null,
    singleLine:Boolean=false,minLines:Int=1,maxLines:Int=if(singleLine)1 else Int.MAX_VALUE,
    isError:Boolean=false,readOnly:Boolean=false,outlined:Boolean=true,shape:androidx.compose.ui.graphics.Shape=RoundedCornerShape(TrenDesignTokens.fieldRadius.dp),
    keyboardOptions:androidx.compose.foundation.text.KeyboardOptions=androidx.compose.foundation.text.KeyboardOptions.Default,
    visualTransformation:androidx.compose.ui.text.input.VisualTransformation=androidx.compose.ui.text.input.VisualTransformation.None
){
    val theme=LocalTrenGlassTheme.current
    val scheme=MaterialTheme.colorScheme
    val ink=if(enabled)theme.text else theme.muted
    var focused by remember{mutableStateOf(false)}
    androidx.compose.foundation.text.BasicTextField(
        value=value,onValueChange=onValueChange,enabled=enabled,readOnly=readOnly,
        singleLine=singleLine,minLines=minLines,maxLines=maxLines,
        keyboardOptions=keyboardOptions,visualTransformation=visualTransformation,
        textStyle=LocalTextStyle.current.copy(fontSize=TrenDesignTokens.typeBody.sp,lineHeight=24.sp,color=ink),
        cursorBrush=androidx.compose.ui.graphics.SolidColor(scheme.primary),
        modifier=modifier.fillMaxWidth().onFocusChanged{focused=it.isFocused}.then(if(isError)Modifier.semantics{error("Проверь значение")} else Modifier),
        decorationBox={inner->
            Column(Modifier.fillMaxWidth().heightIn(min=TrenDesignTokens.fieldHeight.dp)
                .background(if(outlined&&!readOnly)theme.fieldFill else theme.card,shape)
                .then(if(isError)Modifier.border(1.dp,scheme.error,shape) else if(outlined&&focused)Modifier.border(1.dp,theme.accent,shape) else if(outlined)Modifier.border(.8.dp,theme.separator,shape) else Modifier)
                .padding(horizontal=16.dp,vertical=4.dp),verticalArrangement=Arrangement.Center){
                if(label!=null&&(value.isNotEmpty()||placeholder!=null))
                    CompositionLocalProvider(LocalContentColor provides theme.muted){
                        ProvideTextStyle(LocalTextStyle.current.copy(fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=16.sp)){label()}
                    }
                Box(Modifier.fillMaxWidth()){
                    if(value.isEmpty()&&(placeholder!=null||label!=null))
                        CompositionLocalProvider(LocalContentColor provides theme.muted){
                            ProvideTextStyle(LocalTextStyle.current.copy(fontSize=TrenDesignTokens.typeBody.sp,lineHeight=24.sp)){(placeholder?:label)?.invoke()}
                        }
                    inner()
                }
            }
        }
    )
}

/** A page destination, not a centered action capsule. Whole row is tappable. */
@Composable
internal fun TrenNavigationRow(label:String,onClick:()->Unit,enabled:Boolean=true,subtitle:String?=null,grouped:Boolean=false,gridAligned:Boolean=false,trailingValues:List<String> = emptyList(),leadingIcon:Int?=null,trailingValue:String?=null){
    val theme=LocalTrenGlassTheme.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(if(grouped)0.dp else 18.dp)).background(theme.card)
        .clickable(interactionSource=null,indication=null,enabled=enabled,role=Role.Button,onClick=onClick)
        .heightIn(min=48.dp).padding(horizontal=16.dp,vertical=8.dp),
        horizontalArrangement=Arrangement.spacedBy(if(gridAligned)8.dp else 12.dp),verticalAlignment=Alignment.CenterVertically){
        if(leadingIcon!=null)Icon(painterResource(leadingIcon),null,Modifier.size(21.dp),tint=if(enabled)theme.accent else theme.muted)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(if(gridAligned)8.dp else 3.dp)){
            Text(label,color=if(enabled)theme.text else theme.muted,fontSize=TrenDesignTokens.typeBody.sp)
            if(trailingValues.isNotEmpty()){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    Text(subtitle.orEmpty(),Modifier.weight(1f),color=theme.muted,fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=18.sp)
                    Column(horizontalAlignment=Alignment.End,verticalArrangement=Arrangement.spacedBy(8.dp)){
                        trailingValues.forEach{Text(it,color=theme.muted,fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=18.sp,textAlign=TextAlign.End,softWrap=false)}
                    }
                }
            }else if(!subtitle.isNullOrBlank())Text(subtitle,color=theme.muted,fontSize=TrenDesignTokens.typeCaption.sp,lineHeight=18.sp)
        }
        if(!trailingValue.isNullOrBlank())Text(trailingValue,Modifier.widthIn(max=112.dp),fontSize=TrenDesignTokens.typeCaption.sp,color=theme.muted,textAlign=TextAlign.End)
        Icon(painterResource(R.drawable.ic_chevron_right),null,Modifier.size(18.dp),tint=theme.muted)
    }
}

/** Navigation rows share a single solid card; actions never occupy it. */
internal data class TrenDestination(val label:String,val onClick:()->Unit,val enabled:Boolean=true,val subtitle:String?=null)
@Composable
internal fun TrenNavigationGroup(vararg destinations:TrenDestination){
    DiaryGroup(destinations.toList()){d->TrenNavigationRow(d.label,d.onClick,d.enabled,d.subtitle,grouped=true,gridAligned=true)}
}
@Composable
internal fun TrenActionGroup(content:@Composable ColumnScope.()->Unit){
    CompositionLocalProvider(LocalTrenStandaloneAction provides true){
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp),content=content)
    }
}
@Composable
internal fun TrenDisclosureButton(label:String,expanded:Boolean,onClick:()->Unit,enabled:Boolean=true,modifier:Modifier=Modifier){
    val rotation by animateFloatAsState(if(expanded)-90f else 90f,tween(hybridDisclosureDuration()),label="Disclosure")
    TrenGlassAction(onClick=onClick,modifier=modifier.fillMaxWidth(),enabled=enabled){
        Text(label,Modifier.weight(1f),fontSize=TrenDesignTokens.typeBody.sp,textAlign=TextAlign.Start)
        Icon(painterResource(R.drawable.ic_chevron_right),null,Modifier.size(18.dp).rotate(rotation),tint=LocalTrenGlassTheme.current.muted)
    }
}
/** Selection is not a primary action. Keep its label and checkmark on a neutral surface. */
@Composable
internal fun TrenChoiceOption(label:String,selected:Boolean,onClick:()->Unit,enabled:Boolean=true,unread:Int=0,multiple:Boolean=false,grouped:Boolean=false,subtitle:String?=null){
    val theme=LocalTrenGlassTheme.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(if(grouped)0.dp else TrenDesignTokens.fieldRadius.dp))
        .background(if(theme.popupControls||LocalTrenCardContent.current)trenInsetFill() else theme.card)
        .then(if(multiple)Modifier.toggleable(value=selected,interactionSource=null,indication=null,enabled=enabled,role=Role.Checkbox,onValueChange={onClick()})
            else Modifier.selectable(selected=selected,interactionSource=null,indication=null,enabled=enabled,role=Role.RadioButton,onClick=onClick))
        .heightIn(min=TrenDesignTokens.fieldHeight.dp).padding(horizontal=16.dp,vertical=8.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
            Text(label,fontSize=TrenDesignTokens.typeBody.sp,color=if(enabled)theme.text else theme.muted)
            if(!subtitle.isNullOrBlank())Text(subtitle,fontSize=TrenDesignTokens.typeCaption.sp,color=theme.muted)
        }
        if(unread>0)TrenUnreadBadge(unread)
        Box(Modifier.size(24.dp),contentAlignment=Alignment.Center){
            if(selected)Text("✓",fontSize=TrenDesignTokens.typeHeading.sp,color=MaterialTheme.colorScheme.primary)
        }
    }
}

/** A date/value picker is an inline field; the value stays aligned to the right. */
@Composable
internal fun TrenValueRow(label:String,value:String,enabled:Boolean,onClick:()->Unit){
    val theme=LocalTrenGlassTheme.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(TrenDesignTokens.fieldRadius.dp))
        .background(theme.card).clickable(interactionSource=null,indication=null,enabled=enabled,role=Role.Button,onClick=onClick)
        .heightIn(min=TrenDesignTokens.fieldHeight.dp).padding(horizontal=16.dp,vertical=8.dp),
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
        Text(label,Modifier.weight(1f),color=if(enabled)theme.text else theme.muted,fontSize=TrenDesignTokens.typeBody.sp)
        Text(value,color=if(enabled)MaterialTheme.colorScheme.primary else theme.muted,fontSize=TrenDesignTokens.typeBody.sp,softWrap=false)
        Icon(painterResource(R.drawable.ic_chevron_right),null,Modifier.size(16.dp),tint=theme.muted)
    }
}

@Composable
internal fun ShellButton(label:String,onClick:()->Unit,enabled:Boolean=true,danger:Boolean=false,primary:Boolean=false,selected:Boolean?=null,closePopup:Boolean?=null){
    if(selected!=null){TrenChoiceOption(label,selected,onClick,enabled);return}
    val exit=LocalTrenPopupExit.current
    val closing=closePopup?: (label in setOf("Закрыть","Готово","Отмена","Назад"))
    TrenGlassAction(onClick=if(closing&&exit!=null){{exit(onClick)}} else onClick,modifier=Modifier.fillMaxWidth(),enabled=enabled,danger=danger,primary=primary){
        Text(label,fontWeight=FontWeight.Medium,fontSize=TrenDesignTokens.typeBody.sp,textAlign=TextAlign.Center)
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
            fontSize=TrenDesignTokens.typeCaption.sp,color=scheme.onSurfaceVariant)
    }
}

/** Same 0–16dp range as the approved kit demo, accessibility progress adjustment included. */
@Composable
internal fun TrenGlassBlurSetting(blur:Int,onChange:(Int)->Unit){
    val max=TrenGlassAppearance.MAX_BLUR
    val value=TrenGlassAppearance.normalize(blur)
    val view=androidx.compose.ui.platform.LocalView.current
    val update:(Float)->Unit={fraction->
        val next=TrenGlassAppearance.normalize((fraction*max).roundToInt())
        if(next!=value){
            view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            onChange(next)
        }
    }
    val backdrop=LocalTrenControlBackdrop.current
    val theme=LocalTrenGlassTheme.current
    val ownSource=rememberLayerBackdrop()
    Text("Размытие: $value dp",fontSize=TrenDesignTokens.typeCaption.sp,fontWeight=FontWeight.Medium)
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
        Slider(value=value.toFloat(),onValueChange={update(it/max)},
            valueRange=0f..max.toFloat(),steps=max-1,
            colors=SliderDefaults.colors(thumbColor=Color.White,activeTrackColor=theme.accent,inactiveTrackColor=theme.controlTrack),
            modifier=Modifier.fillMaxWidth().semantics{contentDescription="Размытие стекла"})
    }
}
