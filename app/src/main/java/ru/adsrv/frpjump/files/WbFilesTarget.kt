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
    val open: suspend () -> WbFilesConnection,
)
