package dev.shulhi.rex.metrics

import android.os.SystemClock

/**
 * Connection attempts and closes for one server connection (main thread). Error messages are
 * classified here and never stored. Replaces RexConnection.recordConnectionStats.
 */
internal class ConnectionMetrics(private val routeOf: ()->Route) {
    @Volatile var route=Route.UNKNOWN
        private set
    private var phase=""
    private var attemptSince=0L
    private var attemptType=ConnectType.CONNECT
    private var pendingReported=false
    private var connectedAt=0L
    private var userDisconnectAt=0L
    private var networkLostAt=0L
    private var networkChangedAt=0L
    // Dial failures inside the open attempt (core's dialFailures), and the last one's source and kind.
    private var failures=0
    private var dialSeen=0
    private var dialBase=0
    private var lastSource=""
    private var lastKind=""
    private var networkOnline=true
    private var resumedAt=0L

    init {Metrics.track(this)}

    // Includes deep sleep, so a link that spans a suspend reports its real age.
    private fun now()=SystemClock.elapsedRealtime()
    private fun recent(at: Long)=at!=0L && now()-at<3_000

    private fun open(type: ConnectType) {attemptSince=now();attemptType=type;pendingReported=false;failures=0;dialBase=dialSeen;lastSource="";lastKind=""}

    fun connectRequested() {route=routeOf();open(ConnectType.CONNECT)}

    fun userDisconnect() {
        userDisconnectAt=now()
        if(attemptSince!=0L && phase!="connected") attempt(ConnectOutcome.CANCELLED, ErrorType.NONE, ConnectFrom.of(phase))
        attemptSince=0L
    }

    fun networkChanged(available: Boolean, reroute: Boolean) {
        if(!available) networkLostAt=now()
        if(reroute) networkChangedAt=now()
    }

    /** The app came back to the foreground; a paused connection starts reconnecting now. */
    fun resumed() {resumedAt=now();if(phase=="paused" && attemptSince==0L) open(ConnectType.RECONNECT)}

    private var connectedEpoch=0L
    fun phase(next: String, error: String, source: String="", kind: String="", dialFailures: Int=0, online: Boolean=true, lastConnect: Map<String, Long> = emptyMap(), epoch: Long=0) {
        networkOnline=online
        // The core counts failures since its last connect, including the drop that opened this attempt.
        if(dialFailures<dialSeen) dialBase=0
        val previousSeen=dialSeen;dialSeen=dialFailures
        if(next==phase) {
            if(attemptSince!=0L && dialFailures>previousSeen) {failures=dialFailures-dialBase;if(source.isNotEmpty()) {lastSource=source;lastKind=kind}}
            return
        }
        val previous=phase;phase=next
        when {
            next=="connected" -> {
                route=routeOf()
                attempt(ConnectOutcome.OK, ErrorType.NONE, ConnectFrom.of(previous), connect=lastConnect)
                attemptSince=0L;connectedAt=now();connectedEpoch=epoch
                Metrics.connectedChanged(1)
            }
            previous=="connected" -> {
                val type=ErrorType.classify(error)
                val from=DisconnectSource.of(source)
                val cause=cause(next, error, type, from)
                val lifetimeMs=if(connectedAt>0) now()-connectedAt else 0
                val lifetime=lifetimeMs/1000
                Catalog.connectionClose.emit(Attrs.of {
                    put(Keys.DISCONNECT_CAUSE, cause);put(Keys.ERROR_TYPE, type);put(Keys.ROUTE, route);put(Keys.WINDOW_STATE, Metrics.windowState)
                    put(Keys.DISCONNECT_SOURCE, from);put(Keys.DISCONNECT_TO, ConnectFrom.of(next));put(Keys.FAILURE_KIND, FailureKind.of(kind))
                }+Metrics.deviceFlags(), "lifetime" to lifetime, "lifetime_ms" to lifetimeMs,
                    // Connects the core made after this one that this state stream never showed (conflated).
                    "hidden_connects" to (epoch-connectedEpoch).coerceAtLeast(0))
                Catalog.connectionLifetime.record(lifetime, Attrs.of {put(Keys.ROUTE, route);put(Keys.DISCONNECT_CAUSE, cause)})
                Catalog.connectionCloses.add()
                Metrics.connectedChanged(-1)
                connectedAt=0L
                // Paused or user-closed links are not "trying to reconnect"; anything else is.
                if(cause==DisconnectCause.USER || cause==DisconnectCause.APP_PAUSED) attemptSince=0L else open(ConnectType.RECONNECT)
            }
            next=="error" || next=="failed" -> if(attemptSince!=0L) attempt(ConnectOutcome.ERROR, ErrorType.classify(error), ConnectFrom.of(previous), source, kind)
        }
    }

