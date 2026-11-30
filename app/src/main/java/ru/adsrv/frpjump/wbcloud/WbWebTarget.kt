package ru.adsrv.frpjump.wbcloud

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

sealed class WbWebKind(internal val service: String) {
    data object HOME_UI : WbWebKind("http")
    data object SSH_TERMINAL : WbWebKind("ssh")
    data object GRAFANA : WbWebKind("grafana")
    data class ServicePort(val port: Int) : WbWebKind(port.toString()) {
        init { require(validWbServicePort(port)) }
    }
}

data class WbTerminalTarget(val profile: String, val organization: String, val controller: String, val serial: String, val title: String)

class WbWebTarget internal constructor(val profile: String, val serial: String, val title: String, internal val url: String, val kind: WbWebKind = WbWebKind.HOME_UI, internal val savedItem: WbSavedTunnel? = null) {
    init { require(validWbWebUrl(serial, url, kind) && (kind != WbWebKind.GRAFANA || (savedItem?.kind == WbSavedKind.GRAFANA && savedItem.serial == serial && validGrafanaStart(serial, url)))) }
    override fun toString() = "WbWebTarget(redacted)"
}

internal fun validWbWebUrl(serial: String, value: String, kind: WbWebKind = WbWebKind.HOME_UI): Boolean {
    if (!serial.matches(Regex("[A-Za-z0-9-]+"))) return false
    val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return false
    if (uri.rawUserInfo != null) return false
    val url = value.toHttpUrlOrNull() ?: return false
    val expected = when (kind) {
        is WbWebKind.ServicePort -> "${serial.lowercase()}-${kind.port}.apps.wirenboard.cloud"
        WbWebKind.GRAFANA -> "metrics.wirenboard.cloud"
        else -> "${serial.lowercase()}.${kind.service}.wirenboard.cloud"
    }
    return url.isHttps && url.host == expected && url.port == 443 &&
        url.username.isEmpty() && url.password.isEmpty()
}

internal fun validGrafanaStart(serial: String, value: String): Boolean {
    val url = value.toHttpUrlOrNull() ?: return false
    return validWbWebUrl(serial, value, WbWebKind.GRAFANA) && url.encodedPath == "/grafana-auth/" && url.querySize == 2 &&
        url.queryParameterValues("nonce").singleOrNull()?.isNotBlank() == true &&
        url.queryParameterValues("controller_sn").singleOrNull() == serial
}

internal suspend fun WbCatalog.openWeb(profile: String, serial: String, title: String, kind: WbWebKind = WbWebKind.HOME_UI, admit: () -> Boolean = { true }): WbWebTarget = withTimeoutOrNull(30_000) {
    repeat(10) { attempt ->
        val url = webUrl(serial, kind, admit)
        if (url != null) {
            require(validWbWebUrl(serial, url, kind))
            return@withTimeoutOrNull WbWebTarget(profile, serial, title, url, kind)
        }
        if (attempt < 9) delay(3_000)
    }
    null
} ?: error("WB Cloud tunnel unavailable")

/** WB reserves its built-in and system service ports. */
internal fun validWbServicePort(port: Int): Boolean = port in 1..65535 && port !in setOf(22, 80, 1883, 8883, 6720) && port !in 18883..18886
