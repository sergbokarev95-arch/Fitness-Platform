package ru.trenday.app

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer

/** TrenDay glyphs, with transparent cut-outs as in NavTasks dock. */
@Composable
internal fun TrenDockGlyph(kind: String, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val u = size.minDimension / 30f
        fun p(x: Float, y: Float) = Offset(x*u,y*u)
        fun cut(x: Float,y: Float,xx: Float,yy: Float,w: Float=1.8f) =
            drawLine(Color.Transparent,p(x,y),p(xx,yy),w*u,cap=StrokeCap.Round,blendMode=BlendMode.Clear)
        fun block(x: Float,y: Float,w: Float,h: Float,r: Float=3f) =
            drawRoundRect(color,p(x,y),Size(w*u,h*u),CornerRadius(r*u))
        when(kind) {
            "calendar" -> {
                block(3f,6f,24f,22f)
                block(7f,2f,3f,8f,1.5f); block(20f,2f,3f,8f,1.5f)
                cut(4f,12f,26f,12f,1.5f)
                for(x in listOf(9f,15f,21f)) for(y in listOf(17f,23f))
                    drawCircle(Color.Transparent,1.55f*u,p(x,y),blendMode=BlendMode.Clear)
            }
            "requests" -> {
                block(5f,4f,20f,24f); block(10f,2f,10f,5f,2f)
                for(y in listOf(12f,18f,24f)){
                    cut(9f,y,10.5f,y+1.4f,1.4f);cut(10.5f,y+1.4f,13f,y-1.6f,1.4f)
                    cut(16f,y,21f,y,1.4f)
                }
            }
            "group" -> {
                drawCircle(color,4.7f*u,p(10f,8f));drawCircle(color,4f*u,p(22f,9f))
                block(2f,15f,16f,12f,5f);block(20f,15f,8f,12f,4f)
            }
            else -> {
                drawCircle(color,6f*u,p(15f,9f))
                block(4f,17f,22f,11f,5f)
            }
        }
    }
}
