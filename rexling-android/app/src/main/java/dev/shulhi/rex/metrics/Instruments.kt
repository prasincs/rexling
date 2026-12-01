package dev.shulhi.rex.metrics

enum class Tier { PUBLIC, LOCAL }

sealed class Key(val name: String, val tier: Tier)
class EnumKey<E>(name: String): Key(name, Tier.PUBLIC) where E: Enum<E>, E: Wire
class BoolKey(name: String): Key(name, Tier.PUBLIC)
/** A small bounded integer; values are clamped to [range]. */
class IntKey(name: String, val range: IntRange): Key(name, Tier.PUBLIC)

/** Immutable attribute set. Values are only wire strings, booleans or clamped ints. Build once per call site where possible. */
class Attrs private constructor(internal val entries: List<Pair<Key, Any>>) {
    override fun equals(other: Any?) = other is Attrs && other.entries==entries
    override fun hashCode() = entries.hashCode()
    internal fun allowedBy(keys: Set<Key>) = entries.all {it.first in keys}
    operator fun plus(other: Attrs): Attrs = Builder().putAll(this).putAll(other).build()

    class Builder {
        private val map=java.util.TreeMap<String, Pair<Key, Any>>()
        fun <E> put(key: EnumKey<E>, value: E): Builder where E: Enum<E>, E: Wire { map[key.name]=key to value.wire; return this }
        fun put(key: BoolKey, value: Boolean): Builder { map[key.name]=key to value; return this }
        fun put(key: IntKey, value: Int): Builder { map[key.name]=key to value.coerceIn(key.range); return this }
        fun putAll(attrs: Attrs): Builder { attrs.entries.forEach {map[it.first.name]=it}; return this }
        fun build() = if(map.isEmpty()) NONE else Attrs(map.values.toList())
    }
    companion object {
        val NONE=Attrs(emptyList())
        inline fun of(block: Builder.()->Unit) = Builder().apply(block).build()
    }
}

/** Explicit bucket layouts. Immutable: a change means a new id. Bucket i holds bound[i-1] < x <= bound[i]; the last is overflow. */
enum class Layout(val id: String, val bounds: LongArray) {
    MS_FINE("ms_fine_v1", longArrayOf(1,2,4,6,8,12,16,20,24,33,50,67,100,150,250,400,700,1000,1500,2500,5000)),
    MS_COARSE("ms_coarse_v1", longArrayOf(50,100,200,350,500,750,1000,1500,2000,3000,5000,7500,10000,15000,20000,30000,60000)),
    S_LONG("s_long_v1", longArrayOf(1,5,15,60,300,900,3600,14400,43200));

    val buckets get()=bounds.size+1
    fun bucket(value: Long): Int {
        var lo=0;var hi=bounds.size
        while(lo<hi) {val mid=(lo+hi) ushr 1;if(value<=bounds[mid]) hi=mid else lo=mid+1}
        return lo
    }
}

enum class MetricUnit(val ucum: String) { MS("ms"), S("s"), ONE("1"), FRAME("{frame}") }

class Histogram internal constructor(val name: String, val unit: MetricUnit, val layout: Layout, val keys: Set<Key>) {
    fun record(value: Long, attrs: Attrs=Attrs.NONE) = Metrics.recordHistogram(this, value, attrs)
}

/** Monotonic per-session counter, written in the session summary's `c`. */
class Counter internal constructor(val name: String, val unit: MetricUnit, internal val index: Int) {
    fun add(n: Long=1) = Metrics.addCounter(this, n)
}

/** A one-off record. Measurements are Long values under names declared here; attributes must use [keys]. */
class EventDef internal constructor(val name: String, val keys: Set<Key>, val measures: Set<String>, val unit: MetricUnit) {
    fun emit(attrs: Attrs, vararg measures: Pair<String, Long>) = Metrics.emit(this, attrs, measures.toMap())
    fun emit(attrs: Attrs, measures: Map<String, Long>, local: Map<String, String> =emptyMap()) = Metrics.emit(this, attrs, measures, local)
}

