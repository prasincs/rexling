package dev.shulhi.rex

import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import androidx.annotation.RequiresApi
import androidx.core.animation.doOnEnd
import androidx.core.graphics.ColorUtils
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

private const val MaxSplashHoldMs = 1200L
private const val GradientRevealMs = 150L
private const val CollapseMs = 350L
private const val CursorHoldMs = 170L
private const val LoadingMoveMs = 160L
private const val CursorFadeMs = 90L
private const val CursorPollMs = 100L
internal const val LoadingCursorBlinkMs = 500L
private const val CursorBlinkTicks = LoadingCursorBlinkMs / CursorPollMs
private const val ScrollbackSettleMs = 400L
private const val OpeningCursorSettleMs = 200L
private const val OpeningCursorWaitMs = 1200L

internal val LocalLaunchCursorVisible = staticCompositionLocalOf { false }
internal val LocalLaunchLatestTarget = staticCompositionLocalOf<((() -> LaunchCursor?) -> Unit)?> { null }
internal val LocalLaunchLoadingPosition = staticCompositionLocalOf<((LaunchLoadingPosition) -> Unit)?> { null }
internal data class LaunchLoadingPosition(val center: Offset, val openingTerminal: Boolean, val color: Int)
internal data class LaunchCursor(val bounds: RectF, val color: Int)

@RequiresApi(Build.VERSION_CODES.S)
internal fun Activity.installLaunchReveal(
    accentColor: () -> Int,
    terminalCursor: () -> LaunchCursor?,
    latestCursor: () -> LaunchCursor?,
    hasScrollback: () -> Boolean,
    terminalPending: () -> Boolean,
    loadingPosition: () -> LaunchLoadingPosition?,
    onVisibleChange: (Boolean) -> Unit,
): () -> Unit {
    var active: LaunchCursorReveal? = null
    splashScreen.setOnExitAnimationListener { splash ->
        val icon = splash.iconView
        val host = window.decorView as? ViewGroup
        if (icon == null || icon is SurfaceView || icon.width == 0 || icon.height == 0 ||
            host == null || host.width == 0 || host.height == 0 || !ValueAnimator.areAnimatorsEnabled()
        ) {
            splash.remove()
            return@setOnExitAnimationListener
        }

        active?.stop()
        val iconPosition = IntArray(2)
        val hostPosition = IntArray(2)
        icon.getLocationOnScreen(iconPosition)
        host.getLocationOnScreen(hostPosition)
        val logo = Picture().apply {
            val recording = beginRecording(icon.width, icon.height)
            try {
                icon.draw(recording)
            } finally {
                endRecording()
            }
        }
        val reveal = LaunchCursorReveal(
            host,
            getColor(R.color.launch_paper),
            accentColor(),
            logo,
            (iconPosition[0] - hostPosition[0]).toFloat(),
            (iconPosition[1] - hostPosition[1]).toFloat(),
            terminalCursor,
            latestCursor,
            hasScrollback,
            terminalPending,
            loadingPosition,
        ) {
            active = null
            onVisibleChange(false)
        }
        active = reveal
        reveal.layout(0, 0, host.width, host.height)
        host.overlay.add(reveal)
        splash.remove()
        onVisibleChange(true)
        reveal.start()
    }
    return { active?.stop() }
}

internal fun Activity.startConnectionCursorWarp(
    position: LaunchLoadingPosition,
    terminalCursor: () -> LaunchCursor?,
    latestCursor: () -> LaunchCursor?,
    hasScrollback: () -> Boolean,
    terminalPending: () -> Boolean,
    loadingPosition: () -> LaunchLoadingPosition?,
    onVisibleChange: (Boolean) -> Unit,
): (() -> Unit)? {
    val host = window.decorView as? ViewGroup ?: return null
    if (!host.isAttachedToWindow || host.width == 0 || host.height == 0 ||
        !ValueAnimator.areAnimatorsEnabled()
    ) return null

    val reveal = LaunchCursorReveal(
        host, position.color, position.color, null, 0f, 0f,
        terminalCursor, latestCursor, hasScrollback, terminalPending, loadingPosition,
    ) { onVisibleChange(false) }
    reveal.layout(0, 0, host.width, host.height)
    host.overlay.add(reveal)
    onVisibleChange(true)
    reveal.startFromBanner(position)
    return reveal::stop
}

