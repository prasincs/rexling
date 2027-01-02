package dev.shulhi.rex

import androidx.compose.foundation.combinedClickable

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.drop
import kotlin.math.roundToInt

internal data class SwitcherRowAction(
    val label: String,
    val icon: ChromeIcon,
    val enabled: Boolean = true,
    val destructive: Boolean = false,
    val alternate: SplitOption? = null,
    val run: () -> Unit,
)

@Composable internal fun SwitcherSwipeRow(
    revealed: Boolean,
    onReveal: (Boolean) -> Unit,
    actions: List<SwitcherRowAction>,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
    actionHeight: Dp = 40.dp,
    transparentAtRest: Boolean = false,
    clipAtRest: Boolean = true,
    content: @Composable () -> Unit,
) {
    val state = remember { AnchoredDraggableState(false) }
    val notify by rememberUpdatedState(onReveal)
    val canSwipe = enabled && actions.any { it.enabled }
    val (regular, destructive) = actions.partition { !it.destructive }
    val islandGap = if (regular.isNotEmpty() && destructive.isNotEmpty()) 2.dp else 0.dp
    val colors = MaterialTheme.colorScheme
    val actionWidth = 44.dp
    val threshold = with(LocalDensity.current) { 36.dp.toPx() }
    val fling = AnchoredDraggableDefaults.flingBehavior(state, positionalThreshold = { minOf(threshold, it / 2) })

    LaunchedEffect(state) {
        snapshotFlow { state.settledValue }.drop(1).collect { notify(it) }
    }
    LaunchedEffect(revealed, canSwipe) {
        val target = revealed && canSwipe
        if (state.settledValue != target) state.animateTo(target)
    }

    // A resting glass row can cast its shadow outside the swipe surface.
    val swipeClip = if (clipAtRest) Modifier.clip(shape) else Modifier.graphicsLayer {
        this.shape = shape
        clip = !state.offset.isNaN() && state.offset != 0f
    }
    Box(modifier.fillMaxWidth().then(swipeClip)
        .drawBehind {
            if (!transparentAtRest) {
                drawRect(colors.surfaceVariant.copy(alpha = .35f))
            }
        }.anchoredDraggable(
        state, Orientation.Horizontal, enabled = canSwipe, flingBehavior = fling,
    )) {
        Box(Modifier.matchParentSize().then(if (transparentAtRest) Modifier.graphicsLayer {
            alpha = if (state.offset.isNaN() || state.offset == 0f) 0f else 1f
        } else Modifier), contentAlignment = Alignment.CenterEnd) {
            Row(
                Modifier.width(actionWidth * actions.size + islandGap + 12.dp + (2.dp*(regular.size-1).coerceAtLeast(0))).onSizeChanged { size ->
                    state.updateAnchors(DraggableAnchors {
                        false at 0f
                        if (actions.isNotEmpty() && size.width > 0) true at -size.width.toFloat()
                    })
                }.offset {
                    val width = -state.anchors.positionOf(true)
                    val slide = if (width.isFinite() && state.offset.isFinite()) width + state.offset else 0f
                    IntOffset(slide.roundToInt().coerceAtLeast(0), 0)
                }.padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(islandGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val visible = state.settledValue && revealed
                if (regular.isNotEmpty()) {
                    SwipeActionIsland(
                        regular, colors.surfaceVariant,
                        colors.onSurface,
                        visible, enabled, onReveal, actionHeight, Modifier.weight(regular.size.toFloat()), firstIsland=true, lastIsland=destructive.isEmpty(),
                    )
                }
                if (destructive.isNotEmpty()) {
                    SwipeActionIsland(
                        destructive, colors.surfaceVariant,
                        colors.error,
                        visible, enabled, onReveal, actionHeight, Modifier.weight(destructive.size.toFloat()), firstIsland=regular.isEmpty(), lastIsland=true,
                    )
                }
            }
        }
        val front=Modifier.layout { measurable,constraints ->
            val hidden=(-(state.offset.takeUnless {it.isNaN()} ?: 0f)).roundToInt().coerceIn(0,constraints.maxWidth)
            val remaining=constraints.maxWidth-hidden
            val item=measurable.measure(constraints.copy(minWidth=0,maxWidth=remaining))
            layout(constraints.maxWidth,item.height) {item.placeRelative(0,0)}
        }
        Box(front.clip(shape)
            .drawBehind {
                if (!transparentAtRest || (state.offset.takeUnless { it.isNaN() } ?: 0f) != 0f) drawRect(colors.surface)
            }) {
            content()
        }
    }
}

@Composable private fun SwipeActionIsland(
    actions: List<SwitcherRowAction>,
    background: Color,
    tint: Color,
    visible: Boolean,
    enabled: Boolean,
    onReveal: (Boolean) -> Unit,
    height: Dp,
    modifier: Modifier,
    firstIsland: Boolean,
    lastIsland: Boolean,
) {
    Row(modifier.height(height),horizontalArrangement=Arrangement.spacedBy(2.dp)) {
        actions.forEachIndexed {index,action->
            val outer=height / 2
            val start=if(index==0 && firstIsland) outer else 6.dp
            val end=if(index==actions.lastIndex && lastIsland) outer else 6.dp
            SplitButtonAnchor(Modifier.weight(1f).fillMaxHeight(),action.alternate,visible && enabled && action.enabled,RoundedCornerShape(topStart=start,bottomStart=start,topEnd=end,bottomEnd=end),{run->onReveal(false);run()}) { button, buttonShape, alt, hold ->
                Box(button.fillMaxHeight().clip(buttonShape)
                    .background(background).then(if(visible) Modifier.combinedClickable(enabled && action.enabled,role=Role.Button,onLongClick=hold) {
                        if(alt!=null) alt.run() else {onReveal(false);action.run()}
                    }.semantics {contentDescription=alt?.split?.label ?: action.label} else Modifier),contentAlignment=Alignment.Center) {
                    ChromeSymbol(alt?.split?.icon ?: action.icon,Modifier.size(20.dp),if(enabled && action.enabled) tint else MaterialTheme.colorScheme.onSurface.copy(alpha=.38f))
                }
            }
        }
    }
}
