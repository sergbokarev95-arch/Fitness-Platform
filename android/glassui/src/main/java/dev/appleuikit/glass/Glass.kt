package dev.appleuikit.glass

import android.os.Build
import androidx.compose.animation.core.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.kyant.backdrop.catalog.components.*

@Immutable data class GlassTheme(val dark: Boolean, val accent: Color = Color(0xFF007AFF), val enabled: Boolean = true, val blur: Float = 4f, val depth: Float = 22f,
    val background:Color=if(dark)Color.Black else Color(0xFFF2F2F7),
    val card:Color=if(dark)Color(0xFF202020) else Color.White,
    val text:Color=if(dark)Color.White else Color.Black,
    val muted:Color=if(dark)Color(0xFFA1A1A6) else Color(0xFF696970),
    val popupControls:Boolean=false,
    val popupBlur:Dp=24.dp, val popupEdge:Dp=16.dp, val popupRadius:Dp=28.dp,
    val popupFill:Color=if(dark)Color(0xFF101012) else Color.White,
    val separator:Color=if(dark)Color(0xFF393939) else Color(0xFFD8D8DC),
    val hybridMotion:Boolean=false,
    val fieldFill:Color=if(dark)Color(0xFF2D2D32) else Color(0xFFE2E4EB)
) {
    val tint get() = if (dark) Color(0xFF171717).copy(alpha=.70f) else Color.White.copy(alpha=.70f)
    val buttonTint get() = if(dark) Color.White.copy(alpha=.10f) else Color.White.copy(alpha=.60f)
    val quiet get() = text.copy(alpha=.10f)
    val quietPressed get() = text.copy(alpha=.15f)
    val controlBorder get() = if(dark) Color.White.copy(alpha=.15f) else Color.Black.copy(alpha=.10f)
    val controlTrack get() = if(dark) Color(0xFF34353B) else Color(0xFFC6C5C9)
    val segmentTrack get() = if(dark) Color.White.copy(alpha=.08f).compositeOver(card) else Color.Black.copy(alpha=.05f).compositeOver(card)
    val segmentThumb get() = if(dark) Color(0xFF404040) else Color.White
    val dockLens get() = if(dark) Color.White.copy(alpha=.12f) else Color.Black.copy(alpha=.075f)
    val reelSelection get() = if(dark) Color.White.copy(alpha=.10f) else Color.Black.copy(alpha=.05f)
    val scrim get() = Color.Black.copy(alpha=GlassPopupDim)
}

/** Sample only the scrolling sibling. The fixed header and its controls never feed back. */
@Composable fun Modifier.frostedHeader(backdrop:LayerBackdrop,theme:GlassTheme):Modifier {
    if(!theme.useOptics())return background(theme.background.copy(alpha=.94f))
    val tint=theme.background.copy(alpha=if(theme.dark).65f else .68f)
    return drawBackdrop(
        backdrop=backdrop,shape={RectangleShape},
        effects={vibrancy();blur(18.dp.toPx())},
        highlight={Highlight.Default.copy(alpha=0f)},shadow={Shadow(alpha=0f)},
        onDrawSurface={drawRect(tint)}
    )
}

@Composable fun Modifier.glassSurface(backdrop: LayerBackdrop, theme: GlassTheme, shape: Shape = CircleShape, surfaceTint:Color=theme.tint): Modifier {
    return if (theme.enabled && Build.VERSION.SDK_INT >= 33) this.drawBackdrop(
        backdrop = backdrop, shape = { shape },
        effects = { vibrancy(); if (theme.blur > 0) blur(theme.blur.dp.toPx()); if (theme.depth > 0) lens(12.dp.toPx(), theme.depth.dp.toPx()) },
        onDrawSurface = { drawRect(surfaceTint) }
    ) else this.clip(shape).background(theme.card).border(1.dp, theme.muted.copy(alpha=.18f), shape)
}


/**
 * Reading surfaces stay nearly opaque, with a fine glass rim. Pass a backdrop that
 * records only content behind this card, never a layer that contains the card itself.
 * Without a backdrop (or with optics disabled), retain the same shape and contrast.
 */
