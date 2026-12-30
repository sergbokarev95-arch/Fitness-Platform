package ru.trenday.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp

/** Quick responses never flash a progress bar over the opening animation. */
@Composable
internal fun ClientLoading(busy:Boolean){
    if(!busy)return
    var visible by remember{mutableStateOf(false)}
    LaunchedEffect(Unit){kotlinx.coroutines.delay(400);visible=true}
    if(visible)Box(Modifier.fillMaxWidth().padding(12.dp),contentAlignment=Alignment.Center){
        androidx.compose.material3.CircularProgressIndicator(
            modifier=Modifier.size(22.dp),color=MaterialTheme.colorScheme.onSurfaceVariant,strokeWidth=2.dp)
    }
}

/** The dialog owns its security policy and decides whether leaving needs confirmation. */
@Composable
internal fun ClientSheet(enabled:Boolean,close:()->Unit,modifier:Modifier=Modifier,nested:Boolean=false,guarded:Boolean=false,content:@Composable (()->Unit)->Unit){
    TrenPopupWindowEffects()
    val threshold=with(LocalDensity.current){88.dp.toPx()}
    val active by rememberUpdatedState(enabled)
    val leave=rememberUpdatedState(close)
    var entered by remember{mutableStateOf(false)}
    var pull by remember(nested){mutableFloatStateOf(0f)}
    var exiting by remember(nested){mutableStateOf(false)}
    val slide=remember(nested){androidx.compose.animation.core.Animatable(if(nested)1f else 0f)}
    val navigate:()->Unit={
        if(active&&!exiting){
            if(nested&&!guarded)exiting=true else {pull=0f;close()}
        }
    }
    androidx.activity.compose.BackHandler(enabled=enabled,onBack=navigate)
    LaunchedEffect(nested,exiting){
        if(exiting){
            slide.animateTo(1f,tween(185))
            if(active)leave.value()
            exiting=false
        }else slide.animateTo(0f,tween(220))
    }
    LaunchedEffect(Unit){entered=true}
    LaunchedEffect(enabled){if(!enabled){pull=0f;exiting=false}}
    val entry by animateFloatAsState(if(entered)0f else 1f,tween(270),label="sheet entry")
    val position by key(nested){animateFloatAsState(pull,if(pull>0f)tween(0) else tween(175),label="sheet return")}
    val latestNavigation by rememberUpdatedState(navigate)
    fun finish(speed:Float){
        val dismiss=pull>=threshold || (pull>threshold*.25f && speed>threshold*9)
        if(active&&dismiss)latestNavigation() else pull=0f
    }
    // Consume only the downward distance left over after the form has scrolled to its top.
    val scroll=remember(threshold,nested,enabled){
        object:NestedScrollConnection{
            override fun onPreScroll(available:Offset,source:NestedScrollSource):Offset{
                if(!active||pull<=0f||available.y>=0f)return Offset.Zero
                val consumed=maxOf(-pull,available.y)
                pull+=consumed
                return Offset(0f,consumed)
            }
            override fun onPostScroll(consumed:Offset,available:Offset,source:NestedScrollSource):Offset{
                if(!active||source!=NestedScrollSource.UserInput||available.y<=0f)return Offset.Zero
                pull+=available.y
                return Offset(0f,available.y)
            }
            override suspend fun onPreFling(available:Velocity):Velocity{
                if(pull<=0f)return Velocity.Zero
                finish(available.y)
                return Velocity(0f,available.y)
            }
        }
    }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(TrenDesignTokens.glassPopupEdge.dp)){
        Surface(modifier=Modifier.fillMaxSize().graphicsLayer{
                translationY=if(nested)0f else size.height*entry+position
                translationX=if(nested)position+(size.width-position)*slide.value else 0f
            }
            .then(modifier).popupGlass().then(if(nested)Modifier else Modifier.nestedScroll(scroll))
            .draggable(rememberDraggableState{pull=(pull+it).coerceAtLeast(0f)},if(nested)Orientation.Horizontal else Orientation.Vertical,
                enabled=enabled&&!exiting,onDragStopped={finish(it)}),
            shape=RoundedCornerShape(TrenDesignTokens.glassPopupRadius.dp),color=androidx.compose.ui.graphics.Color.Transparent){
            Column{
                Box(Modifier.fillMaxWidth().height(20.dp),contentAlignment=Alignment.Center){
                    if(!nested)Box(Modifier.size(42.dp,4.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha=.32f),RoundedCornerShape(50)))
                }
                content(navigate)
            }
        }
    }
}