    /** At session end or when the launch window closes: an attempt still open is recorded once as pending. */
    fun reportPending() {
        if(attemptSince==0L || pendingReported || phase=="connected") return
        pendingReported=true
        attempt(ConnectOutcome.PENDING, ErrorType.NONE, ConnectFrom.of(phase))
    }

    private fun attempt(outcome: ConnectOutcome, error: ErrorType, from: ConnectFrom, source: String="", kind: String="",
                        connect: Map<String, Long> = emptyMap()) {
        val attrs=Attrs.of {
            put(Keys.CONNECT_TYPE, attemptType);put(Keys.ROUTE, route);put(Keys.CONNECT_OUTCOME, outcome)
            put(Keys.CONNECT_FROM, from);put(Keys.ERROR_TYPE, error)
            if(outcome==ConnectOutcome.ERROR) {put(Keys.DISCONNECT_SOURCE, DisconnectSource.of(source));put(Keys.FAILURE_KIND, FailureKind.of(kind))}
            else if(lastSource.isNotEmpty()) {put(Keys.DISCONNECT_SOURCE, DisconnectSource.of(lastSource));put(Keys.FAILURE_KIND, FailureKind.of(lastKind))}
            put(Keys.NETWORK_ONLINE, networkOnline)
        }
        Catalog.connectionAttempts.add()
        if(attemptSince==0L) {
            Catalog.metricsDropped.add()
            Catalog.connectionAttempt.emit(attrs+Metrics.deviceFlags())
            return
        }
        val duration=now()-attemptSince
        // An attempt left pending in the background spans the sleep; since_resume is the time to connect after returning.
        val measures=mutableMapOf("duration" to duration, "failures" to failures.toLong())
        if(resumedAt>=attemptSince) measures["since_resume"]=now()-resumedAt
        // Where the successful dial spent its time; duration minus connect_total is waiting before the dial.
        for(key in CONNECT_KEYS) connect[key]?.let {measures["connect_$key"]=it}
        Catalog.connectionAttempt.emit(attrs+Metrics.deviceFlags(), measures)
        Catalog.connectionAttemptDuration.record(duration, Attrs.of {
            put(Keys.CONNECT_TYPE, attemptType);put(Keys.ROUTE, route);put(Keys.CONNECT_OUTCOME, outcome)
        })
    }

    private companion object {val CONNECT_KEYS=listOf("control","total","dial","upgrade","opens")}

    private fun cause(next: String, error: String, type: ErrorType, source: DisconnectSource): DisconnectCause {
        val m=error.lowercase()
        return when {
            recent(userDisconnectAt) -> DisconnectCause.USER
            // RESUME: Kotlin saw connected → reconnecting because the paused state in between was
            // overwritten by a newer one; the link was dropped by the pause.
            next=="paused" || source==DisconnectSource.PAUSE || source==DisconnectSource.RESUME -> DisconnectCause.APP_PAUSED
            source==DisconnectSource.RETRY -> DisconnectCause.APP_RETRY
            source==DisconnectSource.NETWORK -> DisconnectCause.NETWORK_CHANGED
            recent(networkLostAt) -> DisconnectCause.NETWORK_LOST
            recent(networkChangedAt) -> DisconnectCause.NETWORK_CHANGED
            type==ErrorType.TAILSCALE -> DisconnectCause.TAILSCALE_DOWN
            type==ErrorType.TLS -> DisconnectCause.TLS
            type==ErrorType.AUTH -> DisconnectCause.AUTH_REVOKED
            type==ErrorType.TIMEOUT -> DisconnectCause.KEEPALIVE_TIMEOUT
            "eof" in m -> DisconnectCause.PEER_EOF
            "reset" in m || "broken pipe" in m -> DisconnectCause.PEER_RESET
            else -> DisconnectCause.UNKNOWN
        }
    }
}
