package ru.adsrv.frpjump.wbcloud

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.WebSocket
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class WbTerminalTransportTest {
    private class Socket : WebSocket {
        val sent = mutableListOf<String>()
        var cancelled = false
        override fun request() = Request.Builder().url("https://synthetic.invalid/ws").build()
        override fun queueSize() = 0L
        override fun send(text: String): Boolean { sent += text; return true }
        override fun send(bytes: ByteString) = false
        override fun close(code: Int, reason: String?) = true
        override fun cancel() { cancelled = true }
    }
    private fun response(request: Request, code: Int = 200, body: String = "", location: String? = null): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("synthetic")
            .body(body.toResponseBody()).apply { if (location != null) header("Location", location) }.build()

    @Test fun streamsUseBrowserWireAndClose() {
        val socket = Socket()
        val session = WbTerminalSession()
        session.attach(socket)
        session.listener.onOpen(socket, response(socket.request(), 101))
        session.awaitOpen()
        val encoded = "я".toByteArray()
        session.output.write(encoded, 0, 1)
        assertTrue(socket.sent.isEmpty())
        session.output.write(encoded, 1, 1)
        session.resize(80, 24)
        assertEquals(listOf("{\"data\":\"я\"}", "{\"resize\":[80,24]}"), socket.sent)
        session.listener.onMessage(socket, "hello".encodeUtf8())
        val buffer = ByteArray(8)
        assertEquals(5, session.input.read(buffer))
        assertEquals("hello", String(buffer, 0, 5))
        session.close()
        assertEquals(-1, session.input.read())
        assertTrue(socket.cancelled)
    }

    @Test fun refusesCrossOriginRedirectWithoutSendingCredentials() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests += chain.request()
            response(chain.request(), 302, location = "https://other.invalid/?secret=canary")
        }.build()
        try { WbTerminalTransport(client).openUrl("https://synthetic.invalid/?ticket=canary".toHttpUrl(), "user", "password-canary"); fail() }
        catch (e: IOException) { assertFalse(e.toString().contains("canary")) }
        assertEquals(1, requests.size)
        assertEquals("GET", requests.single().method)
    }

    @Test fun sendsCredentialsAsMultipartOnlyAfterGatewayAndRedactsFailure() = runBlocking {
        val requests = mutableListOf<Request>()
        val bodies = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request(); requests += request
            request.body?.let { bodies += okio.Buffer().also(it::writeTo).readUtf8() }
            if (request.method == "GET") response(request) else response(request, 200, "{\"status\":\"secret-canary\"}")
        }.build()
        try { WbTerminalTransport(client).openUrl("https://synthetic.invalid/?ticket=canary".toHttpUrl(), "user", "password-canary"); fail() }
        catch (e: IOException) { assertFalse(e.toString().contains("canary")) }
        assertEquals(listOf("GET", "POST"), requests.map { it.method })
        assertEquals("/", requests.last().url.encodedPath)
        assertNull(requests.last().url.query)
        assertEquals("https://synthetic.invalid", requests.last().header("Origin"))
        assertTrue(bodies.single().contains("name=\"username\""))
        assertTrue(bodies.single().contains("name=\"password\""))
        assertTrue(bodies.single().contains("password-canary"))
    }
    @Test fun oversizedResponseIsRejectedOnWorker() = runBlocking {
        val caller = Thread.currentThread()
        var worker: Thread? = null
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            worker = Thread.currentThread()
            if (chain.request().method == "GET") response(chain.request())
            else response(chain.request(), 200, "x".repeat(65537))
        }.build()
        try { WbTerminalTransport(client).openUrl("https://synthetic.invalid/".toHttpUrl(), "u", "p"); fail() }
        catch (_: IOException) { }
        assertNotSame(caller, worker)
    }

    @Test fun closeBeforeSocketAttachmentCancelsSocket() {
        val session = WbTerminalSession()
        session.close()
        val socket = Socket()
        session.attach(socket)
        session.listener.onOpen(socket, response(socket.request(), 101))
        assertTrue(socket.cancelled)
        try { session.awaitOpen(); fail() } catch (_: IOException) { }
    }

}
