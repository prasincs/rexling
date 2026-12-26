package dev.shulhi.rex

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

internal class WindowLiquidBackdrop(
    private val layer: LayerBackdrop,
    private val recordedFrame: MutableState<Unit>,
): Backdrop {
    var visibleSurfaces by mutableIntStateOf(0)
    private var sourceCoordinates by mutableStateOf<LayoutCoordinates?>(null,neverEqualPolicy())
    override val isCoordinatesDependent=true

    override fun DrawScope.drawBackdrop(
        density: Density,coordinates: LayoutCoordinates?,layerBlock: (GraphicsLayerScope.()->Unit)?,
    ) {
        // The popup window must redraw even if its layout stays fixed as the source updates.
        recordedFrame.value
        val source=sourceCoordinates?.takeIf {it.isAttached} ?: return
        val consumer=coordinates?.takeIf {it.isAttached} ?: return
        // Dialog and popup windows have their own origins.
        val offset=source.screenToLocal(consumer.localToScreen(Offset.Zero))
        if(!offset.x.isFinite() || !offset.y.isFinite()) return
        translate(-offset.x,-offset.y) {drawLayer(layer.graphicsLayer)}
    }

    fun source(): Modifier=Modifier.onGloballyPositioned {sourceCoordinates=it}.layerBackdrop(layer)
}

@Composable internal fun capturePopupLiquidBackdrop(backdrop: WindowLiquidBackdrop?): WindowLiquidBackdrop? {
    if(backdrop==null || !LocalGlassEffects.current || LocalThemeTransition.current) return null
    DisposableEffect(backdrop) {
        backdrop.visibleSurfaces++
        onDispose {backdrop.visibleSurfaces--}
    }
    return backdrop
}

@Composable internal fun rememberWindowLiquidBackdrop(): WindowLiquidBackdrop? {
    if(Build.VERSION.SDK_INT<Build.VERSION_CODES.TIRAMISU) return null
    val recordedFrame=remember {mutableStateOf(Unit,neverEqualPolicy())}
    val onDraw=remember<ContentDrawScope.()->Unit>(recordedFrame) {
        {
            drawContent()
            recordedFrame.value=Unit
        }
    }
    val layer=rememberLayerBackdrop(onDraw=onDraw)
    return remember(layer,recordedFrame) {WindowLiquidBackdrop(layer,recordedFrame)}
}
