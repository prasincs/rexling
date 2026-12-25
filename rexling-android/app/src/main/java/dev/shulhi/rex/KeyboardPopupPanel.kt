package dev.shulhi.rex

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState

internal class KeyboardPopupBackdrop(val haze: HazeState,val liquid: WindowLiquidBackdrop?) {
    var visiblePanels by mutableStateOf(0)
    fun source(): Modifier=liquid?.source() ?: Modifier
}

@Composable internal fun rememberKeyboardPopupBackdrop(
    haze: HazeState,liquid: WindowLiquidBackdrop?=rememberWindowLiquidBackdrop(),
): KeyboardPopupBackdrop = remember(haze,liquid) {KeyboardPopupBackdrop(haze,liquid)}

internal val LocalKeyboardPopupBackdrop=staticCompositionLocalOf<KeyboardPopupBackdrop?> {null}
internal val LocalKeyboardPopupColors=staticCompositionLocalOf<ColorScheme?> {null}

@Composable internal fun KeyboardPopupPanel(
    modifier: Modifier=Modifier,shape: RoundedCornerShape=RoundedCornerShape(16.dp),content: @Composable ()->Unit,
) {
    val backdrop=LocalKeyboardPopupBackdrop.current
    val standaloneHaze=remember {HazeState()}
    val haze=backdrop?.haze ?: standaloneHaze
    val liquid=backdrop?.liquid.takeIf {LocalGlassEffects.current && !LocalThemeTransition.current}
    if(backdrop!=null && LocalGlassEffects.current) DisposableEffect(backdrop,liquid) {
        backdrop.visiblePanels++
        if(liquid!=null) liquid.visibleSurfaces++
        onDispose {
            if(liquid!=null) liquid.visibleSurfaces--
            backdrop.visiblePanels--
        }
    }
    val colors=LocalKeyboardPopupColors.current ?: MaterialTheme.colorScheme
    MaterialTheme(colorScheme=colors) {
        val glass=if(liquid!=null) Modifier.paneControlGlass(haze,liquid,shape,
            tint=colors.surface,readable=true,frostLevel=100)
            else Modifier.paneFrost(haze,shape,opacity=.72f,blur=16.dp,refraction=8.dp,darkOutline=false)
        Box(modifier.then(glass)) {
            CompositionLocalProvider(LocalContentColor provides colors.onSurface,content=content)
        }
    }
}