@Composable fun Modifier.glassCardSurface(
    theme: GlassTheme,
    backdrop: LayerBackdrop? = null,
    shape: Shape = RoundedCornerShape(24.dp)
): Modifier {
    val rim=if(theme.dark) Brush.linearGradient(listOf(
        Color.White.copy(alpha=.38f),Color.White.copy(alpha=.04f),Color.White.copy(alpha=.27f)
    )) else Brush.linearGradient(listOf(
        Color.White.copy(alpha=.96f),Color(0xFFB9BAC4).copy(alpha=.20f),Color.White.copy(alpha=.88f)
    ))
    val framed=this.border(.8.dp,rim,shape)
    return if(backdrop!=null && theme.useOptics()) {
        val tint=theme.card.copy(alpha=if(theme.dark) .94f else .90f)
        framed.drawBackdrop(
            backdrop=backdrop,shape={shape},
            effects={ blur(8.dp.toPx()); lens(7.dp.toPx(),6.dp.toPx()) },
            highlight={ Highlight.Ambient.copy(alpha=if(theme.dark) .55f else .40f) },
            shadow={ Shadow(radius=9.dp,color=Color.Black.copy(alpha=if(theme.dark) .16f else .10f)) },
            onDrawSurface={ drawRect(tint) }
        ).clip(shape)
    } else {
        this.shadow(if(theme.dark)0.dp else 8.dp,shape,clip=false,ambientColor=Color.Black.copy(alpha=.22f),spotColor=Color.Black.copy(alpha=.18f)).border(.8.dp,rim,shape).clip(shape).background(theme.card)
    }
}

@Composable fun GlassCard(
    theme: GlassTheme,
    modifier: Modifier = Modifier,
    backdrop: LayerBackdrop? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    spacing: Dp = 12.dp,
    shape: Shape = RoundedCornerShape(24.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    // Static reading cards are opaque and unframed; preserve optical cards when explicitly requested.
    val surface = if(backdrop == null) Modifier.clip(shape).background(theme.card)
        else Modifier.glassCardSurface(theme,backdrop,shape)
    Column(modifier.fillMaxWidth().then(surface).padding(contentPadding),
        verticalArrangement=Arrangement.spacedBy(spacing),content=content)
}

/** A thin separator for grouped rows, inset from the leading edge. */
@Composable fun GlassDivider(theme: GlassTheme, modifier: Modifier=Modifier) {
    HorizontalDivider(modifier=modifier,thickness=.5.dp,
        color=theme.separator)
}

/** A single glass panel for related settings or menu rows; no divider after the last row. */
@Composable fun GlassGroup(
    theme: GlassTheme,
    backdrop: LayerBackdrop? = null,
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
    rows: List<@Composable () -> Unit>
) {
    GlassCard(theme,modifier,backdrop,contentPadding=PaddingValues(0.dp),spacing=0.dp) {
        if(header!=null) {
            Box(Modifier.fillMaxWidth().padding(start=16.dp,end=16.dp,top=16.dp,bottom=6.dp)){header()}
        }
        rows.forEachIndexed { index,row ->
            if(index>0) GlassDivider(theme,Modifier.padding(start=16.dp))
            Box(Modifier.fillMaxWidth().heightIn(min=48.dp).padding(horizontal=16.dp,vertical=8.dp),
                contentAlignment=Alignment.CenterStart){row()}
        }
    }
}

@Composable fun GlassSearch(value: String, onChange:(String)->Unit, backdrop:LayerBackdrop, theme:GlassTheme, modifier:Modifier=Modifier,placeholder:String="Поиск компонентов",enabled:Boolean=true) {
    // ReferenceComponents Input: clear control expands out of the field and
    // returns on clear. Keep the approved live search material and single recording.
    val ms=hybridDisclosureDuration()
    Row(modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
        BasicTextField(value=value,onValueChange=onChange,enabled=enabled,singleLine=true,textStyle=TextStyle(color=theme.text,fontSize=17.sp,fontFeatureSettings="tnum"),cursorBrush=SolidColor(theme.accent),
            modifier=Modifier.weight(1f).glassSurface(backdrop,theme).heightIn(min=48.dp).padding(horizontal=16.dp,vertical=10.dp),
            decorationBox={ inner -> Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                Icon(androidx.compose.material.icons.Icons.Filled.Search,contentDescription="Поиск",tint=theme.muted)
                Box(Modifier.weight(1f)) { if(value.isEmpty()) Text(placeholder,color=theme.muted,fontSize=17.sp,maxLines=1); inner() }
            }})
        AnimatedVisibility(enabled&&value.isNotEmpty(),enter=expandHorizontally(tween(ms))+fadeIn(tween(ms))+scaleIn(initialScale=.4f),
            exit=shrinkHorizontally(tween(ms/2))+fadeOut(tween(ms/2))){
            Box(Modifier.padding(start=5.dp)){
                GlassButton(backdrop,theme,Modifier.size(48.dp),enabled=enabled,contentPadding=PaddingValues(0.dp),onClick={onChange("")}){
                    Icon(androidx.compose.material.icons.Icons.Default.Close,"Очистить поиск",tint=theme.text)
                }
            }
        }
    }
}

