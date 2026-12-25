package dev.shulhi.rex

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first

@Composable
internal fun rememberTerminalTabFade(
    session: String,tab: String,durationMillis: Int,easing: Easing=LinearOutSlowInEasing,frameReady: ()->Boolean,
): State<Float> {
    var previousTab by remember(session) {mutableStateOf(tab)}
    val progress=remember(session,tab) {
        Animatable(if(previousTab.isNotEmpty() && tab.isNotEmpty() && tab!=previousTab) 0f else 1f)
    }
    val ready by rememberUpdatedState(frameReady)
    val duration by rememberUpdatedState(durationMillis)
    val fadeEasing by rememberUpdatedState(easing)
    LaunchedEffect(progress) {
        previousTab=tab
        if(progress.value<1f) {
            snapshotFlow {ready()}.first {it}
            progress.animateTo(1f,tween(duration,easing=fadeEasing))
        }
    }
    return progress.asState()
}

@Composable
internal fun Modifier.terminalTabReveal(
    background: Color,progress: State<Float>,position: TabBarPosition,frameReady: ()->Boolean,
): Modifier {
    val rtl=LocalLayoutDirection.current==LayoutDirection.Rtl
    val side=position!=TabBarPosition.BOTTOM
    val direction=if((position==TabBarPosition.LEFT)!=rtl) 1f else -1f
    return graphicsLayer {
        val remaining=1f-progress.value
        val amount=if(remaining>0f && frameReady()) remaining else 0f
        scaleX=1f-.05f*amount
        scaleY=scaleX
        translationX=if(side) direction*minOf(size.width*.025f,16.dp.toPx())*amount else 0f
        translationY=if(side) 0f else -minOf(size.height*.025f,16.dp.toPx())*amount
        shape=if(amount>0f) RoundedCornerShape(16.dp*amount) else RectangleShape
        clip=amount>0f
    }.drawWithContent {
        drawContent()
        // Tint the first ready frame without changing the loading view.
        val tint=(1f-progress.value)*.28f
        if(tint>0f && frameReady()) drawRect(background.copy(alpha=tint))
    }
}
