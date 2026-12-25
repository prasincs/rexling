package dev.shulhi.rex

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlin.math.PI
import kotlin.math.cos

internal const val MarkerWarpMs = 230

internal fun workingBarBrightness(phase: Float): Float = (.725-.275*cos(phase*2*PI)).toFloat()

/** Vertical markers fill upward; horizontal markers fill across the tab. */
internal fun DrawScope.drawTabMarker(
    color: Color,origin: Offset,size: Size,percent: Int?,brightness: Float,vertical: Boolean=false,
    rimFrame: Rect?=Rect(Offset.Zero,this.size),rimOnBothSides: Boolean=false,opacity: Float=1f,
) {
    val strength=brightness*opacity
    rimFrame?.let {drawTabMarkerRim(color,strength,it,vertical,rimOnBothSides)}
    if(percent!=null) drawRoundRect(color.copy(alpha=.18f*opacity),origin,size,CornerRadius(size.minDimension/2f))
    val fraction=(percent ?: 100).coerceIn(0,100)/100f
    if(fraction==0f) return
    val fill=if(vertical) size.copy(height=size.height*fraction) else size.copy(width=size.width*fraction)
    val start=if(vertical) origin.copy(y=origin.y+size.height-fill.height) else origin
    if(fill.isEmpty()) return

    val radius=fill.minDimension/2f
    val top=lerp(color,Color.White,.30f).copy(alpha=strength)
    val edge=lerp(color,Color.Black,.20f).copy(alpha=.52f*strength)
    val body=Brush.verticalGradient(
        0f to top,
        .45f to color.copy(alpha=strength),
        1f to lerp(color,Color.Black,.13f).copy(alpha=strength),
        startY=start.y,endY=start.y+fill.height,
    )
    drawRoundRect(body,start,fill,CornerRadius(radius))
    val stroke=minOf(.45.dp.toPx(),radius)
    drawRoundRect(edge,start+Offset(stroke/2f,stroke/2f),
        Size(fill.width-stroke,fill.height-stroke),CornerRadius(radius-stroke/2f),style=Stroke(stroke))
}


private fun DrawScope.drawTabMarkerRim(color: Color,brightness: Float,frame: Rect,vertical: Boolean,bothSides: Boolean) {
    if(frame.isEmpty) return
    val stroke=1.dp.toPx()
    val tint=color.copy(alpha=.42f*brightness)
    val fade=color.copy(alpha=0f)
    if(vertical) {
        val rim=Brush.verticalGradient(0f to fade,.22f to tint,.78f to tint,1f to fade,
            startY=frame.top,endY=frame.bottom)
        val leadingX=if(layoutDirection==LayoutDirection.Ltr) frame.left+stroke else frame.right-stroke
        drawLine(rim,Offset(leadingX,frame.top),Offset(leadingX,frame.bottom),strokeWidth=stroke)
        if(bothSides) {
            val trailingX=frame.left+frame.right-leadingX
            drawLine(rim,Offset(trailingX,frame.top),Offset(trailingX,frame.bottom),strokeWidth=stroke)
        }
    } else {
        val rim=Brush.horizontalGradient(0f to fade,.22f to tint,.78f to tint,1f to fade,
            startX=frame.left,endX=frame.right)
        val y=frame.bottom-stroke
        drawLine(rim,Offset(frame.left,y),Offset(frame.right,y),strokeWidth=stroke)
    }
}

internal fun Density.tabMarkerBounds(
    size: Size,layoutDirection: LayoutDirection,vertical: Boolean,leading: Dp=5.dp,
): Rect {
    val thickness=3.dp.toPx()
    val inset=5.dp.toPx()
    val rtl=layoutDirection==LayoutDirection.Rtl
    if(vertical) {
        val start=leading.toPx()
        val x=if(rtl) size.width-start-thickness else start
        val height=22.dp.toPx()
        return Rect(Offset(x,(size.height-height)/2),Size(thickness,height))
    }
    val start=leading.toPx()
    val width=(size.width-start-inset).coerceAtLeast(0f)
    return Rect(Offset(if(rtl) inset else start,size.height-thickness-inset),Size(width,thickness))
}