/** Segmented selection with a single draggable liquid lens. */
@Composable fun GlassSegments(labels: List<String>, selected: Int, theme: GlassTheme, backdrop: LayerBackdrop, circularItem: (@Composable (Int,Boolean)->Unit)? = null, onSelect: (Int)->Unit) {
    require(labels.isNotEmpty() && selected in labels.indices)
    val view=androidx.compose.ui.platform.LocalView.current
    LiquidSegments(labels,selected,theme,backdrop,theme.useOptics(),circularItem){ index->
        if(index!=selected)view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        onSelect(index)
    }
}

// Thin wrappers around the original Backdrop 1.0.1 catalog, not reimplemented animations.
private fun GlassTheme.useOptics() = enabled && Build.VERSION.SDK_INT >= 33

enum class GlassButtonStyle { Neutral, Primary, Cancel, Quiet, Destructive }

@Composable fun GlassButton(
    text: String,
    backdrop: LayerBackdrop,
    theme: GlassTheme,
    modifier: Modifier = Modifier,
    style: GlassButtonStyle = GlassButtonStyle.Neutral,
    onClick: () -> Unit
) {
    val weight=if(style==GlassButtonStyle.Neutral) FontWeight.Medium else FontWeight.Medium
    GlassButton(backdrop=backdrop,theme=theme,modifier=modifier,style=style,onClick=onClick) {
        Text(text,fontSize=17.sp,fontWeight=weight)
    }
}

/**
 * The same approved GlassButton material and LiquidButton motion, with a content slot
 * for an icon or a longer label. Only measurement and content colour are configurable.
 * Never put a visible background, border or shadow on the caller's modifier:
 * drawBackdrop owns the complete moving capsule, including its original highlight/rim.
 */
@Composable fun GlassButton(
    backdrop: Backdrop,
    theme: GlassTheme,
    modifier: Modifier = Modifier,
    style: GlassButtonStyle = GlassButtonStyle.Neutral,
    enabled: Boolean = true,
    minHeight: Dp = 48.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal=16.dp),
    adaptiveHeight: Boolean = false,
    contentColor: Color = Color.Unspecified,
    staticFill: Color = Color.Unspecified,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit
) {
    val primary=theme.accent
    val cancelText=if(theme.dark) Color(0xFFFF7770) else Color(0xFFC52D29)
    val fill=when(style){
        GlassButtonStyle.Neutral -> theme.buttonTint
        GlassButtonStyle.Primary -> primary
        GlassButtonStyle.Cancel,GlassButtonStyle.Quiet,GlassButtonStyle.Destructive -> theme.quiet
    }
    val foreground=if(contentColor.isSpecified) contentColor else when(style){
        GlassButtonStyle.Neutral,GlassButtonStyle.Cancel,GlassButtonStyle.Quiet -> theme.text
        GlassButtonStyle.Primary -> Color.White
        GlassButtonStyle.Destructive -> cancelText
    }
    val ink=if(enabled)foreground else theme.muted
    CompositionLocalProvider(LocalContentColor provides ink) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(color=ink)) {
            if(enabled && theme.useOptics() && style!=GlassButtonStyle.Primary) {
                LiquidButton(onClick=onClick,backdrop=backdrop,modifier=modifier,
                    tint=if(style==GlassButtonStyle.Primary) primary else Color.Unspecified,
                    tintOpacity=.94f,castShadow=!theme.popupControls,
                    surfaceColor=if(style==GlassButtonStyle.Primary) Color.Unspecified else fill,
                    opticalBlur=theme.blur*.5f,opticalDepth=theme.depth*24f/22f,
                    minHeight=minHeight,contentPadding=contentPadding,adaptiveHeight=adaptiveHeight,hybridMotion=theme.hybridMotion,content=content)
            } else {
                // Static fallback only: no optical animation or separate moving layers.
                val interactions=remember { MutableInteractionSource() }
                val pressed by interactions.collectIsPressedAsState()
                Row(modifier.clip(CircleShape).background(if(theme.popupControls)theme.popupFill else theme.card).background(
                    if(staticFill.isSpecified)staticFill else if(!enabled && style==GlassButtonStyle.Primary) theme.muted.copy(alpha=.12f) else fill)
                    .background(if(pressed)theme.quietPressed else Color.Transparent)
                    .clickable(interactionSource=interactions,indication=null,enabled=enabled,role=Role.Button,onClick=onClick)
                    .heightIn(min=minHeight).padding(contentPadding),
                    horizontalArrangement=Arrangement.spacedBy(8.dp,Alignment.CenterHorizontally),
                    verticalAlignment=Alignment.CenterVertically,content=content)
            }
        }
    }
}

