package dev.shulhi.rex

import org.junit.Assert.assertEquals
import org.junit.Test

class RexStatsTest {
    @Test fun errorClassNeverKeepsTheMessage() {
        assertEquals("none",RexStats.errorClass(""))
        assertEquals("timeout",RexStats.errorClass("dial tcp 100.1.2.3:443: i/o timeout"))
        assertEquals("refused",RexStats.errorClass("connect: connection refused"))
        assertEquals("dns",RexStats.errorClass("lookup myhost: no such host"))
        assertEquals("tailscale",RexStats.errorClass("built-in Tailscale is off"))
        assertEquals("dropped",RexStats.errorClass("unexpected EOF"))
        assertEquals("other",RexStats.errorClass("something odd on secret-host.example"))
    }
}
