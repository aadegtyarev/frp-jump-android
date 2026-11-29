package ru.adsrv.frpjump.ui.web

import org.junit.Assert.*
import org.junit.Test

class WbSshProbeTest {
    @Test fun acceptsOnlyRedactedBoundedMessagesFromExactMainFrameOrigin() {
        val origin = "https://wb-001.ssh.wirenboard.cloud"
        assertEquals(ProbeEvent.Connected, probeEvent(origin, true, "WB-001", "open"))
        assertEquals(ProbeEvent.Bytes(Int.MAX_VALUE), probeEvent(origin, true, "WB-001", "bytes:2147483647"))
        assertEquals(ProbeEvent.Bytes(123), probeEvent(origin, true, "WB-001", "bytes:123"))
        for (message in listOf(null, "bytes:0", "bytes:-1", "bytes:01", "bytes:2147483648", "bytes:1 canary", "open canary", "bytes:999999999999")) {
            assertNull(probeEvent(origin, true, "WB-001", message))
        }
        for (bad in listOf("http://wb-001.ssh.wirenboard.cloud", "https://wb-001.http.wirenboard.cloud", "https://wb-002.ssh.wirenboard.cloud", "$origin/path", "$origin?canary", "$origin:444")) {
            assertNull(probeEvent(bad, true, "WB-001", "open"))
        }
        assertNull(probeEvent(origin, false, "WB-001", "open"))
    }
}