private class LaunchCursorReveal(
    private val host: ViewGroup,
    private val backgroundColor: Int,
    private val cursorColor: Int,
    private val logo: Picture?,
    private val logoX: Float,
    private val logoY: Float,
    private val terminalCursor: () -> LaunchCursor?,
    private val latestCursor: () -> LaunchCursor?,
    private val hasScrollback: () -> Boolean,
    private val terminalPending: () -> Boolean,
    private val loadingPosition: () -> LaunchLoadingPosition?,
    private val onFinish: () -> Unit,
) : View(host.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density
    private val centerX = logoX + (logo?.width ?: 0) / 2f
    private val centerY = logoY + (logo?.height ?: 0) / 2f
    private val cursorWidth = 8f * density
    private val cursorHeight = 17f * density

    private val waitingCursor = RectF(centerX - cursorWidth / 2, centerY - cursorHeight / 2,
        centerX + cursorWidth / 2, centerY + cursorHeight / 2)
    private val bounds = RectF()
    private var destination: LaunchCursor? = null
    private val cloudSeed = if (logo != null) Random.nextInt() else 0
    private var clouds: List<Shader> = emptyList()
    private var gradientReveal = 0f
    private var collapse = 0f
    private var collapseMs = 0f
    private var travel = 0f
    private var opacity = 1f
    private var animator: ValueAnimator? = null
    private var stopped = false
    private var waitedMs = GradientRevealMs
    private var blinkTick = 0
    private var terminalReadyAt: Long? = null
    private var sawOpeningTerminal = false
    private var previousCursorBounds: RectF? = null
    private val waitToCollapse = Runnable(::collapseWhenReady)
    private val waitForCursor = Runnable(::checkCursor)

    fun start() {
        animate(GradientRevealMs, onFrame = {
            gradientReveal = smoothStep(stage(it, 0f, GradientRevealMs.toFloat()))
        }, onEnd = ::collapseWhenReady)
    }

    fun startFromBanner(position: LaunchLoadingPosition) {
        waitingCursor.set(loadingCursorBounds(position))
        collapse = 1f
        collapseMs = CollapseMs.toFloat()
        sawOpeningTerminal = true
        invalidate()
        host.post(waitForCursor)
    }

    private fun collapseWhenReady() {
        if (waitedMs < MaxSplashHoldMs && terminalPending() && terminalCursor() == null) {
            waitedMs += CursorPollMs
            host.postDelayed(waitToCollapse, CursorPollMs)
            return
        }
        loadingPosition()?.let { waitingCursor.set(loadingCursorBounds(it)) }
        animate(CollapseMs, onFrame = { elapsed ->
            collapseMs = elapsed
            collapse = smoothStep(stage(elapsed, 0f, CollapseMs.toFloat()))
        }) {
            host.postDelayed(waitForCursor, CursorHoldMs)
        }
    }

    private fun loadingCursorBounds(position: LaunchLoadingPosition): RectF {
        val origin = IntArray(2)
        host.getLocationOnScreen(origin)
        val x = position.center.x - origin[0]
        val y = position.center.y - origin[1]
        return RectF(x - cursorWidth / 2, y - cursorHeight / 2, x + cursorWidth / 2, y + cursorHeight / 2)
    }

    private fun moveToLoadingSlot(): Boolean {
        val position = loadingPosition() ?: return false
        val next = loadingCursorBounds(position)
        if (abs(next.centerX() - waitingCursor.centerX()) < 1f &&
            abs(next.centerY() - waitingCursor.centerY()) < 1f
        ) return false
        destination = LaunchCursor(next, cursorColor)
        opacity = 1f
        blinkTick = 0
        animate(LoadingMoveMs, onFrame = { travel = stage(it, 0f, LoadingMoveMs.toFloat()) }) {
            waitingCursor.set(next)
            destination = null
            travel = 0f
            checkCursor()
        }
        return true
    }

    private fun checkCursor() {
        val cursor = terminalCursor()
        val pending = cursor == null && terminalPending()
        if (loadingPosition()?.openingTerminal == true) sawOpeningTerminal = true
        val now = SystemClock.uptimeMillis()
        if (pending) terminalReadyAt = null
        else if (terminalReadyAt == null) terminalReadyAt = now
        val latest = if (cursor == null && !pending) latestCursor() else null
        val readyForMs = now - (terminalReadyAt ?: now)
        // Scrollback can be reported before the floating button has measured its bounds.
        val waitingForLatest = cursor == null && latest == null && hasScrollback() && readyForMs < OpeningCursorWaitMs
        val settling = if (sawOpeningTerminal) {
            // The first frame can precede the prompt or still be sized for the previous viewport.
            val cursorStable = cursor != null && cursor.bounds == previousCursorBounds &&
                readyForMs >= OpeningCursorSettleMs
            !cursorStable && readyForMs < OpeningCursorWaitMs
        } else {
            cursor == null && readyForMs < ScrollbackSettleMs
        }
        previousCursorBounds = cursor?.bounds?.let(::RectF)
        if (pending || settling || waitingForLatest) {
            if (moveToLoadingSlot()) return
            opacity = if ((blinkTick++ / CursorBlinkTicks) % 2 == 0L) 1f else 0f
            invalidate()
            host.postDelayed(waitForCursor, CursorPollMs)
            return
        }

        val target = cursor ?: latest
        destination = target?.also {
            val origin = IntArray(2)
            host.getLocationOnScreen(origin)
            it.bounds.offset(-origin[0].toFloat(), -origin[1].toFloat())
        }
        val warpMs = if (target == null) 0L else MarkerWarpMs.toLong()
        val startOpacity = if (target == null) opacity else 1f
        animate(warpMs + CursorFadeMs, onFrame = { elapsed ->
            travel = if (warpMs == 0L) 0f else stage(elapsed, 0f, warpMs.toFloat())
            opacity = startOpacity * (1f - stage(elapsed, warpMs.toFloat(), (warpMs + CursorFadeMs).toFloat()))
        }, onEnd = ::stop)
    }

    private fun animate(durationMs: Long, onFrame: (Float) -> Unit, onEnd: () -> Unit) {
        animator = ValueAnimator.ofFloat(0f, durationMs.toFloat()).apply {
            duration = durationMs
            interpolator = LinearInterpolator()
            addUpdateListener {
                onFrame(it.animatedValue as Float)
                invalidate()
            }
            doOnEnd {
                animator = null
                if (!stopped) onEnd()
            }
        }
        animator?.start()
    }

    fun stop() {
        if (stopped) return
        stopped = true
        animator?.cancel()
        host.removeCallbacks(waitToCollapse)
        host.removeCallbacks(waitForCursor)
        host.overlay.remove(this)
        onFinish()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (logo == null || w == 0 || h == 0) return
        val random = Random(cloudSeed)
        val shorterSide = minOf(w, h)
        val accent = ColorUtils.blendARGB(backgroundColor, cursorColor, .78f)
        val lightBlue = ColorUtils.blendARGB(backgroundColor, Color.WHITE, .38f)
        val deepBlue = ColorUtils.blendARGB(backgroundColor, Color.BLACK, .24f)
        val colors = intArrayOf(deepBlue, lightBlue, accent, lightBlue)
        clouds = List(random.nextInt(9, 14)) { index ->
            val color = colors[index % colors.size]
            val x = w * random.nextDouble(.08, .92).toFloat()
            val y = h * random.nextDouble(.08, .92).toFloat()
            val size = random.nextFloat()
            val radius = shorterSide * (.13f + .43f * size * size)
            val aspect = random.nextDouble(.55, 1.15).toFloat()
            val matrix = Matrix().apply {
                setScale(radius, radius * aspect)
                postRotate(random.nextDouble(-75.0, 75.0).toFloat())
                postTranslate(x, y)
            }
            RadialGradient(0f, 0f, 1f,
                intArrayOf(color, ColorUtils.setAlphaComponent(color, 110), ColorUtils.setAlphaComponent(color, 0)),
                floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP,
            ).apply { setLocalMatrix(matrix) }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val target = destination
        if (target != null && collapse == 1f) {
            val start = Rect(waitingCursor.left, waitingCursor.top, waitingCursor.right, waitingCursor.bottom)
            val end = target.bounds.let { Rect(it.left, it.top, it.right, it.bottom) }
            val vertical = abs(end.center.y - start.center.y) >= abs(end.center.x - start.center.x)
            val warped = warpMarker(start, end, travel, vertical)
            val position = FastOutSlowInEasing.transform(travel)
            val x = lerp(start.center.x, end.center.x, position)
            val y = lerp(start.center.y, end.center.y, position)
            val halfWidth = warped.width / 2f
            val halfHeight = warped.height / 2f
            bounds.set(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight)
        } else {
            bounds.set(
                lerp(0f, waitingCursor.left, collapse),
                lerp(0f, waitingCursor.top, collapse),
                lerp(width.toFloat(), waitingCursor.right, collapse),
                lerp(height.toFloat(), waitingCursor.bottom, collapse),
            )
        }

        val rounding = density * 2f * collapse * (1f - travel)
        val collapsingColor = ColorUtils.blendARGB(backgroundColor, cursorColor, collapse)
        paint.color = ColorUtils.blendARGB(collapsingColor, target?.color ?: cursorColor, travel)
        paint.alpha = (opacity * 255).roundToInt()
        canvas.drawRoundRect(bounds, rounding, rounding, paint)

        val gradientOpacity = .78f * gradientReveal * (1f - smoothStep(stage(collapseMs, 80f, 300f)))
        if (gradientOpacity > 0f && clouds.isNotEmpty()) {
            paint.alpha = (gradientOpacity * 255).roundToInt()
            for (cloud in clouds) {
                paint.shader = cloud
                canvas.drawRoundRect(bounds, rounding, rounding, paint)
            }
            paint.shader = null
        }

        val logoOpacity = 1f - stage(collapseMs, 110f, 294f)
        if (logo != null && logoOpacity > 0f) {
            val save = canvas.save()
            canvas.clipRect(bounds)
            val scale = lerp(1f, 0.18f, collapse)
            canvas.scale(scale, scale, centerX, centerY)
            canvas.translate(logoX, logoY)
            if (logoOpacity < 1f) {
                canvas.saveLayerAlpha(0f, 0f, logo.width.toFloat(), logo.height.toFloat(),
                    (logoOpacity * 255).roundToInt())
            }
            canvas.drawPicture(logo)
            canvas.restoreToCount(save)
        }
    }

    private fun stage(value: Float, start: Float, end: Float): Float =
        ((value - start) / (end - start)).coerceIn(0f, 1f)

    private fun smoothStep(fraction: Float): Float =
        fraction * fraction * (3f - 2f * fraction)

    private fun lerp(start: Float, end: Float, fraction: Float): Float =
        start + (end - start) * fraction
}
