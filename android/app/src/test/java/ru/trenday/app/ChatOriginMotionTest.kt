package ru.trenday.app
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatOriginMotionTest {
    @Test fun exactSourceAndDestinationInBothDirections(){
        for(source in listOf(Rect(18f,650f,70f,702f),Rect(24f,860f,76f,912f))){
            val w=430f;val h=960f
            assertEquals(source,chatOriginBounds(source,w,h,0f))
            assertEquals(Rect(0f,0f,w,h),chatOriginBounds(source,w,h,1f))
            val half=chatOriginBounds(source,w,h,.5f)
            assertEquals(source.left/2,half.left,0.001f)
            assertEquals((source.bottom+h)/2,half.bottom,0.001f)
            assertEquals(source,chatOriginBounds(source,w,h,-.1f))
            assertEquals(Rect(0f,0f,w,h),chatOriginBounds(source,w,h,1.1f))
        }
    }
}
