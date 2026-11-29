package ru.adsrv.frpjump.wbcloud

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import ru.adsrv.frpjump.agent.blockingCancellable
import ru.adsrv.frpjump.api.WireJson
import ru.adsrv.frpjump.files.NodeKind
import ru.adsrv.frpjump.files.Refusal
import ru.adsrv.frpjump.files.RemoteAttrs
import ru.adsrv.frpjump.files.RemoteFs
import ru.adsrv.frpjump.files.RemoteRead
import ru.adsrv.frpjump.files.RemoteRefusal
import ru.adsrv.frpjump.files.WbFilesConnection
import ru.adsrv.frpjump.files.parentOf

internal class WbFilesAccessExpired : IOException("WB file access expired")

internal class WbFilesTransport(private val client: OkHttpClient = OkHttpClient()) {
    suspend fun open(target: WbWebTarget, user: String, auth: WbTerminalAuth): WbFilesConnection {
        require(target.kind.service == "ssh" && validWbWebUrl(target.serial, target.url, target.kind))
        return openGateway(WbSshGateway(target.url.toHttpUrl(), client), user, auth)
    }

    internal suspend fun openGateway(gateway: WbSshGateway, user: String, auth: WbTerminalAuth): WbFilesConnection {
        val session = WbFileVisit(gateway, user, auth)
        try {
            return withTimeoutOrNull(30_000) {
                gateway.bootstrap()
                blockingCancellable(session::close) { session.admit() }
                session
            } ?: throw IOException("WB file connection timed out")
        } catch (failure: Throwable) {
            session.close()
            throw failure
        }
    }
}

@Serializable
private data class WbFolder(
    @SerialName("directory_exists") val exists: Boolean = false,
    val directory: String = "",
    val entries: List<WbEntry> = emptyList(),
    val status: String? = null,
    @SerialName("error_code") val error: String? = null,
)

@Serializable
private data class WbEntry(val name: String, val type: String? = null, val size: Long? = null)

@Serializable
private data class WbDownloadToken(val token: String)

