package dev.shulhi.rex

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.LinearGradientShader
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeSourceRetention
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.glass.GlassOptics
import dev.chrisbanes.haze.glass.ContinuousRoundedCornerShape
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.SurfaceProfile
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.hazeSource

internal val LocalGlassEffects=compositionLocalOf {true}
internal val LocalThemeTransition=compositionLocalOf {false}
internal val LocalWorkspaceLiquidBackdrop=compositionLocalOf<Backdrop?> {null}
internal val LocalOverlayGlassLevel=compositionLocalOf {0}

internal data class OverlayGlassLevels(
    val light: Int=100,
    val dark: Int=0,
) {
    fun forAppearance(dark: Boolean) = if(dark) this.dark else light
}

@Composable internal fun Modifier.captureHaze(state: HazeState): Modifier =
    if(LocalThemeTransition.current) this else hazeSource(state)

@Composable internal fun rememberPaneControlBackdrop(visible: Boolean,background: Color): LayerBackdrop? =
    if(visible && Build.VERSION.SDK_INT>=Build.VERSION_CODES.TIRAMISU &&
        LocalGlassEffects.current && !LocalThemeTransition.current) {
        rememberLayerBackdrop {
            drawRect(background)
            drawContent()
        }
    } else null

@Composable internal fun Modifier.paneControlGlass(
    haze: HazeState,backdrop: Backdrop?,shape: Shape=CircleShape,tint: Color?=null,
    readable: Boolean=false,standaloneShadow: Boolean=true,minimumTint: Float=0f,
    frostLevel: Int=LocalOverlayGlassLevel.current,
): Modifier {
    val rounded=shape as? RoundedCornerShape
    if(backdrop==null || rounded==null) return noticeGlass(haze,shape,tint=tint,frosted=readable,
        standaloneShadow=standaloneShadow,lightOutline=true,minimumTint=minimumTint,frostLevel=frostLevel)
    val surface=MaterialTheme.colorScheme.surface
    val dark=surface.luminance()<.45f
    val frost=frostLevel/100f
    val fill=tint ?: lerp(surface,Color.White,if(dark) .12f else .64f)
    val opacity=(if(readable) .20f+.58f*frost else .04f+.52f*frost).coerceAtLeast(minimumTint)
    val blurRadius=(if(readable) 9.dp else 5.dp)*frost
    val shadowAlpha=(if(dark) .22f else .15f)*(.65f+.35f*frost)
    return drawBackdrop(
        backdrop=backdrop,shape={rounded},
        effects={
            if(blurRadius>0.dp) blur(blurRadius.toPx())
            // Keep the optical rim independent of the frost slider so details still bend at the edge.
            val height=minOf(13.dp.toPx(),rounded.topStart.toPx(size,this))
            val displacement=minOf((if(readable) 18.dp else 26.dp).toPx(),size.minDimension)
            lens(height,displacement,depthEffect=true)
        },
        highlight=if(dark) {{Highlight.Default.copy(width=.55.dp,alpha=.50f)}} else null,
        shadow=if(standaloneShadow) {{Shadow(radius=4.dp,color=Color.Black.copy(alpha=shadowAlpha))}} else null,
        onDrawSurface={drawRect(fill.copy(alpha=opacity))},
    )
}

private val softGlassOutlineColor=Color.Black.copy(alpha=.26f)
private val softGlassOutlineWidth=.7.dp
private const val softGlassHorizontalEdgeStrength=.42f

