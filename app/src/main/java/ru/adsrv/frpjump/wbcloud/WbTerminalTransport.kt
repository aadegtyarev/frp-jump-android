package ru.adsrv.frpjump.wbcloud

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import ru.adsrv.frpjump.agent.blockingCancellable
import ru.adsrv.frpjump.api.WireJson
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

sealed class WbTerminalAuth {
    class Password(internal val value: String) : WbTerminalAuth()

    class PrivateKey(bytes: ByteArray, internal val passphrase: String? = null) : WbTerminalAuth() {
        private val key = bytes.also {
            require(it.isNotEmpty() && it.size <= 16 * 1024) { "Invalid WB private key" }
        }.copyOf()
        init {
            val text = try {
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(key)).toString().trim()
            } catch (_: java.nio.charset.CharacterCodingException) { throw IllegalArgumentException("Invalid WB private key") }
            require(listOf("OPENSSH PRIVATE KEY", "PRIVATE KEY", "ENCRYPTED PRIVATE KEY", "RSA PRIVATE KEY", "EC PRIVATE KEY").any {
                text.startsWith("-----BEGIN $it-----") && text.endsWith("-----END $it-----")
            }) { "Invalid WB private key" }
        }
        internal fun body() = key.toRequestBody()
    }
}

internal class WbTerminalSignInFailure : IOException("WB SSH sign-in failed")

/** An ephemeral gateway session; neither credentials nor gateway cookies are stored. */
class WbTerminalTransport internal constructor(private val baseClient: OkHttpClient) {
    constructor() : this(OkHttpClient())

    suspend fun open(target: WbWebTarget, username: String, password: String): WbTerminalSession {
        return open(target, username, WbTerminalAuth.Password(password))
    }

    suspend fun open(target: WbWebTarget, username: String, auth: WbTerminalAuth): WbTerminalSession {
        require(target.kind.service == "ssh" && validWbWebUrl(target.serial, target.url, target.kind))
        return openUrl(target.url.toHttpUrl(), username, auth)
    }

    internal suspend fun openUrl(origin: HttpUrl, username: String, password: String): WbTerminalSession =
        openUrl(origin, username, WbTerminalAuth.Password(password))

    internal suspend fun openUrl(origin: HttpUrl, username: String, auth: WbTerminalAuth): WbTerminalSession {
        require(sameOrigin(origin, origin))
        var owned: WbTerminalSession? = null
        try {
            return withTimeoutOrNull(30_000) {
                val jar = GatewayCookies(origin)
                val http = baseClient.newBuilder().cookieJar(jar).followRedirects(false).followSslRedirects(false)
                    .retryOnConnectionFailure(false).connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
                var url = origin
                var redirects = 0
                while (true) {
                    val next = request(http, Request.Builder().url(url).get().build()) { response ->
                        if (response.code in 300..399) response.header("Location")?.let(url::resolve)
                            ?: throw IOException("WB gateway redirect rejected")
                        else {
                            if (!response.isSuccessful) throw IOException("WB gateway connection failed")
                            null
                        }
                    } ?: break
                    if (++redirects > 5 || !sameOrigin(origin, next)) throw IOException("WB gateway redirect rejected")
                    url = next
                }
                val root = origin.newBuilder().encodedPath("/").query(null).fragment(null).build()
                val originHeader = "${root.scheme}://${root.host}" + if (root.port == 443) "" else ":${root.port}"
                val form = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("username", username)
                    .apply {
                        when (auth) {
                            is WbTerminalAuth.Password -> addFormDataPart("password", auth.value)
                                .addFormDataPart("privatekey", "").addFormDataPart("passphrase", "")
                            is WbTerminalAuth.PrivateKey -> addFormDataPart("password", "")
                                .addFormDataPart("privatekey", "privatekey", auth.body())
                                .addFormDataPart("passphrase", auth.passphrase.orEmpty())
                        }
                    }.build()
                val ids = request(http, Request.Builder().url(root).header("Origin", originHeader).post(form).build()) { response ->
                    if (!response.isSuccessful) throw WbTerminalSignInFailure()
                    try {
                        val body = response.body ?: throw WbTerminalSignInFailure()
                        if (body.contentLength() > 65536) throw WbTerminalSignInFailure()
                        val bytes = body.source().apply { request(65537) }.buffer
                        if (bytes.size > 65536) throw WbTerminalSignInFailure()
                        val obj = WireJson.parseToJsonElement(bytes.readUtf8()).jsonObject
                        val idValue = obj["id"]
                        val clientValue = obj["client_id"]
                        if (idValue == null || idValue is JsonNull || clientValue == null || clientValue is JsonNull) {
                            throw WbTerminalSignInFailure()
                        }
                        val id = idValue.jsonPrimitive.content
                        val client = clientValue.jsonPrimitive.content
                        if (id.isBlank()) throw WbTerminalSignInFailure()
                        id to client
                    } catch (_: Exception) { throw WbTerminalSignInFailure() }
                }
                val wsUrl = root.newBuilder().encodedPath("/ws").addQueryParameter("id", ids.first)
                    .addQueryParameter("client_id", ids.second).build()
                val session = WbTerminalSession()
                owned = session
                val socket = http.newWebSocket(Request.Builder().url(wsUrl).header("Origin", originHeader).build(), session.listener)
                session.attach(socket)
                blockingCancellable(session::close) { session.awaitOpen() }
                session
            } ?: throw IOException("WB terminal connection timed out")
        } catch (failure: Throwable) {
            owned?.close()
            throw failure
        }
    }

