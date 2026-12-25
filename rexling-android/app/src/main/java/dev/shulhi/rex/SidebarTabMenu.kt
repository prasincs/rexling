package dev.shulhi.rex

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.chrisbanes.haze.HazeState

@Composable internal fun SidebarTabMenu(
    railOnLeft: Boolean,
    hazeState: HazeState?,
    onVisible: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val notifyVisibility = rememberUpdatedState(onVisible)
    DisposableEffect(Unit) {
        notifyVisibility.value(true)
        onDispose { notifyVisibility.value(false) }
    }
    val fallbackHaze = remember { HazeState() }
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    val positioner = remember(railOnLeft, gap) { SidebarTabMenuPositioner(railOnLeft, gap) }
    val shape = RoundedCornerShape(16.dp)
    Popup(
        popupPositionProvider = positioner,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Column(
            Modifier.width(152.dp).shadow(6.dp, shape, clip = false)
                .noticeGlass(hazeState ?: fallbackHaze, shape, tint = MaterialTheme.colorScheme.surface, frosted = true,
                    standaloneShadow = false)
                .testTag("Sidebar tab menu")
                .verticalScroll(rememberScrollState())
                .padding(vertical = 4.dp),
        ) {
            content()
        }
    }
}

private class SidebarTabMenuPositioner(private val railOnLeft: Boolean, private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = if (railOnLeft) anchorBounds.right + gap else anchorBounds.left - gap - popupContentSize.width
        val y = anchorBounds.center.y - popupContentSize.height / 2
        return IntOffset(
            x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
        )
    }
}
