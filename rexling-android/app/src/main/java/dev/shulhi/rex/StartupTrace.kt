package dev.shulhi.rex

import android.os.Process
import android.os.SystemClock
import android.os.Trace
import android.util.Log

/**
 * Cold-start timing. Until the first frame, each phase logs one line under the tag RexStartup
 * (duration, offset from process start, thread) and appears as a systrace/Perfetto section.
 * After the first frame it only passes blocks through, so it costs nothing in normal use.
 */
internal object StartupTrace {
    private const val TAG = "RexStartup"
    private val processStart = Process.getStartUptimeMillis()
    @Volatile private var finished = false

    fun <T> section(name: String, block: () -> T): T {
        if (finished) return block()
        Trace.beginSection(name)
        val begin = SystemClock.uptimeMillis()
        try {
            return block()
        } finally {
            Trace.endSection()
            val end = SystemClock.uptimeMillis()
            Log.i(TAG, "$name ${end - begin} ms (ends +${end - processStart} ms, ${Thread.currentThread().name})")
        }
    }

    fun mark(name: String) {
        if (!finished) Log.i(TAG, "$name at +${SystemClock.uptimeMillis() - processStart} ms (${Thread.currentThread().name})")
    }

    private val milestones = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Logs [name] once per process, even after the first frame (e.g. the first server connection). */
    fun milestone(name: String) {
        if (milestones.add(name)) Log.i(TAG, "$name at +${SystemClock.uptimeMillis() - processStart} ms (${Thread.currentThread().name})")
    }

    private var framesLogged = 0

    /**
     * Logs a phase breakdown for the first few frames (FrameMetrics, ms): ANIMATION covers Compose
     * recomposition, LAYOUT measure and layout, DRAW recording, SYNC uploads, GPU the GPU's share.
     * Tells composition cost apart from drawing cost (blur effects, shader compilation).
     */
    /** Returns false once enough frames are logged, so the caller can unregister. */
    fun frameMetrics(metrics: android.view.FrameMetrics): Boolean {
        if (framesLogged >= 3) return false
        framesLogged++
        fun ms(id: Int) = "%.1f".format(metrics.getMetric(id) / 1_000_000.0)
        val gpu = if (android.os.Build.VERSION.SDK_INT >= 31) " gpu ${ms(android.view.FrameMetrics.GPU_DURATION)}" else ""
        Log.i(TAG, "frame $framesLogged: total ${ms(android.view.FrameMetrics.TOTAL_DURATION)} = input ${ms(android.view.FrameMetrics.INPUT_HANDLING_DURATION)} " +
            "anim ${ms(android.view.FrameMetrics.ANIMATION_DURATION)} layout ${ms(android.view.FrameMetrics.LAYOUT_MEASURE_DURATION)} " +
            "draw ${ms(android.view.FrameMetrics.DRAW_DURATION)} sync ${ms(android.view.FrameMetrics.SYNC_DURATION)} " +
            "commands ${ms(android.view.FrameMetrics.COMMAND_ISSUE_DURATION)} swap ${ms(android.view.FrameMetrics.SWAP_BUFFERS_DURATION)}$gpu" +
            (if (metrics.getMetric(android.view.FrameMetrics.FIRST_DRAW_FRAME) == 1L) " (first draw)" else ""))
        return framesLogged < 3
    }

    fun firstFrame() {
        if (finished) return
        mark("first frame")
        finished = true
    }
}
