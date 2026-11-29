package ru.adsrv.frpjump.wbcloud

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class WbWebTarget internal constructor(val profile: String, val serial: String, val title: String, internal val url: String) {
    init { require(validWbWebUrl(serial, url)) }
    override fun toString() = "WbWebTarget(redacted)"
}

internal fun validWbWebUrl(serial: String, value: String): Boolean {
    if (!serial.matches(Regex("[A-Za-z0-9-]+"))) return false
    val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return false
    if (uri.rawUserInfo != null) return false
    val url = value.toHttpUrlOrNull() ?: return false
    return url.isHttps && url.host == "${serial.lowercase()}.http.wirenboard.cloud" && url.port == 443 &&
        url.username.isEmpty() && url.password.isEmpty()
}

internal suspend fun WbCatalog.openWeb(profile: String, serial: String, title: String): WbWebTarget = withTimeoutOrNull(30_000) {
    repeat(10) { attempt ->
        val url = webUrl(serial)
        if (url != null) {
            require(validWbWebUrl(serial, url))
            return@withTimeoutOrNull WbWebTarget(profile, serial, title, url)
        }
        if (attempt < 9) delay(3_000)
    }
    null
} ?: error("WB Cloud tunnel unavailable")
