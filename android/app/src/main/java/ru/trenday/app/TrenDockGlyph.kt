package ru.trenday.app
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate

/** Outline glyphs match the PWA SVG paths; dock optics and motion stay native. */
@Composable
internal fun TrenDockGlyph(kind:String,color:Color,modifier:Modifier=Modifier){
    Canvas(modifier){
        val u=size.minDimension/24f
        fun p(x:Float,y:Float)=Offset(x*u,y*u)
        val stroke=Stroke(width=1.7f*u,cap=StrokeCap.Round,join=StrokeJoin.Round)
        fun line(x:Float,y:Float,a:Float,b:Float)=drawLine(color,p(x,y),p(a,b),stroke.width,StrokeCap.Round)
        fun rect(x:Float,y:Float,w:Float,h:Float,r:Float)=drawRoundRect(color,p(x,y),Size(w*u,h*u),CornerRadius(r*u),style=stroke)
        fun circle(x:Float,y:Float,r:Float)=drawCircle(color,r*u,p(x,y),style=stroke)
        fun curve(path:Path)=drawPath(path,color,style=stroke)
        when(kind){
            "month"->{
                rect(3f,4f,18f,17f,3f)
                line(7f,2f,7f,6f);line(17f,2f,17f,6f);line(3f,9f,21f,9f)
                for(y in listOf(13f,17f))for(x in listOf(7f,12f,17f))line(x-.4f,y,x+.4f,y)
            }
            "workouts"->{
                line(8f,12f,16f,12f);rect(4f,6f,4f,12f,1.5f);rect(16f,6f,4f,12f,1.5f)
                line(2f,9f,2f,15f);line(22f,9f,22f,15f)
            }
            "calendar"->{
                rect(3f,5f,18f,16f,3f)
                line(7f,3f,7f,7f);line(17f,3f,17f,7f);line(3f,10f,21f,10f)
                line(8f,15f,10f,15f);line(14f,15f,16f,15f)
            }
            "requests"->{
                rect(5f,4f,14f,17f,3f);line(9f,4f,9f,3f);line(9f,3f,15f,3f);line(15f,3f,15f,4f)
                for(y in listOf(10f,15f)){line(9f,y,10f,y+1f);line(10f,y+1f,12f,y-1f);line(14f,y,16f,y)}
            }
            "bell"->{
                curve(Path().apply{
                    moveTo(5*u,10*u);cubicTo(5*u,1*u,19*u,1*u,19*u,10*u)
                    cubicTo(19*u,15*u,21*u,16*u,21*u,17*u)
                    lineTo(3*u,17*u);cubicTo(3*u,16*u,5*u,15*u,5*u,10*u);close()
                })
                line(10f,21f,14f,21f)
            }
            "chat"->drawTrenChatGlyph(color,u,Offset.Zero)
            "card"->{
                rect(4f,3f,16f,18f,3f)
                line(8f,8f,16f,8f);line(8f,12f,16f,12f);line(8f,16f,13f,16f)
            }
            "group"->{
                circle(9f,8f,3f)
                curve(Path().apply{moveTo(3*u,20*u);lineTo(3*u,18*u);cubicTo(3*u,10*u,15*u,10*u,15*u,18*u);lineTo(15*u,20*u)})
                curve(Path().apply{moveTo(16*u,5*u);cubicTo(20*u,5*u,20*u,11*u,16*u,11*u);moveTo(18*u,14*u);cubicTo(20*u,15*u,21*u,16*u,21*u,18*u);lineTo(21*u,20*u)})
            }
            else->{
                circle(12f,8f,4f)
                curve(Path().apply{moveTo(4*u,21*u);lineTo(4*u,19*u);cubicTo(4*u,8.5f*u,20*u,8.5f*u,20*u,19*u);lineTo(20*u,21*u)})
            }
        }
    }
}


// The same glyph is used at the source of the spatial chat transition.
internal fun DrawScope.drawTrenChatGlyph(color:Color,u:Float,origin:Offset){
    translate(origin.x,origin.y){
        val stroke=Stroke(width=1.7f*u,cap=StrokeCap.Round,join=StrokeJoin.Round)
        drawPath(Path().apply{
            moveTo(21*u,11.5f*u)
            cubicTo(21*u,16.2f*u,17.2f*u,20*u,12.5f*u,20*u)
            lineTo(6*u,20*u);lineTo(3*u,22*u);lineTo(4.2f*u,17*u)
            cubicTo(1*u,13*u,3.8f*u,3*u,12.5f*u,3*u)
            cubicTo(17.2f*u,3*u,21*u,6.8f*u,21*u,11.5f*u);close()
        },color,style=stroke)
        drawLine(color,Offset(8*u,11.5f*u),Offset(16*u,11.5f*u),stroke.width,StrokeCap.Round)
    }
}
