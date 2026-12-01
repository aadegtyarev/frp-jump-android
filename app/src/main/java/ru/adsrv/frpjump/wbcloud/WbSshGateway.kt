package ru.adsrv.frpjump.wbcloud

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import ru.adsrv.frpjump.agent.blockingCancellable

internal class WbSshGateway(private val origin: HttpUrl, client: OkHttpClient) {
    init { require(sameOrigin(origin, origin)) }

    val root: HttpUrl = origin.newBuilder().encodedPath("/").query(null).fragment(null).build()
    val originHeader = "${root.scheme}://${root.host}" + if (root.port == 443) "" else ":${root.port}"
    val http = client.newBuilder().cookieJar(GatewayCookies(origin)).followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()

    suspend fun bootstrap() {
        var url = origin
        var redirects = 0
        while (true) {
            val next = wbGatewayRequest(http, Request.Builder().url(url).get().build()) { response ->
                if (response.code in 300..399) response.header("Location")?.let(url::resolve)
                    ?: throw IOException("WB gateway redirect rejected")
                else {
                    if (!response.isSuccessful) throw IOException("WB gateway connection failed")
                    null
                }
            } ?: return
            if (++redirects > 5 || !sameOrigin(origin, next)) throw IOException("WB gateway redirect rejected")
            url = next
        }
    }
}

internal fun wbSshForm(username: String, auth: WbTerminalAuth): MultipartBody.Builder {
    val resolved = if (auth is WbTerminalAuth.VaultKey) auth.resolve() ?: throw IOException("WB SSH key unavailable") else auth
    return MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("username", username).apply {
        when (resolved) {
            is WbTerminalAuth.Password -> addFormDataPart("password", resolved.value)
                .addFormDataPart("privatekey", "").addFormDataPart("passphrase", "")
            is WbTerminalAuth.PrivateKey -> addFormDataPart("password", "")
                .addFormDataPart("privatekey", "privatekey", resolved.body())
                .addFormDataPart("passphrase", resolved.passphrase.orEmpty())
            is WbTerminalAuth.VaultKey -> error("Unresolved key")
        }
    }
}

internal suspend fun <T> wbGatewayRequest(http: OkHttpClient, request: Request, consume: (okhttp3.Response) -> T): T {
    val call = http.newCall(request)
    return try { blockingCancellable(call::cancel) { call.execute().use(consume) } }
    catch (e: kotlinx.coroutines.CancellationException) { throw e }
    catch (e: WbTerminalSignInFailure) { throw e }
    catch (_: IOException) { throw IOException("WB gateway request failed") }
}

private fun sameOrigin(a: HttpUrl, b: HttpUrl) = b.isHttps && a.scheme == b.scheme && a.host == b.host && a.port == b.port && b.username.isEmpty() && b.password.isEmpty()

private class GatewayCookies(private val origin: HttpUrl) : CookieJar {
    private val cookies = mutableListOf<Cookie>()
    @Synchronized override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!sameOrigin(origin, url)) return
        cookies.forEach { cookie ->
            this.cookies.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
            if (cookie.expiresAt > System.currentTimeMillis()) this.cookies.add(cookie)
        }
    }
    @Synchronized override fun loadForRequest(url: HttpUrl): List<Cookie> =
        if (sameOrigin(origin, url)) cookies.filter { it.expiresAt > System.currentTimeMillis() && it.matches(url) } else emptyList()
}