private class WbFileVisit(
    private val gateway: WbSshGateway,
    private val user: String,
    auth: WbTerminalAuth,
) : WbFilesConnection {
    private class Operation(var cancelled: Boolean = false)
    override val fs: RemoteFs get() = FileIo(null)
    private val active = mutableMapOf<Call, Operation?>()
    private var credential: WbTerminalAuth? = auth
    private var admittedRoot: WbFolder? = null

    fun admit() {
        val folder = FileIo(null).fetchFolder("/")
        synchronized(this) {
            checkOpen()
            admittedRoot = folder
        }
    }

    override suspend fun <T> useFs(block: suspend (RemoteFs) -> T): T = coroutineScope {
        val operation = Operation()
        val watcher = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                val calls = synchronized(this@WbFileVisit) {
                    operation.cancelled = true
                    active.filterValues { it === operation }.keys.toList()
                }
                calls.forEach(Call::cancel)
            }
        }
        try {
            block(FileIo(operation))
        } catch (failure: IOException) {
            ensureActive()
            throw failure
        } finally {
            watcher.cancel()
        }
    }

    private inner class FileIo(private val operation: Operation?) : RemoteFs {
        // The gateway returns the directory and entries together; readFolder consumes them in two calls.
        private var canonicalListing: Pair<String, WbFolder>? = null

        override fun canonicalize(path: String): String {
            val requested = absolute(path)
            val result = folder(requested)
            val directory = absolute(result.directory)
            canonicalListing = directory to result
            return directory
        }

        override fun list(path: String): List<Pair<String, RemoteAttrs>> {
            val requested = absolute(path)
            val result = canonicalListing?.takeIf { it.first == requested }?.second ?: folder(requested)
            canonicalListing = null
            return result.entries.mapNotNull { entry ->
                if (entry.name.isEmpty() || entry.name == "." || entry.name == ".." || '/' in entry.name || '\u0000' in entry.name) return@mapNotNull null
                val kind = when (entry.type) {
                    "file" -> NodeKind.FILE
                    "directory" -> NodeKind.DIR
                    else -> return@mapNotNull null
                }
                entry.name to RemoteAttrs(kind, size = (entry.size ?: 0).coerceAtLeast(0))
            }
        }

        override fun stat(path: String): RemoteAttrs = lstat(path)

        override fun lstat(path: String): RemoteAttrs {
            val absolute = absolute(path)
            if (absolute == "/") return RemoteAttrs(NodeKind.DIR)
            return list(parentOf(absolute)).firstOrNull { it.first == absolute.substringAfterLast('/') }?.second
                ?: throw RemoteRefusal(Refusal.NO_SUCH)
        }

        override fun openRead(path: String): RemoteRead {
            val request = post("/download/token", "source_path", absolute(path))
            val issued = useResponse(request, operation) { response ->
                if (response.code == 401 || response.code == 403) throw WbFilesAccessExpired()
                requireSuccess(response)
                decode<WbDownloadToken>(response, 16_384).token.takeIf { it.isNotBlank() && it.length <= 4096 }
                    ?: throw IOException("WB download token missing")
            }
            val url = gateway.root.newBuilder().encodedPath("/download").addQueryParameter("token", issued).build()
            val call = begin(Request.Builder().url(url).header("Accept-Encoding", "identity").build(), operation)
            var response: Response? = null
            try {
                val streamResponse = execute(call)
                response = streamResponse
                requireSuccess(streamResponse)
                if (streamResponse.code != 200) throw IOException("WB download response invalid")
                val body = streamResponse.body ?: throw IOException("WB download body missing")
                if (body.contentType()?.subtype != "octet-stream") throw IOException("WB download response invalid")
                return RemoteRead(object : FilterInputStream(body.byteStream()) {
                    override fun read(): Int = readFile { super.read() }
                    override fun read(bytes: ByteArray, offset: Int, length: Int): Int = readFile { super.read(bytes, offset, length) }

                    override fun close() {
                        try { streamResponse.close() } finally { finished(call) }
                    }
                }, body.contentLength().coerceAtLeast(0))
            } catch (failure: Throwable) {
                response?.close()
                finished(call)
                throw failure
            }
        }

        override fun readlink(path: String): String = unsupported()
        override fun createExclusive(path: String): OutputStream = unsupported()
        override fun rename(from: String, to: String) = unsupported()
        override fun remove(path: String) = unsupported()

        private fun folder(path: String): WbFolder {
            val root = synchronized(this@WbFileVisit) {
                checkOpen()
                admittedRoot?.takeIf { path == "/" }?.also { admittedRoot = null }
            }
            return root ?: fetchFolder(path)
        }

        fun fetchFolder(path: String): WbFolder = useResponse(post("/listdir", "remote_path", absolute(path).trimEnd('/') + "/"), operation) { response ->
            if (response.code == 401 || response.code == 403) throw WbFilesAccessExpired()
            val folder = decode<WbFolder>(response, 2 * 1024 * 1024)
            when {
                folder.error == "error:auth-failed" || folder.error == "error:bad-auth-type" -> throw WbTerminalSignInFailure()
                folder.error == "error:dir-not-found" -> throw RemoteRefusal(Refusal.NO_SUCH)
                folder.error != null || !folder.status.isNullOrBlank() -> throw RemoteRefusal(Refusal.OTHER)
                !response.isSuccessful -> throw IOException("WB folder request rejected")
                !folder.exists -> throw RemoteRefusal(Refusal.NO_SUCH)
                !folder.directory.startsWith('/') || '\u0000' in folder.directory -> throw IOException("WB folder path invalid")
            }
            folder
        }
    }

    override fun close() {
        val calls = synchronized(this) {
            credential = null
            admittedRoot = null
            active.keys.toList().also { active.clear() }
        }
        calls.forEach(Call::cancel)
    }

    private fun post(endpoint: String, field: String, path: String): Request {
        val auth = synchronized(this) { checkOpen() }
        return Request.Builder().url(gateway.root.newBuilder().encodedPath(endpoint).build())
            .header("Origin", gateway.originHeader)
            .post(wbSshForm(user, auth).addFormDataPart(field, path).build()).build()
    }

    private fun begin(request: Request, operation: Operation?): Call = synchronized(this) {
        checkOpen()
        if (operation?.cancelled == true) throw IOException("WB file request cancelled")
        gateway.http.newCall(request).also { active[it] = operation }
    }

    private fun checkOpen(): WbTerminalAuth = credential ?: throw IOException("WB file connection closed")
    private fun finished(call: Call) { synchronized(this) { active -= call } }

    private fun execute(call: Call): Response = try { call.execute() }
    catch (_: IOException) { throw IOException("WB file request failed") }

    private inline fun <T> useResponse(request: Request, operation: Operation?, use: (Response) -> T): T {
        val call = begin(request, operation)
        return try { execute(call).use(use) } finally { finished(call) }
    }
}

private fun absolute(path: String): String {
    if (path == ".") return "/"
    if (!path.startsWith('/') || '\u0000' in path) throw RemoteRefusal(Refusal.NO_SUCH)
    return path.trimEnd('/').ifEmpty { "/" }
}

private fun unsupported(): Nothing = throw RemoteRefusal(Refusal.PERMISSION)

private fun requireSuccess(response: Response) {
    when {
        response.isSuccessful -> return
        response.code == 401 || response.code == 403 -> throw RemoteRefusal(Refusal.PERMISSION)
        response.code == 404 -> throw RemoteRefusal(Refusal.NO_SUCH)
        else -> throw IOException("WB file request rejected")
    }
}

private inline fun <reified T> decode(response: Response, limit: Long): T {
    val body = response.body ?: throw IOException("WB file response missing")
    val source = body.source()
    if (body.contentLength() > limit || source.request(limit + 1)) throw IOException("WB file response too large")
    return try { WireJson.decodeFromString<T>(source.readUtf8()) }
    catch (_: IllegalArgumentException) { throw IOException("WB file response invalid") }
}

private inline fun <T> readFile(block: () -> T): T = try { block() }
catch (_: IOException) { throw IOException("WB download interrupted") }
