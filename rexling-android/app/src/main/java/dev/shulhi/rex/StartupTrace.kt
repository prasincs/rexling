package dev.shulhi.rex

import android.os.Process
import android.os.SystemClock
import android.os.Trace
import android.util.Log
import dev.shulhi.rex.metrics.Attrs
import dev.shulhi.rex.metrics.Catalog
import dev.shulhi.rex.metrics.Keys
import dev.shulhi.rex.metrics.LocalField
import dev.shulhi.rex.metrics.Metrics
import dev.shulhi.rex.metrics.StartupSection
import org.json.JSONObject

/**
 * Cold-start timing. Until the first frame, each phase logs one line under the tag RexStartup
 * (duration, offset from process start, thread) and appears as a systrace/Perfetto section.
 * After the first frame it only passes blocks through, so it costs nothing in normal use.
 */
internal object StartupTrace {
    private const val TAG = "RexStartup"
    private val processStart = Process.getStartUptimeMillis()
    @Volatile private var finished = false
    private const val WINDOW_MS = 20_000L
    private val summary = JSONObject()
    private fun offset() = SystemClock.uptimeMillis() - processStart
    private fun inWindow() = offset() < WINDOW_MS
    /** Adds a value to this launch's rex.app.launch record (first 20 s only). */
    fun note(key: String, value: Any) { if (inWindow()) synchronized(summary) { summary.put(key, value) } }
    /** Records the offset at which [key] first happened, once. */
    fun noteOnce(key: String) { if (inWindow()) synchronized(summary) { if (!summary.has(key)) summary.put(key, offset()) } }

    fun <T> section(name: String, block: () -> T): T {
        if (finished) {
            if (!inWindow()) return block()
            val begin = SystemClock.uptimeMillis()
            try { return block() } finally { note("s:$name", SystemClock.uptimeMillis() - begin) }
        }
        Trace.beginSection(name)
        val begin = SystemClock.uptimeMillis()
        try {
            return block()
        } finally {
            Trace.endSection()
            val end = SystemClock.uptimeMillis()
            note("s:$name", end - begin)
            Log.i(TAG, "$name ${end - begin} ms (ends +${end - processStart} ms, ${Thread.currentThread().name})")
        }
    }

    fun mark(name: String) {
        if (!finished) noteOnce("m:$name")
        if (!finished) Log.i(TAG, "$name at +${SystemClock.uptimeMillis() - processStart} ms (${Thread.currentThread().name})")
    }

    private val milestones = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Logs [name] once per process, even after the first frame (e.g. the first server connection). */
    fun milestone(name: String) {
        if (!milestones.add(name)) return
        noteOnce("m:$name")
        Log.i(TAG, "$name at +${SystemClock.uptimeMillis() - processStart} ms (${Thread.currentThread().name})")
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
            var stalls=0;var stallTotal=0L;var stallMax=0L;var stallTop="";var topFrame=""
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
                        val trace=thread.stackTrace
                        topFrame=trace.firstOrNull()?.let {"${it.className}.${it.methodName}"}.orEmpty()
                        val stack=trace.take(30).joinToString("\n    at ")
                        Log.w(TAG,"main blocked ${waited} ms at +${SystemClock.uptimeMillis()-processStart} ms (state ${thread.state}):\n    at $stack")
                    }
                }
                if(logged) {
                    val blocked=SystemClock.uptimeMillis()-posted
                    Log.w(TAG,"main unblocked after $blocked ms")
                    stalls++;stallTotal+=blocked
                    if(blocked>stallMax) {stallMax=blocked;stallTop=topFrame}
                    Catalog.mainStalls.add()
                    Catalog.mainStallDuration.record(blocked,Attrs.of {put(Keys.WINDOW_STATE,Metrics.windowState)})
                }
                Thread.sleep(100)
            }
            // One rex.app.launch event per process, covering the first 20 s.
            val record=synchronized(summary) {JSONObject(summary.toString())}
            val measures=HashMap<String,Long>()
            for(key in record.keys()) {
                val value=record.opt(key) as? Number ?: continue
                when {
                    key.startsWith("s:") -> StartupSection.of(key.removePrefix("s:"))?.let {measures["section.${it.wire}"]=value.toLong()}
                    key.startsWith("m:") -> MILESTONES[key.removePrefix("m:")]?.let {measures[it]=value.toLong()}
                }
            }
            measures["stalls"]=stalls.toLong();measures["stall_total"]=stallTotal;measures["stall_max"]=stallMax
            val builtIn=record.opt("ts_built_in") as? Boolean
            val attrs=Attrs.of {put(Keys.LAUNCH_TYPE,Metrics.launchType());if(builtIn!=null) put(Keys.TAILSCALE_BUILT_IN,builtIn)}+Metrics.deviceFlags()
            val local=if(stallTop.isNotEmpty() && LocalField.valid(LocalField.STALL_TOP_FRAME,stallTop)) mapOf(LocalField.STALL_TOP_FRAME to stallTop) else emptyMap()
            Catalog.appLaunch.emit(attrs,measures,local)
            main.post {Metrics.launchWindowEnded()}
        },"rex-main-watchdog").apply {isDaemon=true;priority=Thread.MAX_PRIORITY}.start()
    }

    /** Logs [message] with its offset during the first [seconds] after process start. */
    fun early(message: String,seconds: Int=20) {
        val now=SystemClock.uptimeMillis()-processStart
        if(now<seconds*1000L) Log.i(TAG,"$message at +$now ms")
    }

    /** StartupTrace milestone and mark names that become rex.app.launch measures. */
    private val MILESTONES=mapOf("Application.onCreate" to "app_create","MainActivity.onCreate" to "activity_create","setContent" to "set_content",
        "first frame" to "first_frame","network setup ready" to "network_ready","tailscale running" to "tailscale_running",
        "connect requested" to "connect_requested","first server connected" to "first_connected","server connection error" to "first_connect_error")

    fun firstFrame() {
        if (finished) return
        mark("first frame")
        finished = true
    }
}