/** Refract the terminal backdrop while keeping foreground controls crisp. */
@Composable internal fun Modifier.paneFrost(
    haze: HazeState, shape: Shape, active: Boolean = false, darkSurface: Boolean = false,
    edge: Boolean = true, tint: Color? = null, opacity: Float? = null, blur: Dp = 20.dp,
    performanceMode: HazePerformanceMode = HazePerformanceMode.Default,
    darkOutline: Boolean = true,
    edgeLighting: Boolean = true,
    refraction: Dp? = null,
    lightOutline: Boolean = false,
): Modifier {
    val scheme = MaterialTheme.colorScheme
    val surface = if (darkSurface) Color(0xff171a20) else scheme.surface
    val resolvedTint = tint ?: if (active) scheme.primaryContainer else surface
    if (!LocalGlassEffects.current) {
        return clip(shape).background(resolvedTint.copy(alpha=1f),shape)
            .then(if(edge) Modifier.border(.5.dp,scheme.onSurface.copy(alpha=.10f),shape) else Modifier)
    }
    val tintOpacity = opacity ?: if (darkSurface || tint != null) .60f else if (active) .46f else .32f
    val rounded = shape != RectangleShape
    val useSoftOutline=lightOutline && surface.luminance()>=.45f
    val style = remember(surface, resolvedTint, tintOpacity, shape, blur, darkOutline, edgeLighting, refraction, useSoftOutline) {
        GlassStyle.regular.then {
            backgroundColor(surface)
            tint(resolvedTint.copy(alpha = tintOpacity))
            fallbackColor(resolvedTint.copy(alpha = .92f))
            shape(shape as? RoundedCornerShape ?: RoundedCornerShape(0.dp))
            optics(GlassOptics.regular.copy(
                blurRadius = OpticalSizeValue.Fixed(blur),
                refractionDisplacement = refraction ?: when {
                    !edgeLighting -> 0.dp
                    rounded -> 26.dp
                    else -> 8.dp
                },
            ))
            if (!edgeLighting) specularIntensity(0f)
            else if (rounded) specularIntensity(.52f)
            if(useSoftOutline) {
                edgeOutline(softGlassOutlineColor,softGlassOutlineWidth,topAndBottomStrength=softGlassHorizontalEdgeStrength)
            } else rimHighlight(0f, 0.dp, 0f)
            if (!darkOutline && !useSoftOutline) {
                edgeOutline(Color.Transparent, 0.dp)
                edgeShadow(Color.Transparent)
            }
        }
    }
    val edgeColor = scheme.onSurface.copy(alpha = .10f)
    val outline = when {
        useSoftOutline -> Modifier
        edgeLighting && shape is RoundedCornerShape -> {
            val dark = surface.luminance() < .45f
            val rim = remember(dark, edge, edgeColor) {
                Brush.linearGradient(
                    0f to Color.White.copy(alpha = if (dark) .28f else .52f),
                    .22f to Color.White.copy(alpha = if (dark) .09f else .17f),
                    .50f to (if (edge) edgeColor else Color.Transparent),
                    .77f to (if (edge) edgeColor else Color.Transparent),
                    1f to (if (dark) Color.White.copy(alpha = .14f) else edgeColor.copy(alpha = .19f)),
                )
            }
            Modifier.border(.75.dp, rim, shape)
        }
        edge -> Modifier.border(.5.dp, edgeColor, shape)
        else -> Modifier
    }
    // Captured sources align the glass with the terminal across popup and drawer windows.
    val input = HazeInput.Sources(haze, retention = HazeSourceRetention.ClearWhenUnavailable)
    val bounds=if(useSoftOutline) this else clip(shape)
    return bounds.hazeGlass(input, style, performanceMode = performanceMode)
        .then(outline)
}

@Composable
internal fun Modifier.paneIndicatorGlass(
    haze: HazeState, shape: Shape, blur: Dp = 3.dp,
    tintOpacity: Float? = null, tint: Color? = null, standaloneShadow: Boolean = true,
    refraction: Dp = 18.dp, innerShadow: Boolean = true,
    lightOutline: Boolean = false,
): Modifier {
    val scheme = MaterialTheme.colorScheme
    val surface = scheme.surface
    val dark = surface.luminance() < .45f
    val useSoftOutline=lightOutline && !dark
    val resolvedTint = tint ?: lerp(surface, Color.White, if (dark) .16f else .5f)
    val fallback = tint ?: lerp(surface, Color.White, if (dark) .13f else .35f)
    if (!LocalGlassEffects.current) {
        return clip(shape).background((tint ?: scheme.surfaceVariant).copy(alpha=1f),shape)
            .border(.5.dp,scheme.onSurface.copy(alpha=.14f),shape)
    }
    val style = remember(surface, resolvedTint, fallback, dark, shape, blur, tintOpacity, refraction, innerShadow, useSoftOutline) {
        GlassStyle.clear.then {
            when (shape) {
                is RoundedCornerShape -> shape(shape)
                is ContinuousRoundedCornerShape -> shape(shape)
                else -> error("Pane indicator glass requires a rounded shape")
            }
            backgroundColor(surface)
            tint(resolvedTint.copy(alpha = tintOpacity ?: if (dark) .34f else .27f))
            fallbackColor(fallback)
            optics {
                copy(
                    blurRadius = OpticalSizeValue.Fixed(blur),
                    refractionDisplacement = refraction,
                    depth = OpticalSizeValue.Fixed(.48f),
                )
            }
            surfaceProfile(SurfaceProfile.Lip)
            lightPosition(Alignment.TopStart)
            specularIntensity(.68f)
            if (!innerShadow) edgeShadow(Color.Transparent)
            chromaticAberrationStrength(0f)
            if(useSoftOutline) edgeOutline(softGlassOutlineColor,softGlassOutlineWidth,topAndBottomStrength=softGlassHorizontalEdgeStrength)
            else edgeOutline(Color.Black.copy(alpha = if (dark) .24f else .13f), .5.dp)
            rimHighlight(if (dark) .29f else .40f, .9.dp, .25f)
        }
    }
    val shadow = if (dark || !standaloneShadow) Modifier else Modifier.shadow(
        elevation = 4.dp, shape = shape, clip = false,
        ambientColor = Color.Black.copy(alpha = .32f),
        spotColor = Color.Black.copy(alpha = .44f),
    )
    val bounds=if(useSoftOutline) Modifier else Modifier.clip(shape)
    return then(shadow).then(bounds).hazeGlass(
        HazeInput.Sources(haze, retention = HazeSourceRetention.ClearWhenUnavailable), style,
    )
}

