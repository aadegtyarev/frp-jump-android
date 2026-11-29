package ru.adsrv.frpjump.ui.ssh

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.termux.terminal.RemoteTerminal
import com.termux.terminal.TerminalSessionClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import ru.adsrv.frpjump.wbcloud.WbTerminalSession
import ru.adsrv.frpjump.wbcloud.WbTerminalSignInFailure
import ru.adsrv.frpjump.wbcloud.WbTerminalTarget

internal class CloudTab(val id: Int, val user: String, val terminal: RemoteTerminal) {
    var connection: WbTerminalSession? = null
    var job: Job? = null
    var closed = false
    var status by mutableStateOf(CloudStatus.CONNECTING)
    fun close() {
        if (closed) return
        closed = true
        job?.cancel()
        connection?.close()
        connection = null
        terminal.finish()
    }
}

internal enum class CloudStatus { CONNECTING, OPEN, ENDED }

internal class CloudTerminalOwner(private val target: WbTerminalTarget, private val scope: CoroutineScope,
    private val opener: suspend (WbTerminalTarget, String, String) -> WbTerminalSession) {
    val tabs = mutableStateListOf<CloudTab>()
    private var nextId = 0

    fun open(
        user: String,
        password: String,
        client: TerminalSessionClient,
        historyRows: Int,
        onCreated: (CloudTab) -> Unit,
        onFailure: (CloudTab, Boolean) -> Unit,
    ) {
        val tab = CloudTab(nextId++, user, RemoteTerminal(client, historyRows = historyRows, allowRemotePaste = false))
        tabs.add(tab)
        onCreated(tab)
        tab.job = scope.launch {
            try {
                val connection = opener(target, user, password)
                if (tab.closed) { connection.close(); return@launch }
                tab.connection = connection
                tab.status = CloudStatus.OPEN
                connection.resize(tab.terminal.columns, tab.terminal.rows)
                tab.terminal.pump(connection.input, connection.output) {
                    scope.launch {
                        if (!tab.closed) {
                            connection.close()
                            tab.connection = null
                            tab.status = CloudStatus.ENDED
                            tab.terminal.finish()
                        }
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (failure: Exception) {
                if (!tab.closed) {
                    tab.connection?.close()
                    tab.connection = null
                    tab.status = CloudStatus.ENDED
                    tab.terminal.finish()
                    onFailure(tab, failure is WbTerminalSignInFailure)
                }
            }
        }
    }

    fun close(tab: CloudTab) { tab.close(); tabs.remove(tab) }
    fun close() { tabs.toList().forEach(::close) }
}
