package ru.adsrv.frpjump.wbcloud

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ru.adsrv.frpjump.files.DownloadSink
import ru.adsrv.frpjump.files.NodeKind
import ru.adsrv.frpjump.files.downloadInto
import ru.adsrv.frpjump.files.RemoteRefusal
import ru.adsrv.frpjump.files.readFolder

class WbFilesTransportTest {
    private val origin = "https://synthetic.invalid/?grant=synthetic-grant".toHttpUrl()

    @Test fun foldersAndAFileUseTheSameGatewayWithoutOpeningATerminal() = runBlocking {
        val requests = mutableListOf<Request>()
        val files = byteArrayOf(0, -1, 13, 10)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val response = when (request.url.encodedPath) {
                "/" -> reply(request, 200)
                "/listdir" -> {
                    val form = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                    assertTrue(form.contains("synthetic-password"))
                    if (form.contains("\r\n\r\n/etc/\r\n")) reply(request, 200, """
                        {"directory_exists":true,"directory":"/etc/","entries":[
                          {"name":"data","type":"file","size":4},
                          {"name":"bad/name","type":"directory"},
                          {"name":"special","type":null}
                        ]}
                    """.trimIndent().toResponseBody())
                    else {
                        assertTrue(form.contains("\r\n\r\n/\r\n"))
                        reply(request, 200, """{"directory_exists":true,"directory":"/","entries":[{"name":"etc","type":"directory"}]}""".toResponseBody())
                    }
                }
                "/download/token" -> {
                    val form = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                    assertTrue(form.contains("\r\n\r\n/etc/data\r\n"))
                    reply(request, 200, """{"token":"synthetic-download+/?","expires_in":30}""".toResponseBody())
                }
                "/download" -> {
                    assertEquals("synthetic-download+/?", request.url.queryParameter("token"))
                    assertNull(request.body)
                    reply(request, 200, files.toResponseBody("application/octet-stream".toMediaType()))
                }
                else -> error("Unexpected gateway request")
            }
            response
        }.build()
        open(client).use { visit ->
            assertEquals(listOf("etc"), readFolder(visit.fs, "/").entries.map { it.name })
            val folder = readFolder(visit.fs, "/etc")
            assertEquals("/etc", folder.path)
            assertEquals(listOf("data"), folder.entries.map { it.name })
            assertEquals(NodeKind.FILE, visit.fs.stat("/etc/data").kind)
            val file = visit.fs.openRead("/etc/data")
            assertEquals(4L, file.size)
            assertArrayEquals(files, file.input.use { it.readBytes() })
            val before = requests.size
            assertNotNull(runCatching { visit.fs.remove("/etc/data") }.exceptionOrNull() as? RemoteRefusal)
            assertEquals(before, requests.size)
        }
        assertEquals(listOf("GET /", "POST /listdir", "POST /listdir", "POST /listdir", "POST /download/token", "GET /download"),
            requests.map { "${it.method} ${it.url.encodedPath}" })
        assertTrue(requests.drop(1).none { it.url.queryParameter("grant") != null })
        assertTrue(requests.none { it.header("Authorization") != null })
    }

    @Test fun vaultKeyIsResolvedAgainAndUnavailableKeySendsNoLaterRequest() = runBlocking {
        var requests = 0
        var allowed = true
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.method == "POST") requests++
            if (request.url.encodedPath == "/") reply(request, 200) else
                reply(request, 200, """{"directory_exists":true,"directory":"/","entries":[]}""".toResponseBody())
        }.build()
        val choice = ru.adsrv.frpjump.ssh.SshKeyChoice(ru.adsrv.frpjump.ssh.SshKeySlot.PHONE, "synthetic", "revision")
        val pemType = "PRIVATE KEY"
        val auth = WbTerminalAuth.VaultKey(choice) {
            if (allowed) WbTerminalAuth.PrivateKey("-----BEGIN $pemType-----\nsynthetic\n-----END $pemType-----".toByteArray()) else null
        }
        WbFilesTransport(client).openGateway(WbSshGateway(origin, client), "root", auth).use { visit ->
            assertEquals(1, requests)
            allowed = false
            assertNotNull(runCatching { readFolder(visit.fs, "/other") }.exceptionOrNull())
            assertEquals(1, requests)
        }
    }

    @Test fun cancellingOneFolderRequestDoesNotCancelAnotherOperation() = runBlocking {
        val entered = CountDownLatch(1)
        val stopped = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.method == "GET") reply(request, 200)
            else {
                val form = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                if (form.contains("/slow/")) {
                    entered.countDown()
                    val limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                    while (!chain.call().isCanceled() && System.nanoTime() < limit) Thread.sleep(10)
                    if (chain.call().isCanceled()) stopped.countDown()
                    throw IOException("Synthetic stalled request")
                }
                reply(request, 200, """{"directory_exists":true,"directory":"/","entries":[]}""".toResponseBody())
            }
        }.build()
        open(client).use { visit ->
            val slow = launch(Dispatchers.IO) { visit.useFs { it.list("/slow") } }
            assertTrue(withContext(Dispatchers.IO) { entered.await(3, TimeUnit.SECONDS) })
            slow.cancelAndJoin()
            assertTrue(stopped.await(1, TimeUnit.SECONDS))
            assertTrue(visit.useFs { fs -> withContext(Dispatchers.IO) { fs.list("/") } }.isEmpty())
        }
    }

    @Test fun cancellingStalledDownloadDiscardsPartialCopyAndKeepsVisitUsable() = runBlocking {
        val reading = CountDownLatch(1)
        val cancelled = AtomicBoolean(false)
        val discarded = AtomicBoolean(false)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            when (request.url.encodedPath) {
                "/" -> reply(request, 200)
                "/listdir" -> reply(request, 200, """{"directory_exists":true,"directory":"/","entries":[]}""".toResponseBody())
                "/download/token" -> reply(request, 200, """{"token":"synthetic-download"}""".toResponseBody())
                "/download" -> reply(request, 200, object : ResponseBody() {
                    override fun contentType() = "application/octet-stream".toMediaType()
                    override fun contentLength() = 10L
                    private val file = object : Source {
                        private var first = true
                        override fun timeout() = Timeout.NONE
                        override fun close() = Unit
                        override fun read(sink: Buffer, byteCount: Long): Long {
                            if (first) {
                                first = false
                                sink.writeUtf8("partial")
                                return 7
                            }
                            reading.countDown()
                            val limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                            while (!chain.call().isCanceled() && System.nanoTime() < limit) Thread.sleep(10)
                            cancelled.set(chain.call().isCanceled())
                            throw IOException("Synthetic stalled response")
                        }
                    }.buffer()
                    override fun source() = file
                })
                else -> error("Unexpected gateway request")
            }
        }.build()
        open(client).use { visit ->
            val sink = object : DownloadSink {
                override fun open() = ByteArrayOutputStream()
                override fun discard() { discarded.set(true) }
            }
            val download = launch(Dispatchers.IO) {
                visit.useFs { fs -> downloadInto(fs, "/sample", sink) { _, _ -> } }
            }
            assertTrue(withContext(Dispatchers.IO) { reading.await(3, TimeUnit.SECONDS) })
            download.cancelAndJoin()
            assertTrue(cancelled.get())
            assertTrue(discarded.get())
            assertTrue(visit.useFs { fs -> withContext(Dispatchers.IO) { fs.list("/") } }.isEmpty())
        }
    }

    @Test fun refusesSuccessfulHttpWithDirectoryErrorBeforeShowingData() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.method == "GET") reply(request, 200)
            else reply(request, 200, """{"directory_exists":true,"directory":"/","error_code":"error:dir-not-found","status":"synthetic detail"}""".toResponseBody())
        }.build()
        val failure = runCatching { open(client) }.exceptionOrNull()
        assertTrue(failure is RemoteRefusal)
        assertFalse(failure.toString().contains("synthetic detail"))
    }

    @Test fun gatewayRedirectCannotSendCredentialsOffOrigin() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            if (requests.size == 1) reply(request, 302).newBuilder().header("Location", "https://other.invalid/").build()
            else error("Credentials must not go to another origin")
        }.build()
        assertTrue(runCatching { open(client) }.exceptionOrNull() is IOException)
        assertEquals(1, requests.size)
        assertNull(requests.single().body)
    }

    private suspend fun open(client: OkHttpClient) =
        WbFilesTransport(client).openGateway(WbSshGateway(origin, client), "root", WbTerminalAuth.Password("synthetic-password"))

    private fun reply(request: Request, code: Int, body: ResponseBody = "".toResponseBody()): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("synthetic").body(body).build()
}