@Composable internal fun rememberTabMarkerWarp(selected: String,session: String,vertical: Boolean): TabMarkerWarp {
    val warp=remember(session,vertical) {TabMarkerWarp(selected,vertical)}
    LaunchedEffect(warp,selected) {warp.select(selected)}
    return warp
}

/** Draw one shared marker while its leading and trailing edges travel between items. */
internal class TabMarkerWarp(initial: String,private val vertical: Boolean) {
    private val progress=Animatable(1f)
    private data class Anchor(val marker: Rect,val row: Rect)

    private val anchors=mutableStateMapOf<String,Anchor>()
    private var list: LayoutCoordinates?=null
    private var settled by mutableStateOf(initial)
    private var movingTo by mutableStateOf(initial)
    private var from by mutableStateOf<Rect?>(null)
    private var lastDrawn: Rect?=null

    fun stationary(selected: String)=settled==selected && from==null

    suspend fun select(selected: String) {
        if(stationary(selected)) return
        val start=lastDrawn
        if(start!=null && anchors[selected]!=null) {
            progress.snapTo(0f)
            from=start
            movingTo=selected
            progress.animateTo(1f,tween(MarkerWarpMs,easing=LinearEasing))
        }
        settled=selected
        from=null
    }

    fun item(id: String,density: Density,direction: LayoutDirection,leading: Dp=5.dp): Modifier =
        Modifier.onGloballyPositioned {item->
            val viewport=list?.takeIf {it.isAttached} ?: return@onGloballyPositioned
            val bounds=viewport.localBoundingBoxOf(item,clipBounds=false)
            val marker=density.tabMarkerBounds(bounds.size,direction,vertical,leading).translate(bounds.topLeft)
            if(marker.overlaps(Rect(Offset.Zero,Size(viewport.size.width.toFloat(),viewport.size.height.toFloat()))))
                anchors[id]=Anchor(marker,bounds)
            else anchors.remove(id)
        }

    fun forget(id: String) {anchors.remove(id)}

    fun currentMarker(selected: String): Rect? {
        val target=anchors[selected]?.marker
        if(stationary(selected)) return target
        val start=from.takeIf {movingTo==selected}
        return if(start!=null && target!=null) warpMarker(start,target,progress.value,vertical)
        else lastDrawn ?: target
    }

    fun overlay(selected: String,color: Color,percent: Int?,rimOnBothSides: Boolean=false,showRim: Boolean=true): Modifier = Modifier.onPlaced {list=it}.drawWithContent {
        drawContent()
        val anchor=anchors[selected]
        val marker=currentMarker(selected)
        lastDrawn=marker
        if(!stationary(selected) && marker!=null) {
            val rimFrame=anchor?.takeIf {showRim}?.let {
                Rect(marker.left+it.row.left-it.marker.left,marker.top+it.row.top-it.marker.top,
                    marker.right+it.row.right-it.marker.right,marker.bottom+it.row.bottom-it.marker.bottom)
            }
            clipRect {drawTabMarker(color,marker.topLeft,marker.size,percent,1f,vertical,rimFrame,rimOnBothSides)}
        }
    }
}

internal fun warpMarker(start: Rect,end: Rect,progress: Float,vertical: Boolean): Rect {
    val lead=FastOutSlowInEasing.transform((progress/.76f).coerceIn(0f,1f))
    val trail=FastOutSlowInEasing.transform(((progress-.20f)/.80f).coerceIn(0f,1f))
    val movingForward=if(vertical) end.center.y>=start.center.y else end.center.x>=start.center.x
    val near=if(movingForward) trail else lead
    val far=if(movingForward) lead else trail
    return if(vertical) Rect(
        lerp(start.left,end.left,progress),lerp(start.top,end.top,near),
        lerp(start.right,end.right,progress),lerp(start.bottom,end.bottom,far),
    ) else Rect(
        lerp(start.left,end.left,near),lerp(start.top,end.top,progress),
        lerp(start.right,end.right,far),lerp(start.bottom,end.bottom,progress),
    )
}