/** Shared TrenDay matte adaptation: one veil, one material, no rectangular backing. */
const val GlassPopupDim = .30f
fun GlassTheme.mattePopupTint()=popupFill.copy(alpha=if(dark).84f else .88f)

/** Separate native windows cannot sample a Compose layer from the underlying window.
 * Keep the matte panel in a single rounded canvas pass; the window owns backdrop blur. */
fun Modifier.windowPopupSurface(theme:GlassTheme):Modifier {
    val capsule=RoundedCornerShape(theme.popupRadius)
    return drawBehind {
        val radius=theme.popupRadius.toPx()
        for(step in 6 downTo 1){
            val spread=step*1.5.dp.toPx()
            drawRoundRect(Color.Black.copy(alpha=.025f),Offset(-spread,-spread),
                Size(size.width+2*spread,size.height+2*spread),
                CornerRadius(radius+spread),style=androidx.compose.ui.graphics.drawscope.Stroke(width=1.5.dp.toPx()))
        }
        drawRoundRect(theme.popupFill,cornerRadius=CornerRadius(radius))
    }.clip(capsule)
}

/**
 * Fixed frosted material for menus and dialogs. Blur/depth sliders do not affect it.
 * The master glass switch still enables the opaque accessibility/performance fallback.
 */
@Composable fun Modifier.frostedPopupSurface(backdrop: LayerBackdrop, theme: GlassTheme, shape: Shape = RoundedCornerShape(theme.popupRadius)): Modifier {
    val tint=theme.mattePopupTint()
    val raised=this.shadow(12.dp,shape,clip=false)
    return (if(theme.useOptics()) raised.drawBackdrop(
        backdrop=backdrop,shape={shape},
        effects={ vibrancy(); blur(theme.popupBlur.toPx()) },
        highlight={Highlight.Default.copy(alpha=0f)},shadow={Shadow(alpha=0f)},
        onDrawSurface={ drawRect(tint) }
    ) else raised.background(theme.popupFill,shape)).clip(shape)
}

/**
 * Place above, never inside, the content recorded by [backdrop]. The popup surface
 * is recorded separately from its children so action buttons cannot sample themselves.
 */
@Composable fun GlassPopup(
    backdrop: LayerBackdrop,
    theme: GlassTheme,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.(LayerBackdrop) -> Unit
) {
    val popupBackdrop=rememberLayerBackdrop()
    val fixedTheme=theme.copy(blur=6f,depth=12f,popupControls=true)
    Box(modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha=GlassPopupDim))
            .clickable(interactionSource=null,indication=null,onClick=onDismiss))
        Box(Modifier.safeDrawingPadding().imePadding().padding(horizontal=theme.popupEdge,vertical=theme.popupEdge).widthIn(max=420.dp).fillMaxWidth()
            .pointerInput(Unit){ detectTapGestures { } }) {
            Box(Modifier.matchParentSize().layerBackdrop(popupBackdrop).frostedPopupSurface(backdrop,fixedTheme))
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                content(popupBackdrop)
            }
        }
    }
}

