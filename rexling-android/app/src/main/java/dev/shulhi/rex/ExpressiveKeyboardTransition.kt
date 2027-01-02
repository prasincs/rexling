package dev.shulhi.rex

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.imeAnimationSource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import kotlin.math.roundToInt
import androidx.compose.animation.core.keyframes
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility

private val LocalDockMotion = staticCompositionLocalOf<SharedTransitionScope?> { null }
private val LocalDockVisibility = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

@Composable
internal fun DockMotionHost(enabled: Boolean, content: @Composable () -> Unit) {
    if (enabled) {
        SharedTransitionLayout(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalDockMotion provides this) {
                Box(Modifier.fillMaxSize()) { content() }
            }
        }
    } else content()
}

private val LocalDockBounce = staticCompositionLocalOf<() -> Float> { { 0f } }

internal val LocalHoldKeyboardColors = staticCompositionLocalOf { false }

private val LocalDockLag = staticCompositionLocalOf<() -> Float> { { 0f } }
private val LocalToolbarDrop = staticCompositionLocalOf<() -> Float> { { 0f } }

/** Release the toolbar space under the compact dock, ending just above the gesture inset. */
@Composable
internal fun Modifier.dockLandingSpace(): Modifier {
    val drop = LocalToolbarDrop.current
    val navigation = WindowInsets.navigationBars
    return clipToBounds().layout { measurable, constraints ->
        val toolbar = measurable.measure(constraints)
        val travel = (toolbar.height - navigation.getBottom(this)).coerceAtLeast(0)
        val height = toolbar.height - (travel * drop()).roundToInt()
        layout(toolbar.width, height) { toolbar.place(0, 0) }
    }
}

internal enum class DockPart { Title, Keyboard }

@Composable
internal fun Modifier.dockMorph(part: DockPart): Modifier {
    val scope = LocalDockMotion.current ?: return this
    val visibility = LocalDockVisibility.current ?: return this
    val spring = MaterialTheme.motionScheme.defaultSpatialSpec<androidx.compose.ui.geometry.Rect>()
    val bounce = LocalDockBounce.current
    val lag = LocalDockLag.current
    return with(scope) {
        this@dockMorph.sharedBounds(
            rememberSharedContentState(part), visibility,
            boundsTransform = { _, _ -> spring },
            resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
        ).graphicsLayer {
            val lift = bounce()
            translationY = -lag() - 14.dp.toPx() * lift
        }
    }
}

/** Both control rows float above the terminal. Only Android's IME insets resize the viewport. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExpressiveKeyboardTransition(typing: Boolean, bounceOnClose: Boolean=true,
    persistentToolbar: Boolean=false, ime: WindowInsets=WindowInsets.ime, target: WindowInsets=WindowInsets.imeAnimationTarget,
    content: @Composable (Boolean) -> Unit) {
    if (!ValueAnimator.areAnimatorsEnabled()) {
        content(typing)
        return
    }
    val motion = MaterialTheme.motionScheme
    val bounce = remember { Animatable(0f) }
    val drop = remember { Animatable(0f) }
    val density = LocalDensity.current
    val source = WindowInsets.imeAnimationSource
    val navigation = WindowInsets.navigationBars
    fun clearance(insets: WindowInsets) =
        (insets.getBottom(density) - navigation.getBottom(density)).coerceAtLeast(0).toFloat()
    val fallingHeight = remember { Animatable(0f) }
    var compact by remember { mutableStateOf(typing) }
    var previousTyping by remember { mutableStateOf(typing) }
    LaunchedEffect(typing, bounceOnClose, persistentToolbar) {
        val opening = typing && !previousTyping
        previousTyping = typing
        bounce.snapTo(0f)
        if (typing || !bounceOnClose) {
            drop.snapTo(0f)
            fallingHeight.snapTo(0f)
        }
        if (!typing && compact && persistentToolbar) {
            // Keep the key row at full height while the IME carries it down.
            // The outgoing keyboard surface fades only once the row has landed.
            snapshotFlow { clearance(ime) }.first { it == 0f }
        } else if (!typing && compact && bounceOnClose) {
            val start = maxOf(clearance(ime), clearance(source))
            if (start > 0f) {
                fallingHeight.snapTo(start)
                fallingHeight.animateTo(0f, tween(175, delayMillis = 55, easing = FastOutLinearInEasing))
            }
            snapshotFlow { clearance(ime) }.first { it == 0f }
            drop.animateTo(1f, tween(100, easing = FastOutLinearInEasing))
            bounce.animateTo(0f, keyframes {
                durationMillis = 155
                0f at 0 using LinearOutSlowInEasing
                1f at 65 using FastOutLinearInEasing
            })
        }
        compact = typing
        if (opening) {
            // Insets push both dock parts up. Add one shared overshoot near the top
            // of the IME travel, without changing the toolbar or terminal height.
            snapshotFlow {
                val destination = clearance(target)
                destination > 0f && clearance(ime) >= destination * .82f
            }.first { it }
            bounce.animateTo(0f, keyframes {
                durationMillis = 290
                0f at 0 using LinearOutSlowInEasing
                .8f at 78 using FastOutLinearInEasing
                -.13f at 190 using LinearOutSlowInEasing
            })
        }
    }
    AnimatedContent(
        targetState = typing || (compact && (bounceOnClose || persistentToolbar)),
        contentAlignment = Alignment.BottomCenter,
        label = "Workspace keyboard controls",
        transitionSpec = {
            (fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()))
                .using(SizeTransform(clip = false) { _, _ -> motion.defaultSpatialSpec() })
        },
    ) { showKeys ->
        // A departing key can still be visible while the new controls accept input.
        val input = if (showKeys == typing) Modifier else Modifier
            .clearAndSetSemantics { hideFromAccessibility() }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            }
        CompositionLocalProvider(LocalHoldKeyboardColors provides (persistentToolbar && showKeys && !typing),
            LocalDockVisibility provides this, LocalDockLag provides { if(showKeys && !typing) (fallingHeight.value - clearance(ime)).coerceAtLeast(0f) else 0f },
            LocalToolbarDrop provides { if(showKeys && !typing) drop.value else 0f },
            LocalDockBounce provides { if(showKeys) bounce.value else 0f }) { Box(input) { content(showKeys) } }
    }
}
