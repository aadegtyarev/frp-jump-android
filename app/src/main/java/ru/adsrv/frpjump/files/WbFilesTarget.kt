package ru.adsrv.frpjump.files

import java.io.Closeable
import kotlinx.coroutines.flow.Flow

interface FilesConnection : Closeable {
    val fs: RemoteFs
    suspend fun <T> useFs(block: suspend (RemoteFs) -> T): T = block(fs)
}

interface WbFilesConnection : FilesConnection

class WbFilesTarget(
    val profile: String,
    val organization: String,
    val serial: String,
    val title: String,
    val user: String,
    val access: Flow<Boolean>,
    val controller: String = serial,
    first: WbFilesConnection? = null,
    private val admit: () -> Boolean = { true },
    private val connect: suspend () -> WbFilesConnection,
) {
    private var pending = first
    suspend fun open(): WbFilesConnection {
        val ready = takePending() ?: return connect()
        if (!admit()) { ready.close(); throw java.io.IOException("WB Files unavailable") }
        return ready
    }
    @Synchronized private fun takePending(): WbFilesConnection? = pending.also { pending = null }
    fun closePending() { takePending()?.close() }
}
