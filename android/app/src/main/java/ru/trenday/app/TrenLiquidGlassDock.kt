package ru.trenday.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import dev.appleuikit.glass.GlassDock

// Apple UI Kit 0.1.12 owns the resting 64dp bar, 56dp lens and motion.
// TrenDay owns navigation, brand accent, icons, and unread badge.
internal const val APPLE_DOCK_HEIGHT_DP = 64

@Composable
fun TrenLiquidGlassBottomBar(
    dark: Boolean,
    selected: Int,
    backdrop: LayerBackdrop,
    modifier: Modifier = Modifier,
    chatUnread: Int = 0,
    client: Boolean = false,
    onSelect: (Int) -> Unit
) {
    val items = TrenLiquidDockTabs.forRole(client)
    val icons: List<@Composable () -> Unit> = items.mapIndexed { index, item ->
        val icon: @Composable () -> Unit = {
            Box(Modifier.size(28.dp).semantics { this.selected = index == selected }) {
                TrenDockGlyph(item.glyph, LocalContentColor.current, Modifier.size(28.dp))
                if (item.glyph == "chat" && chatUnread > 0) {
                    TrenUnreadBadge(chatUnread, Modifier.align(Alignment.TopEnd).offset(x = 9.dp, y = (-1).dp))
                }
            }
        }
        icon
    }
    GlassDock(
        labels = items.map { it.label },
        icons = icons,
        selected = selected,
        backdrop = backdrop,
        theme = LocalTrenGlassTheme.current.copy(dark = dark, accent = TrenLiquidDockTabs.activeInk(dark)),
        onSelect = onSelect,
        modifier = modifier
    )
}

/** Overlay only: no change in glass geometry or dock touch handling. */
@Composable
internal fun TrenUnreadBadge(count:Int,modifier:Modifier=Modifier,description:String="$count непрочитанных сообщений"){
    if(count<=0)return
    val diameter=when{count>99->24.dp;count>9->20.dp;else->18.dp}
    val font=with(androidx.compose.ui.platform.LocalDensity.current){10.dp.toSp()}
    Box(modifier.size(diameter).background(Color(TrenDesignTokens.dayAccent),androidx.compose.foundation.shape.CircleShape)
        .semantics{contentDescription=description},contentAlignment=Alignment.Center){
        Text(if(count>99)"99+" else count.toString(),color=Color(TrenDesignTokens.dayOnAccent),
            fontSize=font,lineHeight=font,fontWeight=FontWeight.Bold,maxLines=1,softWrap=false,
            style=androidx.compose.ui.text.TextStyle(platformStyle=androidx.compose.ui.text.PlatformTextStyle(includeFontPadding=false)))
    }
}
