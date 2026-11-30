package dev.shulhi.rex.metrics

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLongArray

/**
 * On-device metrics (docs/metrics-design.md). Instruments live in [Catalog]; values are aggregated in
 * memory per foreground session and written once when the session ends, by [MetricsWriter] on a
 * MIN-priority thread. Nothing is uploaded.
 */
object Metrics {
    internal val processStart=Process.getStartUptimeMillis()
    internal fun up()=SystemClock.uptimeMillis()-processStart
    internal val procBytes=ByteArray(8).also {SecureRandom().nextBytes(it)}
    internal val procId=hex(procBytes)
    internal fun newId()=hex(ByteArray(8).also {SecureRandom().nextBytes(it)})
    internal fun hex(bytes: ByteArray)=bytes.joinToString("") {"%02x".format(it)}

    @Volatile internal var context: Context?=null
    private const val MAX_PENDING_EVENTS=128
    private const val MAX_SERIES=128

    fun init(app: Context) {
        context=app.applicationContext
        MetricsWriter.init(app.applicationContext)
    }

    // ---- Recording ----

    @Volatile private var session: Session?=null
    internal val currentSessionId: String? get()=session?.id
    private val pending=ArrayList<EventRecord>()
    private val exporters=java.util.concurrent.CopyOnWriteArrayList<Exporter>()

    /** None registered by default. Exporters receive records after they are written, with LOCAL fields removed. */
    fun addExporter(exporter: Exporter) {exporters+=exporter}
    internal val activeExporters: List<Exporter> get()=exporters

    internal fun recordHistogram(histogram: Histogram, value: Long, attrs: Attrs) {
        val current=session ?: return
        if(!attrs.allowedBy(histogram.keys)) {current.counters.incrementAndGet(Catalog.metricsDropped.index);return}
        val series=current.histograms.getOrPut(histogram) {ConcurrentHashMap()}
        var data=series[attrs]
        if(data==null) {
            if(current.seriesCount.incrementAndGet()>MAX_SERIES) {current.counters.incrementAndGet(Catalog.metricsDropped.index);return}
            data=series.getOrPut(attrs) {HistogramData(histogram.layout)}
        }
        data.add(value)
    }

    internal fun addCounter(counter: Counter, n: Long) {session?.counters?.addAndGet(counter.index, n)}

    internal fun emit(def: EventDef, attrs: Attrs, measures: Map<String, Long>, local: Map<String, String> =emptyMap()) {
        if(!attrs.allowedBy(def.keys) || !def.measures.containsAll(measures.keys) || local.any {(k,v)->!LocalField.valid(k,v)}) {
            addCounter(Catalog.metricsDropped, 1);return
        }
        val record=EventRecord(def, attrs, HashMap(measures), HashMap(local), System.currentTimeMillis(), up(), session?.id)
        val schedule=synchronized(pending) {
            if(pending.size>=MAX_PENDING_EVENTS) {addCounter(Catalog.metricsDropped, 1);return}
            pending+=record
            session==null
        }
        if(schedule) MetricsWriter.scheduleEventFlush()
    }

    internal fun drainEvents(): List<EventRecord> = synchronized(pending) {pending.toList().also {pending.clear()}}
    internal fun peekEvents(): List<EventRecord> = synchronized(pending) {pending.toList()}

    // ---- Device flags ----

    /** Doze, screen-off and backgrounding at the moment of an event. */
    fun deviceFlags(): Attrs {
        val app=context ?: return Attrs.NONE
        return runCatching {
            val power=app.getSystemService(PowerManager::class.java)
            val info=ActivityManager.RunningAppProcessInfo().also {ActivityManager.getMyMemoryState(it)}
            Attrs.of {
                put(Keys.INTERACTIVE, power.isInteractive);put(Keys.DOZE, power.isDeviceIdleMode);put(Keys.POWER_SAVE, power.isPowerSaveMode)
                put(Keys.FOREGROUND, info.importance<=ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND)
            }
        }.getOrDefault(Attrs.NONE)
    }

    /** FIRST_AFTER_UPDATE for the first launch of a new build, otherwise COLD (a new process). */
    fun launchType(): LaunchType {
        val app=context ?: return LaunchType.COLD
        val preferences=app.getSharedPreferences("rexstats",0)
        val build=dev.shulhi.rex.BuildConfig.GIT_REVISION
        if(preferences.getString("build","")==build) return LaunchType.COLD
        preferences.edit().putString("build",build).apply()
        return LaunchType.FIRST_AFTER_UPDATE
    }

    // ---- Screen, window state and connected time (main thread, except reads) ----

    @Volatile var screen=Screen.LAUNCH
        private set
    @Volatile var windowState=WindowState.HIDDEN
        private set
    fun screen(value: Screen) {screen=value}

    private val clockLock=Any()
    private var started=false
    private var resumed=false
    private var topResumed=false
    private var focused=false
    private var stateSince=0L
    private var connectedCount=0
    private var connectedSince=0L
    private var sessionIndex=0

    fun activityStarted() {
        synchronized(clockLock) {
            started=true
            if(session==null) {
                val now=up()
                session=Session(newId(), sessionIndex++, now, System.currentTimeMillis())
                stateSince=now
                if(connectedCount>0) connectedSince=now
            }
        }
        updateWindowState()
        MetricsWriter.startCheckpoints()
    }

    fun activityStopped(changingConfigurations: Boolean, finishing: Boolean) {
        synchronized(clockLock) {started=false;resumed=false;topResumed=false}
        updateWindowState()
        if(changingConfigurations) return
        endSession(if(finishing) SessionEnd.FINISH else SessionEnd.BACKGROUND)
    }

