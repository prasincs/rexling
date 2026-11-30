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

    init {Metrics.track(this)}

    private fun now()=SystemClock.uptimeMillis()
    private fun recent(at: Long)=at!=0L && now()-at<3_000

    private fun open(type: ConnectType) {attemptSince=now();attemptType=type;pendingReported=false}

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
    fun resumed() {if(phase=="paused" && attemptSince==0L) open(ConnectType.RECONNECT)}

    fun phase(next: String, error: String) {
        if(next==phase) return
        val previous=phase;phase=next
        when {
            next=="connected" -> {
                route=routeOf()
                attempt(ConnectOutcome.OK, ErrorType.NONE, ConnectFrom.of(previous))
                attemptSince=0L;connectedAt=now()
                Metrics.connectedChanged(1)
            }
            previous=="connected" -> {
                val type=ErrorType.classify(error)
                val cause=cause(next, error, type)
                val lifetime=if(connectedAt>0) (now()-connectedAt)/1000 else 0
                Catalog.connectionClose.emit(Attrs.of {
                    put(Keys.DISCONNECT_CAUSE, cause);put(Keys.ERROR_TYPE, type);put(Keys.ROUTE, route);put(Keys.WINDOW_STATE, Metrics.windowState)
                }+Metrics.deviceFlags(), "lifetime" to lifetime)
                Catalog.connectionLifetime.record(lifetime, Attrs.of {put(Keys.ROUTE, route);put(Keys.DISCONNECT_CAUSE, cause)})
                Catalog.connectionCloses.add()
                Metrics.connectedChanged(-1)
                connectedAt=0L
                // Paused or user-closed links are not "trying to reconnect"; anything else is.
                if(cause==DisconnectCause.USER || cause==DisconnectCause.APP_PAUSED) attemptSince=0L else open(ConnectType.RECONNECT)
            }
            next=="error" || next=="failed" -> if(attemptSince!=0L) attempt(ConnectOutcome.ERROR, ErrorType.classify(error), ConnectFrom.of(previous))
        }
    }

    /** At session end or when the launch window closes: an attempt still open is recorded once as pending. */
    fun reportPending() {
        if(attemptSince==0L || pendingReported || phase=="connected") return
        pendingReported=true
        attempt(ConnectOutcome.PENDING, ErrorType.NONE, ConnectFrom.of(phase))
    }

    private fun attempt(outcome: ConnectOutcome, error: ErrorType, from: ConnectFrom) {
        val attrs=Attrs.of {
            put(Keys.CONNECT_TYPE, attemptType);put(Keys.ROUTE, route);put(Keys.CONNECT_OUTCOME, outcome)
            put(Keys.CONNECT_FROM, from);put(Keys.ERROR_TYPE, error)
        }
        Catalog.connectionAttempts.add()
        if(attemptSince==0L) {
            Catalog.metricsDropped.add()
            Catalog.connectionAttempt.emit(attrs+Metrics.deviceFlags())
            return
        }
        val duration=now()-attemptSince
        Catalog.connectionAttempt.emit(attrs+Metrics.deviceFlags(), "duration" to duration)
        Catalog.connectionAttemptDuration.record(duration, Attrs.of {
            put(Keys.CONNECT_TYPE, attemptType);put(Keys.ROUTE, route);put(Keys.CONNECT_OUTCOME, outcome)
        })
    }

    private fun cause(next: String, error: String, type: ErrorType): DisconnectCause {
        val m=error.lowercase()
        return when {
            recent(userDisconnectAt) -> DisconnectCause.USER
            next=="paused" -> DisconnectCause.APP_PAUSED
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
