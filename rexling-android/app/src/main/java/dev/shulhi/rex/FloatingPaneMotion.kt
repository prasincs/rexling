package dev.shulhi.rex

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.math.sqrt

private val minimizeEasing=CubicBezierEasing(.4f,0f,.35f,1f)

internal class FloatingPaneMotion {
    var dockBounds by mutableStateOf<Rect?>(null)
    var workspaceOrigin by mutableStateOf(Offset.Zero)
    var restoring by mutableStateOf<String?>(null)
    var minimizing by mutableStateOf<FloatingPaneSnapshot?>(null)
        private set
    private val views=mutableMapOf<String,TerminalView>()
    private val viewports=mutableMapOf<String,Viewport>()

    private data class Viewport(val bounds: Rect,val shape: Shape)

    fun trackView(id: String,view: TerminalView) {views[id]=view}
    fun trackViewport(id: String,bounds: Rect,shape: Shape) {viewports[id]=Viewport(bounds,shape)}
    fun forget(id: String) {views.remove(id);viewports.remove(id)}

    fun capture(id: String,carouselPane: BlockItem?=null) {
        minimizing=null
        if(dockBounds==null) return
        val view=views[id]?.takeIf {it.isAttachedToWindow} ?: return
        val frame=view.screen ?: return
        val viewport=viewports[id] ?: return
        if(carouselPane!=null) {
            minimizing=FloatingPaneSnapshot(id,viewport.bounds,viewport.shape,carouselPane=carouselPane,frame=frame)
            return
        }
        val at=IntArray(2).also(view::getLocationInWindow)
        val source=Rect(at[0].toFloat(),at[1].toFloat(),(at[0]+view.width).toFloat(),(at[1]+view.height).toFloat())
        val bounds=viewport.bounds
        if(source.intersect(bounds).isEmpty) return
        // Match the live grid at the start of the animation. Downsample only on displays
        // where one full-size snapshot would exceed the 16 MB bitmap budget.
        val scale=minOf(1f,sqrt(4_000_000f/(bounds.width*bounds.height)))
        val bitmap=Bitmap.createBitmap((bounds.width*scale).roundToInt().coerceAtLeast(1),
            (bounds.height*scale).roundToInt().coerceAtLeast(1),Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(view.palette.background)
        val canvas=Canvas(bitmap)
        canvas.scale(scale,scale)
        canvas.translate(source.left-bounds.left,source.top-bounds.top)
        view.draw(canvas)
        minimizing=FloatingPaneSnapshot(id,bounds,viewport.shape,image=bitmap.asImageBitmap())
    }

    fun finishMinimize(snapshot: FloatingPaneSnapshot) {
        if(minimizing===snapshot) minimizing=null
    }
}

internal class FloatingPaneSnapshot(
    val id: String,val bounds: Rect,val shape: Shape,val image: ImageBitmap?=null,
    val carouselPane: BlockItem?=null,val frame: TerminalScreen?=null,
) {
    val progress=Animatable(1f)
}

@Composable internal fun Modifier.floatingPaneViewport(
    id: String,motion: FloatingPaneMotion?,shape: Shape=RoundedCornerShape(10.dp),
): Modifier {
    if(motion==null) return this
    val restoring=motion.restoring==id && motion.dockBounds!=null
    var viewport by remember(id,motion) {mutableStateOf(Rect.Zero)}
    val progress=remember(id,restoring) {Animatable(if(restoring) 0f else 1f)}
    LaunchedEffect(restoring) {
        if(restoring) {
            progress.animateTo(1f,tween(270,easing=FastOutSlowInEasing))
            if(motion.restoring==id) motion.restoring=null
        }
    }
    return onPlaced {
        val bounds=it.boundsInWindow()
        motion.trackViewport(id,bounds,shape)
        if(restoring) viewport=bounds
    }.then(if(restoring) Modifier.graphicsLayer {
        val dock=motion.dockBounds
        if(dock!=null && !viewport.isEmpty) towardsDock(progress.value,viewport.center,dock) else alpha=0f
    } else Modifier)
}

@Composable private fun MinimizeFloatingPaneEffect(
    motion: FloatingPaneMotion,confirmed: Boolean,replacementReady: ()->Boolean,
) {
    val snapshot=motion.minimizing ?: return
    val ready by rememberUpdatedState(replacementReady)
    LaunchedEffect(snapshot,confirmed) {
        if(confirmed) {
            // Hold the outgoing frame through the carousel's switch to the next stream.
            withTimeoutOrNull(400) {snapshotFlow {ready()}.first {it}}
            snapshot.progress.animateTo(0f,tween(270,easing=minimizeEasing))
        } else delay(3000)
        motion.finishMinimize(snapshot)
    }
}

@Composable internal fun MinimizingFloatingPane(
    motion: FloatingPaneMotion,confirmed: Boolean,modifier: Modifier=Modifier,replacementReady: ()->Boolean={true},
) {
    MinimizeFloatingPaneEffect(motion,confirmed,replacementReady)
    if(!confirmed) return
    val snapshot=motion.minimizing ?: return
    val image=snapshot.image ?: return
    val density=LocalDensity.current
    Image(image,null,modifier.absoluteOffset {
        val position=snapshot.bounds.topLeft-motion.workspaceOrigin
        IntOffset(position.x.roundToInt(),position.y.roundToInt())
    }.size(with(density) {snapshot.bounds.width.toDp()},with(density) {snapshot.bounds.height.toDp()})
        .graphicsLayer {
            clip=true
            shape=snapshot.shape
            applyFloatingMinimize(motion,snapshot)
        }.testTag("Minimizing floating pane"),contentScale=ContentScale.FillBounds)
}

internal fun GraphicsLayerScope.applyFloatingMinimize(motion: FloatingPaneMotion,snapshot: FloatingPaneSnapshot) {
    motion.dockBounds?.let {towardsDock(snapshot.progress.value,snapshot.bounds.center,it)}
}

private fun GraphicsLayerScope.towardsDock(progress: Float,center: Offset,dock: Rect) {
    val remaining=1f-progress
    translationX=(dock.center.x-center.x)*remaining
    translationY=(dock.center.y-center.y)*remaining
    scaleX=progress+remaining*(dock.width/size.width.coerceAtLeast(1f)).coerceAtMost(1f)
    scaleY=progress+remaining*(dock.height/size.height.coerceAtLeast(1f)).coerceAtMost(1f)
    alpha=(progress*4f).coerceAtMost(1f)
}
