package dev.shulhi.rex.metrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MetricsCatalogTest {
    private val namePattern=Regex("^[a-z][a-z0-9_.]{2,62}$")
    private val wirePattern=Regex("^[a-z0-9_]{1,32}$")

    private fun allNames()=Catalog.events.map {it.name}+Catalog.histograms.map {it.name}+Catalog.counters.map {it.name}

    @Test fun namesFollowTheSchemaRulesAndAreUnique() {
        val names=allNames()
        names.forEach {assertTrue(it, namePattern.matches(it))}
        assertEquals(names.size, names.toSet().size)
        // Analytics exporters replace dots with underscores; Firebase allows 40 characters.
        names.forEach {assertTrue(it, it.replace('.','_').length<=40)}
        // Units are never part of a name.
        names.forEach {assertFalse(it, it.endsWith("_ms") || it.endsWith(".ms"))}
    }

    @Test fun wireValuesAreLowercaseIdentifiers() {
        val enums: List<Array<out Wire>> = listOf(Route.entries.toTypedArray(), Screen.entries.toTypedArray(), WindowState.entries.toTypedArray(),
            ConnectType.entries.toTypedArray(), ConnectOutcome.entries.toTypedArray(), ConnectFrom.entries.toTypedArray(),
            ErrorType.entries.toTypedArray(), DisconnectCause.entries.toTypedArray(), LaunchType.entries.toTypedArray(),
            LatencyPhase.entries.toTypedArray(), InputKind.entries.toTypedArray(), ExitReason.entries.toTypedArray(),
            ExitImportance.entries.toTypedArray(), SessionEnd.entries.toTypedArray(), StartupSection.entries.toTypedArray(),
            DisconnectSource.entries.toTypedArray(), FailureKind.entries.toTypedArray(), FramePhase.entries.toTypedArray(), ScrollKind.entries.toTypedArray())
        for(values in enums) {
            values.forEach {assertTrue(it.wire, wirePattern.matches(it.wire))}
            assertEquals(values.size, values.map {it.wire}.toSet().size)
        }
    }

    @Test fun layoutsBucketByUpperBound() {
        val fine=Layout.MS_FINE
        assertEquals(22, fine.buckets)
        assertEquals(0, fine.bucket(0))
        assertEquals(0, fine.bucket(1))
        assertEquals(1, fine.bucket(2))
        assertEquals(6, fine.bucket(16))
        assertEquals(7, fine.bucket(17))
        assertEquals(17, fine.bucket(1000))
        assertEquals(21, fine.bucket(999_999))
        assertEquals(18, Layout.MS_COARSE.buckets)
        assertEquals(10, Layout.S_LONG.buckets)
        Layout.entries.forEach {l-> assertTrue(l.bounds.toList().zipWithNext().all {(a,b)->a<b})}
    }

    @Test fun attrsCompareByContentAndClampInts() {
        val a=Attrs.of {put(Keys.ROUTE, Route.PHONE);put(Keys.SCREEN, Screen.TERMINAL)}
        val b=Attrs.of {put(Keys.SCREEN, Screen.TERMINAL);put(Keys.ROUTE, Route.PHONE)}
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, Attrs.of {put(Keys.ROUTE, Route.BUILTIN);put(Keys.SCREEN, Screen.TERMINAL)})
        val clamped=Attrs.of {put(Keys.SESSION_INDEX, -5)}
        assertEquals(0, clamped.entries.single().second)
        assertTrue(a.allowedBy(setOf(Keys.ROUTE, Keys.SCREEN)))
        assertFalse(a.allowedBy(setOf(Keys.ROUTE)))
    }

    @Test fun errorTypeNeverKeepsTheMessage() {
        assertEquals(ErrorType.NONE, ErrorType.classify(""))
        assertEquals(ErrorType.TIMEOUT, ErrorType.classify("dial tcp 100.1.2.3:443: i/o timeout"))
        assertEquals(ErrorType.REFUSED, ErrorType.classify("connect: connection refused"))
        assertEquals(ErrorType.DNS, ErrorType.classify("lookup myhost: no such host"))
        assertEquals(ErrorType.TAILSCALE, ErrorType.classify("built-in Tailscale is off"))
        assertEquals(ErrorType.DROPPED, ErrorType.classify("unexpected EOF"))
        assertEquals(ErrorType.OTHER, ErrorType.classify("something odd on secret-host.example"))
    }

    @Test fun phasesAndExitCodesMapToEnums() {
        assertEquals(ConnectFrom.RECONNECTING, ConnectFrom.of("reconnecting"))
        assertEquals(ConnectFrom.IDLE, ConnectFrom.of(""))
        assertEquals(ConnectFrom.OTHER, ConnectFrom.of("preview"))
        assertEquals(ExitReason.LOW_MEMORY, ExitReason.of(3))
        assertEquals(ExitReason.OTHER, ExitReason.of(99))
        assertEquals(ExitImportance.FOREGROUND, ExitImportance.of(100))
        assertEquals(ExitImportance.CACHED, ExitImportance.of(400))
        assertEquals(StartupSection.NETWORK_CONFIGURE, StartupSection.of("network: configure"))
        assertEquals(null, StartupSection.of("anything else"))
        assertEquals(DisconnectSource.ATTACH, DisconnectSource.of("attach"))
        assertEquals(DisconnectSource.NONE, DisconnectSource.of(""))
        assertEquals(DisconnectSource.RESUME, DisconnectSource.of("resume"))
        assertEquals(DisconnectSource.UNKNOWN, DisconnectSource.of("secret-host.example"))
        assertEquals(FailureKind.IO_RESET, FailureKind.of("io_reset"))
        assertEquals(FailureKind.UNKNOWN, FailureKind.of("Connection reset by peer"))
    }

    @Test fun localFieldsOnlyAcceptTheirPattern() {
        assertTrue(LocalField.valid(LocalField.STALL_TOP_FRAME, "android.graphics.HardwareRenderer.nSyncAndDrawFrame"))
        assertFalse(LocalField.valid(LocalField.STALL_TOP_FRAME, "host.example:443"))
        assertTrue(LocalField.valid(LocalField.PREV_PROC, "0123456789abcdef"))
        assertFalse(LocalField.valid(LocalField.PREV_PROC, "user@example"))
        assertFalse(LocalField.valid("anything.else", "value"))
    }

    @Test fun eventsDeclareOnlyCatalogKeys() {
        val launch=Catalog.appLaunch
        assertTrue(launch.measures.containsAll(Catalog.launchMilestones))
        assertTrue("section.network_configure" in launch.measures)
        assertTrue(Keys.DEVICE_FLAGS.all {it in Catalog.connectionAttempt.keys})
    }
}