object Keys {
    val ROUTE=EnumKey<Route>("rex.route")
    val SCREEN=EnumKey<Screen>("rex.screen")
    val WINDOW_STATE=EnumKey<WindowState>("rex.window.state")
    val CONNECT_TYPE=EnumKey<ConnectType>("rex.connect.type")
    val CONNECT_OUTCOME=EnumKey<ConnectOutcome>("rex.connect.outcome")
    val CONNECT_FROM=EnumKey<ConnectFrom>("rex.connect.from")
    val ERROR_TYPE=EnumKey<ErrorType>("error.type")
    val DISCONNECT_CAUSE=EnumKey<DisconnectCause>("rex.disconnect.cause")
    val DISCONNECT_SOURCE=EnumKey<DisconnectSource>("rex.disconnect.source")
    val DISCONNECT_TO=EnumKey<ConnectFrom>("rex.disconnect.to")
    val FAILURE_KIND=EnumKey<FailureKind>("rex.failure.kind")
    val FRAME_PHASE=EnumKey<FramePhase>("rex.frame.phase")
    val LAUNCH_TYPE=EnumKey<LaunchType>("rex.launch.type")
    val LATENCY_PHASE=EnumKey<LatencyPhase>("rex.latency.phase")
    val INPUT_KIND=EnumKey<InputKind>("rex.input.kind")
    val INPUT_QUIET=BoolKey("rex.input.quiet")
    val SCROLL_KIND=EnumKey<ScrollKind>("rex.scroll.kind")
    val EXIT_REASON=EnumKey<ExitReason>("rex.exit.reason")
    val EXIT_IMPORTANCE=EnumKey<ExitImportance>("rex.exit.importance")
    val SESSION_END=EnumKey<SessionEnd>("rex.session.end")
    val SESSION_INDEX=IntKey("rex.session.index", 0..100_000)
    val SESSION_PARTIAL=BoolKey("rex.session.partial")
    val TAILSCALE_BUILT_IN=BoolKey("rex.tailscale.built_in")
    /** The core's view of the network when an attempt was recorded; a pending attempt with false is waiting for a network callback. */
    val NETWORK_ONLINE=BoolKey("rex.network.online")
    val INTERACTIVE=BoolKey("rex.device.interactive")
    val DOZE=BoolKey("rex.device.doze")
    val POWER_SAVE=BoolKey("rex.device.power_save")
    val FOREGROUND=BoolKey("rex.app.foreground")
    val DEVICE_FLAGS=setOf<Key>(INTERACTIVE, DOZE, POWER_SAVE, FOREGROUND)
}

/** The only place instruments are declared (docs/metrics-design.md, section 4.3). */
object Catalog {
    private val counterList=ArrayList<Counter>()
    val counters: List<Counter> get()=counterList
    private fun counter(name: String, unit: MetricUnit=MetricUnit.ONE) = Counter(name, unit, counterList.size).also {counterList+=it}

    // Events
    val launchMilestones=listOf("app_create","activity_create","set_content","first_frame","network_ready","tailscale_running",
        "connect_requested","first_connected","first_connect_error")
    val appLaunch=EventDef("rex.app.launch", Keys.DEVICE_FLAGS+setOf(Keys.LAUNCH_TYPE, Keys.TAILSCALE_BUILT_IN),
        launchMilestones.toSet()+setOf("stalls","stall_total","stall_max")+StartupSection.entries.map {"section.${it.wire}"}, MetricUnit.MS)
    val processExit=EventDef("rex.process.exit", setOf(Keys.EXIT_REASON, Keys.EXIT_IMPORTANCE), setOf("age"), MetricUnit.S)
    val connectionAttempt=EventDef("rex.connection.attempt", Keys.DEVICE_FLAGS+setOf(Keys.CONNECT_TYPE, Keys.ROUTE, Keys.CONNECT_OUTCOME,
        Keys.CONNECT_FROM, Keys.ERROR_TYPE, Keys.DISCONNECT_SOURCE, Keys.FAILURE_KIND, Keys.NETWORK_ONLINE), setOf("duration", "failures", "since_resume",
        "connect_control", "connect_total", "connect_dial", "connect_upgrade", "connect_opens"), MetricUnit.MS)
    val connectionClose=EventDef("rex.connection.close", Keys.DEVICE_FLAGS+setOf(Keys.DISCONNECT_CAUSE, Keys.ERROR_TYPE, Keys.ROUTE,
        Keys.WINDOW_STATE, Keys.DISCONNECT_SOURCE, Keys.DISCONNECT_TO, Keys.FAILURE_KIND), setOf("lifetime", "lifetime_ms", "hidden_connects"), MetricUnit.S)