private val LightSidebarClearGlass=GlassStyle.clear.then {
    edgeShadow(Color.Black.copy(alpha=.20f))
    edgeOutline(softGlassOutlineColor,softGlassOutlineWidth,topAndBottomStrength=softGlassHorizontalEdgeStrength)
}

@Composable internal fun Modifier.lightSidebarGlass(
    haze: HazeState,shape: Shape=CircleShape,tint: Color=Color.White.copy(alpha=.12f),
): Modifier {
    val surface=MaterialTheme.colorScheme.surface
    if(!LocalGlassEffects.current) return clip(shape).background(surface)
        .border(.5.dp,MaterialTheme.colorScheme.outlineVariant,shape)
    val style=remember(surface,shape,tint) {
        LightSidebarClearGlass.then {
            when(shape) {
                is RoundedCornerShape -> shape(shape)
                is ContinuousRoundedCornerShape -> shape(shape)
                else -> error("Sidebar glass requires a rounded shape")
            }
            backgroundColor(surface)
            tint(tint)
            fallbackColor(surface)
        }
    }
    // Glass draws its own shape. An outer clip would cut off its outline.
    return hazeGlass(HazeInput.Sources(haze,retention=HazeSourceRetention.ClearWhenUnavailable),style)
}

@Composable internal fun Modifier.noticeGlass(
    haze: HazeState,shape: Shape,tint: Color?=null,frosted: Boolean=false,
    blur: Dp=if(frosted) 24.dp else 3.dp,tintOpacity: Float?=if(frosted) .82f else null,
    standaloneShadow: Boolean=true,lightOutline: Boolean=false,
    minimumTint: Float=0f,frostLevel: Int=LocalOverlayGlassLevel.current,
): Modifier {
    val surface=MaterialTheme.colorScheme.surface
    val dark=surface.luminance()<.45f
    val frost=frostLevel/100f
    val clearTint=if(frosted) .20f else .04f
    val fullTint=tintOpacity ?: if(dark) .34f else .27f
    val opacity=(clearTint+(fullTint-clearTint)*frost).coerceAtLeast(minimumTint)
    return paneIndicatorGlass(haze,shape,blur=blur*frost,tintOpacity=opacity,tint=tint,
        standaloneShadow=standaloneShadow,refraction=if(frosted) 4.dp else 14.dp-4.dp*frost,
        innerShadow=frost>.5f && !frosted,lightOutline=lightOutline)
}

@Composable internal fun Modifier.controlPillFrost(
    haze: HazeState?,
    shape: Shape,
    opacity: Float? = null,
    blur: Dp = 13.dp,
    edgeLighting: Boolean = true,
): Modifier {
    val surface = MaterialTheme.colorScheme.surface
    val tintOpacity = opacity ?: if (surface.luminance() < .45f) .66f else .50f
    return if (!LocalGlassEffects.current) {
        clip(shape).background(surface,shape)
    } else if (haze != null) {
        paneFrost(haze, shape, edge = false, opacity = tintOpacity, blur = blur, darkOutline = false,
            edgeLighting = edgeLighting)
    } else {
        background(surface.copy(alpha = tintOpacity), shape)
    }
}

@Composable internal fun Modifier.paneCaptionFrost(
    haze: HazeState,
    shape: Shape,
    edgeLighting: Boolean = true,
    edge: Boolean = edgeLighting,
): Modifier {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .45f
    return paneFrost(haze, shape, edge = edge, opacity = .68f.takeIf { dark },
        darkOutline = edgeLighting, edgeLighting = edgeLighting)
}

