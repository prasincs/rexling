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

    fun firstFrame() {
        if (finished) return
        mark("first frame")
        finished = true
    }
}