    // Histograms
    val connectionAttemptDuration=Histogram("rex.connection.attempt.duration", MetricUnit.MS, Layout.MS_COARSE,
        setOf(Keys.CONNECT_TYPE, Keys.ROUTE, Keys.CONNECT_OUTCOME))
    val connectionLifetime=Histogram("rex.connection.lifetime", MetricUnit.S, Layout.S_LONG, setOf(Keys.ROUTE, Keys.DISCONNECT_CAUSE))
    val inputEchoLatency=Histogram("rex.input.echo.latency", MetricUnit.MS, Layout.MS_FINE,
        setOf(Keys.SCREEN, Keys.ROUTE, Keys.INPUT_KIND, Keys.INPUT_QUIET))
    val outputLatency=Histogram("rex.output.latency", MetricUnit.MS, Layout.MS_FINE, setOf(Keys.LATENCY_PHASE, Keys.ROUTE))
    val frameDuration=Histogram("rex.frame.duration", MetricUnit.MS, Layout.MS_FINE, setOf(Keys.SCREEN, Keys.WINDOW_STATE))
    /** Time from the app wanting a frame (output queued, key sent) to that frame's vsync. A 1 Hz throttle shows up near 1000. */
    val frameWait=Histogram("rex.frame.wait", MetricUnit.MS, Layout.MS_FINE, setOf(Keys.SCREEN, Keys.WINDOW_STATE))
    /** Frames over 250 ms, by the FrameMetrics component that took most of the time. */
    val frameLongDuration=Histogram("rex.frame.long.duration", MetricUnit.MS, Layout.MS_FINE, setOf(Keys.SCREEN, Keys.FRAME_PHASE))
    val mainStallDuration=Histogram("rex.main.stall.duration", MetricUnit.MS, Layout.MS_FINE, setOf(Keys.WINDOW_STATE))
    /** Key handler to the native layer accepting the input (the "send" stage before the echo). */
    val inputSendDuration=Histogram("rex.input.send.duration", MetricUnit.MS, Layout.MS_FINE, setOf(Keys.INPUT_KIND))
    /** A scroll touch move to the frame that drew it. */
    val scrollTouchLatency=Histogram("rex.scroll.touch.latency", MetricUnit.MS, Layout.MS_FINE, setOf(Keys.SCROLL_KIND))
    /** A whole-line scrollback request to a drawn frame at that offset (native catch-up). */
    val scrollCatchUpDuration=Histogram("rex.scroll.catchup.duration", MetricUnit.MS, Layout.MS_FINE, setOf(Keys.SCROLL_KIND))
    /** Intervals between frames drawn while a fling animates. */
    val scrollFlingFrameInterval=Histogram("rex.scroll.fling.interval", MetricUnit.MS, Layout.MS_FINE, emptySet())

    // Counters (session.c)
    val inputKeys=counter("rex.input.keys")
    val inputPastes=counter("rex.input.pastes")
    val inputEchoUnmatched=counter("rex.input.echo.unmatched")
    val outputUpdates=counter("rex.output.updates")
    val outputFramesPresented=counter("rex.output.frames_presented")
    val frameCount=counter("rex.frame.count", MetricUnit.FRAME)
    val frameSlow=counter("rex.frame.slow", MetricUnit.FRAME)
    val frameFrozen=counter("rex.frame.frozen", MetricUnit.FRAME)
    val frameThrottled=counter("rex.frame.throttled", MetricUnit.FRAME)
    val connectionAttempts=counter("rex.connection.attempts")
    val connectionCloses=counter("rex.connection.closes")
    val mainStalls=counter("rex.main.stalls")
    val scrollGestures=counter("rex.scroll.gestures")
    val scrollLines=counter("rex.scroll.lines")
    val scrollCatchUpUnresolved=counter("rex.scroll.catchup.unresolved")
    val scrollFlingJanky=counter("rex.scroll.fling.janky", MetricUnit.FRAME)
    val scrollClamped=counter("rex.scroll.clamped", MetricUnit.FRAME)
    val metricsDropped=counter("rex.metrics.dropped")

    val events=listOf(appLaunch, processExit, connectionAttempt, connectionClose)
    val histograms=listOf(connectionAttemptDuration, connectionLifetime, inputEchoLatency, outputLatency, frameDuration, frameWait, frameLongDuration, mainStallDuration,
        inputSendDuration, scrollTouchLatency, scrollCatchUpDuration, scrollFlingFrameInterval)
}
