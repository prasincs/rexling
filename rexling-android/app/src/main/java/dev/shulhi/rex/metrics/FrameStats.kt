package dev.shulhi.rex.metrics

import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import java.util.concurrent.atomic.AtomicLong

/**
 * Per-frame stats from the platform FrameMetrics listener, on its own background thread (no extra
 * library). Records frame duration and, when the app was waiting for a frame, how long it waited:
 * a long wait with a short frame is the window being throttled, not the app being slow.
 */
internal object FrameStats {
    private val thread by lazy {HandlerThread("rex-frame-metrics", android.os.Process.THREAD_PRIORITY_BACKGROUND).apply {start()}}
    private val wantedAt=AtomicLong(0)
    @Volatile private var periodNs=16_666_667L
    private val attrs=Array(Screen.entries.size) {s-> Array(WindowState.entries.size) {w->
        Attrs.of {put(Keys.SCREEN, Screen.entries[s]);put(Keys.WINDOW_STATE, WindowState.entries[w])}}}

    private val longAttrs=Array(Screen.entries.size) {s-> Array(FramePhase.entries.size) {p->
        Attrs.of {put(Keys.SCREEN, Screen.entries[s]);put(Keys.FRAME_PHASE, FramePhase.entries[p])}}}
    /** Phases where the frame is waiting on the system (buffers, GPU, compositor) rather than running app code. */
    private val WAITING=setOf(FramePhase.SYNC, FramePhase.SWAP, FramePhase.GPU, FramePhase.UNATTRIBUTED, FramePhase.UNKNOWN_DELAY)

    private fun dominantPhase(m: FrameMetrics, total: Long): FramePhase {
        val parts=ArrayList<Pair<FramePhase, Long>>(10)
        parts+=FramePhase.UNKNOWN_DELAY to m.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION)
        parts+=FramePhase.INPUT to m.getMetric(FrameMetrics.INPUT_HANDLING_DURATION)
        parts+=FramePhase.ANIMATION to m.getMetric(FrameMetrics.ANIMATION_DURATION)
        parts+=FramePhase.LAYOUT to m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION)
        parts+=FramePhase.DRAW to m.getMetric(FrameMetrics.DRAW_DURATION)
        parts+=FramePhase.SYNC to m.getMetric(FrameMetrics.SYNC_DURATION)
        parts+=FramePhase.COMMAND_ISSUE to m.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION)
        parts+=FramePhase.SWAP to m.getMetric(FrameMetrics.SWAP_BUFFERS_DURATION)
        if(Build.VERSION.SDK_INT>=31) parts+=FramePhase.GPU to m.getMetric(FrameMetrics.GPU_DURATION)
        val counted=parts.sumOf {it.second.coerceAtLeast(0)}
        parts+=FramePhase.UNATTRIBUTED to (total-counted)
        return parts.maxBy {it.second}.first
    }

    fun attach(window: Window) {
        @Suppress("DEPRECATION") val hz=runCatching {window.windowManager.defaultDisplay.refreshRate}.getOrDefault(60f)
        if(hz>1f) periodNs=(1_000_000_000L/hz).toLong()
        window.addOnFrameMetricsAvailableListener({_,metrics,_->runCatching {onFrame(metrics)}}, Handler(thread.looper))
    }

    /** The app has something to draw (output queued); the next frame's vsync closes the wait. */
    fun want() {wantedAt.compareAndSet(0, System.nanoTime())}

    private fun onFrame(m: FrameMetrics) {
        val total=m.getMetric(FrameMetrics.TOTAL_DURATION)
        val intended=m.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP)
        val vsync=m.getMetric(FrameMetrics.VSYNC_TIMESTAMP)
        val ms=total/1_000_000
        val a=attrs[Metrics.screen.ordinal][Metrics.windowState.ordinal]
        Catalog.frameDuration.record(ms, a)
        Catalog.frameCount.add()
        val deadline=if(Build.VERSION.SDK_INT>=31) m.getMetric(FrameMetrics.DEADLINE) else periodNs*3/2
        if(total>deadline) Catalog.frameSlow.add()
        if(ms>700) Catalog.frameFrozen.add()
        var throttled=false
        val wanted=wantedAt.get()
        if(wanted!=0L && vsync>=wanted && wantedAt.compareAndSet(wanted, 0)) {
            val wait=(vsync-wanted)/1_000_000
            Catalog.frameWait.record(wait, a)
            if(wait>=900 && ms<=50) throttled=true
        }
        if(ms>=250) {
            val phase=dominantPhase(m, total)
            Catalog.frameLongDuration.record(ms, longAttrs[Metrics.screen.ordinal][phase.ordinal])
            // On ChromeOS the compositor's ~1 Hz throttle blocks inside the frame (the UI thread waits in
            // nSyncAndDrawFrame for a buffer), not before it: long frames spent outside app work count too.
            if(ms>=900 && phase in WAITING) throttled=true
        }
        if(throttled) Catalog.frameThrottled.add()
        LatencyProbe.frameCommitted(intended+total)
    }
}
