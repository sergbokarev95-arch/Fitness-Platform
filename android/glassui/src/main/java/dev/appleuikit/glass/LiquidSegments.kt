// Copyright 2025 Kyant
// SPDX-License-Identifier: Apache-2.0
// Adapted from LiquidBottomTabs in Backdrop Catalog 1.0.1:
// https://github.com/Kyant0/AndroidLiquidGlass/blob/eed7fca895bd947ad2af53fc87279613b2e14abc/catalog/src/main/java/com/kyant/backdrop/catalog/components/LiquidBottomTabs.kt
// Compact segment geometry and neutral colors; the dock itself is unchanged.
package dev.appleuikit.glass

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.util.fastCoerceIn
import androidx.compose.ui.util.fastRoundToInt
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.catalog.utils.DampedDragAnimation
import com.kyant.backdrop.catalog.utils.InteractiveHighlight
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.capsule.ContinuousCapsule
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Compact adaptation of the real dock: one recorded row, one moving lens,
 * the same DampedDragAnimation and InteractiveHighlight gesture modifiers.
 * The resting fill lives inside that recording, not in a second animated pill.
 */
@Composable
internal fun LiquidSegments(
    labels: List<String>,
    selected: Int,
    theme: GlassTheme,
    backdrop: LayerBackdrop,
    optics: Boolean,
    circularItem: (@Composable (Int,Boolean)->Unit)?,
    onSelect: (Int) -> Unit
) {
    val count = labels.size
    val circular = circularItem != null
    val diameter = if(circular) (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp / count - 5.dp).coerceIn(36.dp,54.dp) else 38.dp
    val trackColor = if(circular) Color.Transparent else theme.segmentTrack
    // A transparent track is valid for composition, but its RGB is black when
    // the isolated lens capture forces opacity. Sample light glass instead.
    val lightDay = circular && !theme.dark
    val pressedFill = if(lightDay) Color(0xFFE6E6EB) else trackColor
    val thumbColor = if(circular) theme.accent else theme.segmentThumb
    if (count == 1) {
        Box(Modifier.fillMaxWidth().height(diameter+6.dp).background(thumbColor, ContinuousCapsule),
            contentAlignment = Alignment.Center) {
            SegmentText(labels[0], theme)
        }
        return
    }
    if (!optics) {
        PlainSegments(labels, selected, theme, trackColor, thumbColor, diameter, circularItem, onSelect)
        return
    }

    val selection by rememberUpdatedState(selected)
    val callback by rememberUpdatedState(onSelect)
    val tabsBackdrop = rememberLayerBackdrop()

    BoxWithConstraints(
        Modifier.fillMaxWidth().height(diameter+6.dp).selectableGroup(),
        contentAlignment = Alignment.CenterStart
    ) {
        val density = LocalDensity.current
        val tabWidth = with(density) {
            ((constraints.maxWidth.toFloat() - 6.dp.toPx()) / count).coerceAtLeast(1f)
        }
        val insetPx = with(density) { 3.dp.toPx() }
        val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
        val animationScope = rememberCoroutineScope()
        var currentIndex by remember(count) { mutableIntStateOf(selected) }

        // Original dock springs, velocity stretch, press/release and gesture inspector.
        val motion = remember(animationScope, count, tabWidth, isLtr) {
            DampedDragAnimation(
                animationScope = animationScope,
                initialValue = selection.toFloat(),
                valueRange = 0f..(count - 1).toFloat(),
                visibilityThreshold = 0.001f,
                initialScale = 1f,
                pressedScale = 78f / 56f,
                onDragStarted = {},
                onDragStopped = {
                    val targetIndex = targetValue.fastRoundToInt().fastCoerceIn(0, count - 1)
                    // One snap for each release. If the index changed, the
                    // same selection collector handles it as a normal tap.
                    if (targetIndex == currentIndex) {
                        animateToValue(targetIndex.toFloat())
                    } else {
                        currentIndex = targetIndex
                    }
                },
                onDrag = { _, amount ->
                    updateValue(
                        (targetValue + amount.x / tabWidth * if (isLtr) 1f else -1f)
                            .fastCoerceIn(0f, (count - 1).toFloat())
                    )
                }
            )
        }
        // Same state handoff as LiquidBottomTabs, not a second spring/crossfade.
        LaunchedEffect(motion) {
            snapshotFlow { selection }.collectLatest { currentIndex = it }
        }
        LaunchedEffect(motion) {
            snapshotFlow { currentIndex }.drop(1).collectLatest { index ->
                motion.animateToValue(index.toFloat())
                if (index != selection) callback(index)
            }
        }

        val interactiveHighlight = remember(motion) {
            InteractiveHighlight(
                animationScope = animationScope,
                position = { size, _ ->
                    Offset(
                        if (isLtr) (motion.value + 0.5f) * tabWidth + insetPx
                        else size.width - (motion.value + 0.5f) * tabWidth - insetPx,
                        size.height / 2f
                    )
                }
            )
        }

        // Visible labels stay fixed; neither the text nor the whole track scales.
        SegmentRow(labels, theme,
            Modifier.fillMaxWidth().height(diameter+6.dp)
                .clip(ContinuousCapsule).background(trackColor)
                .then(interactiveHighlight.modifier).padding(3.dp),
            circularItem = circularItem, selected = selected,
            onSelect = { currentIndex = it }
        )

        // Dock-style isolated capture: same label positions, a single changing
        // surface color. At rest the selected capsule samples the neutral fill,
        // on press it samples the track and genuinely refracts its letters.
        SegmentRow(labels, theme,
            Modifier.fillMaxWidth().height(diameter)
                .clearAndSetSemantics {}
                .alpha(0f)
                .layerBackdrop(tabsBackdrop)
                .drawBehind {
                    val progress = motion.pressProgress
                    drawRect(lerp(thumbColor, pressedFill, progress).copy(alpha = 1f - 0.12f * progress))
                }
                .then(interactiveHighlight.modifier)
                .padding(horizontal = 3.dp),
            circularItem = if(lightDay && circularItem != null) { index, _ ->
                circularItem(index, motion.pressProgress < .42f)
            } else circularItem, lens = true
        )

        Box(
            Modifier
                .padding(horizontal = 3.dp)
                .graphicsLayer {
                    translationX = motion.value * tabWidth * if (isLtr) 1f else -1f
                }
                .then(if(circular) Modifier.fillMaxWidth(1f/count).wrapContentSize(Alignment.Center).size(minOf(diameter,with(density){tabWidth.toDp()}-2.dp)) else Modifier)
                .then(interactiveHighlight.gestureModifier)
                .then(motion.modifier)
                .drawBackdrop(
                    backdrop = rememberCombinedBackdrop(backdrop, tabsBackdrop),
                    shape = { ContinuousCapsule },
                    effects = {
                        val progress = motion.pressProgress
                        lens(
                            10.dp.toPx() * progress,
                            14.dp.toPx() * progress * (theme.depth / 22f).coerceIn(0f, 1.3f),
                            chromaticAberration = true
                        )
                    },
                    highlight = { Highlight.Default.copy(alpha = motion.pressProgress) },
                    // No trailing shadow for these compact controls.
                    shadow = { Shadow(alpha = 0f) },
                    innerShadow = {
                        val progress = motion.pressProgress
                        InnerShadow(radius = 5.dp * progress, alpha = if(lightDay) .15f * progress else progress)
                    },
                    layerBlock = {
                        scaleX = motion.scaleX
                        scaleY = motion.scaleY
                        val velocity = motion.velocity / 10f
                        scaleX /= 1f - (velocity * 0.75f).fastCoerceIn(-0.2f, 0.2f)
                        scaleY *= 1f - (velocity * 0.25f).fastCoerceIn(-0.2f, 0.2f)
                    },
                    onDrawSurface = {
                        drawRect(Color.Black.copy(alpha = 0.03f * motion.pressProgress))
                    }
                )
                .height(diameter)
                .then(if(circular) Modifier else Modifier.fillMaxWidth(1f/count))
                .clearAndSetSemantics {}
        )
    }
}

