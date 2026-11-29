package ru.adsrv.frpjump.web

import org.junit.Assert.*
import org.junit.Test
import ru.adsrv.frpjump.ui.web.cloudMessage
import ru.adsrv.frpjump.wbcloud.WbWebTarget
import ru.adsrv.frpjump.ui.web.cloudLoopback
import ru.adsrv.frpjump.ui.web.cloudWebAllowed

class CloudWebPolicyTest {
    @Test fun navigationStaysOnSelectedHttpsOrigin() {
        assertTrue(cloudWebAllowed("https://wb-001.http.wirenboard.cloud/a?ticket=secret", "WB-001"))
        assertFalse(cloudWebAllowed("https://wb-002.http.wirenboard.cloud/", "WB-001"))
        assertFalse(cloudWebAllowed("http://wb-001.http.wirenboard.cloud/", "WB-001"))
        assertFalse(cloudWebAllowed("https://@wb-001.http.wirenboard.cloud/", "WB-001"))
        assertFalse(cloudWebAllowed("javascript:alert(1)", "WB-001"))
    }

    @Test fun dialogsDoNotEchoTheCapability() {
        val target = WbWebTarget("profile", "WB-001", "Boiler", "https://wb-001.http.wirenboard.cloud/?ticket=canary")
        assertFalse(cloudMessage("URL ${target.url}", target).contains("canary"))
        assertFalse(cloudMessage("ticket=canary", target).contains("canary"))
        assertEquals("normal message", cloudMessage("normal message", target))
    }

    @Test fun loopbackRequestsAreBlocked() {
        for (url in listOf("http://localhost/", "https://127.0.0.2:9000/", "http://[::1]/", "http://a.localhost/"))
            assertTrue(url, cloudLoopback(url))
        assertFalse(cloudLoopback("https://wb-001.http.wirenboard.cloud/"))
    }
}
