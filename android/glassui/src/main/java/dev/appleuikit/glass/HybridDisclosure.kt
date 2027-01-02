package dev.appleuikit.glass

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment

/** ReferenceComponents Accordion/Input use 300ms * pace. Apply the same pace
 * to real sections without copying demo content or wrapping entire lists in
 * an optical renderer. Compose respects system animation duration scale. */
fun hybridDisclosureDuration(pace:Float=.67f)=(300*pace).toInt().coerceAtLeast(1)

@Composable
fun HybridDisclosure(visible:Boolean,content:@Composable ()->Unit){
    val ms=hybridDisclosureDuration()
    AnimatedVisibility(visible=visible,
        enter=expandVertically(tween(ms),expandFrom=Alignment.Top)+fadeIn(tween(ms)),
        exit=shrinkVertically(tween(ms),shrinkTowards=Alignment.Top)+fadeOut(tween(ms))){
        content()
    }
}
