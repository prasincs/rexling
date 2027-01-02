package dev.shulhi.rex

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import androidx.core.animation.doOnEnd
import androidx.core.graphics.PathParser
import androidx.core.view.doOnLayout

/** Keep the system-to-app handoff on the same paper and paint dab. */
internal fun Activity.installExpressiveLaunchReveal(): () -> Unit {
    var stopped = false
    var overlay: DinosaurSplash? = null
    val decor = window.decorView as ViewGroup
    fun show() {
        if (stopped || isFinishing || isDestroyed) return
        val view = DinosaurSplash(this)
        overlay = view
        decor.addView(view, ViewGroup.LayoutParams(-1, -1))
        view.doOnLayout {
            if (!stopped) view.play {
                decor.removeView(view)
                overlay = null
            }
        }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        splashScreen.setOnExitAnimationListener { splash ->
            show()
            splash.remove()
        }
    } else {
        show()
    }
    return {
        stopped = true
        overlay?.finish()
        overlay?.let(decor::removeView)
        overlay = null
    }
}

internal class DinosaurSplash(context: Context) : View(context) {
    private val paintBlue = context.getColor(R.color.dino_paint)
    private val surfaceColor = context.getColor(R.color.expressive_launch_surface)
    // White ink is slightly thinner to balance its visual weight on the dark surface.
    private val art = BitmapFactory.decodeResource(resources,
        if (Color.luminance(surfaceColor) < .5f) R.drawable.dino_white_ink else R.drawable.rexlink_dinosaur)
    private val sheet = RectF(0f, 0f, art.width.toFloat(), art.height.toFloat())
    private val paintDab = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = paintBlue }
    private val logoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    // The moving brush reveals the original pixels, including the irregular ink edges.
    private val ink = Paint(logoPaint).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 102f
        shader = BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }
    private val blue = PathParser.createPathFromPathData(
        "M99,607 C83,375 271,222 504,209 C562,223 608,229 666,224 " +
            "C884,228 1083,378 1094,600 C1113,849 914,1094 660,1126 " +
            "C426,1153 183,1030 120,824 C103,769 102,679 99,607 Z"
    )
    private val strokes = listOf(R.string.dino_back, R.string.dino_neck, R.string.dino_arm, R.string.dino_eye)
        .flatMap { id ->
            val measure = PathMeasure(PathParser.createPathFromPathData(resources.getString(id)), false)
            buildList {
                do {
                    val contour = Path()
                    measure.getSegment(0f, measure.length, contour, true)
                    add(PathMeasure(contour, false))
                } while (measure.nextContour())
            }
        }
    private val length = strokes.sumOf { it.length.toDouble() }.toFloat()
    private val segment = Path()
    private var fraction = 0f
    private var animator: ValueAnimator? = null

    init {
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun play(done: () -> Unit) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            fraction = 1f
            invalidate()
            postOnAnimation { postOnAnimation(done) }
            return
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1050
            interpolator = LinearInterpolator()
            addUpdateListener {
                fraction = it.animatedFraction
                alpha = 1f - stage(fraction, .87f, 1f)
                invalidate()
            }
            doOnEnd { done() }
            start()
        }
    }

    fun finish() { animator?.end() }

    private fun stage(progress: Float, start: Float, end: Float) = ((progress - start) / (end - start)).coerceIn(0f, 1f)

    override fun onDraw(canvas: Canvas) = drawFrame(canvas, fraction)

    internal fun drawFrame(canvas: Canvas, progress: Float) {
        canvas.drawColor(surfaceColor)
        val size = minOf(208f * resources.displayMetrics.density, width * .60f, height * .60f)
        canvas.save()
        canvas.translate((width - size) / 2f, (height - size) / 2f)
        canvas.scale(size / sheet.width(), size / sheet.height())
        val spread = stage(progress, 0f, .26f)
        val spring = 1f - (1f - spread) * (1f - spread) * (1f - 2.4f * spread)
        canvas.save()
        canvas.scale(.06f + .94f * spring, .07f + .93f * spring, 627f, 627f)
        canvas.drawPath(blue, paintDab)
        canvas.restore()

        var distance = length * stage(progress, .14f, .73f)
        for (stroke in strokes) {
            if (distance <= 0f) break
            segment.rewind()
            stroke.getSegment(0f, minOf(distance, stroke.length), segment, true)
            canvas.drawPath(segment, ink)
            distance -= stroke.length
        }
        val nose = stage(progress, .70f, .76f)
        if (nose > 0f) {
            logoPaint.shader = ink.shader
            canvas.drawCircle(1050f, 493f, 31f * nose, logoPaint)
            logoPaint.shader = null
        }
        val settle = stage(progress, .73f, .80f)
        if (settle > 0f) {
            logoPaint.alpha = (255 * settle).toInt()
            canvas.drawBitmap(art, null, sheet, logoPaint)
            logoPaint.alpha = 255
        }
        canvas.restore()
    }
}
