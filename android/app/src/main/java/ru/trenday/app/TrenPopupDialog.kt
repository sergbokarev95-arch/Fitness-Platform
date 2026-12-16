package ru.trenday.app

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.appleuikit.glass.frostedPopupSurface

/**
 * Short confirmations keep a real system modal window (focus, Back, outside
 * dismiss and disabled actions). The kit popup surface samples a static,
 * separate surface in the dialog itself, never sensitive screen content or
 * its own controls. Long editors and secure medical dialogs remain native.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TrenPopupDialog(
    onDismissRequest:()->Unit,
    title:@Composable ()->Unit,
    text:(@Composable ()->Unit)?=null,
    confirmButton:@Composable ()->Unit,
    dismissButton:(@Composable ()->Unit)?=null,
    properties:DialogProperties=DialogProperties()
){
    val theme=LocalTrenGlassTheme.current
    val shape=RoundedCornerShape(TrenDesignTokens.glassPopupRadius.dp)
    Dialog(onDismissRequest=onDismissRequest,properties=properties){
        val source=rememberLayerBackdrop()
        Box(Modifier.widthIn(max=420.dp).fillMaxWidth()){
            Box(Modifier.matchParentSize()
                .then(if(Build.VERSION.SDK_INT>=33)Modifier.layerBackdrop(source)else Modifier)
                .background(theme.card,shape))
            Box(Modifier.matchParentSize().frostedPopupSurface(source,theme,shape)
                .border(.8.dp,if(theme.dark)Color.White.copy(alpha=.20f)else Color.White.copy(alpha=.88f),shape))
            // A single scrolling column prevents clipped text/actions at large font sizes.
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement=Arrangement.spacedBy(14.dp)){
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface){
                    ProvideTextStyle(MaterialTheme.typography.titleLarge.copy(fontWeight=FontWeight.SemiBold)){title()}
                    if(text!=null)ProvideTextStyle(MaterialTheme.typography.bodyMedium){text()}
                    FlowRow(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,
                        verticalArrangement=Arrangement.spacedBy(4.dp)){
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}
