package dev.shulhi.rex

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.foundation.shape.RoundedCornerShape
import dev.chrisbanes.haze.HazeState
import com.kyant.backdrop.Backdrop
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

/** Draws the window's geometry with one pane highlighted. */
@Composable internal fun PanePositionMap(layout: List<PanePlacement>,active: String,modifier: Modifier=Modifier,highContrast: Boolean=false,showOutline: Boolean=true,ink: androidx.compose.ui.graphics.Color?=null,swipe: SwipeMap?=null) {
    val scheme=MaterialTheme.colorScheme
    val highlighted=if(highContrast) lerp(scheme.primary,scheme.onSurface,.20f) else scheme.primary
    val tiledOpacity=if(highContrast) .34f else .16f
    val floatingOpacity=if(highContrast) .46f else .28f
    val outline=if(highContrast) scheme.onSurface.copy(alpha=.40f) else scheme.outlineVariant
    Canvas(modifier) {
        val mapWidth=minOf(size.width,size.height*4f/3f)
        val mapHeight=mapWidth*3f/4f
        val left=(size.width-mapWidth)/2f
        val top=(size.height-mapHeight)/2f
        val inset=2.dp.toPx();val gap=1.dp.toPx()
        val width=(mapWidth-2*inset).coerceAtLeast(0f);val height=(mapHeight-2*inset).coerceAtLeast(0f)
        val offset=swipe?.offset?.invoke() ?: 0f
        val source=layout.firstOrNull {it.id==swipe?.origin}
        val destination=layout.firstOrNull {it.id==if(offset<0) swipe?.previous else swipe?.next}
        val morph=source!=null && destination!=null && source.id!=destination.id
        fun drawPane(pane: PanePlacement,selected: Boolean) {
            val w=(pane.width*width-gap).coerceAtLeast(0f);val h=(pane.height*height-gap).coerceAtLeast(0f)
            val radius=minOf(2.dp.toPx(),w/2,h/2)
            drawRoundRect(if(ink!=null) ink.copy(alpha=if(selected) 1f else .28f) else if(selected) highlighted else scheme.onSurface.copy(alpha=if(pane.floating) floatingOpacity else tiledOpacity),
                Offset(left+inset+pane.x*width+gap/2,top+inset+pane.y*height+gap/2),Size(w,h),CornerRadius(radius))
        }
        layout.forEach {drawPane(it,!morph && it.id==active)}
        if(morph && source!=null && destination!=null) {
            val fraction=kotlin.math.abs(offset)
            fun blend(a: Float,b: Float)=a+(b-a)*fraction
            drawPane(source.copy(x=blend(source.x,destination.x),y=blend(source.y,destination.y),
                width=blend(source.width,destination.width),height=blend(source.height,destination.height)),true)
        }
        if(showOutline) drawRoundRect(outline,topLeft=Offset(left,top),size=Size(mapWidth,mapHeight),cornerRadius=CornerRadius(5.dp.toPx()),style=Stroke(.7.dp.toPx()))
    }
}