    fun activityResumed() {synchronized(clockLock) {resumed=true;if(Build.VERSION.SDK_INT<29) topResumed=true};updateWindowState()}
    fun activityPaused() {synchronized(clockLock) {resumed=false;if(Build.VERSION.SDK_INT<29) topResumed=false};updateWindowState()}
    fun topResumed(value: Boolean) {synchronized(clockLock) {topResumed=value};updateWindowState()}
    fun windowFocus(value: Boolean) {synchronized(clockLock) {focused=value};updateWindowState()}

    private fun updateWindowState() {
        synchronized(clockLock) {
            val next=when {
                !started -> WindowState.HIDDEN
                !resumed -> WindowState.VISIBLE_NOT_RESUMED
                topResumed && focused -> WindowState.TOP_FOCUSED
                else -> WindowState.RESUMED_UNFOCUSED
            }
            if(next==windowState) return
            val now=up()
            session?.addDuration("rex.window.time.${windowState.wire}", now-stateSince)
            stateSince=now;windowState=next
        }
    }

    /** One server connection came up (+1) or went down (-1); drives rex.connection.connected_time. */
    internal fun connectedChanged(delta: Int) {
        synchronized(clockLock) {
            val now=up()
            if(connectedCount>0) session?.addDuration("rex.connection.connected_time", now-connectedSince)
            connectedCount=(connectedCount+delta).coerceAtLeast(0)
            connectedSince=now
        }
    }

    /** Durations so far, including the running intervals, without changing state (for checkpoints and session end). */
    internal fun durationsNow(target: Session): Map<String, Long> = synchronized(clockLock) {
        val now=up()
        val values=HashMap(target.durations)
        fun add(key: String, ms: Long) {values[key]=(values[key] ?: 0L)+ms.coerceAtLeast(0)}
        add("rex.session.duration", now-target.startUp)
        if(session===target) {
            add("rex.window.time.${windowState.wire}", now-stateSince)
            if(connectedCount>0) add("rex.connection.connected_time", now-connectedSince)
        }
        values
    }

    // ---- Connections still trying (for "pending" outcomes) ----

    private val trackers=java.util.Collections.newSetFromMap(java.util.WeakHashMap<ConnectionMetrics, Boolean>())
    internal fun track(tracker: ConnectionMetrics) {synchronized(trackers) {trackers+=tracker}}
    private fun reportPending() {synchronized(trackers) {trackers.toList()}.forEach {it.reportPending()}}

    /** Called on the main thread when the 20 s launch window closes. */
    internal fun launchWindowEnded() {reportPending()}

    private fun endSession(end: SessionEnd) {
        reportPending()
        val closed=synchronized(clockLock) {
            val current=session ?: return
            val durations=durationsNow(current)
            session=null
            ClosedSession(current, end, false, durations, System.currentTimeMillis(), up())
        }
        MetricsWriter.stopCheckpoints()
        MetricsWriter.flush(closed)
    }

    internal fun checkpointSnapshot(): ClosedSession? {
        val current=session ?: return null
        return ClosedSession(current, SessionEnd.PROCESS_DEATH, true, durationsNow(current), System.currentTimeMillis(), up())
    }
}

/** Receives closed records after they are written to disk, with LOCAL fields removed. No exporter is registered by default. */
interface Exporter {
    fun export(records: List<Map<String, Any>>)
}

internal class Session(val id: String, val index: Int, val startUp: Long, val startT: Long) {
    val counters=AtomicLongArray(Catalog.counters.size)
    val histograms=ConcurrentHashMap<Histogram, ConcurrentHashMap<Attrs, HistogramData>>()
    val seriesCount=AtomicInteger()
    val durations=HashMap<String, Long>()
    fun addDuration(key: String, ms: Long) {durations[key]=(durations[key] ?: 0L)+ms.coerceAtLeast(0)}
}

internal class ClosedSession(val session: Session, val end: SessionEnd, val partial: Boolean, val durations: Map<String, Long>, val t: Long, val up: Long)

internal class HistogramData(private val layout: Layout) {
    private val counts=LongArray(layout.buckets)
    private var n=0L
    private var sum=0L
    private var min=Long.MAX_VALUE
    private var max=Long.MIN_VALUE
    @Synchronized fun add(value: Long) {
        val v=value.coerceAtLeast(0)
        counts[layout.bucket(v)]++;n++;sum+=v
        if(v<min) min=v
        if(v>max) max=v
    }
    class Snapshot(val n: Long, val sum: Long, val min: Long, val max: Long, val buckets: List<List<Long>>)
    @Synchronized fun snapshot()=Snapshot(n, sum, min, max, counts.withIndex().filter {it.value>0}.map {listOf(it.index.toLong(), it.value)})
}

internal class EventRecord(val def: EventDef, val attrs: Attrs, val measures: Map<String, Long>, val local: Map<String, String>,
    val t: Long, val up: Long, val sess: String?)

/** The only free-form strings the file may hold. LOCAL: written to disk, never given to an exporter. */
internal object LocalField {
    const val STALL_TOP_FRAME="rex.stall.top_frame"
    const val PREV_PROC="rex.process.previous"
    private val patterns=mapOf(STALL_TOP_FRAME to Regex("[A-Za-z0-9_.$]{1,96}"),PREV_PROC to Regex("[0-9a-f]{16}"))
    fun valid(key: String, value: String)=patterns[key]?.matches(value)==true
}
