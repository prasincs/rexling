package dev.shulhi.rex
import org.junit.Assert.*
import org.junit.Test
class NetworkRouteTrackerTest {
    @Test fun initialAndDuplicateCallbacksDoNotRestartAHealthyConnection() {
        val tracker=NetworkRouteTracker();val route=NetworkRoute("wifi",1,true)
        assertFalse(tracker.update(route)!!.retry);assertNull(tracker.update(route))
    }
    @Test fun networkAndVpnUnderlyingTransportChangesTriggerRetry() {
        val tracker=NetworkRouteTracker();tracker.update(NetworkRoute("vpn",9,true))
        assertTrue(tracker.update(NetworkRoute("vpn",10,true))!!.reroute)
        assertTrue(tracker.update(NetworkRoute("cell",2,true))!!.retry)
    }
    @Test fun losingAndRecoveringConnectivityRetriesOnce() {
        val tracker=NetworkRouteTracker();tracker.update(NetworkRoute("wifi",1,true))
        assertFalse(tracker.update(NetworkRoute(null))!!.available)
        assertTrue(tracker.update(NetworkRoute("wifi2",1,true))!!.retry)
        assertNull(tracker.update(NetworkRoute("wifi2",1,true)))
    }
    @Test fun validationRecoveryCanRetryWithoutForcingAHealthyConnectionToMove() {
        val tracker=NetworkRouteTracker();tracker.update(NetworkRoute("wifi",1,false))
        val next=tracker.update(NetworkRoute("wifi",1,true))!!
        assertTrue(next.retry);assertFalse(next.reroute)
        assertNull(connectionFeedback("connected",true))
        assertEquals(ConnectionNoticeKind.OFFLINE,connectionFeedback("reconnecting",false)?.kind)
        assertEquals(ConnectionNoticeKind.RECONNECTING,connectionFeedback("reconnecting",true)?.kind)
    }
    @Test fun reconnectStopsShowingProgressWhenTheHostFailsOrTakesTooLong() {
        val failed=connectionFeedback("reconnecting",true,"connection reset by peer")
        assertEquals(ConnectionNoticeKind.FAILED,failed?.kind)
        assertEquals("The connection was reset",failed?.detail)

        val timedOut=connectionFeedback("reconnecting",true,timedOut=true)
        assertEquals(ConnectionNoticeKind.FAILED,timedOut?.kind)
        assertEquals("The host took too long to respond.",timedOut?.detail)

        assertEquals(ConnectionNoticeKind.RECONNECTING,connectionFeedback("reconnecting",true)?.kind)
        assertEquals(ConnectionNoticeKind.OFFLINE,connectionFeedback("reconnecting",false,timedOut=true)?.kind)
        assertNull(connectionFeedback("connected",true,timedOut=true))
    }
    @Test fun reconnectDistinguishesTailscaleStartupFromHostConnection() {
        val starting=builtInTailnetState("NoState",emptyList(),false)
        assertEquals(ConnectionNoticeKind.TAILSCALE_STARTING,
            connectionFeedback("connecting",true,error="tsnet: backend in state NoState",tailnet=starting)?.kind)
        assertEquals(ConnectionNoticeKind.TAILSCALE_FAILED,
            connectionFeedback("connecting",true,timedOut=true,tailnet=starting)?.kind)
        assertEquals(ConnectionNoticeKind.TAILSCALE_FAILED,
            connectionFeedback("reconnecting",true,error="waiting for built-in Tailscale to start: context deadline exceeded",tailnet=starting)?.kind)
        val failed=builtInTailnetState("NoState",listOf("The last login error was: context deadline exceeded"),false)
        assertEquals("Tailscale control server unreachable.",
            connectionFeedback("reconnecting",true,tailnet=failed)?.detail)
        val ready=builtInTailnetState("Running",emptyList(),false)
        assertEquals(ConnectionNoticeKind.CONNECTING,
            connectionFeedback("connecting",true,error="waiting for built-in Tailscale to start",tailnet=ready)?.kind)
        assertNull(connectionFeedback("connected",true,tailnet=failed))
    }
    @Test fun manualRetryShowsProgressWhileThePreviousFailureIsStillPublished() {
        val unreachable=BuiltInTailnetState.CONTROL_UNREACHABLE
        assertEquals(ConnectionNoticeKind.TAILSCALE_STARTING,
            connectionFeedback("reconnecting",true,"connection timeout",tailnet=unreachable,retrying=true)?.kind)
        assertEquals(ConnectionNoticeKind.RECONNECTING,
            connectionFeedback("error",true,"connection refused",retrying=true)?.kind)
        assertEquals(ConnectionNoticeKind.TAILSCALE_FAILED,
            connectionFeedback("reconnecting",true,"connection timeout",tailnet=unreachable)?.kind)
    }
}
