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

    /**
     * For the first [seconds] after process start, a daemon thread pings the main looper every 100 ms.
     * If a ping waits more than 250 ms, it logs the main thread's stack once per stall (R8-obfuscated;
     * retrace with the build's mapping.txt). Finds what the main thread is blocked on, without a profiler.
     */
    fun watchMainThread(seconds: Int=20) {
        val main=android.os.Handler(android.os.Looper.getMainLooper())
        val thread=android.os.Looper.getMainLooper().thread
        Thread({
            val until=SystemClock.uptimeMillis()+seconds*1000L
            while(SystemClock.uptimeMillis()<until) {
                val done=java.util.concurrent.atomic.AtomicBoolean(false)
                val posted=SystemClock.uptimeMillis()
                main.post {done.set(true)}
                var logged=false
                while(!done.get() && SystemClock.uptimeMillis()<until) {
                    Thread.sleep(25)
                    val waited=SystemClock.uptimeMillis()-posted
                    if(!logged && waited>=250) {
                        logged=true
                        val stack=thread.stackTrace.take(30).joinToString("\n    at ")
                        Log.w(TAG,"main blocked ${waited} ms at +${SystemClock.uptimeMillis()-processStart} ms (state ${thread.state}):\n    at $stack")
                    }
                }
                if(logged) Log.w(TAG,"main unblocked after ${SystemClock.uptimeMillis()-posted} ms")
                Thread.sleep(100)
            }
        },"rex-main-watchdog").apply {isDaemon=true;priority=Thread.MAX_PRIORITY}.start()
    }

    /** Logs [message] with its offset during the first [seconds] after process start. */
    fun early(message: String,seconds: Int=20) {
        val now=SystemClock.uptimeMillis()-processStart
        if(now<seconds*1000L) Log.i(TAG,"$message at +$now ms")
    }

    fun firstFrame() {
        if (finished) return
        mark("first frame")
        finished = true
    }
}