@Composable
private fun SegmentText(label: String, theme: GlassTheme, active:Boolean=true) {
    Text(label, color = if(active)theme.text else theme.muted, fontSize=14.sp,
        fontWeight = FontWeight.Medium, maxLines = 1)
}

@Composable
private fun SegmentRow(
    labels: List<String>,
    theme: GlassTheme,
    modifier: Modifier,
    selected: Int = -1,
    onSelect: ((Int) -> Unit)? = null,
    circularItem: (@Composable (Int,Boolean)->Unit)? = null,
    lens: Boolean = false,
    semanticOnly: Boolean = false
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        labels.forEachIndexed { index, label ->
            val item = Modifier.weight(1f).fillMaxHeight()
            val action = if (onSelect == null) item else if (semanticOnly) item.semantics(mergeDescendants = true) {
                role = Role.Tab
                this.selected = selected == index
                onClick { onSelect(index); true }
            } else item
                .clip(ContinuousCapsule)
                .selectable(
                    selected = selected == index,
                    interactionSource = null,
                    indication = null,
                    role = Role.Tab,
                    onClick = { onSelect(index) }
                )
            Box(action, contentAlignment = Alignment.Center) {
                if(circularItem!=null)circularItem(index,lens || (semanticOnly && selected==index)) else SegmentText(label, theme, selected<0 || index==selected)
            }
        }
    }
}