    private suspend fun <T> request(http: OkHttpClient, request: Request, consume: (okhttp3.Response) -> T): T {
        val call = http.newCall(request)
        return try { blockingCancellable(call::cancel) { call.execute().use(consume) } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: WbTerminalSignInFailure) { throw e }
        catch (_: IOException) { throw IOException("WB gateway request failed") }
    }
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

class WbTerminalSession internal constructor() : AutoCloseable {
    private val ready = CountDownLatch(1)
    private val incoming = TerminalInput()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var opened = false
    private var closed = false
    val input: InputStream get() = incoming
    val output: OutputStream = TerminalOutput { text -> send("{\"data\":${WireJson.encodeToString(kotlinx.serialization.serializer<String>(), text)}}") }
    internal val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) { synchronized(this@WbTerminalSession) { if (closed) webSocket.cancel() else opened = true }; ready.countDown() }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) { if (!incoming.offer(bytes.toByteArray())) close() }
        override fun onMessage(webSocket: WebSocket, text: String) { close() }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { close() }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { incoming.end(); ready.countDown() }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) { incoming.end(); ready.countDown() }
    }
    @Synchronized internal fun attach(socket: WebSocket) { this.socket = socket; if (closed) socket.cancel() }
    internal fun awaitOpen() { ready.await(); if (!opened) throw IOException("WB terminal connection failed") }
    fun resize(columns: Int, rows: Int) { require(columns > 0 && rows > 0); send("{\"resize\":[$columns,$rows]}") }
    private fun send(message: String) { if (socket?.send(message) != true) { close(); throw IOException("WB terminal connection closed") } }
    @Synchronized override fun close() { closed = true; socket?.cancel(); incoming.end(); ready.countDown() }
}

private class TerminalInput : InputStream() {
    private val chunks = ArrayDeque<ByteArray>()
    private var offset = 0
    private var size = 0
    private var ended = false
    @Synchronized fun offer(bytes: ByteArray): Boolean {
        if (ended || size + bytes.size > 1024 * 1024) return false
        if (bytes.isNotEmpty()) { chunks.add(bytes); size += bytes.size; (this as java.lang.Object).notifyAll() }
        return true
    }
    @Synchronized fun end() { ended = true; (this as java.lang.Object).notifyAll() }
    @Synchronized override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 255 }
    @Synchronized override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (off < 0 || len < 0 || off > b.size - len) throw IndexOutOfBoundsException()
        if (len == 0) return 0
        while (chunks.isEmpty() && !ended) try { (this as java.lang.Object).wait() } catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw IOException("WB terminal interrupted") }
        if (chunks.isEmpty()) return -1
        val first = chunks.first(); val n = minOf(len, first.size - offset)
        first.copyInto(b, off, offset, offset + n); offset += n; size -= n
        if (offset == first.size) { chunks.removeFirst(); offset = 0 }
        return n
    }
    override fun close() = end()
}

private class TerminalOutput(private val send: (String) -> Unit) : OutputStream() {
    private val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE)
    private var pending = ByteArray(0)
    @Synchronized override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
    @Synchronized override fun write(b: ByteArray, off: Int, len: Int) {
        if (off < 0 || len < 0 || off > b.size - len) throw IndexOutOfBoundsException()
        val source = ByteBuffer.wrap(pending + b.copyOfRange(off, off + len))
        val chars = CharBuffer.allocate(source.remaining() + 1)
        decoder.decode(source, chars, false)
        pending = ByteArray(source.remaining()).also { source.get(it) }
        chars.flip(); if (chars.hasRemaining()) send(chars.toString())
    }
}
