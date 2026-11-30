package ru.adsrv.frpjump.web

import org.junit.Assert.*
import org.junit.Test
import ru.adsrv.frpjump.ui.web.cloudMessage
import ru.adsrv.frpjump.wbcloud.WbWebTarget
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

    @Test fun grafanaAllowsOnlyMetricsOriginAndRedactsNonce() {
        val item = ru.adsrv.frpjump.wbcloud.WbSavedTunnel("org", "id", "WB-001", "Boiler", ru.adsrv.frpjump.wbcloud.WbSavedKind.GRAFANA)
        val target = WbWebTarget("profile", "WB-001", "Boiler", "https://metrics.wirenboard.cloud/grafana-auth/?nonce=canary&controller_sn=WB-001", ru.adsrv.frpjump.wbcloud.WbWebKind.GRAFANA, item)
        assertTrue(cloudWebAllowed("https://metrics.wirenboard.cloud/dashboard", "WB-001", target.kind))
        assertFalse(cloudWebAllowed("https://metrics.wirenboard.cloud.evil.invalid/", "WB-001", target.kind))
        assertFalse(cloudMessage("nonce=canary", target).contains("canary"))
    }

    @Test fun loopbackRequestsAreBlocked() {
        for (url in listOf("http://localhost/", "https://127.0.0.2:9000/", "http://[::1]/", "http://a.localhost/"))
            assertFalse(url, cloudWebAllowed(url, "WB-001"))
        assertTrue(cloudWebAllowed("https://wb-001.http.wirenboard.cloud/", "WB-001"))
    }
}