internal fun collapsedChromeTint(surface: Color): Color =
    if (surface.luminance() < .45f) lerp(surface, Color.White, .10f) else surface

@Composable internal fun Modifier.collapsedChromeFrost(
    haze: HazeState, surface: Color, radius: Dp = 8.dp,
    performanceMode: HazePerformanceMode = HazePerformanceMode.Default,
): Modifier = chromeBlur(haze, collapsedChromeTint(surface),
    opacity = if (surface.luminance() < .45f) .55f else .40f, radius = radius,
    performanceMode = performanceMode)

@Composable internal fun Modifier.chromeBlur(
    haze: HazeState, tint: Color, opacity: Float, radius: Dp = 20.dp, desaturate: Boolean = true,
    performanceMode: HazePerformanceMode = HazePerformanceMode.Default,
): Modifier {
    if(LocalThemeTransition.current) return background(tint.copy(alpha=.92f))
    val style = remember(tint, opacity, radius, desaturate) {
        val tintEffect = HazeColorEffect.tint(tint.copy(alpha = opacity))
        val colorEffects = if (desaturate) {
            val grayscale = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
            listOf(HazeColorEffect.colorFilter(grayscale), tintEffect)
        } else listOf(tintEffect)
        HazeBlurStyle {
            backgroundColor(tint)
            blurRadius(radius)
            noiseFactor(0f)
            colorEffects(colorEffects)
            fallbackColorEffect(HazeColorEffect.tint(tint.copy(alpha = .92f)))
        }
    }
    return clip(RectangleShape)
        .hazeBlur(HazeInput.Sources(haze, retention = HazeSourceRetention.ClearWhenUnavailable),style,
            performanceMode=performanceMode)
}

/** Blur only the edge where scrolling content meets a fixed control. */
@Composable internal fun Modifier.scrollEdgeHaze(
    background: Color,atTop: Boolean,extent: Dp=22.dp,input: HazeInput=HazeInput.Content,strength: ()->Float={1f},
): Modifier {
    val edgePx=with(LocalDensity.current) {extent.toPx()}
    val currentStrength by rememberUpdatedState(strength)
    val style=remember(background,atTop,edgePx) {
        val edge=object : ShaderBrush() {
            override fun createShader(size: Size): Shader {
                val extent=minOf(edgePx,size.height).coerceAtLeast(1f)
                val border=if(atTop) 0f else size.height
                val inner=if(atTop) extent else size.height-extent
                return LinearGradientShader(Offset(0f,border),Offset(0f,inner),listOf(Color.Black,Color.Transparent))
            }
        }
        HazeBlurStyle {
            backgroundColor(background)
            blurRadius(10.dp*currentStrength().coerceIn(0f,1f))
            noiseFactor(0f)
            colorEffects(emptyList())
            progressive(HazeProgressive.Brush(edge))
        }
    }
    return hazeBlur(input,style,performanceMode=HazePerformanceMode.Performance,expandLayerBounds=false)
}

/** Retain the captured backdrop through sheet/menu exit animations. */
@Composable internal fun rememberBackdropCapture(visible: Boolean): Boolean {
    var capture by androidx.compose.runtime.remember {androidx.compose.runtime.mutableStateOf(visible)}
    androidx.compose.runtime.LaunchedEffect(visible) {
        if(!visible) kotlinx.coroutines.delay(220)
        capture=visible
    }
    return visible || capture
}

/** Fade scrolled content toward the pane background, keeping the controls above it crisp. */
internal val LocalFooterDrawsFade=compositionLocalOf { false }

@Composable internal fun BoxScope.DockContentFade(surface: Color, clearance: Dp) {
    if(clearance <= 0.dp || LocalFooterDrawsFade.current) return
    val fade = remember(surface) {
        Brush.verticalGradient(0f to surface.copy(alpha=0f), .35f to surface.copy(alpha=.48f),
            .72f to surface.copy(alpha=.78f), 1f to surface.copy(alpha=.90f))
    }
    Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(clearance + 8.dp).background(fade))
}

internal fun Modifier.surfaceEdgeFade(surface: Color, atTop: Boolean): Modifier {
    val clear = surface.copy(alpha = 0f)
    val solidFraction = .45f
    return background(if (atTop) Brush.verticalGradient(0f to surface, solidFraction to surface, 1f to clear)
        else Brush.verticalGradient(0f to clear, 1f - solidFraction to surface, 1f to surface))
}
