package com.kyant.backdrop.catalog.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs

/** Whole-control hit target. A vertical scroll or cancellation never commits a toggle.
 * Values use displacement from the initial touch, not asynchronous animation targets. */
@Composable
internal fun Modifier.liquidHorizontalGesture(
    onStart: () -> Unit,
    onMove: (startX: Float, deltaX: Float) -> Unit,
    onFinish: (committed: Boolean) -> Unit,
    onTap: (x: Float) -> Unit
): Modifier {
    val start = rememberUpdatedState(onStart)
    val move = rememberUpdatedState(onMove)
    val finish = rememberUpdatedState(onFinish)
    val tap = rememberUpdatedState(onTap)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var dragging = false
            var committed = false
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed || event.changes.any { it.id != down.id && it.pressed }) break
                    val dx = change.position.x - down.position.x
                    val dy = change.position.y - down.position.y
                    if (!change.pressed) {
                        if (dragging) {
                            move.value(down.position.x, dx)
                            change.consume()
                            committed = true
                        } else if (abs(dx) < viewConfiguration.touchSlop && abs(dy) < viewConfiguration.touchSlop) {
                            change.consume()
                            tap.value(change.position.x)
                        }
                        break
                    }
                    if (!dragging) {
                        if (abs(dy) > viewConfiguration.touchSlop && abs(dy) >= abs(dx)) break
                        if (abs(dx) <= viewConfiguration.touchSlop || abs(dx) <= abs(dy)) continue
                        dragging = true
                        start.value()
                    }
                    change.consume()
                    move.value(down.position.x, dx)
                }
            } finally {
                if (dragging) finish.value(committed)
            }
        }
    }
}

/** Normalized absolute/relative mapping. Small motion accumulates before external rounding. */
fun liquidSliderFraction(startFraction: Float, startX: Float, deltaX: Float, width: Float, thumbHitRadius: Float, isLtr: Boolean): Float {
    if (width <= 0f) return startFraction.coerceIn(0f, 1f)
    val physical = if (isLtr) startFraction else 1f - startFraction
    val target = if (abs(startX - physical * width) <= thumbHitRadius) physical + deltaX / width
        else (startX + deltaX) / width
    return (if (isLtr) target else 1f - target).coerceIn(0f, 1f)
}