@Composable fun GlassSwitch(checked: Boolean, theme: GlassTheme, backdrop: LayerBackdrop, onChange: (Boolean) -> Unit) {
    val current by rememberUpdatedState(checked)
    val callback by rememberUpdatedState(onChange)
    val selected=remember { { current } }
    val select=remember { { v:Boolean -> callback(v) } }
    if(theme.useOptics()) {
        LiquidToggle(selected=selected,onSelect=select,backdrop=backdrop,modifier=Modifier.heightIn(min=48.dp),
            lightTheme=!theme.dark,opticalBlurScale=theme.blur/4f,opticalDepthScale=(theme.depth/22f).coerceIn(0f,1.3f),accentOverride=theme.accent,trackOverride=theme.controlTrack)
    } else Switch(checked=checked,onCheckedChange=onChange,colors=SwitchDefaults.colors(checkedTrackColor=theme.accent,uncheckedTrackColor=theme.controlTrack,checkedThumbColor=Color.White,uncheckedThumbColor=Color.White,uncheckedBorderColor=Color.Transparent))
}

@Composable fun GlassSlider(value: Float, backdrop: LayerBackdrop, theme: GlassTheme, onChange: (Float) -> Unit) {
    val current by rememberUpdatedState(value)
    val callback by rememberUpdatedState(onChange)
    val get=remember { { current } }
    val change=remember { { v:Float -> callback(v) } }
    if(theme.useOptics()) {
        LiquidSlider(value=get,onValueChange=change,valueRange=0f..1f,visibilityThreshold=.001f,
            backdrop=backdrop,modifier=Modifier.fillMaxWidth().height(54.dp),lightTheme=!theme.dark,
            opticalBlurScale=theme.blur/4f,opticalDepthScale=(theme.depth/22f).coerceIn(0f,1.3f),accentOverride=theme.accent,trackOverride=theme.controlTrack)
    } else Slider(value=value,onValueChange=onChange,colors=SliderDefaults.colors(thumbColor=Color.White,activeTrackColor=theme.accent,inactiveTrackColor=theme.controlTrack))
}

@Composable fun GlassDock(labels: List<String>, icons: List<@Composable ()->Unit>, selected: Int, backdrop: LayerBackdrop, theme: GlassTheme, onSelect: (Int)->Unit, modifier: Modifier=Modifier) {
    require(labels.isNotEmpty() && labels.size==icons.size)
    val current by rememberUpdatedState(selected)
    val callback by rememberUpdatedState(onSelect)
    val get=remember { { current } }
    val view=androidx.compose.ui.platform.LocalView.current
    val select=remember(view) { { i:Int ->
        view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        callback(i)
    } }
    if(theme.useOptics() && labels.size>1) {
        // Selection changes are echoed by the lens. Only direct clicks may reselect.
        val dragSelect=remember(select) { { i:Int -> if(i!=current) select(i) } }
        LiquidBottomTabs(selectedTabIndex=get,onTabSelected=dragSelect,onReselect={select(current)},backdrop=backdrop,tabsCount=labels.size,
            modifier=modifier.fillMaxWidth(),lightTheme=!theme.dark,accentOverride=theme.accent,
            opticalBlur=theme.blur*2f,opticalDepth=theme.depth*24f/22f,hybridMotion=theme.hybridMotion,lensFillOverride=theme.dockLens) {
            labels.forEachIndexed { i,label ->
                LiquidBottomTab(onClick={select(i)}) {
                    // The moving lens tints the independent recording, not the resting row.
                    CompositionLocalProvider(LocalContentColor provides theme.text){icons[i]()}
                    Text(label,fontSize=14.sp,letterSpacing=(-0.3).sp,fontWeight=FontWeight.Medium,color=theme.text,maxLines=1)
                }
            }
        }
    } else {
        Row(modifier.fillMaxWidth().height(64.dp).clip(CircleShape).background(theme.card),verticalAlignment=Alignment.CenterVertically) {
            labels.forEachIndexed { i,label ->
                Column(Modifier.weight(1f).fillMaxHeight().clickable(role=Role.Tab){select(i)},
                    horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                    CompositionLocalProvider(LocalContentColor provides if(i==selected)theme.accent else theme.text){icons[i]()}
                    Text(label,fontSize=14.sp,letterSpacing=(-0.3).sp,fontWeight=FontWeight.Medium,color=if(i==selected)theme.accent else theme.text,maxLines=1)
                }
            }
        }
    }
}
