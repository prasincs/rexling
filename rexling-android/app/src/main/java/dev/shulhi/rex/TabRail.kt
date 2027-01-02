package dev.shulhi.rex

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

internal enum class TabBarPosition(val label: String) { BOTTOM("Bottom"), LEFT("Left"), RIGHT("Right") }
internal const val MinWideSidebarWidth=172
internal const val MaxWideSidebarWidth=380

internal val sidebarActionSize=40.dp

internal enum class TabWidthClass(val title: String,val range: String,val key: String) {
    NARROW("Narrow","Under 440 dp","tab_layout_narrow"),
    MEDIUM("Medium","440–759 dp","tab_layout_medium"),
    WIDE("Wide","760 dp and up","tab_layout_wide");
    companion object {
        fun of(widthDp: Int): TabWidthClass = when {
            widthDp<440 -> NARROW
            widthDp<760 -> MEDIUM
            else -> WIDE
        }
    }
}

/** The current app window's width class, and its width in dp; both follow folding, rotation and split-screen resizes. */
@Composable internal fun currentTabWidth(): Pair<TabWidthClass,Int> {
    val width=LocalConfiguration.current.screenWidthDp
    return TabWidthClass.of(width) to width
}


@Composable internal fun BoxScope.SidebarResizeHandle(width: Dp,minWidth: Dp,maxWidth: Dp,atStart: Boolean,
    onPreview: (Dp?)->Unit,onCommit: (Dp)->Unit) {
    val density=LocalDensity.current
    val atLeftEdge=atStart==(LocalLayoutDirection.current==LayoutDirection.Ltr)
    var dragging by remember {mutableStateOf<Dp?>(null)}
    val resize=rememberDraggableState {delta->
        val adjustment=with(density) {delta.toDp()}*(if(atLeftEdge) 1f else -1f)
        dragging=((dragging ?: width)+adjustment).coerceIn(minWidth,maxWidth)
        onPreview(dragging)
    }
    Box(Modifier.align(if(atStart) Alignment.CenterEnd else Alignment.CenterStart)
        .size(20.dp,72.dp).semantics {
            contentDescription="Resize sidebar"
            progressBarRangeInfo=ProgressBarRangeInfo(width.value.coerceIn(minWidth.value,maxWidth.value),minWidth.value..maxWidth.value)
            setProgress {onCommit(it.coerceIn(minWidth.value,maxWidth.value).dp);true}
        }.draggable(resize,Orientation.Horizontal,onDragStarted={dragging=width},
            onDragStopped={dragging?.let(onCommit);dragging=null;onPreview(null)}),
        contentAlignment=if(atStart) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(Modifier.size(4.dp,34.dp).background(if(dragging!=null) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface.copy(alpha=.68f),CircleShape))
    }
}