/** Non-optical fallback: preserves ordinary taps and horizontal dragging. */
@Composable
private fun PlainSegments(
    labels: List<String>,
    selected: Int,
    theme: GlassTheme,
    trackColor: Color,
    thumbColor: Color,
    diameter: androidx.compose.ui.unit.Dp,
    circularItem: (@Composable (Int,Boolean)->Unit)?,
    onSelect: (Int) -> Unit
) {
    val count = labels.size
    val selection by rememberUpdatedState(selected)
    val callback by rememberUpdatedState(onSelect)
    val isLtr = LocalLayoutDirection.current == LayoutDirection.Ltr
    var held by remember(count) { mutableStateOf(false) }
    var gestureTarget by remember(count) { mutableFloatStateOf(selected.toFloat()) }
    val logicalTarget = if (held) gestureTarget else selected.toFloat()
    val position by animateFloatAsState(
        targetValue = logicalTarget,
        animationSpec = spring(dampingRatio = 1f, stiffness = 1000f, visibilityThreshold = .001f),
        label = "Plain segment position"
    )
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(diameter+6.dp).selectableGroup()
            .pointerInput(count, isLtr) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val slotWidth = (size.width.toFloat() / count).coerceAtLeast(1f)
                    val logicalX = if (isLtr) down.position.x else size.width - down.position.x
                    val hit = (logicalX / slotWidth).toInt().coerceIn(0, count - 1)
                    val slop = viewConfiguration.touchSlop
                    var dragged = false
                    gestureTarget = hit.toFloat()
                    held = true
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            val delta = change.position - down.position
                            if (!dragged) {
                                if (abs(delta.y) > slop && abs(delta.y) > abs(delta.x)) break
                                if (abs(delta.x) > slop && abs(delta.x) >= abs(delta.y)) dragged = true
                            }
                            if (dragged) {
                                val logicalDx = if (isLtr) delta.x else -delta.x
                                gestureTarget = (hit + logicalDx / slotWidth).coerceIn(0f, (count - 1).toFloat())
                            }
                            if (!change.pressed) {
                                change.consume()
                                val target = if (dragged) gestureTarget.roundToInt() else hit
                                if (target != selection) callback(target)
                                break
                            }
                            if (dragged) change.consume()
                        }
                    } finally {
                        held = false
                    }
                }
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(Modifier.matchParentSize().background(trackColor, ContinuousCapsule))
        val slotWidth = (maxWidth - 6.dp) / count
        Box(Modifier.padding(horizontal = 3.dp).graphicsLayer {
            translationX = position * slotWidth.toPx() * if (isLtr) 1f else -1f
        }.width(slotWidth).wrapContentSize(Alignment.Center).then(if(circularItem!=null)Modifier.size(minOf(diameter,slotWidth-2.dp)) else Modifier.width(slotWidth).height(diameter)).background(thumbColor, ContinuousCapsule))
        SegmentRow(labels, theme, Modifier.matchParentSize().padding(3.dp), selected, callback, circularItem = circularItem, semanticOnly = true)
    }
}
