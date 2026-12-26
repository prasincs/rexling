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

/** Read-only map of the same server geometry shown in the pane drawer. */
@Composable internal fun PaneSwitchMinimap(
    layout: List<PanePlacement>,active: String,modifier: Modifier=Modifier,hazeState: HazeState?=null,
    backdrop: Backdrop?=null,
) {
    val localHaze=remember {HazeState()}
    val haze=hazeState ?: localHaze
    val dark=MaterialTheme.colorScheme.surface.luminance()<.45f
    PanePositionMap(layout,active,
        modifier.paneControlGlass(haze,backdrop,RoundedCornerShape(5.dp))
            .semantics {contentDescription="Pane switch layout";stateDescription=active},
        highContrast=dark, showOutline=false)
}

/** Draws the window's geometry with one pane highlighted. */
@Composable internal fun PanePositionMap(layout: List<PanePlacement>,active: String,modifier: Modifier=Modifier,highContrast: Boolean=false,showOutline: Boolean=true) {
    val scheme=MaterialTheme.colorScheme
    val highlighted=if(highContrast) lerp(scheme.primary,scheme.onSurface,.20f) else scheme.primary
    val tiledOpacity=if(highContrast) .34f else .16f
    val floatingOpacity=if(highContrast) .46f else .28f
    val outline=if(highContrast) scheme.onSurface.copy(alpha=.40f) else scheme.outlineVariant
    Canvas(modifier) {
        val inset=2.dp.toPx();val gap=1.dp.toPx()
        val width=(size.width-2*inset).coerceAtLeast(0f);val height=(size.height-2*inset).coerceAtLeast(0f)
        layout.forEach {pane->
            val w=(pane.width*width-gap).coerceAtLeast(0f);val h=(pane.height*height-gap).coerceAtLeast(0f)
            val radius=minOf(2.dp.toPx(),w/2,h/2)
            drawRoundRect(if(pane.id==active) highlighted else scheme.onSurface.copy(alpha=if(pane.floating) floatingOpacity else tiledOpacity),
                Offset(inset+pane.x*width+gap/2,inset+pane.y*height+gap/2),Size(w,h),CornerRadius(radius))
        }
        if(showOutline) drawRoundRect(outline,cornerRadius=CornerRadius(5.dp.toPx()),style=Stroke(.7.dp.toPx()))
    }
}
